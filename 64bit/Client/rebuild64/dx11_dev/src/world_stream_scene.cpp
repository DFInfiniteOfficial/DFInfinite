// Streamed DX11 world vs the main D3D9 runtime world renderer, over a camera traversal across real level pages
// (S18 -> T18 -> U18 -> V18 -> back to S18, the world-stream-smoke walk). Hidden diagnostic: offscreen DX11 target,
// never-shown D3D9 popup window, no game launch.
//  - Pages: native WorldLevelStreamer (worker-thread page I/O, original database/amortizer decisions).
//  - D3D9 reference = the runtime: GameWorld::drawTerrain (mirrored here: same catalogue/cull/residency calls) and the
//    real native RegionRenderer::drawStreamed (region_objects.cpp compiled read-only into this diagnostic).
//  - DX11 = the API-neutral model (world_stream11.*), which re-derives every RegionRenderer decision; its counters
//    must equal the runtime's every frame, so both APIs render the same resident set.
#include "world_stream11.hpp"
#include "world_level_streamer.hpp"
#include "region_objects.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "world_transform.hpp"
#include <chrono>
#include <cstring>
#include <iomanip>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
using stream11::Mat;
namespace {
constexpr UINT width=512;
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("world stream: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
std::string hex(uint32_t v){std::ostringstream s;s<<std::hex<<std::setw(8)<<std::setfill('0')<<v;return s.str();}
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(width)*(width*3+1));for(size_t y=0;y<width;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*width*3,rgb.begin()+(y+1)*width*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,width);be(header,width);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("world stream png");}
std::vector<uint8_t> rgbOf(const Bytes& bgra){std::vector<uint8_t> rgb(size_t(width)*width*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){rgb[j]=bgra[i+2];rgb[j+1]=bgra[i+1];rgb[j+2]=bgra[i];}return rgb;}
struct Metrics {size_t painted9=0,painted11=0,coverageXor=0,differingPixels=0,aboveOne=0,aboveOnePixels=0;unsigned maximum=0;double mean=0;std::array<int,4> box{-1,-1,-1,-1};};
Metrics compare(const Bytes& expected,const Bytes& actual,uint32_t clear,std::vector<uint8_t>& diffRgb){
 Metrics m;uint64_t total=0;const uint8_t c[4]={uint8_t(clear),uint8_t(clear>>8),uint8_t(clear>>16),uint8_t(clear>>24)};diffRgb.assign(size_t(width)*width*3,0);
 for(size_t p=0;p<size_t(width)*width;++p){const auto* e=&expected[p*4];const auto* a=&actual[p*4];const bool paint9=std::memcmp(e,c,4)!=0,paint11=std::memcmp(a,c,4)!=0;m.painted9+=paint9;m.painted11+=paint11;m.coverageXor+=paint9!=paint11;
  unsigned pixelMax=0;for(size_t k=0;k<4;++k){const unsigned d=static_cast<unsigned>(std::abs(int(e[k])-int(a[k])));total+=d;m.aboveOne+=d>1;pixelMax=std::max(pixelMax,d);}
  m.maximum=std::max(m.maximum,pixelMax);const int x=int(p%width),y=int(p/width);auto* o=&diffRgb[p*3];if(pixelMax)++m.differingPixels;
  if(pixelMax>1){++m.aboveOnePixels;if(m.box[0]<0)m.box={x,y,x,y};else{m.box[0]=std::min(m.box[0],x);m.box[1]=std::min(m.box[1],y);m.box[2]=std::max(m.box[2],x);m.box[3]=std::max(m.box[3],y);}}
  if(paint9!=paint11){o[0]=255;o[1]=255;o[2]=0;}else if(pixelMax>1){o[0]=255;o[1]=o[2]=static_cast<uint8_t>(pixelMax>=32?0:128-pixelMax*4);}else if(pixelMax==1){o[2]=150;}else{const uint8_t g=static_cast<uint8_t>((e[0]*29+e[1]*150+e[2]*77)/(256*3));o[0]=o[1]=o[2]=g;}}
 m.mean=double(total)/expected.size();return m;}
size_t differingBytes(const Bytes& a,const Bytes& b){size_t n=0;for(size_t i=0;i<a.size();++i)n+=a[i]!=b[i];return n;}
struct Counters {size_t draws=0,triangles=0,terrainUploads=0,terrainEvictions=0,meshUploads=0,meshEvictions=0,textureUploads=0,textureEvictions=0,effectCreates=0,effectEvictions=0;};
// ---- D3D9 reference: the main runtime frame (GameWorld::frame without registry objects) ----
struct D3D9Runtime {
 struct WindowOwner {HWND handle=nullptr;~WindowOwner(){if(handle)DestroyWindow(handle);}};
 WindowOwner owner;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;render::ShaderSources sources;
 std::map<std::string,GpuMesh> terrainMeshes;std::map<uint32_t,GpuTexture> terrainTextures;std::map<std::string,std::unique_ptr<LegacyEffect>> terrainEffects;
 std::unique_ptr<RegionRenderer> props;Counters counters;RegionDrawStats stats;
 D3D9Runtime(const stream11::Assets& assets,const RegionRendererOptions& options):sources(loadOriginalShaderSources()){
  owner.handle=CreateWindowExW(0,L"STATIC",L"DF64 hidden world stream reference",WS_POPUP,0,0,width,width,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!owner.handle)throw std::runtime_error("world stream reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("world stream reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=owner.handle;pp.BackBufferWidth=pp.BackBufferHeight=width;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,owner.handle,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");
  checked(device->CreateRenderTarget(width,width,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"reference target");checked(device->CreateDepthStencilSurface(width,width,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"reference depth");
  checked(device->CreateOffscreenPlainSurface(width,width,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"reference staging");checked(device->SetRenderTarget(0,target.Get()),"reference bind");checked(device->SetDepthStencilSurface(depth.Get()),"reference depth bind");
  props=std::make_unique<RegionRenderer>(device.Get(),assets.bindings,assets.shaders,assets.catalog,options);}
 Bytes render(const stream11::Camera& camera,const stream11::EnvironmentFrame& env,stream11::TerrainWorld& terrain,const stream11::TerrainFrame& tf,const std::vector<RegionPageView>& pages){
  auto* d=device.Get();const auto& lighting=env.lighting;counters=Counters{};
  D3DVIEWPORT9 viewport{0,0,width,width,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
  for(DWORD slot=0;slot<7;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"texture srgb");}
  checked(d->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"fog color");if(lighting.present&render::env_present::fog)throw std::runtime_error("world stream: fog-object render state path belongs to the environment frame");
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,env.clearColor,1,0),"clear");checked(d->BeginScene(),"begin scene");
  // drawSky: no registry objects -> nothing (environment seam).
  for(const auto& name:tf.uploads){terrainMeshes[name]=uploadMesh(d,terrain.uploadData(name));++counters.terrainUploads;}
  for(const auto index:tf.visible){const auto& instance=terrain.instances()[index];const auto& gpu=terrainMeshes.at(instance.binding->mesh);const auto world=placementMatrix(instance.placement);
   checked(d->SetVertexDeclaration(gpu.declaration.Get()),"terrain declaration");checked(d->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"terrain vertices");checked(d->SetIndices(gpu.indices.Get()),"terrain indices");
   for(const auto& s:terrain.subsets(index)){auto& owned=terrainEffects[s.shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,s.shader->effect());owned->technique(s.shader->defaultTechnique());}auto& effect=*owned;
    effect.matrix("REPWorldMatrix",world);effect.matrix("REPViewProjectionMatrix",camera.viewProjection);effect.environmentLighting(lighting);
    for(size_t slot=0;slot<s.palette.size();++slot){auto t=terrainTextures.find(s.palette[slot]);if(t==terrainTextures.end())t=terrainTextures.emplace(s.palette[slot],uploadTexture(d,terrain.paletteTexture(s.palette[slot]))).first;effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),t->second.base());}
    UINT passes=0;checked(effect.get()->Begin(&passes,0),"terrain begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"terrain pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,s.range.firstVertex,s.range.vertexCount,s.range.firstFace*3,s.range.faceCount),"terrain draw");checked(effect.get()->EndPass(),"terrain end pass");++counters.draws;counters.triangles+=s.range.faceCount;}checked(effect.get()->End(),"terrain end");}}
  for(const auto& name:tf.evictions){terrainMeshes.erase(name);++counters.terrainEvictions;}
  RegionCamera rc;rc.view=camera.view;rc.projection=camera.projection;rc.eye=camera.eye;props->camera(&rc);
  stats=props->drawStreamed(pages,camera.viewProjection,0,0,lighting);counters.draws+=stats.subsets;
  checked(d->EndScene(),"end scene");checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"readback map");
  Bytes result(size_t(width)*width*4);for(size_t y=0;y<width;++y)std::memcpy(result.data()+y*width*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,width*4);checked(staging->UnlockRect(),"readback unmap");return result;}
};
// ---- DX11: applies the model's residency events and draws its list in order ----
struct DX11World {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;std::vector<std::filesystem::path> packs;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::string error;};
 struct Mesh {dx11::OriginalMesh buffers;render::MeshData probe;std::map<std::string,dx11::ComPtr<ID3D11InputLayout>> layouts;};
 std::map<std::string,Material> terrainMaterials,propMaterials;std::map<std::string,Mesh> terrainMeshes,propMeshes;
 std::map<uint32_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTextures,propTextures;dx11::ComPtr<ID3D11ShaderResourceView> environment;
 Counters counters;std::map<std::string,size_t> unrouted;   // DX11-side gaps (reported; never substituted)
 DX11World(bool warp,std::vector<std::filesystem::path> roots):gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware),packs(std::move(roots)){gpu.resize(width,width);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=width;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&texture),"dx11 depth");checked(gpu.device()->CreateDepthStencilView(texture.Get(),nullptr,&depth),"dx11 depth view");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"dx11 sampler");}
 Material makeMaterial(const std::string& effect,uint32_t technique){Material m;try{
   std::filesystem::path pack;for(const auto& root:packs){const auto p=root/std::filesystem::path(effect).stem()/L"effect.dfe";if(std::filesystem::exists(p)){pack=p;break;}}
   if(pack.empty())throw std::runtime_error("dx11 effect pack absent: "+effect);
   m.data=render::readEffectData(readAsset(pack));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass/absent technique not routed: "+effect);const auto& pass=m.data.pass(technique,0);
   std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);
   auto states=pass.states;const bool water=effect=="water_coast.teq"||effect=="water_mud.teq";
   if(water){const auto dither=states.find("DitherEnable");if(dither!=states.end()){if(dither->second!="false"&&dither->second!="FALSE")throw std::runtime_error("original water dither enabled needs recovery");states.erase(dither);}}
   m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));}
  catch(const std::exception& e){m.program.reset();m.state.reset();m.error=e.what();}return m;}
 ID3D11InputLayout* layout(Mesh& mesh,const std::string& shader,const Material& m,uint32_t technique){auto& l=mesh.layouts[shader];if(!l){const auto& pass=m.data.pass(technique,0);l=dx11::originalInputLayout(gpu,mesh.probe,m.data.programs[pass.vertex].bytecode);}return l.Get();}
 static Mesh upload(dx11::Device& gpu,const render::MeshData& data){Mesh mesh;mesh.buffers=dx11::uploadOriginalMeshBuffers(gpu,data);mesh.probe=data;mesh.probe.vertexCount=1;mesh.probe.indexCount=1;mesh.probe.vertices.assign(data.stride,0);mesh.probe.indices.assign(data.indexFormat==render::IndexFormat::UInt16?2:4,0);return mesh;}
 void environmentLighting(dx11::OriginalProgram& program,const render::EnvironmentLighting& l){program.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);program.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);program.floats("REEnvStandardFogParams",l.fogParams.data(),4);program.floats("REEnvStandardFogColor",l.fogColor.data(),4);if((l.present&render::env_present::planets)&&l.planetCount)program.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);}
 Bytes render(const stream11::Camera& camera,const stream11::EnvironmentFrame& env,stream11::TerrainWorld& terrain,const stream11::TerrainFrame& tf,stream11::PropWorld& props,const stream11::PropFrame& pf){
  auto* context=gpu.context();const auto& lighting=env.lighting;counters=Counters{};
  gpu.clear(unpack(env.clearColor));ID3D11RenderTargetView* rt=gpu.target();context->OMSetRenderTargets(1,&rt,depth.Get());context->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT viewport{0,0,float(width),float(width),0,1};context->RSSetViewports(1,&viewport);
  // Sky/planets/clouds pass (environment agent): plugs in here, after the clear and before terrain. Baseline: none.
  const auto viewProjection=render::legacySampleGrid(camera.viewProjection,width,width),projection=render::legacySampleGrid(camera.projection,width,width);
  const std::array<float,4> timeParams{0,0,0,0},fogColor=unpack(lighting.packedFogColor&0xffffffu);const auto light=render::planetaryLightDir1(lighting);
  // Terrain (GameWorld::drawTerrain order).
  for(const auto& name:tf.uploads){terrainMeshes[name]=upload(gpu,terrain.uploadData(name));++counters.terrainUploads;}
  for(const auto index:tf.visible){const auto& instance=terrain.instances()[index];auto& mesh=terrainMeshes.at(instance.binding->mesh);const auto world=placementMatrix(instance.placement);
   for(const auto& s:terrain.subsets(index)){auto found=terrainMaterials.find(s.shader->name());if(found==terrainMaterials.end())found=terrainMaterials.emplace(s.shader->name(),makeMaterial(s.effect,s.technique)).first;auto& m=found->second;
    if(!m.program){++unrouted["terrain: "+m.error];continue;}auto& program=*m.program;program.matrix("REPWorldMatrix",world);program.matrix("REPViewProjectionMatrix",viewProjection);environmentLighting(program,lighting);
    for(size_t slot=0;slot<s.palette.size();++slot){auto t=terrainTextures.find(s.palette[slot]);if(t==terrainTextures.end())t=terrainTextures.emplace(s.palette[slot],dx11::uploadOriginalTexture(gpu,terrain.paletteTexture(s.palette[slot]))).first;const auto name="NearSampler"+std::to_string(slot);program.texture(name,t->second.Get());program.sampler(name,sampling.Get());}
    m.state->bind(context,&program,fogColor);program.bind(context);mesh.buffers.draw(context,s.range.firstFace*3,s.range.faceCount*3,layout(mesh,s.shader->name(),m,s.technique));++counters.draws;counters.triangles+=s.range.faceCount;}}
  for(const auto& name:tf.evictions){terrainMeshes.erase(name);++counters.terrainEvictions;}
  // Props: the model's uploads first (they all precede their draws in the runtime loop), its draws in order, evictions after.
  for(const auto& name:pf.meshUploads){propMeshes[name]=upload(gpu,props.meshData(name));++counters.meshUploads;}
  for(const auto id:pf.textureUploads){propTextures[id]=dx11::uploadOriginalTexture(gpu,props.textureData(id));++counters.textureUploads;}
  for(const auto& name:pf.effectCreates){const auto& shader=props.effectShader(name);propMaterials[name]=makeMaterial(ResourceCatalog::normalizeName(shader.effect()),shader.defaultTechnique());++counters.effectCreates;}
  for(const auto& d:pf.draws){auto& m=propMaterials.at(d.shader->name());if(!m.program){++unrouted["prop: "+m.error];continue;}auto& program=*m.program;auto& mesh=propMeshes.at(d.mesh);
   program.matrix("REPWorldMatrix",d.world);program.matrix("REPViewProjectionMatrix",viewProjection);environmentLighting(program,lighting);
   if(d.windBounds){const auto& b=d.bounds;const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto wind=render::windParams(lighting);const auto direction=render::windDirection(lighting);const auto objectWind=render::windDirectionObjectSpace(lighting,d.world);
    program.floats("REBBoundingBoxMin",low,3);program.floats("REBBoundingBoxMax",high,3);program.floats("REEnvWindParams",wind.data(),4);program.floats("REEnvWindDirection",direction.data(),3);program.floats("REEnvWindDirectionObjectSpace",objectWind.data(),3);program.floats("REPEyePos",camera.eye.data(),3);}
   if(d.metal){if(!environment)environment=dx11::uploadOriginalTexture(gpu,props.environment());program.texture("Environment_Sampler",environment.Get());program.sampler("Environment_Sampler",sampling.Get());program.matrix("REPViewMatrix",camera.view);program.matrix("REPProjectionMatrix",projection);program.floats("REEnvPlanetaryLightDir1",light.data(),3);}
   if(d.timeParams)program.floats("REPTimeParams",timeParams.data(),4);
   if(d.water){const auto wind=render::windParams(lighting);program.floats("REEnvWindParams",wind.data(),4);for(const auto& layer:d.layers){const auto name="DF64_REPTexture"+std::to_string(layer.first);program.texture(name,propTextures.at(layer.second).Get());program.sampler(name,sampling.Get());}}
   program.texture("LinearSampler_2",propTextures.at(d.texture).Get());program.sampler("LinearSampler_2",sampling.Get());
   m.state->bind(context,&program,fogColor);program.bind(context);mesh.buffers.draw(context,d.range.firstFace*3,d.range.faceCount*3,layout(mesh,d.shader->name(),m,d.shader->defaultTechnique()));++counters.draws;counters.triangles+=d.range.faceCount;}
  for(const auto& name:pf.meshEvictions){propMeshes.erase(name);++counters.meshEvictions;}
  for(const auto id:pf.textureEvictions){propTextures.erase(id);++counters.textureEvictions;}
  for(const auto& name:pf.effectEvictions){propMaterials.erase(name);++counters.effectEvictions;}
  return gpu.readbackBgra();}
 template<class M> static std::set<typename M::key_type> keys(const M& m){std::set<typename M::key_type> s;for(const auto& e:m)s.insert(e.first);return s;}
};
// Hardware gates (RTX 3090 baseline measured 2026-10-25, smoke profile, t=0): mean x1.5+.002, channels>1 x1.5+50,
// coverage XOR x2+10, per traversal frame. Empty = measuring run (verdict "measure").
struct Gate {double mean;size_t aboveOne,coverageXor;};
const std::vector<Gate> gates={{.0099,418,12},{.0148,323,12},{.0229,298,20},{.0156,307,18},{.0282,767,32},{.0179,352,20},{.0099,418,12}};
}
int main(int argc,char** argv){try{
 bool warp=false,rate=false;std::string profile="smoke",tag;uint64_t budgetMb=512;
 for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--warp")warp=true;else if(a=="--hardware")warp=false;else if(a=="--rate")rate=true;else if(a=="--profile"&&i+1<argc)profile=argv[++i];else if(a=="--gpu-budget-mb"&&i+1<argc)budgetMb=std::stoull(argv[++i]);else if(a=="--tag"&&i+1<argc)tag=argv[++i];else throw std::runtime_error("unknown world stream argument: "+a);}
 if(profile!="smoke"&&profile!="game")throw std::runtime_error("--profile smoke|game");
 for(const wchar_t* name:{L"DF64_DISABLE_PROP_INDEX",L"DF64_DISABLE_SHADER_BOUNDS",L"DF64_DISABLE_CULLING"})if(GetEnvironmentVariableW(name,nullptr,0))throw std::runtime_error("world stream: culling overrides must be unset");
 const bool game=profile=="game";const std::string device=warp?"warp":"hardware";
 const std::string suffix=profile+(budgetMb!=512?"_budget"+std::to_string(budgetMb):"")+(rate?"_rate":"")+(tag.empty()?"":"_"+tag);
 const std::filesystem::path reports=df64path::port()/L"dx11_dev\\reports\\world_stream";std::filesystem::create_directories(reports);
 const auto t0=std::chrono::steady_clock::now();
 stream11::Assets assets;stream11::GapLog modelGaps(reports/("model_unsupported_"+suffix+"_"+device+".jsonl"));
 // Terrain: GameWorld evicts after >3 unseen frames counted from 1; the world-stream-smoke after >2 from 0.
 stream11::TerrainWorld terrain(assets,modelGaps,game?3:2,game?1:0);
 stream11::PropOptions propOptions;propOptions.retainWithinBudget=game;propOptions.gpuByteBudget=budgetMb<<20;stream11::PropWorld props(assets,modelGaps,propOptions);
 RegionRendererOptions ro;ro.gapLog=reports/("runtime_unsupported_"+suffix+"_"+device+".jsonl");ro.tolerant=true;ro.gpuByteBudget=budgetMb<<20;ro.retainWithinBudget=game;
 WorldLevelStreamer::Options so;so.eventLog=reports/("levels_"+suffix+"_"+device+".jsonl");WorldLevelStreamer streamer(assets.root/L"level",so);LevelFrameClock clock;
 D3D9Runtime reference(assets,ro);
 DX11World modern(warp,{df64path::port()/L"dx11_dev\\out\\fixed_function",df64path::port()/L"dx11_dev\\out_world\\stream_effects\\fixed_function"});
 stream11::BaselineEnvironment environment;
 std::cout<<"World stream: "<<terrain.instances().size()<<" terrain placements, "<<streamer.stats().registered<<" levels registered; LoadSphere "<<streamer.camera().loadRadius<<" m x "<<streamer.database().settings().loadSphereMultiply<<", recentre "<<streamer.camera().recalibration<<" m; profile "<<profile<<", GPU budget "<<budgetMb<<" MiB; "<<modern.gpu.adapterName()<<"\n";
 const stream11::TerrainInstance* focus=nullptr;for(const auto& t:terrain.instances())if(t.level=="s18.lvl"){focus=&t;break;}if(!focus)throw std::runtime_error("S18 terrain absent");
 const float tile=focus->box[3]-focus->box[0],baseX=focus->placement.position[0]+(focus->box[0]+focus->box[3])*.5f,baseZ=focus->placement.position[2]+(focus->box[2]+focus->box[5])*.5f,midY=focus->placement.position[1]+(focus->box[1]+focus->box[4])*.5f;
 static constexpr float walk[7]{0,.5f,1,1.5f,2,3,0};   // world-stream-smoke: cross S18->T18->U18 (and V18) and return
 std::vector<Bytes> images9,images11;std::ostringstream json;bool failed=false,first=true;
 json<<"{\"device\":\""<<device<<"\",\"adapter\":"<<jsonString(modern.gpu.adapterName())<<",\"profile\":\""<<profile<<"\",\"gpu_budget_mb\":"<<budgetMb<<",\"rate\":"<<(rate?"true":"false")<<",\"terrain_placements\":"<<terrain.instances().size()<<",\"frames\":[";
 std::cout<<"frame levels objects pages(ld/ev/res) | terrain vis/cull/up/ev/res | props inst/subs/cull | D3D9 draws  DX11 draws | prop up m/t ev m/t/e res m/t/e | match | mean max ch>1 xor\n";
 for(int frame=0;frame<7;++frame){
  const float centerX=baseX+tile*walk[frame];const std::array<float,3> observer{centerX,midY,baseZ};
  const auto ts=std::chrono::steady_clock::now();size_t runs=0;
  if(!rate)runs=streamer.settle(observer,clock,1.0/64);else for(;runs<24;++runs){clock.previousDelta=clock.delta;clock.delta=1.0/64;clock.totalTime+=1.0/64;streamer.tick(observer,clock);}
  const double streamMs=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-ts).count();
  const auto pages=streamer.frame();std::vector<RegionPageView> runtimeViews;std::vector<stream11::PageView> modelViews;
  for(const auto& p:pages){runtimeViews.push_back({p.page.get(),p.present,p.name});modelViews.push_back({p.page.get(),p.present,p.name});}
  // Perspective camera 300 m behind the observer, 30 m above the ground (over the canopy), looking east along the walk:
  // on the seam frames the next level page fills the middle distance up to the 500 m far plane.
  const float ex=centerX-300,ez=baseZ;const std::array<float,3> eye{ex,terrain.groundAt(ex,ez)+30.f,ez},target{ex+100,eye[1]-15,ez};const auto camera=stream11::perspectiveCamera(eye,target);
  const auto env=environment.begin(0.0);
  const auto tf=terrain.frame(camera.viewProjection);
  const auto t9=std::chrono::steady_clock::now();const auto expected=reference.render(camera,env,terrain,tf,runtimeViews);const double ms9=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t9).count();
  const auto t11=std::chrono::steady_clock::now();const auto pf=props.frame(modelViews,camera.viewProjection,env.lighting);const auto actual=modern.render(camera,env,terrain,tf,props,pf);const double ms11=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t11).count();
  // Same resident set: every runtime counter equals the model's; the DX11 resident keys equal the model's.
  const auto& r=reference.stats;const auto& s=pf.stats;std::vector<std::string> mismatch;
  const auto same=[&](const char* what,uint64_t x,uint64_t y){if(x!=y)mismatch.push_back(std::string(what)+" runtime "+std::to_string(x)+" model "+std::to_string(y));};
  same("instances",r.instances,s.instances);same("subsets",r.subsets,s.subsets);same("unsupported",r.unsupportedSubsets,s.unsupportedSubsets);same("missing_textures",r.missingTextures,s.missingTextures);same("unresolved",r.unresolvedInstances,s.unresolvedInstances);
  same("culled",r.culledInstances,s.culledInstances);same("not_inserted",r.notInserted,s.notInserted);same("tolerated",r.toleratedGaps,s.toleratedGaps);same("mesh_uploads",r.meshUploads,s.meshUploads);same("mesh_evictions",r.meshEvictions,s.meshEvictions);
  same("texture_uploads",r.textureUploads,s.textureUploads);same("texture_evictions",r.textureEvictions,s.textureEvictions);same("effect_evictions",r.effectEvictions,s.effectEvictions);same("budget_evictions",r.budgetEvictions,s.budgetEvictions);
  same("cached_meshes",r.cachedMeshes,s.cachedMeshes);same("cached_textures",r.cachedTextures,s.cachedTextures);same("cached_effects",r.cachedEffects,s.cachedEffects);same("mesh_bytes",r.meshBytes,s.meshBytes);same("texture_bytes",r.textureBytes,s.textureBytes);
  if(DX11World::keys(modern.propMeshes)!=props.residentMeshes())mismatch.push_back("dx11 resident meshes != model");if(DX11World::keys(modern.propTextures)!=props.residentTextures())mismatch.push_back("dx11 resident textures != model");
  if(DX11World::keys(modern.propMaterials)!=props.residentEffects())mismatch.push_back("dx11 resident effects != model");if(DX11World::keys(modern.terrainMeshes)!=terrain.residentNames()||DX11World::keys(reference.terrainMeshes)!=terrain.residentNames())mismatch.push_back("terrain resident meshes differ");
  if(reference.counters.draws!=modern.counters.draws)mismatch.push_back("draw count d3d9 "+std::to_string(reference.counters.draws)+" dx11 "+std::to_string(modern.counters.draws));
  for(const auto& [why,n]:modern.unrouted)mismatch.push_back("dx11 unrouted x"+std::to_string(n)+": "+why);modern.unrouted.clear();
  std::vector<uint8_t> diff;const auto m=compare(expected,actual,env.clearColor,diff);const std::string stem="frame"+std::to_string(frame)+"_"+suffix;
  writePng(reports/(stem+"_d3d9.png"),rgbOf(expected));writePng(reports/(stem+"_"+device+".png"),rgbOf(actual));writePng(reports/(stem+"_"+device+"_diff.png"),diff);
  images9.push_back(expected);images11.push_back(actual);
  std::string verdict=warp?"report-only":gates.empty()?"measure":"no-gate";
  if(!warp&&!gates.empty()&&profile=="smoke"&&budgetMb==512&&!rate){const auto& g=gates.at(size_t(frame));const bool pass=m.mean<=g.mean&&m.aboveOne<=g.aboveOne&&m.coverageXor<=g.coverageXor;verdict=pass?"PASS":"FAIL";failed|=!pass;}
  if(!mismatch.empty()){verdict+="+SET-MISMATCH";failed=true;}
  const auto& st=streamer.stats();const auto& db=streamer.database().stats();
  std::cout<<frame<<"  "<<pages.size()<<" "<<st.presentObjects<<" ("<<st.pageLoads<<"/"<<st.pageEvictions<<"/"<<st.residentPages<<") | "<<tf.visible.size()<<"/"<<tf.culled<<"/"<<tf.uploads.size()<<"/"<<tf.evictions.size()<<"/"<<tf.resident<<" | "<<s.instances<<"/"<<s.subsets<<"/"<<s.culledInstances
   <<" | "<<reference.counters.draws<<"  "<<modern.counters.draws<<" | "<<s.meshUploads<<"/"<<s.textureUploads<<" "<<s.meshEvictions<<"/"<<s.textureEvictions<<"/"<<s.effectEvictions<<" "<<s.cachedMeshes<<"/"<<s.cachedTextures<<"/"<<s.cachedEffects<<" | "<<(mismatch.empty()?"same":"DIFF")
   <<" | "<<std::setprecision(4)<<m.mean<<" "<<m.maximum<<" "<<m.aboveOne<<" "<<m.coverageXor<<" "<<verdict<<"\n";
  for(const auto& x:mismatch)std::cout<<"  mismatch: "<<x<<"\n";
  if(!first)json<<',';first=false;
  json<<"{\"frame\":"<<frame<<",\"observer\":["<<observer[0]<<','<<observer[1]<<','<<observer[2]<<"],\"eye\":["<<eye[0]<<','<<eye[1]<<','<<eye[2]<<"],\"target\":["<<target[0]<<','<<target[1]<<','<<target[2]<<"],\"stream_runs\":"<<runs<<",\"stream_ms\":"<<streamMs<<",\"d3d9_ms\":"<<ms9<<",\"dx11_ms\":"<<ms11
   <<",\"levels\":[";for(size_t i=0;i<pages.size();++i)json<<(i?",":"")<<"{\"name\":"<<jsonString(pages[i].name)<<",\"present\":"<<pages[i].presentCount<<",\"objects\":"<<pages[i].page->objects.size()<<"}";
  json<<"],\"level_stream\":{\"current\":"<<st.current<<",\"adding\":"<<st.adding<<",\"removing\":"<<st.removing<<",\"present_objects\":"<<st.presentObjects<<",\"page_loads\":"<<st.pageLoads<<",\"page_evictions\":"<<st.pageEvictions<<",\"page_failures\":"<<st.pageFailures<<",\"resident_pages\":"<<st.residentPages<<",\"resident_page_bytes\":"<<st.residentBytes<<",\"db_updates\":"<<db.updates<<",\"levels_added\":"<<db.added<<",\"levels_removed\":"<<db.removed<<",\"objects_inserted\":"<<db.objectsInserted<<",\"objects_removed\":"<<db.objectsRemoved<<",\"deferred_for_page\":"<<db.deferredForPage<<",\"interrupted_adds\":"<<db.interruptedAdds<<",\"leftover_warnings\":"<<db.leftoverWarnings<<",\"duplicate_inserts\":"<<st.duplicateInserts<<"}"
   <<",\"terrain\":{\"visible\":"<<tf.visible.size()<<",\"culled\":"<<tf.culled<<",\"uploads\":"<<tf.uploads.size()<<",\"evictions\":"<<tf.evictions.size()<<",\"resident\":"<<tf.resident<<",\"dx11_textures\":"<<modern.terrainTextures.size()<<",\"dx11_materials\":"<<modern.terrainMaterials.size()<<"}"
   <<",\"props_runtime\":{\"instances\":"<<r.instances<<",\"subsets\":"<<r.subsets<<",\"culled\":"<<r.culledInstances<<",\"not_inserted\":"<<r.notInserted<<",\"unsupported\":"<<r.unsupportedSubsets<<",\"missing_textures\":"<<r.missingTextures<<",\"unresolved\":"<<r.unresolvedInstances<<",\"tolerated\":"<<r.toleratedGaps
   <<",\"mesh_uploads\":"<<r.meshUploads<<",\"mesh_evictions\":"<<r.meshEvictions<<",\"texture_uploads\":"<<r.textureUploads<<",\"texture_evictions\":"<<r.textureEvictions<<",\"effect_evictions\":"<<r.effectEvictions<<",\"budget_evictions\":"<<r.budgetEvictions
   <<",\"cached_meshes\":"<<r.cachedMeshes<<",\"cached_textures\":"<<r.cachedTextures<<",\"cached_effects\":"<<r.cachedEffects<<",\"mesh_bytes\":"<<r.meshBytes<<",\"texture_bytes\":"<<r.textureBytes<<"}"
   <<",\"dx11\":{\"draws\":"<<modern.counters.draws<<",\"triangles\":"<<modern.counters.triangles<<",\"mesh_uploads\":"<<modern.counters.meshUploads<<",\"mesh_evictions\":"<<modern.counters.meshEvictions<<",\"texture_uploads\":"<<modern.counters.textureUploads<<",\"texture_evictions\":"<<modern.counters.textureEvictions<<",\"effect_creates\":"<<modern.counters.effectCreates<<",\"effect_evictions\":"<<modern.counters.effectEvictions
   <<",\"resident_meshes\":"<<modern.propMeshes.size()<<",\"resident_textures\":"<<modern.propTextures.size()<<",\"resident_materials\":"<<modern.propMaterials.size()<<"},\"d3d9_draws\":"<<reference.counters.draws<<",\"d3d9_triangles\":"<<reference.counters.triangles
   <<",\"mismatch\":[";for(size_t i=0;i<mismatch.size();++i)json<<(i?",":"")<<jsonString(mismatch[i]);
  json<<"],\"pixels\":{\"painted_d3d9\":"<<m.painted9<<",\"painted_dx11\":"<<m.painted11<<",\"coverage_xor\":"<<m.coverageXor<<",\"differing_pixels\":"<<m.differingPixels<<",\"channels_above_one\":"<<m.aboveOne<<",\"pixels_above_one\":"<<m.aboveOnePixels<<",\"maximum\":"<<m.maximum<<",\"mean\":"<<m.mean<<",\"bbox\":["<<m.box[0]<<','<<m.box[1]<<','<<m.box[2]<<','<<m.box[3]<<"]},\"gate\":\""<<verdict<<"\"}";}
 // Returning to S18 must reproduce the frame-0 image on each API.
 const size_t return9=differingBytes(images9[0],images9[6]),return11=differingBytes(images11[0],images11[6]);if((return9||return11)&&!rate)failed=true;   // --rate: the amortized return may still be loading (report-only)
 const auto totalS=std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();
 json<<"],\"return_to_s18_differing_bytes\":{\"d3d9\":"<<return9<<",\"dx11\":"<<return11<<"},\"model_gaps\":{";{bool f=true;for(const auto& [why,n]:modelGaps.reasons){json<<(f?"":",")<<jsonString(why)<<":"<<n;f=false;}}json<<"},\"seconds\":"<<totalS<<"}\n";
 {std::ofstream out(reports/("world_stream_"+suffix+"_"+device+".json"));out<<json.str();if(!out)throw std::runtime_error("world stream report");}
 std::cout<<"Return to S18: frame6 vs frame0 differing bytes d3d9 "<<return9<<", dx11 "<<return11<<"\n";for(const auto& [why,n]:modelGaps.reasons)std::cout<<"Gap (reported, skipped on both APIs): "<<why<<" x"<<n<<"\n";
 if(failed){std::cerr<<"FAIL DX11 streamed world ("<<device<<", "<<suffix<<")\n";return 2;}
 std::cout<<"DONE DX11 streamed world ("<<device<<", "<<suffix<<"): "<<totalS<<" s\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11 streamed world: "<<error.what()<<'\n';return 1;}}
