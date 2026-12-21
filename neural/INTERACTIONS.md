# Cadence-2 interaction experiment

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
  landing. An existing one-block rise can replace the first step, the base
  of the second step, or both. The run spends one to three expendable
  full blocks from a single stack. Placing both blocks of the second
  step in flight requires a right-click interval of at most four ticks.
  The mod checks each hit against the real crosshair.
  It can carry speed from a previous climb, including a natural step
  between walls. It considers grass and leaf litter when choosing clear
  landing blocks and avoids placing through the plants.
  To try it, start 12–20 blocks from the wall, face it squarely and set
  a goal several blocks past the lip. Use a stack of cobblestone so the
  pathfinder has room to spend three.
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
* An existing stream can carry the player up a solid face two to 24
  blocks tall, with a supported exit. It needs no bucket or blocks.
  With an empty inventory, Soprano can approach through shallow runoff.
  The existing source stays in place.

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

## Reproducing the training

From the repository root with the dependencies in [requirements.txt](requirements.txt),
run the following in a development checkout. The training commands
overwrite the four experimental weight files.

```sh
models=src/main/resources/assets/soprano/cadence
neural/run stairs train neural/build/stair.tsv
python3 neural/train_step.py --stairs neural/build/stair.tsv neural/build/initial.bin
neural/run stairs refine neural/build/hard.tsv neural/build/initial.bin
cat neural/build/stair.tsv neural/build/hard.tsv > neural/build/combined.tsv
python3 neural/train_step.py --stairs neural/build/combined.tsv "$models/Cadence-2-Stair.bin"
neural/run stairs test "$models/Cadence-2-Stair.bin"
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

For the staircase, the simulator searches 96 actions across twelve terrain
families. It generates 3,072 starts per family, then 4,096 more with
extra weight on misses and slower choices. The test checks 768 fresh
starts per family and another 768 on nine-block approaches with existing
rocks, a combination withheld from training. It reports how many starts have a feasible action,
how many the policy can execute and how often it picks the best action.
The other three networks train on 8,192 starts each and test on 2,048.
All tests use the runtime landing checks with held-out speeds and distances on
the same obstacle families. Use the [Survival courses](reference/COURSES.md#survival-interaction-courses)
to check real clicks, terrain changes, elapsed ticks, sprint swimming,
interruptions and bucket recovery in Minecraft.
