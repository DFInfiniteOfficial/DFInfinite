#include "mod_trees.hpp"
#include "asset_io.hpp"
#include "world_transform.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "bitmap.hpp"
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include "../../native/df64_paths.hpp"
namespace df64::modtrees {
namespace {
std::string lower(std::string s){std::transform(s.begin(),s.end(),s.begin(),[](unsigned char c){return static_cast<char>(std::tolower(c));});return s;}
bool flag(const std::string& raw,const char* what){const auto l=lower(raw);if(l=="1"||l=="true"||l=="on"||l=="enhanced")return true;if(l=="0"||l=="false"||l=="off"||l=="classic")return false;
 throw std::runtime_error(std::string("invalid ")+what+" '"+raw+"' (0|1|classic|enhanced)");}
const char* envValue(const char* name){
#ifdef _MSC_VER
 static thread_local char buffer[64];size_t n=0;if(getenv_s(&n,buffer,sizeof buffer,name)!=0||n==0)return nullptr;return buffer;
#else
 return std::getenv(name);
#endif
}
bool hasAny(const std::string& s,std::initializer_list<const char*> words){for(const auto* w:words)if(s.find(w)!=std::string::npos)return true;return false;}
std::array<float,6> emptyBox(){return {1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};}
// TEXCOORD0 FLOAT2 from the authored vertex declaration (the only layout the original tree / cutout meshes use).
bool texcoordOffset(const StaticMesh& m,uint32_t& offset){for(const auto& e:m.declaration)if(e.stream==0&&e.usage==5&&e.usageIndex==0&&e.type==1){offset=e.offset;return true;}return false;}
std::array<float,2> uvAt(const StaticMesh& m,uint32_t offset,uint32_t v){std::array<float,2> uv{};std::memcpy(uv.data(),m.vertexBytes.data()+size_t(v)*m.stride+offset,8);return uv;}
}
Switch resolveSwitch(const char* enhanced,const char* trees){Switch s;std::string source;
 if(enhanced){s.trees=flag(enhanced,"DF64_ENHANCED");source="DF64_ENHANCED";}
 if(trees){s.trees=flag(trees,"DF64_TREE_TEXTURES");source+=std::string(source.empty()?"":" ")+"DF64_TREE_TEXTURES";}
 if(!source.empty())s.source=source;return s;}
Switch switchFromEnvironment(){const char* e=envValue("DF64_ENHANCED");const std::string enhanced=e?e:"";const char* t=envValue("DF64_TREE_TEXTURES");
 return resolveSwitch(e?enhanced.c_str():nullptr,t);}
std::filesystem::path OverrideTable::defaultRoot(){return df64path::port()/L"assets_enhanced";}
OverrideTable OverrideTable::load(const std::filesystem::path& root){OverrideTable t;std::ifstream in(root/L"trees"/L"overrides.tsv");if(!in)return t;std::string line;size_t number=0;
 while(std::getline(in,line)){++number;if(!line.empty()&&line.back()=='\r')line.pop_back();if(line.empty()||line[0]=='#')continue;std::istringstream s(line);std::string original,file,kind;
  if(!std::getline(s,original,'\t')||!std::getline(s,file,'\t')||!std::getline(s,kind,'\t'))throw std::runtime_error("mod trees: overrides.tsv line "+std::to_string(number)+" malformed");
  if(kind!="bark"&&kind!="leaves")throw std::runtime_error("mod trees: overrides.tsv line "+std::to_string(number)+" kind must be bark|leaves");
  Override o;o.original=ResourceCatalog::normalizeName(original);o.enhanced=root/std::filesystem::path(file);o.kind=kind;
  if(!t.entries_.emplace(o.original,o).second)throw std::runtime_error("mod trees: duplicate override "+o.original);}
 return t;}
const Override* OverrideTable::find(const std::string& name)const{auto f=entries_.find(ResourceCatalog::normalizeName(name));return f==entries_.end()?nullptr:&f->second;}
std::optional<render::TextureData> OverrideTable::texture(const std::string& name)const{const auto* o=find(name);if(!o||!std::filesystem::exists(o->enhanced))return std::nullopt;
 try{auto t=prepareTexture(readTexture(readAsset(o->enhanced)));if(t.cube||!t.mips)return std::nullopt;return t;}catch(const std::exception&){return std::nullopt;}}
bool treeEffect(const std::string& e){return e.rfind("treepineshader",0)==0;}
bool cutoutEffect(const std::string& e){return e=="defaultshader_a.teq"||e=="defaultshader_a_cw.teq";}
bool grassName(const std::string& l){return hasAny(l,{"grass","gras_","_gras","wheat","straw"});}
bool vegetation(const std::string& effect,const std::string& mesh,const std::string& texture){
 const auto m=lower(mesh),t=lower(texture);if(grassName(m)||grassName(t))return false;if(treeEffect(effect))return true;if(!cutoutEffect(effect))return false;
 static const std::initializer_list<const char*> plant{"tree","bush","shrub","fern","flower","plant","leaf","leaves","foliage","ivy","vine","bark","pine","oak","birch",
  "palm","willow","cactus","reed","hedge","weed","branch","sapling","conifer","fir_","spruce","cypress","bamboo","lily","rose","thorn","bramble","moss","heather","canopy","twig","nettle","clover","vegetation","veg_","flora"};
 return hasAny(m,plant)||hasAny(t,plant);}
Assets::Assets():bindings(readAsset(port/L"out/assets/world_bindings.bin")),shaders(readAsset(port/L"out/assets/shader_definitions.bin")),catalog(readAsset(port/L"out/assets/archive_index.raw")),bounds(readAsset(port/L"out/assets/object_bounds.bin")){}
std::vector<std::string> allLevels(const Assets& a){std::vector<std::string> out;for(const auto& e:std::filesystem::directory_iterator(a.root/L"level"))if(e.path().extension()==".lvl")out.push_back(e.path().filename().string());std::sort(out.begin(),out.end());return out;}
Inventory inventory(const Assets& a,const std::vector<std::string>& levels,bool keepUvs){
 Inventory inv;struct MeshEntry {std::optional<StaticMesh> mesh;};std::map<std::string,MeshEntry> meshes;
 for(const auto& levelName:levels){Level level;try{level=readLevel(readAsset(a.root/L"level"/levelName));}catch(const std::exception&){++inv.gaps["level unreadable"];continue;}++inv.levels;
  for(const auto& o:level.objects){const auto* b=a.bindings.find(o.typeId);if(!b)continue;const auto ext=std::filesystem::path(b->mesh).extension();if(ext==".ter")continue;
   // Cheap pre-filter on authored shaders (avoids reading every mesh of the world).
   bool candidate=false;const auto check=[&](const std::string& n){const auto* sd=n.empty()?nullptr:a.shaders.find(n);if(!sd)return;const auto e=ResourceCatalog::normalizeName(sd->effect());if(treeEffect(e)||cutoutEffect(e))candidate=true;};
   if(b->globalEnabled)check(b->globalShader);else for(const auto& s:b->subsets)check(s.shader);if(!candidate)continue;
   auto& entry=meshes[b->mesh];if(!entry.mesh){try{entry.mesh=readStaticMesh(readAsset(a.root/L"mesh"/b->mesh));}catch(const std::exception&){entry.mesh=StaticMesh{};entry.mesh->animated=true;++inv.gaps["mesh unreadable"];}}
   const auto& m=*entry.mesh;if(m.animated||m.positions.empty())continue;++inv.objects;uint32_t uvOffset=0;const bool uvs=texcoordOffset(m,uvOffset);
   for(size_t i=0;i<m.materials.size();++i){const auto range=meshSubsetRange(m,i);const auto* shader=authoredSubsetShader(*b,range.attribute,a.shaders);if(!shader)continue;
    const auto effect=ResourceCatalog::normalizeName(shader->effect());if(!treeEffect(effect)&&!cutoutEffect(effect))continue;
    const auto* over=authoredTextureOverride(*b,range.attribute,0);if(!over||over->authoredName.empty()){++inv.gaps["empty authored texture"];continue;}
    const auto* r=resolveDdsTexture(a.catalog,over->authoredName);if(!r)r=a.catalog.byName("texture/"+ResourceCatalog::normalizeName(over->authoredName));if(!r){++inv.gaps["texture unresolved"];continue;}
    auto& use=inv.textures[r->name];use.resource=r->name;use.authored=over->authoredName;use.effects.insert(effect);use.shaders.insert(shader->name());++use.placements;use.levels.insert(levelName);
    use.vegetation=use.vegetation||vegetation(effect,b->mesh,r->name);
    auto& sub=use.subsets[b->mesh+"#"+std::to_string(range.attribute)];++sub.placements;
    if(sub.placements==1){sub.mesh=b->mesh;sub.subset=range.attribute;sub.localBox=emptyBox();
     for(uint32_t v=range.firstVertex;v<range.firstVertex+range.vertexCount&&v<m.positions.size();++v)for(size_t k=0;k<3;++k){sub.localBox[k]=std::min(sub.localBox[k],m.positions[v][k]);sub.localBox[k+3]=std::max(sub.localBox[k+3],m.positions[v][k]);}
     if(!uvs){++inv.gaps["no FLOAT2 TEXCOORD0"];continue;}
     for(uint32_t f=0;f<range.faceCount;++f){std::array<float,6> tri{};bool ok=true;for(uint32_t k=0;k<3;++k){const size_t idx=size_t(range.firstFace+f)*3+k;if(idx>=m.indices.size()||m.indices[idx]>=m.vertexCount){ok=false;break;}
       const auto uv=uvAt(m,uvOffset,m.indices[idx]);tri[k*2]=uv[0];tri[k*2+1]=uv[1];use.uv[0]=std::min(use.uv[0],uv[0]);use.uv[1]=std::min(use.uv[1],uv[1]);use.uv[2]=std::max(use.uv[2],uv[0]);use.uv[3]=std::max(use.uv[3],uv[1]);}
      if(ok&&keepUvs)sub.uvTriangles.push_back(tri);}}}}}
 return inv;}
Scene loadScene(const Assets& a,const std::string& levelName,const std::array<float,3>& c,float radius){
 const auto level=readLevel(readAsset(a.root/L"level"/levelName));std::vector<LevelObject> objects;
 for(const auto& o:level.objects){const float dx=o.position[0]-c[0],dz=o.position[2]-c[2];if(dx*dx+dz*dz<=radius*radius)objects.push_back(o);}
 return loadObjects(a,objects);}
Scene loadObjects(const Assets& a,const std::vector<LevelObject>& objects){
 Scene out;struct MeshEntry {StaticMesh source;size_t index=SIZE_MAX;bool bad=false;};std::map<std::string,MeshEntry> meshes;std::map<uint32_t,size_t> textures;
 static const std::set<std::string> context{"defaultshader.teq","tentshader.teq"};
 for(const auto& o:objects){
  const auto* b=a.bindings.find(o.typeId);if(!b||std::filesystem::path(b->mesh).extension()==".ter"||o.space||o.flags)continue;
  auto f=meshes.find(b->mesh);if(f==meshes.end()){MeshEntry e;try{e.source=readStaticMesh(readAsset(a.root/L"mesh"/b->mesh));e.bad=e.source.animated||e.source.positions.empty();}catch(const std::exception&){e.bad=true;}f=meshes.emplace(b->mesh,std::move(e)).first;}
  auto& me=f->second;if(me.bad){++out.gaps["animated/unreadable mesh"];continue;}const auto world=placementMatrix(o);
  for(size_t i=0;i<me.source.materials.size();++i){const auto range=meshSubsetRange(me.source,i);const auto* shader=authoredSubsetShader(*b,range.attribute,a.shaders);if(!shader)continue;
   if(!range.faceCount||(uint64_t(range.firstFace)+range.faceCount)*3>me.source.indices.size()){++out.gaps["empty/out-of-range subset"];continue;}
   const auto effect=ResourceCatalog::normalizeName(shader->effect());const bool tree=treeEffect(effect);if(!tree&&!cutoutEffect(effect)&&!context.count(effect)){++out.gaps["unrouted effect: "+effect];continue;}
   if(effect=="treepineshader2.teq"||effect=="treepineshadervp2.teq"||effect.find("_instance")!=std::string::npos){++out.gaps["unrouted effect: "+effect];continue;}
   if(shader->textures.size()!=1||shader->textures[0].slot!=0||shader->textures[0].name!="SF_DEFAULT"||shader->textures[0].type!="SF2DTEXTURE"){++out.gaps["material contract differs"];continue;}
   const auto* over=authoredTextureOverride(*b,range.attribute,0);if(!over||over->authoredName.empty()){++out.gaps["empty texture"];continue;}
   const auto* r=resolveDdsTexture(a.catalog,over->authoredName);if(!r){++out.gaps["texture unresolved"];continue;}
   Draw d;d.mesh=b->mesh;d.effect=effect;d.shader=shader->name();d.texture=r->name;d.typeId=o.typeId;d.range=range;d.world=world;d.tree=tree;d.vegetation=vegetation(effect,b->mesh,r->name);
   if(tree){const auto* bb=a.bounds.find(o.typeId);if(!bb||(*bb)[4]<=(*bb)[1]){++out.gaps["missing vegetation bounds"];continue;}d.bounds=*bb;}
   auto t=textures.find(r->id);if(t==textures.end()){try{out.textures.push_back(prepareTexture(readTexture(readAsset(a.root/r->name))));}catch(const std::exception&){++out.gaps["texture unreadable"];continue;}out.textureNames.push_back(r->name);t=textures.emplace(r->id,out.textures.size()-1).first;}
   d.textureIndex=t->second;if(me.index==SIZE_MAX){out.meshes.push_back(prepareMesh(me.source));me.index=out.meshes.size()-1;}d.meshIndex=me.index;out.draws.push_back(std::move(d));}}
 return out;}
}
