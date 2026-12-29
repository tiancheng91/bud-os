#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
bash android/models/build.sh out/kws-test-119 host
python3 - <<'PY'
import array, pathlib, re, struct, subprocess
pcm = array.array('h', pathlib.Path("tests/wake.pcm").read_bytes())
pcm.byteswap()
audio = bytes(32000) + pcm.tobytes() + bytes(32000 + (-len(pcm) % 320)*2)
frames = len(audio)//640
header = struct.pack(">I", frames)
raw = subprocess.check_output(["out/kws-test-119"], input=header+audio+header+bytes(len(audio)))
scores = struct.unpack(f"<{frames*2}f", raw)
src = pathlib.Path("android/src/net/appsvc/bud/voice/NativeWake.kt").read_text()
threshold = float(re.search(r">= ([\d.]+)f", src)[1])
assert max(scores[:frames]) >= threshold > max(scores[frames:])
print("PASS 119 wake and silence", threshold)
PY
