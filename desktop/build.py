"""Build the portable Windows x64 app. Invoke from repository root after model preparation."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess as sp
import sys
import time
import urllib.request
import zipfile

PKG = "io.github.kurofunways.lyrics"
SHARED = Path("app/src/main/java/io/github/kurofunways/lyrics")
CODE = """ActionEvidence AnimeTags ArchiveRewrite AutoTiming BackgroundClips ClipCopy ClipSequence
FrameQuality LyricChoice LyricTiming MediaEntry MusicImport MusicLink OpenAudioMatch RenderTimeline
YouTubeLink ZipScanner""".split()
GRADLE = Path("app/build.gradle").read_text(encoding="utf-8")
VERSION = int(re.search(r"versionCode\s+(\d+)", GRADLE)[1])
OUT = Path("desktop/build").resolve()
INPUT = OUT / "input"
DIST = Path("dist")
MAIN = "Kuro Lyrics"
DEPS = {
    "org/json/json/20250517/json-20250517.jar": "3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796",
    "com/formdev/flatlaf/3.6.1/flatlaf-3.6.1.jar": "687be33e1e3eface1681fd194732d16e008126a47b6116b4301e7070c918c4c9",
    "com/microsoft/onnxruntime/onnxruntime/1.22.0/onnxruntime-1.22.0.jar": "41bb3b51b6a2e489cd39f538d5a1c74e4333845ab1ccad63e752b6f19ebeee45",
}

def run(*args, **kw):
    sp.run([str(x) for x in args], check=True, **kw)

def digest(file):
    with open(file, "rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()

def java():
    classes = OUT / "classes"
    tests = OUT / "tests"
    classes.mkdir()
    tests.mkdir()
    for path, sha in DEPS.items():
        dest = INPUT / Path(path).name
        for attempt in range(3):
            try:
                urllib.request.urlretrieve("https://repo.maven.apache.org/maven2/"+path, dest)
                if digest(dest) != sha:
                    raise RuntimeError(f"Hash inválido em {dest}")
                break
            except OSError:
                if attempt==2:
                    raise
                time.sleep(3)
    (INPUT / "version.txt").write_text(str(VERSION),encoding="utf-8")
    for name in ("action_model.json", "scene_labels.json"):
        shutil.copy2(Path("app/src/main/assets") / name, INPUT)
    cp = os.pathsep.join(map(str,INPUT.glob("*.jar")))
    run("javac","-encoding","UTF-8","-cp",cp,"-d",classes,
        *(SHARED / f"{c}.java" for c in CODE), *Path("desktop/src").glob("*.java"))
    run("jar","--create","--file",INPUT/"kuro.jar","--main-class",PKG+".Studio","-C",classes,".")
    cp += os.pathsep+str(INPUT/"kuro.jar")
    sources = [*Path("tests").glob("*.java"), *Path("desktop/tests").glob("*.java")]
    run("javac","-encoding","UTF-8","-cp",cp,"-d",tests,*sources)
    for src in sources:
        print("Testing",src.stem,flush=True)
        run("java","-Djava.awt.headless=true",f"-Dkuro.home={OUT / 'temp'}","-cp",cp+os.pathsep+str(tests),PKG+"."+src.stem,timeout=240)

def audio():
    py = INPUT / "python"
    py.mkdir()
    base = Path(sys.base_prefix)
    assert sys.version_info[:2] == (3,11)
    for name in ("python.exe", "python3.dll","python311.dll", "LICENSE.txt"):
        shutil.copy2(base/name,py)
    for dll in base.glob("vcruntime*.dll"):
        shutil.copy2(dll,py)
    ignore=shutil.ignore_patterns("site-packages","__pycache__","tkinter","idlelib","test","tests","ensurepip","tcl*","tk8*","*.pdb")
    for sub in ("DLLs","Lib"):
        shutil.copytree(base/sub,py/sub,ignore=ignore)
    (py/"python311._pth").write_text(".\nLib\nDLLs\npackages\n",encoding="ascii")
    deps = re.findall(r"install '([^']+)'",GRADLE)
    assert len(deps)==3
    run(sys.executable,"-m","pip","install","--only-binary=:all:","--no-compile","--target",py/"packages",*deps)
    shutil.copy2("app/src/main/python/audio_import.py",py)
    shutil.copy2("desktop/import_music.py",py)
    quick = OUT / "quickjs"
    run("git","clone","--quiet","--depth","1","--branch","v0.16.2","https://github.com/quickjs-ng/quickjs.git",quick)
    assert sp.check_output(["git","-C",quick,"rev-parse","HEAD"],text=True).strip()=="1ab8676f4b6d6d669baeb5f21790fb9734636a20"
    build=OUT/"qjs-build"
    run("cmake","-S",quick,"-B",build,"-A","x64","-DBUILD_SHARED_LIBS=OFF","-DQJS_ENABLE_INSTALL=OFF")
    run("cmake","--build",build,"--config","Release","--target","qjs_exe","--parallel","2")
    shutil.copy2(next(build.rglob("qjs.exe")),py)
    shutil.copy2(quick/"LICENSE",py/"QuickJS-NG.txt")
    run(py/"qjs.exe","--version")
    run(py/"python.exe","-I","-X","utf8","-c","import audio_import,yt_dlp,yt_dlp_ejs,ssl,certifi;print(ssl.OPENSSL_VERSION)")
    run(py/"python.exe","-I","-X","utf8",Path("tests/test_audio_import.py").resolve(),cwd=OUT)

def package():
    shutil.copy2("desktop/NOTICE.txt",INPUT)
    run("jpackage","--type","app-image","--name",MAIN,"--input",INPUT,
        "--main-jar","kuro.jar","--main-class",PKG+".Studio","--dest",OUT/"image",
        "--app-version",f"0.{VERSION}","--vendor","Kuro Lyrics",
        "--add-modules","java.se,jdk.unsupported,jdk.crypto.ec,jdk.httpserver,jdk.charsets,jdk.localedata,jdk.accessibility",
        "--java-options","-Dfile.encoding=UTF-8","--java-options","-Xmx1500m")
    app=OUT/"image"/MAIN
    shutil.copy2("desktop/LEIA-ME.txt",app)
    # Exercise the actual launcher/runtime and class path before publishing.
    run(app/(MAIN+".exe"),"--smoke-test",cwd=OUT,timeout=90)
    marker=app/"app"/"smoke-ok.txt"
    assert marker.read_text().strip()==str(VERSION)
    marker.unlink()
    DIST.mkdir(exist_ok=True)
    package=DIST/"Kuro-Lyrics-Windows.zip"
    with zipfile.ZipFile(package,"w",compression=zipfile.ZIP_DEFLATED,compresslevel=5) as z:
        for f in app.rglob("*"):
            if f.is_file():
                z.write(f,f.relative_to(app.parent))
    with zipfile.ZipFile(package) as z:
        assert not z.testzip()
        assert z.read(MAIN+"/app/version.txt").decode()==str(VERSION)
    assert package.stat().st_size<350_000_000
    metadata={"versionCode":VERSION,"sha256":digest(package),"size":package.stat().st_size}
    (DIST/"windows.json").write_text(json.dumps(metadata),encoding="utf-8")
    print("Portable package verified:",metadata)

if __name__=="__main__":
    if OUT.exists():
        shutil.rmtree(OUT)
    INPUT.mkdir(parents=True)
    java()
    audio()
    package()
