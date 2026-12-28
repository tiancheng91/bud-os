#!/usr/bin/env bash
# A small SDK-only debug build. No Gradle daemon, AndroidX or network resolution.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
sdk=${ANDROID_HOME:?set ANDROID_HOME}
b="$sdk/build-tools/36.1.0"
platform="$sdk/platforms/android-35/android.jar"
kotlin=${KOTLIN_HOME:-$(cd "$(dirname "$(command -v kotlinc)")/.." && pwd)}
stdlib="$kotlin/lib/kotlin-stdlib.jar"
test -s "$stdlib"
device=${DEVICE:-generic}
dest="$root/out/$(python3 devices/profile.py "$device" apk)"
o=$root/out/apk
rm -rf "$o"
mkdir -p "$o"/{gen,classes,assets}
abis=$(python3 devices/profile.py "$device" prepare "$o")
src=android/src
if [[ "$device" == d10 ]]; then
    mkdir -p "$o/android"
    cp -R android/src android/AndroidManifest.xml "$o/android/"
    cp devices/d10-update/QuietOrb.kt "$o/android/src/net/appsvc/bud/ui/child/"
    if [[ "${D10_TOUCH_DIAG:-1}" == 1 ]]; then
        git apply --directory=out/apk devices/d10-touch.patch
        mkdir -p "$o/lib/armeabi-v7a"
        bash devices/d10-kws/build.sh "$o/lib/armeabi-v7a/libbudwake.so"
    fi
    git apply --directory=out/apk devices/d10-update/entry.patch
    git apply --directory=out/apk devices/d10-update/parent.patch
    git apply --directory=out/apk devices/d10-update/transcript.patch
    git apply --directory=out/apk devices/d10-update/unlock.patch
    git apply --directory=out/apk devices/d10-update/navigation.patch
    cp devices/d10-update/D10Screens.kt "$o/android/src/net/appsvc/bud/"
    kotlinc devices/d10-update/D10Screens.kt tests/D10ScreensTest.kt -include-runtime -d "$o/test-screens.jar"
    java -jar "$o/test-screens.jar"
    cp devices/d10-update/orb.png "$o/assets/"
    src="$o/android/src"
    cp devices/d10-update/D10Update.kt "$src/net/appsvc/bud/ui/parent/"
    python3 devices/d10-update/manifest.py "$o"
fi
mkdir -p "$o/assets/courses"
cp courses/starter/*.tsv "$o/assets/courses/"
python3 scripts/bundle_voice.py "$o/assets/course_voice"
cp -R android/assets/kws "$o/assets/"
cp android/models/yaya-e45.bin "$o/assets/kws/"
cp config/deepseek.yaml "$o/assets/"
for name in agent sherpa; do
    unzip -p android/libs/$name.aar classes.jar > "$o/$name.jar"
done
for arch in $abis; do
    abi=jni/$arch
    mkdir -p "$o/lib/$arch"
    unzip -jq android/libs/agent.aar "$abi/libgojni.so" -d "$o/lib/$arch"
    unzip -jq android/libs/sherpa.aar "$abi/libonnxruntime.so" "$abi/libsherpa-onnx-jni.so" -d "$o/lib/$arch"
done
"$b/aapt2" compile --dir android/res -o "$o/res.zip"
"$b/aapt2" link -0 opus --manifest "$o/AndroidManifest.xml" -I "$platform" -A "$o/assets" --java "$o/gen" -o "$o/raw.apk" "$o/res.zip"
javac -Xlint:-options --release 8 -d "$o/classes" "$o/gen/net/appsvc/bud/R.java" android/java/net/appsvc/bud/voice/YaYaDetector.java
jar cf "$o/r.jar" -C "$o/classes" .
python3 - "$o/StoryClips.kt" <<'PYGEN'
from pathlib import Path
import json,sys,re
questions=json.loads(Path('agent/tagging/questions.json').read_text())
with open(sys.argv[1],'w') as f:
    print("package net.appsvc.bud.playback\n\nimport net.appsvc.bud.R\n\ninternal val storyClips = linkedMapOf(",file=f)
    for q in questions:
        clip=q['clip']
        assert re.fullmatch("[a-z]+",clip) and Path("android/res/raw/story_"+clip+".wav").is_file()
        assert '$' not in q['text']
        print(json.dumps(q['text'],ensure_ascii=False)+" to R.raw.story_"+clip+",",file=f)
    print(")",file=f)
PYGEN
kotlinc "$src" "$o/StoryClips.kt" -jvm-target 1.8 -cp "$platform:$o/r.jar:$o/agent.jar:$o/sherpa.jar" -d "$o/bud.jar"
cd "$o"
"$b/d8" --min-api 23 --lib "$platform" --output . bud.jar r.jar agent.jar sherpa.jar "$stdlib"
zip -q -r raw.apk classes*.dex lib
"$b/zipalign" -f 4 raw.apk aligned.apk
key=$root/out/debug.jks
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey -dname "CN=Android Debug" -keyalg RSA -keysize 2048 -validity 10000
fi
echo "BudOS device=$device output=$dest"
"$b/apksigner" sign --ks "$key" --ks-pass pass:android --out "$dest" aligned.apk
"$b/apksigner" verify --verbose "$dest"
"$b/aapt" dump badging "$dest" | grep -E "^(package|sdkVersion|targetSdkVersion|native-code|launchable-activity)"
"$b/aapt" dump permissions "$dest" | grep android.permission.INTERNET
