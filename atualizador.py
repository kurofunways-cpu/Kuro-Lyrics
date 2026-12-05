"""Atualiza somente arquivos de código do repositório público escolhido."""
import base64, hashlib, json, os, re, sys, tempfile
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parent
REPO = 'kurofunways-cpu/Kuro-Lyrics'
FILES = ('app.py', 'core.py', 'requirements.txt', 'LEIA-ME.txt')
API = 'https://api.github.com/repos/' + REPO

def get(path):
    req = Request(API + path, headers={'User-Agent':'Kuro-Lyrics-Updater/1.1','Accept':'application/vnd.github+json'})
    with urlopen(req, timeout=8) as response:
        return json.loads(response.read(2_000_000))

def update():
    sha = get('/commits/main')['sha']
    if not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise ValueError('Commit invalido')
    marker = ROOT / '.versao-github'
    if marker.exists() and marker.read_text().strip() == sha and all((ROOT / n).is_file() for n in FILES):
        print('Kuro Lyrics atualizado.'); return
    incoming = {}
    for name in FILES:
        obj = get('/contents/' + name + '?ref=' + sha)
        if obj['type'] != 'file' or obj['encoding'] != 'base64' or obj['size'] > 500_000:
            raise ValueError('Arquivo invalido: ' + name)
        data = base64.b64decode(obj['content'])
        digest = hashlib.sha1(b'blob ' + str(len(data)).encode() + b'\0' + data).hexdigest()
        if digest != obj['sha']:
            raise ValueError('Integridade invalida: ' + name)
        if name.endswith('.py'): compile(data, name, 'exec')
        incoming[name] = data
    originals = {n:(ROOT/n).read_bytes() if (ROOT/n).exists() else None for n in FILES}
    with tempfile.TemporaryDirectory(dir=ROOT) as folder:
        stage = Path(folder)
        for n,b in incoming.items(): (stage/n).write_bytes(b)
        changed = []
        try:
            for n in FILES:
                if originals[n] != incoming[n]:
                    os.replace(stage/n, ROOT/n); changed.append(n)
            if 'requirements.txt' in changed:
                (ROOT/'.venv'/'installed.ok').unlink(missing_ok=True)
            marker.write_text(sha)
        except Exception:
            for n in changed:
                if originals[n] is None: (ROOT/n).unlink(missing_ok=True)
                else: (ROOT/n).write_bytes(originals[n])
            raise
    print('Versao GitHub instalada: ' + sha[:8])

if __name__ == '__main__':
    try: update()
    except Exception as exc:
        print('Atualizacao indisponivel. Usando arquivos locais:', exc)
