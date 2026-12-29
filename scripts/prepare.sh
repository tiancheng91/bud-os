#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p android/libs/{armeabi-v7a,arm64-v8a} out
get() {
    if ! test -f "$2"; then curl --fail --location --retry 3 "$1" -o "$2.part"; mv "$2.part" "$2"; fi
    echo "$3  $2" | shasum -a 256 -c -
}
base=https://raw.githubusercontent.com/TEN-framework/ten-vad/d3bf5b1719f89e81c91d42c9bdc6b23fa5cf6a76/lib/Android
get "$base/armeabi-v7a/libten_vad.so" android/libs/armeabi-v7a/libten_vad.so ab44fcf66569989635fd7466596912ec70ab6271f53a7102fa2e6f801d27d386
get "$base/arm64-v8a/libten_vad.so" android/libs/arm64-v8a/libten_vad.so 6bc63b352ff5d0752b7c90ca7eb0b23189d5e9cbea9979f82fac962d2ac3c5a5
