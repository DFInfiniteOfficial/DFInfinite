// Paired hidden D3D9 vs DX11 diagnostic for equipped, multi-part actors.
// The API-neutral draw list mirrors visual_dev VisualSystem/VisualRenderer (read-only reference):
//  - parts/material state: VisualSystem::Impl::part/material (visual_system.cpp:17,52)
//  - armour swap: Impl::meshSwap (visual_system.cpp:131) - skeleton identity, overlapping materials,
//    material shaders, object material and texture overrides are carried over; mixer is NOT recreated
//  - rigid bone attachment: VisualSystem::world 0x8f branch (visual_system.cpp:308-317)
//  - draw/bind order, texture precedence, local vs global material semantics, palette
//    = inverse(container reference) * pose * (0.0254 * placement): VisualRenderer::draw/bind
// Both backends consume the SAME draw list. D3D9 = original source via LegacyEffect (D3DX31);
// DX11 = out_actor/skin_effects packs (VS COLOR clamp + fog/alpha wrapper only).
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
constexpr UINT size=512;constexpr uint32_t clear9=0xff102030;
const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
const std::filesystem::path root=df64path::data(),port=df64path::port(),reports=port/L"dx11_dev/reports",packs=port/L"dx11_dev/out_actor/skin_effects";
std::string lower(std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;}
// ---------------- API-neutral visual state (mirror of visual_integration.hpp) ----------------
struct MaterialState {std::array<float,4> ambient{0,0,0,0},diffuse{1,1,1,1};float power=0;};
float number(const Bytes& b,size_t at){if(at+4>b.size())throw std::runtime_error("material property bounds");float v;std::memcpy(&v,b.data()+at,4);return v;}
MaterialState material(const MeshMaterial& m){MaterialState v;for(size_t i=0;i<4;++i){v.ambient[i]=number(m.properties,4+i*4);v.diffuse[i]=number(m.properties,20+i*4);}v.power=number(m.properties,52);return v;}
struct Part {std::shared_ptr<const StaticMesh> mesh;std::string globalShader;bool globalEnabled=true,visible=true;MaterialState objectMaterial;std::vector<MaterialState> materials;std::vector<std::string> materialShaders;std::map<uint32_t,std::string> textures;};
Part makePart(std::shared_ptr<const StaticMesh> mesh,const std::string& shader,bool enabled){Part p;p.mesh=std::move(mesh);p.globalShader=shader;p.globalEnabled=enabled;for(const auto& m:p.mesh->materials){p.materials.push_back(material(m));p.materialShaders.push_back(shader);}return p;}
// Impl::meshSwap for a multi-part actor (kUo&1, part index).
void swapPart(std::vector<Part>& parts,size_t index,std::shared_ptr<const StaticMesh> mesh,const StaticMesh& base){
 if(!mesh->animated||mesh->bones.size()!=base.bones.size())throw std::runtime_error("swap skeleton mismatch: bones "+std::to_string(mesh->bones.size())+" vs "+std::to_string(base.bones.size()));
 for(size_t i=0;i<base.bones.size();++i){const auto& x=mesh->bones[i];const auto& y=base.bones[i];const char* field=x.id!=y.id?"id":x.parent!=y.parent?"parent":x.position!=y.position?"position":x.rotation!=y.rotation?"rotation":animationName(x.nameBytes,64)!=animationName(y.nameBytes,64)?"name":nullptr;
  if(field)throw std::runtime_error("swap skeleton mismatch: bone "+std::to_string(i)+" "+field);}
 auto& target=parts.at(index);auto next=makePart(mesh,target.globalShader,target.globalEnabled);next.visible=target.visible;if(!target.materialShaders.empty())std::fill(next.materialShaders.begin(),next.materialShaders.end(),target.materialShaders[0]);
 for(size_t i=0;i<std::min(target.materials.size(),next.materials.size());++i){next.materials[i]=target.materials[i];next.materialShaders[i]=target.materialShaders[i];}next.objectMaterial=target.objectMaterial;for(const auto& t:target.textures)if(t.first<next.materials.size())next.textures.insert(t);
 target=std::move(next);
}
// VisualSystem::world, 0x8f bone attachment (euler offset, per-axis scale).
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
struct Draw {const Part* part=nullptr;uint32_t material=0;const ShaderDefinition* shader=nullptr;std::string texture;bool skinned=false;std::vector<ActorMatrix> palette;ActorMatrix world=identity;std::array<uint32_t,4> range{};uint64_t guid=0;std::array<float,3> boxMin{},boxMax{};};
// VisualRenderer::draw ordering/selection, without any API object.
// allowThreeInfluence: dire_zombie (skinInfo[0]=3, same 48-byte layout). The original VShade_2Weight reads only
// BLENDWEIGHT.x and indices 0/1 (P = w0*M[i0] + (1-w0)*M[i1]); the DX11 side re-verifies that from reflection per draw.
std::vector<Draw> buildDraws(const std::vector<Object>& objects,const ShaderDefinitions& shaders,bool allowThreeInfluence=false){
 const auto shaderOf=[&](std::string name)->const ShaderDefinition*{if(auto* d=shaders.find(name))return d;name=ResourceCatalog::normalizeName(name);for(const char* p:{"xml/","shader/","shaders/"})if(name.rfind(p,0)==0)name.erase(0,std::strlen(p));return shaders.find(name);};
 std::vector<Draw> out;
 for(const auto& o:objects)for(const auto& part:o.parts){if(!part.visible)continue;const auto& mesh=*part.mesh;
  if(mesh.animated&&((mesh.skinInfo[0]!=2&&!(allowThreeInfluence&&mesh.skinInfo[0]==3))||mesh.stride!=48))throw std::runtime_error("visual skin layout unsupported");
  std::array<float,3> boxMin{1e30f,1e30f,1e30f},boxMax{-1e30f,-1e30f,-1e30f};for(const auto& p:mesh.positions)for(size_t i=0;i<3;++i){boxMin[i]=std::min(boxMin[i],p[i]);boxMax[i]=std::max(boxMax[i],p[i]);}
  std::map<uint32_t,std::array<uint32_t,4>> attributes;for(const auto& sm:mesh.skinMaterials)attributes[sm.fields[1]]={sm.fields[2],sm.fields[3],sm.fields[4],sm.fields[5]};
  for(uint32_t m=0;m<mesh.materials.size();++m){const auto* shader=shaderOf(part.globalEnabled?part.globalShader:part.materialShaders.at(m));if(!shader)throw std::runtime_error("visual shader unresolved");
   std::string texture;const auto& source=mesh.materials[m];if(!source.textureNames.empty())texture=animationName(source.textureNames[0]);if(const auto t=part.textures.find(m);t!=part.textures.end())texture=t->second;
   Draw d;d.part=&part;d.material=m;d.shader=shader;d.texture=texture;d.guid=o.guid;d.boxMin=boxMin;d.boxMax=boxMax;
   if(mesh.animated){if(!o.animated)throw std::runtime_error("skinned part on rigid object");const auto world=actorMultiply(actorContainerScale(),o.world);
    for(const auto& subset:mesh.skinMaterials)if(subset.fields[0]==m){auto s=d;s.skinned=true;s.world=world;s.palette.assign(26,identity);std::array<bool,26> used{};
     for(const auto& b:subset.boneMapping){if(b[0]>=26||b[1]>=o.pose.size()||used[b[0]])throw std::runtime_error("visual bone mapping invalid");used[b[0]]=true;s.palette[b[0]]=actorMultiply(actorMultiply(o.reference->inverse.at(b[1]),o.pose[b[1]]),world);}
     s.range=attributes.at(subset.fields[1]);out.push_back(std::move(s));}}
   else{const auto r=meshSubsetRange(mesh,m);d.world=o.world;d.range={r.firstFace,r.faceCount,r.firstVertex,r.vertexCount};out.push_back(std::move(d));}
  }}
 return out;
}
void bounds(const Draw& d,std::array<float,3>& low,std::array<float,3>& high){
 const auto& mesh=*d.part->mesh;for(uint32_t v=d.range[2];v<d.range[2]+d.range[3];++v){std::array<float,3> p;
  if(d.skinned){const auto* data=mesh.vertexBytes.data()+size_t(v)*mesh.stride;float w;std::memcpy(&w,data+12,4);const auto a=transformPosition(d.palette.at(data[24]),mesh.positions[v]),b=transformPosition(d.palette.at(data[25]),mesh.positions[v]);for(size_t i=0;i<3;++i)p[i]=a[i]*w+b[i]*(1-w);}
  else p=transformPosition(d.world,mesh.positions[v]);
  for(size_t i=0;i<3;++i){low[i]=std::min(low[i],p[i]);high[i]=std::max(high[i],p[i]);}}
}
float guidUnique(uint64_t guid){const uint64_t hash=guid*0x08088405ull+1;const uint32_t lo=static_cast<uint32_t>(hash);const uint32_t mixed=static_cast<uint32_t>((uint64_t(lo)*0x7fffffffull)>>32);return static_cast<float>(mixed)*(1.0f/2147483647.0f);}
const ResourceRecord* textureRecord(const ResourceCatalog& catalog,const std::string& name){const auto* r=catalog.byName(name);
 // A non-DDS archive hit (e.g. lava.tga) is not what the original texture manager loads: it requests DDS (material_resolution.hpp).
 if(r&&lower(std::filesystem::path(r->name).extension().string())!=".dds")if(const auto* dds=resolveDdsTexture(catalog,name))r=dds;if(!r)r=resolveDdsTexture(catalog,name);if(!r){std::string path=name;for(auto& c:path)if(c=='\\')c='/';r=catalog.byName("texture/"+path);}if(!r)throw std::runtime_error("visual texture missing: "+name);return r;}
// Texture semantic per draw (VisualRenderer::bind): SF_DEFAULT -> resolved material texture.
std::map<std::string,std::string> textureSemantics(const Draw& d){std::map<std::string,std::string> t{{"REPTextureDirect",d.texture},{"REEnvGlobalEnvironmentMap","texture/env_map.dds"}};for(const auto& req:d.shader->textures)t["REPTexture"+std::to_string(req.slot)]=req.name=="SF_DEFAULT"?d.texture:req.name;return t;}
// extras: semantics outside the base set (bounding box comes per draw), same values on both APIs; count = floats.
struct Extra {std::string semantic;std::array<float,4> value{};};
struct Settings {render::EnvironmentLighting lighting;std::array<float,3> light{};ActorMatrix view=identity,projection=identity,vp=identity;float time=0,delta=0;bool pointDirect=false;std::vector<Extra> extras;};
// Sampler registers of every sampler in the D3D9 shader's CTAB comment block (D3DXSHADER_CONSTANTTABLE /
// D3DXSHADER_CONSTANTINFO layout; RegisterSet 3 = sampler). Avoids linking D3DX directly.
std::map<std::string,UINT> samplerRegisters(const DWORD* code){
 if(!code)throw std::runtime_error("pass has no pixel shader");std::map<std::string,UINT> out;
 for(const DWORD* t=code+1;*t!=0x0000FFFF;){const DWORD op=*t&0xFFFF;
  if(op==0xFFFE){const DWORD length=(*t>>16)&0x7FFF;if(length>=1&&t[1]==0x42415443){const auto* base=reinterpret_cast<const uint8_t*>(t+2);DWORD header[7];std::memcpy(header,base,sizeof header);
    for(DWORD i=0;i<header[3];++i){uint32_t info[5];std::memcpy(info,base+header[4]+i*20,sizeof info);const char* name=reinterpret_cast<const char*>(base+info[0]);
     if((info[1]&0xFFFF)==3)out[name]=info[1]>>16;}
    return out;}
   t+=1+length;continue;}
  throw std::runtime_error("CTAB not found before first instruction");}
 throw std::runtime_error("CTAB not found");
}
UINT samplerRegister(const DWORD* code,const char* wanted){const auto all=samplerRegisters(code);const auto f=all.find(wanted);if(f==all.end())throw std::runtime_error("sampler absent from CTAB");return f->second;}
// Handler of a claimed Texture[k]=(Var) pass state (compile_skin_effects.claim_indexed_stage_states).
bool stageTextureClaim(const std::string& handler,std::string& sampler,std::string& semantic){std::smatch m;static const std::regex form(R"(^df64_actor_stage_texture: sampler (\w+) <- \w+ \((\w+)\);)");if(!std::regex_search(handler,m,form))return false;sampler=m[1];semantic=m[2];return true;}
// ---------------- D3D9 original-source backend ----------------
struct Oracle {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,readback;const ResourceCatalog& catalog;
 render::ShaderSources sources=loadOriginalShaderSources();std::map<std::string,std::unique_ptr<LegacyEffect>> effects;std::map<const StaticMesh*,GpuMesh> meshes;std::map<std::string,GpuTexture> textures;
 explicit Oracle(const ResourceCatalog& c):catalog(c){
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden visual reference",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");
  checked(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"target");checked(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"depth");checked(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"readback");
 }
 ~Oracle(){effects.clear();meshes.clear();textures.clear();target.Reset();depth.Reset();readback.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 std::set<std::string> dumped;
 // Claimed indexed pass states per effect file (lowercase), re-verified against the device after BeginPass.
 std::map<std::string,render::EffectIndexedAssignments> stateChecks;std::map<std::string,std::string> stateEvidence;
 void verifyStageStates(const std::string& effect,const Draw& draw){
  const auto f=stateChecks.find(lower(effect));if(f==stateChecks.end())return;auto* d=device.Get();
  ComPtr<IDirect3DPixelShader9> bound;checked(d->GetPixelShader(&bound),"bound ps");if(!bound)throw std::runtime_error("indexed-state pass has no pixel shader");UINT bytes=0;checked(bound->GetFunction(nullptr,&bytes),"ps size");std::vector<DWORD> function((bytes+3)/4);checked(bound->GetFunction(function.data(),&bytes),"ps fn");
  const auto registers=samplerRegisters(function.data());std::map<UINT,std::string> byRegister;for(const auto& [n,r]:registers)byRegister[r]=n;
  std::ostringstream log;log<<"{\"effect\":\""<<effect<<"\",\"ctab_samplers\":{";bool first=true;for(const auto& [n,r]:registers){log<<(first?"":",")<<"\""<<n<<"\":"<<r;first=false;}log<<"},\"states\":[";first=true;
  for(const auto& s:f->second){const auto key=lower(s.name);std::string observed;
   if(key=="texture"){ComPtr<IDirect3DBaseTexture9> t;checked(d->GetTexture(s.index,&t),"get stage texture");std::string sampler,semantic;
    if(stageTextureClaim(s.handler,sampler,semantic)){const auto at=byRegister.find(s.index);if(at==byRegister.end()||at->second!=sampler)throw std::runtime_error(effect+": claimed sampler "+sampler+" is not at D3D9 s"+std::to_string(s.index));
     const auto semantics=textureSemantics(draw);const auto name=semantics.find(semantic);if(name==semantics.end())throw std::runtime_error("claimed texture semantic unbound");
     if(t.Get()!=texture(name->second))throw std::runtime_error(effect+": D3D9 stage texture differs from the claimed semantic texture");observed=sampler+" s"+std::to_string(s.index)+" = "+semantic+" texture (same object)";}
    else if(s.handler.rfind("df64_actor_stage_null:",0)==0){if(byRegister.count(s.index))throw std::runtime_error(effect+": PS reads the NULL stage");observed=std::string("no PS sampler at s")+std::to_string(s.index)+", device texture "+(t?"non-null":"null");}
    else throw std::runtime_error(effect+": unclaimed Texture state");}
   else if((key=="addressu"||key=="addressv")&&s.handler.rfind("df64_actor_stage_wrap:",0)==0){DWORD v=0;checked(d->GetSamplerState(s.index,key=="addressu"?D3DSAMP_ADDRESSU:D3DSAMP_ADDRESSV,&v),"get address");if(v!=D3DTADDRESS_WRAP)throw std::runtime_error(effect+": D3D9 stage address mode is not WRAP");observed="WRAP"+std::string(byRegister.count(s.index)?" (PS sampler "+byRegister[s.index]+")":" (no PS sampler)");}
   else throw std::runtime_error(effect+": unclaimed indexed state "+s.name);
   log<<(first?"":",")<<"{\"state\":\""<<s.name<<"["<<s.index<<"]="<<s.value<<"\",\"observed\":\""<<observed<<"\"}";first=false;}
  log<<"]}";stateEvidence[lower(effect)]=log.str();}
 // Evidence only: disassemble the D3DX31-compiled stages actually bound by the original effect pass.
 void dumpAssembly(const std::string& effect){if(!dumped.insert(effect).second)return;std::string text;
  ComPtr<IDirect3DVertexShader9> vs;ComPtr<IDirect3DPixelShader9> ps;checked(device->GetVertexShader(&vs),"bound vs");checked(device->GetPixelShader(&ps),"bound ps");
  for(int stage=0;stage<2;++stage){UINT bytes=0;if(stage?ps.Get()==nullptr:vs.Get()==nullptr)continue;if(stage)checked(ps->GetFunction(nullptr,&bytes),"ps size");else checked(vs->GetFunction(nullptr,&bytes),"vs size");std::vector<uint8_t> code(bytes);if(stage)checked(ps->GetFunction(code.data(),&bytes),"ps fn");else checked(vs->GetFunction(code.data(),&bytes),"vs fn");
   dx11::ComPtr<ID3DBlob> asmText;if(SUCCEEDED(D3DDisassemble(code.data(),code.size(),0,nullptr,&asmText)))text.append(static_cast<const char*>(asmText->GetBufferPointer()),asmText->GetBufferSize()-1);else text+="<disassembly failed>";}
  std::ofstream(reports/("skin_d3d9_"+lower(effect)+".asm"))<<text;}
 IDirect3DBaseTexture9* texture(const std::string& name){const auto* r=textureRecord(catalog,name);auto f=textures.find(r->name);if(f==textures.end())f=textures.emplace(r->name,uploadTexture(device.Get(),readTexture(readAsset(root/r->name)))).first;return f->second.base();}
 Bytes render(const std::vector<Draw>& draws,const Settings& s){
  auto* d=device.Get();checked(d->SetRenderTarget(0,target.Get()),"rt");checked(d->SetDepthStencilSurface(depth.Get()),"ds");D3DVIEWPORT9 vp{0,0,size,size,0,1};checked(d->SetViewport(&vp),"vp");
  checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");checked(d->SetRenderState(D3DRS_FOGCOLOR,0),"fog");
  for(DWORD slot=0;slot<8;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"srgbtex");}
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clear9,1,0),"clear");checked(d->BeginScene(),"begin");
  for(const auto& draw:draws){auto& e=effects[draw.shader->name()];if(!e){e=std::make_unique<LegacyEffect>(d,sources,draw.shader->effect(),LegacyCompiler::ExperimentalD3DX31);e->technique(draw.shader->defaultTechnique());}
   auto m=meshes.find(draw.part->mesh.get());if(m==meshes.end())m=meshes.emplace(draw.part->mesh.get(),uploadMesh(d,prepareMesh(*draw.part->mesh))).first;
   checked(d->SetVertexDeclaration(m->second.declaration.Get()),"decl");checked(d->SetStreamSource(0,m->second.vertices.Get(),0,m->second.stride),"vb");checked(d->SetIndices(m->second.indices.Get()),"ib");
   for(const auto& [semantic,name]:textureSemantics(draw))if(e->declares(semantic.c_str()))e->texture(semantic.c_str(),texture(name));
   e->environmentLighting(s.lighting);if(e->declares("REEnvPlanetaryLightDir1"))e->vector3("REEnvPlanetaryLightDir1",s.light);
   if(e->declares("REPWorldMatrix"))e->matrix("REPWorldMatrix",draw.world);if(e->declares("REPViewMatrix"))e->matrix("REPViewMatrix",s.view);if(e->declares("REPProjectionMatrix"))e->matrix("REPProjectionMatrix",s.projection);if(e->declares("REPViewProjectionMatrix"))e->matrix("REPViewProjectionMatrix",s.vp);
   if(e->declares("REPTimeParams"))e->vector("REPTimeParams",{s.time,s.delta,s.time,std::sin(s.time)});
   const auto scalar=[&](const char* n,float v){if(e->declares(n))checked(e->get()->SetFloat(e->get()->GetParameterBySemantic(nullptr,n),v),"scalar");};
   const auto& c=draw.part->materials.at(draw.material);if(e->declares("REPMaterialAmbient"))e->vector("REPMaterialAmbient",c.ambient);if(e->declares("REPMaterialDiffuse"))e->vector("REPMaterialDiffuse",c.diffuse);scalar("REPMaterialPower",c.power);
   const auto& g=draw.part->objectMaterial;if(e->declares("REPGlobalMaterialAmbient"))e->vector("REPGlobalMaterialAmbient",g.ambient);if(e->declares("REPGlobalMaterialDiffuse"))e->vector("REPGlobalMaterialDiffuse",g.diffuse);scalar("REPGlobalMaterialPower",g.power);scalar("REPGUIDUnique",guidUnique(draw.guid));
   const auto any=[&](const std::string& n,const float* v){if(!e->declares(n.c_str()))return;const auto columns=e->parameterInfo(n.c_str()).description.Columns;if(columns==3)e->vector3(n.c_str(),{v[0],v[1],v[2]});else if(columns==4)e->vector(n.c_str(),{v[0],v[1],v[2],v[3]});else throw std::runtime_error("extra semantic shape: "+n);};
   const std::array<float,4> boxLo{draw.boxMin[0],draw.boxMin[1],draw.boxMin[2],1},boxHi{draw.boxMax[0],draw.boxMax[1],draw.boxMax[2],1};
   for(const auto& x:s.extras)any(x.semantic,x.value.data());any("REBBoundingBoxMin",boxLo.data());any("REBBoundingBoxMax",boxHi.data());
   if(draw.skinned)e->skinPalette(draw.palette);
   UINT passes=0;checked(e->get()->Begin(&passes,0),"fx begin");if(passes!=1)throw std::runtime_error("multi-pass actor effect not covered");checked(e->get()->BeginPass(0),"fx pass");dumpAssembly(draw.shader->effect());verifyStageStates(draw.shader->effect(),draw);
   if(s.pointDirect){// Distinct direct-texture sampler: find the PS register D3DX assigned to LinearSampler_2.
    ComPtr<IDirect3DPixelShader9> bound;checked(d->GetPixelShader(&bound),"bound pixel shader");if(!bound)throw std::runtime_error("pass has no pixel shader");UINT bytes=0;checked(bound->GetFunction(nullptr,&bytes),"ps size");std::vector<DWORD> function((bytes+3)/4);checked(bound->GetFunction(function.data(),&bytes),"ps function");
    const auto index=samplerRegister(function.data(),"LinearSampler_2");
    checked(d->SetSamplerState(index,D3DSAMP_MINFILTER,D3DTEXF_POINT),"pmin");checked(d->SetSamplerState(index,D3DSAMP_MAGFILTER,D3DTEXF_POINT),"pmag");checked(d->SetSamplerState(index,D3DSAMP_MIPFILTER,D3DTEXF_POINT),"pmip");}
   checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,draw.range[2],draw.range[3],draw.range[0]*3,draw.range[1]),"draw");checked(e->get()->EndPass(),"end pass");checked(e->get()->End(),"fx end");
  }
  checked(d->EndScene(),"end");checked(d->GetRenderTargetData(target.Get(),readback.Get()),"pixels");D3DLOCKED_RECT lock{};checked(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock");Bytes out(size*size*4);for(size_t y=0;y<size;++y)std::memcpy(out.data()+y*size*4,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,size*4);checked(readback->UnlockRect(),"unlock");
  checked(d->SetStreamSource(0,nullptr,0,0),"release");checked(d->SetIndices(nullptr),"release");return out;
 }
};
// ---------------- DX11 backend ----------------
struct Program {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::map<std::string,std::string> samplerSemantic;std::string signature;
 std::set<std::string> used;std::set<std::string> defaulted;UINT weightMask=0,indexMask=0;};
// USED cbuffer variables of both stages -> authored semantic (variables without one keep their reflected default).
void reflectUsage(Program& p,const std::vector<uint8_t>& code,bool vertex){
 dx11::ComPtr<ID3D11ShaderReflection> r;checked(D3DReflect(code.data(),code.size(),IID_ID3D11ShaderReflection,reinterpret_cast<void**>(r.GetAddressOf())),"reflect stage");D3D11_SHADER_DESC desc{};checked(r->GetDesc(&desc),"reflect desc");
 for(UINT b=0;b<desc.ConstantBuffers;++b){auto* cb=r->GetConstantBufferByIndex(b);D3D11_SHADER_BUFFER_DESC bd{};checked(cb->GetDesc(&bd),"cb desc");
  for(UINT v=0;v<bd.Variables;++v){D3D11_SHADER_VARIABLE_DESC vd{};checked(cb->GetVariableByIndex(v)->GetDesc(&vd),"var desc");if(!(vd.uFlags&D3D_SVF_USED))continue;const auto s=p.data.uniforms.find(vd.Name);if(s!=p.data.uniforms.end())p.used.insert(s->second);else p.defaulted.insert(vd.Name);}}
 if(vertex)for(UINT i=0;i<desc.InputParameters;++i){D3D11_SIGNATURE_PARAMETER_DESC pd{};checked(r->GetInputParameterDesc(i,&pd),"input desc");const std::string n=lower(pd.SemanticName);if(n=="blendweight")p.weightMask|=pd.ReadWriteMask;if(n=="blendindices")p.indexMask|=pd.ReadWriteMask;}
}
// Semantics this harness sets identically on both APIs (extras + bounding box added per Settings/draw).
const std::set<std::string> baseSemantics{"REEnvAtmosphereAmbient","REEnvPlanetaryLightColor1","REEnvStandardFogParams","REEnvStandardFogColor","REEnvPlanetaryLightDir1","REPWorldMatrix","REPViewMatrix","REPProjectionMatrix","REPViewProjectionMatrix","REPTimeParams","REPMaterialAmbient","REPMaterialDiffuse","REPMaterialPower","REPGlobalMaterialAmbient","REPGlobalMaterialDiffuse","REPGlobalMaterialPower","REPGUIDUnique","REAnimWorldMatrixArray","REBBoundingBoxMin","REBBoundingBoxMax"};
// Reflected SM5 resource name (= original sampler name) -> texture variable -> semantic, from the
// preprocessed original source; both <Tex> and (Tex) forms.
std::map<std::string,std::string> samplerSemantics(const std::string& source){
 std::map<std::string,std::string> textureSemantic,out;const std::regex tex(R"(\btexture\s+(\w+)\s*:\s*(\w+)\s*;)"),smp(R"(\bsampler\w*\s+(\w+)\s*=\s*sampler_state\s*\{([^}]*)\})"),bind(R"(\btexture\s*=\s*[<(]\s*(\w+)\s*[>)])",std::regex::icase);
 for(std::sregex_iterator i(source.begin(),source.end(),tex),e;i!=e;++i)textureSemantic[(*i)[1]]=(*i)[2];
 for(std::sregex_iterator i(source.begin(),source.end(),smp),e;i!=e;++i){const std::string body=(*i)[2];std::smatch m;if(std::regex_search(body,m,bind)){const auto f=textureSemantic.find(m[1]);if(f!=textureSemantic.end())out[(*i)[1]]=f->second;}}
 return out;
}
struct Modern {
 dx11::Device gpu;const ResourceCatalog& catalog;std::map<std::string,Program> programs;std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> textures;dx11::ComPtr<ID3D11SamplerState> linear,point;dx11::ComPtr<ID3D11DepthStencilView> depth;
 // Mesh buffers are shared per StaticMesh; input layouts are cached per (mesh, VS input signature).
 std::map<const StaticMesh*,dx11::OriginalMesh> meshes;std::map<std::pair<const StaticMesh*,std::string>,dx11::ComPtr<ID3D11InputLayout>> layouts;size_t layoutCount=0;
 Modern(bool warp,const ResourceCatalog& c):gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware),catalog(c){gpu.resize(size,size);
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&linear),"linear");sd.Filter=D3D11_FILTER_MIN_MAG_MIP_POINT;checked(gpu.device()->CreateSamplerState(&sd,&point),"point");
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");}
 ID3D11ShaderResourceView* texture(const std::string& name){const auto* r=textureRecord(catalog,name);auto f=textures.find(r->name);if(f==textures.end())f=textures.emplace(r->name,dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(root/r->name))))).first;return f->second.Get();}
 Program& program(const ShaderDefinition& shader){auto& p=programs[shader.name()];if(p.program)return p;
  const auto effect=shader.effect();const auto base=std::filesystem::path(effect).stem();const auto dir=packs/base;p.data=render::readEffectData(readAsset(dir/L"effect.dfe"));if(shader.defaultTechnique()!=0)throw std::runtime_error("DX11 pack: only technique0 compiled");
  const auto& pass=p.data.pass(0,0);std::vector<dx11::SemanticName> names;for(const auto& v:p.data.uniforms)names.push_back({v.first,v.second});
  p.program=std::make_unique<dx11::OriginalProgram>(gpu,p.data.programs[pass.vertex].bytecode,p.data.programs[pass.pixel].bytecode,names);p.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectPassState(pass,render::EffectState{}));
  {const auto& vs=p.data.programs[pass.vertex].bytecode;dx11::ComPtr<ID3DBlob> blob;checked(D3DGetInputSignatureBlob(vs.data(),vs.size(),&blob),"VS input signature");p.signature.assign(static_cast<const char*>(blob->GetBufferPointer()),blob->GetBufferSize());}
  const auto src=readAsset(dir/L"1_wrapped.hlsl");p.samplerSemantic=samplerSemantics(std::string(src.begin(),src.end()));
  for(const auto& s:pass.indexed){std::string sampler,semantic;if(stageTextureClaim(s.handler,sampler,semantic)){if(p.samplerSemantic.count(sampler))throw std::runtime_error("claimed stage sampler already bound by sampler_state");p.samplerSemantic[sampler]=semantic;}}
  reflectUsage(p,p.data.programs[pass.vertex].bytecode,true);reflectUsage(p,p.data.programs[pass.pixel].bytecode,false);return p;}
 Bytes render(const std::vector<Draw>& draws,const Settings& s){
  auto* c=gpu.context();gpu.clear({0x10/255.f,0x20/255.f,0x30/255.f,1});c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);ID3D11RenderTargetView* rtv=gpu.target();c->OMSetRenderTargets(1,&rtv,depth.Get());D3D11_VIEWPORT v{0,0,float(size),float(size),0,1};c->RSSetViewports(1,&v);
  const auto modernVp=render::legacySampleGrid(s.vp,size,size);
  for(const auto& draw:draws){auto& p=program(*draw.shader);auto& prog=*p.program;const auto& pass=p.data.pass(0,0);
   const auto* key=draw.part->mesh.get();auto m=meshes.find(key);if(m==meshes.end())m=meshes.emplace(key,dx11::uploadOriginalMeshBuffers(gpu,prepareMesh(*key))).first;
   auto& layout=layouts[{key,p.signature}];if(!layout){layout=dx11::originalInputLayout(gpu,prepareMesh(*key),p.data.programs[pass.vertex].bytecode);++layoutCount;}
   const auto semantics=textureSemantics(draw);
   for(const auto& [sampler,semantic]:p.samplerSemantic){const auto t=semantics.find(semantic);if(t==semantics.end())continue;prog.texture(sampler,texture(t->second));prog.sampler(sampler,(s.pointDirect&&semantic=="REPTextureDirect")?point.Get():linear.Get());}
   prog.floats("REEnvAtmosphereAmbient",s.lighting.ambient.data(),4);prog.floats("REEnvPlanetaryLightColor1",s.lighting.planetaryColor.data(),4);prog.floats("REEnvStandardFogParams",s.lighting.fogParams.data(),4);prog.floats("REEnvStandardFogColor",s.lighting.fogColor.data(),4);prog.floats("REEnvPlanetaryLightDir1",s.light.data(),3);
   // Pixel-grid conversion is a clip-space column operation, so view*grid(projection) == grid(view*projection).
   prog.matrix("REPWorldMatrix",draw.world);prog.matrix("REPViewMatrix",s.view);prog.matrix("REPProjectionMatrix",render::legacySampleGrid(s.projection,size,size));prog.matrix("REPViewProjectionMatrix",modernVp);
   {const auto any=[&](const std::string& n,const float* v){const auto sh=prog.shape(n);if(sh.found){if(sh.matrix||sh.elements||sh.rows!=1)throw std::runtime_error("extra semantic shape: "+n);prog.floats(n,v,sh.columns);}};
    const float lo[4]{draw.boxMin[0],draw.boxMin[1],draw.boxMin[2],1},hi[4]{draw.boxMax[0],draw.boxMax[1],draw.boxMax[2],1};for(const auto& x:s.extras)any(x.semantic,x.value.data());any("REBBoundingBoxMin",lo);any("REBBoundingBoxMax",hi);
    for(const auto& u:p.used){bool given=baseSemantics.count(u)>0;for(const auto& x:s.extras)given|=x.semantic==u;if(!given)throw std::runtime_error(draw.shader->effect()+": USED semantic not provided on both APIs: "+u);}}
   if(draw.part->mesh->skinInfo[0]==3&&(p.weightMask!=1||((p.indexMask&1)+((p.indexMask>>1)&1)+((p.indexMask>>2)&1)+((p.indexMask>>3)&1))!=2))throw std::runtime_error("3-influence mesh drawn by a VS that reads more than BLENDWEIGHT.x / two indices");
   const float time[4]{s.time,s.delta,s.time,std::sin(s.time)};prog.floats("REPTimeParams",time,4);
   const auto& col=draw.part->materials.at(draw.material);prog.floats("REPMaterialAmbient",col.ambient.data(),4);prog.floats("REPMaterialDiffuse",col.diffuse.data(),4);prog.floats("REPMaterialPower",&col.power,1);
   const auto& g=draw.part->objectMaterial;prog.floats("REPGlobalMaterialAmbient",g.ambient.data(),4);prog.floats("REPGlobalMaterialDiffuse",g.diffuse.data(),4);prog.floats("REPGlobalMaterialPower",&g.power,1);const float unique=guidUnique(draw.guid);prog.floats("REPGUIDUnique",&unique,1);
   if(draw.skinned&&!prog.matrixArray("REAnimWorldMatrixArray",draw.palette))throw std::runtime_error("DX11 palette semantic absent");
   p.state->bind(c,&prog,{0,0,0,0});prog.bind(c);if(uint64_t(draw.range[0]+draw.range[1])*3>draw.part->mesh->indexCount||!draw.range[1])throw std::runtime_error("authored subset range outside index buffer: faces "+std::to_string(draw.range[0])+"+"+std::to_string(draw.range[1])+" indices "+std::to_string(draw.part->mesh->indexCount)+" material "+std::to_string(draw.material));m->second.draw(c,draw.range[0]*3,draw.range[1]*3,layout.Get());
  }
  return gpu.readbackBgra();
 }
};
struct Metrics {size_t covered9=0,covered11=0,xorCoverage=0,overOne=0;unsigned maximum=0;double mean=0;};
Metrics compare(const Bytes& a,const Bytes& b){Metrics m;uint64_t total=0;const uint8_t bg[4]={0x30,0x20,0x10,0xff};
 for(size_t p=0;p<size_t(size)*size;++p){bool c9=false,c11=false;for(size_t k=0;k<4;++k){c9|=a[p*4+k]!=bg[k];c11|=b[p*4+k]!=bg[k];const unsigned d=static_cast<unsigned>(std::abs(int(a[p*4+k])-int(b[p*4+k])));total+=d;m.maximum=std::max(m.maximum,d);m.overOne+=d>1;}m.covered9+=c9;m.covered11+=c11;m.xorCoverage+=c9!=c11;}
 m.mean=double(total)/double(a.size());return m;}
void write(const std::filesystem::path& path,const Bytes& bytes){std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(bytes.data()),static_cast<std::streamsize>(bytes.size()));if(!out)throw std::runtime_error("report write");}
ActorMatrix fitView(const std::vector<Draw>& draws){std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};for(const auto& d:draws)bounds(d,low,high);
 const float extent=std::max(high[0]-low[0],high[1]-low[1])*1.08f;if(!(extent>0)||!(high[2]>low[2]))throw std::runtime_error("degenerate bounds");
 ActorMatrix v{};v[0]=v[5]=1.7f/extent;v[10]=.8f/(high[2]-low[2]);v[12]=-(low[0]+high[0])*.5f*v[0];v[13]=-(low[1]+high[1])*.5f*v[5];v[14]=.1f-low[2]*v[10];v[15]=1;return v;}
// ---------------- inventory (independent claim verification) ----------------
int inventory(){
 std::map<std::string,size_t> layouts;std::map<uint32_t,std::vector<std::string>> influences;size_t meshes=0,failures=0;
 for(const auto& entry:std::filesystem::directory_iterator(root/L"mesh/sfa")){if(lower(entry.path().extension().string())!=".sfam")continue;++meshes;
  try{const auto mesh=readStaticMesh(readAsset(entry.path()));std::ostringstream sig;sig<<"stride"<<mesh.stride<<(mesh.animated?" animated":" rigid");for(const auto& e:mesh.declaration){if(e.stream==255)break;sig<<" ["<<e.offset<<" t"<<int(e.type)<<" u"<<int(e.usage)<<"."<<int(e.usageIndex)<<"]";}++layouts[sig.str()];influences[mesh.skinInfo[0]].push_back(entry.path().filename().string());}
  catch(const std::exception& e){++failures;std::cout<<"read failure "<<entry.path().filename().string()<<": "<<e.what()<<"\n";}}
 std::cout<<"sfam files "<<meshes<<", read failures "<<failures<<"\n";for(const auto& [k,n]:layouts)std::cout<<"layout x"<<n<<": "<<k<<"\n";
 for(const auto& [k,v]:influences){std::cout<<"skinInfo[0]="<<k<<": "<<v.size();if(v.size()<5)for(const auto& n:v)std::cout<<" "<<n;std::cout<<"\n";}
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
 size_t found=0,enabled=0;std::map<std::string,size_t> effects;
 for(const auto& entry:std::filesystem::recursive_directory_iterator(root/L"xml")){if(lower(entry.path().extension().string())!=".xml")continue;auto rel=std::filesystem::relative(entry.path(),root).generic_string();const auto* d=definitions.find(rel);if(!d)continue;++found;if(!d->globalEnabled)continue;++enabled;
  std::string name=d->globalShader;const auto* s=shaders.find(name);if(!s){name=ResourceCatalog::normalizeName(name);for(const char* p:{"xml/","shader/","shaders/"})if(name.rfind(p,0)==0)name.erase(0,std::strlen(p));s=shaders.find(name);}++effects[s?lower(s->effect()):"<unresolved "+d->globalShader+">"];}
 std::cout<<"actor definitions "<<definitions.size()<<", matched on disk "<<found<<", globally enabled "<<enabled<<"\n";std::vector<std::pair<size_t,std::string>> sorted;for(const auto& [k,n]:effects)sorted.push_back({n,k});std::sort(sorted.rbegin(),sorted.rend());for(const auto& [n,k]:sorted)std::cout<<"  "<<k<<" "<<n<<"\n";
 return 0;
}
// ---------------- --effects: remaining actor/equipment effects (reports/actor_effect_inventory.json) ----------------
// Authored equipment XML (xml/waw): Normal mesh, GlobalShader flag+name, SubsetShaders ShaderN (slot N = D3DX
// attribute, selector 1 = authoredSubsetShader), DefaultTextures SubsetN Texture0.
struct EquipmentXml {std::string mesh,global;bool globalEnabled=false;std::map<uint32_t,std::string> subsetShaders,textures;};
EquipmentXml equipmentXml(const std::string& file){
 std::filesystem::path found;for(const auto& e:std::filesystem::recursive_directory_iterator(root/L"xml/waw"))if(lower(e.path().filename().string())==lower(file)){found=e.path();break;}
 if(found.empty())throw std::runtime_error("equipment XML absent: "+file);const auto bytes=readAsset(found);std::string x(bytes.begin(),bytes.end());EquipmentXml out;std::smatch m;
 if(!std::regex_search(x,m,std::regex(R"re(<FileName>[\s\S]*?<Normal>\s*<SFBool[^>]*>\s*<SFString\s+Value="([^"]+)")re")))throw std::runtime_error("equipment mesh absent");out.mesh=m[1];
 const auto shadersAt=x.find("<Shaders>");const auto normal=x.find("<Normal>",shadersAt),end=x.find("</Normal>",normal);if(shadersAt==std::string::npos||normal==std::string::npos||end==std::string::npos)throw std::runtime_error("equipment shader block absent");const std::string block=x.substr(normal,end-normal);
 if(!std::regex_search(block,m,std::regex(R"re(<GlobalShader>\s*<SFBool\s+Value="(\w+)"\s*/>\s*<SFString\s+Value="([^"]*)")re")))throw std::runtime_error("equipment global shader absent");out.globalEnabled=lower(m[1])=="true";out.global=m[2];
 const std::regex sub(R"re(<Shader(\d+)>\s*<SFString\s+Value="([^"]*)"\s*/>\s*<SFInteger\s+Value="(\d+)")re");for(std::sregex_iterator i(block.begin(),block.end(),sub),e;i!=e;++i){if((*i)[3]!="1")throw std::runtime_error("unimplemented authored shader selector mode");out.subsetShaders[std::stoul((*i)[1])]=(*i)[2];}
 const auto tex=x.find("<DefaultTextures>",shadersAt);if(tex!=std::string::npos){const std::string t=x.substr(tex,x.find("</DefaultTextures>",tex)-tex);const std::regex one(R"re(<Subset(\d+)>\s*<Texture0>\s*<SFString\s+Value="([^"]*)")re");for(std::sregex_iterator i(t.begin(),t.end(),one),e;i!=e;++i)if(!std::string((*i)[2]).empty())out.textures[std::stoul((*i)[1])]=(*i)[2];}
 return out;
}
ActorMatrix rotation(float x,float y){const ActorPlacement a{{0,0,0},{std::sin(x*.5f),0,0,std::cos(x*.5f)}},b{{0,0,0},{0,std::sin(y*.5f),0,std::cos(y*.5f)}};return actorMultiply(actorPlacementMatrix(a),actorPlacementMatrix(b));}
int effects(bool warp){
 const std::string tag=warp?"warp":"hardware";
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 std::vector<std::shared_ptr<const StaticMesh>> keepAlive;ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);std::map<std::string,std::shared_ptr<const StaticMesh>> meshCache;
 const auto loadMesh=[&](const std::string& path){auto& m=meshCache[path];if(!m)m=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(root/path)));return m;};
 const auto meshPath=[&](const std::string& file){for(const char* dir:{"mesh/sfm/","mesh/","mesh/sfa/"})if(std::filesystem::exists(root/(std::string(dir)+file)))return std::string(dir)+file;throw std::runtime_error("equipment mesh file absent: "+file);};
 Oracle oracle(catalog);Modern modern(warp,catalog);
 // Claimed indexed pass states, re-verified on the D3D9 device per draw (compile_skin_effects INDEXED_STAGE_EFFECTS).
 for(const char* e:{"animationfurskin","animationalphaglowalternative"}){const auto data=render::readEffectData(readAsset(packs/e/L"effect.dfe"));oracle.stateChecks[std::string(e)+".teq"]=data.pass(0,0).indexed;}
 render::EnvironmentLighting lighting;lighting.ambient={.35f,.3f,.25f,1};lighting.planetaryColor={.7f,.6f,.5f,1};const std::array<float,3> light{.36f,-.8f,.48f};
 // Semantics only some equipment effects use (weapon lightning / swing / crystal / hair): fixed, nonzero, same on both APIs.
 const std::vector<Extra> extras{{"REPEyePos",{0,0,-4,0}},{"REPLerpPositionDirection",{0,1,0,0}},{"REEnvWindDirection",{1,0,0,0}},{"REEnvWindDirectionObjectSpace",{1,0,0,0}},{"REEnvWindParams",{.5f,1,.25f,0}}};
 std::ostringstream json;json<<"{\"device\":\""<<tag<<"\",\"adapter\":\""<<modern.gpu.adapterName()<<"\",\"cases\":[";bool firstCase=true,fail=false;uint64_t nextGuid=500;
 // Hardware gates (RTX3090 measured baselines, see report); WARP is report-only. Default: coverage XOR 0, max<=1, above1==0.
 // Non-default gates are all effects that sample the environment cube (REEnvGlobalEnvironmentMap): residuals sit on cube texels,
 // like the proven goblin animationalphametal case (max14/above1<=268); bounds = measured max + margin, above1 ~2x measured.
 struct Gate {unsigned maximum=1;size_t above=0;};
 const std::map<std::string,Gate> gates{{"alphaglowmetal_shadow_knight",{40,4800}},{"dawnstaff_on_ork_m",{5,60}},{"shield_animated_alphametal_ccw_cw",{7,60}},
  {"sword1_axe_alfar",{18,200}},{"alphaglowmetal_emberfest_axe",{16,240}},{"armoursharp_dagger_ork",{6,40}},{"meshexplotion_grenade",{22,1200}},
  {"meshexplotion_slow_bow_fire",{50,400}},{"weaponlightning_sithras_fire",{34,800}},{"weaponlightning_16f_sithras_acid",{6,100}},{"weaponswing_whip",{8,1600}},
  {"crystal_highlight_ice_sword",{14,500}}};
 // Rejected but still measured (report-only): hairshader ps_1_1 literals c2.w=5 / c3.w=1.25 are not the admitted c0=2 decode.
 const std::set<std::string> reportOnly{"hairshader_hum_f"};
 struct Case {std::string name,source;bool actor;};
 const std::vector<Case> cases{
  {"elemental_air","xml/animations/air_elemental.xml",true},{"alphaglowmetal_shadow_knight","xml/animations/shadow_knight.xml",true},
  {"furskin_dwarf_m_dragon_torso","xml/animations/dwarf_m_dragon_armour_torso.xml",true},{"alphaglowalternative_fire_giant","xml/animations/fire_giant.xml",true},
  {"dire_zombie_3influence","xml/animations/dire_zombie.xml",true},{"dawnstaff_on_ork_m","waw_staff_dawnstaff_01.xml",true},
  {"shield_animated_alphametal_ccw_cw","waw_shield_animated_01.xml",false},{"sword1_axe_alfar","waw_axe_2handed_advanced_alfar_01.xml",false},
  {"alphaglowmetal_emberfest_axe","emberfest_1h_axe_01.xml",false},{"armoursharp_dagger_ork","waw_dagger_intermediate_ork_01.xml",false},
  {"defaultshader_a_mask","festival_mask_human_m_01.xml",false},{"eyeshader_hum_eye","hum_u_eye_l_01.xml",false},{"hairshader_hum_f","hum_f_hair01.xml",false},
  {"meshexplotion_grenade","emberfest_grenade_01.xml",false},{"meshexplotion_slow_bow_fire","waw_bow_elemental_fire_01.xml",false},
  {"textureanim_4f_pumpkin","waw_pumpkin_01.xml",false},{"weaponlightning_sithras_fire","waw_sithras_fire_01.xml",false},
  {"weaponlightning_16f_sithras_acid","waw_sithras_acid_01.xml",false},{"weaponswing_whip","waw_whip_spike_01.xml",false},
  {"crystal_highlight_ice_sword","waw_sword_2handed_element_ice_01.xml",false},{"propshadertransparent_arrow","waw_arrow_01.xml",false}};
 // lavashadersoft (waw_signature_dwarf_01 subset) rejected: its shader XML requires nrand.bmp, which ships only as BMP (no DDS);
 // the original non-DDS load path is unverified and readTexture decodes DDS only.
 const auto equipmentPart=[&](const EquipmentXml& x){auto p=makePart(loadMesh(meshPath(x.mesh)),x.global,x.globalEnabled);
  for(uint32_t m=0;m<p.mesh->materials.size();++m){const auto attribute=meshSubsetRange(*p.mesh,m).attribute;if(!x.globalEnabled){const auto s=x.subsetShaders.find(attribute);if(s==x.subsetShaders.end()||s->second.empty())throw std::runtime_error("equipment subset shader absent");p.materialShaders[m]=s->second;}
   if(const auto t=x.textures.find(attribute);t!=x.textures.end())p.textures[m]=t->second;}
  return p;};
 for(const auto& c:cases){
  std::vector<Object> base;Object actor,weapon;BoneAttachment attach;bool hasWeapon=false;const uint64_t guid=++nextGuid;std::ostringstream notes;ActorReferencePose reference;bool three=false;
  const std::string definitionName=c.name=="dawnstaff_on_ork_m"?"xml/animations/ork_m.xml":c.source;
  if(c.actor){const auto* definition=definitions.find(definitionName);if(!definition)throw std::runtime_error("definition absent "+definitionName);
   {bool spawned=false;for(const char* clip:{"neutral_run_forward","attackmode_2handed_run_forward","neutral_idle","attackmode_idle"}){try{spawner.spawn(spawner.locateClip(guid,definitionName,clip));spawned=true;break;}catch(const std::runtime_error&){}}if(!spawned)spawner.spawn(spawner.firstClip(guid,definitionName));}
   actor.guid=guid;actor.animated=true;for(const auto& m:actors.parts(guid))actor.parts.push_back(makePart(m,definition->globalShader,definition->globalEnabled));
   reference=buildActorReferencePose(actors.mesh(guid)->bones);actor.reference=&reference;actor.world=actorPlacementMatrix({{0,0,0},{0,1,0,0}});
   notes<<"\"clip\":\""<<animationName(actors.clip(guid)->header)<<"\",\"global_shader\":\""<<definition->globalShader<<"\",";
   for(const auto& part:actor.parts)if(part.mesh->skinInfo[0]==3){three=true;
    // Evidence: what the third influence would have contributed, which the original 2-weight VS ignores.
    const auto& mesh=*part.mesh;size_t thirdIndexDiffers=0,w1Nonzero=0;float w1Max=0,sumMin=1e9f,sumMax=-1e9f;
    for(size_t v=0;v<mesh.positions.size();++v){const auto* d=mesh.vertexBytes.data()+v*mesh.stride;float w[3];std::memcpy(w,d+12,12);if(w[1]>0){++w1Nonzero;w1Max=std::max(w1Max,w[1]);}thirdIndexDiffers+=d[26]!=d[24]&&d[26]!=d[25];sumMin=std::min(sumMin,w[0]+w[1]);sumMax=std::max(sumMax,w[0]+w[1]);}
    std::cout<<"dire_zombie: vertices "<<mesh.positions.size()<<", stored w1>0 on "<<w1Nonzero<<" (max "<<w1Max<<"), index2 distinct on "<<thirdIndexDiffers<<", w0+w1 in ["<<sumMin<<","<<sumMax<<"]\n";
    notes<<"\"three_influence\":{\"vertices\":"<<mesh.positions.size()<<",\"w1_nonzero\":"<<w1Nonzero<<",\"w1_max\":"<<w1Max<<",\"index2_distinct\":"<<thirdIndexDiffers<<",\"w0_plus_w1_min\":"<<sumMin<<",\"w0_plus_w1_max\":"<<sumMax<<"},";}
   if(c.name=="dawnstaff_on_ork_m"){weapon.parts.push_back(equipmentPart(equipmentXml(c.source)));weapon.guid=++nextGuid;const auto& bones=actors.mesh(guid)->bones;size_t hand=bones.size();
    for(size_t i=0;i<bones.size();++i){const auto n=lower(animationName(bones[i].nameBytes,64));if(n.size()>=8&&n.compare(n.size()-8,8,"rarmpalm")==0){hand=i;break;}}if(hand==bones.size())throw std::runtime_error("right hand bone absent");attach.bone=hand;hasWeapon=true;
    notes<<"\"attachment\":{\"xml\":\""<<c.source<<"\",\"bone\":\""<<animationName(bones[hand].nameBytes,64)<<"\"},";}}
  else{weapon.parts.push_back(equipmentPart(equipmentXml(c.source)));weapon.guid=guid;notes<<"\"xml\":\""<<c.source<<"\",";}
  json<<(firstCase?"":",")<<"{\"case\":\""<<c.name<<"\",\"source\":\""<<c.source<<"\","<<notes.str()<<"\"frames\":[";firstCase=false;ActorMatrix view{};
  for(size_t frame=0;frame<2;++frame){
   std::vector<Object> objects;
   if(c.actor){if(frame)actors.advance(guid,.2);actor.pose=actors.pose(guid);objects.push_back(actor);if(hasWeapon){weapon.world=attachmentWorld(actor.pose,actor.world,attach);objects.push_back(weapon);}}
   else{weapon.world=rotation(1.5707963f,frame?.5236f:0.f);objects.push_back(weapon);}
   const auto draws=buildDraws(objects,shaders,three);if(frame==0)view=fitView(draws);
   Settings s;s.lighting=lighting;s.light=light;s.vp=view;s.projection=view;s.time=.35f+static_cast<float>(frame)*.2f;s.delta=frame?.2f:0;s.extras=extras;  // view identity: vp == projection
   for(const auto& o:objects)for(const auto& part:o.parts)keepAlive.push_back(part.mesh);
   const auto expected=oracle.render(draws,s);const auto pixels=modern.render(draws,s);const auto m=compare(expected,pixels);if(m.covered9<1000||m.covered11<1000){std::cerr<<"COVERAGE "<<c.name<<" f"<<frame<<std::endl;fail=true;}
   const auto g=gates.count(c.name)?gates.at(c.name):Gate{};
   if(!warp&&!reportOnly.count(c.name)&&(m.xorCoverage!=0||m.maximum>g.maximum||m.overOne>g.above)){std::cerr<<"GATE "<<c.name<<" f"<<frame<<" exceeded (max<="<<g.maximum<<", above1<="<<g.above<<")"<<std::endl;fail=true;}
   const auto prefix="skin_effects_"+c.name+"_f"+std::to_string(frame);write(reports/(prefix+"_d3d9_"+tag+".bgra"),expected);write(reports/(prefix+"_dx11_"+tag+".bgra"),pixels);
   std::set<std::string> effectNames;for(const auto& d:draws)effectNames.insert(lower(d.shader->effect()));std::string effectList;for(const auto& e:effectNames)effectList+=(effectList.empty()?"":"+")+e;
   // Per-effect attribution for multi-effect fixtures: the same draws filtered to one effect, rendered on both APIs.
   std::ostringstream split;if(effectNames.size()>1)for(const auto& e:effectNames){std::vector<Draw> only;for(const auto& d:draws)if(lower(d.shader->effect())==e)only.push_back(d);const auto a=compare(oracle.render(only,s),modern.render(only,s));
    std::cout<<"   ["<<e<<"] xor "<<a.xorCoverage<<", max "<<a.maximum<<", above1 "<<a.overOne<<"\n";split<<(split.tellp()>0?",":"")<<"{\"effect\":\""<<e<<"\",\"coverage_xor\":"<<a.xorCoverage<<",\"maximum_difference\":"<<a.maximum<<",\"above_one\":"<<a.overOne<<"}";}
   std::cout<<c.name<<" f"<<frame<<" draws "<<draws.size()<<" ("<<effectList<<"): covered d3d9 "<<m.covered9<<" dx11 "<<m.covered11<<" xor "<<m.xorCoverage<<", mean "<<m.mean<<", max "<<m.maximum<<", above1 "<<m.overOne<<"\n";
   json<<(frame?",":"")<<"{\"frame\":"<<frame<<",\"draws\":"<<draws.size()<<",\"effects\":\""<<effectList<<"\",\"covered_d3d9\":"<<m.covered9<<",\"covered_dx11\":"<<m.covered11<<",\"coverage_xor\":"<<m.xorCoverage<<",\"mean_difference\":"<<m.mean<<",\"maximum_difference\":"<<m.maximum<<",\"above_one\":"<<m.overOne<<",\"per_effect\":["<<split.str()<<"]}";
  }
  json<<"]}";if(c.actor)actors.remove(guid);
 }
 json<<"],\"programs\":{";bool first=true;for(const auto& [name,p]:modern.programs){json<<(first?"":",")<<"\""<<name<<"\":{\"blendweight_read_mask\":"<<p.weightMask<<",\"blendindices_read_mask\":"<<p.indexMask<<",\"defaulted_uniforms\":[";bool f2=true;for(const auto& d:p.defaulted){json<<(f2?"":",")<<"\""<<d<<"\"";f2=false;}json<<"]}";first=false;}
 json<<"},\"indexed_state_evidence\":[";first=true;for(const auto& [k,v]:oracle.stateEvidence){json<<(first?"":",")<<v;first=false;}json<<"]}\n";
 {std::ofstream out(reports/("skin_effects_"+tag+".json"));out<<json.str();}
 for(const auto& [k,v]:oracle.stateEvidence)std::cout<<"indexed-state evidence "<<v<<"\n";
 if(fail)throw std::runtime_error("an effects case failed coverage or its hardware gate");
 std::cout<<"DONE effects "<<modern.gpu.adapterName()<<" ("<<tag<<"); measurements, not a parity claim\n";return 0;
}
}
int main(int argc,char** argv){try{
 if(argc>1&&std::string(argv[1])=="--inventory")return inventory();
 if(argc>1&&std::string(argv[1])=="--effects")return effects(argc>2&&std::string(argv[2])=="--warp");
 if(argc>2&&std::string(argv[1])=="--clips"){const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const auto* d=definitions.find(argv[2]);if(!d)throw std::runtime_error("definition absent");
  for(const auto& set:d->animations){const auto a=readAnimation(readAsset(root/set.resolved));for(const auto& clip:a.clips)std::cout<<set.resolved<<" "<<animationName(clip.header)<<" tracks "<<clip.tracks.size()<<"\n";}return 0;}
 if(argc>2&&std::string(argv[1])=="--bones"){for(const auto& entry:std::filesystem::directory_iterator(root/L"mesh/sfa")){const auto file=entry.path().filename().string();if(lower(entry.path().extension().string())!=".sfam"||file.rfind(argv[2],0)!=0)continue;const auto mesh=readStaticMesh(readAsset(entry.path()));std::cout<<file<<" bones "<<mesh.bones.size()<<" materials "<<mesh.materials.size()<<"\n";}return 0;}
 const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string tag=warp?"warp":"hardware";
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 std::vector<std::shared_ptr<const StaticMesh>> keepAlive;Bytes bloodFree;ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);std::map<std::string,std::shared_ptr<const StaticMesh>> meshCache;
 const auto loadMesh=[&](const std::string& path){auto& m=meshCache[path];if(!m)m=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(root/path)));return m;};
 Oracle oracle(catalog);Modern modern(warp,catalog);
 std::ostringstream json;json<<"{\"device\":\""<<tag<<"\",\"adapter\":\""<<modern.gpu.adapterName()<<"\",\"cases\":[";bool firstCase=true,fail=false;
 render::EnvironmentLighting lighting;lighting.ambient={.35f,.3f,.25f,1};lighting.planetaryColor={.7f,.6f,.5f,1};const std::array<float,3> light{.36f,-.8f,.48f};
 const ActorPlacement placement{{0,0,0},{0,1,0,0}};  // 180 degrees about Y: face the camera
 struct Case {std::string name,definition;size_t frames;};
 uint64_t nextGuid=100;
 for(const Case& c:{Case{"ork_m_equipped","xml/animations/ork_m.xml",3},Case{"gray_ork_ckey","xml/animations/gray_ork_warrior.xml",2},Case{"goblin_metal_split_samplers","xml/animations/goblin_scout.xml",2},Case{"human_m_hands_blood","xml/animations/human_m_hands.xml",2}}){
  const auto* definition=definitions.find(c.definition);if(!definition)throw std::runtime_error("definition absent "+c.definition);const uint64_t guid=++nextGuid;
  {bool spawned=false;for(const char* clip:{"neutral_run_forward","attackmode_2handed_run_forward","neutral_idle"}){try{spawner.spawn(spawner.locateClip(guid,c.definition,clip));spawned=true;break;}catch(const std::runtime_error&){}}if(!spawned)spawner.spawn(spawner.firstClip(guid,c.definition));}const auto clipName=animationName(actors.clip(guid)->header);
  Object actor;actor.guid=guid;actor.animated=true;for(const auto& m:actors.parts(guid))actor.parts.push_back(makePart(m,definition->globalShader,definition->globalEnabled));
  const auto reference=buildActorReferencePose(actors.mesh(guid)->bones);actor.reference=&reference;actor.world=actorPlacementMatrix(placement);
  std::vector<Object> objects;std::ostringstream notes;Object weapon;BoneAttachment attach;bool hasWeapon=false;
  if(c.name=="ork_m_equipped"){
   // 0xa7 mask 0x01 object-global diffuse on every part (consumed by standardanimation REPGlobalMaterialDiffuse).
   for(auto& p:actor.parts)p.objectMaterial.diffuse={1.f,.82f,.7f,1};
   // 0x28f armour swap of the torso part, then 0xa4 texture override (iXv&2) on legs material0.
   if(actor.parts.size()!=4)throw std::runtime_error("ork_m part count changed");
   // First authored ork_m torso armour whose skeleton passes the original meshSwap identity check.
   std::string swapped,rejected;for(const char* candidate:{"ork_m_dragon_armour_torso","ork_m_robe_torso","ork_m_torso02"}){try{swapPart(actor.parts,1,loadMesh(std::string("mesh/sfa/")+candidate+".sfam"),*actors.mesh(guid));swapped=candidate;break;}catch(const std::runtime_error& why){rejected+=std::string(rejected.empty()?"":"; ")+candidate+" ("+why.what()+")";}}
   if(swapped.empty())throw std::runtime_error("no ork_m torso armour passes the skeleton identity check: "+rejected);std::cout<<"swap: torso -> "<<swapped<<" (rejected: "<<rejected<<")\n";
   const auto robeLegs=loadMesh("mesh/sfa/ork_m_robe_legs.sfam");const auto overrideTexture=animationName(robeLegs->materials.at(0).textureNames.at(0));actor.parts[3].textures[0]=overrideTexture;
   // 0xa3 per-material shader selection: the part with the most materials disables its global shader and
   // gives material0 the ckey shader, so ONE mesh is drawn with two VS signatures (layout cache by signature).
   {size_t pick=0;for(size_t i=0;i<actor.parts.size();++i)if(actor.parts[i].materials.size()>actor.parts[pick].materials.size())pick=i;
    if(actor.parts[pick].materials.size()<2)throw std::runtime_error("no multi-material part for 0xa3 case");const auto* ork=definitions.find("xml/animations/gray_ork_warrior.xml");
    actor.parts[pick].globalEnabled=false;actor.parts[pick].materialShaders[0]=ork->globalShader;notes<<"\"shader_change\":\"part"<<pick<<" global off, m0->"<<ork->globalShader<<"\",";}
   notes<<"\"swap\":\"torso->"<<swapped<<".sfam\",\"swap_rejected\":\""<<rejected<<"\",\"texture_override\":\"legs m0->"<<overrideTexture<<"\",\"global_diffuse\":[1,0.82,0.7,1],";
   // Rigid axe from the authored prop XML (xmlPart fields: Normal mesh, GlobalShader TRUE ShaderDefault.xml, Subset0 Texture0).
   const auto xmlBytes=readAsset(root/L"xml/prop/all/all_tool_axe_woodman001.xml");const std::string xml(xmlBytes.begin(),xmlBytes.end());
   for(const char* expect:{"all_tool_axe_woodman001.sfm","ShaderDefault.xml","tex_prop_tools001.bmp"})if(xml.find(expect)==std::string::npos)throw std::runtime_error("axe XML provenance changed");
   const auto* axeRecord=catalog.byName("mesh/all_tool_axe_woodman001.sfm");if(!axeRecord)axeRecord=catalog.byName("mesh/sfa/all_tool_axe_woodman001.sfm");if(!axeRecord){for(const char* dir:{"mesh/sfm/","mesh/"}){if(std::filesystem::exists(root/(std::string(dir)+"all_tool_axe_woodman001.sfm"))){weapon.parts.push_back(makePart(loadMesh(std::string(dir)+"all_tool_axe_woodman001.sfm"),"ShaderDefault.xml",true));break;}}}else weapon.parts.push_back(makePart(loadMesh(axeRecord->name),"ShaderDefault.xml",true));
   if(weapon.parts.empty())throw std::runtime_error("axe mesh absent");weapon.parts[0].textures[0]="tex_prop_tools001.bmp";weapon.guid=++nextGuid;
   const auto& bones=actors.mesh(guid)->bones;size_t hand=bones.size();for(size_t i=0;i<bones.size();++i){const auto n=lower(animationName(bones[i].nameBytes,64));if(n.size()>=8&&n.compare(n.size()-8,8,"rarmpalm")==0){hand=i;break;}}
   if(hand==bones.size()){std::string all;for(const auto& b:bones)all+=animationName(b.nameBytes,64)+"|";throw std::runtime_error("right hand bone absent: "+all);}attach.bone=hand;hasWeapon=true;notes<<"\"attachment\":{\"mesh\":\"all_tool_axe_woodman001.sfm\",\"bone\":\""<<animationName(bones[hand].nameBytes,64)<<"\",\"bone_index\":"<<hand<<"},";
  }
  if(c.name=="human_m_hands_blood")notes<<"\"blood\":\"local REPMaterialAmbient.x 0 (frame0) vs 0.75 (frame1), same pose\",";
  if(c.name=="goblin_metal_split_samplers")notes<<"\"samplers\":\"direct POINT, environment cube LINEAR (independent t/s registers)\",";
  json<<(firstCase?"":",")<<"{\"case\":\""<<c.name<<"\",\"definition\":\""<<c.definition<<"\",\"clip\":\""<<clipName<<"\",\"parts\":"<<actor.parts.size()<<","<<notes.str()<<"\"frames\":[";firstCase=false;
  ActorMatrix view{};
  for(size_t frame=0;frame<c.frames;++frame){
   const bool blood=c.name=="human_m_hands_blood";if(frame&&!blood)actors.advance(guid,.2);
   if(blood)for(auto& p:actor.parts)for(auto& m:p.materials)m.ambient[0]=frame?.75f:0.f;
   actor.pose=actors.pose(guid);objects.assign(1,actor);
   if(hasWeapon){weapon.world=attachmentWorld(actor.pose,actor.world,attach);objects.push_back(weapon);}
   const auto draws=buildDraws(objects,shaders);if(frame==0)view=fitView(draws);
   Settings s;s.lighting=lighting;s.light=light;s.vp=view;s.time=static_cast<float>(frame)*.2f;s.delta=frame?.2f:0;s.pointDirect=c.name=="goblin_metal_split_samplers";
   // animface reads REPEyePos; this fixture always ran it at the unset value (0 on both APIs) - now explicit, game value unverified.
   s.extras={{"REPEyePos",{0,0,0,0}}};
   for(const auto& o:objects)for(const auto& part:o.parts)keepAlive.push_back(part.mesh);  // GPU caches are keyed by StaticMesh*: pin lifetime so a freed address is never reused
   const auto expected=oracle.render(draws,s);const auto pixels=modern.render(draws,s);const auto m=compare(expected,pixels);if(m.covered9<1000||m.covered11<1000)fail=true;
   // Hardware gates from the measured RTX3090 baseline (WARP report-only): coverage XOR must be 0 everywhere;
   // ork_m/gray_ork measured exact -> max<=1, above1==0; goblin metal measured max14/above1<=268 -> max<=16, above1<=600;
   // hands measured max5/above1<=507 -> max<=8, above1<=1000.
   if(!warp){unsigned maxBound=1;size_t overBound=0;if(c.name=="goblin_metal_split_samplers"){maxBound=16;overBound=600;}else if(c.name=="human_m_hands_blood"){maxBound=8;overBound=1000;}
    if(m.xorCoverage!=0||m.maximum>maxBound||m.overOne>overBound){std::cerr<<"GATE "<<c.name<<" f"<<frame<<" exceeded (max<="<<maxBound<<", above1<="<<overBound<<")"<<std::endl;fail=true;}}
   if(c.name=="human_m_hands_blood"){if(frame==0)bloodFree=expected;else{size_t changed=0;for(size_t i=0;i<expected.size();++i)changed+=expected[i]!=bloodFree[i];std::cout<<"blood: D3D9 channels changed by ambient.x 0->0.75: "<<changed<<std::endl;if(!changed)fail=true;}}
   const auto prefix="skin_visual_"+c.name+"_f"+std::to_string(frame);write(reports/(prefix+"_d3d9_"+tag+".bgra"),expected);write(reports/(prefix+"_dx11_"+tag+".bgra"),pixels);
   std::set<std::string> effectNames;for(const auto& d:draws)effectNames.insert(d.shader->effect());std::string effectList;for(const auto& e:effectNames)effectList+=(effectList.empty()?"":"+")+e;
   std::cout<<c.name<<" f"<<frame<<" layouts "<<modern.layoutCount<<" meshes "<<modern.meshes.size()<<" draws "<<draws.size()<<" ("<<effectList<<"): covered d3d9 "<<m.covered9<<" dx11 "<<m.covered11<<" xor "<<m.xorCoverage<<", mean "<<m.mean<<", max "<<m.maximum<<", above1 "<<m.overOne<<"\n";
   json<<(frame?",":"")<<"{\"frame\":"<<frame<<",\"draws\":"<<draws.size()<<",\"effects\":\""<<effectList<<"\",\"covered_d3d9\":"<<m.covered9<<",\"covered_dx11\":"<<m.covered11<<",\"coverage_xor\":"<<m.xorCoverage<<",\"mean_difference\":"<<m.mean<<",\"maximum_difference\":"<<m.maximum<<",\"above_one\":"<<m.overOne<<"}";
  }
  json<<"]}";actors.remove(guid);
 }
 json<<"]}\n";{std::ofstream out(reports/("skin_visual_"+tag+".json"));out<<json.str();}
 if(fail)throw std::runtime_error("insufficient coverage on a paired frame");
 std::cout<<"DONE "<<modern.gpu.adapterName()<<" ("<<tag<<"); measurements, not a parity claim\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL actor visual diagnostic: "<<error.what()<<'\n';return 1;}}
