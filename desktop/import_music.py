"""Windows entry point for the Android audio importer."""
from pathlib import Path
import sys
import audio_import

if __name__ == "__main__":
    try:
        path = audio_import.download_youtube(sys.argv[1], sys.argv[2], str(Path(__file__).with_name("qjs.exe")))
        print(Path(path).name)
    except Exception as error:
        sys.exit(str(error))
