#include "device.hpp"
#include <dxgi.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <stdexcept>
#include <sstream>
namespace df64::dx11 {
namespace {
void check(HRESULT result,const char* operation){
    if(FAILED(result)){std::ostringstream message;message<<operation<<" failed: 0x"<<std::hex<<static_cast<uint32_t>(result);throw std::runtime_error(message.str());}
}
}
Device::Device(Driver driver){
    if(driver!=Driver::Hardware&&driver!=Driver::Warp)throw std::runtime_error("unsupported DX11 driver");
    constexpr D3D_FEATURE_LEVEL requested[]={D3D_FEATURE_LEVEL_11_0};
    check(D3D11CreateDevice(nullptr,driver==Driver::Hardware?D3D_DRIVER_TYPE_HARDWARE:D3D_DRIVER_TYPE_WARP,
        nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,requested,1,D3D11_SDK_VERSION,&device_,&feature_,&context_),"Create DX11 device");
}
void Device::resize(uint32_t width,uint32_t height){
    if(!width||!height||width>D3D11_REQ_TEXTURE2D_U_OR_V_DIMENSION||height>D3D11_REQ_TEXTURE2D_U_OR_V_DIMENSION)
        throw std::runtime_error("invalid DX11 target dimensions");
    D3D11_TEXTURE2D_DESC description{};description.Width=width;description.Height=height;description.MipLevels=1;description.ArraySize=1;
    description.Format=DXGI_FORMAT_B8G8R8A8_UNORM;description.SampleDesc.Count=1;description.Usage=D3D11_USAGE_DEFAULT;description.BindFlags=D3D11_BIND_RENDER_TARGET;
    ComPtr<ID3D11Texture2D> next;ComPtr<ID3D11RenderTargetView> view;
    check(device_->CreateTexture2D(&description,nullptr,&next),"Create DX11 color target");
    check(device_->CreateRenderTargetView(next.Get(),nullptr,&view),"Create DX11 color view");
    // Commit only after both allocations succeeded. No swapchain/client routing yet.
    context_->OMSetRenderTargets(0,nullptr,nullptr);target_=std::move(next);view_=std::move(view);width_=width;height_=height;
}
void Device::clear(const std::array<float,4>& color){
    if(!target_)throw std::runtime_error("DX11 color target absent");
    for(float value:color)if(!std::isfinite(value)||value<0||value>1)throw std::runtime_error("invalid DX11 clear color");
    ID3D11RenderTargetView* view=view_.Get();context_->OMSetRenderTargets(1,&view,nullptr);
    context_->ClearRenderTargetView(view,color.data());
}
std::vector<uint8_t> Device::readbackBgra(){
    if(!target_)throw std::runtime_error("DX11 readback target absent");
    D3D11_TEXTURE2D_DESC description{};target_->GetDesc(&description);description.BindFlags=0;description.Usage=D3D11_USAGE_STAGING;description.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
    ComPtr<ID3D11Texture2D> staging;check(device_->CreateTexture2D(&description,nullptr,&staging),"Create DX11 staging target");
    std::vector<uint8_t> pixels(static_cast<size_t>(width_)*height_*4);
    context_->CopyResource(staging.Get(),target_.Get());D3D11_MAPPED_SUBRESOURCE mapped{};
    check(context_->Map(staging.Get(),0,D3D11_MAP_READ,0,&mapped),"Map DX11 readback");
    for(uint32_t y=0;y<height_;++y)std::memcpy(pixels.data()+static_cast<size_t>(y)*width_*4,static_cast<const uint8_t*>(mapped.pData)+static_cast<size_t>(y)*mapped.RowPitch,static_cast<size_t>(width_)*4);
    context_->Unmap(staging.Get(),0);return pixels;
}
std::string Device::adapterName()const{
    ComPtr<IDXGIDevice> dxgi;check(device_.As(&dxgi),"Query DXGI device");ComPtr<IDXGIAdapter> adapter;check(dxgi->GetAdapter(&adapter),"Query DX11 adapter");
    DXGI_ADAPTER_DESC description{};check(adapter->GetDesc(&description),"Read DX11 adapter description");
    const int count=WideCharToMultiByte(CP_UTF8,0,description.Description,-1,nullptr,0,nullptr,nullptr);
    if(count<=0)throw std::runtime_error("DX11 adapter name conversion failed");
    std::string result(static_cast<size_t>(count),'\0');WideCharToMultiByte(CP_UTF8,0,description.Description,-1,result.data(),count,nullptr,nullptr);result.pop_back();return result;
}
}
