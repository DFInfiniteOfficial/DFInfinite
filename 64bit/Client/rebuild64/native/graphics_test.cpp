#include "graphics.hpp"
#include "asset_io.hpp"
#include "shader_validation.hpp"
#include <iostream>
#include "df64_paths.hpp"
namespace df64 {void testPortableResourceConsumer(render::ResourceUploader& uploader);}
namespace df64 {void testDrawCommands(IDirect3DDevice9* device);}
namespace df64 {void testOriginalEffects(IDirect3DDevice9* device);}
namespace df64 {void testOriginalMesh(IDirect3DDevice9* device,bool terrainFixture);}
namespace df64 {void renderWorldTerrain(IDirect3DDevice9* device,bool region=false,uint32_t frames=1,HWND viewer=nullptr,bool boundedViewer=false);}
namespace df64 {void renderActorFixture(IDirect3DDevice9*);void testWorldTransforms();void testActorReferencePose();}

namespace {
struct HiddenWindow {
    HWND handle=nullptr;
    HiddenWindow() {
        WNDCLASSW cls{};cls.lpfnWndProc=DefWindowProcW;cls.hInstance=GetModuleHandleW(nullptr);cls.lpszClassName=L"DF64OffscreenValidation";
        if(!RegisterClassW(&cls)) throw std::runtime_error("cannot register hidden test window");
        handle=CreateWindowW(cls.lpszClassName,L"x64 graphics validation",WS_OVERLAPPED,0,0,32,32,nullptr,nullptr,cls.hInstance,nullptr);
        if(!handle) throw std::runtime_error("cannot create hidden test window");
    }
    ~HiddenWindow(){if(handle)DestroyWindow(handle);UnregisterClassW(L"DF64OffscreenValidation",GetModuleHandleW(nullptr));}
};
void pixelTest(IDirect3DDevice9* device) {
    using namespace df64;
    Texture t;t.width=2;t.height=2;t.mips=1;t.format=21;
    TextureSurface s;s.width=2;s.height=2;s.rowBytes=8;s.rows=2;
    for(auto color:{0xffff0000u,0xff00ff00u,0xff0000ffu,0xffffffffu}) append32(s.data,color);
    t.surfaces.push_back(s);auto texture=uploadTexture(device,t);
    ComPtr<IDirect3DSurface9> target,readback;
    graphicsCheck(device->CreateRenderTarget(32,32,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"Create render target");
    graphicsCheck(device->CreateOffscreenPlainSurface(32,32,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"Create readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"Set render target");
    D3DVIEWPORT9 viewport{0,0,32,32,0,1};graphicsCheck(device->SetViewport(&viewport),"Set viewport");
    graphicsCheck(device->SetRenderState(D3DRS_LIGHTING,FALSE),"Disable lighting");
    graphicsCheck(device->SetRenderState(D3DRS_ZENABLE,FALSE),"Disable depth");
    graphicsCheck(device->SetRenderState(D3DRS_CULLMODE,D3DCULL_NONE),"Disable culling");
    graphicsCheck(device->SetRenderState(D3DRS_ALPHABLENDENABLE,FALSE),"Disable blending");
    graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"Disable sRGB write");
    graphicsCheck(device->SetTexture(0,texture.base()),"Set texture");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1),"Set color operation");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLORARG1,D3DTA_TEXTURE),"Set color argument");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAOP,D3DTOP_SELECTARG1),"Set alpha operation");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAARG1,D3DTA_TEXTURE),"Set alpha argument");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_MINFILTER,D3DTEXF_POINT),"Set min filter");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_MAGFILTER,D3DTEXF_POINT),"Set mag filter");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_MIPFILTER,D3DTEXF_NONE),"Set mip filter");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_ADDRESSU,D3DTADDRESS_CLAMP),"Clamp U");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_ADDRESSV,D3DTADDRESS_CLAMP),"Clamp V");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_SRGBTEXTURE,FALSE),"Disable sRGB sample");
    struct Vertex {float x,y,z,rhw,u,v;};
    const Vertex quad[]={{-0.5f,-0.5f,0,1,0,0},{31.5f,-0.5f,0,1,1,0},{-0.5f,31.5f,0,1,0,1},{31.5f,31.5f,0,1,1,1}};
    graphicsCheck(device->SetFVF(D3DFVF_XYZRHW|D3DFVF_TEX1),"Set quad layout");
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET,0,1,0),"Clear");
    graphicsCheck(device->BeginScene(),"Begin scene");
    graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,quad,sizeof(Vertex)),"Draw offscreen quad");
    graphicsCheck(device->EndScene(),"End scene");
    graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"Read rendered pixels");
    D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"Lock pixel readback");
    const uint32_t expected[]={0xffff0000,0xff00ff00,0xff0000ff,0xffffffff};size_t mismatches=0;
    for(unsigned y=0;y<32;++y) for(unsigned x=0;x<32;++x) {
        uint32_t pixel;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+size_t(y)*lock.Pitch+x*4,4);
        if(pixel!=expected[(y/16)*2+x/16]) ++mismatches;
    }
    graphicsCheck(readback->UnlockRect(),"Unlock pixels");
    graphicsCheck(device->SetTexture(0,nullptr),"Release texture binding");
    if(mismatches) throw std::runtime_error("offscreen pixel mismatch count="+std::to_string(mismatches));
    std::cout<<"PASS 1024 exact offscreen pixels (D3D9 point-sampling and half-texel coordinates)\n";
}
}
int main(int argc,char** argv) {
    try {
        using namespace df64;HiddenWindow window;ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));
        if(!api) throw std::runtime_error("Direct3D9 unavailable");
        D3DADAPTER_IDENTIFIER9 adapter{};graphicsCheck(api->GetAdapterIdentifier(D3DADAPTER_DEFAULT,0,&adapter),"Get adapter");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.handle;
        pp.BackBufferWidth=32;pp.BackBufferHeight=32;pp.BackBufferFormat=D3DFMT_UNKNOWN;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
        ComPtr<IDirect3DDevice9> device;
        graphicsCheck(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window.handle,D3DCREATE_SOFTWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"Create x64 D3D9 device");
        std::cout<<sizeof(void*)*8<<"-bit D3D9 adapter: "<<adapter.Description<<"\n";
        const std::filesystem::path root=df64path::data();
        for(const auto* name:{L"mesh/a05_stairs_01.sfm",L"mesh/sfa/goblin_scout.sfam"}) {
            auto mesh=readStaticMesh(readAsset(root/name));auto gpu=uploadMesh(device.Get(),mesh);verifyMeshUpload(gpu,mesh);
            std::cout<<"PASS original vertex/index upload: "<<std::filesystem::path(name).string()<<"\n";
        }
        for(const auto* name:{L"texture/env_map.dds",L"texture/skin_diff_map.dds",L"texture/straws_swamp_02.dds"}) {
            auto texture=readTexture(readAsset(root/name));auto gpu=uploadTexture(device.Get(),texture);verifyTextureUpload(gpu,texture);
            std::cout<<"PASS original texture/mipmap upload: "<<std::filesystem::path(name).string()<<"\n";
        }
        pixelTest(device.Get());
        testWorldTransforms();testActorReferencePose();
        testDrawCommands(device.Get());
        testOriginalEffects(device.Get());
        if(argc==2 && std::string(argv[1])=="--actor-frames")renderActorFixture(device.Get());
        if(argc==2 && std::string(argv[1])=="--original-mesh")testOriginalMesh(device.Get(),false);
        if(argc==2 && std::string(argv[1])=="--original-terrain")testOriginalMesh(device.Get(),true);
        if(argc==2 && std::string(argv[1])=="--world-terrain")renderWorldTerrain(device.Get());
        if(argc==2 && std::string(argv[1])=="--region-s18")renderWorldTerrain(device.Get(),true);
        if(argc==2 && std::string(argv[1])=="--region-frames")renderWorldTerrain(device.Get(),true,3);
        auto uploader=createD3D9Uploader(device.Get());
        testPortableResourceConsumer(*uploader);
        std::cout<<"PASS platform-independent resource consumer on D3D9 backend\n";
        if(argc==2 && std::string(argv[1])=="--shaders") validateOriginalShaders(device.Get());
        if(argc==2 && std::string(argv[1])=="--shaders-legacy") validateOriginalShaders(device.Get(),true);
        std::cout<<"PASS graphics foundation and utility draws; original scene equivalence remains unverified\n";return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
}
