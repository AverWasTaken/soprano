#!/usr/bin/env bash
# Train Cadence's takeoffs on slick runways, close steps and uphill tunnels.
set -euo pipefail
cd "$(dirname "$0")/.."
home=${1:-neural/build/flight-approach}
: "${PY:=python3}"
export OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
mkdir "$home"
neural/run compile

flight_lab() {
    local split=$1 offset=$2
    shift 2
    java -XX:ActiveProcessorCount=2 -Xmx256m "-Dflight.$split=true" "-Dflight.sampleOffset=$offset" \
        "-Dflight.explore=$explore" "-Dflight.audit=$audit" -cp neural/build/classes baritone.pathing.neural.FlightLab "$@"
}

sample_split() {
    local phase=$1 offset=0 next=0 split maps seed folder
    shift
    mkdir "$home/$phase"
    while (( $# )); do
        split=$1 maps=$2 seed=$3
        shift 3
        folder="$home/$phase-$split"
        flight_lab "$split" "$offset" sample "$folder" "$seed" "$maps" 2 > "$folder.tsv"
        for worker in 0 1; do
            mv "$folder/part-$worker.f32" "$home/$phase/part-$next.f32"
            next=$((next+1))
        done
        rmdir "$folder"
        offset=$((offset+maps))
        tail -1 "$folder.tsv"
    done
    (cd "$home/$phase" && sha256sum part-*.f32) > "$home/$phase.sha256"
}

explore=false audit=true
sample_split val ice 2800 3291803 brake 4096 3308867 dry 4096 8425843 rush 8192 2654699 climbs 1500 2155991 \
    bends 8192 6631999 tunnels 8192 8473201 covered 8192 9132817
explore=true audit=false
sample_split train ice 44800 2875301 brake 16384 5211623 dry 24576 5181961 rush 24576 3826539 climbs 8000 5157727 \
    bends 65536 4816321 tunnels 81920 3684031 covered 65536 2646119
"$PY" -B neural/flight.py train --train "$home/train" --val "$home/val" --out "$home/result" \
    --width 768 --blocks 3 --seed 786421 --epochs 60 --batch 1024 --lr .001 --seconds 7500
weights="$home/result/best.bin"
"$PY" -B neural/flight.py verify "$weights" "$home/val" "$home/verify.txt"
explore=false audit=true
flight_lab ice 0 verify "$weights" "$home/verify.txt" | tee "$home/verify.log"
for config in "ice 3291803 2800" "brake 3308867 4096" "dry 8425843 4096" "rush 2654699 8192" "climbs 2155991 1500" \
              "bends 6631999 8192" "tunnels 8473201 8192" "covered 9132817 8192"; do
    read -r split seed maps <<< "$config"
    flight_lab "$split" 0 eval "$weights" "$seed" "$maps" 2 > "$home/eval-$split.tsv"
    tail -1 "$home/eval-$split.tsv"
done
sha256sum "$weights"
