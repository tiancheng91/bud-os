#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
work=$PWD/out/kws-test
mkdir -p "$work"
cp tests/wake.pcm "$work/"
cp -R android/assets/kws "$work/"
unzip -joq android/libs/sherpa.aar 'jni/armeabi-v7a/libonnxruntime.so' 'jni/armeabi-v7a/libsherpa-onnx-jni.so' classes.jar -d "$work"
kotlinc -cp "$work/classes.jar:$ANDROID_HOME/platforms/android-35/android.jar" tests/Kws.kt -d "$work/test.jar"
kotlin=$(cd "$(dirname "$(command -v kotlinc)")/.." && pwd)
"$ANDROID_HOME/build-tools/36.1.0/d8" --min-api 23 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$work" "$work/test.jar" "$work/classes.jar" "$kotlin/lib/kotlin-stdlib.jar"
: "${ANDROID_SERIAL:?select a disposable emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 1
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || exit 1
adb push "$work" /data/local/tmp/bud-kws
adb shell 'cd /data/local/tmp/bud-kws && dalvikvm -Djava.library.path=/data/local/tmp/bud-kws -cp classes.dex KwsKt'
