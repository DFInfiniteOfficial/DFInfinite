// audit3 L3-03 offline test: DF64_TEST_DX11_FAIL=1 makes createRenderBackend(DX11) fail like a GPU without FL 11_0;
// the fallback helper used by ClientEngineModule::init (render_fallback.hpp) must then hand back a working D3D9 backend
// on the same window. Hidden window (never shown, no focus change), no game, no assets.
#include "world_renderer_d3d9.hpp"
#include "render_fallback.hpp"
#include <iostream>
#include <string>
using namespace df64::mw;
int main(){
    WNDCLASSW cls{};cls.lpfnWndProc=DefWindowProcW;cls.hInstance=GetModuleHandleW(nullptr);cls.lpszClassName=L"DF64RenderFallbackTest";RegisterClassW(&cls);
    HWND window=CreateWindowExW(0,cls.lpszClassName,L"",WS_OVERLAPPED|WS_CAPTION|WS_SYSMENU|WS_MINIMIZEBOX,0,0,320,240,nullptr,nullptr,cls.hInstance,nullptr);   // not WS_VISIBLE
    if(!window){std::cout<<"FAIL hidden window\n";return 2;}
    int failures=0;auto check=[&](bool ok,const char* what){std::cout<<(ok?"PASS ":"FAIL ")<<what<<"\n";if(!ok)++failures;};
    SetEnvironmentVariableW(L"DF64_TEST_DX11_FAIL",L"1");
    RenderBackendKind kind=RenderBackendKind::DX11;std::string logged;int attempts=0;
    try{
        auto backend=createWithD3D9Fallback(kind,RenderBackendKind::DX11,RenderBackendKind::D3D9,
            [&](RenderBackendKind k){++attempts;return createRenderBackend(k,RenderBackendCreateInfo{window,320,240,false,-1,1});},
            [&](const std::string& why){logged=why;});
        check(attempts==2,"dx11 attempted once, then d3d9");
        check(logged.find("DF64_TEST_DX11_FAIL")!=std::string::npos,"the simulated dx11 failure is logged");
        check(kind==RenderBackendKind::D3D9,"kind reports d3d9");
        check(backend&&backend->d3d9()&&backend->d3d9()->device,"a working d3d9 backend (device) on the same window");
        check(backend&&!backend->lost(),"the fallback device is not lost");
    }catch(const std::exception& e){std::cout<<"FAIL exception: "<<e.what()<<"\n";++failures;}
    SetEnvironmentVariableW(L"DF64_TEST_DX11_FAIL",nullptr);
    DestroyWindow(window);
    std::cout<<(failures?"FAILED ":"OK ")<<failures<<"\n";return failures?1:0;
}
