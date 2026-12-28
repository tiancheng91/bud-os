#!/bin/bash
set -eu
src=$(cd "$(dirname "$0")" && pwd)
dest=$1
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
python3 - "$src" <<'PY'
import sys,zipfile,hashlib,pathlib
src=pathlib.Path(sys.argv[1])
assert hashlib.sha256((src/'base.pt').read_bytes()).hexdigest()=='d02b09c34f4a8bbb06f0dd1bf5eb58db3395eb7f1fd15c3625fe09d3a2492233'
with zipfile.ZipFile(src/'base.pt') as z:
 with open('cn.bin','wb') as f:
  for i in range(30):f.write(z.read('archive/data/'+str(i)))
PY
cat >weights.S <<'EOF'
.section .rodata
.balign 16
.global cweights
.hidden cweights
cweights:
.incbin "cn.bin"
.section .note.GNU-stack,"",%progbits
EOF
if [[ ${HOST_TEST:-0} == 1 ]];then
 cxx=g++
 opts=(-DHOST_TEST)
else
 cxx="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/armv7a-linux-androideabi23-clang++"
 opts=(-fPIC -shared -static-libstdc++ -mfpu=neon -Wl,-z,max-page-size=16384 -Wl,--no-undefined)
fi
"$cxx" -O3 -std=c++17 -ffp-contract=off -fvisibility=hidden "${opts[@]}" "$src"/wake.cpp weights.S -o "$dest"
