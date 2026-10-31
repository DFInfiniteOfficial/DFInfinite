# Native dependency map

Read-only inventory of the copied PE files. Import lists do not include libraries loaded dynamically or statically embedded middleware.

| Module | Machine | Imported DLLs |
|---|---|---|
| Build\All\Bin\expat.dll | x86 | KERNEL32.dll |
| Build\All\Bin\icudt38.dll | x86 |  |
| Build\All\Bin\jvm.dll | x86 | KERNEL32.dll, USER32.dll, ADVAPI32.dll, WINMM.dll, MSVCR71.dll |
| Build\All\Bin\SF3DEngine.dll | x86 | DSOUND.dll, d3dx9_32.dll, d3d9.dll, d3dxof.dll, WINMM.dll, KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll, SHELL32.dll, ole32.dll, expat.dll |
| Build\All\Bin\SF3DEngine_Erik.dll | x86 | d3dx9_32.dll, DSOUND.dll, d3d9.dll, d3dxof.dll, WINMM.dll, KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll, SHELL32.dll, ole32.dll, expat.dll |
| Build\All\Bin\SFBrowser.exe | x86 | WS2_32.dll, KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll, SHELL32.dll, ole32.dll, OLEAUT32.dll, WINMM.dll, SHLWAPI.dll, t2embed.dll, CRYPT32.dll, WINHTTP.dll, Secur32.dll, USP10.dll, PSAPI.DLL, VERSION.dll, WININET.dll |
| Build\All\Bin\SFClient.dll | x86 | DINPUT8.dll, jvm.dll, d3dx9_39.dll, d3d9.dll, WS2_32.dll, WINMM.dll, MSACM32.dll, KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll, SHELL32.dll, ole32.dll, OLEAUT32.dll |
| Build\All\Bin\SFClient.exe | x86 | DINPUT8.dll, d3dx9_32.dll, WINMM.dll, KERNEL32.dll, USER32.dll, ADVAPI32.dll, ole32.dll, SF3DEngine_Erik.dll, expat.dll |
| Build\All\Bin\sfjniutils.dll | x86 | KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll |
| Build\All\Bin\sfmiddleware.dll | x86 | DINPUT8.dll, jvm.dll, d3dx9_39.dll, d3d9.dll, WS2_32.dll, WINMM.dll, MSACM32.dll, KERNEL32.dll, USER32.dll, GDI32.dll, ADVAPI32.dll, SHELL32.dll, ole32.dll, OLEAUT32.dll |
| Build\All\Bin\SFUI.dll | x86 | kernel32.dll, user32.dll, advapi32.dll, oleaut32.dll, kernel32.dll, advapi32.dll, kernel32.dll, version.dll, gdi32.dll, user32.dll, kernel32.dll, oleaut32.dll, ole32.dll, oleaut32.dll, comctl32.dll |
| rebuild64\out\native\Release\SFJNIUtils.dll | x64 | USER32.dll, GDI32.dll, KERNEL32.dll |
| rebuild64\out\native\Release\dfassets64.exe | x64 | KERNEL32.dll |
| rebuild64\out\native\Release\dfclient64.exe | x64 | KERNEL32.dll |

## Port boundaries

- SFJNIUtils: first native slice implemented and tested; shared registry/clipboard intentionally disabled.
- SF3DEngine: renderer/assets/scene/animation reconstruction remains; asset reader is only the first part.
- sfmiddleware / SFClient: JNI registration, lifecycle, network, resource and physics dispatch remain. Only three named PE exports does not mean only three native APIs: JNI uses dynamic registration.
- SFUI: original UI rendering/control integration remains. GDI utility parity is not complete UI parity.
- SFBrowser: standalone executable can technically stay out-of-process with a 64-bit client, but its protocol, security and visual behavior still need qualification. No browser launched.
- expat/ICU: use appropriate x64 dependencies when their actual call sites are implemented; do not load x86 copies.

See PORT_STATUS.md for verified scope and limitations.
