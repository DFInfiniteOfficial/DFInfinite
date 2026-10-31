#include "world_stream11.hpp"
#include "asset_io.hpp"
#include "world_transform.hpp"
#include "scene_visibility.hpp"
#include "prop_shader_bounds.hpp"
#include "bitmap.hpp"
#include "bmp_texture.hpp"
#include "texture.hpp"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <tuple>
#include <unordered_map>
#include <cstdlib>
#include "job_pool.hpp"
namespace df64::stream11 {
namespace {
using V3=std::array<float,3>;
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);if(!(l>0))throw std::runtime_error("stream camera degenerate axis");return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
// RegionRenderer::surfaceBytes for the formats prepareTexture/uploadTexture produce.
uint64_t surfaceBytes(render::PixelFormat format,uint32_t width,uint32_t height){const uint64_t bw=std::max(1u,(width+3)/4),bh=std::max(1u,(height+3)/4);
 switch(format){case render::PixelFormat::BC1:return bw*bh*8;case render::PixelFormat::BC2:case render::PixelFormat::BC3:return bw*bh*16;default:return uint64_t(width)*height*4;}}
}
uint64_t meshBytes(const render::MeshData& m){return m.vertices.size()+m.indices.size();}
uint64_t textureBytes(const render::TextureData& t){uint64_t total=0;for(const auto& s:t.surfaces)total+=surfaceBytes(t.format,s.width,s.height);return total;}
Assets::Assets():bindings(readAsset(port/L"out/assets/world_bindings.bin")),shaders(readAsset(port/L"out/assets/shader_definitions.bin")),materials(readAsset(port/L"out/assets/terrain_materials.bin")),
 catalog(readAsset(port/L"out/assets/archive_index.raw")),bounds(readAsset(port/L"out/assets/object_bounds.bin")){}
Camera perspectiveCamera(const std::array<float,3>& eye,const std::array<float,3>& target,float fov,float zn,float zf,float aspect){
 Camera c;c.eye=eye;c.target=target;c.fov=fov;c.nearPlane=zn;c.farPlane=zf;
 const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 c.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};
 // mw_world.cpp perspective(): D3DXMatrixPerspectiveFovLH.
 const float h=1.0f/std::tan(fov*.5f),w=h/aspect;c.projection={};c.projection[0]=w;c.projection[5]=h;c.projection[10]=zf/(zf-zn);c.projection[11]=1;c.projection[14]=-zn*zf/(zf-zn);
 c.viewProjection=multiply(c.view,c.projection);return c;}
// ---- gap log ----
GapLog::GapLog(const std::filesystem::path& path){out_.open(path,std::ios::trunc);if(!out_)throw std::runtime_error("cannot open stream gap log");}
bool GapLog::add(uint64_t frame,const std::string& level,uint32_t guid,uint32_t typeId,const char* reason,long long subset,const std::string& shader,const std::string& mesh){
 const std::string key=level+"|"+std::to_string(guid)+"|"+std::to_string(subset)+"|"+reason+"|"+shader;
 if(keys_.count(key))return false;
 if(lines_>=4096){if(!truncated_){truncated_=true;out_<<"{\"truncated\":true,\"limit\":4096,\"frame\":"<<frame<<"}\n";out_.flush();}return false;}
 keys_.insert(key);++lines_;++reasons[reason];
 out_<<"{\"frame\":"<<frame;if(!level.empty())out_<<",\"level\":"<<jsonString(level);out_<<",\"guid\":"<<guid<<",\"type\":"<<typeId;if(subset>=0)out_<<",\"subset\":"<<subset;
 out_<<",\"reason\":"<<jsonString(reason);if(!shader.empty())out_<<",\"shader\":"<<jsonString(shader);if(!mesh.empty())out_<<",\"mesh\":"<<jsonString(mesh);out_<<"}\n";out_.flush();return true;}
// ---- terrain ----
TerrainWorld::TerrainWorld(const Assets& assets,GapLog& gaps,uint64_t unseen,uint64_t firstFrame):assets_(assets),gaps_(gaps),frameIndex_(firstFrame),unseen_(unseen){
 // GameWorld::loadTerrain: every level file in sorted order; mesh boxes read once per mesh name.
 std::vector<std::filesystem::path> files;for(const auto& f:std::filesystem::directory_iterator(assets.root/L"level"))if(f.is_regular_file()&&f.path().extension()==L".lvl")files.push_back(f.path());
 std::sort(files.begin(),files.end());std::map<std::string,std::array<float,6>> boxes;
 for(const auto& path:files)for(const auto& o:readLevel(readAsset(path)).objects){const auto* b=assets.bindings.find(o.typeId);if(!b||std::filesystem::path(b->mesh).extension()!=".ter")continue;
  if(o.space||o.flags!=1||std::any_of(o.rotation.begin(),o.rotation.end(),[](float f){return f!=0;})){gaps_.add(0,path.filename().string(),o.guid,o.typeId,"rotated/flagged terrain placement not supported by the terrain path",-1,{},b->mesh);continue;}
  auto it=boxes.find(b->mesh);if(it==boxes.end()){std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto& v:readTerrain(readAsset(assets.root/L"mesh"/b->mesh)).vertices)for(size_t a=0;a<3;++a){box[a]=std::min(box[a],v.position[a]);box[a+3]=std::max(box[a+3],v.position[a]);}it=boxes.emplace(b->mesh,box).first;}
  TerrainInstance t;t.placement=o;t.binding=b;t.box=it->second;t.level=path.filename().string();instances_.push_back(std::move(t));}
 if(instances_.empty())throw std::runtime_error("no world terrain placements");}
void TerrainWorld::residency(TerrainResidencyOptions options){options.unseenFrames=unseen_;
 if(!residency_)residency_=std::make_unique<TerrainResidency>(assets_.root/L"mesh",options);else residency_->configure(options);
 if(!resident_.empty())throw std::logic_error("TerrainWorld::residency must be set before the first frame");
}
TerrainFrame TerrainWorld::residentFrame(const Mat& viewProjection){
 TerrainFrame out;out.frameIndex=frameIndex_;pending_.clear();auto& res=*residency_;res.beginFrame(viewProjection,frameIndex_);
 const auto worldBox=[](const TerrainInstance& t){const auto& p=t.placement.position;const auto& b=t.box;return std::array<float,6>{p[0]+b[0],p[1]+b[1],p[2]+b[2],p[0]+b[3],p[1]+b[4],p[2]+b[5]};};
 const auto dropSubsets=[&](const std::string& mesh){for(auto s=subsets_.begin();s!=subsets_.end();)if(s->first.first==mesh)s=subsets_.erase(s);else ++s;};
 const auto adopt=[&](const std::shared_ptr<TerrainLoad>& l){dropSubsets(l->mesh);Resident r;r.source=std::move(l->source);r.used=frameIndex_;resident_[l->mesh]=std::move(r);
  pending_[l->mesh]=std::move(l->data);out.uploads.push_back(l->mesh);};
 if(res.options().timeBased){tiles_.clear();for(const auto& t:instances_)tiles_.push_back({&t.binding->mesh,worldBox(t)});for(const auto& l:res.prefetch(tiles_))adopt(l);}
 for(size_t i=0;i<instances_.size();++i){const auto& instance=instances_[i];
  if(!boxVisible(instance.box,placementMatrix(instance.placement),viewProjection)){++out.culled;continue;}
  const auto v=res.visible(instance.binding->mesh,worldBox(instance));if(v.adopt)adopt(v.adopt);if(!v.draw)continue;
  auto it=resident_.find(instance.binding->mesh);if(it==resident_.end())throw std::runtime_error("terrain residency out of sync: "+instance.binding->mesh);
  it->second.used=frameIndex_;out.visible.push_back(i);}
 for(const auto& name:res.endFrame()){out.evictions.push_back(name);dropSubsets(name);resident_.erase(name);}
 out.resident=resident_.size();++frameIndex_;return out;}
TerrainFrame TerrainWorld::frame(const Mat& viewProjection){
 if(residency_)return residentFrame(viewProjection);
 TerrainFrame out;out.frameIndex=frameIndex_;pending_.clear();
 for(size_t i=0;i<instances_.size();++i){const auto& instance=instances_[i];
  if(!boxVisible(instance.box,placementMatrix(instance.placement),viewProjection)){++out.culled;continue;}
  auto it=resident_.find(instance.binding->mesh);
  if(it==resident_.end()){Resident r;r.source=readTerrain(readAsset(assets_.root/L"mesh"/instance.binding->mesh));pending_.emplace(instance.binding->mesh,prepareTerrain(r.source));out.uploads.push_back(instance.binding->mesh);it=resident_.emplace(instance.binding->mesh,std::move(r)).first;}
  it->second.used=frameIndex_;out.visible.push_back(i);}
 // Eviction after the draw (the visible set of this frame is never evicted).
 for(auto it=resident_.begin();it!=resident_.end();){if(frameIndex_-it->second.used>unseen_){out.evictions.push_back(it->first);for(auto s=subsets_.begin();s!=subsets_.end();)if(s->first.first==it->first)s=subsets_.erase(s);else ++s;it=resident_.erase(it);}else ++it;}
 out.resident=resident_.size();++frameIndex_;return out;}
const std::vector<TerrainSubset>& TerrainWorld::subsets(size_t index){const auto& instance=instances_.at(index);
 const auto key=std::make_pair(instance.binding->mesh,instance.binding);auto found=subsets_.find(key);if(found!=subsets_.end())return found->second;
 const auto& terrain=resident_.at(instance.binding->mesh).source;std::vector<TerrainSubset> out;
 for(size_t subset=0;subset<terrain.materials.size();++subset){const auto& chunk=terrain.materials[subset];
  if(chunk.ranges.size()!=1){gaps_.add(frameIndex_,instance.level,instance.placement.guid,instance.placement.typeId,"terrain range selection",static_cast<long long>(subset),{},instance.binding->mesh);continue;}
  const auto* shader=authoredSubsetShader(*instance.binding,static_cast<uint32_t>(subset),assets_.shaders);
  if(!shader){gaps_.add(frameIndex_,instance.level,instance.placement.guid,instance.placement.typeId,"terrain subset shader absent",static_cast<long long>(subset),{},instance.binding->mesh);continue;}
  bool ok=true;for(const auto id:chunk.palette){auto t=paletteTextures_.find(id);if(t==paletteTextures_.end()){const auto* m=assets_.materials.find(id);t=paletteTextures_.emplace(id,m?resolveDdsTexture(assets_.catalog,m->layers[0].name+".dds"):nullptr).first;}
   if(!t->second){gaps_.add(frameIndex_,instance.level,instance.placement.guid,id,"terrain palette texture absent",static_cast<long long>(subset),shader->name(),instance.binding->mesh);ok=false;break;}}
  if(!ok)continue;
  TerrainSubset s;s.shader=shader;s.effect=ResourceCatalog::normalizeName(shader->effect());s.technique=shader->defaultTechnique();s.range=chunk.ranges[0];s.palette=chunk.palette;out.push_back(std::move(s));}
 return subsets_.emplace(key,std::move(out)).first->second;}
const render::MeshData& TerrainWorld::uploadData(const std::string& mesh)const{return pending_.at(mesh);}
render::TextureData TerrainWorld::paletteTexture(uint32_t id)const{const auto* r=paletteTextures_.at(id);return prepareTexture(readTexture(readAsset(assets_.root/r->name)));}
std::set<std::string> TerrainWorld::residentNames()const{std::set<std::string> out;for(const auto& [name,r]:resident_){(void)r;out.insert(name);}return out;}
const TerrainInstance* TerrainWorld::instanceAt(float x,float z)const{for(const auto& t:instances_){const auto& p=t.placement.position;if(x>=p[0]+t.box[0]&&x<=p[0]+t.box[3]&&z>=p[2]+t.box[2]&&z<=p[2]+t.box[5])return &t;}return nullptr;}
float TerrainWorld::groundAt(float x,float z){const auto* t=instanceAt(x,z);if(!t)throw std::runtime_error("stream camera outside the terrain catalogue");
 auto it=ground_.find(t->binding->mesh);if(it==ground_.end())it=ground_.emplace(t->binding->mesh,readTerrain(readAsset(assets_.root/L"mesh"/t->binding->mesh))).first;
 const auto& v=it->second.vertices;const auto& idx=it->second.indices;const auto& o=t->placement.position;const float lx=x-o[0],lz=z-o[2];float best=-1e30f;
 for(size_t i=0;i+2<idx.size();i+=3){const auto& a=v[idx[i]].position;const auto& b=v[idx[i+1]].position;const auto& c=v[idx[i+2]].position;
  const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;const float u=((b[2]-c[2])*(lx-c[0])+(c[0]-b[0])*(lz-c[2]))/d,w=((c[2]-a[2])*(lx-c[0])+(a[0]-c[0])*(lz-c[2]))/d,r=1-u-w;
  if(u<-1e-4f||w<-1e-4f||r<-1e-4f)continue;best=std::max(best,u*a[1]+w*b[1]+r*c[1]);}
 if(best<-1e29f)throw std::runtime_error("stream camera: no terrain triangle under the eye");return best+o[1];}
// ---- props: RegionRenderer::Impl::draw, streaming + tolerant ----
struct PropWorld::Impl {
 const Assets& a;GapLog& gaps;const PropOptions options;std::string gapLevel;size_t toleratedGaps=0;uint64_t frame=0;
 struct MeshInfo {std::array<float,6> box;std::vector<MeshSubsetRange> ranges;std::optional<std::array<float,3>> normals;std::vector<std::array<float,4>> spheres;};   // spheres: per range (local centre, radius), PERF P5 per-subset clipping
 struct Mesh {std::vector<MeshSubsetRange> ranges;uint64_t used=0,bytes=0;};
 std::map<std::string,MeshInfo> meshInfo;std::map<uint32_t,unsigned> positionPrograms;
 std::map<std::string,Mesh> meshes;std::map<uint32_t,bool> textures;std::map<uint32_t,uint64_t> textureUse,textureBytes;std::map<std::string,const ShaderDefinition*> effects;std::map<std::string,uint64_t> effectUse;
 uint64_t meshBytesTotal=0,textureBytesTotal=0;
 std::map<std::string,render::MeshData> pendingMeshes;std::map<uint32_t,render::TextureData> pendingTextures;
 struct PageIndex {std::vector<LevelObject> objects;std::unique_ptr<PropSpatialIndex> index;float windCap=1;std::vector<uint8_t> nonRigid;std::vector<const ObjectRenderBinding*> bindings;std::vector<Mat> worlds;std::vector<uint8_t> worldValid;};std::map<const Level*,PageIndex> pageIndexes;
 std::map<std::pair<const ObjectRenderBinding*,uint32_t>,const ShaderDefinition*> subsetShaderCache;std::map<std::string,const ResourceRecord*,std::less<>> textureResolutionCache;
 // PERF P2 (reports/perf_judder): per-binding .ter test and per-shader normalized effect name resolved once, not per object/subset.
 std::map<const ObjectRenderBinding*,bool> terrainBinding;std::map<const ShaderDefinition*,std::string> effectNames;
 bool isTerrain(const ObjectRenderBinding& b){const auto f=terrainBinding.find(&b);if(f!=terrainBinding.end())return f->second;const bool t=std::filesystem::path(b.mesh).extension()==".ter";terrainBinding.emplace(&b,t);return t;}
 const std::string& effectName(const ShaderDefinition& s){auto f=effectNames.find(&s);if(f==effectNames.end())f=effectNames.emplace(&s,ResourceCatalog::normalizeName(s.effect())).first;return f->second;}
 // ---- PERF P5: static per-binding / per-subset resolution (see draw) ----
 struct SubsetPlan {const ShaderDefinition* shader=nullptr;const std::string* file=nullptr;std::string gapText;const ResourceRecord* resource=nullptr;
  uint32_t id=0;bool unsupported=false,modWater=false,contractFail=false,ink=false,inkTimeParams=false,metal=false,water=false,timeParams=false,wind=false,vegetation=false,waterUsable=true;
  std::vector<std::pair<uint32_t,const ResourceRecord*>> layers;};
 ObjectClipping clipping;std::array<float,3> eye{};
 JobPool* pool=nullptr;   // PERF P7: owner's worker pool (PropWorld::jobPool); null = serial
 struct BindingPlan {bool terrain=false,programReady=false,sphereReady=false;std::array<float,3> centre{};float radius=0;unsigned program=0;const MeshInfo* info=nullptr;const std::array<float,6>* authoredBounds=nullptr;Mesh* mesh=nullptr;uint64_t meshGeneration=0;std::vector<SubsetPlan> subsets;};
 std::vector<PropDraw> recycled;size_t drawsUsed=0;uint32_t subsetIds=0;
 // Next draw slot: an existing element is reset field by field (std::string assignment reuses its capacity); committed by ++drawsUsed.
 PropDraw& nextDraw(PropFrame& out){if(drawsUsed==out.draws.size())out.draws.emplace_back();auto& d=out.draws[drawsUsed];
  d.shader=nullptr;d.guid=d.texture=0;d.range={};d.metal=d.water=d.windBounds=d.timeParams=d.wind=d.enhancedWater=false;d.hasTexture=true;d.bounds={};d.layers.clear();d.meshKey=nullptr;d.subsetId=0;return d;}
 std::unordered_map<const ObjectRenderBinding*,BindingPlan> bindingPlans;std::unordered_map<const ShaderDefinition*,uint64_t> effectMarked;uint64_t meshGeneration=1;size_t lastDrawCount=0;
 BindingPlan& bindingPlan(const ObjectRenderBinding& binding,uint32_t typeId){auto f=bindingPlans.find(&binding);if(f!=bindingPlans.end())return f->second;
  BindingPlan p;p.terrain=isTerrain(binding);p.authoredBounds=a.bounds.find(typeId);return bindingPlans.emplace(&binding,std::move(p)).first->second;}
 // effectUse[name]=frame + first-use create: idempotent within a frame, so once per shader per frame is the same result.
 void markEffect(const ShaderDefinition& shader,PropFrame& out){auto& last=effectMarked[&shader];if(last==frame+1)return;last=frame+1;
  effectUse[shader.name()]=frame;if(!effects.count(shader.name())){effects[shader.name()]=&shader;out.effectCreates.push_back(shader.name());}}
 SubsetPlan subsetPlan(const ObjectRenderBinding& binding,const MeshSubsetRange& range){
  static const std::set<std::string> supported{"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq","treepineshadervp.teq","treepineshader.teq","sfx_nolight_textureanim_16f.teq","water_coast.teq","water_mud.teq","armoursharp.teq","prop_alphametal.teq","alphaglow.teq","wavebanner.teq","wavehangbanner.teq"};
  static const std::string noEffect;SubsetPlan p;p.id=++subsetIds;const auto* shader=subsetShader(binding,range.attribute);p.shader=shader;
  const std::string& effectFile=shader?effectName(*shader):noEffect;p.file=&effectFile;
  const bool modWater=shader&&options.enhancedWater&&options.enhancedWater(effectFile);
  const bool modProp=shader&&options.enhancedProps&&(effectFile=="alphaglowmetal.teq"||effectFile=="sailshader.teq"||effectFile=="armoursharp_cw.teq"||effectFile=="tarshader.teq");
  if(!shader||(!supported.count(effectFile)&&!modWater&&!modProp)){p.unsupported=true;p.gapText=shader?shader->name()+" effect="+shader->effect():std::string("<no authored shader>");return p;}
  const auto& file=effectFile;
  if(modWater){p.modWater=true;const auto* override=authoredTextureOverride(binding,range.attribute,0);p.resource=override&&!override->authoredName.empty()?resolvedTexture(override->authoredName):nullptr;return p;}
  const bool water=file=="water_coast.teq"||file=="water_mud.teq",metal=file=="armoursharp.teq"||file=="prop_alphametal.teq"||(modProp&&(file=="alphaglowmetal.teq"||file=="armoursharp_cw.teq"));
  const bool tex0Only=file=="alphaglow.teq"||file=="wavebanner.teq"||file=="wavehangbanner.teq"||(modProp&&file=="tarshader.teq");
  if(!water&&((tex0Only?(shader->textures.empty()||shader->textures.size()>2):shader->textures.size()!=(metal?2u:1u))||shader->textures[0].slot!=0||shader->textures[0].name!="SF_DEFAULT"||shader->textures[0].type!="SF2DTEXTURE")){p.contractFail=true;return p;}
  p.metal=metal;p.water=water;
  const auto* override=authoredTextureOverride(binding,range.attribute,0);p.resource=override&&!override->authoredName.empty()?resolvedTexture(override->authoredName):nullptr;
  if(!p.resource&&options.enhancedProps&&override&&override->authoredName.empty()){p.ink=true;p.inkTimeParams=file=="prop_alphametal.teq"||file=="sfx_nolight_textureanim_16f.teq"||file=="alphaglow.teq";return p;}
  p.timeParams=file=="prop_alphametal.teq"||file=="sfx_nolight_textureanim_16f.teq"||file=="alphaglow.teq"||water||modProp;p.wind=modProp&&file=="sailshader.teq";
  if(water){for(const auto& layer:shader->textures){const auto* named=layer.type=="SF2DTEXTURE"&&layer.name!="SF_DEFAULT"?resolvedTexture(layer.name):nullptr;if(!named&&layer.type=="SF2DTEXTURE"&&layer.name!="SF_DEFAULT")named=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));if(!named){p.waterUsable=false;break;}}
   if(p.waterUsable)for(const auto& layer:shader->textures){const auto* named=resolvedTexture(layer.name);if(!named)named=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));
    if(!named)throw std::runtime_error("water layer resolution: "+layer.name);p.layers.push_back({layer.slot,named});}}
  p.vegetation=file=="treepineshadervp.teq"||file=="treepineshader.teq"||file=="wavebanner.teq"||file=="wavehangbanner.teq";
  return p;}
 Impl(const Assets& assets,GapLog& g,PropOptions o):a(assets),gaps(g),options(o){if(options.retainWithinBudget&&(!options.gpuByteBudget||!options.effectCacheLimit))throw std::runtime_error("warm prop residency requires bounded byte/effect budgets");}
 void gap(uint32_t guid,uint32_t typeId,const char* reason,long long subset=-1,const std::string& shader={},const std::string& mesh={}){gaps.add(frame,gapLevel,guid,typeId,reason,subset,shader,mesh);}
 bool tolerate(uint32_t guid,uint32_t typeId,const char* reason,long long subset=-1,const std::string& shader={},const std::string& mesh={}){++toleratedGaps;gap(guid,typeId,reason,subset,shader,mesh);return true;}
 const ShaderDefinition* subsetShader(const ObjectRenderBinding& object,uint32_t subset){const auto key=std::make_pair(&object,subset);const auto f=subsetShaderCache.find(key);if(f!=subsetShaderCache.end())return f->second;const auto* r=authoredSubsetShader(object,subset,a.shaders);subsetShaderCache.emplace(key,r);return r;}
 const ResourceRecord* resolvedTexture(const std::string& name){const auto f=textureResolutionCache.find(name);if(f!=textureResolutionCache.end())return f->second;const auto* r=resolveDdsTexture(a.catalog,name);textureResolutionCache.emplace(name,r);return r;}
 unsigned programs(const ObjectRenderBinding& binding,const MeshInfo& info){const auto f=positionPrograms.find(binding.typeId);if(f!=positionPrograms.end())return f->second;
  unsigned result=0;for(const auto& range:info.ranges){const auto* shader=subsetShader(binding,range.attribute);const unsigned program=shader?propPositionProgram(ResourceCatalog::normalizeName(shader->effect())):0;if(!program){result=0;break;}result|=program;}
  positionPrograms.emplace(binding.typeId,result);return result;}
 static MeshInfo infoOf(const StaticMesh& source){MeshInfo value{{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f},{},propNormalExtent(source)};for(const auto& p:source.positions)for(size_t k=0;k<3;++k){value.box[k]=std::min(value.box[k],p[k]);value.box[k+3]=std::max(value.box[k+3],p[k]);}
  for(size_t i=0;i<source.materials.size();++i)value.ranges.push_back(meshSubsetRange(source,i));
  for(const auto& r:value.ranges){std::array<float,6> b{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(size_t v=r.firstVertex;v<size_t(r.firstVertex)+r.vertexCount&&v<source.positions.size();++v)for(size_t k=0;k<3;++k){b[k]=std::min(b[k],source.positions[v][k]);b[k+3]=std::max(b[k+3],source.positions[v][k]);}
   if(b[0]>b[3]){value.spheres.push_back({0,0,0,-1});continue;}const float x=b[3]-b[0],y=b[4]-b[1],z=b[5]-b[2];value.spheres.push_back({(b[0]+b[3])*.5f,(b[1]+b[4])*.5f,(b[2]+b[5])*.5f,.5f*std::sqrt(x*x+y*y+z*z)});}
  return value;}
 const MeshInfo& metadata(const ObjectRenderBinding& binding){auto f=meshInfo.find(binding.mesh);if(f!=meshInfo.end())return f->second;const auto source=readStaticMesh(readAsset(a.root/L"mesh"/binding.mesh));
  if(source.animated||source.positions.empty())throw std::runtime_error("spatial prop requires static positions");return meshInfo.emplace(binding.mesh,infoOf(source)).first->second;}
 std::vector<bool> spatialSelection(const Level& page,const Mat& view,const render::EnvironmentLighting& lighting){auto& cached=pageIndexes[&page];
  const float windCap=propWindCap(lighting);
  const auto equal=[](const LevelObject& x,const LevelObject& y){return x.guid==y.guid&&x.space==y.space&&x.typeId==y.typeId&&x.flags==y.flags&&x.position==y.position&&x.rotation==y.rotation;};
  if(!cached.index||(windCap>cached.windCap&&windCap>0)||cached.objects.size()!=page.objects.size()||!std::equal(cached.objects.begin(),cached.objects.end(),page.objects.begin(),equal)){
   cached.windCap=std::max(windCap,1.f);cached.nonRigid.assign(page.objects.size(),0);size_t at=0;
   std::vector<PropSpatialIndex::Entry> entries;entries.reserve(page.objects.size());
   for(const auto& object:page.objects){PropSpatialIndex::Entry entry;const auto* binding=a.bindings.find(object.typeId);
    if(binding&&!object.space&&!object.flags&&!isTerrain(*binding)){const MeshInfo* found=nullptr;try{found=&metadata(*binding);}catch(const std::runtime_error&){}
     if(!found){entries.push_back(entry);++at;continue;}const auto program=programs(*binding,*found);
     if(program==propRigid)entry=PropSpatialIndex::placed(found->box,placementMatrix(object));
     else if(program){entry=propShaderConservativeEntry(found->box,program,found->normals,a.bounds.find(object.typeId),placementMatrix(object),cached.windCap);cached.nonRigid[at]=entry.bounded?1:0;}}
    entries.push_back(entry);++at;}
   cached.index=std::make_unique<PropSpatialIndex>(std::move(entries));cached.objects=page.objects;
   cached.bindings.clear();cached.worlds.assign(page.objects.size(),Mat{});cached.worldValid.assign(page.objects.size(),0);   // PERF P5: per-object binding + placement, once per page index
   for(size_t i=0;i<page.objects.size();++i){cached.bindings.push_back(a.bindings.find(page.objects[i].typeId));try{cached.worlds[i]=placementMatrix(page.objects[i]);cached.worldValid[i]=1;}catch(const std::exception&){}}}
  auto result=cached.index->visible(view);
  if(windCap<0)for(size_t i=0;i<result.size();++i)if(cached.nonRigid[i])result[i]=true;   // non-finite wind this frame: the exact law keeps them visible
  return result;}
 void markTexture(uint32_t id,const render::TextureData& data,PropFrame& out){textures[id]=true;const auto bytes=stream11::textureBytes(data);textureBytes[id]=bytes;textureBytesTotal+=bytes;pendingTextures[id]=data;out.textureUploads.push_back(id);++out.stats.textureUploads;}
 void dropTexture(uint32_t id,PropFrame& out){const auto it=textureBytes.find(id);if(it!=textureBytes.end()){textureBytesTotal-=it->second;textureBytes.erase(it);}textures.erase(id);out.textureEvictions.push_back(id);++out.stats.textureEvictions;}
 PropFrame draw(const std::vector<PageView>& pageViews,const Mat& view,const render::EnvironmentLighting& lighting){
  PropFrame out;auto& stats=out.stats;pendingMeshes.clear();pendingTextures.clear();
  std::vector<const Level*> pages;for(const auto& v:pageViews){if(!v.level)throw std::runtime_error("null world prop page");if(v.present&&v.present->size()!=v.level->objects.size())throw std::runtime_error("level presence mask size mismatch");pages.push_back(v.level);}
  for(auto it=pageIndexes.begin();it!=pageIndexes.end();)if(std::find(pages.begin(),pages.end(),it->first)==pages.end())it=pageIndexes.erase(it);else ++it;
  using perfClock=std::chrono::steady_clock;const auto msSince=[](perfClock::time_point t){return std::chrono::duration<double,std::milli>(perfClock::now()-t).count();};const auto walkStart=perfClock::now();
  // PERF P5: the walk below makes exactly the decisions of the per-subset resolution it replaced (same draws, same order,
  // same uploads/marks/gaps/counters); only the static parts (binding -> shader/effect/contract/texture resource, mesh
  // metadata, culling program, authored bounds) are resolved once per binding (plan), the page's bindings and placement
  // matrices once per page index, and effect marks once per shader per frame.
  out.draws=std::move(recycled);recycled.clear();drawsUsed=0;   // PERF P5: the previous frame's PropDraw slots (string capacity kept)
  if(out.draws.capacity()<lastDrawCount)out.draws.reserve(lastDrawCount+lastDrawCount/8+16);
  // PERF P7: the per-object rejections that only READ cached state (presence, page tree, plan-based object clipping and
  // frustum/shader bounds) run on the worker pool in fixed blocks; the serial pass then visits the surviving objects in
  // page/block order and makes every stateful decision (plans, gaps, residency, uploads, draws) exactly as before.
  // An object whose plan is not ready yet goes to the serial pass unjudged. Same draws, same order, same counters.
  struct Block {size_t page=0,begin=0,end=0;std::vector<uint32_t> keep;size_t notInserted=0,culled=0,spatial=0,clipped=0;};
  std::vector<const PageIndex*> caches;std::vector<std::vector<bool>> visibles;caches.reserve(pageViews.size());visibles.reserve(pageViews.size());
  for(const auto& pageView:pageViews){const auto spatialStart=perfClock::now();visibles.push_back(spatialSelection(*pageView.level,view,lighting));out.spatialMs+=msSince(spatialStart);caches.push_back(&pageIndexes[pageView.level]);}
  std::vector<Block> blocks;constexpr size_t blockSize=1024;
  for(size_t pi=0;pi<pageViews.size();++pi){const size_t n=pageViews[pi].level->objects.size();for(size_t b=0;b<n;b+=blockSize){Block blk;blk.page=pi;blk.begin=b;blk.end=std::min(n,b+blockSize);blocks.push_back(std::move(blk));}}
  constexpr uint32_t judged=0x80000000u;
  const auto cull=[&](size_t bi){auto& blk=blocks[bi];const auto& pv=pageViews[blk.page];const auto& objects=pv.level->objects;const auto& visible=visibles[blk.page];const auto& cache=*caches[blk.page];
   for(size_t index=blk.begin;index<blk.end;++index){
    if(pv.present&&!(*pv.present)[index]){++blk.notInserted;continue;}
    if(!visible[index]){++blk.culled;++blk.spatial;continue;}
    const auto& object=objects[index];const auto* binding=cache.bindings[index];
    const auto found=binding?bindingPlans.find(binding):bindingPlans.end();
    if(found==bindingPlans.end()){blk.keep.push_back(static_cast<uint32_t>(index));continue;}
    const auto& plan=found->second;if(plan.terrain)continue;
    if(object.space||object.flags||!cache.worldValid[index]||!plan.info||!plan.programReady||(clipping.enabled&&!plan.sphereReady)){blk.keep.push_back(static_cast<uint32_t>(index));continue;}
    const auto& world=cache.worlds[index];const auto& info=*plan.info;
    if(clipping.enabled&&std::isfinite(plan.radius)&&plan.radius<=clipping.maxRadius){const auto c=transformPosition(world,plan.centre);const float dx=c[0]-eye[0],dy=c[1]-eye[1],dz=c[2]-eye[2];const float reach=std::max(clipping.k*plan.radius,clipping.minDistance);
     if(dx*dx+dy*dy+dz*dz>=reach*reach){++blk.culled;++blk.clipped;continue;}}
    if(plan.program==propRigid){if(!boxVisible(info.box,world,view)){++blk.culled;continue;}}
    else{const auto box=propShaderWorldBounds(info.box,plan.program,info.normals,plan.authoredBounds,world,lighting);static constexpr Mat identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};if(box&&!boxVisible(*box,identity,view)){++blk.culled;continue;}}
    blk.keep.push_back(static_cast<uint32_t>(index)|judged);}};
  const auto cullStart=perfClock::now();
  if(pool&&blocks.size()>1)pool->run(blocks.size(),cull);else for(size_t bi=0;bi<blocks.size();++bi)cull(bi);
  out.cullMs=msSince(cullStart);
  for(const auto& blk:blocks){stats.notInserted+=blk.notInserted;stats.culledInstances+=blk.culled;out.spatialRejected+=blk.spatial;out.clippedInstances+=blk.clipped;}
  size_t blockIndex=0;
  for(size_t pi=0;pi<pageViews.size();++pi){const auto& pageView=pageViews[pi];const auto* page=pageView.level;gapLevel=pageView.name;const auto& pageCache=*caches[pi];
   for(;blockIndex<blocks.size()&&blocks[blockIndex].page==pi;++blockIndex)for(const uint32_t entry:blocks[blockIndex].keep){const size_t index=entry&~judged;const bool passed=(entry&judged)!=0;const auto& object=page->objects[index];
    const auto* binding=pageCache.bindings[index];if(!binding){++stats.unresolvedInstances;gap(object.guid,object.typeId,"unresolved type");continue;}
    auto& plan=bindingPlan(*binding,object.typeId);
    if(plan.terrain)continue;
    if(object.space||object.flags){++stats.unresolvedInstances;gap(object.guid,object.typeId,"unsupported space or flags",-1,{},binding->mesh);continue;}
    const auto& world=pageCache.worldValid[index]?pageCache.worlds[index]:(placementMatrix(object),pageCache.worlds[index]);   // invalid: rethrows as before
    std::unique_ptr<StaticMesh> meshSource;
    if(!passed){
    if(!plan.info){auto info=meshInfo.find(binding->mesh);
     if(info==meshInfo.end()){
      try{meshSource=std::make_unique<StaticMesh>(readStaticMesh(readAsset(a.root/L"mesh"/binding->mesh)));}catch(const std::exception& e){tolerate(object.guid,object.typeId,"mesh unreadable",-1,e.what(),binding->mesh);++stats.unresolvedInstances;continue;}
      if(meshSource->animated){tolerate(object.guid,object.typeId,"animated mesh needs actor path",-1,{},binding->mesh);++stats.unresolvedInstances;continue;}
      if(meshSource->positions.empty()){tolerate(object.guid,object.typeId,"mesh has no positions",-1,{},binding->mesh);++stats.unresolvedInstances;continue;}
      info=meshInfo.emplace(binding->mesh,infoOf(*meshSource)).first;}
     plan.info=&info->second;}
    const auto& info=*plan.info;
    if(clipping.enabled){if(!plan.sphereReady){const auto& b=info.box;plan.centre={(b[0]+b[3])*.5f,(b[1]+b[4])*.5f,(b[2]+b[5])*.5f};const float x=b[3]-b[0],y=b[4]-b[1],z=b[5]-b[2];plan.radius=.5f*std::sqrt(x*x+y*y+z*z);plan.sphereReady=true;}
     if(std::isfinite(plan.radius)&&plan.radius<=clipping.maxRadius){const auto c=transformPosition(world,plan.centre);const float dx=c[0]-eye[0],dy=c[1]-eye[1],dz=c[2]-eye[2];const float reach=std::max(clipping.k*plan.radius,clipping.minDistance);
      if(dx*dx+dy*dy+dz*dz>=reach*reach){++stats.culledInstances;++out.clippedInstances;continue;}}}
    {if(!plan.programReady){plan.program=programs(*binding,info);plan.programReady=true;}const auto program=plan.program;
     if(program==propRigid){if(!boxVisible(info.box,world,view)){++stats.culledInstances;continue;}}
     else{const auto box=propShaderWorldBounds(info.box,program,info.normals,plan.authoredBounds,world,lighting);static constexpr Mat identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};if(box&&!boxVisible(*box,identity,view)){++stats.culledInstances;continue;}}}
    }   // !passed
    const auto& info=*plan.info;
    Mesh* resident=plan.mesh&&plan.meshGeneration==meshGeneration?plan.mesh:nullptr;
    if(!resident){auto found=meshes.find(binding->mesh);if(found==meshes.end()){
      if(!meshSource)meshSource=std::make_unique<StaticMesh>(readStaticMesh(readAsset(a.root/L"mesh"/binding->mesh)));
      auto data=prepareMesh(*meshSource);Mesh mesh;mesh.ranges=info.ranges;mesh.bytes=meshBytes(data);meshBytesTotal+=mesh.bytes;pendingMeshes[binding->mesh]=std::move(data);out.meshUploads.push_back(binding->mesh);
      found=meshes.emplace(binding->mesh,std::move(mesh)).first;++stats.meshUploads;}
     resident=&found->second;plan.mesh=resident;plan.meshGeneration=meshGeneration;}
    resident->used=frame;bool drawn=false;
    if(plan.subsets.size()!=resident->ranges.size()){plan.subsets.clear();for(const auto& range:resident->ranges)plan.subsets.push_back(subsetPlan(*binding,range));}
    for(size_t ri=0;ri<resident->ranges.size();++ri){const auto& range=resident->ranges[ri];const auto& sp=plan.subsets[ri];const auto* shader=sp.shader;
     if(sp.unsupported){++stats.unsupportedSubsets;gap(object.guid,object.typeId,"shader integration pending",range.attribute,sp.gapText,binding->mesh);continue;}
     // Per-subset object clipping (mw 013b14f0: subset sphere radius <= 100, radius/distance <= 1/k, distance >= 10).
     if(clipping.enabled&&ri<info.spheres.size()){const auto& sph=info.spheres[ri];if(sph[3]>=0&&sph[3]<=clipping.maxRadius){const auto c=transformPosition(world,{sph[0],sph[1],sph[2]});
       const float dx=c[0]-eye[0],dy=c[1]-eye[1],dz=c[2]-eye[2];const float reach=std::max(clipping.k*sph[3],clipping.minDistance);if(dx*dx+dy*dy+dz*dz>=reach*reach){++out.clippedSubsets;continue;}}}
     const auto& file=*sp.file;
     if(sp.modWater){   // mod_water: geometry + world + optional authored texture; no original-material contract
      PropDraw& d=nextDraw(out);d.shader=shader;d.mesh=binding->mesh;d.meshKey=&binding->mesh;d.effect=file;d.level=gapLevel;d.guid=object.guid;d.range=range;d.world=world;d.enhancedWater=true;d.hasTexture=false;
      if(const auto* resource=sp.resource){bool ok=true;if(!textures.count(resource->id)){try{markTexture(resource->id,prepareTexture(readTexture(readAsset(a.root/resource->name))),out);}catch(const std::runtime_error&){ok=false;}}
       if(ok){textureUse[resource->id]=frame;d.texture=resource->id;d.hasTexture=true;}}
      markEffect(*shader,out);
      ++drawsUsed;++stats.subsets;drawn=true;continue;}
     if(sp.contractFail){tolerate(object.guid,object.typeId,"material contract differs from recovered direct-texture path",range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;continue;}
     if(sp.ink){   // authored empty name (ink): black 1x1, = D3D9 NULL stage
      if(!textures.count(inkTextureId)){render::TextureData ink;ink.width=ink.height=ink.mips=1;ink.format=render::PixelFormat::Bgra8Unorm;render::Surface su;su.width=su.height=1;su.rowBytes=4;su.rows=1;su.bytes={0,0,0,255};ink.surfaces.push_back(su);markTexture(inkTextureId,ink,out);}
      textureUse[inkTextureId]=frame;markEffect(*shader,out);
      PropDraw& d=nextDraw(out);d.shader=shader;d.mesh=binding->mesh;d.meshKey=&binding->mesh;d.effect=file;d.level=gapLevel;d.guid=object.guid;d.texture=inkTextureId;d.subsetId=sp.id;d.range=range;d.world=world;d.metal=sp.metal;
      d.timeParams=sp.inkTimeParams;++drawsUsed;++stats.subsets;drawn=true;continue;}
     const auto* resource=sp.resource;
     if(!resource){++stats.missingTextures;gap(object.guid,object.typeId,"empty or missing explicit texture",range.attribute,shader->name(),binding->mesh);continue;}
     if(!textures.count(resource->id)){render::TextureData data;try{data=prepareTexture(readTexture(readAsset(a.root/resource->name)));}catch(const std::runtime_error& e){tolerate(object.guid,object.typeId,"texture unreadable",range.attribute,e.what(),binding->mesh);++stats.missingTextures;continue;}
      markTexture(resource->id,data,out);}
     textureUse[resource->id]=frame;markEffect(*shader,out);
     PropDraw& d=nextDraw(out);d.shader=shader;d.mesh=binding->mesh;d.meshKey=&binding->mesh;d.effect=file;d.level=gapLevel;d.guid=object.guid;d.texture=resource->id;d.subsetId=sp.id;d.range=range;d.world=world;d.metal=sp.metal;d.water=sp.water;
     d.timeParams=sp.timeParams;d.wind=sp.wind;
     if(sp.water){if(!sp.waterUsable){tolerate(object.guid,object.typeId,"water layer type or authored layer missing",range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;continue;}
      std::string waterLayerError;
      for(size_t li=0;li<sp.layers.size();++li){const auto* named=sp.layers[li].second;
       if(!textures.count(named->id)){render::TextureData data;try{const auto bytes=readAsset(a.root/named->name);data=prepareTexture(bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?bmp::decodeLegacy(bytes):readTexture(bytes));}catch(const std::runtime_error& e){waterLayerError=named->name+": "+e.what();break;}
        markTexture(named->id,data,out);}
       textureUse[named->id]=frame;d.layers.push_back({sp.layers[li].first,named->id});}
      if(!waterLayerError.empty()){tolerate(object.guid,object.typeId,("unreadable water layer "+waterLayerError).c_str(),range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;continue;}}
     if(sp.vegetation){const auto* box=plan.authoredBounds;
      if(!box||(*box)[4]<=(*box)[1]){tolerate(object.guid,object.typeId,"vegetation/banner without authored nonzero-height bounds",range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;continue;}
      d.windBounds=true;d.timeParams=true;d.bounds=*box;}
     ++drawsUsed;++stats.subsets;drawn=true;}
    if(drawn)++stats.instances;}}
  out.draws.resize(drawsUsed);lastDrawCount=out.draws.size();
  out.objectsMs=msSince(walkStart)-out.spatialMs;const auto lifetimeStart=perfClock::now();
  // Lifetime order of RegionRenderer: two-unseen-frame expiry (diagnostic) or warm effect LRU, then the byte budget.
  if(!options.retainWithinBudget){
   for(auto it=meshes.begin();it!=meshes.end();){if(frame-it->second.used>2){++meshGeneration;meshBytesTotal-=it->second.bytes;out.meshEvictions.push_back(it->first);it=meshes.erase(it);++stats.meshEvictions;}else ++it;}
   for(auto it=textures.begin();it!=textures.end();){const auto used=textureUse.find(it->first);
    if(used!=textureUse.end()&&frame-used->second>2){const auto id=it->first;textureUse.erase(used);++it;dropTexture(id,out);}else ++it;}
   for(auto it=effects.begin();it!=effects.end();){const auto used=effectUse.find(it->first);if(used!=effectUse.end()&&frame-used->second>2){effectUse.erase(used);out.effectEvictions.push_back(it->first);it=effects.erase(it);++stats.effectEvictions;}else ++it;}}
  if(options.retainWithinBudget&&effects.size()>options.effectCacheLimit){std::vector<std::pair<uint64_t,std::string>> order;
   for(const auto& [name,e]:effects){(void)e;const auto used=effectUse.find(name);if(used!=effectUse.end()&&used->second!=frame)order.emplace_back(used->second,name);}
   std::sort(order.begin(),order.end());for(const auto& [used,name]:order){(void)used;if(effects.size()<=options.effectCacheLimit)break;effectUse.erase(name);effects.erase(name);out.effectEvictions.push_back(name);++stats.effectEvictions;}}
  if(options.gpuByteBudget&&meshBytesTotal+textureBytesTotal>options.gpuByteBudget){std::vector<std::tuple<uint64_t,int,std::string,uint32_t>> order;
   for(const auto& [name,mesh]:meshes)if(mesh.used!=frame)order.emplace_back(mesh.used,0,name,0);
   for(const auto& [id,t]:textures){(void)t;const auto used=textureUse.find(id);if(used!=textureUse.end()&&used->second!=frame)order.emplace_back(used->second,1,std::string(),id);}
   std::sort(order.begin(),order.end());
   for(const auto& [used,kind,name,id]:order){(void)used;if(meshBytesTotal+textureBytesTotal<=options.gpuByteBudget)break;
    if(kind==0){++meshGeneration;auto it=meshes.find(name);meshBytesTotal-=it->second.bytes;meshes.erase(it);out.meshEvictions.push_back(name);++stats.meshEvictions;}
    else{textureUse.erase(id);dropTexture(id,out);}
    ++stats.budgetEvictions;}}
  out.lifetimeMs=msSince(lifetimeStart);++frame;stats.cachedMeshes=meshes.size();stats.cachedTextures=textures.size();stats.cachedEffects=effects.size();stats.meshBytes=meshBytesTotal;stats.textureBytes=textureBytesTotal;stats.toleratedGaps=toleratedGaps;gapLevel.clear();
  return out;}
};
PropWorld::PropWorld(const Assets& assets,GapLog& gaps,PropOptions options):impl_(std::make_unique<Impl>(assets,gaps,options)){}
PropWorld::~PropWorld()=default;
void PropWorld::textureBytesOverride(uint32_t id,uint64_t bytes){auto& m=*impl_;const auto it=m.textureBytes.find(id);if(it==m.textureBytes.end())return;m.textureBytesTotal=m.textureBytesTotal-it->second+bytes;it->second=bytes;}
void PropWorld::objectClipping(const ObjectClipping& clipping,const std::array<float,3>& eye){impl_->clipping=clipping;impl_->eye=eye;}
void PropWorld::jobPool(JobPool* pool){impl_->pool=pool;}
void PropWorld::recycle(std::vector<PropDraw>&& draws){impl_->recycled=std::move(draws);}
PropFrame PropWorld::frame(const std::vector<PageView>& pages,const Mat& viewProjection,const render::EnvironmentLighting& lighting){return impl_->draw(pages,viewProjection,lighting);}
const render::MeshData& PropWorld::meshData(const std::string& mesh)const{return impl_->pendingMeshes.at(mesh);}
const render::TextureData& PropWorld::textureData(uint32_t id)const{return impl_->pendingTextures.at(id);}
const ShaderDefinition& PropWorld::effectShader(const std::string& name)const{return *impl_->effects.at(name);}
render::TextureData PropWorld::environment()const{const auto& a=impl_->a;const auto bytes=readAsset(a.port/L"out/assets/scene_environment.bin");BinaryReader r(bytes);if(r.u32()!=0x4e454644||r.u32()!=1)throw std::runtime_error("invalid scene environment");
 const auto size=r.count(1);if(size>4096)throw std::runtime_error("environment name limit");const auto chars=r.take(size);r.end();const std::string name(chars.begin(),chars.end());
 const auto* resource=resolveDdsTexture(a.catalog,name);if(!resource)resource=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(name));if(!resource)throw std::runtime_error("authored environment map absent");
 auto out=prepareTexture(readTexture(readAsset(a.root/resource->name)));if(!out.cube)throw std::runtime_error("authored environment map is not a cube");return out;}
std::set<std::string> PropWorld::residentMeshes()const{std::set<std::string> s;for(const auto& [n,m]:impl_->meshes){(void)m;s.insert(n);}return s;}
std::set<uint32_t> PropWorld::residentTextures()const{std::set<uint32_t> s;for(const auto& [n,m]:impl_->textures){(void)m;s.insert(n);}return s;}
std::set<std::string> PropWorld::residentEffects()const{std::set<std::string> s;for(const auto& [n,m]:impl_->effects){(void)m;s.insert(n);}return s;}
}
