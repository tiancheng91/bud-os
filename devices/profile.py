"""Resolve a build-time device overlay. Only validated settings enter the APK."""
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
MANIFEST = ROOT.parent / "android/AndroidManifest.xml"
TARGETS = {"armeabi-v7a": "android/arm", "arm64-v8a": "android/arm64"}
ACTIONS = {"louder", "quieter", "talk", "toggle", "next", "previous", "ignore"}


def unique(pairs):
    obj = dict(pairs)
    if len(obj) != len(pairs):
        raise ValueError("配置有重复字段")
    return obj


def resolve(name, directory=ROOT):
    if not re.fullmatch(r"[a-z][a-z0-9_-]*", name):
        raise ValueError("设备名无效")
    def read(key):
        return json.loads((directory / (key + ".json")).read_text(encoding="utf-8"),
                          object_pairs_hook=unique)
    profile = read("generic")
    if name != "generic":
        for key, value in read(name).items():
            if key == "abis":
                profile[key] = value
            elif key in profile and isinstance(value, dict):
                profile[key].update(value)
            else:
                raise ValueError("无效分类 " + key)
    if set(profile) != {"abis", "display", "audio", "keys", "power"}:
        raise ValueError("设备字段不完整或多余")
    abis = profile["abis"]
    if not isinstance(abis,list) or not abis or len(set(abis)) != len(abis) or not set(abis) <= TARGETS.keys():
        raise ValueError("不支持的 ABI")
    for key, action in profile["keys"].items():
        if not re.fullmatch("[1-9][0-9]{0,3}", key) or key in ("3","4","26") or action not in ACTIONS:
            raise ValueError("无效的按键映射 " + key)
    rules = {
        "display": {"immersive": bool, "orientation": {"unspecified","portrait","landscape"}, "fit": {"contain","fill"}},
        "audio": {"source": {"mic","voice_recognition"}, "bufferMs": range(40,501),
                  "vadPercent": range(10,91), "responseThreshold": range(1,32768),
                  "volumeCap": range(0,101)},
        "power": {"screenMicOnly": bool, "idleMinutes": range(1,121),
                  "musicSaveSeconds": range(5,301), "storySaveSeconds": range(5,301)}
    }
    for group, fields in rules.items():
        if profile[group].keys() != fields.keys():
            raise ValueError(group + " 字段不完整或多余")
        for key, allowed in fields.items():
            v = profile[group][key]
            if allowed is bool:
                valid = type(v) is bool
            else:
                expected = int if isinstance(allowed, range) else str
                valid = type(v) is expected and v in allowed
            if not valid:
                raise ValueError(group + "." + key + " 超出允许范围")
    return dict(id=name, **profile)


def filename(profile):
    version = ElementTree.parse(MANIFEST).getroot().get(ANDROID+"versionName").split("-")[0]
    suffix = "" if profile["id"] == "generic" else "-" + profile["id"]
    return f"BudOS-{version}{suffix}-debug.apk"


if __name__ == "__main__":
    try:
        device = resolve(sys.argv[1])
        cmd = sys.argv[2]
        if cmd == "prepare":
            dest = Path(sys.argv[3])
            (dest/"assets").mkdir(exist_ok=True, parents=True)
            (dest/"assets/device.json").write_text(json.dumps(device,ensure_ascii=False),encoding="utf-8")
            ElementTree.register_namespace("android", ANDROID[1:-1])
            doc = ElementTree.parse(MANIFEST)
            doc.find("application/activity").set(ANDROID+"screenOrientation",device["display"]["orientation"])
            doc.write(dest/"AndroidManifest.xml",encoding="utf-8")
            print(" ".join(device["abis"]))
        elif cmd == "apk":
            print(filename(device))
        elif cmd == "target":
            print(",".join(TARGETS[abi] for abi in device["abis"]))
        else:
            raise ValueError("未知操作")
    except (OSError, ValueError, AttributeError, TypeError) as exc:
        sys.exit(f"设备配置错误: {exc}")
