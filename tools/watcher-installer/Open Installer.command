#!/usr/bin/env sh
cd "$(dirname "$0")" || exit 1
if ! command -v python3 >/dev/null 2>&1; then
    printf '%s\n' "Install Python 3.10 or newer with Tk to open WatcherLauncher Installer."
    exit 1
fi
exec python3 -B installer.py
