#!/usr/bin/env bash
# Only ever target the disposable emulator created for this test.
set -eu
cd "$(dirname "$0")/.."
work=$PWD/out/art
mkdir -p "$work/config"
cp config/mock.yaml "$work/config"
unzip -p android/libs/agent.aar jni/armeabi-v7a/libgojni.so >"$work/libgojni.so"
unzip -p android/libs/agent.aar classes.jar >"$work/bridge.jar"
kotlinc -cp "$work/bridge.jar" tests/Smoke.kt -d "$work/test.jar"
kotlin=$(cd "$(dirname "$(command -v kotlinc)")/.." && pwd)
"$ANDROID_HOME/build-tools/36.1.0/d8" --min-api 23 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$work" "$work/test.jar" "$work/bridge.jar" "$kotlin/lib/kotlin-stdlib.jar"
if [[ ${BUILD_ONLY:-0} == 1 ]]; then exit 0; fi
: "${ANDROID_SERIAL:?select a disposable emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 1
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || exit 1
adb push "$work" /data/local/tmp/bud-art
adb shell 'cd /data/local/tmp/bud-art && dalvikvm -Djava.library.path=/data/local/tmp/bud-art -cp classes.dex SmokeKt'
