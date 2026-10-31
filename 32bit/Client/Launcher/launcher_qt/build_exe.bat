@echo off
rem Darkfall Infinite launcher - build the Windows exe (PyInstaller one-folder) into Launcher\launcher_qt\dist\DarkfallInfiniteLauncher\
rem Needs: Python 3.12 + pip install PySide6 pyinstaller pillow   (pillow only for make_assets.py)
rem Result: dist\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe  (+ _internal\). build_player_package.py ships that folder.
setlocal
set "HERE=%~dp0"
cd /d "%HERE%"
rem DFI_DIST: build into another folder (e.g. dist_new) while the launcher in dist\ is running; swap the folders later
if not defined DFI_DIST set "DFI_DIST=dist"
if not exist assets\app.ico python -I make_assets.py || exit /b 1
rem the official server address is not in the source: DFI_VPS_HOST (dfi.local.env / environment) goes into the exe
if not exist build mkdir build
python -c "import sys,pathlib; sys.path.insert(0,str(next(p for p in pathlib.Path(r'%HERE%.').resolve().parents if (p/'dfi_paths.py').is_file()))); import dfi_paths as d; pathlib.Path(r'%HERE%build\official_host.txt').write_text(d.setting('DFI_VPS_HOST'))" || exit /b 1
python -m PyInstaller --noconfirm --clean --windowed --onedir --name DarkfallInfiniteLauncher ^
  --icon "%HERE%assets\app.ico" --add-data "%HERE%assets;assets" --add-data "%HERE%build\official_host.txt;." ^
  --paths "%HERE%..\launcher_gui" --paths "%HERE%..\..\Patcher" --paths "%HERE%..\launcher" --paths "%HERE%..\..\..\Server\tools\player_package" ^
  --hidden-import launcher_core --hidden-import patch_client --hidden-import patchlib --hidden-import build_manifest --hidden-import tlspin ^
  --hidden-import dflaunch --hidden-import player_setup --hidden-import ed25519 --hidden-import dfi_content --hidden-import dfi_packs --hidden-import official_host ^
  --exclude-module tkinter --exclude-module PySide6.QtNetwork --exclude-module PySide6.QtQml --exclude-module PySide6.QtQuick ^
  --exclude-module PySide6.QtWebEngineCore --exclude-module PySide6.QtMultimedia --exclude-module PySide6.QtPdf ^
  --exclude-module PySide6.QtOpenGL --exclude-module PySide6.QtSql --exclude-module PySide6.QtSvg ^
  --distpath "%DFI_DIST%" --workpath build --specpath build ^
  "%HERE%launcher_app.py" || exit /b 1
rem not needed by a widgets-only app (PyInstaller's Qt hook pulls them in through plugins): software OpenGL,
rem translations, the virtual keyboard / PDF / SVG plugins and the Quick, QML, PDF, SVG, Network, OpenGL modules
rem they drag along. --selftest below proves the trimmed folder still starts.
set "QT=%DFI_DIST%\DarkfallInfiniteLauncher\_internal\PySide6"
del /q "%QT%\opengl32sw.dll" 2>nul
rmdir /s /q "%QT%\translations" 2>nul
rmdir /s /q "%QT%\plugins\platforminputcontexts" 2>nul
rmdir /s /q "%QT%\plugins\iconengines" 2>nul
del /q "%QT%\plugins\imageformats\qpdf.dll" "%QT%\plugins\imageformats\qsvg.dll" "%QT%\plugins\platforms\qdirect2d.dll" 2>nul
for %%D in (Qt6VirtualKeyboard Qt6Quick Qt6Qml Qt6QmlMeta Qt6QmlModels Qt6QmlWorkerScript Qt6Pdf Qt6Svg Qt6Network Qt6OpenGL) do del /q "%QT%\%%D.dll" 2>nul
rem self-test: render the window offscreen into build\selftest.png (no network, no settings written)
set "QT_QPA_PLATFORM=offscreen"
set "DARKFALL_LAUNCHER_HOME=%HERE%build\selftest_home"
start "" /wait "%DFI_DIST%\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe" --selftest "%HERE%build\selftest.png"
if not exist "%HERE%build\selftest.png" (
    echo SELFTEST FAILED: the exe did not render its window
    exit /b 1
)
type "%HERE%build\selftest.png.txt"
echo.
echo built %HERE%%DFI_DIST%\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe
endlocal
