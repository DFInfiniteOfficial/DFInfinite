#include "swapchain.hpp"
#include <chrono>
#include <cstring>
#include <iostream>
#include <memory>
#include <stdexcept>
using namespace df64;
namespace {
LRESULT CALLBACK proc(HWND window,UINT message,WPARAM w,LPARAM l){return DefWindowProcW(window,message,w,l);}
// Created hidden and never shown: no WS_VISIBLE, no ShowWindow, no activation.
HWND hiddenWindow(){
    WNDCLASSW cls{};cls.lpfnWndProc=proc;cls.hInstance=GetModuleHandleW(nullptr);cls.lpszClassName=L"dfdx11_swap_hidden";RegisterClassW(&cls);
    return CreateWindowExW(WS_EX_NOACTIVATE|WS_EX_TOOLWINDOW,cls.lpszClassName,L"swap",WS_OVERLAPPEDWINDOW,0,0,320,240,nullptr,nullptr,cls.hInstance,nullptr);
}
std::vector<uint8_t> readTexture(dx11::Device& gpu,ID3D11Texture2D* source,uint32_t& width,uint32_t& height){
    D3D11_TEXTURE2D_DESC d{};source->GetDesc(&d);d.BindFlags=0;d.MiscFlags=0;d.Usage=D3D11_USAGE_STAGING;d.CPUAccessFlags=D3D11_CPU_ACCESS_READ;width=d.Width;height=d.Height;
    dx11::ComPtr<ID3D11Texture2D> staging;if(FAILED(gpu.device()->CreateTexture2D(&d,nullptr,&staging)))throw std::runtime_error("staging create");
    gpu.context()->CopyResource(staging.Get(),source);D3D11_MAPPED_SUBRESOURCE m{};if(FAILED(gpu.context()->Map(staging.Get(),0,D3D11_MAP_READ,0,&m)))throw std::runtime_error("staging map");
    std::vector<uint8_t> px(static_cast<size_t>(width)*height*4);for(uint32_t y=0;y<height;++y)std::memcpy(px.data()+static_cast<size_t>(y)*width*4,static_cast<const uint8_t*>(m.pData)+static_cast<size_t>(y)*m.RowPitch,static_cast<size_t>(width)*4);
    gpu.context()->Unmap(staging.Get(),0);return px;
}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";size_t checks=0;
 const auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
 auto gpu=std::make_unique<dx11::Device>(warp?dx11::Driver::Warp:dx11::Driver::Hardware);
 HWND window=hiddenWindow();check(window&&!IsWindowVisible(window),"test window created hidden");
 const bool tearingSupported=dx11::Swapchain::tearingSupported(*gpu);
 dx11::Swapchain sc(*gpu,window,64,48,tearingSupported);
 check(sc.width()==64&&sc.height()==48&&!sc.lost(),"swapchain created 64x48");check(sc.tearingEnabled()==tearingSupported,"tearing enabled iff supported");
 // Content check: clear to an exactly representable colour (n/255), copy back buffer BEFORE present, compare every pixel; also verifies dims of back buffer and depth.
 const auto expectFill=[&](dx11::Swapchain& s,dx11::Device& g,std::array<float,4> color,const char* why){
    s.clear(color,0.5f);uint32_t w=0,h=0;const auto px=readTexture(g,s.backBuffer(),w,h);
    const uint8_t e[4]={static_cast<uint8_t>(color[2]*255+0.5f),static_cast<uint8_t>(color[1]*255+0.5f),static_cast<uint8_t>(color[0]*255+0.5f),static_cast<uint8_t>(color[3]*255+0.5f)};
    bool ok=w==s.width()&&h==s.height()&&px.size()==static_cast<size_t>(w)*h*4;for(size_t i=0;ok&&i<px.size();++i)ok=px[i]==e[i%4];check(ok,why);
    D3D11_TEXTURE2D_DESC dd{};s.depthBuffer()->GetDesc(&dd);check(dd.Width==s.width()&&dd.Height==s.height()&&dd.Format==DXGI_FORMAT_D24_UNORM_S8_UINT,"depth/stencil D24S8 matches back buffer");
 };
 size_t okCount=0,occludedCount=0;
 const auto present=[&](dx11::Swapchain& s,uint32_t sync,const char* why){const auto st=s.present(sync);check(st==dx11::PresentStatus::Ok||st==dx11::PresentStatus::Occluded,why);(st==dx11::PresentStatus::Ok?okCount:occludedCount)++;};
 const std::array<float,4> reds{1,0,0,1},greens{0,1,0,1},tint{51.f/255,102.f/255,204.f/255,1};
 for(int i=0;i<4;++i){expectFill(sc,*gpu,i&1?greens:reds,"clear/readback before present");present(sc,1,"clear/present cycle");}
 expectFill(sc,*gpu,tint,"tint readback");present(sc,0,"present immediate");
 // Sync interval 0 vs 1: both must succeed; timing is informational (hidden window may be occluded -> no vsync wait).
 using clock=std::chrono::steady_clock;double ms[2]={};
 for(uint32_t sync=0;sync<2;++sync){const auto t0=clock::now();for(int i=0;i<20;++i){expectFill(sc,*gpu,i&1?greens:reds,"sync cycle content");present(sc,sync,"sync present");}ms[sync]=std::chrono::duration<double,std::milli>(clock::now()-t0).count();}
 bool badSync=false;try{sc.present(5);}catch(const std::runtime_error&){badSync=true;}check(badSync,"sync interval 5 rejected");
 // Resize incl. odd sizes.
 const uint32_t sizes[][2]={{33,17},{1,1},{127,255},{640,360},{7,1023},{64,48}};
 for(const auto& s:sizes){sc.resize(s[0],s[1]);check(sc.width()==s[0]&&sc.height()==s[1],"resize committed");expectFill(sc,*gpu,tint,"post-resize content");present(sc,1,"post-resize present");}
 // Failures are transactional: size, back buffer and depth unchanged, rendering still works.
 const uint32_t badSizes[][2]={{0,10},{10,0},{16385,10},{10,16385},{0xffffffffu,0xffffffffu}};
 ID3D11Texture2D* backBefore=sc.backBuffer();ID3D11Texture2D* depthBefore=sc.depthBuffer();
 for(const auto& s:badSizes){bool threw=false;try{sc.resize(s[0],s[1]);}catch(const std::runtime_error&){threw=true;}
    check(threw&&sc.width()==64&&sc.height()==48&&!sc.lost()&&sc.backBuffer()==backBefore&&sc.depthBuffer()==depthBefore,"invalid resize rejected, state untouched");}
 expectFill(sc,*gpu,reds,"render after rejected resizes");
 sc.failNextResizeForTest();bool threw=false;try{sc.resize(200,100);}catch(const std::runtime_error&){threw=true;}
 check(threw&&sc.width()==64&&sc.height()==48&&!sc.lost(),"injected ResizeBuffers failure rolled back");
 expectFill(sc,*gpu,greens,"render after rolled-back resize");present(sc,1,"present after rolled-back resize");
 sc.resize(200,100);expectFill(sc,*gpu,tint,"resize works after rollback");present(sc,0,"present after recovery");
 // HRESULT classification (real device-removed codes).
 check(dx11::classifyPresent(S_OK)==dx11::PresentStatus::Ok&&dx11::classifyPresent(DXGI_STATUS_OCCLUDED)==dx11::PresentStatus::Occluded,"classify ok/occluded");
 check(dx11::classifyPresent(DXGI_ERROR_DEVICE_REMOVED)==dx11::PresentStatus::DeviceLost&&dx11::classifyPresent(DXGI_ERROR_DEVICE_RESET)==dx11::PresentStatus::DeviceLost,"classify removed/reset");
 bool otherThrows=false;try{dx11::classifyPresent(E_INVALIDARG);}catch(const std::runtime_error&){otherThrows=true;}check(otherThrows,"classify other failure throws");
 // Simulated loss -> present reports lost -> recreate on the same device.
 sc.simulateLossForTest();check(sc.lost()&&sc.present(1)==dx11::PresentStatus::DeviceLost&&!sc.backBuffer(),"simulated loss detected");
 bool resizeLost=false;try{sc.resize(10,10);}catch(const std::runtime_error&){resizeLost=true;}check(resizeLost,"resize refused while lost");
 sc.recreate(*gpu);check(!sc.lost()&&sc.width()==200&&sc.height()==100,"recreated at preserved size");expectFill(sc,*gpu,greens,"render after recreate");present(sc,1,"present after recreate");
 // Loss -> recreate against a brand-new Device (the real removed-device path).
 sc.simulateLossForTest();auto fresh=std::make_unique<dx11::Device>(warp?dx11::Driver::Warp:dx11::Driver::Hardware);
 sc.recreate(*fresh);gpu=std::move(fresh);check(!sc.lost(),"recreated on new device");expectFill(sc,*gpu,reds,"render on new device");present(sc,1,"present on new device");sc.resize(81,45);expectFill(sc,*gpu,tint,"resize on new device");present(sc,0,"present immediate on new device");
 check(!IsWindowVisible(window),"window never became visible");
 std::cout<<"PASS "<<checks<<" DX11 swapchain GPU checks, "<<gpu->adapterName()<<"; presents ok="<<okCount<<" occluded="<<occludedCount
  <<"; 20 cycles sync0="<<ms[0]<<"ms sync1="<<ms[1]<<"ms; tearing "<<(tearingSupported?"supported+enabled":"unsupported")<<"; window hidden\n";
 DestroyWindow(window);return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11 swapchain: "<<error.what()<<"\n";return 1;}}
