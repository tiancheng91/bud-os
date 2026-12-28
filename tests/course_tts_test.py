import io
import math
import struct
import sys
import tempfile
import unittest
import wave
import zipfile
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
import sync_course_tts as tts


class Incremental(unittest.TestCase):
    def test_sync(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            dest=root/'voice'
            args=tts.argparse.Namespace(voice='warm',model='speech-2.8-turbo',speed=.9,
                out=root,dest=dest,rpm=30,run=True,pack=False,demo=False,
                check=False,strict=False,import_zip=None,retry_uncertain=False)
            raw=io.BytesIO()
            with wave.open(raw,'wb') as f:
                f.setparams((1,2,32000,0,'NONE','NONE'))
                f.writeframes(b''.join(struct.pack('<h',int(2000*math.sin(i*.03))) for i in range(8100)))
            result={'data':{'status':2,'audio':raw.getvalue().hex()}}
            cat={'source':'test','lines':{'苹果。':['A','B'],'apple':['C']}}
            with patch.object(tts,'secret',return_value='test'), patch.object(tts,'api',return_value=result) as api, patch.object(tts.time,'sleep'):
                tts.sync(args,cat)
                self.assertEqual(api.call_count,2)
                first=next(root.glob('*.zip'))
                args.dest=root/'import'
                args.out=root/'work'
                args.out.mkdir()
                args.run=False
                args.import_zip=first
                tts.sync(args,cat)
                args.import_zip=None
                args.run=True
                cat['lines']['apple']=['new source']
                tts.sync(args,cat)
                self.assertEqual(api.call_count,2)
                del cat['lines']['苹果。']
                cat['lines']['苹果！']=['A']
                tts.sync(args,cat)
                self.assertEqual(api.call_count,3)
                self.assertTrue((args.dest/'audio'/(tts.sha('苹果。'.encode())+'.opus')).exists())
                for path in args.out.glob('*.zip'):
                    with zipfile.ZipFile(path) as z:
                        self.assertEqual(len(z.namelist()),3)
                args.speed=1
                with self.assertRaises(ValueError):
                    tts.sync(args,cat)
                args.speed=.9
                args.check=True
                args.run=False
                (args.dest/'audio'/(tts.sha(b'apple')+'.opus')).write_bytes(b'broken')
                with self.assertRaises(ValueError):
                    tts.sync(args,cat)
                self.assertEqual(api.call_count,3)


if __name__=='__main__':
    unittest.main()
