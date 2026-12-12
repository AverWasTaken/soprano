"""Train Cadence-1 against Soprano's standalone Java movement simulator."""

import argparse
from contextlib import contextmanager
import hashlib
import json
from pathlib import Path
import signal
import struct
import subprocess
import time

import numpy as np
import torch
from torch import nn
from torch.distributions import Categorical
from torch.nn import functional as F


CLASSES = Path(__file__).resolve().parent / "build/classes"
MODEL_NAME = "Cadence-1"
EVAL_SEEDS = {"validation": 372091, "test": 842653}
MODEL_MAGIC = 0x534E4D31
BATCH_MAGIC = 0x534E4231


class Network(nn.Module):
    def __init__(self, spec, hidden):
        super().__init__()
        self.spec = spec  # schema version, observation width, action count
        self.hidden = hidden
        _, obs, actions = spec
        self.trunk = nn.Sequential(nn.Linear(obs, hidden), nn.Tanh(),
                                   nn.Linear(hidden, hidden), nn.Tanh())
        self.actor = nn.Linear(hidden, actions)
        self.value = nn.Linear(hidden, 1)

    def forward(self, obs):
        features = self.trunk(obs)
        return self.actor(features), self.value(features).squeeze(-1)

    def actor_parameters(self):
        yield from self.trunk.parameters()
        yield from self.actor.parameters()


def export(model):
    schema, obs, actions = model.spec
    data = struct.pack(">5i", MODEL_MAGIC, schema, obs, model.hidden, actions)
    data += b"".join(p.detach().cpu().numpy().astype(">f4").tobytes()
                     for p in model.actor_parameters())
    return data + hashlib.sha256(data).digest()


@torch.no_grad()
def load_actor(path):
    data = path.read_bytes()
    if len(data) < 52 or hashlib.sha256(data[:-32]).digest() != data[-32:]:
        raise ValueError("Bad model checksum or truncated model")
    magic, schema, obs, h, actions = struct.unpack_from(">5i", data)
    width = h * (obs + 1) + h * (h + 1) + actions * (h + 1)
    if (magic != MODEL_MAGIC or min(obs, h, actions) <= 0 or actions > 256
            or len(data) != 52 + 4 * width):
        raise ValueError("Invalid actor header or length")
    model = Network((schema, obs, actions), h)
    weights = np.frombuffer(data, dtype=">f4", offset=20, count=width).astype(np.float32)
    if not np.isfinite(weights).all():
        raise ValueError("Non-finite actor parameters")
    offset = 0
    for p in model.actor_parameters():
        p.copy_(torch.from_numpy(weights[offset:offset + p.numel()]).view_as(p))
        offset += p.numel()
    return model.eval()


def java_command(classpath, batch, seed, split, mode):
    return ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-cp", str(classpath),
            "baritone.pathing.neural.Batch", str(batch), str(seed), split, mode]


class Batch:
    def __init__(self, process, size, teacher, expected):
        self.process, self.size, self.teacher = process, size, teacher
        header = process.stdout.read(16)
        if len(header) != 16:
            raise EOFError("Batch exited before sending its header")
        magic, schema, obs, actions = struct.unpack("<4i", header)
        if magic != BATCH_MAGIC or obs <= 0 or not 1 <= actions <= 256:
            raise ValueError("Invalid Batch header")
        self.spec = (schema, obs, actions)
        if expected is not None and self.spec != expected:
            raise ValueError(f"Batch schema {self.spec} differs from model {expected}")
        self.read()

    def read(self):
        frame = np.empty((self.size, self.spec[1] + 4), dtype="<f4")
        if self.process.stdout.readinto(frame) != frame.nbytes:
            raise EOFError("Batch exited during state transfer")
        self.obs, self.labels, self.rewards, self.codes, self.courses = (
            frame[:, :-4], *frame[:, -4:].T)
        if self.teacher:
            if not ((self.labels >= 0) & (self.labels < self.spec[2])
                    & (self.labels == np.floor(self.labels))).all():
                raise ValueError("Invalid teacher action")
        elif not (self.labels == -1).all():
            raise ValueError("Expected a teacher-free Batch")

    def step(self, actions):
        self.process.stdin.write(actions.astype(np.uint8, copy=False).tobytes())
        self.process.stdin.flush()
        self.read()


@contextmanager
def simulator(classpath, size, seed, split, teacher, expected=None):
    cmd = java_command(classpath, size, seed, split, "teacher" if teacher else "policy")
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          start_new_session=True) as process:
        try:
            yield Batch(process, size, teacher, expected)
        finally:
            process.stdin.close()
            process.stdout.close()
            try:
                process.wait(timeout=3)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
    if process.returncode:
        raise RuntimeError(f"Batch failed with exit code {process.returncode}")


@torch.no_grad()
def evaluate(model, args, split, stop):
    # Finish one episode in each lane, even if other lanes have already reset.
    n = args.eval_episodes
    result = np.zeros(n, dtype=int)
    lengths = np.zeros(n, dtype=int)
    returns = np.zeros(n)
    with simulator(args.classpath, n, EVAL_SEEDS[split], split, False, model.spec) as env:
        courses = env.courses.astype(int)
        for _ in range(args.eval_max_ticks):
            if stop():
                return None
            logits, _ = model(torch.from_numpy(env.obs).to(args.device))
            active = result == 0
            env.step(logits.argmax(-1).cpu().numpy())
            returns[active] += env.rewards[active]
            lengths[active] += 1
            result[active] = env.codes[active]
            if result.all():
                break
        else:
            raise RuntimeError("Unfinished evaluation episodes, check --eval-max-ticks")

    def summary(mask):
        codes = result[mask]
        return dict(episodes=len(codes), success=float((codes == 1).mean()),
                    falls=int((codes == 2).sum()), timeouts=int((codes == 3).sum()),
                    off_course=int((codes == 4).sum()), return_mean=float(returns[mask].mean()),
                    length_mean=float(lengths[mask].mean()))

    return dict(split=split, **summary(slice(None)),
                by_course={str(k): summary(courses == k) for k in np.unique(courses)})


@torch.no_grad()
def collect(env, model, phase, ticks, args):
    obs, actions, logp, values, rewards, ongoing = [], [], [], [], [], []
    for _ in range(ticks):
        x = torch.from_numpy(env.obs)
        obs.append(x)
        if phase == "ppo":
            logits, value = model(x.to(args.device))
            dist = Categorical(logits=logits, validate_args=False)
            action = dist.sample()
            actions.append(action)
            logp.append(dist.log_prob(action))
            values.append(value)
            env.step(action.cpu().numpy())
            rewards.append(torch.from_numpy(env.rewards))
            ongoing.append(torch.from_numpy(env.codes == 0))
        else:
            # Store the expert label even on steps taken by the student.
            actions.append(torch.from_numpy(env.labels))
            chosen = env.labels
            if phase == "dagger":
                logits, _ = model(x.to(args.device))
                mix = torch.rand(env.size).numpy() < args.teacher_mix
                chosen = np.where(mix, env.labels, logits.argmax(-1).cpu().numpy())
            env.step(chosen)
    x = torch.stack(obs).flatten(0, 1).to(args.device)
    y = torch.stack(actions).flatten().to(args.device, dtype=torch.long)
    if phase != "ppo":
        return x, y, None

    # Generalized advantage estimates. A reset observation belongs to a new episode.
    _, next_value = model(torch.from_numpy(env.obs).to(args.device))
    rewards = torch.stack(rewards).to(args.device)
    discount = 0.99 * torch.stack(ongoing).to(args.device)
    adv = torch.empty_like(rewards)
    carry = 0
    for t in reversed(range(ticks)):
        delta = rewards[t] + discount[t] * next_value - values[t]
        carry = delta + discount[t] * 0.95 * carry
        adv[t] = carry
        next_value = values[t]
    target = adv + torch.stack(values)
    adv = (adv - adv.mean()) / (adv.std(unbiased=False) + 1e-8)
    return x, y, (torch.stack(logp).flatten(), adv.flatten(), target.flatten())


def update(model, optimizer, rollout, args):
    x, y, ppo = rollout
    total = 0
    for _ in range(args.epochs):
        for idx in torch.randperm(len(y), device=args.device).split(args.minibatch):
            logits, value = model(x[idx])
            if ppo is None:
                loss = F.cross_entropy(logits, y[idx])
            else:
                old_logp, adv, target = ppo
                dist = Categorical(logits=logits, validate_args=False)
                ratio = (dist.log_prob(y[idx]) - old_logp[idx]).exp()
                gain = torch.minimum(ratio * adv[idx], ratio.clamp(0.8, 1.2) * adv[idx])
                loss = (-gain.mean() + 0.5 * F.mse_loss(value, target[idx])
                        - 0.01 * dist.entropy().mean())
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 0.5, error_if_nonfinite=True)
            optimizer.step()
            total = total + loss.detach() * idx.numel()
    return float(total / (len(y) * args.epochs))


def save(directory, name, checkpoint, actor):
    # A killed writer must not leave a partially written checkpoint under its final name.
    for suffix in (".bin", ".pt"):
        path = directory / (name + suffix)
        tmp = path.with_suffix(suffix + ".tmp")
        if suffix == ".bin":
            tmp.write_bytes(actor)
        else:
            torch.save(checkpoint, tmp)
        tmp.replace(path)


def train(args, stop):
    started = time.monotonic()
    args.out.mkdir(parents=True, exist_ok=True)
    resume = args.command == "resume"
    saved = None
    if resume:
        saved = torch.load(args.out / "latest.pt", map_location="cpu", weights_only=True)
        vars(args).update(saved["config"])
    runtime = {"command", "out", "steps", "seconds", "device", "threads", "classpath"}
    config = {k: v for k, v in vars(args).items() if k not in runtime}
    torch.manual_seed(args.seed)
    step = initial = saved["step"] if resume else 0
    seed = saved["next_env_seed"] if resume else args.seed
    best = saved["best"] if resume else None
    best_step = saved["best_step"] if resume else None
    model = None
    spec = saved["spec"] if resume else None
    target = args.steps // args.batch * args.batch
    if target <= step:
        raise ValueError(f"--steps must allow a full batch after step {step}")
    progress_path = args.out / "progress.jsonl"
    if resume and progress_path.exists():
        # A hard kill can leave completed updates beyond the last saved model.
        with progress_path.open("r+b") as previous:
            if previous.seek(0, 2) > saved["progress_bytes"]:
                previous.truncate(saved["progress_bytes"])
    elif not resume and any((args.out / name).exists() for name in ("latest.pt", "best.pt")):
        raise FileExistsError(f"{args.out} contains a checkpoint, use resume or a new directory")

    def align(n):
        return (n + args.batch - 1) // args.batch * args.batch

    interval = align(args.eval_every)
    pretrain_end = align(args.pretrain_steps)
    ppo_start = align(args.ppo_start) if args.ppo_start is not None else target

    def log(metrics=None):
        elapsed = time.monotonic() - started
        row = dict(model=MODEL_NAME, step=step, phase=phase, loss=loss, sps=round((step - initial) / elapsed, 2),
                   elapsed=round(elapsed, 3), env_seed=seed, best_step=best_step)
        row.update(metrics or {})
        line = json.dumps(row, allow_nan=False, separators=(",", ":"))
        print(line, file=progress, flush=True)
        print(line, flush=True)

    with progress_path.open("a" if resume else "x") as progress:
        while step < target and not stop():
            phase = "ppo" if step >= ppo_start else "expert" if step < pretrain_end else "dagger"
            end = min(t for t in (target, (step // interval + 1) * interval,
                                  pretrain_end, ppo_start) if t > step)
            with simulator(args.classpath, args.batch, seed, "train", phase != "ppo", spec) as env:
                if model is None:
                    spec = env.spec
                    model = Network(spec, args.hidden).to(args.device)
                    optimizer = torch.optim.Adam(model.parameters(), lr=args.lr)
                    if resume:
                        model.load_state_dict(saved["model"])
                        optimizer.load_state_dict(saved["optimizer"])
                        torch.set_rng_state(saved["rng"])
                        if args.device == "cuda" and saved["cuda_rng"] is not None:
                            torch.cuda.set_rng_state(saved["cuda_rng"])
                        saved = None
                while step < end:
                    ticks = min(args.rollout, (end - step) // args.batch)
                    rollout = collect(env, model, phase, ticks, args)
                    loss = update(model, optimizer, rollout, args)
                    step += ticks * args.batch
                    if step == end or stop():
                        break
                    log()

            # Java does not serialize live episodes. Every checkpoint starts a fresh
            # training segment, including when this process continues immediately.
            metrics = None if stop() else evaluate(model, args, "validation", stop)
            improved = False
            if metrics is not None:
                score = (metrics["success"], -metrics["falls"], metrics["return_mean"])
                improved = best is None or score > best
                if improved:
                    best, best_step = score, step
            next_seed = (args.seed + step) % (1 << 63)
            log(metrics)
            checkpoint = dict(name=MODEL_NAME, config=config, step=step, next_env_seed=next_seed,
                              progress_bytes=progress.tell(),
                              best=best, best_step=best_step, spec=spec, model=model.state_dict(),
                              optimizer=optimizer.state_dict(), rng=torch.get_rng_state(),
                              cuda_rng=torch.cuda.get_rng_state() if args.device == "cuda" else None)
            actor = export(model)
            if improved:
                save(args.out, "best", checkpoint, actor)
            save(args.out, "latest", checkpoint, actor)
            seed = next_seed


def positive(value):
    n = int(value)
    if n <= 0:
        raise argparse.ArgumentTypeError("expected a positive integer")
    return n


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    new = commands.add_parser("train", help="start a new run")
    resume = commands.add_parser("resume", help="continue latest.pt in a run directory")
    evaluate_cmd = commands.add_parser("eval", help="evaluate an exported actor without a teacher")
    verify = commands.add_parser("verify", help="write deterministic observation/logit pairs")
    for cmd in (new, resume, evaluate_cmd):
        cmd.add_argument("--classpath", default=str(CLASSES))
        cmd.add_argument("--device", choices=("cpu", "cuda"), default="cpu")
        cmd.add_argument("--threads", type=positive, default=1)
    for cmd in (new, resume):
        cmd.add_argument("--out", type=Path, required=True)
        cmd.add_argument("--steps", type=positive, required=True, help="total training transitions")
        cmd.add_argument("--seconds", type=positive, help="wall time budget for this invocation")
    for cmd in (new, evaluate_cmd):
        cmd.add_argument("--eval-episodes", type=positive, default=128)
        cmd.add_argument("--eval-max-ticks", type=positive, default=4096)
    for cmd in (evaluate_cmd, verify):
        cmd.add_argument("--model", type=Path, required=True)
    new.add_argument("--seed", type=int, default=1)
    new.add_argument("--batch", type=positive, default=256)
    new.add_argument("--hidden", type=positive, default=128)
    new.add_argument("--rollout", type=positive, default=32, help="ticks per update")
    new.add_argument("--minibatch", type=positive, default=1024)
    new.add_argument("--epochs", type=positive, default=2)
    new.add_argument("--lr", type=float, default=0.0003)
    new.add_argument("--pretrain-steps", type=int, default=131072)
    new.add_argument("--teacher-mix", type=float, default=0.1)
    new.add_argument("--ppo-start", type=int, help="first transition for optional PPO")
    new.add_argument("--eval-every", type=positive, default=131072)
    evaluate_cmd.add_argument("--split", choices=EVAL_SEEDS, default="validation")
    evaluate_cmd.add_argument("--min-success", type=float, default=0.0)
    verify.add_argument("--samples", type=positive, default=16)
    verify.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)
    if args.command == "train":
        if args.pretrain_steps < 0 or (args.ppo_start is not None
                                      and args.ppo_start < args.pretrain_steps):
            parser.error("require 0 <= --pretrain-steps <= --ppo-start")
        if not 0 <= args.teacher_mix <= 1 or not 0 < args.lr < float("inf"):
            parser.error("require --teacher-mix in [0, 1] and positive finite --lr")
        if not 0 <= args.seed < 1 << 63:
            parser.error("--seed must be a nonnegative signed 64-bit integer")
    if args.command == "eval" and not 0 <= args.min_success <= 1:
        parser.error("--min-success must be in [0, 1]")
    return args


def main(argv=None):
    args = parse_args(argv)
    torch.set_num_threads(getattr(args, "threads", 1))
    if args.command == "verify":
        model = load_actor(args.model)
        obs = np.random.default_rng(0).uniform(-1, 1, (args.samples, model.spec[1])).astype("f4")
        with torch.no_grad():
            logits, _ = model(torch.from_numpy(obs))
        np.savetxt(args.out, np.column_stack((obs, logits.numpy())), fmt="%.9g")
    elif args.command == "eval":
        model = load_actor(args.model).to(args.device)
        metrics = evaluate(model, args, args.split, lambda: False)
        print(json.dumps(metrics, allow_nan=False))
        return int(metrics["success"] < args.min_success)
    else:
        deadline = time.monotonic() + (args.seconds or float("inf"))
        stopping = False

        def request_stop(*_):
            nonlocal stopping
            stopping = True

        signal.signal(signal.SIGINT, request_stop)
        signal.signal(signal.SIGTERM, request_stop)
        train(args, lambda: stopping or time.monotonic() >= deadline)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
