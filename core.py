"""Local lyric-video creation and opt-in YouTube upload."""
from pathlib import Path
import math, os, re, shutil, subprocess, tempfile, time, uuid
import json, unicodedata, textwrap, hashlib, threading
from urllib.request import Request, urlopen
from urllib.parse import urlencode
from dataclasses import dataclass
from typing import Optional

ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT / 'videos'
CLIENT = ROOT / 'client_secret.json'
TOKEN = ROOT / 'token.json'
SCOPES = ['https://www.googleapis.com/auth/youtube.upload']

@dataclass
class Cue:
    start: float
    end: float
    text: str
    word_times: tuple = ()
    end_known: bool = True
    start_known: bool = True

def ffmpeg_path():
    import imageio_ffmpeg
    return shutil.which('ffmpeg') or imageio_ffmpeg.get_ffmpeg_exe()

PERFORMANCE_MODES=('Econômico','Equilibrado','Máximo')
_performance_mode='Máximo'
_fast_encode=False
_cuda_dll_handles=[]

def configure_performance(mode='Máximo',fast_encode=False):
    global _performance_mode,_fast_encode
    _performance_mode=mode if mode in PERFORMANCE_MODES else 'Máximo'
    _fast_encode=bool(fast_encode)

def performance_threads():
    cap={'Econômico':4,'Equilibrado':8,'Máximo':12}[_performance_mode]
    return max(1,min(cap,os.cpu_count() or 2))

def torch_device(torch,log):
    torch.set_num_threads(performance_threads())
    if _performance_mode!='Econômico':
        try:
            if torch.cuda.is_available():
                device=torch.device('cuda:0')
                # Probe actual CUDA execution, not just driver enumeration.
                torch.ones(1,device=device).add_(1).cpu()
                torch.backends.cuda.matmul.allow_tf32=False
                torch.backends.cudnn.allow_tf32=False
                log(f'Desempenho: {torch.cuda.get_device_name(device)} (CUDA, FP32); CPU {performance_threads()} threads.')
                return device
        except Exception as exc:
            log('CUDA indisponível: '+str(exc)[:180])
        if not getattr(torch.version,'cuda',None):
            log('PyTorch instalado sem CUDA. Use Preparar GPU para habilitar a NVIDIA.')
    log(f'Desempenho: CPU, {performance_threads()} threads.')
    return torch.device('cpu')

def prepare_gpu(log=print):
    """Explicit installation, only in the app environment; restart after pip."""
    import sys
    if os.name!='nt': raise RuntimeError('Preparação automática de GPU disponível no Windows.')
    if sys.prefix==sys.base_prefix:
        raise RuntimeError('Abra o programa pelo ABRIR_WINDOWS.bat para instalar CUDA somente no ambiente virtual do Kuro Lyrics.')
    kwargs={'capture_output':True,'text':True,'encoding':'utf-8','errors':'replace','timeout':2400,'creationflags':subprocess.CREATE_NO_WINDOW}
    probe=subprocess.run(['nvidia-smi','--query-gpu=name,driver_version','--format=csv,noheader'],**{**kwargs,'timeout':20})
    if probe.returncode or not probe.stdout.strip(): raise RuntimeError('GPU NVIDIA não detectada pelo nvidia-smi. Verifique o driver.')
    log('NVIDIA: '+probe.stdout.strip()[:300])
    log('Verificando PyTorch CUDA em processo separado...')
    check=subprocess.run([sys.executable,'-c','import torch; assert torch.cuda.is_available(); print(torch.cuda.get_device_name(0)); print(torch.ones(1,device="cuda").cpu())'],**{**kwargs,'timeout':90})
    if check.returncode:
        log('Instalando PyTorch CUDA 12.8 pelo índice oficial. Download de vários GB; modelos e caches serão preservados.')
        proc=subprocess.run([sys.executable,'-m','pip','install','--upgrade','--force-reinstall','torch>=2.7,<3','--index-url','https://download.pytorch.org/whl/cu128'],**kwargs)
        if proc.returncode: raise RuntimeError('Instalação CUDA: '+(proc.stderr or proc.stdout)[-1200:])
        check=subprocess.run([sys.executable,'-c','import torch; assert torch.cuda.is_available(); print(torch.cuda.get_device_name(0)); print(torch.ones(1,device="cuda").cpu())'],**{**kwargs,'timeout':90})
    if check.returncode: raise RuntimeError('CUDA ainda indisponível. Verifique o driver NVIDIA e a versão do Python: '+(check.stderr or check.stdout)[-1200:])
    log('GPU verificada: '+check.stdout.strip()[:300])
    log('Feche e abra o Kuro Lyrics antes de usar as IAs com CUDA.')

def whisper_cuda_ready(log):
    if _performance_mode=='Econômico': return False
    try:
        # Windows CTranslate2 needs CUDA 12/cuDNN 9 libraries. Expose the
        # installed PyTorch runtime in this process only, not system PATH.
        import torch
        if not torch.cuda.is_available(): return False
        if os.name=='nt':
            lib=Path(torch.__file__).resolve().parent/'lib'
            if lib.is_dir():
                if str(lib) not in os.environ.get('PATH','').split(os.pathsep):
                    os.environ['PATH']=str(lib)+os.pathsep+os.environ.get('PATH','')
                if hasattr(os,'add_dll_directory') and not _cuda_dll_handles:
                    _cuda_dll_handles.append(os.add_dll_directory(str(lib)))
        import ctranslate2
        return ctranslate2.get_cuda_device_count()>0 and 'float16' in ctranslate2.get_supported_compute_types('cuda')
    except Exception as exc:
        log('Whisper CUDA indisponível: '+str(exc)[:180])
        return False

def visual_forward(model,inputs,torch,device,log):
    """Keep FP32 inference; retry on CPU after CUDA execution failure."""
    try:
        with torch.inference_mode():
            result=model(**{k:v.to(device) for k,v in inputs.items()})
        return result,device
    except Exception as exc:
        if device.type!='cuda': raise
        log('Falha de GPU; repetindo inferência na CPU: '+str(exc)[:180])
    device=torch.device('cpu')
    model.to(device)
    torch.cuda.empty_cache()
    with torch.inference_mode():
        return model(**inputs),device

def load_visual_device(model,torch,log):
    device=torch_device(torch,log)
    try: model.to(device)
    except Exception as exc:
        if device.type!='cuda': raise
        log('Modelo não coube na GPU; usando CPU: '+str(exc)[:180])
        device=torch.device('cpu')
        model.to(device)
        torch.cuda.empty_cache()
    return device

def run_ffmpeg(args, cwd=None, timeout=None):
    cmd = [ffmpeg_path(), '-hide_banner', '-loglevel', 'error', '-nostdin', '-y', *map(str,args)]
    kwargs = {'cwd': cwd, 'capture_output': True, 'text': True, 'encoding': 'utf-8', 'errors': 'replace'}
    if timeout is not None: kwargs['timeout']=timeout
    if os.name == 'nt':
        kwargs['creationflags'] = subprocess.CREATE_NO_WINDOW
    result = subprocess.run(cmd, **kwargs)
    if result.returncode:
        raise RuntimeError('FFmpeg: ' + (result.stderr if len(result.stderr)<=7500 else result.stderr[:4500]+'\n[... logs intermediários omitidos ...]\n'+result.stderr[-3000:]))

def read_lrc(path):
    raw=Path(path).read_bytes()
    if raw.startswith((b'\xff\xfe',b'\xfe\xff')):
        return parse_lrc(raw.decode('utf-16'))
    try: text=raw.decode('utf-8-sig')
    except UnicodeDecodeError: text=raw.decode('cp1252')
    return parse_lrc(text)

def parse_lrc(text):
    offset = re.search(r'\[offset:([+-]?\d+)\]', text, re.I)
    delta = int(offset.group(1))/1000 if offset else 0
    rows = []
    pattern = r'\[(\d+):(\d{1,2})(?:[.:](\d{1,3}))?\]'
    for line in text.splitlines():
        stamps = list(re.finditer(pattern, line))
        if not stamps: continue
        lyric = re.sub(pattern,'',line).strip()
        for stamp in stamps:
            minute, second, frac = stamp.groups()
            t = int(minute)*60 + int(second) + (float('0.'+frac) if frac else 0) + delta
            rows.append((max(0,t),lyric))
    rows.sort(key=lambda r:r[0])
    result=[]
    for i,(t,s) in enumerate(rows):
        if not s: continue
        next_row=rows[i+1] if i+1<len(rows) else None
        known=bool(next_row and not next_row[1])
        end=next_row[0] if known else min(t+10,next_row[0]) if next_row else t+6
        result.append(Cue(t,end,s,end_known=known))
    return result

def norm(text):
    text = unicodedata.normalize('NFKD', str(text or '').casefold())
    return ' '.join(re.findall(r'[^\W_]+', ''.join(c for c in text if not unicodedata.combining(c))))

def clean_name(text):
    text = re.sub(r'\s*\[[A-Za-z0-9_-]{11}\]\s*$', '', text)
    text = re.sub(r'(?i)(?:\s*[-–—]\s*Lyrics\s*[-–—]\s*[0-9a-f]{6})+\s*$', '', text)
    text = re.sub(r'(?i)\b(?:official\s+(?:music\s+)?(?:video|audio)|video\s+oficial|áudio\s+oficial|lyric\s+video|lyrics|karaoke|letra|hd|4k)\b', ' ', text)
    text = re.sub(r'[•·|]+',' ',text)
    return re.sub(r'\s+', ' ', text).strip(' -–—_()[]•')

def audio_details(audio):
    kwargs = {'capture_output': True, 'text': True, 'encoding': 'utf-8', 'errors': 'replace', 'timeout': 15}
    if os.name == 'nt': kwargs['creationflags'] = subprocess.CREATE_NO_WINDOW
    result = subprocess.run([ffmpeg_path(), '-hide_banner', '-i', str(audio)], **kwargs)
    info = result.stderr
    m = re.search(r'Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)', info)
    duration = int(m[1])*3600 + int(m[2])*60 + float(m[3]) if m else None
    tags = {}
    for key in ('title','artist','genre','album','composer','lyricist','copyright','performer'):
        m = re.search(r'^\s*'+key+r'\s*:\s*(.+)$', info, re.M | re.I)
        if m: tags[key] = m[1].strip()
    return tags, duration

def lyric_search_name(value):
    # Strip upload/production credits before clean_name strips punctuation.
    value=str(value or '')
    # Music-video publisher labels are not part of the track title.
    # Accept a missing closing bracket from older metadata normalization.
    value=re.sub(r'(?i)\s*[\[(]\s*kond\s*zilla\s*[\])]?\s*$','',value)
    value=re.sub(r'(?i)\s+[-–—]\s+kond\s*zilla\s*$','',value)
    value=re.sub(r'(?i)\s*[\[(]\s*(?:prod(?:uced by|utor|ução|ucao)?\.?|beat(?: by)?|dir\.?|official|vídeo oficial|video oficial|lyric video)\b[^)\]]*[\])]?','',value)
    value=re.sub(r'(?i)\s+[-–—]\s+prod\.?\s+.+$','',value)
    return clean_name(value)

def lyric_title_key(value):
    return norm(lyric_search_name(value)).replace(' ','')

def lyric_title_variants(value):
    value=lyric_search_name(value)
    # Search aliases for frequent Brazilian joined spellings; never edit lyrics.
    spaced=re.sub(r'(?i)\bnamoral\b','Na Moral',value)
    spaced=re.sub(r'(?i)\bderrepente\b','De Repente',spaced)
    spaced=re.sub(r'(?i)\bdenovo\b','De Novo',spaced)
    joined=re.sub(r'(?i)\bna\s+moral\b','Namoral',value)
    return list(dict.fromkeys(v for v in (value,spaced,joined) if v))

def is_translated_cover(value):
    return bool(re.search(r'\b(?:dublad[oa]|fandub|fansing|ptbr|pt br|versao em portugues|versao brasileira)\b',norm(value)))

def lyric_queries(audio,tags,override_title='',override_artist=''):
    name=lyric_search_name(audio.stem)
    raw_name=norm(audio.stem)
    if not (override_title or override_artist) and all(v in raw_name for v in ('insane','hazbin hotel','black gryph0n','baasik','fansing')) and is_translated_cover(raw_name):
        return [('Insane (A Hazbin Hotel Song) (Versão Em Português)','Fandub Xtreme'),
                ('Insane (Versão Em Português)','Fandub Xtreme'),
                ('Insane','Fandub Xtreme')],['Insane (Versão Em Português)','Insane'],name,'Fandub Xtreme'
    title=lyric_search_name(override_title.strip() or tags.get('title',''))
    artist=lyric_search_name(override_artist.strip() or tags.get('artist',''))
    parts=[p.strip() for p in re.split(r'\s+[-–—]\s*|\s*[-–—]\s+',name,maxsplit=1) if p.strip()]
    # Some metadata fields contain the full video title rather than the track.
    if title and len(parts)==2 and lyric_title_key(title)==lyric_title_key(name) and not override_title:
        title=parts[1]
    pairs=[]
    if title and artist: pairs.append((title,artist))
    if len(parts)==2:
        if not (override_title or override_artist):
            pairs.extend(((parts[1],parts[0]),(parts[0],parts[1])))
        elif override_title and not artist:
            other=parts[0] if lyric_title_key(parts[1])==lyric_title_key(title) else parts[1] if lyric_title_key(parts[0])==lyric_title_key(title) else ''
            if other: pairs.append((title,other))
        elif override_artist and not override_title:
            other=parts[1] if norm(parts[0])==norm(artist) else parts[0] if norm(parts[1])==norm(artist) else ''
            if other: pairs.append((other,artist))
    titles=list(dict.fromkeys(t for x in ([title] if title else parts if len(parts)==2 else [name]) for t in lyric_title_variants(x)))
    if artist and not pairs: pairs.extend((t,artist) for t in titles)
    # If production credit is explicitly present, also try the co-credited artist.
    raw=' '.join((audio.stem,tags.get('title','')))
    prod=re.search(r'(?i)[\[(]\s*prod\.?\s*([^)\]]+)',raw)
    if prod:
        producer=lyric_search_name(prod.group(1))
        if producer and not override_artist:
            pairs.extend((t,a+' & '+producer) for t,a in list(pairs) if norm(producer)!=norm(a))
    # Known title/artist alias for files named only after the track.
    # Do not override a user-selected artist or a known different version.
    if not override_artist and not is_translated_cover(raw_name):
        aliases=('MC João','MC João & DJ R7','MC João e DJ R7','MC João • DJ R7')
        known_pair=any(lyric_title_key(t)==lyric_title_key('Baile de Favela') and norm(a) in {norm(v) for v in aliases} for t,a in pairs)
        title_only=not artist and lyric_title_key(override_title or name)==lyric_title_key('Baile de Favela')
        if known_pair or title_only:
            pairs=[('Baile de Favela',a) for a in aliases]+pairs
    expanded=list(dict.fromkeys((t,a) for pt,a in pairs for t in lyric_title_variants(pt) if a))
    return expanded,titles,name,artist

def validate_online_lrc(row,duration):
    """Keep actual lyrics intact; only ignore explicit non-lyric end markers."""
    try: diff=abs(float(row.get('duration'))-duration)
    except (TypeError,ValueError): return None,'duração da fonte indisponível'
    if not math.isfinite(diff): return None,'duração inválida'
    if diff>3.0: return None,f'duração difere {diff:.2f}s (limite 3s)'
    lrc=row.get('syncedLyrics')
    if not isinstance(lrc,str) or not lrc.strip(): return None,'sem letra sincronizada'
    cues=parse_lrc(lrc)
    if not cues: return None,'LRC sem versos válidos'
    # Some sources put a musical-note or explicit end-of-track marker after
    # the final sung verse. It is not a lyric and may be beyond the media.
    def end_marker(c):
        value=c.text.strip()
        return (bool(re.fullmatch(r'[♪♫♬♩🎵🎶\s]+',value))
                or bool(re.fullmatch(r'(?i)[\[(]\s*(?:end|fim|outro|instrumental|end of song|fim da música)\s*[\])]',value)))
    removed=0
    while cues and end_marker(cues[-1]):
        cues.pop(); removed+=1
    if not cues: return None,'LRC contém apenas marcadores'
    if any(c.start>=duration for c in cues):
        return None,f'verso real após o fim: {max(c.start for c in cues):.2f}s (arquivo {duration:.2f}s)'
    if any(b.start<=a.start for a,b in zip(cues,cues[1:])):
        return None,'versos com tempos coincidentes; revisão necessária'
    # Bound inferred and explicit ends to actual media, without moving onsets.
    cues=[Cue(c.start,min(c.end,duration),c.text,c.word_times,c.end_known,c.start_known) for c in cues]
    return (diff,cues,removed),''

def online_cues(audio,log,override_title='',override_artist='',allow_plain=False):
    """Only use published LRC timings for a matching recording; never transcribe."""
    from urllib.error import HTTPError
    if not Path(audio).is_file():
        raise FileNotFoundError('Arquivo de áudio não encontrado: '+str(audio))
    tags,duration=audio_details(audio)
    if not duration or not math.isfinite(duration):
        raise RuntimeError('Não foi possível verificar a duração da gravação. Escolha um LRC local.')
    pairs,titles,name,artist=lyric_queries(audio,tags,override_title,override_artist)
    translated=is_translated_cover(audio.stem)
    if translated: log('Versão dublada/cover: preservando a identidade da versão, sem substituir pela original.')
    def identity(row):
        t,a=lyric_title_key(row.get('trackName')),norm(row.get('artistName'))
        if not t or not a: return 0
        # A dub may have the same title/duration as the original. Require a
        # version label or an explicitly identified cover artist, not only
        # the original song identity.
        if translated and not (override_title and override_artist):
            labeled=is_translated_cover(str(row.get('trackName',''))+' '+str(row.get('artistName','')))
            known_cover=a=='fandub xtreme' and any(norm(pa)==a for _,pa in pairs)
            if not (labeled or known_cover): return 0
        if any(lyric_title_key(pt)==t and norm(pa)==a for pt,pa in pairs): return 3
        if not (override_title or override_artist) and lyric_title_key(name) in (t+a.replace(' ',''),a.replace(' ','')+t): return 3
        if not translated and not pairs and t in {lyric_title_key(v) for v in titles} and (not artist or norm(artist)==a): return 1
        return 0
    records={}; rejected={}; seen=set(); failures=0
    def query(endpoint,params):
        nonlocal failures
        key=endpoint+'?'+urlencode(params)
        if key in seen: return
        seen.add(key)
        log('Consultando LRCLIB: '+endpoint+' — '+' | '.join(str(v) for v in params.values() if v!=''))
        req=Request('https://lrclib.net/api/'+key,headers={'User-Agent':'KuroLyrics/2.8.6 (https://github.com/kurofunways-cpu/Kuro-Lyrics)','Accept':'application/json'})
        try:
            with urlopen(req,timeout=8) as response:
                data=json.loads(response.read(4_000_000))
            for row in data if isinstance(data,list) else [data]:
                if isinstance(row,dict) and not row.get('instrumental'):
                    rid=str(row.get('id',row.get('trackName','')+row.get('artistName','')+str(row.get('duration',''))))
                    if identity(row): records[rid]=row
                    elif lyric_title_key(row.get('trackName')) in {lyric_title_key(v) for v in titles}: rejected[rid]=row
        except HTTPError as exc:
            if exc.code!=404:
                failures+=1; log('Consulta LRCLIB: HTTP '+str(exc.code))
        except Exception as exc:
            failures+=1; log('Consulta LRCLIB indisponível: '+str(exc)[:100])
    def matched(strict=True):
        ranked=[]
        for row in records.values():
            checked,reason=validate_online_lrc(row,duration)
            if checked is None: continue
            diff,cues,removed=checked
            if strict and diff>2.0: continue
            ranked.append((identity(row),diff,row,cues))
        ranked.sort(key=lambda v:(-v[0],v[1]))
        if ranked and ranked[0][0]==1:
            # Title-only matches are ambiguous if several artists have close durations.
            if len({norm(v[2].get('artistName')) for v in ranked})!=1: return None
        return ranked[0] if ranked else None
    log('Procurando letra sincronizada na LRCLIB: '+(' — '.join(pairs[0]) if pairs else (override_title or name)))
    log(f'Duração do arquivo: {duration:.1f}s; {len(pairs)} combinações de título e artista.')
    # Try exact track signature first, including duration and album when known.
    for t,a in pairs[:4]:
        query('get',{'track_name':t,'artist_name':a,'album_name':tags.get('album',''),'duration':round(duration)})
        hit=matched()
        if hit and hit[0]>=3:
            _,diff,row,cues=hit
            log(f"Letra original LRCLIB: {row.get('trackName')} — {row.get('artistName')} (diferença {diff:.1f}s).")
            return cues,cues_to_manual_lrc(cues)
    for t,a in pairs[:10]:
        query('search',{'track_name':t,'artist_name':a})
        query('search',{'q':t+' '+a})
        hit=matched()
        if hit and hit[0]>=3:
            _,diff,row,cues=hit
            log(f"Letra original LRCLIB: {row.get('trackName')} — {row.get('artistName')} (diferença {diff:.1f}s).")
            return cues,cues_to_manual_lrc(cues)
    for t in titles[:3]:
        query('search',{'track_name':t,**({'artist_name':artist} if artist else {})})
        query('search',{'q':t+(' '+artist if artist else '')})
    if not (override_title or override_artist) and name: query('search',{'q':name})
    hit=matched() or matched(strict=False)
    if hit:
        _,diff,row,cues=hit
        log(f"Letra original LRCLIB: {row.get('trackName')} — {row.get('artistName')} (diferença {diff:.1f}s).")
        if diff>2.0: log('Atenção: duração próxima (até 3s); confira os tempos em Revisar tempos antes de publicar.')
        return cues,cues_to_manual_lrc(cues)
    if allow_plain:
        # Without published times, accept text only from a strong identity
        # and a compatible duration. Never silently choose conflicting text.
        plain=[]
        for row in records.values():
            try: diff=abs(float(row.get('duration'))-duration)
            except (TypeError,ValueError): continue
            raw=row.get('plainLyrics')
            if not isinstance(raw,str) or not raw.strip():
                raw='\n'.join(c.text for c in parse_lrc(row.get('syncedLyrics') or '') if c.text.strip())
            if identity(row)!=3 or not math.isfinite(diff) or not raw.strip(): continue
            plain.append((diff,raw,row))
        plain.sort(key=lambda item:item[0])
        if plain and len({norm(item[1]) for item in plain if item[0]<=plain[0][0]+.5})==1:
            diff,raw,row=plain[0]
            log(f"Letra encontrada na LRCLIB: {row.get('trackName')} — {row.get('artistName')} (diferença {diff:.1f}s). Tempos descartados; revise se é a mesma versão antes de salvar.")
            raise LyricsNeedTiming('Letra encontrada; confira a versão da gravação antes de sincronizar e salvar.',text=raw)
    if any(row.get('plainLyrics') or row.get('syncedLyrics') for row in records.values()):
        def duration_distance(row):
            try: return abs(float(row.get('duration'))-duration)
            except (TypeError,ValueError): return float('inf')
        for row in sorted(records.values(),key=duration_distance)[:10]:
            checked,reason=validate_online_lrc(row,duration)
            log(f"Candidato: {row.get('trackName')} — {row.get('artistName')} | {row.get('duration')}s | {reason or 'compatível; identidade ambígua'}")
        log('Foram encontradas letras, mas nenhuma passou nas verificações de identidade, duração e tempos.')
    else: log('Nenhuma letra correspondente encontrada'+('; houve falhas de conexão.' if failures else '.'))
    for row in list(rejected.values())[:8]:
        log(f"Resultado descartado por identidade: {row.get('trackName')} — {row.get('artistName')} | {row.get('duration')}s")
    return [],''

def embedded_lrc(audio,log):
    """Read existing timestamped lyrics from audio metadata, not AI output."""
    try:
        from mutagen import File
        media=File(str(audio))
        tags=media.tags if media else None
        if not tags: return []
        for key,value in tags.items():
            label=str(key).casefold()
            if label.startswith('sylt'):
                # ID3 SYLT format 2 timestamps are milliseconds.
                if getattr(value,'format',None)==2:
                    rows=sorted((int(ms)/1000,str(text).strip()) for text,ms in value.text if str(text).strip())
                    if rows:
                        cues=[Cue(t,rows[n+1][0] if n+1<len(rows) else t+6,text,end_known=False)
                              for n,(t,text) in enumerate(rows)]
                        log('Usando letra sincronizada SYLT embutida no áudio.'); return cues
            if 'lyrics' in label or label.startswith('uslt'):
                values=value if isinstance(value,list) else [getattr(value,'text',value)]
                for raw in values:
                    if isinstance(raw,bytes): raw=raw.decode('utf-8',errors='replace')
                    cues=parse_lrc(str(raw))
                    if cues:
                        log('Usando letra LRC embutida no áudio.'); return cues
    except Exception as exc: log('Metadados de letra indisponíveis: '+str(exc)[:100])
    return []

def manual_lyric_path(audio):
    return ROOT/'letras'/'manuais'/(file_digest(audio)+'.lrc')

def format_lrc_stamp(seconds):
    cs=max(0,round(float(seconds)*100))
    minute,cs=divmod(cs,6000); second,cs=divmod(cs,100)
    return f'[{minute:02d}:{second:02d}.{cs:02d}]'

def cues_to_manual_lrc(cues):
    rows=[]
    cues=sorted(cues,key=lambda x:x.start)
    for i,c in enumerate(cues):
        rows.append(format_lrc_stamp(c.start)+c.text)
        if c.end_known and c.end>c.start and (i+1==len(cues) or c.end<cues[i+1].start):
            rows.append(format_lrc_stamp(c.end))
    return '\n'.join(rows)+'\n'

def validate_manual_lrc(text,duration=None):
    """Require one explicit, increasing timestamp per nonblank line."""
    if len(text)>500000: raise ValueError('Letra muito longa.')
    previous=-1
    count=0
    for n,line in enumerate(text.splitlines(),1):
        if not line.strip(): continue
        m=re.fullmatch(r'\s*\[(\d+):([0-5]\d)(?:[.:](\d{1,3}))?\](.*)',line)
        if not m: raise ValueError(f'Linha {n}: marque o tempo antes de salvar.')
        minute,second,fraction,lyric=m.groups()
        t=int(minute)*60+int(second)+float('0.'+fraction) if fraction else int(minute)*60+int(second)
        if t<=previous: raise ValueError(f'Linha {n}: o tempo deve ser maior que o anterior.')
        if duration and t>duration+.005: raise ValueError(f'Linha {n}: tempo além do final da música.')
        if re.search(r'\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]',lyric):
            raise ValueError(f'Linha {n}: use apenas um tempo por linha.')
        if lyric.strip():
            if duration and t>=duration: raise ValueError(f'Linha {n}: verso após o final da música.')
            count+=1
        previous=t
    if not count: raise ValueError('Cole pelo menos um verso e marque o tempo.')
    return parse_lrc(text)

def save_manual_lyrics(audio,text):
    _,duration=audio_details(audio)
    if not duration or not math.isfinite(duration): raise ValueError('Duração do áudio indisponível.')
    validate_manual_lrc(text,duration)
    path=manual_lyric_path(audio)
    path.parent.mkdir(parents=True,exist_ok=True)
    tmp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        tmp.write_text(text.rstrip()+'\n',encoding='utf-8')
        os.replace(tmp,path)
    finally: tmp.unlink(missing_ok=True)
    return path

def prepare_lyric_preview(audio,dest):
    """Decode a local preview for seekable playback; never upload audio."""
    try:
        run_ffmpeg(['-i',audio,'-map','0:a:0','-vn','-sn','-ac','2','-ar','44100',
                    '-c:a','libvorbis','-q:a','4',dest],timeout=30)
    except subprocess.TimeoutExpired as exc:
        raise RuntimeError('A conversão da prévia excedeu 30 s.') from exc

def preview_waveform(audio):
    """Peak envelope at 50 samples/s, using a local mono decode."""
    import numpy as np
    kwargs={'capture_output':True,'timeout':120}
    if os.name=='nt': kwargs['creationflags']=subprocess.CREATE_NO_WINDOW
    result=subprocess.run([ffmpeg_path(),'-hide_banner','-loglevel','error','-nostdin',
        '-i',str(audio),'-map','0:a:0','-vn','-sn','-ac','1','-ar','4000',
        '-t','1800','-f','s16le','pipe:1'],**kwargs)
    if result.returncode or not result.stdout: return ()
    samples=np.frombuffer(result.stdout,dtype='<i2').astype(np.int32)
    peaks=np.max(np.abs(samples[:len(samples)//80*80].reshape(-1,80)),axis=1) if len(samples)>=80 else np.array([])
    scale=max(1.,float(np.percentile(peaks,98))) if len(peaks) else 1.
    return tuple(np.minimum(peaks/scale,1.).tolist())


def match_pasted_lyrics(text,reference):
    """Reuse existing verse timestamps via deterministic text matching, never AI.

    A pasted verse may combine adjacent reference verses (or vice versa).
    No new timestamp is estimated, and every pasted word is retained.
    """
    from difflib import SequenceMatcher
    pasted=[line.strip() for line in text.splitlines() if line.strip()]
    source=sorted((c for c in reference if c.text.strip()),key=lambda c:c.start)
    if not pasted or not source or max(len(pasted),len(source))>600:
        raise ValueError('Letra vazia ou longa demais para reaproveitar os tempos.')
    a=[norm(line) for line in pasted]; b=[norm(c.text) for c in source]
    overall=SequenceMatcher(None,' '.join(a),' '.join(b),autojunk=False).ratio()
    if overall<.85:
        raise ValueError('A letra colada difere muito do LRC encontrado. Use Letra manual para marcar os tempos sem inventá-los.')
    # Bounded dynamic programming: match complete neighboring verse groups,
    # penalize unnecessary merges and refuse to join across known pauses.
    n,m=len(a),len(b)
    rows=[{} for _ in range(n+1)]
    rows[0][0]=(0.,None)
    shapes=((1,1),(1,2),(1,3),(1,4),(2,1),(3,1),(4,1))
    for i in range(n):
        for j,(cost,_) in sorted(rows[i].items(),key=lambda item:item[1][0])[:40]:
            for p,q in shapes:
                if i+p>n or j+q>m: continue
                if any(c.end_known and source[k+1].start-c.end>.5
                       for k,c in enumerate(source[j:j+q-1],j)): continue
                left=' '.join(a[i:i+p]); right=' '.join(b[j:j+q])
                if not left or not right: continue
                ratio=SequenceMatcher(None,left,right,autojunk=False).ratio()
                if ratio<.67: continue
                next_cost=cost+(1-ratio)*(1+max(len(left),len(right))/40)+.16*(p+q-2)
                old=rows[i+p].get(j+q)
                if old is None or next_cost<old[0]:
                    rows[i+p][j+q]=(next_cost,(i,j))
    if m not in rows[n]:
        raise ValueError('Não foi possível associar todos os versos aos tempos do LRC. O texto foi preservado; use Letra manual para marcar os trechos.')
    result=[]; i,j=n,m
    while i or j:
        pi,pj=rows[i][j][1]
        first,last=source[pj],source[j-1]
        result.append(Cue(first.start,last.end,' '.join(pasted[pi:i]),
                          (),last.end_known,first.start_known))
        i,j=pi,pj
    result.reverse()
    if any(b.start<=a.start for a,b in zip(result,result[1:])):
        raise ValueError('O LRC contém tempos coincidentes. Revise no editor manual.')
    return result

class LyricsNeedTiming(RuntimeError):
    """The source has no usable timing; the UI can offer manual synchronization."""
    def __init__(self,message,text=""):
        super().__init__(message)
        self.text=text


def alignment_lines(text):
    """Remove only explicit LRC timestamps; keep all supplied words."""
    lines=[]
    for line in text.splitlines():
        line=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',line).strip()
        if norm(line): lines.append(line)
    return lines


def match_audio_word_times(lines,recognized,duration):
    """Conservative monotonic token matching, not phonetic forced alignment.
    Uncertain verses remain unmarked. Recognized words never become lyrics.
    """
    from difflib import SequenceMatcher
    target=[]; spans=[]
    for line in lines:
        tokens=norm(line).split()
        spans.append((len(target),len(target)+len(tokens)))
        target.extend(tokens)
    if not target or len(target)>12000: raise ValueError('Letra vazia ou longa demais.')
    heard=[]; stamps=[]
    for word,start,end,prob in recognized:
        if not all(math.isfinite(x) for x in (start,end,prob)) or not 0<=start<end<=duration+.05: continue
        if prob<.25: continue
        tokens=norm(word).split()
        for token in tokens:
            heard.append(token); stamps.append((start,min(end,duration),prob))
    if len(heard)>24000: raise ValueError('Áudio longo demais para sincronizar de uma vez.')
    matches={}
    if heard:
        for a,b,n in SequenceMatcher(None,target,heard,autojunk=False).get_matching_blocks():
            for k in range(n): matches[a+k]=b+k
    rows=[]; previous=-1; count=0
    for line,(a,b) in zip(lines,spans):
        hits=[matches[k] for k in range(a,b) if k in matches]
        valid=(b>a and a in matches and b-1 in matches and len(hits)>=math.ceil(.75*(b-a)))
        if valid:
            first,last=stamps[hits[0]],stamps[hits[-1]]
            start=round(first[0],2); end=round(last[1],2)
            # Guard against stretches across repeated choruses or long gaps.
            valid=(start>previous and start<end<=duration+.005 and
                   end-start<=max(5.,(b-a)*2.5) and
                   hits[-1]-hits[0]+1<=max(4,math.ceil((b-a)*1.8)) and
                   (b-a>1 or first[2]>=.65) and
                   all(stamps[y][0]-stamps[x][1]<=2.5 for x,y in zip(hits,hits[1:])))
            if valid: previous=start; count+=1
        rows.append((line,(start,end) if valid else None))
    # A second pass tries unmatched lines inside the space between reliable
    # neighboring anchors, with bounded fuzzy comparisons. Boundaries must
    # still correspond to acoustically recognized words; no interpolation.
    for i,(line,timing) in enumerate(rows):
        if timing is not None: continue
        a,b=spans[i]; words=target[a:b]; n=len(words)
        if n<3 or n>60: continue
        left=next((v[1][1] for v in reversed(rows[:i]) if v[1] is not None),0.)
        right=next((v[1][0] for v in rows[i+1:] if v[1] is not None),duration)
        candidates=[]
        # Avoid searching an unbounded interval in a repetitive chorus.
        if right-left>max(25.,n*3.5): continue
        def similar(x,y):
            return x==y or (min(len(x),len(y))>=4 and SequenceMatcher(None,x,y,autojunk=False).ratio()>=.82)
        for j,(start,_,prob) in enumerate(stamps):
            if start<left-.02 or start>=right or prob<.4 or not similar(words[0],heard[j]): continue
            for length in range(max(2,math.ceil(n*.75)),min(len(heard)-j,math.ceil(n*1.25))+1):
                k=j+length-1; end=stamps[k][1]
                if end>right+.02 or end-start>max(5.,n*2.5) or stamps[k][2]<.4: continue
                if not similar(words[-1],heard[k]): continue
                if any(stamps[z+1][0]-stamps[z][1]>2.5 for z in range(j,k)): continue
                token_score=SequenceMatcher(None,words,heard[j:k+1],autojunk=False).ratio()
                char_score=SequenceMatcher(None,' '.join(words),' '.join(heard[j:k+1]),autojunk=False).ratio()
                score=.45*token_score+.55*char_score
                if token_score>=.6 and char_score>=.85 and score>=.76:
                    candidates.append((score,round(start,2),round(end,2)))
        candidates.sort(reverse=True)
        if candidates:
            score,start,end=candidates[0]
            alternative=next((v for v in candidates[1:] if abs(v[1]-start)>.35),None)
            if start<end and (alternative is None or score-alternative[0]>=.08):
                rows[i]=(line,(start,end)); count+=1
    # Remove overlap caused by uncertain word boundaries. Preserve both
    # original verses, leaving the less certain later one for review.
    previous=None
    for i,(line,timing) in enumerate(rows):
        if timing is None: continue
        if previous is not None and timing[0]<=previous[0]:
            rows[i]=(line,None); count-=1
        else: previous=timing
    result=[]
    for i,(line,timing) in enumerate(rows):
        if timing is None:
            result.append(line); continue
        start,end=timing
        result.append(format_lrc_stamp(start)+line)
        # Add an actual estimated end marker only when the adjacent verse
        # is known and there is a gap; don't obscure unresolved verses.
        following=rows[i+1][1] if i+1<len(rows) else None
        if (following and following[0]-end>=.15) or (i+1==len(rows) and end>start):
            result.append(format_lrc_stamp(end))
    return '\n'.join(result)+'\n',count,len(lines)


def complete_pending_times(text,duration,recognize,log=print):
    """Retry only unmarked verses, bounded by existing timestamps.
    Keep all existing markers and sung text; ignore decorative separators.
    recognize(begin,end) supplies words with absolute acoustic timestamps.
    """
    stamp=re.compile(r'^\s*\[(\d+):([0-5]\d)(?:[.:](\d{1,3}))?\](.*)$')
    rows=[]
    for raw in text.splitlines():
        m=stamp.match(raw)
        if m:
            minute,second,fraction,line=m.groups()
            t=int(minute)*60+int(second)+(float('0.'+fraction) if fraction else 0)
            if line.strip() and not norm(line): continue
            rows.append((raw,t,line.strip()))
        elif norm(raw):
            rows.append((raw,None,raw.strip()))
    # Existing anchors must be valid; don't guess around conflicting times.
    anchors=[t for _,t,_ in rows if t is not None]
    if any(not 0<=t<=duration+.005 for t in anchors) or any(b<=a for a,b in zip(anchors,anchors[1:])):
        raise ValueError('Revise os tempos existentes: há marcas fora de ordem ou da duração.')
    total=sum(bool(line) for _,_,line in rows)
    result=[]; i=0; tries=0
    while i<len(rows):
        if rows[i][1] is not None:
            result.append(rows[i][0]); i+=1; continue
        j=i+1
        while j<len(rows) and rows[j][1] is None: j+=1
        lines=[row[2] for row in rows[i:j]]
        left=rows[i-1][1] if i else 0.
        right=rows[j][1] if j<len(rows) else duration
        if tries>=14 or right-left<.15 or right-left>45:
            result.extend(lines); i=j; continue
        tries+=1
        log(f'Reanalisando {len(lines)} verso(s): {format_lrc_stamp(left)} a {format_lrc_stamp(right)}.')
        heard=recognize(left,right)
        proposed,_,_=match_audio_word_times(lines,heard,duration)
        proposals=[]; k=0; last=left if i else -1.; last_accepted=False
        for raw in proposed.splitlines():
            m=stamp.match(raw)
            if m:
                minute,second,fraction,line=m.groups()
                t=int(minute)*60+int(second)+(float('0.'+fraction) if fraction else 0)
                if not line.strip():
                    # Keep newly recognized verse ends as well as onsets;
                    # never overwrite a pre-existing anchor or mark across
                    # an unresolved verse.
                    if last_accepted and last<t<right:
                        proposals.append(format_lrc_stamp(t)); last=t
                    last_accepted=False
                    continue
                if k>=len(lines):
                    k+=1; last_accepted=False; continue
                valid=last<t<right and line.strip()==lines[k]
                proposals.append(format_lrc_stamp(t)+lines[k] if valid else lines[k])
                if valid: last=t
                last_accepted=valid
                k+=1
            elif raw.strip():
                last_accepted=False
                if k<len(lines): proposals.append(lines[k])
                k+=1
        # Reject any unexpected text/line count before accepting new timing.
        if k!=len(lines): result.extend(lines)
        else: result.extend(proposals)
        i=j
    count=sum(bool(stamp.match(line) and norm(stamp.match(line).group(4))) for line in result)
    return '\n'.join(result)+'\n',count,total


ALIGN_MODELS=('base','small','medium','large-v3-turbo','large-v3')
DEFAULT_ALIGN_MODEL='large-v3'

_alignment_lock=threading.Lock()
_alignment_cache=None

def align_lyrics_local(audio,text,log=print,language='pt',model_size=DEFAULT_ALIGN_MODEL,pending_only=False):
    """Only one local recognition job per application process."""
    if not _alignment_lock.acquire(blocking=False):
        raise RuntimeError('Já existe uma sincronização em andamento neste aplicativo.')
    try:
        return _align_lyrics_local(audio,text,log,language,model_size,pending_only)
    finally:
        _alignment_lock.release()

def _alignment_child(request_path):
    """Run recognition in a separate process, with local-only inputs/results."""
    request_path=Path(request_path)
    request=json.loads(request_path.read_text(encoding='utf-8'))
    output=request_path.with_name('result.json')
    progress=request_path.with_name('progress.jsonl')
    def report(message):
        with progress.open('a',encoding='utf-8') as stream:
            stream.write(json.dumps(str(message),ensure_ascii=False)+'\n')
    try:
        configure_performance(request['performance'],False)
        report('Processo de sincronização iniciado.')
        result=align_lyrics_local(Path(request['audio']),request['text'],report,request['language'],request['model'],request['pending'])
        payload={'result':result}
    except BaseException as exc:
        payload={'error':str(exc) or type(exc).__name__}
    output.write_text(json.dumps(payload,ensure_ascii=False),encoding='utf-8')


def _stop_alignment_child(process):
    if process.poll() is not None: return
    try:
        if os.name=='nt':
            subprocess.run(['taskkill','/PID',str(process.pid),'/T','/F'],capture_output=True,timeout=8,creationflags=subprocess.CREATE_NO_WINDOW)
        else:
            import signal
            os.killpg(process.pid,signal.SIGKILL)
    except (OSError,subprocess.TimeoutExpired): pass
    if process.poll() is None: process.kill()
    process.wait(timeout=10)


def align_lyrics_bounded(audio,text,log=print,language='pt',model_size=DEFAULT_ALIGN_MODEL,pending_only=False,cancel_event=None,timeout=1200,idle_timeout=300):
    """Keep the editor recoverable even if a native model or download stalls."""
    import sys
    if not _alignment_lock.acquire(blocking=False):
        raise RuntimeError('Já existe uma sincronização em andamento neste aplicativo.')
    try:
        with tempfile.TemporaryDirectory(prefix='kuro_recognition_') as folder:
            root=Path(folder)
            request=root/'request.json'; progress=root/'progress.jsonl'; result=root/'result.json'
            request.write_text(json.dumps({'audio':str(Path(audio).resolve()),'text':text,'language':language,'model':model_size,'pending':pending_only,'performance':_performance_mode},ensure_ascii=False),encoding='utf-8')
            kwargs={'cwd':str(ROOT),'stdout':subprocess.DEVNULL,'stderr':subprocess.DEVNULL}
            if os.name=='nt': kwargs['creationflags']=subprocess.CREATE_NO_WINDOW
            else: kwargs['start_new_session']=True
            log('Iniciando sincronização isolada; limite de inatividade: 5 minutos.')
            process=subprocess.Popen([sys.executable,'-u','-c','import core,sys; core._alignment_child(sys.argv[1])',str(request)],**kwargs)
            started=last=time.monotonic(); position=0
            def read_progress():
                nonlocal position,last
                if not progress.exists(): return
                with progress.open('rb') as stream:
                    stream.seek(position)
                    while True:
                        line=stream.readline()
                        if not line or not line.endswith(b'\n'): break
                        position=stream.tell()
                        log(json.loads(line.decode('utf-8')))
                        last=time.monotonic()
            try:
                while process.poll() is None:
                    read_progress()
                    if cancel_event is not None and cancel_event.is_set():
                        raise RuntimeError('Sincronização cancelada. Letra original preservada.')
                    now=time.monotonic()
                    if now-started>=timeout or now-last>=idle_timeout:
                        raise RuntimeError('Sincronização interrompida por limite de tempo sem conclusão. Tente novamente ou use um modelo menor.')
                    time.sleep(.2)
                read_progress()
                if cancel_event is not None and cancel_event.is_set():
                    raise RuntimeError('Sincronização cancelada. Letra original preservada.')
                if not result.is_file():
                    raise RuntimeError(f'O processo de reconhecimento terminou sem resultado (código {process.returncode}).')
                payload=json.loads(result.read_text(encoding='utf-8'))
                if 'error' in payload: raise RuntimeError(payload['error'])
                value,count,total=payload['result']
                return value,count,total
            finally:
                _stop_alignment_child(process)
    finally:
        _alignment_lock.release()


def refine_reference_times(text,recognized,duration,log=print):
    """Refine a complete LRC around each original onset, never erase anchors.
    An unconfirmed verse keeps its source timing; only verified matches
    contribute new estimated ends. No recognized words become lyric text.
    """
    from difflib import SequenceMatcher
    from bisect import bisect_left
    cues=validate_manual_lrc(text,duration)
    heard=[]
    for word,a,b,p in recognized:
        if not all(math.isfinite(v) for v in (a,b,p)) or not 0<=a<b<=duration+.05 or p<.25:
            continue
        for token in norm(word).split():
            heard.append((token,a,min(b,duration),p))
    heard.sort(key=lambda v:v[1])
    starts=[v[1] for v in heard]
    refined=[]; confirmed=0; changed=0; used_until=-1
    for i,c in enumerate(cues):
        target=norm(c.text).split(); n=len(target)
        next_start=cues[i+1].start if i+1<len(cues) else duration
        # A local search prevents matching a repeated chorus many seconds away.
        prev_start=cues[i-1].start if i else -1.
        left=max(0.,c.start-1.5,(prev_start+c.start)/2 if i else 0.)
        right=min(c.start+1.5,(c.start+next_start)/2)
        candidates=[]
        if n and n<=60:
            for j in range(bisect_left(starts,left),bisect_left(starts,right+.001)):
                if j<=used_until or heard[j][0]!=target[0] or heard[j][3]<.4: continue
                for length in range(max(1,math.ceil(.75*n)),min(len(heard)-j,math.ceil(1.25*n))+1):
                    k=j+length-1
                    a,b=heard[j][1],heard[k][2]
                    if heard[k][0]!=target[-1] or heard[k][3]<.4: continue
                    if n==1 and heard[j][3]<.65: continue
                    if b>next_start or b-a>max(5.,n*2.5): continue
                    if c.end_known and (a>=c.end or b>c.end+.5): continue
                    if any(heard[z+1][1]-heard[z][2]>2.5 for z in range(j,k)): continue
                    tokens=[v[0] for v in heard[j:k+1]]
                    ratio=SequenceMatcher(None,target,tokens,autojunk=False).ratio()
                    if ratio<.8: continue
                    score=ratio-.08*abs(a-c.start)
                    candidates.append((score,a,b,j,k))
        candidates.sort(reverse=True)
        a=c.start; b=c.end; known=c.end_known
        if candidates:
            score,begin,finish,j,k=candidates[0]
            ambiguous=any(abs(v[1]-begin)>.35 and score-v[0]<.08 for v in candidates[1:])
            begin,finish=round(begin,2),round(finish,2)
            previous=refined[-1] if refined else None
            previous_limit=max(previous.start,previous.end if previous.end_known else previous.start) if previous else -1.
            if not ambiguous and previous_limit<begin<finish<=next_start and (not c.end_known or begin<c.end):
                a=begin; confirmed+=1; used_until=k
                if abs(a-c.start)>=.01: changed+=1
                # Preserve explicit source pause markers (including manual ones).
                if not known and (next_start-finish>=.15 or i+1==len(cues)):
                    b=finish; known=True
        # Unknown ends are display estimates only, never pause indicators.
        if not known: b=max(a,min(a+10,next_start))
        refined.append(Cue(a,b,c.text,end_known=known))
    result=cues_to_manual_lrc(refined)
    # No partially refined result may invalidate the original LRC.
    try:
        validate_manual_lrc(result,duration)
    except ValueError:
        log('Refinamento descartado: conflito entre marcas; LRC original preservado.')
        return text,len(cues),len(cues)
    log(f'Refinamento LRC: {confirmed}/{len(cues)} versos confirmados pelo áudio; {changed} inícios ajustados; {len(cues)-confirmed} mantidos da fonte.')
    return result,len(cues),len(cues)


def _align_lyrics_local(audio,text,log=print,language='pt',model_size=DEFAULT_ALIGN_MODEL,pending_only=False):
    """Opt-in local acoustic timing. No transcription is saved or displayed."""
    import sys
    global _alignment_cache
    lines=alignment_lines(text)
    if not lines or not any(norm(line) for line in lines):
        raise ValueError('Cole a letra correta antes de sincronizar.')
    if len(lines)>600 or sum(len(line) for line in lines)>60000:
        raise ValueError('Letra muito longa para sincronização automática.')
    _,duration=audio_details(audio)
    if not duration or not math.isfinite(duration) or duration>1800:
        raise ValueError('Selecione uma música de até 30 minutos com duração válida.')
    if model_size not in ALIGN_MODELS: raise ValueError('Modelo de sincronização inválido.')
    # A complete, valid LRC is an anchor, not a transcription prompt.
    reference=False
    try:
        validate_manual_lrc(text,duration)
        reference=True
    except ValueError:
        pass
    if reference and not pending_only:
        log('LRC completo encontrado: refinando tempos existentes sem apagar versos.')
    cache_key=(file_digest(audio),language,model_size)
    if not pending_only and _alignment_cache is not None and _alignment_cache[0]==cache_key:
        log('Reaproveitando os tempos reconhecidos nesta sessão; não é necessário analisar o áudio novamente.')
        if reference:
            return refine_reference_times(text,_alignment_cache[1],duration,log)
        result,count,total=match_audio_word_times(lines,_alignment_cache[1],duration)
        log(f'Sincronização: {count}/{total} versos com tempos estimados; texto original preservado.')
        return result,count,total
    try:
        from faster_whisper import WhisperModel
    except ImportError:
        log('Instalando dependência opcional Faster Whisper nesta instalação...')
        kwargs={'capture_output':True,'text':True,'encoding':'utf-8','errors':'replace','timeout':900}
        if os.name=='nt': kwargs['creationflags']=subprocess.CREATE_NO_WINDOW
        proc=subprocess.run([sys.executable,'-m','pip','install','faster-whisper>=1.1,<2'],**kwargs)
        if proc.returncode:
            raise RuntimeError('Instalação do sincronizador falhou: '+(proc.stderr or proc.stdout)[-500:])
        import importlib
        importlib.invalidate_caches()
        from faster_whisper import WhisperModel
    # Keep model and recognition parameters. CUDA uses float16 rather than CPU int8.
    backend='cuda' if whisper_cuda_ready(log) else 'cpu'
    def open_model(device):
        log(f'Carregando modelo {model_size} ({device.upper()}); áudio permanece local.')
        return WhisperModel(model_size,device=device,compute_type='float16' if device=='cuda' else 'int8',
                            cpu_threads=performance_threads(),download_root=str(ROOT/'modelos'/'whisper'))
    try: model=open_model(backend)
    except Exception as exc:
        if backend!='cuda': raise
        log('Whisper GPU indisponível; usando CPU: '+str(exc)[:180])
        backend='cpu'
        model=open_model(backend)
    def recognize(samples_in,show_progress=False):
        nonlocal model,backend
        def run():
            segments,_=model.transcribe(samples_in,language=language,word_timestamps=True,
                                       beam_size=5,condition_on_previous_text=False,vad_filter=False)
            # Materialize before returning: a lazy CUDA error must not duplicate words.
            collected=[]; last_percent=-10
            for segment in segments:
                collected.append(segment)
                if show_progress:
                    percent=min(100,int(100*segment.end/duration))
                    if percent>=last_percent+10:
                        log(f'Sincronização local: {percent}% do áudio analisado.')
                        last_percent=percent
            return collected
        try: return run()
        except Exception as exc:
            if backend!='cuda': raise
            log('Falha durante Whisper GPU; repetindo áudio na CPU: '+str(exc)[:180])
        model=None
        backend='cpu'
        model=open_model(backend)
        return run()
    recognized=[]
    with tempfile.TemporaryDirectory(prefix='kuro_align_') as folder:
        wav=Path(folder)/'voice.wav'
        run_ffmpeg(['-i',audio,'-map','0:a:0','-vn','-sn','-ac','1','-ar','16000','-c:a','pcm_s16le',wav],timeout=120)
        log('Analisando áudio para localizar os versos. Nenhuma palavra será substituída.')
        # FFmpeg already decoded the audio. Pass mono 16 kHz float32 samples
        # directly, avoiding incompatible PyAV av.open keyword arguments.
        import wave
        import numpy as np
        with wave.open(str(wav),'rb') as pcm:
            if (pcm.getnchannels(),pcm.getsampwidth(),pcm.getframerate(),pcm.getcomptype())!=(1,2,16000,'NONE'):
                raise RuntimeError('Formato PCM inesperado na preparação do áudio.')
            samples=np.frombuffer(pcm.readframes(pcm.getnframes()),dtype='<i2').astype(np.float32)/32768.0
        if not samples.size: raise RuntimeError('O áudio decodificado está vazio.')
        log('Áudio PCM preparado pelo FFmpeg. Iniciando reconhecimento local.')
        def recognize_window(begin,end):
            first=max(0,round(begin*16000)); last=min(len(samples),round(end*16000))
            if last<=first: return []
            segments=recognize(samples[first:last])
            offset=first/16000
            return [(str(w.word),float(w.start)+offset,float(w.end)+offset,float(w.probability))
                    for segment in segments for w in segment.words or []]
        if pending_only:
            result,count,total=complete_pending_times(text,duration,recognize_window,log)
            log(f'Sincronização: {count}/{total} versos marcados; tempos anteriores preservados.')
            return result,count,total
        segments=recognize(samples,show_progress=True)
        for segment in segments:
            for word in segment.words or []:
                recognized.append((str(word.word),float(word.start),float(word.end),float(word.probability)))
        log('Análise acústica concluída. Comparando os tempos com a letra colada...')
        _alignment_cache=(cache_key,tuple(recognized))
        if reference:
            return refine_reference_times(text,recognized,duration,log)
        result,count,total=match_audio_word_times(lines,recognized,duration)
        if 0<count<total:
            log('Segunda passagem: analisando apenas os versos pendentes.')
            try:
                refined,new_count,_=complete_pending_times(result,duration,recognize_window,log)
                if new_count>count: result,count=refined,new_count
            except Exception as exc: log('Segunda passagem não concluída; tempos iniciais preservados: '+str(exc)[:140])
    log(f'Sincronização: {count}/{total} versos com tempos estimados; texto original preservado.')
    return result,count,total


def resolve_pasted_lyrics(audio,text,log=print,*,lyric_file=None,search_title='',search_artist=''):
    text=text.strip()
    if len(text)>500000: raise ValueError('Letra muito longa.')
    if re.search(r'(?m)^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]',text):
        path=save_manual_lyrics(audio,text)
        log('Usando os tempos informados no texto colado.')
        return read_lrc(path)
    reference=get_cues(audio,log=log,lyric_file=lyric_file,search_title=search_title,search_artist=search_artist)
    try: cues=match_pasted_lyrics(text,reference)
    except ValueError as exc: raise LyricsNeedTiming(str(exc)) from exc
    path=save_manual_lyrics(audio,cues_to_manual_lrc(cues))
    log(f'Letra colada aplicada: {len(cues)} versos, tempos reaproveitados do LRC; nenhuma IA.')
    return read_lrc(path)

def get_cues(audio,model_size=None,language=None,log=print,*,lyric_file=None,search_title='',search_artist='',allow_plain=False,source_info=None):
    audio=Path(audio)
    def source(label):
        if source_info is not None: source_info['label']=label
    # Explicitly selected local file takes priority; never modify its text.
    if not lyric_file:
        try: manual=manual_lyric_path(audio)
        except OSError: manual=None
        if manual and manual.is_file():
            source('Letra sincronizada salva localmente; origem original não verificada.')
            log('Usando letra manual salva para esta gravação.')
            cues=read_lrc(manual)
            if not cues: raise RuntimeError('Letra manual sem tempos válidos. Abra o editor manual.')
            return cues
    lrc=Path(lyric_file) if lyric_file else audio.with_suffix('.lrc')
    if lrc.is_file():
        source('Arquivo LRC local fornecido pelo usuário.')
        log('Usando letra sincronizada local: '+lrc.name)
        cues=read_lrc(lrc)
        if not cues: raise RuntimeError('O LRC não contém letras com tempos válidos.')
        return cues
    if lyric_file: raise RuntimeError('O arquivo LRC selecionado não está disponível.')
    cues=embedded_lrc(audio,log)
    if cues:
        source('Letra sincronizada incorporada ao arquivo de áudio.')
        return cues
    # Cache only successful source matches, keyed to the exact audio bytes.
    cache=None
    if not (search_title or search_artist):
        try:
            cache=ROOT/'letras'/'.cache_lrclib'/(file_digest(audio)+'.lrc')
            if cache.is_file():
                cues=read_lrc(cache)
                if cues:
                    source('LRCLIB — https://lrclib.net/')
                    log('Usando letra LRCLIB previamente encontrada para este arquivo.'); return cues
        except (OSError,ValueError): cache=None
    try: cues,original=online_cues(audio,log,search_title,search_artist,allow_plain=allow_plain)
    except LyricsNeedTiming as exc:
        if exc.text: source('LRCLIB — https://lrclib.net/')
        raise
    if cues:
        source('LRCLIB — https://lrclib.net/')
        if cache:
            try:
                cache.parent.mkdir(parents=True,exist_ok=True)
                cache.write_text(original,encoding='utf-8')
            except OSError as exc: log('Cache de letra indisponível: '+str(exc)[:100])
        return cues
    raise LyricsNeedTiming('Não encontrei letra sincronizada compatível na LRCLIB. Use Letra manual para colar e sincronizar a letra, ou Buscar LRC na web para procurar em outras fontes. A busca LRCLIB não utiliza IA; a sincronização por IA é opcional no editor.')

def join_fragments(cues):
    """Keep short continuations attached, without changing their word timestamps."""
    result=[]
    for c in sorted(cues,key=lambda x:x.start):
        if not c.text.strip() or not math.isfinite(c.start) or not math.isfinite(c.end): continue
        if result:
            prev=result[-1]
            short=len(c.text.split())<=2 and not c.text.lstrip()[0].isupper()
            unfinished=not prev.text.rstrip().endswith(('.', '!', '?', '。', '！', '？'))
            gap=c.start-prev.end
            if (short and unfinished and -0.5<=gap<=3 and
                len(prev.text+' '+c.text)<=115 and c.end-prev.start<=15 and
                norm(prev.text)!=norm(c.text) and
                (prev.word_times or len(c.text.split())==1)):
                times=prev.word_times+c.word_times if prev.word_times and c.word_times else ()
                result[-1]=Cue(prev.start,max(prev.end,c.end),prev.text.rstrip()+' '+c.text.lstrip(),times,c.end_known if c.end>=prev.end else prev.end_known,prev.start_known)
                continue
        result.append(c)
    return result

def ass_time(seconds):
    n = max(0, round(seconds*100)); h,n=divmod(n,360000); m,n=divmod(n,6000); s,cs=divmod(n,100)
    return f'{h}:{m:02d}:{s:02d}.{cs:02d}'

def ass_text(text):
    # Remove ASS control characters to avoid unintended styling from lyric text.
    return text.replace('\\','／').replace('{','（').replace('}','）').replace('\r',' ').replace('\n',' ')

def countdown_intervals(pause_start, resume):
    """Cover the entire known pause; skip pauses shorter than one second."""
    if not math.isfinite(pause_start) or not math.isfinite(resume): return []
    # Quantize to ASS centiseconds so adjacent events share exact boundaries.
    start=max(0,round(pause_start*100))
    stop=round(resume*100)
    if stop-start<100: return []
    result=[]
    for number in range((stop-start+99)//100,0,-1):
        a=max(start,stop-number*100)
        b=stop-(number-1)*100
        if b>a: result.append((a/100,b/100,number))
    return result

READING_MODES=('Automático','Normal','Leitura rápida')

def reading_profile(cues,mode='Automático'):
    if mode=='Leitura rápida': return True
    if mode=='Normal': return False
    rows=sorted(cues,key=lambda c:c.start)
    intervals=[(b.start-a.start,a) for a,b in zip(rows,rows[1:]) if b.start>a.start]
    if not intervals: return False
    fast=sum(dt<1.6 or len(c.text.split())/dt>=3.5 for dt,c in intervals)
    return fast/len(intervals)>=.25

def shift_lyric_cues(cues,delay=0.0):
    delay=float(delay)
    if not math.isfinite(delay) or abs(delay)>10:
        raise ValueError('Ajuste da letra deve estar entre -10 e +10 segundos.')
    return [Cue(max(0,c.start+delay),max(0,c.end+delay),c.text,
                tuple((max(0,a+delay),max(0,b+delay)) for a,b in c.word_times),
                c.end_known,c.start_known) for c in cues]

def write_ass(path, cues, duration=None, reading_mode='Automático'):
    header='''[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
WrapStyle: 2
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Lyrics,Arial,62,&H00FFFFFF,&H0000FFFF,&H00101010,&H90000000,-1,0,0,0,100,100,0,0,1,5,2,5,100,100,60,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
'''
    cues=[c for c in sorted(cues,key=lambda x:x.start) if c.text.strip() and math.isfinite(c.start) and math.isfinite(c.end)]
    if not cues: raise RuntimeError('Não há letras válidas para renderizar.')
    fast=reading_profile(cues,reading_mode)
    lines=[]
    times=[]
    for c in cues:
        t=max(0,c.start)
        times.append(max(t,times[-1]+.02) if times else t)
    # Keep one or two preceding verses and two or three upcoming verses.
    # No scrolling animation: all rows are stationary during each interval.
    before,after=(1,3) if fast else (2,2)
    top,step=200,170
    def word_times(c):
        return c.word_times if len(c.word_times)==len(c.text.split()) else ()
    def row_text(c,sung=None,base=62):
        parts=textwrap.wrap(c.text,width=48 if fast else 52,break_long_words=False,break_on_hyphens=False) or ['']
        fs=min(base,max(1,int(143/max(1,len(parts)))),max(1,int(1580/(max(1,max(map(len,parts)))*.82))))
        if sung is None: return r'\N'.join(ass_text(x) for x in parts),fs
        rows=[]; n=0
        for part in parts:
            words=[]
            for word in part.split():
                color='&H58E8FF&' if n<sung else '&HFFFFFF&'
                words.append(r'{\1c'+color+'}'+ass_text(word))
                n+=1
            rows.append(' '.join(words))
        return r'\N'.join(rows),fs
    def event(start,end,j,active,y):
        if end-start<.009: return
        c=cues[j]
        current=j==active and not (c.end_known and start>=c.end)
        overlap=j==active-1 and c.end_known and start<c.end and start>=c.start
        wt=word_times(c) if current or overlap else ()
        sung=sum(1 for a,b in wt if a<=start+.005) if wt else None
        text,fs=row_text(c,sung,64 if current else 57 if fast else 59)
        if current or overlap: color,alpha='&H58E8FF&','&H00&'
        elif j>=active: color,alpha='&HFFFFFF&','&H00&'
        elif j==active-1: color,alpha='&HFFFFFF&','&H00&'
        else: color,alpha='&HFFFFFF&','&H58&'
        tags=rf'{{\an5\pos(960,{y})\clip(70,115,1850,1010)\fs{fs}\1c{color}\1a{alpha}}}'
        lines.append(f'Dialogue: 1,{ass_time(start)},{ass_time(end)},Lyrics,,0,0,0,,{tags}{text}')
    def visible(start,end,active):
        if end-start<.009: return
        for j in range(max(0,active-before),min(len(cues),active+after+1)):
            y=top+(j-active+before)*step
            event(start,end,j,active,y)
    def pause_indicator(a,b):
        tags=r'{\an5\pos(960,63)\fs60\1c&H58E8FF&\1a&H00&}'
        for begin,finish,number in countdown_intervals(a,b):
            lines.append(f'Dialogue: 2,{ass_time(begin)},{ass_time(finish)},Lyrics,,0,0,0,,{tags}Próximo verso em {number} s')
    finish=max(times[-1]+.02,duration or max(cues[-1].end+3,times[-1]+6))
    if fast:
        # A translucent dark panel behind the lyrics improves contrast on busy AMVs.
        tags=r'{\an7\pos(0,0)\bord0\shad0\1c&H101010&\1a&H88&\p1}'
        lines.append(f'Dialogue: 0,{ass_time(0)},{ass_time(finish)},Lyrics,,0,0,0,,{tags}m 55 110 l 1865 110 1865 975 55 975')
    if times[0]>0:
        # Before singing starts, show the first verses in their normal reading positions.
        for j in range(min(len(cues),after+1)):
            event(0,times[0],j,-1,top+(j+before)*step)
        if cues[0].start_known: pause_indicator(0,cues[0].start)
    for i,start in enumerate(times):
        if start>=finish: break
        c=cues[i]
        end=min(finish,times[i+1]) if i+1<len(times) else finish
        # The source controls the highlight. Keep overlapping, explicitly timed
        # previous verses highlighted until their real end; otherwise keep them white.
        points={start,end}
        for item in cues[max(0,i-1):i+1]:
            if item.end_known and start<item.end<end: points.add(item.end)
            points.update(a for a,b in word_times(item) if start<a<end)
        points=sorted(points)
        for a,b in zip(points,points[1:]): visible(a,b,i)
        if i+1<len(cues) and c.end_known and cues[i+1].start_known:
            # Never announce a pause while another explicitly timed verse is still sung.
            known_end=max(item.end for item in cues[:i+1] if item.end_known)
            if start<=c.end and times[i+1]<=finish:
                pause_indicator(max(start,known_end),times[i+1])
    path.write_text(header+'\n'.join(lines)+'\n',encoding='utf-8-sig')

AMV_MODE='AMV (anime)'
AMV_ROMANCE='AMV (romântico)'
AMV_ACTION='AMV (ação)'
AMV_PARTY='AMV (festa/dança)'
AMV_MODES=(AMV_MODE,AMV_ROMANCE,AMV_ACTION,AMV_PARTY)
SENSUAL_MODE='Sensual (vídeos)'
BACKGROUND_MODES=('Estático','Inteligente (fotos)','Inteligente (animação)','Inteligente (misto)',*AMV_MODES,SENSUAL_MODE)
BACKGROUND_ROOT=ROOT/'fundos'
THEMES={
    'amor':'amor amar coracao beijo beijar carinho paixao flores love heart kiss romance',
    'tristeza':'triste tristeza chorar lagrimas saudade solidao sozinho adeus dor lonely tears sad',
    'chuva':'chuva chover tempestade chuva rain storm umbrella',
    'noite':'noite lua estrelas estrela escuro night moon stars midnight',
    'estrada':'estrada caminho viajar viagem trem carro road travel train',
    'sonho':'sonho sonhos fantasia heroi princesa castelo cavalo rei rainha magia dream castle magic',
    'infancia':'infancia crianca menino menina brincar brinquedo brincadeira childhood child kite',
    'cidade':'cidade rua avenida predio janela luzes city street town',
    'natureza':'natureza floresta arvore campo montanha jardim sol flor forest mountain garden',
    'mar':'mar oceano onda ondas praia barco areia sea ocean beach waves',
    'festa':'festa danca dancar alegria feliz carnaval party dance happy',
    'acao':'luta lutar batalha combate guerreiro guerra poder forca vencer inimigo ataque espada coragem fight battle warrior power victory sword',
    'abstrato':''
}
PHOTO_EXT={'.jpg','.jpeg','.png','.webp','.bmp'}
VIDEO_EXT={'.mp4','.mov','.webm','.mkv'}

def prepare_background_library():
    for theme in THEMES:
        (BACKGROUND_ROOT/theme).mkdir(parents=True,exist_ok=True)

def prepare_sensual_library(root):
    folder=Path(root)/'sensual_adultos'
    folder.mkdir(parents=True,exist_ok=True)
    return folder


def import_sensual_photos(sources,library,log):
    """Import user-selected non-explicit adult images from ZIPs, locally only."""
    import zipfile
    root=Path(library) if library else BACKGROUND_ROOT
    store=prepare_sensual_library(root)
    if store.is_symlink() or not store.resolve().is_relative_to(root.resolve()):
        raise ValueError('Destino de fotos inválido.')
    counts={'added':0,'duplicate':0,'skipped':0}
    limit=32*1024**2
    for src in map(Path,sources):
        try:
            with zipfile.ZipFile(src) as z:
                budget=0
                for item in z.infolist():
                    if item.is_dir() or item.flag_bits&1: continue
                    parts=item.filename.replace('\\','/').split('/')
                    if any(p in ('','..','.') for p in parts) or any(':' in p for p in parts): continue
                    if (item.external_attr>>16)&0o170000==0o120000: continue
                    ext=Path(parts[-1]).suffix.lower()
                    if ext not in PHOTO_EXT: continue
                    if not 0<item.file_size<=limit or budget+item.file_size>4*1024**3:
                        counts['skipped']+=1; continue
                    budget+=item.file_size
                    temp=store/('.import_'+uuid.uuid4().hex+'.tmp')
                    try:
                        with z.open(item) as f: raw=f.read(limit+1)
                        if len(raw)!=item.file_size: raise ValueError('Tamanho inválido.')
                        valid=(ext in ('.jpg','.jpeg') and raw.startswith(b'\xff\xd8') or
                               ext=='.png' and raw.startswith(b'\x89PNG\r\n\x1a\n') or
                               ext=='.webp' and raw[:4]==b'RIFF' and raw[8:12]==b'WEBP' or
                               ext=='.bmp' and raw.startswith(b'BM'))
                        if not valid: raise ValueError('Formato inválido.')
                        sha=hashlib.sha256(raw).hexdigest()
                        dest=store/(sha+('.jpg' if ext=='.jpeg' else ext))
                        if dest.is_symlink(): raise ValueError('Destino inválido.')
                        if dest.is_file():
                            if file_digest(dest)!=sha: raise ValueError('Arquivo existente divergente.')
                            counts['duplicate']+=1; continue
                        temp.write_bytes(raw)
                        os.replace(temp,dest)
                        counts['added']+=1
                    except Exception as exc:
                        counts['skipped']+=1
                        log('Foto ZIP ignorada: '+str(exc)[:100])
                    finally: temp.unlink(missing_ok=True)
        except (OSError,zipfile.BadZipFile) as exc: log('ZIP inválido: '+str(exc)[:100])
    log(f"Fotos ZIP: {counts['added']} novas, {counts['duplicate']} repetidas, {counts['skipped']} ignoradas.")
    return counts


def theme_for(text):
    words=norm(text).split()
    if not words: return 'abstrato'
    scores={name:sum(words.count(w) for w in keys.split()) for name,keys in THEMES.items()}
    theme=max(scores,key=scores.get)
    return theme if scores[theme]>0 else 'abstrato'

def background_scenes(cues,duration):
    # Scenes follow lyric sections, not individual words. A minimum duration
    # avoids rapid flashing, and a maximum gives long sections some movement.
    total=max(1,math.ceil(duration*24))
    step=5*24
    scenes=[]
    for start in range(0,total,step):
        end=min(total,start+step)
        a,b=start/24,end/24
        text=' '.join(c.text for c in cues if c.start<b and c.end>a)
        theme=theme_for(text)
        if theme=='abstrato' and scenes and text.strip(): theme=scenes[-1][2]
        scenes.append((start,end,theme))
    return scenes

def illustrated_background(path,theme,seed):
    """Original, locally generated landscape illustration, not a stock photo."""
    import numpy as np
    rng=np.random.default_rng(seed)
    w,h=640,360
    yy,xx=np.mgrid[0:h,0:w]
    x=xx/w; y=yy/h
    palettes={
      'amor':((73,34,81),(223,108,116),(47,30,66)),
      'tristeza':((27,40,65),(92,119,145),(30,45,62)),
      'chuva':((24,47,63),(86,112,123),(29,52,66)),
      'noite':((12,20,48),(61,65,112),(13,26,52)),
      'estrada':((55,58,87),(231,153,100),(52,59,68)),
      'sonho':((55,33,105),(157,128,203),(45,38,95)),
      'infancia':((57,116,150),(240,190,135),(51,101,82)),
      'cidade':((37,45,81),(172,102,125),(25,32,55)),
      'natureza':((42,92,111),(160,193,142),(29,81,62)),
      'mar':((36,80,132),(141,195,198),(24,75,115)),
      'festa':((59,28,102),(185,83,151),(48,27,83)),
      'abstrato':((22,40,74),(85,105,155),(25,41,69))
    }
    top,bottom,ground=palettes.get(theme,palettes['abstrato'])
    im=np.asarray(top,dtype=float)[None,None,:]*(1-y[...,None])+np.asarray(bottom,dtype=float)[None,None,:]*y[...,None]
    def paint(mask,color,alpha=1.0):
        im[mask]=im[mask]*(1-alpha)+np.asarray(color)*alpha
    def ellipse(cx,cy,rx,ry,color,alpha=1):
        paint(((x-cx)/rx)**2+((y-cy)/ry)**2<=1,color,alpha)
    def rect(l,t,r,b,color,alpha=1):
        paint((x>=l)&(x<=r)&(y>=t)&(y<=b),color,alpha)
    if theme in ('noite','sonho','tristeza','cidade','abstrato','festa'):
        for _ in range(75):
            ellipse(rng.uniform(.02,.98),rng.uniform(.02,.62),.0018,.0032,(245,231,207),rng.uniform(.2,.8))
    if theme!='chuva':
        ellipse(.77,.23,.09,.16,(247,216,172),.12)
        ellipse(.77,.23,.063,.112,(255,226,183),.88)
    if theme=='mar':
        paint(y>.62,ground)
        for i in range(9):
            level=.65+i*.036
            paint(abs(y-level-.006*np.sin(x*25+i*1.6))<.0026,(158,208,215),.45)
        for i in range(6):
            rect(.68-i*.013,.63+i*.025,.86+i*.013,.635+i*.025,(251,199,151),.23)
    elif theme=='cidade':
        paint(y>.76,ground)
        for i in range(17):
            left=i/17; width=.049; high=rng.uniform(.39,.75)
            rect(left,high,left+width,.92,ground)
            for py in np.arange(high+.035,.89,.048):
                for px in (left+.011,left+.029):
                    if rng.random()>.43: rect(px,py,px+.009,py+.016,(235,180,111),.68)
    else:
        for i in range(3):
            ridge=.64+i*.11+.047*np.sin(x*(9+i*3)+i+seed%9)+.028*np.cos(x*(17+i*2))
            color=tuple(min(255,int(v+(2-i)*20)) for v in ground)
            paint(y>ridge,color)
        if theme=='estrada':
            spread=.025+(y-.61)*.83
            paint((y>.61)&(abs(x-.5)<spread),(61,60,74))
            paint((y>.63)&(abs(x-.5)<.004+y*.002)&((np.floor((y-.61)*18)%2)==0),(241,196,121),.8)
        elif theme in ('natureza','infancia','sonho','tristeza'):
            for tx in (.07,.15,.87,.94):
                height=rng.uniform(.13,.25)
                rect(tx-.006,.82-height,tx+.006,.93,ground)
                paint((y>.82-height)&(y<.85)&(abs(x-tx)<(y-(.82-height))*.29),tuple(max(0,v-8) for v in ground))
            if theme=='infancia':
                kx,ky=.34,.28
                paint(abs(x-kx)/.055+abs(y-ky)/.105<1,(244,161,96),.9)
                paint((y>ky+.09)&(y<.65)&(abs(x-kx-.016*np.sin(y*18))<.0017),(249,224,190),.8)
            if theme=='sonho':
                for tx,tw,th in ((.23,.055,.20),(.31,.09,.30),(.43,.055,.19)):
                    rect(tx,.76-th,tx+tw,.79,(54,44,92))
                    paint((y>.70-th)&(y<.76-th)&(abs(x-tx-tw/2)<(y-(.70-th))*tw/.12),(54,44,92))
        if theme=='amor':
            for cx,cy,scale in ((.22,.30,.065),(.39,.19,.035),(.13,.48,.025)):
                u=(x-cx)/scale; v=-(y-cy)/(scale*1.65)
                paint((u*u+v*v-1)**3-u*u*v*v*v<=0,(248,161,165),.58)
    if theme=='chuva':
        for _ in range(95):
            rx,ry=rng.uniform(-.1,1.1),rng.uniform(0,1)
            paint((y>=ry)&(y<ry+.07)&(abs(x-rx+.15*(y-ry))<.0014),(177,207,222),.4)
    if theme=='festa':
        for _ in range(42):
            ellipse(rng.uniform(0,1),rng.uniform(0,1),.012,.022,tuple(rng.integers(120,250,3)),.25)
    vignette=1-.30*np.minimum(1,((x-.5)**2+(y-.5)**2)*2)
    im=np.clip(im*vignette[...,None],0,255).astype('uint8')
    path.write_bytes(f'P6\n{w} {h}\n255\n'.encode('ascii')+im.tobytes())

# Generic, curated visual searches; never send song titles or lyrics to Commons.
PHOTO_SEARCHES={
    'amor':('roses soft light','sunset landscape','flower closeup'),
    'tristeza':('misty lake landscape','fog forest','empty beach'),
    'chuva':('rain drops window','rainy city street','storm clouds landscape'),
    'noite':('milky way night sky','moon clouds','night mountain landscape'),
    'estrada':('winding road landscape','railway landscape','desert highway'),
    'sonho':('castle landscape','nebula space','misty mountain landscape'),
    'infancia':('meadow wildflowers','kite sky','sunlit park landscape'),
    'cidade':('city skyline twilight','city street night','urban architecture'),
    'natureza':('forest sunlight','mountain lake landscape','waterfall forest'),
    'mar':('ocean waves coast','rocky coastline','sunset ocean'),
    'festa':('fireworks night sky','city lights bokeh','concert stage lights'),
    'abstrato':('nebula space','aurora night sky','mountain fog landscape')
}
COMMONS_CACHE=ROOT/'fundos'/'.commons_cache'
COMMONS_AGENT='KuroLyrics/2.4 (https://github.com/kurofunways-cpu/Kuro-Lyrics)'

def commons_photos(query,log,anime=False):
    """Only CC0 / explicitly public-domain photographs; no account or API key."""
    params={'action':'query','format':'json','formatversion':'2','generator':'search',
            'gsrnamespace':'6','gsrlimit':'35','gsrsearch':query+' filetype:bitmap',
            'prop':'imageinfo','iiprop':'url|size|mime|extmetadata',
            'iiurlwidth':'1280','iiextmetadatafilter':'LicenseShortName|License|UsageTerms|Restrictions|Artist|Credit|AttributionRequired'}
    req=Request('https://commons.wikimedia.org/w/api.php?'+urlencode(params),
                headers={'User-Agent':COMMONS_AGENT,'Accept':'application/json'})
    with urlopen(req,timeout=10) as response:
        payload=json.loads(response.read(5_000_000))
    results=[]
    for page in payload.get('query',{}).get('pages',[]):
        info=(page.get('imageinfo') or [{}])[0]
        meta=info.get('extmetadata',{})
        def val(key): return str(meta.get(key,{}).get('value','')).strip()
        license_name=val('LicenseShortName').casefold()
        license_id=val('License').casefold()
        if license_name not in ('cc0','cc0 1.0','public domain','public domain mark','public domain mark 1.0') and license_id not in ('cc-zero','pd','cc-pd-mark'): continue
        if val('Restrictions') or val('AttributionRequired').casefold()=='true': continue
        if info.get('mime') not in (('image/jpeg','image/png','image/webp') if anime else ('image/jpeg',)): continue
        width,height=info.get('width',0),info.get('height',0)
        if width<1000 or height<600 or not 1.25<=width/max(1,height)<=3.3: continue
        title=str(page.get('title',''))
        if re.search(r'\b(map|diagram|logo|flag|poster|chart|screenshot|coat of arms|nude|nsfw|hentai|ecchi|porn|sexual)\b',title,re.I): continue
        if not anime and re.search(r'\b(drawing|illustration)\b',title,re.I): continue
        if anime and not re.search(r'anime|manga|fantastic background illustration|scenic valley',title,re.I): continue
        url=info.get('thumburl') or info.get('url')
        if not isinstance(url,str) or not url.startswith(('https://upload.wikimedia.org/','https://thumb.wikimedia.org/')): continue
        source=info.get('descriptionurl')
        if not isinstance(source,str) or not source.startswith('https://commons.wikimedia.org/'): continue
        results.append({'id':str(page.get('pageid',title)),'url':url,'source':source,
                        'title':title,'artist':val('Artist') or val('Credit'),'license':val('LicenseShortName') or val('License')})
    return results

def cached_commons_photo(row):
    key=hashlib.sha256(row['url'].encode()).hexdigest()[:32]
    COMMONS_CACHE.mkdir(parents=True,exist_ok=True)
    for ext in ('.jpg','.png','.webp'):
        path=COMMONS_CACHE/(key+ext)
        if path.is_file() and path.stat().st_size>1024: return path
    req=Request(row['url'],headers={'User-Agent':COMMONS_AGENT,'Accept':'image/jpeg,image/png,image/webp'})
    with urlopen(req,timeout=12) as response:
        raw=response.read(12_000_001)
    if not 1024<len(raw)<=12_000_000: raise ValueError('Imagem inválida.')
    ext='.jpg' if raw[:2]==b'\xff\xd8' else '.png' if raw.startswith(b'\x89PNG\r\n\x1a\n') else '.webp' if raw[:4]==b'RIFF' and raw[8:12]==b'WEBP' else ''
    if not ext: raise ValueError('Formato de imagem inválido.')
    path=COMMONS_CACHE/(key+ext)
    temp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        temp.write_bytes(raw); os.replace(temp,path)
    finally: temp.unlink(missing_ok=True)
    return path

def cinematic_background(path,theme,seed):
    """Textured cinematic abstract fallback, not a photograph or AI image."""
    import numpy as np
    rng=np.random.default_rng(seed)
    h,w=540,960
    y,x=np.mgrid[0:h,0:w].astype(np.float32)
    x/=w; y/=h
    palettes={
      'amor':((31,20,29),(134,52,48),(231,155,100)),
      'tristeza':((12,24,32),(48,77,91),(126,152,166)),
      'chuva':((9,24,36),(38,73,91),(125,174,187)),
      'noite':((9,13,31),(36,48,82),(109,139,193)),
      'estrada':((21,22,29),(101,66,50),(235,161,96)),
      'sonho':((15,18,40),(77,50,112),(185,137,203)),
      'infancia':((26,42,45),(83,113,88),(219,176,112)),
      'cidade':((12,19,29),(49,60,79),(225,135,81)),
      'natureza':((12,32,28),(45,93,76),(160,188,128)),
      'mar':((9,28,44),(29,85,113),(113,181,192)),
      'festa':((21,14,39),(88,43,99),(229,138,178)),
      'abstrato':((13,20,33),(45,68,95),(145,176,203))}
    dark,mid,light=[np.asarray(c,dtype=np.float32) for c in palettes.get(theme,palettes['abstrato'])]
    cx,cy=rng.uniform(.1,.9),rng.uniform(.12,.88)
    dx,dy=(x-cx)*1.6,y-cy
    glow=np.exp(-(dx*dx+dy*dy)*rng.uniform(4,12))
    n=np.zeros((h,w),np.float32)
    for k in range(10):
        angle=rng.uniform(0,6.283); freq=rng.uniform(3,28)
        n+=np.sin((x*np.cos(angle)+y*np.sin(angle))*freq+rng.uniform(0,6.283))/(k+2)
    n=(n-n.min())/max(.001,n.max()-n.min())
    base=np.clip(.15+.65*glow+.23*n,0,1)
    im=dark[None,None,:]+base[...,None]*(mid-dark)[None,None,:]
    style=seed%4
    if style==0:
        # Soft, out-of-focus light bokeh.
        for _ in range(25):
            a,b=rng.uniform(0,1,2); radius=rng.uniform(.008,.065)
            halo=np.exp(-(((x-a)*1.6)**2+(y-b)**2)/(radius*radius))
            im+=halo[...,None]*light[None,None,:]*rng.uniform(.07,.22)
    elif style==1:
        # Layered atmospheric horizons, without flat cartoon silhouettes.
        for i in range(5):
            ridge=.46+i*.11+.08*np.sin(x*(5+i*2)+seed+i)+.025*np.sin(x*(16+i*3)+i)
            opacity=np.clip((y-ridge)*12,0,1)*.34
            im=im*(1-opacity[...,None])+dark[None,None,:]*opacity[...,None]
        im+=np.exp(-((y-.48)**2)*100)[...,None]*glow[...,None]*light*.18
    elif style==2:
        # Long-exposure-like streaks and flowing light.
        for i in range(7):
            curve=.14+i*.11+.12*np.sin(x*5+seed+i*.3)
            band=np.exp(-((y-curve)**2)*rng.uniform(120,500))
            im+=band[...,None]*light*rng.uniform(.035,.12)
    else:
        # Fine luminous particles in a textured haze.
        for _ in range(30):
            a,b=rng.uniform(0,1,2); radius=rng.uniform(.002,.016)
            spot=np.exp(-(((x-a)*1.6)**2+(y-b)**2)/(radius*radius))
            im+=spot[...,None]*light*rng.uniform(.13,.5)
    im+=rng.normal(0,1.9,(h,w,1))
    vignette=1-.42*np.clip(((x-.5)*1.5)**2+(y-.5)**2,0,1)
    im=np.clip(im*vignette[...,None],0,255).astype('uint8')
    path.write_bytes(f'P6\n{w} {h}\n255\n'.encode('ascii')+im.tobytes())

AMV_OPEN_SOURCE='https://commons.wikimedia.org/wiki/File:Sol_Levante.webm'
AMV_LICENSE='https://creativecommons.org/licenses/by/4.0/'
AMV_CREDIT='Sol Levante — Netflix / Production I.G / Akira Saitoh; encode: Alexis Lours. CC BY 4.0. Trechos editados, sem áudio original. '+AMV_OPEN_SOURCE+' '+AMV_LICENSE
AMV_ART_SEARCHES={
    'amor':('anime illustration sunset','anime illustration flowers'),
    'tristeza':('anime landscape rain','anime landscape mist'),
    'chuva':('anime illustration rain','anime night city illustration'),
    'noite':('anime landscape night','anime starry sky illustration'),
    'estrada':('anime landscape road','anime scenery railway'),
    'sonho':('anime fantasy landscape','fantastic background illustration Stable Diffusion'),
    'infancia':('anime landscape meadow','anime illustration summer'),
    'cidade':('anime landscape city','anime night city illustration'),
    'natureza':('anime landscape forest','scenic valley anime'),
    'mar':('anime landscape ocean','anime illustration sea'),
    'festa':('anime illustration fireworks','anime city lights'),
    'acao':('anime fantasy warrior illustration','anime action landscape illustration'),
    'abstrato':('anime landscape illustration','fantastic background illustration Stable Diffusion')
}

def prepare_amv_library(root):
    root=Path(root)/'anime'
    for theme in (*THEMES,'romance','importados'): (root/theme).mkdir(parents=True,exist_ok=True)
    return root

def anime_clip_info(path,temp):
    """Measure visible movement and duration; no semantic character recognition."""
    import numpy as np
    _,duration=audio_details(path)
    if not duration or not math.isfinite(duration) or duration<.5:
        raise ValueError('Clipe muito curto ou sem duração.')
    raw=temp/'clip_motion.gray'
    try:
        # Sample at most 18 seconds at low resolution, without loading the clip in RAM.
        start=max(0,(duration-18)/2)
        run_ffmpeg(['-ss',str(start),'-i',path,'-map','0:v:0','-an','-sn',
                    '-t','18','-vf','fps=3,scale=96:54,format=gray','-f','rawvideo',raw])
        data=np.fromfile(raw,dtype=np.uint8)
        frames=data[:len(data)//5184*5184].reshape(-1,5184).astype(np.int16)
        if len(frames)<2: raise ValueError('Poucos quadros de vídeo.')
        motion=float(np.mean(np.abs(np.diff(frames,axis=0))))
        return {'motion':round(motion,3),'duration':round(duration,3)}
    finally:
        raw.unlink(missing_ok=True)

def anime_index_path(root):
    return Path(root)/'importados'/'.kuro_clips.json'

def read_anime_index(root):
    try:
        data=json.loads(anime_index_path(root).read_text(encoding='utf-8'))
        return data if isinstance(data,dict) else {}
    except (OSError,ValueError): return {}

def save_anime_index(root,data):
    path=anime_index_path(root)
    path.parent.mkdir(parents=True,exist_ok=True)
    tmp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        tmp.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
        os.replace(tmp,path)
    finally: tmp.unlink(missing_ok=True)

def import_anime_clips(sources,library,log):
    """Import ZIPs or folders without trusting archive paths or deleting originals."""
    import zipfile
    root=prepare_amv_library(Path(library) if library else BACKGROUND_ROOT)
    store=root/'importados'
    index=read_anime_index(root)
    known={row.get('sha256') for rel,row in index.items()
           if isinstance(row,dict) and (store/rel).is_file() and (store/rel).resolve().is_relative_to(store.resolve())}
    counts={'added':0,'duplicate':0,'skipped':0}
    max_clip=512*1024*1024
    def clean_part(value):
        return re.sub(r'[^\w .-]+','_',str(value),flags=re.UNICODE).strip(' .')[:55] or 'Clipes'
    def add(stream,name,group,size,temp,source_parts=()):
        if not 0<size<=max_clip:
            counts['skipped']+=1; return
        ext=Path(name).suffix.lower()
        if ext not in VIDEO_EXT: return
        work=temp/('import_'+uuid.uuid4().hex+ext)
        try:
            digest=hashlib.sha256(); total=0
            with work.open('wb') as out:
                while True:
                    chunk=stream.read(1024*1024)
                    if not chunk: break
                    total+=len(chunk)
                    if total>max_clip or total>size: raise ValueError('Tamanho do clipe inválido.')
                    digest.update(chunk); out.write(chunk)
            if total!=size: raise ValueError('Clipe incompleto.')
            sha=digest.hexdigest()
            if sha in known:
                counts['duplicate']+=1; return
            info=anime_clip_info(work,temp)
            folder=store/('anime_'+clean_part(group))
            folder.mkdir(parents=True,exist_ok=True)
            if not folder.resolve().is_relative_to(store.resolve()):
                raise ValueError('Pasta de destino inválida.')
            dest=folder/(clean_part(Path(name).stem)+'_'+sha[:16]+ext)
            if dest.exists() and file_digest(dest)!=sha:
                dest=folder/(sha+ext)
            shutil.copyfile(work,dest)
            rel=dest.relative_to(store).as_posix()
            index[rel]={**info,'sha256':sha,'anime':group[:150],'source_parts':[str(v)[:180] for v in source_parts[:30]]}
            save_anime_index(root,index)
            known.add(sha); counts['added']+=1
            log(f"Clipe {counts['added']}: {group} | {info['duration']:.1f}s | movimento {info['motion']:.1f}")
        except Exception as exc:
            counts['skipped']+=1
            log('Clipe ignorado: '+str(name)[:80]+' — '+str(exc)[:100])
        finally: work.unlink(missing_ok=True)
    with tempfile.TemporaryDirectory(prefix='kuro_import_') as folder:
        temp=Path(folder)
        for src in map(Path,sources):
            if src.is_dir():
                # Do not import the destination into itself, or traverse symlinks.
                if store.resolve().is_relative_to(src.resolve()):
                    log('Escolha uma pasta de clipes fora da biblioteca de destino.'); continue
                for path in sorted(src.rglob('*')):
                    if not path.is_file() or path.is_symlink() or path.suffix.lower() not in VIDEO_EXT: continue
                    if not path.resolve().is_relative_to(src.resolve()): continue
                    try:
                        rel=path.relative_to(src)
                        group=rel.parts[0] if len(rel.parts)>1 else src.name
                        with path.open('rb') as f: add(f,path.name,group,path.stat().st_size,temp,[src.name,*rel.parts[:-1]])
                    except OSError as exc: log('Arquivo ignorado: '+str(exc)[:100])
            elif src.suffix.lower()=='.zip':
                try:
                    with zipfile.ZipFile(src) as z:
                        budget=0
                        for item in z.infolist():
                            if item.is_dir() or item.flag_bits&1: continue
                            parts=item.filename.replace('\\','/').split('/')
                            if any(p in ('','..','.') for p in parts) or ':' in parts[0]: continue
                            if Path(parts[-1]).suffix.lower() not in VIDEO_EXT: continue
                            if item.file_size>max_clip or budget+item.file_size>20*1024**3:
                                counts['skipped']+=1; continue
                            budget+=item.file_size
                            group=parts[-2] if len(parts)>1 else src.stem
                            try:
                                with z.open(item) as f: add(f,parts[-1],group,item.file_size,temp,[src.stem,*parts[:-1]])
                            except Exception as exc: log('Entrada ZIP ignorada: '+str(exc)[:100])
                except (OSError,zipfile.BadZipFile) as exc: log('ZIP inválido: '+str(exc)[:120])
    log(f"Importação concluída: {counts['added']} novos, {counts['duplicate']} repetidos, {counts['skipped']} ignorados.")
    return counts

def imported_anime_pool(root):
    root=Path(root).resolve()
    store=root/'importados'
    result=[]; found=set()
    for rel,info in read_anime_index(root).items():
        if not isinstance(info,dict): continue
        path=store/rel
        try:
            motion=float(info['motion']); duration=float(info['duration'])
            path=path.resolve()
            if path.is_file() and path.is_relative_to(store.resolve()) and path.suffix.lower() in VIDEO_EXT and math.isfinite(motion) and math.isfinite(duration) and duration>=.5 and path not in found:
                result.append((path,motion,duration,str(info.get('anime','')))); found.add(path)
        except (OSError,ValueError,TypeError,KeyError): continue
    # Include clips copied/extracted manually, even if they are not in the
    # import index. No expensive decoding of the whole library per render.
    for folder,dirs,files in os.walk(root,followlinks=False):
        dirs[:]=[d for d in dirs if not d.startswith('.') and not (Path(folder)/d).is_symlink()]
        for name in files:
            path=Path(folder)/name
            if path.suffix.lower() not in VIDEO_EXT or path.is_symlink(): continue
            try:
                path=path.resolve()
                if path in found or not path.is_relative_to(root) or not path.is_file(): continue
                group=path.parent.name if path.parent!=root else 'Variados'
                result.append((path,None,None,group)); found.add(path)
            except OSError: continue
    return result

def anime_usage_path(root):
    return Path(root)/'.kuro_usage.json'

def read_anime_usage(root):
    try:
        data=json.loads(anime_usage_path(root).read_text(encoding='utf-8'))
        return {k:v for k,v in data.items() if isinstance(k,str) and type(v) is int and v>=0} if isinstance(data,dict) else {}
    except (OSError,ValueError): return {}

def save_anime_usage(root,usage):
    path=anime_usage_path(root)
    tmp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        tmp.write_text(json.dumps(usage,ensure_ascii=False),encoding='utf-8')
        os.replace(tmp,path)
    finally: tmp.unlink(missing_ok=True)

AMV_VISUAL_MODEL='openai/clip-vit-base-patch32'
AMV_VISUAL_VERSION=1
AMV_VISUAL_PROMPTS={
    'luta':'an anime scene of characters fighting in a battle with punches or swords',
    'impacto':'an anime action scene with an explosion or magical energy attack',
    'corrida':'an anime character running or chasing someone',
    'beijo':'an anime romantic scene of two characters kissing',
    'abraco':'an anime romantic couple embracing or holding hands',
    'casal':'an anime romantic couple sharing a tender moment together',
    'tristeza':'an anime character crying or looking deeply sad',
    'paisagem':'a peaceful anime landscape or sunset without close up characters',
    'calmo':'an anime scene of quiet conversation or a calm character',
    'outro':'an ordinary anime scene with no clear action or romance',
}
AMV_BASE_KEYS=tuple(AMV_VISUAL_PROMPTS)
AMV_PARTY_PROMPTS={
    'danca':'an anime scene of fully clothed people dancing to music, upbeat dance choreography',
    'festa':'an anime scene of a lively music party, colorful dance floor or concert crowd',
    'palco':'an anime scene of musicians or dancers performing on a stage with colorful lights',
    'nao_festa':'an ordinary anime scene without dancing, a party or music performance',
    'conflito':'an anime scene of fighting, violence or distressed characters',
}
AMV_VISUAL_PROMPTS.update(AMV_PARTY_PROMPTS)

def amv_has_party_scores(scores):
    return all(k in scores for k in AMV_PARTY_PROMPTS)

def amv_split_probabilities(logits,average=False):
    # Separate softmax groups so adding dance labels does not dilute existing affinities.
    base=logits[...,:len(AMV_BASE_KEYS)].softmax(dim=-1)
    party=logits[...,len(AMV_BASE_KEYS):].softmax(dim=-1)
    if average: return base.mean(dim=0).tolist()+party.mean(dim=0).tolist()
    return base[0].tolist()+party[0].tolist()


def amv_visual_signature(path):
    stat=path.stat()
    return [stat.st_size,stat.st_mtime_ns]


def read_amv_visual(root):
    try:
        data=json.loads((root/'.kuro_visual.json').read_text(encoding='utf-8'))
        if data.get('version')==AMV_VISUAL_VERSION and data.get('model')==AMV_VISUAL_MODEL and isinstance(data.get('clips'),dict):
            return data['clips']
    except (OSError,ValueError,AttributeError): pass
    return {}


def save_amv_visual(root,entries):
    path=root/'.kuro_visual.json'
    tmp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        tmp.write_text(json.dumps({'version':AMV_VISUAL_VERSION,'model':AMV_VISUAL_MODEL,'clips':entries},ensure_ascii=False),encoding='utf-8')
        os.replace(tmp,path)
    finally: tmp.unlink(missing_ok=True)


def amv_visual_entries(root,pool):
    entries=read_amv_visual(root); valid={}
    for path,_,_,_ in pool:
        try:
            row=entries.get(path.relative_to(root).as_posix(),{})
            if row.get('signature')==amv_visual_signature(path):
                scores=row.get('scores',{})
                if isinstance(scores,dict):
                    valid[path]={k:float(v) for k,v in scores.items() if k in AMV_VISUAL_PROMPTS and isinstance(v,(int,float)) and math.isfinite(v) and 0<=v<=1}
        except (OSError,ValueError,AttributeError,TypeError): continue
    return valid


def classify_anime_library(library,log=print):
    """Explicit, incremental offline image classification after model download."""
    import sys
    root=prepare_amv_library(Path(library) if library else BACKGROUND_ROOT).resolve()
    pool=imported_anime_pool(root)
    if not pool:
        log('Nenhum clipe local para analisar.'); return
    entries=read_amv_visual(root)
    valid=amv_visual_entries(root,pool)
    pending=[row for row in pool if not amv_has_party_scores(valid.get(row[0],{}))]
    log(f'IA visual: {len(valid)} clipes em cache, {len(pending)} novos ou com categorias de festa pendentes.')
    if not pending: return
    try:
        import torch
        from PIL import Image
        from transformers import CLIPModel,CLIPProcessor
    except ImportError:
        log('Instalando IA visual opcional (PyTorch CPU, Transformers e Pillow). Pode ocupar vários GB.')
        kwargs={'capture_output':True,'text':True,'encoding':'utf-8','errors':'replace','timeout':1800}
        if os.name=='nt': kwargs['creationflags']=subprocess.CREATE_NO_WINDOW
        # CPU wheel source avoids unnecessary CUDA packages.
        proc=subprocess.run([sys.executable,'-m','pip','install','torch>=2.6,<3','--index-url','https://download.pytorch.org/whl/cpu'],**kwargs)
        if proc.returncode: raise RuntimeError('Instalação PyTorch: '+(proc.stderr or proc.stdout)[-500:])
        proc=subprocess.run([sys.executable,'-m','pip','install','transformers>=4.50,<5','Pillow>=10'],**kwargs)
        if proc.returncode: raise RuntimeError('Instalação IA visual: '+(proc.stderr or proc.stdout)[-500:])
        # Restart avoids mixed imported module versions after pip installation.
        log('Dependências instaladas. Feche e abra o Kuro Lyrics e clique novamente em IA imagens ou IA completa.')
        return 'restart'
    log('Carregando CLIP local (primeiro uso baixa o modelo; nenhum clipe será enviado).')
    cache=str(ROOT/'modelos'/'visual')
    processor=CLIPProcessor.from_pretrained(AMV_VISUAL_MODEL,cache_dir=cache,trust_remote_code=False)
    model=CLIPModel.from_pretrained(AMV_VISUAL_MODEL,cache_dir=cache,trust_remote_code=False).eval().float()
    device=load_visual_device(model,torch,log)
    keys=list(AMV_VISUAL_PROMPTS); prompts=list(AMV_VISUAL_PROMPTS.values())
    done=0; failed=0
    with tempfile.TemporaryDirectory(prefix='kuro_visual_') as folder:
        temp=Path(folder)
        for index,(path,_,duration,_) in enumerate(pending,1):
            try:
                signature=amv_visual_signature(path)
                if duration is None: _,duration=audio_details(path)
                if not duration or not math.isfinite(duration) or duration<=0: raise ValueError('Duração indisponível.')
                images=[]
                for fraction in (.15,.38,.62,.85):
                    frame=temp/'frame.png'
                    frame.unlink(missing_ok=True)
                    run_ffmpeg(['-ss',str(max(0.,min(duration-.05,duration*fraction))),'-i',path,'-map','0:v:0','-an','-sn','-frames:v','1','-vf','scale=384:384:force_original_aspect_ratio=decrease',frame])
                    if frame.is_file():
                        with Image.open(frame) as img: images.append(img.convert('RGB'))
                if not images: raise ValueError('Sem quadros disponíveis.')
                inputs=processor(text=prompts,images=images,return_tensors='pt',padding=True)
                result,device=visual_forward(model,inputs,torch,device,log)
                probabilities=amv_split_probabilities(result.logits_per_image,average=True)
                del result
                scores={k:round(float(v),5) for k,v in zip(keys,probabilities)}
                if signature!=amv_visual_signature(path): raise ValueError('Clipe alterado durante análise.')
                if path in valid: scores.update({k:valid[path][k] for k in AMV_BASE_KEYS if k in valid[path]})
                entries[path.relative_to(root).as_posix()]={'signature':signature,'scores':scores}
                done+=1
                if done%10==0: save_amv_visual(root,entries)
                best=max(scores,key=scores.get)
                log(f'IA visual {index}/{len(pending)}: {path.name[:70]} — {best} (afinidade {scores[best]:.0%})')
            except Exception as exc:
                failed+=1
                log(f'IA visual {index}/{len(pending)}: ignorado {path.name[:60]} — {str(exc)[:100]}')
        save_amv_visual(root,entries)
    log(f'IA visual: {done} novos clipes analisados, {failed} falhas; resultados salvos para futuras AMVs.')


def local_festive_score(scores):
    """Prefer cheerful nonviolent settings; conservative heuristic on existing scores."""
    if not scores or not amv_has_party_scores(scores): return 0.
    party=sum(scores.get(k,0.) for k in ('danca','festa','palco'))
    conflict=scores.get('conflito',0.)
    negative=sum(scores.get(k,0.) for k in ('luta','impacto','tristeza'))
    if conflict>=.26 or negative>=.45: return 0.
    if party>=.40: return .55+.45*min(1.,party)
    neutral=sum(scores.get(k,0.) for k in ('calmo','paisagem'))
    if neutral>=.55 and conflict<=.12 and negative<=.20: return .35+.15*min(1.,neutral)
    return 0.


def amv_visual_affinity(scores,profile,theme=''):
    if not scores: return 0.
    if profile=='edicao_local': return local_festive_score(scores)
    if profile=='festa': return sum(scores.get(k,0.) for k in ('danca','festa','palco'))
    if profile=='acao': return sum(scores.get(k,0.) for k in ('luta','impacto','corrida'))
    if profile=='romance':
        romantic=sum(scores.get(k,0.) for k in ('beijo','abraco','casal'))
        if theme=='tristeza': romantic+=.7*scores.get('tristeza',0.)
        return min(1.,romantic)
    return 0.


AMV_VIDEO_MODEL='microsoft/xclip-base-patch32'
AMV_VIDEO_VERSION=1


def read_amv_video(root):
    try:
        data=json.loads((root/'.kuro_video_visual.json').read_text(encoding='utf-8'))
        if data.get('version')==AMV_VIDEO_VERSION and data.get('model')==AMV_VIDEO_MODEL and isinstance(data.get('clips'),dict):
            return data['clips']
    except (OSError,ValueError,AttributeError): pass
    return {}


def save_amv_video(root,entries):
    path=root/'.kuro_video_visual.json'
    tmp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        tmp.write_text(json.dumps({'version':AMV_VIDEO_VERSION,'model':AMV_VIDEO_MODEL,'clips':entries},ensure_ascii=False),encoding='utf-8')
        os.replace(tmp,path)
    finally: tmp.unlink(missing_ok=True)


def amv_video_windows(duration):
    """Cover short clips with overlapping 8s windows; sample long clips."""
    if not math.isfinite(duration) or duration<=0: return []
    span=min(8.,duration)
    count=min(12,max(1,math.ceil((duration-span)/5.)+1))
    return [(round((duration-span)*i/max(1,count-1),3),span) for i in range(count)]


def amv_video_entries(root,pool):
    entries=read_amv_video(root); valid={}
    for path,_,duration,_ in pool:
        try:
            row=entries.get(path.relative_to(root).as_posix(),{})
            if row.get('signature')!=amv_visual_signature(path): continue
            windows=[]
            for w in row.get('windows',[])[:12]:
                a,b=float(w['start']),float(w['end'])
                if not (math.isfinite(a) and math.isfinite(b) and 0<=a<b and b-a<=8.01): continue
                if duration is not None and b>duration+.05: continue
                scores={k:float(v) for k,v in w['scores'].items() if k in AMV_VISUAL_PROMPTS and isinstance(v,(int,float)) and math.isfinite(v) and 0<=v<=1}
                if all(k in scores for k in AMV_BASE_KEYS):
                    windows.append((a,b,scores))
            if windows: valid[path]=windows
        except (OSError,ValueError,AttributeError,TypeError,KeyError): continue
    return valid


def classify_anime_video_library(library,log=print):
    """Temporal X-CLIP classification, one bounded clip window at a time."""
    import sys
    root=prepare_amv_library(Path(library) if library else BACKGROUND_ROOT).resolve()
    pool=imported_anime_pool(root)
    if not pool:
        log('Nenhum clipe local para analisar.'); return
    entries=read_amv_video(root)
    valid=amv_video_entries(root,pool)
    pending=[row for row in pool if row[0] not in valid or any(not amv_has_party_scores(w[2]) for w in valid[row[0]])]
    log(f'IA de vídeo: {len(valid)} clipes em cache, {len(pending)} novos ou com categorias de festa pendentes.')
    if not pending: return
    try:
        import numpy as np
        import torch
        from transformers import XCLIPModel,AutoTokenizer
    except ImportError:
        log('Instalando dependências opcionais de IA de vídeo. Pode ocupar vários GB.')
        kwargs={'capture_output':True,'text':True,'encoding':'utf-8','errors':'replace','timeout':1800}
        if os.name=='nt': kwargs['creationflags']=subprocess.CREATE_NO_WINDOW
        proc=subprocess.run([sys.executable,'-m','pip','install','torch>=2.6,<3','--index-url','https://download.pytorch.org/whl/cpu'],**kwargs)
        if proc.returncode: raise RuntimeError('Instalação PyTorch: '+(proc.stderr or proc.stdout)[-500:])
        proc=subprocess.run([sys.executable,'-m','pip','install','transformers>=4.50,<5','Pillow>=10'],**kwargs)
        if proc.returncode: raise RuntimeError('Instalação IA de vídeo: '+(proc.stderr or proc.stdout)[-500:])
        log('Dependências instaladas. Feche e abra o Kuro Lyrics e clique novamente em IA de vídeo ou IA completa.')
        return 'restart'
    log('Carregando X-CLIP local (primeiro uso baixa o modelo; vídeos não são enviados).')
    cache=str(ROOT/'modelos'/'visual')
    tokenizer=AutoTokenizer.from_pretrained(AMV_VIDEO_MODEL,cache_dir=cache,trust_remote_code=False)
    model=XCLIPModel.from_pretrained(AMV_VIDEO_MODEL,cache_dir=cache,trust_remote_code=False).eval().float()
    device=load_visual_device(model,torch,log)
    keys=list(AMV_VISUAL_PROMPTS); prompts=list(AMV_VISUAL_PROMPTS.values())
    tokens=tokenizer(prompts,return_tensors='pt',padding=True,truncation=True,max_length=77)
    text_inputs={k:tokens[k] for k in ('input_ids','attention_mask') if k in tokens}
    # Bypass processor-version differences. FFmpeg already provides 224x224 RGB.
    # X-CLIP official preprocessor_config uses ImageNet mean/std.
    mean=torch.tensor([.485,.456,.406],dtype=torch.float32).view(1,1,3,1,1)
    std=torch.tensor([.229,.224,.225],dtype=torch.float32).view(1,1,3,1,1)
    if model.config.vision_config.num_frames!=8 or model.config.vision_config.image_size!=224:
        raise RuntimeError('Configuração X-CLIP inesperada; modelo precisa de 8 quadros 224x224.')
    import transformers
    log(f'IA de vídeo: Transformers {transformers.__version__}; entrada RGB direta 1x8x3x224x224.')
    done=0; failed=0
    with tempfile.TemporaryDirectory(prefix='kuro_video_visual_') as folder:
        raw=Path(folder)/'window.rgb'
        for index,(path,_,duration,_) in enumerate(pending,1):
            try:
                signature=amv_visual_signature(path)
                if duration is None: _,duration=audio_details(path)
                if not duration or not math.isfinite(duration) or duration<=0: raise ValueError('Duração indisponível.')
                windows=[]
                planned=amv_video_windows(duration)
                for n,(start,span) in enumerate(planned,1):
                    raw.unlink(missing_ok=True)
                    # Ordered frames from the same interval; never send media to the model host.
                    run_ffmpeg(['-ss',str(start),'-i',path,'-map','0:v:0','-an','-sn','-t',str(span),
                        '-vf',f'fps={8/span:.9f},scale=224:224:force_original_aspect_ratio=decrease,pad=224:224:(ow-iw)/2:(oh-ih)/2',
                        '-pix_fmt','rgb24','-frames:v','8','-f','rawvideo',raw])
                    data=np.fromfile(raw,dtype=np.uint8)
                    count=len(data)//(224*224*3)
                    if count<1: raise ValueError('Sem quadros disponíveis.')
                    frames=data[:count*224*224*3].reshape(count,224,224,3)
                    frames=frames[np.linspace(0,count-1,8).round().astype(int)]
                    pixels=torch.from_numpy(np.ascontiguousarray(frames)).permute(0,3,1,2).unsqueeze(0).float()/255.
                    pixels=((pixels-mean)/std).contiguous()
                    result,device=visual_forward(model,{'pixel_values':pixels,**text_inputs},torch,device,log)
                    probabilities=amv_split_probabilities(result.logits_per_video)
                    del result
                    scores={k:round(float(v),5) for k,v in zip(keys,probabilities)}
                    if len(scores)!=len(keys) or not all(math.isfinite(v) for v in scores.values()):
                        raise ValueError('Resultado visual inválido.')
                    end=round(min(duration,start+span),3)
                    old=next((v for a,b,v in valid.get(path,[]) if abs(a-start)<.001 and abs(b-end)<.001),None)
                    if old: scores.update({k:old[k] for k in AMV_BASE_KEYS if k in old})
                    windows.append({'start':start,'end':end,'scores':scores})
                    best=max(scores,key=scores.get)
                    log(f'IA de vídeo {index}/{len(pending)} | trecho {n}/{len(planned)}: {path.name[:55]} — {best}')
                if signature!=amv_visual_signature(path): raise ValueError('Clipe alterado durante análise.')
                entries[path.relative_to(root).as_posix()]={'signature':signature,'windows':windows}
                done+=1
                if done%5==0: save_amv_video(root,entries)
            except Exception as exc:
                failed+=1
                log(f'IA de vídeo {index}/{len(pending)}: ignorado {path.name[:60]} — {str(exc)[:160]}')
                # A broken model or incompatible runtime should not fail thousands of clips.
                if done==0 and failed>=3:
                    import traceback
                    log(traceback.format_exc()[-2400:])
                    log('Três falhas iniciais. Análise interrompida; classificação anterior preservada.')
                    break
        save_amv_video(root,entries)
    log(f'IA de vídeo: {done} novos clipes analisados, {failed} falhas; cache salvo.')


def classify_anime_complete(library,log=print):
    log('IA completa: etapa 1/2 — imagens.')
    try:
        if classify_anime_library(library,log)=='restart': return
    except Exception as exc:
        log('IA de imagens indisponível: '+str(exc)[:240])
    log('IA completa: etapa 2/2 — sequências de vídeo.')
    classify_anime_video_library(library,log)


def amv_video_affinity(windows,profile,theme=''):
    return max((amv_visual_affinity(scores,profile,theme) for _,_,scores in windows),default=0.)


def amv_video_offset(windows,duration,seconds,profile,theme=''):
    """Prefer a classified interval long enough for the planned shot."""
    if profile not in ('acao','romance','festa','edicao_local') or not windows: return None
    needed=seconds*(1.12 if profile=='acao' and seconds<=1.8 else .94 if profile=='romance' else 1.)
    choices=[]
    for a,b,scores in windows:
        score=amv_visual_affinity(scores,profile,theme)
        if score>=(.35 if profile=='edicao_local' else .5) and b-a>=needed-.01:
            offset=max(a,(a+b-needed)/2)
            if duration is not None and offset+needed>duration+.01: continue
            choices.append((score,offset))
    if not choices: return None
    return max(choices)[1]


def amv_clip_labels(row):
    """Use explicit filename/folder hints, not guesses about anime characters."""
    path,_,_,group=row
    words=set(norm(path.stem+' '+path.parent.name+' '+group).split())
    action=set('acao action fight fighting battle combat luta batalha combate chase pursuit corrida explosion explosions explosao attack ataque sword espada punch kick power transformation sakuga'.split())
    romance=set('romance romantic romantico romantica love amor kiss kissing beijo couple casal date dating hug hugging abraco confession confissao wedding casamento carinho'.split())
    calm=set('calm quiet peaceful slow scenery landscape sunset chuva rain paisagem sunset emotional sad crying tristeza choro'.split())
    return bool(words&action),bool(words&romance),bool(words&calm)


def amv_diversity_context(pool,root,clip_index,usage):
    """Use the same explicit identity as the credits; average usage by series."""
    identities={}; totals={}; sizes={}
    for path,_,_,group in pool:
        relative=path.relative_to(root)
        info=clip_index.get(path.relative_to(root/'importados').as_posix(),{}) if path.is_relative_to(root/'importados') else {}
        parts=info.get('source_parts',[]) if isinstance(info,dict) else []
        identity=anime_credit_identity(path,group,[*(parts if isinstance(parts,list) else []),*relative.parts[:-1]])
        series=norm(identity['anime'])
        identities[path]=(series,identity['season'],identity['episode'])
        totals[series]=totals.get(series,0)+usage.get(relative.as_posix(),0)
        sizes[series]=sizes.get(series,0)+1
    return identities,{series:totals[series]/size for series,size in sizes.items()}


def choose_imported_clip(pool,profile,seconds,used,last_anime,index,usage=None,root=None,theme='',last_path=None,visual=None,temporal=None,anime_counts=None,diversity=None):
    """Prefer appropriate scenes, then rotate among similarly suitable clips."""
    import random
    if not pool: return None
    usage=usage if usage is not None else {}
    def key(row):
        return row[0].relative_to(root).as_posix() if root else str(row[0])
    if profile=='edicao_local':
        # Filter before rotation: exhausting fresh clips must never admit unrelated scenes.
        temporal=temporal or {}
        eligible=[]
        for row in pool:
            path,_,length,_=row
            if length is not None and length<seconds: continue
            windows=[w for w in temporal.get(path,()) if w[1]-w[0]>=seconds-.01 and (length is None or w[1]<=length+.01)]
            value=amv_video_affinity(windows,profile,theme)
            if value>=.35: eligible.append((row,value))
        preferred=[row for row,value in eligible if value>=.55]
        pool=preferred or [row for row,value in eligible]
        if not pool: return None
    rows=[row for row in pool if row[0] not in used]
    if not rows: rows=list(pool)
    if len(rows)>1 and last_path is not None:
        rows=[row for row in rows if row[0]!=last_path] or rows
    # Prefer excerpts long enough to avoid visible repetitions.
    sufficient=[row for row in rows if row[2] is None or row[2]>=seconds-.05]
    if sufficient: rows=sufficient
    labels={row[0]:amv_clip_labels(row) for row in rows}
    visual=visual or {}; temporal=temporal or {}; anime_counts=anime_counts or {}
    def affinity(row):
        path=row[0]
        if profile=='edicao_local':
            return amv_video_affinity([w for w in temporal.get(path,()) if w[1]-w[0]>=seconds-.01 and (row[2] is None or w[1]<=row[2]+.01)],profile,theme)
        if path in temporal:
            needed=seconds*(1.12 if profile=='acao' and seconds<=1.8 else .94 if profile=='romance' else 1.)
            eligible=[window for window in temporal[path] if window[1]-window[0]>=needed-.01]
            video_score=amv_video_affinity(eligible,profile,theme)
            if eligible and path in visual:
                return .65*video_score+.35*amv_visual_affinity(visual[path],profile,theme)
            if eligible: return video_score
        return amv_visual_affinity(visual.get(path),profile,theme)
    identities,series_history=diversity or ({},{})
    def identity(row):
        return identities.get(row[0]) or (norm(anime_credit_identity(row[0],row[3])['anime']),None,None)
    def series(row): return identity(row)[0]
    scores={row[0]:affinity(row) for row in rows}
    def score(row): return scores[row[0]]
    def broaden(strong,moderate):
        # Broaden only among plausible matches when high-confidence clips
        # concentrate in a few series. Do not force unrelated anime into a song.
        target=min(6,len({series(row) for row in strong+moderate}))
        if len({series(row) for row in strong})<target:
            return strong+moderate
        return strong
    confident=[]
    if profile=='festa':
        # Prioritize actual dance/music scenes.
        confident=[row for row in rows if score(row)>=.55]
        if confident:
            opposite=1 if profile=='acao' else 0
            moderate=[row for row in rows if .25<=score(row)<.55 and not labels[row[0]][opposite]]
            rows=broaden(confident,moderate)
        else:
            hinted=[row for row in rows if set(norm(row[0].stem+' '+row[0].parent.name+' '+row[3]).split())&set('dance dancing danca festa party concert show palco musica music'.split())]
            if hinted: rows=hinted
            else:
                scored=[row for row in rows if affinity(row)>=.25]
                if scored: rows=scored
                else:
                    calm=[row for row in rows if not labels[row[0]][0] and amv_visual_affinity(visual.get(row[0]),'acao')<.45]
                    if calm: rows=calm
    if profile in ('acao','romance'):
        # Prefer strong visual evidence without treating CLIP similarity as certainty.
        confident=[row for row in rows if score(row)>=.55]
        if confident:
            opposite=1 if profile=='acao' else 0
            moderate=[row for row in rows if .25<=score(row)<.55 and not labels[row[0]][opposite]]
            rows=broaden(confident,moderate)
    if profile in ('acao','romance') and not confident:
        preferred=[row for row in rows if labels[row[0]][0 if profile=='acao' else 1]]
        safe=[row for row in rows if not labels[row[0]][1 if profile=='acao' else 0]]
        # When explicit labels exist, strongly prefer them. Otherwise use visual motion.
        rows=preferred or safe or rows
        measured=sorted(row[1] for row in rows if row[1] is not None)
        if len(measured)>=6 and not preferred:
            pivot=measured[len(measured)//2]
            suitable=[row for row in rows if row[1] is None or (row[1]>=pivot if profile=='acao' else row[1]<=pivot)]
            if suitable: rows=suitable
    # Select a series before a clip: a large library from one anime must not
    # drown out other eligible series just because it has more files.
    grouped={}
    for row in rows: grouped.setdefault(series(row),[]).append(row)
    previous=identities.get(last_path,(norm(last_anime),None,None))[0]
    options=list(grouped)
    if len(options)>1 and previous in options:
        options.remove(previous)
    lowest=min(anime_counts.get(group,0) for group in options)
    options=[group for group in options if anime_counts.get(group,0)==lowest]
    series_weights=[(1+2*max(score(row) for row in grouped[group]))/(1+series_history.get(group,0)) for group in options]
    selected=random.choices(options,weights=series_weights,k=1)[0]
    rows=grouped[selected]
    # Spread known episodes within the chosen anime; never infer unknown ones.
    episode_counts={}
    for path in used:
        item=identities.get(path)
        if item and item[0]==selected and item[2] is not None:
            episode_counts[item]=episode_counts.get(item,0)+1
    known=[row for row in rows if identity(row)[2] is not None]
    if len({identity(row) for row in known})>1:
        least=min(episode_counts.get(identity(row),0) for row in known)
        rows=[row for row in rows if identity(row)[2] is None or episode_counts.get(identity(row),0)==least]
    minimum=min(usage.get(key(row),0) for row in rows)
    # Allow one extra use for style/continuity, but keep a rotation preference.
    rows=[row for row in rows if usage.get(key(row),0)<=minimum+1]
    weights=[]
    for row in rows:
        path,motion,duration,anime=row
        action,romance,calm=labels[path]
        weight=1./(1+3*(usage.get(key(row),0)-minimum))
        if profile=='romance':
            if romance: weight*=4
            if calm: weight*=1.8
        else:
            if anime!=last_anime: weight*=1.8
            if action and profile=='acao': weight*=4
        if duration is not None and duration>=seconds-.05: weight*=1.5
        elif duration is not None: weight*=.4
        if motion is not None:
            strength=max(0.,min(1.,motion/25.))
            if profile=='acao': weight*=1+4*strength
            elif profile=='romance': weight*=1+4*(1-strength)
        visual_score=score(row)
        if visual_score: weight*=1+8*visual_score
        if theme and norm(path.parent.name)==norm(theme): weight*=1.8
        weights.append(weight)
    return random.choices(rows,weights=weights,k=1)[0]


def amv_clip_offset(row,seconds,temp,profile,threads=None):
    """Find a moving or calm excerpt within a bounded sample of a chosen clip."""
    import random
    import numpy as np
    path,motion,duration,_=row
    if duration is None:
        try: _,duration=audio_details(path)
        except Exception: return 0.
    if profile=='acao' and seconds<=1.8: seconds*=1.12
    if not duration or not math.isfinite(duration) or duration<=seconds: return 0.
    fallback=random.uniform(0,max(0,duration-seconds))
    if profile not in ('acao','romance') or duration-seconds<.5: return fallback
    raw=temp/'amv_excerpt.gray'
    sample=min(duration,max(seconds+5,18))
    begin=random.uniform(0,max(0,duration-sample))
    try:
        run_ffmpeg([*(['-threads',str(threads),'-filter_threads','1'] if threads else []),'-ss',str(begin),'-i',path,'-map','0:v:0','-an','-sn','-t',str(sample),'-vf','fps=3,scale=96:54,format=gray','-f','rawvideo',raw])
        data=np.fromfile(raw,dtype=np.uint8)
        frames=data[:len(data)//5184*5184].reshape(-1,5184).astype(np.int16)
        if len(frames)<max(3,math.ceil(seconds*3)): return fallback
        movement=np.mean(np.abs(np.diff(frames,axis=0)),axis=1)
        window=max(2,math.ceil(seconds*3))
        options=[]
        for i in range(0,len(movement)-window+1,2):
            offset=begin+i/3
            if offset+seconds>duration: continue
            values=movement[i:i+window]
            average=float(np.mean(values))
            # Penalize hard scene changes inside a calm excerpt, and
            # prefer sustained movement over one isolated transition.
            score=float(np.median(values)) if profile=='acao' else -(average+.5*float(np.max(values)))
            if average<.15: score-=10
            options.append((score,offset))
        if options:
            options.sort(reverse=True)
            return random.choice(options[:min(3,len(options))])[1]
    except Exception:
        pass
    finally:
        raw.unlink(missing_ok=True)
    return fallback


def amv_profile(cues,mode):
    if mode==AMV_ROMANCE: return 'romance'
    if mode==AMV_ACTION: return 'acao'
    if mode==AMV_PARTY: return 'festa'
    words=norm(' '.join(c.text for c in cues)).split()
    party=set('baile funk festa danca dancar dancando rebola rebolar rebolando balada putaria pista DJ'.casefold().split())
    if sum(w in party for w in words)>=2 or 'baile' in words and 'favela' in words: return 'festa'
    romantic=set(('amor amar amo amei amada amado coracao beijo beijar carinho paixao saudade abraco casal namorar sorriso sentir falta love kiss heart lonely romance darling').split())
    action=set(THEMES['acao'].split())
    romance_score=sum(w in romantic for w in words)
    action_score=sum(w in action for w in words)
    if action_score>=2 and action_score>romance_score*1.35: return 'acao'
    if romance_score>=2 and romance_score>=action_score: return 'romance'
    return 'neutro'

def amv_scenes(audio,temp,cues,duration,log,profile='neutro'):
    """Estimate accent timing from spectral flux and RMS, without altering audio."""
    import numpy as np
    total=max(1,math.ceil(duration*24))
    peaks=np.array([],dtype=float); strengths=np.array([],dtype=float); energy=np.array([],dtype=float); median=0.0
    try:
        pcm=temp/'amv_rhythm.f32'
        run_ffmpeg(['-i',audio,'-map','0:a:0','-vn','-ac','1','-ar','8000','-f','f32le',pcm])
        samples=np.fromfile(pcm,dtype='<f4')
        n=len(samples)//400
        if n>5:
            windows=samples[:n*400].reshape(n,400)
            energy=np.sqrt(np.mean(windows**2,axis=1))
            median=float(np.median(energy))
            spectrum=np.log1p(np.abs(np.fft.rfft(windows*np.hanning(400),axis=1)))
            flux=np.mean(np.maximum(0,np.diff(spectrum,axis=0)),axis=1)
            change=np.maximum(0,np.diff(np.log(energy+1e-4)))
            scale=max(1e-5,float(np.quantile(flux,.90)))
            # Bass attacks are useful for action cuts, but do not assume every peak is a beat.
            bass=np.mean(spectrum[:,1:10],axis=1)
            bass_attack=np.maximum(0,np.diff(bass))
            bass_scale=max(1e-5,float(np.quantile(bass_attack,.90)))
            accent=flux/scale+.25*change+(.65 if profile in ('acao','festa','edicao_local') else .25)*bass_attack/bass_scale
            threshold=max(.12,float(np.quantile(accent,.78)))
            peak_idx=np.flatnonzero((accent[1:-1]>=accent[:-2]) & (accent[1:-1]>=accent[2:]) & (accent[1:-1]>=threshold))+1
            peaks=(peak_idx+1)*.05; strengths=accent[peak_idx]
        log('AMV: cortes ajustados a acentos musicais estimados.')
    except Exception as exc:
        log('AMV: ritmo não identificado; cortes em intervalos regulares. '+str(exc)[:80])
    scenes=[]; start=0
    while start<total:
        i=int(start/24/.05)
        current=float(np.mean(energy[i:i+50])) if len(energy[i:i+50]) else 0
        intense=median>1e-5 and current>median*1.20
        quiet=median>1e-5 and current<median*.65
        target=(1.35 if intense else 2.15 if not quiet else 3.2) if profile=='acao' else (1.8 if intense else 2.8 if not quiet else 4.0) if profile in ('festa','edicao_local') else (3.8 if intense else 5.4 if not quiet else 6.4) if profile=='romance' else (2.8 if intense else 4.5)
        proposed=min(total,start+round(target*24))
        if proposed<total and peaks.size:
            tolerance=.32 if profile in ('acao','festa','edicao_local') else .5
            close=np.flatnonzero(abs(peaks-proposed/24)<=tolerance)
            if close.size:
                distance=abs(peaks[close]-proposed/24)/tolerance
                rank=strengths[close]/max(1e-5,float(np.max(strengths[close])))
                choice=close[int(np.argmax(rank*(.8 if profile in ('acao','festa','edicao_local') else .4)-distance*.65))]
                proposed=int(round(float(peaks[choice])*24))
        if profile in ('romance','edicao_local') and proposed<total:
            # Use only known verse starts, never invent a timestamp for a word.
            nearby=[round(c.start*24) for c in cues if abs(c.start-proposed/24)<.40 and c.start*24>start+(60 if profile=='romance' else 24)]
            if nearby: proposed=min(nearby,key=lambda f:abs(f-proposed))
        end=min(total,max(start+1,proposed))
        if total-end<(18 if profile=='acao' else 30): end=total
        a,b=start/24,end/24
        text=' '.join(c.text for c in cues if c.start<b and c.end>a)
        theme=theme_for(text)
        if profile=='festa': theme='festa'
        elif profile=='acao' and theme not in ('acao','festa','noite','cidade'): theme='acao'
        elif profile=='romance' and theme not in ('amor','tristeza','chuva','noite','natureza','sonho'): theme='amor'
        elif theme=='abstrato' and scenes and text.strip(): theme=scenes[-1][2]
        scenes.append((start,end,theme)); start=end
    return scenes

def anime_motion_slots(video,temp,profile,log):
    """Rank source excerpts by coarse visual motion, not character/emotion recognition."""
    import numpy as np
    step=3 if profile=='acao' else 6
    slots=list(range(12,219,step))
    try:
        raw=temp/'anime_motion.gray'
        run_ffmpeg(['-i',video,'-an','-sn','-vf','fps=3,scale=96:54,format=gray','-f','rawvideo',raw])
        data=np.fromfile(raw,dtype=np.uint8)
        frames=data[:len(data)//5184*5184].reshape(-1,5184).astype(np.int16)
        motion=np.mean(np.abs(np.diff(frames,axis=0)),axis=1)
        scores={t:float(np.mean(motion[t*3:min(len(motion),(t+step)*3)])) for t in slots if t*3<len(motion)}
        slots=sorted(scores,key=scores.get,reverse=profile=='acao') if profile in ('acao','romance') else slots
        log('AMV: analisado movimento visual do curta para escolher trechos.')
    except Exception as exc:
        log('AMV: análise visual indisponível: '+str(exc)[:90])
    return slots

def open_anime_video(log):
    """Download only the small Commons transcode of the licensed short."""
    cache=BACKGROUND_ROOT/'.amv_cache'
    cache.mkdir(parents=True,exist_ok=True)
    dest=cache/'sol_levante_720p.webm'
    if dest.is_file():
        try:
            if (audio_details(dest)[1] or 0)>220: return dest
        except Exception: pass
        dest.unlink(missing_ok=True)
    params={'action':'query','format':'json','formatversion':'2','prop':'videoinfo',
            'titles':'File:Sol Levante.webm','viprop':'derivatives'}
    req=Request('https://commons.wikimedia.org/w/api.php?'+urlencode(params),headers={'User-Agent':COMMONS_AGENT})
    with urlopen(req,timeout=12) as response:
        payload=json.loads(response.read(2_000_000))
    derivatives=[]
    for page in payload.get('query',{}).get('pages',[]):
        for info in page.get('videoinfo',[]):
            derivatives.extend(info.get('derivatives',[]))
    candidates=[]
    for row in derivatives:
        url=row.get('src','')
        if url.startswith('//'): url='https:'+url
        if not url.startswith(('https://upload.wikimedia.org/','https://thumb.wikimedia.org/')): continue
        if not re.search(r'\.(720|480)p\.vp9\.webm$',url): continue
        candidates.append(url)
    candidates.sort(key=lambda u:'.720p.' not in u)
    if not candidates: raise RuntimeError('Nenhuma versão leve do curta está disponível.')
    log('AMV: baixando uma vez o curta autorizado Sol Levante (até 85 MB; cache local).')
    last_error=None
    for url in candidates:
        partial=cache/('sol_'+uuid.uuid4().hex+'.partial.webm')
        try:
            with urlopen(Request(url,headers={'User-Agent':COMMONS_AGENT}),timeout=25) as response, partial.open('wb') as out:
                received=0; deadline=time.monotonic()+240
                while True:
                    data=response.read(1024*1024)
                    if not data: break
                    received+=len(data)
                    if received>85_000_000 or time.monotonic()>deadline: raise RuntimeError('Limite de download atingido.')
                    out.write(data)
            if (audio_details(partial)[1] or 0)<220: raise RuntimeError('Curta incompleto.')
            os.replace(partial,dest)
            return dest
        except Exception as exc: last_error=exc
        finally: partial.unlink(missing_ok=True)
    raise RuntimeError('Não foi possível baixar o curta: '+str(last_error))

def anime_credit_identity(path,group='',source_parts=()):
    """Extract only explicit name, season and episode hints from local metadata."""
    season_rx=r'(?i)\b(?:season|temporada|s)\s*0*(\d{1,3})(?!\d)(?=\b|e\d)'
    episode_rx=r'(?i)(?:\b(?:episode|episodio|episódio|ep|e)\s*\.?\s*0*(\d{1,4})\b|(?<=\d)e0*(\d{1,4})\b)'
    def clean(value):
        value=re.sub(r'_[0-9a-f]{16}$','',str(value),flags=re.I)
        value=re.sub(r'(?i)^anime[_ ]+','',value)
        value=value.replace('_',' ')
        return re.sub(r'\s+',' ',value).strip(' -–—.()[]')
    values=[clean(Path(path).stem),clean(group),clean(Path(path).parent.name)]
    values.extend(clean(part) for part in source_parts if isinstance(part,str))
    def explicit(rx):
        nums={int(next(v for v in m.groups() if v is not None)) for text in values for m in re.finditer(rx,text)}
        return next(iter(nums)) if len(nums)==1 else None
    season=explicit(season_rx); episode=explicit(episode_rx)
    def title(value):
        value=re.split(r'(?i)\b(?:season|temporada|s)\s*\d+|\b(?:episode|episodio|episódio|ep|e)\s*\.?\s*\d+',value,maxsplit=1)[0]
        value=re.sub(r'(?i)\s*(?:[- ]+)?(?:clip|clipe|scene|cena)\s*\d+\s*$','',value)
        value=re.sub(r'\s*\(\s*\d+\s*\)\s*$|\s+\d+\s*$','',value)
        return value.strip(' -–—.()[]')
    generic={'anime','animes','clip','clips','clipe','clipes','variados','importados','acao','action','romance','romantico','sem identificacao','videos','video',''}
    candidates=[title(v) for v in values]
    name=''
    # Prefer the filename if it explicitly identifies an episode; otherwise
    # retain the imported group, except generic folders and season-only names.
    order=[0,1,2,*range(3,len(values))] if re.search(episode_rx,values[0]) or not candidates[1] else [1,0,2,*range(3,len(values))]
    for i in order:
        candidate=candidates[i]
        if norm(candidate) not in generic and not re.fullmatch(r'[\d\s-]+',candidate):
            name=candidate; break
    # Normalize only known spelling variants; never infer a season or episode.
    if norm(name) in ('atack on titan','attack on titan','shingeki no kyojin'):
        name='Attack on Titan'
    name=credit_clean(name)[:140] or 'Anime não identificado'
    label=name
    if season is not None: label+=f' Season {season}'
    if episode is not None: label+=f' Ep {episode}'
    return {'anime':name,'season':season,'episode':episode,'label':label}


def amv_timeline_stamp(seconds):
    seconds=max(0,int(seconds))
    hours,rest=divmod(seconds,3600); minutes,seconds=divmod(rest,60)
    return f'{hours}:{minutes:02d}:{seconds:02d}' if hours else f'{minutes:02d}:{seconds:02d}'


def amv_timeline_lines(timeline):
    """Collapse consecutive identical credits, but preserve nonadjacent uses."""
    lines=[]; previous=None; last_end=None
    for row in timeline:
        label=row['label']
        if label!=previous or last_end!=row['start_frame']:
            lines.append(amv_timeline_stamp(row['start_frame']/24)+' '+label)
        previous=label; last_end=row['end_frame']
    return lines


def add_amv_timeline(description,timeline):
    """Optional time index must not displace required source attribution."""
    lines=amv_timeline_lines(timeline)
    if not lines: return description
    header='\n\nAnimes e trechos (identificação pelos arquivos):\n'
    full=description+header+'\n'.join(lines)
    # Reserve room for natural title/hashtags in upload metadata.
    if len(full.encode('utf-8'))<=4600: return full
    notice='\n(Timeline resumida; lista completa no arquivo local .clipes.json.)'
    kept=[]
    for line in lines:
        trial=description+header+'\n'.join(kept+[line])+notice
        if len(trial.encode('utf-8'))>4600: break
        kept.append(line)
    return description+header+'\n'.join(kept)+notice if kept else description


def local_preview_ok(rgb):
    """Reject mostly black or heavily red-tinted excerpts using small RGB samples."""
    import numpy as np
    if not len(rgb): return False
    pixels=rgb.astype(np.float32)
    luma=pixels[...,0]*.2126+pixels[...,1]*.7152+pixels[...,2]*.0722
    means=luma.mean(axis=(1,2))
    red=(pixels[...,0]-np.maximum(pixels[...,1],pixels[...,2])).mean(axis=(1,2))
    return bool(np.median(means)>=40 and np.mean(means<35)<=.40 and np.mean(red>30)<=.40)


def check_local_preview(asset,temp,offset,seconds,threads=None):
    import numpy as np
    raw=temp/('preview_'+uuid.uuid4().hex+'.rgb')
    try:
        run_ffmpeg([*(['-threads',str(threads),'-filter_threads','1'] if threads else []),'-ss',str(offset),'-i',asset,'-map','0:v:0','-an','-sn','-t',str(seconds),'-vf','fps=3,scale=96:54,format=rgb24','-f','rawvideo',raw])
        data=np.fromfile(raw,dtype=np.uint8)
        stride=96*54*3
        if not local_preview_ok(data[:len(data)//stride*stride].reshape(-1,54,96,3)):
            raise ValueError('Trecho escuro ou com excesso de vermelho; escolhendo outro.')
    finally: raw.unlink(missing_ok=True)


def encode_background_scene(asset,clip,temp,size,index,frames,mode,profile,amv,imported_row,licensed_clip,offset,previous_clip,log,threads=None):
    w,h=size; seconds=frames/24
    photo=asset.suffix.lower() not in VIDEO_EXT
    if profile=='edicao_local':
        if photo: raise ValueError('O modo de edição local exige vídeo.')
        check_local_preview(asset,temp,offset,seconds,threads)
    if photo:
        inp=['-i',asset]
        speed=.0015 if profile=='acao' else .00048 if profile=='romance' else .00055 if mode=='Inteligente (fotos)' else .00078
        zoom=f'1.02+on*{speed}' if index%2==0 else f'max(1.02,1.13-on*{speed})'
        vf=(f'scale={w*2}:{h*2}:force_original_aspect_ratio=increase,crop={w*2}:{h*2},'
            f"zoompan=z='{zoom}':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d={frames}:s={w}x{h}:fps=24")
    else:
        inp=([] if imported_row else ['-stream_loop','-1'])+(['-ss',str(offset)] if licensed_clip or imported_row else [])+['-i',asset]
        vf=f'scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h}'
        if amv and profile=='acao' and seconds<=1.8:
            # Small speed boost on short accent-driven shots; no strobe.
            vf+=',setpts=(PTS-STARTPTS)/1.12'
            if index%3==0:
                vw=int(math.ceil(w*1.04/2)*2); vh=int(math.ceil(h*1.04/2)*2)
                vf+=f",scale={vw}:{vh},crop={w}:{h}:x='(in_w-out_w)/2+4*sin(2*PI*t/0.55)*exp(-4*t)':y='(in_h-out_h)/2+3*sin(2*PI*t/0.4)*exp(-4*t)'"
        elif amv and profile=='romance':
            # Gentle slow motion and a slow drift, rather than aggressive shaking.
            vf+=',setpts=(PTS-STARTPTS)/0.94'
            if index%2==0:
                vw=int(math.ceil(w*1.035/2)*2); vh=int(math.ceil(h*1.035/2)*2)
                vf+=f",scale={vw}:{vh},crop={w}:{h}:x='(in_w-out_w)*(.35+.3*min(t/{seconds:.4f},1))':y='(in_h-out_h)/2'"
        vf+=',fps=24'
        if profile=='edicao_local' and index%3==0:
            # Occasional smooth centered pulse, not a constant zoom or body tracking.
            vf+=f",zoompan=z='1+0.04*sin(PI*min(on/24,1))':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=1:s={w}x{h}:fps=24"
        # Avoid repeating the same shot inside a short scene. Pad a
        # short local excerpt to the requested exact frame count.
        if imported_row: vf+=f',tpad=stop_mode=clone:stop_duration={seconds:.4f}'
    fade=min(.10,seconds/4) if not amv else (min(.20,seconds/8) if profile=='romance' and index==0 else 0) if profile in ('romance','acao') else (.10 if seconds>=4.5 else 0)
    saturation=1.10 if profile in ('acao','festa') else .90 if profile=='romance' else .95 if amv else .82
    contrast=1.13 if profile=='acao' else .95 if profile=='romance' else 1.0
    brightness=-.12 if profile=='acao' else -.08 if profile=='romance' else -.13
    if profile=='edicao_local':
        brightness=.025; saturation=1.08; contrast=.98; fade=0
    vf+=f',setsar=1,eq=brightness={brightness}:saturation={saturation}:contrast={contrast}'
    if profile=='edicao_local': vf+=',eq=gamma=1.10'
    if profile=='romance': vf+=',colorbalance=rs=.025:bs=-.025:rm=.025:bm=-.02'
    if fade>0: vf+=f',fade=t=in:st=0:d={fade:.4f},fade=t=out:st={seconds-fade:.4f}:d={fade:.4f}'
    vf+=',format=yuv420p'
    output_args=['-an','-sn','-r','24','-frames:v',frames,'-c:v','libx264','-preset','veryfast','-crf','22',*(['-threads',str(threads)] if threads else []),clip]
    if amv and profile=='romance' and index>0 and previous_clip is not None and seconds>=1:
        # A short dissolve from the previous shot's final frame. This
        # does not overlap or shorten the planned scene boundaries.
        previous=temp/'amv_previous.png'
        try:
            run_ffmpeg(['-sseof','-0.15','-i',previous_clip,'-an','-frames:v','1',previous],cwd=temp)
            transition=.18
            blend=f"[0:v]{vf},setpts=PTS-STARTPTS[current];[1:v]scale={w}:{h},fps=24,format=yuv420p,setsar=1[previous];[current][previous]blend=all_expr='A*min(T/{transition},1)+B*(1-min(T/{transition},1))':shortest=1,settb=1/24,setpts=N[out]"
            run_ffmpeg([*inp,'-loop','1','-framerate','24','-i',previous,'-filter_complex_threads','1','-filter_complex',blend,'-map','[out]',*output_args],cwd=temp)
            return
        except Exception as exc:
            log('Transição suave indisponível; usando corte simples: '+str(exc)[:70])
        finally: previous.unlink(missing_ok=True)
    run_ffmpeg([*(['-filter_threads',str(min(2,threads)),'-threads',str(threads)] if threads else []),*inp,'-an','-sn','-vf',vf,*output_args[2:]],cwd=temp)

def parallel_local_background(temp,scenes,size,mode,profile,imported,usage_root,usage,visual,temporal,clip_index,log,credits,timeline):
    """Plan in timeline order, render independent shots concurrently, then commit credits.
    Romance retains its previous-shot dissolve, so only offset analysis is parallel.
    Any failed shot discards the provisional plan and lets the normal pipeline recover.
    """
    from concurrent.futures import ThreadPoolExecutor
    if not imported or len(scenes)<2 or _performance_mode=='Econômico':
        return None
    workers=min(len(scenes),4 if _performance_mode=='Máximo' else 2,max(1,performance_threads()//2))
    if workers<2: return None
    threads=max(1,performance_threads()//workers)
    plan=[]; planned_usage=dict(usage); used=set(); counts={}; last_anime=''; last_path=None
    diversity=amv_diversity_context(imported,usage_root,clip_index,usage)
    directory=temp/'parallel_local'
    directory.mkdir(exist_ok=True)
    try:
        log(f'AMV: planejando {len(scenes)} cortes; {workers} tarefas paralelas, até {threads} threads de codificação por tarefa.')
        for index,(start,end,theme) in enumerate(scenes):
            frames=end-start
            row=choose_imported_clip(imported,profile,frames/24,used,last_anime,index,planned_usage,usage_root,theme,last_path,visual,temporal,counts,diversity)
            if row is None: return None
            path=row[0]; key=path.relative_to(usage_root).as_posix()
            used.add(path); last_path=path; last_anime=row[3]
            info=clip_index.get(path.relative_to(usage_root/'importados').as_posix(),{}) if path.is_relative_to(usage_root/'importados') else {}
            parts=info.get('source_parts',[]) if isinstance(info,dict) else []
            source_parts=list(parts) if isinstance(parts,list) else []
            source_parts.extend(path.relative_to(usage_root).parts[:-1])
            identity=anime_credit_identity(path,row[3],source_parts)
            series=diversity[0][path][0]
            counts[series]=counts.get(series,0)+1
            planned_usage[key]=planned_usage.get(key,0)+1
            plan.append((index,start,end,theme,row,key,identity,planned_usage[key]))
        def prepare(item):
            index,start,end,theme,row,key,identity,count=item
            work=directory/f'work_{index:05d}'
            work.mkdir(exist_ok=True)
            seconds=(end-start)/24
            offset=amv_video_offset(temporal.get(row[0],[]),row[2],seconds,profile,theme)
            if offset is None:
                offset=amv_clip_offset(row,seconds,work,profile,threads=threads)
            return offset
        def encode(item,offset,previous=None):
            index,start,end,theme,row,key,identity,count=item
            clip=directory/f'scene_{index:05d}.mp4'
            work=directory/f'work_{index:05d}'
            # The existing filters, exact requested frame counts and CRF 22 stay unchanged.
            encode_background_scene(row[0],clip,work,size,index,end-start,mode,profile,True,row,False,offset,previous,log,threads if profile!='romance' else None)
            if not clip.is_file() or clip.stat().st_size==0: raise RuntimeError('Clipe intermediário ausente.')
            return clip,offset
        results=[None]*len(plan)
        with ThreadPoolExecutor(max_workers=workers) as executor:
            if profile=='romance':
                log('AMV romântico: análise de trechos em paralelo; transições preservadas em ordem.')
                offsets=executor.map(prepare,plan)
                previous=None
                for item,offset in zip(plan,offsets):
                    results[item[0]]=encode(item,offset,previous)
                    previous=results[item[0]][0]
                    log(f'Fundo {item[0]+1}/{len(plan)} concluído — {item[2]-item[1]} quadros | {item[4][0].name}')
            else:
                from concurrent.futures import as_completed
                def job(item): return encode(item,prepare(item))
                futures={executor.submit(job,item):item[0] for item in plan}
                try:
                    for done,future in enumerate(as_completed(futures),1):
                        index=futures[future]
                        results[index]=future.result()
                        log(f'Fundos concluídos: {done}/{len(plan)} | trecho {index+1} — {plan[index][4][0].name}')
                except Exception:
                    for future in futures: future.cancel()
                    raise
        listing=directory/'background_concat.txt'
        listing.write_text(''.join(f"file '{clip.name}'\n" for clip,offset in results),encoding='ascii')
        output=temp/'smart_background.mp4'
        run_ffmpeg(['-f','concat','-safe','1','-i',listing,'-c','copy',output],cwd=directory)
        if not output.is_file() or output.stat().st_size==0: raise RuntimeError('Montagem intermediária vazia.')
        # Only commit usage and credits after every planned scene and concat succeeded.
        rows=[]; groups=set()
        for item,(_,offset) in zip(plan,results):
            index,start,end,theme,row,key,identity,count=item
            groups.add(identity['anime'])
            rows.append({**identity,'start_frame':start,'end_frame':end,'start':round(start/24,3),'end':round(end/24,3),'file':key,'source_offset':round(offset,3)})
        try: save_anime_usage(usage_root,planned_usage)
        except OSError as exc: log('Não foi possível salvar histórico de clipes: '+str(exc)[:120])
        if timeline is not None: timeline.extend(rows)
        if credits is not None:
            credits.append({'title':'Clipes/imagens da biblioteca local — grupos: '+', '.join(sorted(groups)),'license':'Autoria e licença não verificadas automaticamente','source':'Material fornecido pelo usuário','local':True})
        log(f'AMV: {len(used)} clipes locais diferentes, {len(counts)} animes identificados; montagem paralela concluída.')
        return output
    except Exception as exc:
        log('Montagem paralela indisponível; retomando montagem sequencial: '+str(exc)[:220])
        (temp/'smart_background.mp4').unlink(missing_ok=True)
        return None
    finally:
        shutil.rmtree(directory,ignore_errors=True)


def smart_background(temp,cues,duration,size,mode,library,log,credits=None,audio=None,timeline=None):
    """Render themed scenes, preferring local media and reusable photographs."""
    if not duration or not math.isfinite(duration) or duration<=0:
        raise ValueError('Não foi possível determinar a duração do áudio.')
    w,h=size
    root=Path(library) if library else BACKGROUND_ROOT
    local_only=mode==SENSUAL_MODE
    if root==BACKGROUND_ROOT: prepare_background_library()
    amv=mode in AMV_MODES or local_only
    profile='edicao_local' if local_only else amv_profile(cues,mode) if amv else 'neutro'
    if amv:
        root=prepare_amv_library(root)
        log('AMV: estilo '+{'romance':'romântico','acao':'ação','festa':'festa/dança','neutro':'equilibrado','edicao_local':'edição local em movimento'}[profile])
    scenes=amv_scenes(audio,temp,cues,duration,log,profile) if amv and audio else background_scenes(cues,duration)
    clips=[]; used=set(); used_online=set(); searches={}; network_failures=0
    local_groups=set(); local_visual_used=False; anime_counts={}
    anime_video=None; anime_tried=False; anime_segments=set(); open_used=False; motion_slots=[]
    imported=imported_anime_pool(root) if amv else []; last_anime=''; imported_used=set(); failed_imports=set(); last_path=None
    usage_root=root.resolve()
    usage=read_anime_usage(usage_root) if amv else {}
    visual=amv_visual_entries(usage_root,imported) if amv else {}
    temporal=amv_video_entries(usage_root,imported) if amv else {}
    clip_index=read_anime_index(usage_root) if amv else {}
    diversity=amv_diversity_context(imported,usage_root,clip_index,usage) if amv else None
    if local_only:
        log(f'Sensual: {len(imported)} clipes locais; {len(visual)} com IA imagens e {len(temporal)} com IA de vídeo. Preferência por festa/dança, rejeição de conflito e trechos escuros. Sem fotos ou internet.')
        if not imported: raise ValueError('Nenhum clipe de anime na biblioteca local.')
    if amv:
        fresh_count=sum(usage.get(row[0].relative_to(usage_root).as_posix(),0)==0 for row in imported)
        log(f'AMV: {len(imported)} clipes locais disponíveis, {fresh_count} ainda sem uso registrado. Rotação por estilo ativa.')
        log(f'AMV: {len(temporal)} clipes com análise temporal, {len(visual)} com análise de imagens; demais usam nomes e movimento.')
        if not imported: log('Nenhum clipe local encontrado nesta biblioteca. Confira Biblioteca... ou Importar ZIP.')
        if imported:
            parallel=parallel_local_background(temp,scenes,size,mode,profile,imported,usage_root,usage,visual,temporal,clip_index,log,credits,timeline)
            if parallel is not None: return parallel
    def anime_asset(index):
        nonlocal anime_video,anime_tried,motion_slots
        if not anime_tried:
            anime_tried=True
            try:
                anime_video=open_anime_video(log)
                motion_slots=anime_motion_slots(anime_video,temp,profile,log)
            except Exception as exc: log('Curta anime indisponível: '+str(exc)[:130])
        fresh=[t for t in motion_slots if t not in anime_segments]
        if not anime_video or not fresh: return None,0
        # Favor best motion matches, but vary within the top group.
        choice=fresh[index%min(5,len(fresh))]
        anime_segments.add(choice)
        return anime_video,choice
    for index,(start,end,theme) in enumerate(scenes):
        frames=end-start; seconds=frames/24
        photos=[]; videos=[]
        preferred=(root/profile,) if amv and profile in ('romance','acao') else ()
        for folder in (() if local_only else dict.fromkeys((root/theme,*preferred,root/'abstrato'))):
            if not folder.is_dir(): continue
            files=sorted(p for p in folder.iterdir() if p.is_file() and str(p.resolve()) not in used)
            photos.extend(p for p in files if p.suffix.lower() in PHOTO_EXT)
            videos.extend(p for p in files if p.suffix.lower() in VIDEO_EXT)
            if (amv and (photos or videos)) or (mode=='Inteligente (fotos)' and photos) or (mode=='Inteligente (animação)' and videos) or (mode=='Inteligente (misto)' and (photos or videos)):
                break
        pool=(photos if mode=='Inteligente (fotos)' else videos if mode=='Inteligente (animação)' else
              ((videos+photos) if index%3==2 else (photos+videos)))
        # In mixed mode prefer photos in two scenes out of three, then clips.
        if mode=='Inteligente (misto)':
            pool=(videos or photos) if index%3==2 else (photos or videos)
        if amv: pool=(videos or photos) if profile=='acao' or index%3!=1 else (photos or videos)
        clip=temp/f'scene_{index:05d}.mp4'
        fresh=[p for p in pool if str(p.resolve()) not in used]
        asset=fresh[index%len(fresh)] if fresh else None
        online_row=None; offset=0; licensed_clip=False; imported_row=None
        # Imported real clips take precedence over still images and online sources.
        if amv:
            available=[row for row in imported if row[0] not in failed_imports]
            imported_row=choose_imported_clip(available,profile,seconds,imported_used,last_anime,index,usage,usage_root,theme,last_path,visual,temporal,anime_counts,diversity)
            if imported_row:
                import random
                asset=imported_row[0]
                offset=amv_video_offset(temporal.get(imported_row[0],[]),imported_row[2],seconds,profile,theme)
                if offset is None: offset=amv_clip_offset(imported_row,seconds,temp,profile)
            elif asset is not None and asset.suffix.lower() in VIDEO_EXT:
                asset=None
        if asset is None and amv and not local_only and (profile=='acao' or index%3!=1):
            asset,offset=anime_asset(index)
            licensed_clip=asset is not None
        if asset is None and not local_only and network_failures<2:
            queries=(AMV_ART_SEARCHES.get(theme,AMV_ART_SEARCHES['abstrato']) if amv else PHOTO_SEARCHES.get(theme,PHOTO_SEARCHES['abstrato']))
            for query in (*queries[index%len(queries):],*queries[:index%len(queries)]):
                if query not in searches:
                    try:
                        searches[query]=commons_photos(query,log,anime=amv)
                    except Exception as exc:
                        searches[query]=[]; network_failures+=1
                        log('Fotos online indisponíveis: '+str(exc)[:100])
                if network_failures>=2: break
                candidates=[row for row in searches[query] if row['id'] not in used_online]
                for row in candidates[:3]:
                    try:
                        asset=cached_commons_photo(row); online_row=row
                        used_online.add(row['id']); break
                    except Exception:
                        used_online.add(row['id']); network_failures+=1
                        if network_failures>=2: break
                if asset or network_failures>=2: break
        if asset is None and amv and not local_only:
            asset,offset=anime_asset(index)
            licensed_clip=asset is not None
        def encode(asset):
            return encode_background_scene(asset,clip,temp,size,index,frames,mode,profile,amv,imported_row,licensed_clip,offset,clips[-1] if clips else None,log)
        source='Sol Levante (CC BY 4.0)' if licensed_clip else ('arte anime Wikimedia Commons' if amv else 'foto Wikimedia Commons') if online_row else 'biblioteca local' if asset else 'abstrato cinematográfico'
        log(f'Fundo {index+1}/{len(scenes)} — {theme} ({source})')
        max_attempts=16 if local_only else 4
        for attempt in range(max_attempts):
            if asset is None: break
            try:
                encode(asset)
                used.add(str(asset.resolve()))
                if imported_row:
                    path=imported_row[0]
                    imported_used.add(path); last_anime=imported_row[3]; last_path=path
                    series_key=diversity[0][path][0]
                    anime_counts[series_key]=anime_counts.get(series_key,0)+1
                    key=path.relative_to(usage_root).as_posix()
                    usage[key]=usage.get(key,0)+1
                    scores=visual.get(path,{})
                    if path in temporal:
                        best_window=max(temporal[path],key=lambda window:amv_visual_affinity(window[2],profile,theme))
                        scores=best_window[2]
                    category_keys=AMV_PARTY_PROMPTS if profile in ('festa','edicao_local') and amv_has_party_scores(scores) else AMV_BASE_KEYS
                    relevant={k:scores[k] for k in category_keys if k in scores}
                    label=max(relevant,key=relevant.get) if relevant else 'sem IA visual'
                    log(f'Clipe: {path.name} | {label} | uso registrado {usage[key]}')
                if licensed_clip:
                    open_used=True
                    if timeline is not None: timeline.append({'anime':'Sol Levante','season':None,'episode':None,'label':'Sol Levante','start_frame':start,'end_frame':end,'start':round(start/24,3),'end':round(end/24,3),'source_offset':round(offset,3)})
                elif imported_row:
                    local_groups.add(imported_row[3] or 'Sem identificação'); local_visual_used=True
                    if timeline is not None:
                        path=imported_row[0]
                        rel=path.relative_to(usage_root).as_posix()
                        info=clip_index.get(path.relative_to(usage_root/'importados').as_posix(),{}) if path.is_relative_to(usage_root/'importados') else {}
                        parts=info.get('source_parts',[]) if isinstance(info,dict) else []
                        source_parts=list(parts) if isinstance(parts,list) else []
                        source_parts.extend(path.relative_to(usage_root).parts[:-1])
                        identity=anime_credit_identity(path,imported_row[3],source_parts)
                        timeline.append({**identity,'start_frame':start,'end_frame':end,'start':round(start/24,3),'end':round(end/24,3),'file':rel,'source_offset':round(offset,3)})
                elif not online_row: local_visual_used=True
                if online_row and credits is not None: credits.append(online_row)
                break
            except Exception as exc:
                log('Mídia inválida: '+asset.name+' — '+str(exc)[:100])
                if imported_row: failed_imports.add(imported_row[0])
                asset=None; licensed_clip=False; online_row=None; offset=0; imported_row=None
                if amv and attempt<max_attempts-1:
                    available=[row for row in imported if row[0] not in failed_imports]
                    imported_row=choose_imported_clip(available,profile,seconds,imported_used,last_anime,index,usage,usage_root,theme,last_path,visual,temporal,anime_counts,diversity)
                    if imported_row:
                        import random
                        asset=imported_row[0]
                        offset=amv_video_offset(temporal.get(imported_row[0],[]),imported_row[2],seconds,profile,theme)
                        if offset is None: offset=amv_clip_offset(imported_row,seconds,temp,profile)
                        log('Tentando outro clipe local: '+asset.name)
        if asset is None:
            if local_only: raise RuntimeError('Sem clipe local válido para completar a montagem.')
            art=temp/f'art_{index:05d}.ppm'
            cinematic_background(art,theme,index+1)
            encode(art)
        clips.append(clip)
    listing=temp/'background_concat.txt'
    listing.write_text(''.join(f"file '{p.name}'\n" for p in clips),encoding='ascii')
    output=temp/'smart_background.mp4'
    run_ffmpeg(['-f','concat','-safe','1','-i',listing.name,'-c','copy',output],cwd=temp)
    if amv and imported_used:
        try: save_anime_usage(usage_root,usage)
        except OSError as exc: log('Não foi possível salvar histórico de clipes: '+str(exc)[:120])
        log(f'AMV: {len(imported_used)} clipes locais diferentes, {len(anime_counts)} animes identificados nesta montagem.')
    if local_visual_used and credits is not None:
        credits.append({'title':'Clipes/imagens da biblioteca local'+(' — grupos: '+', '.join(sorted(local_groups)) if local_groups else ''),'license':'Autoria e licença não verificadas automaticamente','source':'Material fornecido pelo usuário','local':True})
    if open_used and credits is not None:
        credits.append({'title':AMV_CREDIT,'license':'CC BY 4.0','source':AMV_OPEN_SOURCE,'amv_open':True})
    return output

def nvenc_quality_args():
    return ['-c:v','h264_nvenc','-preset','p7','-tune','hq','-rc','vbr','-cq','18','-b:v','0']

def probe_nvenc(size=(1920,1080),log=print):
    """Verify real encoder initialization and output, not merely encoder listing."""
    w,h=size
    log('Testando NVENC em '+str(ffmpeg_path()))
    try:
        run_ffmpeg(['-f','lavfi','-i',f'color=c=black:s={w}x{h}:r=24',
                    '-an','-frames:v','12',*nvenc_quality_args(),'-pix_fmt','yuv420p','-f','null','-'])
        log('NVENC: teste de codificação concluído.')
        return True
    except Exception as exc:
        log('NVENC: teste falhou; diagnóstico FFmpeg completo disponível:\n'+str(exc))
        return False

def render_video(audio, cues, dest, background=None, log=print, size=(1920,1080), background_mode='Estático', library=None, reading_mode='Automático', lyric_delay=0.0, credit_title='', credit_artist='', extra_credits='', lyric_source=''):
    audio=Path(audio).resolve(); dest=Path(dest).resolve(); dest.parent.mkdir(parents=True,exist_ok=True)
    w,h=size
    with tempfile.TemporaryDirectory(prefix='kuro_lyrics_') as folder:
        temp=Path(folder)
        try: _, duration=audio_details(audio)
        except Exception: duration=None
        use_nvenc=_fast_encode and _performance_mode!='Econômico' and probe_nvenc(size,log)
        display_cues=shift_lyric_cues(cues,lyric_delay)
        log('Leitura: '+('rápida' if reading_profile(display_cues,reading_mode) else 'normal')+f'; ajuste da letra {lyric_delay:+.2f}s.')
        write_ass(temp/'lyrics.ass',display_cues,duration,reading_mode)
        smart=None; credits=[]; timeline=[]
        if background_mode in BACKGROUND_MODES[1:]:
            try:
                smart=smart_background(temp,display_cues if background_mode==SENSUAL_MODE else cues,duration,size,background_mode,library,log,credits,audio=audio,timeline=timeline)
            except Exception as exc:
                if background_mode==SENSUAL_MODE: raise
                log('Fundo inteligente indisponível; usando fundo estático: '+str(exc)[:220]); credits.clear(); timeline.clear(); smart=None
                write_ass(temp/'lyrics.ass',display_cues,duration,reading_mode)
        if smart:
            visual=['-i',smart]
        elif background:
            # Local copy avoids Windows drive-letter and special-character filter path issues.
            src=Path(background); bg=temp/('background'+src.suffix.lower()); shutil.copyfile(src,bg)
            visual=['-loop','1','-framerate','24','-i',bg.name]
        else:
            visual=['-f','lavfi','-i',f'color=c=0x141B2D:s={w}x{h}:r=24']
        vf=f'scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},setsar=1,ass=lyrics.ass'
        partial=dest.with_name(dest.stem+'.partial.mp4')
        log('Renderizando o vídeo MP4...')
        try:
            prefix=[*visual,'-i',audio,'-map','0:v:0','-map','1:a:0','-vf',vf]
            suffix=['-pix_fmt','yuv420p','-c:a','aac','-b:a','192k','-movflags','+faststart','-shortest',partial]
            encoded=False
            if use_nvenc:
                try:
                    log('Renderização rápida opcional: NVIDIA NVENC (qualidade visual semelhante, não idêntica).')
                    run_ffmpeg([*prefix,*nvenc_quality_args(),*suffix],cwd=temp)
                    encoded=True
                except RuntimeError as exc:
                    partial.unlink(missing_ok=True)
                    log('NVENC indisponível; voltando ao x264. Diagnóstico FFmpeg:\n'+str(exc))
            if not encoded:
                run_ffmpeg([*prefix,'-c:v','libx264','-preset','veryfast','-crf','20',*suffix],cwd=temp)
            # Keep attribution outside the picture, and save it before the
            # video is eligible for automatic upload or duplicate replacement.
            if not smart and background:
                credits.append({'title':'Imagem de fundo fornecida pelo usuário','license':'Autoria e licença não verificadas automaticamente','source':'Biblioteca local','local':True})
            description=build_credit_description(audio,credits,credit_title,credit_artist,extra_credits,lyric_source)
            description=add_amv_timeline(description,timeline)
            if timeline:
                dest.with_suffix('.clipes.json').write_text(json.dumps({'fps':24,'identification':'Nomes de arquivos e pastas; não verificados','clips':timeline},ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            dest.with_suffix('.fontes.txt').write_text(description+'\n',encoding='utf-8')
            log('Créditos salvos para a descrição do YouTube.')
            os.replace(partial,dest)
        finally:
            partial.unlink(missing_ok=True)
    log(f'Vídeo salvo: {dest}')
    return dest

def new_output(audio):
    OUTPUT.mkdir(exist_ok=True)
    stem=re.sub(r'[<>:"/\\|?*\x00-\x1f]','_',clean_name(audio.stem)).strip(' .')[:100] or 'musica'
    return OUTPUT / f'{stem} - Lyrics - {uuid.uuid4().hex[:6]}.mp4'

def video_title(audio):
    base=tidy_music_title(re.sub(r'[<>\x00-\x1f]',' ',clean_name(audio.stem)).strip()) or 'Música'
    if len(base)>91:
        shorter=base[:91].rsplit(' ',1)[0].strip(' -–—') or base[:91]
        if shorter.count('(')>shorter.count(')'): shorter=shorter.rsplit('(',1)[0].strip() or shorter[:90]+')'
        base=shorter
    return base+' (Letra)'

def credentials(log, interactive=True, allow_delete=False, allow_playlist=False):
    from google.oauth2.credentials import Credentials
    from google.auth.transport.requests import Request
    from google.auth.exceptions import RefreshError
    from google_auth_oauthlib.flow import InstalledAppFlow
    scopes=SCOPES+['https://www.googleapis.com/auth/youtube.force-ssl'] if allow_delete or allow_playlist else SCOPES
    token=ROOT/'token_replace.json' if allow_delete else ROOT/'token_playlist.json' if allow_playlist else TOKEN
    creds=None
    if token.exists():
        try: creds=Credentials.from_authorized_user_file(str(token),scopes)
        except (ValueError,OSError): pass
    if creds and creds.expired and creds.refresh_token:
        try: creds.refresh(Request())
        except RefreshError: creds=None
    if not creds or not creds.valid:
        if not interactive: raise RuntimeError('Conecte a conta do YouTube primeiro.')
        if not CLIENT.is_file(): raise RuntimeError('Falta client_secret.json. Veja a configuração do YouTube no LEIA-ME.')
        log('Autorize a conta do canal no navegador. Não compartilhe o token.')
        flow=InstalledAppFlow.from_client_secrets_file(str(CLIENT),scopes)
        creds=flow.run_local_server(port=0, access_type='offline', prompt='consent', timeout_seconds=300)
    token.write_text(creds.to_json(), encoding='utf-8')
    if os.name!='nt': token.chmod(0o600)
    return creds

PLAYLIST_MODES=('Desativado','Por gênero','Por artista','Por estilo AMV','Manual')

def playlist_metadata(audio,cues,mode):
    try: tags,_=audio_details(audio)
    except Exception: tags={}
    artist=tags.get('artist','').strip()
    if not artist and ' - ' in Path(audio).stem: artist=Path(audio).stem.split(' - ',1)[0].strip()
    genre=tags.get('genre','').strip()
    key=norm(genre)
    aliases={'mpb':'MPB','musica popular brasileira':'MPB','brazilian popular music':'MPB','rock':'Rock','pop':'Pop','sertanejo':'Sertanejo','pagode':'Pagode','samba':'Samba','funk':'Funk','gospel':'Gospel','forro':'Forró','rap':'Rap','hip hop':'Hip-hop','hiphop':'Hip-hop','reggae':'Reggae','romantico':'Romântico'}
    genre=aliases.get(key,genre)
    profile=amv_profile(cues,mode) if mode in AMV_MODES else ''
    return {'genre':genre[:100],'artist':artist[:100],'amv':profile}

def playlist_target(record,mode,manual=''):
    if mode=='Desativado': return ''
    if mode=='Manual':
        name=manual.strip()
        if not name: raise ValueError('Informe o nome ou ID da playlist.')
        return name[:150]
    meta=(record or {}).get('playlist_meta',{})
    if mode=='Por gênero': return 'Karaokê - '+(meta.get('genre') or 'Sem gênero')
    if mode=='Por artista': return 'Karaokê - '+(meta.get('artist') or 'Artista desconhecido')
    if mode=='Por estilo AMV':
        return {'romance':'AMV Romance','acao':'AMV Ação','neutro':'AMV Variado'}.get(meta.get('amv'),'Karaokê - Geral')
    return ''

def playlist_service(log):
    from googleapiclient.discovery import build
    return build('youtube','v3',credentials=credentials(log,allow_playlist=True),cache_discovery=False)

def owned_playlists(service):
    rows=[]; page=None
    while True:
        response=service.playlists().list(part='snippet,status',mine=True,maxResults=50,**({'pageToken':page} if page else {})).execute()
        rows.extend(response.get('items',[])); page=response.get('nextPageToken')
        if not page: return rows

def list_playlist_choices(log):
    return [(row['id'],row['snippet']['title']) for row in owned_playlists(playlist_service(log))]

def ensure_playlist_item(service,playlist_id,video_id):
    existing=service.playlistItems().list(part='id',playlistId=playlist_id,videoId=video_id,maxResults=1).execute().get('items',[])
    if not existing:
        service.playlistItems().insert(part='snippet',body={'snippet':{'playlistId':playlist_id,'resourceId':{'kind':'youtube#video','videoId':video_id}}}).execute()

def playlist_video_info(service,video_id):
    items=service.videos().list(part='snippet,status',id=video_id).execute().get('items',[])
    channels=service.channels().list(part='id',mine=True).execute().get('items',[])
    if not items or items[0].get('snippet',{}).get('channelId') not in {row['id'] for row in channels}:
        raise ValueError('A conta autorizada para playlists não corresponde ao canal do vídeo.')
    return items[0]

def check_playlist_visibility(row,video_privacy):
    if row.get('status',{}).get('privacyStatus')!='private' and video_privacy!='public':
        raise ValueError('Vídeo não público: use uma playlist privada para evitar exposição.')

def add_video_playlist(video_id,target,log):
    from urllib.parse import urlparse,parse_qs
    if not target: return
    service=playlist_service(log)
    video=playlist_video_info(service,video_id)
    rows=owned_playlists(service)
    if target.startswith('https://') or target.startswith('http://'):
        url=urlparse(target)
        if url.hostname not in ('youtube.com','www.youtube.com','m.youtube.com'):
            raise ValueError('URL de playlist inválida.')
        target=parse_qs(url.query).get('list',[''])[0]
        if not target: raise ValueError('URL sem ID de playlist.')
        matches=[row for row in rows if row['id']==target]
        if not matches: raise ValueError('Playlist não encontrada neste canal.')
    elif target.startswith('ID:'):
        target=target[3:].strip()
        matches=[row for row in rows if row['id']==target]
        if not matches: raise ValueError('Playlist não encontrada neste canal.')
    else:
        matches=[row for row in rows if row['id']==target]
        if not matches: matches=[row for row in rows if row.get('snippet',{}).get('title','').casefold()==target.casefold()]
        if not matches:
            row=service.playlists().insert(part='snippet,status',body={'snippet':{'title':target[:150],'description':'Playlist organizada pelo Kuro Lyrics.'},'status':{'privacyStatus':'private'}}).execute()
            matches=[row]
    if len(matches)!=1: raise ValueError('Existem playlists com o mesmo nome. Selecione a playlist pelo ID.')
    row=matches[0]
    check_playlist_visibility(row,video.get('status',{}).get('privacyStatus'))
    ensure_playlist_item(service,row['id'],video_id)
    log('Adicionado à playlist: '+row.get('snippet',{}).get('title',row['id']))

def transfer_video_playlists(service,old_id,new_id,new_privacy,log,rows):
    # Discover actual memberships, including playlists edited manually.
    for row in rows:
        pid=row['id']
        items=service.playlistItems().list(part='id',playlistId=pid,videoId=old_id,maxResults=1).execute().get('items',[])
        if items:
            check_playlist_visibility(row,new_privacy)
            ensure_playlist_item(service,pid,new_id)
            log('Playlist preservada: '+row.get('snippet',{}).get('title',pid))

def credit_clean(value):
    # YouTube does not allow literal angle brackets in descriptions.
    from html import unescape
    value=unescape(str(value or ''))
    value=re.sub(r'<[^>]*>','',value)
    return re.sub(r'\s+',' ',value.replace('<','').replace('>','')).strip()


def build_credit_description(audio,visuals,credit_title='',credit_artist='',extra_credits='',lyric_source=''):
    """Only credit known metadata and clearly label unverified source names."""
    try: tags,_=audio_details(audio)
    except Exception: tags={}
    music=['CRÉDITOS DA MÚSICA']
    title=credit_clean(credit_title or tags.get('title'))
    artist=credit_clean(credit_artist or tags.get('artist') or tags.get('performer'))
    if title: music.append('Música: '+title)
    if artist: music.append('Artista/intérprete (informação fornecida ou metadados): '+artist)
    if not title or not artist:
        music.append('Identificação pelo nome do arquivo (não verificada): '+credit_clean(Path(audio).stem)[:350])
    for key,label in (('composer','Composição'),('lyricist','Letra'),('album','Álbum'),('copyright','Direitos informados no arquivo')):
        value=credit_clean(tags.get(key))
        if value: music.append(label+': '+value)
    if lyric_source: music.append('Fonte da letra: '+credit_clean(lyric_source))
    else: music.append('Fonte da letra: não identificada automaticamente.')
    sections=['Lyric video para prática de canto. Edição e sincronização: Kuro Lyrics.','\n'.join(music)]
    if extra_credits.strip():
        sections.append('CRÉDITOS ADICIONAIS INFORMADOS PELO USUÁRIO\n'+'\n'.join(credit_clean(line) for line in extra_credits.splitlines() if line.strip()))
    known=[]; local=[]
    for row in visuals:
        if row.get('amv_open'):
            line=AMV_CREDIT
        else:
            title=credit_clean(row.get('title'))
            author=credit_clean(row.get('artist') or row.get('author'))
            license_name=credit_clean(row.get('license'))
            source=credit_clean(row.get('source'))
            line=' — '.join(v for v in (title,author,license_name,source) if v)
        if line: (local if row.get('local') else known).append(line)
    visual=list(dict.fromkeys(known+local))
    if visual: sections.append('CRÉDITOS VISUAIS\n'+'\n'.join(visual))
    sections.append('Os direitos das obras pertencem aos respectivos titulares. A atribuição não substitui autorização de uso.')
    return '\n\n'.join(sections)


def upload_description(video,title):
    sidecar=Path(video).with_suffix('.fontes.txt')
    try: saved=sidecar.read_text(encoding='utf-8').strip()
    except (OSError,ValueError): saved=''
    if saved.startswith('Lyric video para prática de canto.'):
        description=saved
    else:
        # Legacy renders contain visual credits only, or no sidecar.
        description=('Lyric video para prática de canto. Edição e sincronização: Kuro Lyrics.\n\n'
                     'CRÉDITOS DA MÚSICA\nIdentificação pelo título do vídeo (não verificada): '+credit_clean(title))
        if saved: description+='\n\nCRÉDITOS VISUAIS\n'+saved
        description+='\n\nOs direitos das obras pertencem aos respectivos titulares. A atribuição não substitui autorização de uso.'
    description=description.replace('<','').replace('>','')
    # Never silently discard required attribution to fit the API.
    if len(description.encode('utf-8'))>5000:
        raise RuntimeError('Os créditos excedem o limite de 5.000 bytes da descrição. Revise o arquivo .fontes.txt antes de publicar; nenhum crédito foi descartado.')
    return description


def tag_cost(tags):
    return sum(len(t)+(2 if ' ' in t else 0) for t in tags)+max(0,len(tags)-1)


def tidy_music_title(base):
    base=credit_clean(base)
    base=re.sub(r'(?i)\bdublad[oa]\s+pt\s*[-_]?\s*br\b','Dublado PT-BR',base)
    base=re.sub(r'(?i)\(fansing[_ ]cover\)?\s*$','(Fansing Cover)',base)
    if base.count('(')==base.count(')')+1: base+=')'
    return base


def music_hashtags(base,is_lyric):
    parts=re.split(r'\s+[–—-]\s+',base,maxsplit=1)
    first=parts[0]
    # Separate song/series/version rather than concatenating an entire title.
    subtitles=re.findall(r'\(([^()]*)\)',first)
    song=re.sub(r'\([^()]*\)',' ',first)
    song=re.sub(r'(?i)\b(?:dublad[oa]|pt\s*[-_]?\s*br|versão em português)\b',' ',song).strip()
    values=[song]
    for sub in subtitles:
        sub=re.sub(r'(?i)^a\s+|\s+song$','',sub).strip()
        if sub: values.append(sub)
    if len(parts)==2:
        other=re.sub(r'\([^()]*\)',' ',parts[1])
        values.extend(re.split(r'\s*&\s*|\s+feat\.?\s+|\s+ft\.?\s+',other,flags=re.I))
    if is_translated_cover(base): values.append('PTBR')
    if is_lyric: values.append('Letra')
    hashtags=[]
    for value in values:
        words=re.findall(r'[^\W_]+',value,flags=re.UNICODE)
        token=''.join(w[:1].upper()+w[1:] for w in words)
        if 2<=len(token)<=32 and len(words)<=5:
            hashtags.append('#'+token)
    return list(dict.fromkeys(hashtags))[:7]


def natural_video_description(description,base,is_lyric):
    """Short, informal structure; retain personal comments and actual credits."""
    original=description
    raw_base=credit_clean(base)
    base=tidy_music_title(raw_base)
    if not base: return original
    display=re.sub(r'\s+[–—-]\s+',' — ',base)
    def key(value):
        return norm(tidy_music_title(value)).replace('pt br','ptbr')
    base_key=key(base)
    generic={norm('Acompanhe a letra de '+base+' e cante junto.'),
             norm('Confira '+base+'.')}
    rows=[]; previous_hashtags=[]
    has_song=False
    for line in description.splitlines():
        stripped=line.strip()
        if stripped.startswith('Identificação pelo nome do arquivo (não verificada): '):
            identified=stripped.split(': ',1)[1]
            if key(identified)==base_key:
                continue
            # A different filename can contain real additional identification.
            line='Nome do arquivo: '+identified
        elif stripped in ('Fonte da letra: Letra sincronizada salva localmente; origem original não verificada.',
                          'Fonte da letra: não identificada automaticamente.'):
            continue
        elif stripped.startswith('Clipes/imagens da biblioteca local — grupos: ') and stripped.endswith(' — Autoria e licença não verificadas automaticamente — Material fornecido pelo usuário'):
            groups=stripped[len('Clipes/imagens da biblioteca local — grupos: '):-len(' — Autoria e licença não verificadas automaticamente — Material fornecido pelo usuário')]
            line='Clipes: '+groups+' (autoria e licença não confirmadas).'
        elif stripped=='Os direitos das obras pertencem aos respectivos titulares. A atribuição não substitui autorização de uso.':
            line='Direitos reservados aos titulares das obras. Créditos não substituem autorização.'
        # Replace only the old automatic, oversized title-derived hashtags.
        elif re.fullmatch(r'(?:#[\w]+\s*)+',stripped):
            legacy=[]
            for piece in re.split(r'\s+[–—-]\s+',raw_base):
                token=''.join(w[:1].upper()+w[1:] for w in re.findall(r'[^\W_]+',piece))
                if len(token)>25: legacy.append(('#'+token).casefold())
            previous_hashtags.extend(t for t in stripped.split() if t.casefold() not in legacy)
            continue
        if stripped in ('Lyric video gerado para prática de canto.',
                        'Lyric video para prática de canto.'):
            continue
        if stripped=='Lyric video para prática de canto. Edição e sincronização: Kuro Lyrics.':
            line='Edição e sincronização: Kuro Lyrics.'
        elif norm(stripped) in generic:
            continue
        elif stripped.startswith('Identificação pelo título: ') and norm(stripped[len('Identificação pelo título: '):])==base_key:
            continue
        elif stripped.startswith('Identificação pelo título do vídeo (não verificada): '):
            identified=stripped[len('Identificação pelo título do vídeo (não verificada): '):]
            identified=re.sub(r'(?i)\s*[•|–—-]\s*lyrics\s*$','',identified)
            if norm(identified)==base_key: continue
        elif stripped=='Fonte da letra: não identificada automaticamente.':
            continue
        if stripped=='CRÉDITOS DA MÚSICA': line='Créditos da música:'
        elif stripped=='CRÉDITOS VISUAIS': line='Créditos dos clipes e imagens:'
        elif stripped=='CRÉDITOS ADICIONAIS INFORMADOS PELO USUÁRIO': line='Créditos adicionais:'
        if key(line)==base_key or key(line)==('musica '+base_key):
            if has_song: continue
            has_song=True
            if key(line)==base_key: line=display
        rows.append(line)
    # Remove empty automatic credit headings, not actual credit entries.
    cleaned=[]
    for i,line in enumerate(rows):
        if line.strip()=='Créditos da música:':
            following=next((v.strip() for v in rows[i+1:] if v.strip()),'')
            if not following or following.startswith(('Créditos dos clipes','Créditos adicionais','Os direitos','Direitos reservados','Edição e sincronização','#')):
                continue
        cleaned.append(line)
    text=re.sub(r'\n{3,}','\n\n','\n'.join(cleaned)).strip()
    if not has_song:
        # Keep personal text first; insert the track before automatic credit blocks.
        match=re.search(r'(?m)^(?:Edição e sincronização: Kuro Lyrics\.|Créditos da música:|Créditos dos clipes e imagens:|Créditos adicionais:)',text)
        if match:
            first=text[:match.start()].strip(); rest=text[match.start():].strip()
            text='\n\n'.join(v for v in (first,display,rest) if v)
        else:
            text='\n\n'.join(v for v in (text,display) if v)
    hashtags=music_hashtags(base,is_lyric)
    existing={m.casefold() for m in re.findall(r'#[\w]+',text)}
    added=[]
    for tag in previous_hashtags+hashtags:
        if tag.casefold() not in existing:
            added.append(tag); existing.add(tag.casefold())
    if added: text+='\n\n'+' '.join(added)
    if len(text.encode('utf-8'))>5000 or '<' in text or '>' in text:
        return original
    return text


def suggest_video_metadata(snippet,force_lyric=False,registered=False):
    """Short Portuguese metadata, without fabricated opinions or credits."""
    title=str(snippet.get('title',''))
    description=str(snippet.get('description',''))
    tags=list(snippet.get('tags') or [])
    suffix=r'(?i)(?:\s*[•|–—-]\s*lyrics|\s*\((?:letra|lyrics|lyric video)\))\s*$'
    old_intros=('Lyric video gerado para prática de canto.','Lyric video para prática de canto.')
    is_lyric=bool(re.search(suffix,title)) or description.startswith(old_intros) or registered or force_lyric
    is_music=str(snippet.get('categoryId',''))=='10' or is_lyric
    if not is_music: return {'title':title,'description':description,'tags':tags}
    base=re.sub(suffix,'',title).strip() or title
    natural_title=tidy_music_title(base)
    new_title=natural_title+' (Letra)' if is_lyric and len(natural_title)+8<=100 else natural_title if len(natural_title)<=100 and not is_lyric else title
    description=natural_video_description(description,base,is_lyric)
    candidates=[base]
    parts=[v.strip() for v in re.split(r'\s+[–—-]\s+',base) if v.strip()]
    candidates.extend(parts)
    if is_lyric:
        candidates.extend([base+' letra','letra de música','lyric video','letra sincronizada'])
        if len(parts)==2: candidates.extend([parts[0]+' '+parts[1]+' letra',parts[1]+' letra'])
    else:
        candidates.append(base+' música')
    if is_translated_cover(base): candidates.extend(['versão em português','cover PT-BR'])
    if re.search(r'(?i)\bAMV\b',base): candidates.append('AMV')
    seen={t.casefold() for t in tags}
    for t in candidates:
        t=credit_clean(t).strip()
        if t and t.casefold() not in seen and tag_cost(tags+[t])<=500:
            tags.append(t); seen.add(t.casefold())
    return {'title':new_title,'description':description,'tags':tags}


def metadata_registered_ids():
    """Only locally recorded uploads are automatically classified as lyric videos."""
    found=set()
    for path in INDEX.glob('*.mp4.json'):
        try:
            row=read_record(OUTPUT/path.name[:-5])
            vid=row.get('youtube_id','') if row else ''
            if re.fullmatch(r'[A-Za-z0-9_-]{11}',vid): found.add(vid)
        except (OSError,ValueError,TypeError): continue
    return found


def list_channel_metadata(log):
    service=playlist_service(log)
    channels=service.channels().list(part='id,snippet,contentDetails',mine=True).execute().get('items',[])
    rows=[]; seen=set()
    for channel in channels:
        pid=channel.get('contentDetails',{}).get('relatedPlaylists',{}).get('uploads')
        if not pid: continue
        page=None
        while True:
            result=service.playlistItems().list(part='contentDetails',playlistId=pid,maxResults=50,**({'pageToken':page} if page else {})).execute()
            ids=[v.get('contentDetails',{}).get('videoId') for v in result.get('items',[])]
            ids=[v for v in ids if v and v not in seen]
            seen.update(ids)
            if ids:
                videos=service.videos().list(part='snippet',id=','.join(ids)).execute().get('items',[])
                rows.extend(v for v in videos if v.get('snippet',{}).get('channelId')==channel['id'])
            page=result.get('nextPageToken')
            if not page: break
    log(f'{len(rows)} vídeos do canal carregados para revisão de metadados.')
    return rows


def update_channel_metadata(edits,log):
    """Update only snippet, after ownership and stale-content checks."""
    service=playlist_service(log)
    owned={v['id'] for v in service.channels().list(part='id',mine=True).execute().get('items',[])}
    ok=0; failed=0
    backup_dir=OUTPUT/'.metadata_backups'
    backup_dir.mkdir(parents=True,exist_ok=True)
    for old,proposed in edits:
        vid=old['id']; original=old['snippet']
        try:
            title=proposed['title'].strip(); description=proposed['description']; tags=proposed['tags']
            if not title or len(title)>100 or any(c in title+description for c in '<>') or len(description.encode('utf-8'))>5000 or tag_cost(tags)>500 or any(not t.strip() or '<' in t or '>' in t for t in tags):
                raise ValueError('Título, descrição ou tags fora dos limites do YouTube.')
            current=service.videos().list(part='snippet',id=vid).execute().get('items',[])
            if not current or current[0]['snippet'].get('channelId') not in owned: raise ValueError('Vídeo não pertence à conta autorizada.')
            snippet=current[0]['snippet']
            if any(snippet.get(k)!=original.get(k) for k in ('title','description','tags','categoryId','defaultLanguage','defaultAudioLanguage')):
                raise ValueError('Metadados mudaram desde a revisão. Recarregue o vídeo.')
            payload={k:snippet[k] for k in ('categoryId','defaultLanguage','defaultAudioLanguage') if k in snippet}
            payload.update(title=title,description=description,tags=tags)
            backup=backup_dir/(vid+'-'+uuid.uuid4().hex[:8]+'.json')
            backup.write_text(json.dumps({'id':vid,'snippet':snippet},ensure_ascii=False,indent=2),encoding='utf-8')
            service.videos().update(part='snippet',body={'id':vid,'snippet':payload}).execute()
            ok+=1; log('Metadados atualizados: '+title)
        except Exception as exc:
            failed+=1; log('Não alterado ('+vid+'): '+str(exc)[:300])
    log(f'Metadados: {ok} atualizados, {failed} não alterados. Cópias originais em videos/.metadata_backups.')
    return ok,failed


def upload_video(video, title, privacy, log):
    from googleapiclient.discovery import build
    from googleapiclient.http import MediaFileUpload
    from googleapiclient.errors import HttpError
    if privacy not in ('private','unlisted','public'): raise ValueError('Visibilidade inválida.')
    service=build('youtube','v3',credentials=credentials(log),cache_discovery=False)
    description=upload_description(video,title)
    log('Descrição do YouTube preparada com créditos da música e das fontes disponíveis.')
    suggested=suggest_video_metadata({'title':title,'description':description,'categoryId':'10'},registered=True)
    body={'snippet':{'title':suggested['title'],'description':suggested['description'],'tags':suggested['tags'],'categoryId':'10'},'status':{'privacyStatus':privacy}}
    request=service.videos().insert(part='snippet,status',body=body,media_body=MediaFileUpload(str(video),mimetype='video/mp4',chunksize=8*1024*1024,resumable=True),notifySubscribers=False)
    response=None; retries=0
    log('Enviando vídeo ao YouTube...')
    while response is None:
        try:
            status,response=request.next_chunk(num_retries=2)
            retries=0
            if status: log(f'Upload: {status.progress():.0%}')
        except HttpError as exc:
            if exc.resp.status not in (429,500,502,503,504) or retries>=3: raise
            retries+=1; time.sleep(2**retries)
    if not response.get('id'): raise RuntimeError('YouTube não retornou o ID do vídeo. Verifique o Studio antes de repetir.')
    return 'https://www.youtube.com/watch?v='+response['id']


# Local provenance: no lyrics, audio or credentials are stored in the index.
INDEX = OUTPUT / '.kuro_index'
REPLACE_REMOTE = OUTPUT / '.replace_youtube'
REPLACE_PUBLIC = OUTPUT / '.replace_youtube_public'

def file_digest(path):
    h=hashlib.sha256()
    with Path(path).open('rb') as f:
        for chunk in iter(lambda:f.read(1024*1024),b''):
            h.update(chunk)
    return h.hexdigest()

def record_path(video):
    video=Path(video)
    if video.parent.resolve()!=OUTPUT.resolve() or video.suffix.lower()!='.mp4':
        raise ValueError('Arquivo fora da pasta de vídeos do Kuro Lyrics.')
    return INDEX/(video.name+'.json')

def write_record(record):
    path=record_path(OUTPUT/record['file'])
    INDEX.mkdir(parents=True,exist_ok=True)
    temp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    try:
        temp.write_text(json.dumps(record,ensure_ascii=False),encoding='utf-8')
        os.replace(temp,path)
    finally:
        temp.unlink(missing_ok=True)

def read_record(video):
    path=record_path(video)
    try:
        record=json.loads(path.read_text(encoding='utf-8'))
        if isinstance(record,dict) and record.get('schema')==1 and record.get('file')==Path(video).name:
            return record
    except (OSError,ValueError):
        pass
    return None

def register_video(audio, cues, video, mode='Estático'):
    audio,video=Path(audio),Path(video)
    lyric=norm(' '.join(c.text for c in sorted(cues,key=lambda x:x.start)))
    record={'schema':1,'file':video.name,'title':norm(clean_name(audio.stem)),
            'lyric_hash':hashlib.sha256(lyric.encode('utf-8')).hexdigest() if len(lyric.split())>=8 else '',
            'source_hash':file_digest(audio),'output_hash':file_digest(video),
            'created':time.time(),'youtube_id':'','playlist_meta':playlist_metadata(audio,cues,mode)}
    write_record(record)
    return record

def duplicates(record):
    if not record: return []
    found=[]
    for path in INDEX.glob('*.mp4.json'):
        old=read_record(OUTPUT/path.name[:-5])
        if not old or old['file']==record['file']: continue
        if not isinstance(old.get('created'),(float,int)) or old['created']>=record['created']: continue
        same_source=bool(record.get('source_hash') and record['source_hash'] in (old.get('source_hash'),old.get('output_hash')))
        same_lyric=bool(record.get('lyric_hash') and record['lyric_hash']==old.get('lyric_hash') and record.get('title') and record['title']==old.get('title'))
        if same_source or same_lyric: found.append(old)
    return found

def replace_local(record,log):
    if not record: return
    new=OUTPUT/record['file']
    if not new.is_file() or file_digest(new)!=record.get('output_hash'): return
    for old in duplicates(record):
        path=OUTPUT/old['file']
        try:
            if path.parent.resolve()!=OUTPUT.resolve() or path.is_symlink() or not path.is_file(): continue
            if file_digest(path)!=old.get('output_hash'):
                log('Cópia anterior alterada manualmente; preservada: '+path.name)
                continue
            path.unlink()
            log('Cópia local anterior excluída: '+path.name)
        except OSError as exc: log('Cópia local preservada: '+str(exc))

def remote_enabled():
    return REPLACE_REMOTE.is_file()

def set_remote_enabled(enabled):
    if enabled:
        OUTPUT.mkdir(parents=True,exist_ok=True)
        REPLACE_REMOTE.touch()
    else:
        REPLACE_REMOTE.unlink(missing_ok=True)
        REPLACE_PUBLIC.unlink(missing_ok=True)

def public_replace_enabled():
    return remote_enabled() and REPLACE_PUBLIC.is_file()

def set_public_replace_enabled(enabled):
    if enabled:
        if not remote_enabled(): raise ValueError('Ative primeiro a exclusão de duplicados do YouTube.')
        REPLACE_PUBLIC.touch()
    else:
        REPLACE_PUBLIC.unlink(missing_ok=True)

def replace_youtube(record,log):
    if not record or not remote_enabled():
        log('Exclusão de duplicados do YouTube desativada ou sem registro.')
        return
    new_id=record.get('youtube_id','')
    if not isinstance(new_id,str) or not re.fullmatch(r'[A-Za-z0-9_-]{11}',new_id):
        log('Este vídeo não tem um envio registrado no YouTube. Nenhum vídeo excluído.'); return
    old_records=[old for old in duplicates(record) if isinstance(old.get('youtube_id'),str)
                 and re.fullmatch(r'[A-Za-z0-9_-]{11}',old['youtube_id'])
                 and old['youtube_id']!=new_id]
    if not old_records:
        log('Nenhum duplicado anterior registrado no YouTube encontrado.'); return
    try:
        from googleapiclient.discovery import build
        service=build('youtube','v3',credentials=credentials(log,allow_delete=True),cache_discovery=False)
        log('Verificando o processamento do novo vídeo antes de excluir versões anteriores...')
        new=None
        for attempt in range(12):
            if not remote_enabled(): return
            items=service.videos().list(part='snippet,status,processingDetails',id=new_id).execute().get('items',[])
            if not items: break
            candidate=items[0]
            status=candidate.get('status',{})
            if status.get('privacyStatus') not in ('private','unlisted','public'):
                log('Visibilidade do novo vídeo não confirmada.'); break
            if status.get('privacyStatus')=='public' and not public_replace_enabled():
                log('Novo vídeo público; habilite a opção de incluir públicos.'); break
            if status.get('uploadStatus') in ('failed','rejected','deleted'): break
            if status.get('uploadStatus')=='processed' and candidate.get('processingDetails',{}).get('processingStatus')=='succeeded':
                new=candidate; break
            if attempt<11: time.sleep(5)
        if not new:
            log('Novo vídeo ainda não confirmado como processado; versões anteriores do YouTube preservadas.')
            return
        channel=new.get('snippet',{}).get('channelId')
        if not channel: return
        new_privacy=new.get('status',{}).get('privacyStatus')
        # Failure to enumerate or copy memberships must preserve old uploads.
        playlist_rows=owned_playlists(service)
        for old in old_records:
            if not remote_enabled(): return
            vid=old['youtube_id']
            try:
                items=service.videos().list(part='snippet,status',id=vid).execute().get('items',[])
                if not items: continue
                info=items[0]
                if info.get('snippet',{}).get('channelId')!=channel:
                    log('Vídeo de outro canal; preservado: '+vid); continue
                old_privacy=info.get('status',{}).get('privacyStatus')
                if old_privacy=='public':
                    if not public_replace_enabled() or new_privacy!='public':
                        log('Vídeo público preservado: exige autorização e substituto público processado: '+vid); continue
                elif old_privacy not in ('private','unlisted'):
                    log('Visibilidade desconhecida; preservado: '+vid); continue
                transfer_video_playlists(service,vid,new_id,new_privacy,log,playlist_rows)
                if not remote_enabled(): return
                service.videos().delete(id=vid).execute()
                old['youtube_id']=''
                write_record(old)
                log('Versão anterior excluída do YouTube: '+vid)
            except Exception as exc:
                log('Vídeo anterior preservado ou exclusão não confirmada: '+str(exc)[:180])
    except Exception as exc:
        log('Exclusão no YouTube não concluída; versões anteriores preservadas: '+str(exc)[:220])

def finish_video(video,title,privacy,upload,local_replace,log,on_uploaded,playlist_mode='Desativado',playlist_manual=''):
    record=read_record(video)
    target=playlist_target(record,playlist_mode,playlist_manual) if upload else ''
    if upload:
        existing=(record or {}).get('youtube_id','')
        if existing and re.fullmatch(r'[A-Za-z0-9_-]{11}',existing):
            url='https://www.youtube.com/watch?v='+existing
            log('Envio já registrado; não será reenviado.')
        else: url=upload_video(video,title,privacy,log)
        on_uploaded(url)
        if record:
            record['youtube_id']=url.rsplit('=',1)[-1]
            try: write_record(record)
            except OSError as exc:
                log('Upload concluído, mas registro local não salvo; duplicados preservados: '+str(exc))
                return
        if target:
            try: add_video_playlist(url.rsplit('=',1)[-1],target,log)
            except Exception as exc:
                log('Vídeo enviado, mas playlist pendente. Use Adicionar à playlist para tentar novamente: '+str(exc)[:220]); return
    if record and local_replace:
        try: replace_local(record,log)
        except Exception as exc: log('Não foi possível limpar as cópias anteriores: '+str(exc)[:180])
    if upload and record: replace_youtube(record,log)
