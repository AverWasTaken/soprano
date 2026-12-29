# Flight Approach

A sprint jump at a step can drive the player's feet into its face.
[Recorded inputs](../../../reference/RISERS.md) show how turning during
takeoff or pressing a side key changes that. Cadence can also brake for
one tick **on the ground**, release sprint for the jump and then face
the landing. At a rising turn it can run toward an opening before
turning. This gives the player's whole body time to clear a wall.

For the follow-up with the walking network, see [one or two steps before
takeoff](setup/README.md). It repeats the covered starts and keeps the
originally accepted flights unchanged.

## When it runs

The [general jump model](../README.md) handles ordinary jumps. The
client uses Approach on ice, packed ice and blue ice, including when the
landing is slippery. It also uses Approach for a short run at a full
step when the player is within 1.75 blocks of the target, moving toward
it and able to sprint. A right-angle uphill turn with a solid inside
wall gets a second bearing toward the opening. On that bearing the model
can choose one to eight ticks of approach, then steer from the measured
speed and position. In a low tunnel, the launch can come sooner than
it would in open air. The model can release sprint on its last stride
or adjust the final turn for incoming momentum. On covered stairs it
can take a short backward step to make room, coast, or keep a longer
sprint through the jump. It can aim across a tread when the floor
continues, then try a nearer landing when the roof cuts the jump short.

Both networks see terrain, motion, equipment effects and a desired
landing. Neither sees a course ID. They rank 256 sequences. The client
checks the leading proposal with the rounded mouse turn, then tries
others in order if necessary. It checks the rest of a committed jump
again each tick, including how far the player would slide with no
further input. If no sequence is safe, it can decline the jump.

On an isolated full step, a player moving inward can touch down as close
as 0.05 blocks to the near edge while keeping a 0.185-block margin at the
sides. The player must still stop within 0.315 blocks of center on each
axis. This relaxation excludes precise parkour, fences and panes.

## Training

The simulator generated 331,328 maps. Of 457,677 decisions, 455,462 had
at least one safe option. Training uses costs from the simulator, including
flight time, turns and how much room is left for the next jump. Some
chains deliberately take a different safe move to vary the next start.

| Set | Training maps | Validation maps | Validation finishes with Approach alone |
| --- | ---: | ---: | ---: |
| Ice jumps | [44,800](train-ice.tsv) | [2,800](val-ice.tsv) | [2,800](eval-ice.tsv) |
| Late on ice | [16,384](train-brake.tsv) | [4,096](val-brake.tsv) | [4,096](eval-brake.tsv) |
| Close step | [24,576](train-dry.tsv) | [4,096](val-dry.tsv) | [4,088](eval-dry.tsv) |
| At the face | [24,576](train-rush.tsv) | [8,192](val-rush.tsv) | [8,053](eval-rush.tsv) |
| Climb chains | [8,000](train-climbs.tsv) | [1,500](val-climbs.tsv) | [1,496](eval-climbs.tsv) |
| Uphill turn | [65,536](train-bends.tsv) | [8,192](val-bends.tsv) | [8,147](eval-bends.tsv) |
| Enclosed turn | [81,920](train-tunnels.tsv) | [8,192](val-tunnels.tsv) | [8,191](eval-tunnels.tsv) |
| Covered step | [65,536](train-covered.tsv) | [8,192](val-covered.tsv) | [8,034](eval-covered.tsv) |

The network is 768 units wide with three residual blocks and 3,790,336
parameters. It trained locally for [60 epochs](progress.jsonl).
The [selected checkpoint](selected.json) was epoch 47. Of
57,720 validation decisions with a safe option, the first choice
worked on 97.27% and the top three included a safe option on
99.15%. The other 355 decisions had no safe option. They
still count in the complete route tests. [Java](verify.log) matched all
128 [export samples](verify.txt). The [model checksum](model.sha256)
identifies the installed weights.

Earlier experiments covered [sliding](glide/README.md), [turning](backstep/README.md),
[strafing](strafe/README.md), the [ground brake](ground/README.md)
and the [first uphill turns](bend/README.md).
Their results describe the weights and actions available at those times.

## New simulator starts

The two models together use the game's selection rule. Mouse repeats that
test with 0.15-degree steps and aim noise. Earlier swaps in the previous
Approach weights. Fixed tries the same moves in numeric order. All four
use the same physical checks, so Fixed can also finish difficult maps.
The last columns show how often the first choice
worked on accepted jumps. That measures how much searching the policy
saves. A chain can finish several jumps and then fail.

| Set | Starts | Two models | Mouse | Earlier | Fixed | First choice | Fixed first |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Ice jumps | 14,000 | [14,000](held-combo-ice.tsv) | [14,000](held-mouse-ice.tsv) | [14,000](held-control-ice.tsv) | [13,987](held-fixed-ice.tsv) | 96.58% | 0.22% |
| Late on ice | 12,288 | [12,280](held-combo-brake.tsv) | [12,278](held-mouse-brake.tsv) | [12,280](held-control-brake.tsv) | [12,280](held-fixed-brake.tsv) | 99.67% | 0.00% |
| Close step | 16,384 | [16,344](held-combo-dry.tsv) | [16,342](held-mouse-dry.tsv) | [16,344](held-control-dry.tsv) | [16,344](held-fixed-dry.tsv) | 99.66% | 0.00% |
| At the face | 32,768 | [32,174](held-combo-rush.tsv) | [32,146](held-mouse-rush.tsv) | [32,174](held-control-rush.tsv) | [32,174](held-fixed-rush.tsv) | 99.61% | 0.00% |
| Climb chains | 5,000 | [4,974](held-combo-climbs.tsv) | [4,972](held-mouse-climbs.tsv) | [4,974](held-control-climbs.tsv) | [4,745](held-fixed-climbs.tsv) | 99.38% | 5.25% |
| Uphill turn | 32,768 | [32,568](held-combo-bends.tsv) | [32,565](held-mouse-bends.tsv) | [32,568](held-control-bends.tsv) | [32,568](held-fixed-bends.tsv) | 96.73% | 0.82% |
| Enclosed turn | 32,768 | [32,763](held-combo-tunnels.tsv) | [32,723](held-mouse-tunnels.tsv) | [32,763](held-control-tunnels.tsv) | [32,763](held-fixed-tunnels.tsv) | 95.33% | 0.76% |
| Covered step | 32,768 | [32,093](held-combo-covered.tsv) | [32,087](held-mouse-covered.tsv) | [32,093](held-control-covered.tsv) | [32,093](held-fixed-covered.tsv) | 92.72% | 12.19% |
| General Flight | 22,000 | [21,968](held-combo-standard.tsv) | [21,968](held-mouse-standard.tsv) | [21,969](held-control-standard.tsv) | [21,749](held-fixed-standard.tsv) | 99.29% | 2.73% |
| Descending | 8,000 | [7,999](held-combo-descents.tsv) | [7,999](held-mouse-descents.tsv) | [7,999](held-control-descents.tsv) | [7,998](held-fixed-descents.tsv) | 94.77% | 2.07% |

Across 208,744 starts, the two models completed 207,163 maps and
landed 404,023 jumps. On the other 1,581 maps they declined a jump. No accepted jump produced a side collision or fall. The
[straight approach](held-straight-bends.tsv) only completed
2,598 of 32,768
uphill turns. With the opening as a second bearing, Approach finished
32,568. Using the [previous weights](held-control-bends.tsv)
with that same bearing, the first choice worked on 88.66%
of accepted turns, compared with 96.73% for these weights.

On enclosed turns the [straight launch](held-straight-tunnels.tsv) finished
883 of 32,768.
Turning before takeoff finished 32,763.
The [earlier network](held-control-tunnels.tsv) using the same new
inputs and physical checks put a valid option first on
58.11% of accepted turns. This network did so on
95.33%. On [covered stairs](held-control-covered.tsv)
that comparison was 32.11% and 92.72%.

On the general parkour set, the previous weights finished one more map
than these weights. Lane 3093 took a different first jump on an uphill
turn. At the second rise the player still had about 0.156 blocks per
tick of speed across the new heading. Cadence found no safe jump there.

## Measured in Minecraft 26.4

[The client recorder](../../../reference/RISERS.md) resets a real
LocalPlayer for every start. Each step test includes stone and three
kinds of ice. The tunnel tests add walls on both sides, eight orientations,
three heights, Speed II, Slowness, Jump Boost I and II and hunger.
Covered stairs vary the direction and depth of the first tread. The
fourth seed introduces new starts across all three sets.
These tests isolate the network and movement physics. Connected game runs separately measure pathfinding,
mouse control, live changes and speed relative to Soprano.

| Capture | Seed | Starts | Accepted | First choice | Declined | Ticks |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Step](climb.tsv.gz) | 43570217 | 2,304 | 2,298 | 2,286 | 6 | 66,747 |
| [Tunnel](climb-tunnels.tsv.gz) | 43570217 | 4,608 | 4,607 | 4,368 | 1 | 135,743 |
| [Covered](climb-covered.tsv.gz) | 43570217 | 2,304 | 2,181 | 860 | 123 | 56,885 |
| [Step](fresh.tsv.gz) | 78330427 | 2,304 | 2,302 | 2,293 | 2 | 66,856 |
| [Tunnel](fresh-tunnels.tsv.gz) | 78330427 | 4,608 | 4,606 | 4,350 | 2 | 135,751 |
| [Covered](fresh-covered.tsv.gz) | 78330427 | 2,304 | 2,168 | 882 | 136 | 56,473 |
| [Step](blind.tsv.gz) | 21994339 | 2,304 | 2,293 | 2,284 | 11 | 66,611 |
| [Tunnel](blind-tunnels.tsv.gz) | 21994339 | 4,608 | 4,606 | 4,368 | 2 | 135,869 |
| [Covered](blind-covered.tsv.gz) | 21994339 | 2,304 | 2,189 | 867 | 115 | 57,212 |
| [Step](hold.tsv.gz) | 99726129 | 2,304 | 2,294 | 2,276 | 10 | 66,635 |
| [Tunnel](hold-tunnels.tsv.gz) | 99726129 | 4,608 | 4,608 | 4,357 | 0 | 135,874 |
| [Covered](hold-covered.tsv.gz) | 99726129 | 2,304 | 2,189 | 885 | 115 | 57,174 |

The covered stair captures were refreshed after changes to how the controller prioritizes jumps and where it first aims on long covered steps. “First choice” now means the jump at rank zero in the controller’s priority order. Every start was accepted or declined exactly as before.

All 36,341 accepted jumps cleared the face, landed and stayed on
the checked surface for 18 ticks after input stopped. There were 523 starts
where no safe jump was found. The headless replay matched all 1,037,830
recorded ticks through the end of release. Each accepted jump has a digest
of inputs, contact and sprint flags, position and velocity. A refused
jump has no movement trace.

The [paired counts](paired.tsv) use the same positions, velocities,
surfaces and effects for 18,432 starts in both versions.
The new controller retained all 17,984 earlier successes and finished
429 more. All of these gains came from the 11,520 repeated turn tests.
On the jumps that both versions took, Cadence was 372 ticks slower
in total through touchdown. Changes include the expanded takeoff options
and the network. The old-weight simulator comparisons above isolate the
change in weights.

## Connected cave and stair routes

Each [development run](minecraft-turns.tsv) paired Cadence with ordinary
Soprano on the same 16 courses. These include 12 uphill turns, two
underground routes and two staircases. The controller took 1,414 ticks
against Soprano's 1,568, including the wait to settle. It won all 16
pairs on time and controlled all 1,177 active movement ticks. It cleared
23 of 23 climbs without contact at the step face. Soprano cleared 13 of
23 cleanly. Five other contact ticks remained on level turns in Basin
and Crawl.

The earlier development build took 1,437 ticks on a separate run. The
largest change on the staircases was the low roof. It took 102 ticks
before the change, 86 after it and 91 for Soprano in both runs. This
small sample includes timing variation in pathfinding and the game.

## Reproduce

Run from the worktree root with a JDK and the [training environment](../../../LEARNING.md).
Use fresh directories. Training and comparing are separate operations.
The comparison defaults to the installed actors. Supply a second argument
to the comparison script for an optional previous Approach binary. The
[earlier uphill trial](bend/model.sha256) identifies the previous one.

```sh
PY=python3 bash neural/train-approach.sh neural/build/approach-replica
bash neural/check-approach.sh neural/build/approach-check
model=src/main/resources/assets/soprano/cadence/Cadence-1-Approach.bin
samples=neural/results/parkour/approach
neural/run verify --approaches "$model" "$samples"/*.tsv.gz
python3 -B neural/reference/approaches.py "$samples" --previous "$samples/bend" | cmp - "$samples/paired.tsv"
```
