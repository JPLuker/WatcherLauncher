from pathlib import Path
import struct
from subprocess import CompletedProcess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from installer_core import Adb, Device, InstallerError, Journal, WATCHER, address, apk_package, check_apk


def sample_manifest(package=WATCHER, utf8=True):
    words = ["manifest", "package", package]
    if utf8:
        parts = [bytes([len(w), len(w)]) + w.encode() + b"\x00" for w in words]
    else:
        parts = [struct.pack("<H", len(w)) + w.encode("utf-16-le") + b"\x00\x00" for w in words]
    offsets = struct.pack("<III", 0, len(parts[0]), len(parts[0]) + len(parts[1]))
    data = b"".join(parts)
    data += b"\0" * (-len(data) % 4)
    pool = struct.pack("<HHIIIIII", 1, 28, 40 + len(data), 3, 0, 256 if utf8 else 0, 40, 0) + offsets + data
    root = (struct.pack("<HHIII", 0x102, 16, 56, 1, 0xffffffff) +
            struct.pack("<IIHHHHHH", 0xffffffff, 0, 20, 20, 1, 0, 0, 0) +
            struct.pack("<IIIHBBI", 0xffffffff, 1, 2, 8, 0, 3, 2))
    return struct.pack("<HHI", 3, 8, 8 + len(pool) + len(root)) + pool + root


class Fixture:
    def __init__(self):
        self.calls = []
        self.home = "com.vendor.launcher/com.vendor.launcher.Main"
        self.watcher = WATCHER + "/" + WATCHER + ".TvHomeActivity"
        self.app = "com.spotify.tv.android"
        self.state = 0
        self.tv = True
        self.profile = "0"
        self.online = True
        self.fail_install = False
        self.ignore_home_change = False

    def __call__(self, argv, **kw):
        self.calls.append((argv, kw))
        args = argv[1:]
        if args == ["devices", "-l"]:
            return CompletedProcess(argv, 0, "List of devices attached\n" +
                ("test-tv  device model:Emulator_TV transport_id:42\n" if self.online else "") +
                "decoy     unauthorized usb:3 transport_id:9\n", "")
        if args[:1] == ["pair"]:
            return CompletedProcess(argv, 0, f"Successfully paired to {args[1]}", "")
        if args[:2] != ["-t", "42"]:
            raise AssertionError(f"Wrong target {args}")
        args = args[2:]
        if args[:1] == ["install"]:
            assert args[:4] == ["install", "-r", "--user", "0"]
            assert check_apk(Path(args[4])) == WATCHER
            if self.fail_install:
                return CompletedProcess(argv, 1, "", "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]")
            out = "Performing Streamed Install\nSuccess"
        else:
            assert args.pop(0) == "shell"
            if args == ["pm", "list", "features"]:
                out = "feature:android.software.leanback" if self.tv else "feature:android.hardware.camera"
            elif args == ["am", "get-current-user"]:
                out = self.profile
            elif args == ["getprop", "ro.serialno"]:
                out = "fixture-serial-01"
            elif args[:2] == ["pm", "path"]:
                out = "package:/data/app/base.apk"
            elif args[:3] == ["cmd", "package", "query-activities"]:
                out = "2 activities found:\n  Activity #0:\n    com.vendor.launcher/.Main\n  Activity #1:\n    " + self.watcher
            elif args[:3] == ["cmd", "package", "resolve-activity"]:
                out = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n" + self.home
            elif args[:3] == ["cmd", "package", "set-home-activity"]:
                if not self.ignore_home_change:
                    self.home = args[-1]
                out = "Success"
            elif args[:4] == ["pm", "list", "packages", "-e"]:
                out = f"package:{self.app}\npackage:com.android.settings" if self.state in (0, 1) else "package:com.android.settings"
            elif args[:2] == ["dumpsys", "package"]:
                assert args[-1] == self.app
                out = f"User 0: installed=true hidden=false enabled={self.state} instant=false"
            elif args[:2] in (["pm", "disable-user"], ["pm", "default-state"], ["pm", "enable"]):
                assert args[2:] == ["--user", "0", self.app]
                self.state = {"disable-user": 3, "default-state": 0, "enable": 1}[args[1]]
                out = "New state"
            else:
                raise AssertionError(args)
        return CompletedProcess(argv, 0, out, "")


class InstallerTest(unittest.TestCase):
    def setUp(self):
        self.fake = Fixture()
        self.log = []
        self.adb = Adb("adb", self.log.append)
        self.mock = patch("installer_core.subprocess.run", side_effect=self.fake)
        self.mock.start()
        self.addCleanup(self.mock.stop)
        self.tv = Device("test-tv", "device", "Emulator_TV", "42")

    def make_apk(self, folder, package=WATCHER):
        path = Path(folder) / "sample.apk"
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("AndroidManifest.xml", sample_manifest(package))
        return path

    def test_manifest_encodings_and_malformed(self):
        self.assertEqual(WATCHER, apk_package(sample_manifest()))
        self.assertEqual(WATCHER, apk_package(sample_manifest(utf8=False)))
        with tempfile.TemporaryDirectory() as folder:
            flavor = WATCHER + ".integration"
            self.assertEqual(flavor, check_apk(self.make_apk(folder, flavor)))
        for raw in (b"junk", sample_manifest()[:-1], sample_manifest() + b"\x00"):
            with self.assertRaises(InstallerError):
                apk_package(raw)

    def test_install_keeps_data_and_does_not_change_home(self):
        with tempfile.TemporaryDirectory() as folder:
            self.adb.install(self.tv, self.make_apk(folder))
        self.assertEqual("com.vendor.launcher/com.vendor.launcher.Main", self.fake.home)
        self.assertFalse(any("uninstall" in a or "clear" in a for a, _ in self.fake.calls))

    def test_install_rejects_other_apps_and_bad_checksum_before_writes(self):
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaisesRegex(InstallerError, "not a recognized"):
                self.adb.install(self.tv, self.make_apk(folder, "com.example.other"))
            with self.assertRaisesRegex(InstallerError, "does not match"):
                self.adb.install(self.tv, self.make_apk(folder), digest="0" * 64)
        self.assertFalse(any("install" in a for a, _ in self.fake.calls))

    def test_incompatible_signature_is_not_uninstalled(self):
        self.fake.fail_install = True
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaisesRegex(InstallerError, "not removed"):
                self.adb.install(self.tv, self.make_apk(folder))
        self.assertFalse(any("uninstall" in a for a, _ in self.fake.calls))

    def test_unavailable_non_tv_and_nonowner_are_blocked(self):
        self.fake.online = False
        with self.assertRaisesRegex(InstallerError, "connection changed"):
            self.adb.require_tv(self.tv)
        self.fake.online, self.fake.tv = True, False
        with self.assertRaisesRegex(InstallerError, "not recognized"):
            self.adb.require_tv(self.tv)
        self.fake.tv, self.fake.profile = True, "10"
        with self.assertRaisesRegex(InstallerError, "owner profile"):
            self.adb.require_tv(self.tv)

    def test_home_switch_restore_and_failed_verification(self):
        old, new = self.adb.home_options(self.tv)
        self.adb.set_home(self.tv, old, new)
        self.assertEqual(new, self.fake.home)
        self.adb.set_home(self.tv, new, old)
        self.assertEqual(old, self.fake.home)
        with self.assertRaises(InstallerError):
            self.adb.set_home(self.tv, old, "com.android.settings/.NotAHome")
        self.fake.ignore_home_change = True
        with self.assertRaisesRegex(InstallerError, "did not confirm"):
            self.adb.set_home(self.tv, old, new)

    def test_apps_disable_and_restore_exact_prior_state(self):
        self.assertEqual(self.adb.optional_packages(self.tv), {self.fake.app: "Spotify"})
        for prior in (0, 1):
            self.fake.state = prior
            self.adb.disable(self.tv, self.fake.app, prior)
            self.assertEqual(self.fake.state, 3)
            self.adb.restore_app(self.tv, self.fake.app, prior)
            self.assertEqual(self.fake.state, prior)
        with self.assertRaises(InstallerError):
            self.adb.disable(self.tv, "com.android.settings", 0)
        with self.assertRaises(InstallerError):
            self.adb.restore_app(self.tv, "com.android.settings", 0)

    def test_network_validation_and_pin_redaction(self):
        self.assertEqual(address("192.0.2.20:5555"), "192.0.2.20:5555")
        self.assertEqual(address("[fd00::1]:54321"), "[fd00::1]:54321")
        for invalid in ("--help", "example.test:5555", "224.0.0.1:5555", "0.0.0.0:5555",
                        "192.0.2.20:0", "192.0.2.20:65536", "192.0.2.20:5555;"):
            with self.assertRaises(InstallerError):
                address(invalid)
        self.adb.pair("192.0.2.20:5555", "987654")
        self.assertFalse(any("987654" in line for line in self.log))

    def test_recovery_journal_keeps_restore_receipt(self):
        with tempfile.TemporaryDirectory() as folder:
            j = Journal(Path(folder) / "store" / "restore.json")
            key = self.adb.identity(self.tv)
            state = j.read(key)
            state["home"] = {"before": self.fake.home, "watcher": self.fake.watcher}
            state["apps"][self.fake.app] = 0
            j.save(key, state)
            self.assertEqual(Journal(j.path).read(key), state)
            self.assertNotIn(self.tv.serial, j.path.read_text())
            j.path.write_text("{ broken")
            with self.assertRaises(InstallerError):
                j.save(key, state)


if __name__ == "__main__":
    unittest.main()
