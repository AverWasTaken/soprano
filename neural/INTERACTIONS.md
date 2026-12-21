# Cadence-2 interaction experiment

This branch adds two optional moves to Soprano for Fabric 26.4. Cadence-1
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

Use `#goto` with coordinates beyond a ledge. To disable both new moves,
use `#cadenceInteractions false`. That switch defaults to off. It leaves
the separate parkour and swimming permissions unchanged.

Both moves need Cadence movement, sprint, placement, enough food and more
than six health points. Leave smooth look off. With free look on, block
free look must be off for visible aim. The step needs parkour ascents.
The waterfall needs sprint in water and water bucket falls enabled.
The new moves stay out of the Nether and out of active AltoClef tasks
such as `#gamer`. They only run while the custom goal process has control.

## What the models decide

* At a two-block wall, the step model sees approach distance and speed.
  It chooses when to jump and how long to coast. A local simulation
  checks the landing under two different placement delays. Soprano aims
  at the support, checks the actual crosshair, places a single expendable
  block in midair and jumps off it. The block stays in the world.
* At a three- or four-block wall, Soprano pours against the top face,
  waits for the source, empty bucket and stream, then sprint-swims up.
  The exit model uses depth and upward velocity to choose the angle
  and jump release of the last stroke. It keeps the full upward stroke
  when the predicted landing is uncertain. Once grounded, Soprano looks
  back, picks up the source and checks the inventory and water again.

A* compares these edges with normal routes. Its prices include a larger
penalty for using a scarce block and time for water to flow and be
recovered. Model inference only runs during execution. Both moves require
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
overwrite the two experimental weight files.

```sh
models=src/main/resources/assets/soprano/cadence
neural/run steps train neural/build/step.tsv
python3 neural/train_step.py neural/build/step.tsv "$models/Cadence-2-Step.bin"
neural/run steps test "$models/Cadence-2-Step.bin"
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
