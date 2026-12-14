# Running down natural hills in Java 26.4

Each [build](runs.tsv) ran all ten [surface routes](../../reference/BENCHMARK_OUTSIDE.md)
in a new server world on seed 26040601. Both used the same six trained
networks and ran Cadence before stock Soprano. The snapshot used its
bundled walking model. The revised jar loaded an identical copy through
the Distilled setting. The mod received one goal per course.

## Descent from the hill

Both worlds had the same starting route and collision geometry around
the long descent. The player started at (424, 86, 403) and finished at
(356, 71, 392). The [individual descents](events.tsv) show when the feet
left the ground, whether there was an upward sprint impulse and how fast
the player was moving at touchdown.

| Build | Total ticks | Travel ticks | Sprint jumps down one block | Sprint held through approach and landing |
| --- | ---: | ---: | ---: | ---: |
| Snapshot | 270 | 258 | 1 / 12 | 11 / 12 |
| Revised | 263 | 251 | 4 / 12 | 10 / 12 |

The revision still ran off the closely spaced upper steps. It jumped
the longer stretches at ticks 89, 124, 156 and 186. Horizontal speed
at each of these landings was above 0.28 blocks per tick, compared with
about 0.20 to 0.22 after a running step. A quick release at the end
of the preceding fall counted against continuous sprint even though
the player sprint-jumped at tick 156. Both builds braked at the final
drop to stop at the goal. Both stock controls overshot the finish.

## Variation between worlds

The [attempts](courses.tsv) identify the original A* route and nearby
geometry with a SHA-256 digest. It includes the route in order and
sorted collision boxes within three cells horizontally, two below
and three above its nodes. Boxes recorded only near a player's detour
are excluded. A matching digest checks that area, not the whole world.

Both builds finished 10 of 10. The revised controller supplied all
2,207 active inputs, with 52 clean climbs out of 52 and three ticks
touching a side. On the nine courses that its paired stock player also
finished, it took 2,239 ticks versus 2,541 for stock. All attempts
including misses appear in the [totals](summary.tsv).

Compared with the snapshot, the revision took 10 fewer ticks over the
five matching initial routes and 22 more over all ten. The two worlds
differed on the other five. On Ridgeline the initial route had two
rises in the snapshot world and seven in the later world. Cadence took
46 more ticks there and the stock control took 35 more. Comparing all
ten totals cannot isolate a change in the controller. The [subsequent comparison](../fixed-ground/README.md)
starts every player from a copy of the same generated
region to avoid this source of variation.

The terrain checker also found a non-solid layer of leaf litter at the
Ridgeline start in the snapshot world. Its grass support and starting
height were unchanged. Neither recording contained a colliding box at
the player's feet or head. The audit now reports passable plants
separately and still rejects obstructions, a different floor height
or a disconnected route.
