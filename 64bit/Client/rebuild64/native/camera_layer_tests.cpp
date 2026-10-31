#include "camera_layers.hpp"
#include "camera_layer_d3d9.hpp"
#include <cstring>
#include <iostream>
#include <map>
using namespace df64;
namespace {
struct Window {
    HWND handle=nullptr;
    Window(){WNDCLASSW c{};c.lpfnWndProc=DefWindowProcW;c.hInstance=GetModuleHandleW(nullptr);c.lpszClassName=L"DF64CameraLayerChecks";
        if(!RegisterClassW(&c))throw std::runtime_error("register camera test window");
        handle=CreateWindowW(c.lpszClassName,L"Camera layer checks",WS_OVERLAPPED,0,0,32,32,nullptr,nullptr,c.hInstance,nullptr);
        if(!handle)throw std::runtime_error("create camera test window");}
    ~Window(){if(handle)DestroyWindow(handle);UnregisterClassW(L"DF64CameraLayerChecks",GetModuleHandleW(nullptr));}
};
}
int main()try{
    int checks=0;const auto check=[&](bool value,const char* why){++checks;if(!value)throw std::runtime_error(why);};
    std::map<uint64_t,uint64_t> parents{{2,1},{3,2},{5,4},{6,7},{7,6}};
    const auto parent=[&](uint64_t id)->std::optional<uint64_t>{const auto it=parents.find(id);return it==parents.end()?std::nullopt:std::optional<uint64_t>(it->second);};
    check(cameraLayerContains(1,{1},parent),"hands root belongs to its camera layer");
    check(cameraLayerContains(2,{1},parent)&&cameraLayerContains(3,{1},parent),"weapon and nested bone attachments follow hands render list");
    check(!cameraLayerContains(5,{1},parent),"other player's weapon stays in world");
    check(!cameraLayerContains(6,{1},parent),"invalid attachment cycle terminates");
    check(!cameraLayerContains(1,{},parent),"inactive hands root does not retain prior render membership");
    parents.erase(2);check(!cameraLayerContains(3,{1},parent),"detached weapon leaves first-person list");
    std::array<float,16> world{1,0,0,0,0,1,0,0,0,0,20.f/19.75f,1,0,0,-.25f*20.f/19.75f,0};
    const auto handProjection=cameraLayerProjection(world,20);
    check(handProjection[0]==world[0]&&handProjection[5]==world[5]&&handProjection[11]==world[11],"hands keep original FOV/aspect/perspective convention");
    check(handProjection[10]!=world[10]&&handProjection[14]!=world[14],"hands use distinct near-plane depth mapping");
    bool rejected=false;try{(void)cameraLayerProjection(world,.001f);}catch(const std::exception&){rejected=true;}check(rejected,"invalid hand projection rejected");
    Window window;ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));check(bool(api),"D3D9 available");
    D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.handle;
    pp.BackBufferWidth=32;pp.BackBufferHeight=32;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
    ComPtr<IDirect3DDevice9> device;graphicsCheck(api->CreateDevice(0,D3DDEVTYPE_HAL,window.handle,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"camera oracle device");
    constexpr UINT size=64;ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"camera target");
    graphicsCheck(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"camera depth");
    graphicsCheck(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"camera readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"camera bind target");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"camera bind depth");
    D3DVIEWPORT9 viewport{0,0,size,size,0,1};graphicsCheck(device->SetViewport(&viewport),"camera viewport");
    std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};D3DMATRIX transform{};std::memcpy(&transform,identity.data(),sizeof(transform));
    graphicsCheck(device->SetTransform(D3DTS_WORLD,&transform),"camera world");graphicsCheck(device->SetTransform(D3DTS_VIEW,&transform),"camera view");
    graphicsCheck(device->SetVertexShader(nullptr),"camera fixed vertex");graphicsCheck(device->SetPixelShader(nullptr),"camera fixed pixel");
    graphicsCheck(device->SetFVF(D3DFVF_XYZ|D3DFVF_DIFFUSE),"camera fvf");
    graphicsCheck(device->SetRenderState(D3DRS_LIGHTING,FALSE),"camera unlit");graphicsCheck(device->SetRenderState(D3DRS_CULLMODE,D3DCULL_NONE),"camera cull");
    graphicsCheck(device->SetRenderState(D3DRS_ZENABLE,TRUE),"camera depth enable");graphicsCheck(device->SetRenderState(D3DRS_ZWRITEENABLE,TRUE),"camera depth write");
    graphicsCheck(device->SetRenderState(D3DRS_ZFUNC,D3DCMP_LESSEQUAL),"camera depth function");
    graphicsCheck(device->SetRenderState(D3DRS_STENCILENABLE,TRUE),"camera stencil enable");graphicsCheck(device->SetRenderState(D3DRS_STENCILFUNC,D3DCMP_EQUAL),"camera stencil function");
    graphicsCheck(device->SetRenderState(D3DRS_STENCILPASS,D3DSTENCILOP_KEEP),"camera stencil keep");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1),"camera colour operation");
    graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLORARG1,D3DTA_DIFFUSE),"camera colour source");
    struct Vertex{float x,y,z;DWORD colour;};const Vertex vertices[]{{-.005f,-.005f,.02f,0xffff0000},{-.005f,.005f,.02f,0xffff0000},{.005f,-.005f,.02f,0xffff0000},{.005f,.005f,.02f,0xffff0000}};
    for(int mode=0;mode<4;++mode){
        // Depth zero models a world occluder. Stencil7 and background colour must
        // survive production beginCameraLayer; only the depth buffer is cleared.
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,0xff102030,0,7),"camera baseline clear");
        graphicsCheck(device->BeginScene(),"camera scene begin");
        graphicsCheck(device->SetRenderState(D3DRS_STENCILREF,mode==3?0:7),"camera stencil reference");
        const auto& projection=mode==1?world:handProjection;std::memcpy(&transform,projection.data(),sizeof(transform));
        graphicsCheck(device->SetTransform(D3DTS_PROJECTION,&transform),"camera projection");
        if(mode!=0)beginCameraLayer(device.Get());
        graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,vertices,sizeof(Vertex)),"camera near geometry");
        graphicsCheck(device->EndScene(),"camera scene end");
        graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"camera copy pixels");
        D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"camera lock pixels");size_t red=0,unchanged=0;
        for(size_t y=0;y<size;++y)for(size_t x=0;x<size;++x){DWORD pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);if((pixel&0xffffff)==0xff0000)++red;if((pixel&0xffffff)==0x102030)++unchanged;}
        graphicsCheck(readback->UnlockRect(),"camera unlock pixels");
        check(mode==2?(red>=200&&red<1000):(red==0),"near hands require both original depth clear and original near-plane; stencil is preserved");
        check(red+unchanged==size*size,"first-person pass preserves existing scene colour outside its geometry");
        DWORD value=0;graphicsCheck(device->GetRenderState(D3DRS_STENCILENABLE,&value),"camera get stencil");check(value==TRUE,"depth clear does not modify render state");
    }
    std::cout<<checks<<" first-person layer checks passed (ancestry, clipping, world occlusion, colour/stencil preservation)\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
