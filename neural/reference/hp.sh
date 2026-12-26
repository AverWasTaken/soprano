#!/usr/bin/env bash
# Run inside HP's existing lab slot protocol. Only use a disposable dev checkout.
set -eu
mode=${1:-reference}
seed=()
case "$mode:$#" in
    reference:0|reference:1) minutes=3; seed=(--seed 2641202612) ;;
    terrain:1|terrain:2)
        case "${2:-all}" in train|validation|test|audit|reserve|all|development|unseen|expedition) ;; *) exit 2 ;; esac
        ;;
    courses:1|courses:2)
        minutes=16
        export SOPRANO_COURSES="${2:-all}"
        if test "$SOPRANO_COURSES" = unseen; then seed=(--seed 2641202612); fi
        if [[ ,$SOPRANO_COURSES, == *,wildvault,* ]]; then seed=(--seed 26040601); fi
        if [[ $SOPRANO_COURSES =~ ^(expedition|outside|outcrop|fault|squeeze|horseshoe|traverse|crosscut|undulation|narrows|hilltop|downhill|contour|meadow|ridgeline|woodline|grove|hollow|riverbank|crosshill)(,|$) ]]; then
            seed=(--seed 26040601)
            minutes=20
        fi
        if test "$SOPRANO_COURSES" = risers; then seed=(--seed 26040302); fi
        if [[ $SOPRANO_COURSES =~ ^autoclutch(,|$) ]] && test -z "${CADENCE_JAR:-}"; then
            echo "autoclutch needs CADENCE_JAR, the unoptimized 26.4 jar" >&2
            exit 2
        fi
        if test -n "${CADENCE_MODEL:-}"; then
            CADENCE_MODEL=$(realpath -e -- "$CADENCE_MODEL")
            export CADENCE_MODEL
        fi
        if test -n "${CADENCE_JAR:-}"; then
            CADENCE_JAR=$(realpath -e -- "$CADENCE_JAR")
            export CADENCE_JAR
        fi
        ;;
    *) echo "Usage: $0 [reference | courses [flat,slab,...] | terrain [train|validation|test|audit|reserve|all|development|unseen|expedition]]" >&2; exit 2 ;;
esac
cd "$(dirname "$0")/../.."
case "$(git branch --show-current)" in
    experiment/neural-movement-26.4|experiment/cadence-2-26.4) ;;
    *) exit 2 ;;
esac
test ! -e "$HOME/bt/NO_BUILDS" && test ! -e "$HOME/bt/RELEASE_PRIORITY" || exit 3
lock="$HOME/bt/LAB_LOCK"
mkdir "$lock" || { echo "Lab in use"; exit 4; }
owner="neural-26.4-$$"
printf '%s\n' "$owner" > "$lock/owner"
settings=fabric/run/client/baritone/settings.txt
kept=
release_lab() {
    # Every # command saves all settings, so an autoclutch run would leave its own behind for the next course
    if test -n "$kept"; then
        if test -f "$kept/settings.txt"; then cp -p "$kept/settings.txt" "$settings"; else rm -f "$settings"; fi
        rm -rf "$kept"
    fi
    if test "$(cat "$lock/owner")" = "$owner"; then
        rm "$lock/owner"
        rmdir "$lock"
    fi
}
trap release_lab EXIT
if test "$mode" = terrain; then
    free -h
    systemd-run --user --scope --quiet --unit="pt-terrain-$$" --slice=pt.slice \
        -p MemoryMax=4G -p CPUWeight=50 python3 -I neural/reference/terrain_worlds.py "${2:-all}"
    exit
fi
mkdir -p neural/build/game
if [[ $mode = courses && $SOPRANO_COURSES =~ ^autoclutch(,|$) ]]; then
    copy=$(mktemp -d)
    if test -f "$settings"; then cp -p "$settings" "$copy/"; fi
    kept=$copy
fi
free -h
systemd-run --user --scope --quiet --unit="pt-run-neural-$$" --slice=pt.slice \
    -p MemoryMax=6G -p CPUWeight=50 python3 -I neural/reference/hp.py \
    "${seed[@]}" \
    --commit "$(git rev-parse HEAD)" --scenario "$mode" --max-minutes "$minutes" \
    --rdir-out "$PWD/neural/build/game/latest"
run=$(cat neural/build/game/latest)
grep -q 'scenario passed' "$run/summary.md"
if test "$mode" = courses; then
    if test -f "$run/model.sha256"; then
        expected=${CADENCE_CHOICE^^}
        if [ "$expected" = DIRECT ] || [ "$expected" = CANDIDATE ]; then
            choice=${expected,,}
            cmp "$run/cadence.bin" "fabric/run/client/baritone/cadence/Cadence-1-${choice^}.bin"
            expected=override
        fi
        grep -q "CADENCE loaded parameters=.* choice=$expected " "$run/gradle.log"
        (cd fabric/run/client/baritone/cadence && sha256sum -c "$run/model.sha256")
    fi
    if test -n "${CADENCE_JAR:-}"; then
        # A successful dev run would say nothing about the distributed mod.
        grep -q 'SOPRANO_COURSE_JAR verified ' "$run/gradle.log"
        (cd "$run" && sha256sum -c jar.sha256)
        cmp "$CADENCE_JAR" "$run/soprano-under-test.jar"
    fi
    if test "${CADENCE_FORECAST:-0}" = 1; then
        grep -q 'CADENCE_FORECAST ' "$run/gradle.log"
    fi
    if test "${CADENCE_COMMANDS:-0}" = 1; then
        grep -q 'SOPRANO_CADENCE_COMMANDS passed choices=7' "$run/gradle.log"
    fi
    if test "$SOPRANO_COURSES" = catches; then
        python3 -I neural/clutch/check.py "$run"
    elif [[ $SOPRANO_COURSES =~ ^autoclutch(,|$) ]]; then
        python3 -I neural/clutch/check_auto.py "$run"
    else
        python3 -I neural/reference/courses.py "$run"
    fi
fi
