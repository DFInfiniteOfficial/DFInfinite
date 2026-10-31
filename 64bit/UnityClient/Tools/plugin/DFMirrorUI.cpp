// DFMirrorUI.dll - Unity native plugin for the DF64 mirror UI overlay (MIRROR_PROTOCOL.md "## v1.2 UI overlay", uiMode 1).
// Opens the client's shared BGRA8 texture by name (ID3D11Device1::OpenSharedResourceByName on Unity's own D3D11 device),
// keeps a private copy texture + SRV that C# wraps with Texture2D.CreateExternalTexture, and copies shared -> private on
// Unity's render thread (GL.IssuePluginEvent(DFUI_GetRenderEventFunc(), 1)) under the keyed mutex (key 0, 0 ms wait: a busy
// mutex keeps the previous image). Build: Tools\plugin\build_plugin.cmd (VS 2022 x64) -> Assets\Plugins\x86_64\DFMirrorUI.dll.
// AUDIT3 W4-C (2026-10-27): every copy event reports its outcome per texture (DFUI_TexCopies / DFUI_TexBusy / DFUI_TexAbandoned):
// C# re-queues the same UI image when it was skipped on a busy mutex (U6). WAIT_ABANDONED (the previous owner died holding the
// mutex) is NOT a successful acquire: per the IDXGIKeyedMutex contract the surface + mutex are inconsistent and must be released
// and re-created - the plugin copies nothing, never calls ReleaseSync on it, counts it, and C# closes the textures and reopens
// them on the next uiGeneration (the client recreates them after a player relaunch, W3-F) (L5-03, Unity half).
#include <windows.h>
#include <d3d11_1.h>
#include <dxgi.h>
#include <atomic>
#include <mutex>
#include "IUnityInterface.h"
#include "IUnityGraphics.h"
#include "IUnityGraphicsD3D11.h"

namespace {
IUnityInterfaces* g_unity = nullptr;
ID3D11Device* g_device = nullptr;
std::mutex g_lock;   // open / close (main thread) vs copy (render thread)
ID3D11Texture2D* g_shared = nullptr;
IDXGIKeyedMutex* g_mutex = nullptr;
// v1.5: second shared texture (uiName + "_1"); UI image n lives in texture n % 2
ID3D11Texture2D* g_shared1 = nullptr;
IDXGIKeyedMutex* g_mutex1 = nullptr;
ID3D11Texture2D* g_local = nullptr;
ID3D11ShaderResourceView* g_view = nullptr;
std::atomic<long> g_copies{0}, g_busy{0};
std::atomic<long> g_texCopies[2] = {}, g_texBusy[2] = {}, g_texAbandoned[2] = {};
std::atomic<long> g_lastAcquire{0};   // HRESULT of the last AcquireSync
std::atomic<long> g_lastError{0};
int g_width = 0, g_height = 0;

template <class T> void release(T*& p) { if (p) { p->Release(); p = nullptr; } }
void closeLocked() { release(g_view); release(g_local); release(g_mutex); release(g_shared); release(g_mutex1); release(g_shared1); g_width = g_height = 0; }

void copyFrom(ID3D11DeviceContext* context, ID3D11Texture2D* src, IDXGIKeyedMutex* mutex, int tex)
{
    if (mutex)
    {
        const HRESULT hr = mutex->AcquireSync(0, 0);
        g_lastAcquire = static_cast<long>(hr);
        if (hr == S_OK) { context->CopyResource(g_local, src); mutex->ReleaseSync(0); ++g_copies; ++g_texCopies[tex]; }
        else if (hr == static_cast<HRESULT>(WAIT_ABANDONED)) ++g_texAbandoned[tex];   // inconsistent: release + recreate, never "busy"
        else { ++g_busy; ++g_texBusy[tex]; }   // WAIT_TIMEOUT (the client holds it) or an error: keep the previous image, retry
    }
    else { context->CopyResource(g_local, src); ++g_copies; ++g_texCopies[tex]; }
}

// eventId 1 = copy shared texture 0 into the private one; 5 = copy shared texture 1 (v1.5); 2 = close (render thread: after every queued draw that samples
// the private SRV - C# no longer releases it on the main thread while such draws may be pending, 2026-10-26)
void UNITY_INTERFACE_API onRenderEvent(int eventId)
{
    if (eventId == 2) { std::lock_guard<std::mutex> guard(g_lock); closeLocked(); return; }
    if (eventId != 1 && eventId != 5) return;
    std::lock_guard<std::mutex> guard(g_lock);
    ID3D11Texture2D* src = eventId == 5 ? g_shared1 : g_shared;
    IDXGIKeyedMutex* mutex = eventId == 5 ? g_mutex1 : g_mutex;
    if (!g_device || !src || !g_local) return;
    ID3D11DeviceContext* context = nullptr; g_device->GetImmediateContext(&context);
    if (!context) return;
    copyFrom(context, src, mutex, eventId == 5 ? 1 : 0);
    context->Release();
}
}

extern "C" {
UNITY_INTERFACE_EXPORT void UNITY_INTERFACE_API UnityPluginLoad(IUnityInterfaces* unity)
{
    g_unity = unity;
    if (auto* d3d = unity->Get<IUnityGraphicsD3D11>()) g_device = d3d->GetDevice();
}
UNITY_INTERFACE_EXPORT void UNITY_INTERFACE_API UnityPluginUnload()
{
    std::lock_guard<std::mutex> guard(g_lock); closeLocked(); g_device = nullptr; g_unity = nullptr;
}
// 1 = Unity runs on D3D11 (the shared texture path is possible).
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_Available()
{
    if (!g_device && g_unity) if (auto* d3d = g_unity->Get<IUnityGraphicsD3D11>()) g_device = d3d->GetDevice();
    return g_device ? 1 : 0;
}
// Fallback when Unity did not call UnityPluginLoad (plugin loaded late by P/Invoke in the editor): C# passes any D3D11 texture's
// GetNativeTexturePtr() (ID3D11Texture2D*, only when SystemInfo.graphicsDeviceType == Direct3D11) and the device is taken from it.
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_InitFromTexture(void* texture)
{
    if (g_device || !texture) return g_device ? 1 : 0;
    static_cast<ID3D11Texture2D*>(texture)->GetDevice(&g_device);
    if (g_device) g_device->Release();   // Unity owns the device; keep a weak pointer like IUnityGraphicsD3D11::GetDevice
    return g_device ? 1 : 0;
}
// Opens the named shared texture (UTF-16 name). Returns 1 ok, <= 0 error (DFUI_LastError = HRESULT).
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_Open(const wchar_t* name)
{
    std::lock_guard<std::mutex> guard(g_lock);
    closeLocked();
    if (!DFUI_Available()) { g_lastError = E_NOINTERFACE; return -1; }
    ID3D11Device1* device1 = nullptr;
    HRESULT hr = g_device->QueryInterface(__uuidof(ID3D11Device1), reinterpret_cast<void**>(&device1));
    if (FAILED(hr)) { g_lastError = hr; return -2; }
    hr = device1->OpenSharedResourceByName(name, DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE, __uuidof(ID3D11Texture2D), reinterpret_cast<void**>(&g_shared));
    device1->Release();
    if (FAILED(hr)) { g_lastError = hr; return -3; }
    g_shared->QueryInterface(__uuidof(IDXGIKeyedMutex), reinterpret_cast<void**>(&g_mutex));   // optional
    D3D11_TEXTURE2D_DESC d{}; g_shared->GetDesc(&d);
    d.MiscFlags = 0; d.BindFlags = D3D11_BIND_SHADER_RESOURCE; d.Usage = D3D11_USAGE_DEFAULT; d.CPUAccessFlags = 0; d.MipLevels = 1; d.ArraySize = 1;
    hr = g_device->CreateTexture2D(&d, nullptr, &g_local);
    if (SUCCEEDED(hr)) hr = g_device->CreateShaderResourceView(g_local, nullptr, &g_view);
    if (FAILED(hr)) { g_lastError = hr; closeLocked(); return -4; }
    g_width = static_cast<int>(d.Width); g_height = static_cast<int>(d.Height); g_lastError = 0; g_copies = 0; g_busy = 0;
    for (int i = 0; i < 2; ++i) { g_texCopies[i] = 0; g_texBusy[i] = 0; g_texAbandoned[i] = 0; }
    return 1;
}
// v1.5: opens the second shared texture (uiName + "_1", same size / format as texture 0). 1 ok, <= 0 error.
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_OpenSecond(const wchar_t* name)
{
    std::lock_guard<std::mutex> guard(g_lock);
    release(g_mutex1); release(g_shared1);
    if (!g_device || !g_shared) { g_lastError = E_NOINTERFACE; return -1; }
    ID3D11Device1* device1 = nullptr;
    HRESULT hr = g_device->QueryInterface(__uuidof(ID3D11Device1), reinterpret_cast<void**>(&device1));
    if (FAILED(hr)) { g_lastError = hr; return -2; }
    hr = device1->OpenSharedResourceByName(name, DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE, __uuidof(ID3D11Texture2D), reinterpret_cast<void**>(&g_shared1));
    device1->Release();
    if (FAILED(hr)) { g_lastError = hr; return -3; }
    D3D11_TEXTURE2D_DESC d{}; g_shared1->GetDesc(&d);
    if (static_cast<int>(d.Width) != g_width || static_cast<int>(d.Height) != g_height) { release(g_shared1); g_lastError = E_INVALIDARG; return -4; }
    g_shared1->QueryInterface(__uuidof(IDXGIKeyedMutex), reinterpret_cast<void**>(&g_mutex1));
    return 1;
}
UNITY_INTERFACE_EXPORT void UNITY_INTERFACE_API DFUI_Close() { std::lock_guard<std::mutex> guard(g_lock); closeLocked(); }
// ID3D11ShaderResourceView* of the private copy (for Texture2D.CreateExternalTexture), null when closed.
UNITY_INTERFACE_EXPORT void* UNITY_INTERFACE_API DFUI_Texture() { return g_view; }
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_Width() { return g_width; }
UNITY_INTERFACE_EXPORT int UNITY_INTERFACE_API DFUI_Height() { return g_height; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_Copies() { return g_copies; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_Busy() { return g_busy; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_LastError() { return g_lastError; }
// W4-C: per-texture outcome counters of the copy events (texture 0 = event 1, texture 1 = event 5), reset by DFUI_Open.
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_TexCopies(int tex) { return tex == 0 || tex == 1 ? g_texCopies[tex].load() : 0; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_TexBusy(int tex) { return tex == 0 || tex == 1 ? g_texBusy[tex].load() : 0; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_TexAbandoned(int tex) { return tex == 0 || tex == 1 ? g_texAbandoned[tex].load() : 0; }
UNITY_INTERFACE_EXPORT long UNITY_INTERFACE_API DFUI_LastAcquire() { return g_lastAcquire; }
UNITY_INTERFACE_EXPORT UnityRenderingEvent UNITY_INTERFACE_API DFUI_GetRenderEventFunc() { return onRenderEvent; }
}
