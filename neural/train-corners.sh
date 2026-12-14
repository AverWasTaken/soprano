#!/usr/bin/env bash
# Learn one ranking for dry ledges, icy ledges and turns into a narrow passage.
set -euo pipefail
cd "$(dirname "$0")/.."
if (( $# < 1 || $# > 2 )); then
    echo "Usage: $0 NEW_FOLDER [PRIOR_CORNER.bin]" >&2
    exit 2
fi
folder=$1
previous=${2:-}
PY=${PY:-python3}
if [[ -n $previous ]]; then test -s "$previous"; fi
export OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
count=65536 val=8192 test=16384 epochs=52
if [[ ${QUICK:-0} == 1 ]]; then count=512 val=256 test=128 epochs=2; fi
mkdir "$folder"
mkdir "$folder/train" "$folder/val"
neural/run compile

turn_lab() {
    local mode=$1
    shift
    java -Xmx192m -XX:ActiveProcessorCount=2 "-Dcorners.$mode=true" \
        -cp neural/build/classes baritone.pathing.neural.CornerLab "$@"
}

sets=("plain 0 7237493 6387217 3769231" "ice 1 5857027 6614797 4246311" "supported 2 2410703 5357063 6439813")
for item in "${sets[@]}"; do
    read -r mode part train valid held <<< "$item"
    turn_lab "$mode" sample "$valid" "$val" "$folder/val/part-$part.f32"
    turn_lab "$mode" sample "$train" "$count" "$folder/train/part-$part.f32"
done
for split in train val; do
    (cd "$folder/$split" && sha256sum part-*.f32) > "$folder/$split.sha256"
done

"$PY" -B neural/flight.py train --corner --train "$folder/train" --val "$folder/val" \
    --out "$folder/result" --device cpu --width 384 --blocks 2 --epochs "$epochs" \
    --batch 1024 --seed 3849209 --temperature .33 --lr .00165 --seconds 1600
model="$folder/result/best.bin"
sha256sum "$model"
"$PY" -B neural/flight.py verify "$model" "$folder/val" "$folder/verify.txt"
turn_lab plain verify "$model" "$folder/verify.txt" | tee "$folder/verify.log"
turn_lab plain check "$model"

for item in "${sets[@]}"; do
    read -r mode part train valid held <<< "$item"
    turn_lab "$mode" eval "$model" "$valid" "$val" > "$folder/val-$mode.tsv"
    turn_lab "$mode" eval "$model" "$held" "$test" > "$folder/held-$mode-current.tsv"
    turn_lab "$mode" eval fixed "$held" "$test" > "$folder/held-$mode-fixed.tsv"
    if [[ -n $previous ]]; then
        turn_lab "$mode" previous "$previous" "$valid" "$val" > "$folder/old-$mode.tsv"
        turn_lab "$mode" previous "$previous" "$held" "$test" > "$folder/held-$mode-previous.tsv"
    fi
    echo "$mode"
    tail -n 1 "$folder/held-$mode-current.tsv"
done
