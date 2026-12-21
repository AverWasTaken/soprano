# Dry waterfall exits

`Cadence-3-Stream.bin` chooses a last stroke when a swim ends at a dry ledge
and the path continues straight. A source one block below the lip, its
three level-one neighbors, a falling column, and a swimmer centered against
the wall must match the simulation. Turns, higher sources, wet crests and
uncertain predictions retain the original controls. Bucket climbs keep
`Cadence-2-Water.bin` and its 0.85-block stop limit for pickup.

## Reproduction

From the project root with the headless classes compiled and the neural
Python environment active, run on one CPU. The stream and bucket actors
share the WTR1 observations and actions. They use different training labels.

```bash
export OMP_NUM_THREADS=1 MKL_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1
d=neural/build/water3
n=baritone/pathing/neural
javac -J-XX:ActiveProcessorCount=1 -cp neural/build/classes -d "$d" \
  src/main/java/$n/WaterExit.java neural/headless/$n/WaterExitLab.java
lab() {
  java -XX:ActiveProcessorCount=1 -cp "$d:neural/build/classes" \
    baritone.pathing.neural.WaterExitLab "$@"
}
lab train "$d/stream.tsv"
python3 neural/train_step.py "$d/stream.tsv" "$d/Cadence-3-Stream.bin" --water
lab test "$d/Cadence-3-Stream.bin"
lab test src/main/resources/assets/soprano/cadence/Cadence-2-Water.bin
```

## Simulator measurements

Search scores all 24 strokes at 8,192 starts. Time ends when the grounded
player enters the next block, with linear interpolation inside the final
tick for training. The lab reports whole ticks saved on 4,096 independent
starts. The comparison assumes a straight sprint after landing. It counts a
landing only on the ledge, 0.06–0.85 blocks in, with positive speed and
enough room to coast to a stop within the two checked blocks.

| Dry exit controls | Safe crossings | Total ticks saved | Mean landing speed (blocks/tick) |
| --- | ---: | ---: | ---: |
| Original waterfall | 4,096 | 0 | 0.09754 |
| Continue sprint with full stroke | 4,096 | 4,948 | — |
| Continue sprint with bucket actor proposals | 4,096 | 6,588 | 0.11202 |
| Continue sprint with trained stream actor | 4,096 | 6,623 | 0.11678 |

The stream actor improved 4,050 starts. Replaying the same choices with
depth perturbed by up to 0.02 blocks and vertical speed by up to 0.004
blocks/tick gave no unsafe or slower crossings against the original controls.
In the recorded `streamrise` run `20261221-033102-202364707`, tick 80
replays the original landing at tick 93 within 0.001 blocks and reaches the
next block at tick 96. The new simulation predicts ticks 90 and 94.
In the [final Survival run](results/cadence3/README.md), the player
used stroke 14 and reached both positions on the predicted ticks,
keeping sprint active through the landing.
