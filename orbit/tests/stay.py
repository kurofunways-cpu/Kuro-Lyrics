"""Check that the bubble survives what long use brings: killed processes, a permission
that comes and goes, sleep and many panel openings. Runs in CI's disposable emulator.

usage: stay.py APK [report]   With "report", failures are printed but do not stop the run.
"""
import re
import subprocess as sp
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "io.github.kurofunways.orbit"
REPORT = sys.argv[2:] == ["report"]
failed = []


def shell(command, timeout=60):
    out = sp.run(["adb", "shell", command], text=True, timeout=timeout, stdout=sp.PIPE, stderr=sp.STDOUT)
    return out.stdout.strip()


def tap(label, timeout=20):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        time.sleep(0.6)
        if "dumped" not in shell("uiautomator dump /sdcard/stay.xml"):
            continue
        try:
            nodes = ET.fromstring(shell("cat /sdcard/stay.xml")).iter("node")
        except ET.ParseError:
            continue
        for node in nodes:
            if any(node.get(f, "").casefold().startswith(label.casefold()) for f in ("text", "content-desc")):
                x, y, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                shell(f"input tap {(x + x2) // 2} {(y + y2) // 2}")
                return True
    return False


def bubble():
    return re.search(r"Window\{\S+ \S+ Kuro Orbit\}", shell("dumpsys window windows")) is not None


def foreground():
    return "isForeground=true" in shell(f"dumpsys activity services {PACKAGE}/.OrbitService")


def wait(condition, timeout):
    start = time.monotonic()
    while time.monotonic() - start < timeout:
        if condition():
            return round(time.monotonic() - start)
        time.sleep(1)
    return None


def result(name, ok, detail=""):
    print(("PASSOU " if ok else "FALHOU ") + name + (" · " + detail if detail else ""), flush=True)
    if not ok:
        failed.append(name)


def back(name, timeout=100):
    seconds = wait(lambda: bubble() and foreground(), timeout)
    result(name, seconds is not None, f"voltou em {seconds} s" if seconds is not None else f"não voltou em {timeout} s")
    return seconds is not None


def activate():
    shell(f"am start -W -n {PACKAGE}/.MainActivity")
    assert tap("Ativar bolha"), "Botão de ativar não encontrado"
    # The battery question is optional. Refuse it: the harder case is without the exemption.
    def opened():
        if "RequestIgnoreBattery" in shell("dumpsys activity activities | grep -i ResumedActivity"):
            assert tap("Deny") or tap("Don"), "Pergunta de bateria sem botão"
            print("Pergunta de bateria recusada", flush=True)
        return bubble() and foreground()
    assert wait(opened, 40) is not None, "A bolha não abriu"
    shell("input keyevent KEYCODE_HOME")


def memory():
    text = shell(f"dumpsys meminfo {PACKAGE}")
    return int(re.search(r"TOTAL(?: PSS)?:?\s+(\d+)", text)[1])


def main(apk):
    sp.run(["adb", "root"], check=True)
    time.sleep(3)
    sp.run(["adb", "wait-for-device"], check=True)
    sdk = shell("getprop ro.build.version.sdk")
    shell(f"pm uninstall {PACKAGE}")
    sp.run(["adb", "install", apk], check=True)
    version = re.search(r"versionName=(\S+)", shell(f"dumpsys package {PACKAGE}"))[1]
    print(f"== Kuro Orbit {version} no Android API {sdk}", flush=True)
    for op in ("SYSTEM_ALERT_WINDOW", "GET_USAGE_STATS"):
        shell(f"appops set {PACKAGE} {op} allow")
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    shell("wm dismiss-keyguard; input keyevent KEYCODE_WAKEUP")
    activate()

    # Same signal the system uses to take memory back. Enough time passes for the
    # app to lose the permissions Android gives to something the user just opened.
    for n in range(1, 4):
        time.sleep(35)
        pid = shell(f"pidof {PACKAGE}")
        if not pid:
            result(f"processo encerrado {n}", False, "o Orbit já não estava rodando")
            break
        shell("kill -9 " + pid)
        time.sleep(2)
        if not back(f"processo encerrado {n}"):
            print(shell("logcat -d -t 400 | grep -iE 'orbit|ForegroundService' | tail -8"), flush=True)
            break

    # Task managers stop the app without letting Android restart the service. The periodic
    # check is forced here instead of waiting 15 minutes, with and without the exemption.
    for exempt in (False, True):
        if not (bubble() and foreground()):
            activate()
        time.sleep(35)
        if exempt:
            shell(f"dumpsys deviceidle whitelist +{PACKAGE}")
        shell(f"am stop-app {PACKAGE}")
        time.sleep(3)
        print("Parado pelo gerenciador, processo:", shell(f"pidof {PACKAGE}") or "nenhum", flush=True)
        print(shell(f"cmd jobscheduler run -f {PACKAGE} 41"), flush=True)
        back("parado sem reinício, bateria " + ("liberada" if exempt else "limitada"), 60)
    shell(f"dumpsys deviceidle whitelist -{PACKAGE}")

    if not (bubble() and foreground()):
        activate()
    shell(f"appops set {PACKAGE} SYSTEM_ALERT_WINDOW ignore")
    gone = wait(lambda: not bubble(), 15)
    time.sleep(5)
    shell(f"appops set {PACKAGE} SYSTEM_ALERT_WINDOW allow")
    result("sem permissão, a bolha some", gone is not None)
    back("permissão devolvida", 75)

    if not (bubble() and foreground()):
        activate()
    shell("dumpsys battery unplug; input keyevent KEYCODE_SLEEP")
    time.sleep(3)
    shell("dumpsys deviceidle force-idle")
    time.sleep(45)
    shell("dumpsys deviceidle unforce; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; dumpsys battery reset")
    back("sono profundo", 40)

    # A growing process is the first one Android closes.
    readings, opened = [], 0
    for n in range(121):
        frame = re.search(r"Window #\d+ Window\{\S+ \S+ Kuro Orbit\}:.*?frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]",
                          shell("dumpsys window windows"), re.S)
        if frame:
            x, y, x2, y2 = map(int, frame.groups())
            shell(f"input tap {(x + x2) // 2} {(y + y2) // 2}; sleep 0.5")
            opened += "Painel Kuro Orbit" in shell("dumpsys window windows")
            shell("input tap 4 300; sleep 0.2")  # Outside the card, which always leaves a margin.
        if n in (20, 70, 120):
            shell("am send-trim-memory " + PACKAGE + " RUNNING_LOW")
            time.sleep(4)
            readings.append(memory())
    print("Memória após 20, 70 e 120 ciclos (KB):", readings, "painel aberto", opened, "vezes", flush=True)
    result("memória estável", readings[2] - readings[1] < 6000, f"{readings[2] - readings[1]:+} KB")
    result("painel abriu e fechou", opened > 100, f"{opened} vezes")
    back("depois do painel", 10)

    # Turning it off is the user's choice and must be respected.
    shell(f"am start -W -n {PACKAGE}/.MainActivity")
    assert tap("Desativar bolha"), "Botão de desativar não encontrado"
    gone = wait(lambda: not bubble(), 15) is not None
    shell("input keyevent KEYCODE_HOME")
    time.sleep(20)
    shell("cmd jobscheduler run -f " + PACKAGE + " 41")
    time.sleep(8)
    result("desligada pelo usuário continua desligada", gone and not bubble())
    fatal = shell("logcat -d | grep -A6 'FATAL EXCEPTION' | grep -A6 -B2 " + PACKAGE)
    result("nenhum erro fatal", not fatal, fatal[-600:])
    print("Resumo:", "tudo passou" if not failed else "falhou em " + ", ".join(failed), flush=True)


if __name__ == "__main__":
    try:
        main(sys.argv[1])
    except Exception as error:
        if not REPORT:
            print(shell("logcat -d -t 600 | grep -E 'FATAL|ForegroundService|rofunways.orbit: |Exception' | tail -30"), flush=True)
            raise
        print("Interrompido:", repr(error), flush=True)
    if failed and not REPORT:
        sys.exit(1)
