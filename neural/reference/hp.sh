#!/usr/bin/env bash
# Run inside HP's existing lab slot protocol. Only use a disposable dev checkout.
set -eu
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
    --commit "$(git rev-parse HEAD)" --scenario reference --max-minutes 3 \
    --rdir-out "$PWD/neural/build/game/latest"
grep -q 'scenario passed' "$(cat neural/build/game/latest)/summary.md"
