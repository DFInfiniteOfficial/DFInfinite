// Unified S18 world frame: real terrain + every routed prop (incl. water) in ONE frame, ONE camera, ONE environment, in
// the main D3D9 GameWorld::frame order, rendered on DX11 (hardware or WARP) and on the original-source D3D9 path
// (LegacyEffect, same calls as mw_world.cpp drawTerrain + region_objects.cpp RegionRenderer) in the same process.
// Hidden diagnostic: offscreen DX11 target, never-shown D3D9 popup window.
#include "world_scene_data.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include <iostream>
#include <iomanip>
#include <sstream>
#include <cstring>
#include <set>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT width=512;
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("world scene: ")+what);}
struct Options {bool terrain=true,props=true;float time=0,delta=0;std::set<std::string> views;std::filesystem::path packs=df64path::port()/L"dx11_dev\\out\\fixed_function";std::string tag;};
using Mat=std::array<float,16>;
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
// ---- minimal stored-deflate PNG (RGB8) ----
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
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("world scene png");}
std::vector<uint8_t> rgbOf(const Bytes& bgra){std::vector<uint8_t> rgb(size_t(width)*width*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){rgb[j]=bgra[i+2];rgb[j+1]=bgra[i+1];rgb[j+2]=bgra[i];}return rgb;}
void save(const std::filesystem::path& path,const Bytes& bytes){std::ofstream output(path,std::ios::binary);output.write(reinterpret_cast<const char*>(bytes.data()),static_cast<std::streamsize>(bytes.size()));if(!output)throw std::runtime_error("world scene output");}
// ---- original-source D3D9 reference: the main runtime frame (mw_world.cpp GameWorld::frame, no environment requests) ----
struct D3D9World {
 struct WindowOwner {HWND handle=nullptr;~WindowOwner(){if(handle)DestroyWindow(handle);}};
 const render::WorldSceneData& scene;WindowOwner owner;HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;render::ShaderSources sources;
 std::map<std::pair<std::string,uint32_t>,std::unique_ptr<LegacyEffect>> terrainEffects,propEffects;std::map<size_t,GpuMesh> terrainMeshes,propMeshes;std::map<size_t,GpuTexture> terrainTextures,propTextures;GpuTexture environment;
 size_t draws=0,triangles=0;
 explicit D3D9World(const render::WorldSceneData& s):scene(s),sources(loadOriginalShaderSources()){
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden world reference",WS_POPUP,0,0,width,width,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("world reference window");owner.handle=window;
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("world reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=width;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");checked(device->CreateRenderTarget(width,width,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"reference target");checked(device->CreateDepthStencilSurface(width,width,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"reference depth");checked(device->CreateOffscreenPlainSurface(width,width,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"reference staging");checked(device->SetRenderTarget(0,target.Get()),"reference bind");checked(device->SetDepthStencilSurface(depth.Get()),"reference depth bind");}
 IDirect3DBaseTexture9* propTexture(size_t index){auto found=propTextures.find(index);if(found==propTextures.end())found=propTextures.emplace(index,uploadTexture(device.Get(),scene.props.textures[index])).first;return found->second.base();}
 Bytes render(const render::WorldCamera& camera,const Options& options){
  auto* d=device.Get();const auto& lighting=scene.lighting;draws=triangles=0;
  // GameWorld::frame setup: viewport, no sRGB write, trilinear samplers 0..6, frame fog colour, fog states only with a fog object.
  D3DVIEWPORT9 viewport{0,0,width,width,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
  for(DWORD slot=0;slot<7;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"texture srgb");}
  checked(d->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"fog color");if(lighting.present&render::env_present::fog)throw std::runtime_error("world scene: fog-object render state path not in this fixture");
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,scene.clearColor,1,0),"clear");checked(d->BeginScene(),"begin scene");
  const std::array<float,4> timeParams{options.time,options.delta,options.time,std::sin(options.time)};const auto light=render::planetaryLightDir1(lighting);
  for(const auto& ref:scene.order){
   if(ref.kind==render::WorldDrawKind::Terrain){if(!options.terrain)continue;const auto& t=scene.terrain[ref.index];
    auto mesh=terrainMeshes.find(t.mesh);if(mesh==terrainMeshes.end())mesh=terrainMeshes.emplace(t.mesh,uploadMesh(d,scene.terrainMeshes[t.mesh])).first;
    checked(d->SetVertexDeclaration(mesh->second.declaration.Get()),"terrain declaration");checked(d->SetStreamSource(0,mesh->second.vertices.Get(),0,mesh->second.stride),"terrain vertices");checked(d->SetIndices(mesh->second.indices.Get()),"terrain indices");
    // mw_world.cpp drawTerrain: LegacyEffect with the default (OriginalFlags) compiler.
    auto& owned=terrainEffects[{t.effect,t.technique}];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,t.effect);owned->technique(t.technique);}auto& effect=*owned;
    effect.matrix("REPWorldMatrix",t.world);effect.matrix("REPViewProjectionMatrix",camera.viewProjection);effect.environmentLighting(lighting);
    for(size_t slot=0;slot<t.textures.size();++slot){auto texture=terrainTextures.find(t.textures[slot]);if(texture==terrainTextures.end())texture=terrainTextures.emplace(t.textures[slot],uploadTexture(d,scene.terrainTextures[t.textures[slot]])).first;effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),texture->second.base());}
    UINT passes=0;checked(effect.get()->Begin(&passes,0),"terrain begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"terrain pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,t.range.firstVertex,t.range.vertexCount,t.range.firstFace*3,t.range.faceCount),"terrain draw");checked(effect.get()->EndPass(),"terrain end pass");++draws;triangles+=t.range.faceCount;}checked(effect.get()->End(),"terrain end");
    continue;}
   if(!options.props)continue;const auto& draw=scene.props.draws[ref.index];
   auto mesh=propMeshes.find(draw.mesh);if(mesh==propMeshes.end())mesh=propMeshes.emplace(draw.mesh,uploadMesh(d,scene.props.meshes[draw.mesh])).first;
   checked(d->SetVertexDeclaration(mesh->second.declaration.Get()),"prop declaration");checked(d->SetStreamSource(0,mesh->second.vertices.Get(),0,mesh->second.stride),"prop vertices");checked(d->SetIndices(mesh->second.indices.Get()),"prop indices");
   // region_objects.cpp RegionRenderer: ExperimentalD3DX31 compiler, per-draw texture/world, frame camera + environment.
   auto& owned=propEffects[{draw.effect,draw.technique}];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,draw.effect,LegacyCompiler::ExperimentalD3DX31);owned->technique(draw.technique);}auto& effect=*owned;
   effect.texture("REPTextureDirect",propTexture(draw.texture));effect.matrix("REPWorldMatrix",draw.world);effect.matrix("REPViewProjectionMatrix",camera.viewProjection);effect.environmentLighting(lighting);
   if(draw.metal){if(!environment.base()){if(!scene.props.environment)throw std::runtime_error("world scene: metal without environment cube");environment=uploadTexture(d,*scene.props.environment);}effect.texture("REEnvGlobalEnvironmentMap",environment.base());effect.matrix("REPViewMatrix",camera.view);effect.matrix("REPProjectionMatrix",camera.projection);effect.vector3("REEnvPlanetaryLightDir1",light);if(draw.effect=="prop_alphametal.teq")effect.vector("REPTimeParams",timeParams);}
   if(draw.water){for(const auto& layer:draw.layers)effect.texture(("REPTexture"+std::to_string(layer.first)).c_str(),propTexture(layer.second));effect.vector("REPTimeParams",timeParams);effect.vector("REEnvWindParams",render::windParams(lighting));}
   if(draw.vegetation){const auto& b=draw.bounds;effect.vector3("REBBoundingBoxMin",{b[0],b[1],b[2]});effect.vector3("REBBoundingBoxMax",{b[3],b[4],b[5]});effect.vector("REEnvWindParams",render::windParams(lighting));effect.vector3("REEnvWindDirection",render::windDirection(lighting));effect.vector3("REEnvWindDirectionObjectSpace",render::windDirectionObjectSpace(lighting,draw.world));effect.vector3("REPEyePos",camera.eye);effect.vector("REPTimeParams",timeParams);}
   if(draw.textureAnimation)effect.vector("REPTimeParams",timeParams);
   UINT passes=0;checked(effect.get()->Begin(&passes,0),"prop begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"prop pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,draw.range.firstVertex,draw.range.vertexCount,draw.range.firstFace*3,draw.range.faceCount),"prop draw");checked(effect.get()->EndPass(),"prop end pass");++draws;triangles+=draw.range.faceCount;}checked(effect.get()->End(),"prop end");
  }
  checked(d->EndScene(),"end scene");checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"readback map");Bytes result(size_t(width)*width*4);for(size_t y=0;y<width;++y)std::memcpy(result.data()+y*width*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,width*4);checked(staging->UnlockRect(),"readback unmap");return result;}
};
// ---- DX11: the same ordered scene description through the recovered original programs/pass states ----
struct DX11World {
 const render::WorldSceneData& scene;dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};
 std::map<std::pair<std::string,uint32_t>,Material> materials;std::map<std::pair<size_t,std::string>,dx11::OriginalMesh> terrainMeshes,propMeshes;std::map<size_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTextures,propTextures;dx11::ComPtr<ID3D11ShaderResourceView> environment;
 size_t draws=0,triangles=0;
 std::filesystem::path packs;
 DX11World(const render::WorldSceneData& s,bool warp,std::filesystem::path root):scene(s),gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware),packs(std::move(root)){gpu.resize(width,width);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=width;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&texture),"dx11 depth");checked(gpu.device()->CreateDepthStencilView(texture.Get(),nullptr,&depth),"dx11 depth view");
  // Recovered trilinear/wrap baseline (the D3D9 frame sets linear min/mag/mip on stages 0..6); not general sampler-state interpretation.
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"dx11 sampler");}
 Material& material(const std::string& effect,uint32_t technique,bool water){auto& m=materials[{effect,technique}];if(m.program)return m;
  m.data=render::readEffectData(readAsset(packs/std::filesystem::path(effect).stem()/L"effect.dfe"));
  if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("world scene: multipass/absent technique not routed: "+effect);const auto& pass=m.data.pass(technique,0);
  std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);
  auto states=pass.states;if(water){const auto dither=states.find("DitherEnable");if(dither!=states.end()){if(dither->second!="false"&&dither->second!="FALSE")throw std::runtime_error("original water dither enabled needs recovery");states.erase(dither);}}
  m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));return m;}
 ID3D11ShaderResourceView* propTexture(size_t index){auto found=propTextures.find(index);if(found==propTextures.end())found=propTextures.emplace(index,dx11::uploadOriginalTexture(gpu,scene.props.textures[index])).first;return found->second.Get();}
 // Environment uniforms bound exactly where LegacyEffect::environmentLighting binds them (planet direction only with planets).
 void environmentLighting(dx11::OriginalProgram& program){const auto& l=scene.lighting;program.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);program.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);program.floats("REEnvStandardFogParams",l.fogParams.data(),4);program.floats("REEnvStandardFogColor",l.fogColor.data(),4);if((l.present&render::env_present::planets)&&l.planetCount)program.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);}
 Bytes render(const render::WorldCamera& camera,const Options& options){
  auto* context=gpu.context();const auto& lighting=scene.lighting;draws=triangles=0;
  gpu.clear(unpack(scene.clearColor));ID3D11RenderTargetView* target=gpu.target();context->OMSetRenderTargets(1,&target,depth.Get());context->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT viewport{0,0,float(width),float(width),0,1};context->RSSetViewports(1,&viewport);
  // D3D9 integer pixel-centre grid -> D3D11 half-pixel centres, ONCE at the render boundary (camera state untouched).
  const auto viewProjection=render::legacySampleGrid(camera.viewProjection,width,width),projection=render::legacySampleGrid(camera.projection,width,width);
  const std::array<float,4> timeParams{options.time,options.delta,options.time,std::sin(options.time)},fogColor=unpack(lighting.packedFogColor&0xffffffu);const auto light=render::planetaryLightDir1(lighting);
  for(const auto& ref:scene.order){
   if(ref.kind==render::WorldDrawKind::Terrain){if(!options.terrain)continue;const auto& t=scene.terrain[ref.index];auto& m=material(t.effect,t.technique,false);auto& program=*m.program;
    auto mesh=terrainMeshes.find({t.mesh,t.effect});if(mesh==terrainMeshes.end()){const auto& pass=m.data.pass(t.technique,0);mesh=terrainMeshes.emplace(std::make_pair(t.mesh,t.effect),dx11::uploadOriginalMesh(gpu,scene.terrainMeshes[t.mesh],m.data.programs[pass.vertex].bytecode)).first;}
    program.matrix("REPWorldMatrix",t.world);program.matrix("REPViewProjectionMatrix",viewProjection);environmentLighting(program);
    for(size_t slot=0;slot<t.textures.size();++slot){auto texture=terrainTextures.find(t.textures[slot]);if(texture==terrainTextures.end())texture=terrainTextures.emplace(t.textures[slot],dx11::uploadOriginalTexture(gpu,scene.terrainTextures[t.textures[slot]])).first;const auto name="NearSampler"+std::to_string(slot);program.texture(name,texture->second.Get());program.sampler(name,sampling.Get());}
    m.state->bind(context,&program,fogColor);program.bind(context);mesh->second.draw(context,t.range.firstFace*3,t.range.faceCount*3);++draws;triangles+=t.range.faceCount;continue;}
   if(!options.props)continue;const auto& draw=scene.props.draws[ref.index];auto& m=material(draw.effect,draw.technique,draw.water);auto& program=*m.program;
   auto mesh=propMeshes.find({draw.mesh,draw.effect});if(mesh==propMeshes.end()){const auto& pass=m.data.pass(draw.technique,0);mesh=propMeshes.emplace(std::make_pair(draw.mesh,draw.effect),dx11::uploadOriginalMesh(gpu,scene.props.meshes[draw.mesh],m.data.programs[pass.vertex].bytecode)).first;}
   program.matrix("REPWorldMatrix",draw.world);program.matrix("REPViewProjectionMatrix",viewProjection);environmentLighting(program);
   if(draw.vegetation){const auto& b=draw.bounds;const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto wind=render::windParams(lighting);const auto direction=render::windDirection(lighting);const auto objectWind=render::windDirectionObjectSpace(lighting,draw.world);program.floats("REBBoundingBoxMin",low,3);program.floats("REBBoundingBoxMax",high,3);program.floats("REEnvWindParams",wind.data(),4);program.floats("REEnvWindDirection",direction.data(),3);program.floats("REEnvWindDirectionObjectSpace",objectWind.data(),3);program.floats("REPEyePos",camera.eye.data(),3);program.floats("REPTimeParams",timeParams.data(),4);}
   if(draw.metal){if(!environment){if(!scene.props.environment)throw std::runtime_error("world scene: metal without environment cube");environment=dx11::uploadOriginalTexture(gpu,*scene.props.environment);}program.texture("Environment_Sampler",environment.Get());program.sampler("Environment_Sampler",sampling.Get());program.matrix("REPViewMatrix",camera.view);program.matrix("REPProjectionMatrix",projection);program.floats("REEnvPlanetaryLightDir1",light.data(),3);}
   if(draw.textureAnimation||draw.effect=="prop_alphametal.teq")program.floats("REPTimeParams",timeParams.data(),4);
   if(draw.water){const auto wind=render::windParams(lighting);program.floats("REPTimeParams",timeParams.data(),4);program.floats("REEnvWindParams",wind.data(),4);for(const auto& layer:draw.layers){const auto name="DF64_REPTexture"+std::to_string(layer.first);program.texture(name,propTexture(layer.second));program.sampler(name,sampling.Get());}}
   program.texture("LinearSampler_2",propTexture(draw.texture));program.sampler("LinearSampler_2",sampling.Get());
   m.state->bind(context,&program,fogColor);program.bind(context);mesh->second.draw(context,draw.range.firstFace*3,draw.range.faceCount*3);++draws;triangles+=draw.range.faceCount;}
  return gpu.readbackBgra();}
};
struct Metrics {size_t painted9=0,painted11=0,coverageXor=0,differingPixels=0,differingChannels=0,aboveOne=0,aboveOnePixels=0;unsigned maximum=0;double mean=0;std::array<unsigned,4> channelMax{};std::array<int,4> box{-1,-1,-1,-1};std::array<size_t,64> tiles{};struct Worst {unsigned difference;size_t x,y;uint32_t d3d9,dx11;};std::vector<Worst> worst;};
Metrics compare(const Bytes& expected,const Bytes& actual,uint32_t clear,std::vector<uint8_t>& diffRgb){
 Metrics m;uint64_t total=0;const uint8_t c[4]={uint8_t(clear),uint8_t(clear>>8),uint8_t(clear>>16),uint8_t(clear>>24)};diffRgb.assign(size_t(width)*width*3,0);
 for(size_t p=0;p<size_t(width)*width;++p){const auto* e=&expected[p*4];const auto* a=&actual[p*4];const bool paint9=std::memcmp(e,c,4)!=0,paint11=std::memcmp(a,c,4)!=0;m.painted9+=paint9;m.painted11+=paint11;m.coverageXor+=paint9!=paint11;
  unsigned pixelMax=0;for(size_t k=0;k<4;++k){const unsigned d=static_cast<unsigned>(std::abs(int(e[k])-int(a[k])));total+=d;m.differingChannels+=d!=0;m.aboveOne+=d>1;m.channelMax[k]=std::max(m.channelMax[k],d);pixelMax=std::max(pixelMax,d);}
  m.maximum=std::max(m.maximum,pixelMax);const size_t x=p%width,y=p/width;auto* o=&diffRgb[p*3];
  if(pixelMax)++m.differingPixels;
  if(pixelMax>1){++m.aboveOnePixels;++m.tiles[(y/64)*8+x/64];if(m.box[0]<0)m.box={int(x),int(y),int(x),int(y)};else{m.box[0]=std::min(m.box[0],int(x));m.box[1]=std::min(m.box[1],int(y));m.box[2]=std::max(m.box[2],int(x));m.box[3]=std::max(m.box[3],int(y));}
   uint32_t e32,a32;std::memcpy(&e32,e,4);std::memcpy(&a32,a,4);m.worst.push_back({pixelMax,x,y,e32,a32});}
  if(paint9!=paint11){o[0]=255;o[1]=255;o[2]=0;}else if(pixelMax>1){o[0]=255;o[1]=o[2]=static_cast<uint8_t>(pixelMax>=32?0:128-pixelMax*4);}else if(pixelMax==1){o[0]=0;o[1]=0;o[2]=150;}else{const uint8_t g=static_cast<uint8_t>((e[0]*29+e[1]*150+e[2]*77)/(256*3));o[0]=o[1]=o[2]=g;}}
 m.mean=double(total)/expected.size();std::stable_sort(m.worst.begin(),m.worst.end(),[](const auto& a,const auto& b){return a.difference>b.difference;});if(m.worst.size()>12)m.worst.resize(12);return m;}
// Hardware acceptance gates from the measured 2026-10-25 RTX 3090 baseline at t=0 WITH 8-bit alpha-test quantization
// (out_world/fixed_function_alphaq): mean x1.5+.002, channels>1 x1.5+50, coverage XOR x2+10, painted >= ~98%.
// The current out/fixed_function packs FAIL these in perspective views (alpha-test 1-ulp acceptance). WARP is report-only.
struct Gate {const char* view;double mean;size_t aboveOne,coverageXor;size_t minPainted;};
constexpr Gate gates[]={{"overview",.0015,180,10,233000},{"ground_tent",.062,3900,22,233000},{"ground_water_coast",.07,240,16,247000},{"ground_water_mud",.016,120,16,231000},{"ground_metal",.15,1700,10,256000},{"ground_forest",.025,240,16,251000},{"ground_wide",.054,1700,82,226000}};
std::string hex(uint32_t v){std::ostringstream s;s<<std::hex<<std::setw(8)<<std::setfill('0')<<v;return s.str();}
}
int main(int argc,char** argv){try{
 bool warp=false;Options options;
 const auto number=[&](int& i){if(i+1>=argc)throw std::runtime_error("missing world scene value");return std::stof(argv[++i]);};
 for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--warp")warp=true;else if(a=="--hardware")warp=false;else if(a=="--terrain-only")options.props=false;else if(a=="--props-only")options.terrain=false;else if(a=="--time")options.time=number(i);else if(a=="--delta")options.delta=number(i);else if(a=="--view"&&i+1<argc)options.views.insert(argv[++i]);else if(a=="--packs"&&i+2<argc){options.packs=argv[++i];options.tag=argv[++i];}else throw std::runtime_error("unknown world scene argument: "+a);}
 if(!options.terrain&&!options.props)throw std::runtime_error("--terrain-only contradicts --props-only");
 const auto scene=render::loadS18WorldScene();
 size_t terrainDraws=0,propDraws=0,waterDraws=0;for(const auto& ref:scene.order)(ref.kind==render::WorldDrawKind::Terrain?terrainDraws:propDraws)+=1;for(const auto& d:scene.props.draws)waterDraws+=d.water;
 if(terrainDraws!=scene.terrain.size()||propDraws!=scene.props.draws.size()||!scene.props.gaps.empty())throw std::runtime_error("world scene: draw list/gap mismatch");
 for(size_t i=1;i<scene.order.size();++i)if(scene.order[i].kind==render::WorldDrawKind::Terrain&&scene.order[i-1].kind==render::WorldDrawKind::Prop)throw std::runtime_error("world scene: terrain after props violates main frame order");
 D3D9World reference(scene);DX11World modern(scene,warp,options.packs);
 const std::filesystem::path reports=df64path::port()/L"dx11_dev\\reports\\world_scene";std::filesystem::create_directories(reports);
 const std::string device=warp?"warp":"hardware",suffix=std::string(options.terrain?"":"_props")+(options.props?"":"_terrain")+(options.time!=0?"_t"+std::to_string(std::lround(options.time*1000)):"")+(options.tag.empty()?"":"_"+options.tag);
 std::ostringstream summary;summary<<"{\"device\":\""<<device<<"\",\"adapter\":"<<jsonString(modern.gpu.adapterName())<<",\"terrain_tiles\":"<<scene.terrainTiles<<",\"terrain_draws\":"<<terrainDraws<<",\"terrain_triangles\":"<<scene.terrainTriangles<<",\"terrain_textures\":"<<scene.terrainTextures.size()<<",\"prop_objects\":"<<scene.props.objects<<",\"prop_draws\":"<<propDraws<<",\"water_draws\":"<<waterDraws<<",\"ordered_draws\":"<<scene.order.size()<<",\"clear_color\":\""<<hex(scene.clearColor)<<"\",\"time\":"<<options.time<<",\"delta\":"<<options.delta<<",\"terrain\":"<<(options.terrain?"true":"false")<<",\"props\":"<<(options.props?"true":"false")<<",\"packs\":"<<jsonString(options.packs.string())<<",\"views\":[";
 bool first=true,failed=false;
 std::cout<<"S18 world scene: "<<scene.terrainTiles<<" terrain tiles/"<<terrainDraws<<" terrain draws, "<<scene.props.objects<<" prop objects/"<<propDraws<<" prop draws ("<<waterDraws<<" water), "<<scene.order.size()<<" ordered draws; clear 0x"<<hex(scene.clearColor)<<"; "<<modern.gpu.adapterName()<<"\n";
 for(const auto& camera:scene.cameras){if(!options.views.empty()&&!options.views.count(camera.name))continue;
  const auto expected=reference.render(camera,options);const auto actual=modern.render(camera,options);
  if(reference.draws!=modern.draws||reference.triangles!=modern.triangles)throw std::runtime_error("world scene: D3D9/DX11 submitted different draw lists");
  std::vector<uint8_t> diff;const auto m=compare(expected,actual,scene.clearColor,diff);const std::string stem=camera.name+suffix;
  save(reports/(stem+"_d3d9.bgra"),expected);save(reports/(stem+"_"+device+".bgra"),actual);writePng(reports/(stem+"_d3d9.png"),rgbOf(expected));writePng(reports/(stem+"_"+device+".png"),rgbOf(actual));writePng(reports/(stem+"_"+device+"_diff.png"),diff);
  std::string verdict="report-only";
  if(!warp&&options.terrain&&options.props&&options.time==0){verdict="no-gate";for(const auto& g:gates)if(camera.name==g.view){const bool pass=m.mean<=g.mean&&m.aboveOne<=g.aboveOne&&m.coverageXor<=g.coverageXor&&m.painted9>=g.minPainted&&m.painted11>=g.minPainted;verdict=pass?"PASS":"FAIL";failed|=!pass;}}
  if(!first)summary<<',';first=false;
  summary<<"{\"name\":\""<<camera.name<<"\",\"purpose\":"<<jsonString(camera.purpose)<<",\"orthographic\":"<<(camera.orthographic?"true":"false")<<",\"eye\":["<<camera.eye[0]<<','<<camera.eye[1]<<','<<camera.eye[2]<<"],\"target\":["<<camera.target[0]<<','<<camera.target[1]<<','<<camera.target[2]<<"],\"fov\":"<<camera.fov<<",\"near\":"<<camera.nearPlane<<",\"far\":"<<camera.farPlane<<",\"focus_object\":"<<camera.focusObject<<",\"focus_effect\":"<<jsonString(camera.focusEffect)
   <<",\"draws\":"<<modern.draws<<",\"triangles\":"<<modern.triangles<<",\"painted_d3d9\":"<<m.painted9<<",\"painted_dx11\":"<<m.painted11<<",\"coverage_xor\":"<<m.coverageXor<<",\"differing_pixels\":"<<m.differingPixels<<",\"differing_channels\":"<<m.differingChannels<<",\"channels_above_one\":"<<m.aboveOne<<",\"pixels_above_one\":"<<m.aboveOnePixels<<",\"maximum_difference\":"<<m.maximum<<",\"channel_max_bgra\":["<<m.channelMax[0]<<','<<m.channelMax[1]<<','<<m.channelMax[2]<<','<<m.channelMax[3]<<"],\"mean_difference\":"<<m.mean
   <<",\"above_one_bbox_xyxy\":["<<m.box[0]<<','<<m.box[1]<<','<<m.box[2]<<','<<m.box[3]<<"],\"above_one_tiles_64px\":{";
  bool firstTile=true;for(size_t t=0;t<m.tiles.size();++t)if(m.tiles[t]){if(!firstTile)summary<<',';firstTile=false;summary<<"\""<<(t%8)*64<<','<<(t/8)*64<<"\":"<<m.tiles[t];}
  summary<<"},\"worst\":[";for(size_t w=0;w<m.worst.size();++w){if(w)summary<<',';summary<<"{\"x\":"<<m.worst[w].x<<",\"y\":"<<m.worst[w].y<<",\"max\":"<<m.worst[w].difference<<",\"d3d9_bgra\":\""<<hex(m.worst[w].d3d9)<<"\",\"dx11_bgra\":\""<<hex(m.worst[w].dx11)<<"\"}";}
  summary<<"],\"gate\":\""<<verdict<<"\"}";
  std::cout<<std::left<<std::setw(20)<<camera.name<<" draws "<<modern.draws<<" painted d3d9/dx11 "<<m.painted9<<'/'<<m.painted11<<" xor "<<m.coverageXor<<" mean "<<m.mean<<" max "<<m.maximum<<" ch>1 "<<m.aboveOne<<" px>1 "<<m.aboveOnePixels<<" bbox ["<<m.box[0]<<','<<m.box[1]<<"]-["<<m.box[2]<<','<<m.box[3]<<"] gate "<<verdict<<"\n";}
 summary<<"]}\n";{std::ofstream json(reports/("world_scene"+suffix+"_"+device+".json"));json<<summary.str();if(!json)throw std::runtime_error("world scene report");}
 if(failed){std::cerr<<"FAIL DX11 unified world scene: hardware gate exceeded (see reports/world_scene)\n";return 2;}
 std::cout<<"DONE unified S18 world scene ("<<device<<"): terrain+props one frame per view vs original-source D3D9; actors/sky/effects not in scene\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11 unified world scene: "<<error.what()<<'\n';return 1;}}
