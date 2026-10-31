// mod_terrain fixture (hidden, offscreen DX11). Part 1: override table vs assets_enhanced/terrain/MANIFEST.json, every
// enhanced DDS through the unchanged df64::readTexture/prepareTexture path (legacy DXT1, 2048, full mips), switch
// precedence and name normalization. Part 2: real terrain views drawn with the ORIGINAL terrain_new_*mat effect packs
// (out/fixed_function), classic textures vs enhanced overrides, everything else identical: the S18 world scene
// (loadS18WorldScene, terrain + routed props, read-only reuse) from its ground cameras, plus single tiles of other
// biomes (snow, sand, autumn, highlands, jungle, swamp, wasteland) read through the existing terrain loaders.
// Fixed sun (mid elevation) for both sides. Writes dx11_dev/reports/mod_terrain/<view>.png (classic | enhanced) and
// mod_terrain.json (mean luminance / RGB of each side). Never edits game data; never shows a window.
#include "mod_terrain.hpp"
#include "world_scene_data.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "terrain.hpp"
#include "terrain_materials.hpp"
#include "render_assets.hpp"
#include "texture.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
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
constexpr UINT size=640;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dev=df64path::port()/L"dx11_dev",dataRoot=df64path::data(),portRoot=df64path::port(),
 enhancedRoot=df64path::port()/L"assets_enhanced";
int failures=0;
void check(bool ok,const std::string& what){std::cout<<(ok?"  ok   ":"  FAIL ")<<what<<"\n";if(!ok)++failures;}
void checked(HRESULT s,const char* w){if(FAILED(s))throw std::runtime_error(std::string("mod_terrain test: ")+w);}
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
std::string fmt(double v){std::ostringstream s;s<<std::fixed<<std::setprecision(4)<<v;return s.str();}
std::string slurp(const std::filesystem::path& p){std::ifstream f(p,std::ios::binary);std::stringstream s;s<<f.rdbuf();return s.str();}

// ---------------------------------------------------------------- part 1: table, manifest, assets, switch
void unitChecks(){
 std::cout<<"table / manifest / assets\n";
 const auto manifest=slurp(enhancedRoot/L"terrain/MANIFEST.json");check(!manifest.empty(),"MANIFEST.json present");
 std::set<std::string> listed;for(size_t p=0;(p=manifest.find("\"original\": \"",p))!=std::string::npos;){p+=13;const auto e=manifest.find('"',p);listed.insert(manifest.substr(p,e-p));}
 size_t kept=0;for(const auto k:modterrain::keptClassic())kept+=listed.count(std::string(k));
 std::set<std::string> table;for(const auto& o:modterrain::overrides())table.insert(o.original);
 // "original" also appears in kept_classic rows: overrides = listed minus kept.
 std::set<std::string> manifestOverrides;for(const auto& n:listed)if(std::find(modterrain::keptClassic().begin(),modterrain::keptClassic().end(),n)==modterrain::keptClassic().end())manifestOverrides.insert(n);
 check(table==manifestOverrides,"table entries == MANIFEST overrides ("+std::to_string(table.size())+")");
 check(kept==modterrain::keptClassic().size(),"kept-classic list == MANIFEST kept_classic ("+std::to_string(kept)+")");
 const TerrainMaterials materials(readAsset(portRoot/L"out/assets/terrain_materials.bin"));std::set<std::string> nearNames;for(const auto& [id,m]:materials.entries())nearNames.insert(modterrain::normalizeName(m.layers[0].name));
 bool allNear=true;for(const auto& n:table)allNear&=nearNames.count(n)>0;check(allNear,"every override key is a terrainmaterials Near layer name");
 check(table.size()+modterrain::keptClassic().size()==nearNames.size(),"overrides + kept classic cover all "+std::to_string(nearNames.size())+" Near textures");
 size_t good=0;for(const auto& o:modterrain::overrides()){try{const auto t=readTexture(readAsset(enhancedRoot/o.dds));const auto d=prepareTexture(t);
   const bool ok=t.format==0x31545844&&t.width==2048&&t.height==2048&&t.mips==12&&d.surfaces.size()==12&&o.uvScale==1.f&&(o.repeat==1||o.repeat==2||o.repeat==4);good+=ok;if(!ok)std::cout<<"    bad asset "<<o.dds<<"\n";}
  catch(const std::exception& e){std::cout<<"    "<<o.dds<<": "<<e.what()<<"\n";}}
 check(good==modterrain::overrides().size(),"all enhanced DDS load via readTexture/prepareTexture: DXT1 2048 x 12 mips ("+std::to_string(good)+")");
 using O=std::optional<std::string>;
 check(!modterrain::enabledFromConfig(std::nullopt,std::nullopt),"default classic");
 check(modterrain::enabledFromConfig(O("1"),std::nullopt),"DF64_ENHANCED=1 -> on");
 check(!modterrain::enabledFromConfig(O("1"),O("0")),"DF64_TERRAIN_TEXTURES=0 wins over DF64_ENHANCED=1");
 check(modterrain::enabledFromConfig(O("0"),O("enhanced")),"DF64_TERRAIN_TEXTURES=enhanced wins over DF64_ENHANCED=0");
 check(modterrain::enabledFromConfig(O("on"),O("bogus")),"unrecognized terrain value falls back to master");
 check(modterrain::find("dds/Terrain_Dirt_01_DT.dds")&&modterrain::find("terrain_dirt_01_dt")&&!modterrain::find("terrain_rock_red_01"),"name normalization + kept-classic not mapped");
 const modterrain::TerrainTextureOverrides off(false,enhancedRoot),on(true,enhancedRoot),missing(true,df64path::port()/L"tmp\\no_such_root");
 check(!off.resolve("terrain_dirt_01_dt")&&on.resolve("terrain_dirt_01_dt")&&!on.resolve("terrain_lava_crust_01_dt")&&!missing.resolve("terrain_dirt_01_dt")&&missing.availableCount()==0,
  "resolve: off -> classic, on -> file, unmapped -> classic, missing files -> classic");
 check(on.availableCount()==modterrain::overrides().size(),"all override files present ("+std::to_string(on.availableCount())+")");}

// ---------------------------------------------------------------- part 2: renders
struct View {std::string name,purpose;const render::WorldSceneData* scene;Mat view,projection,viewProjection;V3 eye;};
struct Renderer {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;render::EnvironmentLighting lighting;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};
 std::map<std::string,Material> materials;std::map<const render::MeshData*,dx11::OriginalMesh> buffers;std::map<std::pair<const render::MeshData*,const void*>,dx11::ComPtr<ID3D11InputLayout>> layouts;
 std::map<const render::TextureData*,dx11::ComPtr<ID3D11ShaderResourceView>> srvs;
 Renderer():gpu(dx11::Driver::Hardware){gpu.resize(size,size);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_ANISOTROPIC;sd.MaxAnisotropy=16;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");   // client: DF64_ANISO 16
  auto& l=lighting;const float e=38*3.14159265f/180,a=140*3.14159265f/180;l.ambient={.42f,.43f,.47f,1};l.planetaryColor={.80f,.74f,.62f,1};l.planetaryLightDir[0]={-std::cos(e)*std::sin(a),-std::sin(e),-std::cos(e)*std::cos(a)};l.present|=render::env_present::planets;l.planetCount=std::max(l.planetCount,1u);}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[effect+"#"+std::to_string(technique)];if(m.program)return m;
  m.data=render::readEffectData(readAsset(dev/L"out/fixed_function"/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("technique "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);
  auto states=pass.states;states.erase("DitherEnable");m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));return m;}
 // GPU caches are keyed by CPU object address: drop them when a per-biome scene is destroyed (addresses get reused).
 void forget(){srvs.clear();buffers.clear();layouts.clear();}
 ID3D11ShaderResourceView* srv(const render::TextureData& t){auto& v=srvs[&t];if(!v)v=dx11::uploadOriginalTexture(gpu,t);return v.Get();}
 ID3D11InputLayout* layout(const render::MeshData* mesh,Material& m,uint32_t technique){auto& l=layouts[{mesh,m.program.get()}];if(!l)l=dx11::originalInputLayout(gpu,*mesh,m.data.programs[m.data.pass(technique,0).vertex].bytecode);return l.Get();}
 const dx11::OriginalMesh& meshBuffers(const render::MeshData* mesh){auto f=buffers.find(mesh);if(f==buffers.end())f=buffers.emplace(mesh,dx11::uploadOriginalMeshBuffers(gpu,*mesh)).first;return f->second;}
 void env(dx11::OriginalProgram& p){const auto& l=lighting;p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);p.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);}
 // textures: per scene terrain texture index, the TextureData to bind (classic or enhanced)
 Bytes render(const View& v,const std::vector<const render::TextureData*>& textures){
  const auto& s=*v.scene;auto* ctx=gpu.context();const auto grid=render::legacySampleGrid(v.viewProjection,size,size);
  gpu.clear({.55f,.62f,.72f,1});ID3D11RenderTargetView* rt=gpu.target();ctx->OMSetRenderTargets(1,&rt,depth.Get());ctx->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vp{0,0,float(size),float(size),0,1};ctx->RSSetViewports(1,&vp);
  const std::array<float,4> fog{0,0,0,0},time{0,0,0,0};
  for(const auto& ref:s.order){
   if(ref.kind==render::WorldDrawKind::Terrain){const auto& t=s.terrain[ref.index];auto& m=material(t.effect,t.technique);auto& p=*m.program;env(p);p.matrix("REPWorldMatrix",t.world);p.matrix("REPViewProjectionMatrix",grid);
    for(size_t k=0;k<t.textures.size();++k){const auto n="NearSampler"+std::to_string(k);p.texture(n,srv(*textures[t.textures[k]]));p.sampler(n,sampling.Get());}
    m.state->bind(ctx,&p,fog);p.bind(ctx);const auto* mesh=&s.terrainMeshes[t.mesh];meshBuffers(mesh).draw(ctx,t.range.firstFace*3,t.range.faceCount*3,layout(mesh,m,t.technique));continue;}
   const auto& d=s.props.draws[ref.index];if(d.metal||d.water||d.textureAnimation)continue;   // identical on both sides; not needed for ground views
   auto& m=material(d.effect,d.technique);auto& p=*m.program;env(p);p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",grid);
   if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto w=render::windParams(lighting);const auto dir=render::windDirection(lighting);const auto ow=render::windDirectionObjectSpace(lighting,d.world);
    p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);p.floats("REPEyePos",v.eye.data(),3);p.floats("REPTimeParams",time.data(),4);}
   p.texture("LinearSampler_2",srv(s.props.textures[d.texture]));p.sampler("LinearSampler_2",sampling.Get());
   m.state->bind(ctx,&p,fog);p.bind(ctx);const auto* mesh=&s.props.meshes[d.mesh];meshBuffers(mesh).draw(ctx,d.range.firstFace*3,d.range.faceCount*3,layout(mesh,m,d.technique));}
  return gpu.readbackBgra();}
};
struct Stats {double lum=0;std::array<double,3> rgb{};};
Stats stats(const Bytes& bgra){Stats s;const size_t n=bgra.size()/4;for(size_t i=0;i<n;++i){const double r=bgra[i*4+2]/255.,g=bgra[i*4+1]/255.,b=bgra[i*4]/255.;s.rgb[0]+=r;s.rgb[1]+=g;s.rgb[2]+=b;s.lum+=.2126*r+.7152*g+.0722*b;}
 s.lum/=double(n);for(auto& c:s.rgb)c/=double(n);return s;}

// Single-tile biome scene (terrain only) through the existing loaders; effect = terrain_new_<palette size>mat.teq,
// the authored rule the world audit verifies for every chunk.
struct Biome {const char* tile;uint32_t material;const char* label;};
render::WorldSceneData loadTile(const std::string& tile,const TerrainMaterials& materials,const ResourceCatalog& catalog,std::vector<std::string>& names,Terrain& source){
 render::WorldSceneData s;source=readTerrain(readAsset(dataRoot/L"mesh"/(tile+".ter")));s.terrainMeshes.push_back(prepareTerrain(source));s.terrainMeshNames.push_back(tile+".ter");
 std::map<uint32_t,size_t> index;for(size_t sub=0;sub<source.materials.size();++sub){const auto& chunk=source.materials[sub];if(chunk.ranges.size()!=1||!chunk.ranges[0].faceCount||uint64_t(chunk.ranges[0].firstFace)+chunk.ranges[0].faceCount>source.indices.size()/3)continue;   // as loadS18WorldScene: single-range chunks only
  render::WorldTerrainDraw d;d.mesh=0;d.effect="terrain_new_"+std::to_string(chunk.palette.size())+"mat.teq";d.technique=0;d.subset=uint32_t(sub);d.range=chunk.ranges[0];d.world={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
  for(const auto id:chunk.palette){auto f=index.find(id);if(f==index.end()){const auto* m=materials.find(id);const auto* r=m?resolveDdsTexture(catalog,m->layers[0].name+".dds"):nullptr;if(!r)throw std::runtime_error("tile palette texture");
    s.terrainTextures.push_back(prepareTexture(readTexture(readAsset(dataRoot/r->name))));names.push_back(modterrain::normalizeName(m->layers[0].name));f=index.emplace(id,s.terrainTextures.size()-1).first;}d.textures.push_back(f->second);}
  s.order.push_back({render::WorldDrawKind::Terrain,s.terrain.size()});s.terrain.push_back(std::move(d));}
 return s;}
float groundAt(const Terrain& t,float x,float z){float best=-1e30f;for(size_t i=0;i+2<t.indices.size();i+=3){const auto& a=t.vertices[t.indices[i]].position;const auto& b=t.vertices[t.indices[i+1]].position;const auto& c=t.vertices[t.indices[i+2]].position;
  const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;const float u=((b[2]-c[2])*(x-c[0])+(c[0]-b[0])*(z-c[2]))/d,w=((c[2]-a[2])*(x-c[0])+(a[0]-c[0])*(z-c[2]))/d;
  if(u<-1e-4f||w<-1e-4f||1-u-w<-1e-4f)continue;best=std::max(best,u*a[1]+w*b[1]+(1-u-w)*c[1]);}return best;}
}
int main(int argc,char** argv){try{
 unitChecks();
 const bool unitOnly=argc>1&&std::string(argv[1])=="--unit";if(unitOnly){std::cout<<(failures?"FAIL ":"PASS ")<<failures<<" failures\n";return failures?1:0;}
 const auto reports=dev/L"reports/mod_terrain";std::filesystem::create_directories(reports);
 const modterrain::TerrainTextureOverrides overrides(true,enhancedRoot);
 const TerrainMaterials materials(readAsset(portRoot/L"out/assets/terrain_materials.bin"));const ResourceCatalog catalog(readAsset(portRoot/L"out/assets/archive_index.raw"));
 std::map<std::string,render::TextureData> enhancedCache;
 const auto enhancedFor=[&](const std::vector<std::string>& names,const std::vector<render::TextureData>& classic){std::vector<const render::TextureData*> out;
  for(size_t i=0;i<names.size();++i){const auto file=overrides.resolve(names[i]);if(!file){out.push_back(&classic[i]);continue;}auto f=enhancedCache.find(names[i]);
   if(f==enhancedCache.end())f=enhancedCache.emplace(names[i],prepareTexture(readTexture(readAsset(*file)))).first;out.push_back(&f->second);}return out;};
 Renderer r;std::ostringstream json;json<<"{\"size\":"<<size<<",\"sun\":\"elevation 38, azimuth 140; ambient .42/.43/.47\",\"views\":[";bool first=true;
 const auto emit=[&](const View& v,const std::vector<std::string>& names,const std::vector<render::TextureData>& classicTex){
  std::vector<const render::TextureData*> classic;for(const auto& t:classicTex)classic.push_back(&t);const auto enhanced=enhancedFor(names,classicTex);
  const auto a=r.render(v,classic),b=r.render(v,enhanced);writePng(reports/(v.name+".png"),sideBySide(a,b),size*2,size);const auto sa=stats(a),sb=stats(b);
  std::set<std::string> used;for(const auto& t:v.scene->terrain)for(const auto k:t.textures)used.insert(names[k]);size_t swapped=0;for(const auto& n:used)swapped+=overrides.resolve(n).has_value();
  std::cout<<v.name<<": lum classic "<<fmt(sa.lum)<<" enhanced "<<fmt(sb.lum)<<" ("<<swapped<<"/"<<used.size()<<" textures enhanced)\n";
  json<<(first?"":",")<<"\n {\"name\":\""<<v.name<<"\",\"purpose\":\""<<v.purpose<<"\",\"png\":\"reports/mod_terrain/"<<v.name<<".png\",\"textures\":"<<used.size()<<",\"enhanced\":"<<swapped
   <<",\"classic_lum\":"<<fmt(sa.lum)<<",\"enhanced_lum\":"<<fmt(sb.lum)<<",\"classic_rgb\":["<<fmt(sa.rgb[0])<<","<<fmt(sa.rgb[1])<<","<<fmt(sa.rgb[2])<<"],\"enhanced_rgb\":["<<fmt(sb.rgb[0])<<","<<fmt(sb.rgb[1])<<","<<fmt(sb.rgb[2])<<"]}";first=false;};
 {  // S18 world scene: names per scene texture index from the tile palettes (same order loadS18WorldScene uses)
  const auto scene=render::loadS18WorldScene();std::vector<std::string> names(scene.terrainTextures.size());std::map<std::string,Terrain> tiles;
  for(const auto& d:scene.terrain){const auto& mesh=scene.terrainMeshNames[d.mesh];auto t=tiles.find(mesh);if(t==tiles.end())t=tiles.emplace(mesh,readTerrain(readAsset(dataRoot/L"mesh"/mesh))).first;
   const auto& pal=t->second.materials[d.subset].palette;for(size_t k=0;k<pal.size();++k)names[d.textures[k]]=modterrain::normalizeName(materials.find(pal[k])->layers[0].name);}
  for(const auto& c:scene.cameras){if(c.orthographic||c.name.rfind("ground_",0)!=0)continue;View v{"s18_"+c.name,c.purpose,&scene,c.view,c.projection,c.viewProjection,c.eye};emit(v,names,scene.terrainTextures);}
  // extra S18 view looking down-slope at the ground in front of the wide camera
  for(const auto& c:scene.cameras)if(c.name=="ground_wide"){V3 e=c.eye;const V3 dir=normal({c.target[0]-e[0],0,c.target[2]-e[2]});e[1]+=4;const V3 t{e[0]+dir[0]*14,e[1]-7,e[2]+dir[2]*14};
   View v{"s18_ground_close","ground at the player's feet (6 m eye, 14 m ahead)",&scene,lookAt(e,t),perspective(.785398f,1,500),{},e};v.viewProjection=render::multiply4(v.view,v.projection);emit(v,names,scene.terrainTextures);}
  r.forget();
 }
 const Biome biomes[]={{"terrain_i05",21,"snow"},{"terrain_q26",3,"sand"},{"terrain_g14",8,"autumn"},{"terrain_h16",9,"highlands"},{"terrain_z06",10,"jungle"},{"terrain_w16",2,"swamp"},{"terrain_y26",1,"wasteland"},{"terrain_s26",0,"dirt"}};
 for(const auto& b:biomes)try{std::vector<std::string> names;Terrain src;const auto scene=loadTile(b.tile,materials,catalog,names,src);
  // camera: chunk with the most faces that uses the biome material; eye 22 m out from its centroid, looking inward
  size_t best=0,bestFaces=0;for(size_t i=0;i<src.materials.size();++i){const auto& ch=src.materials[i];if(ch.ranges.size()!=1||std::find(ch.palette.begin(),ch.palette.end(),b.material)==ch.palette.end())continue;if(ch.ranges[0].faceCount>bestFaces){bestFaces=ch.ranges[0].faceCount;best=i;}}
  const auto& rg=src.materials[best].ranges[0];V3 c{0,0,0};for(uint32_t i=rg.firstVertex;i<rg.firstVertex+rg.vertexCount;++i)for(int k=0;k<3;++k)c[k]+=src.vertices[i].position[k];for(auto& x:c)x/=float(rg.vertexCount);
  V3 dir{-c[0],0,-c[2]};if(std::hypot(dir[0],dir[2])<1)dir={1,0,0};dir=normal(dir);
  const float ex=std::clamp(c[0]-dir[0]*22,-505.f,505.f),ez=std::clamp(c[2]-dir[2]*22,-505.f,505.f),tx=std::clamp(c[0]+dir[0]*10,-505.f,505.f),tz=std::clamp(c[2]+dir[2]*10,-505.f,505.f);
  const V3 eye{ex,groundAt(src,ex,ez)+2.5f,ez},target{tx,groundAt(src,tx,tz)+.5f,tz};
  View v{std::string("biome_")+b.label,std::string(b.tile)+" ground view over material "+std::to_string(b.material),&scene,lookAt(eye,target),perspective(.785398f,1,500),{},eye};v.viewProjection=render::multiply4(v.view,v.projection);
  emit(v,names,scene.terrainTextures);r.forget();}catch(const std::exception& e){r.forget();std::cout<<"biome "<<b.label<<" ("<<b.tile<<") skipped: "<<e.what()<<"\n";}
 json<<"\n]}\n";std::ofstream(reports/L"mod_terrain.json")<<json.str();
 std::cout<<(failures?"FAIL ":"PASS ")<<failures<<" failures; images in "<<reports.string()<<"\n";return failures?1:0;
}catch(const std::exception& e){std::cerr<<"mod_terrain test error: "<<e.what()<<"\n";return 2;}}
