"""Verify the selected overlay, ABI closure and APK asset allowlist in CI."""
import hashlib
import json
import struct
import sys
from pathlib import Path
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "devices"))
from profile import filename, resolve


def check_elf(data, abi):
    """Read the little-endian ELF header and AArch64 PT_LOAD entries."""
    elf_class, machine = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40)}[abi]
    assert data[:6] == b"\x7fELF" + bytes([elf_class, 1])
    assert struct.unpack_from("<H", data, 18)[0] == machine
    if abi != "arm64-v8a":
        return
    offset, = struct.unpack_from("<Q", data, 32)
    size, count = struct.unpack_from("<HH", data, 54)
    loads = 0
    for i in range(count):
        kind, _, file_offset, address, _, _, _, align = struct.unpack_from(
            "<II6Q", data, offset + i * size)
        if kind == 1:  # PT_LOAD
            assert align >= 16384 and (address - file_offset) % 16384 == 0
            loads += 1
    assert loads > 0


device = resolve(sys.argv[1])
version = filename(device).split("-")[1]
entries = [line.split(" - ")[0] for line in Path("CHANGELOG.md").read_text().splitlines() if line.startswith("## ")]
assert entries and entries[0] == "## " + version and len(set(entries)) == len(entries), "update CHANGELOG.md"
with ZipFile(Path('out') / filename(device)) as apk:
    assert apk.testzip() is None
    assert json.loads(apk.read("assets/device.json")) == device
    assert not any(name.endswith((".yaml", ".yml")) for name in apk.namelist())
    for name in apk.namelist():
        if name.endswith(("libgojni.so","classes.dex")):
            data = apk.read(name)
            for removed in (b"api.minimax.cn", b"minimax-t2a", b"deepseek-minimax.yaml", "MiniMax 朗读".encode(), "MiniMax 密钥".encode()):
                assert removed not in data, (name, removed)
    profile = apk.read("assets/deepseek.json")
    assert profile == Path("out/deepseek.json").read_bytes()
    assert all(json.loads(profile)[service]["Provider"] == "deepseek" for service in ("Chat", "ASR", "TTS"))
    assert b"deepseek.json" in apk.read("classes.dex")
    files = set(apk.namelist())
    courses = {p for p in files if p.startswith("assets/courses/") and not p.endswith("/")}
    assert courses == {"assets/courses/"+p.name for p in Path("courses/starter").glob("*.tsv")}
    assert len(courses) == 10 and sum(apk.getinfo(p).file_size for p in courses) <= 5_000_000
    print("starter course bytes",sum(apk.getinfo(p).file_size for p in courses))
    for path in courses:
        assert apk.read(path)==(Path("courses/starter") / Path(path).name).read_bytes()
    assert "res/raw/wake_here.pcm" not in files
    for part in ("body", "head", "sprout"):
        assert any(f.endswith(f"/bud_{part}.png") for f in files)
    assert "文字点歌".encode() not in apk.read("classes.dex")
    # Old launchers load the complete bitmap. API 26+ uses the adaptive pair.
    for folder, name in (("mipmap-xxxhdpi", "bud.png"),
                         ("mipmap-anydpi-v26", "bud.xml"),
                         ("drawable-nodpi", "bud_face.png")):
        assert any(path.startswith(f"res/{folder}/") or path.startswith(f"res/{folder}-v")
                   for path in files if path.endswith(f"/{name}")), name
    libs = {"libgojni.so", "libten_vad.so"}
    libs.add("libbudwake.so")
    assert {f for f in files if f.endswith(".so")} == {
        f"lib/{abi}/{lib}" for abi in device["abis"] for lib in libs}
    for abi in device["abis"]:
        for lib in libs:
            path = f"lib/{abi}/{lib}"
            try:
                check_elf(apk.read(path), abi)
            except AssertionError as error:
                raise AssertionError(f"{path}: wrong ABI or invalid segment alignment") from error
    with ZipFile("courses/voice/starter.zip") as source:
        clips = json.loads(source.read("manifest.json"))["clips"]
        lines = apk.read("assets/voice.idx").decode("ascii").splitlines()
        digest, size, count = lines[0].split()
        bank = Path("out/voice",digest+".pack").read_bytes()
        assert hashlib.sha256(bank).hexdigest() == digest and len(bank) == int(size)
        assert len(lines)-1 == len(clips) == int(count)
        offset = 0
        for key, line in zip(sorted(clips), lines[1:]):
            data = source.read(clips[key]["file"])
            assert line == f"{key} {offset} {len(data)}"
            assert bank[offset:offset+len(data)] == data
            offset += len(data)
        assert offset == len(bank)
        voice = {"assets/voice.idx"}
        print("Verified external course voices", len(clips))
    weights = Path("android/models/yaya119.bin").read_bytes()
    for abi in device["abis"]:
        native = apk.read(f"lib/{abi}/libbudwake.so")
        assert native.count(weights) == 1
        assert b"libten_vad.so" in native
        go = apk.read(f"lib/{abi}/libgojni.so")
        for pkg in (b"charmbracelet/openai-go", b"github.com/goccy/go-yaml", b"gopkg.in/yaml", b"encoding/xml.Unmarshal"):
            assert pkg not in go, (abi, pkg)
        assert b"sqlite3_open_v2" in go and b"crypto/tls" in go
        for method in ("create", "score", "release"):
            assert ("Java_net_appsvc_bud_voice_NativeWake_" + method).encode() in native
            assert ("Java_net_appsvc_bud_voice_NativeVad_" + method).encode() in native
    assert "芽芽 119".encode() in apk.read("classes.dex")
    orb = apk.read("assets/orb.png")
    assert orb == Path("android/assets/orb.png").read_bytes()
    assert struct.unpack(">II", orb[16:24]) == (192, 192) and len(orb) <= 32768
    for text in ("A 微光球", "B 芽芽声点", "quietOrb"):
        assert text.encode() in apk.read("classes.dex")
    assert apk.read("assets/LICENSE-BudOS") == Path("LICENSE").read_bytes()
    assert {f for f in files if f.startswith("assets/")} == {
        *courses, *voice, "assets/orb.png", "assets/LICENSE-BudOS",
        "assets/device.json", "assets/deepseek.json", "assets/LICENSE-TEN",
        "assets/LICENSE-FunASR", "assets/LICENSE-Model"}
    assert not any(f.endswith((".jks", ".keystore", ".pem", ".key")) for f in files)
    if device["id"]=="d10":
        test = __import__("os").environ.get("D10_TOUCH_DIAG","1")=="1"
        name = "test" if test else "release"
        info = json.loads(Path("devices/d10-update", name+".json").read_text())
        axml=apk.read("AndroidManifest.xml")
        for token in (info["versionName"], "android.permission.REQUEST_INSTALL_PACKAGES", "net.appsvc.bud.updates"):
            assert token.encode("utf-16le") in axml or token.encode() in axml
        dex = apk.read("classes.dex")
        assert b"cdn.appsvc.net/apk/" in dex and b"cdn.appsvc.net/voice/" in dex
        assert ("本地故事".encode() not in dex and "D10 系统工具".encode() not in dex)
        assert (b".BootReport" in axml or ".BootReport".encode("utf-16le") in axml) == test
    else:
        info = json.loads(Path("devices/d10-update/release.json").read_text())
        axml = apk.read("AndroidManifest.xml")
        for token in (info["versionName"], "android.permission.REQUEST_INSTALL_PACKAGES", "net.appsvc.bud.updates"):
            assert token.encode("utf-16le") in axml or token.encode() in axml
    dex = apk.read("classes.dex")
    for token in ("cdn.appsvc.net/apk/bud-os/", "r_d10.apk", "d_d10.apk", "release.json", "关于芽芽", "https://github.com/tiancheng91/bud-os", "问题反馈", "开源许可", "版本更新", "安装包不适用于当前设备", "检查更新"):
        assert token.encode() in dex, token
print("PASS APK", device["id"], device["abis"], "single DeepSeek profile")
