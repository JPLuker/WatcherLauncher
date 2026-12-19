"""Headless QA: exercise the actual GUI without accessing Android or the network."""
from pathlib import Path
import os
import tempfile
import time
from unittest.mock import patch
import zipfile

import installer
from test_installer import Fixture, sample_manifest

with tempfile.TemporaryDirectory() as td:
    folder = Path(td)
    adb = folder / "adb"
    adb.touch()
    apk = folder / "watcher.apk"
    with zipfile.ZipFile(apk, "w") as z:
        z.writestr("AndroidManifest.xml", sample_manifest())
    fake = Fixture()
    rejected = []
    with patch("installer.discover_adb", return_value=""), \
         patch("installer.APP_DIR", folder), \
         patch("installer_core.subprocess.run", side_effect=fake), \
         patch("installer.messagebox.askokcancel", return_value=True), \
         patch("installer.messagebox.showerror", side_effect=lambda *a, **k: rejected.append(a)):
        root = installer.tk.Tk()
        gui = installer.Installer(root)
        root.update()
        gui.adb_path.set(str(adb))
        gui.apk.set(str(apk))

        def wait():
            deadline = time.monotonic() + 10
            while gui.busy and time.monotonic() < deadline:
                root.update()
                time.sleep(0.02)
            root.update()
            assert not gui.busy, "GUI action did not finish"
            assert not rejected, rejected

        def children(widget):
            for child in widget.winfo_children():
                yield child
                yield from children(child)

        def press(label):
            for widget in children(root):
                if isinstance(widget, (installer.ttk.Button, installer.ttk.Checkbutton)) and widget.cget("text") == label:
                    widget.invoke()
                    wait()
                    return
            raise AssertionError("Cannot find " + label)

        press("Refresh")
        assert "test-tv" in gui.selected.get()
        if os.environ.get("WATCHER_SMOKE_CAPTURE"):
            os.system("import -window root /tmp/watcher-installer-smoke.png")
        press("Install / update")
        assert gui.status.get().startswith("Installed.")
        old = fake.home
        press("Set as default Home…")
        wait()
        assert fake.home == fake.watcher
        press("Disable optional apps…")
        assert fake.state == 0
        press("Spotify")
        press("Disable selected…")
        assert fake.state == 3
        press("Restore changes…")
        wait()
        assert fake.home == old and fake.state == 0
        assert gui.status.get().startswith("Restored")
        root.destroy()
        print("GUI smoke passed: refresh → install → set Home → disable one app → restore both.")
