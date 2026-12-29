#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../agent"
mkdir -p ../out ../android/libs
export GOARM=7
bind() { gomobile bind -tags=sqlite_omit_load_extension -target=android/arm -androidapi 23 -trimpath -ldflags="-s -w" -o "$1" "$2"; }
if [[ ${BASELINE:-0} == 1 ]]; then bind ../out/empty.aar ./baseline; fi
target=$(python3 ../devices/profile.py "${DEVICE:-generic}" target)
flags="-s -w"
# NDK r27 defaults to 4 KiB. Keep ARMv7-only builds small.
if [[ $target == *android/arm64* ]]; then
    flags+=" -extldflags=-Wl,-z,max-page-size=16384,-z,common-page-size=16384"
fi
tags=sqlite_omit_load_extension
if [[ ${DEVICE:-generic} == d10 ]]; then tags+=,bud_d10; fi
root=$(cd .. && pwd)
bash "$root/scripts/compact.sh" gomobile bind -tags="$tags" -target="$target" -androidapi 23 -trimpath -ldflags="$flags" -o "$root/android/libs/agent.aar" ./mobile
unzip -l ../android/libs/agent.aar
