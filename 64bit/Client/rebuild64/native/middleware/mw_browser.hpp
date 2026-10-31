#pragma once
// [2026-10-28] Browser::WebBrowserManager of the x64 SFMiddleWare: the Journal / Clans / Help / Boards windows (Java cnq ->
// SFJNStub.browser*). Same out-of-process protocol as the 32-bit SFClient.dll, so the ORIGINAL helper SFBrowser.exe (x86,
// statically linked Chromium/WebKit, needs icudt38.dll next to it) renders the pages; bitness does not matter between the
// two processes. Reverse engineered from SFClient.dll (Source/native/sfclient/functions):
//   create      00eb6040: CreateProcess "SFBrowser.exe ", then file mapping L"SFBrowserBuffer<helper pid>" of 0x500454 bytes
//               (zeroed) and mutex L"SFBrowserBuffer<helper pid>1"; +0x500350 = client pid. Desktop L"SFBrowser" 00eb5610.
//   header      +0x000 10 input messages of 0x1c bytes (+4 msg, +8 wParam, +0xc lParam), +0x118 count (012e2220)
//               +0x11c..+0x128 dirty rect l,t,r,b (helper writes, client clears after a copy, 00eb5c50)
//               +0x12c..+0x138 viewport l,t,r,b (00eb5dc0; setting it marks the whole view dirty)
//               +0x13c/+0x140 document width/height (00eb9f20; 500x500 once right after creation)
//               +0x144 pixels, BGRA, row stride = rendered width (+0x50034c), max 1280x1024 (00d13400 copy loop)
//               +0x500144 URL (UTF-16, 256 chars, 00eb5fe0) +0x500344 cursor type (00eb9eb0) +0x500348 quit flag (00eb5e20)
//               +0x50034c rendered width +0x500350 client pid +0x500354 status text (UTF-16, consumed, 012e22b0)
//   frame       00eb6480: helper exited -> restart + navigate again; ReleaseMutex, Sleep(1), WaitForSingleObject(mutex)
//   isDirty     00eb5d20: rendered width == viewport width and the dirty rect is not empty
// Port deviations (documented): the helper path is resolved next to SFMiddleWare.dll first (the original relied on the
// CreateProcess search path, i.e. next to java.exe); it starts on the hidden L"SFBrowser" desktop explicitly, in a
// kill-on-close job (dies with the client), with its debug.log in %TEMP%; restarts are rate limited (5 s); the mutex wait
// is bounded (100 ms); the viewport is restored after a helper restart; dirty rects are clamped exclusively.
#include <cstdint>
#include <string>
namespace df64::mw::browser {
int64_t create();
void destroy(int64_t handle);
void navigate(int64_t handle,const std::wstring& url);
void setViewport(int64_t handle,int32_t x,int32_t y,int32_t w,int32_t h);
void message(int64_t handle,int32_t msg,int32_t wParam,int32_t lParam);
int64_t documentSize(int64_t handle);      // (width << 32) | height
int32_t cursorType(int64_t handle);
std::wstring statusText(int64_t handle);
void pump();                                // once per frame (BrowserModule::tick)
void shutdownAll();
// Registers the surface source with the 2D UI layer (ui2d::setSurfaceSource); called by the BrowserModule.
void attachUi();
}
