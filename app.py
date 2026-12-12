import os, queue, subprocess, sys, threading, traceback, webbrowser, json, tempfile, time, re
from pathlib import Path
import tkinter as tk
from tkinter import ttk, filedialog, messagebox, simpledialog
import core

from html.parser import HTMLParser
from urllib.parse import urlsplit, urlunsplit
from urllib.request import Request, build_opener, HTTPRedirectHandler

LETRAS_HOSTS={'letras.mus.br','www.letras.mus.br','letras.com','www.letras.com'}
AUDIO_TYPES={'.mp3','.wav','.m4a','.flac','.ogg','.opus','.aac','.wma','.mp4','.webm'}

def checked_url(value, letras=False):
    p=urlsplit(value.strip())
    host=(p.hostname or '').lower()
    if p.scheme!='https' or not host or p.username or p.password or p.port not in (None,443):
        raise ValueError('Use uma URL HTTPS sem credenciais.')
    if letras:
        if host not in LETRAS_HOSTS or len(p.path.strip('/').split('/'))!=2:
            raise ValueError('Use o link de uma música do Letras.mus.br.')
        return urlunsplit(('https',host,p.path,'',''))
    if any(host==d or host.endswith('.'+d) for d in ('youtube.com','youtu.be','googlevideo.com','spotify.com','scdn.co','deezer.com')):
        raise ValueError('Use um arquivo autorizado, não um player de streaming.')
    if Path(p.path).suffix.lower() not in AUDIO_TYPES:
        raise ValueError('A URL precisa apontar diretamente para um arquivo de áudio ou vídeo.')
    return urlunsplit(('https',host,p.path,p.query,''))

class LetrasParser(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.meta=''; self.depth=0; self.paragraph=False; self.parts=[]; self.ignore=0; self.found=False
    def handle_starttag(self,tag,attrs):
        a=dict(attrs)
        if tag=='meta' and a.get('property')=='og:title': self.meta=a.get('content') or ''
        if tag=='div':
            if self.depth: self.depth+=1
            elif not self.found and set((a.get('class') or '').split()) & {'lyric-original','cnt-letra'}:
                self.depth=1; self.found=True
        if not self.depth: return
        if tag in ('script','style'): self.ignore+=1
        if self.ignore: return
        if tag=='p': self.paragraph=True
        if tag=='br' and self.paragraph: self.parts.append('\n')
    def handle_endtag(self,tag):
        if not self.depth: return
        if tag in ('script','style') and self.ignore: self.ignore-=1; return
        if self.ignore: return
        if tag=='p' and self.paragraph: self.paragraph=False; self.parts.append('\n\n')
        if tag=='div': self.depth-=1
    def handle_data(self,data):
        if self.depth and self.paragraph and not self.ignore: self.parts.append(data)
    def result(self):
        meta=re.sub(r'\s*[-|–]\s*LETRAS(?:\.MUS\.BR|\.COM)?\s*$','',self.meta,flags=re.I)
        title,sep,artist=meta.rpartition(' - ')
        text='\n'.join(line.strip() for line in ''.join(self.parts).splitlines()).strip()
        if not sep or not title.strip() or not artist.strip() or not text or self.depth or len(text)>100000:
            raise ValueError('Não foi possível reconhecer a letra e os metadados. Cole a letra manualmente.')
        return title.strip(),artist.strip(),text

def open_checked_url(url,letras=False):
    class Redirect(HTTPRedirectHandler):
        def redirect_request(self,req,fp,code,msg,headers,newurl):
            checked_url(newurl,letras)
            return super().redirect_request(req,fp,code,msg,headers,newurl)
    return build_opener(Redirect()).open(Request(checked_url(url,letras),headers={'User-Agent':'Kuro-Lyrics/3.34'}),timeout=15)

def read_bounded(response,limit,seconds):
    size=0; start=time.monotonic()
    while True:
        if time.monotonic()-start>seconds: raise ValueError('Tempo limite da importação excedido.')
        block=response.read(65536)
        if not block: break
        size+=len(block)
        if size>limit: raise ValueError('Arquivo excede o limite de importação.')
        yield block

def import_letras_page(url):
    with open_checked_url(url,True) as response:
        if response.headers.get_content_type()!='text/html': raise ValueError('Página de letra indisponível.')
        data=b''.join(read_bounded(response,4*1024*1024,30))
        parser=LetrasParser(); parser.feed(data.decode(response.headers.get_content_charset() or 'utf-8',errors='replace')); parser.close()
        return parser.result()

def download_authorized_audio(url,root,artist,title,probe):
    url=checked_url(url); suffix=Path(urlsplit(url).path).suffix.lower()
    name=re.sub(r'[^\w .-]','_',(' - '.join(v for v in (artist,title) if v) or 'audio importado'))[:100].strip(' .') or 'audio importado'
    root.mkdir(parents=True,exist_ok=True)
    folder=Path(tempfile.mkdtemp(prefix='audio-',dir=root)); path=folder/(name+suffix)
    try:
        with open_checked_url(url) as response, path.open('xb') as f:
            mime=response.headers.get_content_type()
            if not (mime.startswith(('audio/','video/')) or mime=='application/octet-stream'):
                raise ValueError('A URL não retornou um arquivo de mídia.')
            for block in read_bounded(response,256*1024*1024,180): f.write(block)
        _,duration=probe(path)
        if not duration or duration<=0: raise ValueError('Não foi possível validar a duração da mídia.')
        return path
    except BaseException:
        path.unlink(missing_ok=True); folder.rmdir(); raise


PREFERENCES = core.ROOT / 'videos' / '.kuro_preferences.json'
DEFAULTS = {'model':'small','language':'Automático','privacy':'Privado',
            'auto':True,'replace_local':True,'background':'','music_folder':'','background_mode':'Inteligente (misto)','background_library':'','playlist_mode':'Desativado','playlist_manual':'','reading_mode':'Automático','auto_align':True,'review_before_render':False,'align_model':core.DEFAULT_ALIGN_MODEL}

def load_preferences():
    result=DEFAULTS.copy()
    result.update(performance_mode='Máximo',fast_encode=False)
    try:
        data=json.loads(PREFERENCES.read_text(encoding='utf-8'))
    except (OSError,ValueError):
        return result
    if not isinstance(data,dict): return result
    if data.get('background_mode')=='Sensual (fotos adultas)': data['background_mode']=core.SENSUAL_MODE
    choices={'performance_mode':core.PERFORMANCE_MODES,'model':('base','small','medium'),'align_model':core.ALIGN_MODELS,
             'language':('Automático','Português','Inglês','Alemão','Espanhol','Japonês'),
             'privacy':('Privado','Não listado','Público'),'background_mode':core.BACKGROUND_MODES,'playlist_mode':core.PLAYLIST_MODES,'reading_mode':core.READING_MODES}
    for key,allowed in choices.items():
        if data.get(key) in allowed: result[key]=data[key]
    # Migrate existing installations once, then honor later user selections.
    if data.get('align_model_revision')!=1: result['align_model']=core.DEFAULT_ALIGN_MODEL
    for key in ('auto','replace_local','auto_align','review_before_render','fast_encode'):
        if isinstance(data.get(key),bool): result[key]=data[key]
    for key in ('background','music_folder','background_library'):
        value=data.get(key)
        if isinstance(value,str) and value:
            try:
                path=Path(value)
                if (path.is_file() if key=='background' else path.is_dir()):
                    result[key]=value
            except (OSError,ValueError): pass
    if isinstance(data.get('playlist_manual'),str): result['playlist_manual']=data['playlist_manual'][:150]
    if 'background_mode' not in data and result['background']:
        result['background_mode']='Estático'
    return result

def store_preferences(values):
    PREFERENCES.parent.mkdir(parents=True,exist_ok=True)
    fd,name=tempfile.mkstemp(prefix='.kuro_preferences-',suffix='.tmp',dir=PREFERENCES.parent)
    try:
        with os.fdopen(fd,'w',encoding='utf-8') as f:
            json.dump(values,f,ensure_ascii=False,indent=2)
        os.replace(name,PREFERENCES)
    finally:
        Path(name).unlink(missing_ok=True)

class App(tk.Tk):
    def __init__(self):
        super().__init__(); self.title('Kuro Lyrics 3.34 — Experimental: importação por URL'); self.geometry('960x700'); self.minsize(750,620)
        self.configure(bg='#141b2d'); self.events=queue.Queue(); self.busy=False; self.last_video=None; self.last_url=None; self.last_lyric_query=''; self.last_timing=None; self.extra_credits=''
        prefs=load_preferences()
        self.performance_mode=tk.StringVar(value=prefs['performance_mode']); self.fast_encode=tk.BooleanVar(value=prefs['fast_encode'])
        core.configure_performance(self.performance_mode.get(),self.fast_encode.get())
        self.music_folder=prefs['music_folder']
        self.playlist_mode=tk.StringVar(value=prefs['playlist_mode']); self.playlist_manual=tk.StringVar(value=prefs['playlist_manual']); self.playlist_choices={}
        self.background_mode=tk.StringVar(value=prefs['background_mode']); self.background_library=tk.StringVar(value=prefs['background_library'])
        self.background=tk.StringVar(value=prefs['background']); self.privacy=tk.StringVar(value=prefs['privacy']); self.auto=tk.BooleanVar(value=prefs['auto']); self.replace_local=tk.BooleanVar(value=prefs['replace_local']); self.replace_remote=tk.BooleanVar(value=core.remote_enabled()); self.replace_public=tk.BooleanVar(value=core.public_replace_enabled())
        self.lyric_title=tk.StringVar(); self.lyric_artist=tk.StringVar(); self.lyric_file=tk.StringVar(); self.lyric_label=tk.StringVar(value='LRC automático'); self.reading_mode=tk.StringVar(value=prefs['reading_mode']); self.lyric_delay=tk.StringVar(value='0.0'); self.auto_align=tk.BooleanVar(value=prefs['auto_align']); self.align_model=tk.StringVar(value=prefs['align_model']); self.review_before_render=tk.BooleanVar(value=prefs['review_before_render'])
        self.status=tk.StringVar(value='Escolha uma música para começar.'); self.bg_label=tk.StringVar(value='Fundo: '+Path(self.background.get()).name[:38] if self.background.get() else 'Fundo padrão: azul escuro'); self.account=tk.StringVar()
        style=ttk.Style(self); style.theme_use('clam'); style.configure('TFrame',background='#141b2d'); style.configure('TLabel',background='#141b2d',foreground='#f2f4fa'); style.configure('TCheckbutton',background='#141b2d',foreground='#f2f4fa'); style.map('TCheckbutton',background=[('active','#141b2d')]); style.configure('TButton',padding=8); style.configure('Primary.TButton',font=('Arial',12,'bold'),padding=14,background='#b7d0ff',foreground='#152033'); style.map('Primary.TButton',background=[('active','#d5e3ff')]); style.configure('Title.TLabel',font=('Arial',23,'bold')); style.configure('Sub.TLabel',foreground='#aab8cf')
        frame=ttk.Frame(self,padding=16); frame.pack(fill='both',expand=True)
        style.configure('Main.TNotebook',background='#141b2d',borderwidth=0,tabmargins=(0,0,0,0))
        style.configure('Main.TNotebook.Tab',padding=(18,9),font=('Arial',10,'bold'))
        style.map('Main.TNotebook.Tab',background=[('selected','#b7d0ff'),('!selected','#26344c')],foreground=[('selected','#152033'),('!selected','#d6e1f3')])
        style.configure('Section.TLabel',font=('Arial',11,'bold'),foreground='#d6e1f3')
        header=ttk.Frame(frame); header.pack(fill='x',pady=(0,10))
        ttk.Label(header,text='KURO LYRICS',style='Title.TLabel').pack(side='left')
        ttk.Button(header,text='Abrir pasta de vídeos',command=self.open_folder).pack(side='right')
        self.choose=ttk.Button(frame,text='Escolher música e gerar',style='Primary.TButton',command=self.start); self.choose.pack(fill='x',pady=(0,10))
        url_row=ttk.Frame(frame); url_row.pack(fill='x',pady=(0,6))
        self.letras_url_btn=ttk.Button(url_row,text='Importar pelo Letras.mus.br',command=self.import_letras_link); self.letras_url_btn.pack(side='left')
        self.audio_url_btn=ttk.Button(url_row,text='Áudio por URL...',command=self.import_audio_link); self.audio_url_btn.pack(side='left',padx=5)
        self.generate_url_btn=ttk.Button(url_row,text='Gerar com áudio importado',command=self.generate_imported_audio); self.generate_url_btn.pack(side='left')
        quick=ttk.Frame(frame); quick.pack(fill='x',pady=(0,4))
        ttk.Label(quick,text='Estilo de fundo: ').pack(side='left')
        self.mode_box=ttk.Combobox(quick,textvariable=self.background_mode,values=core.BACKGROUND_MODES,state='readonly',width=24); self.mode_box.pack(side='left')
        self.check=ttk.Checkbutton(quick,text='Enviar ao YouTube',variable=self.auto); self.check.pack(side='left',padx=(16,0))
        self.privacy_box=ttk.Combobox(quick,textvariable=self.privacy,values=('Privado','Não listado','Público'),state='readonly',width=13); self.privacy_box.pack(side='right')
        ttk.Label(quick,text='Visibilidade: ').pack(side='right')
        self.publish_summary=tk.StringVar()
        ttk.Label(frame,textvariable=self.publish_summary,style='Sub.TLabel',wraplength=680,justify='left').pack(anchor='w',pady=(0,8))
        tabs=ttk.Notebook(frame,style='Main.TNotebook'); tabs.pack(fill='both',expand=True)
        main=ttk.Frame(tabs,padding=12); library=ttk.Frame(tabs,padding=12)
        youtube=ttk.Frame(tabs,padding=12); settings=ttk.Frame(tabs,padding=12)
        tabs.add(main,text='Gerar'); tabs.add(library,text='Biblioteca AMV')
        tabs.add(youtube,text='YouTube'); tabs.add(settings,text='Ajustes')
        self.main_tabs=tabs
        ttk.Label(main,text='Letra da música',style='Section.TLabel').pack(anchor='w')
        row=ttk.Frame(main); row.pack(fill='x',pady=(5,4))
        self.lyric_btn=ttk.Button(row,text='Escolher LRC...',command=self.pick_lyric); self.lyric_btn.pack(side='left')
        self.manual_btn=ttk.Button(row,text='Letra manual...',command=self.edit_manual_lyric); self.manual_btn.pack(side='left',padx=5)
        self.review_btn=ttk.Button(row,text='Revisar tempos',command=self.review_timing); self.review_btn.pack(side='left')
        self.lyric_clear=ttk.Button(row,text='Limpar',command=self.clear_lyric); self.lyric_clear.pack(side='right')
        ttk.Label(main,textvariable=self.lyric_label,style='Sub.TLabel',wraplength=650).pack(anchor='w',pady=(0,4))
        content=ttk.Panedwindow(main,orient='horizontal'); content.pack(fill='both',expand=True)
        left=ttk.Frame(content); right=ttk.Frame(content)
        content.add(left,weight=1); content.add(right,weight=1)
        ttk.Label(left,text='Cole a letra ou o LRC (opcional)',style='Sub.TLabel').pack(anchor='w')
        self.auto_timing_btn=ttk.Button(left,text='Sincronizar com IA (só tempos)',command=lambda:self.edit_manual_lyric(auto_align=True)); self.auto_timing_btn.pack(anchor='w',pady=(2,4))
        ttk.Label(left,text='Vazio = busca automática.',style='Sub.TLabel').pack(anchor='w')
        paste_area=ttk.Frame(left); paste_area.pack(fill='both',expand=True)
        self.pasted_lyrics=tk.Text(paste_area,height=7,width=38,wrap='word',undo=True,bg='#0e1422',fg='#f2f4fa',insertbackground='white',relief='flat',font=('Consolas',11))
        paste_scroll=ttk.Scrollbar(paste_area,command=self.pasted_lyrics.yview); self.pasted_lyrics.configure(yscrollcommand=paste_scroll.set)
        paste_scroll.pack(side='right',fill='y'); self.pasted_lyrics.pack(side='left',fill='both',expand=True)
        ttk.Label(right,text='Registro de atividades',style='Section.TLabel').pack(anchor='w',pady=(0,5))
        log_area=ttk.Frame(right); log_area.pack(fill='both',expand=True)
        self.log_box=tk.Text(log_area,height=7,width=38,wrap='word',bg='#0e1422',fg='#d6e1f3',insertbackground='white',relief='flat',font=('Consolas',10),state='disabled')
        log_scroll=ttk.Scrollbar(log_area,command=self.log_box.yview); self.log_box.configure(yscrollcommand=log_scroll.set)
        log_scroll.pack(side='right',fill='y'); self.log_box.pack(side='left',fill='both',expand=True)
        ttk.Label(library,text='Clipes e análise',style='Section.TLabel').pack(anchor='w',pady=(0,8))
        ttk.Label(library,text='Escolha a biblioteca, importe seus clipes e analise somente quando necessário.',style='Sub.TLabel',wraplength=640).pack(anchor='w')
        row=ttk.Frame(library); row.pack(fill='x',pady=(10,4))
        self.library_btn=ttk.Button(row,text='Biblioteca...',command=self.pick_library); self.library_btn.pack(side='left')
        self.open_library_btn=ttk.Button(row,text='Abrir fundos',command=self.open_library); self.open_library_btn.pack(side='left',padx=4)
        row=ttk.Frame(library); row.pack(fill='x',pady=4)
        self.import_zip_btn=ttk.Button(row,text='Importar ZIP de animes',command=self.import_zip); self.import_zip_btn.pack(side='left')
        self.import_dir_btn=ttk.Button(row,text='Importar pasta de clipes',command=self.import_dir); self.import_dir_btn.pack(side='left',padx=5)
        row=ttk.Frame(library); row.pack(fill='x',pady=4)
        self.visual_btn=ttk.Button(row,text='IA imagens',command=self.analyze_clips); self.visual_btn.pack(side='left',padx=4)
        self.video_ai_btn=ttk.Button(row,text='IA de vídeo',command=self.analyze_video_clips); self.video_ai_btn.pack(side='left',padx=4)
        self.complete_ai_btn=ttk.Button(row,text='IA completa',command=self.analyze_complete_clips); self.complete_ai_btn.pack(side='left',padx=4)
        ttk.Label(library,text='As análises existentes são reutilizadas automaticamente.',style='Sub.TLabel').pack(anchor='w',pady=(4,16))
        ttk.Label(library,text='Fundo estático',style='Section.TLabel').pack(anchor='w')
        row=ttk.Frame(library); row.pack(fill='x',pady=(0,8)); ttk.Label(row,textvariable=self.bg_label).pack(side='left'); self.bg_btn=ttk.Button(row,text='Imagem...',command=self.pick_bg); self.bg_btn.pack(side='right'); self.reset_bg=ttk.Button(row,text='Padrão',command=self.clear_bg); self.reset_bg.pack(side='right',padx=4)
        ttk.Label(youtube,text='Publicação e conta',style='Section.TLabel').pack(anchor='w',pady=(0,8))
        row=ttk.Frame(youtube); row.pack(fill='x',pady=4)
        self.publish_btn=ttk.Button(row,text='Publicar vídeo salvo...',command=self.publish_saved); self.publish_btn.pack(side='left',padx=4)
        self.retry_btn=ttk.Button(row,text='Enviar último vídeo',command=self.retry,state='disabled'); self.retry_btn.pack(side='left',padx=4)
        self.url_btn=ttk.Button(row,text='Ver no YouTube',command=self.open_url,state='disabled'); self.url_btn.pack(side='right')
        row=ttk.Frame(youtube); row.pack(fill='x',pady=4)
        self.credits_btn=ttk.Button(row,text='Créditos...',command=self.edit_credits); self.credits_btn.pack(side='left',padx=4)
        self.metadata_btn=ttk.Button(row,text='Editar publicados...',command=self.load_channel_metadata); self.metadata_btn.pack(side='left',padx=4)
        row=ttk.Frame(youtube); row.pack(fill='x'); self.connect_btn=ttk.Button(row,text='Conectar YouTube',command=self.connect); self.connect_btn.pack(side='left'); self.disconnect_btn=ttk.Button(row,text='Desconectar',command=self.disconnect); self.disconnect_btn.pack(side='left',padx=5); ttk.Label(row,textvariable=self.account,style='Sub.TLabel').pack(side='left',padx=5)
        ttk.Label(youtube,text='Playlists',style='Section.TLabel').pack(anchor='w',pady=(14,4))
        row=ttk.Frame(youtube); row.pack(fill='x',pady=(5,0))
        ttk.Label(row,text='Playlist: ').pack(side='left')
        self.playlist_box=ttk.Combobox(row,textvariable=self.playlist_mode,values=core.PLAYLIST_MODES,state='readonly',width=16); self.playlist_box.pack(side='left')
        self.playlist_name=ttk.Combobox(row,textvariable=self.playlist_manual,width=26); self.playlist_name.pack(side='left',padx=5)
        self.playlist_load=ttk.Button(row,text='Listar',command=self.load_playlists); self.playlist_load.pack(side='left')
        row=ttk.Frame(youtube); row.pack(fill='x',pady=4)
        self.playlist_add=ttk.Button(row,text='Adicionar à playlist...',command=self.add_existing_playlist); self.playlist_add.pack(side='left')
        ttk.Label(youtube,text='Duplicados',style='Section.TLabel').pack(anchor='w',pady=(14,4))
        row=ttk.Frame(youtube); row.pack(fill='x',pady=(5,0))
        self.local_check=ttk.Checkbutton(row,text='Substituir cópias locais duplicadas',variable=self.replace_local); self.local_check.pack(side='left')
        self.remote_check=ttk.Checkbutton(row,text='Excluir duplicados do YouTube',variable=self.replace_remote,command=self.toggle_remote); self.remote_check.pack(side='left',padx=12)
        row=ttk.Frame(youtube); row.pack(fill='x',pady=(4,0))
        self.public_check=ttk.Checkbutton(row,text='Incluir vídeos públicos duplicados',variable=self.replace_public,command=self.toggle_public); self.public_check.pack(side='left')
        row=ttk.Frame(youtube); row.pack(fill='x',pady=4)
        self.cleanup_btn=ttk.Button(row,text='Limpar duplicados existentes...',command=self.cleanup_existing); self.cleanup_btn.pack(side='left')
        ttk.Label(settings,text='Busca e sincronização da letra',style='Section.TLabel').pack(anchor='w',pady=(0,4))
        row=ttk.Frame(settings); row.pack(fill='x',pady=6)
        ttk.Label(row,text='Título (opcional): ').pack(side='left')
        self.lyric_title_entry=ttk.Entry(row,textvariable=self.lyric_title,width=22); self.lyric_title_entry.pack(side='left')
        ttk.Label(row,text='  Artista: ').pack(side='left')
        self.lyric_artist_entry=ttk.Entry(row,textvariable=self.lyric_artist,width=20); self.lyric_artist_entry.pack(side='left')
        row=ttk.Frame(settings); row.pack(fill='x',pady=4)
        self.lyric_web=ttk.Button(row,text='Buscar LRC na web',command=self.search_lyric_web); self.lyric_web.pack(side='left')
        row=ttk.Frame(settings); row.pack(fill='x',pady=(4,0))
        ttk.Label(row,text='Leitura: ').pack(side='left')
        self.reading_box=ttk.Combobox(row,textvariable=self.reading_mode,values=core.READING_MODES,state='readonly',width=16); self.reading_box.pack(side='left')
        ttk.Label(row,text='   Ajuste da letra (s): ').pack(side='left')
        self.delay_box=ttk.Spinbox(row,textvariable=self.lyric_delay,from_=-10,to=10,increment=.1,width=7); self.delay_box.pack(side='left')
        ttk.Label(row,text=' + atrasa / − adianta').pack(side='left')
        align_row=ttk.Frame(settings); align_row.pack(fill='x')
        self.align_check=ttk.Checkbutton(align_row,text='IA nos tempos ao gerar',variable=self.auto_align,command=self.save_preferences); self.align_check.pack(side='left')
        self.align_model_box=ttk.Combobox(align_row,textvariable=self.align_model,values=core.ALIGN_MODELS,state='readonly',width=14); self.align_model_box.pack(side='right'); self.align_model_box.bind('<<ComboboxSelected>>',self.save_preferences)
        self.review_check=ttk.Checkbutton(settings,text='Revisar antes de gerar',variable=self.review_before_render,command=self.save_preferences); self.review_check.pack(anchor='w')
        ttk.Label(settings,text='Desempenho',style='Section.TLabel').pack(anchor='w',pady=(16,4))
        perf_row=ttk.Frame(settings); perf_row.pack(fill='x',pady=(4,0))
        ttk.Label(perf_row,text='Desempenho: ').pack(side='left')
        self.performance_box=ttk.Combobox(perf_row,textvariable=self.performance_mode,values=core.PERFORMANCE_MODES,state='readonly',width=13); self.performance_box.pack(side='left')
        self.performance_box.bind('<<ComboboxSelected>>',self.change_performance)
        self.fast_encode_check=ttk.Checkbutton(perf_row,text='Render rápido (NVENC)',variable=self.fast_encode,command=self.change_performance); self.fast_encode_check.pack(side='left',padx=8)
        self.prepare_gpu_btn=ttk.Button(perf_row,text='Preparar GPU',command=self.prepare_gpu); self.prepare_gpu_btn.pack(side='right')
        row=ttk.Frame(settings); row.pack(fill='x',pady=(12,0))
        ttk.Button(row,text='Testar notificação',command=self.test_notification).pack(side='left')
        status_row=ttk.Frame(frame); status_row.pack(fill='x',pady=(10,3))
        ttk.Button(status_row,text='Ver atividade',command=lambda:self.main_tabs.select(0)).pack(side='right',padx=(8,0))
        ttk.Label(status_row,textvariable=self.status,wraplength=570).pack(side='left',fill='x',expand=True)
        self.progress=ttk.Progressbar(frame,mode='indeterminate'); self.progress.pack(fill='x')
        self.controls=[self.letras_url_btn,self.audio_url_btn,self.generate_url_btn,self.performance_box,self.fast_encode_check,self.prepare_gpu_btn,self.choose,self.publish_btn,self.credits_btn,self.metadata_btn,self.auto_timing_btn,self.align_check,self.align_model_box,self.review_check,self.pasted_lyrics,self.check,self.playlist_box,self.playlist_name,self.playlist_load,self.playlist_add,self.local_check,self.remote_check,self.public_check,self.cleanup_btn,self.privacy_box,self.lyric_title_entry,self.lyric_artist_entry,self.lyric_btn,self.lyric_clear,self.lyric_web,self.manual_btn,self.review_btn,self.reading_box,self.delay_box,self.bg_btn,self.reset_bg,self.mode_box,self.library_btn,self.open_library_btn,self.import_zip_btn,self.import_dir_btn,self.visual_btn,self.video_ai_btn,self.complete_ai_btn,self.connect_btn,self.disconnect_btn]; self.account_status(); self.after(120,self.poll); self.protocol('WM_DELETE_WINDOW',self.on_close)
        self.pref_warning=False
        for variable in (self.background,self.privacy,self.auto,self.replace_local,self.background_mode,self.background_library,self.playlist_mode,self.playlist_manual,self.reading_mode):
            variable.trace_add('write',self.save_preferences)
        for variable in (self.auto,self.privacy,self.playlist_mode,self.replace_local,self.replace_remote,self.replace_public):
            variable.trace_add('write',self.refresh_publish_summary)
        self.refresh_publish_summary()

    def refresh_publish_summary(self,*_):
        parts=['Envio automático: '+('ligado' if self.auto.get() else 'desligado')]
        if self.playlist_mode.get()!='Desativado': parts.append('Playlist: '+self.playlist_mode.get())
        if self.replace_local.get(): parts.append('Substitui duplicados locais')
        if self.replace_remote.get():
            parts.append('Exclusão de duplicados YouTube: '+('inclui públicos' if self.replace_public.get() else 'privados/não listados'))
        self.publish_summary.set('  |  '.join(parts))

    def change_performance(self,*_):
        core.configure_performance(self.performance_mode.get(),self.fast_encode.get())
        self.save_preferences()
        self.log(f'Desempenho: {self.performance_mode.get()}; CPU até {core.performance_threads()} threads; NVENC opcional: '+('sim' if self.fast_encode.get() else 'não'))
    def prepare_gpu(self):
        if self.busy: return
        self.status.set('Preparando aceleração NVIDIA CUDA...')
        self.launch(lambda:core.prepare_gpu(self.log))
    def save_preferences(self,*_):
        try:
            store_preferences({'performance_mode':self.performance_mode.get(),'fast_encode':self.fast_encode.get(),'background':self.background.get(),'privacy':self.privacy.get(),
                               'auto':self.auto.get(),'replace_local':self.replace_local.get(),'auto_align':self.auto_align.get(),'review_before_render':self.review_before_render.get(),'align_model':self.align_model.get(),'align_model_revision':1,
                               'music_folder':self.music_folder,'background_mode':self.background_mode.get(),'background_library':self.background_library.get(),'playlist_mode':self.playlist_mode.get(),'reading_mode':self.reading_mode.get(),'playlist_manual':('ID:'+self.playlist_choices[self.playlist_manual.get()] if self.playlist_manual.get() in self.playlist_choices else self.playlist_manual.get())[:150]})
            self.pref_warning=False
        except (OSError,ValueError) as exc:
            if not self.pref_warning:
                self.log('Não foi possível salvar as preferências: '+str(exc)[:160])
                self.pref_warning=True
    def playlist_settings(self):
        mode=self.playlist_mode.get()
        name=self.playlist_manual.get().strip()
        if name in self.playlist_choices: name='ID:'+self.playlist_choices[name]
        if mode=='Manual' and not name:
            messagebox.showinfo('Playlist','Informe o nome, URL ou ID da playlist, ou selecione uma existente.')
            return None
        return mode,name
    def load_playlists(self):
        self.status.set('Carregando playlists...')
        self.launch(lambda:self.events.put(('playlists',core.list_playlist_choices(self.log))))
    def add_existing_playlist(self):
        settings=self.playlist_settings()
        if not settings: return
        mode,name=settings
        if mode=='Desativado':
            messagebox.showinfo('Playlist','Selecione um modo de playlist primeiro.'); return
        p=filedialog.askopenfilename(title='Escolha um MP4 local já enviado pelo Kuro Lyrics',initialdir=str(core.OUTPUT),filetypes=[('Vídeo MP4','*.mp4')])
        if not p: return
        try: record=core.read_record(Path(p))
        except (OSError,ValueError) as exc: messagebox.showerror('Playlist',str(exc)); return
        if not record or not record.get('youtube_id'):
            messagebox.showinfo('Playlist','Este arquivo não tem um envio registrado.'); return
        target=core.playlist_target(record,mode,name)
        self.status.set('Adicionando à playlist sem novo upload...')
        self.launch(lambda:core.add_video_playlist(record['youtube_id'],target,self.log))
    def toggle_remote(self):
        enabled=self.replace_remote.get()
        if enabled and not messagebox.askyesno('Substituição no YouTube','Autoriza excluir permanentemente versões anteriores privadas ou não listadas, identificadas pelo Kuro Lyrics, após o novo vídeo ser processado? Será pedida uma permissão adicional do Google.'):
            self.replace_remote.set(False); return
        try:
            core.set_remote_enabled(enabled)
            self.replace_public.set(core.public_replace_enabled())
        except OSError as exc:
            self.replace_remote.set(core.remote_enabled()); self.replace_public.set(core.public_replace_enabled()); messagebox.showerror('Configuração',str(exc))
    def toggle_public(self):
        enabled=self.replace_public.get()
        if enabled and not core.remote_enabled():
            self.replace_public.set(False)
            messagebox.showinfo('Exclusão de duplicados','Ative primeiro Excluir duplicados do YouTube.')
            return
        if enabled and not messagebox.askyesno('Excluir duplicados públicos','Autoriza a exclusão permanente de versões públicas anteriores, identificadas pelo Kuro Lyrics, somente quando existir um substituto público processado no mesmo canal? Comentários, visualizações e URLs serão perdidos.'):
            self.replace_public.set(False); return
        try: core.set_public_replace_enabled(enabled)
        except (OSError,ValueError) as exc:
            self.replace_public.set(core.public_replace_enabled()); messagebox.showerror('Configuração',str(exc))
    def cleanup_existing(self):
        if not core.remote_enabled():
            messagebox.showinfo('Duplicados','Ative Excluir duplicados do YouTube primeiro.')
            return
        p=filedialog.askopenfilename(title='Escolha o vídeo local mais recente já enviado que deseja manter',initialdir=str(core.OUTPUT),filetypes=[('Vídeo MP4','*.mp4')])
        if not p: return
        try: record=core.read_record(Path(p))
        except (OSError,ValueError) as exc:
            messagebox.showerror('Duplicados',str(exc)); return
        if not record or not record.get('youtube_id'):
            messagebox.showinfo('Duplicados','Esse arquivo não possui um envio registrado pelo programa. Nenhum vídeo será excluído.')
            return
        if not messagebox.askyesno('Limpar versões anteriores',f"Manter {Path(p).name} no YouTube e excluir permanentemente apenas duplicados anteriores registrados, se o vídeo escolhido estiver processado? Nenhum novo upload será feito."): return
        self.status.set('Verificando duplicados no YouTube...')
        self.launch(lambda:core.replace_youtube(record,self.log))
    def account_status(self):
        self.account.set('Autorização salva' if core.TOKEN.exists() else 'Conta não conectada')
    def log(self,msg): self.events.put(('log',str(msg)))
    def import_zip(self):
        paths=filedialog.askopenfilenames(title='Selecione os ZIPs de clipes que você pode utilizar',filetypes=[('Arquivos ZIP','*.zip')])
        if paths: self.import_clips(paths)
    def import_dir(self):
        path=filedialog.askdirectory(title='Selecione a pasta de clipes que você pode utilizar (inclui subpastas)')
        if path: self.import_clips([path])
    def analyze_complete_clips(self):
        if self.busy: return
        library=self.background_library.get() or None
        self.status.set('Analisando biblioteca com IA de imagens e vídeo...')
        self.log('IA completa: reutiliza os caches existentes e analisa somente clipes novos ou modificados em cada modelo.')
        self.launch(lambda:core.classify_anime_complete(library,self.log))
    def analyze_video_clips(self):
        if self.busy: return
        library=self.background_library.get() or None
        self.status.set('Analisando sequências de vídeo localmente...')
        self.log('IA de vídeo experimental: X-CLIP, oito quadros por trecho. Cache independente; primeiro uso pode baixar o modelo.')
        self.launch(lambda:core.classify_anime_video_library(library,self.log))
    def analyze_clips(self):
        if self.busy: return
        library=self.background_library.get() or None
        self.status.set('Analisando clipes com IA visual local...')
        self.log('IA visual: primeiro uso pode baixar dependências e modelo. Resultados serão reutilizados.')
        self.launch(lambda:core.classify_anime_library(library,self.log))
    def import_clips(self,paths):
        library=self.background_library.get() or None
        if self.background_mode.get() not in (*core.AMV_MODES,core.SENSUAL_MODE): self.background_mode.set(core.AMV_MODE)
        self.status.set('Importando clipes e analisando movimento...')
        self.log('Importação local: os arquivos originais serão preservados.')
        self.launch(lambda:core.import_anime_clips(paths,library,self.log))
    def pick_library(self):
        path=filedialog.askdirectory(title='Pasta de fotos e vídeos organizados por tema',initialdir=self.background_library.get() or str(core.ROOT))
        if path:
            self.background_library.set(path)
            self.log('Biblioteca de fundos: '+path)
    def open_library(self):
        try:
            root=Path(self.background_library.get()) if self.background_library.get() else core.BACKGROUND_ROOT
            for theme in core.THEMES: (root/theme).mkdir(parents=True,exist_ok=True)
            if self.background_mode.get() in core.AMV_MODES: root=core.prepare_amv_library(root)
            elif self.background_mode.get()==core.SENSUAL_MODE: root=core.prepare_amv_library(root)
            if os.name=='nt': os.startfile(str(root))
            elif sys.platform=='darwin': subprocess.Popen(['open',str(root)])
            else: subprocess.Popen(['xdg-open',str(root)])
        except OSError as exc: messagebox.showerror('Biblioteca',str(exc))
    def review_auto_alignment(self,audio,source,search_title,search_artist,lyric_file,delay,lyric_origin='',run_alignment=True):
        if self.busy: return
        editor=ManualLyrics(self,audio,initial_text=source,auto_align=run_alignment)
        editor.dirty=True
        self.wait_window(editor)
        if editor.saved:
            self.clear_lyric()
            self.pasted_lyrics.delete('1.0','end')
            self.lyric_delay.set(str(delay))
            self.last_timing=(audio,editor.saved_text)
            if editor.generate:
                self.lyric_title.set(search_title); self.lyric_artist.set(search_artist)
                self.start(selected_audio=str(audio),skip_alignment=True,lyric_origin=(lyric_origin+' Base inicial; revisada no editor.' if lyric_origin else 'Letra revisada no editor.'))
        else:
            self.lyric_title.set(search_title); self.lyric_artist.set(search_artist)
            self.lyric_file.set(lyric_file or '')
            if lyric_file: self.lyric_label.set('LRC: '+Path(lyric_file).name[:80])
            self.lyric_delay.set(str(delay))
            self.status.set('Sincronização não salva. Nenhum vídeo gerado.')

    def resume_manual_timing(self,audio,pasted,search_title,search_artist,lyric_file,delay):
        if self.busy: return
        editor=ManualLyrics(self,audio,initial_text=pasted if pasted else None)
        if pasted: editor.dirty=True
        if not editor.loading: editor.status.set('Sem tempos compatíveis. Cole a letra e use Sincronizar automaticamente (IA) ou F8.')
        self.wait_window(editor)
        if editor.saved:
            self.clear_lyric()
            self.pasted_lyrics.delete('1.0','end')
            self.lyric_delay.set('0.0')
            self.last_timing=(audio,editor.saved_text)
            self.log('Letra sincronizada manualmente e salva.')
            if editor.generate: self.start(selected_audio=str(audio))
        else:
            self.lyric_title.set(search_title); self.lyric_artist.set(search_artist)
            if lyric_file:
                self.lyric_file.set(lyric_file)
                self.lyric_label.set('LRC: '+Path(lyric_file).name[:80])
            self.lyric_delay.set(str(delay))
    def review_timing(self):
        if not self.last_timing:
            self.edit_manual_lyric(); return
        audio,initial=self.last_timing
        if not audio.is_file():
            messagebox.showinfo('Sincronização','O arquivo de áudio original não está disponível.'); return
        editor=ManualLyrics(self,audio,initial_text=initial)
        self.wait_window(editor)
        if editor.saved:
            self.clear_lyric(); self.pasted_lyrics.delete('1.0','end')
            self.lyric_delay.set('0.0')
            self.last_timing=(audio,editor.saved_text)
            self.log('Tempos revisados e salvos para '+audio.name)
            if editor.generate: self.start(selected_audio=str(audio))

    def edit_manual_lyric(self,auto_align=False):
        p=filedialog.askopenfilename(title='Escolha a música para editar a letra',initialdir=self.music_folder or str(Path.home()),filetypes=[('Áudio e vídeo','*.mp3 *.wav *.m4a *.flac *.ogg *.opus *.aac *.wma *.mp4 *.mkv *.webm *.mov'),('Todos','*.*')])
        if not p: return
        audio=Path(p)
        self.music_folder=str(audio.parent); self.save_preferences()
        pasted=self.pasted_lyrics.get('1.0','end-1c').strip()
        editor=ManualLyrics(self,audio,initial_text=pasted if pasted else None,auto_align=auto_align)
        if pasted: editor.dirty=True
        self.wait_window(editor)
        if editor.saved:
            self.clear_lyric()
            self.pasted_lyrics.delete('1.0','end')
            self.last_timing=(audio,editor.saved_text)
            self.log('Letra manual salva para '+audio.name)
            if editor.generate: self.start(selected_audio=str(audio))

    def import_letras_link(self):
        if self.busy: return
        url=simpledialog.askstring('Importar pelo Letras.mus.br','Cole o link da letra que você tem autorização para utilizar.',parent=self)
        if not url: return
        if self.pasted_lyrics.get('1.0','end-1c').strip() or self.lyric_file.get():
            if not messagebox.askyesno('Importar letra','Substituir a letra atual pela letra importada?',parent=self): return
        try: url=checked_url(url,True)
        except ValueError as exc: messagebox.showerror('Link inválido',str(exc),parent=self); return
        self.status.set('Importando letra do Letras.mus.br...')
        def job():
            try: result=import_letras_page(url)
            except Exception:
                self.events.put(('url_import_failed','Não foi possível importar a letra. Abra o link no navegador e cole a letra manualmente.'))
                return False
            self.events.put(('letras_imported',result))
            return False
        self.launch(job)

    def import_audio_link(self):
        if self.busy: return
        url=simpledialog.askstring('Áudio por URL','Cole a URL HTTPS direta de um arquivo de áudio ou vídeo que você tem autorização para baixar e usar. Links de players não funcionam.',parent=self)
        if not url: return
        try: url=checked_url(url)
        except ValueError as exc: messagebox.showerror('Link inválido',str(exc),parent=self); return
        artist=self.lyric_artist.get().strip(); title=self.lyric_title.get().strip()
        self.imported_audio=None
        self.status.set('Importando arquivo de áudio autorizado...')
        def job():
            try: path=download_authorized_audio(url,core.ROOT/'videos'/'.kuro_audio_imports',artist,title,core.audio_details)
            except Exception:
                self.events.put(('url_import_failed','Não foi possível baixar ou validar a mídia. Use uma URL direta autorizada ou escolha um arquivo local.'))
                return False
            self.events.put(('audio_imported',path))
            return False
        self.launch(job)

    def generate_imported_audio(self):
        if self.busy: return
        path=getattr(self,'imported_audio',None)
        if not path or not path.is_file():
            messagebox.showinfo('Áudio por URL','Importe um arquivo de áudio por URL primeiro.',parent=self); return
        if not messagebox.askyesno('Gerar com áudio importado',f'Gerar com {path.name}?\nConfira se a letra corresponde à gravação. As opções atuais de envio ao YouTube serão respeitadas.',parent=self): return
        self.start(selected_audio=str(path))

    def search_lyric_web(self):
        from urllib.parse import urlencode
        query=' '.join(v for v in (self.lyric_artist.get().strip(),self.lyric_title.get().strip()) if v) or self.last_lyric_query
        if not query:
            messagebox.showinfo('Buscar LRC','Informe artista e título ou escolha uma música primeiro.')
            return
        webbrowser.open('https://www.google.com/search?'+urlencode({'q':query+' letra sincronizada LRC download'}))
    def pick_lyric(self):
        p=filedialog.askopenfilename(title='Escolha a letra sincronizada da próxima música',filetypes=[('Letra sincronizada','*.lrc')])
        if p:
            self.lyric_file.set(p); self.lyric_label.set('LRC para a próxima música: '+Path(p).name[:80])
    def clear_lyric(self):
        self.lyric_file.set(''); self.lyric_title.set(''); self.lyric_artist.set(''); self.lyric_label.set('LRC automático')
    def pick_bg(self):
        p=filedialog.askopenfilename(title='Escolher imagem',filetypes=[('Imagens','*.png *.jpg *.jpeg *.webp *.bmp')]);
        if p: self.background.set(p); self.background_mode.set('Estático'); self.bg_label.set('Fundo: '+Path(p).name[:38])
    def clear_bg(self): self.background.set(''); self.bg_label.set('Fundo padrão: azul escuro')
    def set_busy(self,yes):
        self.busy=yes
        for w in self.controls:
            if isinstance(w,ttk.Combobox): w.configure(state='disabled' if yes else 'normal' if w is self.playlist_name else 'readonly')
            else: w.configure(state='disabled' if yes else 'normal')
        self.retry_btn.configure(state='normal' if not yes and self.last_video and not self.last_url else 'disabled')
        self.url_btn.configure(state='normal' if self.last_url else 'disabled')
        if yes: self.progress.start(12)
        else: self.progress.stop(); self.account_status()
    def launch(self,job):
        self.set_busy(True)
        def worker():
            try:
                result=job()
                if result is not False: self.events.put(('done',None))
            except Exception as e:
                self.events.put(('error',str(e) or type(e).__name__)); self.log(traceback.format_exc())
        threading.Thread(target=worker,daemon=True).start()
    def privacy_value(self): return {'Privado':'private','Não listado':'unlisted','Público':'public'}[self.privacy.get()]
    def connect(self):
        if not core.CLIENT.exists():
            p=filedialog.askopenfilename(title='Selecione o JSON OAuth de aplicativo para computador',filetypes=[('JSON','*.json')]);
            if not p: return
            import json, shutil
            try:
                data=json.loads(Path(p).read_text(encoding='utf-8-sig'))
                if 'installed' not in data: raise ValueError('Use credenciais OAuth do tipo Aplicativo para computador.')
                if Path(p).resolve()!=core.CLIENT.resolve(): shutil.copyfile(p,core.CLIENT)
            except Exception as e: messagebox.showerror('Credenciais',str(e)); return
        self.status.set('Conectando conta...'); self.launch(lambda: (core.credentials(self.log),self.log('Conta autorizada.')))
    def disconnect(self):
        core.TOKEN.unlink(missing_ok=True); (core.ROOT/'token_replace.json').unlink(missing_ok=True); (core.ROOT/'token_playlist.json').unlink(missing_ok=True); self.account_status(); self.status.set('Autorização local removida. Para revogar acesso, use sua conta Google.')
    def load_channel_metadata(self):
        if self.busy: return
        self.status.set('Carregando os vídeos do canal...')
        def job():
            self.events.put(('metadata_review',core.list_channel_metadata(self.log)))
            return False
        self.launch(job)

    def review_channel_metadata(self,rows):
        if not rows:
            messagebox.showinfo('Metadados','Nenhum vídeo encontrado na conta autorizada.')
            return
        dialog=MetadataReview(self,rows)
        self.wait_window(dialog)
        if dialog.edits:
            self.status.set('Atualizando títulos, descrições e tags...')
            self.launch(lambda:core.update_channel_metadata(dialog.edits,self.log))

    def edit_credits(self):
        value=simpledialog.askstring('Créditos adicionais','Créditos do próximo vídeo: compositores, intérpretes, estúdios, links e fontes. Não informe dados privados.',initialvalue=self.extra_credits,parent=self)
        if value is not None:
            self.extra_credits=value.strip()
            self.log('Créditos adicionais '+('definidos para o próximo vídeo.' if self.extra_credits else 'limpos.'))

    def start(self,selected_audio=None,skip_alignment=False,lyric_origin=''):
        p=selected_audio or filedialog.askopenfilename(title='Escolha um áudio que você pode utilizar',initialdir=self.music_folder if self.music_folder and Path(self.music_folder).is_dir() else str(Path.home()),filetypes=[('Áudio e vídeo','*.mp3 *.wav *.m4a *.flac *.ogg *.opus *.aac *.wma *.mp4 *.mkv *.webm *.mov'),('Todos','*.*')]);
        if not p: return
        self.main_tabs.select(0)
        self.music_folder=str(Path(p).parent); self.save_preferences()
        mode=self.background_mode.get(); library=self.background_library.get() or None
        audio=Path(p); background=self.background.get() or None; upload=self.auto.get(); local_replace=self.replace_local.get(); privacy=self.privacy_value(); title=core.video_title(audio)
        if mode in core.AMV_MODES:
            self.log('AMV: estilo automático, romântico, ação ou festa/dança; cortes adaptados ao áudio e clipes autorizados.')
        elif mode==core.SENSUAL_MODE:
            self.log('Sensual: clipes AMV em movimento, seleção de festa/dança, rejeição de cenas escuras e de conflito; sem fotos ou internet.')
        if upload and privacy!='private' and not messagebox.askyesno('Visibilidade',f'Enviar como {self.privacy.get()}? O vídeo poderá ser visto por outras pessoas.'): return
        settings=self.playlist_settings() if upload else (self.playlist_mode.get(),self.playlist_manual.get())
        if settings is None: return
        try:
            delay=float(self.lyric_delay.get().strip().replace(',','.'))
            if not -10<=delay<=10: raise ValueError()
        except ValueError:
            messagebox.showerror('Ajuste da letra','Informe um valor entre -10 e +10 segundos.'); return
        reading_mode=self.reading_mode.get()
        auto_align=self.auto_align.get() and not skip_alignment
        review_before_render=self.review_before_render.get() and not skip_alignment
        model_size=self.align_model.get()
        pasted=self.pasted_lyrics.get('1.0','end-1c').strip()
        if not lyric_origin and pasted and pasted==getattr(self,'imported_lyrics',None): lyric_origin='Letras.mus.br (texto importado; tempos não verificados).'
        lyric_file=self.lyric_file.get() or None; search_title=self.lyric_title.get().strip(); search_artist=self.lyric_artist.get().strip()
        self.last_lyric_query=' '.join(v for v in (search_artist,search_title) if v) or core.lyric_search_name(audio.stem)
        extra_credits=self.extra_credits
        self.clear_lyric()
        self.lyric_delay.set('0.0')
        self.last_video=None; self.last_url=None; self.status.set('Processando '+audio.name); self.log('Música: '+audio.name)
        def job():
            source_info={'label':lyric_origin or ('Texto fornecido pelo usuário.' if pasted else '')}
            def request_review(text,run_alignment=False):
                self.events.put(('alignment_review',(audio,text,search_title,search_artist,lyric_file,delay,source_info['label'],run_alignment)))
            def align_for_render(text):
                if review_before_render:
                    request_review(text,True)
                    return None
                self.log('Sincronização automática antes de gerar; só abrirá o editor se precisar de revisão.')
                try:
                    value,count,total=core.align_lyrics_bounded(audio,text,self.log,'pt',model_size)
                    if count==total and total>0 and core.alignment_lines(value)==core.alignment_lines(text):
                        _,duration=core.audio_details(audio)
                        if not duration: raise ValueError('Duração indisponível.')
                        validated=core.validate_manual_lrc(value,duration)
                        source_info['label']=(source_info['label']+' Tempos processados automaticamente.').strip()
                        self.log(f'{count}/{total} versos com tempos válidos. Gerando vídeo automaticamente.')
                        return validated
                    self.log(f'{count}/{total} versos marcados; aguardando revisão.')
                    request_review(value if value and core.alignment_lines(value)==core.alignment_lines(text) else text)
                except Exception as exc:
                    self.log('Sincronização automática precisa de revisão: '+str(exc)[:300])
                    request_review(text)
                return None
            try:
                # A pasted untimed text is the authoritative source. No need
                # to search another recording to synchronize its words.
                if auto_align and pasted and not re.search(r'(?m)^\s*\[\d+:\d{1,2}',pasted):
                    cues=align_for_render(pasted)
                    if cues is None: return False
                    self.events.put(('pasted_used',None))
                elif pasted:
                    cues=core.resolve_pasted_lyrics(audio,pasted,self.log,lyric_file=lyric_file,search_title=search_title,search_artist=search_artist)
                    self.events.put(('pasted_used',None))
                    if review_before_render:
                        request_review(core.cues_to_manual_lrc(cues))
                        return False
                else:
                    cues=core.get_cues(audio,log=self.log,lyric_file=lyric_file,search_title=search_title,search_artist=search_artist,allow_plain=auto_align,source_info=source_info)
                    if auto_align and not lyric_file and not core.manual_lyric_path(audio).is_file() and not audio.with_suffix('.lrc').is_file():
                        cues=align_for_render(core.cues_to_manual_lrc(cues))
                        if cues is None: return False
                    elif review_before_render:
                        request_review(core.cues_to_manual_lrc(cues))
                        return False
            except core.LyricsNeedTiming as exc:
                if auto_align and (pasted or exc.text):
                    self.events.put(('alignment_review',(audio,pasted or exc.text,search_title,search_artist,lyric_file,delay,source_info['label'])))
                    return False
                self.events.put(('need_timing',(audio,pasted,str(exc),search_title,search_artist,lyric_file,delay)))
                return False
            self.events.put(('timing',(audio,core.cues_to_manual_lrc(core.shift_lyric_cues(cues,delay)))))
            target=core.new_output(audio); core.render_video(audio,cues,target,background,self.log,background_mode=mode,library=library,reading_mode=reading_mode,lyric_delay=delay,credit_title=search_title,credit_artist=search_artist,extra_credits=extra_credits,lyric_source=lyric_origin or source_info['label']); self.events.put(('video',(target,title))); self.events.put(('credits_used',None))
            try: core.register_video(audio,cues,target,mode)
            except Exception as exc: self.log('Registro de duplicados indisponível: '+str(exc)[:180])
            self.events.put(('render_ready',target))
            core.finish_video(target,title,privacy,upload,local_replace,self.log,lambda url:self.events.put(('url',url)),*settings)
        self.launch(job)
    def publish_saved(self):
        if self.busy: return
        core.OUTPUT.mkdir(parents=True,exist_ok=True)
        p=filedialog.askopenfilename(title='Escolha um vídeo salvo pelo Kuro Lyrics',initialdir=str(core.OUTPUT),filetypes=[('Vídeo MP4','*.mp4')])
        if not p: return
        video=Path(p)
        if video.parent.resolve()!=core.OUTPUT.resolve() or video.suffix.lower()!='.mp4' or video.name.endswith('.partial.mp4'):
            messagebox.showinfo('Publicar vídeo','Escolha um MP4 concluído na pasta de vídeos do Kuro Lyrics.'); return
        try: record=core.read_record(video)
        except (OSError,ValueError) as exc: messagebox.showerror('Publicar vídeo',str(exc)); return
        if not record:
            messagebox.showinfo('Publicar vídeo','Este arquivo não possui registro local do Kuro Lyrics. Para evitar envios duplicados, use o YouTube Studio.'); return
        if record.get('youtube_id'):
            messagebox.showinfo('Publicar vídeo','Este vídeo já tem um envio registrado no YouTube.'); return
        settings=self.playlist_settings()
        if settings is None: return
        privacy=self.privacy_value()
        if not messagebox.askyesno('Publicar vídeo',f'Enviar {video.name} como {self.privacy.get()}? Verifique antes se ele já está no YouTube Studio.'): return
        title=core.video_title(video)
        self.last_video=None; self.last_url=None
        self.status.set('Enviando vídeo salvo...')
        def job():
            if core.file_digest(video)!=record.get('output_hash'):
                raise ValueError('O arquivo mudou desde a geração. Envio interrompido para proteger o registro.')
            self.events.put(('video',(video,title)))
            core.finish_video(video,title,privacy,True,False,self.log,lambda url:self.events.put(('url',url)),*settings)
        self.launch(job)
    def retry(self):
        if not self.last_video: return
        video,title=self.last_video; privacy=self.privacy_value()
        if privacy!='private' and not messagebox.askyesno('Visibilidade',f'Enviar como {self.privacy.get()}?'): return
        settings=self.playlist_settings()
        if settings is None: return
        local_replace=self.replace_local.get(); self.status.set('Enviando vídeo salvo...'); self.launch(lambda:core.finish_video(video,title,privacy,True,local_replace,self.log,lambda url:self.events.put(('url',url)),*settings))
    def open_folder(self):
        core.OUTPUT.mkdir(exist_ok=True)
        if os.name=='nt': os.startfile(str(core.OUTPUT))
        elif sys.platform=='darwin': subprocess.Popen(['open',str(core.OUTPUT)])
        else: subprocess.Popen(['xdg-open',str(core.OUTPUT)])
    def open_url(self):
        if self.last_url: webbrowser.open(self.last_url)
    def notification_app_active(self,popup=None):
        """Check real foreground ownership, excluding the notice itself."""
        try:
            if os.name=='nt':
                import ctypes
                from ctypes import wintypes
                user32=ctypes.windll.user32
                user32.GetForegroundWindow.restype=wintypes.HWND
                user32.GetAncestor.argtypes=[wintypes.HWND,wintypes.UINT]
                user32.GetAncestor.restype=wintypes.HWND
                user32.GetWindowThreadProcessId.argtypes=[wintypes.HWND,ctypes.POINTER(wintypes.DWORD)]
                hwnd=user32.GetForegroundWindow()
                if not hwnd: return False
                pid=wintypes.DWORD()
                user32.GetWindowThreadProcessId(hwnd,ctypes.byref(pid))
                if pid.value!=os.getpid(): return False
                if popup is not None and hwnd==user32.GetAncestor(popup.winfo_id(),2): return False
                return True
            focus=self.focus_displayof()
            return focus is not None and (popup is None or focus.winfo_toplevel()!=popup)
        except Exception: return False

    def show_notification(self,title,message):
        """Dismiss on click, or after one second while the app is in foreground."""
        initially_active=self.notification_app_active()
        popup=None
        try:
            popup=tk.Toplevel(self)
            popup.withdraw()
            popup.overrideredirect(True)
            popup.attributes('-topmost',True)
            popup.configure(bg='#82aaff',padx=1,pady=1)
            body=tk.Frame(popup,bg='#202c43',padx=18,pady=14,cursor='hand2')
            body.pack(fill='both',expand=True)
            tk.Label(body,text='KURO LYRICS',font=('Arial',10,'bold'),bg='#202c43',fg='#b7d0ff',cursor='hand2').pack(anchor='w')
            tk.Label(body,text=title,font=('Arial',15,'bold'),bg='#202c43',fg='white',cursor='hand2').pack(anchor='w',pady=(6,4))
            tk.Label(body,text=message,font=('Arial',11),bg='#202c43',fg='#f2f4fa',justify='left',wraplength=310,cursor='hand2').pack(anchor='w')
            tk.Label(body,text='Clique para abrir o Kuro Lyrics',font=('Arial',9),bg='#202c43',fg='#aab8cf',cursor='hand2').pack(anchor='w',pady=(12,0))
            def dismiss(event=None):
                try:
                    if popup.winfo_exists(): popup.destroy()
                except tk.TclError: pass
                return 'break'
            def open_app(event=None):
                dismiss()
                try:
                    self.deiconify()
                    self.lift()
                    if os.name=='nt':
                        import ctypes
                        from ctypes import wintypes
                        user32=ctypes.windll.user32
                        user32.GetAncestor.argtypes=[wintypes.HWND,wintypes.UINT]
                        user32.GetAncestor.restype=wintypes.HWND
                        user32.SetForegroundWindow.argtypes=[wintypes.HWND]
                        user32.SetForegroundWindow.restype=wintypes.BOOL
                        hwnd=user32.GetAncestor(self.winfo_id(),2)
                        if hwnd: user32.SetForegroundWindow(hwnd)
                    self.focus_force()
                except Exception as exc:
                    self.log('Não foi possível trazer a janela para frente: '+str(exc)[:120])
                return 'break'
            for widget in (popup,body,*body.winfo_children()):
                widget.bind('<Button-1>',open_app)
            popup.bind('<Escape>',dismiss)
            popup.protocol('WM_DELETE_WINDOW',dismiss)
            popup.update_idletasks()
            left,top,right,bottom=0,0,self.winfo_screenwidth(),self.winfo_screenheight()
            if os.name=='nt':
                try:
                    import ctypes
                    from ctypes import wintypes
                    area=wintypes.RECT()
                    if ctypes.windll.user32.SystemParametersInfoW(0x0030,0,ctypes.byref(area),0):
                        left,top,right,bottom=area.left,area.top,area.right,area.bottom
                except Exception: pass
            width=max(350,popup.winfo_reqwidth())
            height=popup.winfo_reqheight()
            x=max(left,right-width-18); y=max(top,bottom-height-18)
            popup.geometry(f'{width}x{height}+{x}+{y}')
            if os.name=='nt':
                try:
                    import ctypes
                    from ctypes import wintypes
                    user32=ctypes.windll.user32
                    user32.GetAncestor.argtypes=[wintypes.HWND,wintypes.UINT]
                    user32.GetAncestor.restype=wintypes.HWND
                    hwnd=user32.GetAncestor(popup.winfo_id(),2)
                    user32.GetWindowLongW.argtypes=[wintypes.HWND,ctypes.c_int]
                    user32.SetWindowLongW.argtypes=[wintypes.HWND,ctypes.c_int,ctypes.c_long]
                    if hwnd:
                        style=user32.GetWindowLongW(hwnd,-20)
                        user32.SetWindowLongW(hwnd,-20,style|0x08000000) # WS_EX_NOACTIVATE
                except Exception: pass
            popup.deiconify()
            popup.lift()
            if initially_active:
                popup.after(1000,dismiss)
                self.log('Notificação visual exibida; fechamento automático em 1 segundo.')
            else:
                def check_foreground():
                    if not popup.winfo_exists(): return
                    if self.notification_app_active(popup):
                        popup.after(1000,dismiss)
                    else:
                        popup.after(250,check_foreground)
                popup.after(250,check_foreground)
                self.log('Notificação visual exibida; clique para abrir ou volte ao Kuro Lyrics.')
        except Exception as exc:
            if popup is not None:
                try: popup.destroy()
                except tk.TclError: pass
            self.log('Não foi possível exibir a notificação: '+str(exc)[:180])
        try:
            if os.name=='nt':
                import winsound
                winsound.PlaySound('SystemNotification',winsound.SND_ALIAS|winsound.SND_ASYNC|winsound.SND_NODEFAULT)
            else: self.bell()
        except Exception:
            try: self.bell()
            except tk.TclError: pass

    def test_notification(self):
        self.show_notification('Teste de notificação','Esta é uma notificação de teste. Nenhum vídeo precisa ser gerado.')

    def notify_render_ready(self,video):
        """Notify once per completed render, independently of YouTube upload."""
        self.status.set('Vídeo pronto! '+video.name)
        self.log('Vídeo concluído: '+video.name)
        self.show_notification('Vídeo pronto!',video.stem[:180]+'\nSeu vídeo está salvo na pasta de vídeos.')

    def poll(self):
        try:
            while True:
                kind,value=self.events.get_nowait()
                if kind=='log':
                    self.log_box.configure(state='normal'); self.log_box.insert('end',value+'\n'); self.log_box.see('end'); self.log_box.configure(state='disabled')
                elif kind=='letras_imported':
                    self.set_busy(False)
                    title,artist,lyrics=value
                    self.clear_lyric()
                    self.lyric_title.set(title); self.lyric_artist.set(artist)
                    self.pasted_lyrics.delete('1.0','end'); self.pasted_lyrics.insert('1.0',lyrics)
                    self.imported_lyrics=lyrics
                    self.imported_audio=None
                    self.lyric_label.set('Letra importada do Letras.mus.br (sem tempos verificados)')
                    self.main_tabs.select(0)
                    self.status.set('Letra importada. Escolha um áudio local ou importe um arquivo por URL.')
                    self.log('Letra importada; confirme a gravação e sincronize os tempos antes de gerar.')
                elif kind=='audio_imported':
                    self.set_busy(False)
                    self.imported_audio=value
                    self.status.set('Áudio importado. Clique em Gerar com áudio importado.')
                    self.log('Arquivo de mídia importado e duração validada; nenhuma geração ou publicação iniciada.')
                elif kind=='url_import_failed':
                    self.set_busy(False); self.status.set(value)
                    messagebox.showerror('Importação por URL',value,parent=self)
                elif kind=='playlists':
                    self.playlist_choices={f'{title} [{pid}]':pid for pid,title in value}
                    self.playlist_name.configure(values=list(self.playlist_choices))
                    self.playlist_mode.set('Manual')
                    self.log(f'{len(value)} playlists carregadas. Selecione uma ou digite um novo nome.')
                elif kind=='metadata_review':
                    self.set_busy(False)
                    self.after_idle(lambda rows=value:self.review_channel_metadata(rows))
                    break
                elif kind=='alignment_review':
                    self.set_busy(False)
                    self.status.set('Revise a letra ou os tempos antes de gerar.')
                    self.after_idle(lambda args=value:self.review_auto_alignment(*args))
                    break
                elif kind=='need_timing':
                    self.set_busy(False)
                    audio,pasted,reason,search_title,search_artist,lyric_file,delay=value
                    self.status.set('Letra sem tempos compatíveis. Sincronize no editor.')
                    self.log(reason)
                    self.after_idle(lambda a=audio,p=pasted,t=search_title,b=search_artist,f=lyric_file,d=delay:self.resume_manual_timing(a,p,t,b,f,d))
                    break
                elif kind=='timing': self.last_timing=value
                elif kind=='pasted_used':
                    self.pasted_lyrics.configure(state='normal'); self.pasted_lyrics.delete('1.0','end'); self.pasted_lyrics.configure(state='disabled' if self.busy else 'normal')
                elif kind=='credits_used': self.extra_credits=''
                elif kind=='render_ready': self.notify_render_ready(value)
                elif kind=='video': self.last_video=value
                elif kind=='url': self.last_url=value; self.log('Publicado: '+value)
                elif kind=='done': self.set_busy(False); self.status.set('Concluído! '+('Vídeo enviado ao YouTube.' if self.last_url else 'Arquivo salvo ou conta conectada.'))
                elif kind=='error': self.set_busy(False); self.status.set('Erro: '+value[:200]); messagebox.showerror('Não foi possível concluir',value[:1800]+ ('\n\nO vídeo local foi salvo. Verifique o YouTube Studio antes de repetir o envio.' if self.last_video else ''))
        except queue.Empty: pass
        self.after(120,self.poll)
    def on_close(self):
        if self.busy and not messagebox.askyesno('Sair','Há uma tarefa em andamento. Fechar mesmo assim?'): return
        self.save_preferences()
        self.destroy()

class MetadataReview(tk.Toplevel):
    def __init__(self,parent,rows):
        super().__init__(parent)
        self.parent=parent; self.rows=rows; self.edits=[]; self.current=None
        registered=core.metadata_registered_ids()
        self.proposals=[core.suggest_video_metadata(v['snippet'],registered=v['id'] in registered) for v in rows]
        self.title('Revisar títulos, descrições e tags do YouTube')
        self.geometry('920x680'); self.minsize(720,520); self.transient(parent); self.grab_set()
        self.protocol('WM_DELETE_WINDOW',self.destroy)
        frame=ttk.Frame(self,padding=12); frame.pack(fill='both',expand=True)
        ttk.Label(frame,text='Sugestões automáticas para vídeos musicais. Se faltar algum lyric video, use Gerar como letra. Revise antes de aplicar.',wraplength=870).pack(anchor='w')
        pane=ttk.Panedwindow(frame,orient='horizontal'); pane.pack(fill='both',expand=True,pady=8)
        left=ttk.Frame(pane); right=ttk.Frame(pane); pane.add(left,weight=1); pane.add(right,weight=2)
        self.listbox=tk.Listbox(left,exportselection=False,width=42)
        scroll=ttk.Scrollbar(left,command=self.listbox.yview); self.listbox.configure(yscrollcommand=scroll.set)
        scroll.pack(side='right',fill='y'); self.listbox.pack(fill='both',expand=True)
        self.selected=tk.BooleanVar(value=False); self.included=set()
        for i,v in enumerate(rows):
            old=v['snippet']; new=self.proposals[i]
            if any(new[k]!=old.get(k,[] if k=='tags' else '') for k in ('title','description','tags')):
                self.included.add(i)
            self.listbox.insert('end',self.label(i))
        self.original=tk.StringVar()
        ttk.Label(right,textvariable=self.original,wraplength=510).pack(anchor='w')
        self.title_value=tk.StringVar()
        ttk.Label(right,text='Título proposto').pack(anchor='w',pady=(8,0))
        ttk.Entry(right,textvariable=self.title_value).pack(fill='x')
        ttk.Label(right,text='Descrição (preserve créditos e avisos necessários)').pack(anchor='w',pady=(8,0))
        self.description=tk.Text(right,wrap='word',height=10,undo=True); self.description.pack(fill='both',expand=True)
        ttk.Label(right,text='Tags separadas por vírgula').pack(anchor='w',pady=(8,0))
        self.tags=tk.Text(right,wrap='word',height=4); self.tags.pack(fill='x')
        actions=ttk.Frame(right); actions.pack(fill='x')
        ttk.Checkbutton(actions,text='Incluir este vídeo na atualização',variable=self.selected,command=self.toggle).pack(side='left')
        ttk.Button(actions,text='Gerar como letra',command=self.generate_selected).pack(side='right')
        row=ttk.Frame(frame); row.pack(fill='x')
        ttk.Button(row,text='Desmarcar todos',command=self.clear_selection).pack(side='left')
        ttk.Button(row,text='Gerar todos como letra',command=self.generate_all).pack(side='left',padx=4)
        ttk.Button(row,text='Cancelar',command=self.destroy).pack(side='right')
        ttk.Button(row,text='Aplicar alterações selecionadas',command=self.apply).pack(side='right',padx=5)
        self.listbox.bind('<<ListboxSelect>>',self.switch)
        self.listbox.selection_set(0); self.switch()

    def label(self,i):
        return ('[X] ' if i in self.included else '[ ] ')+self.rows[i]['snippet'].get('title','Sem título')

    def refresh_label(self,i):
        selected=self.listbox.curselection()
        self.listbox.delete(i); self.listbox.insert(i,self.label(i))
        if selected: self.listbox.selection_set(selected[0])

    def stash(self):
        if self.current is None: return
        self.proposals[self.current]={'title':self.title_value.get().strip(),
            'description':self.description.get('1.0','end-1c'),
            'tags':list(dict.fromkeys(t.strip() for t in self.tags.get('1.0','end-1c').split(',') if t.strip()))}

    def switch(self,event=None):
        selection=self.listbox.curselection()
        if not selection: return
        i=selection[0]
        if i==self.current: return
        self.stash(); self.current=i
        old=self.rows[i]['snippet']; new=self.proposals[i]
        self.original.set('Atual: '+old.get('title',''))
        self.title_value.set(new['title'])
        self.description.delete('1.0','end'); self.description.insert('1.0',new['description'])
        self.tags.delete('1.0','end'); self.tags.insert('1.0',', '.join(new['tags']))
        self.selected.set(i in self.included)

    def generate_selected(self):
        if self.current is None: return
        self.stash()
        i=self.current; self.proposals[i]=core.suggest_video_metadata(self.proposals[i],force_lyric=True)
        self.included.add(i); self.refresh_label(i)
        self.current=None; self.switch()

    def generate_all(self):
        if not messagebox.askyesno('Gerar sugestões','Todos os vídeos listados são vídeos de letra? Esta opção prepara sugestões para todos, inclusive vídeos de outras categorias. Nada será publicado até aplicar.',parent=self): return
        self.stash()
        for i in range(len(self.rows)):
            self.proposals[i]=core.suggest_video_metadata(self.proposals[i],force_lyric=True)
            self.included.add(i); self.refresh_label(i)
        self.current=None; self.switch()

    def toggle(self):
        if self.current is None: return
        if self.selected.get(): self.included.add(self.current)
        else: self.included.discard(self.current)
        self.refresh_label(self.current)

    def clear_selection(self):
        self.included.clear(); self.selected.set(False)
        for i in range(len(self.rows)): self.refresh_label(i)

    def apply(self):
        self.stash()
        changes=[]
        for i in sorted(self.included):
            old=self.rows[i]; new=self.proposals[i]
            if any(new[k]!=old['snippet'].get(k,[] if k=='tags' else '') for k in ('title','description','tags')):
                changes.append((old,new))
        if not changes:
            messagebox.showinfo('Metadados','Nenhuma alteração selecionada.',parent=self); return
        if not messagebox.askyesno('Aplicar alterações',f'Atualizar título, descrição e tags de {len(changes)} vídeo(s) no canal? Os vídeos não serão reenviados nem excluídos. Revise as sugestões e mantenha os créditos.',parent=self): return
        self.edits=changes; self.destroy()


class ManualLyrics(tk.Toplevel):
    def __init__(self,parent,audio,initial_text=None,auto_align=False):
        super().__init__(parent)
        self.parent=parent; self.audio=audio; self.saved=False; self.generate=False; self.saved_text=''; self.preview_rows=[]; self.preview_active=None
        self.title('Letra manual — '+audio.name)
        # Fit the dialog to the available display, including Windows DPI scaling.
        width=max(320,min(900,self.winfo_screenwidth()-60))
        height=max(300,min(760,self.winfo_screenheight()-110))
        self.geometry(f'{width}x{height}')
        self.minsize(min(700,width),min(500,height))
        self.transient(parent); self.grab_set(); self.protocol('WM_DELETE_WINDOW',self.close)
        self.duration=0.; self.position=0.; self.playing=False; self.started=0.; self.base=0.
        self.mixer=None; self.temp=tempfile.TemporaryDirectory(prefix='kuro_manual_')
        self.preview=Path(self.temp.name)/'preview.ogg'
        self.jobs=queue.Queue(); self.loading=True; self.fetching=False; self.aligning=False; self.dirty=False; self.auto_align=auto_align; self.align_started=0.; self.align_message=''
        self.manual_workers={}; self.draining_jobs=False; self.closing=False; self.preview_error=None
        self.load_cancel=threading.Event(); self.load_started=time.monotonic(); self.load_stage='Lendo duração do áudio...'
        self.align_cancel=threading.Event()
        self.timer=None
        self.waveform=(); self.view_start=0.; self.view_span=20.; self.timeline_drag=None; self.timeline_dirty=True
        self.held_verse=None; self.loop_range=None
        self.sync_keys=tk.BooleanVar(value=False); self.sync_keys_started=False; self.sync_pressed=set()
        frame=ttk.Frame(self,padding=10); frame.pack(fill='both',expand=True)
        # Reserve the footer before allocating space to the expanding text box.
        footer=ttk.Frame(frame); footer.pack(side='bottom',fill='x')
        save_row=ttk.Frame(footer); save_row.pack(side='bottom',fill='x',pady=(5,0))
        ttk.Button(save_row,text='Salvar letra',command=lambda:self.save(False)).pack(side='left')
        ttk.Button(save_row,text='Salvar e gerar vídeo',command=lambda:self.save(True)).pack(side='left',padx=6)
        ttk.Button(save_row,text='Fechar',command=self.close).pack(side='right')
        ttk.Label(frame,text='Cole ou carregue a letra. F8: verso; F9: fim/pausa; F6: alternar atalhos.',wraplength=max(240,width-36)).pack(anchor='w',pady=(0,5))
        top=ttk.Frame(frame); top.pack(fill='x')
        self.fetch_btn=ttk.Button(top,text='Carregar letra encontrada',command=self.fetch_lyrics,state='disabled'); self.fetch_btn.pack(side='left')
        ttk.Button(top,text='Abrir TXT/LRC...',command=self.open_text).pack(side='left',padx=6)
        self.status=tk.StringVar(value='Preparando áudio local...')
        ttk.Label(frame,textvariable=self.status,wraplength=max(240,width-36)).pack(fill='x',anchor='w',pady=(3,0))
        alignment=ttk.Frame(frame); alignment.pack(fill='x',pady=(4,0))
        self.align_btn=ttk.Button(alignment,text='Sincronizar (IA)',command=self.align_automatic,state='disabled'); self.align_btn.pack(side='left')
        self.align_language=tk.StringVar(value='Português'); self.align_model=tk.StringVar(value=parent.align_model.get())
        ttk.Combobox(alignment,textvariable=self.align_language,values=('Português','Automático','Inglês','Espanhol'),state='readonly',width=12).pack(side='left',padx=5)
        ttk.Combobox(alignment,textvariable=self.align_model,values=core.ALIGN_MODELS,state='readonly',width=14).pack(side='left',padx=4)
        self.pending_btn=ttk.Button(alignment,text='Completar pendentes',command=lambda:self.align_automatic(pending_only=True),state='disabled'); self.pending_btn.pack(side='left',padx=4)
        self.cancel_align_btn=ttk.Button(alignment,text='Cancelar IA',command=self.cancel_alignment,state='disabled'); self.cancel_align_btn.pack(side='left',padx=4)
        area=ttk.Frame(frame)
        self.text=tk.Text(area,width=40,height=5,wrap='word',undo=True,font=('Consolas',12),bg='#0e1422',fg='#f2f4fa',insertbackground='white')
        scroll=ttk.Scrollbar(area,command=self.text.yview); self.text.configure(yscrollcommand=scroll.set)
        scroll.pack(side='right',fill='y'); self.text.pack(side='left',fill='both',expand=True)
        self.text.tag_configure('next',background='#345077',foreground='white')
        self.text.tag_configure('singing',background='#51451b',foreground='#ffe36c')
        self.text.tag_raise('singing')
        self.text.bind('<<Modified>>',self.changed)
        self.text.bind('<ButtonRelease-1>',lambda e:self.select_timeline_view(),add='+')
        self.text.bind('<KeyRelease>',lambda e:self.select_timeline_view(),add='+')
        self.bind('<F8>',self.mark_event); self.bind('<F9>',self.pause_event)
        self.bind('<KeyPress-F7>',self.hold_begin); self.bind('<KeyRelease-F7>',self.hold_end)
        player=ttk.Frame(footer); player.pack(fill='x')
        self.play_btn=ttk.Button(player,text='Reproduzir',command=self.play_with_shortcuts,state='disabled'); self.play_btn.pack(side='left')
        self.back_btn=ttk.Button(player,text='−5 s (A)',command=lambda:self.seek(self.current_time()-5),state='disabled'); self.back_btn.pack(side='left',padx=4)
        self.forward_btn=ttk.Button(player,text='+5 s (D)',command=lambda:self.seek(self.current_time()+5),state='disabled'); self.forward_btn.pack(side='left')
        self.clock=tk.StringVar(value='00:00.00 / 00:00.00'); ttk.Label(player,textvariable=self.clock).pack(side='right')
        shortcut_row=ttk.Frame(footer); shortcut_row.pack(fill='x',pady=(2,0))
        ttk.Checkbutton(shortcut_row,text='Atalhos (F6)',variable=self.sync_keys,command=self.sync_keys_changed).pack(side='left')
        ttk.Label(shortcut_row,text='A/D: −/+5 s   S: marcar   ↑/↓: verso   Espaço: tocar/pausar',wraplength=max(180,width-160)).pack(side='left',padx=5)
        self.countdown=tk.StringVar(value=''); ttk.Label(footer,textvariable=self.countdown,foreground='#ffe36c',font=('Arial',12,'bold')).pack(anchor='center')
        self.slider=ttk.Scale(footer,from_=0,to=1,orient='horizontal',state='disabled'); self.slider.pack(fill='x',pady=3)
        self.slider.bind('<ButtonRelease-1>',lambda e:self.seek(self.slider.get()))
        self.slider.bind('<KeyRelease>',lambda e:self.seek(self.slider.get()))
        self.dragging=False
        self.slider.bind('<ButtonPress-1>',lambda e:setattr(self,'dragging',True))
        row=ttk.Frame(footer); row.pack(fill='x',pady=2)
        self.mark_btn=ttk.Button(row,text='Marcar verso (S/F8)',command=self.mark,state='disabled'); self.mark_btn.pack(side='left')
        self.pause_btn=ttk.Button(row,text='Marcar fim/pausa (F9)',command=self.mark_pause,state='disabled'); self.pause_btn.pack(side='left',padx=5)
        self.follow=tk.BooleanVar(value=True); ttk.Checkbutton(row,text='Acompanhar letra',variable=self.follow).pack(side='right')
        review=ttk.Frame(footer); review.pack(fill='x',pady=2)
        ttk.Label(review,text='Verso selecionado:').pack(side='left')
        ttk.Button(review,text='−0,25 s',command=lambda:self.adjust_selected(-.25)).pack(side='left',padx=2)
        ttk.Button(review,text='+0,25 s',command=lambda:self.adjust_selected(.25)).pack(side='left',padx=2)
        ttk.Button(review,text='+0,50 s',command=lambda:self.adjust_selected(.5)).pack(side='left',padx=2)
        ttk.Button(review,text='Ouvir trecho',command=self.listen_selected).pack(side='left',padx=5)
        visual_controls=ttk.Frame(frame); visual_controls.pack(fill='x',pady=(4,0))
        self.visual_on=tk.BooleanVar(value=True)
        ttk.Checkbutton(visual_controls,text='Linha do tempo',variable=self.visual_on,command=self.toggle_timeline).pack(side='left')
        ttk.Button(visual_controls,text='− janela',command=lambda:self.pan_timeline(-1)).pack(side='left',padx=2)
        ttk.Button(visual_controls,text='+ janela',command=lambda:self.pan_timeline(1)).pack(side='left',padx=2)
        self.zoom_value=tk.StringVar(value='20 s')
        zoom=ttk.Combobox(visual_controls,textvariable=self.zoom_value,values=('8 s','20 s','60 s','Música inteira'),state='readonly',width=13)
        zoom.pack(side='left',padx=3); zoom.bind('<<ComboboxSelected>>',self.zoom_timeline)
        ttk.Button(visual_controls,text='Desfazer',command=lambda:self.undo_timing(False)).pack(side='right',padx=2)
        ttk.Button(visual_controls,text='Refazer',command=lambda:self.undo_timing(True)).pack(side='right',padx=2)
        self.timeline=tk.Canvas(frame,height=94,bg='#111827',highlightthickness=0,cursor='crosshair')
        self.timeline.pack(fill='x',pady=(3,0))
        self.timeline.bind('<Configure>',lambda e:self.draw_timeline())
        self.timeline.bind('<Button-1>',self.timeline_press)
        self.timeline.bind('<B1-Motion>',self.timeline_move)
        self.timeline.bind('<ButtonRelease-1>',self.timeline_release)
        self.timeline.bind('<MouseWheel>',lambda e:self.pan_timeline(-1 if e.delta>0 else 1))
        tools=ttk.Frame(footer); tools.pack(fill='x',pady=2)
        self.hold_btn=ttk.Button(tools,text='Segure ao cantar (F7)')
        self.hold_btn.pack(side='left'); self.hold_btn.bind('<ButtonPress-1>',self.hold_begin); self.hold_btn.bind('<ButtonRelease-1>',self.hold_end)
        self.loop_btn=ttk.Button(tools,text='Repetir trecho',command=self.toggle_loop); self.loop_btn.pack(side='left',padx=4)
        self.show_karaoke=tk.BooleanVar(value=False)
        ttk.Checkbutton(tools,text='Prévia da letra',variable=self.show_karaoke,command=self.toggle_karaoke).pack(side='right')
        self.karaoke=tk.Canvas(frame,height=82,bg='#111827',highlightthickness=0)
        self.karaoke.bind('<Configure>',lambda e:self.draw_karaoke())
        self.karaoke_state=None
        # Pack the lyric area last; only this area shrinks when space is limited.
        area.pack(fill='both',expand=True,pady=(5,5))
        try: self.install_sync_shortcuts()
        except tk.TclError as exc:
            self.remove_sync_shortcuts()
            self.sync_keys.set(False)
            self.parent.log('Editor manual: atalhos opcionais indisponíveis — '+str(exc))
        self.text.focus_set()
        if initial_text is not None: self.set_text(initial_text)
        def load():
            duration=0.; error=''; source=None
            try:
                _,duration=core.audio_details(audio)
                if not duration: raise ValueError('Duração indisponível.')
                self.jobs.put(('audio_info',duration))
                if self.load_cancel.is_set(): return
                self.jobs.put(('load_stage','Preparando reprodução...'))
                if audio.suffix.lower() in ('.mp3','.ogg'):
                    source=audio
                else:
                    core.prepare_lyric_preview(audio,self.preview)
                    source=self.preview
            except Exception as exc: error=str(exc)[:200] or type(exc).__name__
            if self.load_cancel.is_set(): return
            self.jobs.put(('ready',(duration,error,source)))
            # The saved lyric and waveform must not delay the playback controls.
            initial=''
            try:
                if initial_text is None:
                    manual=core.manual_lyric_path(audio)
                    if manual.is_file(): initial=manual.read_text(encoding='utf-8-sig')
                    elif audio.with_suffix('.lrc').is_file(): initial=core.cues_to_manual_lrc(core.read_lrc(audio.with_suffix('.lrc')))
                    else:
                        cache=core.ROOT/'letras'/'.cache_lrclib'/(manual.stem+'.lrc')
                        if cache.is_file(): initial=core.cues_to_manual_lrc(core.read_lrc(cache))
            except Exception as exc:
                self.jobs.put(('load_warning','Não foi possível ler a letra local: '+str(exc)[:160]))
            if self.load_cancel.is_set(): return
            self.jobs.put(('initial_lyrics',initial))
            if source is not None:
                try: self.jobs.put(('waveform',core.preview_waveform(audio)))
                except Exception: self.jobs.put(('waveform',()))
        self.parent.log('Editor manual: preparando áudio local.')
        self.start_manual_worker('loading',load)
        self.tick()

    def changed(self,event=None):
        if self.text.edit_modified():
            self.dirty=True; self.text.edit_modified(False); self.refresh_preview_rows()

    def set_text(self,value,keep_undo=False):
        self.text.edit_separator()
        self.text.configure(autoseparators=False)
        try:
            self.text.delete('1.0','end'); self.text.insert('1.0',value)
        finally: self.text.configure(autoseparators=True)
        if keep_undo: self.text.edit_separator()
        else: self.text.edit_reset()
        self.text.edit_modified(False); self.dirty=False
        self.text.mark_set('insert','1.0'); self.text.see('insert'); self.refresh_preview_rows()

    def replace_allowed(self):
        return not self.text.get('1.0','end-1c').strip() or messagebox.askyesno('Substituir texto','Substituir o conteúdo atual do editor?',parent=self)

    def open_text(self):
        if self.aligning: return
        p=filedialog.askopenfilename(parent=self,title='Abrir letra',filetypes=[('Letras','*.txt *.lrc'),('Todos','*.*')])
        if not p or not self.replace_allowed(): return
        try:
            raw=Path(p).read_bytes()
            if raw.startswith((b'\xff\xfe',b'\xfe\xff')): value=raw.decode('utf-16')
            else:
                try: value=raw.decode('utf-8-sig')
                except UnicodeDecodeError: value=raw.decode('cp1252')
            if Path(p).suffix.lower()=='.lrc':
                cues=core.read_lrc(Path(p))
                if cues: value=core.cues_to_manual_lrc(cues)
            self.set_text(value); self.dirty=True
        except Exception as exc: messagebox.showerror('Letra',str(exc),parent=self)

    def fetch_lyrics(self):
        if self.loading or self.aligning or self.fetching or not self.replace_allowed(): return
        self.fetching=True; self.fetch_btn.configure(state='disabled'); self.status.set('Buscando letra sem IA...')
        def worker():
            try:
                cues=core.get_cues(self.audio,log=self.parent.log,allow_plain=True)
                self.jobs.put(('lyrics',(core.cues_to_manual_lrc(cues),'')))
            except core.LyricsNeedTiming as exc:
                self.jobs.put(('lyrics',(exc.text or '', '' if exc.text else str(exc))))
            except Exception as exc: self.jobs.put(('lyrics',('',str(exc))))
        self.start_manual_worker('fetching',worker)

    def align_automatic(self,pending_only=False):
        if self.closing or self.loading or self.fetching or self.aligning: return
        self.auto_align=False
        original=self.text.get('1.0','end-1c')
        if not core.alignment_lines(original):
            self.status.set('Cole a letra correta antes de sincronizar.'); return
        self.cancel_loop(); self.held_verse=None
        if self.playing: self.toggle_play()
        language={'Português':'pt','Inglês':'en','Espanhol':'es','Automático':None}[self.align_language.get()]
        model_size=self.align_model.get()
        self.align_cancel.clear()
        self.aligning=True; self.align_started=time.monotonic(); self.align_message='Preparando sincronização local...'
        self.cancel_align_btn.configure(state='normal')
        self.align_btn.configure(state='disabled'); self.pending_btn.configure(state='disabled'); self.fetch_btn.configure(state='disabled')
        self.text.configure(state='disabled')
        self.status.set('Preparando sincronização local...')
        def progress(message):
            self.parent.log(message); self.jobs.put(('align_progress',message))
        def worker():
            try:
                value,count,total=core.align_lyrics_bounded(self.audio,original,progress,language,model_size,pending_only=pending_only,cancel_event=self.align_cancel)
                self.jobs.put(('aligned',(value,count,total,'')))
            except Exception as exc:
                self.jobs.put(('aligned',('',0,0,str(exc))))
        self.start_manual_worker('aligning',worker)

    def cancel_alignment(self):
        if self.aligning:
            self.align_cancel.set()
            self.cancel_align_btn.configure(state='disabled')
            self.align_message='Cancelando sincronização; preservando a letra...'

    def install_sync_shortcuts(self):
        # Tk interprets a leading dot as a window path, not a class bindtag.
        self.sync_bindtag='KuroSync_'+str(self)
        self.sync_bindings={}
        for sequence,handler in (('<KeyPress>',self.sync_shortcut),('<KeyRelease>',self.sync_shortcut_release)):
            self.sync_bindings[sequence]=self.bind_class(self.sync_bindtag,sequence,handler)
        def attach(widget):
            widget.bindtags((self.sync_bindtag,*widget.bindtags()))
            for child in widget.winfo_children(): attach(child)
        attach(self)

    def remove_sync_shortcuts(self):
        tag=getattr(self,'sync_bindtag',None)
        if not tag: return
        for sequence,funcid in getattr(self,'sync_bindings',{}).items():
            try: self.unbind_class(tag,sequence)
            except tk.TclError: pass
            if funcid:
                try: self._root().deletecommand(funcid)
                except (tk.TclError,ValueError): pass
        self.sync_bindings.clear()
        self.sync_bindtag=None

    def sync_keys_changed(self):
        self.sync_keys_started=True
        self.sync_pressed.clear()
        if self.loading or self.aligning or self.fetching: return
        if self.sync_keys.get():
            self.status.set('Atalhos ativos. F6 desativa para editar o texto.')
        else:
            self.status.set('Atalhos desativados. Digitação normal; F6 para ativar.')

    def play_with_shortcuts(self):
        if not self.mixer: return
        if not self.playing and not self.sync_keys_started:
            self.sync_keys.set(True)
            self.sync_keys_changed()
        self.toggle_play()

    def sync_shortcut(self,event):
        key=event.keysym.lower()
        # Preserve text selection, clipboard shortcuts and modified keystrokes.
        if event.state & (0x0001|0x0004|0x0008|0x0080|0x20000): return None
        if key=='f6':
            if key not in self.sync_pressed:
                self.sync_keys.set(not self.sync_keys.get())
                self.sync_keys_changed()
                self.sync_pressed.add(key)
            return 'break'
        if not self.sync_keys.get() or key not in ('a','d','s','up','down','space'): return None
        if isinstance(event.widget,(ttk.Combobox,ttk.Entry,tk.Entry,ttk.Spinbox,tk.Spinbox)): return None
        if key in ('s','space') and key in self.sync_pressed: return 'break'
        self.sync_pressed.add(key)
        if key=='a': self.seek(self.current_time()-5)
        elif key=='d': self.seek(self.current_time()+5)
        elif key=='s':
            if self.editing_allowed(): self.mark()
        elif key=='space': self.toggle_play()
        elif self.editing_allowed(): self.move_verse(-1 if key=='up' else 1)
        return 'break'

    def sync_shortcut_release(self,event):
        key=event.keysym.lower()
        if key in self.sync_pressed:
            self.sync_pressed.discard(key)
            return 'break'
        return None

    def move_verse(self,direction):
        line=int(self.text.index('insert').split('.')[0])+direction
        last=int(self.text.index('end-1c').split('.')[0])
        while 1<=line<=last:
            raw=self.text.get(f'{line}.0',f'{line}.end')
            lyric=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',raw)
            if lyric.strip():
                self.text.tag_remove('sel','1.0','end')
                self.text.mark_set('insert',f'{line}.0')
                self.text.tag_remove('next','1.0','end')
                self.text.tag_add('next',f'{line}.0',f'{line}.end')
                self.text.see('insert'); self.text.focus_set()
                self.select_timeline_view()
                return
            line+=direction

    def current_time(self):
        if self.playing and self.mixer:
            ms=self.mixer.music.get_pos()
            if ms>=0: return min(self.duration,self.base+ms/1000)
            return min(self.duration,self.position)
        return self.position

    def toggle_play(self):
        if not self.mixer: return
        if self.playing:
            self.held_verse=None; self.cancel_loop()
            self.position=self.current_time(); self.mixer.music.stop(); self.playing=False
        else:
            if self.position>=self.duration-.05: self.position=0.
            self.play_at(self.position)
        self.play_btn.configure(text='Pausar' if self.playing else 'Reproduzir')

    def play_at(self,seconds):
        try:
            self.base=seconds; self.position=seconds
            self.mixer.music.play(loops=0,start=seconds)
            self.playing=True
        except Exception as exc:
            self.playing=False; self.status.set('Reprodução indisponível: '+str(exc)[:120])

    def seek(self,seconds):
        self.held_verse=None; self.cancel_loop()
        self.dragging=False
        if not self.mixer: return
        self.position=max(0.,min(float(seconds),self.duration))
        if self.playing:
            self.mixer.music.stop()
            if self.position<self.duration-.05: self.play_at(self.position)
            else: self.playing=False; self.play_btn.configure(text='Reproduzir')
        self.slider.set(self.position)

    def refresh_preview_rows(self):
        rows=[]
        for n,line in enumerate(self.text.get('1.0','end-1c').splitlines(),1):
            m=re.match(r'^\s*\[(\d+):([0-5]\d)(?:[.:](\d{1,3}))?\](.*)$',line)
            if m:
                minute,second,fraction,lyric=m.groups()
                seconds=int(minute)*60+int(second)+(float('0.'+fraction) if fraction else 0)
                rows.append((seconds,n,lyric.strip()))
        self.preview_rows=sorted(rows); self.preview_active=None
        self.timeline_dirty=True; self.karaoke_state=None
        self.text.tag_remove('singing','1.0','end')

    def selected_row(self):
        self.refresh_preview_rows()
        line=int(self.text.index('insert').split('.')[0])
        return next((row for row in self.preview_rows if row[1]==line),None)

    def adjust_selected(self,delta):
        if self.aligning or self.fetching or self.loading: return
        row=self.selected_row()
        if not row:
            self.status.set('Selecione uma linha que já tenha tempo.'); return
        seconds,line,_=row
        target=round(seconds+delta,2)
        if abs(target-seconds)<.005: return
        self.cancel_loop(); self.held_verse=None
        others=sorted(self.preview_rows,key=lambda r:r[1])
        idx=others.index(row)
        if target<0 or (self.duration and target>=self.duration) or (idx and target<=others[idx-1][0]) or (idx+1<len(others) and target>=others[idx+1][0]):
            self.status.set('Ajuste ultrapassaria o verso vizinho ou a duração.'); return
        value=self.text.get(f'{line}.0',f'{line}.end')
        value=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',value)
        self.text.edit_separator(); self.text.replace(f'{line}.0',f'{line}.end',core.format_lrc_stamp(target)+value); self.text.edit_separator()
        self.text.mark_set('insert',f'{line}.0'); self.text.focus_set()
        self.refresh_preview_rows()
        self.status.set(f'Verso ajustado: {core.format_lrc_stamp(target)}. Ouça novamente para conferir.')

    def listen_selected(self):
        row=self.selected_row()
        if not row or not self.mixer:
            self.status.set('Selecione um verso com tempo e aguarde o áudio.'); return
        self.seek(max(0,row[0]-3))
        if not self.playing: self.toggle_play()

    def update_preview_highlight(self):
        active=None; pause_start=0.; resume=None
        for seconds,line,lyric in self.preview_rows:
            if seconds>self.position:
                if lyric: resume=seconds; break
                continue
            active=line if lyric else None
            if not lyric: pause_start=seconds
        number=''
        if active is None and resume is not None and not self.aligning:
            for a,b,n in core.countdown_intervals(pause_start,resume):
                if a<=self.position<b:
                    number=f'Próximo verso em {n} s'; break
        if self.countdown.get()!=number: self.countdown.set(number)
        if active==self.preview_active: return
        self.preview_active=active
        self.text.tag_remove('singing','1.0','end')
        if active:
            self.text.tag_add('singing',f'{active}.0',f'{active}.end')
            if self.follow.get() and self.playing: self.text.see(f'{active}.0')

    def mark_event(self,event):
        self.mark(); return 'break'

    def pause_event(self,event):
        self.mark_pause(); return 'break'

    def mark(self):
        if self.aligning: return
        if not self.mixer: return
        line=int(self.text.index('insert').split('.')[0])
        last=int(self.text.index('end-1c').split('.')[0])
        # Do not silently skip a marked pause; only skip physically empty rows.
        while line<=last and not self.text.get(f'{line}.0',f'{line}.end').strip(): line+=1
        if line>last: return
        value=self.text.get(f'{line}.0',f'{line}.end')
        value=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',value)
        self.text.delete(f'{line}.0',f'{line}.end')
        self.text.insert(f'{line}.0',core.format_lrc_stamp(self.current_time())+value)
        if line==last: self.text.insert('end-1c','\n')
        self.text.mark_set('insert',f'{line+1}.0')
        self.text.tag_remove('next','1.0','end')
        self.text.tag_add('next',f'{line+1}.0',f'{line+1}.end')
        self.text.see('insert'); self.text.focus_set()

    def mark_pause(self):
        if self.aligning: return
        if not self.mixer: return
        line=int(self.text.index('insert').split('.')[0])
        self.text.insert(f'{line}.0',core.format_lrc_stamp(self.current_time())+'\n')
        self.text.mark_set('insert',f'{line+1}.0'); self.text.see('insert'); self.text.focus_set()

    def editing_allowed(self):
        return not (self.loading or self.fetching or self.aligning)

    def select_timeline_view(self):
        if not hasattr(self,'timeline') or self.playing or self.timeline_drag: return
        line=int(self.text.index('insert').split('.')[0])
        row=next((r for r in self.preview_rows if r[1]==line),None)
        if row:
            left,right=self.timeline_bounds()
            if not left<=row[0]<=right: self.view_start=row[0]-self.view_span/2
        self.timeline_dirty=True

    def toggle_timeline(self):
        if self.visual_on.get():
            self.timeline.pack(fill='x',pady=(3,0),before=self.text.master)
            self.timeline_dirty=True
        else: self.timeline.pack_forget()

    def toggle_karaoke(self):
        if self.show_karaoke.get():
            self.karaoke.pack(fill='x',pady=3,before=self.text.master)
            self.karaoke_state=None; self.draw_karaoke()
        else: self.karaoke.pack_forget()

    def timeline_bounds(self):
        span=min(max(.1,self.duration),self.view_span)
        left=max(0.,min(self.view_start,max(0.,self.duration-span)))
        return left,left+span

    def zoom_timeline(self,event=None):
        value=self.zoom_value.get()
        self.view_span=max(.1,self.duration) if value=='Música inteira' else float(value.split()[0])
        self.view_start=self.position-self.view_span/2
        self.timeline_dirty=True; self.draw_timeline()

    def pan_timeline(self,direction):
        if self.timeline_drag: return 'break'
        left,right=self.timeline_bounds()
        self.view_start=max(0.,min(left+direction*(right-left)*.75,max(0.,self.duration-(right-left))))
        self.timeline_dirty=True; self.draw_timeline()
        return 'break'

    def x_to_time(self,x):
        left,right=self.timeline_bounds()
        return max(0.,min(self.duration,left+(right-left)*max(0.,min(1.,x/max(1,self.timeline.winfo_width())))))

    def draw_timeline(self):
        if not hasattr(self,'timeline') or not self.visual_on.get(): return
        c=self.timeline; c.delete('all')
        width=max(1,c.winfo_width()); height=max(1,c.winfo_height())
        if self.duration<=0: return
        left,right=self.timeline_bounds(); span=right-left
        def px(t): return (t-left)*width/span
        mid=height*.55
        c.create_line(0,mid,width,mid,fill='#334155')
        if self.waveform:
            for x in range(0,width,3):
                a=max(0,int((left+span*x/width)*50))
                b=min(len(self.waveform),max(a+1,int((left+span*(x+3)/width)*50)))
                peak=max(self.waveform[a:b],default=0.)*height*.25
                c.create_line(x,mid-peak,x,mid+peak,fill='#64748b',width=2)
        step=1 if span<=12 else 5 if span<=35 else 10 if span<=90 else 30 if span<=360 else 120
        t=int(left//step)*step
        while t<=right:
            if t>=left:
                x=px(t)
                c.create_line(x,0,x,10,fill='#64748b')
                c.create_text(x+3,2,anchor='nw',text=core.format_lrc_stamp(t)[1:6],fill='#cbd5e1',font=('Arial',8))
            t+=step
        selected=int(self.text.index('insert').split('.')[0])
        for seconds,line,lyric in self.preview_rows:
            if not left<=seconds<=right: continue
            x=px(seconds); color='#facc15' if line==selected else '#60a5fa' if lyric else '#34d399'
            c.create_line(x,18,x,height,fill=color,width=3 if line==selected else 1)
            c.create_polygon(x-4,18,x+4,18,x,25,fill=color,outline='')
            label=(lyric[:22] if lyric else 'Fim/pausa')
            c.create_text(x+4,20 if line%2 else height-15,anchor='nw',text=label,fill=color,font=('Arial',8))
        if self.timeline_drag:
            x=px(self.timeline_drag[1])
            c.create_line(x,12,x,height,fill='white',width=2,dash=(3,2))
        self.timeline_dirty=False
        self.draw_playhead()

    def draw_playhead(self):
        c=self.timeline; c.delete('playhead')
        left,right=self.timeline_bounds()
        if left<=self.position<=right:
            x=(self.position-left)*max(1,c.winfo_width())/(right-left)
            c.create_line(x,0,x,c.winfo_height(),fill='#fb7185',width=2,tags='playhead')

    def update_timeline(self):
        if not self.visual_on.get() or self.duration<=0: return
        left,right=self.timeline_bounds()
        if self.playing and not self.timeline_drag and not left<=self.position<=right:
            self.view_start=max(0.,self.position-(right-left)*.15); self.timeline_dirty=True
        if self.timeline_dirty: self.draw_timeline()
        else: self.draw_playhead()

    def timeline_press(self,event):
        if not self.editing_allowed() or not self.mixer: return
        self.refresh_preview_rows()
        left,right=self.timeline_bounds(); width=max(1,self.timeline.winfo_width())
        nearby=[r for r in self.preview_rows if left<=r[0]<=right and abs((r[0]-left)*width/(right-left)-event.x)<=9]
        if nearby:
            row=min(nearby,key=lambda r:abs((r[0]-left)*width/(right-left)-event.x))
            if self.playing: self.toggle_play()
            self.text.mark_set('insert',f'{row[1]}.0'); self.text.see('insert')
            self.timeline_drag=(row,row[0]); self.draw_timeline()
        else:
            self.seek(self.x_to_time(event.x)); self.draw_timeline()

    def timeline_move(self,event):
        if self.timeline_drag:
            self.timeline_drag=(self.timeline_drag[0],self.x_to_time(event.x))
            self.draw_timeline()

    def timeline_release(self,event):
        if not self.timeline_drag: return
        row,target=self.timeline_drag; self.timeline_drag=None
        if self.editing_allowed():
            self.text.mark_set('insert',f'{row[1]}.0')
            self.adjust_selected(target-row[0])
        self.timeline_dirty=True; self.draw_timeline()

    def undo_timing(self,redo=False):
        if not self.editing_allowed(): return
        self.held_verse=None; self.cancel_loop()
        try:
            if redo: self.text.edit_redo()
            else: self.text.edit_undo()
            self.dirty=True; self.refresh_preview_rows()
            self.status.set('Alteração refeita.' if redo else 'Alteração desfeita.')
        except tk.TclError: self.status.set('Nenhuma alteração para refazer.' if redo else 'Nenhuma alteração para desfazer.')

    def hold_begin(self,event=None):
        if self.held_verse is not None: return 'break'
        if not self.editing_allowed() or not self.playing or not self.mixer:
            self.status.set('Reproduza o áudio e selecione o verso antes de segurar F7.'); return 'break'
        self.cancel_loop()
        line=int(self.text.index('insert').split('.')[0])
        raw=self.text.get(f'{line}.0',f'{line}.end')
        lyric=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',raw)
        if not core.norm(lyric):
            self.status.set('Selecione uma linha com letra, não uma pausa.'); return 'break'
        self.held_verse=(line,raw,round(self.current_time(),2))
        self.status.set('Marcando verso... solte F7 quando terminar de cantar.')
        return 'break'

    def hold_end(self,event=None):
        held=self.held_verse; self.held_verse=None
        if not held or not self.editing_allowed(): return 'break'
        line,raw,start=held; end=round(self.current_time(),2)
        if self.text.get(f'{line}.0',f'{line}.end')!=raw or not start<end<=self.duration:
            self.status.set('Marcação cancelada: verso alterado ou intervalo inválido.'); return 'break'
        lyric=re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',raw)
        self.refresh_preview_rows()
        previous=next((r for r in reversed(sorted(self.preview_rows,key=lambda r:r[1])) if r[1]<line),None)
        following=[r for r in sorted(self.preview_rows,key=lambda r:r[1]) if r[1]>line]
        # Replace an existing pause immediately after this verse, if present.
        old_pause=following[0] if following and following[0][1]==line+1 and not following[0][2] else None
        next_anchor=following[1] if old_pause and len(following)>1 else following[0] if following and not old_pause else None
        if (previous and start<=previous[0]) or (next_anchor and (start>=next_anchor[0] or end>next_anchor[0])):
            self.status.set('Marcação ultrapassaria o tempo vizinho; nada alterado.'); return 'break'
        replacement=core.format_lrc_stamp(start)+lyric
        if not next_anchor or end<next_anchor[0]:
            replacement+='\n'+core.format_lrc_stamp(end)
        self.text.edit_separator()
        last=f'{line+1}.end' if old_pause else f'{line}.end'
        self.text.replace(f'{line}.0',last,replacement)
        self.text.edit_separator()
        next_line=line+replacement.count('\n')+1
        limit=int(self.text.index('end-1c').split('.')[0])
        while next_line<=limit and not core.norm(re.sub(r'^\s*\[\d+:\d{1,2}(?:[.:]\d{1,3})?\]','',self.text.get(f'{next_line}.0',f'{next_line}.end'))):
            next_line+=1
        self.text.mark_set('insert',f'{min(next_line,limit+1)}.0'); self.text.see('insert')
        self.dirty=True; self.refresh_preview_rows()
        self.status.set('Início e fim marcados. Selecione o próximo verso e segure F7.')
        return 'break'

    def cancel_loop(self):
        self.loop_range=None
        if hasattr(self,'loop_btn'): self.loop_btn.configure(text='Repetir trecho')

    def toggle_loop(self):
        if self.loop_range:
            self.cancel_loop(); return
        if not self.editing_allowed() or not self.mixer: return
        row=self.selected_row()
        if not row or not row[2]:
            self.status.set('Selecione um verso marcado para repetir.'); return
        after=next((r[0] for r in self.preview_rows if r[0]>row[0]),min(self.duration,row[0]+5))
        start=max(0.,row[0]-1.5); end=min(self.duration,max(row[0]+.5,after)+1.)
        if end<=start: return
        if self.playing: self.toggle_play()
        self.seek(start); self.loop_range=(start,end); self.loop_btn.configure(text='Parar repetição')
        self.play_at(start); self.play_btn.configure(text='Pausar' if self.playing else 'Reproduzir')

    def draw_karaoke(self):
        if not hasattr(self,'karaoke') or not self.show_karaoke.get(): return
        rows=[r for r in self.preview_rows if r[2]]
        active=next((i for i,r in enumerate(rows) if r[1]==self.preview_active),None)
        upcoming=[r for r in rows if r[0]>self.position]
        if active is not None:
            current=rows[active][2]
            before=rows[active-1][2] if active else ''
            after=rows[active+1][2] if active+1<len(rows) else ''
            colors=('#cbd5e1','#fde047','#ffffff')
        else:
            before=''; current=self.countdown.get() or '♪'
            after=upcoming[0][2] if upcoming else ''
            colors=('#cbd5e1','#fde047','#ffffff')
        state=(before,current,after,self.karaoke.winfo_width())
        if state==self.karaoke_state: return
        self.karaoke_state=state
        c=self.karaoke; c.delete('all')
        x=max(1,c.winfo_width())/2
        for y,value,color,size in zip((14,40,66),(before,current,after),colors,(10,12,10)):
            c.create_text(x,y,text=value,fill=color,font=('Arial',size,'bold'),width=max(10,c.winfo_width()-12))

    def start_manual_worker(self,flag,job):
        # Track the actual worker, not only the UI's busy flag.
        def run():
            try: job()
            except BaseException as exc:
                self.jobs.put(('worker_failed',(flag,str(exc) or type(exc).__name__)))
        worker=threading.Thread(target=run,daemon=True)
        self.manual_workers[flag]=worker
        try: worker.start()
        except Exception as exc:
            self.jobs.put(('worker_failed',(flag,str(exc))))

    def recover_manual_worker(self,flag,reason):
        if not getattr(self,flag,False): return
        setattr(self,flag,False)
        if flag=='aligning':
            self.text.configure(state='normal')
            self.cancel_align_btn.configure(state='disabled')
        if not (self.loading or self.fetching or self.aligning):
            for button in (self.fetch_btn,self.align_btn,self.pending_btn):
                button.configure(state='normal')
        self.status.set('Tarefa encerrada: '+reason[:130]+'. Texto preservado.')
        self.parent.log('Editor manual: '+flag+' — '+reason)

    def drain_manual_jobs(self):
        if self.draining_jobs or self.closing: return
        self.draining_jobs=True
        try:
            while True:
                try: kind,payload=self.jobs.get_nowait()
                except queue.Empty: break
                try: self.handle_manual_job(kind,payload)
                except Exception as exc:
                    self.parent.log('Editor manual: falha ao receber '+kind+' — '+str(exc))
                    flag={'ready':'loading','lyrics':'fetching','aligned':'aligning'}.get(kind)
                    if flag:
                        setattr(self,flag,True)
                        self.recover_manual_worker(flag,'falha ao aplicar resultado: '+str(exc))
            # A finished worker cannot enqueue another result. Check the queue
            # after is_alive() to avoid clearing a flag ahead of its result.
            for flag,worker in list(self.manual_workers.items()):
                if not worker.is_alive() and self.jobs.empty():
                    self.manual_workers.pop(flag,None)
                    if getattr(self,flag,False):
                        self.recover_manual_worker(flag,'tarefa terminou sem resultado')
        finally:
            self.draining_jobs=False

    def handle_manual_job(self,kind,payload):
        if self.load_cancel.is_set() and kind in ('audio_info','load_stage','ready','initial_lyrics','waveform','load_warning'): return
        if kind=='worker_failed':
            flag,reason=payload
            self.recover_manual_worker(flag,reason)
            return
        if kind=='audio_info':
            self.duration=payload
            if self.zoom_value.get()=='Música inteira': self.view_span=max(.1,self.duration)
            self.timeline_dirty=True
        elif kind=='load_stage':
            self.load_stage=payload
            self.parent.log('Editor manual: '+payload)
        elif kind=='load_warning':
            self.parent.log('Editor manual: '+payload)
        elif kind=='ready':
            duration,error,source=payload; self.loading=False; self.duration=duration or 0.
            if self.zoom_value.get()=='Música inteira': self.view_span=max(.1,self.duration)
            self.timeline_dirty=True
            for w in (self.fetch_btn,self.align_btn,self.pending_btn): w.configure(state='normal')
            if error:
                self.status.set('Prévia indisponível: '+error)
                self.parent.log('Editor manual: '+error)
            else:
                try:
                    import pygame
                    pygame.mixer.init(frequency=44100)
                    pygame.mixer.music.load(str(source))
                    self.mixer=pygame.mixer
                    self.slider.configure(to=self.duration,state='normal')
                    for w in (self.play_btn,self.back_btn,self.forward_btn,self.mark_btn,self.pause_btn): w.configure(state='normal')
                    self.status.set('Áudio pronto. F6 alterna atalhos; cole a letra ou reproduza.')
                    self.parent.log(f'Editor manual: áudio pronto ({self.duration:.2f} s).')
                except Exception as exc:
                    self.mixer=None
                    try: pygame.mixer.quit()
                    except Exception: pass
                    self.status.set('Áudio indisponível: '+str(exc)[:120])
                    self.parent.log('Editor manual: reprodução — '+str(exc))
        elif kind=='initial_lyrics':
            if payload and not self.dirty and not self.aligning and not self.fetching and not self.text.get('1.0','end-1c').strip():
                self.set_text(payload)
            if self.auto_align:
                self.auto_align=False
                if not self.aligning and not self.fetching and core.alignment_lines(self.text.get('1.0','end-1c')):
                    self.after_idle(self.align_automatic)
        elif kind=='waveform':
            self.waveform=payload; self.timeline_dirty=True
        elif kind=='align_progress':
            if not self.align_cancel.is_set(): self.align_message=payload[:140]
        elif kind=='aligned':
            value,count,total,error=payload
            self.aligning=False; self.text.configure(state='normal')
            self.cancel_align_btn.configure(state='disabled')
            self.align_btn.configure(state='normal'); self.pending_btn.configure(state='normal'); self.fetch_btn.configure(state='normal')
            if self.align_cancel.is_set():
                self.status.set('Sincronização cancelada. Letra preservada.')
            elif error:
                self.status.set('Sincronização indisponível; texto preservado.')
                messagebox.showerror('Sincronização',error[:1000],parent=self)
            elif count==0:
                self.status.set('Nenhum verso identificado com segurança. Texto preservado.')
            else:
                self.set_text(value,keep_undo=True); self.dirty=True
                if count==total:
                    self.status.set(f'{count}/{total} versos com tempos. Confira o log e ouça antes de salvar.')
                else:
                    self.status.set(f'{count}/{total} versos marcados. Complete as linhas sem tempo.')
                    for n,line in enumerate(value.splitlines(),1):
                        if line.strip() and not re.match(r'^\s*\[\d+:',line):
                            self.text.mark_set('insert',f'{n}.0'); self.text.see('insert'); break
        elif kind=='lyrics':
            value,error=payload; self.fetching=False; self.fetch_btn.configure(state='normal')
            if error: self.status.set('Sem letra encontrada. Cole a letra manualmente.')
            elif not self.dirty or self.replace_allowed():
                self.set_text(value); self.dirty=True; self.status.set('Letra carregada. Edite o texto ou os tempos.')

    def update_manual_preview(self):
        if self.loading:
            elapsed=int(time.monotonic()-self.load_started)
            if elapsed>=50:
                self.load_cancel.set(); self.auto_align=False
                self.recover_manual_worker('loading','Preparação de áudio excedeu 50 s. Feche e reabra o editor para tentar novamente')
            else: self.status.set(f'{self.load_stage} | {elapsed//60:02d}:{elapsed%60:02d} decorridos')
        elif self.aligning:
            elapsed=int(time.monotonic()-self.align_started)
            self.status.set(f'{self.align_message} | {elapsed//60:02d}:{elapsed%60:02d} decorridos')
        if self.playing and self.mixer:
            self.position=self.current_time()
            ended=not self.mixer.music.get_busy()
            if self.loop_range and (ended or self.position>=self.loop_range[1]):
                self.mixer.music.stop(); self.play_at(self.loop_range[0])
            elif ended:
                self.position=self.duration; self.playing=False; self.play_btn.configure(text='Reproduzir')
        if not self.playing and self.loop_range: self.cancel_loop()
        if not self.dragging: self.slider.set(self.position)
        self.update_preview_highlight()
        self.update_timeline(); self.draw_karaoke()
        self.clock.set(core.format_lrc_stamp(self.position)[1:-1]+' / '+core.format_lrc_stamp(self.duration)[1:-1])

    def tick(self):
        self.timer=None
        if self.closing: return
        try:
            self.drain_manual_jobs()
            if self.closing: return
            try:
                self.update_manual_preview()
                self.preview_error=None
            except Exception as exc:
                # A failed waveform/playback refresh must not stop task results.
                error=str(exc) or type(exc).__name__
                if error!=self.preview_error:
                    self.parent.log('Editor manual: atualização da prévia — '+error)
                    self.preview_error=error
        finally:
            if not self.closing:
                self.timer=self.after(75,self.tick)

    def manual_busy(self):
        self.drain_manual_jobs()
        if self.fetching: task='Busca da letra'
        elif self.aligning: task='Sincronização'
        else: return False
        messagebox.showinfo('Letra',task+' ainda em andamento. O texto foi mantido.',parent=self)
        return True

    def save(self,generate):
        if self.manual_busy(): return
        try:
            self.saved_text=self.text.get('1.0','end-1c')
            core.save_manual_lyrics(self.audio,self.saved_text)
        except Exception as exc:
            messagebox.showerror('Letra manual',str(exc),parent=self); return
        self.saved=True; self.generate=generate; self.dirty=False; self.close()

    def close(self):
        if self.manual_busy(): return
        if self.dirty and not messagebox.askyesno('Letra manual','Sair sem salvar as alterações?',parent=self): return
        self.closing=True
        self.load_cancel.set()
        if self.timer: self.after_cancel(self.timer)
        if self.mixer:
            try: self.mixer.music.stop(); self.mixer.music.unload(); self.mixer.quit()
            except Exception: pass
        # Keep the temporary directory alive until the audio worker stops using it.
        worker=self.manual_workers.get('loading'); temporary=self.temp
        def cleanup():
            if worker and worker.is_alive(): worker.join()
            try: temporary.cleanup()
            except OSError: pass
        if worker and worker.is_alive(): threading.Thread(target=cleanup,daemon=True).start()
        else: cleanup()
        try: self.remove_sync_shortcuts()
        finally: self.destroy()

if __name__=='__main__': App().mainloop()
