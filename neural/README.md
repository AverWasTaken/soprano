# Cadence-1

Cadence-1 is an experimental movement controller for Soprano on Minecraft Java
26.4. Soprano still chooses goals, computes A* routes, runs tasks, manages
inventory, and handles breaking and placing blocks. On ordinary terrain Cadence
owns movement from the first input through the last landing. It can choose
a different line up to **15 blocks** from the route.

## In the game

Install the **26.4 Fabric** [nightly](https://soprano.jusjcb.xyz/#download).
The mod includes Distilled and all five helper networks. It runs locally
on your CPU. No extra weights, Python installation or account are needed.

To try a different model, download its `.bin` from
[Hugging Face](https://huggingface.co/SopranoMC/Cadence-1). Open **Movement
model** on the title screen, then **Open folder**. Put the file there
without renaming it. Reopen the picker to see the installed models.
For a command-line example, see [the model card](MODEL_CARD.md).
The [technical report](https://soprano.jusjcb.xyz/models/cadence-1/paper)
and [measurements](results/README.md) cover training, game speed and
the comparison with standard Soprano with sprint jumping enabled.

The optional local developer kits add desktop replays and a practice
world. They are built separately from the mod.

In this experimental build **Cadence Movement** starts on. Use the usual
`#goto` command. The original A* path shows the planned route. The **cyan
arrow** shows where the current inputs and momentum should take the player.
In the air it can preview the next maneuver from a predicted landing. That
prediction is recalculated from the real player every tick. Future input
changes, new terrain and server corrections can change the arrow.

| Command | Effect |
| --- | --- |
| `#cadencePreview false` | Hide the arrow and leave the A* line alone. |
| `#cadencePreview true` | Show the arrow when `#renderPath` is on. |
| `#allowParkour true` | Allow the planner to consider gaps and post jumps. Fast Mode also allows these. |
| `#allowMomentumJumps true` | With parkour on, allow a setup hop for longer jumps. Both settings default to off. |
| `#allowNeos true` | Also allow jumps around walls with parkour and diagonal sprint jumps enabled. |
| `#cadenceMovement false` | Use the regular Soprano executor. |
| `#cadenceMovement true` | Give movement back to Cadence. |
| `#cadencePlanner false` | Use the original Cadence line selection on the next segment. |
| `#cadencePlanner true` | Compare local approaches to bends and offset jumps. Enabled by default on the planner test branch. |

The experimental planner keeps A* in charge of the destination, interactions and
which gaps may be crossed. It scores alternate lines through bends over up to
28 ordinary moves. The existing time model considers rises, drops, turns,
clearance and contact risk. A short simulation estimates drift from the player's
incoming velocity. For a planned level jump five blocks forward and one sideways,
the planner can approach the runway early from the side. Cadence checks the
actual launch and landing before jumping.

For a one-block rise with room to run on top, the planner tests a forward
sprint jump along the route. It can aim between block centres when that keeps
the landing and the slide after it on solid ground. A turn, low roof or short
landing leaves the jump to the usual model.

With `sprintThroughDescends` on, the planner can keep sprinting down a straight
one- or two-block drop when the movement model would walk or coast. Flight
first compares eligible one-block jumps with running. The planner compares
running and walking up to the runner's landing tick and checks the slide to
a complete stop. A two-block descent must already be in the route and stays
a walk-off. Short ledges, sharp turns and planned braking keep their usual
controls. The planner uses the bundled weights
and needs no new model. [Comparison courses](reference/COURSES.md#planner-comparison)
exercise both settings.

A JVM override, `-Dsoprano.cadence.model=/absolute/path/to/Cadence-1.bin`,
loads a different actor once at first use. If the optional file is missing,
incompatible or damaged, Cadence shows a warning and uses the included
student. To retry an external model after installing its file, select
`bundled` and switch back. A JVM override needs a restart. If the mod's
own weights fail verification, Soprano retains its original movement.
Add `-Dsoprano.cadence.trace=true` for per-tick diagnostic logs.

The **Movement model** picker and `#cadenceModel` command choose the actor.
The mod runs on its own with the [Distilled](results/student/README.md)
student. The full kit also has the [original teacher](results/full/README.md)
and the [takeoff experiment](results/launch/README.md). The second teacher
used simulated alternatives to learn when to keep running and when to jump.
Its two students learned from those decisions.

Every walking model below also uses [Flight](results/parkour/README.md)
for jumps and a [time estimator](results/lines/README.md) for comparing routes.
Flight has 6,626,560 parameters and predicts the run-up, launch
and steering to a landing. It can ease off sprint or brake before a rise.
[Flight Approach](results/parkour/approach/README.md) has 3,790,336 parameters.
It handles jumps starting or ending on ice, packed ice or blue ice and
short approaches to dry steps. At an uphill turn it can keep going until
its feet clear the inside wall, then face the raised tunnel and jump.
It can brake in midair and checks the
whole slide after landing. If holding back would push the feet into a
step, it can turn the sprint impulse against its momentum for one tick.
Adding a short strafe lets it control how much forward speed it keeps.
When space is tight it can brake for one tick on the ground and release
sprint just as it jumps. In a low tunnel it can use the shorter time in the
air to choose a different takeoff. On a wide stair it can aim farther along
the tread when the rest of that tread is clear. If none of the available
jumps fit, the walking network can add [one or two steps](results/parkour/approach/setup/README.md)
to make room for takeoff.

On a [one-block descent](results/downhills/README.md), Flight can use
a stretch of solid floor as its landing target. On a [natural hillside](results/fixed-ground/README.md)
it used four sprint jumps, saving seven ticks over the earlier build. It compares the jump
with running for the same number of ticks. It must gain ground and have
room to stop. Speed II can make running faster. Closely spaced steps
leave less room to jump, so the walking model can keep sprinting if
the predicted landing and stop are safe.

The route model has 115,971 parameters. It estimates speed, side contacts
and the risk of getting stuck. It compares the original route with a direct
pass, lower shoulders, flat detours and jumps between crests. It can also
compare passes ending up to three blocks higher or two lower. A
[corner model](results/corners/README.md) with 650,624 parameters
steers into tight passages. It can also turn around a wall beside a drop
from solid ground or ice. A
[wall jump model](results/neos/README.md) with 801,152 parameters
chooses when to launch, turn and brake around a one- or two-block wall.
It can start on a single block without a runway. The totals
in the table cover the walking network alone.

| Command | Parameters | File in the game's `baritone/cadence/` folder |
| --- | ---: | --- |
| `#cadenceModel bundled` | 3,899,919 | Included in the mod |
| `#cadenceModel distilled` | 3,899,919 | `Cadence-1-Distilled.bin` |
| `#cadenceModel full` | 102,588,431 | `Cadence-1-Full.bin` |
| `#cadenceModel medium` | 26,128,399 | `Cadence-1-Medium.bin` |
| `#cadenceModel takeoff` | 3,899,919 | `Cadence-1-Takeoff.bin` |
| `#cadenceModel takeoff_full` | 102,588,431 | `Cadence-1-Takeoff-Full.bin` |
| `#cadenceModel baseline` | 5,146,639 | `Cadence-1-Baseline.bin` |

Model loading happens in the background. The first input can wait for it.
Each teacher needs about 391 MiB
for weights alone and makes a decision on the client thread. Try a
student if the game stutters. The JVM override takes priority over this
menu. To measure decision times, start the client with
`-Dsoprano.cadence.profile=true`.

A route can suggest a bend while the model chooses a straight line through the
room. The route cursor follows the player's projected progress. The endpoint,
clearance and landing still matter. Before sending an action the executor
checks movement permissions, loaded geometry and the ability to stop, including
slide after landing. It can keep the landing controls through a pending pause.
If you cancel halfway across a gap, it tries to land before releasing the keys.
The executor resumes at the player's actual feet or replans if they landed
away from every valid movement.

### What the movement lab covers

The standalone Java simulator advances a player at 20 ticks per second of
simulated time. It handles player inputs, sprint and jump timing, drag, support
and swept collision boxes, automatic steps, low ceilings, crouching and edge
backoff, sliding, bouncing, sticky blocks, climbing, fluid currents and bubble
columns. The lab also covers [fences, walls and panes](reference/THIN.md)
including joined arms, posts and landing heights, and
[shorter surfaces](reference/GROUND.md) such as dirt paths, farmland,
carpets and all eight snow depths. It reads
attributes for speed, step height, gravity, jump strength, sneaking, movement
efficiency, water movement, friction, drag and bounce. Player state includes
food, held item use, pose, relevant effects and leather boots. The training
courses include transitions on and off Soul Speed terrain. Their server attribute
change is approximated at a tick boundary. In game the controller reads the
synced attributes directly.

The headless world uses a fixed snapshot. Water and lava levels, including
falling liquid, determine the current at each tick. Liquids do not spread.
Moving pistons, entity pushes, Nether lava, server corrections and arbitrary
modded block callbacks are outside its model.
In game, Cadence can wade a planned shallow channel with a solid bed.
For a [flowing stream](reference/STREAMS.md) it also checks the dry exit
and where the water would carry it after releasing the keys. Depth Strider
changes both the active stroke and how long it drifts. Cadence can also
climb a continuous ladder up to six blocks tall with a solid bottom,
backing and open exit. The controller repeats these checks in the live world.
Deep water, waterfalls, unsupported climbs, boats, flight, block placement
and long falls can return control to Soprano. The Nether and low health
also keep ordinary movement.
Existing sprint and parkour permissions apply. The Cadence switch
independently enables its ordinary sprint jumps, low-ceiling jumps and corner
cuts on eligible ground.

With parkour and `sprintJumpingDiagonals` on, A* also checks level, dry
landings three blocks forward and two or three sideways, or four forward
and one to three sideways. A landing five forward and one sideways needs
momentum jumps and a straight, clear runway of at least three blocks
behind the edge. Cadence may back up before the setup hop. Flight ranks
the second jump from the predicted touchdown. Both hops and the final
stop are simulated before the first stride. A stop request during the
setup brakes on the runway. Once across the lip it waits for touchdown.
See the [paired ravine tests](reference/COURSES.md#offset-ledges).

A jump can start higher than the edge it clears. Cadence limits an ordinary
momentum jump to one whole block of net descent and checks actual fall
distance during movement. Fast Mode can still choose a deliberately
damaging fall under Soprano's health and cost settings. Keep Fast Mode
off to avoid opting into these falls. The separate parkour and wall jump
settings work without Fast Mode.

## Local practice world

The locally generated [four-lane practice save](reference/PRACTICE.md) uses the same
56-block courses as the long parkour benchmark. Choose a lane in chat,
run it yourself or select the suggested `#goto` command. The timer saves
personal bests. A missed landing puts you back at the start.
The [recording notes](results/recordings/README.md) give the start times
for the four runs and nine side-by-side races against stock Soprano.

## Reproduce the checks

From the worktree root, use a JDK with Java 17 support. The standalone commands
do not require Minecraft, Gradle, a browser or a network connection.

```sh
neural/run verify
neural/run safety
neural/run neos check src/main/resources/assets/soprano/cadence/Cadence-1-Neo.bin
neural/run lines check src/main/resources/assets/soprano/cadence/Cadence-1-Line.bin
neural/run corners check src/main/resources/assets/soprano/cadence/Cadence-1-Corner.bin
neural/run flight check src/main/resources/assets/soprano/cadence/Cadence-1.bin \
  src/main/resources/assets/soprano/cadence/Cadence-1-Flight.bin \
  src/main/resources/assets/soprano/cadence/Cadence-1-Line.bin
python3 -B -m unittest -v neural.test_environment neural.test_recording
neural/run bench 250000
neural/run eval teacher 100 validation
```

`verify` reads the versioned client trace twice. The first pass restores the
observed player after each tick. The second never corrects drift. Both compare
position, velocity, collision flags, sprint, pose, fluid contact, jump delay and
relevant attributes. The 314 scripts cover 29,629 ticks, including 126 fixed
randomized input sequences on mixed block geometry, crosscurrents with Depth
Strider, both directions of bubble columns, 20 [fence, wall and pane
trials](reference/THIN.md), 20 [path, farmland, carpet and snow
trials](reference/GROUND.md), 34 [turns and strafes at a step](reference/RISERS.md)
and 23 ice stops starting with measured momentum.
These include [sideways slides](results/landings-brake/README.md)
and [a slow drift past the goal](results/runways-before/README.md).
Passing this corpus is evidence for the
measured cases. It cannot certify every arrangement of blocks or every server.

Open **Physics checks** in the lab, or generate the same offline gallery
from the trace with a JDK and Python.

```sh
python3 -B neural/view.py --physics --out neural/build/Watch/Physics.html
```

Choose **Find a test** and search for **Ice stop**. Compare braking once,
coasting, and sprinting for five ticks from the same position and velocity.
Tick zero shows the starting state. Tick one shows the result of the first
input, row zero in the trace. Position and velocity errors compare each
simulated tick with the recorded player, without correcting the simulation
between ticks. The table lists the largest difference in each test.

The trace was recorded with the test-only mixin in `reference`. It creates a
separate LocalPlayer in a real 26.4 client connected to a disposable loopback
server, ticks its input and movement code, and restores temporary client blocks.
Effective enchantment attributes are supplied explicitly in these tests.
The paired benchmark uses the actual connected player and server-issued gear.
See [real game tests](reference/COURSES.md). The oracle is outside the normal
mod source sets.

Check the jump networks on a short set of new maps with a fresh output
folder. Leave out `QUICK=1` for the [full evaluation](results/parkour/approach/README.md).
These checks use the same model inputs and physical limits as the jump
planner. The paired Minecraft runs also include pathfinding, interruptions
and tasks such as placing a block.

```sh
QUICK=1 bash neural/check-approach.sh neural/build/jump-check
```

## Train and watch

### Run your own course

The optional **Cadence-1-Lab.jar** runs locally with Java 17 or newer.
Extract the kit first. Keep the lab beside the `mods` folder. Leave the
Soprano jar inside that folder. Double-click the lab or run
`java -jar Cadence-1-Lab.jar`.
Choose a generated route and a lane number. The preview follows the
suggested route from the orange start to the green finish. It shows
nearby floor heights and hides ceilings. For a custom straightaway
choose **Runway** and change the surface, movement effect, length and
ceiling. **Run and watch** simulates the two players from the same start
and opens an offline 3D replay. Choose **None** to omit the ghost.
The lab saves these pages under `Watch/Practice`. The launcher lists installed
players and opens the saved galleries from **Simulator replays**, **Minecraft
replays** and **Physics checks** when those files are present.

**Parkour** lets you race the jump models on 28 types of practice course.
Start with **Fence line**, **Normal** and layout **0**. Change the layout
number for a new arrangement. **Flight** uses the jump networks from the
mod. **Search** simulates all 256 choices at each landing and selects the
one with the lowest cost. **Fixed** tries the same choices in numerical
order. Each jumper checks the landing and coasting distance. If no move
passes, the replay ends with **no safe jump**. You can still try that
layout yourself. Both players start from rest at the center of the first
platform. These layouts have their own seed and are separate from the
timed evaluations.

In the full kit, **Course results** opens the offline comparison. Choose
Normal or Fast Mode to compare the models with Soprano, or Simulator to
see the raw decisions. Switch between total ticks, travel ticks and elapsed
wall time. Choose a player and a course in the table to watch that run.
The stock ghost switches to the run recorded alongside the selected model.

To compare the large teacher and its student, select **vs Full** and
**Distilled**. The chart then times only courses finished by every neural
model. This includes jumps the stock planner could not route. **vs stock
Soprano** requires every paired control to finish as well. Every attempt
still counts toward completion. Each table row shows the two individual
attempts. Opening it plays them together, even if another model missed
that jump. The sizes in the chart count the walking networks. The
controller timings include the shared jump and route models when used.

**Field & parkour** shows how often Cadence owned movement, how many
climbs cleared the block cleanly and how far the player went off the route.
**Cave stairs** revisits two difficult goals up the same staircase.
**Speed & stops** shows the extra high-speed approaches. **Landings** shows
the retests of the original ice and slime failures and six additional icy turns.
Use **One-tick brake**, **Sideways correction** or **Two inputs under a low
ceiling** to inspect a recorded approach. **Handoffs** covers tasks,
interruptions and changing terrain. Each group has its own scores.

Route and Runway play raw decisions. Their **Script** option is the scripted expert,
distinct from both Soprano's normal executor and the Full neural teacher.
The custom runway measures a controlled stop. Soul Speed III boots affect
soul sand and soul soil. A two-block ceiling is measured from the block
grid, so a recessed surface leaves slightly more room.

For a specific route, the following commands write new HTML files without
opening a browser. Run them next to the extracted lab jar.

```sh
java -jar Cadence-1-Lab.jar lane cave_reserve 740 Distilled Full cave.html
java -jar Cadence-1-Lab.jar runway blue_ice speed_ii 32 open Medium Takeoff-Full ice.html
java -jar Cadence-1-Lab.jar parkour fence_line normal 0 Flight Search posts.html
java -jar Cadence-1-Lab.jar --help
```

To build the launcher from source, run `python3 neural/pack.py --desktop`
with JDK 25. The resulting `neural/build/Cadence-1-Lab.jar` also looks in
`neural/build/models` for the external binaries. The launcher has no
Minecraft dependency and contains no model weights. The lab first checks
for loose weights, then the Soprano jar for Distilled, Flight and Approach.
Only network data is read from the mod. Without either source, the Script,
Search and Fixed options are still available.

### Try the same route

Choose a **Player** and click **Try it yourself**. The lab runs the selected
player first so even the Full model can act as a ghost on slower hardware.
You start at the same location with the same momentum, effects and route.
The orange arrow is you. The blue ring follows the recorded run.

| Control | Action |
| --- | --- |
| W, A, S, D | Move. Forward automatically sprints when allowed. |
| Drag, or left and right arrows | Aim the orange arrow. |
| Space, Ctrl, Shift | Jump, walk, sneak. |
| H | Show or hide your landing forecast in Parkour. |
| P, R, Esc | Pause, restart the same lane, return to the lab. |
| Enter after a finish or miss | Save a 3D comparison in `Watch/Practice` and open it. |

Movement starts the clock. The map hides ceilings, with a low roof indicator
above the track. Orange dots mark steps up. Blue dots mark steps down.
Stop inside the green circle for three ticks. Both players use the same
finish and fall rules. On a parkour course each grid square is one block. While you move,
the dotted line shows what would happen if you jumped now and kept the
same keys and aim. In the air it follows your current inputs. A ring marks
first contact with the floor. An X predicts a miss. The forecast ends at
touchdown, so leave room to brake on ice. It never changes your controls.

The timer shows simulated seconds at 20 ticks per
second. It pauses when the window loses focus. The lab records the movement
inputs locally and repeats them to check the saved finish.

This overhead exercise measures decisions in the simulator. Playing it
does not provide a first-person human benchmark in Minecraft.

### Watch saved races and training

For a small offline selection, open `Watch/Highlights.html`. It includes
15 real pairs and seven simulations. To rebuild it with the comparison
galleries below, put Distilled first in the Minecraft gallery and include
the parkour set in the simulator gallery. Then run
`python3 -B neural/highlights.py neural/build/Watch --out neural/build/Highlights.html`.
The smaller file keeps the matching ghost, geometry and all training steps.
Use **Before & after** on **Long terraces** to watch the earlier build on the
same course. **1-block drops** moves to the next downhill jump. The full
galleries also have the other actors and their paired recordings.

Run `python3 neural/demo.py` from the worktree root with a JDK and Python.
Open `neural/build/Cadence-1.html` to switch between 30 simulator
courses, including [four natural cave routes](CAVES.md), and inspect the
training history of the bundled model. The file works
offline. To view another training run, add
`--model neural/runs/smoke/best.bin --metrics neural/runs/smoke/progress.jsonl`.

Add `--parkour` for 56 more replays, including narrow fences, descending
jumps, icy landings and single or double wall jumps. Try **Brake before
takeoff** and **Uphill cave turn** to step through a jump. **Jump Boost in a
tunnel** shows how releasing sprint at takeoff changes the landing. **Covered
staircase** shows a landing away from the center of the tread. On slippery courses
you can watch Flight Approach race the general jump model. Use the ghost menu
to compare against a fixed action order or the simulated expert.

The gallery can overlay a second policy as a ghost. More models add player
and ghost selectors. **Compare courses** lists the finish times side by
side. Sort by the biggest time gap or select **Misses only** to find a run.
Choose the course name to watch it with the same two players selected.
Use one named log per training run to switch charts without losing your
place in a replay.

```sh
python3 neural/demo.py --label Distilled --model "$distilled" \
  --compare Full "$full" --compare Baseline "$baseline" \
  --lane cave_audit 7023 --lane cave_audit 18771 \
  --log "Full training" "$full_log" --log "Distillation" "$student_log"
```

You can also drop multiple JSONL logs into the same viewer. For a
training-only file, use `python3 neural/view.py --log Full "$full_log" --log Distilled "$student_log" --out runs.html`.

See [training](LEARNING.md) for Python dependencies, checkpoints, a CPU smoke
run and GPU options. The learner and mod share the Java observation and action
code. The mod only reads the exported actor. To record a particular route,
choose a course, lane ID and split as follows.

```sh
model=neural/runs/smoke/best.bin
neural/run replay "$model" CAVE_SLALOM neural/build/cave.json 120 validation
python3 neural/view.py neural/build/cave.json --metrics neural/runs/smoke/progress.jsonl --out neural/build/cave.html
```

Open the generated HTML in a browser, or open `viewer.html` and drop in one or
more replay JSON files or a training JSONL. Drag to orbit, scroll to zoom,
press Space to play, and step with the arrow keys. The dashed line is the suggested route. The
orange track is the actual movement. Cutaway hides roofs and upper walls.

In simulator replays, **Next flagged tick** jumps to an input where the
dry movement safety check could not predict a safe stop. The replay shows
the actor's original choice, even when flagged. In the game, Soprano can
veto the action, finish a committed landing or take control again. Hover
over the course details to see the replay's split, lane and seed.

In browsers that support a local file picker, **Follow log** rereads a
selected `progress.jsonl` every 2.5 seconds while the page is visible. It
keeps the selected metric and ignores a partially written last line. Choose
**Stop following** to freeze the chart. All files stay on the viewing device.
The [Minecraft recording tool](reference/COURSES.md) also lets you compare
two chosen models at the same point in a real run.
The orange arrow follows the steering angle while Cadence is controlling
the player. Free look can keep the camera facing another way. During a
sideways correction, **Steering on ice** jumps to the first input.

For a Minecraft replay, **Max from A\*** jumps to the widest detour and
graphs the horizontal distance from the active route. On a Cadence run
it uses ticks when Cadence supplied an input, matching the results table.
On a stock run it uses every tick with a route. **Climbs** steps through
uphill jumps, including the landing tick and whether the feet cleared the
edge cleanly. **1-block drops** steps through descents and shows whether
the player held sprint from the approach through the landing.
**Wall contact** visits each tick with a side collision.
A red ring marks the feet. Contacts after clearing the edge are counted
separately from the climb. Swap players to inspect the paired run.
Older recordings omit measurements they did not capture.
The results table links directly to the corresponding moments.

At the start of a replay the speed graph
uses the initial velocity. Later samples use the ground distance covered
in that tick.

`neural/run profiles "$model"` runs the same straightaway with eight different
player profiles so jump choices can be compared with the same starting speed.
`neural/run pace "$model"` measures a 64-block sprint from rest across
ten surfaces and player conditions. It also times three fixed inputs.
All three hold forward and sprint. One stays grounded, one holds jump,
and one taps jump on every landing. The finish is the first tick across
the line, even in the air. The suggested path continues another 16 blocks.
This separates sprint speed from braking accuracy. The fixed inputs are
repeatable keyboard strategies. Human play has yet to be timed.
`neural/run latency "$model"` measures loading and the time for a single player's
decision after warmup. It excludes observation and collision checks.
`neural/run eval "$model" 100 validation` prints per-course counts, timings
and the first failing lane to replay. `neural/run guard "$model" 20` counts
which raw actions would be rejected on dry courses without correcting them.
The JVM benchmark and training throughput are different measurements. Only
the learner's logged steps per second include data transfer, updates and
validation.
