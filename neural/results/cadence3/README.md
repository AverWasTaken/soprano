# Cadence 3 movement checks

## Training

The staircase policy ranks 96 combinations of launch timing and support
positions. The recovery policy considers the same layouts with a short
strafe on one, two or three flights. Both networks run on the CPU and
the runtime simulator checks the proposed input sequence before takeoff.
The water policy ranks 24 last strokes for a dry exit.

[Training commands](../../INTERACTIONS.md#reproducing-the-training) and
[stream experiment](../../WATER_EXIT.md) describe the separate runs.
The training files contained 166,337 staircase examples, 44,135 recovery
examples and 8,192 stream examples. The first two figures include repeated
examples from the refinement pass.

[Approach results](approaches.tsv) compare launches on 19 terrain families.
The validation set used seed 264232. A second set used seed 826743 after
choosing the weights. Reproduce that set from the repository root.

```bash
neural/run compile
models=src/main/resources/assets/soprano/cadence
java -Xmx240m -XX:ActiveProcessorCount=2 -Dstairs.count=8192 -Dstairs.seed=826743 \
  -cp neural/build/classes baritone.pathing.neural.StairLab test "$models/Cadence-3-Stair.bin"
java -Xmx240m -XX:ActiveProcessorCount=2 -Dstairs.count=8192 -Dstairs.seed=826743 \
  -cp neural/build/classes baritone.pathing.neural.StairLab recovery-test "$models/Cadence-3-Recovery.bin"
```

| Fresh starts | Straight only | Additional with steering | Total |
| --- | ---: | ---: | ---: |
| Feasible by exhaustive search | 102,026 | 29,539 | 131,565 |
| Verified network choices | 102,026 | 29,539 | 131,565 |
| Matched the top simulated action | 101,556 | 29,211 | 130,767 |

The recovery test only considers starts with no straight solution. Of
155,648 starts, 24,083 had no solution in either action set. The test
samples speed and distance in an aligned lane with ordinary physics.
Its success rate measures choice coverage inside that simulator. Inventory,
protection, available space, actual aim and lateral drift can further limit
which moves occur during a Survival run.

## Minecraft 26.4

[Course results](minecraft.tsv) contain the actual Survival attempts,
including the original corner stall. A dash indicates an unrecorded or
inapplicable metric. The [course definitions](../../reference/COURSES.md)
describe the checks. The renderer records which blocks are marked for
contact on tight bends. `walk_into_near_ticks` counts samples within two
horizontal blocks of a highlighted block.

* The tight turns and contact controls switch `cadenceMovement` off and
  on. The `edges` and `brush` runs compare the previous JAR and first fix.
  The old vine run reached the goal but failed the smoothness check.
* Block and water courses keep Cadence running and switch only
  `cadenceInteractions`. The `interactions` build includes the three
  new policies. On `stump4`, recovery 189 shortened the first flight
  without releasing sprint. The climb used one block and reached the
  goal in 72 ticks. `streamrise` used stroke 14 and landed on tick 90,
  then crossed the next block on tick 93. The stop test measures
  interruption and pickup, so its time cannot be compared with a full run.
* The `regression` run at 23e4a97fc includes the generated `wildvault`
  hill on seed 26040601. Its diagonal exit had one wall hit, which
  prompted the last steering correction. The `final` run repeats all
  seven marked bends with that correction.

The final run used Fabric build `0c2432fcf` on Minecraft 26.4. The JAR's
SHA-256 was `a2bd0220f00ffa2072a9e0b53cd1b5511a14bed5d6cdf032a4f321994f651a5f`.
All 20 attempts reached the goal with full health. With Cadence on, all
seven marked bends finished without reversals, stalls or hard contacts.
The vine corner took 104 ticks, down from 154 with 31 reversals and 18
hard contacts in the original build. On `tightdiag`, X reached 312.3205
on tick 53 and sprint stayed active through the next jump. On `tightstep`,
four backward inputs slowed the approach to the raised turn. The player
continued moving forward on all four ticks.

The same JAR used recovery 189 on `stump4` and spent one block instead
of two, finishing in 72 ticks versus 110 with interactions off. The
generated hill took 49 ticks versus 60. On `streamrise`, stroke 14
landed on tick 90 and entered the next cell on tick 94 with sprint held.

The terrain courses represent specific layouts. They exercise real
clicks, sprint state and server physics but do not establish a general
speedup across randomly generated worlds.
