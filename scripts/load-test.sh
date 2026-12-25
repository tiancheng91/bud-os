#!/usr/bin/env bash
# Run after make bind. No installation and no application state.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=$ANDROID_HOME/platforms/android-35/android.jar
mkdir -p out/load
javac -Xlint:-options --release 8 -cp "$sdk" -d out/load tests/Load.java
for name in empty agent; do
    d=out/load/$name
    mkdir -p "$d"
    aar=out/empty.aar
    if [[ $name = agent ]]; then aar=android/libs/agent.aar; fi
    unzip -p "$aar" classes.jar > "$d/bridge.jar"
    unzip -p "$aar" jni/armeabi-v7a/libgojni.so > "$d/libgojni.so"
    "$ANDROID_HOME/build-tools/36.1.0/d8" --min-api 23 --lib "$sdk" --output "$d" out/load/Load.class "$d/bridge.jar"
done
if [[ ${BUILD_ONLY:-0} == 1 ]]; then exit 0; fi
: "${ANDROID_SERIAL:?select a disposable emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 1
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || exit 1
adb push out/load/. /data/local/tmp/bud-load/
for i in 1 2 3; do
    for name in empty agent; do
        class=baseline.Baseline
        if [[ $name = agent ]]; then class=mobile.Mobile; fi
        d=/data/local/tmp/bud-load/$name
        adb shell "cd $d && dalvikvm -Djava.library.path=$d -cp classes.dex Load $class"
    done
done
