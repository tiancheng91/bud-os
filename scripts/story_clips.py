"""Optional offline regeneration. Pass the extracted vits-icefall-zh-aishell3 folder."""
import sys
import wave
from pathlib import Path
import numpy as np
import sherpa_onnx as so

model = Path(sys.argv[1])
out = Path(__file__).resolve().parents[1] / "android/res/raw"
out.mkdir(exist_ok=True)
config = so.OfflineTtsConfig()
config.model.vits.model = str(model / "model.onnx")
config.model.vits.lexicon = str(model / "lexicon.txt")
config.model.vits.tokens = str(model / "tokens.txt")
config.model.vits.noise_scale_w = .35
config.model.vits.noise_scale = .45
engine = so.OfflineTts(config)
# Generate once on the build host. Only the short mono PCM ships to the device.
if "--wake-only" in sys.argv:
    a = engine.generate("我在。", sid=0, speed=1.05)
    samples = np.asarray(a.samples)
    assert np.isfinite(samples).all() and abs(samples).max() > .01
    active = np.flatnonzero(abs(samples) > .015 * abs(samples).max())
    pad = a.sample_rate // 25
    samples = samples[max(0,active[0]-pad):active[-1]+pad]
    x = np.arange(len(samples))
    values = np.interp(np.arange(0,len(samples),a.sample_rate/24000),x,samples)
    assert 6000 < len(values) < 48000
    (values * (19000 / abs(values).max())).astype("<i2").tofile(out / "wake_here.pcm")
    print("wake_here",len(values)/24000)
    sys.exit(0)

import json
questions=json.loads((out.parents[2] / "agent/tagging/questions.json").read_text())
clips={q["clip"]: q["text"] for q in questions}
clips["reply"]="谢谢你，和我一起玩。"
for name, text in clips.items():
    audio = engine.generate(text, sid=0, speed=.91)
    data = np.asarray(audio.samples)
    assert len(data)>audio.sample_rate and np.isfinite(data).all() and abs(data).max() > .01
    pcm = (data * (22500 / abs(data).max())).astype("<i2")
    print(name, audio.sample_rate, len(data)/audio.sample_rate)
    with wave.open(str(out / ("story_"+name+".wav")), "wb") as f:
        f.setparams((1, 2, audio.sample_rate, 0, "NONE", "NONE"))
        f.writeframes(pcm.tobytes())
