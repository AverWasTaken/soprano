"""Fit a route cost model on matched simulator runs past short hills and turns."""

import argparse
import json
import math
from pathlib import Path
import time

import numpy as np
import torch

if __package__:
    from .learn import Network, export, load_actor
else:
    from learn import Network, export, load_actor


SPEC = (46, 192, 3)
ROW = SPEC[1]+6
SEEDS = {"train": 6308821, "val": 8130071, "test": 9615059}
RELIEF = {"train": 9646973, "val": 7314527, "test": 3426001}


def data(root):
    files = sorted(root.glob("part-*.f32"))
    if not files or any(not p.stat().st_size or p.stat().st_size % (4*ROW) for p in files):
        raise ValueError("Missing or truncated line data")
    rows = np.concatenate([np.fromfile(p, dtype="<f4").reshape(-1, ROW) for p in files])
    if not np.isfinite(rows).all() or not np.all(np.isin(rows[:, -1], [0, 1])):
        raise ValueError("Invalid line measurements")
    rows = rows[np.lexsort((rows[:, 1], rows[:, 0]))]
    if np.any(np.all(rows[1:, :2] == rows[:-1, :2], axis=1)):
        raise ValueError("Duplicate line on one map")
    return rows


def merge_maps(root, extra=None):
    first = data(root)
    if extra is None:
        return first
    second = data(extra)
    if np.intersect1d(first[:, 0], second[:, 0]).size:
        raise ValueError("Duplicate map ids across terrain groups")
    merged = np.concatenate((first, second))
    return merged[np.lexsort((merged[:, 1], merged[:, 0]))]


def examples(rows):
    x = rows[:, 2:-4]
    base, ticks, touches, done = rows[:, -4:].T
    # Retain unsuccessful decisions. They must be ranked behind a clean pass.
    residual = np.where(done > 0, ticks-base, 96.)
    y = np.stack((np.clip(residual, -72, 120)/24, touches.clip(0, 40)/8, 1-done), 1)
    return torch.from_numpy(x.copy()), torch.from_numpy(y.copy())


@torch.no_grad()
def measure(model, rows):
    x, _ = examples(rows)
    y = torch.cat([model(chunk)[0] for chunk in x.split(4096)]).numpy()
    base, ticks, hits, done = rows[:, -4:].T
    estimate = base + y[:, 0]*24
    contacts = np.maximum(0, y[:, 1]*8)
    risk = 1 / (1 + np.exp(-np.clip(y[:, 2], -60, 60)))
    score = estimate + 1.5*contacts + 300*risk
    truth = ticks + 1.5*hits
    truth[done == 0] += 300
    # Compare complete trials from identical starts. The straight traversal
    # always appears first. Use the client's minimum improvement margin.
    groups, start, count = np.unique(rows[:, 0], return_index=True, return_counts=True)
    if not np.all(rows[start, 1] == 0):
        raise ValueError("Missing direct control")
    best = np.minimum.reduceat(truth, start)
    score[start] -= .75
    choice = np.minimum.reduceat(np.where(score == np.repeat(np.minimum.reduceat(score, start), count),
                                         np.arange(len(score)), len(score)), start)
    good = done > 0
    paired = good[choice] & good[start]
    regret = truth[choice] - best
    return dict(maps=len(groups), lines=len(rows), alternatives=int((count>1).sum()),
                completed=int(good[choice].sum()), direct_completed=int(good[start].sum()),
                changed=int((choice != start).sum()), paired=int(paired.sum()),
                paired_ticks=int(ticks[choice][paired].sum()), direct_ticks=int(ticks[start][paired].sum()),
                paired_contacts=int(hits[choice][paired].sum()), direct_contacts=int(hits[start][paired].sum()),
                tick_mae=float(np.abs(estimate[good]-ticks[good]).mean()),
                contact_mae=float(np.abs(contacts[good]-hits[good]).mean()),
                within_one=float((regret <= 1).mean()), regret=float(regret.mean()),
                direct_regret=float((truth[start]-best).mean()))


def train(args):
    if bool(args.relief_train) != bool(args.relief_val):
        raise ValueError("Supply both relief train and validation directories")
    train_paths = {p.resolve() for p in (args.train, args.relief_train) if p}
    val_paths = {p.resolve() for p in (args.val, args.relief_val) if p}
    if train_paths & val_paths:
        raise ValueError("Use independent validation maps")
    x, y = examples(merge_maps(args.train, args.relief_train))
    val = merge_maps(args.val, args.relief_val)
    args.out.mkdir(parents=True, exist_ok=False)
    torch.manual_seed(args.seed)
    net = Network(SPEC, args.width)
    optimizer = torch.optim.AdamW(net.actor_parameters(), lr=args.lr, weight_decay=.002)
    best = None
    start = time.monotonic()
    for epoch in range(1, args.epochs+1):
        net.train()
        lr = args.lr * (.1+.9*math.cos(math.pi*(epoch-1)/(2*args.epochs))**2)
        for group in optimizer.param_groups:
            group["lr"] = lr
        total = 0.
        before = time.monotonic()
        for idx in torch.randperm(len(x)).split(args.batch):
            prediction = net(x[idx])[0]
            loss = torch.nn.functional.smooth_l1_loss(prediction[:, :2], y[idx, :2], beta=.15)
            loss += .25*torch.nn.functional.binary_cross_entropy_with_logits(prediction[:, 2], y[idx, 2])
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.actor_parameters(), 2., error_if_nonfinite=True)
            optimizer.step()
            total += float(loss.detach())*len(idx)
        seconds = time.monotonic()-before
        net.eval()
        result = measure(net, val)
        record = dict(epoch=epoch, step=epoch*len(x), phase="line", split="validation", loss=total/len(x),
                      lr=lr, elapsed=time.monotonic()-start, sps=len(x)/seconds, **result)
        text = json.dumps(record, allow_nan=False)
        print(text, flush=True)
        with (args.out/"progress.jsonl").open("a") as f:
            print(text, file=f)
        key = result["regret"], result["tick_mae"]
        if best is None or key < best:
            best = key
            temp = args.out/"best.tmp"
            temp.write_bytes(export(net))
            temp.replace(args.out/"best.bin")
            (args.out/"selected.json").write_text(text+"\n")
    torch.save(dict(epoch=args.epochs, network=net.state_dict(), optimizer=optimizer.state_dict(),
                    seed=args.seed, width=args.width), args.out/"latest.pt")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest="command", required=True)
    fit = subs.add_parser("train")
    for item in ("train", "val", "out"):
        fit.add_argument("--"+item, type=Path, required=True)
    fit.add_argument("--relief-train", type=Path, help="Add steep fields generated with LineLab relief")
    fit.add_argument("--relief-val", type=Path)
    fit.add_argument("--epochs", type=int, default=54)
    fit.add_argument("--batch", type=int, default=2048)
    fit.add_argument("--width", type=int, default=224)
    fit.add_argument("--lr", type=float, default=.0025)
    fit.add_argument("--seed", type=int, default=5750567)
    check = subs.add_parser("eval")
    check.add_argument("model", type=Path)
    check.add_argument("maps", type=Path)
    check.add_argument("--reference", type=Path)
    args = parser.parse_args()
    torch.set_num_threads(1)
    if args.command == "train":
        train(args)
    else:
        model = load_actor(args.model)
        if model.spec != SPEC:
            raise ValueError("Expected Cadence line weights")
        rows = data(args.maps)
        print(json.dumps(measure(model, rows), allow_nan=False))
        if args.reference:
            with torch.no_grad(), args.reference.open("x") as out:
                x = examples(rows)[0][:128]
                np.savetxt(out, torch.cat((x, model(x)[0]), 1).numpy(), fmt="%.9g")


if __name__ == "__main__":
    main()
