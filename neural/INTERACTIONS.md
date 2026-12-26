# Cadence-3 interaction experiment

This branch adds optional climbs and current crossings for Fabric 26.4. Cadence-1
still handles ordinary running. The new networks ship inside the jar and
run on the CPU. They need no accounts, downloads or model selection.

## Trying it

In Survival with default settings, put cobblestone in the hotbar and run
the following command.

```text
#cadenceInteractions true
```

Use `#goto` with coordinates beyond a ledge, or give a Y level such as
`#goto 100` when a waterfall leads to that height. The setting defaults
to off. Use `#cadenceInteractions false` to disable the block moves.
For making a new waterfall, also enable `#allowSwimming true` and carry
a filled water bucket. Either switch permits an existing waterfall climb
with Cadence enabled. The mod leaves the other settings unchanged.

The moves need Cadence movement, sprint, enough food and more than six
health points. Leave smooth look off. Block moves require `allowPlace`
and `allowParkourAscend`. With free look on, leave block free look off
for visible aim. A solid floor below the run lets Cadence use these moves
without enabling parkour over gaps. Climbing streams needs `sprintInWater`.
Pouring water also needs placement and `allowWaterBucketFall`.
The new moves stay out of the Nether and out of active AltoClef tasks
such as `#gamer`. They only run while the custom goal process has control.

## What the models decide

* With eight to ten blocks of runway before a three-block rise, the staircase
  model uses speed, distance and terrain to choose when to launch and where
  to put two separate steps. Soprano keeps sprinting, places one block during
  the first jump, then places the bottom and top of the second step in
  the same airborne jump. It jumps again on the first tick after each
  landing. A natural shelf can replace the first step, the base of the
  second step, or both. A two-block stump can replace the entire second
  step. The run spends zero to three expendable full blocks from a single
  stack. Keep blocks available even on a natural staircase so the planner
  considers these routes. Placing both blocks of the second
  step in flight requires a right-click interval of at most four ticks.
  The mod checks each hit against the real crosshair.
  It can carry speed from a previous climb, including a natural step
  between walls. It considers grass and leaf litter when choosing clear
  landing blocks and avoids placing through the plants.
  To try it, start 12–20 blocks from the wall, face it squarely and set
  a goal several blocks past the lip. Use a stack of cobblestone so the
  pathfinder has room to spend three.
* If the straight sprint would miss, a second network can shorten one or
  more jumps by steering briefly left and right while keeping forward and
  sprint pressed. This requires a centered approach. At the first landing
  the controller can change the next support or flight to match the measured
  speed. All candidate cells must have passed the planner's placement checks
  and use the same number of blocks. A lost or unconfirmed block still
  causes a replan.
* Five to seven blocks before a two-block wall, the same model can vault
  it in two sprint jumps. It places one block during the first jump and
  immediately jumps off it. Short approaches need room for a deeper landing.
  With four blocks of runway, the step model sees approach distance and speed.
  It chooses whether to place against the wall or on the floor one block
  farther back, when to jump and how long to coast. A local simulation
  checks the landing under two different placement delays. Soprano aims
  at the support, checks the actual crosshair, places a single expendable
  block in midair and jumps off it. The block stays in the world.
* For shorter approaches and four-block walls, the stack model chooses a standing
  or running takeoff, approach speed and when to push forward on the last
  jump. Soprano looks down and places one block under its feet as soon
  as there is room. It waits for a confirmed block and a landing before
  jumping again. The last jump clears the wall. This leaves two or three
  blocks behind.
* The other option for those walls is water. Soprano can start aiming
  up to four blocks away and pour while running. It targets the highest block,
  waits for the source, empty bucket and stream, then sprint-swims up.
  The exit model uses depth and upward velocity to choose the angle
  and jump release of the last stroke. It keeps the full upward stroke
  when the predicted landing is uncertain. Once grounded, Soprano looks
  back, picks up the source and checks the inventory and water again.
* For shallow, flowing water on a level solid bed, the movement simulator
  tries a dry jump across one or two cells. A three- to six-cell crossing
  can use a single stepping stone. Soprano places it during the first jump
  and jumps again on landing. A seven-cell approach is only offered when
  the second jump leads directly into a verified waterfall climb.
  Placement requires `allowPlaceInFluidsFlow` and never replaces a source.
* Soprano can follow an existing stream through shallow runoff, around
  bends and up ledges, up to 64 blocks of rise in one move. It looks for
  a supported exit and room to clear the lip. It can choose the swim even
  with a stack of blocks available. It leaves the source in place and needs
  no bucket or building materials. A [separate model](WATER_EXIT.md)
  adjusts the last stroke when the route continues straight onto a dry lip.

A* compares these moves with normal routes. Its prices include a larger
penalty for using a scarce block and time for water to flow and be
recovered. The tradeoff between water, stacking and a detour is currently
hand-tuned. The current crossing uses a short physics search. Model inference
only runs during execution. Climbs require loaded terrain and enough
headroom. Pouring also requires a broad flat floor with no fragile blocks
in the spill area. Irregular hills and narrow shafts will often be rejected.

After a confirmed pour, `#stop` ends the climb. Soprano tries to get
grounded, retrieve the source and restore the previous slot. This cleanup
has a time limit. Moving out of reach, taking over the hand, changing
worlds or losing the source can still leave water behind.

## Running bucket jumps

Ordinary pathfinding can plan a sprint jump off a cliff with a water
bucket in the hotbar. Leave `allowWaterBucketFall`, `allowPlace` and
`allowSprint` on. This works with Cadence and AutoClutch turned off.
For a test, use a straight three-block runway, a drop of 5 to 18 blocks
and a broad, clear landing. Set a goal beyond the landing.

The planner counts two extra blocks for the jump when checking
`maxFallHeightBucket` and whether a missed pour would be survivable.
Soprano checks its speed and position at takeoff, coasts into reach,
then aims at the floor, pours and picks up the water. Leaves and blocks
that open menus are unsuitable targets. A late or rejected click can
still cause fall damage.

## Reproducing the training

From the repository root with the dependencies in [requirements.txt](requirements.txt),
run the following in a development checkout. The training commands
overwrite the experimental weights. The separate dry exit run is described
in [the water training notes](WATER_EXIT.md).

```sh
models=src/main/resources/assets/soprano/cadence
neural/run stairs train neural/build/stair.tsv
python3 neural/train_step.py --stairs neural/build/stair.tsv neural/build/initial.bin
neural/run stairs refine neural/build/hard.tsv neural/build/initial.bin
cat neural/build/stair.tsv neural/build/hard.tsv > neural/build/combined.tsv
python3 neural/train_step.py --stairs neural/build/combined.tsv "$models/Cadence-3-Stair.bin"
neural/run stairs test "$models/Cadence-3-Stair.bin"
neural/run stairs recovery-train neural/build/recovery.tsv
python3 neural/train_step.py --recovery neural/build/recovery.tsv neural/build/first-recovery.bin
neural/run stairs recovery-refine neural/build/misses.tsv neural/build/first-recovery.bin
cat neural/build/recovery.tsv neural/build/misses.tsv > neural/build/combined-recovery.tsv
python3 neural/train_step.py --recovery neural/build/combined-recovery.tsv "$models/Cadence-3-Recovery.bin"
neural/run stairs recovery-test "$models/Cadence-3-Recovery.bin"
neural/run steps train neural/build/step.tsv
python3 neural/train_step.py neural/build/step.tsv "$models/Cadence-2-Step.bin"
neural/run steps test "$models/Cadence-2-Step.bin"
neural/run steps train neural/build/stack.tsv stack
python3 neural/train_step.py --stack neural/build/stack.tsv "$models/Cadence-2-Stack.bin"
neural/run steps test "$models/Cadence-2-Stack.bin" stack
neural/run steps train neural/build/water.tsv water
python3 neural/train_step.py --water neural/build/water.tsv "$models/Cadence-2-Water.bin"
neural/run steps test "$models/Cadence-2-Water.bin" water
```

The simulator searches 96 launch and placement choices, then tries up to
288 shorter flights for starts with no straight solution. It rejects unsafe
landings, collisions, sprint loss and unreachable placements. It ranks the
remaining candidates by time, progress on the plateau, landing accuracy
and how many jumps needed steering. The planner separately prices the
number of blocks needed and their scarcity.

Training covers 17 terrain families with 8,192 starts each, then 6,144
more with extra weight on mistakes. Each run is distilled to a 96-wide
network. The test uses 2,048 fresh starts across each of 19 families.
Nine-block approaches with isolated rocks and shelves with a break between
levels are held out. Add the successful recovery count to the straight
count to measure coverage on the same set of starts. The step, stack and
bucket models train on 8,192 starts each and test on 2,048.
All tests use the runtime landing checks with held-out speeds and distances on
the same obstacle families. Use the [Survival courses](reference/COURSES.md#survival-interaction-courses)
to check real clicks, terrain changes, elapsed ticks, sprint swimming,
interruptions and bucket recovery in Minecraft.
