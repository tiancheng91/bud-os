"""Stage only validated, currently referenced Opus clips. No network or conversion."""
import json
import sys
from pathlib import Path
from zipfile import ZipFile

from sync_course_tts import sha, verify, validate


def stage(dest):
    root = Path(__file__).resolve().parents[1] / 'courses'
    folder = root / 'voice'
    config = json.loads((folder/'config.json').read_bytes())
    catalog = json.loads((folder/'catalog.json').read_bytes())
    expected = {sha(t.encode()): t for t in catalog['lines']}
    size = sum(p.stat().st_size for p in (root/'starter').glob('*.tsv'))
    with ZipFile(folder/'starter.zip') as z:
        if sum(i.file_size for i in z.infolist()) > 6_000_000:
            raise ValueError('Course archive too large')
        manifest = json.loads(z.read('manifest.json'))
        validate(manifest,dict(config,format='ogg-opus',channels=1,bitrate=16000,vbr=True))
        clips = manifest['clips']
        if (not expected or clips.keys()!=expected.keys() or
                manifest['catalog_sha256']!=catalog['source'] or len(z.namelist())!=len(clips)+1):
            raise ValueError('Update courses/voice/starter.zip for the current catalog')
        dest.mkdir(parents=True, exist_ok=False)
        for key,text in expected.items():
            row=clips[key]
            if row['text']!=text or row['sources']!=catalog['lines'][text]:
                raise ValueError(key)
            data=z.read(row['file'])
            verify(data,row)
            size+=len(data)
            if size>5_000_000:
                raise ValueError('Bundled course budget exceeded')
            (dest/(key+'.opus')).write_bytes(data)
    print(len(clips),'offline clips, total course bytes',size)


if __name__=='__main__':
    stage(Path(sys.argv[1]))
