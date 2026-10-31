#include "env_sky.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "bitmap.hpp"
#include <algorithm>
#include <cctype>
#include <regex>
#include <stdexcept>
namespace df64::env {
namespace {
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("env sky: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
// mw_world.cpp firstStringAfter
std::string firstStringAfter(const std::string& t,size_t at){
 if(at==std::string::npos)return {};
 static const std::regex value(R"rx(<SFString Value="([^"]*)")rx");std::smatch m;const std::string rest=t.substr(at);
 return std::regex_search(rest,m,value)?m[1].str():std::string();
}
// One authored effect: every pass keeps its own SM5 program (multipass effects such as the sun use different
// vertex programs per pass); semantic writes go to all of them, as one D3DX effect holds one parameter set.
struct Effect {
 render::EffectData data;uint32_t technique=0;std::string file;
 std::vector<std::unique_ptr<dx11::OriginalProgram>> passes;
 std::map<std::pair<size_t,bool>,std::unique_ptr<dx11::PassState>> states;   // (pass, inherited fog)
 std::map<std::string,std::string> samplerSemantic;                           // reflected sampler -> texture semantic
};
bool forFloats(dx11::OriginalProgram& p,const std::string& semantic,const float* values,size_t count,bool matrixRule){
 const auto shape=p.shape(semantic);if(!shape.found)return false;
 if(shape.matrix){if(!(matrixRule&&count==16&&shape.rows==4&&shape.columns==4))throw std::runtime_error("env sky: environment matrix shape mismatch: "+semantic);Mat m;std::copy(values,values+16,m.begin());return p.matrix(semantic,m);}
 if(shape.elements||shape.rows!=1)throw std::runtime_error("env sky: environment semantic shape mismatch: "+semantic);
 const size_t capacity=shape.columns;return p.floats(semantic,values,count<capacity?count:capacity);   // SetFloatArray truncation
}
}
struct SkyRenderer11::Impl {
 dx11::Device& gpu;SkyAssets11 assets;
 std::unique_ptr<ShaderDefinitions> shaders;std::unique_ptr<ResourceCatalog> catalog;
 dx11::ComPtr<ID3D11SamplerState> sampling;
 std::map<std::string,std::unique_ptr<Effect>> effects;   // by shader definition name (mw_world `effects` map)
 struct Asset {bool ok=false;std::string why,shader,textureName;render::MeshData mesh;dx11::OriginalMesh gpuMesh;std::vector<MeshSubsetRange> ranges;
  dx11::ComPtr<ID3D11ShaderResourceView> texture;std::map<size_t,dx11::ComPtr<ID3D11InputLayout>> layouts;};
 std::map<std::string,Asset> sky;
 std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> cloudTextures;std::set<std::string> cloudFailures;
 render::MeshData dome;std::vector<DomeSubset> domeSubsets;dx11::OriginalMesh domeGpu;std::map<size_t,dx11::ComPtr<ID3D11InputLayout>> domeLayouts;bool domeReady=false;
 explicit Impl(dx11::Device& d,SkyAssets11 a):gpu(d),assets(std::move(a)){
  shaders=std::make_unique<ShaderDefinitions>(readAsset(assets.port/L"out/assets/shader_definitions.bin"));
  catalog=std::make_unique<ResourceCatalog>(readAsset(assets.port/L"out/assets/archive_index.raw"));
  // Frame sampler baseline: GameWorld::frame sets LINEAR min/mag/mip on stages 0..6; authored sky samplers keep WRAP.
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
 }
 dx11::ComPtr<ID3D11ShaderResourceView> loadTexture(const std::string& name){   // mw_world skyAsset / cloud_layer loadTexture
  const auto* r=resolveDdsTexture(*catalog,name);if(!r)r=catalog->byName("texture/"+ResourceCatalog::normalizeName(name));
  if(!r)throw std::runtime_error("texture not resolved: "+name);
  const auto bytes=readAsset(assets.data/r->name);const auto ext=ResourceCatalog::normalizeName(std::filesystem::path(r->name).extension().string());
  const auto source=bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?readBmp24(bytes):ext==".tga"?readTga(bytes):readTexture(bytes);
  return dx11::uploadOriginalTexture(gpu,prepareTexture(source));
 }
 Effect& effect(const ShaderDefinition& definition){
  auto& owned=effects[definition.name()];if(owned)return *owned;
  auto e=std::make_unique<Effect>();e->file=ResourceCatalog::normalizeName(definition.effect());e->technique=definition.defaultTechnique();
  e->data=render::readEffectData(readAsset(assets.packs/std::filesystem::path(e->file).stem()/L"effect.dfe"));
  if(e->technique>=e->data.techniques.size())throw std::runtime_error("env sky: technique absent: "+e->file);
  std::vector<dx11::SemanticName> semantics;for(const auto& v:e->data.uniforms)semantics.push_back({v.first,v.second});
  for(size_t i=0;i<e->data.techniques[e->technique].passes.size();++i){const auto& pass=e->data.pass(e->technique,static_cast<uint32_t>(i));
   if(pass.vertex==UINT32_MAX||pass.pixel==UINT32_MAX||e->data.programs[pass.vertex].bytecode.empty()||e->data.programs[pass.pixel].bytecode.empty())throw std::runtime_error("env sky: pass program unavailable: "+e->file);
   e->passes.push_back(std::make_unique<dx11::OriginalProgram>(gpu,e->data.programs[pass.vertex].bytecode,e->data.programs[pass.pixel].bytecode,semantics));}
  for(const auto& s:e->data.samplers)for(const auto& [key,value]:s.states){std::string k=key;for(auto& ch:k)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));if(k!="texture")continue;
   std::string variable;for(char ch:value)if(std::isalnum(static_cast<unsigned char>(ch))||ch=='_')variable+=ch;const auto found=e->data.textures.find(variable);if(found!=e->data.textures.end())e->samplerSemantic[s.name]=found->second;}
  owned=std::move(e);return *owned;
 }
 dx11::PassState& state(Effect& e,size_t pass,const render::EffectState& frameInherited){
  const auto key=std::make_pair(pass,frameInherited.fog);auto& owned=e.states[key];if(owned)return *owned;
  // D3DX Begin(&passes,0): pass 0 inherits the frame state; pass i>0 inherits pass i-1's applied states.
  auto inherited=frameInherited;for(size_t i=0;i<pass;++i)inherited=render::resolveEffectPassState(e.data.pass(e.technique,static_cast<uint32_t>(i)),inherited);
  owned=std::make_unique<dx11::PassState>(gpu,render::resolveEffectPassState(e.data.pass(e.technique,static_cast<uint32_t>(pass)),inherited));return *owned;
 }
 void textures(Effect& e,const std::map<std::string,ID3D11ShaderResourceView*>& bySemantic){
  for(const auto& [sampler,semantic]:e.samplerSemantic){const auto found=bySemantic.find(semantic);if(found==bySemantic.end()||!found->second)continue;
   for(auto& p:e.passes){p->texture(sampler,found->second);p->sampler(sampler,sampling.Get());}}
 }
 Asset& asset(const std::string& xmlName){   // mw_world.cpp skyAsset
  auto it=sky.find(xmlName);if(it!=sky.end())return it->second;Asset a;
  try{
   std::string rel=xmlName;for(auto& c:rel){if(c=='\\')c='/';c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
   const auto bytes=readAsset(assets.data/L"xml"/std::filesystem::u8path(rel));const std::string t(bytes.begin(),bytes.end());
   const auto fileAt=t.find("<FileName>");const auto normalAt=fileAt==std::string::npos?std::string::npos:t.find("<Normal>",fileAt);
   const auto meshName=firstStringAfter(t,normalAt);if(meshName.empty())throw std::runtime_error("no FileName/Normal mesh");
   std::filesystem::path mesh(meshName);if(ResourceCatalog::normalizeName(mesh.extension().string())==".x")mesh.replace_extension(".sfm");   // converted .X asset [I]
   a.shader=firstStringAfter(t,t.find("<GlobalShader>"));if(!shaders->find(a.shader))throw std::runtime_error("shader definition absent: "+a.shader);
   a.textureName=firstStringAfter(t,t.find("<Texture0>"));
   const auto source=readStaticMesh(readAsset(assets.data/L"mesh"/mesh));a.mesh=prepareMesh(source);a.gpuMesh=dx11::uploadOriginalMeshBuffers(gpu,a.mesh);
   for(size_t i=0;i<source.materials.size();++i)a.ranges.push_back(meshSubsetRange(source,i));
   if(!a.textureName.empty())a.texture=loadTexture(a.textureName);
   a.ok=true;
  }catch(const std::exception& e){a.why=e.what();}
  return sky.emplace(xmlName,std::move(a)).first->second;
 }
 ID3D11InputLayout* layout(std::map<size_t,dx11::ComPtr<ID3D11InputLayout>>& cache,const render::MeshData& mesh,Effect& e,size_t pass){
  auto& l=cache[reinterpret_cast<size_t>(&e)*8+pass];if(!l)l=dx11::originalInputLayout(gpu,mesh,e.data.programs[e.data.pass(e.technique,static_cast<uint32_t>(pass)).vertex].bytecode);return l.Get();
 }
};
SkyRenderer11::SkyRenderer11(dx11::Device& device,SkyAssets11 assets):impl_(std::make_unique<Impl>(device,std::move(assets))){}
SkyRenderer11::~SkyRenderer11()=default;
void SkyRenderer11::cloudDome(const render::MeshData& mesh,const std::vector<DomeSubset>& subsets){
 auto& m=*impl_;m.dome=mesh;m.domeSubsets=subsets;m.domeGpu=dx11::uploadOriginalMeshBuffers(m.gpu,m.dome);m.domeLayouts.clear();m.domeReady=true;
}
bool SkyRenderer11::cloudTextureLoads(const std::string& name){
 auto& m=*impl_;if(m.cloudTextures.count(name))return true;if(m.cloudFailures.count(name))return false;
 try{m.cloudTextures[name]=m.loadTexture(name);return true;}catch(const std::exception&){m.cloudFailures.insert(name);return false;}
}
std::set<std::string> SkyRenderer11::bindEnvironment(dx11::OriginalProgram& program,const render::EnvironmentLighting& lighting){
 std::set<std::string> bound;const auto mark=[&](const char* s,bool b){if(b)bound.insert(s);};
 // Baseline four: declared -> strict float4 vector (LegacyEffect::vector).
 for(const auto& [semantic,value]:{std::pair<const char*,const std::array<float,4>*>{"REEnvAtmosphereAmbient",&lighting.ambient},{"REEnvPlanetaryLightColor1",&lighting.planetaryColor},
  {"REEnvStandardFogParams",&lighting.fogParams},{"REEnvStandardFogColor",&lighting.fogColor}})mark(semantic,program.floats(semantic,value->data(),4));
 namespace present=render::env_present;const auto p=lighting.present;
 const auto optional=[&](const char* s,const float* v,size_t n){mark(s,forFloats(program,s,v,n,true));};
 if(p&present::atmosphere){optional("REEnvSkyColor",lighting.skyColor.data(),4);optional("REEnvCloudCover",&lighting.cloudCover,1);optional("REEnvCloudThickness",&lighting.cloudThickness,1);}
 if(p&present::hemisphere)optional("REEnvRelativeCloudCover",&lighting.relativeCloudCover,1);
 if(p&present::wind){optional("REEnvWindParams",lighting.windParams.data(),4);optional("REEnvWindDirection",lighting.windDirection.data(),3);optional("REEnvWindRotation",lighting.windRotation.data(),3);optional("REEnvWindMatrix",lighting.windMatrix.data(),16);}
 if((p&present::planets)&&lighting.planetCount){
  static const char* const directions[]={"REEnvPlanetaryLightDir1","REEnvPlanetaryLightDir2","REEnvPlanetaryLightDir3","REEnvPlanetaryLightDir4"};
  static const char* const colors[]={"REEnvPlanetaryLightColor1","REEnvPlanetaryLightColor2","REEnvPlanetaryLightColor3","REEnvPlanetaryLightColor4"};
  for(uint32_t i=0;i<4&&i<lighting.planetCount;++i){optional(directions[i],lighting.planetaryLightDir[i].data(),3);if(i)optional(colors[i],lighting.planetaryLightColor[i].data(),4);}
  optional("REEnvPlanetaryLightColorAveraged",lighting.planetaryLightColorAveraged.data(),4);
 }
 return bound;
}
render::EffectState SkyRenderer11::inherited(const EnvironmentFrame& frame){
 render::EffectState s;   // fresh D3D9 programmable defaults; ZENABLE TRUE with the game's auto depth-stencil (mw_world.cpp)
 s.fog=frame.fogObject&&frame.lighting.fogRender.enable;   // FOGENABLE from 013cc190; otherwise the D3D9 default FALSE
 return s;
}
std::array<float,4> SkyRenderer11::clearColor(const EnvironmentFrame& frame){return unpack(frame.clearColor);}
SkyRenderer11::Stats SkyRenderer11::draw(ID3D11DeviceContext* context,const EnvironmentFrame& frame){
 auto& m=*impl_;Stats stats;
 D3D11_VIEWPORT viewport{};UINT count=1;context->RSGetViewports(&count,&viewport);if(!count||viewport.Width<=0)throw std::runtime_error("env sky: viewport unset");
 const auto w=static_cast<uint32_t>(viewport.Width),h=static_cast<uint32_t>(viewport.Height);
 const auto projection=render::legacySampleGrid(frame.camera.projection,w,h),viewProjection=render::legacySampleGrid(frame.viewProjection,w,h);
 const auto& eye=frame.camera.eye;const auto fogColor=unpack(frame.lighting.packedFogColor&0xffffffu);const auto base=inherited(frame);
 const auto all=[](Effect& e,const auto& f){for(auto& p:e.passes)f(*p);};
 for(const auto& d:frame.sky){
  auto& a=m.asset(d.xml);if(!a.ok){stats.gaps.push_back("sky asset "+d.xml+": "+a.why);continue;}
  auto& e=m.effect(*m.shaders->find(a.shader));DrawRecord record{d.kind==SkyDrawKind::Planet?"planet "+d.xml:"sky "+d.xml,e.file};
  // mw_world.cpp drawSkyMesh
  all(e,[&](dx11::OriginalProgram& p){const auto b=bindEnvironment(p,frame.lighting);record.environment.insert(b.begin(),b.end());
   p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",viewProjection);p.matrix("REPViewMatrix",frame.camera.view);p.matrix("REPProjectionMatrix",projection);
   p.floats("REPEyePos",eye.data(),3);p.floats("REPWorldEyePos",eye.data(),3);p.floats("REPCamDirection",frame.cameraDirection.data(),3);p.floats("REPTimeParams",frame.timeParams.data(),4);
   const float position[]={d.world[12],d.world[13],d.world[14]};p.floats("REPObjectWorldPosition",position,3);});
  if(!a.texture)stats.gaps.push_back("sky texture missing (D3D9 binds NULL): "+d.xml);
  m.textures(e,{{"REPTextureDirect",a.texture.Get()}});
  for(const auto& r:a.ranges)for(size_t pass=0;pass<e.passes.size();++pass){
   m.state(e,pass,base).bind(context,e.passes[pass].get(),fogColor);e.passes[pass]->bind(context);
   a.gpuMesh.draw(context,r.firstFace*3,r.faceCount*3,m.layout(a.layouts,a.mesh,e,pass));++stats.passes;++record.passes;}
  (d.kind==SkyDrawKind::Planet?stats.planets:stats.skyObjects)+=1;stats.draws.push_back(std::move(record));
 }
 // misc_dev cloud_layer.cpp CloudLayer::draw (013c5ec0)
 const auto& c=frame.clouds;
 if(c.draw){
  if(!m.domeReady)throw std::runtime_error("env sky: cloud dome mesh not supplied");
  const auto* definition=m.shaders->find("ShaderSkyWind.XML");if(!definition)throw std::runtime_error("env sky: ShaderSkyWind.XML absent");
  auto& e=m.effect(*definition);DrawRecord record{"hemisphere skydome4.x",e.file};
  const auto texture=[&](int32_t i)->ID3D11ShaderResourceView*{if(i<0||size_t(i)>=c.textures.size())return nullptr;const auto f=m.cloudTextures.find(c.textures[size_t(i)]);return f==m.cloudTextures.end()?nullptr:f->second.Get();};
  all(e,[&](dx11::OriginalProgram& p){const auto b=bindEnvironment(p,frame.lighting);record.environment.insert(b.begin(),b.end());
   p.matrix("REPWorldMatrix",c.world);p.matrix("REPViewMatrix",frame.camera.view);p.matrix("REPProjectionMatrix",projection);p.matrix("REPViewProjectionMatrix",viewProjection);
   p.floats("REPEyePos",eye.data(),3);p.floats("REPWorldEyePos",eye.data(),3);const float position[]={c.world[12],c.world[13],c.world[14]};p.floats("REPObjectWorldPosition",position,3);p.floats("REPTimeParams",frame.timeParams.data(),4);
   if(forFloats(p,"REEnvCloudParams",c.params.data(),4,false))record.environment.insert("REEnvCloudParams");
   if(forFloats(p,"REEnvRelativeCloudCover",&c.relative,1,false))record.environment.insert("REEnvRelativeCloudCover(layer)");
   if(c.planets.count){static const char* const dirs[]={"REEnvPlanetaryLightDir1","REEnvPlanetaryLightDir2","REEnvPlanetaryLightDir3","REEnvPlanetaryLightDir4"};
    static const char* const colours[]={"REEnvPlanetaryLightColor1","REEnvPlanetaryLightColor2","REEnvPlanetaryLightColor3","REEnvPlanetaryLightColor4"};
    static const char* const positions[]={"REEnvPlanetPosition1","REEnvPlanetPosition2","REEnvPlanetPosition3","REEnvPlanetPosition4"};
    for(uint32_t i=0;i<4&&i<c.planets.count;++i){forFloats(p,dirs[i],c.planets.lightDir[i].data(),3,false);forFloats(p,colours[i],c.planets.lightColor[i].data(),4,false);if(forFloats(p,positions[i],c.planets.position[i].data(),3,false))record.environment.insert(positions[i]);}
    forFloats(p,"REEnvPlanetaryLightColorAveraged",c.planets.averaged.data(),4,false);}});
  auto* t0=texture(c.slot0);auto* t1=texture(c.slot1);auto* tc=texture(c.current);
  if(!t0||!t1){stats.gaps.push_back("cloud layer: no selected layer texture (D3D9 samples NULL); draw skipped");}
  else{
   m.textures(e,{{"REPTexture0",t0},{"REPTexture1",t1},{"REPCurrentCloudTexture",tc}});
   // 01256790 Begin(&passes): for each pass every mesh subset (DrawSubset) in attribute order.
   for(size_t pass=0;pass<e.passes.size();++pass){m.state(e,pass,base).bind(context,e.passes[pass].get(),fogColor);e.passes[pass]->bind(context);
    for(const auto& s:m.domeSubsets){if(!s.faceCount)continue;m.domeGpu.draw(context,s.firstFace*3,s.faceCount*3,m.layout(m.domeLayouts,m.dome,e,pass));++stats.passes;++record.passes;}}
   ++stats.clouds;stats.draws.push_back(std::move(record));
  }
 }
 return stats;
}
}
