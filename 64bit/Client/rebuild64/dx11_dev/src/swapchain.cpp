#include "swapchain.hpp"
#include <cmath>
#include <stdexcept>
#include <sstream>
namespace df64::dx11 {
namespace {
void check(HRESULT result,const char* operation){
    if(FAILED(result)){std::ostringstream message;message<<operation<<" failed: 0x"<<std::hex<<static_cast<uint32_t>(result);throw std::runtime_error(message.str());}
}
void validateSize(uint32_t width,uint32_t height){
    if(!width||!height||width>D3D11_REQ_TEXTURE2D_U_OR_V_DIMENSION||height>D3D11_REQ_TEXTURE2D_U_OR_V_DIMENSION)throw std::runtime_error("invalid DX11 swapchain dimensions");
}
bool removed(HRESULT result){return result==DXGI_ERROR_DEVICE_REMOVED||result==DXGI_ERROR_DEVICE_RESET||result==DXGI_ERROR_DRIVER_INTERNAL_ERROR;}
ComPtr<IDXGIFactory2> factoryOf(ID3D11Device* device){
    ComPtr<IDXGIDevice> dxgi;check(device->QueryInterface(IID_PPV_ARGS(&dxgi)),"Query DXGI device");ComPtr<IDXGIAdapter> adapter;check(dxgi->GetAdapter(&adapter),"Query DXGI adapter");
    ComPtr<IDXGIFactory2> factory;check(adapter->GetParent(IID_PPV_ARGS(&factory)),"Query DXGI factory2");return factory;
}
struct Built{ComPtr<ID3D11Texture2D> depth;ComPtr<ID3D11DepthStencilView> dsv;};
Built makeDepth(ID3D11Device* device,uint32_t width,uint32_t height){
    D3D11_TEXTURE2D_DESC description{};description.Width=width;description.Height=height;description.MipLevels=1;description.ArraySize=1;description.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;
    description.SampleDesc.Count=1;description.Usage=D3D11_USAGE_DEFAULT;description.BindFlags=D3D11_BIND_DEPTH_STENCIL;
    Built built;check(device->CreateTexture2D(&description,nullptr,&built.depth),"Create DX11 swapchain depth");check(device->CreateDepthStencilView(built.depth.Get(),nullptr,&built.dsv),"Create DX11 swapchain depth view");return built;
}
}
PresentStatus classifyPresent(HRESULT result){
    if(result==DXGI_STATUS_OCCLUDED)return PresentStatus::Occluded;
    if(removed(result))return PresentStatus::DeviceLost;
    check(result,"Present DX11 swapchain");return PresentStatus::Ok;
}
bool Swapchain::tearingSupported(Device& gpu){
    ComPtr<IDXGIFactory2> factory=factoryOf(gpu.device());ComPtr<IDXGIFactory5> factory5;if(FAILED(factory.As(&factory5)))return false;
    BOOL allowed=FALSE;return SUCCEEDED(factory5->CheckFeatureSupport(DXGI_FEATURE_PRESENT_ALLOW_TEARING,&allowed,sizeof allowed))&&allowed;
}
Swapchain::Swapchain(Device& gpu,HWND window,uint32_t width,uint32_t height,bool allowTearing):gpu_(&gpu),window_(window),width_(width),height_(height),wantTearing_(allowTearing){
    if(!window||!IsWindow(window))throw std::runtime_error("invalid swapchain window");validateSize(width,height);recreate(gpu);
}
void Swapchain::recreate(Device& gpu){
    validateSize(width_,height_);
    // Release the old swapchain first (one swapchain per HWND) and unbind its views from the context that held them.
    gpu_->context()->OMSetRenderTargets(0,nullptr,nullptr);t_=Targets{};lost_=true;gpu_->context()->Flush();
    gpu_=&gpu;gpu.context()->OMSetRenderTargets(0,nullptr,nullptr);gpu.context()->Flush();
    const bool tearing=wantTearing_&&tearingSupported(gpu);
    ComPtr<IDXGIFactory2> factory=factoryOf(gpu.device());
    DXGI_SWAP_CHAIN_DESC1 description{};description.Width=width_;description.Height=height_;description.Format=DXGI_FORMAT_B8G8R8A8_UNORM;description.SampleDesc.Count=1;
    description.BufferUsage=DXGI_USAGE_RENDER_TARGET_OUTPUT;description.BufferCount=2;description.Scaling=DXGI_SCALING_STRETCH;description.SwapEffect=DXGI_SWAP_EFFECT_FLIP_DISCARD;description.AlphaMode=DXGI_ALPHA_MODE_IGNORE;
    description.Flags=tearing?DXGI_SWAP_CHAIN_FLAG_ALLOW_TEARING:0;
    Targets next;check(factory->CreateSwapChainForHwnd(gpu.device(),window_,&description,nullptr,nullptr,&next.swap),"Create DX11 flip swapchain");
    check(factory->MakeWindowAssociation(window_,DXGI_MWA_NO_ALT_ENTER|DXGI_MWA_NO_WINDOW_CHANGES),"Disable DXGI window hooks");
    check(next.swap->GetBuffer(0,IID_PPV_ARGS(&next.back)),"Get DX11 back buffer");check(gpu.device()->CreateRenderTargetView(next.back.Get(),nullptr,&next.rtv),"Create DX11 back buffer view");
    Built depth=makeDepth(gpu.device(),width_,height_);next.depth=std::move(depth.depth);next.dsv=std::move(depth.dsv);
    t_=std::move(next);tearing_=tearing;lost_=false;
}
void Swapchain::resize(uint32_t width,uint32_t height){
    validateSize(width,height);if(lost_)throw std::runtime_error("DX11 swapchain lost; recreate first");if(width==width_&&height==height_)return;
    Built depth=makeDepth(gpu_->device(),width,height); // fallible allocation before anything is torn down
    ID3D11DeviceContext* context=gpu_->context();context->OMSetRenderTargets(0,nullptr,nullptr);t_.rtv.Reset();t_.back.Reset();context->Flush();
    const UINT flags=tearing_?DXGI_SWAP_CHAIN_FLAG_ALLOW_TEARING:0;
    const HRESULT result=failNextResize_?E_OUTOFMEMORY:t_.swap->ResizeBuffers(0,width,height,DXGI_FORMAT_UNKNOWN,flags);failNextResize_=false;
    if(FAILED(result)){
        // Roll back: restore the previous size and views so the swapchain stays usable.
        const HRESULT undo=removed(result)?result:t_.swap->ResizeBuffers(0,width_,height_,DXGI_FORMAT_UNKNOWN,flags);
        if(SUCCEEDED(undo)&&SUCCEEDED(t_.swap->GetBuffer(0,IID_PPV_ARGS(&t_.back)))&&SUCCEEDED(gpu_->device()->CreateRenderTargetView(t_.back.Get(),nullptr,&t_.rtv)))check(result,"Resize DX11 swapchain (rolled back)");
        t_.rtv.Reset();t_.back.Reset();lost_=true;check(result,"Resize DX11 swapchain (rollback failed, swapchain lost)");
    }
    ComPtr<ID3D11Texture2D> back;ComPtr<ID3D11RenderTargetView> rtv;
    HRESULT acquired=t_.swap->GetBuffer(0,IID_PPV_ARGS(&back));if(SUCCEEDED(acquired))acquired=gpu_->device()->CreateRenderTargetView(back.Get(),nullptr,&rtv);
    if(FAILED(acquired)){lost_=true;check(acquired,"Acquire resized DX11 back buffer");}
    t_.back=std::move(back);t_.rtv=std::move(rtv);t_.depth=std::move(depth.depth);t_.dsv=std::move(depth.dsv);width_=width;height_=height;
}
PresentStatus Swapchain::present(uint32_t syncInterval){
    if(syncInterval>4)throw std::runtime_error("invalid DX11 present sync interval");if(lost_)return PresentStatus::DeviceLost;
    const UINT flags=(tearing_&&syncInterval==0)?DXGI_PRESENT_ALLOW_TEARING:0;
    PresentStatus status=classifyPresent(t_.swap->Present(syncInterval,flags));
    if(status!=PresentStatus::DeviceLost&&FAILED(gpu_->device()->GetDeviceRemovedReason()))status=PresentStatus::DeviceLost;
    if(status==PresentStatus::DeviceLost)lost_=true;return status;
}
void Swapchain::bind(){
    if(lost_)throw std::runtime_error("DX11 swapchain lost");ID3D11RenderTargetView* view=t_.rtv.Get();gpu_->context()->OMSetRenderTargets(1,&view,t_.dsv.Get());
    const D3D11_VIEWPORT viewport{0,0,static_cast<float>(width_),static_cast<float>(height_),0,1};gpu_->context()->RSSetViewports(1,&viewport);
}
void Swapchain::clear(const std::array<float,4>& color,float depth){
    for(float value:color)if(!std::isfinite(value)||value<0||value>1)throw std::runtime_error("invalid DX11 clear color");
    if(!std::isfinite(depth)||depth<0||depth>1)throw std::runtime_error("invalid DX11 clear depth");
    bind();gpu_->context()->ClearRenderTargetView(t_.rtv.Get(),color.data());gpu_->context()->ClearDepthStencilView(t_.dsv.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,depth,0);
}
void Swapchain::simulateLossForTest(){gpu_->context()->OMSetRenderTargets(0,nullptr,nullptr);t_=Targets{};gpu_->context()->Flush();lost_=true;}
}
