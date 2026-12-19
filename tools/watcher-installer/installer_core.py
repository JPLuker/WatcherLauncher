"""Small, synchronous, fail-closed ADB backend. Call it from a worker thread."""
from __future__ import annotations

from dataclasses import dataclass
import hashlib
import ipaddress
import json
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import zipfile

WATCHER = "io.github.jpluker.watcherlauncher"
WATCHER_PACKAGES = frozenset((WATCHER, WATCHER + ".integration"))
OPTIONAL = {
    "com.google.android.youtube.tv": "YouTube",
    "com.spotify.tv.android": "Spotify",
    "com.netflix.ninja": "Netflix",
}
COMPONENT = re.compile(r"([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)")
HOME_INTENT = ("-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")


class InstallerError(RuntimeError):
    pass


@dataclass(frozen=True)
class Device:
    serial: str
    state: str
    model: str
    transport: str

    @property
    def label(self):
        return f"{self.model.replace('_', ' ')}  ({self.serial})" if self.model else self.serial


def address(value: str) -> str:
    value = value.strip()
    if value.startswith("["):
        host, sep, port = value[1:].partition("]:")
        brackets = True
    else:
        host, sep, port = value.rpartition(":")
        brackets = False
    try:
        ip = ipaddress.ip_address(host)
        if (not sep or "%" in host or not re.fullmatch(r"[0-9]{1,5}", port) or
                not 1 <= int(port) <= 65535 or ip.is_unspecified or ip.is_multicast or
                (ip.version == 6) != brackets):
            raise ValueError
    except ValueError as e:
        raise InstallerError("Enter the IP address and port shown on your TV (for example 192.0.2.20:5555).") from e
    return f"[{ip}]:{int(port)}" if brackets else f"{ip}:{int(port)}"


def apk_package(raw: bytes) -> str:
    """Read only the root package attribute from a bounded Android binary XML manifest."""
    try:
        u16 = lambda x: struct.unpack_from("<H", raw, x)[0]
        u32 = lambda x: struct.unpack_from("<I", raw, x)[0]
        if len(raw) < 8 or u16(0) != 3 or not 8 <= u16(2) <= len(raw) or u32(4) != len(raw):
            raise ValueError
        strings = None
        offset = u16(2)
        while offset + 8 <= len(raw):
            kind, header, size = struct.unpack_from("<HHI", raw, offset)
            end = offset + size
            if not 8 <= header <= size or end > len(raw):
                raise ValueError
            if kind == 1:
                if header < 28 or strings is not None:
                    raise ValueError
                count, flags, start = u32(offset + 8), u32(offset + 16), u32(offset + 20)
                if not 0 < count <= 10000 or not header + 4 * count <= start < size:
                    raise ValueError
                def get(index, pool=offset, pool_end=end, pool_header=header, pool_count=count):
                    if not 0 <= index < pool_count:
                        raise ValueError
                    p = pool + start + u32(pool + pool_header + 4 * index)
                    if p >= pool_end:
                        raise ValueError
                    if flags & 256:
                        def length8(pos):
                            value = raw[pos]
                            return (((value & 127) << 8) | raw[pos + 1], pos + 2) if value & 128 else (value, pos + 1)
                        _, p = length8(p)
                        length, p = length8(p)
                        codec = "utf-8"
                    else:
                        length = u16(p)
                        p += 2
                        if length & 32768:
                            length = ((length & 32767) << 16) | u16(p)
                            p += 2
                        length *= 2
                        codec = "utf-16-le"
                    if p + length >= pool_end:
                        raise ValueError
                    return raw[p:p + length].decode(codec)
                strings = get
            elif kind == 0x102:
                if strings is None or header < 16 or header + 20 > size:
                    raise ValueError
                ext = offset + header
                if strings(u32(ext + 4)) != "manifest":
                    raise ValueError
                first, step, count = struct.unpack_from("<HHH", raw, ext + 8)
                if first < 20 or step < 20 or ext + first + step * count > end:
                    raise ValueError
                for i in range(count):
                    p = ext + first + step * i
                    if u32(p) == 0xffffffff and strings(u32(p + 4)) == "package":
                        ix = u32(p + 8)
                        if ix == 0xffffffff:
                            if raw[p + 15] != 3:
                                raise ValueError
                            ix = u32(p + 16)
                        package = strings(ix)
                        if re.fullmatch(r"[A-Za-z][A-Za-z0-9_.]*", package):
                            return package
                        raise ValueError
                break
            offset = end
    except (ValueError, struct.error, UnicodeError, IndexError):
        pass
    raise InstallerError("Could not read the package name from this APK.")


def check_apk(path: Path) -> str:
    if path.suffix.lower() != ".apk" or not path.is_file():
        raise InstallerError("Choose a regular .apk file, not a ZIP or app bundle.")
    try:
        with zipfile.ZipFile(path) as z:
            entries = [i for i in z.infolist() if i.filename == "AndroidManifest.xml"]
            if len(entries) != 1 or entries[0].file_size > 2_000_000:
                raise InstallerError("This file does not have one valid Android manifest.")
            package = apk_package(z.read(entries[0]))
    except (OSError, zipfile.BadZipFile, RuntimeError) as e:
        if isinstance(e, InstallerError):
            raise
        raise InstallerError("The APK could not be opened.") from e
    if package not in WATCHER_PACKAGES:
        raise InstallerError("This is not a recognized WatcherLauncher package. Choose a WatcherLauncher release APK.")
    return package


class Adb:
    def __init__(self, executable, report=lambda _: None):
        self.path = str(Path(executable).resolve())
        self.report = report

    def run(self, *args, device=None, secret=None, timeout=25):
        target = ("-t", device.transport) if device else ()
        shown = " ".join((*target, *args)).replace(secret, "******") if secret else " ".join((*target, *args))
        self.report("adb " + shown)
        try:
            p = subprocess.run([self.path, *target, *args], capture_output=True,
                               text=True, errors="replace", timeout=timeout,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        except subprocess.TimeoutExpired as e:
            raise InstallerError("ADB timed out. Refresh the TV and check its state before retrying.") from e
        except OSError as e:
            raise InstallerError("Could not start ADB. Choose adb from Google's Platform-Tools folder.") from e
        out = (p.stdout + "\n" + p.stderr).strip()
        if secret:
            out = out.replace(secret, "******")
        if p.returncode or re.search(r"(?im)^(error:|adb: error|Failure \[|SecurityException|Exception occurred)", out):
            if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:
                raise InstallerError("The installed app uses a different signing key. It was not removed. Choose a matching APK.")
            raise InstallerError(out or f"ADB exited with code {p.returncode}.")
        return out

    def devices(self):
        out = self.run("devices", "-l")
        result = []
        for line in out.splitlines():
            m = re.fullmatch(r"(\S+)\s+(device|offline|unauthorized|recovery|sideload)(?:\s+(.*))?", line.strip())
            if m:
                details = dict(re.findall(r"(\w+):(\S+)", m[3] or ""))
                result.append(Device(m[1], m[2], details.get("model", ""), details.get("transport_id", "")))
        return result

    def pair(self, endpoint, pin):
        endpoint = address(endpoint)
        if not re.fullmatch(r"[0-9]{6}", pin):
            raise InstallerError("The pairing code must be six digits.")
        out = self.run("pair", endpoint, pin, secret=pin)
        if "Successfully paired" not in out:
            raise InstallerError(out or "Pairing was not confirmed by ADB.")

    def connect(self, endpoint):
        out = self.run("connect", address(endpoint))
        if not re.search(r"(?m)^(?:already )?connected to ", out):
            raise InstallerError(out or "Connection was not confirmed by ADB.")

    def shell(self, device, *args):
        return self.run("shell", *args, device=device)

    def require_tv(self, device):
        if (device.state != "device" or not device.transport.isdecimal() or
                not any(d == device for d in self.devices())):
            raise InstallerError("That TV is not available or its connection changed. Refresh and select it again.")
        features = self.shell(device, "pm", "list", "features").splitlines()
        if "feature:android.software.leanback" not in features and "feature:android.hardware.type.television" not in features:
            raise InstallerError("The selected device is not recognized as Android TV or Google TV.")
        if self.shell(device, "am", "get-current-user").strip() != "0":
            raise InstallerError("Switch the TV to its owner profile before continuing.")

    def install(self, device, path, digest=None):
        self.require_tv(device)
        # Install the same bytes we validated, not a path that can be replaced between checks.
        with tempfile.TemporaryDirectory(prefix="watcher-installer-") as td:
            staged = Path(td) / "WatcherLauncher.apk"
            with path.open("rb") as src, staged.open("xb") as dst:
                h = hashlib.sha256()
                total = 0
                while chunk := src.read(1024 * 1024):
                    total += len(chunk)
                    if total > 750_000_000:
                        raise InstallerError("The APK is larger than the installer supports.")
                    h.update(chunk)
                    dst.write(chunk)
            package = check_apk(staged)
            if digest and h.hexdigest() != digest.lower():
                raise InstallerError("The APK does not match the supplied SHA-256. Nothing was installed.")
            out = self.run("install", "-r", "--user", "0", str(staged), device=device, timeout=180)
            if not re.search(r"(?m)^Success\s*$", out):
                raise InstallerError(out or "Android did not confirm installation.")
        if not self.shell(device, "pm", "path", "--user", "0", package).startswith("package:"):
            raise InstallerError("Android reported success, but WatcherLauncher was not found in the owner profile.")

    @staticmethod
    def components(output):
        found = []
        for part in output.splitlines():
            m = COMPONENT.fullmatch(part.strip())
            if m:
                pkg, cls = m.groups()
                found.append(pkg + "/" + (pkg + cls if cls.startswith(".") else cls))
        return list(dict.fromkeys(found))

    def homes(self, device):
        return self.components(self.shell(device, "cmd", "package", "query-activities", "--components",
                                          "--user", "0", *HOME_INTENT))

    def current_home(self, device):
        found = self.components(self.shell(device, "cmd", "package", "resolve-activity", "--brief",
                                          "--user", "0", *HOME_INTENT))
        return found[0] if len(found) == 1 else None

    def home_options(self, device):
        self.require_tv(device)
        current, candidates = self.current_home(device), self.homes(device)
        watcher = [c for c in candidates if c.split("/")[0] in WATCHER_PACKAGES]
        if current not in candidates or len(watcher) != 1:
            raise InstallerError("There is no unambiguous current Home and WatcherLauncher choice. Use the TV's Default apps settings instead.")
        return current, watcher[0]

    def set_home(self, device, old, new):
        self.require_tv(device)
        if not COMPONENT.fullmatch(new) or new not in self.homes(device) or self.current_home(device) != old:
            raise InstallerError("The Home apps changed. Refresh before changing the default.")
        self.shell(device, "cmd", "package", "set-home-activity", "--user", "0", new)
        if self.current_home(device) != new:
            raise InstallerError("The TV did not confirm the new default Home app. The previous launcher is still enabled.")

    def optional_packages(self, device):
        self.require_tv(device)
        enabled = set(self.shell(device, "pm", "list", "packages", "-e", "--user", "0").splitlines())
        home_packages = {c.split("/")[0] for c in self.homes(device)}
        return {key: name for key, name in OPTIONAL.items()
                if f"package:{key}" in enabled and key not in home_packages}

    def optional_state(self, device, package):
        if package not in OPTIONAL:
            raise InstallerError("This app is not on the optional app list.")
        out = self.shell(device, "dumpsys", "package", package)
        m = re.search(r"(?m)^\s*User 0:[^\n]*\benabled=([0-4])\b", out)
        if not m or not re.search(r"(?m)^\s*User 0:[^\n]*\binstalled=true\b", out):
            raise InstallerError("Could not read this app's original state safely.")
        return int(m[1])

    def disable(self, device, package, expected):
        if package not in self.optional_packages(device):
            raise InstallerError("This app is not eligible to be disabled.")
        if expected not in (0, 1) or self.optional_state(device, package) != expected:
            raise InstallerError("This app's state changed. Refresh the optional app list.")
        self.shell(device, "pm", "disable-user", "--user", "0", package)
        if self.optional_state(device, package) != 3:
            raise InstallerError("The TV did not confirm the app was disabled.")

    def restore_app(self, device, package, state):
        self.require_tv(device)
        if package not in OPTIONAL or state not in (0, 1):
            raise InstallerError("The recorded app state is not valid.")
        current = self.optional_state(device, package)
        if current == state:
            return
        if current != 3:
            raise InstallerError("This app's state changed outside the installer. It was left alone.")
        self.shell(device, "pm", "default-state" if state == 0 else "enable", "--user", "0", package)
        if self.optional_state(device, package) != state:
            raise InstallerError("The TV did not confirm restoration.")

    def identity(self, device):
        self.require_tv(device)
        serial = self.shell(device, "getprop", "ro.serialno").strip()
        if not re.fullmatch(r"[A-Za-z0-9_.-]{4,128}", serial) or serial.lower() == "unknown":
            raise InstallerError("The TV did not report a stable serial. Reversible Home changes and app hiding are unavailable.")
        return hashlib.sha256(serial.encode()).hexdigest()


class Journal:
    """Stores only a device hash, original Home component, and allowlisted app states."""
    def __init__(self, path):
        self.path = Path(path)

    def read(self, key):
        return self._read().get(key, {"home": None, "apps": {}})

    def _read(self):
        if not self.path.exists():
            return {}
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if not isinstance(raw, dict):
                raise ValueError
            return raw
        except (OSError, ValueError) as e:
            raise InstallerError("The restore record is unreadable. Nothing was changed.") from e

    def save(self, key, record):
        raw = self._read()
        raw[key] = record
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = None
        try:
            with tempfile.NamedTemporaryFile("w", dir=self.path.parent, encoding="utf-8", delete=False) as fd:
                tmp = Path(fd.name)
                json.dump(raw, fd, indent=2)
                fd.flush()
                import os
                os.fsync(fd.fileno())
            tmp.replace(self.path)
        finally:
            if tmp:
                tmp.unlink(missing_ok=True)
