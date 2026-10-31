#include "region_objects.hpp"
#include "prop_shader_bounds.hpp"
#include "material_resolution.hpp"
#include "asset_io.hpp"
#include <iostream>
#include <set>
#include "df64_paths.hpp"
using namespace df64;
namespace {
struct Window {HWND h=nullptr;Window(){WNDCLASSW c{};c.lpfnWndProc=DefWindowProcW;c.hInstance=GetModuleHandleW(nullptr);c.lpszClassName=L"DF64PropBoundsOracle";if(!RegisterClassW(&c))throw std::runtime_error("register oracle window");h=CreateWindowW(c.lpszClassName,L"Prop bounds oracle",WS_OVERLAPPED,0,0,32,32,nullptr,nullptr,c.hInstance,nullptr);if(!h)throw std::runtime_error("create oracle window");}~Window(){if(h)DestroyWindow(h);UnregisterClassW(L"DF64PropBoundsOracle",GetModuleHandleW(nullptr));}};
void require(bool ok,const char* message){if(!ok)throw std::runtime_error(message);}
}
int main(){try{
    Window window;ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));require(bool(api),"D3D9 unavailable");
    D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.h;pp.BackBufferWidth=32;pp.BackBufferHeight=32;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
    ComPtr<IDirect3DDevice9> device;graphicsCheck(api->CreateDevice(0,D3DDEVTYPE_HAL,window.h,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"create bounds oracle device");
    constexpr UINT width=256,height=256;ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(width,height,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"oracle target");graphicsCheck(device->CreateDepthStencilSurface(width,height,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"oracle depth");graphicsCheck(device->CreateOffscreenPlainSurface(width,height,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"oracle readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"oracle bind target");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"oracle bind depth");D3DVIEWPORT9 viewport{0,0,width,height,0,1};graphicsCheck(device->SetViewport(&viewport),"oracle viewport");
    const std::filesystem::path root=df64path::data(),port=df64path::port();
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
    render::EnvironmentLighting lighting;lighting.present|=render::env_present::wind;lighting.windDirection={.9f,.1f,-.3f};lighting.windParams={.2f,.3f,.1f,.8f};
    const std::set<std::string> wanted{"treepineshader.teq","treepineshadervp.teq","defaultshader_a_cw.teq","water_coast.teq","water_mud.teq"};std::set<std::string> tested;size_t exactPixels=0,removed=0;
    for(const auto& pair:bindings.entries()){
        const auto& binding=pair.second;if(!std::filesystem::is_regular_file(root/L"mesh"/binding.mesh))continue;
        const auto* shader=binding.globalEnabled?shaders.find(binding.globalShader):binding.subsets.empty()?nullptr:shaders.find(binding.subsets.front().shader);
        if(!shader)continue;const auto file=ResourceCatalog::normalizeName(shader->effect());if(!wanted.count(file)||tested.count(file))continue;
        const auto mesh=readStaticMesh(readAsset(root/L"mesh"/binding.mesh));if(mesh.animated || mesh.positions.empty())continue;
        bool same=true;for(size_t i=0;i<mesh.materials.size();++i){const auto range=meshSubsetRange(mesh,i);const auto* actual=authoredSubsetShader(binding,range.attribute,shaders);if(!actual || ResourceCatalog::normalizeName(actual->effect())!=file)same=false;}if(!same)continue;
        std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto& p:mesh.positions)for(size_t a=0;a<3;++a){box[a]=std::min(box[a],p[a]);box[a+3]=std::max(box[a+3],p[a]);}
        const float extent=std::max({box[3]-box[0],box[5]-box[2],1.f})*1.8f;
        const float yExtent=std::max(box[4]-box[1],1.f)+10.f;
        std::array<float,16> view{};view[0]=view[9]=2.f/extent;view[6]=-.8f/yExtent;view[14]=.1f+(box[4]+5.f)*.8f/yExtent;view[15]=1;
        Level level;for(const float shift:{-4.f,-.55f,0.f,.55f,4.f}){LevelObject o;o.guid=static_cast<uint32_t>(level.objects.size()+1);o.typeId=binding.typeId;o.position={shift*extent-(box[0]+box[3])*.5f,0,-(box[2]+box[5])*.5f};o.rotation={0,.17f,0};level.objects.push_back(o);}
        RegionRendererOptions options;options.tolerant=true;options.gapLog=port/L"reports/overnight/shader_bounds_gpu_gaps.jsonl";RegionRenderer renderer(device.Get(),bindings,shaders,catalog,options);
        const auto render=[&](RegionRenderer& source,const Level& objects,const std::array<float,16>& vp,bool streaming,float time,RegionDrawStats& stats){
            graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,0xff102030,1,0),"oracle clear");graphicsCheck(device->BeginScene(),"oracle begin");stats=source.draw(objects,vp,time,.016f,streaming,lighting);graphicsCheck(device->EndScene(),"oracle end");graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"oracle read pixels");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"oracle lock");Bytes pixels(size_t(width)*height*4);for(size_t y=0;y<height;++y)std::memcpy(pixels.data()+y*width*4,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,width*4);graphicsCheck(readback->UnlockRect(),"oracle unlock");return pixels;
        };
        for(const float time:{0.f,1.7f,19.3f}){
            RegionDrawStats all{},culled{};const auto before=render(renderer,level,view,false,time,all);const auto after=render(renderer,level,view,true,time,culled);
            require(all.instances==5 && !all.unsupportedSubsets,"oracle material/mesh must render all five instances");require(before==after,"culled original shader pixel mismatch");require(culled.instances<all.instances,"oracle failed to omit offscreen instances");
            size_t colored=0;for(size_t i=0;i<before.size();i+=4){uint32_t pixel=0;std::memcpy(&pixel,before.data()+i,4);if(pixel!=0xff102030)++colored;}require(colored>16,"oracle must contain visible original mesh pixels");exactPixels+=size_t(width)*height;removed+=all.instances-culled.instances;
        }
        Level one;one.objects.push_back(level.objects[2]);auto offView=view;offView[12]=100.f;
        for(int mode=0;mode<3;++mode){
            auto cacheOptions=options;cacheOptions.retainWithinBudget=mode!=0;cacheOptions.gpuByteBudget=mode==2?1:512ull<<20;
            RegionRenderer cache(device.Get(),bindings,shaders,catalog,cacheOptions);RegionDrawStats initial{},hidden{},returned{};
            const auto first=render(cache,one,view,true,2.f,initial);require(initial.instances==1 && initial.meshUploads>0,"cache fixture must begin with a real uploaded mesh");
            size_t budgetEvictions=0;for(int frame=0;frame<4;++frame){(void)render(cache,one,offView,true,2.f,hidden);require(hidden.instances==0,"cache look-away must draw no object");budgetEvictions+=hidden.budgetEvictions;}
            const auto last=render(cache,one,view,true,2.f,returned);require(first==last && returned.instances==1,"cache turn-back changed original pixels");exactPixels+=size_t(width)*height;
            if(mode==1)require(returned.meshUploads==0 && returned.textureUploads==0 && hidden.meshEvictions==0,"warm cache unexpectedly reuploaded or expired");
            else require(returned.meshUploads>0 && returned.textureUploads>0,"cold/pressure positive control must reupload");
            if(mode==2)require(budgetEvictions>0 && hidden.meshBytes+hidden.textureBytes<=1,"warm cache failed to enforce unused-resource byte budget");
        }
        tested.insert(file);std::cout<<"PASS unchanged "<<file<<" type="<<binding.typeId<<" mesh="<<binding.mesh<<" three exact culled/unculled frames\n";
        if(tested==wanted)break;
    }
    require(tested==wanted,"not every target shader family found");std::cout<<"PASS "<<exactPixels<<" exact pixels; "<<removed<<" offscreen instance submissions removed; cold/warm/budget-pressure turn-back parity; original shaders, textures and meshes unchanged\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
