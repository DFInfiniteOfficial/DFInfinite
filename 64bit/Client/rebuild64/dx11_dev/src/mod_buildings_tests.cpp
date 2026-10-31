// mod_buildings fixture (hidden, offscreen DX11). Part 1: override table vs assets_enhanced/buildings/MANIFEST.json, every
// enhanced DDS through the unchanged df64::readTexture/prepareTexture path (legacy DXT1/DXT5, full mips, same aspect as
// the original), switch precedence and name normalization. Part 2: town views - every level placement of S18/T18/U18
// (+ the two levels with the densest surface building clusters world-wide) through the existing loaders (readLevel,
// WorldBindings, readStaticMesh/prepareMesh, authoredSubsetShader/authoredTextureOverride/resolveDdsTexture, readTerrain/
// prepareTerrain, read-only), drawn with the ORIGINAL effect packs (out/fixed_function): terrain (classic both sides),
// building + prop subsets with classic textures vs the mod_buildings overrides, everything else identical.
// Metal-mask subsets (prop_alphametal/armoursharp) are drawn with the defaultshader_a pack on BOTH sides (texture shown,
// no environment reflection). Writes dx11_dev/reports/mod_buildings/<view>.png (classic | enhanced) + mod_buildings.json.
// Never edits game data; never shows a window.
#include "mod_buildings.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "level.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "world_transform.hpp"
#include "terrain.hpp"
#include "terrain_materials.hpp"
#include "render_assets.hpp"
#include "texture.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "environment_types.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <map>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT size=720;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dev=df64path::port()/L"dx11_dev",dataRoot=df64path::data(),portRoot=df64path::port(),
 enhancedRoot=df64path::port()/L"assets_enhanced";
int failures=0;
void check(bool ok,const std::string& what){std::cout<<(ok?"  ok   ":"  FAIL ")<<what<<"\n";if(!ok)++failures;}
void checked(HRESULT s,const char* w){if(FAILED(s))throw std::runtime_error(std::string("mod_buildings test: ")+w);}
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb,uint32_t w,uint32_t h){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& b){uint32_t c=0xffffffffu;for(auto x:b)c=table[(c^x)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(uint8_t(x>>s));};
 std::vector<uint8_t> raw;for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t p=0;p<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-p);z.push_back(p+n==raw.size());z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+p,raw.begin()+p+n);p+=n;}
 uint32_t a=1,b=0;for(auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> f{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};const auto chunk=[&](const char* t,const std::vector<uint8_t>& d){be(f,uint32_t(d.size()));std::vector<uint8_t> body(t,t+4);body.insert(body.end(),d.begin(),d.end());f.insert(f.end(),body.begin(),body.end());be(f,crc(body));};
 std::vector<uint8_t> hd;be(hd,w);be(hd,h);hd.insert(hd.end(),{8,2,0,0,0});chunk("IHDR",hd);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream o(path,std::ios::binary);o.write(reinterpret_cast<const char*>(f.data()),std::streamsize(f.size()));if(!o)throw std::runtime_error("png");}
std::vector<uint8_t> rgb(const Bytes& bgra){std::vector<uint8_t> o(bgra.size()/4*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){o[j]=bgra[i+2];o[j+1]=bgra[i+1];o[j+2]=bgra[i];}return o;}
std::vector<uint8_t> sideBySide(const Bytes& l,const Bytes& r){const auto a=rgb(l),b=rgb(r);std::vector<uint8_t> o(size_t(size)*2*size*3);for(size_t y=0;y<size;++y){std::memcpy(&o[y*size*6],&a[y*size*3],size*3);std::memcpy(&o[y*size*6+size*3],&b[y*size*3],size*3);}return o;}
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
Mat perspective(float fov,float zn,float zf){const float h=1.0f/std::tan(fov*.5f);Mat m{};m[0]=h;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;}
Mat lookAt(const V3& eye,const V3& target){const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 return {x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};}
Mat mul(const Mat& a,const Mat& b){Mat o{};for(int r=0;r<4;++r)for(int c=0;c<4;++c){float s=0;for(int k=0;k<4;++k)s+=a[r*4+k]*b[k*4+c];o[r*4+c]=s;}return o;}
std::string fmt(double v){std::ostringstream s;s<<std::fixed<<std::setprecision(4)<<v;return s.str();}
std::string slurp(const std::filesystem::path& p){std::ifstream f(p,std::ios::binary);std::stringstream s;s<<f.rdbuf();return s.str();}
std::string lower(std::string s){for(auto& c:s)c=char(std::tolower(static_cast<unsigned char>(c)));return s;}
bool isBuilding(const ObjectRenderBinding& b){const auto s=lower(b.source);if(s.rfind("xml/building/",0)!=0)return false;
 for(const char* u:{"dungeon","burrow","cave","tunnel","mines","sewer"})if(s.find(u)!=std::string::npos)return false;return true;}

// ---------------------------------------------------------------- part 1
void unitChecks(){
 std::cout<<"table / manifest / assets\n";
 const auto manifest=slurp(enhancedRoot/L"buildings/MANIFEST.json");check(!manifest.empty(),"MANIFEST.json present");
 std::set<std::string> listed;for(size_t p=0;(p=manifest.find("\"original\": \"",p))!=std::string::npos;){p+=13;const auto e=manifest.find('"',p);listed.insert(manifest.substr(p,e-p));}
 std::set<std::string> table;for(const auto& o:modbuildings::overrides())table.insert(o.original);
 std::set<std::string> kept;for(const auto k:modbuildings::keptClassic())kept.insert(std::string(k));
 std::set<std::string> manifestOverrides;for(const auto& n:listed)if(!kept.count(n))manifestOverrides.insert(n);
 check(table==manifestOverrides,"table entries == MANIFEST overrides ("+std::to_string(table.size())+")");
 const ResourceCatalog catalog(readAsset(portRoot/L"out/assets/archive_index.raw"));
 size_t good=0,known=0,dxt5=0;
 for(const auto& o:modbuildings::overrides()){
  try{const auto* r=catalog.byName(std::string("texture/dds/")+o.original+".dds");known+=r!=nullptr;
   const auto t=readTexture(readAsset(enhancedRoot/o.dds));const auto d=prepareTexture(t);
   const auto orig=r?readTexture(readAsset(dataRoot/r->name)):Texture{};
   uint32_t full=1;for(uint32_t m=std::max(t.width,t.height);m>1;m>>=1)++full;
   const bool fmtOk=o.alpha?t.format==0x35545844:t.format==0x31545844;dxt5+=o.alpha;
   const bool ok=fmtOk&&t.mips==full&&d.surfaces.size()==full&&r&&uint64_t(t.width)*orig.height==uint64_t(t.height)*orig.width&&t.width==orig.width*o.scale;
   good+=ok;if(!ok)std::cout<<"    bad asset "<<o.dds<<" "<<t.width<<"x"<<t.height<<" mips "<<t.mips<<"\n";}
  catch(const std::exception& e){std::cout<<"    "<<o.dds<<": "<<e.what()<<"\n";}}
 check(known==modbuildings::overrides().size(),"every key is a texture/dds resource of the original catalog ("+std::to_string(known)+")");
 check(good==modbuildings::overrides().size(),"all enhanced DDS load via readTexture/prepareTexture: format per alpha, full mips, original aspect x scale ("+std::to_string(good)+", "+std::to_string(dxt5)+" DXT5)");
 using O=std::optional<std::string>;
 check(!modbuildings::enabledFromConfig(std::nullopt,std::nullopt),"default classic");
 check(modbuildings::enabledFromConfig(O("1"),std::nullopt),"DF64_ENHANCED=1 -> on");
 check(!modbuildings::enabledFromConfig(O("1"),O("0")),"DF64_BUILDING_TEXTURES=0 wins over DF64_ENHANCED=1");
 check(modbuildings::enabledFromConfig(O("0"),O("enhanced")),"DF64_BUILDING_TEXTURES=enhanced wins over DF64_ENHANCED=0");
 check(modbuildings::enabledFromConfig(O("on"),O("bogus")),"unrecognized building value falls back to master");
 check(modbuildings::find("texture/dds/Human_Castle_Wall01.dds")&&modbuildings::find("human_castle_wall01")&&modbuildings::find("wood 2")&&!modbuildings::find("terrain_dirt_01_dt"),"name normalization (+ spaces) and unmapped names");
 const modbuildings::BuildingTextureOverrides off(false,enhancedRoot),on(true,enhancedRoot),missing(true,df64path::port()/L"tmp\\no_such_root");
 check(!off.resolve("human_castle_wall01")&&on.resolve("texture/dds/human_castle_wall01.dds")&&!on.resolve("terrain_dirt_01_dt")&&!missing.resolve("human_castle_wall01")&&missing.availableCount()==0,
  "resolve: off -> classic, on -> file, unmapped -> classic, missing files -> classic");
 check(on.availableCount()==modbuildings::overrides().size(),"all override files present ("+std::to_string(on.availableCount())+")");}

// ---------------------------------------------------------------- part 2: town scene
struct Draw {size_t mesh=0;std::string effect,texture;uint32_t technique=0,firstFace=0,faceCount=0;Mat world{};bool terrain=false;std::vector<std::string> palette;};
struct Scene {std::vector<render::MeshData> meshes;std::vector<Draw> draws;std::vector<std::pair<Terrain,V3>> ground;std::vector<V3> buildings;std::string level;size_t buildingCount=0;};
struct Ctx {WorldBindings bindings;ShaderDefinitions shaders;ResourceCatalog catalog;TerrainMaterials materials;
 Ctx():bindings(readAsset(portRoot/L"out/assets/world_bindings.bin")),shaders(readAsset(portRoot/L"out/assets/shader_definitions.bin")),catalog(readAsset(portRoot/L"out/assets/archive_index.raw")),materials(readAsset(portRoot/L"out/assets/terrain_materials.bin")){}};
Scene loadLevel(const Ctx& c,const std::string& level){
 Scene s;s.level=level;const auto lv=readLevel(readAsset(dataRoot/L"level"/(level+".lvl")));std::map<std::string,std::pair<size_t,StaticMesh>> cache;
 const std::set<std::string> supported{"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq","prop_alphametal.teq","armoursharp.teq"};
 for(const auto& o:lv.objects){const auto* b=c.bindings.find(o.typeId);if(!b||o.space||o.flags)continue;const auto world=placementMatrix(o);
  if(std::filesystem::path(b->mesh).extension()==".ter"){auto t=readTerrain(readAsset(dataRoot/L"mesh"/b->mesh));const size_t mi=s.meshes.size();s.meshes.push_back(prepareTerrain(t));
   for(const auto& ch:t.materials){if(ch.ranges.empty())continue;Draw d;d.terrain=true;d.mesh=mi;d.effect="terrain_new_"+std::to_string(ch.palette.size())+"mat.teq";d.firstFace=ch.ranges[0].firstFace;d.faceCount=ch.ranges[0].faceCount;d.world=world;
    for(const auto id:ch.palette){const auto* m=c.materials.find(id);d.palette.push_back(m?m->layers[0].name+".dds":"");}s.draws.push_back(std::move(d));}
   s.ground.emplace_back(std::move(t),V3{o.position[0],o.position[1],o.position[2]});continue;}
  auto f=cache.find(b->mesh);if(f==cache.end()){StaticMesh m;try{m=readStaticMesh(readAsset(dataRoot/L"mesh"/b->mesh));}catch(...){continue;}if(m.animated)continue;const size_t mi=s.meshes.size();s.meshes.push_back(prepareMesh(m));f=cache.emplace(b->mesh,std::make_pair(mi,std::move(m))).first;}
  const auto& mesh=f->second.second;
  if(isBuilding(*b)){s.buildings.push_back({o.position[0],o.position[1],o.position[2]});++s.buildingCount;}
  for(size_t si=0;si<mesh.materials.size();++si){const auto r=meshSubsetRange(mesh,si);const auto* sh=authoredSubsetShader(*b,r.attribute,c.shaders);if(!sh)continue;
   auto effect=ResourceCatalog::normalizeName(sh->effect());if(!supported.count(effect))continue;if(effect=="prop_alphametal.teq"||effect=="armoursharp.teq")effect="defaultshader_a.teq";
   const auto* ov=authoredTextureOverride(*b,r.attribute,0);const auto* res=ov&&!ov->authoredName.empty()?resolveDdsTexture(c.catalog,ov->authoredName):nullptr;if(!res)continue;
   Draw d;d.mesh=f->second.first;d.effect=effect;d.texture=res->name;d.technique=sh->defaultTechnique();d.firstFace=r.firstFace;d.faceCount=r.faceCount;d.world=world;s.draws.push_back(std::move(d));}}
 return s;}
float groundAt(const Scene& s,float x,float z){float best=-1e30f;
 for(const auto& [t,off]:s.ground){const float lx=x-off[0],lz=z-off[2];
  for(size_t i=0;i+2<t.indices.size();i+=3){const auto& a=t.vertices[t.indices[i]].position;const auto& b=t.vertices[t.indices[i+1]].position;const auto& c=t.vertices[t.indices[i+2]].position;
   if(lx<std::min({a[0],b[0],c[0]})||lx>std::max({a[0],b[0],c[0]})||lz<std::min({a[2],b[2],c[2]})||lz>std::max({a[2],b[2],c[2]}))continue;
   const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;const float u=((b[2]-c[2])*(lx-c[0])+(c[0]-b[0])*(lz-c[2]))/d,w=((c[2]-a[2])*(lx-c[0])+(a[0]-c[0])*(lz-c[2]))/d;
   if(u<-1e-4f||w<-1e-4f||1-u-w<-1e-4f)continue;best=std::max(best,u*a[1]+w*b[1]+(1-u-w)*c[1]+off[1]);}}
 return best;}
struct Renderer {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;render::EnvironmentLighting lighting;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};
 std::map<std::string,Material> materials;std::map<const render::MeshData*,dx11::OriginalMesh> buffers;std::map<std::pair<const render::MeshData*,const void*>,dx11::ComPtr<ID3D11InputLayout>> layouts;
 std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> srvs;
 Renderer():gpu(dx11::Driver::Hardware){gpu.resize(size,size);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_ANISOTROPIC;sd.MaxAnisotropy=16;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
  auto& l=lighting;const float e=38*3.14159265f/180,a=140*3.14159265f/180;l.ambient={.42f,.43f,.47f,1};l.planetaryColor={.80f,.74f,.62f,1};l.planetaryLightDir[0]={-std::cos(e)*std::sin(a),-std::sin(e),-std::cos(e)*std::cos(a)};l.present|=render::env_present::planets;l.planetCount=std::max(l.planetCount,1u);}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[effect+"#"+std::to_string(technique)];if(m.program)return m;
  m.data=render::readEffectData(readAsset(dev/L"out/fixed_function"/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("technique "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);
  auto states=pass.states;states.erase("DitherEnable");m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));return m;}
 ID3D11ShaderResourceView* srv(const std::filesystem::path& file){auto& v=srvs[file.string()];if(!v)v=dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(file))));return v.Get();}
 ID3D11InputLayout* layout(const render::MeshData* mesh,Material& m,uint32_t technique){auto& l=layouts[{mesh,m.program.get()}];if(!l)l=dx11::originalInputLayout(gpu,*mesh,m.data.programs[m.data.pass(technique,0).vertex].bytecode);return l.Get();}
 const dx11::OriginalMesh& meshBuffers(const render::MeshData* mesh){auto f=buffers.find(mesh);if(f==buffers.end())f=buffers.emplace(mesh,dx11::uploadOriginalMeshBuffers(gpu,*mesh)).first;return f->second;}
 void env(dx11::OriginalProgram& p){const auto& l=lighting;p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);p.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);}
 Bytes render(const Scene& s,const Mat& vp,const Ctx& c,const modbuildings::BuildingTextureOverrides* enhanced,size_t& swapped,size_t& total){
  auto* ctx=gpu.context();const auto grid=render::legacySampleGrid(vp,size,size);std::set<std::string> used,sw;
  gpu.clear({.55f,.62f,.72f,1});ID3D11RenderTargetView* rt=gpu.target();ctx->OMSetRenderTargets(1,&rt,depth.Get());ctx->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vpt{0,0,float(size),float(size),0,1};ctx->RSSetViewports(1,&vpt);
  const std::array<float,4> fog{0,0,0,0};
  for(int pass=0;pass<2;++pass)for(const auto& d:s.draws){if(d.terrain!=(pass==0))continue;
   auto& m=material(d.effect,d.technique);auto& p=*m.program;env(p);p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",grid);
   if(d.terrain){for(size_t k=0;k<d.palette.size();++k){const auto* r=resolveDdsTexture(c.catalog,d.palette[k]);if(!r)continue;const auto n="NearSampler"+std::to_string(k);p.texture(n,srv(dataRoot/r->name));p.sampler(n,sampling.Get());}}
   else{auto file=dataRoot/d.texture;used.insert(d.texture);if(enhanced)if(const auto f=enhanced->resolve(d.texture)){file=*f;sw.insert(d.texture);}p.texture("LinearSampler_2",srv(file));p.sampler("LinearSampler_2",sampling.Get());}
   m.state->bind(ctx,&p,fog);p.bind(ctx);const auto* mesh=&s.meshes[d.mesh];meshBuffers(mesh).draw(ctx,d.firstFace*3,d.faceCount*3,layout(mesh,m,d.technique));}
  swapped=sw.size();total=used.size();return gpu.readbackBgra();}
};
struct Stats {double lum=0;};
Stats stats(const Bytes& bgra){Stats s;const size_t n=bgra.size()/4;for(size_t i=0;i<n;++i)s.lum+=(.2126*bgra[i*4+2]+.7152*bgra[i*4+1]+.0722*bgra[i*4])/255.;s.lum/=double(n);return s;}
// densest 48 m cell of surface building placements -> centroid
std::optional<V3> townCentre(const Scene& s,size_t& count){std::map<std::pair<int,int>,std::vector<V3>> cells;for(const auto& b:s.buildings)cells[{int(std::floor(b[0]/48)),int(std::floor(b[2]/48))}].push_back(b);
 const std::vector<V3>* best=nullptr;for(const auto& [k,v]:cells)if(!best||v.size()>best->size())best=&v;if(!best||best->size()<4)return std::nullopt;count=best->size();
 V3 c{0,0,0};for(const auto& p:*best)for(int k=0;k<3;++k)c[k]+=p[k]/float(best->size());return c;}
}
int main(int argc,char** argv){try{
 unitChecks();
 if(argc>1&&std::string(argv[1])=="--unit"){std::cout<<(failures?"FAIL ":"PASS ")<<failures<<" failures\n";return failures?1:0;}
 const auto reports=dev/L"reports/mod_buildings";std::filesystem::create_directories(reports);
 const Ctx c;const modbuildings::BuildingTextureOverrides overrides(true,enhancedRoot);Renderer r;
 // levels: S18/T18/U18 + the two levels with the densest surface building cell world-wide
 std::vector<std::string> levels{"s18","t18","u18"};
 {std::vector<std::pair<size_t,std::string>> dens;for(const auto& f:std::filesystem::directory_iterator(dataRoot/L"level")){if(f.path().extension()!=L".lvl")continue;Level lv;try{lv=readLevel(readAsset(f.path()));}catch(...){continue;}
   std::map<std::pair<int,int>,size_t> cells;for(const auto& o:lv.objects)if(const auto* b=c.bindings.find(o.typeId))if(isBuilding(*b))++cells[{int(std::floor(o.position[0]/48)),int(std::floor(o.position[2]/48))}];
   size_t m=0;for(const auto& [k,v]:cells)m=std::max(m,v);dens.push_back({m,f.path().stem().string()});}
  std::sort(dens.rbegin(),dens.rend());for(size_t i=0,n=0;i<dens.size()&&n<2;++i)if(std::find(levels.begin(),levels.end(),dens[i].second)==levels.end()){levels.push_back(dens[i].second);++n;std::cout<<"dense town level "<<dens[i].second<<" ("<<dens[i].first<<" buildings in a 48 m cell)\n";}}
 std::ostringstream json;json<<"{\"size\":"<<size<<",\"note\":\"terrain classic on both sides; metal-mask subsets drawn with defaultshader_a on both sides\",\"views\":[";bool first=true;
 for(const auto& level:levels){Scene s;try{s=loadLevel(c,level);}catch(const std::exception& e){std::cout<<level<<": "<<e.what()<<"\n";continue;}
  size_t cnt=0;const auto centre=townCentre(s,cnt);if(!centre){std::cout<<level<<": no building cluster ("<<s.buildingCount<<" buildings)\n";continue;}
  const float yaws[]={0.6f,2.6f,4.4f};const float dists[]={55,30,16};
  for(int v=0;v<3;++v){const float ya=yaws[v],dist=dists[v];V3 eye{(*centre)[0]+std::sin(ya)*dist,0,(*centre)[2]+std::cos(ya)*dist};const float g=groundAt(s,eye[0],eye[2]);eye[1]=(g>-1e29f?g:(*centre)[1])+(v==0?14.f:v==1?6.f:2.f);
   const float tg=groundAt(s,(*centre)[0],(*centre)[2]);const V3 target{(*centre)[0],(tg>-1e29f?tg:(*centre)[1])+(v==2?3.f:5.f),(*centre)[2]};
   const Mat view=lookAt(eye,target),proj=perspective(.9f,.5f,600),vp=mul(view,proj);size_t sw=0,tot=0,sw2=0,tot2=0;
   const auto a=r.render(s,vp,c,nullptr,sw,tot),b=r.render(s,vp,c,&overrides,sw2,tot2);const auto name=level+(v==0?"_town_overview":v==1?"_town_street":"_town_close");
   writePng(reports/(name+".png"),sideBySide(a,b),size*2,size);const auto sa=stats(a),sb=stats(b);
   std::cout<<name<<": "<<cnt<<" buildings in cell, textures "<<sw2<<"/"<<tot2<<" enhanced, lum classic "<<fmt(sa.lum)<<" enhanced "<<fmt(sb.lum)<<"\n";
   json<<(first?"":",")<<"\n {\"name\":\""<<name<<"\",\"png\":\"reports/mod_buildings/"<<name<<".png\",\"buildings_in_cell\":"<<cnt<<",\"textures\":"<<tot2<<",\"enhanced\":"<<sw2<<",\"classic_lum\":"<<fmt(sa.lum)<<",\"enhanced_lum\":"<<fmt(sb.lum)<<"}";first=false;}}
 json<<"\n]}\n";std::ofstream(reports/L"mod_buildings.json")<<json.str();
 std::cout<<(failures?"FAIL ":"PASS ")<<failures<<" failures; images in "<<reports.string()<<"\n";return failures?1:0;
}catch(const std::exception& e){std::cerr<<"mod_buildings test error: "<<e.what()<<"\n";return 2;}}
