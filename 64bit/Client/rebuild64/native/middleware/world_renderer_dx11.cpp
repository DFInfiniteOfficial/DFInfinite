// DX11 implementation of the render-backend seam (INTEGRATION_SLICE2_3.md). COM/DXGI types stay in this file.
//  - Device + presentation: dx11_dev dx11::Device (hardware) + dx11::Swapchain (flip model, D24S8, explicit present
//    interval, tearing for interval 0 when supported) on the game window at the configured size (DXGI_SCALING_STRETCH,
//    as D3D9 presents its fixed-size back buffer scaled).
//  - UI: ui11 (dx11_dev ui11_backend/ui11_text) behind the unchanged ui2d request/scene layer.
//  - World: world_stream11 model (TerrainWorld / PropWorld: the same streaming, culling and residency decisions as the
//    D3D9 runtime) drawn with the original effects as SM5 packs (OriginalProgram + PassState), the EnvironmentFrame +
//    SkyRenderer11 sky before terrain, the original environment binding (013a6b70) on every draw, post via post11.
//  - Effects: tracers (fx_tracer11), particles + render-box weather (fx_particle11 / fx_weather11 over the shared
//    particle_forward_core loop), projected splats + spherical lights (light_volumes11 stencil volumes).
//  - Not drawn on DX11 yet (reported once, never drawn through D3D9): see pendingSubsystems().
#include "mod_ocean.hpp"
#include "ocean_state.hpp"
#include "world_renderer.hpp"
#include <chrono>
#include "unity_mirror.hpp"
#include <dxgi1_2.h>
#include "../region_objects.hpp"
#include "../scene_environment.hpp"
#include "../resource_catalog.hpp"
#include "../asset_io.hpp"
#include "../world_transform.hpp"
#include "swapchain.hpp"
#include "world_stream11.hpp"
#include "env_frame.hpp"
#include "env_sky.hpp"
#include "post11_graph.hpp"
#include "ui11_backend.hpp"
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "effect_state.hpp"
#include "legacy_clip.hpp"
#include "d3dx_runtime.hpp"
#include "visual_integration.hpp"
#include "../actor_dispatch.hpp"
#include "../actor_reference_pose.hpp"
#include "../material_resolution.hpp"
#include "../render_assets.hpp"
#include "../texture.hpp"
#include "fx_tracer11.hpp"
#include "fx_weather11.hpp"
#include "fx_particle11.hpp"
#include "light_volumes11.hpp"
#include "../legacy_tracer_requests.hpp"
#include "../particle_forward_core.hpp"
#include "../projected_light.hpp"
#include "../spherical_light.hpp"
#include "../environment_registry.hpp"
#include "mod_shadow.hpp"
#include "mod_water.hpp"
#include "mod_sky.hpp"
#include "mod_image.hpp"
#include "mod_terrain.hpp"
#include "mod_grass.hpp"
#include "mod_buildings.hpp"
#include "mod_tree_models.hpp"
#include "mod_gaia_sky.hpp"
#include "mod_gaia_weather.hpp"
#include "job_pool.hpp"
#include "mod_materials.hpp"
#include "bmp_texture.hpp"
#include "../level.hpp"
#include "mw_profile.hpp"
#include <algorithm>
#include <d3dcompiler.h>
#include <regex>
#include <d3d9.h>
#include <cmath>
#include <cstring>
#include <map>
#include <set>
#include <stdexcept>
#include <unordered_map>
#include <unordered_set>
namespace df64::mw {
namespace {
using Mat=std::array<float,16>;
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("dx11: ")+what);}

// skydome4.x (binary .X, 0129c460) decoded with the original D3DX loader on a NULLREF D3D9 device in system memory:
// a loader only (no D3D9 rendering, no visible window). Same conversion as dx11_dev env_tests Ref9::dome.
bool loadCloudDome(const std::filesystem::path& file,render::MeshData& out,std::vector<env::DomeSubset>& list,std::string& why){
    HWND window=nullptr;
    try{
        const auto bytes=readAsset(file);
        window=CreateWindowExW(0,L"STATIC",L"DF64 dx11 dome loader",WS_POPUP,0,0,8,8,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("loader window");
        dx11::ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 runtime (loader)");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=8;pp.BackBufferFormat=D3DFMT_UNKNOWN;
        dx11::ComPtr<IDirect3DDevice9> device;checked(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_NULLREF,window,D3DCREATE_SOFTWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"NULLREF loader device");
        ID3DXBuffer* materials=nullptr;DWORD materialCount=0;ID3DXMesh* raw=nullptr;
        checked(misc::D3DXRuntime::get().loadMeshFromXInMemory(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_SYSTEMMEM,device.Get(),nullptr,&materials,nullptr,&materialCount,&raw),"skydome4.x");
        if(materials)materials->Release();dx11::ComPtr<ID3DXMesh> mesh;mesh.Attach(raw);
        D3DVERTEXELEMENT9 decl[MAX_FVF_DECL_SIZE]{};checked(mesh->GetDeclaration(decl),"dome declaration");
        out=render::MeshData{};out.stride=mesh->GetNumBytesPerVertex();out.vertexCount=mesh->GetNumVertices();out.indexCount=mesh->GetNumFaces()*3;out.indexFormat=(mesh->GetOptions()&D3DXMESH_32BIT)?render::IndexFormat::UInt32:render::IndexFormat::UInt16;
        for(const auto* e=decl;e->Stream!=0xff;++e){render::Attribute a;a.offset=e->Offset;a.semanticIndex=e->UsageIndex;
            switch(e->Type){case D3DDECLTYPE_FLOAT1:a.format=render::VertexFormat::Float1;break;case D3DDECLTYPE_FLOAT2:a.format=render::VertexFormat::Float2;break;case D3DDECLTYPE_FLOAT3:a.format=render::VertexFormat::Float3;break;case D3DDECLTYPE_FLOAT4:a.format=render::VertexFormat::Float4;break;case D3DDECLTYPE_D3DCOLOR:a.format=render::VertexFormat::Bgra8Unorm;break;default:throw std::runtime_error("dome vertex type not mapped");}
            switch(e->Usage){case D3DDECLUSAGE_POSITION:a.semantic=render::Semantic::Position;break;case D3DDECLUSAGE_NORMAL:a.semantic=render::Semantic::Normal;break;case D3DDECLUSAGE_TEXCOORD:a.semantic=render::Semantic::TexCoord;break;case D3DDECLUSAGE_COLOR:a.semantic=render::Semantic::Color;break;default:throw std::runtime_error("dome vertex usage not mapped");}
            out.attributes.push_back(a);}
        void* p=nullptr;checked(mesh->LockVertexBuffer(D3DLOCK_READONLY,&p),"dome vb");out.vertices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+size_t(out.stride)*out.vertexCount);mesh->UnlockVertexBuffer();
        const size_t indexBytes=out.indexFormat==render::IndexFormat::UInt32?4:2;checked(mesh->LockIndexBuffer(D3DLOCK_READONLY,&p),"dome ib");out.indices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+indexBytes*out.indexCount);mesh->UnlockIndexBuffer();
        DWORD attributes=0;checked(mesh->GetAttributeTable(nullptr,&attributes),"dome attributes");if(!attributes)throw std::runtime_error("dome has no attribute table");
        std::vector<D3DXATTRIBUTERANGE> table(attributes);checked(mesh->GetAttributeTable(table.data(),&attributes),"dome attribute table");
        const DWORD subsets=materialCount>attributes?materialCount:attributes;list.clear();
        for(DWORD s=0;s<subsets;++s){env::DomeSubset d;for(const auto& r:table)if(r.AttribId==s){d.firstFace=r.FaceStart;d.faceCount=r.FaceCount;}list.push_back(d);}
        mesh.Reset();device.Reset();api.Reset();DestroyWindow(window);return true;
    }catch(const std::exception& e){why=e.what();if(window)DestroyWindow(window);return false;}
}

// ---- actor helpers (dx11_dev actor_visual_tests.cpp, proven against the D3D9 VisualRenderer) ----
float guidUnique(uint64_t guid){const uint64_t hash=guid*0x08088405ull+1;const uint32_t lo=static_cast<uint32_t>(hash);const uint32_t mixed=static_cast<uint32_t>((uint64_t(lo)*0x7fffffffull)>>32);return static_cast<float>(mixed)*(1.0f/2147483647.0f);}
std::string lowerCase(std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;}
const ResourceRecord* actorTextureRecord(const ResourceCatalog& catalog,const std::string& name){const auto* r=catalog.byName(name);
    if(r&&lowerCase(std::filesystem::path(r->name).extension().string())!=".dds")if(const auto* dds=resolveDdsTexture(catalog,name))r=dds;
    if(!r)r=resolveDdsTexture(catalog,name);if(!r){std::string path=name;for(auto& c:path)if(c=='\\')c='/';r=catalog.byName("texture/"+path);}
    if(!r)throw std::runtime_error("visual texture missing: "+name);return r;}
bool stageTextureClaim(const std::string& handler,std::string& sampler,std::string& semantic){std::smatch m;static const std::regex form(R"(^df64_actor_stage_texture: sampler (\w+) <- \w+ \((\w+)\);)");if(!std::regex_search(handler,m,form))return false;sampler=m[1];semantic=m[2];return true;}
// Reflected SM5 sampler name -> authored texture semantic, from the pack's preprocessed original source.
std::map<std::string,std::string> samplerSemantics(const std::string& source){
    std::map<std::string,std::string> textureSemantic,out;const std::regex tex(R"(\btexture\s+(\w+)\s*:\s*(\w+)\s*;)"),smp(R"(\bsampler\w*\s+(\w+)\s*=\s*sampler_state\s*\{([^}]*)\})"),bind(R"(\btexture\s*=\s*[<(]\s*(\w+)\s*[>)])",std::regex::icase);
    for(std::sregex_iterator i(source.begin(),source.end(),tex),e;i!=e;++i)textureSemantic[(*i)[1]]=(*i)[2];
    for(std::sregex_iterator i(source.begin(),source.end(),smp),e;i!=e;++i){const std::string body=(*i)[2];std::smatch m;if(std::regex_search(body,m,bind)){const auto f=textureSemantic.find(m[1]);if(f!=textureSemantic.end())out[(*i)[1]]=f->second;}}
    return out;}
// ---- ENHANCED helpers (INTEGRATION_SLICE4_5.md) ----
struct SavedTargets {ID3D11RenderTargetView* rt[2]{};ID3D11DepthStencilView* ds=nullptr;D3D11_VIEWPORT vp{};UINT vpCount=1;
    void save(ID3D11DeviceContext* c){c->OMGetRenderTargets(2,rt,&ds);c->RSGetViewports(&vpCount,&vp);}
    void restore(ID3D11DeviceContext* c){UINT n=rt[1]?2u:1u;c->OMSetRenderTargets(n,rt,ds);if(vpCount)c->RSSetViewports(1,&vp);}
    ~SavedTargets(){for(auto* r:rt)if(r)r->Release();if(ds)ds->Release();}};
stream11::PropOptions propOptions(const RegionRendererOptions& o,const EnhancedSettings& e){
    stream11::PropOptions p{o.retainWithinBudget,o.gpuByteBudget,128};p.enhancedProps=e.props;
    if(e.water)p.enhancedWater=[](const std::string& effect){return mod::waterKindForEffect(effect)!=mod::WaterKind::None;};
    return p;}
std::array<float,6> transformBox(const std::array<float,6>& b,const Mat& w){
    std::array<float,6> out{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
    for(int i=0;i<8;++i){const float x=i&1?b[3]:b[0],y=i&2?b[4]:b[1],z=i&4?b[5]:b[2];
        const float p[3]{x*w[0]+y*w[4]+z*w[8]+w[12],x*w[1]+y*w[5]+z*w[9]+w[13],x*w[2]+y*w[6]+z*w[10]+w[14]};
        for(int k=0;k<3;++k){out[k]=std::min(out[k],p[k]);out[k+3]=std::max(out[k+3],p[k]);}}
    return out;}
std::array<float,6> meshBox(const render::MeshData& m){std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};size_t at=SIZE_MAX;
    for(const auto& a:m.attributes)if(a.semantic==render::Semantic::Position&&a.semanticIndex==0&&(a.format==render::VertexFormat::Float3||a.format==render::VertexFormat::Float4))at=a.offset;
    if(at==SIZE_MAX||!m.stride)return {-1e6f,-1e6f,-1e6f,1e6f,1e6f,1e6f};
    for(uint32_t v=0;v<m.vertexCount;++v){float p[3];std::memcpy(p,m.vertices.data()+size_t(v)*m.stride+at,12);for(int k=0;k<3;++k){box[k]=std::min(box[k],p[k]);box[k+3]=std::max(box[k+3],p[k]);}}
    return box;}
dx11::shadow::Quality shadowQuality(){wchar_t b[16]{};const DWORD n=GetEnvironmentVariableW(L"DF64_SHADOW_QUALITY",b,16);std::wstring v(b,n<16?n:0);for(auto& ch:v)ch=static_cast<wchar_t>(towlower(ch));
    if(v==L"low")return dx11::shadow::Quality::Low;if(v==L"medium")return dx11::shadow::Quality::Medium;if(v==L"ultra")return dx11::shadow::Quality::Ultra;return dx11::shadow::Quality::High;}
// [2026-11-01] Options > Video gamma (Java kjd -> fbx mask 0x800000 fVD, 0.5..2): the original sets the device gamma ramp
// (pow(x, 1/g) over the whole picture, UI included). Flip-model swapchains have no windowed gamma ramp, so the presented
// back buffer is copied once and redrawn through pow(c, 1/g) right before Present. g == 1 = no pass at all (zero cost).
bool envDefined(const wchar_t* name){wchar_t b[4];return GetEnvironmentVariableW(name,b,4)>0;}
class GammaPass {
public:
    explicit GammaPass(dx11::Device& gpu):gpu_(gpu){
        static const char* hlsl=R"HLSL(
cbuffer G : register(b0) { float4 P; };
Texture2D Frame : register(t0);
float4 VS(uint id:SV_VertexID):SV_Position{ float2 p=float2((id<<1)&2,id&2); return float4(p*float2(2,-2)+float2(-1,1),0,1); }
float4 PS(float4 pos:SV_Position):SV_Target{ float4 c=Frame.Load(int3(pos.xy,0)); return float4(pow(saturate(c.rgb),P.xxx),c.a); }
)HLSL";
        const auto compile=[&](const char* entry,const char* target){dx11::ComPtr<ID3DBlob> code,errors;
            if(FAILED(D3DCompile(hlsl,std::strlen(hlsl),"df64_gamma.hlsl",nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))
                throw std::runtime_error(std::string("gamma shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"?"));return code;};
        auto* d=gpu_.device();const auto v=compile("VS","vs_5_0"),p=compile("PS","ps_5_0");
        checked(d->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&vs_),"gamma vs");checked(d->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps_),"gamma ps");
        D3D11_BUFFER_DESC bd{};bd.ByteWidth=16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;checked(d->CreateBuffer(&bd,nullptr,&cb_),"gamma cb");
        D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;ds.DepthFunc=D3D11_COMPARISON_ALWAYS;checked(d->CreateDepthStencilState(&ds,&noDepth_),"gamma depth");
        D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;checked(d->CreateRasterizerState(&rs,&raster_),"gamma raster");}
    // Redraws `back` (through `target`) with pow(c, 1/gamma). Restores every state it touches.
    void apply(ID3D11DeviceContext* c,ID3D11Texture2D* back,ID3D11RenderTargetView* target,float gamma){
        if(!back||!target)return;D3D11_TEXTURE2D_DESC d{};back->GetDesc(&d);if(d.SampleDesc.Count>1)return;
        if(!copy_||desc_.Width!=d.Width||desc_.Height!=d.Height||desc_.Format!=d.Format){copy_.Reset();view_.Reset();
            D3D11_TEXTURE2D_DESC cd=d;cd.MipLevels=1;cd.ArraySize=1;cd.Usage=D3D11_USAGE_DEFAULT;cd.BindFlags=D3D11_BIND_SHADER_RESOURCE;cd.CPUAccessFlags=0;cd.MiscFlags=0;
            checked(gpu_.device()->CreateTexture2D(&cd,nullptr,&copy_),"gamma copy");checked(gpu_.device()->CreateShaderResourceView(copy_.Get(),nullptr,&view_),"gamma view");desc_=d;}
        c->CopyResource(copy_.Get(),back);
        D3D11_MAPPED_SUBRESOURCE map{};checked(c->Map(cb_.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"gamma map");const float p[4]{1.f/gamma,0,0,0};std::memcpy(map.pData,p,16);c->Unmap(cb_.Get(),0);
        // save
        SavedTargets saved;saved.save(c);dx11::ComPtr<ID3D11InputLayout> layout;c->IAGetInputLayout(&layout);D3D11_PRIMITIVE_TOPOLOGY topology{};c->IAGetPrimitiveTopology(&topology);
        dx11::ComPtr<ID3D11VertexShader> vs;dx11::ComPtr<ID3D11PixelShader> ps;dx11::ComPtr<ID3D11GeometryShader> gs;c->VSGetShader(&vs,nullptr,nullptr);c->PSGetShader(&ps,nullptr,nullptr);c->GSGetShader(&gs,nullptr,nullptr);
        dx11::ComPtr<ID3D11Buffer> cb;c->PSGetConstantBuffers(0,1,&cb);dx11::ComPtr<ID3D11ShaderResourceView> srv;c->PSGetShaderResources(0,1,&srv);
        dx11::ComPtr<ID3D11BlendState> blend;float factor[4]{};UINT mask=0;c->OMGetBlendState(&blend,factor,&mask);dx11::ComPtr<ID3D11DepthStencilState> depth;UINT ref=0;c->OMGetDepthStencilState(&depth,&ref);
        dx11::ComPtr<ID3D11RasterizerState> raster;c->RSGetState(&raster);
        // draw
        c->OMSetRenderTargets(1,&target,nullptr);const D3D11_VIEWPORT vp{0,0,static_cast<float>(d.Width),static_cast<float>(d.Height),0,1};c->RSSetViewports(1,&vp);
        c->OMSetBlendState(nullptr,nullptr,0xffffffff);c->OMSetDepthStencilState(noDepth_.Get(),0);c->RSSetState(raster_.Get());
        c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->VSSetShader(vs_.Get(),nullptr,0);c->GSSetShader(nullptr,nullptr,0);c->PSSetShader(ps_.Get(),nullptr,0);
        ID3D11Buffer* b=cb_.Get();c->PSSetConstantBuffers(0,1,&b);ID3D11ShaderResourceView* t=view_.Get();c->PSSetShaderResources(0,1,&t);
        c->Draw(3,0);
        // restore
        ID3D11ShaderResourceView* oldSrv=srv.Get();c->PSSetShaderResources(0,1,&oldSrv);ID3D11Buffer* oldCb=cb.Get();c->PSSetConstantBuffers(0,1,&oldCb);
        c->VSSetShader(vs.Get(),nullptr,0);c->PSSetShader(ps.Get(),nullptr,0);c->GSSetShader(gs.Get(),nullptr,0);c->IASetInputLayout(layout.Get());c->IASetPrimitiveTopology(topology);
        c->OMSetBlendState(blend.Get(),factor,mask);c->OMSetDepthStencilState(depth.Get(),ref);c->RSSetState(raster.Get());saved.restore(c);}
private:
    dx11::Device& gpu_;dx11::ComPtr<ID3D11VertexShader> vs_;dx11::ComPtr<ID3D11PixelShader> ps_;dx11::ComPtr<ID3D11Buffer> cb_;
    dx11::ComPtr<ID3D11DepthStencilState> noDepth_;dx11::ComPtr<ID3D11RasterizerState> raster_;
    dx11::ComPtr<ID3D11Texture2D> copy_;dx11::ComPtr<ID3D11ShaderResourceView> view_;D3D11_TEXTURE2D_DESC desc_{};
};
// ---- PERF P5 (DF64_PROFILE=1 only): prop / shadow pass CPU breakdown (QPC) + GPU timestamps ----
double qpcMs(){static const double inv=[](){LARGE_INTEGER f;QueryPerformanceFrequency(&f);return 1000.0/static_cast<double>(f.QuadPart);}();LARGE_INTEGER c;QueryPerformanceCounter(&c);return static_cast<double>(c.QuadPart)*inv;}
struct PassPerf {
    enum Bucket {Build,Uploads,Resolve,Uniforms,State,Bind,Draw,Evict,Sort,InstanceData,PropsTotal,ShadowTotal,ShadowTerrain,ShadowProps,ShadowActors,Spatial,Objects,Lifetime,
        Cull,PrepareTotal,PrepareTerrain,CasterSelect,Grass,Sky,ResolveSerial,ResolveTrees,Count};
    static const char* name(int b){static const char* n[]={"build","uploads","resolve","uniforms","state","bind","draw","evict","sort","instance_data","props_total","shadow_total","shadow_terrain","shadow_props","shadow_actors","build_spatial","build_objects","build_lifetime",
        "build_cull_parallel","prepare_total","prepare_terrain","caster_select","grass","sky","resolve_serial","resolve_trees"};return n[b];}
    static bool shadowBucket(int b){return (b>=ShadowTotal&&b<=ShadowActors)||b==CasterSelect;}
    double ms[Count]{};uint64_t frames=0,shadowFrames=0,draws=0,drawCalls=0,instances=0,casterCalls=0,casterInstances=0,programChanges=0,stateChanges=0,textureChanges=0,binds=0,uploads=0,uploadBytes=0,blended=0;
    double gpuProps=0,gpuShadow=0;uint64_t gpuFrames=0,cascadesRendered=0,treeDraws=0;
};
// Ring of timestamp sets (shadow begin/end, props begin/end) read back without stalling (D3D11_ASYNC_GETDATA_DONOTFLUSH).
class GpuPassTimer {
    struct Slot {dx11::ComPtr<ID3D11Query> disjoint,stamp[4];bool open=false,pending=false,used[4]{};};
    std::array<Slot,8> slots_;size_t frame_=0;bool ready_=false;
public:
    void init(ID3D11Device* d){D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};D3D11_QUERY_DESC t{D3D11_QUERY_TIMESTAMP,0};
        for(auto& s:slots_){if(FAILED(d->CreateQuery(&q,&s.disjoint)))return;for(auto& x:s.stamp)if(FAILED(d->CreateQuery(&t,&x)))return;}ready_=true;}
    bool ready()const{return ready_;}
    // Called once per frame before the first mark: closes the previous slot and collects finished ones into the stats.
    void beginFrame(ID3D11DeviceContext* c,PassPerf& perf){if(!ready_)return;
        auto& prev=slots_[frame_%slots_.size()];if(prev.open){c->End(prev.disjoint.Get());prev.open=false;prev.pending=true;}
        for(auto& s:slots_){if(!s.pending)continue;D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};if(c->GetData(s.disjoint.Get(),&dj,sizeof dj,D3D11_ASYNC_GETDATA_DONOTFLUSH)!=S_OK)continue;
            uint64_t v[4]{};bool ok=true;for(int k=0;k<4;++k)if(s.used[k]&&c->GetData(s.stamp[k].Get(),&v[k],sizeof v[k],D3D11_ASYNC_GETDATA_DONOTFLUSH)!=S_OK)ok=false;if(!ok)continue;
            s.pending=false;if(dj.Disjoint||!dj.Frequency)continue;const double f=1000.0/static_cast<double>(dj.Frequency);
            if(s.used[0]&&s.used[1])perf.gpuShadow+=static_cast<double>(v[1]-v[0])*f;if(s.used[2]&&s.used[3])perf.gpuProps+=static_cast<double>(v[3]-v[2])*f;++perf.gpuFrames;}
        ++frame_;auto& s=slots_[frame_%slots_.size()];if(s.pending||s.open)return;   // still in flight: skip this frame
        for(auto& u:s.used)u=false;c->Begin(s.disjoint.Get());s.open=true;}
    void mark(ID3D11DeviceContext* c,int k){if(!ready_)return;auto& s=slots_[frame_%slots_.size()];if(!s.open)return;c->End(s.stamp[k].Get());s.used[k]=true;}
};
class DX11Backend;
class DX11WorldRenderer final:public WorldRenderer {
public:
    DX11WorldRenderer(dx11::Device& gpu,uint32_t width,uint32_t height,uint32_t anisotropy,const WorldRenderData& data,const RegionRendererOptions& options,std::string& pending,const EnhancedSettings& enhanced)
        :gpu_(gpu),width_(width),height_(height),data_(data),enh_(enhanced),
         gaps_(options.gapLog.parent_path()/(options.gapLog.stem().wstring()+L"_dx11"+options.gapLog.extension().wstring())),
         terrain_(assets_,gaps_,3,1),   // GameWorld: evict when frameIndex-use > 3, frameIndex starts at 1
         props_(assets_,gaps_,propOptions(options,enhanced)){
        packs_={portRoot()/L"dx11_dev/out/fixed_function",portRoot()/L"dx11_dev/out_world/stream_effects/fixed_function"};
        if(enh_.props)packs_.push_back(portRoot()/L"dx11_dev/out_mod_props/packs");
        std::string on;
        if(enh_.water){try{water_=std::make_unique<mod::WaterRenderer11>(gpu_);sceneTargets_=std::make_unique<mod::SceneTargets11>(gpu_,width_,height_);on+=" water";}
            catch(const std::exception& e){water_.reset();sceneTargets_.reset();enh_.water=false;logWarn("GameWorld",std::string("enhanced water unavailable: ")+e.what());}}
        if(enh_.sky){try{enhancedSky_=std::make_unique<mod::EnhancedSky11>(gpu_);on+=" sky";}catch(const std::exception& e){enhancedSky_.reset();enh_.sky=false;logWarn("GameWorld",std::string("enhanced sky unavailable: ")+e.what());}}
        if(enh_.shadows){shadowSettings_.quality=shadowQuality();on+=std::string(" shadows(")+dx11::shadow::name(shadowSettings_.quality)+")";}
        if(enh_.props)on+=" props";
        terrainOverrides_=modterrain::TerrainTextureOverrides(enh_.terrain,modterrain::defaultAssetRoot());
        if(enh_.terrain){on+=" terrain("+std::to_string(terrainOverrides_.availableCount())+"/"+std::to_string(modterrain::overrides().size())+")";
            if(!terrainOverrides_.availableCount())logWarn("GameWorld","enhanced terrain textures: no files under "+terrainOverrides_.assetRoot().string());}
        if(enh_.grass){   // MOD_GRASS (dx11_dev/MOD_GRASS_INTEGRATION.md): density/distance from DF64_GRASS_DENSITY/DISTANCE
            try{grassSettings_=mod::grass::settingsFromEnvironment();grassSettings_.enabled=grassSettings_.density>0;grassBase_=grassSettings_;
                if(grassSettings_.enabled){grass_=std::make_unique<mod::grass::GrassRenderer11>(gpu_);
                    grassMaterials_=mod::grass::buildMaterialTable(assets_.materials,[&](uint32_t id){return grassColour(id);});
                    on+=" grass(density "+std::to_string(grassSettings_.density).substr(0,4)+", "+std::to_string(int(grassSettings_.distance))+" m)";}}
            catch(const std::exception& e){grass_.reset();enh_.grass=false;logWarn("GameWorld",std::string("enhanced grass unavailable: ")+e.what());}}
        // MOD_BUILDINGS (dx11_dev/MOD_BUILDINGS_INTEGRATION.md): opt-in only (DF64_BUILDING_TEXTURES / <EnhancedBuildingTextures>).
        buildingOverrides_=modbuildings::BuildingTextureOverrides(enh_.buildings,modbuildings::defaultAssetRoot());
        if(enh_.buildings){on+=" buildings("+std::to_string(buildingOverrides_.availableCount())+"/"+std::to_string(modbuildings::overrides().size())+")";
            if(!buildingOverrides_.availableCount())logWarn("GameWorld","enhanced building textures: no files under "+buildingOverrides_.assetRoot().string());}
        // MOD_TREE_MODELS (dx11_dev/MOD_TREE_MODELS_INTEGRATION.md): name-swap replacement meshes; none present = originals.
        if(enh_.treeModels){try{treeModels_=modtreemodels::Library::load();on+=" tree-models("+std::to_string(treeModels_.size())+")";}
            catch(const std::exception& e){treeModels_=modtreemodels::Library{};enh_.treeModels=false;logWarn("GameWorld",std::string("enhanced tree models unavailable: ")+e.what());}}
        if(enh_.materials)on+=" materials(hair+lava modern)";
        if(!enh_.fog)on+=" fog-off";if(enh_.viewDistance!=1.f){on+=" view-distance x"+std::to_string(enh_.viewDistance).substr(0,4);clipping_.k*=std::max(1.f,enh_.viewDistance);}
        if(enh_.gaiaSky){try{gaiaSky_=std::make_unique<mod::gaia::GaiaSky11>(gpu_);on+=" gaia-sky";}   // default OFF; wins over the enhanced sky
            catch(const std::exception& e){gaiaSky_.reset();logWarn("GameWorld",std::string("gaia sky unavailable (classic sky): ")+e.what());}}
        if(enh_.gaiaWeather){try{weather_=std::make_unique<mod::gaia_weather::GaiaWeather11>(gpu_);moonFade_=std::make_unique<mod::gaia_weather::MoonFade11>(gpu_);on+=" gaia-weather";}   // default OFF
            catch(const std::exception& e){weather_.reset();moonFade_.reset();logWarn("GameWorld",std::string("gaia weather unavailable: ")+e.what());}}
        // MOD_MATERIALS: hairshader / lavashadersoft use the out_mod_materials packs on DX11 (classic = the exact original-law
        // packs that replace the rejected skin_effects ones; ENHANCED materials = the modern packs).
        if(!on.empty())logInfo("GameWorld","dx11 enhanced world:"+on);
        D3D11_SAMPLER_DESC sd{};sd.Filter=anisotropy>1?D3D11_FILTER_ANISOTROPIC:D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.MaxAnisotropy=anisotropy>1?std::min<UINT>(anisotropy,16):1;
        sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;sd.ComparisonFunc=D3D11_COMPARISON_NEVER;
        checked(gpu_.device()->CreateSamplerState(&sd,&sampling_),"world sampler");
        if(anisotropy>1)logInfo("GameWorld","texture filtering: anisotropic x"+std::to_string(sd.MaxAnisotropy)+" (dx11)");
        try{
            sky_=std::make_unique<env::SkyRenderer11>(gpu_);
            render::MeshData dome;std::vector<env::DomeSubset> subsets;std::string why;
            if(loadCloudDome(data.root/L"mesh/skydome4.x",dome,subsets,why)){sky_->cloudDome(dome,subsets);domeReady_=true;}
            else{pending+=std::string(pending.empty()?"":", ")+"clouds (skydome4.x: "+why+")";}
            builder_=std::make_unique<env::EnvironmentFrameBuilder>([this](const std::string& name){return sky_->cloudTextureLoads(name);});
        }catch(const std::exception& e){sky_.reset();pending+=std::string(pending.empty()?"":", ")+"sky ("+e.what()+")";
            builder_=std::make_unique<env::EnvironmentFrameBuilder>([](const std::string&){return false;});}
        if(perfOn_)gpuTimer_.init(gpu_.device());
        if(envFlag(L"DF64_PROP_THREADS",true)&&JobPool::defaultWorkers()){pool_=std::make_unique<JobPool>(JobPool::defaultWorkers());props_.jobPool(pool_.get());}
        {   // Audit 3 L3-11: client terrain residency (terrain_residency.hpp); DF64_TERRAIN_RESIDENCY=legacy keeps the 4-frame law.
            const auto o=terrainResidencyFromEnvironment();if(o.timeBased)terrain_.residency(o);
            logInfo("GameWorld",o.timeBased?"dx11 terrain residency: keep "+std::to_string(o.unseenSeconds)+" s unseen or within "+std::to_string(o.prefetchRadius)+" m, budget "+std::to_string(o.budgetBytes>>20)+" MB, loads "+(o.asyncLoad?"on a worker (prefetch ring)":"synchronous")
                :std::string("dx11 terrain residency: legacy (evict after 4 unseen frames, synchronous reads)"));}
        logInfo("GameWorld","dx11 world renderer: "+std::to_string(terrain_.instances().size())+" terrain placements (world_stream11), sky "+(sky_?"SkyRenderer11":"pending")+", clouds "+(domeReady_?"yes":"pending"));
    }
    // ---- environment (EnvironmentFrameBuilder = the frame's single EnvironmentState::beginFrame) ----
    const render::EnvironmentLighting* beginEnvironment(const EnvironmentPass& pass)override{
        env::EnvCamera camera;camera.eye=pass.eye;camera.view=pass.view;camera.projection=pass.projection;
        frame_=builder_->build(*pass.state,pass.totalTime,pass.frameTime,camera);
        if(!domeReady_)frame_.clouds.draw=false;
        const auto classicLighting=frame_.lighting;
        if(gaiaSky_){   // mod_gaia_sky: the builder frame stays the history; the sky draws skyFrame, the world binds litFrame
            try{const auto lights=mod::collectSkyLights(pass.state->requests().registry());gaia_=mod::gaia::evaluate(frame_,lights);
                mod::gaia::GaiaSettings gs;gs.moonsInDaylight=weather_!=nullptr;   // weather: the moon fade decides (MoonFade11)
                gaiaSkyFrame_=mod::gaia::skyFrame(frame_,gaia_,gs);frame_=mod::gaia::litFrame(frame_,gaia_);}
            catch(const std::exception& e){gaiaSky_.reset();logWarn("GameWorld",std::string("gaia sky disabled: ")+e.what());}}
        if(weather_){   // mod_gaia_weather (default OFF): server cloud cover + the live 0x233 boxes of the previous frame
            namespace gw=mod::gaia_weather;
            try{boxObs_.swap(boxObsNext_);boxObsNext_.clear();auto weatherInput=classicLighting;
                if(testCover_>=0&&!adminWeather_){weatherInput.cloudCover=testCover_;weatherInput.cloudThickness=testThickness_;}   // DF64_TEST_WEATHER: local preview sky
                const auto inputs=gw::gatherInputs(weatherInput,pass.totalTime,boxObs_);const auto& st=tracker_.update(inputs,pass.frameTime);
                mod::gaia::TimeOfDayWeights tod;if(gaiaSky_)tod=gaia_.tod;else{const auto lights=mod::collectSkyLights(pass.state->requests().registry());const auto& pc=classicLighting.planetaryColor;
                    tod=mod::gaia::timeOfDayWeights(lights.sun,lights.hasSun,mod::gaia::luminance({pc[0],pc[1],pc[2]}));}
                weatherFrame_=gw::evaluate(st,tod,inputs);frame_.lighting=gw::weatherLighting(frame_.lighting,classicLighting,weatherFrame_);frame_.clearColor=gw::clearColor(frame_.lighting,frame_.clearColor);
                if(gaiaSky_){gaia_=gw::weatherGaiaFrame(gaia_,weatherFrame_,frame_.lighting);gaiaSkyFrame_.lighting=frame_.lighting;}weatherReady_=true;}
            catch(const std::exception& e){weather_.reset();moonFade_.reset();weatherReady_=false;logWarn("GameWorld",std::string("gaia weather disabled: ")+e.what());}}
        ++serial_;envView_=pass.view;envProjection_=pass.projection;envEye_=pass.eye;envTime_=static_cast<float>(pass.totalTime);
        if(perfOn_)perfFrame();
        skyCube_=nullptr;
        if(enhancedSky_&&!gaiaSky_){   // mod_sky: analytic sky lights from the registry planets; only the fog COLOUR changes (visibility stays server-driven)
            try{skyLights_=mod::collectSkyLights(pass.state->requests().registry());
                const mod::V3 serverFog{frame_.lighting.fogColor[0],frame_.lighting.fogColor[1],frame_.lighting.fogColor[2]};skyLights_.tint=serverFog;skyFog_=mod::fogColourFor(skyLights_,serverFog);
                frame_.lighting.fogColor={skyFog_[0],skyFog_[1],skyFog_[2],0};frame_.lighting.packedFogColor=render::packFogColorRgb(skyFog_);if(frame_.clearColor)frame_.clearColor=frame_.lighting.packedFogColor;
                if(water_)skyCube_=enhancedSky_->updateCube(gpu_.context(),skyLights_,skyFog_,envTime_);}   // binds its own targets: beginWorldFrame rebinds next
            catch(const std::exception& e){if(reported_.insert(std::string("enhanced sky|")+e.what()).second)Unimplemented::get().report("dx11 enhanced sky",0,"mod_sky",e.what());}}
        return &frame_.lighting;
    }
    // DF64_FOG=0: after the sky (unchanged) the frame's inherited fog is off for every world material / water / grass.
    size_t drawSky()override{const double s0=perfOn_?qpcMs():0;const auto n=drawSkyPass();if(!enh_.fog)frame_.fogObject=false;if(perfOn_)perf_.ms[PassPerf::Sky]+=qpcMs()-s0;return n;}
    size_t drawSkyPass(){
        if(!sky_)return 0;
        if(weather_&&weatherReady_&&(gaiaSky_||!enhancedSky_)){auto* c=gpu_.context();namespace gw=mod::gaia_weather;   // weather sky: base sky with the moon fade, then the overlay
            try{const auto vp=render::legacySampleGrid(mod::multiply(envView_,envProjection_),width_,height_);size_t count=0;
                const env::EnvironmentFrame full=gaiaSky_?gaiaSkyFrame_:frame_;
                const auto base=[&](const env::EnvironmentFrame& f){if(gaiaSky_)gaiaSky_->draw(c,vp,{envEye_[0],envEye_[1],envEye_[2]},gaia_,width_,height_,false);const auto st=sky_->draw(c,f);count=st.skyObjects+st.planets+st.clouds;};
                const float alpha=weatherFrame_.moonAlpha;
                if(alpha<=.001f||gw::moonDraws(full)==0)base(gw::withoutMoons(full));
                else if(alpha>=.999f)base(full);
                else{ID3D11RenderTargetView* rt=nullptr;ID3D11DepthStencilView* ds=nullptr;c->OMGetRenderTargets(1,&rt,&ds);base(gw::withoutMoons(full));
                    if(rt&&moonFade_&&moonFade_->capture(c,rt)){base(full);moonFade_->composite(c,rt,alpha,width_,height_);c->OMSetRenderTargets(1,&rt,ds);}
                    if(rt)rt->Release();if(ds)ds->Release();}
                {SavedTargets saved;saved.save(c);weather_->drawSky(c,vp,{envEye_[0],envEye_[1],envEye_[2]},weatherFrame_,frame_.lighting,width_,height_,false);saved.restore(c);}
                return count+1;}
            catch(const std::exception& e){if(reported_.insert(std::string("gaia weather sky|")+e.what()).second)Unimplemented::get().report("dx11 gaia weather",0,"sky",e.what());}}
        if(gaiaSky_){auto* c=gpu_.context();
            try{gaiaSky_->draw(c,render::legacySampleGrid(mod::multiply(envView_,envProjection_),width_,height_),{envEye_[0],envEye_[1],envEye_[2]},gaia_,width_,height_,false);
                const auto stats=sky_->draw(c,gaiaSkyFrame_);for(const auto& g:stats.gaps)if(reported_.insert("sky|"+g).second)Unimplemented::get().report("dx11 sky",0,"sky",g);
                return 1+stats.planets+stats.clouds;}
            catch(const std::exception& e){if(reported_.insert(std::string("gaia sky draw|")+e.what()).second)Unimplemented::get().report("dx11 gaia sky",0,"draw",e.what());}}
        if(enhancedSky_){auto* c=gpu_.context();SavedTargets saved;saved.save(c);
            try{const auto vp=render::legacySampleGrid(mod::multiply(envView_,envProjection_),width_,height_);
                enhancedSky_->draw(c,vp,envEye_,skyLights_,skyFog_,envTime_,width_,height_);saved.restore(c);
                const auto stats=sky_->draw(c,mod::cloudsAndPlanetsOnly(frame_));
                for(const auto& g:stats.gaps)if(reported_.insert("sky|"+g).second)Unimplemented::get().report("dx11 sky",0,"sky",g);
                return 1+stats.planets+stats.clouds;}
            catch(const std::exception& e){saved.restore(c);if(reported_.insert(std::string("enhanced sky draw|")+e.what()).second)Unimplemented::get().report("dx11 enhanced sky",0,"draw",e.what());}}
        try{const auto stats=sky_->draw(gpu_.context(),frame_);
            for(const auto& g:stats.gaps)if(reported_.insert("sky|"+g).second)Unimplemented::get().report("dx11 sky",0,"sky",g);
            return stats.skyObjects+stats.planets+stats.clouds;}
        catch(const std::exception& e){if(reported_.insert(std::string("sky!")+e.what()).second)Unimplemented::get().report("dx11 sky",0,"sky pass",e.what());return 0;}
    }
    // ---- terrain (TerrainWorld = GameWorld::drawTerrain decisions) ----
    TerrainPassStats drawTerrain(const std::vector<WorldTerrainInstance>& terrain,const Mat& viewProj,const render::EnvironmentLighting& lighting,uint64_t)override{
        if(!checkedCatalogue_){checkedCatalogue_=true;if(terrain.size()!=terrain_.instances().size())logWarn("GameWorld","dx11 terrain catalogue "+std::to_string(terrain_.instances().size())+" placements vs GameWorld "+std::to_string(terrain.size()));}
        TerrainPassStats stats;auto* context=gpu_.context();
        ensureTerrainFrame(viewProj);const auto& tf=tf_;stats.culled=tf.culled;
        const auto grid=render::legacySampleGrid(viewProj,width_,height_);const auto fogColor=unpack(lighting.packedFogColor&0xffffffu);
        const int root=shadowsActive_?1:0;
        for(const auto index:tf.visible){const auto& instance=terrain_.instances()[index];auto& mesh=terrainMeshes_.at(instance.binding->mesh);const auto world=placementMatrix(instance.placement);
            for(const auto& s:terrain_.subsets(index)){auto& m=materialFor(*s.shader,s.technique,root);
                if(!m.program){gap("terrain",m.error);continue;}auto& program=*m.program;
                program.matrix("REPWorldMatrix",world);program.matrix("REPViewProjectionMatrix",grid);environment(m,lighting);
                bindTerrainTextures(program,s);receiver(m,grid);
                m.state->bind(context,&program,fogColor);program.bind(context);mesh.buffers.draw(context,s.range.firstFace*3,s.range.faceCount*3,layoutFor(mesh,*s.shader,root,m,s.technique));}
            ++stats.drawn;}
        if(grass_){const double g0=perfOn_?qpcMs():0;drawGrass(context,grid,lighting);if(perfOn_)perf_.ms[PassPerf::Grass]+=qpcMs()-g0;}   // MOD_GRASS: after the terrain, before the props (depth tested + written)
        for(const auto& name:tf.evictions){terrainMeshes_.erase(name);if(grass_)for(size_t i=0;i<terrain_.instances().size();++i)if(terrain_.instances()[i].binding->mesh==name)grass_->removeTile(i);}
        terrainSerial_=0;   // consumed
        return stats;
    }
    // ---- enhanced frame preparation: terrain/prop frames resolved once, then the sun shadow cascades ----
    void prepareFrame(const FramePrepare& in)override{
        if(grass_){clearance_.clear();   // MOD_GRASS PvP clearance: actor feet near the camera, nearest first (<= 16)
            if(in.actors&&in.actors->placed)for(const auto& a:*in.actors->placed)clearance_.push_back({a.placement.position[0],a.placement.position[1],a.placement.position[2]});
            const auto e=envEye_;const auto d2=[&](const mod::grass::V3& p){const float x=p[0]-e[0],y=p[1]-e[1],z=p[2]-e[2];return x*x+y*y+z*z;};
            std::sort(clearance_.begin(),clearance_.end(),[&](const auto& a,const auto& b){return d2(a)<d2(b);});if(clearance_.size()>mod::grass::kMaxClearance)clearance_.resize(mod::grass::kMaxClearance);}
        shadowsActive_=false;if(!enh_.shadows||!shadowOption_||(!sceneryShadows_&&!characterShadows_)||!in.lighting||!in.pages)return;   // Options > Video shadows
        auto* c=gpu_.context();const double prepareStart=perfOn_?qpcMs():0;
        struct PrepareTimer {DX11WorldRenderer& r;double start;~PrepareTimer(){if(r.perfOn_)r.perf_.ms[PassPerf::PrepareTotal]+=qpcMs()-start;}} prepareTimer{*this,prepareStart};
        try{ensureTerrainFrame(in.viewProj);if(perfOn_)perf_.ms[PassPerf::PrepareTerrain]+=qpcMs()-prepareStart;ensurePropFrame(*in.pages,in.viewProj,*in.lighting);
            const auto& lighting=*in.lighting;const auto light=render::planetaryLightDir1(lighting);
            const float len=std::sqrt(light[0]*light[0]+light[1]*light[1]+light[2]*light[2]);
            // Projection -> camera shape (D3D LH perspective, row vectors): fov from _22, aspect = _22/_11, near = -_43/_33.
            const auto& p=envProjection_;shadowView_=dx11::shadow::View{envEye_,{envView_[2],envView_[6],envView_[10]},2.f*std::atan(1.f/p[5]),p[5]/p[0],p[10]!=0?-p[14]/p[10]:1.f};
            sun_={light[0],light[1],light[2]};
            const bool lit=len>1e-4f&&light[1]/len<-.03f;   // light travels downward: sun/moon above the horizon
            const auto profile=shadowProfile();
            if(!shadowMaps_)shadowMaps_=std::make_unique<dx11::shadow::ShadowMaps>(gpu_,profile,shadowSettings_);
            const auto fresh=dx11::shadow::cascades(shadowView_,sun_,shadowSettings_,profile);shadowsActive_=true;shadowsLit_=lit;
            if(!lit){cascades_=fresh;shownCascades_.clear();return;}   // receivers bind with shadows disabled (never darker than classic)
            // PERF P7 staggered cascades: cascade 0 every frame, 1 every 2nd, 2 and 3 every 4th (offset); a cascade is also
            // re-rendered when the sun turned (> ~0.25 deg) or its centre/radius drifted (> 5 %) since it was drawn. A skipped
            // slice keeps its last depth AND its matrices (receivers use the matrices it was drawn with), so static shadows
            // stay exact; only actor shadows beyond cascade 0 can lag up to 3 frames. DF64_SHADOW_STAGGER=0 = every frame.
            ++shadowFrame_;const bool sunMoved=std::abs(sun_[0]-shownSun_[0])+std::abs(sun_[1]-shownSun_[1])+std::abs(sun_[2]-shownSun_[2])>.004f*std::max(len,1e-4f);
            std::vector<bool> renderSlice(fresh.size(),true);
            if(staggerOn_&&shownCascades_.size()==fresh.size()&&!sunMoved)for(size_t ci=1;ci<fresh.size();++ci){const auto& a=fresh[ci];const auto& b=shownCascades_[ci];
                const float dx=a.center[0]-b.center[0],dy=a.center[1]-b.center[1],dz=a.center[2]-b.center[2];const bool drift=dx*dx+dy*dy+dz*dz>.0025f*b.radius*b.radius||std::abs(a.radius-b.radius)>.05f*b.radius;
                const bool due=ci==1?(shadowFrame_%2==0):ci==2?(shadowFrame_%4==1):(shadowFrame_%4==3);renderSlice[ci]=drift||due;}
            if(shownCascades_.size()!=fresh.size())shownCascades_=fresh;
            for(size_t ci=0;ci<fresh.size();++ci)if(renderSlice[ci])shownCascades_[ci]=fresh[ci];
            if(renderSlice[0]&&std::all_of(renderSlice.begin(),renderSlice.end(),[](bool r){return r;}))shownSun_=sun_;else if(sunMoved)shownSun_=sun_;
            cascades_=shownCascades_;
            SavedTargets saved;saved.save(c);const double shadowStart=perfOn_?qpcMs():0;if(perfOn_){gpuTimer_.mark(c,0);++perf_.shadowFrames;}
            for(uint32_t ci=0;ci<cascades_.size();++ci){if(!renderSlice[ci])continue;const auto& cs=cascades_[ci];shadowMaps_->beginCascade(c,ci);double lap=perfOn_?qpcMs():0;if(perfOn_)++perf_.cascadesRendered;
                // terrain casters (Options > Video scenery shadows)
                if(sceneryShadows_)for(const auto index:tf_.visible){const auto& instance=terrain_.instances()[index];const auto& pos=instance.placement.position;const auto& b=instance.box;
                    if(!dx11::shadow::intersects(cs,{b[0]+pos[0],b[1]+pos[1],b[2]+pos[2],b[3]+pos[0],b[4]+pos[1],b[5]+pos[2]}))continue;
                    auto& mesh=terrainMeshes_.at(instance.binding->mesh);const auto world=placementMatrix(instance.placement);
                    for(const auto& s:terrain_.subsets(index)){auto& classic=material(s.shader->name(),s.effect,s.technique,0);if(!classic.program)continue;
                        const bool cutout=classic.resolved.alphaTest;auto& m=material(s.shader->name(),s.effect,cutout?1u:0u,2);if(!m.program)continue;
                        m.program->matrix("REPWorldMatrix",world);m.program->matrix("REPViewProjectionMatrix",cs.viewProjection);m.program->matrix("REPViewMatrix",cs.view);m.program->matrix("REPProjectionMatrix",cs.projection);
                        env::SkyRenderer11::bindEnvironment(*m.program,lighting);if(cutout)bindTerrainTextures(*m.program,s);
                        shadowMaps_->bindCaster(c,*m.program,cutout,classic.resolved);mesh.buffers.draw(c,s.range.firstFace*3,s.range.faceCount*3,layout(mesh,s.shader->name()+"#cast"+std::to_string(cutout),m,cutout?1u:0u));++casterDraws_;}}
                if(perfOn_){const double now=qpcMs();perf_.ms[PassPerf::ShadowTerrain]+=now-lap;lap=now;}
                // prop casters (water and enhanced water never cast)
                drawnTrees_.clear();drawnTreeKeys_.clear();
                if(!sceneryShadows_){}
                else if(batchOn_)drawCastersBatched(c,ci,cs,in.time,in.delta,lighting);
                else for(const auto& d:pf_.draws){if(d.water||d.enhancedWater)continue;const auto mb=propBoxes_.find(d.mesh);if(mb!=propBoxes_.end()&&!dx11::shadow::intersects(cs,transformBox(mb->second,d.world)))continue;
                    if(const auto* model=treeModel(d)){if(drawnTrees_.insert({d.guid,d.mesh}).second)drawTreeModel(*model,d,cs.viewProjection,cs.projection,in.time,in.delta,lighting,{},2,&cs);continue;}
                    const auto& shader=*d.shader;auto& classic=material(shader.name(),ResourceCatalog::normalizeName(shader.effect()),shader.defaultTechnique(),0);if(!classic.program)continue;
                    const bool cutout=classic.resolved.alphaTest;auto& m=material(shader.name(),ResourceCatalog::normalizeName(shader.effect()),cutout?1u:0u,2);if(!m.program)continue;
                    bindPropDraw(*m.program,d,cs.viewProjection,cs.projection,cs.view,in.time,in.delta,lighting,nullptr);
                    shadowMaps_->bindCaster(c,*m.program,cutout,classic.resolved);auto& mesh=propMeshes_.at(d.mesh);mesh.buffers.draw(c,d.range.firstFace*3,d.range.faceCount*3,layout(mesh,shader.name()+"#cast"+std::to_string(cutout),m,cutout?1u:0u));++casterDraws_;if(perfOn_){++perf_.casterCalls;++perf_.casterInstances;}}
                if(perfOn_){const double now=qpcMs();perf_.ms[PassPerf::ShadowProps]+=now-lap;lap=now;}
                // actor casters (Options > Video character shadows)
                if(characterShadows_&&in.actors&&in.actors->placed&&!in.actors->placed->empty()){auto pass=*in.actors;pass.viewProj=cs.viewProjection;pass.view=cs.view;pass.projection=cs.projection;actorLoop(pass,2,&cs);}
                if(perfOn_)perf_.ms[PassPerf::ShadowActors]+=qpcMs()-lap;}
            shadowMaps_->endShadowPass(c);saved.restore(c);if(perfOn_){gpuTimer_.mark(c,1);perf_.ms[PassPerf::ShadowTotal]+=qpcMs()-shadowStart;}}
        catch(const std::exception& e){shadowsActive_=false;if(reported_.insert(std::string("shadow|")+e.what()).second)Unimplemented::get().report("dx11 enhanced shadows",0,"mod_shadow",e.what());}
    }
    void propCamera(const RegionCamera* camera)override{if(camera)camera_=*camera;}
    // ---- streamed props + water (PropWorld = RegionRenderer::drawStreamed decisions) ----
    RegionDrawStats drawProps(const std::vector<RegionPageView>& pages,const Mat& viewProj,float time,float delta,const render::EnvironmentLighting& lighting)override{
        auto* context=gpu_.context();const double propsStart=perfOn_?qpcMs():0;if(perfOn_){gpuTimer_.mark(context,2);++perf_.frames;}
        ensurePropFrame(pages,viewProj,lighting);const auto& pf=pf_;
        const auto grid=render::legacySampleGrid(viewProj,width_,height_),projection=render::legacySampleGrid(camera_.projection,width_,height_);
        const auto fogColor=unpack(lighting.packedFogColor&0xffffffu);const int root=shadowsActive_?1:0;
        std::vector<const stream11::PropDraw*> waterDraws;
        drawnTrees_.clear();drawnTreeKeys_.clear();
        oceanOn_=ocean::modern()&&!oceanFailed_;   // modern ocean: the server said so (login line) - flat sea meshes are skipped, the wave grid is drawn instead
        if(oceanOn_&&!ocean_){try{if(!sceneTargets_)sceneTargets_=std::make_unique<mod::SceneTargets11>(gpu_,width_,height_);ocean_=std::make_unique<mod::OceanRenderer11>(gpu_);logInfo("GameWorld","modern ocean renderer on (dx11_dev/src/mod_ocean.cpp)");}
            catch(const std::exception& e){ocean_.reset();oceanFailed_=true;oceanOn_=false;logWarn("GameWorld",std::string("modern ocean renderer unavailable (flat water kept): ")+e.what());}}
        if(batchOn_)drawPropsBatched(context,pf,grid,projection,fogColor,root,time,delta,lighting,waterDraws);
        else for(const auto& d:pf.draws){const auto& shader=*d.shader;
            if(oceanOn_&&(d.water||d.enhancedWater)&&seaMesh(d))continue;   // modern ocean draws the sea itself
            if(d.enhancedWater){waterDraws.push_back(&d);continue;}
            if(const auto* model=treeModel(d)){if(drawnTrees_.insert({d.guid,d.mesh}).second)drawTreeModel(*model,d,grid,projection,time,delta,lighting,fogColor,root,nullptr);continue;}
            double t0=perfOn_?qpcMs():0,t1=0;const auto lap=[&](int b){if(!perfOn_)return;t1=qpcMs();perf_.ms[b]+=t1-t0;t0=t1;};
            const int r=d.water?0:root;auto& m=materialFor(shader,shader.defaultTechnique(),r);
            if(!m.program){gap("prop",m.error);continue;}auto& program=*m.program;auto& mesh=propMeshes_.at(d.mesh);auto* inputLayout=layoutFor(mesh,shader,r,m,shader.defaultTechnique());lap(PassPerf::Resolve);
            bindPropDraw(program,d,grid,projection,camera_.view,time,delta,lighting,&m);receiver(m,grid);lap(PassPerf::Uniforms);
            m.state->bind(context,&program,fogColor);lap(PassPerf::State);program.bind(context);lap(PassPerf::Bind);mesh.buffers.draw(context,d.range.firstFace*3,d.range.faceCount*3,inputLayout);lap(PassPerf::Draw);
            if(perfOn_){++perf_.draws;++perf_.drawCalls;++perf_.instances;if(&program!=perfLastProgram_)++perf_.programChanges;perfLastProgram_=&program;}}
        if(!waterDraws.empty()&&water_)drawEnhancedWater(waterDraws,grid,lighting);
        if(oceanOn_&&ocean_)drawOcean(grid,lighting);
        const double evictStart=perfOn_?qpcMs():0;
        if(!pf.meshEvictions.empty())meshByKey_.clear();
        if(!pf.meshEvictions.empty()||!pf.textureEvictions.empty()||!pf.effectEvictions.empty())++resolveGen_;
        for(const auto& name:pf.meshEvictions){propMeshes_.erase(name);waterMeshes_.erase(name);propBoxes_.erase(name);}
        for(const auto id:pf.textureEvictions)propTextures_.erase(id);
        if(!pf.effectEvictions.empty()){materialFast_.clear();instFast_.clear();for(auto& [n,mesh]:terrainMeshes_)mesh.quick.clear();for(auto& [n,mesh]:propMeshes_){mesh.quick.clear();mesh.instanced.clear();}for(auto& [n,t]:treeGpu_)t.mesh.instanced.clear();}
        for(const auto& name:pf.effectEvictions){propEffects_.erase(name);for(auto it=materials_.begin();it!=materials_.end();)if(std::get<0>(it->first)==name)it=materials_.erase(it);else ++it;
            for(auto it=instMaterials_.begin();it!=instMaterials_.end();)if(std::get<0>(it->first)==name)it=instMaterials_.erase(it);else ++it;}
        propSerial_=0;
        if(perfOn_){const double now=qpcMs();perf_.ms[PassPerf::Evict]+=now-evictStart;perf_.ms[PassPerf::PropsTotal]+=now-propsStart;gpuTimer_.mark(context,3);}
        const auto& s=pf.stats;RegionDrawStats r;
        r.instances=s.instances;r.subsets=s.subsets;r.unsupportedSubsets=s.unsupportedSubsets;r.missingTextures=s.missingTextures;r.unresolvedInstances=s.unresolvedInstances;
        r.cachedMeshes=s.cachedMeshes;r.cachedTextures=s.cachedTextures;r.cachedEffects=s.cachedEffects;r.culledInstances=s.culledInstances;r.meshUploads=s.meshUploads;r.meshEvictions=s.meshEvictions;
        r.textureUploads=s.textureUploads;r.textureEvictions=s.textureEvictions;r.effectEvictions=s.effectEvictions;r.notInserted=s.notInserted;r.toleratedGaps=s.toleratedGaps;r.budgetEvictions=s.budgetEvictions;
        r.meshBytes=s.meshBytes;r.textureBytes=s.textureBytes;
        return r;
    }
    std::pair<size_t,size_t> drawTracers(tracers::System& system,uint64_t frame,double total,const std::array<float,4>& camera,const Mat& viewProj,const render::EnvironmentLighting& lighting,const std::function<bool(uint64_t)>& visible)override{
        std::pair<size_t,size_t> out{0,0};if(system.entries().empty())return out;
        auto* c=gpu_.context();
        if(!tracer_){if(tracerFailed_)return out;
            try{tracer_=std::make_unique<dx11::Tracer11>(gpu_,portRoot()/L"dx11_dev/out_fx/fx_effects");tracerRing_=std::make_unique<dx11::TransientRing>(gpu_,D3D11_BIND_VERTEX_BUFFER,1u<<16,64u<<20);}
            catch(const std::exception& e){tracerFailed_=true;Unimplemented::get().report("dx11 tracer",295,"fx_tracer11",e.what());return out;}}
        dx11::FxFrame f;f.viewProjection=viewProj;f.width=width_;f.height=height_;f.fogParams=lighting.fogParams;f.packedFogColor=unpack(lighting.packedFogColor&0xffffffu);
        ID3D11RenderTargetView* rt=nullptr;ID3D11DepthStencilView* ds=nullptr;c->OMGetRenderTargets(1,&rt,&ds);f.target=rt;f.depth=ds;
        std::vector<tracers::System::Entry*> ordered;for(auto& item:system.entries())ordered.push_back(&item.second);
        std::sort(ordered.begin(),ordered.end(),[](const auto* a,const auto* b){return a->order<b->order;});
        try{for(auto* entry:ordered){if(visible&&!visible(entry->anchor))continue;
                entry->model.update(frame,total,camera);const auto vertices=entry->model.vertices();if(vertices.empty())continue;
                if(tracer_->draw(c,*tracerRing_,vertices,f)){++out.first;out.second+=vertices.size();}}}
        catch(...){if(rt)rt->Release();if(ds)ds->Release();throw;}
        if(rt)rt->Release();if(ds)ds->Release();
        return out;
    }
    // ---- projected lights (blood splats): ProjectedRenderer::draw (groups by palette slot, order(), staticOnly) ----
    LightPassStats drawProjected(const lights::ProjectedLights& lights,const Mat& view,const Mat& vp,bool staticOnly)override{
        LightPassStats stats;std::array<std::vector<const lights::ProjectedLight*>,3> groups;
        size_t budget=maxBloodstains_;   // Options > Video max bloodstains (fbx 0x40000): the first N in the original order
        for(auto id:lights.order()){const auto& p=lights.all().at(id);if(!p.on||p.staticOnly!=staticOnly)continue;if(p.color<0||p.color>2){++stats.invalidPalette;continue;}if(!budget)break;--budget;groups[size_t(p.color)].push_back(&p);}
        if(std::all_of(groups.begin(),groups.end(),[](const auto& g){return g.empty();}))return stats;
        ensureVolumes();auto* c=gpu_.context();SavedTargets bound;bound.save(c);if(!bound.ds)throw std::runtime_error("dx11 projected lights: no depth-stencil target");
        const auto grid=render::legacySampleGrid(vp,width_,height_);
        for(size_t group=0;group<groups.size();++group){if(groups[group].empty())continue;volumes_->clearStencil(c,bound.ds);
            for(const auto* light:groups[group])try{volumes_->splat(c,splatMesh(light->mesh),view,grid,projectedWorld(*light),light->position);++stats.drawn;}catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}
            volumes_->composite(c,dx11::lightvol::StencilVolumes11::Kind::Splat,dx11::lightvol::packPalette(lights.palette()[group]));}
        return stats;
    }
    // ---- spherical lights: SphereRenderer::draw (outer palette groups 0..7 with the slot-3 lerp, then inner glows) ----
    LightPassStats drawSpheres(const lights::Spheres& spheres,const Mat& view,const Mat& vp,const render::LightPalette* palette,double totalTime)override{
        LightPassStats stats;std::array<std::vector<const lights::Sphere*>,8> groups;bool inner=false;
        size_t outerBudget=maxDynamicLights_,innerBudget=maxDynamicLights_;   // Options > Video max dynamic lights (fbx 0x20000)
        for(const auto& pair:spheres.all()){const auto& light=pair.second;inner|=light.on&&light.innerOn;if(!light.on||!light.outerOn)continue;if(!outerBudget)continue;--outerBudget;if(!palette||light.outerColor<0||light.outerColor>7){++stats.outerPending;continue;}groups[static_cast<size_t>(light.outerColor)].push_back(&light);}
        const bool outer=std::any_of(groups.begin(),groups.end(),[](const auto& g){return !g.empty();});
        if(!outer&&!inner)return stats;
        ensureVolumes();auto* c=gpu_.context();const auto grid=render::legacySampleGrid(vp,width_,height_);
        if(palette&&outer){
            std::array<float,4> lerp{};const float t=static_cast<float>(std::abs(std::sin(totalTime*double(palette->lerpFrequency))));for(size_t k=0;k<4;++k)lerp[k]=palette->lerpColorStart[k]+(palette->lerpColorEnd[k]-palette->lerpColorStart[k])*t;
            const std::array<std::array<float,4>,8> colors{palette->color0,palette->color1,palette->color2,lerp,palette->color4,palette->color5,palette->color6,palette->color7};
            SavedTargets bound;bound.save(c);
            for(size_t i=0;i<groups.size();++i){if(groups[i].empty())continue;
                try{if(!bound.ds)throw std::runtime_error("dx11 sphere lights: no depth-stencil target");const auto& mesh=sphereVolume();volumes_->clearStencil(c,bound.ds);
                    for(const auto* light:groups[i])volumes_->sphere(c,mesh,grid,light->position,light->outerRadius);
                    volumes_->composite(c,dx11::lightvol::StencilVolumes11::Kind::Sphere,dx11::lightvol::packPalette(colors[i]));stats.drawn+=groups[i].size();}
                catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}}}
        for(const auto& pair:spheres.all()){const auto& light=pair.second;if(!light.on||!light.innerOn)continue;if(!innerBudget)break;--innerBudget;
            try{glow_->draw(c,glowPolygon(),view,grid,sphereTexture(light.texture),sampling_.Get(),light.position,light.innerColor,light.innerRadius,light.innerIntensity);++stats.innerDrawn;}
            catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}}
        return stats;
    }
    // ---- particles + weather: particle_forward_core::run with the DX11 draws (ForwardRenderer::draw order) ----
    ParticlePassStats drawParticles(const ParticlePass& in)override{
        ParticlePassStats out;if(!in.system||!in.host||!in.lighting)return out;
        auto* c=gpu_.context();particleBudget_=maxParticles_;   // Options > Video max particles (fbx 0x80000): quads drawn per frame
        dx11::FxFrame f;f.viewProjection=in.viewProj;f.width=width_;f.height=height_;f.fogParams=in.lighting->fogParams;f.packedFogColor=unpack(in.lighting->packedFogColor&0xffffffu);
        ID3D11RenderTargetView* rt=nullptr;ID3D11DepthStencilView* ds=nullptr;c->OMGetRenderTargets(1,&rt,&ds);f.target=rt;f.depth=ds;
        try{const auto loop=particles::forward::run(*in.system,weatherState_,*in.host,*in.lighting,[&](uint64_t guid,particles::Emitter& emitter){
                std::visit([&](auto& data){using T=std::decay_t<decltype(data)>;
                    if constexpr(std::is_same_v<T,particles::BoxState>)drawBox(guid,data,in,f);
                    else if constexpr(std::is_same_v<T,particles::Quad>)drawQuad(data,in,f);
                    else drawExplosion(data,in,f);},emitter.data);});
            out.drawn=loop.drawn;out.unsupported=loop.unsupported;out.reasons=loop.reasons;}
        catch(...){if(rt)rt->Release();if(ds)ds->Release();throw;}
        if(rt)rt->Release();if(ds)ds->Release();
        const auto& k=weatherState_.counters();out.weatherEmitters=weatherState_.emitters();out.weatherRays=weatherState_.rays();out.weatherUpdates=k.updates;out.weatherMainQuads=k.mainQuads;out.weatherImpactQuads=k.impactQuads;
        return out;
    }
    void particleBoxStartingDirection(uint64_t guid,const std::array<float,3>& direction)override{weatherState_.startingDirection(guid,direction);}
    // ---- actors (slice 4): the D3D9 VisualRenderer::draw loop with skin_effects packs ----
    ActorPassStats drawActors(const ActorPass& in)override{
        if(in.firstPerson){auto* c=gpu_.context();ID3D11RenderTargetView* rt=nullptr;ID3D11DepthStencilView* ds=nullptr;c->OMGetRenderTargets(1,&rt,&ds);   // camera layer: depth only
            if(ds){c->ClearDepthStencilView(ds,D3D11_CLEAR_DEPTH,1,0);ds->Release();}if(rt)rt->Release();}
        // first person never receives sun shadows (its own near camera layer): classic programs
        return actorLoop(in,shadowsActive_&&!in.firstPerson?1:0,nullptr);
    }
private:
    // The D3D9 VisualRenderer::draw loop with skin_effects packs. mode 0 classic, 1 shadow receivers (enhanced),
    // 2 shadow casters into the current cascade (mod_shadow cast packs; technique 1 = cutout when the material alpha-tests).
    ActorPassStats actorLoop(const ActorPass& in,int mode,const dx11::shadow::Cascade* cascade){
        ActorPassStats stats;auto* c=gpu_.context();auto& visuals=*in.visuals;auto& actors=*in.actors;const auto& lighting=*in.lighting;
        const auto grid=mode==2?in.viewProj:render::legacySampleGrid(in.viewProj,width_,height_),projection=mode==2?in.projection:render::legacySampleGrid(in.projection,width_,height_);
        const auto fogColor=unpack(lighting.packedFogColor&0xffffffu);const auto light=render::planetaryLightDir1(lighting);
        const float time[4]{in.time,in.delta,in.time,std::sin(in.time)};const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
        for(const auto& actor:*in.placed){if(!visuals.renderable(actor.handle)||!visuals.visible(actor.handle))continue;
            try{const auto& visual=visuals.object(actor.handle);const bool animated=actors.contains(actor.handle);const auto pose=animated?visuals.pose(actor.handle):std::vector<ActorMatrix>{};
                const auto placement=visuals.world(actor.handle,actor.placement);const auto world=animated?actorMultiply(actorContainerScale(),placement):placement;
                if(cascade){const std::array<float,6> reach{world[12]-3,world[13]-3,world[14]-3,world[12]+3,world[13]+3,world[14]+3};if(!dx11::shadow::intersects(*cascade,reach))continue;}
                const ActorReferencePose* reference=nullptr;
                if(animated){const auto source=actors.mesh(actor.handle);auto found=references_.find(source.get());
                    if(found==references_.end()||found->second.first.expired())found=references_.insert_or_assign(source.get(),std::make_pair(std::weak_ptr<const StaticMesh>(source),buildActorReferencePose(source->bones))).first;reference=&found->second.second;}
                bool drew=false,partial=false;
                for(size_t partIndex=0;partIndex<visual.parts.size();++partIndex){const auto& part=visual.parts[partIndex];if(!part.visible)continue;const auto& mesh=*part.mesh;
                    if(mesh.animated&&(mesh.skinInfo[0]!=2||mesh.stride!=48))throw std::runtime_error("visual skin layout unsupported");
                    auto cached=actorMeshes_.find(part.mesh.get());
                    if(cached==actorMeshes_.end()||cached->second.first.expired()){Mesh value=upload(prepareMesh(mesh));
                        value.objectBox={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto& v:mesh.positions)for(int k=0;k<3;++k){value.objectBox[k]=std::min(value.objectBox[k],v[k]);value.objectBox[k+3]=std::max(value.objectBox[k+3],v[k]);}
                        cached=actorMeshes_.insert_or_assign(part.mesh.get(),std::make_pair(std::weak_ptr<const StaticMesh>(part.mesh),std::move(value))).first;}
                    auto& gpuMesh=cached->second.second;
                    std::map<uint32_t,std::array<uint32_t,4>> attributes;for(const auto& sm:mesh.skinMaterials)attributes[sm.fields[1]]={sm.fields[2],sm.fields[3],sm.fields[4],sm.fields[5]};
                    for(uint32_t material=0;material<mesh.materials.size();++material)try{   // 2026-10-28: a material that cannot be drawn skips only its own subset (was: the whole actor)
                        const auto* shader=visuals.shader(part.globalEnabled?part.globalShader:part.materialShaders.at(material));if(!shader)throw std::runtime_error("visual shader unresolved");
                        auto& classic=actorProgram(*shader,0,shader->defaultTechnique());if(!classic.program)throw std::runtime_error(classic.error);
                        const bool cutout=classic.resolved.alphaTest;
                        auto* chosen=&classic;
                        if(mode==1){auto& r=actorProgram(*shader,1,shader->defaultTechnique());if(r.program)chosen=&r;}
                        else if(mode==2){auto& r=actorProgram(*shader,2,cutout?1u:0u);if(!r.program)continue;chosen=&r;}
                        auto& p=*chosen;auto& prog=*p.program;const auto& pass=p.data.pass(p.technique,0);
                        // VisualRenderer::bind texture choice: material texture, part override, actor override.
                        std::string textureName;const auto& source=mesh.materials.at(material);if(!source.textureNames.empty())textureName=animationName(source.textureNames[0]);
                        if(const auto t=part.textures.find(material);t!=part.textures.end())textureName=t->second;
                        if(actor.textures){const auto t=actor.textures->find({static_cast<uint32_t>(partIndex),material});if(t!=actor.textures->end())textureName=t->second;}
                        if(mode!=2||cutout){std::map<std::string,std::string> semantics{{"REPTextureDirect",textureName},{"REEnvGlobalEnvironmentMap","texture/env_map.dds"}};
                            for(const auto& req:shader->textures)semantics["REPTexture"+std::to_string(req.slot)]=req.name=="SF_DEFAULT"?textureName:req.name;
                            const auto& samplers=p.samplerSemantic.empty()?classic.samplerSemantic:p.samplerSemantic;
                            for(const auto& [sampler,semantic]:samplers){const auto t=semantics.find(semantic);if(t==semantics.end())continue;prog.texture(sampler,actorTexture(t->second));prog.sampler(sampler,sampling_.Get());}
                            if(p.texture1)for(const auto& req:shader->textures)if(req.slot==1&&req.name!="SF_DEFAULT"){prog.texture(p.texture1,actorTexture(req.name));prog.sampler(p.texture1,sampling_.Get());}}
                        env::SkyRenderer11::bindEnvironment(prog,lighting);prog.floats("REEnvPlanetaryLightDir1",light.data(),3);
                        prog.matrix("REPWorldMatrix",world);prog.matrix("REPViewMatrix",in.view);prog.matrix("REPProjectionMatrix",projection);prog.matrix("REPViewProjectionMatrix",grid);
                        prog.floats("REPTimeParams",time,4);
                        const auto& col=part.materials.at(material);prog.floats("REPMaterialAmbient",col.ambient.data(),4);prog.floats("REPMaterialDiffuse",col.diffuse.data(),4);prog.floats("REPMaterialPower",&col.power,1);
                        const auto& g=part.objectMaterial;prog.floats("REPGlobalMaterialAmbient",g.ambient.data(),4);prog.floats("REPGlobalMaterialDiffuse",g.diffuse.data(),4);prog.floats("REPGlobalMaterialPower",&g.power,1);
                        const float unique=guidUnique(actor.handle);prog.floats("REPGUIDUnique",&unique,1);
                        if(p.hair){   // MOD_MATERIALS hair VS inputs (modmaterials::bindDx11 set): object box, motion lag (near rest), wind
                            static constexpr float lag[3]{0,.01f,0};const auto wind=render::windParams(lighting);const auto wd=render::windDirection(lighting);
                            prog.floats("REBBoundingBoxMin",gpuMesh.objectBox.data(),3);prog.floats("REBBoundingBoxMax",gpuMesh.objectBox.data()+3,3);prog.floats("REPLerpPositionDirection",lag,3);
                            prog.floats("REEnvWindParams",wind.data(),4);prog.floats("REEnvWindDirection",wd.data(),3);}
                        if(mode==1&&p.receiver&&p.boundSerial!=serial_){p.boundSerial=serial_;shadowMaps_->bindReceiver(prog,cascades_,shadowView_,grid,sun_,shadowSettings_,shadowsLit_);}
                        auto& layout=gpuMesh.layouts[p.signature];if(!layout)layout=dx11::originalInputLayout(gpu_,gpuMesh.probe,p.data.programs[pass.vertex].bytecode);
                        const auto draw=[&](const std::array<uint32_t,4>& range){if(!range[1]||uint64_t(range[0]+range[1])*3>mesh.indexCount)throw std::runtime_error("authored subset range outside index buffer");
                            if(mode==2)shadowMaps_->bindCaster(c,prog,cutout,classic.resolved);else if(actorGlow_<1.f)p.state->bindScaledAlpha(c,&prog,fogColor,actorGlow_);else p.state->bind(c,&prog,fogColor);   // mod_image actor_glow: stored glow alpha only
                            prog.bind(c);gpuMesh.buffers.draw(c,range[0]*3,range[1]*3,layout.Get());++stats.subsets;drew=true;};
                        if(mesh.animated){for(const auto& subset:mesh.skinMaterials)if(subset.fields[0]==material){std::vector<ActorMatrix> palette(26,identity);std::array<bool,26> used{};
                                for(const auto& b:subset.boneMapping){if(b[0]>=26||b[1]>=pose.size()||used[b[0]])throw std::runtime_error("visual bone mapping invalid");used[b[0]]=true;palette[b[0]]=actorMultiply(actorMultiply(reference->inverse.at(b[1]),pose[b[1]]),world);}
                                if(!prog.matrixArray("REAnimWorldMatrixArray",palette))throw std::runtime_error("dx11 palette semantic absent: "+shader->effect());draw(attributes.at(subset.fields[1]));}}
                        else{const auto range=meshSubsetRange(mesh,material);draw({range.firstFace,range.faceCount,range.firstVertex,range.vertexCount});}
                    }catch(const std::exception& e){partial=true;++stats.reasons[e.what()];
                        if(reported_.insert(std::string("material|")+e.what()).second)Unimplemented::get().report("dx11 visual render material",0,actor.definition,e.what());}
                }
                if(drew)++stats.drawn;
                if(partial)++stats.unsupported;   // counted once per actor with a skipped subset
            }catch(const std::exception& e){++stats.unsupported;++stats.reasons[e.what()];if(reported_.insert(std::string("actor|")+e.what()).second)Unimplemented::get().report("dx11 visual render",0,actor.definition,e.what());}
        }
        if(mode!=2){for(auto i=actorMeshes_.begin();i!=actorMeshes_.end();)if(i->second.first.expired())i=actorMeshes_.erase(i);else ++i;
            for(auto i=references_.begin();i!=references_.end();)if(i->second.first.expired())i=references_.erase(i);else ++i;}
        return stats;
    }
    // root 0 classic packs, 1 mod_shadow receive packs (fallback classic), 2 mod_shadow cast packs (absent = no caster).
    std::filesystem::path shadowPacks(int root)const{return portRoot()/L"dx11_dev/out_mod_shadow/packs"/(root==1?L"receive":L"cast");}
    struct ActorProgram {render::EffectData data;uint32_t technique=0;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::map<std::string,std::string> samplerSemantic;std::string signature,error;
        render::EffectState resolved;bool receiver=false,hair=false;const char* texture1=nullptr;uint64_t boundSerial=0;};
    ActorProgram& actorProgram(const ShaderDefinition& shader,int root,uint32_t technique){
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& p=actorPrograms_[{shader.name(),fog,root,technique}];if(p.program||!p.error.empty())return p;
        try{const auto stem=std::filesystem::path(ResourceCatalog::normalizeName(shader.effect())).stem();std::filesystem::path dir;
            const auto* mat=modmaterials::effectInfo(ResourceCatalog::normalizeName(shader.effect()));
            if(root){std::error_code ec;if(std::filesystem::exists(shadowPacks(root)/stem/L"effect.dfe",ec))dir=shadowPacks(root)/stem;}
            else if(mat){std::error_code ec;const auto d=modmaterials::packRoot/(enh_.materials?mat->pack:mat->exactPack);if(std::filesystem::exists(d/L"effect.dfe",ec))dir=d;}
            if(dir.empty()&&!root)for(const auto& r:actorPacks_){std::error_code ec;if(std::filesystem::exists(r/stem/L"effect.dfe",ec)){dir=r/stem;break;}}
            if(dir.empty())throw std::runtime_error("dx11 actor pack absent: "+shader.effect());
            p.hair=mat&&mat->hairInputs;p.texture1=mat&&!root?mat->texture1:nullptr;
            p.data=render::readEffectData(readAsset(dir/L"effect.dfe"));p.technique=technique;
            if(p.technique>=p.data.techniques.size()||p.data.techniques[p.technique].passes.size()!=1)throw std::runtime_error("dx11 actor pack: technique not compiled / multipass: "+shader.effect());
            const auto& pass=p.data.pass(p.technique,0);std::vector<dx11::SemanticName> names;for(const auto& v:p.data.uniforms)names.push_back({v.first,v.second});
            p.program=std::make_unique<dx11::OriginalProgram>(gpu_,p.data.programs[pass.vertex].bytecode,p.data.programs[pass.pixel].bytecode,names);
            p.resolved=render::resolveEffectPassState(pass,env::SkyRenderer11::inherited(frame_));p.state=std::make_unique<dx11::PassState>(gpu_,p.resolved);p.receiver=root==1;
            {const auto& vs=p.data.programs[pass.vertex].bytecode;dx11::ComPtr<ID3DBlob> blob;checked(D3DGetInputSignatureBlob(vs.data(),vs.size(),&blob),"VS input signature");p.signature.assign(static_cast<const char*>(blob->GetBufferPointer()),blob->GetBufferSize());}
            std::error_code ec;if(std::filesystem::exists(dir/L"1_wrapped.hlsl",ec)){const auto src=readAsset(dir/L"1_wrapped.hlsl");p.samplerSemantic=samplerSemantics(std::string(src.begin(),src.end()));}
            for(const auto& st:pass.indexed){std::string sampler,semantic;if(stageTextureClaim(st.handler,sampler,semantic))p.samplerSemantic[sampler]=semantic;}}
        catch(const std::exception& e){p.program.reset();p.state.reset();p.error=e.what();if(p.error.empty())p.error="actor effect failed";}
        return p;
    }
    ID3D11ShaderResourceView* actorTexture(const std::string& name){const auto* r=actorTextureRecord(*data_.catalog,name);auto f=actorTextures_.find(r->name);
        if(f==actorTextures_.end()){const auto bytes=readAsset(data_.root/r->name);   // MOD_MATERIALS: BMP (e.g. lava nrand.bmp) with a mip chain
            f=actorTextures_.emplace(r->name,dx11::uploadOriginalTexture(gpu_,bmp::isBmp(bytes)?bmp::decode(bytes,{true}):prepareTexture(readTexture(bytes)))).first;}
        return f->second.Get();}
    struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::string error;render::EffectState resolved;bool receiver=false;uint64_t boundSerial=0;uint32_t seq=0;uint32_t technique=0;
        uint64_t envSerial=0;const render::EnvironmentLighting* envLighting=nullptr;};   // PERF P4: environment bound once per frame
    struct Mesh {dx11::OriginalMesh buffers;render::MeshData probe;std::map<std::string,dx11::ComPtr<ID3D11InputLayout>> layouts;
        std::map<std::pair<const ShaderDefinition*,int>,ID3D11InputLayout*> quick;std::array<float,6> objectBox{};
        std::map<const void*,dx11::ComPtr<ID3D11InputLayout>> instanced;};   // quick: P4 layout lookup without string keys; instanced: PERF P5 per instanced material
    Mesh upload(const render::MeshData& data){Mesh mesh;mesh.buffers=dx11::uploadOriginalMeshBuffers(gpu_,data);mesh.probe=data;mesh.probe.vertexCount=1;mesh.probe.indexCount=1;mesh.probe.vertices.assign(data.stride,0);mesh.probe.indices.assign(data.indexFormat==render::IndexFormat::UInt16?2:4,0);return mesh;}
    // Pass state is resolved against the frame's inherited device state (fog enable from 013cc190): keyed by fog.
    Material& material(const std::string& shader,const std::string& effect,uint32_t technique,int root=0){
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& m=materials_[{shader,fog,root,technique}];
        if(m.program||!m.error.empty()){if(root==1&&!m.program)return material(shader,effect,technique,0);return m;}
        try{auto stem=std::filesystem::path(effect).stem();if(enh_.props&&effect=="sailshader.teq")stem=L"sailshader_mod";   // MOD_PROPS modern wind sail
            std::filesystem::path pack;
            if(root){const auto p=shadowPacks(root)/stem/L"effect.dfe";std::error_code ec;if(std::filesystem::exists(p,ec))pack=p;}
            else for(const auto& r:packs_){const auto p=r/stem/L"effect.dfe";std::error_code ec;if(std::filesystem::exists(p,ec)){pack=p;break;}}
            if(pack.empty())throw std::runtime_error("dx11 effect pack absent: "+effect);
            m.data=render::readEffectData(readAsset(pack));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass/absent technique not routed: "+effect);
            const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});
            m.program=std::make_unique<dx11::OriginalProgram>(gpu_,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);
            auto states=pass.states;if(effect=="water_coast.teq"||effect=="water_mud.teq"){const auto dither=states.find("DitherEnable");if(dither!=states.end()){if(dither->second!="false"&&dither->second!="FALSE")throw std::runtime_error("original water dither enabled needs recovery");states.erase(dither);}}
            m.resolved=render::resolveEffectState(states,pass.indexed,env::SkyRenderer11::inherited(frame_));m.state=std::make_unique<dx11::PassState>(gpu_,m.resolved);m.receiver=root==1;}
        catch(const std::exception& e){m.program.reset();m.state.reset();m.error=e.what();if(m.error.empty())m.error="effect failed";if(root==1)return material(shader,effect,technique,0);}
        return m;
    }
    // PERF P4: material / input-layout lookups keyed by the definition pointer (no per-draw string or tuple-of-string keys).
    // Same materials and layouts as material()/layout(); the caches are dropped whenever materials_ loses entries.
    Material& materialFor(const ShaderDefinition& shader,uint32_t technique,int root){
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& slot=materialFast_[{&shader,fog,root,technique}];
        if(!slot)slot=&material(shader.name(),ResourceCatalog::normalizeName(shader.effect()),technique,root);return *slot;}
    ID3D11InputLayout* layoutFor(Mesh& mesh,const ShaderDefinition& shader,int root,const Material& m,uint32_t technique){
        auto& q=mesh.quick[{&shader,root}];if(!q)q=layout(mesh,shader.name()+"#"+std::to_string(root),m,technique);return q;}
    // The environment uniforms (013a6b70 set) are the same for every draw of a frame: bind them once per program per frame.
    void environment(Material& m,const render::EnvironmentLighting& l){
        if(serial_&&m.envSerial==serial_&&m.envLighting==&l)return;env::SkyRenderer11::bindEnvironment(*m.program,l);m.envSerial=serial_;m.envLighting=&l;}
    ID3D11InputLayout* layout(Mesh& mesh,const std::string& shader,const Material& m,uint32_t technique){auto& l=mesh.layouts[shader];if(!l){const auto& pass=m.data.pass(technique,0);l=dx11::originalInputLayout(gpu_,mesh.probe,m.data.programs[pass.vertex].bytecode);}return l.Get();}
    void gap(const char* what,const std::string& why){if(reported_.insert(std::string(what)+"|"+why).second)Unimplemented::get().report(std::string("dx11 ")+what,0,"effect",why);}
    // ---- enhanced helpers ----
    void ensureTerrainFrame(const Mat& viewProj){if(terrainSerial_==serial_&&serial_)return;
        tf_=terrain_.frame(viewProj);for(const auto& name:tf_.uploads){terrainMeshes_[name]=upload(terrain_.uploadData(name));if(grass_)addGrassTiles(name);}terrainSerial_=serial_;
        if(const auto* r=terrain_.residencyState()){const double now=std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();
            if(now>=nextResidencyLog_){nextResidencyLog_=now+30;const auto& st=r->stats();
                logInfo("GameWorld","dx11 terrain residency: resident "+std::to_string(st.resident)+" ("+std::to_string(st.bytes>>20)+" MB, peak "+std::to_string(st.peakBytes>>20)+" MB), loads sync "+std::to_string(st.syncLoads)+" async "+std::to_string(st.asyncLoads)
                    +", deferred draws "+std::to_string(st.deferredDraws)+", evictions "+std::to_string(st.evictions)+", failures "+std::to_string(st.failures));}}}
    // ---- MOD_GRASS helpers ----
    mod::grass::V3 grassColour(uint32_t id){const mod::grass::V3 fallback{.35f,.35f,.30f};const auto* m=assets_.materials.find(id);if(!m)return fallback;
        const auto g=mod::grass::classifyLayer(m->layers[0].name);if(g.grass<=0||g.exclude)return fallback;   // only grassy layers need a colour
        try{if(terrainOverrides_.enabled())if(const auto file=terrainOverrides_.resolve(m->layers[0].name))return mod::grass::averageColour(prepareTexture(readTexture(readAsset(*file))));
            return mod::grass::averageColour(terrain_.paletteTexture(id));}catch(const std::exception&){return fallback;}}
    // Streaming hook (create): the upload frame is the only moment the CPU MeshData is valid; TileSource copies it.
    void addGrassTiles(const std::string& name){
        try{for(size_t i=0;i<terrain_.instances().size();++i){const auto& inst=terrain_.instances()[i];if(inst.binding->mesh!=name||grass_->hasTile(i))continue;
                mod::grass::TileInput t;t.mesh=&terrain_.uploadData(name);t.origin={inst.placement.position[0],inst.placement.position[1],inst.placement.position[2]};
                for(const auto& s:terrain_.subsets(i))t.subsets.push_back({s.palette,s.range.firstFace,s.range.faceCount});
                auto& fp=grassFootprints_[inst.level];
                if(fp.empty())fp=mod::grass::levelFootprints(readLevel(readAsset(assets_.root/L"level"/inst.level)),assets_.bindings,assets_.shaders,assets_.bounds);
                grass_->addTile(i,std::make_shared<mod::grass::TileSource>(t,grassMaterials_,fp));}}
        catch(const std::exception& e){if(reported_.insert(std::string("grass tile|")+e.what()).second)Unimplemented::get().report("dx11 enhanced grass",0,"tile",e.what());}}
    void drawGrass(ID3D11DeviceContext* context,const Mat& grid,const render::EnvironmentLighting& lighting){
        try{mod::grass::Frame gf;gf.viewProjection=grid;gf.eye=envEye_;gf.time=envTime_;
            gf.lightDir=render::planetaryLightDir1(lighting);gf.lightColour=lighting.planetaryColor;gf.ambient=lighting.ambient;
            const auto fog=unpack(lighting.packedFogColor&0xffffffu);gf.fogParams=lighting.fogParams;gf.fogColour={fog[0],fog[1],fog[2]};gf.fog=env::SkyRenderer11::inherited(frame_).fog;
            gf.windParams=render::windParams(lighting);const auto wd=render::windDirection(lighting);gf.windDirection={wd[0],wd[1],wd[2]};
            gf.clearance=clearance_;gf.width=width_;gf.height=height_;gf.sampleCount=1;
            grass_->draw(context,gf,grassSettings_);
            if(++grassDraws_==1||grassDraws_%1800==0){const auto& s=grass_->stats();   // sparse diagnostics (about every 30 s at 60 FPS)
                logInfo("GameWorld","dx11 grass: tiles "+std::to_string(s.tiles)+" cells "+std::to_string(s.cells)+" visible "+std::to_string(s.visibleCells)+" instances "+std::to_string(s.instances)+" drawn "+std::to_string(s.drawnInstances)+" draws "+std::to_string(s.drawCalls)+" gpu "+std::to_string(s.gpuBytes>>10)+" KiB build "+std::to_string(s.buildMs).substr(0,6)+" ms");}}
        catch(const std::exception& e){if(reported_.insert(std::string("grass|")+e.what()).second)Unimplemented::get().report("dx11 enhanced grass",0,"mod_grass",e.what());}}
    void ensurePropFrame(const std::vector<RegionPageView>& pages,const Mat& viewProj,const render::EnvironmentLighting& lighting){if(propSerial_==serial_&&serial_)return;
        const double buildStart=perfOn_?qpcMs():0;
        std::vector<stream11::PageView> views;for(const auto& p:pages)views.push_back({p.level,p.present,p.name});
        props_.objectClipping(clipping_,camera_.eye);props_.recycle(std::move(pf_.draws));
        pf_=props_.frame(views,viewProj,lighting);
        const double uploadStart=perfOn_?qpcMs():0;
        if(perfOn_){perf_.ms[PassPerf::Build]+=uploadStart-buildStart;perf_.ms[PassPerf::Spatial]+=pf_.spatialMs;perf_.ms[PassPerf::Objects]+=pf_.objectsMs;perf_.ms[PassPerf::Lifetime]+=pf_.lifetimeMs;perf_.ms[PassPerf::Cull]+=pf_.cullMs;}
        std::set<std::string> waterMeshNames;if(water_)for(const auto& d:pf_.draws)if(d.enhancedWater)waterMeshNames.insert(d.mesh);
        for(const auto& name:pf_.meshUploads){const auto& data=props_.meshData(name);auto& uploaded=propMeshes_[name];uploaded=upload(data);uploaded.objectBox=meshBox(data);if(enh_.shadows)propBoxes_[name]=uploaded.objectBox;if(waterMeshNames.count(name))waterMeshes_[name]=data;}
        for(const auto id:pf_.textureUploads){bool done=false;   // MOD_BUILDINGS: same id, enhanced bytes; classic fallback per id
            if(buildingOverrides_.enabled())if(const auto* r=data_.catalog->byId(id))if(const auto file=buildingOverrides_.resolve(r->name)){
                try{const auto data=prepareTexture(readTexture(readAsset(*file)));propTextures_[id]=dx11::uploadOriginalTexture(gpu_,data);props_.textureBytesOverride(id,stream11::textureBytes(data));done=true;}
                catch(const std::exception& e){logWarn("GameWorld","enhanced building texture "+file->string()+": "+e.what());}}
            if(!done)propTextures_[id]=dx11::uploadOriginalTexture(gpu_,props_.textureData(id));}
        for(const auto& name:pf_.effectCreates)propEffects_.insert(name);
        if(perfOn_)perf_.ms[PassPerf::Uploads]+=qpcMs()-uploadStart;
        propSerial_=serial_;}
    void bindTerrainTextures(dx11::OriginalProgram& program,const stream11::TerrainSubset& s){
        for(size_t slot=0;slot<s.palette.size();++slot){auto t=terrainTextures_.find(s.palette[slot]);
            if(t==terrainTextures_.end()){render::TextureData data;bool done=false;   // MOD_TERRAIN: enhanced ground layer, classic fallback per id
                if(terrainOverrides_.enabled())if(const auto* m=assets_.materials.find(s.palette[slot]))
                    if(const auto file=terrainOverrides_.resolve(m->layers[0].name)){
                        try{data=prepareTexture(readTexture(readAsset(*file)));done=true;}
                        catch(const std::exception& e){logWarn("GameWorld","enhanced terrain texture "+file->string()+": "+e.what());}}
                if(!done)data=terrain_.paletteTexture(s.palette[slot]);
                t=terrainTextures_.emplace(s.palette[slot],dx11::uploadOriginalTexture(gpu_,data)).first;}
            const auto name="NearSampler"+std::to_string(slot);program.texture(name,t->second.Get());program.sampler(name,sampling_.Get());}}
    // ---- MOD_TREE_MODELS: replacement mesh for a vegetation draw (nullptr = draw the original) ----
    const modtreemodels::Model* treeModel(const stream11::PropDraw& d){
        if(!enh_.treeModels||!treeModels_.size()||!modtreemodels::replacedEffect(d.effect))return nullptr;   // d.effect = the normalized effect name
        const float dx=d.world[12]-camera_.eye[0],dy=d.world[13]-camera_.eye[1],dz=d.world[14]-camera_.eye[2];
        const float distance=std::sqrt(dx*dx+dy*dy+dz*dz);
        if(d.meshKey){auto f=treeChoice_.find(d.meshKey);   // PERF P7: both LODs resolved once per mesh (Library::choice), same pick as replacement()
            if(f==treeChoice_.end()){modtreemodels::Library::Choice c;try{c=treeModels_.choice(d.mesh);}catch(const std::exception& e){gap("tree model",e.what());}f=treeChoice_.emplace(d.meshKey,c).first;}
            const auto& c=f->second;if(!c.lod0)return nullptr;return c.lod1&&distance>c.lod1Distance?c.lod1:c.lod0;}
        try{return treeModels_.replacement(d.mesh,distance);}catch(const std::exception& e){gap("tree model",e.what());return nullptr;}}
    // Once per (guid, mesh): the treepineshadervp pack, original placement, model bounds as REBBoundingBox. root 2 = caster.
    void drawTreeModel(const modtreemodels::Model& model,const stream11::PropDraw& d,const Mat& grid,const Mat& projection,float time,float delta,const render::EnvironmentLighting& lighting,const std::array<float,4>& fogColor,int root,const dx11::shadow::Cascade* cs){
        auto* c=gpu_.context();
        try{auto g=treeGpu_.find(model.name);
            if(g==treeGpu_.end()){TreeGpu t;t.mesh=upload(model.mesh);for(const auto& tex:model.textures)t.textures.push_back(dx11::uploadOriginalTexture(gpu_,tex));g=treeGpu_.emplace(model.name,std::move(t)).first;}
            auto& gpuTree=g->second;static const std::string name="mod_tree_models",effect="treepineshadervp.teq";
            for(const auto& s:model.subsets){if(s.texture>=gpuTree.textures.size())throw std::runtime_error("tree model texture index");
                const uint32_t technique=root==2&&s.leaf?1u:0u;auto& classic=material(name,effect,0,0);
                auto& m=root==2?material(name,effect,technique,2):material(name,effect,0,root);if(!m.program)continue;auto& p=*m.program;
                const float lo[]={model.bounds[0],model.bounds[1],model.bounds[2]},hi[]={model.bounds[3],model.bounds[4],model.bounds[5]};
                const auto wind=render::windParams(lighting);const auto dir=render::windDirection(lighting);const auto ow=render::windDirectionObjectSpace(lighting,d.world);const std::array<float,4> tp{time,delta,time,std::sin(time)};
                p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",grid);env::SkyRenderer11::bindEnvironment(p,lighting);
                if(cs){p.matrix("REPViewMatrix",cs->view);p.matrix("REPProjectionMatrix",cs->projection);}else p.matrix("REPProjectionMatrix",projection);
                p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);
                p.floats("REPEyePos",camera_.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);
                p.texture("LinearSampler_2",gpuTree.textures[s.texture].Get());p.sampler("LinearSampler_2",sampling_.Get());
                if(root==2)shadowMaps_->bindCaster(c,p,s.leaf,classic.resolved);else{receiver(m,grid);m.state->bind(c,&p,fogColor);}
                p.bind(c);gpuTree.mesh.buffers.draw(c,s.firstIndex,s.indexCount,layout(gpuTree.mesh,name+"#"+std::to_string(root)+"#"+std::to_string(technique),m,technique));
                if(root==2)++casterDraws_;}}
        catch(const std::exception& e){gap("tree model",e.what());}}
    // PERF P5: per-(binding, subset) resolution cached by PropDraw::subsetId; dropped on any mesh/texture/effect eviction
    // (resolveGen_) and re-resolved when the frame's fog key or the receiver root changes.
    struct Resolved {uint64_t gen=0;int root=-1;bool fog=false;Material* classic=nullptr;Material* inst=nullptr;Mesh* mesh=nullptr;ID3D11ShaderResourceView* texture=nullptr;
        uint64_t casterGen=0;bool casterFog=false;Material* casterClassic=nullptr;Material* casterInst=nullptr;int8_t treeEffect=-1;};
    Resolved* resolvedFor(const stream11::PropDraw& d){if(!d.subsetId)return nullptr;if(resolved_.size()<=d.subsetId)resolved_.resize(size_t(d.subsetId)+1024);auto& r=resolved_[d.subsetId];
        if(r.treeEffect<0)r.treeEffect=enh_.treeModels&&treeModels_.size()&&modtreemodels::replacedEffect(d.effect)?1:0;return &r;}
    Mesh& propMesh(const stream11::PropDraw& d){if(!d.meshKey)return propMeshes_.at(d.mesh);auto& slot=meshByKey_[d.meshKey];if(!slot)slot=&propMeshes_.at(d.mesh);return *slot;}
    void bindPropDraw(dx11::OriginalProgram& program,const stream11::PropDraw& d,const Mat& grid,const Mat& projection,const Mat& view,float time,float delta,const render::EnvironmentLighting& lighting,Material* cached){
        const auto light=render::planetaryLightDir1(lighting);const std::array<float,4> timeParams{time,delta,time,std::sin(time)};
        program.matrix("REPWorldMatrix",d.world);program.matrix("REPViewProjectionMatrix",grid);if(cached)environment(*cached,lighting);else env::SkyRenderer11::bindEnvironment(program,lighting);
        if(d.windBounds){const auto& b=d.bounds;const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto wind=render::windParams(lighting);const auto direction=render::windDirection(lighting);const auto objectWind=render::windDirectionObjectSpace(lighting,d.world);
            program.floats("REBBoundingBoxMin",low,3);program.floats("REBBoundingBoxMax",high,3);program.floats("REEnvWindParams",wind.data(),4);program.floats("REEnvWindDirection",direction.data(),3);program.floats("REEnvWindDirectionObjectSpace",objectWind.data(),3);program.floats("REPEyePos",camera_.eye.data(),3);}
        if(d.wind){const auto w=render::windParams(lighting);const auto o=render::windDirectionObjectSpace(lighting,d.world);const auto dir=render::windDirection(lighting);program.floats("REEnvWindParams",w.data(),4);program.floats("REEnvWindDirectionObjectSpace",o.data(),3);program.floats("REEnvWindDirection",dir.data(),3);}
        if(d.metal){if(!environment_)environment_=dx11::uploadOriginalTexture(gpu_,props_.environment());program.texture("Environment_Sampler",environment_.Get());program.sampler("Environment_Sampler",sampling_.Get());program.matrix("REPViewMatrix",view);program.matrix("REPProjectionMatrix",projection);program.floats("REEnvPlanetaryLightDir1",light.data(),3);}
        if(d.timeParams)program.floats("REPTimeParams",timeParams.data(),4);
        if(d.water){const auto wind=render::windParams(lighting);program.floats("REEnvWindParams",wind.data(),4);
            for(const auto& layer:d.layers){const auto name="DF64_REPTexture"+std::to_string(layer.first);program.texture(name,propTextures_.at(layer.second).Get());program.sampler(name,sampling_.Get());}}
        if(d.hasTexture){program.texture("LinearSampler_2",propTextures_.at(d.texture).Get());program.sampler("LinearSampler_2",sampling_.Get());}}
    void receiver(Material& m,const Mat& grid){if(!shadowsActive_||!m.receiver||m.boundSerial==serial_)return;m.boundSerial=serial_;shadowMaps_->bindReceiver(*m.program,cascades_,shadowView_,grid,sun_,shadowSettings_,shadowsLit_);}
    // A flat water mesh at the sea level (the coast / plain sheets the modern ocean replaces): world y of its box within the sea band.
    bool seaMesh(const stream11::PropDraw& d){
        const auto it=propMeshes_.find(d.mesh);if(it==propMeshes_.end())return false;const auto& box=it->second.objectBox;
        const float y0=d.world[13]+box[1],y1=d.world[13]+box[4];return (y1-y0)<2.f&&ocean::isSeaSurface((y0+y1)*.5f);
    }
    void oceanFrame(mod::OceanFrame& of,const Mat& grid,const render::EnvironmentLighting& l){
        auto& wf=of.water;wf.view=camera_.view;wf.viewProjection=grid;wf.eye=camera_.eye;wf.time=envTime_;
        const bool sky=enhancedSky_!=nullptr;const bool day=!sky||(skyLights_.hasSun&&skyLights_.sun[1]>-.05f);
        if(sky)wf.sunDirection=day?skyLights_.sun:skyLights_.moon;else{const auto d=render::planetaryLightDir1(l);wf.sunDirection={-d[0],-d[1],-d[2]};}
        wf.sunColor={l.planetaryColor[0],l.planetaryColor[1],l.planetaryColor[2]};wf.sunIntensity=day?1.f:.35f;wf.ambient={l.ambient[0],l.ambient[1],l.ambient[2]};
        wf.fogColor={l.fogColor[0],l.fogColor[1],l.fogColor[2]};
        if(!skyCube_){const mod::V3 horizon=!enhancedSky_?mod::V3{l.fogColor[0],l.fogColor[1],l.fogColor[2]}:((l.present&render::env_present::fog)!=0?mod::V3{l.fogColor[0],l.fogColor[1],l.fogColor[2]}:mod::V3{l.ambient[0],l.ambient[1],l.ambient[2]});
            wf.skyHorizon=horizon;wf.skyZenith={horizon[0]*.75f,horizon[1]*.85f,std::min(1.f,horizon[2]*1.05f)};}
        wf.fogParams=l.fogParams;wf.fog=frame_.fogObject&&l.fogRender.enable;wf.skyCube=skyCube_;wf.scene=sceneTargets_.get();
        const auto wd=render::windDirection(l);wf.windDirection={wd[0],wd[1],wd[2]};wf.windSpeed=render::windParams(l)[3];
        of.waveTime=ocean::waveTimeNow();of.storm=weatherReady_?weatherFrame_.state.storm:0.f;
    }
    std::shared_ptr<const ocean::WaveSet> oceanWaves_;
    void drawOcean(const Mat& grid,const render::EnvironmentLighting& l){
        auto* c=gpu_.context();SavedTargets saved;saved.save(c);
        try{if(!saved.rt[0]||!saved.ds)throw std::runtime_error("no bound scene targets");
            oceanWaves_=ocean::waves();if(!oceanWaves_)return;
            sceneTargets_->resolveFrom(c,saved.rt[0],saved.ds);
            mod::OceanFrame of;oceanFrame(of,grid,l);of.waves=oceanWaves_.get();
            ocean_->draw(c,of);
            float depth=0;if(mod::OceanRenderer11::eyeUnder(of,of.seaLevel,depth)){   // eye under the wave surface: fog the view (snapshot again: the surface is in the depth now)
                sceneTargets_->resolveFrom(c,saved.rt[0],saved.ds);ocean_->drawUnderwater(c,of,depth);}}
        catch(const std::exception& e){if(reported_.insert(std::string("ocean|")+e.what()).second)Unimplemented::get().report("dx11 modern ocean",0,"mod_ocean",e.what());}
        saved.restore(c);}
    void drawEnhancedWater(const std::vector<const stream11::PropDraw*>& draws,const Mat& grid,const render::EnvironmentLighting& l){
        auto* c=gpu_.context();SavedTargets saved;saved.save(c);
        try{if(!saved.rt[0]||!saved.ds)throw std::runtime_error("no bound scene targets");
            sceneTargets_->resolveFrom(c,saved.rt[0],saved.ds);
            mod::WaterFrame wf;wf.view=camera_.view;wf.viewProjection=grid;wf.eye=camera_.eye;wf.time=envTime_;
            const bool sky=enhancedSky_!=nullptr;const bool day=!sky||(skyLights_.hasSun&&skyLights_.sun[1]>-.05f);
            if(sky)wf.sunDirection=day?skyLights_.sun:skyLights_.moon;else{const auto d=render::planetaryLightDir1(l);wf.sunDirection={-d[0],-d[1],-d[2]};}
            wf.sunColor={l.planetaryColor[0],l.planetaryColor[1],l.planetaryColor[2]};wf.sunIntensity=day?1.f:.35f;wf.ambient={l.ambient[0],l.ambient[1],l.ambient[2]};
            wf.fogColor={l.fogColor[0],l.fogColor[1],l.fogColor[2]};
            if(!skyCube_){   // classic sky: SSR picks up the drawn sky; the off-screen fallback is the server sky/fog colour (not invented)
                // Classic sky: the stable reflection fallback (mod_water flashing fix) reads skyHorizon = the server fog colour every frame.
                const mod::V3 horizon=!enhancedSky_?mod::V3{l.fogColor[0],l.fogColor[1],l.fogColor[2]}:((l.present&render::env_present::fog)!=0?mod::V3{l.fogColor[0],l.fogColor[1],l.fogColor[2]}:mod::V3{l.ambient[0],l.ambient[1],l.ambient[2]});
                wf.skyHorizon=horizon;wf.skyZenith={horizon[0]*.75f,horizon[1]*.85f,std::min(1.f,horizon[2]*1.05f)};}wf.fogParams=l.fogParams;wf.fog=frame_.fogObject&&l.fogRender.enable;wf.skyCube=skyCube_;wf.scene=sceneTargets_.get();
            const auto wd=render::windDirection(l);wf.windDirection={wd[0],wd[1],wd[2]};wf.windSpeed=render::windParams(l)[3];
            water_->begin(c,wf);
            for(const auto* d:draws){if(oceanOn_&&seaMesh(*d))continue;const auto cpu=waterMeshes_.find(d->mesh);if(cpu==waterMeshes_.end()){gap("water","enhanced water mesh CPU copy absent");continue;}
                auto& mesh=propMeshes_.at(d->mesh);mod::WaterRenderer11::Item item;item.kind=mod::waterKindForEffect(d->effect);item.mesh=&cpu->second;item.buffers=&mesh.buffers;
                item.firstIndex=d->range.firstFace*3;item.indexCount=d->range.faceCount*3;item.world=d->world;
                item.originalLayer=d->hasTexture&&item.kind==mod::WaterKind::Waterfall?propTextures_.at(d->texture).Get():nullptr;water_->draw(c,item);}
            water_->end(c);}
        catch(const std::exception& e){if(reported_.insert(std::string("water|")+e.what()).second)Unimplemented::get().report("dx11 enhanced water",0,"mod_water",e.what());}
        saved.restore(c);}
    // ---- effect helpers (particles, weather, light volumes) ----
    struct FxSink final:particles::forward::ConstantSink {dx11::OriginalProgram& p;explicit FxSink(dx11::OriginalProgram& x):p(x){}
        void scalar(const char* n,float v)override{p.floats(n,&v,1);}void vector(const char* n,const float* v,size_t count)override{p.floats(n,v,count);}void integer(const char* n,int v)override{p.ints(n,v);}};
    std::filesystem::path fxRoot()const{return portRoot()/L"dx11_dev/out_fx/fx_effects";}
    void ensureFx(){
        if(!fxError_.empty())throw std::runtime_error(fxError_);if(particles_)return;
        try{particles_=std::make_unique<dx11::Particles11>(gpu_,fxRoot());weather11_=std::make_unique<dx11::Weather11>(gpu_,fxRoot());
            fxVertices_=std::make_unique<dx11::TransientRing>(gpu_,D3D11_BIND_VERTEX_BUFFER,1u<<20,64u<<20);fxIndices_=std::make_unique<dx11::TransientRing>(gpu_,D3D11_BIND_INDEX_BUFFER,1u<<18,16u<<20);}
        catch(const std::exception& e){particles_.reset();weather11_.reset();fxError_=std::string("dx11 particle packs: ")+e.what();throw std::runtime_error(fxError_);}}
    void particleGlobals(dx11::OriginalProgram& p,const ParticlePass& in){
        env::SkyRenderer11::bindEnvironment(p,*in.lighting);p.matrix("REPViewMatrixTranspose",particles::forward::transpose(in.view));
        const auto time=particles::forward::timeParams(in.totalTime,in.delta,in.accurateTime);p.floats("REPTimeParams",time.data(),4);}
    void drawQuad(const particles::Quad& q,const ParticlePass& in,const dx11::FxFrame& f){
        if(!q.count)return;particles::forward::validatePass(*in.host,q.hdr,q.motionBlur);if(in.skipDraw)return;ensureFx();
        if(!particles_->hasLaunchMesh()){const auto launches=particles::launchMesh(particles::forward::maxQuads,in.host->random);const auto ix=particles::forward::indices(particles::forward::maxQuads);
            particles_->launchMesh(launches.data(),sizeof(particles::LaunchVertex),static_cast<UINT>(particles::forward::maxQuads),ix);}
        auto& p=particles_->program(dx11::Particles11::Kind::Quad,q.hdr);particleGlobals(p,in);FxSink sink(p);particles::forward::quadConstants(sink,q);
        auto* t=fxTexture(q.texture,*in.host);p.texture("LinearSampler_2",t);p.sampler("LinearSampler_2",sampling_.Get());
        if(q.count<0)throw std::runtime_error("negative particle count");
        const size_t n=std::min<size_t>(static_cast<size_t>(q.count),particleBudget_);particleBudget_-=n;if(!n)return;
        particles_->drawQuads(gpu_.context(),q.hdr,static_cast<UINT>(n),f);}
    void drawExplosion(const particles::Explosion& x,const ParticlePass& in,const dx11::FxFrame& f){
        particles::forward::validatePass(*in.host,x.hdr,x.motionBlur);if(in.skipDraw)return;ensureFx();
        auto& p=particles_->program(dx11::Particles11::Kind::Explosion,x.hdr);particleGlobals(p,in);FxSink sink(p);particles::forward::explosionConstants(sink,x);
        auto* t=fxTexture(x.texture,*in.host);p.texture("LinearSampler",t);p.sampler("LinearSampler",sampling_.Get());
        const auto mesh=particles::explosionMesh();particles_->drawExplosion(gpu_.context(),x.hdr,*fxVertices_,*fxIndices_,mesh.data(),sizeof(particles::SpriteVertex),particles::forward::indices(1),f);}
    void drawBox(uint64_t guid,particles::BoxState& box,const ParticlePass& in,const dx11::FxFrame& f){
        const auto& b=box.parameters;if(weather_)boxObsNext_.push_back({b.texture,b.rays,b.perLine,b.usage});   // weather input for the next frame (every live box)
        if(in.skipDraw)return;   // v1.3 mirror-only: weather stays in the header intensities
        const auto g=weatherState_.geometry(guid,box,in.view,in.accurateClock);if(g.main.empty()&&g.impact.empty())return;ensureFx();
        dx11::Weather11::Inputs w;w.diffuse=b.color;w.sampler=sampling_.Get();if(!g.main.empty())w.mainTexture=fxTexture(b.texture,*in.host);if(!g.impact.empty())w.impactTexture=fxTexture(b.impactTexture,*in.host);
        if(weather_&&weatherReady_){const auto o=weather_->precipitation(b.texture,b.color,weatherFrame_);   // mod_gaia_weather: Gaia rain/snow look for the same server box
            if(o.overridden){if(o.mainTexture)w.mainTexture=o.mainTexture;if(o.impactTexture)w.impactTexture=o.impactTexture;w.diffuse=o.diffuse;}}
        const auto st=weather11_->draw(gpu_.context(),*fxVertices_,*fxIndices_,g,f,w);weatherState_.counted(st.mainQuads,st.impactQuads);}
    // Particle textures: ForwardRenderer::texture resolution (name, DDS twin, texture/name) with a bounded LRU.
    ID3D11ShaderResourceView* fxTexture(const std::string& name,const particles::ForwardHost& host){
        const auto& catalog=*data_.catalog;auto* r=catalog.byName(name);if(!r)r=resolveDdsTexture(catalog,name);if(!r)r=catalog.byName("texture/"+name);
        if(!r)throw std::runtime_error("particle texture not in original resource catalog: "+name);return cachedTexture(r->name,host.textureLimit?host.textureLimit:128);}
    ID3D11ShaderResourceView* sphereTexture(const std::string& name){
        const auto& catalog=*data_.catalog;auto* r=resolveDdsTexture(catalog,name);if(!r)r=catalog.byName(name);if(!r)throw std::runtime_error("sphere light texture absent: "+name);return cachedTexture(r->name,128);}
    ID3D11ShaderResourceView* cachedTexture(const std::string& resource,size_t limit){
        const auto n=ResourceCatalog::normalizeName(resource);if(n.empty()||n[0]=='/'||n.find(':')!=std::string::npos||n.find("..")!=std::string::npos)throw std::runtime_error("unsafe effect resource path");
        auto found=fxTextures_.find(n);if(found!=fxTextures_.end()){found->second.second=++fxTextureClock_;return found->second.first.Get();}
        auto gpu=dx11::uploadOriginalTexture(gpu_,prepareTexture(readTexture(readAsset(data_.root/n))));   // load before eviction
        if(fxTextures_.size()>=limit){const auto oldest=std::min_element(fxTextures_.begin(),fxTextures_.end(),[](const auto& a,const auto& b){return a.second.second<b.second.second;});fxTextures_.erase(oldest);}
        return fxTextures_.emplace(n,std::make_pair(std::move(gpu),++fxTextureClock_)).first->second.first.Get();}
    void ensureVolumes(){
        if(!volumeError_.empty())throw std::runtime_error(volumeError_);if(volumes_)return;
        try{const auto effects=portRoot()/L"dx11_dev/out/original_effects";volumeGeometry_=std::make_unique<dx11::lightvol::VolumeGeometry>();
            volumes_=std::make_unique<dx11::lightvol::StencilVolumes11>(gpu_,effects);glow_=std::make_unique<dx11::lightvol::SphereGlow11>(gpu_,effects);}
        catch(const std::exception& e){volumes_.reset();glow_.reset();volumeGeometry_.reset();volumeError_=std::string("dx11 light volumes: ")+e.what();throw std::runtime_error(volumeError_);}}
    static Mat projectedWorld(const lights::ProjectedLight& p){const auto& q=p.rotation;const float x=q[0],y=q[1],z=q[2],w=q[3];return {
        p.scale[0]*(1-2*(y*y+z*z)),p.scale[0]*2*(x*y+z*w),p.scale[0]*2*(x*z-y*w),0,
        p.scale[1]*2*(x*y-z*w),p.scale[1]*(1-2*(x*x+z*z)),p.scale[1]*2*(y*z+x*w),0,
        p.scale[2]*2*(x*z+y*w),p.scale[2]*2*(y*z-x*w),p.scale[2]*(1-2*(x*x+y*y)),0,p.position[0],p.position[1],p.position[2],1};}
    // ProjectedRenderer::Impl::geometry resolution (mesh/<name>, <name>; .x only) with its 64-entry LRU.
    const dx11::OriginalMesh& splatMesh(const std::string& name){
        const auto normalized=ResourceCatalog::normalizeName(name);if(normalized.empty()||normalized[0]=='/'||normalized.find(':')!=std::string::npos||normalized.find("..")!=std::string::npos)throw std::runtime_error("unsafe projected mesh resource");
        const auto& catalog=*data_.catalog;const auto* resource=catalog.byName("mesh/"+normalized);if(!resource)resource=catalog.byName(normalized);if(!resource)throw std::runtime_error("projected mesh absent: "+name);
        const auto key=ResourceCatalog::normalizeName(resource->name);auto found=splatMeshes_.find(key);if(found!=splatMeshes_.end()){found->second.second=++splatClock_;return found->second.first;}
        if(std::filesystem::path(key).extension()!=L".x")throw std::runtime_error("projected non-X static/progressive import pending: "+name);
        auto mesh=dx11::uploadOriginalMesh(gpu_,volumeGeometry_->splat(readAsset(data_.root/key)),volumes_->vertexShader(dx11::lightvol::StencilVolumes11::Kind::Splat));
        if(splatMeshes_.size()>=64){const auto oldest=std::min_element(splatMeshes_.begin(),splatMeshes_.end(),[](const auto& a,const auto& b){return a.second.second<b.second.second;});splatMeshes_.erase(oldest);}
        return splatMeshes_.emplace(key,std::make_pair(std::move(mesh),++splatClock_)).first->second.first;}
    const dx11::OriginalMesh& sphereVolume(){if(!sphereVolume_)sphereVolume_=std::make_unique<dx11::OriginalMesh>(dx11::uploadOriginalMesh(gpu_,volumeGeometry_->sphere(),volumes_->vertexShader(dx11::lightvol::StencilVolumes11::Kind::Sphere)));return *sphereVolume_;}
    const dx11::OriginalMesh& glowPolygon(){if(!glowPolygon_)glowPolygon_=std::make_unique<dx11::OriginalMesh>(dx11::uploadOriginalMesh(gpu_,volumeGeometry_->polygon(),glow_->vertexShader()));return *glowPolygon_;}
    // ================= PERF P5: batched + GPU-instanced prop submission =================
    // Owner direction 2026-10-25: draw order parity is no longer required. Opaque / alpha-tested props are grouped by
    // (instanced material, texture, mesh, subset) and drawn with one DrawIndexedInstanced per group; the per-draw uniforms
    // (REPWorldMatrix, REBBoundingBox*, REEnvWindDirectionObjectSpace) come from a per-instance stream
    // (dx11_dev/compile_instanced_effects.py packs, out_instanced/), everything else is bound once per material per pass.
    // Blended / water draws keep the per-draw path, after the opaque ones, sorted back to front. Effects without an
    // instanced pack keep the per-draw path (same uniforms as before). DF64_PROP_BATCH=0 = the previous per-draw loop.
    struct TreeGpu;struct InstanceData {float r[7][4];};   // world rows 0..3, bbox min, bbox max, object-space wind direction
    struct Item {Material* m=nullptr;Mesh* mesh=nullptr;ID3D11ShaderResourceView* texture=nullptr;UINT first=0,count=0;InstanceData inst{};
        const stream11::PropDraw* draw=nullptr;bool tree=false,cutout=false;const render::EffectState* classic=nullptr;};
    class InstanceRing {dx11::ComPtr<ID3D11Buffer> buffer_;UINT capacity_=0,cursor_=0;
    public:
        ID3D11Buffer* buffer()const{return buffer_.Get();}
        UINT upload(dx11::Device& gpu,ID3D11DeviceContext* c,const InstanceData* data,UINT count){
            bool discard=false;if(count>capacity_){capacity_=std::max<UINT>(count*2,8192);buffer_.Reset();D3D11_BUFFER_DESC d{};d.ByteWidth=capacity_*UINT(sizeof(InstanceData));d.Usage=D3D11_USAGE_DYNAMIC;d.BindFlags=D3D11_BIND_VERTEX_BUFFER;d.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;
                checked(gpu.device()->CreateBuffer(&d,nullptr,&buffer_),"instance buffer");cursor_=0;discard=true;}
            if(cursor_+count>capacity_){cursor_=0;discard=true;}
            D3D11_MAPPED_SUBRESOURCE m{};checked(c->Map(buffer_.Get(),0,discard?D3D11_MAP_WRITE_DISCARD:D3D11_MAP_WRITE_NO_OVERWRITE,0,&m),"instance map");
            std::memcpy(static_cast<uint8_t*>(m.pData)+size_t(cursor_)*sizeof(InstanceData),data,size_t(count)*sizeof(InstanceData));c->Unmap(buffer_.Get(),0);
            const UINT start=cursor_;cursor_+=count;return start;}
    };
    static bool envFlag(const wchar_t* name,bool fallback){wchar_t b[8]{};const DWORD n=GetEnvironmentVariableW(name,b,8);if(!n||n>=8)return fallback;return b[0]!=L'0';}
    static float envFloat(const wchar_t* name,float fallback){wchar_t b[32]{};const DWORD n=GetEnvironmentVariableW(name,b,32);if(!n||n>=32)return fallback;const float v=static_cast<float>(_wtof(b));return std::isfinite(v)?v:fallback;}
    static std::string fnv1a64(const std::vector<uint8_t>& bytes){uint64_t h=0xcbf29ce484222325ull;for(const auto b:bytes){h^=b;h*=0x100000001b3ull;}char t[17];std::snprintf(t,sizeof t,"%016llx",static_cast<unsigned long long>(h));return t;}
    // The pack material() would load (same stem routing), or empty.
    std::filesystem::path sourcePack(const std::string& effect,int root)const{auto stem=std::filesystem::path(effect).stem();if(enh_.props&&effect=="sailshader.teq")stem=L"sailshader_mod";std::error_code ec;
        if(root){const auto p=shadowPacks(root)/stem/L"effect.dfe";return std::filesystem::exists(p,ec)?p:std::filesystem::path{};}
        for(const auto& r:packs_){const auto p=r/stem/L"effect.dfe";if(std::filesystem::exists(p,ec))return p;}return {};}
    // Instanced twin of material(): out_instanced/<source pack path under dx11_dev>, refused when its source.fnv does not
    // match the source pack (stale generation). Receive (root 1) without a receive pack follows material(): classic root 0.
    Material& instancedMaterial(const std::string& shader,const std::string& effect,uint32_t technique,int root){
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& m=instMaterials_[{shader,fog,root,technique}];if(m.program||!m.error.empty())return m;
        try{auto source=sourcePack(effect,root);if(source.empty()&&root==1)return instancedMaterial(shader,effect,technique,0);if(source.empty())throw std::runtime_error("no source pack: "+effect);
            const auto dev=portRoot()/L"dx11_dev";const auto rel=std::filesystem::relative(source.parent_path(),dev);const auto dir=dev/L"out_instanced"/rel;std::error_code ec;
            if(!std::filesystem::exists(dir/L"effect.dfe",ec))throw std::runtime_error("instanced pack absent: "+effect);
            const auto sourceBytes=readAsset(source);const auto stamp=readAsset(dir/L"source.fnv");std::string recorded(stamp.begin(),stamp.end());while(!recorded.empty()&&std::isspace(static_cast<unsigned char>(recorded.back())))recorded.pop_back();
            if(recorded!=fnv1a64(sourceBytes))throw std::runtime_error("instanced pack stale (source changed, rerun compile_instanced_effects.py): "+effect);
            m.data=render::readEffectData(readAsset(dir/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass/absent technique: "+effect);
            const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});
            m.program=std::make_unique<dx11::OriginalProgram>(gpu_,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);
            m.resolved=render::resolveEffectState(pass.states,pass.indexed,env::SkyRenderer11::inherited(frame_));m.state=std::make_unique<dx11::PassState>(gpu_,m.resolved);m.receiver=root==1;m.seq=++materialSeq_;m.technique=technique;}
        catch(const std::exception& e){m.program.reset();m.state.reset();m.error=e.what();if(m.error.empty())m.error="instanced effect failed";
            if(reported_.insert("instanced|"+m.error).second)logWarn("GameWorld","dx11 instancing fallback (per-draw): "+m.error);}
        return m;}
    Material* instFor(const ShaderDefinition& shader,uint32_t technique,int root){
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& slot=instFast_[{&shader,fog,root,technique}];
        if(!slot)slot=&instancedMaterial(shader.name(),ResourceCatalog::normalizeName(shader.effect()),technique,root);return slot->program?slot:nullptr;}
    Material* instTree(uint32_t technique,int root){   // PERF P7: cached per (technique, root, fog); tree materials are never evicted by prop effects
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& slot=treeInst_[technique&1][std::clamp(root,0,2)][fog?1:0];
        if(!slot.ready){static const std::string name="mod_tree_models",effect="treepineshadervp.teq";auto& m=instancedMaterial(name,effect,technique,root);slot.m=m.program?&m:nullptr;slot.ready=true;}return slot.m;}
    Material& classicTree(){const bool fog=env::SkyRenderer11::inherited(frame_).fog;auto& slot=treeClassic_[fog?1:0];
        if(!slot){static const std::string name="mod_tree_models",effect="treepineshadervp.teq";slot=&material(name,effect,0,0);}return *slot;}
    bool treeOnce(const stream11::PropDraw& d){if(!d.meshKey)return drawnTrees_.insert({d.guid,d.mesh}).second;   // (guid, mesh) once per pass
        auto id=treeMeshIds_.find(d.meshKey);if(id==treeMeshIds_.end())id=treeMeshIds_.emplace(d.meshKey,static_cast<uint32_t>(treeMeshIds_.size())).first;
        return drawnTreeKeys_.insert((uint64_t(d.guid)<<32)|id->second).second;}
    TreeGpu& treeGpuFor(const modtreemodels::Model& model){auto& slot=treeGpuByModel_[&model];if(!slot)slot=&treeGpu(model);return *slot;}
    ID3D11InputLayout* instLayout(Mesh& mesh,Material& m){auto& l=mesh.instanced[&m];
        if(!l){const auto& pass=m.data.pass(m.technique,0);l=dx11::originalInstancedInputLayout(gpu_,mesh.probe,m.data.programs[pass.vertex].bytecode,7);}return l.Get();}
    auto& treeGpu(const modtreemodels::Model& model){auto g=treeGpu_.find(model.name);
        if(g==treeGpu_.end()){TreeGpu t;t.mesh=upload(model.mesh);for(const auto& tex:model.textures)t.textures.push_back(dx11::uploadOriginalTexture(gpu_,tex));g=treeGpu_.emplace(model.name,std::move(t)).first;}return g->second;}
    static void fillInstance(InstanceData& out,const Mat& world,const std::array<float,6>* bounds,const std::array<float,3>* wind){
        for(int r=0;r<4;++r)for(int k=0;k<4;++k)out.r[r][k]=world[r*4+k];
        for(int k=0;k<3;++k){out.r[4][k]=bounds?(*bounds)[k]:0.f;out.r[5][k]=bounds?(*bounds)[k+3]:0.f;out.r[6][k]=wind?(*wind)[k]:0.f;}out.r[4][3]=out.r[5][3]=out.r[6][3]=0.f;}
    void propInstance(Item& it,const stream11::PropDraw& d,const render::EnvironmentLighting& l){
        const bool wind=d.wind||d.windBounds;std::array<float,3> ow{};if(wind)ow=render::windDirectionObjectSpace(l,d.world);fillInstance(it.inst,d.world,d.windBounds?&d.bounds:nullptr,wind?&ow:nullptr);}
    // Material-wide uniforms, the same values bindPropDraw / drawTreeModel set per draw (each only where they set it).
    void bindInstancedFrame(Material& m,const Item& first,const Mat& grid,const Mat& projection,const Mat* view,float time,float delta,const render::EnvironmentLighting& l){
        auto& p=*m.program;const std::array<float,4> tp{time,delta,time,std::sin(time)};
        p.matrix("REPViewProjectionMatrix",grid);environment(m,l);p.sampler("LinearSampler_2",sampling_.Get());
        if(first.tree){const auto wind=render::windParams(l);const auto dir=render::windDirection(l);
            if(view){p.matrix("REPViewMatrix",*view);}p.matrix("REPProjectionMatrix",projection);
            p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REPEyePos",camera_.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);return;}
        const auto& d=*first.draw;
        if(d.windBounds||d.wind){const auto wind=render::windParams(l);const auto dir=render::windDirection(l);p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);if(d.windBounds)p.floats("REPEyePos",camera_.eye.data(),3);}
        if(d.metal){if(!environment_)environment_=dx11::uploadOriginalTexture(gpu_,props_.environment());const auto light=render::planetaryLightDir1(l);
            p.texture("Environment_Sampler",environment_.Get());p.sampler("Environment_Sampler",sampling_.Get());p.matrix("REPViewMatrix",view?*view:camera_.view);p.matrix("REPProjectionMatrix",projection);p.floats("REEnvPlanetaryLightDir1",light.data(),3);}
        if(d.timeParams)p.floats("REPTimeParams",tp.data(),4);}
    // Sort + one instance upload + one DrawIndexedInstanced per (material, texture, mesh, subset). bindMaterial binds state + program.
    template<class BindMaterial> void submitInstanced(ID3D11DeviceContext* c,std::vector<Item>& items,BindMaterial&& bindMaterial,bool caster,bool keepOrder=false){
        if(items.empty())return;const double t0=perfOn_?qpcMs():0;
        if(!keepOrder){   // PERF P7: sort compact keys (material, texture, mesh, range) + index, then permute once
            keys_.resize(items.size());for(size_t i=0;i<items.size();++i){const auto& it=items[i];keys_[i]={(uint64_t(it.m->seq)<<48)|(uint64_t(reinterpret_cast<uintptr_t>(it.texture))>>4),uint64_t(reinterpret_cast<uintptr_t>(it.mesh)),(uint64_t(it.first)<<32)|it.count,static_cast<uint32_t>(i)};}
            std::sort(keys_.begin(),keys_.end(),[](const SortKey& a,const SortKey& b){if(a.a!=b.a)return a.a<b.a;if(a.b!=b.b)return a.b<b.b;if(a.c!=b.c)return a.c<b.c;return a.index<b.index;});
            sorted_.resize(items.size());for(size_t i=0;i<items.size();++i)sorted_[i]=items[keys_[i].index];items.swap(sorted_);}
        const double t1=perfOn_?qpcMs():0;
        instanceData_.resize(items.size());for(size_t i=0;i<items.size();++i)instanceData_[i]=items[i].inst;
        const UINT base=ring_.upload(gpu_,c,instanceData_.data(),static_cast<UINT>(items.size()));
        const double t2=perfOn_?qpcMs():0;
        Material* current=nullptr;ID3D11ShaderResourceView* texture=nullptr;Mesh* mesh=nullptr;ID3D11InputLayout* bound=nullptr;uint64_t calls=0;
        c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
        for(size_t i=0;i<items.size();){size_t j=i+1;const auto& it=items[i];
            while(j<items.size()&&items[j].m==it.m&&items[j].texture==it.texture&&items[j].mesh==it.mesh&&items[j].first==it.first&&items[j].count==it.count)++j;
            if(it.m!=current){current=it.m;if(it.texture)current->program->texture("LinearSampler_2",it.texture);bindMaterial(*current,it);texture=it.texture;mesh=nullptr;if(perfOn_)++perf_.programChanges;}
            else if(it.texture!=texture&&it.texture){current->program->bindTexture(c,"LinearSampler_2",it.texture);texture=it.texture;if(perfOn_)++perf_.textureChanges;}
            auto* layout=instLayout(*it.mesh,*current);
            if(it.mesh!=mesh||layout!=bound){ID3D11Buffer* vb[2]={it.mesh->buffers.vertices.Get(),ring_.buffer()};const UINT strides[2]={it.mesh->buffers.stride,UINT(sizeof(InstanceData))},offsets[2]={0,0};
                c->IASetInputLayout(layout);c->IASetVertexBuffers(0,2,vb,strides,offsets);c->IASetIndexBuffer(it.mesh->buffers.indices.Get(),it.mesh->buffers.indexFormat,0);mesh=it.mesh;bound=layout;}
            if(uint64_t(it.first)+it.count>it.mesh->buffers.indexCount||!it.count)throw std::runtime_error("instanced draw bounds");
            c->DrawIndexedInstanced(it.count,static_cast<UINT>(j-i),it.first,0,base+static_cast<UINT>(i));++calls;i=j;}
        {ID3D11Buffer* none=nullptr;const UINT zero=0;c->IASetVertexBuffers(1,1,&none,&zero,&zero);}   // the per-draw paths bind slot 0 only
        if(perfOn_){perf_.ms[PassPerf::Sort]+=t1-t0;perf_.ms[PassPerf::InstanceData]+=t2-t1;
            if(caster){perf_.casterCalls+=calls;perf_.casterInstances+=items.size();}else{perf_.drawCalls+=calls;perf_.instances+=items.size();perf_.draws+=items.size();}}}
    // Previous per-draw main-pass body (fallback for effects without instanced packs, blended and water draws).
    void drawPropLegacy(ID3D11DeviceContext* context,const stream11::PropDraw& d,const Mat& grid,const Mat& projection,const std::array<float,4>& fogColor,int root,float time,float delta,const render::EnvironmentLighting& lighting){
        const auto& shader=*d.shader;const int r=d.water?0:root;auto& m=materialFor(shader,shader.defaultTechnique(),r);if(!m.program){gap("prop",m.error);return;}
        auto& program=*m.program;auto& mesh=propMeshes_.at(d.mesh);
        bindPropDraw(program,d,grid,projection,camera_.view,time,delta,lighting,&m);receiver(m,grid);
        m.state->bind(context,&program,fogColor);program.bind(context);mesh.buffers.draw(context,d.range.firstFace*3,d.range.faceCount*3,layoutFor(mesh,shader,r,m,shader.defaultTechnique()));
        if(perfOn_){++perf_.draws;++perf_.drawCalls;++perf_.instances;}}
    void drawPropsBatched(ID3D11DeviceContext* context,const stream11::PropFrame& pf,const Mat& grid,const Mat& projection,const std::array<float,4>& fogColor,int root,float time,float delta,
                          const render::EnvironmentLighting& lighting,std::vector<const stream11::PropDraw*>& waterDraws){
        double t0=perfOn_?qpcMs():0;items_.clear();legacy_.clear();blended_.clear();blendedItems_.clear();const bool fog=env::SkyRenderer11::inherited(frame_).fog;
        // PERF P7: serial pass = resolution cache refresh (may create materials) + trees / unresolved draws; the remaining
        // draws are classified and their instance data built on the worker pool in fixed chunks, merged in chunk order.
        fast_.clear();{uint32_t maxId=0;for(const auto& d:pf.draws)maxId=std::max(maxId,d.subsetId);if(resolved_.size()<=maxId)resolved_.resize(size_t(maxId)+1024);}   // no resize while fast_ holds pointers
        for(const auto& d:pf.draws){
            if(oceanOn_&&(d.water||d.enhancedWater)&&seaMesh(d))continue;   // modern ocean draws the sea itself
            if(d.enhancedWater){waterDraws.push_back(&d);continue;}
            const auto* pre=resolvedFor(d);
            if(pre&&!pre->treeEffect){const int r=d.water?0:root;auto* rs=resolvedFor(d);
                if(rs->gen!=resolveGen_||rs->root!=r||rs->fog!=fog){const auto& shader=*d.shader;rs->gen=resolveGen_;rs->root=r;rs->fog=fog;rs->classic=&materialFor(shader,shader.defaultTechnique(),r);
                    rs->inst=rs->classic->program?instFor(shader,shader.defaultTechnique(),r):nullptr;rs->mesh=&propMesh(d);rs->texture=d.hasTexture?propTextures_.at(d.texture).Get():nullptr;}
                if(!rs->classic->program){gap("prop",rs->classic->error);continue;}
                fast_.push_back({&d,rs});continue;}
            const double tree0=perfOn_?qpcMs():0;
            if(const auto* model=pre&&!pre->treeEffect?nullptr:treeModel(d)){if(!treeOnce(d)){if(perfOn_)perf_.ms[PassPerf::ResolveTrees]+=qpcMs()-tree0;continue;}
                ++treeDrawsThisFrame_;
                Material* im=instTree(0,root);if(!im){drawTreeModel(*model,d,grid,projection,time,delta,lighting,fogColor,root,nullptr);continue;}
                auto& gpuTree=treeGpuFor(*model);const auto ow=render::windDirectionObjectSpace(lighting,d.world);
                for(const auto& sub:model->subsets){if(sub.texture>=gpuTree.textures.size()){gap("tree model","tree model texture index");continue;}
                    Item it;it.m=im;it.mesh=&gpuTree.mesh;it.texture=gpuTree.textures[sub.texture].Get();it.first=sub.firstIndex;it.count=sub.indexCount;it.tree=true;it.draw=&d;fillInstance(it.inst,d.world,&model->bounds,&ow);items_.push_back(it);}
                if(perfOn_)perf_.ms[PassPerf::ResolveTrees]+=qpcMs()-tree0;continue;}
            if(perfOn_)perf_.ms[PassPerf::ResolveTrees]+=qpcMs()-tree0;
            const auto& shader=*d.shader;const int r=d.water?0:root;auto* rs=resolvedFor(d);
            if(rs&&(rs->gen!=resolveGen_||rs->root!=r||rs->fog!=fog)){rs->gen=resolveGen_;rs->root=r;rs->fog=fog;rs->classic=&materialFor(shader,shader.defaultTechnique(),r);
                rs->inst=rs->classic->program?instFor(shader,shader.defaultTechnique(),r):nullptr;rs->mesh=&propMesh(d);rs->texture=d.hasTexture?propTextures_.at(d.texture).Get():nullptr;}
            auto& classic=rs?*rs->classic:materialFor(shader,shader.defaultTechnique(),r);
            if(!classic.program){gap("prop",classic.error);continue;}
            if(d.water||!d.hasTexture){blended_.push_back(&d);continue;}
            Material* im=rs?rs->inst:instFor(shader,shader.defaultTechnique(),r);
            if(classic.resolved.blend){if(!im){blended_.push_back(&d);continue;}   // blended + instanced: one ordered stream with the legacy blended draws
                Item it;it.m=im;it.mesh=rs?rs->mesh:&propMesh(d);it.texture=rs?rs->texture:propTextures_.at(d.texture).Get();it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.draw=&d;propInstance(it,d,lighting);
                blendedItems_.push_back(it);continue;}
            if(!im){legacy_.push_back(&d);continue;}
            Item it;it.m=im;it.mesh=rs?rs->mesh:&propMesh(d);it.texture=rs?rs->texture:propTextures_.at(d.texture).Get();it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.draw=&d;propInstance(it,d,lighting);items_.push_back(it);}
        if(perfOn_){perf_.ms[PassPerf::ResolveSerial]+=qpcMs()-t0;perf_.treeDraws+=treeDrawsThisFrame_;}treeDrawsThisFrame_=0;
        {constexpr size_t chunk=512;const size_t chunks=(fast_.size()+chunk-1)/chunk;if(chunkOut_.size()<chunks)chunkOut_.resize(chunks);
            const auto classify=[&](size_t ci){auto& o=chunkOut_[ci];o.items.clear();o.blendedItems.clear();o.legacy.clear();o.blended.clear();
                for(size_t i=ci*chunk;i<std::min(fast_.size(),(ci+1)*chunk);++i){const auto& d=*fast_[i].draw;const auto& rs=*fast_[i].rs;const auto& classic=*rs.classic;
                    if(d.water||!d.hasTexture){o.blended.push_back(&d);continue;}
                    Material* im=rs.inst;
                    if(classic.resolved.blend&&!im){o.blended.push_back(&d);continue;}
                    if(!im){o.legacy.push_back(&d);continue;}
                    Item it;it.m=im;it.mesh=rs.mesh;it.texture=rs.texture;it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.draw=&d;propInstance(it,d,lighting);
                    (classic.resolved.blend?o.blendedItems:o.items).push_back(it);}};
            if(pool_&&chunks>1)pool_->run(chunks,classify);else for(size_t ci=0;ci<chunks;++ci)classify(ci);
            for(size_t ci=0;ci<chunks;++ci){const auto& o=chunkOut_[ci];items_.insert(items_.end(),o.items.begin(),o.items.end());blendedItems_.insert(blendedItems_.end(),o.blendedItems.begin(),o.blendedItems.end());
                legacy_.insert(legacy_.end(),o.legacy.begin(),o.legacy.end());blended_.insert(blended_.end(),o.blended.begin(),o.blended.end());}
            std::sort(legacy_.begin(),legacy_.end());}   // stream order (pf.draws is one vector)
        if(perfOn_){const double now=qpcMs();perf_.ms[PassPerf::Resolve]+=now-t0;t0=now;}
        submitInstanced(context,items_,[&](Material& m,const Item& first){bindInstancedFrame(m,first,grid,projection,nullptr,time,delta,lighting);receiver(m,grid);m.state->bind(context,m.program.get(),fogColor);m.program->bind(context);},false);
        if(perfOn_){const double now=qpcMs();perf_.ms[PassPerf::Draw]+=now-t0;t0=now;}
        for(const auto* d:legacy_)drawPropLegacy(context,*d,grid,projection,fogColor,root,time,delta,lighting);
        // Blended: after every opaque draw, far to near (stable: equal distances keep the stream order). Instanced blended
        // draws and the per-draw ones (water, no instanced pack) share one ordering; runs of instanced draws are submitted
        // in that order (adjacent identical keys merge into one instanced call, nothing is reordered).
        const auto& eye=camera_.eye;const auto d2=[&](const stream11::PropDraw* d){const float x=d->world[12]-eye[0],y=d->world[13]-eye[1],z=d->world[14]-eye[2];return x*x+y*y+z*z;};
        blendOrder_.clear();for(const auto* d:blended_)blendOrder_.push_back({d2(d),d,SIZE_MAX});for(size_t i=0;i<blendedItems_.size();++i)blendOrder_.push_back({d2(blendedItems_[i].draw),blendedItems_[i].draw,i});
        std::stable_sort(blendOrder_.begin(),blendOrder_.end(),[&](const BlendEntry& a,const BlendEntry& b){if(a.d2!=b.d2)return a.d2>b.d2;return a.draw<b.draw;});   // ties: stream order
        const auto bindBlended=[&](Material& m,const Item& first){bindInstancedFrame(m,first,grid,projection,nullptr,time,delta,lighting);receiver(m,grid);m.state->bind(context,m.program.get(),fogColor);m.program->bind(context);};
        for(size_t i=0;i<blendOrder_.size();){
            if(blendOrder_[i].item==SIZE_MAX){drawPropLegacy(context,*blendOrder_[i].draw,grid,projection,fogColor,root,time,delta,lighting);++i;continue;}
            run_.clear();for(;i<blendOrder_.size()&&blendOrder_[i].item!=SIZE_MAX;++i)run_.push_back(blendedItems_[blendOrder_[i].item]);
            submitInstanced(context,run_,bindBlended,false,true);}
        if(perfOn_){perf_.blended+=blendOrder_.size();perf_.ms[PassPerf::Uniforms]+=qpcMs()-t0;}}
    // One cascade: the same caster set as before (cascade box test, cutout from the classic material, tree models once per
    // (guid, mesh)), minus props smaller than shadowMinTexels_ shadow texels in cascades >= 1 (they cover < 2 texels there).
    void drawCastersBatched(ID3D11DeviceContext* c,uint32_t ci,const dx11::shadow::Cascade& cs,float time,float delta,const render::EnvironmentLighting& lighting){
        const double select0=perfOn_?qpcMs():0;items_.clear();legacy_.clear();const float minExtent=ci>0?shadowMinTexels_*cs.texelWorld:0.f;
        if(casterFrame_!=serial_){casterFrame_=serial_;casters_.clear();   // once per frame: world boxes + the camera-based original caster clipping
            casterMeshes_.clear();for(const auto& d:pf_.draws)casterMeshes_.push_back(d.water||d.enhancedWater?nullptr:&propMesh(d));   // serial: the mesh cache may fill
            constexpr size_t chunk=512;const size_t chunks=(pf_.draws.size()+chunk-1)/chunk;if(casterOut_.size()<chunks)casterOut_.resize(chunks);
            const auto select=[&](size_t k){auto& o=casterOut_[k];o.clear();   // PERF P7: worker pool, chunk-ordered merge
                for(size_t i=k*chunk;i<std::min(pf_.draws.size(),(k+1)*chunk);++i){auto* mesh=casterMeshes_[i];if(!mesh)continue;const auto& d=pf_.draws[i];const auto box=transformBox(mesh->objectBox,d.world);
                    if(casterClipping_){const float x=box[3]-box[0],y=box[4]-box[1],z=box[5]-box[2];const float r=.5f*std::sqrt(x*x+y*y+z*z);
                        const float cx=(box[0]+box[3])*.5f-camera_.eye[0],cy=(box[1]+box[4])*.5f-camera_.eye[1],cz=(box[2]+box[5])*.5f-camera_.eye[2];
                        if(r<=200.f&&r*r<=.025f*.025f*(cx*cx+cy*cy+cz*cz))continue;}
                    o.push_back({&d,mesh,box});}};
            if(pool_&&chunks>1)pool_->run(chunks,select);else for(size_t k=0;k<chunks;++k)select(k);
            for(size_t k=0;k<chunks;++k)casters_.insert(casters_.end(),casterOut_[k].begin(),casterOut_[k].end());}
        const bool fog=env::SkyRenderer11::inherited(frame_).fog;
        for(const auto& cand:casters_){const auto& d=*cand.draw;auto& mesh=*cand.mesh;const auto& box=cand.box;
            if(!dx11::shadow::intersects(cs,box))continue;
            if(minExtent>0&&std::max({box[3]-box[0],box[4]-box[1],box[5]-box[2]})<minExtent)continue;
            const auto* pre=resolvedFor(d);
            if(const auto* model=pre&&!pre->treeEffect?nullptr:treeModel(d)){if(!treeOnce(d))continue;
                auto& gpuTree=treeGpuFor(*model);const auto ow=render::windDirectionObjectSpace(lighting,d.world);auto& classicTreeMaterial=classicTree();
                bool fallback=false;for(const auto& sub:model->subsets){Material* im=instTree(sub.leaf?1u:0u,2);if(!im||sub.texture>=gpuTree.textures.size()){fallback=true;break;}}
                if(fallback){drawTreeModel(*model,d,cs.viewProjection,cs.projection,time,delta,lighting,{},2,&cs);continue;}
                for(const auto& sub:model->subsets){Item it;it.m=instTree(sub.leaf?1u:0u,2);it.mesh=&gpuTree.mesh;it.texture=gpuTree.textures[sub.texture].Get();it.first=sub.firstIndex;it.count=sub.indexCount;
                    it.tree=true;it.cutout=sub.leaf;it.classic=&classicTreeMaterial.resolved;it.draw=&d;fillInstance(it.inst,d.world,&model->bounds,&ow);items_.push_back(it);}
                continue;}
            const auto& shader=*d.shader;auto* rs=resolvedFor(d);
            if(rs&&(rs->casterGen!=resolveGen_||rs->casterFog!=fog)){rs->casterGen=resolveGen_;rs->casterFog=fog;rs->casterClassic=&materialFor(shader,shader.defaultTechnique(),0);
                rs->casterInst=rs->casterClassic->program?instFor(shader,rs->casterClassic->resolved.alphaTest?1u:0u,2):nullptr;}
            auto& classic=rs?*rs->casterClassic:materialFor(shader,shader.defaultTechnique(),0);if(!classic.program)continue;const bool cutout=classic.resolved.alphaTest;
            Material* im=rs?rs->casterInst:instFor(shader,cutout?1u:0u,2);
            if(!im){auto& m=material(shader.name(),ResourceCatalog::normalizeName(shader.effect()),cutout?1u:0u,2);if(!m.program)continue;   // per-draw caster (as before)
                bindPropDraw(*m.program,d,cs.viewProjection,cs.projection,cs.view,time,delta,lighting,nullptr);shadowMaps_->bindCaster(c,*m.program,cutout,classic.resolved);
                mesh.buffers.draw(c,d.range.firstFace*3,d.range.faceCount*3,layout(mesh,shader.name()+"#cast"+std::to_string(cutout),m,cutout?1u:0u));++casterDraws_;if(perfOn_){++perf_.casterCalls;++perf_.casterInstances;}continue;}
            Item it;it.m=im;it.mesh=&mesh;it.texture=d.hasTexture?propTextures_.at(d.texture).Get():nullptr;it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.cutout=cutout;it.classic=&classic.resolved;it.draw=&d;propInstance(it,d,lighting);items_.push_back(it);}
        if(perfOn_)perf_.ms[PassPerf::CasterSelect]+=qpcMs()-select0;
        submitInstanced(c,items_,[&](Material& m,const Item& first){bindInstancedFrame(m,first,cs.viewProjection,cs.projection,&cs.view,time,delta,lighting);shadowMaps_->bindCaster(c,*m.program,first.cutout,*first.classic);},true);
        casterDraws_+=items_.size();}
    // ---- PERF P5 diagnostics ----
    void perfFrame(){gpuTimer_.beginFrame(gpu_.context(),perf_);const double now=qpcMs();if(!perfWindow_)perfWindow_=now;
        if(now-perfWindow_>=5000){logInfo("Profile","dx11 props "+perfReport(true));perfWindow_=now;}}
public:
    // mod_image ENHANCED only (DX11Backend::createWorldRenderer): actor / first-person glow-mask alpha scale; 1 = unchanged (classic).
    void actorGlow(float scale){actorGlow_=scale>=0.f&&scale<1.f?scale:1.f;}
    // [2026-10-30] live render-size change: sample grids use width_/height_; the scene copy (water / ocean) is re-made at the
    // new size (moon fade re-sizes its own copy on capture). A failed re-make turns the scene copy users off, as at start.
    void resize(uint32_t width,uint32_t height)override{
        if(!width||!height||(width==width_&&height==height_))return;width_=width;height_=height;
        if(sceneTargets_){sceneTargets_.reset();
            try{sceneTargets_=std::make_unique<mod::SceneTargets11>(gpu_,width_,height_);}
            catch(const std::exception& e){water_.reset();ocean_.reset();enh_.water=false;oceanFailed_=true;logWarn("GameWorld",std::string("scene targets could not follow the new size; enhanced water / modern ocean off: ")+e.what());}}
    }
    void testWeatherSky(float cover,float thickness)override{testCover_=cover;testThickness_=thickness;}
    void adminWeatherActive(bool on)override{adminWeather_=on;}
    // [2026-11-01] Options > Video, world side (LiveVideoOptions). Shadows / quality / smoothing drive the ENHANCED sun
    // shadows (classic DX11 draws no shadows: nothing to switch); the vegetation options scale the ENHANCED grass (the
    // original procedural vegetation layer is not ported). Filtering / anisotropy rebuild the world sampler; the caps limit
    // particle quads, spherical lights and blood splats per frame. Applied between frames (Java dispatch, run thread).
    std::string videoOptions(const LiveVideoOptions& o)override{
        std::string note;const auto add=[&](const std::string& s){note+=(note.empty()?"":", ")+s;};
        const auto flag=[&](int v,bool& field,const char* what){if(v<0||(v!=0)==field)return false;field=v!=0;add(std::string(what)+(field?" on":" off")+(enh_.shadows?"":" (no DX11 shadows without ENHANCED)"));return true;};
        bool shadowsChanged=false;
        shadowsChanged|=flag(o.shadows,shadowOption_,"shadows");shadowsChanged|=flag(o.sceneryShadows,sceneryShadows_,"scenery shadows");shadowsChanged|=flag(o.characterShadows,characterShadows_,"character shadows");
        if(o.shadowQuality>=0&&!envDefined(L"DF64_SHADOW_QUALITY")){static const dx11::shadow::Quality q[4]{dx11::shadow::Quality::Low,dx11::shadow::Quality::Medium,dx11::shadow::Quality::High,dx11::shadow::Quality::Ultra};
            const auto want=q[std::clamp(o.shadowQuality,0,3)];if(want!=shadowSettings_.quality){shadowSettings_.quality=want;shadowMaps_.reset();shadowsChanged=true;add(std::string("shadow quality ")+dx11::shadow::name(want));}}
        if(o.shadowSmoothing>=0){const int s=std::clamp(o.shadowSmoothing,0,3);if(s!=shadowSmoothing_){shadowSmoothing_=s;shadowMaps_.reset();shadowsChanged=true;add("shadow smoothing pcf "+std::to_string(shadowProfile().pcfRadius));}}
        if(shadowsChanged){shownCascades_.clear();cascades_.clear();}
        if(o.filtering>=0||o.anisotropyLevel>=0){const int f=o.filtering>=0?std::clamp(o.filtering,0,2):(filtering_>=0?filtering_:2),a=o.anisotropyLevel>=0?std::clamp(o.anisotropyLevel,0,3):(anisotropyLevel_>=0?anisotropyLevel_:2);
            if(f!=filtering_||a!=anisotropyLevel_){filtering_=f;anisotropyLevel_=a;const UINT x=f==2?(2u<<a):1u;rebuildSampler(f==0?D3D11_FILTER_MIN_MAG_MIP_POINT:x>1?D3D11_FILTER_ANISOTROPIC:D3D11_FILTER_MIN_MAG_MIP_LINEAR,x);
                add(std::string("texture filtering ")+(f==0?"point":f==1?"linear":"anisotropic x"+std::to_string(x)));}}
        const auto cap=[&](int v,size_t& field,const char* what){if(v<0||static_cast<size_t>(v)==field)return;field=static_cast<size_t>(v);add(std::string(what)+" "+std::to_string(v));};
        cap(o.maxParticles,maxParticles_,"max particles");cap(o.maxDynamicLights,maxDynamicLights_,"max dynamic lights");cap(o.maxBloodstains,maxBloodstains_,"max bloodstains");
        if(o.vegetationArea>=0||o.vegetationDensity>=0){const int area=o.vegetationArea>=0?std::clamp(o.vegetationArea,50,200):vegetationArea_,density=o.vegetationDensity>=0?std::clamp(o.vegetationDensity,10000,100000):vegetationDensity_;
            if(area!=vegetationArea_||density!=vegetationDensity_){vegetationArea_=area;vegetationDensity_=density;
                // Java defaults 50 / 30000 = the grass as configured (DF64_GRASS_DISTANCE / DENSITY); the options scale it.
                if(grass_){grassSettings_.distance=std::clamp(grassBase_.distance*vegetationArea_/50.f,20.f,400.f);grassSettings_.density=std::clamp(grassBase_.density*vegetationDensity_/30000.f,0.f,3.f);
                    add("grass distance "+std::to_string(int(grassSettings_.distance))+" m density "+std::to_string(grassSettings_.density).substr(0,4));}
                else add("vegetation "+std::to_string(vegetationArea_)+" / "+std::to_string(vegetationDensity_)+" (no DX11 vegetation layer without ENHANCED grass)");}}
        return note;}
    dx11::shadow::Profile shadowProfile()const{auto p=dx11::shadow::profile(shadowSettings_.quality);   // Options > Video shadow smoothing: Low 0 / Medium 1 / High = quality default / Max 2 texel PCF
        if(shadowSmoothing_==0)p.pcfRadius=0;else if(shadowSmoothing_==1)p.pcfRadius=1;else if(shadowSmoothing_==3)p.pcfRadius=2;return p;}
    // The old sampler stays referenced until the next rebuild (draw code may still hold the raw pointer bound this frame).
    void rebuildSampler(D3D11_FILTER filter,UINT anisotropy){D3D11_SAMPLER_DESC sd{};sd.Filter=filter;sd.MaxAnisotropy=std::clamp<UINT>(anisotropy,1,16);
        sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;sd.ComparisonFunc=D3D11_COMPARISON_NEVER;
        dx11::ComPtr<ID3D11SamplerState> next;checked(gpu_.device()->CreateSamplerState(&sd,&next),"world sampler (options)");retiredSampler_=sampling_;sampling_=next;}
    void objectClipping(bool enabled,float maxRadius,float function)override{   // 0x49 (012c7ce0 flag 2); DF64_OBJECT_CLIPPING=0 always wins
        if(!envFlag(L"DF64_OBJECT_CLIPPING",true))return;clipping_.enabled=enabled;if(std::isfinite(maxRadius)&&maxRadius>0)clipping_.maxRadius=maxRadius;if(function>0&&std::isfinite(function))clipping_.k=1.f/function;}
    std::string perfReport(bool reset)override{
        if(!perfOn_)return "DF64_PROFILE=1 not set";auto& p=perf_;const auto& oc=dx11::OriginalProgram::counters();
        const double f=p.frames?static_cast<double>(p.frames):1.0,sf=p.shadowFrames?static_cast<double>(p.shadowFrames):1.0;
        std::string out="frames="+std::to_string(p.frames)+" shadow_frames="+std::to_string(p.shadowFrames);
        const auto num=[](double v){char b[32];std::snprintf(b,sizeof b,"%.3f",v);return std::string(b);};
        for(int b=0;b<PassPerf::Count;++b){const bool shadow=PassPerf::shadowBucket(b);out+=" "+std::string(PassPerf::name(b))+"="+num(p.ms[b]/(shadow?sf:f));}
        out+=" draws="+num(p.draws/f)+" draw_calls="+num(p.drawCalls/f)+" instances="+num(p.instances/f)+" blended="+num(p.blended/f)+" caster_calls="+num(p.casterCalls/sf)+" caster_instances="+num(p.casterInstances/sf)
            +" program_changes="+num(p.programChanges/f)+" state_changes="+num(p.stateChanges/f)+" texture_changes="+num(p.textureChanges/f)
            +" cb_uploads_all="+num((oc.uploads-perfUploads0_)/f)+" cb_bytes_all="+num((oc.uploadBytes-perfBytes0_)/f)+" program_binds_all="+num((oc.binds-perfBinds0_)/f)
            +" cascades_rendered="+num(p.cascadesRendered/sf)+" tree_models="+num(p.treeDraws/f)+" gpu_props="+num(p.gpuFrames?p.gpuProps/p.gpuFrames:0)+" gpu_shadow="+num(p.gpuFrames?p.gpuShadow/p.gpuFrames:0)+" gpu_frames="+std::to_string(p.gpuFrames);
        if(reset){perf_=PassPerf{};perfUploads0_=oc.uploads;perfBytes0_=oc.uploadBytes;perfBinds0_=oc.binds;}
        return out;}
private:
    // PERF P5 batching state + switches (DF64_PROP_BATCH=0: previous per-draw loop; DF64_SHADOW_MIN_TEXELS: far-cascade
    // small-caster cull, 0 = off; object clipping = the original SFRenderOptimizer rule, DF64_OBJECT_CLIPPING=0 = off,
    // DF64_OBJECT_CLIPPING_K = the VideoOptions MaxFunctionValue (default 200), DF64_OBJECT_CLIPPING_MAX_RADIUS (100 m)).
    bool batchOn_=envFlag(L"DF64_PROP_BATCH",true);float shadowMinTexels_=std::max(0.f,envFloat(L"DF64_SHADOW_MIN_TEXELS",0.f));
    // Original caster clipping (mw 013b7590 / 013b79a0): no shadow cast when R <= 200 and R / distance <= 0.025. DF64_SHADOW_CLIPPING=0 = off.
    bool casterClipping_=envFlag(L"DF64_SHADOW_CLIPPING",true);
    stream11::ObjectClipping clipping_{envFlag(L"DF64_OBJECT_CLIPPING",true),std::clamp(envFloat(L"DF64_OBJECT_CLIPPING_MAX_RADIUS",100.f),10.f,400.f),std::clamp(envFloat(L"DF64_OBJECT_CLIPPING_K",200.f),20.f,1000.f)};
    std::map<std::tuple<std::string,bool,int,uint32_t>,Material> instMaterials_;std::map<std::tuple<const ShaderDefinition*,bool,int,uint32_t>,Material*> instFast_;uint32_t materialSeq_=0;
    struct CasterCandidate {const stream11::PropDraw* draw=nullptr;Mesh* mesh=nullptr;std::array<float,6> box{};};std::vector<CasterCandidate> casters_;uint64_t casterFrame_=0;
    std::unordered_map<const void*,Mesh*> meshByKey_;std::vector<Resolved> resolved_;uint64_t resolveGen_=1;
    struct BlendEntry {float d2=0;const stream11::PropDraw* draw=nullptr;size_t item=SIZE_MAX;};std::vector<BlendEntry> blendOrder_;std::vector<Item> blendedItems_,run_;
    std::vector<dx11::shadow::Cascade> shownCascades_;std::array<float,3> shownSun_{0,0,0};uint64_t shadowFrame_=0;bool staggerOn_=envFlag(L"DF64_SHADOW_STAGGER",true);
    struct FastDraw {const stream11::PropDraw* draw=nullptr;Resolved* rs=nullptr;};std::vector<FastDraw> fast_;
    struct ChunkOut {std::vector<Item> items,blendedItems;std::vector<const stream11::PropDraw*> legacy,blended;};std::vector<ChunkOut> chunkOut_;
    struct SortKey {uint64_t a=0,b=0,c=0;uint32_t index=0;};std::vector<SortKey> keys_;std::vector<Item> sorted_;
    struct TreeGpu;struct TreeSlot {Material* m=nullptr;bool ready=false;};TreeSlot treeInst_[2][3][2]{};Material* treeClassic_[2]{};
    std::unordered_map<const void*,modtreemodels::Library::Choice> treeChoice_;std::unordered_map<const void*,uint32_t> treeMeshIds_;std::unordered_set<uint64_t> drawnTreeKeys_;
    std::unordered_map<const modtreemodels::Model*,TreeGpu*> treeGpuByModel_;
    uint64_t treeDrawsThisFrame_=0;std::vector<Mesh*> casterMeshes_;std::vector<std::vector<CasterCandidate>> casterOut_;std::unique_ptr<JobPool> pool_;
    InstanceRing ring_;std::vector<InstanceData> instanceData_;std::vector<Item> items_;std::vector<const stream11::PropDraw*> legacy_,blended_;
    float actorGlow_=1.f;bool perfOn_=PhaseProfile::enabled();PassPerf perf_;GpuPassTimer gpuTimer_;double perfWindow_=0;const void* perfLastProgram_=nullptr;uint64_t perfUploads0_=0,perfBytes0_=0,perfBinds0_=0;
    dx11::Device& gpu_;uint32_t width_,height_;WorldRenderData data_;EnhancedSettings enh_;
    stream11::Assets assets_;stream11::GapLog gaps_;stream11::TerrainWorld terrain_;stream11::PropWorld props_;
    std::vector<std::filesystem::path> packs_;dx11::ComPtr<ID3D11SamplerState> sampling_,retiredSampler_;
    // Options > Video (videoOptions): Java defaults; filtering_ / anisotropyLevel_ start unknown (-1) so the first record applies
    bool shadowOption_=true,sceneryShadows_=true,characterShadows_=true;int shadowSmoothing_=2,filtering_=-1,anisotropyLevel_=-1;
    size_t maxParticles_=1000,maxDynamicLights_=1000,maxBloodstains_=1000,particleBudget_=SIZE_MAX;int vegetationArea_=50,vegetationDensity_=30000;mod::grass::Settings grassBase_;
    std::map<std::tuple<std::string,bool,int,uint32_t>,Material> materials_;std::map<std::string,Mesh> terrainMeshes_,propMeshes_;std::set<std::string> propEffects_;
    std::map<uint32_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTextures_,propTextures_;dx11::ComPtr<ID3D11ShaderResourceView> environment_;
    std::unique_ptr<env::SkyRenderer11> sky_;std::unique_ptr<env::EnvironmentFrameBuilder> builder_;env::EnvironmentFrame frame_;bool domeReady_=false;
    std::vector<std::filesystem::path> actorPacks_{portRoot()/L"dx11_dev/out_actor/skin_effects",portRoot()/L"dx11_dev/out/fixed_function",portRoot()/L"dx11_dev/out_world/stream_effects/fixed_function"};
    std::map<std::tuple<std::string,bool,int,uint32_t>,ActorProgram> actorPrograms_;std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> actorTextures_;
    std::map<const StaticMesh*,std::pair<std::weak_ptr<const StaticMesh>,Mesh>> actorMeshes_;std::map<const StaticMesh*,std::pair<std::weak_ptr<const StaticMesh>,ActorReferencePose>> references_;
    std::unique_ptr<dx11::Tracer11> tracer_;std::unique_ptr<dx11::TransientRing> tracerRing_;bool tracerFailed_=false;
    std::unique_ptr<dx11::Particles11> particles_;std::unique_ptr<dx11::Weather11> weather11_;std::unique_ptr<dx11::TransientRing> fxVertices_,fxIndices_;std::string fxError_;
    particles::forward::Weather weatherState_;std::map<std::string,std::pair<dx11::ComPtr<ID3D11ShaderResourceView>,uint64_t>> fxTextures_;uint64_t fxTextureClock_=0;
    std::unique_ptr<dx11::lightvol::VolumeGeometry> volumeGeometry_;std::unique_ptr<dx11::lightvol::StencilVolumes11> volumes_;std::unique_ptr<dx11::lightvol::SphereGlow11> glow_;std::string volumeError_;
    std::map<std::string,std::pair<dx11::OriginalMesh,uint64_t>> splatMeshes_;uint64_t splatClock_=0;std::unique_ptr<dx11::OriginalMesh> sphereVolume_,glowPolygon_;
    RegionCamera camera_;std::set<std::string> reported_;bool checkedCatalogue_=false;
    // enhanced state
    uint64_t serial_=0,terrainSerial_=0,propSerial_=0;stream11::TerrainFrame tf_;stream11::PropFrame pf_;double nextResidencyLog_=0;
    Mat envView_{},envProjection_{};std::array<float,3> envEye_{};float envTime_=0;
    std::unique_ptr<mod::gaia_weather::GaiaWeather11> weather_;std::unique_ptr<mod::gaia_weather::MoonFade11> moonFade_;mod::gaia_weather::WeatherTracker tracker_;
    float testCover_=-1,testThickness_=-1;bool adminWeather_=false;mod::gaia_weather::WeatherFrame weatherFrame_;std::vector<mod::gaia_weather::BoxObservation> boxObs_,boxObsNext_;bool weatherReady_=false;
    std::unique_ptr<mod::gaia::GaiaSky11> gaiaSky_;mod::gaia::GaiaFrame gaia_;env::EnvironmentFrame gaiaSkyFrame_;
    std::unique_ptr<mod::EnhancedSky11> enhancedSky_;mod::SkyLights skyLights_;mod::V3 skyFog_{};ID3D11ShaderResourceView* skyCube_=nullptr;
    std::unique_ptr<mod::OceanRenderer11> ocean_;bool oceanOn_=false,oceanFailed_=false;   // modern ocean (ocean_state.hpp): created on the first modern frame
    std::unique_ptr<mod::WaterRenderer11> water_;std::unique_ptr<mod::SceneTargets11> sceneTargets_;std::map<std::string,render::MeshData> waterMeshes_;std::map<std::string,std::array<float,6>> propBoxes_;
    dx11::shadow::Settings shadowSettings_;std::unique_ptr<dx11::shadow::ShadowMaps> shadowMaps_;std::vector<dx11::shadow::Cascade> cascades_;dx11::shadow::View shadowView_;std::array<float,3> sun_{0,-1,0};
    bool shadowsActive_=false,shadowsLit_=false;uint64_t casterDraws_=0;modterrain::TerrainTextureOverrides terrainOverrides_{false,{}};
    std::map<std::tuple<const ShaderDefinition*,bool,int,uint32_t>,Material*> materialFast_;
    std::unique_ptr<mod::grass::GrassRenderer11> grass_;mod::grass::Settings grassSettings_;mod::grass::MaterialTable grassMaterials_;
    std::map<std::string,std::vector<mod::grass::Footprint>> grassFootprints_;std::vector<mod::grass::V3> clearance_;uint64_t grassDraws_=0;
    modbuildings::BuildingTextureOverrides buildingOverrides_{false,{}};modtreemodels::Library treeModels_;
    struct TreeGpu {Mesh mesh;std::vector<dx11::ComPtr<ID3D11ShaderResourceView>> textures;};std::map<std::string,TreeGpu> treeGpu_;std::set<std::pair<uint32_t,std::string>> drawnTrees_;
};

class DX11Backend final:public RenderBackend {
public:
    explicit DX11Backend(const RenderBackendCreateInfo& info):gpu_(dx11::Driver::Hardware),window_(info.window),width_(info.width),height_(info.height),anisotropy_(info.anisotropy),enh_(info.enhanced){
        interval_=info.presentInterval>=0?static_cast<UINT>(std::min(info.presentInterval,4)):(info.waitForVSync?1u:0u);
        // [2026-11-01] tearing is allowed on the swapchain whenever supported (Present uses it only at interval 0), so the
        // Options > Video vsync switch (videoOptions) can turn vsync off live without recreating the swapchain.
        const bool tearing=dx11::Swapchain::tearingSupported(gpu_);
        chain_=std::make_unique<dx11::Swapchain>(gpu_,window_,width_,height_,tearing);
        logInfo("GameWorld",std::string("presentation: dx11 flip-model swapchain ")+std::to_string(width_)+"x"+std::to_string(height_)+" WaitForVSync="+(info.waitForVSync?"true":"false")+" interval="+std::to_string(interval_)+" tearing="+(chain_->tearingEnabled()?"yes":"no")+" adapter "+gpu_.adapterName());
        pending_.clear();   // projected lights, spherical lights, particles/weather: drawn (light_volumes11, fx_particle11, fx_weather11)
        logInfo("GameWorld",std::string("dx11 visuals: ")+(enh_.any()?"ENHANCED":"classic")+" shadows="+(enh_.shadows?"on":"off")+" water="+(enh_.water?"on":"off")+" sky="+(enh_.sky?"on":"off")+" image="+(enh_.image?"on":"off")+" props="+(enh_.props?"on":"off")+" terrain="+(enh_.terrain?"on":"off")+" grass="+(enh_.grass?"on":"off")+" tree-models="+(enh_.treeModels?"on":"off")+" buildings="+(enh_.buildings?"on":"off")+" materials="+(enh_.materials?"on":"off")+" (from "+enh_.source+")");
    }
    RenderBackendKind kind()const override{return RenderBackendKind::DX11;}
    RenderSize size()const override{return {width_,height_};}
    // [2026-10-30] live render-size change (GameWorld::resize): swapchain + depth (transactional, dx11_dev Swapchain::resize),
    // then the post stage and the mirror-only UI target at the new size. The shared UI textures are NOT made here: GameWorld
    // calls mirrorUiRecreate with a new uiGeneration right after (Unity reopens on that). CPU-copy UI (fixed-size block)
    // refuses (the picture keeps scaling, as before). false = nothing changed.
    bool resize(RenderSize size)override{
        if(!size.width||!size.height||lost())return false;if(size.width==width_&&size.height==height_)return true;
        if(uiTarget_&&uiMode_==unity_mirror::ui_mode::cpu)return false;
        const uint32_t oldW=width_,oldH=height_;
        post_.reset();image_.reset();   // their side targets are sized; rebuilt below (at the old size when the swapchain refuses)
        bool ok=false;
        try{chain_->resize(size.width,size.height);width_=size.width;height_=size.height;ok=true;}
        catch(const std::exception& e){logWarn("GameWorld",std::string("swapchain resize to ")+std::to_string(size.width)+"x"+std::to_string(size.height)+" failed: "+e.what());}
        if(postCreated_){const std::string keep=pending_;const auto line=createPostStage(WorldRenderData{},postSettings_);pending_=keep;firstImage_=true;
            logInfo("GameWorld","post process at "+std::to_string(width_)+"x"+std::to_string(height_)+": "+line);}
        staging_.Reset();stagingW_=stagingH_=0;
        if(ok&&uiTarget_){   // mirror-only UI target (the shared pair is released until mirrorUiRecreate)
            uiRtv_.Reset();uiTarget_.Reset();for(auto& m:uiMutex_)m.Reset();for(auto& t:uiShared_)t.Reset();for(auto& h:uiHandle_)if(h.h){CloseHandle(h.h);h.h=nullptr;}
            try{D3D11_TEXTURE2D_DESC d{};d.Width=width_;d.Height=height_;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;
                d.Usage=D3D11_USAGE_DEFAULT;d.BindFlags=D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE;
                checked(gpu_.device()->CreateTexture2D(&d,nullptr,&uiTarget_),"mirror UI target");checked(gpu_.device()->CreateRenderTargetView(uiTarget_.Get(),nullptr,&uiRtv_),"mirror UI view");}
            catch(const std::exception& e){uiFailed_=true;uiTarget_.Reset();uiRtv_.Reset();uiMode_=0;uiTextureCount_=0;
                logWarn("UnityMirror",std::string("mirror-only UI target could not follow the new size, nothing is shared: ")+e.what());}}
        if(ok)logInfo("GameWorld","render size "+std::to_string(oldW)+"x"+std::to_string(oldH)+" -> "+std::to_string(width_)+"x"+std::to_string(height_)+" (swapchain, depth, post"+(uiTarget_?", mirror UI target":"")+")");
        bind();return ok;
    }
    bool lost()const override{return lost_||chain_->lost();}
    bool resetPending()override{return false;}
    void bind(){auto* c=gpu_.context();ID3D11RenderTargetView* rt=chain_->target();c->OMSetRenderTargets(1,&rt,chain_->depthView());
        D3D11_VIEWPORT v{0,0,static_cast<float>(width_),static_cast<float>(height_),0,1};c->RSSetViewports(1,&v);}
    void beginWorldFrame(const render::EnvironmentLighting& lighting)override{
        auto* c=gpu_.context();bind();postOption_=postWanted_;   // an Options change takes effect on a frame boundary
        // 10075fd0: clear with the global fog object's packed colour, else 0 (no sRGB reinterpretation).
        const uint32_t clear=(lighting.present&render::env_present::fog)?lighting.packedFogColor:0u;
        const auto color=unpack(clear);c->ClearRenderTargetView(chain_->target(),color.data());
        c->ClearDepthStencilView(chain_->depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
        if(!postOption_)return;   // Options > Video post process off: the scene goes straight to the back buffer
        if(image_)image_->begin(c,clear,chain_->depthView());
        else if(post_&&post_->active())post_->begin(c,clear,chain_->depthView());
    }
    void beginOverlayFrame()override{
        auto* c=gpu_.context();bind();const float black[4]={0,0,0,1};c->ClearRenderTargetView(chain_->target(),black);
        c->ClearDepthStencilView(chain_->depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
    }
    void endScene(const char*)override{}
    void abortScene()override{bind();}
    PresentStatus present()override{
        if(gamma_!=1.f&&!mirrorOnly_&&!lost()){   // Options > Video gamma (GammaPass); mirror-only: Unity owns the picture
            try{if(!gammaPass_&&!gammaFailed_)gammaPass_=std::make_unique<GammaPass>(gpu_);
                if(gammaPass_)gammaPass_->apply(gpu_.context(),chain_->backBuffer(),chain_->target(),gamma_);}
            catch(const std::exception& e){gammaPass_.reset();gammaFailed_=true;logWarn("VideoOptions",std::string("gamma pass unavailable (gamma stays 1.0): ")+e.what());}}
        try{const auto s=chain_->present(interval_);
            if(s==dx11::PresentStatus::DeviceLost){lost_=true;return PresentStatus::DeviceLost;}
            return PresentStatus::Presented;}   // Ok or Occluded
        catch(const std::exception& e){failure_=e.what();return PresentStatus::Failed;}
    }
    void raisePresentFailure(const char* what)override{throw std::runtime_error(std::string(what)+": "+failure_);}
    std::unique_ptr<WorldRenderer> createWorldRenderer(const WorldRenderData& data,const RegionRendererOptions& props)override{
        auto renderer=std::make_unique<DX11WorldRenderer>(gpu_,width_,height_,anisotropy_,data,props,pending_,enh_);
        if(image_)renderer->actorGlow(imageActorGlow_);   // createPostStage runs first (world_renderer.hpp contract)
        return renderer;
    }
    std::string createPostStage(const WorldRenderData&,const PostProcessSettings& s)override{
        postSettings_=s;postCreated_=true;   // [2026-10-30] resize() rebuilds the stage with these
        if(!s.enabled)return "disabled (dx11)";
        // The DX11 world packs do not write the post side targets (velocity / depth MRT) yet, so motion blur and SSAO
        // would read cleared targets: the composite runs without them (logged as pending).
        post::Settings settings{true,false,false};
        if(s.motionBlur||s.ssao)pending_+=std::string(pending_.empty()?"":", ")+"post motion blur + SSAO (side targets)";
        if(enh_.image){   // mod_image: HDR + ACES-fit + bloom + SMAA (DF64_IMAGE_SETTINGS tunes it); classic post11 is the fallback
            try{dx11::modimage::Options o;o.settings.mode=df64::modimage::Mode::Enhanced;std::string error;
                if(!df64::modimage::applyEnvironment(o.settings,error))logWarn("GameWorld","DF64_IMAGE_SETTINGS ignored: "+error);
                o.settings.mode=df64::modimage::Mode::Enhanced;if(!df64::modimage::validate(o.settings,error))throw std::runtime_error(error);
                o.classicEffects=settings;image_=std::make_unique<dx11::modimage::ImagePipeline11>(gpu_,width_,height_,o);imageActorGlow_=o.settings.bloom.actorGlow;
                return "dx11 mod_image ENHANCED: "+df64::modimage::describe(o.settings);}
            catch(const std::exception& e){image_.reset();enh_.image=false;logWarn("GameWorld",std::string("enhanced image unavailable, classic post11: ")+e.what());}}
        try{dx11::post11::Options o;o.settings=settings;post_=std::make_unique<dx11::post11::PostGraph11>(gpu_,width_,height_,o);
            return std::string("dx11 post11 ")+(post_->active()?"active":"inactive")+", motion blur off, SSAO off (side targets pending)";}
        catch(const std::exception& e){post_.reset();pending_+=std::string(pending_.empty()?"":", ")+"post ("+e.what()+")";return std::string("dx11 post11 unavailable: ")+e.what();}
    }
    bool postStageActive()const override{return postOption_&&(image_||(post_&&post_->active()));}
    void runPostStage(const PostFrame& f)override{
        if(!postOption_)return;
        if(image_){auto* c=gpu_.context();image_->endSideTargets(c);
            image_->run(c,post::Frame{f.nearPlane,f.farPlane,f.totalTime,f.frameTime,f.lighting},chain_->target(),static_cast<float>(f.frameTime),firstImage_);firstImage_=false;bind();return;}
        if(!post_||!post_->active())return;auto* c=gpu_.context();
        post_->endSideTargets(c);post_->run(c,post::Frame{f.nearPlane,f.farPlane,f.totalTime,f.frameTime,f.lighting},chain_->target());
        bind();   // UI draws on the swapchain target
    }
    D3D9Legacy* d3d9()override{return nullptr;}
    std::unique_ptr<ui2d::Backend> createUiBackend(const std::filesystem::path& textureRoot)override{
        if(mirrorOnly_)return ui11::createDX11Backend(gpu_.device(),gpu_.context(),textureRoot,true);   // DF64_UNITY_MIRROR_ONLY: premultiplied UI target
        return ui11::createDX11Backend(gpu_.device(),gpu_.context(),textureRoot);}
    // ---- Unity mirror-only (MIRROR_PROTOCOL.md v1.2): offscreen UI target, shared with the Unity player ----
    bool mirrorUiBegin()override{
        if(!mirrorOnly_)return false;
        if(!uiTarget_&&!uiFailed_)createMirrorUi();
        if(!uiRtv_)return false;
        mirrorUiClear();return true;
    }
    void mirrorUiClear()override{
        if(!uiRtv_)return;auto* c=gpu_.context();ID3D11RenderTargetView* rt=uiRtv_.Get();c->OMSetRenderTargets(1,&rt,chain_->depthView());
        D3D11_VIEWPORT v{0,0,static_cast<float>(width_),static_cast<float>(height_),0,1};c->RSSetViewports(1,&v);
        const float clear[4]={0,0,0,0};c->ClearRenderTargetView(rt,clear);c->ClearDepthStencilView(chain_->depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
    }
    bool mirrorUiEnd(std::vector<uint8_t>* bgra,uint32_t texture)override{
        if(!uiTarget_)return false;auto* c=gpu_.context();
        if(auto* back=chain_->backBuffer())c->CopyResource(back,uiTarget_.Get());   // the game window shows the UI on black (FrameProbe reads it too)
        bind();bool updated=false;
        if(texture==kMirrorUiNoShare){}   // v1.5 publish cap: nothing shared this frame
        else if(uiMode_==unity_mirror::ui_mode::sharedTexture&&uiShared_[0]){
            // v1.5: two textures alternate (image n -> texture n % 2); the target's keyed mutex is tried with 0 ms: Unity holds key 0
            // only for its own CopyResource, so a busy mutex skips this image (Unity keeps the previous one) - never a render-thread wait.
            // W3-F (L3-07): WAIT_ABANDONED is not "busy": the surface + mutex are inconsistent and are recreated (GameWorld calls
            // mirrorUiRecreate with a new uiGeneration); until then nothing is shared. WAIT_TIMEOUT / other failures = skip this image.
            const uint32_t t=texture<uiTextureCount_?texture:0u;
            if(uiAbandoned_){}
            else if(uiMutex_[t]){const HRESULT hr=uiMutex_[t]->AcquireSync(0,0);
                if(hr==S_OK){c->CopyResource(uiShared_[t].Get(),uiTarget_.Get());uiMutex_[t]->ReleaseSync(0);updated=true;}
                else if(hr==static_cast<HRESULT>(WAIT_ABANDONED))uiAbandoned_=true;}
            else{c->CopyResource(uiShared_[t].Get(),uiTarget_.Get());c->Flush();updated=true;}
        }else if(uiMode_==unity_mirror::ui_mode::cpu&&uiStaging_&&bgra){
            c->CopyResource(uiStaging_.Get(),uiTarget_.Get());D3D11_MAPPED_SUBRESOURCE map{};
            if(SUCCEEDED(c->Map(uiStaging_.Get(),0,D3D11_MAP_READ,0,&map))){bgra->resize(size_t(width_)*height_*4);
                for(uint32_t y=0;y<height_;++y)std::memcpy(bgra->data()+size_t(y)*width_*4,static_cast<const uint8_t*>(map.pData)+size_t(y)*map.RowPitch,size_t(width_)*4);
                c->Unmap(uiStaging_.Get(),0);updated=true;}
        }
        return updated;
    }
    MirrorUi mirrorUiInfo()const override{MirrorUi out;if(!uiTarget_)return out;out.mode=uiMode_;out.width=width_;out.height=height_;out.name=uiName_;out.keyedMutex=uiMutex_[0]!=nullptr;out.textureCount=uiTextureCount_;return out;}
    bool mirrorUiAbandoned()const override{return uiAbandoned_;}
    bool mirrorUiRecreate(uint32_t generation)override{
        if(!uiTarget_||uiMode_!=unity_mirror::ui_mode::sharedTexture)return false;
        for(auto& m:uiMutex_)m.Reset();for(auto& t:uiShared_)t.Reset();for(auto& h:uiHandle_)if(h.h){CloseHandle(h.h);h.h=nullptr;}
        uiAbandoned_=false;uiTextureCount_=0;uiMode_=0;
        try{D3D11_TEXTURE2D_DESC d{};uiTarget_->GetDesc(&d);d.MiscFlags=0;std::string why;createSharedPair(d,generation,why);
            if(!uiMode_)createCpuUi(d);
            logInfo("UnityMirror","mirror-only: UI share recreated (uiGeneration "+std::to_string(generation)+") -> "+why
                +(uiMode_==unity_mirror::ui_mode::sharedTexture?std::to_string(uiTextureCount_)+" shared D3D11 texture(s) "+uiName_:"CPU copy into "+uiName_));}
        catch(const std::exception& e){logWarn("UnityMirror",std::string("mirror-only: UI share could not be recreated, nothing is shared: ")+e.what());}
        return true;
    }
    bool readBack(uint32_t& w,uint32_t& h,std::vector<uint8_t>& bgra,bool& targetIsSwapchain)override{
        auto* back=chain_->backBuffer();if(!back)return false;D3D11_TEXTURE2D_DESC d{};back->GetDesc(&d);
        if(!staging_||stagingW_!=d.Width||stagingH_!=d.Height){D3D11_TEXTURE2D_DESC s=d;s.BindFlags=0;s.Usage=D3D11_USAGE_STAGING;s.CPUAccessFlags=D3D11_CPU_ACCESS_READ;s.MiscFlags=0;
            staging_.Reset();checked(gpu_.device()->CreateTexture2D(&s,nullptr,&staging_),"probe staging");stagingW_=d.Width;stagingH_=d.Height;}
        auto* c=gpu_.context();c->CopyResource(staging_.Get(),back);D3D11_MAPPED_SUBRESOURCE map{};checked(c->Map(staging_.Get(),0,D3D11_MAP_READ,0,&map),"probe map");
        w=d.Width;h=d.Height;bgra.resize(size_t(w)*h*4);for(uint32_t y=0;y<h;++y)std::memcpy(bgra.data()+size_t(y)*w*4,static_cast<const uint8_t*>(map.pData)+size_t(y)*map.RowPitch,size_t(w)*4);
        c->Unmap(staging_.Get(),0);targetIsSwapchain=true;return true;
    }
    std::string pendingSubsystems()const override{return pending_;}
    // [2026-11-01] Options > Video, presentation side: vsync (dur mask 16) = present interval 1 / 0 (tearing when supported);
    // post process (fbx 0x100000) = the post11 / mod_image stage on or off; gamma (fbx 0x800000) = GammaPass before Present.
    std::string videoOptions(const LiveVideoOptions& o)override{
        std::string note;const auto add=[&](const std::string& s){note+=(note.empty()?"":", ")+s;};
        if(o.vsync>=0){const UINT want=o.vsync?1u:0u;if(want!=interval_){interval_=want;add(std::string("vsync ")+(want?"on (interval 1)":(chain_->tearingEnabled()?"off (interval 0, tearing)":"off (interval 0)")));}}
        if(o.postProcess>=0){const bool on=o.postProcess!=0;if(on!=postWanted_){postWanted_=on;firstImage_=true;
            add(std::string("post process ")+(on?(image_||(post_&&post_->active())?"on":"on (no post stage was created at start)"):"off"));}}
        if(o.gamma>=0){const float g=std::clamp(o.gamma,.5f,2.f);if(std::abs(g-gamma_)>1e-4f){gamma_=std::abs(g-1.f)<1e-4f?1.f:g;add("gamma "+std::to_string(gamma_).substr(0,4)+(mirrorOnly_?" (mirror-only: Unity draws the picture)":""));}}
        return note;}
private:
    // Release order (reverse): staging, post, swapchain, then the device last.
    dx11::Device gpu_;HWND window_=nullptr;uint32_t width_=0,height_=0,anisotropy_=1;UINT interval_=0;bool lost_=false;std::string failure_,pending_;
    bool postOption_=true,postWanted_=true,gammaFailed_=false;float gamma_=1.f;std::unique_ptr<GammaPass> gammaPass_;   // Options > Video (videoOptions)
    std::unique_ptr<dx11::Swapchain> chain_;std::unique_ptr<dx11::post11::PostGraph11> post_;std::unique_ptr<dx11::modimage::ImagePipeline11> image_;float imageActorGlow_=1.f;bool firstImage_=true;PostProcessSettings postSettings_;bool postCreated_=false;EnhancedSettings enh_;
    dx11::ComPtr<ID3D11Texture2D> staging_;UINT stagingW_=0,stagingH_=0;
    // Unity mirror-only (inert unless DF64_UNITY_MIRROR=1 + DF64_UNITY_MIRROR_ONLY=1 + this backend).
    bool mirrorOnly_=unity_mirror::mirrorOnlyFromProcess(),uiFailed_=false,uiAbandoned_=false;uint32_t uiMode_=0;std::string uiName_;
    dx11::ComPtr<ID3D11Texture2D> uiTarget_,uiShared_[2],uiStaging_;dx11::ComPtr<ID3D11RenderTargetView> uiRtv_;dx11::ComPtr<IDXGIKeyedMutex> uiMutex_[2];uint32_t uiTextureCount_=0;
    struct UiHandle {HANDLE h=nullptr;~UiHandle(){if(h)CloseHandle(h);}} uiHandle_[2];
    // One shared NT-handle texture with a keyed mutex, opened by name in the Unity process. "" or the failure.
    std::string createSharedUi(const D3D11_TEXTURE2D_DESC& d,const std::wstring& name,uint32_t i){
        D3D11_TEXTURE2D_DESC sd=d;sd.MiscFlags=D3D11_RESOURCE_MISC_SHARED_NTHANDLE|D3D11_RESOURCE_MISC_SHARED_KEYEDMUTEX;
        dx11::ComPtr<IDXGIResource1> resource;HANDLE handle=nullptr;HRESULT hr=gpu_.device()->CreateTexture2D(&sd,nullptr,&uiShared_[i]);
        if(SUCCEEDED(hr))hr=uiShared_[i].As(&resource);
        if(SUCCEEDED(hr))hr=resource->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ|DXGI_SHARED_RESOURCE_WRITE,name.c_str(),&handle);
        if(SUCCEEDED(hr))hr=uiShared_[i].As(&uiMutex_[i]);
        if(SUCCEEDED(hr)){uiHandle_[i].h=handle;return "";}
        if(handle)CloseHandle(handle);uiShared_[i].Reset();uiMutex_[i].Reset();char b[16];std::snprintf(b,sizeof b,"%08lx",static_cast<unsigned long>(hr));return std::string("hr 0x")+b;}
    // Texture 0 (+ texture 1 = name + "_1", v1.5) of a UI generation; sets uiMode_ / uiName_ / uiTextureCount_ on success.
    void createSharedPair(const D3D11_TEXTURE2D_DESC& d,uint32_t generation,std::string& why){
        const std::wstring name=unity_mirror::mirrorUiTextureName(generation);   // generation 0: Local\DF64UnityMirrorUITex_v1_<pid> (v1.2)
        const auto e0=createSharedUi(d,name,0);
        if(e0.empty()){uiMode_=unity_mirror::ui_mode::sharedTexture;uiName_=unity_mirror::asciiName(name);uiTextureCount_=1;
            // v1.5: the second texture (name + "_1"); without it the v1.2 single texture is used.
            const auto e1=createSharedUi(d,name+L"_1",1);if(e1.empty())uiTextureCount_=2;else why="second shared texture failed ("+e1+"), single texture; ";}
        else why="shared texture failed ("+e0+"), ";}
    // CPU fallback (uiMode 2): staging copy into this client's block (W3-F L3-18: per-pid name).
    void createCpuUi(const D3D11_TEXTURE2D_DESC& d){
        D3D11_TEXTURE2D_DESC st=d;st.BindFlags=0;st.Usage=D3D11_USAGE_STAGING;st.CPUAccessFlags=D3D11_CPU_ACCESS_READ;st.MiscFlags=0;
        checked(gpu_.device()->CreateTexture2D(&st,nullptr,&uiStaging_),"mirror UI staging");uiMode_=unity_mirror::ui_mode::cpu;
        uiName_=unity_mirror::asciiName(unity_mirror::mirrorUiBlockName());}
    void createMirrorUi(){
        try{D3D11_TEXTURE2D_DESC d{};d.Width=width_;d.Height=height_;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;
            d.Usage=D3D11_USAGE_DEFAULT;d.BindFlags=D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE;
            checked(gpu_.device()->CreateTexture2D(&d,nullptr,&uiTarget_),"mirror UI target");checked(gpu_.device()->CreateRenderTargetView(uiTarget_.Get(),nullptr,&uiRtv_),"mirror UI view");
            std::string why;
            if(!unity_mirror::mirrorUiCpuFromProcess())createSharedPair(d,0,why);   // shared NT handle + keyed mutex, opened by name in the Unity process
            if(!uiMode_)createCpuUi(d);
            logInfo("UnityMirror","mirror-only: the client draws only the UI ("+std::to_string(width_)+"x"+std::to_string(height_)+" BGRA8 premultiplied) -> "+why
                +(uiMode_==unity_mirror::ui_mode::sharedTexture?std::to_string(uiTextureCount_)+" shared D3D11 texture(s) "+uiName_+(uiTextureCount_>1?" + _1":"")+" (keyed mutex key 0, 0 ms acquire)":"CPU copy into "+uiName_));
        }catch(const std::exception& e){uiFailed_=true;uiTarget_.Reset();uiRtv_.Reset();for(auto& t:uiShared_)t.Reset();uiStaging_.Reset();for(auto& m:uiMutex_)m.Reset();uiMode_=0;uiTextureCount_=0;
            logWarn("UnityMirror",std::string("mirror-only UI target unavailable, the world is drawn as usual: ")+e.what());}
    }
};
}
std::unique_ptr<RenderBackend> createDX11Backend(const RenderBackendCreateInfo& info){return std::make_unique<DX11Backend>(info);}
}
