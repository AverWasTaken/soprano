"""Train Cadence-1 against Soprano's standalone Java movement simulator."""

import argparse
import copy
from contextlib import contextmanager
import hashlib
import io
import json
from pathlib import Path
import shutil
import signal
import struct
import subprocess
from tempfile import TemporaryDirectory
import time

import numpy as np
import torch
from torch import nn
from torch.distributions import Categorical
from torch.nn import functional as F


CLASSES = Path(__file__).resolve().parent / "build/classes"
MODEL_NAME = "Cadence-1"
EVAL_SEEDS = {prefix+split: seed for prefix in ("", "challenge_", "cave_")
              for split, seed in (("validation", 372091), ("test", 842653))}
EVAL_SEEDS["cave_audit"] = 493127
EVAL_SEEDS["cave_reserve"] = 632873
EVAL_SEEDS["runway_validation"] = 410078
EVAL_SEEDS["runway_test"] = 501289
MODEL_MAGIC = 0x534E4D31
RESIDUAL_MAGIC = 0x534E4D32
BATCH_MAGIC = 0x534E4231


class ResidualBlock(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.first = nn.Linear(width, width)
        self.second = nn.Linear(width, width)

    def forward(self, x):
        return x + 0.5 * self.second(self.first(x).tanh()).tanh()


class Network(nn.Module):
    def __init__(self, spec, hidden, blocks=0):
        super().__init__()
        self.spec = spec  # schema version, observation width, action count
        self.hidden = hidden
        self.blocks = blocks
        _, obs, actions = spec
        layers = [nn.Linear(obs, hidden), nn.Tanh()]
        if blocks:
            layers.extend(ResidualBlock(hidden) for _ in range(blocks))
        else:
            layers.extend([nn.Linear(hidden, hidden), nn.Tanh()])
        self.trunk = nn.Sequential(*layers)
        self.actor = nn.Linear(hidden, actions)
        self.value = nn.Linear(hidden, 1)

    def forward(self, obs):
        features = self.trunk(obs)
        return self.actor(features).float(), self.value(features).squeeze(-1).float()

    def actor_parameters(self):
        yield from self.trunk.parameters()
        yield from self.actor.parameters()

    def actor_size(self):
        return sum(p.numel() for p in self.actor_parameters())


def write_actor(model, stream):
    """Stream a checksummed float32 actor with bounded working memory."""
    schema, obs, actions = model.spec
    if model.blocks:
        header = struct.pack(">6i", RESIDUAL_MAGIC, schema, obs, model.hidden, actions, model.blocks)
    else:
        header = struct.pack(">5i", MODEL_MAGIC, schema, obs, model.hidden, actions)
    stream.write(header)
    digest = hashlib.sha256(header)
    for p in model.actor_parameters():
        for part in p.detach().flatten().split(1024 * 1024):
            data = part.cpu().numpy().astype(">f4")
            if not np.isfinite(data).all():
                raise ValueError("Non-finite actor parameters")
            digest.update(data)
            stream.write(data)
    stream.write(digest.digest())


def export(model):
    data = io.BytesIO()
    write_actor(model, data)
    return data.getvalue()


@torch.no_grad()
def load_actor(path):
    path = Path(path)
    with path.open("rb") as stream:
        header = stream.read(20)
        if len(header) != 20:
            raise ValueError("Truncated actor")
        magic, schema, obs, h, actions = struct.unpack(">5i", header)
        blocks = 0
        if magic == RESIDUAL_MAGIC:
            header += stream.read(4)
            if len(header) != 24:
                raise ValueError("Truncated residual header")
            blocks, = struct.unpack_from(">i", header, 20)
            if not 1 <= blocks <= 4:
                raise ValueError("Invalid residual depth")
        elif magic != MODEL_MAGIC:
            raise ValueError("Invalid actor magic")
        width = h * (obs + 1) + (2 * blocks or 1) * h * (h + 1) + actions * (h + 1)
        if (min(obs, h, actions) <= 0 or actions > 512 or obs > 4096 or h > (4096 if blocks else 2048)
                or path.stat().st_size != len(header) + 32 + 4 * width):
            raise ValueError("Invalid actor header or length")
        model = Network((schema, obs, actions), h, blocks)
        digest = hashlib.sha256(header)
        for p in model.actor_parameters():
            for part in p.flatten().split(1024 * 1024):
                data = stream.read(part.numel() * 4)
                digest.update(data)
                a = np.frombuffer(data, dtype=">f4").astype(np.float32)
                if not np.isfinite(a).all():
                    raise ValueError("Non-finite actor parameters")
                part.copy_(torch.from_numpy(a))
        if digest.digest() != stream.read(32) or stream.read(1):
            raise ValueError("Bad model checksum or truncated model")
    return model.eval()


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def java_command(classpath, batch, seed, split, mode):
    return ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-cp", str(classpath),
            "baritone.pathing.neural.Batch", str(batch), str(seed), split, mode]


class Batch:
    def __init__(self, process, size, teacher, expected, lookahead=False):
        self.process, self.size, self.teacher = process, size, teacher
        self.lookahead = lookahead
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
        if self.teacher or self.lookahead:
            if not ((self.labels >= 0) & (self.labels < self.spec[2])
                    & (self.labels == np.floor(self.labels))).all():
                raise ValueError("Invalid teacher action")
        elif not (self.labels == -1).all():
            raise ValueError("Expected a teacher-free Batch")

    def step(self, actions):
        if actions.size != self.size * (2 if self.lookahead else 1):
            raise ValueError("Wrong number of actions in batch")
        self.process.stdin.write(actions.astype(np.uint8, copy=False).tobytes())
        self.process.stdin.flush()
        self.read()


@contextmanager
def simulator(classpath, size, seed, split, teacher, expected=None, offset=0, report=None, *,
              lookahead=False, runways=False):
    mode = "teacher" if teacher else "policy"
    if lookahead or runways:
        if split != "mixed_caves" or teacher or report:
            raise ValueError("Launch training requires mixed_caves and a frozen actor")
        mode = "lookahead" if lookahead else "runways"
    cmd = java_command(classpath, size, seed, split, mode)
    if offset or report is not None:
        cmd.append(str(offset))
    if report is not None:
        cmd.append(str(report))
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          start_new_session=True) as process:
        try:
            yield Batch(process, size, teacher, expected, lookahead)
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
def evaluate(model, args, split, stop, episodes=None, reports=None):
    # Finish one episode in each lane, even if other lanes have already reset.
    n = episodes if episodes is not None else args.eval_episodes
    result = np.zeros(n, dtype=int)
    lengths = np.zeros(n, dtype=int)
    returns = np.zeros(n)
    courses = np.empty(n, dtype=int)
    for offset in range(0, n, 2000):
        size = min(2000, n - offset)
        rows = slice(offset, offset + size)
        report = reports / f"{offset:08d}.tsv" if reports is not None else None
        with simulator(args.classpath, size, EVAL_SEEDS[split], split, False, model.spec, offset, report) as env:
            courses[rows] = env.courses
            actions = np.zeros(size, dtype=np.uint8)
            for _ in range(args.eval_max_ticks):
                if stop():
                    return None
                active = result[rows] == 0
                if report is None:
                    logits, _ = model(torch.from_numpy(env.obs).to(args.device))
                    env.step(logits.argmax(-1).cpu().numpy())
                else:
                    # Scored lanes finish once. Avoid running a large network
                    # on thousands of inactive observations for every late tick.
                    logits, _ = model(torch.from_numpy(env.obs[active]).to(args.device))
                    actions[active] = logits.argmax(-1).cpu().numpy()
                    env.step(actions)
                returns[rows][active] += env.rewards[active]
                lengths[rows][active] += 1
                result[rows][active] = env.codes[active]
                if result[rows].all():
                    break
            else:
                raise RuntimeError("Unfinished evaluation episodes, check --eval-max-ticks")

    def summary(mask):
        codes = result[mask]
        return dict(episodes=len(codes), success=float((codes == 1).mean()),
                    falls=int((codes == 2).sum()), timeouts=int((codes == 3).sum()),
                    off_course=int((codes == 4).sum()), return_mean=float(returns[mask].mean()),
                    length_mean=float(lengths[mask].mean()))

    # Save coordinates for deterministic replay. Keep a bad early checkpoint
    # from adding thousands of lines of failures to the training log.
    failures = [dict(lane=int(i), course=int(courses[i]), ticks=int(lengths[i]),
                     result={2: "fall", 3: "timeout", 4: "off_course"}[int(result[i])])
                for i in np.flatnonzero(result != 1)[:32]]
    return dict(split=split, failures=failures, **summary(slice(None)),
                by_course={str(k): summary(courses == k) for k in np.unique(courses)})


def evaluate_details(model, args):
    """Preserve lane order and keep incomplete reports out of the final output."""
    target = args.details
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists():
        raise FileExistsError(f"Choose a new path for the report: {target}")
    with TemporaryDirectory(dir=target.parent) as tmp:
        folder = Path(tmp)
        metrics = evaluate(model, args, args.split, lambda: False, reports=folder)
        combined = folder / "combined"
        count = 0
        with combined.open("w", encoding="utf-8") as out:
            for path in sorted(folder.glob("*.tsv")):
                with path.open(encoding="utf-8") as stream:
                    header = next(stream)
                    if count == 0:
                        out.write(header)
                    for row in stream:
                        if int(row.split("\t", 1)[0]) != count:
                            raise ValueError("Lane report is out of order")
                        out.write(row)
                        count += 1
        if count != metrics["episodes"]:
            raise ValueError("Incomplete lane report")
        combined.replace(target)
    return metrics


def validate(model, args, stop):
    if args.curriculum not in ("mixed", "mixed_caves"):
        split = args.curriculum.removesuffix("train") + "validation"
        return evaluate(model, args, split, stop)
    # Equal weight per set, independent of its number of families.
    splits = [("base", "validation"), ("challenge", "challenge_validation")]
    if args.curriculum == "mixed_caves":
        splits.append(("cave", "cave_validation"))
    scores = []
    metrics = dict(split=args.curriculum+"_validation", by_course={}, failures=[])
    for name, split in splits:
        score = evaluate(model, args, split, stop, args.eval_episodes // len(splits))
        if score is None:
            return None
        if metrics["by_course"].keys() & score["by_course"].keys():
            raise ValueError("Overlapping evaluation course IDs")
        metrics[name+"_success"] = score["success"]
        metrics["by_course"].update(score["by_course"])
        metrics["failures"].extend(score["failures"])
        scores.append(score)
    for key in ("success", "return_mean", "length_mean"):
        metrics[key] = sum(s[key] for s in scores) / len(scores)
    for key in ("episodes", "falls", "timeouts", "off_course"):
        metrics[key] = sum(s[key] for s in scores)
    return metrics


def precision(args):
    # Accumulate losses, PPO values and probabilities in float32. Final
    # validation always uses the actual exported float32 policy.
    return torch.autocast("cuda", dtype=torch.bfloat16, enabled=args.device == "cuda" and args.bf16)


@torch.no_grad()
def distill_rollout(env, model, teacher, phase, ticks, args):
    if env.teacher:
        raise ValueError("Distillation must run without scripted expert labels")
    frames, targets, feedback = [], [], []
    # Always ask the frozen teacher about the state actually visited. After
    # pretraining, most states result from the student's own actions.
    with precision(args):
        for _ in range(ticks):
            x = torch.from_numpy(env.obs).to(args.device)
            scores = teacher(x)[0]
            frames.append(x)
            targets.append(scores)
            proposal = scores.argmax(-1)
            # In lookahead mode the second vector can ask Java to apply
            # the improved label. Otherwise send the actual student action.
            chosen = torch.full_like(proposal, 255) if env.lookahead else proposal
            if phase == "dagger":
                proposed = model(x)[0].argmax(-1)
                use_teacher = torch.rand(env.size, device=x.device) < args.teacher_mix
                chosen = torch.where(use_teacher, chosen, proposed)
                if args.explore:
                    perturb = torch.rand(env.size, device=x.device) < args.explore
                    chosen = torch.where(perturb, torch.randint(env.spec[2], (env.size,), device=x.device), chosen)
            if env.lookahead:
                env.step(torch.stack((proposal, chosen)).cpu().numpy())
                # Feedback belongs to x, even if this action ended the episode.
                feedback.append(np.stack((env.labels, env.rewards), 1))
            else:
                env.step(chosen.cpu().numpy())
    y = torch.cat(targets)
    if env.lookahead:
        y = (y, torch.from_numpy(np.concatenate(feedback)).to(args.device))
    return torch.cat(frames), y, None


def timing_loss(logits, reference, feedback, args):
    """Promote improvements while preserving close decisions elsewhere."""
    choices, gains = feedback[:, 0].long(), feedback[:, 1]
    changed = gains > 0
    best, top = reference.topk(2, dim=1)
    margin = 2 + .6 * gains.clamp_max(3)
    adjusted = reference.scatter(1, choices[:, None], (best[:, 0] + margin)[:, None])
    target = torch.where(changed[:, None], adjusted, reference)
    temperature = args.temperature
    kd = F.kl_div((logits / temperature).log_softmax(-1), (target / temperature).softmax(-1),
                  reduction="none").sum(1) * temperature ** 2
    hard = F.cross_entropy(logits, choices, reduction="none")
    improve = args.lookahead_weight * (args.distill_weight * kd + (1 - args.distill_weight) * hard)
    # Keep a fraction of the original lead over the runner-up. The loss
    # vanishes at the original scores on unchanged states.
    winner = top[:, :1]
    gap = (best[:, 0] - best[:, 1]).clamp_max(2)
    other = logits.scatter(1, winner, -torch.inf).amax(1)
    preserve = F.relu(other - logits.gather(1, winner).flatten() + .75 * gap).square()
    return torch.where(changed, improve, kd + .45 * preserve).mean()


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
                if args.explore:
                    # Perturb the trajectory, never the target. Teach recovery
                    # from a missed key or late action on subsequent ticks.
                    perturb = torch.rand(env.size).numpy() < args.explore
                    chosen = np.where(perturb, torch.randint(env.spec[2], (env.size,)).numpy(), chosen)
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


def update(model, optimizer, rollout, args, anchor=None):
    x, y, ppo = rollout
    reference = None
    soft = None
    feedback = None
    if isinstance(y, tuple):
        y, feedback = y
    elif y.ndim == 2:
        soft = (y / args.temperature).softmax(-1)
        y = y.argmax(-1)
    if ppo is not None and anchor is not None:
        with torch.no_grad(), precision(args):
            reference = torch.cat([anchor(chunk)[0].softmax(-1) for chunk in x.split(args.minibatch)])
    total = 0
    for _ in range(args.epochs):
        for idx in torch.randperm(len(y), device=args.device).split(args.minibatch):
            with precision(args):
                logits, value = model(x[idx])
            if feedback is not None:
                loss = timing_loss(logits, y[idx], feedback[idx], args)
            elif ppo is None:
                loss = F.cross_entropy(logits, y[idx])
                if soft is not None:
                    # Match the relative probability of alternatives as well
                    # as the best action. T² keeps gradient scales comparable.
                    temp = args.temperature
                    kd = F.kl_div((logits/temp).log_softmax(-1), soft[idx], reduction="batchmean")
                    loss = (1 - args.distill_weight) * loss + args.distill_weight * temp**2 * kd
            else:
                old_logp, adv, target = ppo
                dist = Categorical(logits=logits, validate_args=False)
                ratio = (dist.log_prob(y[idx]) - old_logp[idx]).exp()
                gain = torch.minimum(ratio * adv[idx], ratio.clamp(0.8, 1.2) * adv[idx])
                loss = (-gain.mean() + 0.5 * F.mse_loss(value, target[idx])
                        - 0.01 * dist.entropy().mean())
                if reference is not None:
                    loss = loss + args.ppo_anchor * F.kl_div(logits.log_softmax(-1), reference[idx],
                                                            reduction="batchmean")
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 0.5, error_if_nonfinite=True)
            optimizer.step()
            total = total + loss.detach() * idx.numel()
    return float(total / (len(y) * args.epochs))


def save(directory, name, checkpoint, model):
    # A killed writer must not leave a partially written checkpoint under its final name.
    for suffix in (".bin", ".pt"):
        path = directory / (name + suffix)
        tmp = path.with_suffix(suffix + ".tmp")
        if suffix == ".bin":
            with tmp.open("wb") as stream:
                write_actor(model, stream)
        else:
            torch.save(checkpoint, tmp)
        tmp.replace(path)


def snapshot(directory, name, suffixes):
    # A snapshot is immutable. Updating latest replaces its file, leaving
    # the old best reachable. Avoid serializing gigabyte checkpoints twice.
    for suffix in suffixes:
        src = directory / ("latest" + suffix)
        dst = directory / (name + suffix)
        tmp = dst.with_suffix(suffix + ".tmp")
        tmp.unlink(missing_ok=True)
        try:
            tmp.hardlink_to(src)
        except OSError:
            shutil.copyfile(src, tmp)
        tmp.replace(dst)


def train(args, stop):
    started = time.monotonic()
    args.out.mkdir(parents=True, exist_ok=True)
    resume = args.command == "resume"
    saved = None
    if resume:
        saved = torch.load(args.out / "latest.pt", map_location="cpu", weights_only=True)
        vars(args).update(saved["config"])
        for key, default in dict(explore=0., ppo_anchor=0., ppo_lr=0., blocks=0, curriculum="train",
                                 bf16=False, warmup_steps=0, temperature=2., distill_weight=0.75,
                                 teacher_sha256=None, init_sha256=None, keep_actors=False,
                                 lookahead=False, runways=False, lookahead_weight=2.5).items():
            vars(args).setdefault(key, default)
    elif any((args.out / name).exists() for name in ("latest.pt", "best.pt", "progress.jsonl")):
        raise FileExistsError(f"{args.out} contains a training run, use resume or a new directory")
    else:
        args.teacher_sha256 = sha256_file(args.distill) if args.distill else None
        args.init_sha256 = sha256_file(args.init_actor) if args.init_actor else None
    if args.device == "cuda" and args.bf16 and not torch.cuda.is_bf16_supported():
        raise RuntimeError("This GPU does not support bfloat16")
    runtime = {"command", "out", "steps", "seconds", "device", "threads", "classpath", "distill", "init_actor"}
    config = {k: v for k, v in vars(args).items() if k not in runtime}
    teacher = None
    if args.teacher_sha256:
        source = args.out / "teacher.bin"
        if not resume and args.distill.resolve() != source.resolve():
            if source.exists() and sha256_file(source) != args.teacher_sha256:
                raise FileExistsError(f"Unrelated teacher already exists at {source}")
            if not source.exists():
                tmp = source.with_suffix(".tmp")
                shutil.copyfile(args.distill, tmp)
                tmp.replace(source)
        if sha256_file(source) != args.teacher_sha256:
            raise ValueError("Distillation teacher changed since training began")
        teacher = load_actor(source).to(args.device).requires_grad_(False)
    torch.manual_seed(args.seed)
    step = initial = saved["step"] if resume else 0
    seed = saved["next_env_seed"] if resume else args.seed
    best = saved["best"] if resume else None
    best_step = saved["best_step"] if resume else None
    model = None
    anchor = None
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

    def align(n):
        return (n + args.batch - 1) // args.batch * args.batch

    interval = align(args.eval_every)
    pretrain_end = align(args.pretrain_steps)
    ppo_start = align(args.ppo_start) if args.ppo_start is not None else target

    def log(metrics=None):
        elapsed = time.monotonic() - started
        label = "distill_" + phase if teacher is not None and phase != "ppo" else phase
        row = dict(model=MODEL_NAME, step=step, phase=label, loss=loss,
                   hidden=model.hidden, blocks=model.blocks, parameters=model.actor_size(),
                   lr=optimizer.param_groups[0]["lr"], device=args.device,
                   sps=round((step - initial) / elapsed, 2),
                   elapsed=round(elapsed, 3), env_seed=seed, best_step=best_step)
        if args.lookahead and phase != "ppo":
            row["phase"] = "lookahead_" + phase
            row["changed_labels"] = int((rollout[1][1][:, 1] > 0).sum())
        row.update(metrics or {})
        line = json.dumps(row, allow_nan=False, separators=(",", ":"))
        print(line, file=progress, flush=True)
        print(line, flush=True)

    with progress_path.open("a" if resume else "x") as progress:
        while step < target and not stop():
            phase = "ppo" if step >= ppo_start else "expert" if step < pretrain_end else "dagger"
            end = min(t for t in (target, (step // interval + 1) * interval,
                                  pretrain_end, ppo_start) if t > step)
            labels = phase != "ppo" and teacher is None
            with simulator(args.classpath, args.batch, seed, args.curriculum, labels, spec,
                           lookahead=args.lookahead and phase != "ppo",
                           runways=args.runways and phase != "ppo") as env:
                if model is None:
                    spec = env.spec
                    if teacher is not None and teacher.spec != spec:
                        raise ValueError("Teacher observation or action schema does not match simulator")
                    if not resume and args.init_actor:
                        model = load_actor(args.init_actor).train()
                        if (model.spec, model.hidden, model.blocks) != (spec, args.hidden, args.blocks):
                            raise ValueError("Initial actor does not match requested model")
                    else:
                        model = Network(spec, args.hidden, args.blocks)
                    model.to(args.device)
                    optimizer = torch.optim.Adam(model.parameters(), lr=args.lr,
                                                 fused=True if args.device == "cuda" else None)
                    if resume:
                        model.load_state_dict(saved["model"])
                        optimizer.load_state_dict(saved["optimizer"])
                        for group in optimizer.param_groups:
                            group["fused"] = True if args.device == "cuda" else None
                        if saved.get("anchor") is not None:
                            anchor = copy.deepcopy(model).eval().requires_grad_(False)
                            anchor.load_state_dict(saved["anchor"])
                        torch.set_rng_state(saved["rng"])
                        if args.device == "cuda" and saved["cuda_rng"] is not None:
                            torch.cuda.set_rng_state(saved["cuda_rng"])
                        saved = None
                if phase == "ppo":
                    if args.ppo_anchor and anchor is None:
                        anchor = copy.deepcopy(model).eval().requires_grad_(False)
                while step < end:
                    ticks = min(args.rollout, (end - step) // args.batch)
                    rate = (args.ppo_lr or args.lr) if phase == "ppo" else args.lr
                    if args.warmup_steps:
                        rate *= min(1., (step + ticks * args.batch) / args.warmup_steps)
                    for group in optimizer.param_groups:
                        group["lr"] = rate
                    if teacher is not None and phase != "ppo":
                        rollout = distill_rollout(env, model, teacher, phase, ticks, args)
                    else:
                        with precision(args):
                            rollout = collect(env, model, phase, ticks, args)
                    loss = update(model, optimizer, rollout, args, anchor)
                    step += ticks * args.batch
                    if step == end or stop():
                        break
                    log()

            # Java does not serialize live episodes. Every checkpoint starts a fresh
            # training segment, including when this process continues immediately.
            metrics = None if stop() else validate(model, args, stop)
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
                              anchor=anchor.state_dict() if anchor is not None else None,
                              cuda_rng=torch.cuda.get_rng_state() if args.device == "cuda" else None)
            save(args.out, "latest", checkpoint, model)
            if improved:
                snapshot(args.out, "best", (".bin", ".pt"))
            if args.keep_actors and metrics is not None:
                (args.out / "candidates").mkdir(exist_ok=True)
                snapshot(args.out, f"candidates/{step}", (".bin",))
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
        cmd.add_argument("--eval-episodes", type=positive, default=None)
        cmd.add_argument("--eval-max-ticks", type=positive, default=4096)
    for cmd in (evaluate_cmd, verify):
        cmd.add_argument("--model", type=Path, required=True)
    new.add_argument("--seed", type=int, default=1)
    new.add_argument("--keep-actors", action="store_true",
                     help="retain an immutable candidates/STEP.bin for every validation")
    new.add_argument("--batch", type=positive, default=256)
    new.add_argument("--hidden", type=positive, default=128)
    new.add_argument("--blocks", type=int, choices=range(5), default=0,
                     help="0 for the original two-layer model, 1..4 for residual blocks")
    new.add_argument("--bf16", action="store_true", help="use bfloat16 for CUDA training and rollouts")
    new.add_argument("--curriculum", choices=("train", "challenge_train", "mixed", "cave_train", "mixed_caves"),
                     default="train")
    new.add_argument("--init-actor", type=Path, help="initialize from actor weights with the same architecture")
    new.add_argument("--warmup-steps", type=int, default=0, help="transitions for linear learning rate warmup")
    new.add_argument("--distill", type=Path, help="use a frozen teacher actor in place of the scripted expert")
    new.add_argument("--lookahead", action="store_true",
                     help="compare launch timings in training, including longer approaches")
    new.add_argument("--lookahead-weight", type=float, default=2.5, help="loss weight on improved actions")
    new.add_argument("--runways", action="store_true", help="include longer approaches in ordinary distillation")
    new.add_argument("--temperature", type=float, default=2.0, help="soft target temperature")
    new.add_argument("--distill-weight", type=float, default=0.75, help="weight of soft vs greedy teacher targets")
    new.add_argument("--rollout", type=positive, default=32, help="ticks per update")
    new.add_argument("--minibatch", type=positive, default=1024)
    new.add_argument("--epochs", type=positive, default=2)
    new.add_argument("--lr", type=float, default=0.0003)
    new.add_argument("--pretrain-steps", type=int, default=131072)
    new.add_argument("--teacher-mix", type=float, default=0.1)
    new.add_argument("--explore", type=float, default=0.0, help="random action rate in DAgger")
    new.add_argument("--ppo-start", type=int, help="first transition for optional PPO")
    new.add_argument("--ppo-lr", type=float, default=0.0, help="PPO learning rate, zero keeps --lr")
    new.add_argument("--ppo-anchor", type=float, default=0.0, help="KL penalty to the pre-PPO policy")
    new.add_argument("--eval-every", type=positive, default=131072)
    evaluate_cmd.add_argument("--split", choices=EVAL_SEEDS, default="validation")
    evaluate_cmd.add_argument("--details", type=Path, help="write one TSV row per finished lane")
    evaluate_cmd.add_argument("--min-success", type=float, default=0.0)
    verify.add_argument("--samples", type=positive, default=16)
    verify.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)
    if args.command in ("train", "eval") and args.eval_episodes is None:
        args.eval_episodes = 192 if getattr(args, "curriculum", None) == "mixed_caves" else 128
    if args.command == "train":
        if (args.lookahead or args.runways) and (not args.distill or args.curriculum != "mixed_caves"):
            parser.error("--lookahead and --runways require --distill and --curriculum mixed_caves")
        if not 0 < args.lookahead_weight < float("inf"):
            parser.error("require a positive finite lookahead weight")
        if args.batch > 2048 or args.hidden > (4096 if args.blocks else 2048):
            parser.error("maximum batch is 2048, maximum width is 2048 or 4096 with residual blocks")
        if args.warmup_steps < 0 or not 0 < args.temperature < float("inf") or not 0 <= args.distill_weight <= 1:
            parser.error("require nonnegative warmup, positive temperature and distill weight in [0,1]")
        if args.curriculum == "mixed" and args.eval_episodes % 2:
            parser.error("mixed curriculum needs an even validation episode count")
        if args.curriculum == "mixed_caves" and args.eval_episodes % 3:
            parser.error("mixed_caves needs a validation episode count divisible by three")
        if args.pretrain_steps < 0 or (args.ppo_start is not None
                                      and args.ppo_start < args.pretrain_steps):
            parser.error("require 0 <= --pretrain-steps <= --ppo-start")
        if not 0 <= args.teacher_mix <= 1 or not 0 < args.lr < float("inf"):
            parser.error("require --teacher-mix in [0, 1] and positive finite --lr")
        if not 0 <= args.explore <= 1 or not 0 <= args.ppo_anchor < float("inf") or not 0 <= args.ppo_lr < float("inf"):
            parser.error("require --explore in [0, 1] and finite nonnegative PPO options")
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
        metrics = (evaluate_details(model, args) if args.details
                   else evaluate(model, args, args.split, lambda: False))
        if args.details:
            metrics["actor_sha256"] = sha256_file(args.model)
            metrics["seed"] = EVAL_SEEDS[args.split]
            if Path(args.classpath).is_file():
                metrics["simulator_sha256"] = sha256_file(Path(args.classpath))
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
