#pragma once
// API-specific backend (COM/DXGI types stay here). Flip-model presentation layer over dx11::Device.
#include "device.hpp"
#include <dxgi1_5.h>
namespace df64::dx11 {
enum class PresentStatus { Ok, Occluded, DeviceLost };
// Pure HRESULT mapping: S_OK->Ok, DXGI_STATUS_OCCLUDED->Occluded, DEVICE_REMOVED/RESET/DRIVER_INTERNAL_ERROR->DeviceLost; other failures throw.
PresentStatus classifyPresent(HRESULT result);
class Swapchain {
    struct Targets{ComPtr<IDXGISwapChain1> swap;ComPtr<ID3D11Texture2D> back,depth;ComPtr<ID3D11RenderTargetView> rtv;ComPtr<ID3D11DepthStencilView> dsv;};
    Device* gpu_;HWND window_;Targets t_;uint32_t width_=0,height_=0;
    bool wantTearing_=false,tearing_=false,lost_=false,failNextResize_=false;
public:
    // Flip-model (FLIP_DISCARD, 2 buffers, B8G8R8A8_UNORM) swapchain + D24_UNORM_S8_UINT depth/stencil on `window` (original D3D9 uses D24S8; sphere lights and blood volumes need stencil). Tearing is enabled only if requested AND supported.
    Swapchain(Device& gpu,HWND window,uint32_t width,uint32_t height,bool allowTearing=false);
    Swapchain(const Swapchain&)=delete;
    Swapchain& operator=(const Swapchain&)=delete;
    static bool tearingSupported(Device& gpu);
    // Transactional: invalid sizes throw before any change; a failing ResizeBuffers is rolled back to the old size, leaving the previous state usable (lost only if rollback fails).
    void resize(uint32_t width,uint32_t height);
    // syncInterval 0 = immediate (ALLOW_TEARING if enabled), 1..4 = vsync. Returns DeviceLost (and latches lost()) instead of throwing.
    PresentStatus present(uint32_t syncInterval);
    bool lost()const{return lost_;}
    // Rebuilds swapchain + back buffer view + depth at the current size against `gpu` (same device, or a freshly created one after removal).
    void recreate(Device& gpu);
    void bind();
    void clear(const std::array<float,4>& linearColor,float depth=1.0f);
    ID3D11Texture2D* backBuffer()const{return t_.back.Get();}
    ID3D11Texture2D* depthBuffer()const{return t_.depth.Get();}
    ID3D11RenderTargetView* target()const{return t_.rtv.Get();}
    ID3D11DepthStencilView* depthView()const{return t_.dsv.Get();}
    uint32_t width()const{return width_;}
    uint32_t height()const{return height_;}
    bool tearingEnabled()const{return tearing_;}
    // Test hooks: force the next resize's ResizeBuffers to fail / pretend the device was lost (releases all targets, latches lost()).
    void failNextResizeForTest(){failNextResize_=true;}
    void simulateLossForTest();
};
}
