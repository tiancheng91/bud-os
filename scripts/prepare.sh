#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p android/libs android/assets/kws out
get() {
    if ! test -f "$2"; then curl --fail --location --retry 3 "$1" -o "$2.part"; mv "$2.part" "$2"; fi
    echo "$3  $2" | shasum -a 256 -c -
}
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
model=sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20
get "$base/v1.12.23/sherpa-onnx-1.12.23.aar" android/libs/sherpa.aar 67aa920e08c6fb6d784009ae8c58f8a151c59041bdf77fd90bbbe56eb9522975
get "$base/kws-models/$model.tar.bz2" out/kws.tar.bz2 68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6
tar xjf out/kws.tar.bz2 -C out
m=out/$model
if [[ ${REGEN:-0} == 1 ]]; then
    sherpa-onnx-cli text2token --tokens "$m/tokens.txt" --tokens-type phone+ppinyin --lexicon "$m/en.phone" config/wake.raw out/keywords.txt
    # The first reading is generated. The rest cover tone sandhi and a neutral final syllable.
    head -n 1 config/keywords.txt | cmp - out/keywords.txt
fi
python3 - "$m/tokens.txt" <<'PY'
import sys
vocab={row.split()[0] for row in open(sys.argv[1]) if row.split()}
lines=open("config/keywords.txt").read().splitlines()
assert lines and len(lines)==len(set(lines))
for line in lines:
    words=line.split()
    assert len(words)==9 and words[-1]=="@你好芽芽" and all(w in vocab for w in words[:-1])
PY
cp "$m"/{tokens.txt,encoder*chunk-8*.int8.onnx,decoder*chunk-8*.onnx,joiner*chunk-8*.int8.onnx} config/keywords.txt android/assets/kws/
get "$base/asr-models/ten-vad.onnx" android/assets/kws/ten-vad.onnx 718cb7eef47e3cf5ddbe7e967a7503f46b8b469c0706872f494dfa921b486206
