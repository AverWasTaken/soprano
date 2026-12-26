# A low pocket behind a raised corner

On the first [eight longer cave trips](../../reference/COURSES.md),
Distilled completed six and stock Soprano completed seven in normal mode.
The [runs](runs.tsv) used the same packaged jar as the preceding
[icy turns](../landings-drift/README.md). Both attempts ended without a path on
`outcrop`. On `horseshoe` stock finished in 449 ticks, while the player
with Cadence enabled could no longer reach the goal at tick 299.

## Reproducing the turn

At course tick 264 the player was running east at (409.917, 27, 421.519).
The next sprint jump crossed the first raised block without touching it.
The route ran over (411, 28, 421), went around a hole via (412, 28, 422)
and returned to (413, 28, 421). At tick 278 the player landed at
(412.700, 26, 421.661). The floor was only one block below takeoff,
so the landing passed the previous drop and support checks. Three sides
had two-block walls and the fourth opened onto a ravine. Soprano could
neither jump out nor break or place blocks under the test rules.

[SafetyCheck](../../headless/baritone/pathing/neural/SafetyCheck.java)
replays the initial velocity, key proposal and local geometry in both
orientations. The old guard accepts the jump. The new guard rejects it
and permits the same shortcut when there is a flat exit or an ordinary
step. An isolated landing called for by the planner can still be valid.
The check is local and cannot establish that a longer way back exists.

## Other outcomes

In Fast Mode both sides finished six trips, including `horseshoe`. They
lost health on `outcrop` and `squeeze`. The [course rows](courses.tsv)
record 46 and 23 player ticks respectively since the last applied
Cadence input. Both falls were under ordinary movement after a handoff.
Fast Mode can plan damaging falls. In this benchmark any damage counts
as a failure. These trials precede the new guard and are separate from
the final comparison.
