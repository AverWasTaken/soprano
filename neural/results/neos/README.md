# Cadence-1 Neo

A neo is a jump around the side of a wall, back to a landing in line with
the start. The player can begin on a single block. The learned policy
chooses a run-up, a launch direction and the timing of the turn around
the far corner. The available space, incoming velocity, movement speed
and exit direction can change the best choice.

[Neo](../../../src/main/java/baritone/pathing/neural/Neo.java) reads
32 inputs and ranks 512 candidate maneuvers. It mirrors the scene into
a local coordinate frame for each open side. The simulator tests the
highest-ranked choice first. It rejects the whole arc on a collision,
lost footing, hazard, missing support, or a stop outside the landing.
The mod checks the remaining inputs again every tick using the actual
player state, aim and nearby blocks. The cyan preview shows the planned
turn. The mod includes the same 801,152-parameter network with each
walking model.

The supported shape here is one or two solid wall columns between
same-height blocks with room to swing around the side. The model needs
permission to jump, sprint and turn, with parkour and neos enabled.
It handles ordinary gravity and jump height with a range of movement
speeds. An active jump boost, a slow fall, a taller custom jump, a
missing ledge or altered geometry can prevent a launch. Longer walls
and jumps that require placing a block are outside this policy.

## Training

[NeoLab](../../headless/baritone/pathing/neural/NeoLab.java) generated
65,536 approaches with different positions, incoming momentum, speed,
orientations, wall lengths, exits and surrounding blocks. It evaluated
all 512 possible launches at each start. The cost combines time,
changes in aim, room around the wall and distance from the middle of
the landing. Of 65,536 starts, 65,479 had at least one safe launch.
The 57 unsolved examples supplied no training labels. The validation
set included 4,092 solvable starts out of 4,096.

This network trains directly on the simulator scores. It has two
residual blocks of width 384 and runs on the CPU. Checkpoint selection
uses validation only. [Training history](progress.jsonl) records the
fraction of solvable starts where the first suggestion was safe in
`success`, with separate fields for the top three, checks per jump and
cost above the best safe option. This measures ranking quality. In the
game Cadence can check additional options after a veto.

Epoch 44 had the best validation score. Python and Java agreed to
within 0.00001 on all outputs across 128 validation examples. The
embedded model's SHA-256 is
`f398283b1ecbd4bc09c3a6c9040648033d15a4b182f0fb13f4ea697414aab5b6`.

## Aim and the game

The first live test finished six out of twelve courses. Five falls and
one timeout came after the planned turns stopped matching the effective
mouse yaw. In particular, the approach from a single block can leave the
player's center over air on the jump tick. Releasing the keys there can
lose the jump.

For each candidate, the controller now forks Soprano's aim processor. It
rolls out every turn with the player's mouse steps and the same sequence
of offsets the client will use. Requests go to the normal aim processor.
The forecast and safety checks use the effective directions. Another 384
standing starts check that replaying the requests with matching aim state
produces exactly the predicted mouse directions and landings.

A fresh 26.4 client run of the bundled actor cleared all twelve paired
courses with no collision ticks or recoveries. Cadence owned all 506
active ticks. Stock finished six and Cadence saved 44 ticks on those
six. The other stock attempts had five missing paths and one timeout.
This was a development run. The field benchmark evaluates the packaged mod.

## Independent approaches

For test seed 7538227 the fixed control tries the same 512 candidates in
numeric order. Both policies have the same collision checks, stop test
and ability to decline the jump. Each successful trajectory is replayed
one tick at a time with the safety checks repeated from the measured
position. Any contact or fall during the replay fails the evaluation.

| Aim | Ordering | Finished / 16,384 | First choice passed | Mean checks per finish | Total travel ticks |
| --- | --- | ---: | ---: | ---: | ---: |
| Exact | [Fixed](fixed.tsv) | 16,370 | 1,596 | 93.09 | 308,326 |
| Exact | [Neo](neo.tsv) | 16,370 | 15,353 | 1.12 | 299,542 |
| Varying | [Fixed](fixed-mouse.tsv) | 16,371 | 1,553 | 92.68 | 308,335 |
| Varying | [Neo](neo-mouse.tsv) | 16,371 | 14,860 | 1.19 | 299,977 |

The varying-aim test uses the same synthetic sequence for both policies
and every candidate within a start. It approximates default sensitivity
and aim variation. The two tests use the same approach states. Unsolved
starts are counted once per test and excluded from travel ticks and
mean checks. On varying aim, the model saved 2.71% of travel ticks and
98.72% of candidate simulations. Both orderings avoided contact and falls
on executed jumps. The controller may still have to search hundreds of
options on a difficult approach, and a refusal can trigger replanning.

## Reproduction

Run these commands in the worktree with the Python dependencies in
[requirements.txt](../../requirements.txt) installed. The sample files
are written once to avoid mixing independent runs.

```sh
d=$(mktemp -d)
mkdir "$d/train" "$d/val"
neural/run neos sample 3621577 65536 "$d/train/part-0.f32"
neural/run neos sample 9623419 4096 "$d/val/part-0.f32"
OMP_NUM_THREADS=1 MKL_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1 \
python3 -B neural/flight.py train --neo --train "$d/train" --val "$d/val" \
  --out "$d/result" --device cpu --width 384 --blocks 2 --epochs 50 \
  --batch 512 --seed 5049 --temperature .42 --lr .002 --seconds 800
model="$d/result/best.bin"
python3 -B neural/flight.py verify "$model" "$d/val" "$d/ref.txt"
neural/run neos verify "$model" "$d/ref.txt"
neural/run neos check "$model"
neural/run neos eval "$model" 7538227 16384
neural/run neos eval fixed 7538227 16384
for actor in "$model" fixed; do
  java -Dneos.mouse=true -cp neural/build/classes baritone.pathing.neural.NeoLab \
    eval "$actor" 7538227 16384
done
python3 -B neural/demo.py --parkour --out "$d/parkour.html"
```

The last command includes six wall jumps in the simulator gallery. Each
replay offers the learned choice, fixed ordering and the lowest-cost
safe option. The paired Minecraft test uses `neural/reference/hp.sh
courses neos`. Both sides get the same settings and a goal. The actor
has no access to the course name or the map generator.
