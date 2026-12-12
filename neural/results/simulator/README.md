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

The [seven-model comparison](seven.tsv) supplies the simulator tab of
the offline results page. Each model attempted 73,728 routes. All seven
finished the same 73,279 routes used for timing. The total includes
12,288 standard, 12,039 challenge, 8,137 runway and 40,815 cave finishes.
Every attempt still counts for reliability.

| Model | Finishes | Falls | Timeouts | Ticks on shared finishes | Overshoots |
| --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 73,295 | 190 | 243 | 6,122,255 | 563 |
| Direct | 73,724 | 4 | 0 | 6,275,101 | 58 |
| Distilled | 73,716 | 9 | 3 | 6,194,577 | 313 |
| Full | 73,721 | 7 | 0 | 6,190,807 | 279 |
| Medium | 73,717 | 7 | 4 | 6,104,348 | 299 |
| Takeoff | 73,718 | 7 | 3 | 6,105,613 | 362 |
| Takeoff-Full | 73,719 | 8 | 1 | 6,102,703 | 399 |

Takeoff-Full was fastest here. Its two students finished within 0.05%
of its time with fewer overshoots. Direct had the fewest failures. The
original Full reached two more goals than Takeoff-Full. Baseline was
quick on the lanes it completed but timed out on 55 high-speed stops.
All six other models finished every standard, challenge and runway
attempt. Their misses came on cave terrain.

Each row used the same [takeoff simulator](../launch/TRAINING.md) and
the same lane identities. Full, Distilled and the three takeoff actors
ran on the RTX 4090. Baseline and Direct ran on the HP CPU with two
threads. As a cross-check, the first 2,000 Distilled lanes in each of
the four groups were replayed on the CPU. All 8,000 rows matched their
GPU counterparts in every reported field. This compares episode
outcomes, timing and movement counters. It does not assert that every
floating-point operation agrees on both machines.

See [the seven-model commands](#compare-all-seven-models) to reproduce
this table. The earlier [four-way comparison](matched.tsv) uses its own
intersection of finishes on its original test splits. To recalculate
that file from the original lane logs and JSON summaries, run

```sh
python3 neural/report.py --recount neural/runs --matched neural/build/recount.tsv
cmp neural/results/simulator/matched.tsv neural/build/recount.tsv
```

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

## Final turn and stair logic

The second revision at `4a9cfedc8` waits for the near edge while airborne
and points a sprint jump toward the landing on a turning double step.
The earlier data remains available above. No weights changed.

| Regression set | Baseline | Full | Distilled | Direct |
| --- | ---: | ---: | ---: | ---: |
| [Standard](landing-test.tsv) · [control](landing-test-control.tsv) | 64,000 | 64,000 | 64,000 | 64,000 |
| [Challenge](landing-challenge.tsv) · [control](landing-challenge-control.tsv) | 32,130 | 32,768 | 32,768 | 32,768 |
| [First caves](landing-caves.tsv) · [control](landing-caves-control.tsv) | 10,211 | 10,240 | 10,240 | 10,239 |
| [Audit caves](landing-audit.tsv) · [control](landing-audit-control.tsv) | 20,372 | 20,478 | 20,478 | 20,477 |

Both remaining audit misses were Speed II falls. Returning to the real
caves with [the model and guard together](../regressions/README.md)
gave a controlled finish in both cases.

### Eight new worlds after freezing the change

The [reserve evaluation](reserve-caves.tsv) uses `1f2d9371d` and
`cave_reserve`, seed 632873, with 5,120 new layouts. The same trained
actors saw 40,960 attempts apiece. No reserve world contributed to
learning, checkpoint selection or the stair changes.

| Model | Finishes | Falls | Timeouts | Mean ticks on 40,819 common finishes |
| --- | ---: | ---: | ---: | ---: |
| Baseline | 40,831 | 26 | 103 | 75.84 |
| Full | 40,953 | 7 | 0 | 76.37 |
| Distilled | 40,948 | 9 | 3 | 76.32 |

In the [same-size comparison](reserve-caves-control.tsv), Direct had
40,956 finishes, four falls and no timeouts. Distilled averaged 76.35
ticks against Direct's 77.14 on their 40,945 shared finishes. For these
caves Direct had the best reliability, while distillation saved about
one percent of travel time including stopping. Performance on a handful
of related descents can move the finish counts. For example, lanes
18827 and 39307 have the same start and goal with different entry states.
The gaps here do not establish that larger networks always move better.

## Compare all seven models

The original evaluations used different simulator revisions and different
numbers of lanes. To include all seven, use the same takeoff bundle and
seed per group for every actor. The [takeoff training notes](../launch/TRAINING.md)
identify that bundle. The exported actor files stay local. Direct is the
comparison student trained from the scripted pilot. It is excluded from
the game's model selector.

The commands below use a fresh directory for the lane files. Set
`actors` to the directory holding the seven named exports and `bundle`
to the extracted training bundle. On a CPU use `--device cpu` and
reduce `CADENCE_SIM_THREADS` to fit the machine.

```sh
set -eu
out=neural/runs/seven
mkdir "$out"
export CADENCE_SIM_THREADS=8 OMP_NUM_THREADS=1
for actor in Distilled Medium Full Takeoff Takeoff-Full Baseline Direct; do
  for part in std hard runway reserve; do
    case "$part" in
      std) split=test; size=12288 ;;
      hard) split=challenge_test; size=12288 ;;
      runway) split=runway_test; size=8192 ;;
      reserve) split=cave_reserve; size=40960 ;;
    esac
    stem="$out/$actor-$part"
    python "$bundle/learn.py" eval --device cuda --classpath "$bundle/cadence.jar" \
      --model "$actors/Cadence-1-$actor.bin" --split "$split" --eval-episodes "$size" \
      --details "$stem.tsv" > "$stem.json"
  done
done
python3 neural/report.py --recount-seven "$out" --matched "$out/summary.tsv"
```

The comparison rejects mismatched simulator digests, lane identities,
route lengths and inconsistent totals. Each model's success count uses
all attempts. Speed uses only lanes finished by every model. For the
runway group the split is the first crossing 11 blocks before the goal.
The remaining time includes the final approach and settling.

## Reading and reproducing the tables

The [terrain notes](../../CAVES.md) specify layout counts and seeds.
Eight attempts at each cave layout vary player state and equipment.
Paths from one world can share a passage. Counts represent attempts,
not independent maps or human races.

Build the appropriate revision with `python3 neural/pack.py --caves`.
Extract `neural/build/cadence.tar` into a new working directory. The
included `cadence.jar` supplies the simulation. Invoke the current
`neural/learn.py` for the recorded evaluation format with hashes.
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
