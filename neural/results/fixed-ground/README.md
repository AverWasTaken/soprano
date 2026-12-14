# Comparing the two Cadence builds on the same hillside

Both builds completed the ten [outdoor routes](../../reference/BENCHMARK_OUTSIDE.md)
in Minecraft Java 26.4. On the long downhill route the revised controller
saved seven ticks, or 0.35 seconds at 20 ticks per second. The other nine
routes together took one tick less. This is one paired run per course.

| Measurement | Installed snapshot | Downhill revision |
| --- | ---: | ---: |
| Long downhill, goal request to stop | 269 ticks | 262 ticks |
| Long downhill, first movement to arrival | 258 ticks | 251 ticks |
| Sprint jumps on the 12 one-block drops there | 1 | 4 |
| All ten routes, goal request to stop | 2,473 ticks | 2,465 ticks |
| All ten routes, first movement to arrival | 2,342 ticks | 2,334 ticks |
| Sprint jumps on all 25 one-block drops | 3 | 9 |
| Continuous sprint on those drops | 24 | 23 |
| Clean uphill jumps | 51 of 51 | 51 of 51 |
| Movement ticks with a Cadence command | 2,197 of 2,197 | 2,172 of 2,172 |

On the long downhill the revised player jumped at ticks 88, 123, 155 and
185. Each jump carried it over four blocks horizontally. The
[descent log](events.tsv) counts continuous sprint from the last four
approach ticks through landing. The player briefly released sprint on
the approach to tick 155 and sprinted at takeoff. Both builds slowed
down for the final drop and landed within 0.3 blocks horizontally of
the takeoff point. [Stock Soprano](courses.tsv) missed the downhill finish
in both runs and completed the other nine routes.

## What was held constant

The [two runs](runs.tsv) used normal movement settings with Cadence first,
the same six sets of weights and a fresh copy of the same server region
from seed 26040601. The installed snapshot was built at `3640ecc9a`.
The revision was built at `0c2929c9e` and loaded an external copy of
the bundled Distilled walking model. The file hashes identify the jars,
walking model and starting region. The [earlier comparison](../open-ground/README.md)
let the game generate the region again, which changed some routes.

A* chose the same initial nodes across builds in all 20 comparisons,
including the stock controls. The recorded block names and collision
boxes along those routes also matched except at one cell on Meadow.
At (302, 68, 387) one server recorded dirt and the other recorded a grass
block of the same size. This is why Meadow has `same_layout=0` in the
[course table](courses.tsv). Both attempts took 190 travel ticks there.
The servers continued to simulate the world after copying the region.

See the [combined counts](summary.tsv) and the separate
[12 constructed descents](../downhills/README.md) for closer-spaced
stairs, low roofs, short stops and Speed II.
