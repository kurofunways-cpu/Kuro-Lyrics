"""Exercise the distributed APK and a disposable target inside CI's empty AVD."""
import os
from pathlib import Path
import re
import subprocess as sp
import tempfile
import time
import zipfile
import xml.etree.ElementTree as ET

BASE = Path(__file__).resolve().parents[1]
PACKAGE = "io.github.kurofunways.orbit"
MANAGER = "moe.shizuku.privileged.api"
DEMO = "dev.test.orbitfixture"
SDK = Path(os.environ["ANDROID_HOME"])
TOOLS = SDK / "build-tools/35.0.0"


def shell(*args):
    return sp.check_output(["adb", "shell", *args], text=True, timeout=30).strip()


def tap(x, y):
    shell("input", "tap", str(x), str(y))


def view(label, click=False, timeout=25):
    deadline = time.monotonic() + timeout
    seen = []
    while time.monotonic() < deadline:
        time.sleep(0.6)
        dump = shell("uiautomator", "dump", "/sdcard/orbit-ui.xml")
        if "dumped" not in dump:
            continue
        tree = ET.fromstring(shell("cat", "/sdcard/orbit-ui.xml"))
        seen = []
        for element in tree.iter("node"):
            for field in ("text", "content-desc"):
                value = element.get(field, "")
                if value:
                    seen.append(value)
                if value.casefold().startswith(label.casefold()):
                    x, y, x2, y2 = map(int, re.findall(r"\d+", element.get("bounds")))
                    print("Encontrado", label, x, y, x2, y2, flush=True)
                    if click:
                        tap((x+x2)//2, (y+y2)//2)
                    return value
    raise AssertionError((label, seen))


def open_panel():
    windows = shell("dumpsys", "window", "windows")
    section = re.search(r"Window #\d+ Window\{[^}]* Kuro Orbit\}:(.*?)(?:Window #|$)", windows, re.S)
    frame = re.search(r"mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", section[1]) if section else None
    if frame:
        x, y, x2, y2 = map(int, frame.groups())
        tap((x+x2)//2, (y+y2)//2)
    else:
        tap(656, 590)


def build_fixture(path):
    apk = path / "test.apk"
    key = path / "temporary.p12"
    sp.run([TOOLS / "aapt2", "link", "-I", SDK / "platforms/android-35/android.jar",
            "--manifest", BASE / "tests/AndroidManifest.xml", "-o", apk], check=True)
    platform = SDK / "platforms/android-35/android.jar"
    sp.run(["javac", "-source", "8", "-target", "8", "-classpath", platform, "-d", path,
            BASE / "tests/ReturnService.java"], check=True)
    sp.run([TOOLS / "d8", "--min-api", "26", "--lib", platform, "--output", path,
            path / "dev/test/orbitfixture/ReturnService.class"], check=True)
    with zipfile.ZipFile(apk, "a") as out:
        out.write(path / "classes.dex", "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
    sp.run(["keytool", "-genkeypair", "-keystore", key, "-storepass", "android",
            "-alias", "fixture", "-dname", "CN=Disposable", "-keyalg", "RSA"], check=True)
    sp.run([TOOLS / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android",
            "--v4-signing-enabled", "false", apk], check=True)
    sp.run(["adb", "install", str(apk)], check=True)


def test():
    assert os.environ.get("GITHUB_ACTIONS") == "true" and shell("getprop", "ro.kernel.qemu") == "1"
    shell("wm", "size", "720x1440")
    shell("wm", "density", "320")
    shell("wm", "dismiss-keyguard")
    with tempfile.TemporaryDirectory() as work:
        build_fixture(Path(work))
    sp.run(["adb", "install", os.environ.get("ORBIT_TEST_APK") or BASE / "Kuro-Orbit.apk"], check=True)
    # Skips the battery question, which stay.py covers.
    shell("dumpsys", "deviceidle", "whitelist", "+" + PACKAGE)
    for op in ["SYSTEM_ALERT_WINDOW", "GET_USAGE_STATS"]:
        shell("appops", "set", PACKAGE, op, "allow")
    shell("am", "start", "-W", "-n", DEMO + "/android.app.Activity")
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    view("Ativar bolha", click=True)
    view("Desativar bolha")
    shell("am", "start", "-W", "-n", DEMO + "/android.app.Activity")
    open_panel()
    view("Recentes")
    before = view("Em uso · ")
    time.sleep(2)
    after = view("Em uso · ")
    assert before != after, (before, after)
    print("Contador no HUD", before, after, flush=True)
    view("Abrir ajustes de Teste Orbit")
    view("Fechar painel", click=True)
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    open_panel()
    view("Última sessão · ")
    view("Fechar painel", click=True)
    print("Bolha, recentes e sessão encerrada OK", flush=True)

    sp.run(["adb", "install", os.environ["RUNNER_TEMP"] + "/shizuku.apk"], check=True)
    shell("monkey", "-p", MANAGER, "1")
    time.sleep(2)
    base = shell("pm", "path", MANAGER).splitlines()[0].removeprefix("package:")
    starter = str(Path(base).parent / "lib/x86_64/libshizuku.so")
    print(shell(starter), flush=True)
    time.sleep(3)
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    view("Autorizar", click=True)
    view("Allow all the time", click=True)
    view("Autorizada")

    # A service is running, but the activity is still in the past.
    shell("am", "start-foreground-service", "-n", DEMO + "/.ReturnService")
    time.sleep(2)
    open_panel()
    view("Na memória")
    view("Abrir Teste Orbit, Serviço ativo, Última sessão · ")
    view("Fechar painel", click=True)
    print("O painel distingue serviço ativo de sessão anterior.", flush=True)

    shell("am", "start", "-W", "-n", DEMO + "/android.app.Activity")
    assert shell("pidof", DEMO)
    open_panel()
    view("Na memória")
    view("Forçar parada de Teste Orbit", click=True)
    time.sleep(2)
    assert not shell("pidof " + DEMO + " || true")
    assert "stopped=true" in shell("dumpsys", "package", DEMO)
    assert shell("pidof", PACKAGE)
    print("Parada confirmada pelo Android. Orbit continua em execução.", flush=True)
    view("Fechar painel", click=True)

    # Boot the fixture's service without starting its activity, with the HUD closed.
    for delay in (0, 15):
        time.sleep(delay)
        shell("am", "start-foreground-service", "--include-stopped-packages", "-n", DEMO + "/.ReturnService")
        time.sleep(1)
        assert shell("pidof", DEMO)
        uid = shell("pm", "list", "packages", "-U", DEMO).split("uid:")[-1].strip()
        print("Retorno em segundo plano", shell("cmd", "activity", "get-uid-state", uid), flush=True)
        deadline = time.monotonic() + 24
        while time.monotonic() < deadline and shell("pidof " + DEMO + " || true"):
            time.sleep(1)
        assert not shell("pidof " + DEMO + " || true")
        assert "stopped=true" in shell("dumpsys", "package", DEMO)
        print("Retorno encerrado automaticamente com painel fechado.", flush=True)

    # A deliberate launch cancels monitoring, including after the user switches away.
    shell("am", "start", "-W", "-n", DEMO + "/android.app.Activity")
    pid = shell("pidof", DEMO)
    assert pid
    time.sleep(12)
    assert shell("pidof", DEMO) == pid
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    time.sleep(12)
    assert "stopped=false" in shell("dumpsys", "package", DEMO)
    print("Reabertura manual preservada.", flush=True)

    # AOSP ships the clock as a launcher app in the system image.
    clock = "com.android.deskclock"
    assert "package:" + clock in shell("pm", "list", "packages", "-s", clock)
    shell("monkey", "-p", clock, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(3)
    assert shell("pidof", clock)
    open_panel()
    view("Na memória")
    view("Forçar parada de Clock", click=True)
    time.sleep(2)
    assert not shell("pidof " + clock + " || true")
    assert "stopped=true" in shell("dumpsys", "package", clock)
    assert shell("pidof", PACKAGE)
    print("Parada do app pré-instalado confirmada.", flush=True)
    view("1 app monitorado", click=True)
    view("Fechar painel", click=True)
    print("Monitoramento cancelado pelo painel.", flush=True)


if __name__ == "__main__":
    try:
        test()
    except Exception:
        sp.run(["adb", "logcat", "-d", "-t", "1500", "AndroidRuntime:E", "Shizuku:D", "ActivityTaskManager:I", "*:S"])
        sp.run(["adb", "shell", "dumpsys", "window", "windows"], stdout=open(os.environ["RUNNER_TEMP"] + "/windows.txt", "w"))
        raise
