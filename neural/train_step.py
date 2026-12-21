"""Distil the interaction simulator's search into a small CPU policy."""
import argparse
from pathlib import Path

import numpy as np
import torch

from learn import Network, export


def train(examples, output, water=False):
    torch.set_num_threads(1)
    torch.manual_seed(264211)
    data = torch.from_numpy(np.loadtxt(examples, dtype=np.float32))
    model = Network((0x57545231 if water else 0x53545031, 2, 24), 32)
    optimizer = torch.optim.Adam(model.actor_parameters(), lr=0.008)
    for epoch in range(90):
        for batch in data[torch.randperm(len(data))].split(256):
            logits, _ = model(batch[:, :2])
            loss = torch.nn.functional.cross_entropy(logits, batch[:, 2].long())
            optimizer.zero_grad()
            loss.backward()
            optimizer.step()
    output.write_bytes(export(model))
    print(f"{len(data)} examples, {model.actor_size()} parameters, {output.stat().st_size} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("examples", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--water", action="store_true", help="Train the waterfall exit policy")
    args = parser.parse_args()
    train(args.examples, args.output, args.water)
