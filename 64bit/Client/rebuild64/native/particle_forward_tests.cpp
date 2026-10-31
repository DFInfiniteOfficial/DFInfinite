#include "particle_forward.hpp"
#include "particle_random.hpp"
#include "asset_io.hpp"
#include <iostream>
#include "df64_paths.hpp"
using namespace df64;
int main(){try{
    struct Window {HWND h=CreateWindowW(L"STATIC",L"DF64 particle validation",WS_OVERLAPPED,0,0,64,64,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);~Window(){if(h)DestroyWindow(h);}} window;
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
    particles::LegacyRandom random(1);particles::ForwardRenderer::Host host;host.random=[&](float a,float b){return random.range(a,b);};
    particles::ForwardRenderer renderer(device.Get(),catalog,std::move(host));particles::ParticleSystem system;
    particles::Frame frame;frame.view={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};frame.viewProjection=frame.view;frame.lighting.fogParams={100,200,0,100};
    const std::filesystem::path out=df64path::port()/L"reports/world_polish";std::filesystem::create_directories(out);
    int checks=0;
    for(int kind=0;kind<2;++kind)for(int hdr=0;hdr<2;++hdr){
        Bytes previous;
        for(int step=0;step<2;++step){
            system.emitters().clear();particles::Emitter emitter;emitter.guid=1;
            if(kind==0){particles::Quad p;p.position={0,0,.5f};p.count=8;p.startScale=.1f;p.endScale=.8f;p.texture="particle_explosion_07_f01.dds";p.motionBlur=0;p.hdr=hdr!=0;emitter.data=p;}
            else{particles::Explosion p;p.position={0,0,.5f};p.startScale=.1f;p.endScale=.8f;p.texture="particle_explosion_07_f01.dds";p.motionBlur=0;p.hdr=hdr!=0;p.depthModifier=1;emitter.data=p;}
            system.emitters().emplace(1,std::move(emitter));frame.totalTime=frame.accurateTime=step==0?.25f:.75f;
            graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"clear particles");
            graphicsCheck(device->BeginScene(),"particle begin");const auto stats=renderer.draw(system,frame);graphicsCheck(device->EndScene(),"particle end");
            if(stats.drawn!=1||stats.unsupported){for(const auto& reason:stats.reasons)std::cerr<<reason.first<<'\n';throw std::runtime_error("original particle draw failed");}++checks;
            graphicsCheck(device->GetRenderTargetData(surface.Get(),readback.Get()),"read particle pixels");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock particles");
            Bytes pixels(64*64*4);size_t changed=0;
            for(size_t y=0;y<64;++y)for(size_t x=0;x<64;++x){uint32_t pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);std::memcpy(pixels.data()+(y*64+x)*4,&pixel,4);if((pixel&0xffffff)!=0x102030)++changed;}
            readback->UnlockRect();if(changed<10)throw std::runtime_error("particle draw produced no meaningful pixels");++checks;
            if(step && pixels==previous)throw std::runtime_error("particle lifetime did not advance");if(step)++checks;previous=pixels;
            const auto name=std::string(kind?"explosion":"quad")+"_hdr"+std::to_string(hdr)+"_"+std::to_string(step);
            std::ofstream file(out/(name+".bgra"),std::ios::binary);file.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size()));
            std::cout<<name<<" changed_pixels="<<changed<<" sha256="<<sha256(pixels)<<'\n';
        }
    }
    particles::ForwardRenderer::Host smallHost;smallHost.textureLimit=1;smallHost.random=[](float a,float b){return (a+b)*.5f;};
    particles::ForwardRenderer boundedRenderer(device.Get(),catalog,std::move(smallHost));
    std::array<std::string,3> names{"particle_explosion_07_f01.dds","particle_blood_02_f01.dds","particle_explosion_07_f01.dds"};
    std::string firstHash;
    frame.totalTime=frame.accurateTime=.25f;
    for(size_t i=0;i<names.size();++i){
        system.emitters().clear();particles::Emitter emitter;emitter.guid=1;particles::Explosion e;e.position={0,0,.5f};e.startScale=.1f;e.endScale=.8f;e.texture=names[i];e.motionBlur=0;emitter.data=e;system.emitters().emplace(1,std::move(emitter));
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"LRU clear");graphicsCheck(device->BeginScene(),"LRU begin");auto result=boundedRenderer.draw(system,frame);graphicsCheck(device->EndScene(),"LRU end");
        if(result.drawn!=1||result.unsupported)throw std::runtime_error("particle residency transition failed");++checks;
        const auto stats=boundedRenderer.cacheStats();if(stats.residentTextures!=1||stats.loads!=i+1||stats.evictions!=i)throw std::runtime_error("particle LRU bounds/counters failed");++checks;
        graphicsCheck(device->GetRenderTargetData(surface.Get(),readback.Get()),"LRU readback");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"LRU lock");Bytes pixels(64*64*4);for(size_t y=0;y<64;++y)std::memcpy(pixels.data()+y*64*4,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,64*4);readback->UnlockRect();
        const auto hash=sha256(pixels);if(i==0)firstHash=hash;if(i==2){if(hash!=firstHash)throw std::runtime_error("particle texture reload changed pixels");++checks;}
    }
    boundedRenderer.lost();if(boundedRenderer.cacheStats().residentTextures!=0)throw std::runtime_error("particle loss did not release textures");++checks;
    // Real D3D9 draws of recovered weather through original packaged shaders.
    size_t rawDraws=0,weatherQueries=0;uint32_t weatherSeed=7;
    particles::ForwardRenderer::Host weatherHost;weatherHost.random15=[&]{++rawDraws;weatherSeed=weatherSeed*214013u+2531011u;return (weatherSeed>>16u)&32767u;};
    weatherHost.weatherCollision=[&](const particles::V3& start,const particles::V3& direction,float length)->std::optional<float>{++weatherQueries;const float t=(-.4f-start[1])/direction[1];return t>=0&&t<=length?std::optional<float>{t}:std::nullopt;};
    particles::ForwardRenderer weatherRenderer(device.Get(),catalog,std::move(weatherHost));
    std::filesystem::create_directories(df64path::port()/L"reports/overnight/weather_gpu");
    for(int usage=0;usage<2;++usage){
        system.emitters().clear();particles::Emitter emitter;emitter.guid=77;particles::BoxState box;
        auto& p=box.parameters;p.position={0,0,.5f};p.extent={.8f,.8f,.01f};p.direction={0,-1,0};p.rays=32;p.perLine=3;p.scale={.05f,.15f};p.repeat={1,2};p.scroll={0,.7f};p.usage=usage;p.collision=true;p.impact=true;p.impactStartScale={.05f,.05f};p.impactEndScale={.15f,.15f};p.impactLife=2;p.swingRadius=.03f;p.swingFrequency=.4f;
        p.texture=p.impactTexture="particle_blood_02_f01.dds";emitter.data=box;system.emitters().emplace(77,std::move(emitter));
        Bytes previous;std::string weatherFirstHash;
        const auto before=rawDraws;
        for(int step=0;step<3;++step){
            frame.totalTime=frame.accurateTime=step==1?.75f:.25f;
            graphicsCheck(device->SetRenderState(D3DRS_ZWRITEENABLE,TRUE),"weather sentinel state");
            graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"clear weather");graphicsCheck(device->BeginScene(),"weather begin");
            const auto result=weatherRenderer.draw(system,frame);graphicsCheck(device->EndScene(),"weather end");
            if(result.drawn!=1||result.unsupported){for(const auto& reason:result.reasons)std::cerr<<reason.first<<'\n';throw std::runtime_error("recovered weather original shader draw failed");}++checks;
            DWORD restored=0;graphicsCheck(device->GetRenderState(D3DRS_ZWRITEENABLE,&restored),"weather restore query");if(restored!=TRUE)throw std::runtime_error("weather draw leaks depth-write state");++checks;
            graphicsCheck(device->GetRenderTargetData(surface.Get(),readback.Get()),"weather pixels");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"weather lock");Bytes pixels(64*64*4);size_t changed=0;
            for(size_t y=0;y<64;++y)for(size_t x=0;x<64;++x){uint32_t pixel=0;std::memcpy(&pixel,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch+x*4,4);std::memcpy(pixels.data()+(y*64+x)*4,&pixel,4);if((pixel&0xffffff)!=0x102030)++changed;}readback->UnlockRect();
            if(changed<10)throw std::runtime_error("weather shaders produced no meaningful pixels");++checks;
            const auto hash=sha256(pixels);if(step==0)weatherFirstHash=hash;
            if(step==1){if(pixels==previous)throw std::runtime_error("weather texture/sprite clock did not animate");++checks;}
            if(step==2){if(hash!=weatherFirstHash)throw std::runtime_error("stationary weather mutated ray positions or RNG");++checks;}
            previous=pixels;std::ofstream file(std::filesystem::path(df64path::port()/L"reports/overnight/weather_gpu")/("usage"+std::to_string(usage)+"_"+std::to_string(step)+".bgra"),std::ios::binary);file.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size()));
            std::cout<<"weather usage="<<usage<<" step="<<step<<" changed_pixels="<<changed<<" sha256="<<hash<<'\n';
        }
        if(rawDraws-before!=160)throw std::runtime_error("stationary weather consumed unexpected CRT draws");++checks;
    }
    if(weatherQueries!=64)throw std::runtime_error("weather expected exactly one scene query per original ray birth");++checks;
    std::cout<<checks<<" original particle GPU checks passed (forward base pass; no HDR bloom parity claim)\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
