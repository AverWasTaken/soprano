# Braking on the last ice turn

The initial [connected-client trial](../landings-before/courses.tsv) caught
the bundled student falling off the wide corner. The existing safety
check rejected acceleration. Soprano regained control in the same tick,
then accelerated again and reached the goal with enough momentum to
slide off the far edge. The player had two planned edges left even though
the goal was already within gliding distance.

The first fix at `6317aeed6` let Cadence release the keys when the full
slide would stop within 0.32 blocks of the center at the correct height.
The [seven-model rerun](courses.tsv) showed that this worked on both
turns for Distilled, Full, Takeoff and Takeoff-Full. Medium and Baseline
fell on the narrow turn. Direct fell on the wide turn. All seven finished
the double slime landing. The table includes the actual paired stock runs.

## Same start, three inputs

The [reference scripts](../../reference/cases/baritone/pathing/neural/Trials.java)
use the position and horizontal velocity at which the guard first refused
to accelerate on each of those four failed approaches. The fixed player
starts grounded on the same width of blue ice. The goal is the center of
the last block. Each input runs for 64 ticks on a fresh 26.4 LocalPlayer.

| Original approach | Release all keys | Brake one tick | Sprint forward five ticks |
| --- | ---: | ---: | --- |
| Distilled, wide | 0.286 | 0.176 | Fell |
| Medium, narrow | 0.401 | 0.183 | Fell |
| Baseline, narrow | 0.370 | 0.154 | Fell |
| Direct, wide | 0.486 | 0.289 | Fell |

Numbers give horizontal distance from center in blocks after stopping.
Braking presses back along the incoming velocity. The forward test uses
the refused heading. All keys are released after the listed input. Every
forward test ended on the staging pad 40 blocks below. These are controlled
inputs, separate from the planners' actual decisions in a fresh game.

`neural/run verify` compares the 12 traces, including the falls, one tick
at a time and continuously. They follow the original 217 unchanged trials
in the [recording](../../reference/minecraft-26.4.tsv.gz). The verifier
includes the pad placed by the [server scenario](../../reference/scenarios.json).
Without it the prediction kept falling at the bottom of all four drops.

The second fix at `ae758b7a5` evaluates one backward press if coasting would
miss. It checks the angle Soprano will actually apply, the complete slide,
the supporting floor and the goal height. The guard still reevaluates
the next tick. `neural/run safety` checks these starts with the original
two edges, a wrong braking angle, missing support and a wrong-height goal.
