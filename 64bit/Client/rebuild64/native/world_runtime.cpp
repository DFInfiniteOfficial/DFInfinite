#include "graphics.hpp"
#include <filesystem>
#include <iostream>
#include "df64_paths.hpp"
namespace df64 {
void renderActorFixture(IDirect3DDevice9* device);
void renderWorldTerrain(IDirect3DDevice9* device,bool region,uint32_t frames,HWND viewer=nullptr,bool boundedViewer=false);
// Offline scene boot: no JVM/game launch, server connection or gameplay simulation.
int runWorldTerrain(bool region,uint32_t frames,bool viewer,bool smoke,bool actor){
    struct Window {
        HWND handle=nullptr;HINSTANCE instance=GetModuleHandleW(nullptr);
        explicit Window(bool visible){WNDCLASSW cls{};cls.lpfnWndProc=DefWindowProcW;cls.hInstance=instance;cls.lpszClassName=L"DF64WorldRuntime";
            if(!RegisterClassW(&cls))throw std::runtime_error("world window class failed");
            handle=CreateWindowW(cls.lpszClassName,L"Darkfall Infinite x64 scene viewer - WASD pan, Q/E zoom, Esc close",WS_OVERLAPPEDWINDOW,CW_USEDEFAULT,CW_USEDEFAULT,1050,1080,nullptr,nullptr,instance,nullptr);
            if(!handle){UnregisterClassW(cls.lpszClassName,instance);throw std::runtime_error("world window failed");}if(visible)ShowWindow(handle,SW_SHOW);}
        ~Window(){if(IsWindow(handle))DestroyWindow(handle);UnregisterClassW(L"DF64WorldRuntime",instance);}
    };
    try{
        const std::filesystem::path port=df64path::port();
        wchar_t executable[32768]{};if(!GetModuleFileNameW(nullptr,executable,32768))throw std::runtime_error("cannot locate executable");
        if(std::filesystem::weakly_canonical(executable).wstring().rfind(port.wstring()+L"\\",0)!=0)throw std::runtime_error("offline scene is restricted to isolated rebuild");
        std::filesystem::create_directories(port/L"reports");std::filesystem::create_directories(port/L"tmp");
        SetEnvironmentVariableW(L"TEMP",(port/L"tmp").c_str());SetEnvironmentVariableW(L"TMP",(port/L"tmp").c_str());
        SetCurrentDirectoryW(port.c_str());
        Window window(viewer&&!smoke);ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 unavailable");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.handle;
        pp.BackBufferWidth=viewer?1024:32;pp.BackBufferHeight=viewer?1024:32;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
        ComPtr<IDirect3DDevice9> device;
        graphicsCheck(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window.handle,D3DCREATE_SOFTWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"offline world device");
        if(actor)renderActorFixture(device.Get());else renderWorldTerrain(device.Get(),region,frames,viewer?window.handle:nullptr,smoke);
        std::cout<<"Offline assembled scene completed. Full materials, actors, environment and gameplay remain incomplete.\n";return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
}
}
