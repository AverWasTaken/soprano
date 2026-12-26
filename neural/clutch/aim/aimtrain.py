"""Train a CAT1 catch policy for the client that spends a tick aiming before each placement.

usage: aimtrain.py OUT.bin [--seed N] [--rounds N] [--scratch]
cpu only, one thread. reads the lab's simulator and the original weights, writes OUT.bin and nothing else.
"""

import argparse
import os
import sys
import time

for k in ("OMP_NUM_THREADS", "MKL_NUM_THREADS", "OPENBLAS_NUM_THREADS"):
    os.environ[k] = "1"
os.environ["CUDA_VISIBLE_DEVICES"] = ""
sys.dont_write_bytecode = True
from pathlib import Path

import motion as g
import numpy as np

BASELINE = Path(__file__).resolve().with_name("Catch-base.bin")
# being this close (blocks) to a line where the guard or the landing doesn't care anyway isn't worth a neuron
SLACK = 0.003
# same for braking when the landing was fine. kept thinner because that one shows up as the bot moving for nothing
HAIR = float(os.environ.get("HAIR", ".0006"))


def wide(size, seed):
    """client takeover starts mixed with train.py's wider launches (over the lip, drifting inwards, click on cooldown)"""
    rng = np.random.default_rng(seed)
    x, y, vx, vy, left, delay, hidden = g.starts(size, seed + 1, False)
    far = rng.random(size) < 0.35
    x[far] = rng.uniform(-0.55, 0.85, far.sum())
    vx[far] = rng.uniform(-0.10, 0.65, far.sum())
    delay = np.where(rng.random(size) < 0.7, 4, rng.integers(4, 8, size))
    hidden = rng.integers(0, 4, size) * (rng.random(size) < 0.25)
    cd = rng.integers(0, 4, size) * (rng.random(size) < 0.15)
    deny = rng.random(size) < 0.1
    return x, y, vx, vy, left, delay, hidden, cd, deny


def states(start, policy=None):
    """every airborne state seen while the teacher (or the learner) flies"""
    x, y, vx, vy, left, delay, hidden, cd, deny = (s.copy() for s in start)
    built = np.zeros_like(left)
    aimed = np.zeros(len(x), bool)
    active = ~aimed
    out = []
    for t in g.T:
        i = np.flatnonzero(active)
        if not len(i):
            break
        p = i[aimed[i]]
        cd[p] = delay[p]
        ok = p[~deny[p]]
        built[ok] += 1
        left[ok] -= 1
        deny[p] = False
        cd[i] = np.maximum(cd[i] - 1, 0)
        d = x[i] - built[i]
        ray = (t >= hidden[i]) & (cd[i] == 0) & (left[i] > 0) & g.visible(d + vx[i] - g.BRAKE, y[i] + vy[i])
        s = (d, y[i], vx[i], vy[i], built[i], left[i], cd[i], delay[i], ray)
        out.append([a.copy() for a in s])
        inp, lab, _ = label(*s)
        act = lab if policy is None else policy(inp)
        act = np.where((act == 2) & veto(s), 1, act)
        aimed[i] = act == 2
        vx[i] -= g.BRAKE * (act != 0)
        y[i] += vy[i]
        active[i[y[i] <= 0]] = False
        x[i] += vx[i]
        vx[i] *= g.AIR
        vy[i] = (vy[i] - 0.08) * 0.98
    return [np.concatenate(c) for c in zip(*out)]


def veto(s):
    d, y, vx, vy, built, left, cd, delay, ray = s
    n, coast, stop, *_ = g.forecast(d, y, vx, vy)
    return ~ray | (stop < 0) | (stop >= left) | ((stop >= 1) & (n <= delay))


def label(d, y, vx, vy, built, left, cd, delay, ray):
    n, coast, stop, xs, ys = g.forecast(d, y, vx, vy)
    second = ((g.T > delay[:, None]) & (g.T <= n[:, None]) & g.visible(xs - 1, ys)).any(1)
    want = (stop >= 0) & (stop < left) & ((stop < 1) | second)
    lab = np.where(ray & want, 2, (coast >= 0).astype(int))
    allow = np.zeros((len(d), 3), bool)
    allow[np.arange(len(d)), lab] = True
    # a hair of extra braking on a landing that was fine is free, letting go a hair early is five blocks down
    allow[(coast < 0) & (coast > -HAIR), 1] = True
    # the spending guard eats these clicks and brakes instead
    eaten = (
        ray
        & (lab == 1)
        & (
            (stop < 0) & (stop > -SLACK)
            | (stop >= left) & (stop < left + SLACK)
            | (stop >= 1) & (n <= delay) & ((stop < 1 + SLACK) | (delay > 4))
        )
    )
    allow[eaten, 2] = True
    return g.features(d, y, vx, vy, built, left, cd, ray, n, coast, stop), lab, allow


def crowd(s, rng, sigma):
    """slide states sideways until one of the four lines that matter goes through them"""
    s = [a.copy() for a in s]
    d, y, vx, vy, built, left, cd, delay, ray = s
    n, coast, stop, *_ = g.forecast(d, y, vx, vy)
    k = rng.choice(4, len(d), p=[0.4, 0.25, 0.25, 0.1])
    gap = np.where(k == 0, coast, stop - (k - 1))
    to = d - gap + rng.normal(0, 1, len(d)) * rng.choice(sigma, len(d))
    use = (to > -1.2) & (to < 2.3)
    d[use] = to[use]
    # moved the feet, so ask the ray again. half of them get one they didn't have, if the clock allows it
    see = (cd == 0) & (left > 0) & g.visible(d + vx - g.BRAKE, y + vy)
    s[8] = see & (ray | (rng.random(len(d)) < 0.5))
    return s


def weights(model):
    return b"CAT1" + b"".join(p.detach().numpy().astype(">f4").tobytes() for p in model.parameters())


def main():
    a = argparse.ArgumentParser()
    a.add_argument("out")
    a.add_argument("--seed", type=int, default=730003)
    a.add_argument("--rounds", type=int, default=90)
    a.add_argument("--scratch", action="store_true")
    a = a.parse_args()
    out = Path(a.out).resolve()
    if out.exists():
        raise FileExistsError(out)
    import torch
    from torch import nn

    torch.set_num_threads(1)
    torch.set_num_interop_threads(1)
    torch.manual_seed(a.seed)
    rng = np.random.default_rng(a.seed)
    model = nn.Sequential(nn.Linear(14, 24), nn.ReLU(), nn.Linear(24, 16), nn.ReLU(), nn.Linear(16, 3))
    if not a.scratch:
        raw = np.frombuffer(BASELINE.read_bytes()[4:], ">f4").astype("f")
        at = 0
        with torch.no_grad():
            for p in model.parameters():
                p.copy_(torch.from_numpy(raw[at : at + p.numel()].copy()).reshape(p.shape))
                at += p.numel()
    mean = [p.detach().clone() for p in model.parameters()]
    opt = torch.optim.Adam(model.parameters(), lr=0.003)

    def fly(x):
        with torch.no_grad():
            return model(torch.from_numpy(x)).argmax(1).numpy()

    began = time.time()
    steps = 0
    for round_ in range(a.rounds):
        # fresh launches every round, mostly flown by the learner after the first
        s = states(wide(4500, a.seed * 100 + round_), fly if round_ % 3 else None)
        near = [crowd(s, rng, [0.001, 0.004, 0.015, 0.05]) for _ in range(3)]
        # in pieces, the forecast tables are 20 doubles a row
        x, _, allow = (np.concatenate(c) for c in zip(*[label(*part) for part in [s, *near]]))
        x, allow = torch.from_numpy(x), torch.from_numpy(allow)
        with torch.no_grad():
            hard = -(torch.log_softmax(model(x), 1).masked_fill(~allow, -1e9).logsumexp(1))
        # half uniform, half whatever it's currently worst at
        pick = torch.cat([torch.randperm(len(x)), torch.multinomial(hard + 1e-6, len(x), replacement=True)])
        pick = pick[torch.randperm(len(pick))]
        batches = pick.split(2048)
        for j, b in enumerate(batches):
            f = (round_ + j / len(batches)) / a.rounds
            opt.param_groups[0]["lr"] = 0.003 * (0.5 + 0.5 * np.cos(np.pi * f)) + 1e-5
            loss = -(torch.log_softmax(model(x[b]), 1).masked_fill(~allow[b], -1e9).logsumexp(1)).mean()
            opt.zero_grad()
            loss.backward()
            opt.step()
            steps += 1
            with torch.no_grad():
                for m, p in zip(mean, model.parameters()):
                    m.lerp_(p, 0.002)
        if round_ % 16 == 0:
            print(
                "round",
                round_,
                "steps",
                steps,
                "loss %.5f" % hard.mean().item(),
                "wrong %.5f" % (~allow[torch.arange(len(x)), model(x).argmax(1)]).float().mean().item(),
                flush=True,
            )
    with torch.no_grad():
        for m, p in zip(mean, model.parameters()):
            p.copy_(m)
    out.write_bytes(weights(model))
    print("done", a.rounds, "rounds", steps, "steps", round(time.time() - began, 1), "s ->", out)


if __name__ == "__main__":
    main()
