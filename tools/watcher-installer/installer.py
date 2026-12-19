"""WatcherLauncher installer: a local desktop GUI for Google ADB."""
import os
from pathlib import Path
from queue import Empty, Queue
import re
import shutil
import sys
from threading import Thread
import webbrowser

try:
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk
except ImportError:
    raise SystemExit("This Python installation does not include Tk. See README.md for setup.")

from installer_core import Adb, InstallerError, Journal, OPTIONAL, WATCHER_PACKAGES

TOOLS = "https://developer.android.com/tools/releases/platform-tools"
RELEASES = "https://github.com/JPLuker/WatcherLauncher/releases"
APP_DIR = Path(os.environ.get("LOCALAPPDATA", Path.home() / ("Library/Application Support" if sys.platform == "darwin" else ".local/share"))) / "WatcherLauncherInstaller"


def discover_adb():
    name = "adb.exe" if os.name == "nt" else "adb"
    candidates = [Path(sys.argv[0]).resolve().parent / "platform-tools" / name]
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(key):
            candidates.append(Path(os.environ[key]) / "platform-tools" / name)
    if os.name == "nt" and os.environ.get("LOCALAPPDATA"):
        candidates.append(Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk" / "platform-tools" / name)
    if sys.platform == "darwin":
        candidates.append(Path.home() / "Library" / "Android" / "sdk" / "platform-tools" / name)
    found = shutil.which(name)
    if found:
        candidates.append(Path(found))
    return next((str(p) for p in candidates if p.is_file()), "")


class Installer:
    def __init__(self, root):
        self.root = root
        self.root.title("WatcherLauncher Installer")
        self.root.minsize(690, 650)
        self.root.protocol("WM_DELETE_WINDOW", self.close)
        self.events = Queue()
        self.busy = False
        self.controls = []
        self.by_label = {}
        self.journal = Journal(APP_DIR / "restore.json")
        self.adb_path, self.selected, self.apk, self.digest = [tk.StringVar() for _ in range(4)]
        self.adb_path.set(discover_adb())
        self.status = tk.StringVar(value="Start by connecting your TV.")
        body = ttk.Frame(root, padding=(24, 16))
        body.pack(fill="both", expand=True)
        ttk.Label(body, text="WatcherLauncher Installer", font=("TkDefaultFont", 19, "bold")).pack(anchor="w")
        ttk.Label(body, text="Install WatcherLauncher on an Android TV from this computer.").pack(anchor="w", pady=(3, 12))

        tv = self.section(body, "1. Connect your TV")
        ttk.Label(tv, text="ADB").grid(row=0, column=0, sticky="w")
        self.entry(tv, self.adb_path).grid(row=0, column=1, sticky="ew", padx=8)
        self.button(tv, "Browse…", self.browse_adb).grid(row=0, column=2, sticky="ew")
        self.button(tv, "Get ADB", lambda: webbrowser.open(TOOLS)).grid(row=0, column=3, sticky="ew", padx=(6, 0))
        ttk.Label(tv, text="TV").grid(row=1, column=0, sticky="w", pady=(7, 0))
        self.choice = ttk.Combobox(tv, textvariable=self.selected, state="readonly")
        self.controls.append((self.choice, "readonly"))
        self.choice.grid(row=1, column=1, sticky="ew", padx=8, pady=(7, 0))
        self.button(tv, "Refresh", self.refresh).grid(row=1, column=2, sticky="ew", pady=(7, 0))
        self.button(tv, "Connect by IP…", self.wireless).grid(row=1, column=3, sticky="ew", padx=(6, 0), pady=(7, 0))
        ttk.Label(tv, wraplength=590, text="Turn on ADB debugging on your TV, then approve the computer prompt. Use USB if your TV supports it, or connect over the same network.").grid(row=2, columnspan=4, sticky="w", pady=(6, 0))

        install = self.section(body, "2. Install WatcherLauncher")
        ttk.Label(install, text="APK").grid(row=0, column=0, sticky="w")
        self.entry(install, self.apk).grid(row=0, column=1, sticky="ew", padx=8)
        self.button(install, "Browse…", self.browse_apk).grid(row=0, column=2, sticky="ew")
        self.button(install, "Releases", lambda: webbrowser.open(RELEASES)).grid(row=0, column=3, sticky="ew", padx=(6, 0))
        ttk.Label(install, text="SHA-256 (optional)").grid(row=1, column=0, sticky="w", pady=(7, 0))
        self.entry(install, self.digest).grid(row=1, column=1, sticky="ew", padx=8, pady=(7, 0))
        self.button(install, "Install / update", self.install).grid(row=1, column=2, columnspan=2, sticky="e", pady=(7, 0))

        opts = self.section(body, "3. Make it yours (optional)")
        self.button(opts, "Set as default Home…", self.prepare_home).grid(row=0, column=0, sticky="w")
        self.button(opts, "Disable optional apps…", self.prepare_apps).grid(row=0, column=1, sticky="w", padx=8)
        self.button(opts, "Restore changes…", self.prepare_restore).grid(row=0, column=2, columnspan=2, sticky="e")
        ttk.Label(opts, wraplength=595, text="Changing Home does not disable the stock launcher. Disabling an optional app hides it without uninstalling it or clearing data.").grid(row=1, columnspan=4, sticky="w", pady=(6, 0))
        ttk.Label(body, textvariable=self.status, wraplength=610).pack(anchor="w", pady=(4, 6))
        self.details = tk.Text(body, height=4, padx=8, pady=6, wrap="word", state="disabled", takefocus=False)
        self.details.pack(fill="both", expand=True)
        root.after(60, self.poll)
        if self.adb_path.get():
            root.after(100, self.refresh)

    @staticmethod
    def section(parent, title):
        frame = ttk.LabelFrame(parent, text=title, padding=10)
        frame.columnconfigure(1, weight=1)
        frame.pack(fill="x", pady=(0, 10))
        return frame

    def button(self, parent, label, action):
        result = ttk.Button(parent, text=label, command=action)
        self.controls.append((result, "normal"))
        return result

    def entry(self, parent, variable):
        result = ttk.Entry(parent, textvariable=variable)
        self.controls.append((result, "normal"))
        return result

    def close(self):
        if self.busy:
            messagebox.showinfo("An action is running", "Wait for ADB to finish before closing the installer.", parent=self.root)
        else:
            self.root.destroy()

    def browse_adb(self):
        p = filedialog.askopenfilename(title="Find adb in the Platform-Tools folder", parent=self.root)
        if p:
            self.adb_path.set(p)
            self.refresh()

    def browse_apk(self):
        p = filedialog.askopenfilename(title="Choose a WatcherLauncher release APK",
                                       filetypes=[("Android APK", "*.apk")], parent=self.root)
        if p:
            self.apk.set(p)

    def action(self, text, work, done=None):
        if self.busy:
            return
        p = self.adb_path.get().strip()
        if not p or not Path(p).is_file() or Path(p).name.lower() not in ("adb", "adb.exe"):
            self.error("Choose adb from the official Platform-Tools folder first.")
            return
        self.busy = True
        self.status.set(text)
        self.details.configure(state="normal")
        self.details.delete("1.0", "end")
        self.details.configure(state="disabled")
        for widget, _ in self.controls:
            widget.configure(state="disabled")
        adb = Adb(p, lambda line: self.events.put(("log", line)))
        def run():
            try:
                self.events.put(("done", (done, work(adb))))
            except (InstallerError, OSError) as e:
                self.events.put(("error", str(e)))
            except Exception:
                self.events.put(("error", "The operation could not be completed. Refresh to check the TV's current state."))
        Thread(target=run, daemon=True).start()

    def log(self, line):
        self.details.configure(state="normal")
        self.details.insert("end", line + "\n")
        self.details.see("end")
        self.details.configure(state="disabled")

    def poll(self):
        while True:
            try:
                mode, value = self.events.get_nowait()
            except Empty:
                break
            if mode == "log":
                self.log(value)
                continue
            self.busy = False
            for widget, state in self.controls:
                widget.configure(state=state)
            if mode == "error":
                self.error(value)
            elif value[0]:
                value[0](value[1])
        self.root.after(60, self.poll)

    def error(self, message):
        self.status.set("No success was confirmed. See details.")
        messagebox.showerror("WatcherLauncher Installer", message, parent=self.root)

    def device(self):
        d = self.by_label.get(self.selected.get())
        if not d:
            self.error("Select a connected and authorized TV first.")
        return d

    def list_ready(self, devices):
        old = self.selected.get()
        self.by_label = {d.label: d for d in devices if d.state == "device" and d.transport}
        self.choice.configure(values=list(self.by_label))
        self.selected.set(old if old in self.by_label else
                          next(iter(self.by_label)) if len(self.by_label) == 1 else "")
        pending = [d for d in devices if d.state == "unauthorized"]
        if self.by_label:
            self.status.set("TV found. Select it above if more than one is connected.")
        elif pending:
            self.status.set("Approve the debugging prompt on the TV, then select Refresh.")
        else:
            self.status.set("No authorized TVs found. Check the cable or network settings, then refresh.")

    def refresh(self):
        self.action("Looking for TVs…", lambda adb: adb.devices(), self.list_ready)

    def window(self, title):
        top = tk.Toplevel(self.root)
        top.title(title)
        top.transient(self.root)
        top.resizable(False, False)
        top.bind("<Escape>", lambda _event: top.destroy())
        box = ttk.Frame(top, padding=16)
        box.pack(fill="both", expand=True)
        top.grab_set()
        return top, box

    def wireless(self):
        top, box = self.window("Connect over Wi-Fi")
        pair, pin, conn = [tk.StringVar(top) for _ in range(3)]
        ttk.Label(box, text="Use the IP and port shown in your TV’s debugging settings.\nThe pairing port and connection port are usually different.").grid(row=0, columnspan=2, sticky="w", pady=(0, 12))
        for i, (label, value) in enumerate((("Connection IP and port", conn), ("Pairing IP and port (optional)", pair), ("Six-digit pairing code", pin)), 1):
            ttk.Label(box, text=label).grid(row=i, column=0, sticky="w", pady=3, padx=(0, 8))
            ttk.Entry(box, textvariable=value, show="•" if value == pin else "").grid(row=i, column=1, sticky="ew")
        def submit(pair_first):
            a, code, c = pair.get().strip(), pin.get().strip(), conn.get().strip()
            top.destroy()
            def work(adb):
                if pair_first:
                    adb.pair(a, code)
                adb.connect(c)
                return adb.devices()
            self.action("Connecting…", work, self.list_ready)
        row = ttk.Frame(box)
        row.grid(row=4, columnspan=2, sticky="e", pady=(12, 0))
        ttk.Button(row, text="Cancel", command=top.destroy).pack(side="left", padx=4)
        ttk.Button(row, text="Connect", command=lambda: submit(False)).pack(side="left", padx=4)
        ttk.Button(row, text="Pair and connect", command=lambda: submit(True)).pack(side="left", padx=4)

    def install(self):
        d = self.device()
        if not d:
            return
        name = self.apk.get().strip()
        digest = self.digest.get().strip()
        if not name or not Path(name).is_file():
            self.error("Choose a WatcherLauncher release APK first.")
            return
        if digest and not re.fullmatch(r"[a-fA-F0-9]{64}", digest):
            self.error("Paste the 64-character SHA-256 published with the release or leave the field blank.")
            return
        path = Path(name).resolve()
        if not messagebox.askokcancel("Confirm installation", f"Install {path.name} on {d.label}?\n\nExisting Watcher data will be kept. Only proceed if you trust the APK source.", parent=self.root):
            return
        self.action("Installing WatcherLauncher…", lambda adb: adb.install(d, path, digest),
                    lambda _: self.status.set("Installed. Try WatcherLauncher on the TV before changing Home."))

    def prepare_home(self):
        d = self.device()
        if not d:
            return
        def preview(adb):
            key = adb.identity(d)
            return key, adb.home_options(d)
        def confirm(result):
            key, (old, new) = result
            if old == new:
                self.status.set("WatcherLauncher is already the default Home app.")
                return
            if not messagebox.askokcancel("Change the default Home app?",
                    f"Device: {d.label}\n\nThe Home button will open WatcherLauncher.\nPrevious Home: {old.split('/')[0]}\n\nThe existing launcher is left enabled.", parent=self.root):
                return
            def change(adb):
                if adb.identity(d) != key or adb.home_options(d) != (old, new):
                    raise InstallerError("The TV or its Home apps changed. Nothing was changed.")
                record = self.journal.read(key)
                record["home"] = {"before": old, "watcher": new}
                self.journal.save(key, record)
                adb.set_home(d, old, new)
            self.action("Setting the default Home…", change,
                        lambda _: self.status.set("WatcherLauncher is the default Home app. Use Restore changes to undo."))
        self.action("Checking which launchers are available…", preview, confirm)

    def prepare_apps(self):
        d = self.device()
        if not d:
            return
        def preview(adb):
            return adb.identity(d), adb.optional_packages(d)
        def choose(pair):
            key, packages = pair
            if not packages:
                self.status.set("No apps on the optional list are installed and enabled.")
                return
            top, box = self.window("Disable optional apps")
            ttk.Label(box, text=f"Device: {d.label}\n\nSelected apps will disappear from Home.\nTheir data stays on the TV; this does not free storage.").pack(anchor="w", pady=(0, 10))
            checks = {}
            for package, name in packages.items():
                checks[package] = tk.BooleanVar(top, False)
                ttk.Checkbutton(box, text=name, variable=checks[package]).pack(anchor="w")
            def submit():
                chosen = [p for p, v in checks.items() if v.get()]
                if not chosen:
                    return
                if not messagebox.askokcancel("Confirm app changes",
                        "Disable these apps?\n" + "\n".join(OPTIONAL[p] for p in chosen), parent=top):
                    return
                top.destroy()
                def change(adb):
                    if adb.identity(d) != key:
                        raise InstallerError("The TV changed. Nothing was changed.")
                    record = self.journal.read(key)
                    for package in chosen:
                        state = adb.optional_state(d, package)
                        if package not in adb.optional_packages(d) or state not in (0, 1):
                            raise InstallerError("An app’s state changed. Use Restore changes to undo any completed changes.")
                        record["apps"][package] = state
                        self.journal.save(key, record)
                        adb.disable(d, package, state)
                self.action("Disabling the selected apps…", change,
                            lambda _: self.status.set("Selected apps disabled. Use Restore changes to undo."))
            row = ttk.Frame(box)
            row.pack(anchor="e", pady=(12, 0))
            ttk.Button(row, text="Cancel", command=top.destroy).pack(side="left", padx=4)
            ttk.Button(row, text="Disable selected…", command=submit).pack(side="left")
        self.action("Checking for optional apps…", preview, choose)

    def prepare_restore(self):
        d = self.device()
        if not d:
            return
        def preview(adb):
            key = adb.identity(d)
            return key, self.journal.read(key)
        def choose(pair):
            key, record = pair
            parts = ["Previous Home app"] if record["home"] else []
            parts += [OPTIONAL[x] for x in record["apps"] if x in OPTIONAL]
            if not parts:
                self.status.set("There are no saved changes to restore for this TV.")
                return
            if not messagebox.askokcancel("Restore changes?", f"Device: {d.label}\n\nRestore:\n" +
                    "\n".join(parts) + "\n\nWatcherLauncher will remain installed.", parent=self.root):
                return
            def restore(adb):
                if adb.identity(d) != key or self.journal.read(key) != record:
                    raise InstallerError("The TV or saved state changed. Nothing was restored.")
                failures = []
                if record["home"]:
                    prior = record["home"]
                    try:
                        current = adb.current_home(d)
                        if current == prior["watcher"] and current.split("/")[0] in WATCHER_PACKAGES:
                            adb.set_home(d, current, prior["before"])
                        elif current != prior["before"]:
                            raise InstallerError("Home was changed elsewhere. It was left alone.")
                        record["home"] = None
                        self.journal.save(key, record)
                    except InstallerError as e:
                        failures.append(str(e))
                for package, state in list(record["apps"].items()):
                    try:
                        adb.restore_app(d, package, state)
                        del record["apps"][package]
                        self.journal.save(key, record)
                    except InstallerError as e:
                        failures.append(f"{OPTIONAL.get(package, 'App')}: {e}")
                if failures:
                    raise InstallerError("\n".join(failures))
            self.action("Restoring changes…", restore,
                        lambda _: self.status.set("Restored the previous settings. WatcherLauncher is still installed."))
        self.action("Looking up changes made by this installer…", preview, choose)


if __name__ == "__main__":
    root = tk.Tk()
    Installer(root)
    root.mainloop()
