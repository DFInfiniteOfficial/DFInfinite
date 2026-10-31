// Paired hidden D3D9 vs DX11 diagnostic for the first-person camera layer and the animationghost actor shader.
// Frame composition mirrors main native/middleware/mw_world.cpp (read-only reference):
//  - world list drawn first with the world projection;
//  - membership from native/camera_layers.hpp cameraLayerContains (roots + bone-attachment followers);
//  - 012c6dd2 IDirect3DDevice9::Clear(0,0,flags=2 ZBUFFER,0,1.0,0) (native/camera_layer_d3d9.hpp), colour+stencil kept;
//  - first-person list drawn with cameraLayerProjection (0122c430: same fov/aspect/far, near [0x15cc914]=0.01f).
// Race hands are the Java-selected templates (lft.Jq -> human_m_hands.xml / ork_m_hands.xml) whose GlobalShader
// selects ShaderAnimFace.xml -> AnimFace.teq and ShaderAnimOrkFace.xml -> AnimOrkFace.teq.
// D3D9 = original source through LegacyEffect (D3DX31); DX11 = out_actor/skin_effects packs. Same draw list.
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "actor_world.hpp"
#include "actor_animation.hpp"
#include "actor_spawn.hpp"
#include "world_transform.hpp"
#include "asset_io.hpp"
#include "material_resolution.hpp"
#include "camera_layers.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <fstream>
#include <iostream>
#include <regex>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
void checked(HRESULT status,const char* reason){if(FAILED(status))throw std::runtime_error(reason);}
constexpr UINT size=512;constexpr uint32_t clear9=0x80102030;  // alpha 0x80 so the RGB-only write mask is observable
const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
const std::filesystem::path root=df64path::data(),port=df64path::port(),reports=port/L"dx11_dev/reports",packs=port/L"dx11_dev/out_actor/skin_effects";
std::string lower(std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;}
struct MaterialState {std::array<float,4> ambient{0,0,0,0},diffuse{1,1,1,1};float power=0;};
float number(const Bytes& b,size_t at){if(at+4>b.size())throw std::runtime_error("material property bounds");float v;std::memcpy(&v,b.data()+at,4);return v;}
MaterialState material(const MeshMaterial& m){MaterialState v;for(size_t i=0;i<4;++i){v.ambient[i]=number(m.properties,4+i*4);v.diffuse[i]=number(m.properties,20+i*4);}v.power=number(m.properties,52);return v;}
struct Part {std::shared_ptr<const StaticMesh> mesh;std::string globalShader;bool globalEnabled=true,visible=true;MaterialState objectMaterial;std::vector<MaterialState> materials;std::vector<std::string> materialShaders;std::map<uint32_t,std::string> textures;};
Part makePart(std::shared_ptr<const StaticMesh> mesh,const std::string& shader,bool enabled){Part p;p.mesh=std::move(mesh);p.globalShader=shader;p.globalEnabled=enabled;for(const auto& m:p.mesh->materials){p.materials.push_back(material(m));p.materialShaders.push_back(shader);}return p;}
// VisualSystem::world 0x8f bone attachment (visual_system.cpp:308-317), as in actor_visual_tests.cpp.
struct BoneAttachment {size_t bone=0;std::array<float,3> translation{},rotation{},scale{1,1,1};};
ActorMatrix attachmentWorld(const std::vector<ActorMatrix>& bones,const ActorMatrix& parentWorld,const BoneAttachment& a){
 const float x=a.rotation[0]*.5f,y=a.rotation[1]*.5f,z=a.rotation[2]*.5f;const float sx=std::sin(x),cx=std::cos(x),sy=std::sin(y),cy=std::cos(y),sz=std::sin(z),cz=std::cos(z);
 ActorPlacement offset;offset.position=a.translation;offset.rotation={cy*sx*cz+sy*cx*sz,sy*cx*cz-cy*sx*sz,cy*cx*sz-sy*sx*cz,cy*cx*cz+sy*sx*sz};
 const ActorMatrix scale{a.scale[0],0,0,0,0,a.scale[1],0,0,0,0,a.scale[2],0,0,0,0,1};
 auto frame=actorMultiply(bones.at(a.bone),actorMultiply(actorContainerScale(),parentWorld));
 for(size_t row=0;row<3;++row){const size_t k=row*4;const float length=std::sqrt(frame[k]*frame[k]+frame[k+1]*frame[k+1]+frame[k+2]*frame[k+2]);if(length<1e-8f)throw std::runtime_error("degenerate attachment frame");for(size_t j=0;j<3;++j)frame[k+j]/=length;}
 if(std::abs(offset.position[0])<=.001f&&std::abs(offset.position[1])<=.001f&&std::abs(offset.position[2])<=.001f)offset.position={};
 return actorMultiply(actorMultiply(scale,actorPlacementMatrix(offset)),frame);
}
struct Object {uint64_t guid=0;std::vector<Part> parts;bool animated=false;std::vector<ActorMatrix> pose;const ActorReferencePose* reference=nullptr;ActorMatrix world=identity;};
struct Draw {const Part* part=nullptr;uint32_t material=0;const ShaderDefinition* shader=nullptr;std::string texture;bool skinned=false;std::vector<ActorMatrix> palette;ActorMatrix world=identity;std::array<uint32_t,4> range{};uint64_t guid=0;};
std::vector<Draw> buildDraws(const std::vector<const Object*>& objects,const ShaderDefinitions& shaders){
 const auto shaderOf=[&](std::string name)->const ShaderDefinition*{if(auto* d=shaders.find(name))return d;name=ResourceCatalog::normalizeName(name);for(const char* p:{"xml/","shader/","shaders/"})if(name.rfind(p,0)==0)name.erase(0,std::strlen(p));return shaders.find(name);};
 std::vector<Draw> out;
 for(const auto* o:objects)for(const auto& part:o->parts){if(!part.visible)continue;const auto& mesh=*part.mesh;
  if(mesh.animated&&(mesh.skinInfo[0]!=2||mesh.stride!=48))throw std::runtime_error("visual skin layout unsupported");
  std::map<uint32_t,std::array<uint32_t,4>> attributes;for(const auto& sm:mesh.skinMaterials)attributes[sm.fields[1]]={sm.fields[2],sm.fields[3],sm.fields[4],sm.fields[5]};
  for(uint32_t m=0;m<mesh.materials.size();++m){const auto* shader=shaderOf(part.globalEnabled?part.globalShader:part.materialShaders.at(m));if(!shader)throw std::runtime_error("visual shader unresolved");
   std::string texture;const auto& source=mesh.materials[m];if(!source.textureNames.empty())texture=animationName(source.textureNames[0]);if(const auto t=part.textures.find(m);t!=part.textures.end())texture=t->second;
   Draw d;d.part=&part;d.material=m;d.shader=shader;d.texture=texture;d.guid=o->guid;
   if(mesh.animated){if(!o->animated)throw std::runtime_error("skinned part on rigid object");const auto world=actorMultiply(actorContainerScale(),o->world);
    for(const auto& subset:mesh.skinMaterials)if(subset.fields[0]==m){auto s=d;s.skinned=true;s.world=world;s.palette.assign(26,identity);std::array<bool,26> used{};
     for(const auto& b:subset.boneMapping){if(b[0]>=26||b[1]>=o->pose.size()||used[b[0]])throw std::runtime_error("visual bone mapping invalid");used[b[0]]=true;s.palette[b[0]]=actorMultiply(actorMultiply(o->reference->inverse.at(b[1]),o->pose[b[1]]),world);}
     s.range=attributes.at(subset.fields[1]);out.push_back(std::move(s));}}
   else{const auto r=meshSubsetRange(mesh,m);d.world=o->world;d.range={r.firstFace,r.faceCount,r.firstVertex,r.vertexCount};out.push_back(std::move(d));}
  }}
 return out;
}
void bounds(const Draw& d,std::array<float,3>& low,std::array<float,3>& high){
 const auto& mesh=*d.part->mesh;for(uint32_t v=d.range[2];v<d.range[2]+d.range[3];++v){std::array<float,3> p;
  if(d.skinned){const auto* data=mesh.vertexBytes.data()+size_t(v)*mesh.stride;float w;std::memcpy(&w,data+12,4);const auto a=transformPosition(d.palette.at(data[24]),mesh.positions[v]),b=transformPosition(d.palette.at(data[25]),mesh.positions[v]);for(size_t i=0;i<3;++i)p[i]=a[i]*w+b[i]*(1-w);}
  else p=transformPosition(d.world,mesh.positions[v]);
  for(size_t i=0;i<3;++i){low[i]=std::min(low[i],p[i]);high[i]=std::max(high[i],p[i]);}}
}
struct Box {std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};float extent()const{return std::max(high[0]-low[0],high[1]-low[1]);}std::array<float,3> centre()const{return {(low[0]+high[0])*.5f,(low[1]+high[1])*.5f,(low[2]+high[2])*.5f};}};
Box boxOf(const std::vector<Draw>& draws){Box b;for(const auto& d:draws)bounds(d,b.low,b.high);return b;}
float guidUnique(uint64_t guid){const uint64_t hash=guid*0x08088405ull+1;const uint32_t lo=static_cast<uint32_t>(hash);const uint32_t mixed=static_cast<uint32_t>((uint64_t(lo)*0x7fffffffull)>>32);return static_cast<float>(mixed)*(1.0f/2147483647.0f);}
const ResourceRecord* textureRecord(const ResourceCatalog& catalog,const std::string& name){const auto* r=catalog.byName(name);if(!r)r=resolveDdsTexture(catalog,name);if(!r){std::string path=name;for(auto& c:path)if(c=='\\')c='/';r=catalog.byName("texture/"+path);}if(!r)throw std::runtime_error("visual texture missing: "+name);return r;}
std::map<std::string,std::string> textureSemantics(const Draw& d){std::map<std::string,std::string> t{{"REPTextureDirect",d.texture},{"REEnvGlobalEnvironmentMap","texture/env_map.dds"}};for(const auto& req:d.shader->textures)t["REPTexture"+std::to_string(req.slot)]=req.name=="SF_DEFAULT"?d.texture:req.name;return t;}
struct Settings {render::EnvironmentLighting lighting;std::array<float,3> light{};ActorMatrix view=identity,projection=identity,vp=identity;float time=0,delta=0;};
// One draw list with its camera; clearDepth = the first-person Clear(ZBUFFER) issued before it.
struct Layer {std::vector<Draw> draws;Settings s;bool clearDepth=false;};
// ---------------- D3D9 original-source backend ----------------
struct Oracle {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,readback;const ResourceCatalog& catalog;
 render::ShaderSources sources=loadOriginalShaderSources();std::map<std::string,std::unique_ptr<LegacyEffect>> effects;std::map<const StaticMesh*,GpuMesh> meshes;std::map<std::string,GpuTexture> textures;
 explicit Oracle(const ResourceCatalog& c):catalog(c){
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden first-person reference",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");
  checked(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"target");checked(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"depth");checked(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"readback");
 }
 ~Oracle(){effects.clear();meshes.clear();textures.clear();target.Reset();depth.Reset();readback.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 IDirect3DBaseTexture9* texture(const std::string& name){const auto* r=textureRecord(catalog,name);auto f=textures.find(r->name);if(f==textures.end())f=textures.emplace(r->name,uploadTexture(device.Get(),readTexture(readAsset(root/r->name)))).first;return f->second.base();}
 // alphaTestOff: D3D9-only control that disables the authored alpha test after BeginPass (cutout sensitivity).
 Bytes render(const std::vector<Layer>& layers,bool alphaTestOff=false){
  auto* d=device.Get();checked(d->SetRenderTarget(0,target.Get()),"rt");checked(d->SetDepthStencilSurface(depth.Get()),"ds");D3DVIEWPORT9 vp{0,0,size,size,0,1};checked(d->SetViewport(&vp),"vp");
  checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");checked(d->SetRenderState(D3DRS_FOGCOLOR,0),"fog");
  for(DWORD slot=0;slot<8;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"srgbtex");}
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,clear9,1,0),"clear");checked(d->BeginScene(),"begin");
  for(const auto& layer:layers){const auto& s=layer.s;
   if(layer.clearDepth)checked(d->Clear(0,nullptr,D3DCLEAR_ZBUFFER,0,1,0),"first-person depth clear");  // == beginCameraLayer
   for(const auto& draw:layer.draws){auto& e=effects[draw.shader->name()];if(!e){e=std::make_unique<LegacyEffect>(d,sources,draw.shader->effect(),LegacyCompiler::ExperimentalD3DX31);e->technique(draw.shader->defaultTechnique());}
    auto m=meshes.find(draw.part->mesh.get());if(m==meshes.end())m=meshes.emplace(draw.part->mesh.get(),uploadMesh(d,prepareMesh(*draw.part->mesh))).first;
    checked(d->SetVertexDeclaration(m->second.declaration.Get()),"decl");checked(d->SetStreamSource(0,m->second.vertices.Get(),0,m->second.stride),"vb");checked(d->SetIndices(m->second.indices.Get()),"ib");
    for(const auto& [semantic,name]:textureSemantics(draw))if(e->declares(semantic.c_str()))e->texture(semantic.c_str(),texture(name));
    e->environmentLighting(s.lighting);if(e->declares("REEnvPlanetaryLightDir1"))e->vector3("REEnvPlanetaryLightDir1",s.light);
    if(e->declares("REPWorldMatrix"))e->matrix("REPWorldMatrix",draw.world);if(e->declares("REPViewMatrix"))e->matrix("REPViewMatrix",s.view);if(e->declares("REPProjectionMatrix"))e->matrix("REPProjectionMatrix",s.projection);if(e->declares("REPViewProjectionMatrix"))e->matrix("REPViewProjectionMatrix",s.vp);
    if(e->declares("REPTimeParams"))e->vector("REPTimeParams",{s.time,s.delta,s.time,std::sin(s.time)});
    const auto scalar=[&](const char* n,float v){if(e->declares(n))checked(e->get()->SetFloat(e->get()->GetParameterBySemantic(nullptr,n),v),"scalar");};
    const auto& c=draw.part->materials.at(draw.material);if(e->declares("REPMaterialAmbient"))e->vector("REPMaterialAmbient",c.ambient);if(e->declares("REPMaterialDiffuse"))e->vector("REPMaterialDiffuse",c.diffuse);scalar("REPMaterialPower",c.power);
    const auto& g=draw.part->objectMaterial;if(e->declares("REPGlobalMaterialAmbient"))e->vector("REPGlobalMaterialAmbient",g.ambient);if(e->declares("REPGlobalMaterialDiffuse"))e->vector("REPGlobalMaterialDiffuse",g.diffuse);scalar("REPGlobalMaterialPower",g.power);scalar("REPGUIDUnique",guidUnique(draw.guid));
    if(draw.skinned)e->skinPalette(draw.palette);
    UINT passes=0;checked(e->get()->Begin(&passes,0),"fx begin");if(passes!=1)throw std::runtime_error("multi-pass actor effect not covered");checked(e->get()->BeginPass(0),"fx pass");
    if(alphaTestOff)checked(d->SetRenderState(D3DRS_ALPHATESTENABLE,FALSE),"alpha test control");
    checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,draw.range[2],draw.range[3],draw.range[0]*3,draw.range[1]),"draw");checked(e->get()->EndPass(),"end pass");checked(e->get()->End(),"fx end");
   }}
  checked(d->EndScene(),"end");checked(d->GetRenderTargetData(target.Get(),readback.Get()),"pixels");D3DLOCKED_RECT lock{};checked(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock");Bytes out(size*size*4);for(size_t y=0;y<size;++y)std::memcpy(out.data()+y*size*4,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,size*4);checked(readback->UnlockRect(),"unlock");
  checked(d->SetStreamSource(0,nullptr,0,0),"release");checked(d->SetIndices(nullptr),"release");return out;
 }
};
// ---------------- DX11 backend ----------------
struct Program {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::map<std::string,std::string> samplerSemantic;std::string signature;};
std::map<std::string,std::string> samplerSemantics(const std::string& source){
 std::map<std::string,std::string> textureSemantic,out;const std::regex tex(R"(\btexture\s+(\w+)\s*:\s*(\w+)\s*;)"),smp(R"(\bsampler\w*\s+(\w+)\s*=\s*sampler_state\s*\{([^}]*)\})"),bind(R"(\btexture\s*=\s*[<(]\s*(\w+)\s*[>)])",std::regex::icase);
 for(std::sregex_iterator i(source.begin(),source.end(),tex),e;i!=e;++i)textureSemantic[(*i)[1]]=(*i)[2];
 for(std::sregex_iterator i(source.begin(),source.end(),smp),e;i!=e;++i){const std::string body=(*i)[2];std::smatch m;if(std::regex_search(body,m,bind)){const auto f=textureSemantic.find(m[1]);if(f!=textureSemantic.end())out[(*i)[1]]=f->second;}}
 return out;
}
struct Modern {
 dx11::Device gpu;const ResourceCatalog& catalog;std::map<std::string,Program> programs;std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> textures;dx11::ComPtr<ID3D11SamplerState> linear;dx11::ComPtr<ID3D11DepthStencilView> depth;
 std::map<const StaticMesh*,dx11::OriginalMesh> meshes;std::map<std::pair<const StaticMesh*,std::string>,dx11::ComPtr<ID3D11InputLayout>> layouts;
 Modern(bool warp,const ResourceCatalog& c):gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware),catalog(c){gpu.resize(size,size);
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&linear),"linear");
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");}
 ID3D11ShaderResourceView* texture(const std::string& name){const auto* r=textureRecord(catalog,name);auto f=textures.find(r->name);if(f==textures.end())f=textures.emplace(r->name,dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(root/r->name))))).first;return f->second.Get();}
 Program& program(const ShaderDefinition& shader){auto& p=programs[shader.name()];if(p.program)return p;
  const auto effect=shader.effect();const auto base=std::filesystem::path(effect).stem();const auto dir=packs/base;p.data=render::readEffectData(readAsset(dir/L"effect.dfe"));if(shader.defaultTechnique()!=0)throw std::runtime_error("DX11 pack: only technique0 compiled");
  const auto& pass=p.data.pass(0,0);std::vector<dx11::SemanticName> names;for(const auto& v:p.data.uniforms)names.push_back({v.first,v.second});
  p.program=std::make_unique<dx11::OriginalProgram>(gpu,p.data.programs[pass.vertex].bytecode,p.data.programs[pass.pixel].bytecode,names);p.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectPassState(pass,render::EffectState{}));
  {const auto& vs=p.data.programs[pass.vertex].bytecode;dx11::ComPtr<ID3DBlob> blob;checked(D3DGetInputSignatureBlob(vs.data(),vs.size(),&blob),"VS input signature");p.signature.assign(static_cast<const char*>(blob->GetBufferPointer()),blob->GetBufferSize());}
  const auto src=readAsset(dir/L"1_wrapped.hlsl");p.samplerSemantic=samplerSemantics(std::string(src.begin(),src.end()));return p;}
 Bytes render(const std::vector<Layer>& layers){
  auto* c=gpu.context();gpu.clear({0x10/255.f,0x20/255.f,0x30/255.f,0x80/255.f});c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);ID3D11RenderTargetView* rtv=gpu.target();c->OMSetRenderTargets(1,&rtv,depth.Get());D3D11_VIEWPORT v{0,0,float(size),float(size),0,1};c->RSSetViewports(1,&v);
  for(const auto& layer:layers){const auto& s=layer.s;
   if(layer.clearDepth)c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH,1,0);  // flags=2: depth only, stencil and colour kept
   const auto modernVp=render::legacySampleGrid(s.vp,size,size);
   for(const auto& draw:layer.draws){auto& p=program(*draw.shader);auto& prog=*p.program;const auto& pass=p.data.pass(0,0);
    const auto* key=draw.part->mesh.get();auto m=meshes.find(key);if(m==meshes.end())m=meshes.emplace(key,dx11::uploadOriginalMeshBuffers(gpu,prepareMesh(*key))).first;
    auto& layout=layouts[{key,p.signature}];if(!layout)layout=dx11::originalInputLayout(gpu,prepareMesh(*key),p.data.programs[pass.vertex].bytecode);
    const auto semantics=textureSemantics(draw);
    for(const auto& [sampler,semantic]:p.samplerSemantic){const auto t=semantics.find(semantic);if(t==semantics.end())continue;prog.texture(sampler,texture(t->second));prog.sampler(sampler,linear.Get());}
    prog.floats("REEnvAtmosphereAmbient",s.lighting.ambient.data(),4);prog.floats("REEnvPlanetaryLightColor1",s.lighting.planetaryColor.data(),4);prog.floats("REEnvStandardFogParams",s.lighting.fogParams.data(),4);prog.floats("REEnvStandardFogColor",s.lighting.fogColor.data(),4);prog.floats("REEnvPlanetaryLightDir1",s.light.data(),3);
    prog.matrix("REPWorldMatrix",draw.world);prog.matrix("REPViewMatrix",s.view);prog.matrix("REPProjectionMatrix",s.projection);prog.matrix("REPViewProjectionMatrix",modernVp);
    const float time[4]{s.time,s.delta,s.time,std::sin(s.time)};prog.floats("REPTimeParams",time,4);
    const auto& col=draw.part->materials.at(draw.material);prog.floats("REPMaterialAmbient",col.ambient.data(),4);prog.floats("REPMaterialDiffuse",col.diffuse.data(),4);prog.floats("REPMaterialPower",&col.power,1);
    const auto& g=draw.part->objectMaterial;prog.floats("REPGlobalMaterialAmbient",g.ambient.data(),4);prog.floats("REPGlobalMaterialDiffuse",g.diffuse.data(),4);prog.floats("REPGlobalMaterialPower",&g.power,1);const float unique=guidUnique(draw.guid);prog.floats("REPGUIDUnique",&unique,1);
    if(draw.skinned&&!prog.matrixArray("REAnimWorldMatrixArray",draw.palette))throw std::runtime_error("DX11 palette semantic absent");
    p.state->bind(c,&prog,{0,0,0,0});prog.bind(c);if(uint64_t(draw.range[0]+draw.range[1])*3>draw.part->mesh->indexCount||!draw.range[1])throw std::runtime_error("authored subset range outside index buffer");m->second.draw(c,draw.range[0]*3,draw.range[1]*3,layout.Get());
   }}
  return gpu.readbackBgra();
 }
};
// ---------------- metrics ----------------
const uint8_t background[4]={0x30,0x20,0x10,0x80};
struct Diff {size_t covered9=0,covered11=0,xorCoverage=0,overOne=0;unsigned maximum=0;double mean=0;};
Diff compare(const Bytes& a,const Bytes& b){Diff m;uint64_t total=0;
 for(size_t p=0;p<size_t(size)*size;++p){bool c9=false,c11=false;for(size_t k=0;k<4;++k){c9|=a[p*4+k]!=background[k];c11|=b[p*4+k]!=background[k];const unsigned d=static_cast<unsigned>(std::abs(int(a[p*4+k])-int(b[p*4+k])));total+=d;m.maximum=std::max(m.maximum,d);m.overOne+=d>1;}m.covered9+=c9;m.covered11+=c11;m.xorCoverage+=c9!=c11;}
 m.mean=double(total)/double(a.size());return m;}
// Pixels whose colour changed between two renders of the same API (layer contribution mask).
std::vector<bool> changed(const Bytes& with,const Bytes& without,size_t channels=4){std::vector<bool> m(size_t(size)*size);for(size_t p=0;p<m.size();++p)for(size_t k=0;k<channels;++k)m[p]=m[p]||with[p*4+k]!=without[p*4+k];return m;}
size_t count(const std::vector<bool>& m){return static_cast<size_t>(std::count(m.begin(),m.end(),true));}
size_t xorCount(const std::vector<bool>& a,const std::vector<bool>& b){size_t n=0;for(size_t i=0;i<a.size();++i)n+=a[i]!=b[i];return n;}
size_t alphaChanged(const Bytes& a,const Bytes& b){size_t n=0;for(size_t p=0;p<size_t(size)*size;++p)n+=a[p*4+3]!=b[p*4+3];return n;}
void write(const std::filesystem::path& path,const Bytes& bytes){std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(bytes.data()),static_cast<std::streamsize>(bytes.size()));if(!out)throw std::runtime_error("report write");}
ActorMatrix perspective(float fov,float aspect,float zn,float zf){const float ys=1/std::tan(fov*.5f),xs=ys/aspect;return {xs,0,0,0,0,ys,0,0,0,0,zf/(zf-zn),1,0,0,-zn*zf/(zf-zn),0};}
// Rigid prop world matrix mapping the mesh's own bounds onto an axis-aligned box (world-ish background geometry).
ActorMatrix boxWorld(const StaticMesh& mesh,const std::array<float,3>& centre,const std::array<float,3>& extent){
 std::array<float,3> lo{1e30f,1e30f,1e30f},hi{-1e30f,-1e30f,-1e30f};for(const auto& p:mesh.positions)for(size_t i=0;i<3;++i){lo[i]=std::min(lo[i],p[i]);hi[i]=std::max(hi[i],p[i]);}
 std::array<float,3> s,t;for(size_t i=0;i<3;++i){if(!(hi[i]>lo[i]))throw std::runtime_error("flat prop bounds");s[i]=extent[i]/(hi[i]-lo[i]);t[i]=centre[i]-(lo[i]+hi[i])*.5f*s[i];}
 return {s[0],0,0,0,0,s[1],0,0,0,0,s[2],0,t[0],t[1],t[2],1};}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string tag=warp?"warp":"hardware";
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 std::vector<std::shared_ptr<const StaticMesh>> keepAlive;  // GPU caches are keyed by StaticMesh*: never let an address be reused
 ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);std::map<std::string,std::shared_ptr<const StaticMesh>> meshCache;
 const auto loadMesh=[&](const std::string& path){auto& m=meshCache[path];if(!m)m=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(root/path)));return m;};
 Oracle oracle(catalog);Modern modern(warp,catalog);
 std::ostringstream json;json<<"{\"device\":\""<<tag<<"\",\"adapter\":\""<<modern.gpu.adapterName()<<"\",\"cases\":[";bool firstCase=true,fail=false;
 render::EnvironmentLighting lighting;lighting.ambient={.35f,.3f,.25f,1};lighting.planetaryColor={.7f,.6f,.5f,1};const std::array<float,3> light{.36f,-.8f,.48f};
 // World-ish props: authored crate (xml/prop/all/all_crate_wood001.xml: ShaderDefault.xml, tex_prop_box_wood001_12.bmp) and axe.
 {const auto x=readAsset(root/L"xml/prop/all/all_crate_wood001.xml");const std::string s(x.begin(),x.end());for(const char* expect:{"all_crate_wood001.sfm","ShaderDefault.xml","tex_prop_box_wood001_12.bmp"})if(s.find(expect)==std::string::npos)throw std::runtime_error("crate XML provenance changed");}
 {const auto x=readAsset(root/L"xml/prop/all/all_tool_axe_woodman001.xml");const std::string s(x.begin(),x.end());for(const char* expect:{"all_tool_axe_woodman001.sfm","ShaderDefault.xml","tex_prop_tools001.bmp"})if(s.find(expect)==std::string::npos)throw std::runtime_error("axe XML provenance changed");}
 const auto crateMesh=loadMesh("mesh/all_crate_wood001.sfm");const auto axeMesh=loadMesh("mesh/all_tool_axe_woodman001.sfm");
 const auto crate=[&](uint64_t guid,const std::array<float,3>& centre,const std::array<float,3>& extent){Object o;o.guid=guid;o.parts.push_back(makePart(crateMesh,"ShaderDefault.xml",true));o.parts[0].textures[0]="tex_prop_box_wood001_12.bmp";o.world=boxWorld(*crateMesh,centre,extent);return o;};
 const auto paths=[&](const std::string& name,const std::string& variant,const Bytes& d9,const Bytes& d11){write(reports/("fp_"+name+"_"+variant+"_d3d9_"+tag+".bgra"),d9);write(reports/("fp_"+name+"_"+variant+"_dx11_"+tag+".bgra"),d11);};
 // World camera: native SceneCamera defaults fov 0.785398, far 500 (mw_camera.hpp); near 0.1 (a valid Java cvT value, below the
 // first-person geometry so the world pass is not empty) - the first-person layer replaces only the depth terms (near 0.01).
 const float fov=0.78539819f,farPlane=500.f,worldNear=.1f;const auto worldProjection=perspective(fov,1.f,worldNear,farPlane);const auto handProjection=cameraLayerProjection(worldProjection,farPlane);
 uint64_t nextGuid=500;
 // ================= first-person race hands + attached weapon =================
 struct HandCase {std::string name,definition,effect;};
 for(const HandCase& hc:{HandCase{"human_m","xml/animations/human_m_hands.xml","AnimFace.teq"},HandCase{"ork_m","xml/animations/ork_m_hands.xml","AnimOrkFace.teq"}}){
  const auto* definition=definitions.find(hc.definition);if(!definition)throw std::runtime_error("hands definition absent "+hc.definition);
  json<<(firstCase?"":",")<<"{\"case\":\"first_person_"<<hc.name<<"\",\"definition\":\""<<hc.definition<<"\",\"global_shader\":\""<<definition->globalShader<<"\",\"poses\":[";firstCase=false;bool firstPose=true;
  for(const char* clip:{"magic_idle","bow_aim"}){
   const uint64_t hands=++nextGuid,weaponGuid=++nextGuid;spawner.spawn(spawner.locateClip(hands,hc.definition,clip));if(std::string(clip)=="bow_aim")actors.advance(hands,.25);
   Object handObject;handObject.guid=hands;handObject.animated=true;for(const auto& m:actors.parts(hands)){keepAlive.push_back(m);handObject.parts.push_back(makePart(m,definition->globalShader,definition->globalEnabled));}
   const auto reference=buildActorReferencePose(actors.mesh(hands)->bones);handObject.reference=&reference;handObject.pose=actors.pose(hands);
   // Hands object sits at the camera with the camera rotation (camera = identity, view = identity).
   handObject.world=actorPlacementMatrix(ActorPlacement{{0,0,0},{0,0,0,1}});
   const auto& bones=actors.mesh(hands)->bones;size_t palm=bones.size();for(size_t i=0;i<bones.size();++i){const auto n=lower(animationName(bones[i].nameBytes,64));if(n.size()>=8&&n.compare(n.size()-8,8,"rarmpalm")==0){palm=i;break;}}
   if(palm==bones.size())throw std::runtime_error("hands right palm bone absent");
   Object weapon;weapon.guid=weaponGuid;weapon.parts.push_back(makePart(axeMesh,"ShaderDefault.xml",true));weapon.parts[0].textures[0]="tex_prop_tools001.bmp";BoneAttachment attach;attach.bone=palm;weapon.world=attachmentWorld(handObject.pose,handObject.world,attach);
   // Hand-only bounds decide where the world props go (camera space == world space here).
   const Box hb=boxOf(buildDraws({&handObject,&weapon},shaders));const auto hc0=hb.centre();const float ext=hb.extent();
   if(!(hb.high[2]>0))throw std::runtime_error("first-person geometry behind the camera");
   // Near prop: thin crate slab at the hands' mid depth, covering the left part of the hands (NEARER than the far half).
   Object nearCrate=crate(++nextGuid,{hb.low[0]+(hb.high[0]-hb.low[0])*.3f,hc0[1],hc0[2]},{(hb.high[0]-hb.low[0])*.45f,(hb.high[1]-hb.low[1])*.8f,std::max(.01f,(hb.high[2]-hb.low[2])*.05f)});
   Object farCrate=crate(++nextGuid,{0,0,6},{8,8,.4f});
   // Membership: real classification helper (roots = hands; weapon follows through its 0x8f attachment parent).
   const std::vector<uint64_t> roots{hands};const auto parent=[&](uint64_t id)->std::optional<uint64_t>{if(id==weaponGuid)return hands;return std::nullopt;};
   std::vector<const Object*> worldList,fpList;for(const Object* o:{&farCrate,&nearCrate,&handObject,&weapon})(cameraLayerContains(o->guid,roots,parent)?fpList:worldList).push_back(o);
   if(fpList.size()!=2||worldList.size()!=2)throw std::runtime_error("camera layer membership unexpected");
   Settings ws;ws.lighting=lighting;ws.light=light;ws.view=identity;ws.projection=worldProjection;ws.vp=actorMultiply(ws.view,ws.projection);ws.time=1.f;
   Settings hs=ws;hs.projection=handProjection;hs.vp=actorMultiply(hs.view,hs.projection);
   const Layer world{buildDraws(worldList,shaders),ws,false},fp{buildDraws(fpList,shaders),hs,true};Layer fpNoClear=fp;fpNoClear.clearDepth=false;Layer fpWorldProj=fp;fpWorldProj.s=ws;
   std::set<std::string> effectNames;for(const auto& d:fp.draws)effectNames.insert(d.shader->effect());if(!effectNames.count(hc.effect))throw std::runtime_error("race hands did not resolve to "+hc.effect);
   // Renders: full frame, world only, controls (no depth clear, world projection), hands-only on clear colour, D3D9 alpha-test-off control.
   const auto full9=oracle.render({world,fp}),full11=modern.render({world,fp});
   const auto world9=oracle.render({world}),world11=modern.render({world});
   const auto noClear9=oracle.render({world,fpNoClear}),noClear11=modern.render({world,fpNoClear});
   const auto wproj9=oracle.render({world,fpWorldProj}),wproj11=modern.render({world,fpWorldProj});
   const auto only9=oracle.render({fp}),only11=modern.render({fp});const auto noAlpha9=oracle.render({fp},true);
   const auto mFull9=changed(full9,world9),mFull11=changed(full11,world11),mNo9=changed(noClear9,world9),mNo11=changed(noClear11,world11),mWp9=changed(wproj9,world9),mWp11=changed(wproj11,world11);
   const auto mNearCrate9=changed(world9,oracle.render({Layer{buildDraws({&farCrate},shaders),ws,false}}));
   size_t overNear=0;for(size_t i=0;i<mFull9.size();++i)overNear+=mFull9[i]&&mNearCrate9[i]&&!mNo9[i];
   const auto f=compare(full9,full11),o=compare(only9,only11);
   size_t cut9=0;{const auto a=changed(only9,noAlpha9);cut9=count(a);}
   // Cutout probe: the authored hand textures have no texel alpha < 0.02, so the inverted NOTEQUAL 255 test never
   // rejects there. Re-run the hands-only layer with a REPTextureDirect override (0xa4 texture-override path) to the
   // shipped tex_actor_ghost texture (5% texels alpha < 0.02) so the PShade alpha=1 -> rejected branch is exercised.
   Object handCut=handObject;for(auto& p:handCut.parts)for(uint32_t i=0;i<p.materials.size();++i)p.textures[i]="tex_actor_ghost.tga";
   const Layer cutLayer{buildDraws({&handCut},shaders),hs,true};const auto cutOn9=oracle.render({cutLayer}),cutOn11=modern.render({cutLayer}),cutOff9=oracle.render({cutLayer},true);
   {const Box wb=boxOf(buildDraws({&weapon},shaders));const auto w9=oracle.render({Layer{buildDraws({&weapon},shaders),hs,true}}),w11=modern.render({Layer{buildDraws({&weapon},shaders),hs,true}});const auto wd=compare(w9,w11);
    std::cout<<"  weapon-only: z "<<wb.low[2]<<".."<<wb.high[2]<<" x "<<wb.low[0]<<".."<<wb.high[0]<<" y "<<wb.low[1]<<".."<<wb.high[1]<<" covered d3d9 "<<wd.covered9<<" dx11 "<<wd.covered11<<" xor "<<wd.xorCoverage<<" max "<<wd.maximum<<"\n";}
   const auto cutDiff=compare(cutOn9,cutOn11);const size_t probeCut9=count(changed(cutOn9,cutOff9));write(reports/("fp_"+hc.name+"_"+clip+"_cutprobe_d3d9_"+tag+".bgra"),cutOn9);write(reports/("fp_"+hc.name+"_"+clip+"_cutprobe_dx11_"+tag+".bgra"),cutOn11);
   const std::string variant=std::string(clip);paths(hc.name,variant+"_full",full9,full11);paths(hc.name,variant+"_world",world9,world11);paths(hc.name,variant+"_noclear",noClear9,noClear11);paths(hc.name,variant+"_worldproj",wproj9,wproj11);paths(hc.name,variant+"_handsonly",only9,only11);write(reports/("fp_"+hc.name+"_"+variant+"_handsonly_alphaoff_d3d9_"+tag+".bgra"),noAlpha9);
   const size_t xorFull=xorCount(mFull9,mFull11),xorNo=xorCount(mNo9,mNo11),xorWp=xorCount(mWp9,mWp11);
   std::cout<<"fp "<<hc.name<<" "<<clip<<" ("<<*effectNames.begin()<<(effectNames.size()>1?"+...":"")<<", fp draws "<<fp.draws.size()<<", hands z "<<hb.low[2]<<".."<<hb.high[2]<<" ext "<<ext<<")\n"
    <<"  full: mean "<<f.mean<<" max "<<f.maximum<<" above1 "<<f.overOne<<" | fp-mask d3d9 "<<count(mFull9)<<" dx11 "<<count(mFull11)<<" xor "<<xorFull<<"\n"
    <<"  hands-only: covered d3d9 "<<o.covered9<<" dx11 "<<o.covered11<<" xor "<<o.xorCoverage<<" mean "<<o.mean<<" max "<<o.maximum<<" above1 "<<o.overOne<<" | D3D9 alpha-test cutout pixels "<<cut9<<"\n"
    <<"  controls: no-depth-clear mask d3d9 "<<count(mNo9)<<" dx11 "<<count(mNo11)<<" xor "<<xorNo<<"; world-projection(near "<<worldNear<<") mask d3d9 "<<count(mWp9)<<" dx11 "<<count(mWp11)<<" xor "<<xorWp<<"; hands over NEARER crate (only with clear) d3d9 "<<overNear<<"\n"
    <<"  cutout probe: covered d3d9 "<<cutDiff.covered9<<" dx11 "<<cutDiff.covered11<<" xor "<<cutDiff.xorCoverage<<" mean "<<cutDiff.mean<<" max "<<cutDiff.maximum<<" above1 "<<cutDiff.overOne<<" | D3D9 pixels removed by the alpha test "<<probeCut9<<"\n";
   json<<(firstPose?"":",")<<"{\"clip\":\""<<clip<<"\",\"effects\":\"";for(const auto& e:effectNames)json<<e<<" ";json<<"\",\"fp_draws\":"<<fp.draws.size()<<",\"weapon_bone\":\""<<animationName(bones[palm].nameBytes,64)<<"\",\"hands_z\":["<<hb.low[2]<<","<<hb.high[2]<<"],"
    <<"\"full\":{\"mean\":"<<f.mean<<",\"max\":"<<f.maximum<<",\"above1\":"<<f.overOne<<",\"fp_mask_d3d9\":"<<count(mFull9)<<",\"fp_mask_dx11\":"<<count(mFull11)<<",\"fp_mask_xor\":"<<xorFull<<"},"
    <<"\"hands_only\":{\"covered_d3d9\":"<<o.covered9<<",\"covered_dx11\":"<<o.covered11<<",\"xor\":"<<o.xorCoverage<<",\"mean\":"<<o.mean<<",\"max\":"<<o.maximum<<",\"above1\":"<<o.overOne<<",\"d3d9_alpha_test_cutout_pixels\":"<<cut9<<"},"
    <<"\"no_depth_clear\":{\"d3d9\":"<<count(mNo9)<<",\"dx11\":"<<count(mNo11)<<",\"xor\":"<<xorNo<<"},\"world_projection\":{\"d3d9\":"<<count(mWp9)<<",\"dx11\":"<<count(mWp11)<<",\"xor\":"<<xorWp<<"},\"hands_over_nearer_crate_d3d9\":"<<overNear<<",\"cutout_probe\":{\"texture\":\"tex_actor_ghost.tga\",\"covered_d3d9\":"<<cutDiff.covered9<<",\"covered_dx11\":"<<cutDiff.covered11<<",\"xor\":"<<cutDiff.xorCoverage<<",\"mean\":"<<cutDiff.mean<<",\"max\":"<<cutDiff.maximum<<",\"above1\":"<<cutDiff.overOne<<",\"d3d9_alpha_test_removed\":"<<probeCut9<<"}}";firstPose=false;
   // Fixture sensitivity (both devices): the depth clear and near 0.01 must each change the frame; cutout must remove pixels.
   if(o.covered9<1000||count(mNo9)>=count(mFull9)||overNear==0||probeCut9==0){std::cerr<<"FIXTURE "<<hc.name<<" "<<clip<<" not sensitive (coverage/clear/near-crate/cutout)"<<std::endl;fail=true;}
   // Hardware gates (measured RTX3090 baseline, see report); WARP report-only.
   // Measured hardware: max 0-2, above1 0-9 (human), exact (ork); coverage XOR 0 on every mask -> max<=4, above1<=50.
   if(!warp){const unsigned maxBound=4;const size_t overBound=50;
    if(xorFull||xorNo||xorWp||o.xorCoverage||cutDiff.xorCoverage||cutDiff.maximum>maxBound||cutDiff.overOne>overBound||f.maximum>maxBound||f.overOne>overBound||o.maximum>maxBound||o.overOne>overBound){std::cerr<<"GATE first_person "<<hc.name<<" "<<clip<<" exceeded (xor==0, max<="<<maxBound<<", above1<="<<overBound<<")"<<std::endl;fail=true;}}
   actors.remove(hands);
  }
  json<<"]}";
 }
 // ================= animationghost: authored transparent state (blend SrcAlpha/InvSrcAlpha, ZWrite TRUE, RGB-only) =================
 {const char* def="xml/animations/ghost.xml";const auto* definition=definitions.find(def);if(!definition)throw std::runtime_error("ghost definition absent");
  const uint64_t guid=++nextGuid;{bool spawned=false;for(const char* clip:{"neutral_idle","idle"}){try{spawner.spawn(spawner.locateClip(guid,def,clip));spawned=true;break;}catch(const std::runtime_error&){}}if(!spawned)spawner.spawn(spawner.firstClip(guid,def));}
  Object ghost;ghost.guid=guid;ghost.animated=true;for(const auto& m:actors.parts(guid))keepAlive.push_back(m);for(const auto& m:actors.parts(guid))ghost.parts.push_back(makePart(m,definition->globalShader,definition->globalEnabled));
  const auto reference=buildActorReferencePose(actors.mesh(guid)->bones);ghost.reference=&reference;ghost.world=actorPlacementMatrix(ActorPlacement{{0,0,0},{0,1,0,0}});
  json<<",{\"case\":\"animationghost\",\"definition\":\""<<def<<"\",\"clip\":\""<<animationName(actors.clip(guid)->header)<<"\",\"global_shader\":\""<<definition->globalShader<<"\",\"frames\":[";
  ActorMatrix view{};Object back,late;
  for(size_t frame=0;frame<2;++frame){if(frame)actors.advance(guid,.3);ghost.pose=actors.pose(guid);
   if(frame==0){const Box b=boxOf(buildDraws({&ghost},shaders));const auto c=b.centre();const float ext=b.extent(),dz=b.high[2]-b.low[2];
    back=crate(++nextGuid,{c[0],c[1],b.high[2]+.8f*dz},{ext*2.2f,ext*2.2f,.05f*dz});late=crate(++nextGuid,{c[0]+.25f*ext,c[1],b.high[2]+.3f*dz},{ext*.5f,ext*1.2f,.05f*dz});
    // Orthographic fit (as actor_visual_tests fitView) with depth room for the props behind the ghost.
    const float zl=b.low[2]-.1f*dz,zh=b.high[2]+1.f*dz;view={};view[0]=view[5]=1.7f/(ext*1.08f);view[10]=1.f/(zh-zl);view[12]=-c[0]*view[0];view[13]=-c[1]*view[5];view[14]=-zl*view[10];view[15]=1;}
   Settings s;s.lighting=lighting;s.light=light;s.vp=view;s.time=1.3f+.3f*static_cast<float>(frame);s.delta=frame?.3f:0;
   const auto drawsOf=[&](std::vector<const Object*> list){return Layer{buildDraws(list,shaders),s,false};};
   const Layer withLate=drawsOf({&back,&ghost,&late}),noGhost=drawsOf({&back,&late}),noLate=drawsOf({&back,&ghost}),backOnly=drawsOf({&back});
   // Per-draw evidence for the ghost object ONLY (crate backdrop / late crate excluded). D3D9 compiles draw.shader->effect()
   // through LegacyEffect with technique draw.shader->defaultTechnique(); DX11 loads packs/<stem(effect)>/effect.dfe pass(0,0).
   std::string ghostDraws;{const auto own=buildDraws({&ghost},shaders);size_t i=0;for(const auto& d:own){const auto stem=lower(std::filesystem::path(d.shader->effect()).stem().string());
     if(stem!="animationghost")throw std::runtime_error("ghost draw resolved to "+d.shader->effect());
     ghostDraws+=(i?"; ":"")+std::string("draw")+std::to_string(i)+" m"+std::to_string(d.material)+" shaderxml="+d.shader->name()+" d3d9="+d.shader->effect()+"/t"+std::to_string(d.shader->defaultTechnique())+" dx11=skin_effects/"+stem+"/effect.dfe t0p0"+(d.part->globalEnabled?" (global)":" (per-material)");++i;}}
   const auto g9=oracle.render({withLate}),g11=modern.render({withLate}),n9=oracle.render({noGhost}),n11=modern.render({noGhost}),o9=oracle.render({noLate}),o11=modern.render({noLate}),b9=oracle.render({backOnly}),b11=modern.render({backOnly});
   const auto ghost9=changed(o9,b9,3),ghost11=changed(o11,b11,3),late9=changed(n9,b9),late11=changed(n11,b11);
   // Depth-write proof: inside ghost and late-crate overlap, the frame with the late crate equals the frame without it.
   const auto proof=[&](const std::vector<bool>& gm,const std::vector<bool>& lm,const Bytes& g,const Bytes& o){size_t hidden=0,shown=0;for(size_t p=0;p<gm.size();++p)if(gm[p]&&lm[p]){bool same=true;for(size_t k=0;k<4;++k)same&=g[p*4+k]==o[p*4+k];(same?hidden:shown)++;}return std::pair<size_t,size_t>{hidden,shown};};
   const auto p9=proof(ghost9,late9,g9,o9),p11=proof(ghost11,late11,g11,o11);const size_t a9=alphaChanged(o9,b9),a11=alphaChanged(o11,b11);const auto m=compare(g9,g11),mo=compare(o9,o11);const size_t gx=xorCount(ghost9,ghost11);
   const auto prefix="ghost_f"+std::to_string(frame);paths(prefix,"late",g9,g11);paths(prefix,"ghost",o9,o11);paths(prefix,"back",b9,b11);
   std::cout<<"ghost f"<<frame<<" ghost-object draws ["<<ghostDraws<<"]\n  ghost-mask d3d9 "<<count(ghost9)<<" dx11 "<<count(ghost11)<<" xor "<<gx<<"; ghost frame mean "<<mo.mean<<" max "<<mo.maximum<<" above1 "<<mo.overOne<<"; +late mean "<<m.mean<<" max "<<m.maximum<<" above1 "<<m.overOne
    <<"\n  RGB-only: alpha channels changed by ghost d3d9 "<<a9<<" dx11 "<<a11<<"; depth write: late crate hidden by ghost depth d3d9 "<<p9.first<<" (shown "<<p9.second<<") dx11 "<<p11.first<<" (shown "<<p11.second<<")\n";
   json<<(frame?",":"")<<"{\"frame\":"<<frame<<",\"ghost_draws\":\""<<ghostDraws<<"\",\"ghost_mask_d3d9\":"<<count(ghost9)<<",\"ghost_mask_dx11\":"<<count(ghost11)<<",\"ghost_mask_xor\":"<<gx<<",\"ghost_mean\":"<<mo.mean<<",\"ghost_max\":"<<mo.maximum<<",\"ghost_above1\":"<<mo.overOne<<",\"late_mean\":"<<m.mean<<",\"late_max\":"<<m.maximum<<",\"late_above1\":"<<m.overOne
    <<",\"alpha_changed_d3d9\":"<<a9<<",\"alpha_changed_dx11\":"<<a11<<",\"late_hidden_d3d9\":"<<p9.first<<",\"late_shown_d3d9\":"<<p9.second<<",\"late_hidden_dx11\":"<<p11.first<<",\"late_shown_dx11\":"<<p11.second<<"}";
   if(count(ghost9)<1000||p9.first==0||p9.second!=0||a9!=0){std::cerr<<"FIXTURE ghost f"<<frame<<" not sensitive or D3D9 reference unexpected"<<std::endl;fail=true;}
   // Measured hardware: ghost frames EXACT (max 0) -> max<=1, above1==0, identical depth-write counts.
   if(!warp){const unsigned maxBound=1;const size_t overBound=0;
    if(a11!=0||p11.second!=0||p11.first!=p9.first||gx>0||m.maximum>maxBound||m.overOne>overBound||mo.maximum>maxBound||mo.overOne>overBound){std::cerr<<"GATE ghost f"<<frame<<" exceeded"<<std::endl;fail=true;}}
  }
  json<<"]}";actors.remove(guid);
 }
 json<<"]}\n";{std::ofstream out(reports/("fp_"+tag+".json"));out<<json.str();}
 if(fail)throw std::runtime_error("first-person / ghost gate or fixture check failed");
 std::cout<<"DONE "<<modern.gpu.adapterName()<<" ("<<tag<<"); measurements, not a parity claim\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL first-person diagnostic: "<<error.what()<<'\n';return 1;}}
