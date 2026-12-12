# Cadence-1 Corner

In the cave tests a wall blocked the inside of a diagonal. On the other
side was a drop of two blocks or more. The player could still get through.
The back of the player's collision box can touch the first ledge as its
front reaches the next one. A test directly under the player's center
rejected the move, so the previous controller kept turning back.

[Corner](../../../src/main/java/baritone/pathing/neural/Corner.java) handles
these level, one-block diagonals. Its inputs describe the approach in the
direction of the turn, including velocity, remaining room, ground speed,
support and where to go after the turn. It ranks 128 combinations of when
to turn, where to aim, and when to sprint or slow down. They use ordinary
walking controls without jumping. All walking models share this network.

Each choice must clear the wall and reach the second ledge without losing
more than 0.09 blocks of height. The simulator releases all inputs and
checks that the player can stop there. Every tick, the game repeats that
check with the measured player, effective aim and current collision boxes.
A broken landing or newly exposed hazard invalidates the maneuver.
The cyan line uses the chosen sequence until it reaches the other side.

## Training

[CornerLab](../../headless/baritone/pathing/neural/CornerLab.java)
generated 65,536 approaches with randomized offsets, velocities, effects,
surrounding blocks and exit directions. It tried all 128 choices. On
64,811 starts at least one cleared the wall and held the landing. Those
starts supplied the labels. The optimizer saw no screen coordinates,
course identifiers, global compass directions or Minecraft recordings.

The CPU run trained 177,728 parameters for [30 epochs](progress.jsonl).
[Epoch 28](selected.json) gave the best validation result. Of 8,192 new
starts, 8,106 had at least one legal turn. The first prediction was legal
on 94.93% of those starts, and the first three included a legal option
on 98.25%. A uniform random choice would pass 54.00% of those same
starts. These percentages describe choices on solvable turns. The game
checks each choice before executing it and can decline all of them.

The exported [actor](../../../src/main/resources/assets/soprano/cadence/Cadence-1-Corner.bin)
has SHA-256 `fd89cb1e3986ec91d6135f1b9e5add72fae72aa0b26bcff60e574181983f8871`.
Java's largest absolute difference from PyTorch on 128 verification rows
was 0.00000549 or less.

## Test on new approaches

Both [orders](turns.tsv) found safe turns on the same 16,183 of 16,384
starts. The other 201 starts had no certified choice. The test replays
each selected turn, rechecks it from the actual state every tick and
fails on a wall contact, drift or missed landing.

| Order | First choice passes | Checks on completed turns | Ticks | Contacts | Falls |
|---|---:|---:|---:|---:|---:|
| Corner | 15,440 (95.4%) | 19,001 | 110,102 | 0 | 0 |
| Fixed | 12,238 (75.6%) | 66,805 | 112,505 | 0 | 0 |

The learned order saved 2,403 ticks and 71.6% of candidate checks on
completed turns. Both orders still test all 128 actions when none works.
The table measures simulated movements. The real cave runs also include
the approach, changes in terrain and the time spent loading a new path.

## Reproduce

Use the [training environment](../../LEARNING.md) and a new output directory.

```sh
neural/run compile
d=$(mktemp -d)
mkdir "$d/train" "$d/val"
lab=baritone.pathing.neural.CornerLab
java -Xmx256m -cp neural/build/classes "$lab" sample 7237493 65536 "$d/train/part-0.f32"
java -Xmx256m -cp neural/build/classes "$lab" sample 6387217 8192 "$d/val/part-0.f32"
OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1 python3 neural/flight.py train --corner \
  --train "$d/train" --val "$d/val" --out "$d/result" --device cpu \
  --width 192 --blocks 2 --epochs 30 --batch 1024 --seed 7371 --temperature 0.33 --lr 0.002 --seconds 480
model="$d/result/best.bin"
python3 neural/flight.py verify "$model" "$d/val" "$d/reference.txt"
java -Xmx256m -cp neural/build/classes "$lab" verify "$model" "$d/reference.txt"
java -Xmx256m -cp neural/build/classes "$lab" check "$model"
java -Xmx256m -cp neural/build/classes "$lab" eval "$model" 3888061 16384
java -Xmx256m -cp neural/build/classes "$lab" eval fixed 3888061 16384
```
