// Paired hidden fixtures: MAIN D3D9 runtime renderers (particles::ForwardRenderer render-box
// weather, tracers::Renderer ribbons) vs DX11 fx_weather11 / fx_tracer11 on the same SHARED
// simulated state. Both APIs consume identical CPU vertices (SHA-256 recorded): the DX11 side
// renders a twin of the shared simulation; the weather twin is replayed through D3D9 with the
// same original effect and must reproduce the runtime image byte-exactly, the tracer twin's
// vertices must hash-equal the runtime entry's. Hidden windows only. Output: out_fx/fx_<device>.
#include "fx_weather11.hpp"
#include "fx_tracer11.hpp"
#include "original_geometry.hpp"
#include "legacy_weather_state.hpp"
#include "particle_forward.hpp"
#include "legacy_tracer_d3d9.hpp"
#include "legacy_effect.hpp"
#include "shader_definitions.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "texture.hpp"
#include "asset_io.hpp"
#include <cmath>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT W=128,H=128;constexpr uint32_t ClearArgb=0x5a101820;
void checked(HRESULT s,const char* why){if(FAILED(s))throw std::runtime_error(why);}
const std::filesystem::path DataRoot=df64path::data();
struct Oracle {
    HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,readback;
    Oracle(){
        window=CreateWindowExW(0,L"STATIC",L"DF64 hidden fx reference",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("fx window");
        api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 missing");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
        checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"fx D3D9 device");
        checked(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"fx target");
        checked(device->CreateDepthStencilSurface(W,H,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"fx depth");
        checked(device->CreateOffscreenPlainSurface(W,H,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"fx staging");
        checked(device->SetRenderTarget(0,target.Get()),"fx bind");checked(device->SetDepthStencilSurface(depth.Get()),"fx bind depth");
        D3DVIEWPORT9 v{0,0,W,H,0,1};checked(device->SetViewport(&v),"fx viewport");
        // LinearSampler_2 authors only Address/MaxMipLevel; filters are inherited device state.
        // Fixture states them explicitly (linear min/mag, no mip) on both APIs.
        for(DWORD s=0;s<4;++s){device->SetSamplerState(s,D3DSAMP_MINFILTER,D3DTEXF_LINEAR);device->SetSamplerState(s,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR);device->SetSamplerState(s,D3DSAMP_MIPFILTER,D3DTEXF_NONE);}
        checked(device->SetRenderState(D3DRS_FOGTABLEMODE,D3DFOG_NONE),"fog table");checked(device->SetRenderState(D3DRS_FOGVERTEXMODE,D3DFOG_NONE),"fog vertex");
    }
    ~Oracle(){device.Reset();api.Reset();if(window)DestroyWindow(window);}
    void clear(float z,uint32_t fog){checked(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,ClearArgb,z,0),"fx clear");checked(device->SetRenderState(D3DRS_FOGCOLOR,fog),"fog color");}
    Bytes pixels(){checked(device->GetRenderTargetData(target.Get(),readback.Get()),"fx readback");D3DLOCKED_RECT l{};checked(readback->LockRect(&l,nullptr,D3DLOCK_READONLY),"fx lock");Bytes b(size_t(W)*H*4);for(UINT y=0;y<H;++y)std::memcpy(b.data()+size_t(y)*W*4,static_cast<const uint8_t*>(l.pBits)+y*l.Pitch,W*4);readback->UnlockRect();return b;}
};
struct Target11 {
    dx11::ComPtr<ID3D11Texture2D> depthTexture;dx11::ComPtr<ID3D11DepthStencilView> depth;
    explicit Target11(dx11::Device& g){D3D11_TEXTURE2D_DESC d{};d.Width=W;d.Height=H;d.MipLevels=d.ArraySize=1;d.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;d.SampleDesc.Count=1;d.BindFlags=D3D11_BIND_DEPTH_STENCIL;
        checked(g.device()->CreateTexture2D(&d,nullptr,&depthTexture),"DX11 depth");checked(g.device()->CreateDepthStencilView(depthTexture.Get(),nullptr,&depth),"DX11 DSV");}
    void clear(dx11::Device& g,float z){g.clear({0x10/255.f,0x18/255.f,0x20/255.f,0x5a/255.f});g.context()->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,z,0);}
};
struct Metrics {size_t coverage=0,over1=0;unsigned max=0;double mean=0;};
Metrics compare(const Bytes& ref,const Bytes& got){
    Metrics m;uint64_t sum=0;for(size_t p=0;p<size_t(W)*H;++p){uint32_t px;std::memcpy(&px,ref.data()+p*4,4);if((px&0xffffff)!=(ClearArgb&0xffffff))++m.coverage;
        for(size_t c=0;c<4;++c){const unsigned d=static_cast<unsigned>(std::abs(int(ref[p*4+c])-int(got[p*4+c])));sum+=d;m.max=std::max(m.max,d);if(d>1)++m.over1;}}
    m.mean=double(sum)/(double(W)*H*4);return m;
}
void png(const std::filesystem::path& file,UINT w,UINT h,const std::vector<uint8_t>& rgba){
    static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xEDB88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
    const auto crc=[&](const std::string& b){uint32_t c=0xffffffffu;for(unsigned char x:b)c=table[(c^x)&0xff]^(c>>8);return c^0xffffffffu;};
    const auto be=[](std::string& s,uint32_t v){for(int i=3;i>=0;--i)s.push_back(static_cast<char>((v>>(i*8))&0xff));};
    std::string raw;for(UINT y=0;y<h;++y){raw.push_back(0);raw.append(reinterpret_cast<const char*>(rgba.data())+size_t(y)*w*4,size_t(w)*4);}
    std::string z="\x78\x01";uint32_t a=1,b=0;for(unsigned char x:raw){a=(a+x)%65521;b=(b+a)%65521;}
    for(size_t i=0;i<raw.size();i+=65535){const auto n=static_cast<uint16_t>(std::min<size_t>(65535,raw.size()-i));z.push_back(static_cast<char>(i+n>=raw.size()?1:0));z.push_back(char(n&0xff));z.push_back(char(n>>8));z.push_back(char(~n&0xff));z.push_back(char((~n>>8)&0xff));z.append(raw,i,n);}
    be(z,(b<<16)|a);std::string out="\x89PNG\r\n\x1a\n";const auto chunk=[&](const char* t,const std::string& d){be(out,static_cast<uint32_t>(d.size()));std::string c=std::string(t)+d;out+=c;be(out,crc(c));};
    std::string ih;be(ih,w);be(ih,h);ih+=std::string("\x08\x06\x00\x00\x00",5);chunk("IHDR",ih);chunk("IDAT",z);chunk("IEND","");std::ofstream(file,std::ios::binary).write(out.data(),static_cast<std::streamsize>(out.size()));
}
// Rows = steps; panels D3D9 | DX11 | |diff|*16 (opaque RGB view of BGRA).
void sheet(const std::filesystem::path& file,const std::vector<std::pair<Bytes,Bytes>>& rows){
    constexpr UINT G=4;const UINT w=3*(W+G),h=static_cast<UINT>(rows.size())*(H+G);std::vector<uint8_t> img(size_t(w)*h*4,40);for(size_t i=3;i<img.size();i+=4)img[i]=255;
    for(size_t r=0;r<rows.size();++r)for(UINT y=0;y<H;++y)for(UINT x=0;x<W;++x)for(UINT p=0;p<3;++p){const size_t s=(size_t(y)*W+x)*4,d=((size_t(r)*(H+G)+y)*w+p*(W+G)+x)*4;
        for(int c=0;c<3;++c){const int bgr=2-c;const int a=rows[r].first[s+bgr],b=rows[r].second[s+bgr];img[d+c]=static_cast<uint8_t>(p==0?a:p==1?b:std::min(255,std::abs(a-b)*16));}}
    png(file,w,h,img);
}
std::string hashBytes(const void* data,size_t n){Bytes b(n);if(n)std::memcpy(b.data(),data,n);return sha256(b);}
struct Lcg {uint32_t state;size_t draws=0;uint32_t operator()(){++draws;state=state*214013u+2531011u;return (state>>16u)&32767u;}};
std::array<float,16> perspective(float n,float f){const float ys=1.f/std::tan(3.14159265f/6),q=f/(f-n);return {ys,0,0,0, 0,ys,0,0, 0,0,q,1, 0,0,-n*q,0};}
const std::array<float,16> Identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
std::array<float,4> fogBytes(uint32_t argb){return {((argb>>16)&255)/255.f,((argb>>8)&255)/255.f,(argb&255)/255.f,0};}
constexpr uint32_t FogArgb=0x004080c0;
struct CaseResult {std::string name;size_t step=0;double time=0;Metrics m;std::string vertexHash;size_t quads=0;bool drawn=false;};
// Hardware gates from the measured RTX baseline (see report). WARP is report-only.
struct Gate {unsigned max;size_t over1;double mean;};
Gate hardwareGate(const std::string& family){
    if(family=="tracer")return {1,0,0.001};
    return {1,0,0.001};
}
}
int main(int argc,char** argv){try{
    const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string device=warp?"warp":"hardware";
    const std::filesystem::path out=std::filesystem::path(df64path::port()/L"dx11_dev/out_fx")/("fx_"+device);std::filesystem::create_directories(out);
    const std::filesystem::path packs=df64path::port()/L"dx11_dev/out_fx/fx_effects";
    size_t checks=0;const auto check=[&](bool v,const std::string& why){++checks;if(!v)throw std::runtime_error(why);};
    dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);gpu.resize(W,H);Target11 t11(gpu);Oracle oracle;
    // ---- 1. Transient ring contract (lock-flag mapping, epochs, growth, swizzle copy).
    {
        dx11::TransientRing ring(gpu,D3D11_BIND_VERTEX_BUFFER,64,256);const uint8_t bytes[20]={1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20};
        const auto a=ring.write(bytes,20,16);check(a.offset==0&&ring.stats().discards==1,"first write maps DISCARD at 0");
        const auto b=ring.write(bytes,20,16);check(b.offset==32&&ring.stats().noOverwrites==1&&ring.valid(a)&&ring.valid(b),"append maps NO_OVERWRITE after aligned cursor");
        const auto c=ring.write(bytes,20,16);check(c.offset==0&&ring.stats().discards==2&&!ring.valid(a)&&ring.valid(c),"wrap maps DISCARD and expires older allocations");
        const auto d=ring.write(bytes,20,16);(void)d;
        const auto e=ring.write(bytes,200,16);check(ring.capacity()==256&&ring.stats().grows==1&&e.offset==0&&!ring.valid(d),"oversized write grows within budget");
        bool threw=false;try{(void)ring.write(bytes,300,16);}catch(const std::runtime_error&){threw=true;}check(threw,"write beyond maximum budget refused");
        struct V{float p[3];uint32_t c;};const V v[2]={{{1,2,3},0x80ff4020u},{{4,5,6},0x11223344u}};const auto s=ring.vertices(v,2,sizeof(V),{12u});
        D3D11_BUFFER_DESC desc{};ring.buffer()->GetDesc(&desc);desc.Usage=D3D11_USAGE_STAGING;desc.BindFlags=0;desc.CPUAccessFlags=D3D11_CPU_ACCESS_READ;dx11::ComPtr<ID3D11Buffer> staging;checked(gpu.device()->CreateBuffer(&desc,nullptr,&staging),"ring staging");
        gpu.context()->CopyResource(staging.Get(),ring.buffer());D3D11_MAPPED_SUBRESOURCE m{};checked(gpu.context()->Map(staging.Get(),0,D3D11_MAP_READ,0,&m),"ring map");
        const auto* p=static_cast<const uint8_t*>(m.pData)+s.offset;const uint8_t want0[4]={0xff,0x40,0x20,0x80},want1[4]={0x22,0x33,0x44,0x11};
        const bool ok=std::memcmp(p,v,12)==0&&std::memcmp(p+12,want0,4)==0&&std::memcmp(p+16+12,want1,4)==0;gpu.context()->Unmap(staging.Get(),0);
        check(ok,"D3DCOLOR A8R8G8B8 uploaded as R8G8B8A8 bytes (R,G,B,A) with positions untouched");
        const auto ix=dx11::weatherQuadIndices(2);check(ix==std::vector<uint16_t>{0,1,2,2,1,3,4,5,6,6,5,7},"original weather quad index law");
    }
    dx11::TransientRing vertexRing(gpu,D3D11_BIND_VERTEX_BUFFER,1u<<16,64u<<20),indexRing(gpu,D3D11_BIND_INDEX_BUFFER,1u<<14,16u<<20);
    D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_LINEAR_MIP_POINT;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=0;dx11::ComPtr<ID3D11SamplerState> sampler;checked(gpu.device()->CreateSamplerState(&sd,&sampler),"fx sampler");
    const auto sources=loadOriginalShaderSources();ShaderDefinitions shaders(readAsset(df64path::port()/L"out/assets/shader_definitions.bin"));
    ResourceCatalog catalog(readAsset(df64path::port()/L"out/assets/archive_index.raw"));
    const auto resolve=[&](const std::string& name){auto* r=catalog.byName(name);if(!r)r=resolveDdsTexture(catalog,name);if(!r)r=catalog.byName("texture/"+name);if(!r)throw std::runtime_error("texture not in catalog: "+name);return DataRoot/ResourceCatalog::normalizeName(r->name);};
    std::map<std::string,GpuTexture> tex9;std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> tex11;
    const auto texture9=[&](const std::string& n){auto f=tex9.find(n);if(f==tex9.end())f=tex9.emplace(n,uploadTexture(oracle.device.Get(),readTexture(readAsset(resolve(n))))).first;return f->second.base();};
    const auto texture11=[&](const std::string& n){auto f=tex11.find(n);if(f==tex11.end())f=tex11.emplace(n,dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(resolve(n)))))).first;return f->second.Get();};
    dx11::Weather11 weather11(gpu,packs);dx11::Tracer11 tracer11(gpu,packs);
    std::vector<CaseResult> results;std::ostringstream json;json<<std::setprecision(9);
    const auto frame11=[&](const std::array<float,16>& vp,const std::array<float,4>& fog){dx11::FxFrame f;f.viewProjection=vp;f.width=W;f.height=H;f.fogParams=fog;f.packedFogColor=fogBytes(FogArgb);f.target=gpu.target();f.depth=t11.depth.Get();return f;};
    // ---- 2. Weather 0x233 (rain / snow / acid rain) through particles::ForwardRenderer.
    struct WeatherCase {std::string name;particles::Box box;bool perspective=false;float plane=-.4f,depth=1;std::array<float,4> fog{0,1,.6f,1};std::vector<double> times;std::vector<particles::V3> positions;};
    std::vector<WeatherCase> weatherCases;
    {   // Native particle_forward_tests fixture geometry (identity camera, box (0,0,.5)/(.8,.8,.01), 32 rays,
        // LCG seed 7, collision plane y=-.4) with the actual weather assets (LEGACY_WEATHER_RENDERING.md).
        particles::Box rain;rain.position={0,0,.5f};rain.extent={.8f,.8f,.01f};rain.direction={0,-1,0};rain.rays=32;rain.scale={.05f,.15f};rain.repeat={1,2};rain.scroll={0,.7f};
        rain.usage=0;rain.collision=true;rain.impact=true;rain.impactStartScale={.05f,.05f};rain.impactEndScale={.15f,.15f};rain.impactLife=2;rain.swingRadius=.03f;rain.swingFrequency=.4f;
        rain.color={.8f,.85f,.9f,.7f};rain.impactStart={1,1,1,1};rain.impactEnd={1,1,1,0};rain.texture="sfx_rain_drip_04.dds";rain.impactTexture="sfx_rain_splash_03.dds";
        weatherCases.push_back({"rain",rain,false,-.4f,1,{0,1,.6f,1},{.25,.75,1.37,86400.5,.25},{}});
        auto snow=rain;snow.usage=1;snow.perLine=3;snow.impact=false;snow.scale={.04f,.04f};snow.repeat={1,1};snow.scroll={0,0};snow.color={1,1,1,.8f};snow.texture="sfx_snow_flake_01.dds";snow.impactTexture.clear();
        weatherCases.push_back({"snow",snow,false,-.4f,1,{0,1,.6f,1},{.25,.75,1.37},{}});
        // se_wat_acid_rain_4 authored: usage0, 100 rays (no collision: +2 law -> 50), MainColor(.2,1,0,1),
        // repeat(1,4), scroll(0,-4), swing .1/.1, UpdateAll, no impact; extents/scale scaled to the fixture box.
        auto acid=rain;acid.rays=100;acid.collision=false;acid.impact=false;acid.updateAll=true;acid.color={.2f,1,0,1};acid.repeat={1,4};acid.scroll={0,-4};acid.scale={.053f,.033f};acid.swingRadius=.013f;acid.swingFrequency=.1f;acid.texture="sfx_rain_drip_03.dds";
        weatherCases.push_back({"acid_rain",acid,false,-.4f,1,{0,1,.6f,1},{.25,.75},{}});
        auto occluded=rain;weatherCases.push_back({"rain_depth_half",occluded,false,-.4f,.5f,{0,1,.6f,1},{.25,.75},{}});
        // Perspective camera at origin looking +z, moving box: exposed strips, retention and refill.
        auto moving=rain;moving.position={0,0,4};moving.extent={2,2,2};moving.rays=200;moving.scale={.03f,.5f};moving.impactStartScale={.1f,.1f};moving.impactEndScale={.3f,.3f};moving.swingRadius=.05f;
        weatherCases.push_back({"rain_perspective_move",moving,true,-1,1,{0,1,.1f,1},{.5,.9,1.3},{{0,0,4},{.5f,0,4},{.9f,0,4.4f}}});
    }
    for(const auto& wc:weatherCases){
        Lcg runtimeRng{7},twinRng{7};size_t runtimeQueries=0,twinQueries=0;
        particles::ForwardRenderer::Host host;host.random15=[&]{return runtimeRng();};
        host.weatherCollision=[&,plane=wc.plane](const particles::V3& s,const particles::V3& d,float len)->std::optional<float>{++runtimeQueries;if(d[1]==0)return std::nullopt;const float t=(plane-s[1])/d[1];return t>=0&&t<=len?std::optional<float>{t}:std::nullopt;};
        particles::ForwardRenderer renderer(oracle.device.Get(),catalog,std::move(host));particles::ParticleSystem system;
        {particles::Emitter e;e.guid=77;particles::BoxState b;b.parameters=wc.box;e.data=b;system.emitters().emplace(77,std::move(e));}
        legacy_weather::Simulation twin;const legacy_weather::Random15 twinRandom=[&]{return twinRng();};
        const legacy_weather::Collision twinCollision=[&,plane=wc.plane](const legacy_weather::Vec3& s,const legacy_weather::Vec3& d,float len)->std::optional<float>{++twinQueries;if(d[1]==0)return std::nullopt;const float t=(plane-s[1])/d[1];return t>=0&&t<=len?std::optional<float>{t}:std::nullopt;};
        const auto vp=wc.perspective?perspective(.1f,100):Identity;
        particles::Frame frame;frame.view=Identity;frame.viewProjection=vp;frame.lighting.present=render::env_present::fog;frame.lighting.fogParams=wc.fog;frame.lighting.fogColor=fogBytes(FogArgb);frame.lighting.packedFogColor=FogArgb;
        std::vector<std::pair<Bytes,Bytes>> rows;uint64_t mainBefore=0,impactBefore=0;
        for(size_t step=0;step<wc.times.size();++step){
            const double time=wc.times[step];auto& box=std::get<particles::BoxState>(system.emitters().at(77).data);
            if(step<wc.positions.size())box.parameters.position=wc.positions[step];
            frame.totalTime=frame.accurateTime=static_cast<float>(time);
            oracle.clear(wc.depth,FogArgb);checked(oracle.device->BeginScene(),"weather begin");const auto stats=renderer.draw(system,frame,time);checked(oracle.device->EndScene(),"weather end");
            for(const auto& r:stats.reasons)std::cerr<<r.first<<'\n';check(stats.drawn==1&&!stats.unsupported,wc.name+": MAIN D3D9 weather draw");
            const auto reference=oracle.pixels();
            // Shared simulation twin: same parameters, RNG law, collision and clock.
            legacy_weather::Parameters p;const auto& b=box.parameters;p.position=b.position;p.extent=b.extent;p.direction=b.direction;p.rays=static_cast<uint32_t>(b.rays);p.collision=b.collision;p.updateAll=b.updateAll;
            (void)twin.update(p,b.wind,b.windLerp,std::nullopt,twinRandom,twinCollision);
            legacy_weather::DrawParameters dp;dp.extent=b.extent;dp.direction=twin.direction();dp.scale=b.scale;dp.repeat=b.repeat;dp.scroll=b.scroll;dp.impactStartScale=b.impactStartScale;dp.impactEndScale=b.impactEndScale;dp.impactStart=b.impactStart;dp.impactEnd=b.impactEnd;dp.impactLife=b.impactLife;
            dp.swingRadius=b.swingRadius;dp.swingFrequency=b.swingFrequency;dp.perLine=static_cast<uint32_t>(b.perLine);dp.usage=static_cast<uint32_t>(b.usage);dp.impact=b.impact;
            legacy_weather::View view;view.right={frame.view[0],frame.view[4],frame.view[8]};view.up={frame.view[1],frame.view[5],frame.view[9]};view.time=time;
            const auto geometry=legacy_weather::geometry(twin.rays().lines(),dp,view);
            const auto cache=renderer.cacheStats();
            check(runtimeRng.draws==twinRng.draws&&runtimeQueries==twinQueries&&cache.weatherRays==twin.rays().lines().size(),wc.name+": runtime and twin consumed identical RNG/collision/ray state");
            check(cache.weatherMainQuads-mainBefore==geometry.main.size()/4&&cache.weatherImpactQuads-impactBefore==geometry.impact.size()/4,wc.name+": runtime and twin quad counts");mainBefore=cache.weatherMainQuads;impactBefore=cache.weatherImpactQuads;
            // D3D9 replay of the twin vertices through the same original effects must equal the runtime frame.
            oracle.clear(wc.depth,FogArgb);checked(oracle.device->BeginScene(),"replay begin");
            for(int impact=0;impact<2;++impact){
                const auto& verts=impact?static_cast<const void*>(geometry.impact.data()):static_cast<const void*>(geometry.main.data());const size_t count=(impact?geometry.impact.size():geometry.main.size())/4;if(!count)continue;
                const auto* def=shaders.find(impact?"ShaderBoxLinesImpact.xml":"ShaderBoxLines.xml");check(def!=nullptr,"render-box shader definition");
                LegacyEffect fx(oracle.device.Get(),sources,def->effect(),LegacyCompiler::ExperimentalD3DX31);fx.technique(def->defaultTechnique());fx.environmentLighting(frame.lighting);
                fx.matrix("REPViewProjectionMatrix",vp);if(fx.declares("REPGlobalMaterialDiffuse"))fx.vector("REPGlobalMaterialDiffuse",b.color);fx.texture("REPTextureDirect",texture9(impact?b.impactTexture:b.texture));
                checked(oracle.device->SetFVF(impact?(D3DFVF_XYZ|D3DFVF_DIFFUSE|D3DFVF_TEX1):(D3DFVF_XYZ|D3DFVF_TEX1)),"replay FVF");const UINT stride=impact?24:20;
                for(size_t first=0;first<count;first+=16383){const auto batch=std::min<size_t>(16383,count-first);const auto ix=dx11::weatherQuadIndices(batch);UINT passes=0;checked(fx.get()->Begin(&passes,0),"replay fx");
                    for(UINT i=0;i<passes;++i){checked(fx.get()->BeginPass(i),"replay pass");checked(oracle.device->DrawIndexedPrimitiveUP(D3DPT_TRIANGLELIST,0,UINT(batch*4),UINT(batch*2),ix.data(),D3DFMT_INDEX16,static_cast<const uint8_t*>(verts)+first*4*stride,stride),"replay draw");checked(fx.get()->EndPass(),"replay end pass");}
                    checked(fx.get()->End(),"replay end");}
            }
            checked(oracle.device->EndScene(),"replay end scene");check(oracle.pixels()==reference,wc.name+": D3D9 replay of twin vertices reproduces MAIN runtime frame byte-exactly");
            // DX11 on the same vertices.
            t11.clear(gpu,wc.depth);dx11::Weather11::Inputs in;in.diffuse=b.color;in.sampler=sampler.Get();in.mainTexture=texture11(b.texture);if(!b.impactTexture.empty())in.impactTexture=texture11(b.impactTexture);
            const auto s11=weather11.draw(gpu.context(),vertexRing,indexRing,geometry,frame11(vp,wc.fog),in);check(s11.mainQuads==geometry.main.size()/4&&s11.impactQuads==geometry.impact.size()/4,wc.name+": DX11 quad counts");
            const auto pixels=gpu.readbackBgra();
            CaseResult r{wc.name,step,time,compare(reference,pixels),hashBytes(geometry.main.data(),geometry.main.size()*sizeof(legacy_weather::MainVertex))+"/"+hashBytes(geometry.impact.data(),geometry.impact.size()*sizeof(legacy_weather::ImpactVertex)),geometry.main.size()/4+geometry.impact.size()/4,true};
            check(r.m.coverage>=20,wc.name+": reference frame has meaningful weather coverage");
            results.push_back(r);rows.push_back({reference,pixels});
        }
        sheet(out/(wc.name+".png"),rows);
    }
    // ---- 3. Tracer ribbons through tracers::Renderer (MAIN legacy_tracer_d3d9.cpp).
    const auto* tracerShader=shaders.find("shadertracer.xml");check(tracerShader&&tracerShader->effect()=="tracershader.teq","original authored tracer shader selected");
    struct TracerCase {std::string name;tracers::Model model;tracers::Pose initial;std::vector<std::vector<tracers::Pose>> intervals;std::vector<double> times;std::vector<bool> visible;};
    std::vector<TracerCase> tracerCases;
    {   // se_gm_rend_missile tracer (Dynamic Tracer, start keyframe): First(0,0,0), Second(1,-6,0)*StartScale .05,
        // colour (.6,0,0)->(.6,.2,0), upper/lower alpha .9->0, 20 points, FaceCamera, MinDistance .5, FallOff, life 0.
        tracers::Model m;m.first={0,0,0};m.second={.05f,-.3f,0};m.start={.6f,0,0,1};m.end={.6f,.2f,0,1};m.upperStart=m.lowerStart=.9f;m.upperEnd=m.lowerEnd=0;
        m.minDistance=.5f;m.lifetime=0;m.maxPoints=20;m.enabled=true;m.faceCamera=true;m.fallOff=true;
        TracerCase rend{"tracer_rend",m,{{-2.2f,.2f,4},{0,0,0,1}},{},{.1,.2,.3,.4},{true,true,true,true}};
        float x=-2.2f;for(size_t k=0;k<4;++k){std::vector<tracers::Pose> poses;for(int i=0;i<3;++i){x+=.55f;poses.push_back({{x,.2f+.15f*std::sin(x*2),4},{0,0,0,1}});}rend.intervals.push_back(poses);}
        tracerCases.push_back(rend);
        // Weapon-style ordinary tracer: pose-rotation relation (type 0), no falloff, 8 points, a hidden
        // interval (update skipped while invisible) then visible again (Codex proposal, modified).
        tracers::Model w;w.first={0,.5f,0};w.second={0,.1f,0};w.start={1,1,1,1};w.end={.2f,.4f,1,1};w.upperStart=1;w.upperEnd=.2f;w.lowerStart=.6f;w.lowerEnd=0;
        w.minDistance=.05f;w.maxPoints=8;w.enabled=true;w.fallOff=false;w.relationType=0;
        TracerCase weapon{"tracer_weapon",w,{{-.6f,-.2f,3},{0,0,0,1}},{},{0,.04,.08,.12,.16},{true,true,true,false,true}};
        for(size_t k=0;k<5;++k){std::vector<tracers::Pose> poses;for(int i=0;i<3;++i){const float a=-1.f+.15f*float(k*3+i),h=a*.5f;poses.push_back({{-.6f+.09f*float(k*3+i),-.2f,3},{0,0,std::sin(h),std::cos(h)}});}weapon.intervals.push_back(poses);}
        tracerCases.push_back(weapon);
    }
    for(auto& tc:tracerCases){
        tracers::Renderer renderer(oracle.device.Get(),sources,*tracerShader);tracers::System system;
        tc.model.initial(tc.initial,false);system.entries().emplace(10,tracers::System::Entry{20,0,tc.model});tracers::Model twin=tc.model;
        const auto vp=perspective(.1f,100);const std::array<float,4> fog{0,1,.1f,1};render::EnvironmentLighting lighting;lighting.present=render::env_present::fog;lighting.fogParams=fog;lighting.fogColor=fogBytes(FogArgb);lighting.packedFogColor=FogArgb;
        std::vector<std::pair<Bytes,Bytes>> rows;
        for(size_t k=0;k<tc.intervals.size();++k){
            for(const auto& pose:tc.intervals[k]){system.capture(20,pose);twin.capture(pose);}
            const bool shown=tc.visible[k];const uint64_t frameIndex=k+1;const tracers::Q4 camera{0,0,0,1};
            oracle.clear(1,FogArgb);checked(oracle.device->BeginScene(),"tracer begin");
            const auto stats=renderer.draw(system,frameIndex,tc.times[k],camera,vp,lighting,[&](uint64_t){return shown;});checked(oracle.device->EndScene(),"tracer end");
            const auto reference=oracle.pixels();
            if(shown)twin.update(frameIndex,tc.times[k],camera);
            const auto vertices=shown?twin.vertices():std::vector<tracers::Vertex>{};const auto runtime=system.entries().at(10).model.vertices();
            const auto hash=hashBytes(vertices.data(),vertices.size()*sizeof(tracers::Vertex));
            if(shown){check(hash==hashBytes(runtime.data(),runtime.size()*sizeof(tracers::Vertex)),tc.name+": runtime entry and twin hold identical strip vertices");check(stats.drawn==(vertices.empty()?0u:1u)&&stats.vertices==vertices.size(),tc.name+": runtime strip size");}
            else check(stats.drawn==0,tc.name+": hidden relation not drawn");
            t11.clear(gpu,1);const bool drawn=tracer11.draw(gpu.context(),vertexRing,vertices,frame11(vp,fog));check(drawn==(stats.drawn==1),tc.name+": DX11 draws exactly when D3D9 draws");
            const auto pixels=gpu.readbackBgra();CaseResult r{tc.name,k,tc.times[k],compare(reference,pixels),hash,vertices.size(),drawn};
            if(drawn)check(r.m.coverage>=20,tc.name+": ribbon has meaningful coverage");else check(r.m.coverage==0&&r.m.max==0,tc.name+": hidden interval empty on both APIs");
            results.push_back(r);rows.push_back({reference,pixels});
        }
        sheet(out/(tc.name+".png"),rows);
    }
    // ---- 4. Report and gates.
    bool gated=true;json<<"{\n \"device\": \""<<gpu.adapterName()<<"\",\n \"ring\": {\"vertex\": {\"discards\": "<<vertexRing.stats().discards<<", \"noOverwrites\": "<<vertexRing.stats().noOverwrites<<", \"grows\": "<<vertexRing.stats().grows<<", \"bytes\": "<<vertexRing.stats().bytes<<"}, \"index\": {\"discards\": "<<indexRing.stats().discards<<", \"noOverwrites\": "<<indexRing.stats().noOverwrites<<", \"bytes\": "<<indexRing.stats().bytes<<"}},\n \"cases\": [\n";
    for(size_t i=0;i<results.size();++i){const auto& r=results[i];const auto family=r.name.rfind("tracer",0)==0?"tracer":"weather";const auto g=hardwareGate(family);const bool pass=r.m.max<=g.max&&r.m.over1<=g.over1&&r.m.mean<=g.mean;
        if(!warp&&!pass)gated=false;
        std::cout<<std::left<<std::setw(22)<<r.name<<" step="<<r.step<<" t="<<r.time<<" prims="<<r.quads<<" coverage="<<r.m.coverage<<" mean="<<std::fixed<<std::setprecision(6)<<r.m.mean<<std::defaultfloat<<" max="<<r.m.max<<" over1="<<r.m.over1<<(warp?" (report-only)":pass?" PASS":" FAIL")<<" vtx="<<r.vertexHash.substr(0,16)<<'\n';
        json<<"  {\"case\": \""<<r.name<<"\", \"step\": "<<r.step<<", \"time\": "<<r.time<<", \"primitives\": "<<r.quads<<", \"coverage\": "<<r.m.coverage<<", \"mean\": "<<r.m.mean<<", \"max\": "<<r.m.max<<", \"over1\": "<<r.m.over1<<", \"vertex_sha256\": \""<<r.vertexHash<<"\"}"<<(i+1<results.size()?",":"")<<"\n";}
    json<<" ],\n \"checks\": "<<checks<<",\n \"gates\": \""<<(warp?"report-only":"hardware max<=1 over1==0 mean<=0.001")<<"\"\n}\n";std::ofstream(out/"report.json")<<json.str();
    if(!gated)throw std::runtime_error("hardware parity gate exceeded (see table)");
    std::cout<<"PASS "<<checks<<" fx checks, "<<results.size()<<" paired frames, "<<gpu.adapterName()<<(warp?" (WARP report-only)":"")<<'\n';return 0;
}catch(const std::exception& e){std::cerr<<"FAIL fx parity: "<<e.what()<<'\n';return 1;}}
