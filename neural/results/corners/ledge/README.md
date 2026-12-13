# First Cadence-1 Corner model

These results describe the two-terrain model at commit `b113975ae`.
See [Corner](../README.md) for the current model.

In the cave tests a wall blocked the inside of a diagonal. On the other
side was a drop of two blocks or more. The player could still get through.
The back of the player's collision box can touch the first ledge as its
front reaches the next one. A test directly under the player's center
rejected the move, so the previous controller kept turning back.

[Corner](../../../../src/main/java/baritone/pathing/neural/Corner.java) handles
these level, one-block diagonals. Its inputs describe the approach in the
direction of the turn, including velocity, remaining room, ground speed,
support, ice friction and where to go after the turn. It ranks 128 combinations of when
to turn, where to aim, and when to sprint or slow down. They use ordinary
walking controls without jumping. All walking models share this network.

Each choice must clear the wall and reach the second ledge without losing
more than 0.09 blocks of height. The simulator releases all inputs and
checks that the player can stop there. Every tick, the game repeats that
check with the measured player, effective aim and current collision boxes.
A broken landing or newly exposed hazard invalidates the maneuver.
An icy approach can require steering against the current sideways slide.
The player can retain the last block's friction for a tick over open air,
so the client and each restarted prediction carry the supporting cell.
This turn requires a full, ordinary landing. It rejects an icy exit.
The cyan line uses the chosen sequence until it reaches the other side.

## Training

[CornerLab](../../../headless/baritone/pathing/neural/CornerLab.java)
generated two sets of 65,536 approaches with randomized offsets, velocities,
effects, surrounding blocks and exit directions. One starts on solid ground.
The second uses ice, packed ice and blue ice. The simulator tried all 128
choices at each start. It found at least one safe turn for 64,811 ordinary
starts and 61,366 icy starts. These supplied the labels. The optimizer saw
no global compass directions, course identifiers or game recordings.

The CPU run trained 302,720 parameters for [40 epochs](progress.jsonl).
[Epoch 40](selected.json) gave the best validation result. Of 16,384 new
starts, 15,817 had at least one legal turn. The first prediction was legal
on 91.41% of those starts, and the first three included a legal option on
96.38%. A uniform random choice would pass 50.29% of those same starts.
The game checks each choice before executing it and can decline all of them.

The exported earlier actor
has SHA-256 `3a4ffaf0bfca9cdc5134daaf07ce6c15714549ce1d8e61d5d94b19a6eed76114`.
Java's largest absolute difference from PyTorch on 128 verification rows
was below 0.00000716.

## Test on new approaches

Each order tried 16,384 starts per surface group. The test replays the
selected turn, rechecks it from the actual state every tick and fails on
a wall contact, drift or missed landing. The first-choice percentages and
check counts use completed turns. Each solver tries all 128 choices when
none passes. These unsuccessful starts remain in the completion totals.

| Order | Completed | First choice passes | Checks | Ticks | Contacts | Falls |
|---|---:|---:|---:|---:|---:|---:|
| [Ground](turns.tsv) · Corner | 16,183 | 15,484 (95.7%) | 18,496 | 110,096 | 0 | 0 |
| Ground · Fixed | 16,183 | 12,238 (75.6%) | 66,805 | 112,505 | 0 | 0 |
| [Ice](ice.tsv) · Corner | 15,360 | 13,380 (87.1%) | 23,532 | 163,574 | 0 | 0 |
| Ice · Fixed | 15,360 | 9,169 (59.7%) | 136,831 | 177,943 | 0 | 0 |

On ice the learned order saved 14,369 ticks and 82.8% of checks on
completed turns. The table measures simulated movements. The real cave
runs also include the approach, terrain changes and time spent pathfinding.

## Reproduce

Use the [training environment](../../../LEARNING.md) and a new output directory.

```sh
neural/run compile
d=$(mktemp -d)
mkdir "$d/train" "$d/val"
lab=baritone.pathing.neural.CornerLab
java -Xmx256m -cp neural/build/classes "$lab" sample 7237493 65536 "$d/train/part-0.f32"
java -Dcorners.ice=true -Xmx256m -cp neural/build/classes "$lab" sample 5857027 65536 "$d/train/part-1.f32"
java -Dcorners.ice=true -Xmx256m -cp neural/build/classes "$lab" sample 6614797 8192 "$d/val/part-1.f32"
java -Xmx256m -cp neural/build/classes "$lab" sample 6387217 8192 "$d/val/part-0.f32"
OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1 python3 neural/flight.py train --corner \
  --train "$d/train" --val "$d/val" --out "$d/result" --device cpu \
  --width 256 --blocks 2 --epochs 40 --batch 1024 --seed 7371 --temperature 0.33 --lr 0.002 --seconds 480
model="$d/result/best.bin"
python3 neural/flight.py verify "$model" "$d/val" "$d/reference.txt"
java -Xmx256m -cp neural/build/classes "$lab" verify "$model" "$d/reference.txt"
java -Xmx256m -cp neural/build/classes "$lab" check "$model"
java -Xmx256m -cp neural/build/classes "$lab" eval "$model" 3888061 16384
java -Xmx256m -cp neural/build/classes "$lab" eval fixed 3888061 16384
java -Dcorners.ice=true -Xmx256m -cp neural/build/classes "$lab" eval "$model" 4095593 16384
java -Dcorners.ice=true -Xmx256m -cp neural/build/classes "$lab" eval fixed 4095593 16384
```
