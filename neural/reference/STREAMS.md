# Shallow currents

A channel can be too shallow to swim and still drag a stopped player
several blocks. Cadence forecasts that drift before committing an input.
It can also jump between dry banks if the planner offered a parkour edge
and the flight clears the entire channel.

## Guard conditions

* [MovementCadenceWade](../../src/main/java/baritone/pathing/movement/movements/MovementCadenceWade.java)
  offers individual cardinal steps to A*. These edges have no key driver
  of their own. Only an active Cadence controller can execute one. An
  unsuccessful attempt excludes that edge until its recorded failure
  expires. Existing source-water and swimming movements stay available.
* Entry is level or a drop of at most two blocks within the player's
  current fall limit. Each wet node needs flowing water at level 1 through
  7, two clear blocks overhead and a solid bed. The bed cannot be ice,
  magma, a slab, a bouncing surface or more water. The new edges cannot
  ascend into an upstream flow, enter an unloaded chunk or cross a
  restricted position. A regular checked climb can lead back onto land.
* The guide must reach a dry bank before the current movement window
  ends. [Passages](../../src/main/java/baritone/pathing/neural/Passages.java)
  records the water levels on that guide. It includes the edge of the
  channel for the width of the player. Farther out it only follows
  connected, progressively shallower flow on the same floor.
* [MotionGuard](../../src/main/java/baritone/pathing/neural/MotionGuard.java)
  simulates releasing the controls, including Depth Strider, push from
  neighboring water cells, landing, drift and braking. Reaching the
  horizon without a stable, supported stop rejects the proposal.
  The cap is 800 simulated ticks for streams and 64 for ordinary ground.
  The longer cap matters because Depth Strider increases drag after
  release. The simulation exits as soon as the body rests or fails a
  check. It takes no extra real game ticks to do this.
* The client samples water at the start of movement. Cadence checks
  both ends of the last wet tick to avoid a false handoff at the bank.
  While this controller is active, Fast Mode leaves swimming pose changes
  to the vanilla eye check. Ordinary Soprano swimming keeps its own rule.
* A planned jump can pass above a current only between level banks marked
  on the original guide. Every wet block underneath must have a solid bed.
  The arc may never touch the water. A removed floor, lava, a bubble column,
  falling water or a change to deep water invalidates the crossing.

The measured levels are a snapshot. The simulator cannot predict a future
water update, a player removing a block or a server correction. The next
live tick reads the terrain again. A dry shortcut gives no permission to
wade into water.

## Checks

From the repository root, run the portable checks with a JDK and the
bundled models.

```sh
d=src/main/resources/assets/soprano/cadence
neural/run safety
neural/run flight check "$d/Cadence-1.bin" "$d/Cadence-1-Flight.bin" "$d/Cadence-1-Line.bin"
```

[PassageCheck](../headless/baritone/pathing/neural/PassageCheck.java) uses
the walking actor to cross downstream and both directions of side flow
with four equipment levels and three entry heights, for 36 trials.
[SafetyCheck](../headless/baritone/pathing/neural/SafetyCheck.java)
interrupts the passive drift with changes of depth, ground and headroom.
The jump checks include a channel without permission and a missing bed.

The [Minecraft harness](COURSES.md) builds the two banks and places
sources. The vanilla server spreads the water. The recorder waits at least
55 ticks and checks seven rows of seven levels before each start.

```sh
neural/reference/hp.sh courses streams
python3 -B neural/reference/ownership.py "$(cat neural/build/game/latest)" --out neural/build/streams-report
neural/reference/hp.sh courses outcrop
CADENCE_FAST=1 CADENCE_FIRST=1 neural/reference/hp.sh courses outcrop
```

| Trial | Test |
| --- | --- |
| `rill` | Enter from a two-block bank and follow the current |
| `stonyrun` | Turn to avoid a wall near the far bank |
| `millrace` | Cross under a roof |
| `wetboots` | Repeat the downstream drop with Depth Strider III |
| `leftflow`, `rightflow` | Step down into a current coming from the left or the right |
| `reedbed` | Cross the side current with Depth Strider III |

The separate Outcrop test uses an unedited cave on expedition seed
`26040601`. Only the endpoints are supplied to the planner. The water
spreads during world loading, so the route can vary. This course is a
development regression check. It never supplies training examples.

## Development results

Before packaging, the default walking model completed seven of seven
controlled crossings in Normal and seven of seven in Fast Mode. The
recorder found 734 active movement inputs in each run, all from the
walking model, and 737 next-tick positions per run. Every recorded
forecast matched the next client position to within 0.001 blocks.
The low roof on Millrace cost two wall-contact ticks in each run.

These layouts isolate a missing route type. Stock Normal returned no
path seven times. Stock Fast Mode went below the channel floor while
looking for another way around seven times. None of those attempts is
a paired finish, so they say nothing about relative speed.

On Outcrop the normal run completed in 467 ticks. The Fast Mode run
completed in 474 ticks, using a dry jump and a second wet crossing.
Both kept full health. The stock controls returned no path in Normal
and lost health after 463 ticks in Fast Mode. Where the current is
too deep for a standing jump, the player can still need wall contact
for the upward swimming impulse.
