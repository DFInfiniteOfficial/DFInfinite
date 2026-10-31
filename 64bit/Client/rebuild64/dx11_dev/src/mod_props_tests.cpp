// Hidden fixture for the non-water prop materials world_stream11 still skips (mod_props.*).
//  --legacy-asm : D3D9 only. Original effects through the legacy D3DX31 compiler (LegacyEffect ExperimentalD3DX31, the
//                 same option prop_scene / world_stream use); dumps the real vs_1_1/ps_1_1 assembly and the stage
//                 textures D3DX bound after BeginPass. compile_mod_props.py reads this evidence before applying a law.
//  (default)    : real objects from the listed level pages, close / object / ground-level views, at several times.
//                 D3D9 = original source through legacy D3DX; DX11 = original packs (comparable) and game packs
//                 (modern sail). PNGs, metrics, DX11 GPU ms (timestamp queries) -> reports/mod_props.
// Offscreen DX11 target; the D3D9 device owns a never-shown popup window. No game launch.
#include "mod_props.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <iomanip>
#include <iostream>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
using modprops::Mat;
namespace {
constexpr UINT width=512;
const std::filesystem::path dev=df64path::port()/L"dx11_dev";
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod props fixture: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
std::string json(const std::string& s){std::string o="\"";for(const char c:s){if(c=='"'||c=='\\'){o+='\\';o+=c;}else if(static_cast<unsigned char>(c)<32)o+=' ';else o+=c;}return o+"\"";}
void writePng(const std::filesystem::path& path,uint32_t w,uint32_t h,const std::vector<uint8_t>& rgb){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(h)*(w*3+1));for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("mod props png");}
// Side by side strip of BGRA frames (each width x width).
void writeStrip(const std::filesystem::path& path,const std::vector<const Bytes*>& frames){const uint32_t w=width*static_cast<uint32_t>(frames.size());std::vector<uint8_t> rgb(size_t(w)*width*3);
 for(size_t f=0;f<frames.size();++f)for(size_t y=0;y<width;++y)for(size_t x=0;x<width;++x){const auto* s=&(*frames[f])[(y*width+x)*4];auto* d=&rgb[(y*w+f*width+x)*3];d[0]=s[2];d[1]=s[1];d[2]=s[0];}writePng(path,w,width,rgb);}
struct Metrics {size_t painted9=0,painted11=0,coverageXor=0,aboveOne=0;unsigned maximum=0;double mean=0;};
Metrics compare(const Bytes& e,const Bytes& a,uint32_t clear){Metrics m;uint64_t total=0;const uint8_t c[4]={uint8_t(clear),uint8_t(clear>>8),uint8_t(clear>>16),uint8_t(clear>>24)};
 for(size_t p=0;p<size_t(width)*width;++p){const bool p9=std::memcmp(&e[p*4],c,4)!=0,p11=std::memcmp(&a[p*4],c,4)!=0;m.painted9+=p9;m.painted11+=p11;m.coverageXor+=p9!=p11;
  for(size_t k=0;k<4;++k){const unsigned d=static_cast<unsigned>(std::abs(int(e[p*4+k])-int(a[p*4+k])));total+=d;m.aboveOne+=d>1;m.maximum=std::max(m.maximum,d);}}
 m.mean=double(total)/e.size();return m;}
double meanDelta(const Bytes& a,const Bytes& b){uint64_t t=0;for(size_t i=0;i<a.size();++i)t+=static_cast<unsigned>(std::abs(int(a[i])-int(b[i])));return double(t)/a.size();}
std::string metricsJson(const Metrics& m){std::ostringstream s;s<<"{\"mean\":"<<m.mean<<",\"max\":"<<m.maximum<<",\"channels_above1\":"<<m.aboveOne<<",\"coverage_xor\":"<<m.coverageXor<<",\"painted_d3d9\":"<<m.painted9<<",\"painted_dx11\":"<<m.painted11<<"}";return s.str();}
std::string stem(const std::string& effect){return std::filesystem::path(effect).stem().string();}
const std::vector<std::string> targetNames{"alphaglowmetal","sailshader","armoursharp_cw","tarshader"};
const uint32_t clearColor=0xff5a7896;
// ---------------- D3D9 reference (original source, legacy D3DX) ----------------
struct D3D9 {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;render::ShaderSources sources;
 std::map<std::string,std::unique_ptr<LegacyEffect>> effects;std::map<size_t,GpuMesh> meshes;std::map<size_t,GpuTexture> textures;GpuTexture environment;
 D3D9():sources(loadOriginalShaderSources()){
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden mod props reference",WS_POPUP,0,0,width,width,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("mod props reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("mod props reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=width;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");
  checked(device->CreateRenderTarget(width,width,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"reference target");checked(device->CreateDepthStencilSurface(width,width,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"reference depth");
  checked(device->CreateOffscreenPlainSurface(width,width,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"reference staging");checked(device->SetRenderTarget(0,target.Get()),"bind");checked(device->SetDepthStencilSurface(depth.Get()),"depth bind");}
 ~D3D9(){effects.clear();meshes.clear();textures.clear();environment=GpuTexture{};staging.Reset();depth.Reset();target.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 LegacyEffect& effect(const std::string& file){auto& e=effects[file];if(!e){e=std::make_unique<LegacyEffect>(device.Get(),sources,file,LegacyCompiler::ExperimentalD3DX31);e->technique(0);}return *e;}
 Bytes render(const modprops::Scene& scene,const std::vector<size_t>& draws,const modprops::Frame& f){
  auto* d=device.Get();D3DVIEWPORT9 viewport{0,0,width,width,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
  for(DWORD s=0;s<8;++s){checked(d->SetSamplerState(s,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(s,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(s,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");}
  checked(d->SetRenderState(D3DRS_FOGCOLOR,f.lighting.packedFogColor),"fog color");checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clearColor,1,0),"clear");checked(d->BeginScene(),"begin");
  if(!environment.base()&&scene.environment)environment=uploadTexture(d,*scene.environment);
  for(const auto i:draws){const auto& dr=scene.draws[i];auto& e=effect(dr.effect);
   auto mesh=meshes.find(dr.meshIndex);if(mesh==meshes.end())mesh=meshes.emplace(dr.meshIndex,uploadMesh(d,scene.meshes[dr.meshIndex])).first;
   e.matrix("REPWorldMatrix",dr.world);e.matrix("REPViewProjectionMatrix",f.viewProjection);e.environmentLighting(f.lighting);
   if(dr.nullTexture)e.texture("REPTextureDirect",nullptr);else{auto t=textures.find(dr.texture);if(t==textures.end())t=textures.emplace(dr.texture,uploadTexture(d,scene.textures[dr.texture])).first;e.texture("REPTextureDirect",t->second.base());}
   if(e.declares("REEnvGlobalEnvironmentMap")&&environment.base())e.texture("REEnvGlobalEnvironmentMap",environment.base());
   if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",f.view);if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",f.projection);
   if(e.declares("REEnvPlanetaryLightDir1"))e.vector3("REEnvPlanetaryLightDir1",render::planetaryLightDir1(f.lighting));
   if(e.declares("REPTimeParams"))e.vector("REPTimeParams",f.timeParams());
   const auto& m=mesh->second;checked(d->SetVertexDeclaration(m.declaration.Get()),"declaration");checked(d->SetStreamSource(0,m.vertices.Get(),0,m.stride),"vertices");checked(d->SetIndices(m.indices.Get()),"indices");
   UINT passes=0;checked(e.get()->Begin(&passes,0),"effect begin");for(UINT p=0;p<passes;++p){checked(e.get()->BeginPass(p),"pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,dr.range.firstVertex,dr.range.vertexCount,dr.range.firstFace*3,dr.range.faceCount),"draw");checked(e.get()->EndPass(),"end pass");}checked(e.get()->End(),"effect end");}
  checked(d->EndScene(),"end scene");checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"map");
  Bytes out(size_t(width)*width*4);for(size_t y=0;y<width;++y)std::memcpy(out.data()+y*width*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,width*4);checked(staging->UnlockRect(),"unmap");return out;}
};
// ---------------- DX11 ----------------
struct DX11 {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;dx11::ComPtr<ID3D11Query> disjoint,t0,t1;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::string error;std::map<size_t,dx11::ComPtr<ID3D11InputLayout>> layouts;};
 std::map<std::filesystem::path,Material> materials;std::map<size_t,dx11::OriginalMesh> meshes;std::map<size_t,dx11::ComPtr<ID3D11ShaderResourceView>> textures;dx11::ComPtr<ID3D11ShaderResourceView> environment;
 explicit DX11(bool warp):gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware){gpu.resize(width,width);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=width;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&texture),"dx11 depth");checked(gpu.device()->CreateDepthStencilView(texture.Get(),nullptr,&depth),"dx11 depth view");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"dx11 sampler");
  D3D11_QUERY_DESC q{};q.Query=D3D11_QUERY_TIMESTAMP_DISJOINT;checked(gpu.device()->CreateQuery(&q,&disjoint),"disjoint");q.Query=D3D11_QUERY_TIMESTAMP;checked(gpu.device()->CreateQuery(&q,&t0),"ts0");checked(gpu.device()->CreateQuery(&q,&t1),"ts1");}
 Material& material(const std::filesystem::path& pack){auto f=materials.find(pack);if(f!=materials.end())return f->second;Material m;try{
   if(!std::filesystem::exists(pack))throw std::runtime_error("pack absent: "+pack.string());m.data=render::readEffectData(readAsset(pack));
   if(m.data.techniques.empty()||m.data.techniques[0].passes.size()!=1)throw std::runtime_error("multipass/absent technique");const auto& pass=m.data.pass(0,0);
   std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});
   m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);
   m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(pass.states,pass.indexed,render::EffectState{}));}
  catch(const std::exception& e){m.program.reset();m.state.reset();m.error=e.what();}return materials.emplace(pack,std::move(m)).first->second;}
 // packs(draw) -> effect.dfe path. Returns per-draw errors (never substituted).
 template<class Packs> Bytes render(const modprops::Scene& scene,const std::vector<size_t>& draws,const modprops::Frame& f,Packs packs,std::map<std::string,size_t>& errors,double* targetMs=nullptr,int repetitions=1){
  auto* c=gpu.context();const auto viewProjection=render::legacySampleGrid(f.viewProjection,width,width),projection=render::legacySampleGrid(f.projection,width,width);const auto fog=unpack(f.lighting.packedFogColor&0xffffffu);
  if(!environment&&scene.environment)environment=dx11::uploadOriginalTexture(gpu,*scene.environment);
  const auto drawOne=[&](size_t i){const auto& dr=scene.draws[i];auto& m=material(packs(dr));if(!m.program){++errors[dr.effect+": "+m.error];return;}
   auto mesh=meshes.find(dr.meshIndex);if(mesh==meshes.end())mesh=meshes.emplace(dr.meshIndex,dx11::uploadOriginalMeshBuffers(gpu,scene.meshes[dr.meshIndex])).first;
   auto tex=textures.find(dr.texture);if(tex==textures.end())tex=textures.emplace(dr.texture,dx11::uploadOriginalTexture(gpu,scene.textures[dr.texture])).first;
   auto& layout=m.layouts[dr.meshIndex];if(!layout){try{layout=dx11::originalInputLayout(gpu,scene.meshes[dr.meshIndex],m.data.programs[m.data.pass(0,0).vertex].bytecode);}catch(const std::exception& e){++errors[dr.effect+" layout: "+e.what()];return;}}
   auto& p=*m.program;modprops::bindDx11(p,dr,f,viewProjection,projection);
   if(const auto* info=modprops::effectInfo(dr.effect);info&&info->metal){p.texture("Environment_Sampler",environment.Get());p.sampler("Environment_Sampler",sampling.Get());}
   p.texture("LinearSampler_2",tex->second.Get());p.sampler("LinearSampler_2",sampling.Get());m.state->bind(c,&p,fog);p.bind(c);mesh->second.draw(c,dr.range.firstFace*3,dr.range.faceCount*3,layout.Get());};
  Bytes out;double total=0;int measured=0;
  for(int rep=0;rep<repetitions;++rep){
   gpu.clear(unpack(clearColor));ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,depth.Get());c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vp{0,0,float(width),float(width),0,1};c->RSSetViewports(1,&vp);
   for(const auto i:draws)if(!scene.draws[i].target)drawOne(i);
   if(targetMs){c->Begin(disjoint.Get());c->End(t0.Get());}
   for(const auto i:draws)if(scene.draws[i].target)drawOne(i);
   if(targetMs){c->End(t1.Get());c->End(disjoint.Get());D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(c->GetData(disjoint.Get(),&dj,sizeof(dj),0)==S_FALSE){}
    UINT64 a=0,b=0;while(c->GetData(t0.Get(),&a,sizeof(a),0)==S_FALSE){}while(c->GetData(t1.Get(),&b,sizeof(b),0)==S_FALSE){}if(!dj.Disjoint&&rep>0){total+=double(b-a)*1000.0/double(dj.Frequency);++measured;}}
   if(rep==0)out=gpu.readbackBgra();}
  if(targetMs)*targetMs=measured?total/measured:-1;return out;}
};
std::array<float,3> center(const std::array<float,6>& b){return {(b[0]+b[3])*.5f,(b[1]+b[4])*.5f,(b[2]+b[5])*.5f};}
float radius(const std::array<float,6>& b){const float x=b[3]-b[0],y=b[4]-b[1],z=b[5]-b[2];return std::max(.15f,.5f*std::sqrt(x*x+y*y+z*z));}
render::EnvironmentLighting lighting(float windSpeed,float windStrength){
 // Synthetic daylight (the same kind of explicit diagnostic light prop_scene --test-planet uses) and the authored
 // blue_sky_puffy_clouds.xml wind (direction -0.2,0,-0.2; speed .29, strength .26, gust .2, turbidity .4) unless overridden.
 render::EnvironmentLighting l;l.present|=render::env_present::planets|render::env_present::wind;l.planetCount=1;
 const float n=std::sqrt(.36f*.36f+.8f*.8f+.48f*.48f);l.planetaryLightDir[0]={.36f/n,-.8f/n,.48f/n};l.planetaryColor={1,.94f,.84f,1};l.ambient={.34f,.36f,.42f,1};
 l.windParams={windStrength,.4f,.2f,windSpeed};l.windDirection={-.7071068f,0,-.7071068f};return l;}
int legacyAsm(){
 D3D9 ref;auto* d=ref.device.Get();const auto out=dev/L"out_mod_props/asm";std::filesystem::create_directories(out);
 // Distinct dummy textures so the stage dump can name which semantic D3DX bound to each sampler stage.
 render::TextureData t;t.width=t.height=t.mips=1;render::Surface s;s.width=s.height=1;s.rowBytes=4;s.rows=1;s.bytes={255,255,255,255};t.surfaces.push_back(s);
 const auto tex=uploadTexture(d,t);ComPtr<IDirect3DCubeTexture9> cube;checked(d->CreateCubeTexture(1,1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&cube,nullptr),"cube");
 std::ofstream report(out/L"legacy_stages.json");report<<"{";bool first=true;
 for(const auto& name:targetNames){auto& e=ref.effect(name+".teq");e.texture("REPTextureDirect",tex.base());if(e.declares("REEnvGlobalEnvironmentMap"))e.texture("REEnvGlobalEnvironmentMap",cube.Get());
  UINT passes=0;checked(e.get()->Begin(&passes,0),"begin");checked(e.get()->BeginPass(0),"pass");
  ComPtr<IDirect3DVertexShader9> vs;ComPtr<IDirect3DPixelShader9> ps;checked(d->GetVertexShader(&vs),"get vs");checked(d->GetPixelShader(&ps),"get ps");
  const auto dump=[&](auto* shader,const wchar_t* suffix){UINT size=0;checked(shader->GetFunction(nullptr,&size),"function size");Bytes code(size);checked(shader->GetFunction(code.data(),&size),"function");
   dx11::ComPtr<ID3DBlob> assembly;checked(D3DDisassemble(code.data(),code.size(),0,nullptr,&assembly),"disassemble");std::ofstream f(out/(std::wstring(name.begin(),name.end())+suffix),std::ios::binary);f.write(static_cast<const char*>(assembly->GetBufferPointer()),static_cast<std::streamsize>(assembly->GetBufferSize()));};
  dump(vs.Get(),L"_d3d9.vs.asm");dump(ps.Get(),L"_d3d9.ps.asm");
  report<<(first?"":",")<<"\n "<<json(name)<<":{\"passes\":"<<passes<<",\"stages\":[";first=false;
  for(DWORD stage=0;stage<4;++stage){ComPtr<IDirect3DBaseTexture9> bound;checked(d->GetTexture(stage,&bound),"get texture");const char* which=!bound?"<null>":bound.Get()==tex.base()?"REPTextureDirect":bound.Get()==cube.Get()?"REEnvGlobalEnvironmentMap":"<other>";report<<(stage?",":"")<<json(which);}
  report<<"]}";checked(e.get()->EndPass(),"end pass");checked(e.get()->End(),"end");std::cout<<"legacy asm: "<<name<<" passes="<<passes<<"\n";}
 report<<"\n}\n";return 0;}
}
int main(int argc,char** argv){try{
 bool warp=false,asmOnly=false;int reps=40;
 for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--warp")warp=true;else if(a=="--hardware")warp=false;else if(a=="--legacy-asm")asmOnly=true;else if(a=="--reps"&&i+1<argc)reps=std::stoi(argv[++i]);else throw std::runtime_error("unknown mod props argument: "+a);}
 if(asmOnly)return legacyAsm();
 const auto reports=dev/L"reports/mod_props";std::filesystem::create_directories(reports);
 modprops::Assets assets;
 // T18-V18 pages and their neighbours, plus the remaining pages the world_stream gap logs name for these effects.
 const std::vector<std::string> levels{"t17.lvl","t18.lvl","t19.lvl","u17.lvl","u18.lvl","u19.lvl","v17.lvl","v18.lvl","v19.lvl","r18.lvl","s19.lvl","w18.lvl"};
 const auto scene=modprops::loadScene(assets,levels,40);
 std::cout<<"scene: objects="<<scene.objects.size()<<" draws="<<scene.draws.size()<<" meshes="<<scene.meshes.size()<<" textures="<<scene.textures.size()<<"\n";for(const auto& [e,n]:scene.targetSubsets)std::cout<<"  target "<<e<<" "<<n<<"\n";
 const auto gamePack=[&](const modprops::Draw& d){const auto* i=modprops::effectInfo(d.effect);return i?dev/L"out_mod_props/packs"/i->pack/L"effect.dfe":dev/L"out/fixed_function"/stem(d.effect)/L"effect.dfe";};
 const auto originalPack=[&](const modprops::Draw& d){const auto* i=modprops::effectInfo(d.effect);return i?dev/L"out_mod_props/packs"/i->originalPack/L"effect.dfe":dev/L"out/fixed_function"/stem(d.effect)/L"effect.dfe";};
 D3D9 ref;DX11 gpu(warp);const std::string api=warp?"warp":"hardware";
 // Representative objects: per target kind, distinct meshes (max 3), first placement in level order.
 std::map<std::string,std::vector<size_t>> chosen;std::set<std::string> seen;
 for(size_t o=0;o<scene.objects.size();++o){const auto& obj=scene.objects[o];if(obj.targetEffect.empty())continue;if(!seen.insert(obj.mesh+"|"+obj.targetEffect).second)continue;auto& v=chosen[obj.targetEffect];if(v.size()<3)v.push_back(o);}
 std::ostringstream js;js<<std::setprecision(6)<<"{\n\"api\":"<<json(api)<<",\"adapter\":"<<json(gpu.gpu.adapterName())<<",\"objects\":"<<scene.objects.size()<<",\"draws\":"<<scene.draws.size()<<",\n\"target_subsets\":{";
 {bool f=true;for(const auto& [e,n]:scene.targetSubsets){js<<(f?"":",")<<json(e)<<":"<<n;f=false;}}js<<"},\n\"loader_gaps\":{";{bool f=true;for(const auto& [e,n]:scene.gaps){js<<(f?"":",")<<json(e)<<":"<<n;f=false;}}
 js<<"},\n\"empty_textures\":[";for(size_t i=0;i<scene.emptyTextures.size();++i){const auto& e=scene.emptyTextures[i];js<<(i?",":"")<<"{\"level\":"<<json(e.level)<<",\"guid\":"<<e.guid<<",\"type\":"<<e.typeId<<",\"mesh\":"<<json(e.mesh)<<",\"subset\":"<<e.subset<<",\"shader\":"<<json(e.shader)<<",\"effect\":"<<json(e.effect)<<",\"override_record\":"<<(e.overrideRecord?"true":"false")<<",\"embedded_names\":[";for(size_t k=0;k<e.embedded.size();++k)js<<(k?",":"")<<json(e.embedded[k]);js<<"]}";}
 js<<"],\n\"views\":[";bool firstView=true;std::map<std::string,size_t> errors;
 for(const auto& [kind,objs]:chosen)for(const auto o:objs){const auto& obj=scene.objects[o];
  std::array<float,6> tb{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto i:obj.draws)if(scene.draws[i].target)for(size_t k=0;k<3;++k){tb[k]=std::min(tb[k],scene.draws[i].box[k]);tb[k+3]=std::max(tb[k+3],scene.draws[i].box[k+3]);}
  const auto oc=center(obj.box);const float orad=radius(obj.box);
  // Draw set: this object plus context props whose box centre lies within 45 m (horizontal) of it.
  std::vector<size_t> draws,targets;for(const auto& other:scene.objects){if(other.level!=obj.level)continue;const auto c=center(other.box);if((c[0]-oc[0])*(c[0]-oc[0])+(c[2]-oc[2])*(c[2]-oc[2])>45.f*45.f)continue;
   for(const auto i:other.draws){draws.push_back(i);}}
  for(const auto i:obj.draws)if(scene.draws[i].target)targets.push_back(i);
  // Only this object's target subsets count as targets for timing; other objects' target subsets draw as context.
  struct View {std::string name;std::array<float,3> eye,at;};std::vector<View> views;const float yaw=.61f;
  const auto tc=center(tb);const float tr=radius(tb);const float cd=std::max(tr*2.6f,.8f);
  views.push_back({"close",{tc[0]+cd*std::sin(yaw)*.9f,tc[1]+cd*.42f,tc[2]+cd*std::cos(yaw)*.9f},tc});
  const float od=std::max(orad*2.1f,2.f);views.push_back({"object",{oc[0]+od*std::sin(yaw+.5f)*.92f,oc[1]+od*.38f,oc[2]+od*std::cos(yaw+.5f)*.92f},oc});
  const float gd=std::max(orad*2.6f,9.f);views.push_back({"ground",{oc[0]-gd*std::sin(yaw),obj.box[1]+1.7f,oc[2]-gd*std::cos(yaw)},{oc[0],std::max(obj.box[1]+1.2f,oc[1]*.5f+(obj.box[1]+1.7f)*.5f),oc[2]}});
  const std::string tag=stem(kind.find('(')!=std::string::npos?std::string("shaderpropsckey"):kind)+"_"+std::filesystem::path(obj.mesh).stem().string()+"_"+obj.level.substr(0,3);
  for(const auto& v:views){
   const float dist=std::sqrt((v.eye[0]-v.at[0])*(v.eye[0]-v.at[0])+(v.eye[1]-v.at[1])*(v.eye[1]-v.at[1])+(v.eye[2]-v.at[2])*(v.eye[2]-v.at[2]));
   for(const float time:{0.f,4.37f}){
    auto f=modprops::perspective(v.eye,v.at,1.0472f,std::max(.03f,dist*.01f),dist*12+250);f.time=time;f.delta=time>0?1.f/60:0;f.lighting=lighting(.29f,.26f);
    // Mark only this object's target subsets as timed targets.
    const auto ref9=ref.render(scene,draws,f);double msOrig=-1,msGame=-1;
    const auto orig11=gpu.render(scene,draws,f,originalPack,errors,&msOrig,reps);const auto game11=gpu.render(scene,draws,f,gamePack,errors,&msGame,reps);
    const auto mo=compare(ref9,orig11,clearColor),mg=compare(ref9,game11,clearColor);
    std::ostringstream base;base<<tag<<"_"<<v.name<<"_t"<<int(time*100);const auto b=base.str();
    writeStrip(reports/(b+"_d3d9_dx11.png"),{&ref9,&orig11});if(game11!=orig11)writeStrip(reports/(b+"_game_dx11.png"),{&game11});
    js<<(firstView?"":",")<<"\n {\"kind\":"<<json(kind)<<",\"mesh\":"<<json(obj.mesh)<<",\"level\":"<<json(obj.level)<<",\"guid\":"<<obj.guid<<",\"view\":"<<json(v.name)<<",\"time\":"<<time<<",\"draws\":"<<draws.size()<<",\"targets\":"<<targets.size()
      <<",\"original_pack_vs_d3d9\":"<<metricsJson(mo)<<",\"game_pack_vs_d3d9\":"<<metricsJson(mg)<<",\"game_differs_from_original\":"<<(game11!=orig11?"true":"false")<<",\"frame_target_gpu_ms_original\":"<<msOrig<<",\"frame_target_gpu_ms_game\":"<<msGame<<",\"png\":"<<json(b+"_d3d9_dx11.png")<<"}";firstView=false;
    std::cout<<b<<": orig mean "<<mo.mean<<" max "<<mo.maximum<<" >1 "<<mo.aboveOne<<" xor "<<mo.coverageXor<<" | game mean "<<mg.mean<<" | target ms "<<msOrig<<"/"<<msGame<<"\n";}}}
 js<<"\n],\n\"animation\":[";
 // Motion over time (game packs, close view of the first object per kind): consecutive-frame mean channel delta.
 bool firstAnim=true;
 for(const auto& [kind,objs]:chosen){const auto& obj=scene.objects[objs.front()];std::array<float,6> tb{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto i:obj.draws)if(scene.draws[i].target)for(size_t k=0;k<3;++k){tb[k]=std::min(tb[k],scene.draws[i].box[k]);tb[k+3]=std::max(tb[k+3],scene.draws[i].box[k+3]);}
  const auto tc=center(tb);const float cd=std::max(radius(tb)*2.6f,.8f);std::vector<size_t> draws=obj.draws;
  const std::array<float,3> eye{tc[0]+cd*.52f,tc[1]+cd*.42f,tc[2]+cd*.74f};const std::string tag=stem(kind.find('(')!=std::string::npos?std::string("shaderpropsckey"):kind)+"_"+std::filesystem::path(obj.mesh).stem().string();
  const auto wind=[&](float speed,float strength,float time){auto f=modprops::perspective(eye,tc,1.0472f,.03f,cd*12+250);f.time=time;f.delta=1.f/60;f.lighting=lighting(speed,strength);return f;};
  std::vector<Bytes> frames;for(const float t:{10.f,10.5f,11.f,11.5f})frames.push_back(gpu.render(scene,draws,wind(.29f,.26f,t),gamePack,errors));
  writeStrip(reports/(tag+"_motion_game.png"),{&frames[0],&frames[1],&frames[2],&frames[3]});
  js<<(firstAnim?"":",")<<"\n {\"kind\":"<<json(kind)<<",\"mesh\":"<<json(obj.mesh)<<",\"times\":[10,10.5,11,11.5],\"consecutive_mean_delta\":["<<meanDelta(frames[0],frames[1])<<","<<meanDelta(frames[1],frames[2])<<","<<meanDelta(frames[2],frames[3])<<"],\"png\":"<<json(tag+"_motion_game.png");
  if(kind=="sailshader.teq"){
   // Wind response of the modern sail: calm / authored / strong at the same time, and the original after a long uptime.
   const auto calm=gpu.render(scene,draws,wind(0,0,11),gamePack,errors),auth=gpu.render(scene,draws,wind(.29f,.26f,11),gamePack,errors),strong=gpu.render(scene,draws,wind(1.2f,.9f,11),gamePack,errors);
   const auto origEarly=gpu.render(scene,draws,wind(.29f,.26f,11),originalPack,errors),origLate=gpu.render(scene,draws,wind(.29f,.26f,3600.f*6),originalPack,errors),gameLate=gpu.render(scene,draws,wind(.29f,.26f,3600.f*6),gamePack,errors);
   writeStrip(reports/(tag+"_wind_calm_authored_strong.png"),{&calm,&auth,&strong});writeStrip(reports/(tag+"_original_t11_original_6h_modern_6h.png"),{&origEarly,&origLate,&gameLate});
   js<<",\"wind_calm_vs_authored\":"<<meanDelta(calm,auth)<<",\"wind_authored_vs_strong\":"<<meanDelta(auth,strong)<<",\"wind_png\":"<<json(tag+"_wind_calm_authored_strong.png")<<",\"uptime_png\":"<<json(tag+"_original_t11_original_6h_modern_6h.png");}
  js<<"}";firstAnim=false;}
 js<<"\n],\n\"dx11_errors\":{";{bool f=true;for(const auto& [e,n]:errors){js<<(f?"":",")<<json(e)<<":"<<n;f=false;}}js<<"}\n}\n";
 std::ofstream(reports/(L"mod_props_"+std::wstring(api.begin(),api.end())+L".json"))<<js.str();
 for(const auto& [e,n]:errors)std::cout<<"DX11 ERROR "<<n<<"x "<<e<<"\n";
 std::cout<<(errors.empty()?"RENDERED":"RENDERED WITH ERRORS")<<"\n";return errors.empty()?0:2;}
catch(const std::exception& e){std::cerr<<"mod props fixture failed: "<<e.what()<<"\n";return 1;}}
