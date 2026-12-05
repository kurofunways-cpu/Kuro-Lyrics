#!/usr/bin/env bash
set -e
cd -- "$(dirname -- "$0")"
if [ ! -x .venv/bin/python ]; then
  if command -v python3.12 >/dev/null; then python3.12 -m venv .venv
  elif command -v python3.11 >/dev/null; then python3.11 -m venv .venv
  else echo 'Instale Python 3.11 ou 3.12.'; exit 1; fi
fi
if [ ! -f .venv/installed.ok ]; then
  .venv/bin/python -m pip install --upgrade pip
  .venv/bin/python -m pip install -r requirements.txt
  touch .venv/installed.ok
fi
.venv/bin/python app.py
