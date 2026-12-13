# Flight Approach with a ground brake

This experiment preceded [rising turns](../README.md).

If the player is close to a block, a sprint jump toward it can push
their feet into its face. [Recorded jumps](../../../../reference/RISERS.md)
show what happens when the player turns for a tick or presses a side key.
The network ranks those options. It can also turn against the direction
of travel for one tick **on the ground**, release sprint to jump, then
steer back toward the landing. It must pass the same clearance, landing
and stopping checks as every other jump.

## What the model sees

The general [Flight model](../../README.md) handles most jumps.
The client chooses Approach when either surface is slippery or when
the player is closing on a solid step from less than 1.75 blocks away
with sprint available. The network sees the same terrain, momentum,
equipment and target features as Flight. The client simulates the
highest-ranked move first. It checks the actual rounded yaw, can try
the next prediction and can decline if none work.

On an ordinary solid step with a final stop, a player moving inward can
touch down as close as 0.05 blocks to the near edge, while keeping a
0.185-block margin at the sides. The center still has to stop within
0.315 blocks of center on each axis with the keys released. This exception
does not apply to precise parkour, fences or panes.

## Learning

The simulator generated 118,336 training maps with 244,598 decisions.
244,044 had at least one safe option among 256 sequences. Training used
the costs of those options. During some chains, the generator chose
a different safe move to vary the next landing speed and position.
The [ice maps](train-ice.tsv) and [braking tests](train-brake.tsv)
include ice, packed ice and blue ice. Dry land includes [one step](train-dry.tsv),
[repeated climbs](train-climbs.tsv) and [starts](train-rush.tsv)
within 0.2 blocks of the step face.

This 384-wide network has two residual blocks and 714,880 parameters.
It trained locally for [52 epochs](progress.jsonl). The selection set
used 20,684 maps and 33,484 decisions. Among the
33,330 decisions with at least one safe option, the first prediction
worked 98.84% of the time. One of the first three worked 99.86% of
the time.
[Java inference](verify.log) matched all 128 verification samples.
The [checksum](model.sha256) identifies the weights.

The [first ice model](../glide/README.md), [braking turns](../backstep/README.md)
and [first strafe model](../strafe/README.md) show earlier experiments.
The [strafe pilot](../strafe/minecraft.tsv.gz) motivated the ground brake.

## In the 26.4 client

Each test started 2,304 approaches in a controlled patch of stone or
ice. The client ran the selected inputs on the actual player and held
all keys up for 18 ticks after landing. The checker accepted 2,298
jumps on the [development starts](climb.tsv.gz) and 2,302 on a
[second set](fresh.tsv.gz). The eight remaining starts had no accepted
jump. All 4,600 accepted jumps cleared the face, landed and stayed on
the step. Over 133,606 ticks the simulator matched the recorded position
and velocity exactly. These are reset trials, so they measure jump
execution and refusal rates in isolation from path selection.

| Seed | First choice cleared | Strafe on takeoff | Declined |
| --- | ---: | ---: | ---: |
| 43570217 | 2,290 | 852 | 6 |
| 78330427 | 2,298 | 826 | 2 |
