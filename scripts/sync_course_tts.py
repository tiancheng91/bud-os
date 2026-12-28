#!/usr/bin/env python3
"""BudOS 静态课程增量配音，默认 Turbo。Python 3.10+，无需 pip。需要 FFmpeg（含 libopus）。
  python3 sync_course_tts.py                       # 离线列计划
  python3 sync_course_tts.py --list-voices         # 查询账户系统音色
  python3 sync_course_tts.py --demo                # 3 个音色各 4 句，收费
  python3 sync_course_tts.py --run --voice warm    # 生成全部，收费，支持续跑
  python3 sync_course_tts.py --pack --voice warm   # 仅校验并重新打包
音色别名 warm 温暖少女、soft 柔和少女、senior 温柔学姐，或直接传完整 voice_id。
API Key 从 MINIMAX_API_KEY 或终端隐藏输入。仅在联网时需要。
运行目录请保持不变。试听目录提供 Opus 和便于播放的 WAV 副本。只需回传最终 zip。
每条保存 WAV 以便重新编码，确认成品前别删缓存。更换模型、音色和速度会产生独立缓存。
请求结果不明时暂停，先核对平台用量，再加 --retry-uncertain 允许重试（可能重复计费）。
https://platform.minimax.cn/docs/api-reference/speech-t2a-http
"""
import argparse, csv, getpass, hashlib, http.client, json, os, re, shutil, subprocess
import sys, time, zipfile
from pathlib import Path

SNAPSHOT = None
VOICES = {k:'Chinese (Mandarin)_'+v for k,v in
          [('warm','Warm_Girl'), ('soft','Soft_Girl'), ('senior','Gentle_Senior')]}
DEMO = ['宝宝发出声音时，轻轻学一声。停下来，看看宝宝怎么接。',
        '小鸭在唱歌。嘎嘎，嘎嘎。','apple。苹果。apple。','three blocks']

def sha(data):
    return hashlib.sha256(data).hexdigest()

def dump(obj):
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, indent=2).encode()

def save(path, data):
    path.parent.mkdir(exist_ok=True, parents=True)
    tmp = path.with_suffix(path.suffix+'.tmp')
    tmp.write_bytes(data)
    tmp.replace(path)

def secret():
    key = os.getenv('MINIMAX_API_KEY','').strip()
    if not key and sys.stdin.isatty():
        key = getpass.getpass('MiniMax API Key（隐藏输入）: ').strip()
    if not key:
        raise ValueError('请设置 MINIMAX_API_KEY 或在终端输入')
    return key

class RateLimited(RuntimeError):
    def __init__(self, retry_after=None):
        super().__init__('MiniMax 请求限流')
        try:
            self.delay=max(0,int(retry_after))
        except (ValueError,TypeError):
            self.delay=0


def api(route, req, key):
    conn = http.client.HTTPSConnection('api.minimax.cn', timeout=100)
    try:
        conn.request('POST','/v1/'+route,dump(req),
                     {'Content-Type':'application/json','Authorization':'Bearer '+key})
        resp = conn.getresponse()
        raw = resp.read()
    finally:
        conn.close()
    if resp.status == 429:
        raise RateLimited(resp.getheader('Retry-After'))
    if resp.status != 200:
        raise RuntimeError('MiniMax HTTP '+str(resp.status))
    obj = json.loads(raw)
    base = obj.get('base_resp') or {}
    if str(base.get('status_code')) == '1002':
        raise RateLimited(resp.getheader('Retry-After'))
    if base.get('status_code') != 0:
        raise RuntimeError(('MiniMax '+str(base.get('status_code'))+' '+str(base.get('status_msg')))[:250].replace(key,'***'))
    return obj

def list_voices():
    key = secret()
    req = {'voice_type':'system','page_size':500}
    seen = set()
    while True:
        obj = api('get_voice',req,key)
        for v in obj.get('system_voice') or []:
            print(v['voice_id'], v.get('voice_name',''), v.get('description',''))
        if not obj.get('has_more'):
            return
        cur = obj.get('next_cursor')
        if not cur or cur in seen:
            raise ValueError('无效翻页游标')
        seen.add(cur)
        req['cursor'] = cur

def request(a,voice,text):
    return dict(model=a.model, text=text, stream=False, output_format='hex',
                language_boost='English' if text.isascii() else 'auto',
                voice_setting=dict(voice_id=voice,speed=a.speed,vol=1.0,pitch=0),
                audio_setting=dict(format='wav',sample_rate=32000,channel=1))

def ff(*args):
    r = subprocess.run(['ffmpeg','-nostdin','-v','error','-xerror',*map(str,args)],
                       stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    if r.returncode:
        raise RuntimeError(r.stderr.decode(errors='replace')[:400])
    return r.stdout

def encode(wav,opus):
    temp = opus.with_suffix('.part.opus')
    ff('-y','-i',wav,'-map_metadata','-1','-vn','-ac',1,'-ar',24000,
       '-c:a','libopus','-application','voip','-b:a','16k','-vbr','on','-f','ogg',temp)
    b = temp.read_bytes()
    if not b.startswith(b'OggS') or b'OpusHead' not in b[:96]:
        raise ValueError('Opus 封装错误')
    pcm = ff('-i',temp,'-ac',1,'-ar',16000,'-f','s16le','pipe:1')
    samples = memoryview(pcm).cast('h')
    if len(pcm)<3200 or max(map(abs,samples),default=0)<64:
        raise ValueError(f'音频过短或近乎无声，请检查 {wav}')
    temp.replace(opus)
    return dict(sha256=sha(b), size=len(b), duration_ms=round(len(pcm)/32))

def clip(a,voice,text):
    req = request(a,voice,text)
    base = a.out/'cache'/sha(dump(req))
    wav,opus,meta,pending = [base.with_suffix('.'+k) for k in ('wav','opus','json','pending')]
    if meta.exists():
        record = json.loads(meta.read_bytes())
        if opus.exists() and sha(opus.read_bytes())==record['sha256']:
            return opus,wav,record
        if not wav.exists():
            raise ValueError(f'缓存损坏且 WAV 缺失，已停止以免重复计费 {base}')
    if not wav.exists():
        if a.pack:
            raise ValueError(f'尚未合成 {text}')
        if pending.exists() and not a.retry_uncertain and not (
                text == getattr(a,'resume_text',None) and pending.read_bytes()==dump(req)):
            raise ValueError(f'上次请求结果不明 {text}，核对用量后可加 --retry-uncertain 继续')
        if not a.key:
            a.key = secret()
        backoff=65
        while True:
            time.sleep(max(0,a.next_time-time.monotonic()))
            save(pending,dump(req))
            a.next_time = time.monotonic()+60/a.rpm
            try:
                result = api('t2a_v2',req,a.key)
                break
            except RateLimited as exc:
                # Explicit rejection: no unresolved synthesis to reconcile on restart.
                pending.unlink(missing_ok=True)
                a.rpm=max(1,a.rpm*3//4)
                delay=max(backoff,exc.delay)
                print(f'限流，{delay} 秒后自动重试本条，降至 {a.rpm} RPM。',flush=True)
                time.sleep(delay)
                backoff=min(300,backoff*2)
        data = result.get('data') or {}
        if data.get('status',2)!=2 or not data.get('audio'):
            raise ValueError('未得到完整音频')
        raw = bytes.fromhex(data['audio'])
        if raw[:4]!=b'RIFF' or raw[8:12]!=b'WAVE':
            raise ValueError('API 返回了非 WAV 数据')
        save(wav,raw)
    pending.unlink(missing_ok=True)
    record = encode(wav,opus)
    save(meta,dump(record))
    return opus,wav,record

def profile(a,voice):
    return dict(model=a.model,voice_id=voice,speed=a.speed,format='ogg-opus',
                channels=1,bitrate=16000,vbr=True)


def validate(pack, settings):
    if pack.get('schema')!=1 or any(pack.get(k)!=v for k,v in settings.items()):
        raise ValueError('语音包配置不一致，请核对模型、音色、语速。更换配置请另选 --dest。')
    for i,row in pack['clips'].items():
        if (sha(row['text'].encode())!=i or row['file']!='audio/'+i+'.opus'
                or not re.fullmatch('[a-f0-9]{64}',row['sha256'])
                or not 0<row['size']<=2_000_000 or not 0<row['duration_ms']<=300_000):
            raise ValueError('清单数据异常 '+i)


def verify(data,row):
    if (len(data)!=row['size'] or sha(data)!=row['sha256'] or not data.startswith(b'OggS')
            or data[28:36]!=b'OpusHead' or data[37:38]!=b'\x01'):
        raise ValueError('音频格式或校验失败 '+row['file'])


def import_zip(path,settings,pack,dest,wanted):
    # Never extract user-controlled paths. Verify every entry before writing.
    with zipfile.ZipFile(path) as z:
        names=z.namelist()
        if len(names)!=len(set(names)) or sum(i.file_size for i in z.infolist())>128*1024**2:
            raise ValueError('压缩包超限或有重复文件')
        other=json.loads(z.read('manifest.json'))
        validate(other,settings)
        add={}
        for i,r in other['clips'].items():
            verify(z.read(r['file']),r)
            if i in wanted and (i not in pack["clips"] or not (dest/r["file"]).exists()):
                target=dest/r['file']
                if target.exists() and sha(target.read_bytes())!=r['sha256']:
                    raise ValueError('不覆盖已有未登记音频 '+str(target))
                add[i]=r
        for i,r in add.items():
            save(dest/r['file'],z.read(r['file']))
            pack['clips'][i]=r
    print('从 ZIP 复用',len(add),'条')


def sync(a, catalog):
    voice=VOICES.get(a.voice,a.voice).strip()
    if not voice or not .5<=a.speed<=2 or not 1<=a.rpm<=600:
        raise ValueError('请检查音色、语速 (0.5–2) 和 rpm (1–600)')
    a.resume_text=None
    index=getattr(a,'resume_rpm',None)
    if index is not None:
        if not a.run or not 1<=index<=len(catalog['lines']):
            raise ValueError('--resume-rpm 需要 --run 和原清单中被限流的行号')
        a.resume_text=list(catalog['lines'])[index-1]
        print('允许重试旧版限流条目',index,a.resume_text)
    a.key=''
    a.next_time=0
    dest=a.dest
    settings=profile(a,voice)
    print(a.model,voice,a.speed)
    if a.demo or a.run:
        if not shutil.which('ffmpeg') or b'libopus' not in ff('-encoders'):
            raise ValueError('需要含 libopus 的 FFmpeg，macOS 可用 brew install ffmpeg')
    if a.demo:
        for alias,v in VOICES.items():
            for n,t in enumerate(DEMO,1):
                print(alias,n,t,flush=True)
                opus,wav,_=clip(a,v,t)
                for src in (opus,wav):
                    if src.exists():
                        save(a.out/'demo'/f'{alias}-{n}{src.suffix}',src.read_bytes())
        return
    target=dest/'manifest.json'
    pack=json.loads(target.read_bytes()) if target.exists() else dict(schema=1,clips={},**settings)
    validate(pack,settings)
    wanted={sha(t.encode()):t for t in catalog['lines']}
    clips=pack['clips']
    baseline=getattr(a,'baseline',None)
    if baseline and baseline.exists() and not a.import_zip:
        import_zip(baseline,settings,pack,dest,wanted)
        save(target,dump(pack))
    if a.import_zip:
        import_zip(a.import_zip,settings,pack,dest,wanted)
    missing=[]
    stale=set(clips)-set(wanted)
    for i,row in list(clips.items()):
        f=dest/row['file']
        if f.exists():
            verify(f.read_bytes(),row)
        elif i in wanted:
            del clips[i]
    orphan=[p.name for p in (dest/'audio').glob('*.opus') if p.stem not in clips]
    report=[]
    for i,text in wanted.items():
        tags=catalog['lines'][text]
        if i in clips:
            state='ready'
        else:
            if (dest/'audio'/(i+'.opus')).exists():
                raise ValueError('发现未登记的同名音频，先恢复清单，避免重复计费 '+i)
            missing.append(i)
            state='missing'
        report.append([state,i,text,' | '.join(tags)])
    report.extend(['retired',i,clips[i]['text'],''] for i in sorted(stale))
    report.extend(['untracked',name,'',''] for name in orphan)
    with (a.out/'plan.csv').open('w',encoding='utf-8-sig',newline='') as f:
        w=csv.writer(f)
        w.writerow(['status','id','text','sources'])
        w.writerows(report)
    summary=f'课程语音 {len(wanted)-len(missing)}/{len(wanted)}，缺 {len(missing)}，过期 {len(stale)}，未登记 {len(orphan)}'
    print(summary,a.out/'plan.csv')
    if a.check or a.strict:
        if missing or stale or orphan:
            print('::warning::'+summary)
            for i in missing[:8]:
                print('缺少',wanted[i],catalog['lines'][wanted[i]])
        if a.strict and (missing or stale or orphan):
            raise SystemExit(1)
        return
    if not (a.run or a.pack or a.import_zip):
        print('仅预览。--run 才会补齐语音，--pack 只离线打包。')
        return
    if missing and a.pack:
        raise ValueError('仍有缺项，不能打包')
    for i in clips.keys() & wanted.keys():
        clips[i]['sources']=catalog['lines'][wanted[i]]
    pack['catalog_sha256']=catalog['source']
    if a.import_zip:
        save(target,dump(pack))
    if a.run:
        print('仅为缺失且无本地缓存的台词调用付费 API。')
        for n,i in enumerate(missing,1):
            text=wanted[i]
            print(f'[{len(wanted)-len(missing)+n}/{len(wanted)}]',text,flush=True)
            opus,_,record=clip(a,voice,text)
            member='audio/'+i+'.opus'
            row=dict(record,text=text,sources=catalog['lines'][text],file=member)
            data=opus.read_bytes()
            verify(data,row)
            # Persist the receipt first. If interrupted the local cache can restore the file.
            clips[i]=row
            save(target,dump(pack))
            save(dest/member,data)
    if not (a.run or a.pack):
        return
    save(target,dump(pack))
    if missing:
        with (a.out/'plan.csv').open('w',encoding='utf-8-sig',newline='') as f:
            w=csv.writer(f)
            w.writerow(['status','id','text','sources'])
            for row in report:
                if row[0]=='missing':
                    row[0]='ready'
                w.writerow(row)
    active=dict(pack,clips={i:clips[i] for i in wanted})
    name='BudOS-voice-'+sha(dump(active))[:12]+'.zip'
    tmp=a.out/(name+'.part')
    with zipfile.ZipFile(tmp,'w') as z:
        z.writestr('manifest.json',dump(active),compress_type=zipfile.ZIP_DEFLATED)
        for row in active['clips'].values():
            z.write(dest/row['file'],row['file'])
    with zipfile.ZipFile(tmp) as z:
        for row in active['clips'].values():
            verify(z.read(row['file']),row)
    tmp.replace(a.out/name)
    size=(a.out/name).stat().st_size
    print('回传',a.out/name,f'{size:,} 字节')
    if size>5_000_000:
        print('超过 5 MB，请核对课程资源预算')


def main():
    root=Path(__file__).resolve().parents[1]
    folder=root/'courses/voice'
    cfg=SNAPSHOT['config'] if SNAPSHOT else json.loads((folder/'config.json').read_bytes())
    p=argparse.ArgumentParser(description=__doc__,formatter_class=argparse.RawDescriptionHelpFormatter)
    group=p.add_mutually_exclusive_group()
    for flag,description in [('demo','试听 3 种音色，收费'),('run','增量合成并打包，收费'),
                             ('pack','仅从已登记音频打包'),('list-voices','查询账户系统音色'),
                             ('check','离线报告覆盖率'),('strict','缺失或过期时失败')]:
        group.add_argument('--'+flag,action='store_true',help=description)
    group.add_argument('--import-zip',type=Path,help='仅离线导入相同配置的 ZIP')
    group.add_argument('--standalone',type=Path,help='导出不依赖仓库的 Python 文件')
    p.add_argument('--out',type=Path,default=Path('budos_voice'),help='本地缓存与 ZIP 输出目录')
    p.add_argument('--dest',type=Path,help='语音工作目录，默认输出目录下的 voice')
    p.add_argument('--model',default=cfg['model'])
    p.add_argument('--voice',default=cfg['voice_id'])
    p.add_argument('--speed',type=float,default=cfg['speed'])
    p.add_argument('--rpm',type=int,default=12,help='每分钟请求数，默认 12，限流后自动降速重试')
    p.add_argument('--resume-rpm',type=int,help='仅用于旧版明确限流的请求，填原全量清单序号，从 1 开始')
    p.add_argument('--retry-uncertain',action='store_true',help='重试结果不明的请求，可能重复计费')
    a=p.parse_args()
    if a.list_voices:
        return list_voices()
    if SNAPSHOT:
        catalog=SNAPSHOT['catalog']
    else:
        from export_course_tts import export
        catalog=export()
    if a.standalone:
        if SNAPSHOT:
            p.error('请从仓库导出')
        code=Path(__file__).read_text(encoding='utf8')
        # Avoid large UTF-8 source lines on older interpreters and during file transfer.
        import pprint
        embedded=pprint.pformat({'config':cfg,'catalog':catalog},width=100,sort_dicts=False)
        source=code.replace('SNAPSHOT = None','SNAPSHOT = '+embedded,1)
        with a.standalone.open('x',encoding='ascii',errors='backslashreplace') as f:
            f.write(source)
        return
    if not SNAPSHOT and not a.dest:
        a.baseline=folder/'starter.zip'
    a.dest=a.dest or a.out/'voice'
    a.out.mkdir(parents=True,exist_ok=True)
    if not (a.run or a.demo or a.pack or a.import_zip or getattr(a,'baseline',None)):
        return sync(a,catalog)
    a.dest.mkdir(parents=True,exist_ok=True)
    lock=a.dest/'.running'
    try:
        f=lock.open('x')
    except FileExistsError:
        raise ValueError(f'目录正在使用。进程异常退出后请确认再删除 {lock}')
    try:
        with f:
            f.write(str(os.getpid()))
        sync(a,catalog)
    finally:
        lock.unlink(missing_ok=True)


if __name__=='__main__':
    try:
        main()
    except KeyboardInterrupt:
        sys.exit('已停止，已生成文件保留。')
    except (OSError,RuntimeError,ValueError,KeyError,subprocess.CalledProcessError,
            zipfile.BadZipFile,http.client.HTTPException) as exc:
        sys.exit(f'停止：{exc}')
