#include "mod_props.hpp"
#include "original_program.hpp"
#include "asset_io.hpp"
#include "world_transform.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "bitmap.hpp"
#include <algorithm>
#include <cmath>
#include <set>
#include <stdexcept>
namespace df64::modprops {
namespace {
using V3=std::array<float,3>;
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);if(!(l>0))throw std::runtime_error("mod props: degenerate camera axis");return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
std::array<float,6> transformBox(const std::array<float,6>& b,const Mat& m){std::array<float,6> out{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
 for(int c=0;c<8;++c){const float p[3]={c&1?b[3]:b[0],c&2?b[4]:b[1],c&4?b[5]:b[2]};for(size_t k=0;k<3;++k){const float v=p[0]*m[k]+p[1]*m[4+k]+p[2]*m[8+k]+m[12+k];out[k]=std::min(out[k],v);out[k+3]=std::max(out[k+3],v);}}return out;}
std::string text(const Bytes& b){std::string s;for(const auto c:b){if(!c)break;s.push_back(static_cast<char>(c));}return s;}
// Same table the D3D9 runtime/world_stream11 already route (context only; never a target here).
const std::set<std::string>& contextEffects(){static const std::set<std::string> s{"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq"};return s;}
}
const std::vector<EffectInfo>& effects(){
 // pack = what the game should use. The sail pack is the modern wind replacement (sailshader_mod); the others are the
 // original programs with the proven SM1 compatibility laws only (compile_mod_props.py records which law applied).
 static const std::vector<EffectInfo> table{
  {"alphaglowmetal.teq","alphaglowmetal","alphaglowmetal",true,true,false,false},
  {"sailshader.teq","sailshader_mod","sailshader",false,true,true,true},
  {"armoursharp_cw.teq","armoursharp_cw","armoursharp_cw",true,true,false,false},
  {"tarshader.teq","tarshader","tarshader",false,true,false,false}};
 return table;}
const EffectInfo* effectInfo(const std::string& e){for(const auto& i:effects())if(e==i.effect)return &i;return nullptr;}
bool contextEffect(const std::string& e){return contextEffects().count(e)!=0;}
Assets::Assets():bindings(readAsset(port/L"out/assets/world_bindings.bin")),shaders(readAsset(port/L"out/assets/shader_definitions.bin")),catalog(readAsset(port/L"out/assets/archive_index.raw")),bounds(readAsset(port/L"out/assets/object_bounds.bin")){}
Scene loadScene(const Assets& a,const std::vector<std::string>& levels,float contextRadius){
 Scene out;struct MeshEntry {StaticMesh source;size_t index;};std::map<std::string,MeshEntry> meshes;std::map<uint32_t,size_t> textures;
 const auto meshOf=[&](const std::string& name)->MeshEntry*{auto f=meshes.find(name);if(f!=meshes.end())return &f->second;StaticMesh m=readStaticMesh(readAsset(a.root/L"mesh"/name));if(m.animated||m.positions.empty())return nullptr;
  return &meshes.emplace(name,MeshEntry{std::move(m),SIZE_MAX}).first->second;};
 const auto textureOf=[&](const ResourceRecord& r)->size_t{auto f=textures.find(r.id);if(f!=textures.end())return f->second;const auto bytes=readAsset(a.root/r.name);
  out.textures.push_back(prepareTexture(bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?readBmp24(bytes):readTexture(bytes)));out.textureNames.push_back(r.name);return textures.emplace(r.id,out.textures.size()-1).first->second;};
 // Null-texture stand-in for the D3D9 comparison of the empty authored name: a 1x1 (0,0,0,1) texel = D3D9's NULL-stage sample.
 size_t nullTexture=SIZE_MAX;
 const auto nullOf=[&]{if(nullTexture==SIZE_MAX){render::TextureData t;t.width=t.height=t.mips=1;t.format=render::PixelFormat::Bgra8Unorm;render::Surface s;s.width=s.height=1;s.rowBytes=4;s.rows=1;s.bytes={0,0,0,255};t.surfaces.push_back(s);out.textures.push_back(t);out.textureNames.push_back("<null texture: (0,0,0,1)>");nullTexture=out.textures.size()-1;}return nullTexture;};
 for(const auto& levelName:levels){
  const auto path=a.root/L"level"/levelName;if(!std::filesystem::exists(path)){++out.gaps["level absent: "+levelName];continue;}
  const auto level=readLevel(readAsset(path));std::vector<size_t> targetObjects;
  // Pass 1: objects carrying a target subset (or the empty-texture case).
  const auto addObject=[&](const LevelObject& o,bool requireTarget)->bool{
   const auto* b=a.bindings.find(o.typeId);if(!b||std::filesystem::path(b->mesh).extension()==".ter"||o.space||o.flags)return false;
   if(requireTarget){bool candidate=false;const auto check=[&](const std::string& name){const auto* sd=name.empty()?nullptr:a.shaders.find(name);if(!sd)return;const auto e=ResourceCatalog::normalizeName(sd->effect());
     if(effectInfo(e)||ResourceCatalog::normalizeName(sd->name())=="shaderpropsckey.xml")candidate=true;};
    if(b->globalEnabled)check(b->globalShader);else for(const auto& s:b->subsets)check(s.shader);if(!candidate)return false;}
   bool hasTarget=false;MeshEntry* mesh=nullptr;
   try{mesh=meshOf(b->mesh);}catch(const std::exception&){if(requireTarget)return false;++out.gaps["context mesh unreadable"];return false;}
   if(!mesh)return false;
   std::vector<Draw> draws;const auto world=placementMatrix(o);
   for(size_t i=0;i<mesh->source.materials.size();++i){const auto range=meshSubsetRange(mesh->source,i);const auto* shader=authoredSubsetShader(*b,range.attribute,a.shaders);if(!shader)continue;
    const auto effect=ResourceCatalog::normalizeName(shader->effect());const bool target=effectInfo(effect)!=nullptr;
    const auto* over=authoredTextureOverride(*b,range.attribute,0);const bool empty=!over||over->authoredName.empty();
    const bool emptyTarget=contextEffect(effect)&&empty&&ResourceCatalog::normalizeName(shader->name())=="shaderpropsckey.xml";
    if(!target&&!contextEffect(effect))continue;
    if(requireTarget&&(target||emptyTarget))hasTarget=true;
    Draw d;d.level=levelName;d.mesh=b->mesh;d.effect=effect;d.shader=shader->name();d.guid=o.guid;d.typeId=o.typeId;d.meshIndex=mesh->index;d.range=range;d.world=world;d.target=target||emptyTarget;
    std::array<float,6> local{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(uint32_t v=range.firstVertex;v<range.firstVertex+range.vertexCount&&v<mesh->source.positions.size();++v)for(size_t k=0;k<3;++k){local[k]=std::min(local[k],mesh->source.positions[v][k]);local[k+3]=std::max(local[k+3],mesh->source.positions[v][k]);}
    d.box=transformBox(local,world);
    if(empty){
     if(!emptyTarget){++out.gaps["context subset with empty texture"];continue;}
     Scene::EmptyTexture e;e.level=levelName;e.mesh=b->mesh;e.shader=shader->name();e.effect=effect;e.guid=o.guid;e.typeId=o.typeId;e.subset=range.attribute;e.overrideRecord=over!=nullptr;
     for(const auto& n:mesh->source.materials[i].textureNames)e.embedded.push_back(text(n));
     if(requireTarget)out.emptyTextures.push_back(e);
     d.texture=nullOf();d.nullTexture=true;draws.push_back(d);continue;}
    if(target&&(shader->textures.empty()||shader->textures[0].slot!=0||shader->textures[0].name!="SF_DEFAULT"||shader->textures[0].type!="SF2DTEXTURE")){++out.gaps["target material contract differs: "+effect];continue;}
    const auto* resource=resolveDdsTexture(a.catalog,over->authoredName);if(!resource)resource=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(over->authoredName));
    if(!resource){++out.gaps[std::string(target?"target":"context")+" texture unresolved"];continue;}
    try{d.texture=textureOf(*resource);}catch(const std::exception&){++out.gaps[std::string(target?"target":"context")+" texture unreadable"];continue;}
    draws.push_back(d);}
   if(requireTarget&&!hasTarget)return false;
   Object obj;obj.level=levelName;obj.mesh=b->mesh;obj.guid=o.guid;obj.typeId=o.typeId;obj.world=world;obj.box={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
   for(auto& d:draws){if(d.target){obj.targetEffect=d.nullTexture?"shaderpropsckey(empty texture)":d.effect;if(!d.nullTexture)++out.targetSubsets[d.effect];}
    for(size_t k=0;k<3;++k){obj.box[k]=std::min(obj.box[k],d.box[k]);obj.box[k+3]=std::max(obj.box[k+3],d.box[k+3]);}obj.draws.push_back(out.draws.size());out.draws.push_back(std::move(d));}
   if(obj.draws.empty())return false;
   if(mesh->index==SIZE_MAX){out.meshes.push_back(prepareMesh(mesh->source));out.meshNames.push_back(b->mesh);mesh->index=out.meshes.size()-1;}
   for(const auto i:obj.draws)out.draws[i].meshIndex=mesh->index;out.objects.push_back(std::move(obj));return true;};
  std::vector<bool> used(level.objects.size(),false);
  for(size_t i=0;i<level.objects.size();++i)if(addObject(level.objects[i],true)){used[i]=true;targetObjects.push_back(out.objects.size()-1);}
  // Pass 2: context neighbours within contextRadius (horizontal) of any target object of this page.
  if(contextRadius>0&&!targetObjects.empty())for(size_t i=0;i<level.objects.size();++i){if(used[i])continue;const auto& p=level.objects[i].position;bool isNear=false;
   for(const auto t:targetObjects){const auto& b=out.objects[t].box;const float cx=(b[0]+b[3])*.5f,cz=(b[2]+b[5])*.5f;if((p[0]-cx)*(p[0]-cx)+(p[2]-cz)*(p[2]-cz)<contextRadius*contextRadius){isNear=true;break;}}
   if(isNear){const size_t before=out.objects.size();addObject(level.objects[i],false);if(out.objects.size()>before)out.objects.back().targetEffect.clear();}}}
 // Authored metal environment cube (same metadata world_stream11/prop_scene_data read).
 const auto bytes=readAsset(a.port/L"out/assets/scene_environment.bin");BinaryReader r(bytes);if(r.u32()!=0x4e454644||r.u32()!=1)throw std::runtime_error("mod props: invalid scene environment");
 const auto size=r.count(1);if(size>4096)throw std::runtime_error("mod props: environment name limit");const auto chars=r.take(size);r.end();const std::string name(chars.begin(),chars.end());
 const auto* env=resolveDdsTexture(a.catalog,name);if(!env)env=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(name));if(!env)throw std::runtime_error("mod props: authored environment map absent");
 out.environment=prepareTexture(readTexture(readAsset(a.root/env->name)));if(!out.environment->cube)throw std::runtime_error("mod props: environment map is not a cube");
 return out;}
std::array<float,4> Frame::timeParams()const{return {time,delta,time,std::sin(time)};}
Frame perspective(const std::array<float,3>& eye,const std::array<float,3>& target,float fov,float zn,float zf){
 Frame f;f.eye=eye;const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 f.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};
 const float h=1.0f/std::tan(fov*.5f);f.projection={};f.projection[0]=h;f.projection[5]=h;f.projection[10]=zf/(zf-zn);f.projection[11]=1;f.projection[14]=-zn*zf/(zf-zn);   // D3DXMatrixPerspectiveFovLH, aspect 1
 f.viewProjection=multiply(f.view,f.projection);return f;}
void bindDx11(dx11::OriginalProgram& p,const Draw& d,const Frame& f,const Mat& viewProjection,const Mat& projection){
 const auto& l=f.lighting;p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",viewProjection);
 p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);
 const auto light=render::planetaryLightDir1(l);p.floats("REEnvPlanetaryLightDir1",light.data(),3);
 const auto* info=effectInfo(d.effect);if(!info)return;
 if(info->metal){p.matrix("REPViewMatrix",f.view);p.matrix("REPProjectionMatrix",projection);}
 if(info->time){const auto t=f.timeParams();p.floats("REPTimeParams",t.data(),4);}
 if(info->wind){const auto w=render::windParams(l);const auto o=render::windDirectionObjectSpace(l,d.world);const auto dir=render::windDirection(l);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirectionObjectSpace",o.data(),3);p.floats("REEnvWindDirection",dir.data(),3);}
}
}
