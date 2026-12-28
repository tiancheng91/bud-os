"""Build a portable snapshot using the actual Kotlin and Go text selection code."""
import argparse
import hashlib
import json
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / 'courses/voice/catalog.json'
KT = Path('android/src/net/appsvc/bud/learning')
SOURCES = [KT/'FamilyPlay.kt', KT/'CoursePack.kt', Path('scripts/CourseText.kt'),
           Path('agent/learning/cards.go'), Path('agent/learning/plan.go'),
           Path('agent/cmd/course-text/main.go'), Path('scripts/export_course_tts.py')]


def fingerprint():
    h = hashlib.sha256()
    for path in SOURCES + sorted(p.relative_to(ROOT) for p in (ROOT/'courses/starter').glob('*.tsv')):
        h.update(path.as_posix().encode()+b'\0'+(ROOT/path).read_text(encoding='utf8').encode()+b'\0')
    return h.hexdigest()


def collect(*outputs):
    lines = {}
    for block in outputs:
        for row in block.splitlines():
            tag, text = row.split('\t')
            if not text.strip() or len(text)>96:
                raise ValueError('Invalid lesson: '+tag)
            lines.setdefault(text,set()).add(tag)
    return {'source':fingerprint(), 'lines':{k:sorted(v) for k,v in sorted(lines.items())}}


def export(check=False, force=False):
    old = json.loads(DEST.read_bytes()) if DEST.exists() else {}
    if not force and not check and old.get('source') == fingerprint():
        return old
    with tempfile.TemporaryDirectory() as tmp:
        jar = str(Path(tmp)/'course.jar')
        subprocess.run(['kotlinc', *map(str,SOURCES[:3]), '-include-runtime','-d',jar],
                       cwd=ROOT,check=True)
        family = subprocess.check_output(['java','-Dfile.encoding=UTF-8','-jar',jar],cwd=ROOT)
    regular = subprocess.check_output(['go','run','-tags=sqlite_omit_load_extension','./cmd/course-text'],
                                      cwd=ROOT/'agent')
    data = collect(family.decode(),regular.decode())
    if check and old != data:
        raise SystemExit('课程台词快照过期。运行 python3 scripts/export_course_tts.py 并提交 catalog.json')
    if not check:
        tmp = DEST.with_suffix('.tmp')
        tmp.write_text(json.dumps(data,ensure_ascii=False,indent=1)+'\n',encoding='utf8')
        tmp.replace(DEST)
    return data


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check',action='store_true')
    print(len(export(parser.parse_args().check,force=True)['lines']), 'unique lines')
