# Catch policy · 26.4 lab

## Training with a tick to aim

The current `Catch.bin` starts from `aim/Catch-base.bin` and learns to aim
one tick before the click. The trainer labels both successful runs and the
model's own mistakes. It adds difficult cases near the point where a block
becomes necessary. The Java controller checks reach, inventory, permission
and the actual hit face before spending a block.

In 400,000 held-out straight launches, the teacher could rescue 175,711
eligible, unsafe starts. The original model missed 179 of those saves.
The new model missed zero. With braking weakened randomly by up to 6% per
tick, the model still missed 15 saves the eager controller made across
80,000 stress starts. On 20,000 safe starts it braked eight times and never
requested a placement. These are direct policy calls. The watcher checks
for a dangerous fall before calling the policy.

This simulation uses centered motion, synthetic heights and velocities,
and a full block at the lip. It omits lateral hits, partial blocks and
server corrections. The counts describe decisions in this simulator.

To reproduce on CPU, use NumPy and PyTorch and a new output filename.

```sh
cd neural/clutch/aim
export OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
python3 -B aimtrain.py rerun.bin
python3 -B aimeval.py test Catch-base.bin ../Catch.bin rerun.bin
```

## Original instant-click model

The actor makes a new choice each airborne tick. It can coast, sprint toward
the lip, or sprint and request a block. The client supplies the actual face
ray, controls aim, confirms inventory and ends the episode on ground contact.
No changes to normal pathing.

The teacher rolls out centered motion above a straight lip. It compares
coasting with full braking, uses the least support needed to settle, and
looks for a reachable second face after the four-tick delay. It prefers
the first legal opportunity so a denied click can be retried. Training
uses 22,000 teacher launches and another 14,000 learner launches relabeled
by the teacher, with extra examples near support edges. The network
(14 → 24 → 16 → 3) sees motion, inventory, click state and projected
landing clearances. It has no launch ID or elapsed tick input.

Simulation checks support at the old X before the final horizontal move
and includes outward drift after releasing keys. It assumes air drag .91,
ground drag .546, braking impulse .02548 and a half-width of .30. It
applies an accepted block on the decision tick. The [Survival tests](../CLUTCHES.md)
instead spend one tick aiming before checking the crosshair and clicking.
The simulator omits server latency, off-axis hits, lower ledges and
damage. Its success counts describe simulated launches only.

## Held-out simulation

Each column uses 10,000 new launches. Both vary velocity, start position,
inventory and initial cooldown. The stress set also hides some faces for up
to four ticks and randomly rejects the first click in half the launches.
Rejected attempts cost four ticks and consume no item.

| Outcome | Standard (9926) | Stress (9927) |
| --- | ---: | ---: |
| Full braking alone, stable | 3,433 | 3,524 |
| Full braking with at most one block, stable | 5,524 | 5,142 |
| Stable with policy / teacher | 6,618 / 6,621 | 5,814 / 5,816 |
| Rescues missed by policy | 3 | 2 |
| One-block wins / eligible | 2,090 / 2,091 | 1,618 / 1,618 |
| Genuine two-block wins / eligible | 1,097 / 1,097 | 674 / 674 |
| Any action on a safe coast | 0 / 1,752 | 0 / 1,827 |
| Clicked despite a viable brake-only replay | 0 | 3 |
| Clicked beyond inventory or timing limits | 0 / 3,292 | 0 / 3,256 |
| Click attempts / blocks used | 4,286 / 4,286 | 4,371 / 2,968 |
| Blocks used on failed landings | 2 | 0 |

Both controls replay the same launch. A genuine two-block win requires
both controls to fail, the teacher to succeed with two, and the policy to
settle after two accepted placements. Java matched all 82,604 standard
simulation decisions. At the worked start it used two blocks at outbound
speeds .37, .39 and .40, one at .27 and none at .11. At .11 it still
needed to brake.

The actor alone requests clicks. A legal click is vetoed if full braking
already suffices, the remaining blocks cannot reach the landing, or a
required second click cannot fit. This removed three requests in standard
and two in stress, with no change to total stable landings. Without those
vetoes the actor requested blocks on two physically impossible standard
launches. It spent five blocks on misses in standard and two in stress
with the vetoes off.

Two standard misses and both stress misses were recoverable with braking
alone. The other standard miss needed one block. Of the two standard
blocks spent on failures, one was on that miss. The other was on a launch
where the player was still short of the second face on the last available
tick. The teacher also failed that launch.

## Comparison with always placing

An additional control brakes continuously and spends up to two blocks as
soon as the ray, inventory and cooldown permit it. It saved three more
standard launches and two more stress launches than the learned policy.
The policy saved blocks on the launches where both approaches landed.

| Simulation | Both landed | Control blocks on those landings | Policy blocks on those landings |
| --- | ---: | ---: | ---: |
| Standard | 6,618 | 6,437 | 4,284 |
| Stress | 5,814 | 4,487 | 2,968 |

This comparison uses the same simulated start and inventory for both
controllers. It measures the learned policy with its spending limits.
It does not isolate the effect of the network alone.

## Reproduce the original model

From the worktree root on hp, run the command below to evaluate the
original weights. Omit `--eval` to train and replace the baseline first.

```sh
HEAVY_MEM=2G ~/OpenBot/Shared/bin/heavy-run bash -c '
  export OMP_NUM_THREADS=1 MKL_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1
  /home/ayvyr/bt/neural-lab/venv/bin/python -B neural/clutch/train.py --eval'
```
