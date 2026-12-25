#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../agent"
mkdir -p ../out ../android/libs
export GOARM=7
bind() { gomobile bind -target=android/arm -androidapi 23 -trimpath -ldflags="-s -w" -o "$1" "$2"; }
if [[ ${BASELINE:-0} == 1 ]]; then bind ../out/empty.aar ./baseline; fi
target=$(python3 ../devices/profile.py "${DEVICE:-generic}" target)
gomobile bind -target="$target" -androidapi 23 -trimpath -ldflags="-s -w" -o ../android/libs/agent.aar ./mobile
unzip -l ../android/libs/agent.aar
