"""Local lyric-video creation and opt-in YouTube upload."""
from pathlib import Path
import math, os, re, shutil, subprocess, tempfile, time, uuid
import json, unicodedata, textwrap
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

def ffmpeg_path():
    import imageio_ffmpeg
    return shutil.which('ffmpeg') or imageio_ffmpeg.get_ffmpeg_exe()

def run_ffmpeg(args, cwd=None):
    cmd = [ffmpeg_path(), '-hide_banner', '-loglevel', 'error', '-nostdin', '-y', *map(str,args)]
    kwargs = {'cwd': cwd, 'capture_output': True, 'text': True, 'encoding': 'utf-8', 'errors': 'replace'}
    if os.name == 'nt':
        kwargs['creationflags'] = subprocess.CREATE_NO_WINDOW
    result = subprocess.run(cmd, **kwargs)
    if result.returncode:
        raise RuntimeError('FFmpeg: ' + result.stderr[-3500:])

def read_lrc(path):
    return parse_lrc(path.read_text(encoding='utf-8-sig'))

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
    return [Cue(t, min(t+10, rows[i+1][0]) if i+1<len(rows) else t+6, s) for i,(t,s) in enumerate(rows) if s]

def norm(text):
    text = unicodedata.normalize('NFKD', str(text or '').casefold())
    return ' '.join(re.findall(r'[^\W_]+', ''.join(c for c in text if not unicodedata.combining(c))))

def clean_name(text):
    text = re.sub(r'\s*\[[A-Za-z0-9_-]{11}\]\s*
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
    for key in ('title','artist'):
        m = re.search(r'^\s*'+key+r'\s*:\s*(.+)$', info, re.M | re.I)
        if m: tags[key] = clean_name(m[1].strip())
    return tags, duration

def online_cues(audio, log):
    # Only track metadata and duration leave the computer, never audio or credentials.
    tags, duration = audio_details(audio)
    if not duration or not 1 <= duration <= 3600: return []
    title, artist = tags.get('title',''), tags.get('artist','')
    name = clean_name(audio.stem)
    query = clean_name(' '.join([title, artist])) if title else name
    if not query: return []
    log('Procurando letra sincronizada na LRCLIB: '+query)
    # Search plain text instead of punctuation from generated filenames.
    params = {'track_name':title,'artist_name':artist} if title and artist else {'q':re.sub(r'\s*[-–—]\s*',' ',query)}
    req = Request('https://lrclib.net/api/search?'+urlencode(params), headers={'User-Agent':'KuroLyrics/1.3.1 (https://github.com/kurofunways-cpu/Kuro-Lyrics)','Accept':'application/json'})
    with urlopen(req, timeout=12) as res:
        records = json.loads(res.read(2_000_000))
    matches=[]
    different_durations=[]
    unsynced=0
    for row in records if isinstance(records,list) else []:
        if not isinstance(row,dict) or row.get('instrumental'): continue
        rt, ra = norm(row.get('trackName')), norm(row.get('artistName'))
        if not rt or not ra: continue
        q=norm(query)
        if title and artist:
            if norm(title)!=rt or norm(artist)!=ra: continue
            score=3
        elif q in (rt+' '+ra, ra+' '+rt): score=3
        elif q==rt: score=1
        else: continue
        if not row.get('syncedLyrics'):
            unsynced+=1
            continue
        try: diff=abs(float(row.get('duration'))-duration)
        except (ValueError,TypeError): continue
        if diff>3:
            different_durations.append(float(row['duration']))
            continue
        cues=parse_lrc(row['syncedLyrics'])
        if not cues or cues[-1].start>duration+1: continue
        matches.append((score,diff,rt,ra,cues,row))
    if not matches:
        if different_durations:
            nearest=min(different_durations,key=lambda d:abs(d-duration))
            log(f'Letra encontrada para outra duração ({nearest:.0f}s; seu áudio: {duration:.0f}s). Usando IA para evitar dessincronização.')
        elif unsynced:
            log('Letra encontrada sem tempos sincronizados. Usando IA.')
        else:
            log('Nenhuma letra sincronizada correspondente encontrada na LRCLIB.')
        return []
    matches.sort(key=lambda x:(-x[0],x[1]))
    best=matches[0]
    if best[0]==1 and any(x[3]!=best[3] for x in matches):
        log('Mais de um artista encontrado; usando IA para evitar letra errada.')
        return []
    log('Letra sincronizada encontrada: '+str(best[5].get('trackName'))+' — '+str(best[5].get('artistName')))
    return best[4]

def get_cues(audio, model_size, language, log):
    lrc = audio.with_suffix('.lrc')
    if lrc.is_file():
        log('Usando letra sincronizada local (.lrc).')
        cues = read_lrc(lrc)
        if not cues: raise RuntimeError('O arquivo LRC não contém letras com tempos válidos.')
        return cues
    try:
        cues=online_cues(audio,log)
        if cues: return cues
        log('Sem letra online com correspondência segura. Usando IA.')
    except Exception as exc:
        log('Busca online indisponível. Usando IA: '+str(exc)[:180])
    from faster_whisper import WhisperModel
    log(f'Carregando modelo {model_size}. Na primeira vez, será baixado pela internet.')
    model = WhisperModel(model_size, device='cpu', compute_type='int8', download_root=str(ROOT/'models'))
    log('Reconhecendo a voz e sincronizando as frases...')
    # Decodifica com FFmpeg para evitar incompatibilidades da API PyAV.
    import numpy as np
    with tempfile.TemporaryDirectory(prefix='kuro_audio_') as folder:
        pcm = Path(folder) / 'audio.f32'
        run_ffmpeg(['-i', audio, '-map', '0:a:0', '-vn', '-ac', '1', '-ar', '16000', '-f', 'f32le', pcm])
        samples = np.fromfile(pcm, dtype='<f4')
    if not samples.size: raise RuntimeError('O arquivo nao contem audio valido.')
    segments, info = model.transcribe(samples, language=language or None, task='transcribe', beam_size=5,
                                      word_timestamps=True, condition_on_previous_text=False,
                                      vad_filter=False)
    cues=[]
    for seg in segments:
        words = [w for w in (seg.words or []) if w.start is not None and w.end is not None and w.word.strip()]
        if not words:
            if seg.text.strip(): cues.append(Cue(seg.start,seg.end,seg.text.strip()))
            continue
        group=[]
        def flush():
            if group:
                cues.append(Cue(group[0].start,group[-1].end, ''.join(w.word for w in group).strip(),
                                tuple((w.start,w.end) for w in group)))
                group.clear()
        for w in words:
            if group and (len(''.join(x.word for x in group)+w.word)>96 or w.end-group[0].start>8.5 or w.start-group[-1].end>2.5):
                flush()
            group.append(w)
            if w.word.rstrip().endswith(('.', '!', '?', '。', '！', '？')): flush()
        flush()
        log(f'Letra reconhecida até {int(seg.end)//60:02d}:{int(seg.end)%60:02d}')
    if not cues: raise RuntimeError('Não foi possível reconhecer a letra. Você pode usar um arquivo .lrc sincronizado ao lado do áudio.')
    return cues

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
                result[-1]=Cue(prev.start,max(prev.end,c.end),prev.text.rstrip()+' '+c.text.lstrip(),times)
                continue
        result.append(c)
    return result

def ass_time(seconds):
    n = max(0, round(seconds*100)); h,n=divmod(n,360000); m,n=divmod(n,6000); s,cs=divmod(n,100)
    return f'{h}:{m:02d}:{s:02d}.{cs:02d}'

def ass_text(text):
    # Remove ASS control characters to avoid unintended styling from lyric text.
    return text.replace('\\','／').replace('{','（').replace('}','）').replace('\r',' ').replace('\n',' ')

def write_ass(path, cues, duration=None):
    header='''[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
WrapStyle: 2
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Lyrics,Arial,62,&H00FFFFFF,&H0000FFFF,&H00101010,&H90000000,-1,0,0,0,100,100,0,0,1,4,2,5,100,100,60,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
'''
    cues=join_fragments(cues)
    if not cues: raise RuntimeError('Não há letras válidas para renderizar.')
    # Five complete lines, with the current verse in yellow and later verses below.
    # Transitions move the visible list up one row while the reading order is top to bottom.
    lines=[]
    times=[]
    for c in cues:
        t=max(0,c.start-0.18)
        times.append(max(t,times[-1]+.02) if times else t)
    def word_times(c):
        return c.word_times if len(c.word_times)==len(c.text.split()) else ()
    def row_text(c, sung=None):
        # Wrap complete words only; identical wrapping for every highlight state.
        parts=textwrap.wrap(c.text,width=52,break_long_words=False,break_on_hyphens=False) or ['']
        fs=min(62,max(1,int(124/max(1,len(parts)))),max(1,int(1580/(max(1,max(map(len,parts)))*0.82))))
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
    def event(start,end,j,active,y0,y1=None):
        if end-start<.009: return
        c=cues[j]; wt=word_times(c) if j==active else ()
        sung=sum(1 for a,b in wt if a<=start+.005) if wt else None
        text,fs=row_text(c,sung)
        if j==active: color,alpha='&H58E8FF&','&H00&'
        elif j<active: color,alpha='&HFFFFFF&','&H65&'
        else: color,alpha='&HFFFFFF&','&H25&'
        pos=rf'\pos(960,{y0})' if y1 is None else rf'\move(960,{y0},960,{y1})'
        tags=rf'{{\an5{pos}\clip(80,115,1840,965)\fs{fs}\1c{color}\1a{alpha}}}'
        lines.append(f'Dialogue: 0,{ass_time(start)},{ass_time(end)},Lyrics,,0,0,0,,{tags}{text}')
    def visible(start,end,active,animate=False):
        for j in range(max(0,active-3 if animate else active-2),min(len(cues),active+3)):
            y=540+(j-active)*164
            event(start,end,j,active,y+164 if animate else y,y if animate else None)
    def pause_indicator(a,b):
        if b-a<.009: return
        # A separate, small indicator; never insert pauses into lyric text.
        tags=r'{\an5\pos(960,638)\fs32\1c&HFFFFFF&\1a&H35&}'
        lines.append(f'Dialogue: 1,{ass_time(a)},{ass_time(b)},Lyrics,,0,0,0,,{tags}• • •')
    if times[0]>0:
        visible(0,times[0],-1)
        if times[0]>1: pause_indicator(0,times[0])
    for i,start in enumerate(times):
        c=cues[i]
        end=times[i+1] if i+1<len(times) else max(c.end+3,start+6,duration or 0)
        slide=min(.24,(end-start)*.40) if i else 0
        if slide>=.02: visible(start,start+slide,i,True)
        steady=start+slide
        wt=word_times(c)
        points=sorted({steady,end,*(a for a,b in wt if steady<a<end)})
        for a,b in zip(points,points[1:]):
            visible(a,b,i)
        # Word timestamps are genuine when obtained from Whisper. LRC-only
        # lyrics have line timing, so do not invent word-by-word timing.
        for (_,prev_end),(next_start,_) in zip(wt,wt[1:]):
            if next_start-prev_end>=.8:
                pause_indicator(max(steady,prev_end+.20),min(end,next_start))
        if end-c.end>=.9:
            pause_indicator(max(steady,c.end+.20),end)
    path.write_text(header+'\n'.join(lines)+'\n',encoding='utf-8-sig')

def render_video(audio, cues, dest, background=None, log=print, size=(1920,1080)):
    audio=Path(audio).resolve(); dest=Path(dest).resolve(); dest.parent.mkdir(parents=True,exist_ok=True)
    w,h=size
    with tempfile.TemporaryDirectory(prefix='kuro_lyrics_') as folder:
        temp=Path(folder)
        try: _, duration=audio_details(audio)
        except Exception: duration=None
        write_ass(temp/'lyrics.ass', cues, duration)
        if background:
            # Local copy avoids Windows drive-letter and special-character filter path issues.
            src=Path(background); bg=temp/('background'+src.suffix.lower()); shutil.copyfile(src,bg)
            visual=['-loop','1','-framerate','24','-i',bg.name]
        else:
            visual=['-f','lavfi','-i',f'color=c=0x141B2D:s={w}x{h}:r=24']
        vf=f'scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},setsar=1,ass=lyrics.ass'
        partial=dest.with_name(dest.stem+'.partial.mp4')
        log('Renderizando o vídeo MP4...')
        try:
            run_ffmpeg([*visual,'-i',audio,'-map','0:v:0','-map','1:a:0','-vf',vf,'-c:v','libx264','-preset','veryfast','-crf','20','-pix_fmt','yuv420p','-c:a','aac','-b:a','192k','-movflags','+faststart','-shortest',partial], cwd=temp)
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
    return (re.sub(r'[<>\x00-\x1f]',' ',clean_name(audio.stem)).strip()[:86] or 'Música')+' • Lyrics'

def credentials(log, interactive=True):
    from google.oauth2.credentials import Credentials
    from google.auth.transport.requests import Request
    from google.auth.exceptions import RefreshError
    from google_auth_oauthlib.flow import InstalledAppFlow
    creds=None
    if TOKEN.exists():
        try: creds=Credentials.from_authorized_user_file(str(TOKEN),SCOPES)
        except (ValueError,OSError): pass
    if creds and creds.expired and creds.refresh_token:
        try: creds.refresh(Request())
        except RefreshError: creds=None
    if not creds or not creds.valid:
        if not interactive: raise RuntimeError('Conecte a conta do YouTube primeiro.')
        if not CLIENT.is_file(): raise RuntimeError('Falta client_secret.json. Veja a configuração do YouTube no LEIA-ME.')
        log('Autorize a conta do canal no navegador. Não compartilhe o token.')
        flow=InstalledAppFlow.from_client_secrets_file(str(CLIENT),SCOPES)
        creds=flow.run_local_server(port=0, access_type='offline', prompt='consent', timeout_seconds=300)
    TOKEN.write_text(creds.to_json(), encoding='utf-8')
    if os.name!='nt': TOKEN.chmod(0o600)
    return creds

def upload_video(video, title, privacy, log):
    from googleapiclient.discovery import build
    from googleapiclient.http import MediaFileUpload
    from googleapiclient.errors import HttpError
    if privacy not in ('private','unlisted','public'): raise ValueError('Visibilidade inválida.')
    service=build('youtube','v3',credentials=credentials(log),cache_discovery=False)
    body={'snippet':{'title':title,'description':'Lyric video gerado para prática de canto.','categoryId':'10'},'status':{'privacyStatus':privacy}}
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
, '', text)
    text = re.sub(r'(?i)(?:\s*[-–—]\s*Lyrics\s*[-–—]\s*[0-9a-f]{6})+\s*
    text = re.sub(r'(?i)\b(?:official\s+(?:music\s+)?(?:video|audio)|video\s+oficial|áudio\s+oficial|lyric\s+video|lyrics|karaoke|letra|hd|4k)\b', ' ', text)
    return re.sub(r'\s+', ' ', text).strip(' -–—_()[]•')

def audio_details(audio):
    kwargs = {'capture_output': True, 'text': True, 'encoding': 'utf-8', 'errors': 'replace', 'timeout': 15}
    if os.name == 'nt': kwargs['creationflags'] = subprocess.CREATE_NO_WINDOW
    result = subprocess.run([ffmpeg_path(), '-hide_banner', '-i', str(audio)], **kwargs)
    info = result.stderr
    m = re.search(r'Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)', info)
    duration = int(m[1])*3600 + int(m[2])*60 + float(m[3]) if m else None
    tags = {}
    for key in ('title','artist'):
        m = re.search(r'^\s*'+key+r'\s*:\s*(.+)$', info, re.M | re.I)
        if m: tags[key] = clean_name(m[1].strip())
    return tags, duration

def online_cues(audio, log):
    # Only track metadata and duration leave the computer, never audio or credentials.
    tags, duration = audio_details(audio)
    if not duration or not 1 <= duration <= 3600: return []
    title, artist = tags.get('title',''), tags.get('artist','')
    name = clean_name(audio.stem)
    query = clean_name(' '.join([title, artist])) if title else name
    if not query: return []
    log('Procurando letra sincronizada na LRCLIB: '+query)
    params = {'track_name':title,'artist_name':artist} if title and artist else {'q':query}
    req = Request('https://lrclib.net/api/search?'+urlencode(params), headers={'User-Agent':'KuroLyrics/1.3 (https://github.com/kurofunways-cpu/Kuro-Lyrics)','Accept':'application/json'})
    with urlopen(req, timeout=12) as res:
        records = json.loads(res.read(2_000_000))
    matches=[]
    for row in records if isinstance(records,list) else []:
        if not isinstance(row,dict) or not row.get('syncedLyrics') or row.get('instrumental'): continue
        try: diff=abs(float(row.get('duration'))-duration)
        except (ValueError,TypeError): continue
        if diff>3: continue
        rt, ra = norm(row.get('trackName')), norm(row.get('artistName'))
        if not rt or not ra: continue
        q=norm(query)
        if title and artist:
            if norm(title)!=rt or norm(artist)!=ra: continue
            score=3
        elif q in (rt+' '+ra, ra+' '+rt): score=3
        elif q==rt: score=1
        else: continue
        cues=parse_lrc(row['syncedLyrics'])
        if not cues or cues[-1].start>duration+1: continue
        matches.append((score,diff,rt,ra,cues,row))
    if not matches: return []
    matches.sort(key=lambda x:(-x[0],x[1]))
    best=matches[0]
    if best[0]==1 and any(x[3]!=best[3] for x in matches):
        log('Mais de um artista encontrado; usando IA para evitar letra errada.')
        return []
    log('Letra sincronizada encontrada: '+str(best[5].get('trackName'))+' — '+str(best[5].get('artistName')))
    return best[4]

def get_cues(audio, model_size, language, log):
    lrc = audio.with_suffix('.lrc')
    if lrc.is_file():
        log('Usando letra sincronizada local (.lrc).')
        cues = read_lrc(lrc)
        if not cues: raise RuntimeError('O arquivo LRC não contém letras com tempos válidos.')
        return cues
    try:
        cues=online_cues(audio,log)
        if cues: return cues
        log('Sem letra online com correspondência segura. Usando IA.')
    except Exception as exc:
        log('Busca online indisponível. Usando IA: '+str(exc)[:180])
    from faster_whisper import WhisperModel
    log(f'Carregando modelo {model_size}. Na primeira vez, será baixado pela internet.')
    model = WhisperModel(model_size, device='cpu', compute_type='int8', download_root=str(ROOT/'models'))
    log('Reconhecendo a voz e sincronizando as frases...')
    # Decodifica com FFmpeg para evitar incompatibilidades da API PyAV.
    import numpy as np
    with tempfile.TemporaryDirectory(prefix='kuro_audio_') as folder:
        pcm = Path(folder) / 'audio.f32'
        run_ffmpeg(['-i', audio, '-map', '0:a:0', '-vn', '-ac', '1', '-ar', '16000', '-f', 'f32le', pcm])
        samples = np.fromfile(pcm, dtype='<f4')
    if not samples.size: raise RuntimeError('O arquivo nao contem audio valido.')
    segments, info = model.transcribe(samples, language=language or None, task='transcribe', beam_size=5,
                                      word_timestamps=True, condition_on_previous_text=False,
                                      vad_filter=False)
    cues=[]
    for seg in segments:
        words = [w for w in (seg.words or []) if w.start is not None and w.end is not None and w.word.strip()]
        if not words:
            if seg.text.strip(): cues.append(Cue(seg.start,seg.end,seg.text.strip()))
            continue
        group=[]
        def flush():
            if group:
                cues.append(Cue(group[0].start,group[-1].end, ''.join(w.word for w in group).strip(),
                                tuple((w.start,w.end) for w in group)))
                group.clear()
        for w in words:
            if group and (len(''.join(x.word for x in group)+w.word)>96 or w.end-group[0].start>8.5 or w.start-group[-1].end>2.5):
                flush()
            group.append(w)
            if w.word.rstrip().endswith(('.', '!', '?', '。', '！', '？')): flush()
        flush()
        log(f'Letra reconhecida até {int(seg.end)//60:02d}:{int(seg.end)%60:02d}')
    if not cues: raise RuntimeError('Não foi possível reconhecer a letra. Você pode usar um arquivo .lrc sincronizado ao lado do áudio.')
    return cues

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
                result[-1]=Cue(prev.start,max(prev.end,c.end),prev.text.rstrip()+' '+c.text.lstrip(),times)
                continue
        result.append(c)
    return result

def ass_time(seconds):
    n = max(0, round(seconds*100)); h,n=divmod(n,360000); m,n=divmod(n,6000); s,cs=divmod(n,100)
    return f'{h}:{m:02d}:{s:02d}.{cs:02d}'

def ass_text(text):
    # Remove ASS control characters to avoid unintended styling from lyric text.
    return text.replace('\\','／').replace('{','（').replace('}','）').replace('\r',' ').replace('\n',' ')

def write_ass(path, cues, duration=None):
    header='''[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
WrapStyle: 2
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Lyrics,Arial,62,&H00FFFFFF,&H0000FFFF,&H00101010,&H90000000,-1,0,0,0,100,100,0,0,1,4,2,5,100,100,60,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
'''
    cues=join_fragments(cues)
    if not cues: raise RuntimeError('Não há letras válidas para renderizar.')
    # Five complete lines, with the current verse in yellow and later verses below.
    # Transitions move the visible list up one row while the reading order is top to bottom.
    lines=[]
    times=[]
    for c in cues:
        t=max(0,c.start-0.18)
        times.append(max(t,times[-1]+.02) if times else t)
    def word_times(c):
        return c.word_times if len(c.word_times)==len(c.text.split()) else ()
    def row_text(c, sung=None):
        # Wrap complete words only; identical wrapping for every highlight state.
        parts=textwrap.wrap(c.text,width=52,break_long_words=False,break_on_hyphens=False) or ['']
        fs=min(62,max(1,int(124/max(1,len(parts)))),max(1,int(1580/(max(1,max(map(len,parts)))*0.82))))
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
    def event(start,end,j,active,y0,y1=None):
        if end-start<.009: return
        c=cues[j]; wt=word_times(c) if j==active else ()
        sung=sum(1 for a,b in wt if a<=start+.005) if wt else None
        text,fs=row_text(c,sung)
        if j==active: color,alpha='&H58E8FF&','&H00&'
        elif j<active: color,alpha='&HFFFFFF&','&H65&'
        else: color,alpha='&HFFFFFF&','&H25&'
        pos=rf'\pos(960,{y0})' if y1 is None else rf'\move(960,{y0},960,{y1})'
        tags=rf'{{\an5{pos}\clip(80,115,1840,965)\fs{fs}\1c{color}\1a{alpha}}}'
        lines.append(f'Dialogue: 0,{ass_time(start)},{ass_time(end)},Lyrics,,0,0,0,,{tags}{text}')
    def visible(start,end,active,animate=False):
        for j in range(max(0,active-3 if animate else active-2),min(len(cues),active+3)):
            y=540+(j-active)*164
            event(start,end,j,active,y+164 if animate else y,y if animate else None)
    def pause_indicator(a,b):
        if b-a<.009: return
        # A separate, small indicator; never insert pauses into lyric text.
        tags=r'{\an5\pos(960,638)\fs32\1c&HFFFFFF&\1a&H35&}'
        lines.append(f'Dialogue: 1,{ass_time(a)},{ass_time(b)},Lyrics,,0,0,0,,{tags}• • •')
    if times[0]>0:
        visible(0,times[0],-1)
        if times[0]>1: pause_indicator(0,times[0])
    for i,start in enumerate(times):
        c=cues[i]
        end=times[i+1] if i+1<len(times) else max(c.end+3,start+6,duration or 0)
        slide=min(.24,(end-start)*.40) if i else 0
        if slide>=.02: visible(start,start+slide,i,True)
        steady=start+slide
        wt=word_times(c)
        points=sorted({steady,end,*(a for a,b in wt if steady<a<end)})
        for a,b in zip(points,points[1:]):
            visible(a,b,i)
        # Word timestamps are genuine when obtained from Whisper. LRC-only
        # lyrics have line timing, so do not invent word-by-word timing.
        for (_,prev_end),(next_start,_) in zip(wt,wt[1:]):
            if next_start-prev_end>=.8:
                pause_indicator(max(steady,prev_end+.20),min(end,next_start))
        if end-c.end>=.9:
            pause_indicator(max(steady,c.end+.20),end)
    path.write_text(header+'\n'.join(lines)+'\n',encoding='utf-8-sig')

def render_video(audio, cues, dest, background=None, log=print, size=(1920,1080)):
    audio=Path(audio).resolve(); dest=Path(dest).resolve(); dest.parent.mkdir(parents=True,exist_ok=True)
    w,h=size
    with tempfile.TemporaryDirectory(prefix='kuro_lyrics_') as folder:
        temp=Path(folder)
        try: _, duration=audio_details(audio)
        except Exception: duration=None
        write_ass(temp/'lyrics.ass', cues, duration)
        if background:
            # Local copy avoids Windows drive-letter and special-character filter path issues.
            src=Path(background); bg=temp/('background'+src.suffix.lower()); shutil.copyfile(src,bg)
            visual=['-loop','1','-framerate','24','-i',bg.name]
        else:
            visual=['-f','lavfi','-i',f'color=c=0x141B2D:s={w}x{h}:r=24']
        vf=f'scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},setsar=1,ass=lyrics.ass'
        partial=dest.with_name(dest.stem+'.partial.mp4')
        log('Renderizando o vídeo MP4...')
        try:
            run_ffmpeg([*visual,'-i',audio,'-map','0:v:0','-map','1:a:0','-vf',vf,'-c:v','libx264','-preset','veryfast','-crf','20','-pix_fmt','yuv420p','-c:a','aac','-b:a','192k','-movflags','+faststart','-shortest',partial], cwd=temp)
            os.replace(partial,dest)
        finally:
            partial.unlink(missing_ok=True)
    log(f'Vídeo salvo: {dest}')
    return dest

def new_output(audio):
    OUTPUT.mkdir(exist_ok=True)
    stem=re.sub(r'[<>:"/\\|?*\x00-\x1f]','_',audio.stem).strip(' .')[:100] or 'musica'
    return OUTPUT / f'{stem} - Lyrics - {uuid.uuid4().hex[:6]}.mp4'

def video_title(audio):
    return (re.sub(r'[<>\x00-\x1f]',' ',audio.stem).strip()[:86] or 'Música')+' • Lyrics'

def credentials(log, interactive=True):
    from google.oauth2.credentials import Credentials
    from google.auth.transport.requests import Request
    from google.auth.exceptions import RefreshError
    from google_auth_oauthlib.flow import InstalledAppFlow
    creds=None
    if TOKEN.exists():
        try: creds=Credentials.from_authorized_user_file(str(TOKEN),SCOPES)
        except (ValueError,OSError): pass
    if creds and creds.expired and creds.refresh_token:
        try: creds.refresh(Request())
        except RefreshError: creds=None
    if not creds or not creds.valid:
        if not interactive: raise RuntimeError('Conecte a conta do YouTube primeiro.')
        if not CLIENT.is_file(): raise RuntimeError('Falta client_secret.json. Veja a configuração do YouTube no LEIA-ME.')
        log('Autorize a conta do canal no navegador. Não compartilhe o token.')
        flow=InstalledAppFlow.from_client_secrets_file(str(CLIENT),SCOPES)
        creds=flow.run_local_server(port=0, access_type='offline', prompt='consent', timeout_seconds=300)
    TOKEN.write_text(creds.to_json(), encoding='utf-8')
    if os.name!='nt': TOKEN.chmod(0o600)
    return creds

def upload_video(video, title, privacy, log):
    from googleapiclient.discovery import build
    from googleapiclient.http import MediaFileUpload
    from googleapiclient.errors import HttpError
    if privacy not in ('private','unlisted','public'): raise ValueError('Visibilidade inválida.')
    service=build('youtube','v3',credentials=credentials(log),cache_discovery=False)
    body={'snippet':{'title':title,'description':'Lyric video gerado para prática de canto.','categoryId':'10'},'status':{'privacyStatus':privacy}}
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
, '', text)
    text = re.sub(r'(?i)\b(?:official\s+(?:music\s+)?(?:video|audio)|video\s+oficial|áudio\s+oficial|lyric\s+video|lyrics|karaoke|letra|hd|4k)\b', ' ', text)
    return re.sub(r'\s+', ' ', text).strip(' -–—_()[]•')

def audio_details(audio):
    kwargs = {'capture_output': True, 'text': True, 'encoding': 'utf-8', 'errors': 'replace', 'timeout': 15}
    if os.name == 'nt': kwargs['creationflags'] = subprocess.CREATE_NO_WINDOW
    result = subprocess.run([ffmpeg_path(), '-hide_banner', '-i', str(audio)], **kwargs)
    info = result.stderr
    m = re.search(r'Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)', info)
    duration = int(m[1])*3600 + int(m[2])*60 + float(m[3]) if m else None
    tags = {}
    for key in ('title','artist'):
        m = re.search(r'^\s*'+key+r'\s*:\s*(.+)$', info, re.M | re.I)
        if m: tags[key] = clean_name(m[1].strip())
    return tags, duration

def online_cues(audio, log):
    # Only track metadata and duration leave the computer, never audio or credentials.
    tags, duration = audio_details(audio)
    if not duration or not 1 <= duration <= 3600: return []
    title, artist = tags.get('title',''), tags.get('artist','')
    name = clean_name(audio.stem)
    query = clean_name(' '.join([title, artist])) if title else name
    if not query: return []
    log('Procurando letra sincronizada na LRCLIB: '+query)
    params = {'track_name':title,'artist_name':artist} if title and artist else {'q':query}
    req = Request('https://lrclib.net/api/search?'+urlencode(params), headers={'User-Agent':'KuroLyrics/1.3 (https://github.com/kurofunways-cpu/Kuro-Lyrics)','Accept':'application/json'})
    with urlopen(req, timeout=12) as res:
        records = json.loads(res.read(2_000_000))
    matches=[]
    for row in records if isinstance(records,list) else []:
        if not isinstance(row,dict) or not row.get('syncedLyrics') or row.get('instrumental'): continue
        try: diff=abs(float(row.get('duration'))-duration)
        except (ValueError,TypeError): continue
        if diff>3: continue
        rt, ra = norm(row.get('trackName')), norm(row.get('artistName'))
        if not rt or not ra: continue
        q=norm(query)
        if title and artist:
            if norm(title)!=rt or norm(artist)!=ra: continue
            score=3
        elif q in (rt+' '+ra, ra+' '+rt): score=3
        elif q==rt: score=1
        else: continue
        cues=parse_lrc(row['syncedLyrics'])
        if not cues or cues[-1].start>duration+1: continue
        matches.append((score,diff,rt,ra,cues,row))
    if not matches: return []
    matches.sort(key=lambda x:(-x[0],x[1]))
    best=matches[0]
    if best[0]==1 and any(x[3]!=best[3] for x in matches):
        log('Mais de um artista encontrado; usando IA para evitar letra errada.')
        return []
    log('Letra sincronizada encontrada: '+str(best[5].get('trackName'))+' — '+str(best[5].get('artistName')))
    return best[4]

def get_cues(audio, model_size, language, log):
    lrc = audio.with_suffix('.lrc')
    if lrc.is_file():
        log('Usando letra sincronizada local (.lrc).')
        cues = read_lrc(lrc)
        if not cues: raise RuntimeError('O arquivo LRC não contém letras com tempos válidos.')
        return cues
    try:
        cues=online_cues(audio,log)
        if cues: return cues
        log('Sem letra online com correspondência segura. Usando IA.')
    except Exception as exc:
        log('Busca online indisponível. Usando IA: '+str(exc)[:180])
    from faster_whisper import WhisperModel
    log(f'Carregando modelo {model_size}. Na primeira vez, será baixado pela internet.')
    model = WhisperModel(model_size, device='cpu', compute_type='int8', download_root=str(ROOT/'models'))
    log('Reconhecendo a voz e sincronizando as frases...')
    # Decodifica com FFmpeg para evitar incompatibilidades da API PyAV.
    import numpy as np
    with tempfile.TemporaryDirectory(prefix='kuro_audio_') as folder:
        pcm = Path(folder) / 'audio.f32'
        run_ffmpeg(['-i', audio, '-map', '0:a:0', '-vn', '-ac', '1', '-ar', '16000', '-f', 'f32le', pcm])
        samples = np.fromfile(pcm, dtype='<f4')
    if not samples.size: raise RuntimeError('O arquivo nao contem audio valido.')
    segments, info = model.transcribe(samples, language=language or None, task='transcribe', beam_size=5,
                                      word_timestamps=True, condition_on_previous_text=False,
                                      vad_filter=False)
    cues=[]
    for seg in segments:
        words = [w for w in (seg.words or []) if w.start is not None and w.end is not None and w.word.strip()]
        if not words:
            if seg.text.strip(): cues.append(Cue(seg.start,seg.end,seg.text.strip()))
            continue
        group=[]
        def flush():
            if group:
                cues.append(Cue(group[0].start,group[-1].end, ''.join(w.word for w in group).strip(),
                                tuple((w.start,w.end) for w in group)))
                group.clear()
        for w in words:
            if group and (len(''.join(x.word for x in group)+w.word)>96 or w.end-group[0].start>8.5 or w.start-group[-1].end>2.5):
                flush()
            group.append(w)
            if w.word.rstrip().endswith(('.', '!', '?', '。', '！', '？')): flush()
        flush()
        log(f'Letra reconhecida até {int(seg.end)//60:02d}:{int(seg.end)%60:02d}')
    if not cues: raise RuntimeError('Não foi possível reconhecer a letra. Você pode usar um arquivo .lrc sincronizado ao lado do áudio.')
    return cues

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
                result[-1]=Cue(prev.start,max(prev.end,c.end),prev.text.rstrip()+' '+c.text.lstrip(),times)
                continue
        result.append(c)
    return result

def ass_time(seconds):
    n = max(0, round(seconds*100)); h,n=divmod(n,360000); m,n=divmod(n,6000); s,cs=divmod(n,100)
    return f'{h}:{m:02d}:{s:02d}.{cs:02d}'

def ass_text(text):
    # Remove ASS control characters to avoid unintended styling from lyric text.
    return text.replace('\\','／').replace('{','（').replace('}','）').replace('\r',' ').replace('\n',' ')

def write_ass(path, cues, duration=None):
    header='''[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
WrapStyle: 2
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Lyrics,Arial,62,&H00FFFFFF,&H0000FFFF,&H00101010,&H90000000,-1,0,0,0,100,100,0,0,1,4,2,5,100,100,60,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
'''
    cues=join_fragments(cues)
    if not cues: raise RuntimeError('Não há letras válidas para renderizar.')
    # Five complete lines, with the current verse in yellow and later verses below.
    # Transitions move the visible list up one row while the reading order is top to bottom.
    lines=[]
    times=[]
    for c in cues:
        t=max(0,c.start-0.18)
        times.append(max(t,times[-1]+.02) if times else t)
    def word_times(c):
        return c.word_times if len(c.word_times)==len(c.text.split()) else ()
    def row_text(c, sung=None):
        # Wrap complete words only; identical wrapping for every highlight state.
        parts=textwrap.wrap(c.text,width=52,break_long_words=False,break_on_hyphens=False) or ['']
        fs=min(62,max(1,int(124/max(1,len(parts)))),max(1,int(1580/(max(1,max(map(len,parts)))*0.82))))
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
    def event(start,end,j,active,y0,y1=None):
        if end-start<.009: return
        c=cues[j]; wt=word_times(c) if j==active else ()
        sung=sum(1 for a,b in wt if a<=start+.005) if wt else None
        text,fs=row_text(c,sung)
        if j==active: color,alpha='&H58E8FF&','&H00&'
        elif j<active: color,alpha='&HFFFFFF&','&H65&'
        else: color,alpha='&HFFFFFF&','&H25&'
        pos=rf'\pos(960,{y0})' if y1 is None else rf'\move(960,{y0},960,{y1})'
        tags=rf'{{\an5{pos}\clip(80,115,1840,965)\fs{fs}\1c{color}\1a{alpha}}}'
        lines.append(f'Dialogue: 0,{ass_time(start)},{ass_time(end)},Lyrics,,0,0,0,,{tags}{text}')
    def visible(start,end,active,animate=False):
        for j in range(max(0,active-3 if animate else active-2),min(len(cues),active+3)):
            y=540+(j-active)*164
            event(start,end,j,active,y+164 if animate else y,y if animate else None)
    def pause_indicator(a,b):
        if b-a<.009: return
        # A separate, small indicator; never insert pauses into lyric text.
        tags=r'{\an5\pos(960,638)\fs32\1c&HFFFFFF&\1a&H35&}'
        lines.append(f'Dialogue: 1,{ass_time(a)},{ass_time(b)},Lyrics,,0,0,0,,{tags}• • •')
    if times[0]>0:
        visible(0,times[0],-1)
        if times[0]>1: pause_indicator(0,times[0])
    for i,start in enumerate(times):
        c=cues[i]
        end=times[i+1] if i+1<len(times) else max(c.end+3,start+6,duration or 0)
        slide=min(.24,(end-start)*.40) if i else 0
        if slide>=.02: visible(start,start+slide,i,True)
        steady=start+slide
        wt=word_times(c)
        points=sorted({steady,end,*(a for a,b in wt if steady<a<end)})
        for a,b in zip(points,points[1:]):
            visible(a,b,i)
        # Word timestamps are genuine when obtained from Whisper. LRC-only
        # lyrics have line timing, so do not invent word-by-word timing.
        for (_,prev_end),(next_start,_) in zip(wt,wt[1:]):
            if next_start-prev_end>=.8:
                pause_indicator(max(steady,prev_end+.20),min(end,next_start))
        if end-c.end>=.9:
            pause_indicator(max(steady,c.end+.20),end)
    path.write_text(header+'\n'.join(lines)+'\n',encoding='utf-8-sig')

def render_video(audio, cues, dest, background=None, log=print, size=(1920,1080)):
    audio=Path(audio).resolve(); dest=Path(dest).resolve(); dest.parent.mkdir(parents=True,exist_ok=True)
    w,h=size
    with tempfile.TemporaryDirectory(prefix='kuro_lyrics_') as folder:
        temp=Path(folder)
        try: _, duration=audio_details(audio)
        except Exception: duration=None
        write_ass(temp/'lyrics.ass', cues, duration)
        if background:
            # Local copy avoids Windows drive-letter and special-character filter path issues.
            src=Path(background); bg=temp/('background'+src.suffix.lower()); shutil.copyfile(src,bg)
            visual=['-loop','1','-framerate','24','-i',bg.name]
        else:
            visual=['-f','lavfi','-i',f'color=c=0x141B2D:s={w}x{h}:r=24']
        vf=f'scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},setsar=1,ass=lyrics.ass'
        partial=dest.with_name(dest.stem+'.partial.mp4')
        log('Renderizando o vídeo MP4...')
        try:
            run_ffmpeg([*visual,'-i',audio,'-map','0:v:0','-map','1:a:0','-vf',vf,'-c:v','libx264','-preset','veryfast','-crf','20','-pix_fmt','yuv420p','-c:a','aac','-b:a','192k','-movflags','+faststart','-shortest',partial], cwd=temp)
            os.replace(partial,dest)
        finally:
            partial.unlink(missing_ok=True)
    log(f'Vídeo salvo: {dest}')
    return dest

def new_output(audio):
    OUTPUT.mkdir(exist_ok=True)
    stem=re.sub(r'[<>:"/\\|?*\x00-\x1f]','_',audio.stem).strip(' .')[:100] or 'musica'
    return OUTPUT / f'{stem} - Lyrics - {uuid.uuid4().hex[:6]}.mp4'

def video_title(audio):
    return (re.sub(r'[<>\x00-\x1f]',' ',audio.stem).strip()[:86] or 'Música')+' • Lyrics'

def credentials(log, interactive=True):
    from google.oauth2.credentials import Credentials
    from google.auth.transport.requests import Request
    from google.auth.exceptions import RefreshError
    from google_auth_oauthlib.flow import InstalledAppFlow
    creds=None
    if TOKEN.exists():
        try: creds=Credentials.from_authorized_user_file(str(TOKEN),SCOPES)
        except (ValueError,OSError): pass
    if creds and creds.expired and creds.refresh_token:
        try: creds.refresh(Request())
        except RefreshError: creds=None
    if not creds or not creds.valid:
        if not interactive: raise RuntimeError('Conecte a conta do YouTube primeiro.')
        if not CLIENT.is_file(): raise RuntimeError('Falta client_secret.json. Veja a configuração do YouTube no LEIA-ME.')
        log('Autorize a conta do canal no navegador. Não compartilhe o token.')
        flow=InstalledAppFlow.from_client_secrets_file(str(CLIENT),SCOPES)
        creds=flow.run_local_server(port=0, access_type='offline', prompt='consent', timeout_seconds=300)
    TOKEN.write_text(creds.to_json(), encoding='utf-8')
    if os.name!='nt': TOKEN.chmod(0o600)
    return creds

def upload_video(video, title, privacy, log):
    from googleapiclient.discovery import build
    from googleapiclient.http import MediaFileUpload
    from googleapiclient.errors import HttpError
    if privacy not in ('private','unlisted','public'): raise ValueError('Visibilidade inválida.')
    service=build('youtube','v3',credentials=credentials(log),cache_discovery=False)
    body={'snippet':{'title':title,'description':'Lyric video gerado para prática de canto.','categoryId':'10'},'status':{'privacyStatus':privacy}}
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
