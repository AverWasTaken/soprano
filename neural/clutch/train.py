"""Train the lab's centered, full-block lip recovery policy on CPU."""
import os
from pathlib import Path

for key in ("OMP_NUM_THREADS", "MKL_NUM_THREADS", "OPENBLAS_NUM_THREADS"):
    os.environ[key] = "1"

import numpy as np
import torch
from torch import nn

torch.set_num_threads(1)
torch.set_num_interop_threads(1)
# This is the original, instant-click teacher. Keep its checkpoint for the
# second training stage without overwriting the in-game policy.
WEIGHTS = Path(__file__).parent / "aim" / "Catch-base.bin"
BRAKE, AIR, GROUND = .02548, .91, .546
HALF, DELAY, REACH, HORIZON = .30, 4, 4.5, 20
T = np.arange(HORIZON)
# Closed-form motion at the start of each tick. 3.92 is .08 * .98 / (1 - .98).
DRIFT = (1 - AIR ** T) / (1 - AIR)
PULL = BRAKE * (T - AIR * DRIFT) / (1 - AIR)
FALL = (1 - .98 ** T) / .02


def visible(d, y):
    # Center of the outer face, 0.5 below top. Eye height 1.62, feet clear.
    return (d > 0) & (y >= 0) & (d*d + (y + 2.12)**2 <= REACH**2)


def settle(x, speed):
    # Vertical collision checks the old X. Release keys after the final air move.
    return x + np.maximum(speed, 0) * (1 + AIR / (1 - GROUND))


def forecast(d, y, vx, vy):
    """All-coast and maximum-braking envelopes relative to the current lip."""
    ys = y[:, None] + vy[:, None] * FALL - 3.92 * (T - FALL)
    n = (ys[:, 1:] > 0).sum(1)
    assert (n < HORIZON - 1).all()
    xs = d[:, None] + vx[:, None] * DRIFT
    row = np.arange(len(n))
    coast = settle(xs[row, n], vx * AIR**n) - HALF
    xs -= PULL
    stop = settle(xs[row, n], vx * AIR**n - BRAKE * (1 + AIR * DRIFT[n])) - HALF
    return n, coast, stop, xs, ys


def teacher(n, coast, stop, xs, ys, left, ready):
    # Full braking minimizes outbound displacement at every step. Of all legal
    # schedules, take the cheapest stable one, breaking ties by earliest click
    # to leave retry time. Re-plan after every observation, even on a denial.
    second = ((T >= DELAY) & (T <= n[:, None]) & visible(xs - 1, ys)).any(1)
    one = (left >= 1) & (stop < 1)
    two = (left >= 2) & (stop < 2) & second
    place = ready & (stop >= 0) & (one | two)
    return np.where(place, 2, (coast >= 0).astype(int))


def features(d, y, vx, vy, built, left, cd, ray, n, coast, stop):
    # Continuous landing clearances, in blocks. Keep in sync with CatchPolicy.
    return np.stack([d, y, 4*vx, 3*vy, built, left, cd / DELAY, ray, n / 10,
                     (n - DELAY) * 2 + 1, 30*coast, 30*stop, 30*(stop - 1),
                     30*(stop - left)], 1).clip(-2, 2).astype(np.float32)


def starts(size, seed, stress=False):
    rng = np.random.default_rng(seed)
    uniform = lambda a, b: rng.uniform(a, b, size)
    x = uniform(-.55, .65)
    y = uniform(.01, 1.45)
    vx = uniform(-.10, .65)
    vy = uniform(-.28, .43)
    left = rng.choice([0, 1, 2], size, p=[.1, .2, .7])
    cd = rng.choice([0, 1, 2, 3], size, p=[.82, .06, .06, .06])
    # Include longer airborne launches, plus unseen trajectories with a
    # denied first click and a temporarily obstructed face.
    high = uniform(0, 1) < .5
    vy[high] = rng.uniform(.13, .36, high.sum())
    deny = uniform(0, 1) < (.5 if stress else .08)
    hidden = rng.integers(0, 5 if stress else 3, size) * (uniform(0, 1) < (.8 if stress else .15))
    return x, y, vx, vy, left, cd, deny, hidden


def training_starts(size, seed):
    # Oversample near the edge of support without altering flight dynamics.
    data = starts(size, seed)
    rng = np.random.default_rng(seed + 2500)
    _, coast, stop, _, _ = forecast(*data[:4])
    boundary = rng.choice(4, size)
    margin = np.where(boundary == 0, coast, stop - (boundary - 1))
    shift = rng.normal(0, .015, size) - margin
    use = (np.abs(data[0] + shift) < .65) & (rng.random(size) < .85)
    data[0][use] += shift[use]
    return data


@torch.no_grad()
def rollout(start, model=None, *, collect=False, control=None, conserve=True):
    """Closed loop, with teacher labels on states actually visited by the actor."""
    x, y, vx, vy, left, cd, deny, hidden = (s.copy() for s in start)
    built = np.zeros_like(left)
    clicks = np.zeros_like(left)
    vetoes = np.zeros_like(left)
    saved = np.zeros_like(deny)
    active = ~saved
    moved = saved.copy()
    rows, labels = [], []
    for tick in range(HORIZON):
        idx = np.flatnonzero(active)
        if not len(idx):
            break
        d = x[idx] - built[idx]
        ray = (tick >= hidden[idx]) & (built[idx] < 2) & visible(d, y[idx])
        ready = ray & (cd[idx] == 0) & (left[idx] > 0)
        if control is not None:
            # Full braking, spending up to the control's budget at the first legal opportunity.
            action = 1 + (ready & (built[idx] < control))
        else:
            n, coast, stop, xs, ys = forecast(d, y[idx], vx[idx], vy[idx])
            inputs = features(d, y[idx], vx[idx], vy[idx], built[idx], left[idx],
                              cd[idx], ray, n, coast, stop)
            if collect or model is None:
                target = teacher(n, coast, stop, xs, ys, left[idx], ready)
                if collect:
                    rows.append(inputs)
                    labels.append(target)
            if model is None:
                action = target
            else:
                action = model(torch.from_numpy(inputs)).argmax(1).numpy()
                action[(action == 2) & ~ready] = 1
                if conserve:
                    # Only veto. Never initiate braking or a click from these bounds.
                    blocked = (stop < 0) | (stop >= left[idx]) | ((stop >= 1) & (n < DELAY))
                    veto = (action == 2) & blocked
                    vetoes[idx[veto]] += 1
                    action[veto] = 1

        moved[idx] |= action != 0
        attempts = idx[action == 2]
        assert ready[action == 2].all()
        accepted = attempts[~deny[attempts] | (clicks[attempts] > 0)]
        cd[attempts] = DELAY
        clicks[attempts] += 1
        built[accepted] += 1
        left[accepted] -= 1
        cd[idx] = np.maximum(0, cd[idx] - 1)

        vx[idx] -= BRAKE * (action != 0)
        y[idx] += vy[idx]
        impact = idx[y[idx] <= 0]
        saved[impact] = settle(x[impact], vx[impact]) < built[impact] + HALF
        active[impact] = False
        x[idx] += vx[idx]
        vx[idx] *= AIR
        vy[idx] = (vy[idx] - .08) * .98
    assert not active.any()
    if collect:
        return torch.from_numpy(np.concatenate(rows)), torch.from_numpy(np.concatenate(labels))
    return saved, clicks, built, moved, vetoes


def network():
    return nn.Sequential(nn.Linear(14, 24), nn.ReLU(), nn.Linear(24, 16), nn.ReLU(),
                         nn.Linear(16, 3))


def train():
    torch.manual_seed(762)
    model = network()
    optimizer = torch.optim.Adam(model.parameters(), lr=.005)
    loss = nn.CrossEntropyLoss(weight=torch.tensor([1., 1., 2.]))
    dataset = []
    for round_id, size in enumerate((22000, 14000)):
        # First imitate the expert, then aggregate labels on learner rollouts.
        dataset.append(rollout(training_starts(size, 81 + round_id),
                               model if round_id else None, collect=True, conserve=False))
        inputs, targets = (torch.cat(t) for t in zip(*dataset))
        print("round", round_id, "samples per action", torch.bincount(targets).tolist())
        for epoch in range(12):
            if round_id and epoch in (6, 10):
                optimizer.param_groups[0]["lr"] = .001 if epoch == 6 else .0003
            for batch in torch.randperm(len(targets)).split(1024):
                optimizer.zero_grad()
                error = loss(model(inputs[batch]), targets[batch])
                error.backward()
                optimizer.step()
    return model


def save(model):
    with WEIGHTS.open("wb") as f:
        f.write(b"CAT1")
        for p in model.parameters():
            f.write(p.detach().numpy().astype(">f4").tobytes())


def load():
    model = network()
    with WEIGHTS.open("rb") as f, torch.no_grad():
        assert f.read(4) == b"CAT1"
        for p in model.parameters():
            a = np.frombuffer(f.read(4 * p.numel()), dtype=">f4").astype(np.float32)
            p.copy_(torch.from_numpy(a).reshape(p.shape))
        assert not f.read(1)
    return model


def evaluate(model, start):
    x, y, vx, vy, left, cd, *_ = start
    n, coast, stop, _, _ = forecast(x, y, vx, vy)
    safe = coast < 0
    brake = rollout(start, control=0)[0]
    single = rollout(start, control=1)[0]
    eager, _, eager_blocks, _, _ = rollout(start, control=2)
    expert, _, cost, _, _ = rollout(start)
    raw_saved, raw_clicks, raw_built, _, _ = rollout(start, model, conserve=False)
    saved, clicks, built, moved, vetoes = rollout(start, model)
    common = saved & eager
    print("two-block control", eager.sum(), "stable, blocks spent", eager_blocks.sum(),
          "common landings", common.sum(), "blocks on common landings (control, policy)",
          eager_blocks[common].sum(), built[common].sum())
    genuine = expert & ~brake & ~single & (cost == 2)
    impossible = (stop >= left) | ((stop >= 0) & (n < cd)) | ((stop >= 1) & (n < cd + DELAY))
    print("without conservation", raw_saved.sum(), "rescues, unneeded/impossible clicks",
          (brake & (raw_clicks > 0)).sum(), (impossible & (raw_clicks > 0)).sum(),
          "blocks spent on misses", raw_built[~raw_saved].sum(), "vetoes", vetoes.sum())
    print("starts", len(x), "expert", expert.sum(), "policy", saved.sum(),
          "missed rescues", (expert & ~saved).sum(), "safe", safe.sum(),
          "false actions/clicks", (moved & safe).sum(), ((clicks > 0) & safe).sum())
    print("brake", brake.sum(), "one", single.sum(), "genuine two wins/eligible",
          (genuine & saved & (built == 2)).sum(), genuine.sum(),
          "one wins/eligible", (saved & expert & (cost == 1) & (built == 1)).sum(),
          (expert & (cost == 1)).sum())
    print("unneeded clicks", (brake & (clicks > 0)).sum(), "impossible clicks/cases",
          (impossible & (clicks > 0)).sum(), impossible.sum(), "blocks spent on misses",
          built[~saved].sum(), "attempts", clicks.sum(), "placed", built.sum())


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--eval", action="store_true", help="use the exported weights")
    if not parser.parse_args().eval:
        save(train())
    policy = load()
    for stress, seed in [(False, 9926), (True, 9927)]:
        print("stress" if stress else "standard")
        start = starts(10000, seed, stress)
        if not stress:
            start[6].fill(False)
            start[7].fill(0)
        evaluate(policy, start)
