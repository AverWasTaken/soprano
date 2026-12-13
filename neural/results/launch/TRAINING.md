# Reproduce the takeoff experiment

Use JDK 25 to create the same standalone bundle as revision `cefeba93b`.
The [widening tool](../../widen.py) comes from `5f3a99cde`. The learner
itself needs only the bundle. The models are the frozen
[Full](../full/README.md) and [Distilled](../student/README.md) exports.
Run the commands from the worktree root with a new output directory.

```sh
set -eu
out=neural/runs/repeat-takeoffs
mkdir "$out"
python neural/pack.py --caves --out "$out/advanced.tar"
cp neural/build/models/Cadence-1-Full.bin "$out/base-full.bin"
cp src/main/resources/assets/soprano/cadence/Cadence-1.bin "$out/base-student.bin"
cp neural/widen.py "$out/"
cd "$out"
sha256sum -c - <<'CHECK'
10d932e9b9f85e1683e2015f233e170cef06edf5eb68d2db5dabe78b488fbd8e  advanced.tar
909f854ffd1a4fc68ecb79f3e0f503051f6e1a25965ecf4df2f4a98ba66c0f22  base-full.bin
6b75218e2e57f76af315e41a58d67f9199f87257337067fd09607065cb385e83  base-student.bin
ead4048d90b9355b7e28fbb653825a7b941cf5b93bd6403df6fbd95262494f88  widen.py
CHECK
tar -xf advanced.tar
sha256sum -c SHA256SUMS
```

The learning machine used one 24 GB RTX 4090, PyTorch 2.8.0 with CUDA
12.8, Java 21 and eight simulator workers. Use the same precision and
exported float32 policies for evaluation. The exact trained weights can
vary between systems.

```sh
export CADENCE_SIM_THREADS=8 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 MKL_NUM_THREADS=1
train_cadence_takeoffs() {
    python -u learn.py train --device cuda --threads 1 --classpath cadence.jar \
      --keep-actors --steps 33554432 --blocks 3 --bf16 --curriculum mixed_caves \
      --batch 1024 --rollout 32 --minibatch 4096 --warmup-steps 524288 --epochs 2 \
      --pretrain-steps 1048576 --teacher-mix .08 --explore .012 --eval-every 4194304 \
      --eval-episodes 3072 "$@"
}
train_cadence_takeoffs --out launch-full --seconds 2340 --hidden 4096 --seed 26501 \
  --init-actor base-full.bin --distill base-full.bin --lookahead --lookahead-weight 2.4 \
  --distill-weight .9 --temperature 1.65 --lr .000008
```

Rank the eight scheduled exports from 4,194,304 through 33,554,432 and
the original actor before distillation. Do this again for each student
with the old Distilled actor as the reference. The 1,048,576-step
warmup export is excluded from all three rankings. The ranking reads
34,816 attempts per model. Comparisons between rankings need a new
intersection of common successes.

```sh
mkdir selection
score_cadence_candidate() {
    stem=selection/$1
    model=$2
    for test in std:validation hard:challenge_validation cave:cave_validation runway:runway_validation; do
        count=10240
        if [ "$test" = runway:runway_validation ]; then count=4096; fi
        prefix=$stem-${test%:*}
        python learn.py eval --device cuda --threads 1 --classpath cadence.jar \
          --model "$model" --split "${test#*:}" --eval-episodes "$count" \
          --details "$prefix.tsv" > "$prefix.json"
    done
}
rank_cadence_takeoffs() {
    label=$1
    ref=$2
    kind=$3
    set -- selection/orig-"$ref"
    for step in 4194304 8388608 12582912 16777216 20971520 25165824 29360128 33554432; do
        score_cadence_candidate "$label-$step" "launch-$label/candidates/$step.bin"
        set -- "$@" "selection/$label-$step"
    done
    python ../../selection.py --runways "$@" --out "$kind-selection.tsv"
}
score_cadence_candidate orig-full base-full.bin
score_cadence_candidate orig-student base-student.bin
rank_cadence_takeoffs full full teacher
```

In the recorded run the best Full export was at step 12,582,912. Substitute
the highest-ranked teacher from your run when repeating the experiment.
Both students start with the original Distilled policy. The larger one
adds trainable units with zero initial influence on the scores. The
initial export had SHA-256
`390ea15239e2e0dfda342a9d2b3ec60bc187f21a83c0529d231e79bd52b3d71f`.

```sh
teacher=launch-full/candidates/12582912.bin
distill_cadence_takeoffs() {
    train_cadence_takeoffs --seed 26502 --distill "$teacher" --runways \
      --temperature 1.7 --distill-weight .83 --lr .000045 "$@"
}
distill_cadence_takeoffs --out launch-student --seconds 1600 --hidden 768 --init-actor base-student.bin
rank_cadence_takeoffs student student student
python widen.py base-student.bin init-2048.bin --hidden 2048 --seed 26503
distill_cadence_takeoffs --out launch-mid --seconds 1650 --hidden 2048 --init-actor init-2048.bin
rank_cadence_takeoffs mid student mid
```

The logs record wall time through the final update and periodic
validation. They exclude provisioning, transfers, selection and the
subsequent test runs. Time limits bound each training invocation.
Infrastructure billing continues until the rented machine is terminated.
