#!/usr/bin/env bash
# Learn to rank alternate lines on low hills, terraced fields and slopes.
set -euo pipefail
cd "$(dirname "$0")/.."
if (( $# < 1 || $# > 2 )); then
    echo "Usage: $0 NEW_FOLDER [PREVIOUS_LINE.bin]" >&2
    exit 2
fi
out=$1
previous=${2:-}
PY=${PY:-python3}
export OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
if [[ -n $previous ]]; then test -s "$previous"; fi
mkdir "$out"
neural/run compile
line_lab() {
    java -Xmx256m -XX:ActiveProcessorCount=2 -cp neural/build/classes baritone.pathing.neural.LineLab "$@"
}

# Generate independent courses for training, checkpoint selection and testing.
sets=("sample flat 6308821 64000 8130071 5600 9244061"
      "relief hill 9646973 65536 7314527 5120 15027893"
      "slopes grade 5789021 24576 3796493 3072 9768233")
epochs=54
test_size=8192
if [[ ${QUICK:-0} == 1 ]]; then epochs=2; test_size=128; fi
for item in "${sets[@]}"; do
    read -r mode name seed maps validation val_size test_seed <<< "$item"
    if [[ ${QUICK:-0} == 1 ]]; then maps=512; val_size=128; fi
    line_lab "$mode" "$out/$name-train" "$seed" "$maps" 2
    line_lab "$mode" "$out/$name-val" "$validation" "$val_size" 2
done
for split in train val; do
    (cd "$out" && sha256sum {flat,hill,grade}-"$split"/part-*.f32) > "$out/$split.sha256"
done

"$PY" -B neural/lines.py train --train "$out/flat-train" --val "$out/flat-val" \
    --relief-train "$out/hill-train" --relief-val "$out/hill-val" \
    --slopes-train "$out/grade-train" --slopes-val "$out/grade-val" \
    --out "$out/net" --epochs "$epochs" --width 256 --seed 2258071
model="$out/net/best.bin"
sha256sum "$model"
if [[ ${QUICK:-0} == 1 ]]; then
    line_lab check
else
    line_lab check "$model"
fi

measure_line() {
    "$PY" -B neural/lines.py eval "$1" "$2" --reference "$3.txt" | tee "$3.json"
    line_lab verify "$1" "$3.txt"
}

for item in "${sets[@]}"; do
    read -r mode name seed maps validation val_size test_seed <<< "$item"
    line_lab "$mode" "$out/$name-test" "$test_seed" "$test_size" 2
    measure_line "$model" "$out/$name-val" "$out/$name-val"
    measure_line "$model" "$out/$name-test" "$out/current-$name-test"
    if [[ -n $previous ]]; then
        measure_line "$previous" "$out/$name-test" "$out/previous-$name-test"
        "$PY" -B neural/lines.py compare "$previous" "$model" "$out/$name-test" > "$out/paired-$name.json"
    fi
done
if [[ -n $previous ]]; then
    trials=6144
    if [[ ${QUICK:-0} == 1 ]]; then trials=128; fi
    line_lab routes "$out/routes" 27460589 "$trials" 2 "$previous" "$model"
    "$PY" -B neural/lines.py routes "$out/routes" > "$out/routes.json"
fi
