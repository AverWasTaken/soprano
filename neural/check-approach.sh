#!/usr/bin/env bash
# Compare the flight policies on fresh, identical starts. A short run
# exercises all configurations without producing the published counts.
set -euo pipefail
cd "$(dirname "$0")/.."
if (( $# < 1 || $# > 2 )); then
    echo "Usage: $0 NEW_FOLDER [PRIOR_APPROACH.bin]" >&2
    exit 2
fi
out=$1
prior=${2:-}
built=src/main/resources/assets/soprano/cadence/Cadence-1
general=${FLIGHT_MODEL:-$built-Flight.bin}
approach=${APPROACH_MODEL:-$built-Approach.bin}
# Supply the walking network to repeat only the two combined-policy
# runs, allowing setup strides when none of the immediate jumps fit.
walker=${WALKING_MODEL:-}
if [[ -n $walker ]]; then
    test -s "$walker"
    if [[ -n $prior ]]; then
        echo 'Use a separate output folder for the prior model comparison' >&2
        exit 2
    fi
fi
test -s "$general" && test -s "$approach" || exit 2
if [[ -n $prior ]]; then test -s "$prior"; fi
mkdir "$out"
neural/run compile
sha256sum "$general" "$approach" > "$out/actors.sha256"
if [[ -n $prior ]]; then sha256sum "$prior" >> "$out/actors.sha256"; fi
if [[ -n $walker ]]; then sha256sum "$walker" >> "$out/actors.sha256"; fi

run_set() {
    local family=$1 seed=$2 maps=$3 variant stem model
    local variants=(combo mouse fixed) options=()
    if [[ ${QUICK:-0} == 1 ]]; then maps=32; fi
    if [[ -n $prior ]]; then variants+=(control); fi
    if [[ $family == bends || $family == tunnels ]]; then variants+=(straight); fi
    if [[ -n $walker ]]; then variants=(combo mouse); fi
    for variant in "${variants[@]}"; do
        model="$general"
        options=("-Dflight.approach=$approach")
        if [[ -n $walker ]]; then options+=("-Dflight.setup=$walker"); fi
        case "$variant" in
            combo) ;;
            mouse) options+=("-Dflight.mouse=.15") ;;
            fixed) options=(); model=fixed ;;
            control) options=("-Dflight.approach=$prior") ;;
            straight) options+=("-Dflight.straight=true") ;;
        esac
        stem="$out/held-$variant-$family"
        java -XX:ActiveProcessorCount=2 -Xmx256m -cp neural/build/classes \
            -Dflight.audit=true -Dflight.failures=true "-Dflight.$family=true" "${options[@]}" \
            baritone.pathing.neural.FlightLab eval "$model" "$seed" "$maps" 2 \
            > "$stem.tsv" 2> "$stem.log" || { tail -8 "$stem.log" >&2; return 1; }
        printf '%s %s ' "$family" "$variant"
        tail -1 "$stem.tsv"
        # Keep declined jumps in the denominator. Executing an arc that
        # misses or hits a wall is a different failure from declining it.
        awk -v n="$maps" '$1=="ALL" && $2==n && $3+$10==n && $5+$10==$4 && $11==0 && $12==0{ok=1}
                            END{exit !ok}' "$stem.tsv"
    done
}

run_set ice 5916227 14000
run_set brake 6035723 12288
run_set dry 6512039 16384
run_set rush 9726527 32768
run_set climbs 6995221 5000
run_set bends 9814751 32768
run_set tunnels 9273683 32768
run_set covered 8217407 32768
run_set standard 7381643 22000
run_set descents 8071963 8000
