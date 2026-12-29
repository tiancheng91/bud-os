#!/usr/bin/env bash
set -euo pipefail
dest=$(realpath -m "$1")
mkdir -p "$(dirname "$dest")"
cd "$(dirname "$0")"
echo '4810a41458028241bd436d2bfb9012bba65f03e6cc3c8c0cfa9708a67fc2d242  yaya119.bin' | sha256sum -c -
case "$2" in
  host) exec g++ -DHOST_TEST -std=c++17 -O3 -ffp-contract=off wake.cpp w.S -o "$dest" ;;
  armeabi-v7a) target=armv7a-linux-androideabi23; opts=(-mfpu=neon) ;;
  arm64-v8a) target=aarch64-linux-android23; opts=() ;;
  *) exit 2 ;;
esac
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/$target-clang++" \
    -std=c++17 -O3 -ffp-contract=off -fvisibility=hidden -fPIC -shared -static-libstdc++ \
    "${opts[@]}" -Wl,-z,max-page-size=16384 -Wl,--no-undefined wake.cpp w.S vad.cpp "../libs/$2/libten_vad.so" -o "$dest"
