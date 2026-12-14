# Icy turns and slime landings in Minecraft Java 26.4

This is the [packaged mod](runs.tsv) after the [slow drift fix](../runways-before/README.md).
Each model attempted three [regression courses](../../reference/COURSES.md#check-difficult-landings)
and six additional ice turns with paired controls. The changes included
reversing the bend, shortening the runout, switching to packed ice,
adding Speed II or Jump Boost II and lowering the ceiling.

Cadence finished all 63 attempts. There were zero stalls, falls and
overshoots. Soprano with Cadence disabled completed the slime course
seven times, fell 47 times and stopped outside the goal nine times.
Timing against stock is only possible on the double slime landing. That
course took 94 to 99 ticks with Cadence and 192 to 195 ticks without it.

| Model | Ticks over nine finishes | Jumps | Applied controls | Safety overrides | Controller p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 1,284 | 34 | 740 | 113 | 4.19 ms |
| Direct | 1,366 | 13 | 693 | 68 | 3.59 ms |
| Distilled | 1,381 | 11 | 708 | 68 | 3.68 ms |
| Full | 1,362 | 14 | 690 | 61 | 36.39 ms |
| Medium | 1,343 | 17 | 678 | 74 | 16.10 ms |
| Takeoff | 1,353 | 17 | 678 | 82 | 3.71 ms |
| Takeoff-Full | 1,347 | 17 | 679 | 72 | 36.99 ms |

Applied controls include the listed overrides. Soprano still drives
parts of the trip, and its guard can veto a model action and resume
ordinary movement. The [individual attempts](courses.tsv) and
[group totals](summary.tsv) track this. Among 5,074 [timed decisions](latency.tsv.gz),
the teachers exceeded 50 ms on six occasions. No other model did so.

In the results page, choose **Landings → Takeoff → Low ice return**.
Select **Steering on ice** to go straight to tick 123. The movement
angle was −135.20° while the camera yaw stayed at zero. The
[previous build](../landings-align/README.md) used this correction on
other approaches. The [controlled inputs](../landings-brake/README.md)
reproduce the same initial states without assuming that two live runs
will enter the last turn at exactly the same speed.
