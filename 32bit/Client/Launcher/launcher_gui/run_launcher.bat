@echo off
rem Darkfall 1.0 owner's launcher. pythonw = no console window; -I = isolated mode (same as the patcher tools).
rem Settings and logs: %APPDATA%\DarkfallLauncher\
set "HERE=%~dp0"
where pythonw >nul 2>&1
if errorlevel 1 (
    echo pythonw.exe not found on PATH - install Python 3 ^(python.org^) or run: python -I "%HERE%DarkfallLauncher.pyw"
    pause
    exit /b 1
)
start "" pythonw -I "%HERE%DarkfallLauncher.pyw"
