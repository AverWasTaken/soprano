"""usage: aimeval.py val|test A.bin B.bin ...   closed loop comparison with a tick of aim before each placement"""

import sys

sys.dont_write_bytecode = True
from pathlib import Path

import motion as g
import numpy as np

VAL = [810001, 810002, 810003, 810004]
# opened once, after the candidate was frozen
TEST = list(range(910001, 910011))


def fly(s, policy, guard="new", ceiling=False, weak=None):
    """motion.rollout with a choice of guard, and optionally the previous 1.6-block cutoff.
    weak: per tick fraction of the braking that really happens (looking a bit sideways, mouse rounding). the forecast isn't told
    policy: a network, 'eager' (brake and click whenever possible)"""
    x, y, vx, vy, left, delay, hidden = (a.copy() for a in s)
    built = np.zeros_like(left)
    cd = np.zeros_like(left)
    aimed = np.zeros(len(x), bool)
    active = ~aimed
    saved = aimed.copy()
    moved = aimed.copy()
    for t in g.T:
        i = np.flatnonzero(active)
        if not len(i):
            break
        if ceiling:
            gone = i[y[i] > 1.6]
            active[gone] = False
            aimed[gone] = False
            i = np.flatnonzero(active)
        p = i[aimed[i]]
        if weak is not None:
            p = p[g.visible(x[p] - built[p], y[p])]
        cd[p] = delay[p]
        built[p] += 1
        left[p] -= 1
        cd[i] = np.maximum(cd[i] - 1, 0)
        d = x[i] - built[i]
        ray = (t >= hidden[i]) & (cd[i] == 0) & (left[i] > 0) & g.visible(d + vx[i] - g.BRAKE, y[i] + vy[i])
        if policy == "eager":
            act = 1 + ray
        else:
            n, coast, stop, *_ = g.forecast(d, y[i], vx[i], vy[i])
            act = policy(g.features(d, y[i], vx[i], vy[i], built[i], left[i], cd[i], ray, n, coast, stop))
            no = ~ray
            if guard != "none":
                no |= (
                    (stop < 0)
                    | (stop >= left[i])
                    | ((stop >= 1) & ((n <= delay[i]) if guard == "new" else (n < 4)))
                )
            act[(act == 2) & no] = 1
        aimed[i] = act == 2
        moved[i] |= act != 0
        vx[i] -= g.BRAKE * (act != 0) * (1 if weak is None else weak[i, t])
        y[i] += vy[i]
        hit = i[y[i] <= 0]
        saved[hit] = g.settle(x[hit], vx[hit]) < built[hit] + g.HALF
        active[hit] = False
        x[i] += vx[i]
        vx[i] *= g.AIR
        vy[i] = (vy[i] - 0.08) * 0.98
    return saved, built, moved


def gate(s):
    x, y, vx, vy, left, delay, _ = s
    n, coast, stop, xs, ys = g.forecast(x, y, vx, vy)
    need = np.maximum(0, np.ceil(stop))
    ok = (need <= left) & ((need == 0) | (n >= 1 + (need - 1) * delay)) & (n < 18)
    return ok, coast < 0, need


def safestarts(size, seed):
    """g.starts has about one safe start in ten thousand, which measures nothing. stand further back and fly slower"""
    keep = []
    have = 0
    while have < size:
        s = g.starts(120000, seed, False)
        rng = np.random.default_rng(seed + 77)
        s[0][:] = rng.uniform(-0.55, 0.85, len(s[0]))
        s[2][:] = rng.uniform(-0.10, 0.65, len(s[0]))
        k = gate(s)[1]
        keep.append([a[k] for a in s])
        have += k.sum()
        seed += 1000
    return tuple(np.concatenate(c)[:size] for c in zip(*keep))


COLS = ["missed", "brakeonly", "one", "two", "lost", "extra", "spent"]


def score(s, model, guard="new", ceiling=False):
    ok, safe, need = gate(s)
    o, cost, _ = g.rollout(s)
    if ceiling:
        o = fly(s, "eager", ceiling=True)[0]
    sv, b, mv = fly(s, model, guard, ceiling)
    ok &= ~safe
    miss = ok & o & ~sv
    return np.array(
        [
            miss.sum(),
            *(sum(miss & (need == k)) for k in (0, 1, 2)),
            b[ok & ~sv].sum(),
            np.maximum(b - cost, 0)[ok & sv].sum(),
            b[ok].sum(),
        ]
    ), (ok & o).sum()


def main():
    seeds = VAL if sys.argv[1] == "val" else TEST
    models = {Path(p).stem: g.actor(p) for p in sys.argv[2:]}
    if sys.argv[1] == "val":
        s = g.starts(20000, 52436, False)
        m = next(iter(models.values()))
        assert all((a == b).all() for a, b in zip(g.rollout(s, m), fly(s, m))), (
            "my copy of the rollout drifted"
        )
    for stress in (False, True):
        tot = {k: [] for k in models}
        n = 0
        for seed in seeds:
            s = g.starts(20000, seed + 50 * stress, stress)
            for k, m in models.items():
                r, rescuable = score(s, m)
                tot[k].append(r)
            n += rescuable
        print("STRESS" if stress else "STANDARD", len(seeds), "x 20000 starts, rescuable", n)
        print(f"{'':12}" + "".join(f"{c:>10}" for c in COLS) + "   missed per seed")
        for k, v in tot.items():
            print(
                f"{k:12}" + "".join(f"{c:>10}" for c in np.sum(v, 0)),
                "  ",
                [int(r[0]) for r in v],
                flush=True,
            )
    s = safestarts(20000, seeds[0] + 500)
    print("SAFE 20000 starts that land by themselves")
    for k, m in models.items():
        sv, b, mv = fly(s, m)
        raw = fly(s, m, "none")
        print(
            f"{k:12} moved {mv.sum()} clicked {(b > 0).sum()} (without the guard {(raw[1] > 0).sum()}) fell {(~sv).sum()}"
        )
    sloppy(seeds[:4], models)


def sloppy(seeds, models):
    # neither the training nor the forecast knows about this one
    print(
        "SLOPPY BRAKING 94-100% per tick,",
        len(seeds),
        "x 20000 stress starts. missed = braking and always clicking lands it, the model does not",
    )
    for k, m in models.items():
        tot = np.zeros(3, int)
        for seed in seeds:
            s = g.starts(20000, seed + 90, True)
            weak = np.random.default_rng(seed + 91).uniform(0.94, 1, (20000, g.HORIZON))
            ok, safe, _ = gate(s)
            ok &= ~safe
            best = fly(s, "eager", weak=weak)[0]
            sv, b, _ = fly(s, m, weak=weak)
            tot += [(ok & best & ~sv).sum(), b[ok & ~sv].sum(), b[ok].sum()]
        print(f"{k:12} missed {tot[0]} lost {tot[1]} spent {tot[2]}")


if __name__ == "__main__":
    main()
