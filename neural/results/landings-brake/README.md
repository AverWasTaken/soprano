# Sliding past the side of an ice goal

The [one-tick brake](../landings-coast/README.md) fixed the four earlier
approaches in the reference player. In the next [paired test](courses.tsv)
of the packaged mod, the seven models completed 60 of 63 attempts on
nine courses. Stock Soprano completed the double slime landing in each
run and missed or fell at all eight ice finishes.

Baseline fell on the narrow ice turn and under the low ceiling. Takeoff
also fell under the low ceiling. The last Cadence input had a safe slide
to a neighboring block. After the model tried to accelerate again the
guard refused it. A straight brake still left the player too far to the
side, so Soprano regained control and accelerated off the end.

## Replaying the same two Baseline approaches

The [input scripts](../../reference/cases/baritone/pathing/neural/Trials.java)
copy the position and velocity at the veto in client ticks 807 and 3066.
The finish is centered at (0.5, 0, 2.5) in local coordinates. For each
test, a fresh Minecraft 26.4 LocalPlayer starts grounded and releases
the keys after the stated action. These numbers are distance from center
in blocks after 64 ticks.

| Input | Narrow turn | Low ceiling |
| --- | ---: | ---: |
| Release immediately | 0.554 | 0.861 |
| Brake one tick along incoming motion | 0.532 | 0.838 |
| Steer one tick toward the center from the projected stop | 0.273 | 0.577 |
| Steer two ticks in that direction | — | 0.294 |
| Sprint ahead five ticks | Fell | Fell |

The two forward tests landed 40 blocks lower. The dash means the
narrow turn needed only one input. These trials extend the previous
229 unchanged scripts by 576 ticks. The [physics gallery](../../README.md#reproduce-the-checks)
labels the two approaches **Offset** and **Roof**.

Cadence now tests a sideways correction on ice after a rejected final
approach when coasting and braking both miss the center. It uses the
actual aim Soprano can apply. A single input must leave a supported stop
even if all subsequent keys are released. If a second input is necessary,
the predicted pair must also stop within 0.32 blocks of center at the
correct height. Only one input is sent. The next tick checks the world,
player and model decision again. The existing goal and cancellation tests
still decide when the trip finishes.
