#include "spherical_light_d3d9.hpp"
#include "environment_registry.hpp"

#include "asset_io.hpp"
#include <iostream>
#include <limits>
#include "df64_paths.hpp"
using namespace df64;
int main(){try{
    struct Window {HWND h=CreateWindowW(L"STATIC",L"DF64 original sphere light validation",WS_OVERLAPPED,0,0,64,64,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);~Window(){if(h)DestroyWindow(h);}} window;
    if(!window.h)throw std::runtime_error("hidden window failed");
    ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 missing");
    D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.h;pp.BackBufferWidth=64;pp.BackBufferHeight=64;
    pp.EnableAutoDepthStencil=TRUE;pp.AutoDepthStencilFormat=D3DFMT_D24S8;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
    ComPtr<IDirect3DDevice9> device;graphicsCheck(api->CreateDevice(0,D3DDEVTYPE_HAL,window.h,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"particle test device");
    ComPtr<IDirect3DTexture9> target;ComPtr<IDirect3DSurface9> surface,readback;
    graphicsCheck(device->CreateTexture(64,64,1,D3DUSAGE_RENDERTARGET,D3DFMT_A8R8G8B8,D3DPOOL_DEFAULT,&target,nullptr),"particle test target");
    graphicsCheck(target->GetSurfaceLevel(0,&surface),"particle test surface");graphicsCheck(device->SetRenderTarget(0,surface.Get()),"particle test bind");
    graphicsCheck(device->CreateOffscreenPlainSurface(64,64,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"particle readback");
    for(DWORD slot=0;slot<4;++slot){device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR);device->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR);}
    ResourceCatalog catalog(readAsset(df64path::port()/L"out/assets/archive_index.raw"));
    lights::Spheres spheres;int checks=0;auto check=[&](bool value,const char* message){++checks;if(!value)throw std::runtime_error(message);};
    mw::px::P94_iny q;q.LightGUID=1;q.iZS=1;q.Sk=true;q.InnerOn=true;q.OuterOn=false;q.InnerRadius=.8f;q.InnerIntensity=1;q.Position=mw::Vec3{0,0,.5f};q.InnerColor=mw::ColorRGBA{1,.2f,.5f,1};q.TextureName="particle_explosion_07_f01.dds";
    uint64_t assigned=0;const auto allocate=[](uint64_t){return uint64_t(20);};
    check(spheres.request(q,allocate,assigned)==0&&assigned==1,"spherical create");check(spheres.request(q,allocate,assigned)==-1,"duplicate light rejected");
    q.iZS=0x40;q.InnerIntensity=.25f;check(spheres.request(q,allocate,assigned)==0&&spheres.all().at(1).innerIntensity==.25f,"intensity update");
    q.iZS=0x20;q.OuterRadius=std::numeric_limits<float>::quiet_NaN();check(spheres.request(q,allocate,assigned)==0&&spheres.all().at(1).outerRadius==0,"original ignores nonfinite outer-radius modify");
    q.iZS=0x10;q.InnerRadius=std::numeric_limits<float>::quiet_NaN();check(spheres.request(q,allocate,assigned)==-1&&spheres.all().at(1).innerRadius==.8f,"invalid update is atomic");
    lights::SphereRenderer renderer(device.Get(),catalog);std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    std::string previous;
    for(int step=0;step<2;++step){
        q.iZS=0x40;q.InnerIntensity=step?.75f:.25f;spheres.request(q,allocate,assigned);
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"sphere clear");graphicsCheck(device->BeginScene(),"sphere test begin");const auto stats=renderer.draw(spheres,identity,identity);graphicsCheck(device->EndScene(),"sphere test end");
        if(stats.failed){for(const auto& x:stats.reasons)std::cerr<<x.first<<'\n';}check(stats.innerDrawn==1&&stats.failed==0,"original inner sphere draw");
        graphicsCheck(device->GetRenderTargetData(surface.Get(),readback.Get()),"sphere readback");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"sphere lock");Bytes pixels(64*64*4);size_t changed=0;
        for(size_t y=0;y<64;++y)for(size_t x=0;x<64;++x){uint32_t pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);std::memcpy(pixels.data()+(y*64+x)*4,&pixel,4);if((pixel&0xffffff)!=0x102030)++changed;}readback->UnlockRect();check(changed>10,"sphere meaningful pixels");
        std::ofstream capture(std::filesystem::path(df64path::port()/L"reports/overnight")/("sphere_"+std::to_string(step)+".bgra"),std::ios::binary);capture.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size())); const auto hash=sha256(pixels);if(step)check(hash!=previous,"authored intensity changes pixels");previous=hash;std::cout<<"sphere intensity="<<q.InnerIntensity<<" changed_pixels="<<changed<<" sha256="<<hash<<'\n';
    }
    q.iZS=4;q.Sk=false;spheres.request(q,allocate,assigned);check(!spheres.all().at(1).on,"on/off modify");q.iZS=2;check(spheres.request(q,allocate,assigned)==0&&spheres.all().empty(),"light delete");check(spheres.request(q,allocate,assigned)==-1,"missing light delete");
    q.iZS=1;q.V=true;q.InnerRadius=1;q.OuterRadius=0;q.InnerIntensity=1;q.Sk=true;check(spheres.request(q,allocate,assigned)==0&&assigned==20,"assigned light GUID returned");
    check(lights::Spheres::receiptGuid(1,0,20)==20&&lights::Spheres::receiptGuid(2,0,20)==~uint64_t(0)&&lights::Spheres::receiptGuid(1,-1,20)==~uint64_t(0),"original light receipt GUID set only by successful create");
    renderer.lost();graphicsCheck(device->BeginScene(),"sphere after release begin");const auto restored=renderer.draw(spheres,identity,identity);graphicsCheck(device->EndScene(),"sphere after release end");check(restored.innerDrawn==1&&restored.failed==0,"sphere resources recreate after release");q.LightGUID=20;q.iZS=0x400|0x800|0x20;q.OuterOn=true;q.InnerOn=false;q.OuterRadius=.3f;check(spheres.request(q,allocate,assigned)==0,"outer-only light configuration");
    render::LightPalette palette;palette.color0={.8f,.2f,.1f,1};std::string firstOuter;
    for(int step=0;step<3;++step){
        if(step==2){q.LightGUID=21;q.V=false;q.iZS=1;check(spheres.request(q,allocate,assigned)==0,"second overlapping palette light");}
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,0xff102030,step==1?.95f:.5f,0),"outer scene plane depth");graphicsCheck(device->BeginScene(),"outer test begin");const auto stats=renderer.draw(spheres,identity,identity,&palette,0);graphicsCheck(device->EndScene(),"outer test end");if(stats.failed)for(const auto& x:stats.reasons)std::cerr<<x.first<<'\n';check(stats.outerDrawn==(step==2?2u:1u)&&stats.failed==0&&stats.innerDrawn==0,"original outer volume and composite draw");
        graphicsCheck(device->GetRenderTargetData(surface.Get(),readback.Get()),"outer readback");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"outer lock");Bytes pixels(64*64*4);size_t changed=0;
        for(size_t y=0;y<64;++y)for(size_t x=0;x<64;++x){uint32_t pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);std::memcpy(pixels.data()+(y*64+x)*4,&pixel,4);if((pixel&0xffffff)!=0x102030)++changed;}readback->UnlockRect();
        check(step==1?changed==0:(changed>20&&changed<1024),"outer light affects only geometry within its volume");const auto hash=sha256(pixels);if(step==0)firstOuter=hash;if(step==2)check(hash==firstOuter,"overlapping same-palette lights composite their union once");
        std::ofstream capture(std::filesystem::path(df64path::port()/L"reports/overnight")/("sphere_outer_"+std::to_string(step)+".bgra"),std::ios::binary);capture.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size()));std::cout<<"outer plane step="<<step<<" changed_pixels="<<changed<<" sha256="<<hash<<'\n';
    }
    std::cout<<checks<<" spherical light checks passed (original inner shader and outer stencil palette fallback; live parity pending)\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
