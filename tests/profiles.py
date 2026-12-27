import sys
from pathlib import Path
from tempfile import TemporaryDirectory
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"devices"))
from profile import resolve, filename, ROOT

base, small = resolve("generic"), resolve("d10")
assert base["keys"]["24"] == small["keys"]["24"] == "louder"
assert small["keys"]["79"] == "talk" and "79" not in base["keys"]
assert small["keys"]["82"] == "talk" and "82" not in base["keys"]
assert small["abis"] == ["armeabi-v7a"] and "arm64-v8a" in base["abis"]
assert base["display"]["fit"]=="contain" and small["display"]["fit"]=="fill"
assert small["audio"]["bufferMs"]==200 and small["power"]["idleMinutes"]==15
assert not base["display"]["immersive"] and small["display"]["immersive"]
assert filename(base) != filename(small)
with TemporaryDirectory() as tmp:
    folder=Path(tmp)
    (folder/'generic.json').write_bytes((ROOT/'generic.json').read_bytes())
    for bad in ['{"power":{"idleMinutes":0}}','{"keys":{"26":"talk"}}',
                '{"audio":{"endpoint":"evil"}}','{"abis":[]}', '{"keys":{},"keys":{}}']:
        (folder/'test.json').write_text(bad)
        try:
            resolve("test", folder)
        except ValueError:
            continue
        raise AssertionError(bad)
print("PASS profiles, overlay, privacy boundary and invalid settings")
