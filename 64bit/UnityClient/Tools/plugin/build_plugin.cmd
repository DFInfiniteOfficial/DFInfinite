@echo off
rem Builds DFMirrorUI.dll (Unity native plugin, MIRROR_PROTOCOL.md v1.2 UI overlay) with the VS 2022 x64 toolchain.
setlocal
set VSDEV="C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat"
set UNITYAPI=C:\Program Files\Unity\Hub\Editor\6000.0.37f1\Editor\Data\PluginAPI
set OUT=%~dp0..\..\Project\Assets\Plugins\x86_64
call %VSDEV% >nul || exit /b 1
if not exist "%OUT%" mkdir "%OUT%"
if not exist "%~dp0obj" mkdir "%~dp0obj"
cl /nologo /O2 /MT /EHsc /W4 /WX /std:c++17 /LD /I "%UNITYAPI%" /Fo"%~dp0obj\\" "%~dp0DFMirrorUI.cpp" /Fe"%OUT%\DFMirrorUI.dll" /link d3d11.lib dxgi.lib /NOLOGO || exit /b 1
del "%OUT%\DFMirrorUI.exp" "%OUT%\DFMirrorUI.lib" 2>nul
echo built %OUT%\DFMirrorUI.dll
