#include "legacy_tracer_d3d9.hpp"
#include "asset_io.hpp"
#include "proxy_structs.gen.hpp"
#include <cstring>
#include <iostream>
#include "df64_paths.hpp"
using namespace df64;using namespace df64::tracers;using namespace df64::mw;
namespace {
struct Window{HWND handle=nullptr;Window(){WNDCLASSW c{};c.lpfnWndProc=DefWindowProcW;c.hInstance=GetModuleHandleW(nullptr);c.lpszClassName=L"DF64OriginalTracerChecks";if(!RegisterClassW(&c))throw std::runtime_error("tracer window class");handle=CreateWindowW(c.lpszClassName,L"Original tracer checks",WS_OVERLAPPED,0,0,32,32,nullptr,nullptr,c.hInstance,nullptr);if(!handle)throw std::runtime_error("tracer window");}~Window(){if(handle)DestroyWindow(handle);UnregisterClassW(L"DF64OriginalTracerChecks",GetModuleHandleW(nullptr));}};
}
int main()try{
    int checks=0;auto check=[&](bool v,const char* why){++checks;if(!v)throw std::runtime_error(why);};
    Window window;ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));check(bool(api),"D3D9 available");
    D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.BackBufferWidth=32;pp.BackBufferHeight=32;pp.hDeviceWindow=window.handle;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
    ComPtr<IDirect3DDevice9> device;graphicsCheck(api->CreateDevice(0,D3DDEVTYPE_HAL,window.handle,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"tracer device");
    constexpr UINT size=64;ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"tracer target");graphicsCheck(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"tracer depth");
    graphicsCheck(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"tracer staging");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"tracer bind target");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"tracer bind depth");D3DVIEWPORT9 viewport{0,0,size,size,0,1};graphicsCheck(device->SetViewport(&viewport),"tracer viewport");
    ComPtr<IDirect3DVertexBuffer9> priorStream;graphicsCheck(device->CreateVertexBuffer(64,0,0,D3DPOOL_MANAGED,&priorStream,nullptr),"tracer prior stream");
    const auto sources=loadOriginalShaderSources();ShaderDefinitions shaders(readAsset(df64path::port()/L"out/assets/shader_definitions.bin"));const auto* shader=shaders.find("shadertracer.xml");check(shader&&shader->effect()=="tracershader.teq","original authored tracer shader selected");
    Renderer renderer(device.Get(),sources,*shader);System system({[](uint64_t id)->std::optional<Anchor>{if(id!=20)return std::nullopt;return Anchor{};},{}});
    px::P295_coi q;q.RelationGUID=10;q.amv=20;q.dRw=1;q.Enabled=true;q.MaxNumberOfTracePoints=8;q.Scale=1;
    q.FirstPoint=Vec3{0,.25f,0};q.SecondPoint=Vec3{0,-.25f,0};q.TracerColorStart=ColorRGBA{1,0,0,1};q.TracerColorEnd=ColorRGBA{1,0,0,1};q.UpperTransparencyStart=q.LowerTransparencyStart=1;
    uint64_t assigned=0;check(system.request(*q.to(),assigned)==0,"GPU fixture goes through original typed tracer request");
    system.capture(20,{{-.5f,0,.5f},{0,0,0,1}});system.capture(20,{{.5f,0,.5f},{0,0,0,1}});
    render::EnvironmentLighting lighting;lighting.present=render::env_present::fog;lighting.fogParams={0,100,0,100};
    const std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    const auto render=[&](bool shown,float z){
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0x5a101018,z,0),"tracer clear");
        graphicsCheck(device->SetRenderState(D3DRS_CULLMODE,D3DCULL_CW),"tracer prior cull");graphicsCheck(device->SetRenderState(D3DRS_ZWRITEENABLE,TRUE),"tracer prior depth write");
        graphicsCheck(device->SetRenderState(D3DRS_COLORWRITEENABLE,15),"tracer prior colour write");graphicsCheck(device->SetRenderState(D3DRS_FOGENABLE,FALSE),"tracer prior fog");
        graphicsCheck(device->SetFVF(D3DFVF_XYZ|D3DFVF_TEX1),"tracer prior layout");graphicsCheck(device->SetStreamSource(0,priorStream.Get(),0,16),"tracer prior stream bind");
        graphicsCheck(device->BeginScene(),"tracer scene begin");const auto stats=renderer.draw(system,1,0,{0,0,0,1},identity,lighting,[&](uint64_t id){return shown&&id==20;});graphicsCheck(device->EndScene(),"tracer scene end");
        check(stats.drawn==(shown?1u:0u),"original tracer drawing respects scene visibility");
        DWORD state=0;graphicsCheck(device->GetRenderState(D3DRS_CULLMODE,&state),"tracer cull state");check(state==D3DCULL_CW,"tracer restores culling");
        graphicsCheck(device->GetRenderState(D3DRS_ZWRITEENABLE,&state),"tracer depth state");check(state==TRUE,"tracer restores depth writes");
        graphicsCheck(device->GetRenderState(D3DRS_COLORWRITEENABLE,&state),"tracer write state");check(state==15,"tracer restores RGBA write mask");
        ComPtr<IDirect3DVertexBuffer9> stream;UINT offset=0,stride=0;graphicsCheck(device->GetStreamSource(0,&stream,&offset,&stride),"tracer stream state");check(stream.Get()==priorStream.Get()&&offset==0&&stride==16,"tracer restores stream cleared by DrawPrimitiveUP");
        graphicsCheck(device->GetFVF(&state),"tracer layout state");check(state==(D3DFVF_XYZ|D3DFVF_TEX1),"tracer restores vertex layout");
        graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"tracer copy pixels");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"tracer lock pixels");Bytes pixels(size*size*4);size_t red=0;bool alpha=true;
        for(size_t y=0;y<size;++y)for(size_t x=0;x<size;++x){uint32_t pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);std::memcpy(pixels.data()+(y*size+x)*4,&pixel,4);if((pixel&0xffffff)==0xff0000)++red;if((pixel>>24)!=0x5a)alpha=false;}
        graphicsCheck(readback->UnlockRect(),"tracer unlock pixels");check(alpha,"original tracer RGB-only pass preserves render-target alpha");
        check(shown&&z>.5f?red>=400:red==0,"original tracer strip produces meaningful visible pixels and respects world depth");return pixels;
    };
    (void)render(false,1);const auto original=render(true,1);(void)render(true,.1f);renderer.lost();check(render(true,1)==original,"effect recreation preserves original tracer pixels and CPU history");
    std::cout<<checks<<" original tracer GPU/state checks passed\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
