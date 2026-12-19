# WatcherLauncher Installer

Use this desktop wizard to install a WatcherLauncher APK, make it your default Home app, or disable optional apps. It works locally and does not require a WatcherLauncher or Google account.

**Installer preview:** this folder contains only the desktop utility, not a TV APK. GitHub’s current source-only alpha does not include a ready-to-download APK. To use Install, obtain a trusted WatcherLauncher release APK separately. It cannot update a copy signed with a different key and will never uninstall that copy.

## Open the installer

1. Install [Python 3.10 or newer](https://www.python.org/downloads/) with Tk. On Windows, leave Tcl/Tk selected in the Python installer. On macOS, use the Python.org installer. On Ubuntu/Debian install the `python3-tk` package; on Fedora, install `python3-tkinter`.
2. Download and unzip [Google Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools). Put the `platform-tools` folder beside these files, or select the official `adb` executable in the wizard.
3. On Windows, double-click **Open Installer.cmd**. On macOS, open **Open Installer.command**. On Linux or if your computer blocks the launcher script, open a terminal in this folder:
   
   ```sh
   python3 -B installer.py
   ```

## Connect and install

- Enable debugging in Android TV’s Developer options. Connect by USB on devices with a data-capable port, or use the TV’s Network/Wireless debugging IP and port. When the TV shows a separate pairing address and six-digit PIN, use **Pair and connect**, not **Connect**. Keep the computer and TV on the same network. Approve the authorization prompt on the TV. The wizard does not turn on debugging or scan your network.
- Select your TV and choose **Install / update**. If the release publishes a SHA-256, paste it to verify the exact downloaded file. Android verifies the APK during installation. The package-name check alone does not establish who signed the file.
- Open WatcherLauncher normally on the TV before trying **Set as default Home**. If your manufacturer blocks changing Home through ADB, the wizard reports the failure and does not disable the stock launcher. On devices with a Home app picker, check **Settings → Apps → Default apps → Home app**. Some devices do not support changing it.
- **Disable optional apps** starts with nothing selected. It can disable only installed entries from this list: [YouTube for Android TV](https://play.google.com/store/apps/details?id=com.google.android.youtube.tv), [Netflix](https://play.google.com/store/apps/details?id=com.netflix.ninja), and [Spotify for TV](https://play.google.com/store/apps/details?id=com.spotify.tv.android). It does not run debloater scripts, touch the original launcher or system dependencies, uninstall apps, clear data, or free storage.
- **Restore changes** can restore the previous Home app and re-enable apps from this wizard on the same TV. If you chose another default Home separately, the wizard leaves your choice alone. Keep the installer’s local restore record; it contains a hashed TV serial and the previous settings. Leave USB/network access available until you are satisfied and turn debugging off when finished.

## Scope and verification

The installer uses [documented ADB pairing and installation](https://developer.android.com/tools/adb) and [Android package manager commands](https://android.googlesource.com/platform/frameworks/base/+/main/services/core/java/com/android/server/pm/PackageManagerShellCommand.java) for Home and optional apps. It requires the TV’s owner profile, refuses phones, and sends changes only to the chosen, still-authorized ADB transport. The command panel is not uploaded. No device addresses or pairing codes are saved by the installer; ADB manages its own pairing state.

Run the simulated-device test suite from this folder:

```sh
python3 -B -m unittest -v
```

The prototype is not a signed standalone Windows or macOS application. Android TV firmware and host-specific behavior still need real-device testing before a general release.

## Hardware test plan

Start with a **current onn 4K Pro Gen 2**. Once the end-to-end workflow works, repeat it on the **current onn 4K non-Pro** for the low-memory case and the **Google TV Streamer (4K)** for Google's own firmware. Use an existing Shield for regression tests; don't buy older hardware to expand this matrix. None of these models is certified for the desktop installer yet.

For each model and firmware version, record these results independently:

1. **Connect and install.** Pair with the TV's own ADB prompt, select the TV, install a trusted APK and open Watcher. Verify an upgrade keeps existing Watcher settings and sign-in. A signing mismatch should leave the installed app alone.
2. **Set Home and restore it.** Record the original launcher before changing anything. Verify the remote's Home button and a reboot. Then restore the stock launcher and check Home again. If the firmware blocks the change, leave the stock launcher enabled and report the limit. Installation can still work on that box.
3. **Review optional apps.** Show what is installed, what can be hidden, and why each app is on the list. Start with nothing selected. Use reversible app disabling only, never uninstall, clear data, or disable the stock launcher, system services, input, or update packages.
4. **Verify undo and everyday TV use.** Restore the original Home app and app states, including after disconnecting and reopening the desktop wizard. Check the remote, input switching, casting, store updates, and playback before marking a profile supported.

Keep cleanup profiles **model- and firmware-specific**. Community debloat lists can suggest candidates to investigate, but the installer must not run their scripts or apply their lists blindly. Unsupported firmware keeps the install-only path. Publish verified capabilities separately from the device shortlist and redact device identifiers and network details from any shared test notes.

## Build desktop packages for review

Run **Build WatcherLauncher Installer (review only)** manually from GitHub Actions. It produces per-platform review artifacts and does not create a release. [PyInstaller](https://pyinstaller.org/en/stable/) bundles Python and Tk into the desktop app. Keep ADB separate: use Google’s official Platform-Tools rather than redistributing them here. The release APK is also distributed separately.

Unzip each artifact and run it on the indicated OS. For Windows, open the EXE. For macOS, open the app after developer signing and notarization; the review bundle is not notarized. On Linux, use the executable on a compatible distribution. Smoke-test using an expendable Android TV emulator and supported real TV hardware before publishing. Publish signed and tested artifacts with checksums only after review.
