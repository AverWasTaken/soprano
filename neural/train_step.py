"""Distil the interaction simulator's search into a small CPU policy."""
import argparse
from pathlib import Path

import numpy as np
import torch

from learn import Network, export


def train(examples, output, water=False, stack=False, stairs=False, recovery=False):
    torch.set_num_threads(1)
    torch.manual_seed(264211)
    data = torch.from_numpy(np.loadtxt(examples, dtype=np.float32))
    schema = (0x53544B32, 3, 24) if stack else (0x57545231, 2, 24) if water else (0x53545032, 2, 48)
    if recovery:
        stairs = True
        schema = (0x53525231, 20, 288)
    elif stairs:
        schema = (0x53545234, 20, 96)
    model = Network(schema, 96 if stairs else 32)
    optimizer = torch.optim.Adam(model.actor_parameters(), lr=0.008)
    for epoch in range(90):
        if stairs and epoch in (50, 75):
            optimizer.param_groups[0]["lr"] *= 0.25
        for batch in data[torch.randperm(len(data))].split(1024 if stairs else 256):
            logits, _ = model(batch[:, :-1])
            loss = torch.nn.functional.cross_entropy(logits, batch[:, -1].long())
            optimizer.zero_grad()
            loss.backward()
            optimizer.step()
    output.write_bytes(export(model))
    print(f"{len(data)} examples, {model.actor_size()} parameters, {output.stat().st_size} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("examples", type=Path)
    parser.add_argument("output", type=Path)
    kind = parser.add_mutually_exclusive_group()
    kind.add_argument("--water", action="store_true", help="Train the waterfall exit policy")
    kind.add_argument("--stack", action="store_true", help="Train the jump stack policy")
    kind.add_argument("--stairs", action="store_true", help="Train uninterrupted running stairs")
    kind.add_argument("--recovery", action="store_true", help="Recover run-ups that overshoot a support")
    args = parser.parse_args()
    train(args.examples, args.output, args.water, args.stack, args.stairs, args.recovery)
