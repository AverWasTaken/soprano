# Connected-player physics in Minecraft Java 26.4

These [predictions](predictions.tsv.gz) use the real player and the final
movement keys accepted by Cadence. A test-only hook took a fresh copy of the
player and terrain before each action. It predicted one tick, then compared
it with the next state recorded by the client on a local vanilla server.
The regular Fabric benchmark excludes this extra simulation.

The [first run](../live-physics-before/summary.tsv) missed seven of 3,297
actions. On the shaft, two new forward presses started sprints inside
the double-tap window. On slime, five takeoffs after crouching to suppress
a bounce could not immediately sprint. The largest position error was
0.2414 blocks. The simulator already kept the previous input in continuous
sessions. A new live prediction lost it. Commit `2bcc651f4` keeps the input
and sprint window in the snapshot. The guards now also respect the
player's configured double-tap interval and the no-sprint setting.

The [repeat](summary.tsv) matched all 3,310 accepted inputs across 37
courses, including 198 takeoffs. The largest measured position and
velocity differences were both zero. The jump, sprint and ground flags
all agreed. Shaft ticks 58 and 60 now predict a sprint, and slime ticks
27, 39, 51, 63 and 75 predict a jump without a sprint. These were the seven
discrepancies in the [original samples](../live-physics-before/predictions.tsv.gz).

Both runs use the bundled Distilled policy and an unoptimized Fabric jar
with named internal classes. The summaries identify the exact builds.
`yaw_error` records the difference between camera and movement direction.
Soprano can look in a different direction from the applied input.
The client movement check uses the applied direction.

To [repeat the check](../../reference/COURSES.md#check-an-input-against-the-connected-player),
run the probe on all courses and analyze with `--strict`. This only tests
inputs the controller sent. The [separate reference](../../README.md#reproduce-the-checks)
runs scripted inputs uninterrupted, including movements the live
controller normally hands back to Soprano.
