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
SLOPES = {"train": 5789021, "val": 3796493, "test": 9768233}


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


def merge_maps(root, extra=None, slopes=None):
    groups = [data(folder) for folder in (root, extra, slopes) if folder is not None]
    if len(groups) == 1:
        return groups[0]
    # The three Java generators use disjoint ranges of map ids. Preserve
    # the order of the choices on each map without a second copy of the set.
    groups.sort(key=lambda g: g[0, 0])
    if all(a[-1, 0] < b[0, 0] for a, b in zip(groups, groups[1:])):
        return np.concatenate(groups)
    for i, group in enumerate(groups):
        if any(np.intersect1d(other[:, 0], group[:, 0]).size for other in groups[:i]):
            raise ValueError("Duplicate map ids across terrain groups")
    merged = np.concatenate(groups)
    return merged[np.lexsort((merged[:, 1], merged[:, 0]))]


def examples(rows):
    x = rows[:, 2:-4]
    base, ticks, touches, done = rows[:, -4:].T
    # Retain unsuccessful decisions. They must be ranked behind a clean pass.
    residual = np.where(done > 0, ticks-base, 96.)
    y = np.stack((np.clip(residual, -72, 120)/24, touches.clip(0, 40)/8, 1-done), 1)
    return torch.from_numpy(x.copy()), torch.from_numpy(y.copy())


@torch.no_grad()
def ranking(model, rows):
    """Choose a line for each start using the client's score and minimum improvement."""
    x, _ = examples(rows)
    y = torch.cat([model(chunk)[0] for chunk in x.split(4096)]).numpy()
    base = rows[:, -4]
    estimate = base + y[:, 0]*24
    contacts = np.maximum(0, y[:, 1]*8)
    risk = 1 / (1 + np.exp(-np.clip(y[:, 2], -60, 60)))
    score = estimate + 1.5*contacts + 300*risk
    _, start, count = np.unique(rows[:, 0], return_index=True, return_counts=True)
    if not np.all(rows[start, 1] == 0):
        raise ValueError("Missing direct control")
    score[start] -= .75
    choice = np.minimum.reduceat(np.where(score == np.repeat(np.minimum.reduceat(score, start), count),
                                         np.arange(len(score)), len(score)), start)
    return start, count, choice, estimate, contacts


def compare(previous, current, rows):
    """Measure both orders on the same successful trips. Retain every miss."""
    _, _, before, _, _ = ranking(previous, rows)
    _, _, after, _, _ = ranking(current, rows)
    ticks, contacts, done = rows[:, -3:].T
    both = (done[before] > 0) & (done[after] > 0)
    old, new = before[both], after[both]
    delta = ticks[new] - ticks[old]
    return dict(maps=len(before), paired=len(old), earlier_completed=int(done[before].sum()),
                completed=int(done[after].sum()), earlier_ticks=int(ticks[old].sum()),
                current_ticks=int(ticks[new].sum()), earlier_contacts=int(contacts[old].sum()),
                current_contacts=int(contacts[new].sum()), faster=int((delta < 0).sum()),
                tied=int((delta == 0).sum()), slower=int((delta > 0).sum()))


def routes(rows):
    """Compare the actual guide selected by the Java controller on each slope."""
    if len(rows) % 5:
        raise ValueError("Incomplete route comparison")
    samples = rows.reshape(-1, 5, ROW)
    if (not np.all(samples[:, :, 0] == samples[:, :1, 0])
            or not np.all(samples[:, :, 1] == np.arange(5))
            or not np.array_equal(samples[:, 0, 2:], samples[:, -1, 2:])):
        raise ValueError("Unmatched route or changed control")
    same = (samples[:, :, -1] > 0).all(axis=1)
    result = {}
    for i, name in enumerate(("guide", "earlier", "level", "current")):
        selected = samples[same, i, :]
        delta = selected[:, -3] - samples[same, 1, -3]
        result[name] = dict(maps=len(samples), completed=int(samples[:, i, -1].sum()),
                            shared=len(selected), ticks=int(selected[:, -3].sum()),
                            contacts=int(selected[:, -2].sum()), faster=int((delta < 0).sum()),
                            slower=int((delta > 0).sum()))
    return result


def measure(model, rows):
    start, count, choice, estimate, contacts = ranking(model, rows)
    ticks, hits, done = rows[:, -3:].T
    truth = ticks + 1.5*hits
    truth[done == 0] += 300
    best = np.minimum.reduceat(truth, start)
    good = done > 0
    paired = good[choice] & good[start]
    regret = truth[choice] - best
    return dict(maps=len(start), lines=len(rows), alternatives=int((count>1).sum()),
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
    if bool(args.slopes_train) != bool(args.slopes_val):
        raise ValueError("Supply both slope train and validation directories")
    training = (args.train, args.relief_train, args.slopes_train)
    validation = (args.val, args.relief_val, args.slopes_val)
    train_paths = {p.resolve() for p in training if p}
    val_paths = {p.resolve() for p in validation if p}
    if train_paths & val_paths:
        raise ValueError("Use independent validation maps")
    x, y = examples(merge_maps(*training))
    val = merge_maps(*validation)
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
    fit.add_argument("--slopes-train", type=Path, help="Add routes ending at a different height with LineLab slopes")
    fit.add_argument("--slopes-val", type=Path)
    fit.add_argument("--epochs", type=int, default=54)
    fit.add_argument("--batch", type=int, default=2048)
    fit.add_argument("--width", type=int, default=224)
    fit.add_argument("--lr", type=float, default=.0025)
    fit.add_argument("--seed", type=int, default=5750567)
    check = subs.add_parser("eval")
    check.add_argument("model", type=Path)
    check.add_argument("maps", type=Path)
    check.add_argument("--reference", type=Path)
    trials = subs.add_parser("routes", help="Compare the lines actually selected by the Java driver")
    trials.add_argument("maps", type=Path)
    match = subs.add_parser("compare", help="Compare two models on routes both choices completed")
    match.add_argument("previous", type=Path)
    match.add_argument("model", type=Path)
    match.add_argument("maps", type=Path)
    args = parser.parse_args()
    torch.set_num_threads(1)
    if args.command == "train":
        train(args)
    elif args.command == "routes":
        print(json.dumps(routes(data(args.maps)), allow_nan=False))
    else:
        model = load_actor(args.model)
        if model.spec != SPEC:
            raise ValueError("Expected Cadence line weights")
        rows = data(args.maps)
        if args.command == "compare":
            previous = load_actor(args.previous)
            if previous.spec != SPEC:
                raise ValueError("Expected earlier Cadence line weights")
            print(json.dumps(compare(previous, model, rows), allow_nan=False))
            return
        print(json.dumps(measure(model, rows), allow_nan=False))
        if args.reference:
            with torch.no_grad(), args.reference.open("x") as out:
                x = examples(rows)[0][:128]
                np.savetxt(out, torch.cat((x, model(x)[0]), 1).numpy(), fmt="%.9g")


if __name__ == "__main__":
    main()
