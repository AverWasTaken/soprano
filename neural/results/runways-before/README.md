# Slow drift out of a goal

The [first packaged comparison of long approaches](courses.tsv)
completed 83 of 84 attempts with Cadence. The [same build](runs.tsv)
also ran the [icy turn retest](../landings-align/README.md). The only
miss on the long approaches occurred with Baseline during `freezing`,
a 52-block run that starts on stone and ends on blue ice.

The player entered the finish block at course tick 135 and came to
rest less than 0.007 blocks beyond its far side. At tick 140 the player
was 0.237 blocks past center in the direction of travel, with 0.030
blocks per tick of forward velocity. The safety check had stopped
considering a brake below 0.04 blocks per tick. The player kept coasting.

## Controlled input test

The last two [26.4 input scripts](../../reference/cases/baritone/pathing/neural/Trials.java)
replay client tick 3783 on blue ice. Each starts at the same position
and velocity. The goal center is (0.5, 0, 2.5). After 64 ticks, both
the game and the simulator measured the following.

| Input | Final X | Final Z | Distance from center | Feet inside goal |
| --- | ---: | ---: | ---: | --- |
| Coast | 0.481 | 3.007 | 0.507 | No |
| Brake one tick | 0.479 | 2.790 | 0.290 | Yes |

Search **Runout** in the physics gallery to see both tests. The correction
uses the predicted rest position. A slow slide that would cross the
boundary can trigger a brake along the actual drift. The controller checks
the resulting movement and only sends the brake if it is safe and reduces
the stopping error. Slow motion that will stay in the goal keeps the
original behavior.
