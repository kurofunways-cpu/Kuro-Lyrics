"""Kuro Lyrics — etapa 1: biblioteca de animações."""
import os
import queue
import threading
from pathlib import Path
import tkinter as tk
from tkinter import ttk, filedialog


def find_zips(folder):
    root = Path(folder)
    if not root.is_dir():
        raise ValueError('A pasta não está disponível.')
    archives, errors = [], []
    def on_error(exc):
        errors.append(str(exc))
    for directory, dirs, files in os.walk(root, followlinks=False, onerror=on_error):
        dirs[:] = [name for name in dirs if not Path(directory, name).is_symlink()]
        for name in files:
            path = Path(directory, name)
            if path.suffix.lower() == '.zip' and not path.is_symlink():
                archives.append(path.relative_to(root).as_posix())
    return sorted(archives, key=str.casefold), errors


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title('Kuro Lyrics — Recomeço 0.1')
        self.geometry('760x500')
        self.minsize(480, 340)
        self.folder = None
        self.results = queue.Queue()
        self.status = tk.StringVar(value='Escolha a pasta que contém os ZIPs de animações.')
        self.location = tk.StringVar(value='Nenhuma pasta selecionada')
        frame = ttk.Frame(self, padding=20)
        frame.pack(fill='both', expand=True)
        ttk.Label(frame, text='Biblioteca de animações', font=('Arial', 19, 'bold')).pack(anchor='w')
        ttk.Label(frame, text='Os ZIPs são localizados também nas subpastas.').pack(anchor='w', pady=(4, 14))
        row = ttk.Frame(frame)
        row.pack(fill='x')
        self.choose = ttk.Button(row, text='Escolher pasta', command=self.pick_folder)
        self.choose.pack(side='left')
        self.refresh = ttk.Button(row, text='Atualizar lista', command=self.scan, state='disabled')
        self.refresh.pack(side='left', padx=8)
        ttk.Label(frame, textvariable=self.location, wraplength=420).pack(anchor='w', pady=10)
        area = ttk.Frame(frame)
        area.pack(fill='both', expand=True)
        self.listbox = tk.Listbox(area, font=('Arial', 11))
        scroll = ttk.Scrollbar(area, orient='vertical', command=self.listbox.yview)
        self.listbox.configure(yscrollcommand=scroll.set)
        scroll.pack(side='right', fill='y')
        self.listbox.pack(side='left', fill='both', expand=True)
        ttk.Label(frame, textvariable=self.status, wraplength=420).pack(anchor='w', pady=(12, 0))
        self.after(100, self.poll)

    def pick_folder(self):
        path = filedialog.askdirectory(parent=self, initialdir=str(self.folder or Path.home()), mustexist=True)
        if path:
            self.folder = Path(path)
            self.location.set(str(self.folder))
            self.scan()

    def scan(self):
        if self.folder is None or self.choose.instate(['disabled']):
            return
        self.choose.state(['disabled'])
        self.refresh.state(['disabled'])
        self.listbox.delete(0, 'end')
        self.status.set('Localizando ZIPs...')
        folder = self.folder
        def worker():
            try:
                archives, errors = find_zips(folder)
                self.results.put((archives, errors, None))
            except Exception as exc:
                self.results.put(([], [], str(exc)))
        threading.Thread(target=worker, daemon=True).start()

    def poll(self):
        try:
            archives, errors, failure = self.results.get_nowait()
        except queue.Empty:
            pass
        else:
            if archives:
                self.listbox.insert('end', *archives)
            message = 'Erro: ' + failure if failure else f'{len(archives)} ZIP(s) encontrado(s).'
            if errors:
                message += f' {len(errors)} pasta(s) inacessível(is).'
            self.status.set(message)
            self.choose.state(['!disabled'])
            self.refresh.state(['!disabled'])
        self.after(100, self.poll)


if __name__ == '__main__':
    App().mainloop()
