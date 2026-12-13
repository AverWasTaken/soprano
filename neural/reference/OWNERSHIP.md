# Real client input and climb report

## Course groups

Run each group separately under the HP lab lock. Each run pairs the same
goal with Cadence off and on. The harness records both A* and actual feet.
The model gets no course name or hand-authored turning points. It can
leave the line by up to 15 blocks while keeping the original destination.

| Group | Pairs | Question |
| --- | ---: | --- |
| `ascents` | 12 | Can the player rise above a full block before touching its side? |
| `downhills` | 12 | Does it sprint over a one-block drop and keep enough room for the next step, turn or stop? |
| `beams` | 8 | How many steps can it clear without touching the front face under a low ceiling? |
| `elbows` | 12 | Can it wait for the opening before jumping into a tunnel or crossing a low shelf? |
| `outside` | 10 | Can it cross unedited forests, slopes, valleys and riverbanks? |
| `streams` | 7 | Can it stay in control in a shallow stream, even after a drop and during the last wet tick? |
| `detours` | 8 | Can it keep momentum through bends and jump between nearby crests? |
| `flanks` | 8 | Can it choose between a smooth pass and a climb, including a tree canopy and an opening in the ground? |
| `foothills` | 8 | Can the actor keep speed over two hills, follow a low shoulder and avoid the missing floor? |
| `grades` | 8 | Can it keep moving past a hill or a dip when the goal is on another level? |
| `parkour` | 12 | Can Soprano find and execute jumps onto narrow walls, fences, panes and islands? |
| `skyline` | 12 | Can it combine rising posts, turns, narrow beams, half slabs and low ceilings on new layouts? |
| `switches` | 10 | Can it step down from high posts and handle Jump Boost II on fences and glass? |
| `neos` | 12 | Can the player clear a wall with or without a run-up and turn around the next one? |
| `frost` | 8 | Can a running player jump from slippery ground and check the whole slide at the destination? |
| `circuits` | 4 | Can Cadence clear several types of obstacle on one uninterrupted route through the [practice lanes](PRACTICE.md)? |
| `village` | 9 | Can it keep moving over dirt paths, shallow snow and carpet while leaving tilled soil intact? |

```sh
CADENCE_JAR="$PWD/dist/soprano-api-fabric-1.3.0.jar" CADENCE_RECORD=1 \
  neural/reference/hp.sh courses flanks
```

The cyan arrow in a recording follows the measured motion and currently
selected inputs. On a committed jump the model can preview another
maneuver from the predicted landing. A new obstruction can shorten the
line. The original path remains visible. For closer inspection load the
run with [recording.py](../recording.py).

## Reading the results

Run from the worktree root with completed HP pairs. Use a fresh output
directory outside the runs. This reads the existing TSVs and Gradle trace.

```sh
r=neural/build/game/runs
python3 -B neural/reference/ownership.py --out neural/build/ownership \
  earlier="$r/20261212-193421-952c880fa" earlier="$r/20261212-200508-058409f71" \
  current="$r/20261212-201558-058409f71" current="$r/20261212-201215-058409f71"
```

`LABEL=RUN` overrides `--variant NAME`. Plain directories default to the
recorded jar hash prefix or `no-jar-hash`. Label different source builds
explicitly, even if the commit suffix matches. The report splits by label,
recorded jar hash, model and Fast Mode. It does not verify artifacts or seeds.

`courses.tsv` has one row per attempt. `summary.tsv` pools attempts by
group and overall for each mode. `summary.txt` shows both outcomes and
Cadence-on measurements. Blank fields and `?` mean unavailable or undefined.

- **Ownership** counts ticks after sample zero with W, A, S, D or Jump,
  including blocked ticks. Sneak alone and passive motion do not count.
  The command at player tick t owns the input at t+1. Owned ticks combine
  direct policy actions (including CORNER turns), committed FLIGHT and NEO inputs
  and lowercase recovery actions. An unmatched active tick is unowned. An unusable trace gives
  unknown ownership. Missing keys or zero active ticks leave the rate blank.
- **Gains** are off minus on in client ticks, positive when Cadence finishes
  sooner. Both mode rows show the same paired gain. Travel excludes planning
  and settling. Only pairs with two successful finishes count for gains.
  Requested cancellation on `cancelgap` and failures such as `no_path` stay
  in the outcomes. Compare variants on matching courses and seeds.
- **Contacts** count horizontal collision ticks. Major excludes minor flags.
  Each jump ends at first ground contact. `jump_dy` sums signed landing minus
  takeoff heights. A higher landing counts as an ascent. Climb contacts count
  only airborne ticks before first reaching that height, including takeoff.
  Clean ascents have none, even minor. This cannot identify the hit block.
  Unfinished jumps and missing collision columns give no clean-landing credit.
- **Descents** count dry landings one block below the previous ground
  contact, including running off an edge. A two-block fall that skips a
  step does not count as two one-block descents. `step_jumps` counts
  launches with Jump pressed, rising feet and active sprint. `held_sprints`
  requires sprint for the last four approach ticks through touchdown.
  The replay button **1-block drops** jumps to the first airborne tick
  and opens the speed graph. The report includes short stops and tests
  with sprint disabled, so a low count alone does not mean a failure.
- **Timing** uses nearest-rank milliseconds across raw latency rows, including
  warm-up and possible JIT outliers. Actor excludes zero-cost preselected
  inputs (`actor_zero`). Control includes every timing row. Profiling and
  issued actions can differ. Over-50 counts use a strict 50 ms threshold.
