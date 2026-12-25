#!/usr/bin/env bash
# Linux JDK smoke test. The Android build never uses these host-only adaptations.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd agent
gobind -lang=go,java -outdir="$work" ./mobile
dir=$work/src/gobind
mkdir -p "$dir/android"
cat >"$dir/android/log.h" <<'HDR'
#include <stdio.h>
#define __android_log_print(level,tag,...) fprintf(stderr,__VA_ARGS__)
HDR
for file in "$dir"/*_android.{c,go}; do mv "$file" "${file/_android./_host.}"; done
sed -i '/#cgo LDFLAGS: -llog/d' "$dir/seq_host.go"
sed -i 's/AttachCurrentThread(jvm, \&env/AttachCurrentThread(jvm, (void **)\&env/' "$dir/seq_host.c"
cp go.mod go.sum "$dir/"
cd "$dir"
go mod edit -module smoke -require bud@v0.0.0 -replace "bud=$root/agent"
CGO_CFLAGS="-D__GOBIND_ANDROID__ -I$JAVA_HOME/include -I$JAVA_HOME/include/linux" go build -tags=sqlite_omit_load_extension -buildmode=c-shared -o "$work/libgojni.so" .
cd "$root"
unzip -p android/libs/agent.aar classes.jar > "$work/bridge.jar"
kotlinc -cp "$work/bridge.jar" tests/Smoke.kt -include-runtime -d "$work/run.jar"
java -Djava.library.path="$work" -cp "$work/run.jar:$work/bridge.jar" SmokeKt
