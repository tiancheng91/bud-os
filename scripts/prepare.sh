#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p android/libs android/assets/kws out
get() {
    if ! test -f "$2"; then curl --fail --location --retry 3 "$1" -o "$2.part"; mv "$2.part" "$2"; fi
    echo "$3  $2" | shasum -a 256 -c -
}
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
get "$base/v1.12.23/sherpa-onnx-1.12.23.aar" android/libs/sherpa.aar 67aa920e08c6fb6d784009ae8c58f8a151c59041bdf77fd90bbbe56eb9522975
get "$base/asr-models/ten-vad.onnx" android/assets/kws/ten-vad.onnx 718cb7eef47e3cf5ddbe7e967a7503f46b8b469c0706872f494dfa921b486206
