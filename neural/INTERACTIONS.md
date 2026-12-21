# Cadence-2 interaction experiment

This branch adds three optional moves to Soprano for Fabric 26.4. Cadence-1
still handles ordinary running. The new networks ship inside the jar and
run on the CPU. They need no accounts, downloads or model selection.

## Trying it

In a Survival test world with default settings, put cobblestone and a
filled water bucket in the hotbar. Enable the moves with these commands.

```text
#allowParkour true
#allowParkourPlace true
#allowSwimming true
#cadenceInteractions true
```

Use `#goto` with coordinates beyond a ledge. To disable the new moves,
use `#cadenceInteractions false`. That switch defaults to off. It leaves
the separate parkour and swimming permissions unchanged.

All three need Cadence movement, sprint, placement, enough food and more
than six health points. Leave smooth look off. With free look on, block
free look must be off for visible aim. Both block moves need parkour ascents.
The waterfall needs sprint in water and water bucket falls enabled.
The new moves stay out of the Nether and out of active AltoClef tasks
such as `#gamer`. They only run while the custom goal process has control.

## What the models decide

* At a two-block wall, the step model sees approach distance and speed.
  It chooses whether to place against the wall or on the floor one block
  farther back, when to jump and how long to coast. A local simulation
  checks the landing under two different placement delays. Soprano aims
  at the support, checks the actual crosshair, places a single expendable
  block in midair and jumps off it. The block stays in the world.
* At a three- or four-block wall, the stack model chooses a standing
  or running takeoff, approach speed and when to push forward on the last
  jump. Soprano looks down and places one block under its feet as soon
  as there is room. It waits for a confirmed block and a landing before
  jumping again. The last jump clears the wall. This leaves two or three
  blocks behind.
* The other option for those walls is water. Soprano pours against the top face,
  waits for the source, empty bucket and stream, then sprint-swims up.
  The exit model uses depth and upward velocity to choose the angle
  and jump release of the last stroke. It keeps the full upward stroke
  when the predicted landing is uncertain. Once grounded, Soprano looks
  back, picks up the source and checks the inventory and water again.

A* compares these moves with normal routes. Its prices include a larger
penalty for using a scarce block and time for water to flow and be
recovered. The tradeoff between water, stacking and a detour is currently
hand-tuned. Model inference only runs during execution. All moves require
loaded, straight, clear terrain and a dry, solid approach. Water also
requires a broad flat floor of ordinary terrain with no fragile blocks
in the spill area. Irregular hills and narrow shafts will often be rejected.

After a confirmed pour, `#stop` ends the climb. Soprano tries to get
grounded, retrieve the source and restore the previous slot. This cleanup
has a time limit. Moving out of reach, taking over the hand, changing
worlds or losing the source can still leave water behind.

## Reproducing the training

From the repository root with the dependencies in [requirements.txt](requirements.txt),
run the following in a development checkout. The training commands
overwrite the three experimental weight files.

```sh
models=src/main/resources/assets/soprano/cadence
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

The simulator searches candidate inputs on 8,192 random starts per skill.
The networks learn to predict the best simulated option. Each test uses
2,048 starts from a different seed and verifies the exported actor with
its runtime landing checks. These are held-out speeds and distances on
the same obstacle families. Use the [Survival courses](reference/COURSES.md#survival-interaction-courses)
to check real clicks, terrain changes, elapsed ticks, sprint swimming,
interruptions and bucket recovery in Minecraft.
