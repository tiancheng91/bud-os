"""Compare locally supplied BudOS 0.11 and newer packages of the same flavor."""
import sys
from pathlib import Path
from zipfile import ZipFile

if len(sys.argv) != 3:
    raise SystemExit("usage: python3 tests/compare_011.py old.apk new.apk")

prompt = (Path(__file__).resolve().parents[1] / "agent/providers/bud.txt").read_bytes().strip()
# 0.12.2 deliberately changes chat style, keeping the persona and privacy rules.
identity = prompt.split("根据这次".encode())[0]
privacy = prompt[prompt.index("不知道就说不知道".encode()):prompt.index("\n对播放指令".encode())]
with ZipFile(sys.argv[1]) as old, ZipFile(sys.argv[2]) as new:
    agents = {p for p in old.namelist() if p.endswith("/libgojni.so")}
    assert agents and agents == {p for p in new.namelist() if p.endswith("/libgojni.so")}
    for prefix in ("assets/", "res/", "lib/"):
        paths = {p for p in old.namelist() if p.startswith(prefix)} - agents
        if "assets/deepseek-minimax.yaml" not in new.namelist():
            paths.discard("assets/deepseek-minimax.yaml")
        assert paths, prefix
        for path in sorted(paths):
            assert new.read(path) == old.read(path), path
        print("PASS", prefix, len(paths), "unchanged")
    for agent in sorted(agents):
        assert identity in old.read(agent) and privacy in old.read(agent), agent
        assert prompt in new.read(agent), agent
        print("PASS 0.11 persona with revised length guidance + short instruction policy", agent)
