@echo off
cd /d "%~dp0"
where py >nul 2>nul
if not errorlevel 1 (
    py -3 -B installer.py
) else (
    python -B installer.py
)
if errorlevel 1 (
    echo.
    echo To run the installer, install Python 3.10 or newer with Tcl/Tk.
    echo See README.md for setup.
    pause
    exit /b 1
)
