"""Initialize a wider Cadence-1 policy while keeping the original movement decisions."""

import argparse
from pathlib import Path

import torch
from torch import nn

if __package__:
    from . import learn
else:
    import learn


@torch.no_grad()
def widen(source, width, seed):
    if not source.hidden < width <= (4096 if source.blocks else 2048):
        raise ValueError("Need a larger supported width")
    with torch.random.fork_rng(devices=[]):
        torch.random.default_generator.manual_seed(seed)
        target = learn.Network(source.spec, width, source.blocks)
    # Keep each original unit intact. The additional units see the original
    # features and each other. Their outgoing links to existing units and
    # to the action head start at zero, then learn during distillation.
    def layers(actor):
        return [m for m in actor.trunk.modules() if isinstance(m, nn.Linear)] + [actor.actor]
    for a, b in zip(layers(source), layers(target), strict=True):
        b.weight[:a.out_features].zero_()
        b.weight[:a.out_features, :a.in_features].copy_(a.weight)
        b.bias[:a.out_features].copy_(a.bias)
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--hidden", type=int, required=True)
    parser.add_argument("--seed", type=int, required=True)
    args = parser.parse_args()
    torch.set_num_threads(1)
    original = learn.load_actor(args.model)
    actor = widen(original, args.hidden, args.seed)
    with torch.no_grad():
        rng = torch.Generator().manual_seed(410078)
        states = torch.randn(1024, actor.spec[1], generator=rng)
        before = original(states)[0]
        after = actor(states)[0]
        torch.testing.assert_close(before, after, rtol=1e-5, atol=5e-5)
        if not torch.equal(before.argmax(-1), after.argmax(-1)):
            raise ValueError("Changed action on the initialization check")
    with args.out.open("xb") as stream:
        learn.write_actor(actor, stream)
    print(actor.actor_size(), "actor parameters,", learn.sha256_file(args.out))


if __name__ == "__main__":
    main()
