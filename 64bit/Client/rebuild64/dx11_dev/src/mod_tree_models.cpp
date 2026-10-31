#include "mod_tree_models.hpp"
#include "asset_io.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "resource_catalog.hpp"
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include "../../native/df64_paths.hpp"
namespace df64::modtreemodels {
namespace {
std::string lower(std::string s){std::transform(s.begin(),s.end(),s.begin(),[](unsigned char c){return static_cast<char>(std::tolower(c));});return s;}
bool flag(const std::string& raw,const char* what){const auto l=lower(raw);if(l=="1"||l=="true"||l=="on"||l=="enhanced")return true;if(l=="0"||l=="false"||l=="off"||l=="classic")return false;
 throw std::runtime_error(std::string("invalid ")+what+" '"+raw+"' (0|1|classic|enhanced)");}
std::string envValue(const char* name,bool& present){char buffer[64];size_t n=0;present=getenv_s(&n,buffer,sizeof buffer,name)==0&&n>0;return present?std::string(buffer):std::string();}
template<class T> T get(const Bytes& b,size_t& o){if(o+sizeof(T)>b.size())throw std::runtime_error("dftm truncated");T v;std::memcpy(&v,b.data()+o,sizeof(T));o+=sizeof(T);return v;}
}
Switch resolveSwitch(const char* enhanced,const char* models){Switch s;std::string source;
 if(enhanced){s.models=flag(enhanced,"DF64_ENHANCED");source="DF64_ENHANCED";}
 if(models){s.models=flag(models,"DF64_TREE_MODELS");source+=std::string(source.empty()?"":" ")+"DF64_TREE_MODELS";}
 if(!source.empty())s.source=source;return s;}
Switch switchFromEnvironment(){bool e=false,m=false;const auto ev=envValue("DF64_ENHANCED",e),mv=envValue("DF64_TREE_MODELS",m);return resolveSwitch(e?ev.c_str():nullptr,m?mv.c_str():nullptr);}
bool replacedEffect(const std::string& e){return e.rfind("treepineshader",0)==0||e=="defaultshader_a.teq"||e=="defaultshader_a_cw.teq";}
Model readModel(const std::filesystem::path& file,const std::filesystem::path& root){
 const auto b=readAsset(file);size_t o=0;if(b.size()<4||std::memcmp(b.data(),"DFTM",4)!=0)throw std::runtime_error("not a dftm: "+file.string());o=4;
 if(get<uint32_t>(b,o)!=1)throw std::runtime_error("dftm version");const auto vc=get<uint32_t>(b,o),ic=get<uint32_t>(b,o),sc=get<uint32_t>(b,o),tc=get<uint32_t>(b,o);
 if(!vc||!ic||ic%3||vc>4000000||ic>24000000||sc>64||tc>16)throw std::runtime_error("dftm limits");
 Model m;m.name=file.stem().string();for(auto& f:m.bounds)f=get<float>(b,o);
 for(uint32_t t=0;t<tc;++t){const auto n=get<uint32_t>(b,o);if(n>1024||o+n>b.size())throw std::runtime_error("dftm texture name");m.textureNames.emplace_back(reinterpret_cast<const char*>(b.data()+o),n);o+=n;}
 for(uint32_t s=0;s<sc;++s){Model::Subset x;x.firstIndex=get<uint32_t>(b,o);x.indexCount=get<uint32_t>(b,o);x.texture=get<uint32_t>(b,o);x.leaf=(get<uint32_t>(b,o)&1)!=0;
  if(x.texture>=tc||uint64_t(x.firstIndex)+x.indexCount>ic||x.indexCount%3)throw std::runtime_error("dftm subset range");m.subsets.push_back(x);}
 const size_t stride=36;if(o+size_t(vc)*stride+size_t(ic)*4!=b.size())throw std::runtime_error("dftm size");
 auto& mesh=m.mesh;mesh.vertexCount=vc;mesh.indexCount=ic;mesh.stride=stride;mesh.indexFormat=render::IndexFormat::UInt32;
 mesh.attributes={{0,render::VertexFormat::Float3,render::Semantic::Position,0},{12,render::VertexFormat::Float3,render::Semantic::Normal,0},
  {24,render::VertexFormat::Bgra8Unorm,render::Semantic::Color,0},{28,render::VertexFormat::Float2,render::Semantic::TexCoord,0}};
 mesh.vertices.assign(b.begin()+std::ptrdiff_t(o),b.begin()+std::ptrdiff_t(o+size_t(vc)*stride));o+=size_t(vc)*stride;
 mesh.indices.assign(b.begin()+std::ptrdiff_t(o),b.end());
 for(size_t i=0;i<ic;++i){uint32_t v;std::memcpy(&v,mesh.indices.data()+i*4,4);if(v>=vc)throw std::runtime_error("dftm index range");}
 render::validate(mesh);
 for(const auto& t:m.textureNames)m.textures.push_back(prepareTexture(readTexture(readAsset(root/std::filesystem::path(t)))));
 return m;}
std::filesystem::path Library::defaultRoot(){return df64path::port()/L"assets_enhanced";}
// Name swap: <root>\tree_models\<original mesh stem>.dftm replaces the original mesh of the same name (case-insensitive);
// <stem>_lod1.dftm is the optional far LOD. Drop a file in to replace a tree, delete it to get the original back.
Library Library::load(const std::filesystem::path& root){Library l;l.root_=root;const auto dir=root/L"tree_models";std::error_code ec;
 if(!std::filesystem::is_directory(dir,ec))return l;
 for(const auto& f:std::filesystem::directory_iterator(dir,ec)){if(!f.is_regular_file()||lower(f.path().extension().string())!=".dftm")continue;const auto stem=lower(f.path().stem().string());
  if(stem.size()>5&&stem.compare(stem.size()-5,5,"_lod1")==0)continue;Entry e;e.lod0=f.path();const auto far=dir/(f.path().stem().wstring()+L"_lod1.dftm");if(std::filesystem::exists(far,ec))e.lod1=far;
  l.entries_.emplace(stem,e);}
 return l;}
std::string Library::key(const std::string& mesh){return lower(std::filesystem::path(mesh).stem().string());}
bool Library::replaces(const std::string& mesh)const{return entries_.count(key(mesh))!=0;}
std::vector<std::string> Library::meshes()const{std::vector<std::string> out;for(const auto& [k,v]:entries_)out.push_back(k);return out;}
Library::Choice Library::choice(const std::string& mesh)const{Choice c;auto f=entries_.find(key(mesh));if(f==entries_.end()||f->second.failed)return c;const auto& e=f->second;
 try{if(!e.m0)e.m0=std::make_shared<Model>(readModel(e.lod0,root_));if(!e.lod1.empty()&&!e.m1)e.m1=std::make_shared<Model>(readModel(e.lod1,root_));}catch(const std::exception&){e.failed=true;return c;}
 c.lod0=e.m0.get();c.lod1=e.lod1.empty()?nullptr:e.m1.get();c.lod1Distance=e.lod1Distance;return c;}
const Model* Library::replacement(const std::string& mesh,float distance)const{auto f=entries_.find(key(mesh));if(f==entries_.end()||f->second.failed)return nullptr;const auto& e=f->second;
 try{const bool far=!e.lod1.empty()&&distance>e.lod1Distance;auto& slot=far?e.m1:e.m0;if(!slot)slot=std::make_shared<Model>(readModel(far?e.lod1:e.lod0,root_));return slot.get();}
 catch(const std::exception&){e.failed=true;return nullptr;}}
}
