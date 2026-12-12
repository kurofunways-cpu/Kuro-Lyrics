"""Download permitted, public audio; no authentication, proxies or DRM workarounds."""
import os
import re
import shutil
import tempfile
import uuid
from pathlib import Path
import yt_dlp

MAX_BYTES = 100 * 1024 * 1024

def _filter(info, expected_id, incomplete=False):
    if info.get("has_drm") or info.get("is_live") or info.get("live_status") in {"is_live", "is_upcoming"}:
        return "Mídia protegida ou transmissão ao vivo não suportada."
    if info.get("availability") in {"private", "premium_only", "subscriber_only", "needs_auth"}:
        return "Mídia exige autorização de acesso."
    if expected_id and info.get("id") and info["id"] != expected_id:
        return "A gravação retornada não corresponde ao vídeo."
    return None

def _options(root, runtime, expected_id, observer):
    def progress(data):
        if observer is not None and observer.cancelled():
            raise yt_dlp.utils.DownloadError("Importação cancelada.")
        n = data.get("downloaded_bytes") or 0
        total = data.get("total_bytes") or data.get("total_bytes_estimate") or 0
        if n > MAX_BYTES or total > MAX_BYTES:
            raise yt_dlp.utils.DownloadError("Áudio acima de 100 MB.")
        if observer is not None:
            observer.report(int(n), int(total))

    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "playlist_items": "1",
        "cachedir": False,
        "socket_timeout": 15,
        "retries": 1,
        "fragment_retries": 1,
        "max_filesize": MAX_BYTES,
        "outtmpl": str(root / "audio.%(ext)s"),
        "restrictfilenames": True,
        "overwrites": False,
        "allow_unplayable_formats": False,
        "match_filter": lambda info, *, incomplete=False: _filter(info, expected_id, incomplete),
        "progress_hooks": [progress],
        "format": "bestaudio[ext=m4a][protocol=https]/bestaudio[ext=webm][protocol=https]/bestaudio[ext=m4a]/bestaudio[ext=webm]" if expected_id else "best",
    }
    if runtime:
        opts["js_runtimes"] = {"quickjs": {"path": runtime}}
    return opts

def _download(url, directory, runtime, expected_id, observer=None):
    destination = Path(directory).resolve()
    destination.mkdir(parents=True, exist_ok=True)
    working = Path(tempfile.mkdtemp(prefix="kuro-import-", dir=destination))
    try:
        with yt_dlp.YoutubeDL(_options(working, runtime, expected_id, observer)) as downloader:
            info = downloader.extract_info(url, download=True)
        if not info or _filter(info, expected_id):
            raise RuntimeError("Não foi possível importar esta gravação.")
        if expected_id and (info.get("id") != expected_id or info.get("vcodec") not in (None, "none")):
            raise RuntimeError("O arquivo não é a faixa de áudio esperada.")
        files = [p for p in working.iterdir() if p.is_file() and p.suffix.lower() in {".m4a", ".webm", ".mp3", ".wav", ".ogg", ".opus", ".aac", ".flac"}]
        if len(files) != 1 or not 0 < files[0].stat().st_size <= MAX_BYTES:
            raise RuntimeError("Arquivo de áudio ausente, incompleto ou acima do limite.")
        if observer is not None and observer.cancelled():
            raise RuntimeError("Importação cancelada.")
        final = destination / ("audio-" + uuid.uuid4().hex + files[0].suffix)
        os.replace(files[0], final)
        return str(final)
    finally:
        shutil.rmtree(working, ignore_errors=True)

def download_youtube(video_id, directory, runtime, observer=None):
    if not re.fullmatch(r"[A-Za-z0-9_-]{11}", video_id):
        raise ValueError("Identificador de vídeo inválido.")
    if not runtime or not os.access(runtime, os.X_OK):
        raise RuntimeError("Motor JavaScript indisponível.")
    return _download("https://www.youtube.com/watch?v=" + video_id, directory, runtime, video_id, observer)
