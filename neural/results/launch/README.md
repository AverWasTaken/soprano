# Cadence-1 takeoff training

This experiment tests when to jump and when to keep running. It includes
a new Full teacher and two students. The [earlier Full](../full/README.md)
and [original Distilled](../student/README.md) models are the controls.

## Checkpoint selection

All three runs used the same 26.4 physics and movement inputs. During
training the Full learner tried alternate first moves in a copy of the
simulator. The best checkpoint incorporated 186,912 corrected decisions
in its first 12,582,912 inputs. Both students learned from this frozen
checkpoint. Neither student used the alternate-move search. Both started
with the original Distilled decisions and followed the same training
schedule. The wider student started with additional units that did not
affect the initial predictions.

Every training run lasted 33,554,432 steps. Its eight snapshots were
ranked by validation finishes, fewer falls and then time on common
finishes. A finish requires three settled ticks. The same pilot counts
as a failure if it falls, leaves the course or times out.

| Model | Parameters | Selected step | Validation finishes | Training steps/s | Log |
| --- | ---: | ---: | ---: | ---: | --- |
| [Full](teacher-selection.tsv) | 102,588,431 | 12,582,912 | 34,816 | 44,091 | [Training](teacher.jsonl) |
| [Medium](mid-selection.tsv) | 26,128,399 | 33,554,432 | 34,815 | 109,523 | [Training](mid.jsonl) |
| [Distilled](student-selection.tsv) | 3,899,919 | 20,971,520 | 34,815 | 160,336 | [Training](student.jsonl) |

The two students each fell on challenge validation lane 2393, with Jump
Boost II and two slime landings. The new Distilled actor's uncorrected
replay shows the first rejected input at tick 22 and the fall at tick
57. The [real landing tests](../../reference/COURSES.md#check-difficult-landings)
separately test the terrain with live A* planning and safeguards.

## Fixed evaluations

After selection the five actors each attempted 73,728 episodes without
safety interventions, a scripted teacher or an A* replan. Every actor
finished all 12,288 [standard](std.tsv), 12,288 [challenge](hard.tsv)
and 8,192 [long approaches](runway.tsv). The only misses came from the
40,960 [cave attempts](reserve.tsv). All five finished the same 73,708
episodes used for the timing totals.

| Actor | Cave finishes | Falls | Timeouts | Total ticks on shared finishes | Overshoots |
| --- | ---: | ---: | ---: | ---: | ---: |
| Original Full | 40,953 | 7 | 0 | 6,233,626 | 279 |
| Original Distilled | 40,948 | 9 | 3 | 6,237,716 | 313 |
| Takeoff Full | 40,951 | 8 | 1 | 6,144,974 | 399 |
| Takeoff Medium | 40,949 | 7 | 4 | 6,146,692 | 299 |
| Takeoff Distilled | 40,950 | 7 | 3 | 6,147,846 | 362 |

An overshoot means the raw actor passed the goal by more than half a
block at some point. It can still return to the goal and finish.
There was a measurable tradeoff. The new Full model was fastest overall
but had more overshoots and two more cave misses than the original
Full model. The two new students finished within 0.05% of the new Full
model's total time. Medium overshot less often than either of them.

The new long-approach lengths were held out until selection. The three
other sets include earlier regression lanes. No controller learned from
these four evaluation splits. The [cave terrain](../../CAVES.md) repeats
5,120 layouts with varied starts and equipment. A handful of related
descents accounts for several misses. These figures describe these
specific tests and one training seed for each student.

### What the faster decisions look like

On the long approaches Medium averaged 84.16 ticks from start to settled
stop, compared with 89.24 for the original Distilled actor. On ice with
Slow Falling the corresponding figures were 93.0 and 119.3. Under a low
ceiling on blue ice, Medium overshot on 33 of 512 trials and original
Distilled on 120. On open blue ice, Medium overshot on 73 and original
Distilled on 55. A single surface average hides that difference.

A separate [64-block timing check](pace.tsv) allows the actor to finish
in the air. Medium and the new Distilled model each took 184 ticks on
stone, 146 on blue ice and 134 in a two-block tunnel. With Speed II on
stone, both kept running and took 165 ticks. Holding jump took 172.
On Soul Speed III terrain both stayed grounded and took 143 ticks.
The fixed input patterns are keyboard strategies. No human race was timed.

### Runtime verification

The Java loader rejected a corrupted copy of each export. Greedy Java
actions matched PyTorch on 1,920 sampled simulator states per model.
The largest action score differences were 0.0000191 for Full, 0.0000210
for Medium and 0.0000134 for Distilled. The Java 25 replay of lane 2393
on HP also matched the Java 21 replay on the training host, including
every recorded input, position, velocity and guard decision.

See [the commands](TRAINING.md) for the exact schedules and model
initialization. Each score table includes the evaluated model digest.
