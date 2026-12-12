#!/usr/bin/env bash
# Run inside HP's existing lab slot protocol. Only use a disposable dev checkout.
set -eu
mode=${1:-reference}
case "$mode:$#" in
    reference:0|reference:1) minutes=3 ;;
    courses:1|courses:2)
        minutes=12
        export SOPRANO_COURSES="${2:-all}"
        if test -n "${CADENCE_MODEL:-}"; then
            CADENCE_MODEL=$(realpath -e -- "$CADENCE_MODEL")
            export CADENCE_MODEL
        fi
        ;;
    *) echo "Usage: $0 [reference | courses [flat,slab,...]]" >&2; exit 2 ;;
esac
cd "$(dirname "$0")/../.."
test "$(git branch --show-current)" = experiment/neural-movement-26.4 || exit 2
test ! -e "$HOME/bt/NO_BUILDS" && test ! -e "$HOME/bt/RELEASE_PRIORITY" || exit 3
lock="$HOME/bt/LAB_LOCK"
mkdir "$lock" || { echo "Lab in use"; exit 4; }
owner="neural-26.4-$$"
printf '%s\n' "$owner" > "$lock/owner"
release_lab() {
    if test "$(cat "$lock/owner")" = "$owner"; then
        rm "$lock/owner"
        rmdir "$lock"
    fi
}
trap release_lab EXIT
mkdir -p neural/build/game
free -h
systemd-run --user --scope --quiet --unit="pt-run-neural-$$" --slice=pt.slice \
    -p MemoryMax=6G -p CPUWeight=50 python3 -I neural/reference/hp.py \
    --commit "$(git rev-parse HEAD)" --scenario "$mode" --max-minutes "$minutes" \
    --rdir-out "$PWD/neural/build/game/latest"
run=$(cat neural/build/game/latest)
grep -q 'scenario passed' "$run/summary.md"
if test "$mode" = courses; then
    python3 -I neural/reference/courses.py "$run"
fi
