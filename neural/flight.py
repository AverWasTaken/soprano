"""Train Cadence-1 to rank jumps, tight turns and wall jumps."""

import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import time

import numpy as np
import torch

if __package__:
    from .learn import Network, load_actor, write_actor
else:
    from learn import Network, load_actor, write_actor

SPEC = (42, 64, 256)
CORNER = (44, 25, 128)
NEO = (45, 32, 512)
SEEDS = {"train": 7344013, "val": 8113027, "test": 9957089}


def data(folder, device, spec=SPEC):
    files = sorted(folder.glob("part-*.f32"))
    count = sum(p.stat().st_size for p in files)
    size = 2+spec[1]+spec[2]
    if not count or any(p.stat().st_size % (4*size) for p in files):
        raise ValueError("Missing or truncated simulator labels")
    traces = torch.from_numpy(np.concatenate([np.fromfile(p, dtype="<f4").reshape(-1, size) for p in files]))
    if not torch.isfinite(traces[:, :2+spec[1]]).all() or torch.isnan(traces).any():
        raise ValueError("Bad label data")
    costs = traces[:, 2+spec[1]:]
    usable = torch.isfinite(costs).any(1)
    x, y = traces[usable, 2:2+spec[1]], costs[usable]
    if not len(x):
        raise ValueError("No solvable examples in training set")
    print(json.dumps(dict(folder=folder.name, maps=len(traces[:,0].unique()),
                          **{"turns" if spec==CORNER else "jumps":len(usable)},
                          solvable=len(x), unlabelled=int((~usable).sum()))), flush=True)
    return x.contiguous().to(device), y.contiguous().to(device)


@torch.no_grad()
def evaluate(net, pair, batch):
    x, y = pair
    net.eval()
    counts = torch.zeros(6, device=x.device, dtype=torch.float64)
    for i in range(0, len(x), batch):
        costs = y[i:i+batch]
        logits, _ = net(x[i:i+batch])
        ordered = costs.gather(1, logits.argsort(1, descending=True))
        first_ok = torch.isfinite(ordered).int().argmax(1)
        time_cost = ordered.gather(1, first_ok[:,None]).squeeze(1)
        optimum = costs.amin(1)
        counts += torch.stack(((first_ok==0).sum(), (first_ok<3).sum(), (first_ok+1).sum(),
                               (time_cost-optimum).sum(), (ordered[:,0]==optimum).sum(),
                               torch.isfinite(costs).float().mean(1).sum()))
    one, few, checks, gap, exact, uniform = (counts/len(x)).tolist()
    return dict(episodes=len(x), success=one, first_three=few, checks=checks, regret=gap,
                top_optimal=exact, uniform=uniform)


def train(args):
    torch.set_num_threads(min(2, os.cpu_count() or 1))
    torch.manual_seed(args.seed)
    device = torch.device(args.device)
    if args.bf16 and (device.type!="cuda" or not torch.cuda.is_bf16_supported()):
        raise ValueError("Choose a CUDA device with native bfloat16")
    if args.train.resolve() == args.val.resolve():
        raise ValueError("Training and validation folders must be separate")
    args.out.mkdir(parents=True, exist_ok=True)
    checkpoint = args.out / "latest.pt"
    journal = args.out / "progress.jsonl"
    if not args.resume and (checkpoint.exists() or journal.exists() or (args.out/"best.bin").exists()):
        raise FileExistsError("Use a fresh output directory or --resume")
    spec = NEO if getattr(args,"neo",False) else CORNER if getattr(args,"corner",False) else SPEC
    x, costs = data(args.train, device, spec)
    validation = data(args.val, device, spec)
    net = Network(spec, args.width, args.blocks).to(device)
    optimizer = torch.optim.AdamW(net.actor_parameters(), lr=args.lr, weight_decay=.004, fused=device.type=="cuda")
    best = None
    first, step, past = 0, 0, 0.
    if args.resume:
        state = torch.load(checkpoint, map_location="cpu", weights_only=True)
        net.load_state_dict(state["network"])
        optimizer.load_state_dict(state["optimizer"])
        first, step, best, past = (state[k] for k in ("epoch", "step", "best", "elapsed"))
        if first>=args.epochs:
            raise ValueError("Resume needs additional epochs")
        del state
    print({NEO:"Neo", CORNER:"Corner", SPEC:"Flight"}[spec], "parameters", net.actor_size(), "examples", len(x), flush=True)
    # Spread probability among close alternatives. An unsafe arc never gets a label.
    valid = torch.isfinite(costs)
    target = torch.softmax(-(costs-costs.amin(1,keepdim=True))/args.temperature, dim=1)
    start = time.monotonic()
    for epoch in range(first, args.epochs):
        net.train()
        g = torch.Generator().manual_seed(args.seed+epoch)
        idx = torch.randperm(len(x), generator=g).to(device)
        loss_sum = torch.zeros((), device=device)
        lr = args.lr * min(1., (epoch+1)/3) * (.12+.88*math.cos(math.pi*epoch/(args.epochs*2))**2)
        for group in optimizer.param_groups:
            group["lr"] = lr
        before = time.monotonic()
        for indices in idx.split(args.batch):
            optimizer.zero_grad(set_to_none=True)
            with torch.autocast(device.type, dtype=torch.bfloat16, enabled=args.bf16):
                logits, _ = net(x[indices])
            likelihood = logits.log_softmax(1)
            valid_mass = likelihood.masked_fill(~valid[indices], -torch.inf).logsumexp(1)
            loss = (-(target[indices]*likelihood).sum(1)-.35*valid_mass).mean()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.actor_parameters(), 1.0, error_if_nonfinite=True)
            optimizer.step()
            loss_sum += loss.detach()*len(indices)
            step += len(indices)
        mean = float(loss_sum)/len(x)
        seconds = time.monotonic()-before
        result = evaluate(net, validation, args.batch)
        key = (result["success"],result["first_three"],-result["regret"])
        if best is None or key>best:
            best = key
            temp = args.out/"best.tmp"
            with temp.open("wb") as f:
                write_actor(net, f)
            temp.replace(args.out/"best.bin")
            (args.out/"selected.json").write_text(json.dumps(dict(epoch=epoch+1,step=step,**result))+"\n")
        elapsed = time.monotonic()-start
        entry = dict(epoch=epoch+1, step=step, phase={NEO:"neo", CORNER:"corner", SPEC:"parkour"}[spec],
                     split="validation", loss=mean, lr=lr,
                     sps=len(x)/seconds, elapsed=elapsed+past, **result)
        text = json.dumps(entry, allow_nan=False)
        with journal.open("a") as f:
            print(text, file=f)
        print(text, flush=True)
        temp = args.out/"latest.tmp"
        torch.save(dict(network=net.state_dict(),optimizer=optimizer.state_dict(),epoch=epoch+1,
                        step=step,elapsed=elapsed+past,best=best),temp)
        temp.replace(checkpoint)
        if elapsed>=args.seconds:
            break
    print("best", hashlib.sha256((args.out/"best.bin").read_bytes()).hexdigest(), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="mode",required=True)
    fit = commands.add_parser("train")
    family = fit.add_mutually_exclusive_group()
    family.add_argument("--neo",action="store_true",help="Use NeoLab to learn launches around a wall")
    family.add_argument("--corner",action="store_true",help="Use the CornerLab observation and turn controls")
    fit.add_argument("--train",type=Path,required=True)
    fit.add_argument("--val",type=Path,required=True)
    fit.add_argument("--out",type=Path,required=True)
    fit.add_argument("--device",choices=("cuda","cpu"),default="cpu")
    fit.add_argument("--epochs",type=int,default=40)
    fit.add_argument("--seed",type=int,default=327391)
    fit.add_argument("--batch",type=int,default=2048)
    fit.add_argument("--width",type=int,default=768)
    fit.add_argument("--blocks",type=int,default=3)
    fit.add_argument("--lr",type=float,default=0.0012)
    fit.add_argument("--temperature",type=float,default=.28)
    fit.add_argument("--seconds",type=int,default=1800)
    fit.add_argument("--bf16",action="store_true")
    fit.add_argument("--resume",action="store_true")
    val = commands.add_parser("verify")
    val.add_argument("model",type=Path)
    val.add_argument("val",type=Path)
    val.add_argument("reference",type=Path)
    args = parser.parse_args()
    if args.mode=="train":
        if not 1<=args.width<=4096 or not 1<=args.blocks<=4 or min(args.batch,args.epochs,args.seconds,args.temperature)<=0:
            parser.error("Invalid Flight dimensions or training schedule")
        train(args)
    else:
        torch.set_num_threads(1)
        net=load_actor(args.model)
        if net.spec not in (SPEC,CORNER,NEO):
            raise ValueError("Expected a Flight, Corner or Neo actor")
        x,y = data(args.val, "cpu", net.spec)
        print(json.dumps(evaluate(net,(x,y),1024)))
        with torch.no_grad():
            rows=x[:128]
            pred,_=net(rows)
            with args.reference.open("x") as output:
                np.savetxt(output,torch.cat((rows,pred),1).numpy(),fmt="%.9g")


if __name__=="__main__":
    main()
