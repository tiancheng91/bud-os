#!/usr/bin/env bash
# The target must be a fresh, disposable AVD. This installs a test-only instrument.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$PWD/out/player-test
mkdir -p "$work"
sdk="$ANDROID_HOME/platforms/android-35/android.jar"
kotlin=$(cd "$(dirname "$(command -v kotlinc)")/.." && pwd)
b="$ANDROID_HOME/build-tools/36.1.0"
kotlinc -Xfriend-paths=out/apk/bud.jar -jvm-target 1.8 -cp "$sdk:out/apk/bud.jar:out/apk/agent.jar" tests/device/PlayerTest.kt -d "$work/test.jar"
"$b/d8" --min-api 23 --lib "$sdk" --classpath out/apk/bud.jar --classpath out/apk/agent.jar --classpath "$kotlin/lib/kotlin-stdlib.jar" --output "$work" "$work/test.jar"
"$b/aapt2" link --manifest tests/device/AndroidManifest.xml -I "$sdk" -o "$work/base.apk"
zip -jq "$work/base.apk" "$work/classes.dex"
"$b/apksigner" sign --ks out/debug.jks --ks-pass pass:android --out "$work/test.apk" "$work/base.apk"
if [[ ${BUILD_ONLY:-0} == 1 ]]; then exit 0; fi
: "${ANDROID_SERIAL:?select a disposable emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 1
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || exit 1
adb install -r "out/$(python3 devices/profile.py "${DEVICE:-generic}" apk)"
adb install -r "$work/test.apk"
adb shell am instrument -w -e device "${DEVICE:-generic}" -e quick "${QUICK:-false}" net.appsvc.bud.test/.PlayerTest | tee out/player-test.log
grep -q 'result=PASS' out/player-test.log
