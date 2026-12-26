"""Replay centered lip saves with a real aim tick before placement. No game code edits."""

import os
import sys
from pathlib import Path

import numpy as np

here = Path(__file__).resolve().parent
WEIGHTS = Path(os.environ.get("WEIGHTS", here / "Catch-base.bin"))
BRAKE, AIR, GROUND = 0.02548, 0.91, 0.546
HALF, DELAY, REACH, HORIZON = 0.30, 4, 4.5, 20
T = np.arange(HORIZON)
DRIFT = (1 - AIR**T) / (1 - AIR)
PULL = BRAKE * (T - AIR * DRIFT) / (1 - AIR)
FALL = (1 - 0.98**T) / 0.02


def visible(d, y):
    return (d > 0) & (y > 0) & (d * d + (y + 2.12) ** 2 <= REACH**2)


def settle(x, speed):
    return x + np.maximum(speed, 0) * (1 + AIR / (1 - GROUND))


def forecast(d, y, vx, vy):
    ys = y[:, None] + vy[:, None] * FALL - 3.92 * (T - FALL)
    n = (ys[:, 1:] > 0).sum(1)
    row = np.arange(len(n))
    xs = d[:, None] + vx[:, None] * DRIFT
    coast = settle(xs[row, n], vx * AIR**n) - HALF
    xs -= PULL
    stop = settle(xs[row, n], vx * AIR**n - BRAKE * (1 + AIR * DRIFT[n])) - HALF
    return n, coast, stop, xs, ys


def features(d, y, vx, vy, built, left, cd, ray, n, coast, stop):
    return (
        np.stack(
            [
                d,
                y,
                4 * vx,
                3 * vy,
                built,
                left,
                cd / 4,
                ray,
                n / 10,
                (n - 4) * 2 + 1,
                30 * coast,
                30 * stop,
                30 * (stop - 1),
                30 * (stop - left),
            ],
            1,
        )
        .clip(-2, 2)
        .astype("f")
    )


def actor(file):
    with Path(file).open("rb") as f:
        assert f.read(4) == b"CAT1"
        weights = []
        for i, o in [(14, 24), (24, 16), (16, 3)]:
            w = np.frombuffer(f.read(4 * i * o), dtype=">f").astype("f").reshape(o, i)
            b = np.frombuffer(f.read(4 * o), dtype=">f").astype("f")
            weights.append((w, b))
        assert not f.read(1)

    def act(x):
        for i, (w, b) in enumerate(weights):
            x = x @ w.T + b
            if i != 2:
                x = np.maximum(x, 0)
        return x.argmax(1)

    return act


def starts(size, seed, stress):
    rng = np.random.default_rng(seed)
    uniform = lambda a, b: rng.uniform(a, b, size)
    x = uniform(0.01, 0.85)
    y = uniform(0.01, 1.45)
    vx = uniform(0.06, 0.65)
    vy = uniform(-0.28, 0.43)
    # Include launches on the descending side as well as all phases of a running jump.
    jump = uniform(0, 1) < 0.5
    vy[jump] = rng.uniform(0.13, 0.36, jump.sum())
    left = rng.choice([0, 1, 2], size, p=[0.1, 0.2, 0.7])
    delay = rng.integers(4, 8, size) if stress else np.full(size, 4)
    hidden = rng.integers(0, 4, size) if stress else np.zeros(size, int)
    return x, y, vx, vy, left, delay, hidden


def rollout(start, policy=None, collect=None):
    x, y, vx, vy, left, delay, hidden = (s.copy() for s in start)
    built = np.zeros_like(left)
    cd = np.zeros_like(left)
    aimed = np.zeros_like(left, bool)
    active = np.ones_like(left, bool)
    saved = ~active
    moved = ~active
    for t in T:
        i = np.flatnonzero(active)
        if not len(i):
            break
        # First apply last tick's pending aim. No denied-click retries in the real client.
        p = i[aimed[i]]
        assert (visible(x[p] - built[p], y[p]) & (left[p] > 0) & (cd[p] == 0)).all()
        cd[p] = delay[p]
        built[p] += 1
        left[p] -= 1
        cd[i] = np.maximum(cd[i] - 1, 0)
        d = x[i] - built[i]
        ray = (t >= hidden[i]) & (cd[i] == 0) & (left[i] > 0) & visible(d + vx[i] - BRAKE, y[i] + vy[i])
        n, coast, stop, xs, ys = forecast(d, y[i], vx[i], vy[i])
        inp = features(d, y[i], vx[i], vy[i], built[i], left[i], cd[i], ray, n, coast, stop)
        if policy is None or collect is not None:
            # Earliest second click is delay+1 ticks from the first aim.
            second = ((T > delay[i, None]) & (T <= n[:, None]) & visible(xs - 1, ys)).any(1)
            ok = (stop >= 0) & (stop < left[i]) & ((stop < 1) | second)
            expert = np.where(ray & ok, 2, (coast >= 0).astype(int))
            if collect is not None:
                collect.append((inp, expert))
        if policy is None:
            action = expert
        else:
            action = policy(inp)
            veto = ~ray | (stop < 0) | (stop >= left[i]) | ((stop >= 1) & (n <= delay[i]))
            action[(action == 2) & veto] = 1
        aimed[i] = action == 2
        moved[i] |= action != 0
        vx[i] -= BRAKE * (action != 0)
        y[i] += vy[i]
        impact = i[y[i] <= 0]
        assert not aimed[impact].any()
        saved[impact] = settle(x[impact], vx[impact]) < built[impact] + HALF
        active[impact] = False
        x[i] += vx[i]
        vx[i] *= AIR
        vy[i] = (vy[i] - 0.08) * 0.98
    assert not active.any()
    return saved, built, moved


def report(seed, stress, models, amount=20000):
    start = starts(amount, seed, stress)
    x, y, vx, vy, left, delay, _ = start
    n, coast, stop, *_ = forecast(x, y, vx, vy)
    need = np.maximum(0, np.ceil(stop))
    # ClutchLedge.viable gate at the start. Safe coasts below are a separate no-action check.
    eligible = (need <= left) & ((need == 0) | (n >= 1 + (need - 1) * delay)) & (n < 18)
    oracle, cost, move = rollout(start)
    safe = coast < 0
    print("seed", seed, "eligible", eligible.sum(), "teacher", sum(eligible & oracle), "safe", safe.sum())
    for name, model in models.items():
        saved, built, moved = rollout(start, model)
        print(
            name,
            "rescued",
            sum(eligible & saved & ~safe),
            "missed",
            sum(eligible & oracle & ~saved),
            "lost blocks",
            sum(built[eligible & ~saved]),
            "extra",
            sum(np.maximum(built - cost, 0)[eligible & saved]),
            "acted safe",
            sum(moved & safe),
            "cost",
            built[eligible].sum(),
        )


if __name__ == "__main__":
    models = {Path(p).stem: actor(p) for p in sys.argv[1:]} or {"original": actor(WEIGHTS)}
    for stress in [False, True]:
        report(52436 + stress, stress, models)
