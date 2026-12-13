# High-speed approaches in Minecraft Java 26.4

All seven models completed all 12 [courses](../../reference/COURSES.md)
in the [packaged Fabric client](runs.tsv). These attempts test speed
and stopping together. They are separate from both [landings](../landings-drift/README.md)
and the main game comparison. Each time includes planning, movement and
eight idle grounded ticks in the goal.

The [paired Soprano controls](courses.tsv) completed 28 of 84 attempts.
They finished the stone, stone with Slow Falling, ice to stone and
two-turn ice bridge courses every time. They fell from the final ice
block seven times and stopped outside the goal 49 times. The four shared
finishes are the only basis for timing against stock. The 12-course
column can be compared across the Cadence models, which all finished.

| Model | Ticks over 12 courses | Ticks on four shared finishes | Stock on those four | Jumps | Controller p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 1,825 | 652 | 797 | 113 | 4.40 ms |
| Direct | 2,031 | 665 | 796 | 80 | 3.60 ms |
| Distilled | 2,003 | 663 | 795 | 80 | 3.59 ms |
| Full | 1,984 | 665 | 795 | 82 | 39.59 ms |
| Medium | 1,862 | 633 | 796 | 110 | 16.29 ms |
| Takeoff | 1,852 | 631 | 796 | 111 | 3.64 ms |
| Takeoff-Full | 1,853 | 633 | 797 | 111 | 35.98 ms |

Baseline finished quickest here and was the only model to miss on
the [previous build](../runways-before/README.md). It still had the
largest stop error on this build at 0.462 blocks from center. On
`freezing`, the new brake fired at player tick 3799 with forward
velocity 0.0331 blocks per tick. The player stopped 0.269 blocks from
center. See **Speed & stops** in the offline results to replay the
controlled slide with or without that brake.

All models took 163 ticks on stone. The compact Takeoff student saved
49 ticks against Distilled on blue ice with Slow Falling and 26 on
stone with Slow Falling. On blue ice under the low roof, Distilled
finished five ticks sooner than Takeoff. The large model has no clear
speed advantage over its students on these courses.

The [summary](summary.tsv) includes travel and stopping time, stalls,
overshoots and controller activity. The [latency samples](latency.tsv.gz)
include observation, network and safety checks. Across 11,752 controller
calls the two teachers exceeded 50 ms on 17 calls. None of the other
models exceeded 50 ms in this test.
