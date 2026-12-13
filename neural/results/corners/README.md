# Cadence-1 Corner

In a one-block-wide tunnel a diagonal turn can make the player's shoulder
catch the wall, even when the previous jump cleared the step. The earlier
[ledge model](ledge/README.md) activated beside a drop. This version can
also steer into a passage with solid ground under the entire turn.

[Corner](../../../src/main/java/baritone/pathing/neural/Corner.java)
uses 25 inputs to rank 128 combinations of heading, timing, sprint and brake
controls. The player can approach from the side or diagonally. The new
observation uses the sign of the friction input to distinguish solid
ground from a ledge. The original dry and icy ledge values stay the same.
A fresh simulation checks the next turn, including the slide with the
keys released. A missing floor, blocked exit or unexpected slide invalidates
the maneuver. The game checks again on each tick using the actual mouse
angle. Ice is allowed on the incoming ledge. The exit requires solid ground.

## Minecraft 26.4

[Sixteen paired trips per build](minecraft-turns.tsv) cover two confined
cave routes, a covered staircase, a deep staircase and twelve uphill bends.
Each Cadence run used Distilled. The Soprano control ran on the same map.
Ticks count the whole trip including planning. Contacts count every tick
with a horizontal collision, including a slight touch. Active movement
excludes waiting for a path and settling at the goal.

| Build | Driver | Finished | Ticks | Contacts | Clean climbs | Cadence inputs / active |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Before | Cadence | 16 / 16 | 1,413 | 4 | 23 / 23 | 1,176 / 1,176 |
| Before | Soprano | 16 / 16 | 1,566 | 70 | 13 / 23 | — |
| After | Cadence | 16 / 16 | 1,410 | 0 | 23 / 23 | 1,174 / 1,174 |
| After | Soprano | 16 / 16 | 1,572 | 75 | 13 / 23 | — |

The earlier run had two contacts in Basin and two in Crawl. The new
run had none in either cave and cleared all 23 climbs. It took three
fewer ticks than the earlier run across the whole set. The main gain is
cleaner turns. The new run took 162 fewer ticks than Soprano and used
Cadence for every active input. The 95th percentile for controller time
was 4.41 ms. The 95th percentile for inference alone was 3.56 ms.
No controller tick exceeded the 50 ms game tick.

These development runs have one attempt per course. The two Soprano
controls show how timing can vary between launches.

## Training and tests

The [training run](progress.jsonl) used 65,536 starts per terrain type
and evaluated the validation set at the end of each of 52 epochs.
[Epoch 36](selected.json) was selected before testing. The dry
passages randomize the approach, ceiling, wall, movement speed, starting
velocity and sprint permission across eight directions. The model uses
384 units and two residual blocks, with 650,624 parameters. The
[Java check](verify.log) compares 128 sets of scores to PyTorch.

Each row below uses 16,384 held-out starts. All three orders try the same
safe actions. The earlier network sees its original ledge features when
asked to rank a level turn. Only the current build uses this new turn in
Minecraft. First and First three count starts that found a safe turn in
that many choices. Checks and ticks count successful turns.

| Terrain | Order | Finished | First | First three | Checks | Ticks |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Dry ledge | [Corner](held-plain-current.tsv) | 16,177 | 15,894 | 16,076 | 17,060 | 109,345 |
| Dry ledge | [Earlier weights](held-plain-previous.tsv) | 16,177 | 15,419 | 15,935 | 18,585 | 109,667 |
| Dry ledge | [Fixed order](held-plain-fixed.tsv) | 16,177 | 12,230 | 12,230 | 67,268 | 111,989 |
| Icy ledge | [Corner](held-ice-current.tsv) | 15,406 | 13,534 | 14,568 | 23,829 | 165,665 |
| Icy ledge | [Earlier weights](held-ice-previous.tsv) | 15,406 | 13,444 | 14,486 | 24,186 | 165,337 |
| Icy ledge | [Fixed order](held-ice-fixed.tsv) | 15,406 | 9,300 | 10,399 | 135,016 | 179,278 |
| Level passage | [Corner](held-supported-current.tsv) | 16,376 | 16,249 | 16,343 | 16,688 | 87,528 |
| Level passage | [Earlier weights](held-supported-previous.tsv) | 16,376 | 14,740 | 15,746 | 22,957 | 89,969 |
| Level passage | [Fixed order](held-supported-fixed.tsv) | 16,376 | 13,236 | 13,276 | 48,954 | 90,195 |

## Reproduce

Run from the project root in the [training environment](../../LEARNING.md).
Supply the old weights to repeat the comparison. Set `QUICK=1` for a short
test of training, export and inference.

```sh
git show b113975ae:src/main/resources/assets/soprano/cadence/Cadence-1-Corner.bin > neural/build/ledge.bin
PY=python3 bash neural/train-corners.sh neural/build/turn-replica neural/build/ledge.bin
sha256sum -c neural/results/corners/model.sha256
```
