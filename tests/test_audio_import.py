import http.server
import pathlib
import tempfile
import threading
import wave
import sys
import os

sys.path.insert(0, "app/src/main/python")
import audio_import as module

assert module._filter({"has_drm": True}, None)
assert module._filter({"availability": "private"}, None)
assert module._filter({"id": "wrong"}, "HbIC6c3p3Qo")
assert module._filter({"id": "HbIC6c3p3Qo"}, "HbIC6c3p3Qo") is None
with tempfile.TemporaryDirectory() as work:
    root = pathlib.Path(work)
    source = root / "tone.wav"
    with wave.open(str(source), "wb") as w:
        w.setparams((1, 2, 8000, 0, "NONE", "not compressed"))
        w.writeframes(b"\0\0" * 8000)
    class Handler(http.server.SimpleHTTPRequestHandler):
        def __init__(self, *a, **k):
            super().__init__(*a, directory=work, **k)
        def log_message(self, *a): pass
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        out = pathlib.Path(module._download("http://127.0.0.1:%d/tone.wav" % server.server_port, root / "import", None, None))
        assert source.read_bytes() == out.read_bytes()
        assert len(list((root / "import").iterdir())) == 1
        print("Authorized fixture download: byte-for-byte PASS")
    finally:
        server.shutdown()
        server.server_close()
        thread.join()
print("4 download guard checks passed")
