// D3D9 implementation of the render-backend seam (INTEGRATION_SLICE1.md). Moved verbatim from mw_world.cpp
// (GameWorld::Impl::createDevice, frame setup/clear/BeginScene, EndScene/Present/lost latch, drawTerrain, the
// RegionRenderer prop pass): same calls, order, states, error strings, caches and residency rules.
#include "world_renderer_d3d9.hpp"
#include <cmath>
#include "ui2d_backend.hpp"
#include "../region_objects.hpp"
#include "../scene_environment.hpp"
#include "../shader_definitions.hpp"
#include "../terrain_materials.hpp"
#include "../resource_catalog.hpp"
#include "../material_resolution.hpp"
#include "../terrain.hpp"
#include "../render_assets.hpp"
#include "../texture.hpp"
#include "../asset_io.hpp"
#include "../post_process_d3d9.hpp"
#include "../scene_visibility.hpp"
#include "../world_transform.hpp"
#include "../terrain_residency.hpp"
#include <algorithm>
#include <cstring>
#include <stdexcept>
namespace df64::mw {
namespace {
using Mat=std::array<float,16>;
std::array<float,6> terrainWorldBox(const std::array<float,3>& p,const std::array<float,6>& b){return {p[0]+b[0],p[1]+b[1],p[2]+b[2],p[0]+b[3],p[1]+b[4],p[2]+b[5]};}
void logTerrainResidency(const char* backend,const TerrainResidencyOptions& o){
    if(!o.timeBased){logInfo("GameWorld",std::string(backend)+" terrain residency: legacy (evict after 4 unseen frames, synchronous reads)");return;}
    logInfo("GameWorld",std::string(backend)+" terrain residency: keep "+std::to_string(o.unseenSeconds)+" s unseen or within "+std::to_string(o.prefetchRadius)+" m, budget "+std::to_string(o.budgetBytes>>20)+" MB, loads "+(o.asyncLoad?"on a worker (prefetch ring)":"synchronous"));}
void logTerrainResidencyStats(const char* backend,const TerrainResidency& r){
    static thread_local double next=0;const double now=std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();
    if(!r.options().timeBased||now<next)return;next=now+30;const auto& s=r.stats();
    logInfo("GameWorld",std::string(backend)+" terrain residency: resident "+std::to_string(s.resident)+" ("+std::to_string(s.bytes>>20)+" MB, peak "+std::to_string(s.peakBytes>>20)+" MB), loads sync "+std::to_string(s.syncLoads)+" async "+std::to_string(s.asyncLoads)
        +", deferred draws "+std::to_string(s.deferredDraws)+", evictions "+std::to_string(s.evictions)+", failures "+std::to_string(s.failures));}
void applyFogRenderState(IDirect3DDevice9* device,const render::FogRenderState& fog){   // 013cc190 (copy of the scene path)
    auto floatState=[&](D3DRENDERSTATETYPE state,float value,const char* what){DWORD bits;std::memcpy(&bits,&value,sizeof(bits));graphicsCheck(device->SetRenderState(state,bits),what);};
    graphicsCheck(device->SetRenderState(fog.vertexFog?D3DRS_FOGVERTEXMODE:D3DRS_FOGTABLEMODE,fog.mode),"environment fog mode");
    D3DCAPS9 caps{};graphicsCheck(device->GetDeviceCaps(&caps),"environment fog caps");
    graphicsCheck(device->SetRenderState(D3DRS_RANGEFOGENABLE,fog.rangeEnable((caps.RasterCaps&D3DPRASTERCAPS_FOGRANGE)!=0)?TRUE:FALSE),"environment range fog");
    floatState(D3DRS_FOGSTART,fog.start,"environment fog start");floatState(D3DRS_FOGEND,fog.end,"environment fog end");
    if(fog.method!=1)floatState(D3DRS_FOGDENSITY,fog.density,"environment fog density");
    graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,fog.packedColor),"environment fog color");
    graphicsCheck(device->SetRenderState(D3DRS_FOGENABLE,fog.enable?TRUE:FALSE),"environment fog enable");
}

class D3D9Backend;
// Terrain + streamed props. Member order keeps the former release order: props, then terrain textures, then the
// resident terrain meshes (the effect cache belongs to the backend and is released before the device).
class D3D9WorldRenderer final:public WorldRenderer {
public:
    D3D9WorldRenderer(IDirect3DDevice9* device,LegacyEffectCache& effects,const WorldRenderData& data,const RegionRendererOptions& options)
        :device_(device),effects_(effects),data_(data),props_(std::make_unique<RegionRenderer>(device,*data.bindings,*data.shaders,*data.catalog,options)),
         residency_(data.root/L"mesh",terrainResidencyFromEnvironment()){logTerrainResidency("d3d9",residency_.options());}
    TerrainPassStats drawTerrain(const std::vector<WorldTerrainInstance>& terrain,const Mat& viewProj,const render::EnvironmentLighting& lighting,uint64_t frameIndex)override{
        TerrainPassStats stats;auto* device=device_;const auto& root=data_.root;
        // L3-11: residency + loading in terrain_residency.hpp (legacy = the former 4-frame law, synchronous reads).
        residency_.beginFrame(viewProj,frameIndex);
        const auto adopt=[&](const std::shared_ptr<TerrainLoad>& l){
            try{auto uploaded=uploadMesh(device,l->data);residentTerrain_.erase(l->mesh);residentTerrain_.emplace(l->mesh,std::make_pair(std::move(l->source),std::move(uploaded)));}
            catch(...){residency_.forget(l->mesh);throw;}};
        if(residency_.options().timeBased){tiles_.clear();for(const auto& instance:terrain)tiles_.push_back({&instance.binding->mesh,terrainWorldBox(instance.placement.position,instance.box)});
            for(const auto& l:residency_.prefetch(tiles_))adopt(l);}
        for(const auto& instance:terrain){
            const auto world=placementMatrix(instance.placement);
            if(!boxVisible(instance.box,world,viewProj)){++stats.culled;continue;}
            const auto v=residency_.visible(instance.binding->mesh,terrainWorldBox(instance.placement.position,instance.box));
            if(v.adopt)adopt(v.adopt);
            if(!v.draw)continue;   // far tile still loading on the worker (time law only)
            auto it=residentTerrain_.find(instance.binding->mesh);
            if(it==residentTerrain_.end())throw std::runtime_error("terrain residency out of sync: "+instance.binding->mesh);
            const auto& t=it->second.first;const auto& gpu=it->second.second;
            graphicsCheck(device->SetVertexDeclaration(gpu.declaration.Get()),"terrain declaration");
            graphicsCheck(device->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"terrain vertices");graphicsCheck(device->SetIndices(gpu.indices.Get()),"terrain indices");
            for(size_t subset=0;subset<t.materials.size();++subset){
                const auto& chunk=t.materials[subset];
                if(chunk.ranges.size()!=1){Unimplemented::get().report("terrain",static_cast<uint32_t>(chunk.ranges.size()),instance.binding->mesh,"terrain range selection");continue;}
                const auto* shader=authoredSubsetShader(*instance.binding,static_cast<uint32_t>(subset),*data_.shaders);
                if(!shader){Unimplemented::get().report("terrain",instance.placement.typeId,instance.binding->mesh,"terrain subset shader absent");continue;}
                auto& owned=effects_[shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(device,*data_.sources,shader->effect());owned->technique(shader->defaultTechnique());}
                auto& effect=*owned;effect.matrix("REPWorldMatrix",world);effect.matrix("REPViewProjectionMatrix",viewProj);effect.environmentLighting(lighting);
                bool ok=true;
                for(size_t slot=0;slot<chunk.palette.size();++slot){const auto id=chunk.palette[slot];
                    auto tex=textures_.find(id);
                    if(tex==textures_.end()){
                        const auto* material=data_.materials->find(id);const auto* resource=material?resolveDdsTexture(*data_.catalog,material->layers[0].name+".dds"):nullptr;
                        if(!resource){Unimplemented::get().report("terrain texture",id,instance.binding->mesh,"terrain palette texture absent");ok=false;break;}
                        tex=textures_.emplace(id,uploadTexture(device,readTexture(readAsset(root/resource->name)))).first;
                    }
                    effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),tex->second.base());
                }
                if(!ok)continue;
                UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"terrain effect");
                for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect.get()->BeginPass(pass),"terrain pass");const auto& r=chunk.ranges[0];
                    graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"terrain draw");
                    graphicsCheck(effect.get()->EndPass(),"terrain end pass");}
                graphicsCheck(effect.get()->End(),"terrain end effect");
            }
            ++stats.drawn;
        }
        for(const auto& name:residency_.endFrame())residentTerrain_.erase(name);
        logTerrainResidencyStats("d3d9",residency_);
        (void)root;return stats;
    }
    void propCamera(const RegionCamera* camera)override{props_->camera(camera);}
    void objectClipping(bool enabled,float maxRadius,float function)override{RegionObjectClipping c;c.enabled=enabled;c.maxRadius=maxRadius;if(function>0&&std::isfinite(function))c.k=1.f/function;props_->objectClipping(c);}
    RegionDrawStats drawProps(const std::vector<RegionPageView>& pages,const Mat& viewProj,float time,float delta,const render::EnvironmentLighting& lighting)override{
        return props_->drawStreamed(pages,viewProj,time,delta,lighting);
    }
private:
    IDirect3DDevice9* device_;LegacyEffectCache& effects_;WorldRenderData data_;
    std::map<std::string,std::pair<Terrain,GpuMesh>> residentTerrain_;TerrainResidency residency_;std::vector<TerrainTileRef> tiles_;
    std::map<uint32_t,GpuTexture> textures_;
    std::unique_ptr<RegionRenderer> props_;
};

class D3D9Backend final:public RenderBackend {
public:
    explicit D3D9Backend(const RenderBackendCreateInfo& info):window_(info.window),width_(info.width),height_(info.height),waitForVSync_(info.waitForVSync),presentInterval_(info.presentInterval),anisotropy_(info.anisotropy){
        createDevice();
        {ComPtr<IDirect3DSwapChain9> chain;graphicsCheck(device_->GetSwapChain(0,&chain),"presentation mode swapchain");D3DPRESENT_PARAMETERS actual{};graphicsCheck(chain->GetPresentParameters(&actual),"actual presentation mode");logInfo("GameWorld",std::string("presentation: WaitForVSync=")+(waitForVSync_?"true":"false")+" interval="+std::to_string(actual.PresentationInterval));}
        if(anisotropy_>1){D3DCAPS9 caps{};graphicsCheck(device_->GetDeviceCaps(&caps),"anisotropy caps");
            anisotropy_=(caps.TextureFilterCaps&D3DPTFILTERCAPS_MINFANISOTROPIC)?std::min<DWORD>(anisotropy_,std::max<DWORD>(caps.MaxAnisotropy,1)):1;
            setLegacyAnisotropy(anisotropy_);logInfo("GameWorld","texture filtering: anisotropic x"+std::to_string(anisotropy_)+" (requested "+std::to_string(info.anisotropy)+")");}
        D3DDEVICE_CREATION_PARAMETERS actual{};graphicsCheck(device_->GetCreationParameters(&actual),"device mode");logInfo("GameWorld",std::string("vertex processing: ")+((actual.BehaviorFlags&D3DCREATE_HARDWARE_VERTEXPROCESSING)?"hardware":"software"));
        legacy_.device=device_.Get();legacy_.effects=&effects_;
    }
    RenderBackendKind kind()const override{return RenderBackendKind::D3D9;}
    RenderSize size()const override{return {width_,height_};}
    bool resize(RenderSize)override{return false;}
    bool lost()const override{return lost_;}
    bool resetPending()override{return device_->TestCooperativeLevel()==D3DERR_DEVICENOTRESET;}
    void beginWorldFrame(const render::EnvironmentLighting& lighting)override{
        auto* device=device_.Get();
        D3DVIEWPORT9 viewport{0,0,width_,height_,0,1};graphicsCheck(device->SetViewport(&viewport),"game viewport");
        graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"game target encoding");
        for(DWORD slot=0;slot<7;++slot){
            if(anisotropy_>1){graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MAXANISOTROPY,anisotropy_),"max anisotropy");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_ANISOTROPIC),"min filter");}
            else graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min filter");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag filter");
            graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip filter");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"texture encoding");
        }
        graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"frame fog color");
        if(lighting.present&render::env_present::fog)applyFogRenderState(device,lighting.fogRender);
        // SF3DEngine SFSceneManager 10075fd0 [D]: the frame is cleared with the global linear fog object's packed colour
        // (scene+0x3d8, set for environment type 0x2c by 100dcaa0; fog +0x28), or 0 without a fog object. This is the
        // daytime sky background; the environment pass (100dca50: sky objects, planets, hemisphere) draws over it.
        const D3DCOLOR clearColor=(lighting.present&render::env_present::fog)?static_cast<D3DCOLOR>(lighting.packedFogColor):0;
        if(post_&&post_->active()){
            // 012c681a..012c686b Render_Clear with post on: flags 6 (depth + stencil) on the back buffer; then 013aa8c0
            // (scene target, colour & 0xFFFFFF) and 013cb790 (side targets), both before BeginScene (012c6aa9).
            graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,clearColor,1,0),"game clear");
            post_->enter(clearColor);post_->beginSideTargets();
        }else graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clearColor,1,0),"game clear");
        graphicsCheck(device->BeginScene(),"game begin scene");
    }
    void beginOverlayFrame()override{
        auto* device=device_.Get();
        D3DVIEWPORT9 viewport{0,0,width_,height_,0,1};graphicsCheck(device->SetViewport(&viewport),"overlay viewport");
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff000000,1,0),"overlay clear");
        graphicsCheck(device->BeginScene(),"overlay begin scene");
    }
    void endScene(const char* what)override{graphicsCheck(device_->EndScene(),what);}
    void abortScene()override{if(post_)post_->abandon();device_->EndScene();}
    PresentStatus present()override{
        lastPresent_=device_->Present(nullptr,nullptr,nullptr,nullptr);
        if(lastPresent_==D3DERR_DEVICELOST){lost_=true;return PresentStatus::DeviceLost;}
        return FAILED(lastPresent_)?PresentStatus::Failed:PresentStatus::Presented;
    }
    void raisePresentFailure(const char* what)override{graphicsCheck(lastPresent_,what);}
    std::unique_ptr<WorldRenderer> createWorldRenderer(const WorldRenderData& data,const RegionRendererOptions& props)override{
        return std::make_unique<D3D9WorldRenderer>(device_.Get(),effects_,data,props);
    }
    std::string createPostStage(const WorldRenderData& data,const PostProcessSettings& s)override{
        post_=std::make_unique<post::D3D9PostProcess>(device_.Get(),*data.sources,*data.shaders,width_,height_,post::Settings{s.enabled,s.motionBlur,s.ssao});
        return post_->status();
    }
    bool postStageActive()const override{return post_&&post_->active();}
    void runPostStage(const PostFrame& f)override{
        if(!post_||!post_->active())return;
        post_->endSideTargets();   // 012c6e72 (013cba20), then 012c6e7a post (013aa980)
        post_->run(post::Frame{f.nearPlane,f.farPlane,f.totalTime,f.frameTime,f.lighting});
    }
    D3D9Legacy* d3d9()override{return &legacy_;}
private:
    void createDevice(){
        api_.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api_)throw std::runtime_error("D3D9 unavailable");
        pp_.Windowed=TRUE;pp_.SwapEffect=D3DSWAPEFFECT_DISCARD;pp_.hDeviceWindow=window_;pp_.BackBufferWidth=width_;pp_.BackBufferHeight=height_;
        pp_.BackBufferFormat=D3DFMT_X8R8G8B8;pp_.EnableAutoDepthStencil=TRUE;pp_.AutoDepthStencilFormat=D3DFMT_D24S8;pp_.PresentationInterval=waitForVSync_?D3DPRESENT_INTERVAL_ONE:D3DPRESENT_INTERVAL_IMMEDIATE;
        // Explicit present interval (INTEGRATION_SLICE2_3.md); -1 keeps the WaitForVSync choice above.
        if(presentInterval_>=0){static const UINT intervals[]={D3DPRESENT_INTERVAL_IMMEDIATE,D3DPRESENT_INTERVAL_ONE,D3DPRESENT_INTERVAL_TWO,D3DPRESENT_INTERVAL_THREE,D3DPRESENT_INTERVAL_FOUR};const UINT wanted=intervals[presentInterval_>4?4:presentInterval_];D3DCAPS9 caps{};
            pp_.PresentationInterval=(wanted==D3DPRESENT_INTERVAL_IMMEDIATE||wanted==D3DPRESENT_INTERVAL_ONE||(SUCCEEDED(api_->GetDeviceCaps(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,&caps))&&(caps.PresentationIntervals&wanted)))?wanted:D3DPRESENT_INTERVAL_ONE;}
        HRESULT hr=api_->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window_,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp_,&device_);
        if(FAILED(hr))graphicsCheck(api_->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window_,D3DCREATE_SOFTWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp_,&device_),"game device");
    }
    HWND window_=nullptr;UINT width_=0,height_=0;bool waitForVSync_=false;int presentInterval_=-1;DWORD anisotropy_=1;
    // Release order (reverse): effect cache, device, API object - the former GameWorld order for these members.
    ComPtr<IDirect3D9> api_;ComPtr<IDirect3DDevice9> device_;D3DPRESENT_PARAMETERS pp_{};bool lost_=false;HRESULT lastPresent_=S_OK;
    LegacyEffectCache effects_;D3D9Legacy legacy_;
    std::unique_ptr<post::D3D9PostProcess> post_;   // released before the effect cache and the device
};
}
std::unique_ptr<ui2d::Backend> RenderBackend::createUiBackend(const std::filesystem::path&){return nullptr;}
std::unique_ptr<RenderBackend> createRenderBackend(RenderBackendKind kind,const RenderBackendCreateInfo& info){
    if(kind==RenderBackendKind::DX11){   // INTEGRATION_SLICE2_3.md
        // audit3 L3-03 test hook: DF64_TEST_DX11_FAIL=1 makes the dx11 start fail, to exercise the d3d9 fallback.
        wchar_t test[4]{};if(GetEnvironmentVariableW(L"DF64_TEST_DX11_FAIL",test,4)==1&&test[0]==L'1')throw std::runtime_error("DF64_TEST_DX11_FAIL: simulated dx11 start failure");
        return createDX11Backend(info);
    }
    return std::make_unique<D3D9Backend>(info);
}
}
