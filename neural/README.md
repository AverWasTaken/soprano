# Cadence-1

Cadence-1 is an experimental movement controller for Soprano on Minecraft Java
26.4. Soprano still chooses goals, computes A* routes, runs tasks, manages
inventory, and handles breaking and placing blocks. Cadence chooses a movement
action on each client tick of an eligible walking segment.

## In the game

Use the **Cadence Movement** switch in Movement settings or type
`#cadenceMovement true`. Use `#cadenceMovement false` to return to the usual
executor. The switch starts off and stays separate from Fast Mode. A missing,
incompatible or damaged actor leaves the original controls available. A JVM
override, `-Dsoprano.cadence.model=/absolute/path/to/Cadence-1.bin`, loads
a different actor once at first use. Add `-Dsoprano.cadence.trace=true` for
per-tick diagnostic logs.

A route can suggest a bend while the model chooses a straight line through the
room. The route cursor follows the player's projected progress. The endpoint,
clearance and landing still matter. Before sending an action the executor
checks movement permissions, loaded geometry and the ability to stop, including
slide after landing. It can keep the landing controls through a pending pause.
The executor resumes at the player's actual feet or replans if they landed
away from every valid movement.

### What the movement lab covers

The standalone Java simulator advances a player at 20 ticks per second of
simulated time. It handles player inputs, sprint and jump timing, drag, support
and swept collision boxes, automatic steps, low ceilings, crouching and edge
backoff, sliding, bouncing, sticky blocks, climbing and still fluids. It reads
attributes for speed, step height, gravity, jump strength, sneaking, movement
efficiency, water movement, friction, drag and bounce. Player state includes
food, held item use, pose, relevant effects and leather boots. The training
courses include transitions on and off Soul Speed terrain. Their server attribute
change is approximated at a tick boundary. In game the controller reads the
synced attributes directly.

The headless world is static. Flowing currents, moving pistons, entity pushes,
server corrections and arbitrary modded block callbacks are outside its model.
The live controller is deliberately narrower than the physics lab. It yields
specialized movement such as swimming, climbing, boats, flight, block placement
and long falls to Soprano. The Nether and low health also keep ordinary
movement. Existing sprint and parkour permissions apply. The Cadence switch
independently enables its ordinary sprint jumps, low-ceiling jumps and corner
cuts on eligible ground.

## Reproduce the checks

From the worktree root, use a JDK with Java 17 support. The standalone commands
do not require Minecraft, Gradle, a browser or a network connection.

```sh
neural/run verify
neural/run safety
python3 -B -m unittest -v neural.test_environment
neural/run bench 250000
neural/run eval teacher 100 validation
```

`verify` reads the versioned client trace twice. The first pass restores the
observed player after each tick. The second never corrects drift. Both compare
position, velocity, collision flags, sprint, pose, fluid contact, jump delay and
relevant attributes. The 77 scripts include 18 fixed randomized input sequences
on mixed block geometry. Passing this corpus is evidence for the measured
cases. It cannot certify every arrangement of blocks or every server.

The trace was recorded with the test-only mixin in `reference`. It creates a
separate LocalPlayer in a real 26.4 client connected to a disposable loopback
server, ticks its input and movement code, and restores temporary client blocks.
Effective enchantment attributes are supplied explicitly in these tests.
The paired benchmark uses the actual connected player and server-issued gear.
See [real game tests](reference/COURSES.md). The oracle is outside the normal
mod source sets.

## Train and watch

See [training](LEARNING.md) for Python dependencies, checkpoints, a CPU smoke
run and GPU options. The learner and mod share the Java observation and action
code. The mod only reads the exported actor. A replay needs no running server.

```sh
model=neural/runs/smoke/best.bin
neural/run replay "$model" CAVE_SLALOM neural/build/cave.json 120 validation
python3 neural/view.py neural/build/cave.json --metrics neural/runs/smoke/progress.jsonl --out neural/build/cave.html
```

Open the generated HTML in a browser, or open `viewer.html` and drop in a replay
JSON or training JSONL. Drag to orbit, scroll to zoom, press Space to play,
and step with the arrow keys. The dashed line is the suggested route. The
orange track is the actual movement. Cutaway hides roofs and upper walls.

`neural/run eval "$model" 100 validation` prints per-course counts, timings
and the first failing lane to replay. `neural/run guard "$model" 20` counts
which raw actions would be rejected on dry courses without correcting them.
The JVM benchmark and training throughput are different measurements. Only
the learner's logged steps per second include data transfer, updates and
validation.
