# Sprinting down a hill in Minecraft Java 26.4

The [recordings](artifacts.tsv) compare snapshot `3640ecc9a` and build
`0c2929c9e`. Both use the same six networks, client and server version,
world seed, starting order and planned routes. The comparison also checks
the collision boxes around each route. Each build ran each course once
with Cadence active and once with it disabled. These courses were used
during development. The measurements describe these runs.

All 48 attempts finished. Over 12 courses the revised build took
1,448 ticks, down from 1,500, including pathfinding and the stop at the goal.
Travel accounted for 51 of the 52 ticks saved. The two terrace runs saved
29 ticks. Cadence sprint-jumped all eight drops, up from one.
Stock Soprano took 1,647 ticks paired with the revision and
1,645 paired with the earlier build.

## Where speed changed

The first three numbers are ticks from the goal request to a complete
stop. Travel saved compares the earlier Cadence run with the revised one
from first movement through first grounded arrival. The last two columns
show sprint jumps divided by [dry one-block drops](steps.tsv).

| Course | Stock | Earlier | Revised | Travel saved | Earlier jumps | Revised jumps |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Long run after a step | 150 | 134 | 127 | 5 | 0/1 | 1/1 |
| Step at the start | 93 | 81 | 79 | 3 | 1/1 | 1/1 |
| Long terraces | 200 | 178 | 164 | 14 | 0/4 | 4/4 |
| Uneven terraces | 161 | 146 | 131 | 15 | 1/4 | 4/4 |
| Speed II descent | 134 | 130 | 130 | 0 | 0/3 | 0/3 |
| Jump Boost II descent | 182 | 166 | 161 | 5 | 1/3 | 3/3 |
| Diagonal hillside | 142 | 126 | 119 | 7 | 1/3 | 3/3 |
| Deep staircase | 119 | 109 | 107 | 2 | 1/2 | 1/2 |
| Under a low roof | 143 | 127 | 127 | 0 | 1/2 | 1/2 |
| Goal below the edge | 76 | 70 | 70 | 0 | 0/1 | 0/1 |
| Downhill without sprint | 147 | 144 | 144 | 0 | 0/2 | 0/2 |
| Turn at the bottom | 100 | 89 | 89 | 0 | 0/1 | 0/1 |
| Total | 1647 | 1500 | 1448 | 51 | 6/27 | 18/27 |

On the long run after a step, the earlier build held sprint but ran
off the lip. The horizontal distance on its landing tick was
0.2044 blocks. The revision launched on tick 30
and travelled 0.2882 blocks on its landing tick. It also
had room to coast to a stop if further input was interrupted.

The [paired trials](pairs.tsv) count a drop from the last grounded
sample to the next landing. A two-block descent in one fall is excluded.
A sprint jump requires a jump input, actual upward movement and sprint
on takeoff. Held sprint uses the last four approach ticks and continues
through landing. It excludes any initial wait for A*. The earlier build
kept sprint on 23 of 27 drops and the revision on
24 of 27. Sprint was disabled on two of the other three drops. The
last was a stop at the foot of the step. With Speed II, Cadence kept
sprinting on all three drops and stayed on the ground until each edge.

On the deep staircase the snapshot chose to walk on ticks 34 through
39. The revision kept sprinting, landed on the second step at tick 45
and finished two ticks sooner. The player stood on the back half of
the landing while its center was already over the next step. The safety
check now recognizes this contact only with measured support, two
planned steps and solid ground on the following tread.

The [totals](totals.tsv) count active movement or jump keys. On the revised
courses the walking network supplied 1,034 active inputs and Flight
supplied 258. No safety fallback or handoff to stock movement was needed.
Controller time at p95 rose from 4.01 to 5.51 ms on HP. The slowest call
took 24.19 ms. This includes collision checks and logging. All runs kept
full health with zero wall contacts, falls, stalls, replans or overshoots.

## How it picks a jump

[Flight](../../../src/main/java/baritone/pathing/neural/Flight.java)
can aim along the flat ground below a step. It compares the predicted
touchdown with straight sprinting for the same number of ticks. It must
gain more than 0.12 blocks and still have space to stop. It also checks
headroom, full support, fall distance, the rounded movement direction
and the next turn. It rechecks the remaining flight against live blocks.
Speed II can make running faster. A nearby stop can make jumping unsafe.

On consecutive steps, the walking network can prefer easing off the
sprint. The controller considers its highest-ranked straight sprint if a
projection reaches a supported lower tread and a safe stop. It checks
the actual movement input again before submitting it. An intentional
brake still has priority.

## Recheck

Run the [two-build comparison](../../reference/COURSES.md#compare-sprinting-downhill-across-two-builds)
for the real course measurements. To sample different takeoff positions,
velocities, movement effects and mouse rounding in the simulator, run

```sh
neural/run compile
java -XX:ActiveProcessorCount=2 -Xmx256m -cp neural/build/classes \
  baritone.pathing.neural.DownhillCheck \
  src/main/resources/assets/soprano/cadence/Cadence-1-Flight.bin 8192
```

The fixed seed produced 7,362 accepted sprint jumps, of which 4,882 were
immediate. The simulator rechecked all 116,480 inputs and remaining
trajectories before applying them. At touchdown the average gain over sprinting was 0.7486 blocks
and the smallest gain was 0.2648. The other 830 starts declined this
maneuver. The sample tests one decision at a time. The paired client
tracks above measure complete routes.
