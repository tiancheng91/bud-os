#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
work=$PWD/out/vad-test
mkdir -p "$work"
cp android/assets/kws/ten-vad.onnx "$work/"
cp android/res/raw/story_hands.wav "$work/speech.wav"
if [[ ! -f "$work/silero_vad.onnx" ]]; then
    curl -fLsS --retry 3 https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx -o "$work/silero.part"
    mv "$work/silero.part" "$work/silero_vad.onnx"
fi
echo "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6  $work/silero_vad.onnx" | shasum -a 256 -c -
unzip -jq android/libs/sherpa.aar 'jni/armeabi-v7a/libonnxruntime.so' 'jni/armeabi-v7a/libsherpa-onnx-jni.so' classes.jar -d "$work"
kotlinc -cp "$work/classes.jar:$ANDROID_HOME/platforms/android-35/android.jar" tests/Compare.kt -d "$work/test.jar"
kotlin=$(cd "$(dirname "$(command -v kotlinc)")/.." && pwd)
"$ANDROID_HOME/build-tools/36.1.0/d8" --min-api 23 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$work" "$work/test.jar" "$work/classes.jar" "$kotlin/lib/kotlin-stdlib.jar"
: "${ANDROID_SERIAL:?select a disposable emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 1
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || exit 1
adb push "$work/." /data/local/tmp/bud-vad/
for name in ten silero; do
    adb shell "cd /data/local/tmp/bud-vad && dalvikvm -Djava.library.path=/data/local/tmp/bud-vad -cp classes.dex CompareKt $name" | tee "$work/$name.log"
    for result in 'silent segments=0' 'click segments=0' 'speech segments=1'; do
        grep -q "^$name $result " "$work/$name.log"
    done
done
