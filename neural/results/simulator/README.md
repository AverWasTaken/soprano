# Cadence-1 in the standalone simulator

Each row in a results file represents one policy on one course family.
The first rows, labelled `ALL`, combine all families. The network chooses
every action with no teacher, live safety intervention, replanning or
Soprano fallback. Every policy gets identical starting lanes. A finish
requires three consecutive settled ticks at the destination.

- **Reliability** counts every attempt. A cave fall includes any descent
  more than 2.01 blocks below the last grounded height. A timeout includes
  getting stuck. `stalls` counts episodes of ten consecutive ticks moving
  less than 0.015 blocks horizontally per tick outside a climb or settled
  finish. `overshoot_gt_half` counts attempts that pass the final target
  by more than half a block along the last edge.
- **Speed** uses the intersection of successful lanes in each table.
  Lower `mean_common_ticks` is faster. Divide by 20 for seconds.
  `mean_blocks_saved` measures guide length minus horizontal distance
  travelled on those lanes. It can include start offset and stopping
  tolerance as well as genuine corner cuts.
- **Controls** have their own intersection. Files ending in `-control.tsv`
  directly compare the [script-trained control](../direct/README.md)
  with [Distilled](../student/README.md). Both use 3,899,919 parameters
  and the checkpoint at 50,331,648 training transitions. The older
  [Baseline](../baseline/README.md) used a smaller curriculum and more
  selected training steps. It does not isolate model size.

## Original test with the training simulator

We selected [Full](../full/README.md) and the two 768-wide actors on
validation data before testing each one. The Baseline had previously seen
the standard test during evaluation, before the shared pillar fix.
These runs used the cave training simulator from `b1a5ea127`. Each table
includes simulator and actor SHA-256 values and the episode seed.

| Set | Attempts per model | Baseline finishes | Full finishes | Distilled finishes | Direct finishes |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Standard](test.tsv) · [control](test-control.tsv) | 64,000 | 64,000 | 64,000 | 64,000 | 64,000 |
| [Challenge](challenge.tsv) · [control](challenge-control.tsv) | 32,768 | 32,130 | 32,768 | 32,768 | 32,768 |
| [Caves](caves.tsv) · [control](caves-control.tsv) | 10,240 | 10,179 | 10,227 | 10,227 | 10,240 |

All three playable actors settled on the lower slab in all 1,000 attempts.
Baseline was fastest on standard courses, averaging 72.58 ticks against
73.78 for Full and 73.77 for Distilled. On challenge courses it had
427 falls and 211 timeouts. Both newer policies finished every challenge.
Distilled needed 120.25 ticks against Direct's 121.52 on those courses,
with 21 versus 86 overshoots. On standard routes the overshoot count
favoured Direct, 46 versus 196. Distillation did not win every measure.

## First repair and independent check

The 13 cave timeouts for each of Full and Distilled came from two routes
sharing a staircase. At `be1796d46` the route cursor waits for the height
of the step. This fixed all 13 timeouts on the [old caves](current-caves.tsv)
but introduced one timeout for [Direct](current-caves-control.tsv).

On [four new worlds](current-audit.tsv) both Full and Distilled finished
20,477 of 20,480 attempts. Two descents ended in falls and one climb
timed out, all with Speed II. Baseline finished 20,336. The
[matched control](current-audit-control.tsv) finished 20,476. We used
the missed climb to refine the approach to the landing. Subsequent runs
on these worlds count as regression checks.

## Reading and reproducing the tables

The [terrain notes](../../CAVES.md) specify layout counts and seeds.
Eight attempts at each cave layout vary player state and equipment.
Paths from one world can share a passage. Counts represent attempts,
not independent maps or human races.

Build the appropriate revision with `python3 neural/pack.py --caves`.
Use Java 25 to match the recorded bundle hashes. The learner and simulator
run on the same host. To score one actor on the original challenge set,
use the command below with the matching model and simulator. Use the
same `--split` and episode count for each actor.

```sh
export CADENCE_SIM_THREADS=10 OMP_NUM_THREADS=1
python neural/learn.py eval --device cuda --classpath cadence.jar \
  --model Cadence-1-Full.bin --split challenge_test --eval-episodes 32768 \
  --details full.tsv > full.json
```

Compare all three files after evaluation. The report check matches the
simulator hash, seed, route lengths and outcomes before calculating times.

```sh
python neural/compare.py --check-reports --model Full full.tsv \
  --model Distilled distilled.tsv --model Baseline base.tsv --out challenge.tsv
```
