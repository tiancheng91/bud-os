"""Verify the selected overlay, ABI closure and APK asset allowlist in CI."""
import json
import sys
from pathlib import Path
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "devices"))
from profile import filename, resolve

device = resolve(sys.argv[1])
with ZipFile(Path('out') / filename(device)) as apk:
    assert apk.testzip() is None
    assert json.loads(apk.read("assets/device.json")) == device
    assert apk.read("assets/mock.yaml") == Path("config/mock.yaml").read_bytes()
    files = set(apk.namelist())
    libs = {"libgojni.so", "libonnxruntime.so", "libsherpa-onnx-jni.so"}
    assert {f for f in files if f.endswith(".so")} == {
        f"lib/{abi}/{lib}" for abi in device["abis"] for lib in libs}
    assert {f for f in files if f.startswith("assets/")} == {
        "assets/device.json", "assets/mock.yaml", "assets/kws/tokens.txt",
        "assets/kws/keywords.txt", "assets/kws/ten-vad.onnx",
        *{f"assets/kws/{part}-epoch-13-avg-2-chunk-8-left-64{suffix}.onnx"
          for part,suffix in (("encoder",".int8"),("decoder",""),("joiner",".int8"))}}
    assert not any(f.endswith((".jks", ".keystore", ".pem", ".key")) for f in files)
print("PASS APK", device["id"], device["abis"], "Mock only")
