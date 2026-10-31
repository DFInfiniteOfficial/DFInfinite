// mod_shadow fixture (hidden, offscreen DX11): the real S18 world scene (loadS18WorldScene, read-only reuse) plus the
// goblin_scout skinned actor, classic vs enhanced at three sun angles, GPU timings per cascade, parity with shadows
// disabled, and a shimmer check (sub-texel camera moves). Writes reports/mod_shadow/*.png + mod_shadow.json.
#include "mod_shadow.hpp"
#include "world_scene_data.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "actor_animation.hpp"
#include "actor_dispatch.hpp"
#include "actor_spawn.hpp"
#include "actor_definitions.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "world_transform.hpp"
#include <algorithm>
#include <chrono>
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
namespace sh=dx11::shadow;
namespace {
const char* env(const char* n){static char buf[2][256];static int k=0;size_t len=0;char* b=buf[k^=1];if(getenv_s(&len,b,256,n)||!len)return nullptr;return b;}
constexpr UINT size=768;
using Mat=std::array<float,16>;
void checked(HRESULT s,const char* w){if(FAILED(s))throw std::runtime_error(std::string("mod_shadow test: ")+w);}
const std::filesystem::path dev=df64path::port()/L"dx11_dev";
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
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
std::vector<uint8_t> rgb(const Bytes& bgra){std::vector<uint8_t> o(size_t(size)*size*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){o[j]=bgra[i+2];o[j+1]=bgra[i+1];o[j+2]=bgra[i];}return o;}
std::vector<uint8_t> sideBySide(const Bytes& l,const Bytes& r){const auto a=rgb(l),b=rgb(r);std::vector<uint8_t> o(size_t(size)*2*size*3);for(size_t y=0;y<size;++y){std::memcpy(&o[y*size*6],&a[y*size*3],size*3);std::memcpy(&o[y*size*6+size*3],&b[y*size*3],size*3);}return o;}
std::array<float,6> worldBox(const render::MeshData& mesh,uint32_t first,uint32_t count,const Mat& w){
 const render::Attribute* pos=nullptr;for(const auto& a:mesh.attributes)if(a.semantic==render::Semantic::Position&&a.semanticIndex==0)pos=&a;if(!pos)throw std::runtime_error("position attribute");
 std::array<float,6> b{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(uint32_t i=first;i<first+count;++i){float p[3];std::memcpy(p,mesh.vertices.data()+size_t(i)*mesh.stride+pos->offset,sizeof p);for(int k=0;k<3;++k){const float v=p[0]*w[k]+p[1]*w[4+k]+p[2]*w[8+k]+w[12+k];b[k]=std::min(b[k],v);b[k+3]=std::max(b[k+3],v);}}return b;}
struct Item {int kind=0;size_t index=0;std::string effect;uint32_t technique=0;const render::MeshData* mesh=nullptr;UINT first=0,count=0;Mat world{};std::array<float,6> box{};size_t subset=0;};
struct Actor {render::MeshData mesh;std::vector<std::vector<Mat>> palettes;std::vector<std::array<uint32_t,2>> ranges;render::TextureData texture;std::string effect;std::array<float,6> box{};};
struct Timing {std::vector<double> cascades;double shadow=0,main=0,total=0;size_t casterDraws=0;};
struct Renderer {
 const render::WorldSceneData& scene;const Actor& actor;dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;render::EffectState resolved;bool receiver=false;uint64_t frame=0;};
 std::map<std::string,Material> materials;std::set<std::string> missing;uint64_t frame=0;std::map<const render::MeshData*,dx11::OriginalMesh> buffers;std::map<std::pair<const render::MeshData*,const void*>,dx11::ComPtr<ID3D11InputLayout>> layouts;
 std::map<size_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTex,propTex;dx11::ComPtr<ID3D11ShaderResourceView> environment,actorTex;
 std::vector<Item> items;render::EnvironmentLighting lighting;std::unique_ptr<sh::ShadowMaps> maps;sh::Settings mapSettings;
 dx11::ComPtr<ID3D11Query> disjoint,stats;D3D11_QUERY_DATA_PIPELINE_STATISTICS lastStats{};std::vector<dx11::ComPtr<ID3D11Query>> stamps;
 Renderer(const render::WorldSceneData& s,const Actor& a,bool warp):scene(s),actor(a),gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware){gpu.resize(size,size);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
  D3D11_QUERY_DESC qd{D3D11_QUERY_TIMESTAMP_DISJOINT,0};checked(gpu.device()->CreateQuery(&qd,&disjoint),"query");{D3D11_QUERY_DESC ps{D3D11_QUERY_PIPELINE_STATISTICS,0};checked(gpu.device()->CreateQuery(&ps,&stats),"stats");}qd.Query=D3D11_QUERY_TIMESTAMP;stamps.resize(8);for(auto& q:stamps)checked(gpu.device()->CreateQuery(&qd,&q),"stamp");
  for(const auto& ref:scene.order){Item it;if(ref.kind==render::WorldDrawKind::Terrain){const auto& d=scene.terrain[ref.index];it.kind=0;it.effect=d.effect;it.technique=d.technique;it.mesh=&scene.terrainMeshes[d.mesh];it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.world=d.world;it.box=worldBox(*it.mesh,d.range.firstVertex,d.range.vertexCount,d.world);}
   else{const auto& d=scene.props.draws[ref.index];it.kind=1;it.effect=d.effect;it.technique=d.technique;it.mesh=&scene.props.meshes[d.mesh];it.first=d.range.firstFace*3;it.count=d.range.faceCount*3;it.world=d.world;it.box=worldBox(*it.mesh,d.range.firstVertex,d.range.vertexCount,d.world);}
   it.index=ref.index;items.push_back(it);}
  for(size_t i=0;i<actor.ranges.size();++i){Item it;it.kind=2;it.subset=i;it.effect=actor.effect;it.mesh=&actor.mesh;it.first=actor.ranges[i][0]*3;it.count=actor.ranges[i][1]*3;it.box=actor.box;items.push_back(it);}
 }
 // root: "classic" | "receive" | "cast"
 Material* material(const std::string& effect,uint32_t technique,const std::string& root,bool water,bool actorPack){
  {const auto key=root+"|"+effect+"|"+std::to_string(technique);auto f=materials.find(key);if(f!=materials.end()&&f->second.program)return &f->second;if(missing.count(key))return root=="cast"?nullptr:material(effect,technique,"classic",water,actorPack);}
  const auto stem=std::filesystem::path(effect).stem();std::filesystem::path dir;
  if(root=="classic")dir=actorPack?dev/L"out_actor/skin_effects"/stem:dev/L"out/fixed_function"/stem;else{dir=dev/L"out_mod_shadow/packs"/root/stem;if(!std::filesystem::exists(dir/L"effect.dfe")){missing.insert(root+"|"+effect+"|"+std::to_string(technique));}if(missing.count(root+"|"+effect+"|"+std::to_string(technique)))return root=="cast"?nullptr:material(effect,technique,"classic",water,actorPack);}
  const auto key=root+"|"+effect+"|"+std::to_string(technique);auto& m=materials[key];if(m.program)return &m;
  m.data=render::readEffectData(readAsset(dir/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("technique "+effect);const auto& pass=m.data.pass(technique,0);
  std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);
  auto states=pass.states;if(water)states.erase("DitherEnable");m.resolved=render::resolveEffectState(states,pass.indexed,render::EffectState{});m.state=std::make_unique<dx11::PassState>(gpu,m.resolved);m.receiver=root=="receive";return &m;}
 ID3D11InputLayout* layout(const render::MeshData* mesh,Material& m,uint32_t technique){auto& l=layouts[{mesh,m.program.get()}];if(!l)l=dx11::originalInputLayout(gpu,*mesh,m.data.programs[m.data.pass(technique,0).vertex].bytecode);return l.Get();}
 const dx11::OriginalMesh& meshBuffers(const render::MeshData* mesh){auto f=buffers.find(mesh);if(f==buffers.end())f=buffers.emplace(mesh,dx11::uploadOriginalMeshBuffers(gpu,*mesh)).first;return f->second;}
 ID3D11ShaderResourceView* propTexture(size_t i){auto f=propTex.find(i);if(f==propTex.end())f=propTex.emplace(i,dx11::uploadOriginalTexture(gpu,scene.props.textures[i])).first;return f->second.Get();}
 // Per-draw uniforms exactly as world_scene.cpp's DX11World binds them (shadow pass: light matrices, same camera eye).
 void bindDraw(dx11::OriginalProgram& p,const Item& it,const Mat& vp,const Mat& view,const Mat& proj,const std::array<float,3>& eye){
  const auto& l=lighting;p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);p.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);
  p.matrix("REPViewProjectionMatrix",vp);const std::array<float,4> time{0,0,0,0};
  if(it.kind==0){const auto& t=scene.terrain[it.index];p.matrix("REPWorldMatrix",t.world);for(size_t s=0;s<t.textures.size();++s){auto f=terrainTex.find(t.textures[s]);if(f==terrainTex.end())f=terrainTex.emplace(t.textures[s],dx11::uploadOriginalTexture(gpu,scene.terrainTextures[t.textures[s]])).first;const auto n="NearSampler"+std::to_string(s);p.texture(n,f->second.Get());p.sampler(n,sampling.Get());}return;}
  if(!environment&&scene.props.environment)environment=dx11::uploadOriginalTexture(gpu,*scene.props.environment);
  if(it.kind==2){if(!actorTex)actorTex=dx11::uploadOriginalTexture(gpu,actor.texture);p.matrixArray("REAnimWorldMatrixArray",actor.palettes[it.subset]);p.matrix("REPViewMatrix",view);p.floats("REPTimeParams",time.data(),4);p.texture("LinearSampler_2",actorTex.Get());p.sampler("LinearSampler_2",sampling.Get());p.texture("Environment_Sampler",environment.Get());p.sampler("Environment_Sampler",sampling.Get());return;}
  const auto& d=scene.props.draws[it.index];p.matrix("REPWorldMatrix",d.world);
  if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto w=render::windParams(l);const auto dir=render::windDirection(l);const auto ow=render::windDirectionObjectSpace(l,d.world);p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);p.floats("REPEyePos",eye.data(),3);p.floats("REPTimeParams",time.data(),4);}
  if(d.metal){p.texture("Environment_Sampler",environment.Get());p.sampler("Environment_Sampler",sampling.Get());p.matrix("REPViewMatrix",view);p.matrix("REPProjectionMatrix",proj);}
  if(d.textureAnimation||d.effect=="prop_alphametal.teq")p.floats("REPTimeParams",time.data(),4);
  if(d.water){const auto w=render::windParams(l);p.floats("REPTimeParams",time.data(),4);p.floats("REEnvWindParams",w.data(),4);for(const auto& layer:d.layers){const auto n="DF64_REPTexture"+std::to_string(layer.first);p.texture(n,propTexture(layer.second));p.sampler(n,sampling.Get());}}
  p.texture("LinearSampler_2",propTexture(d.texture));p.sampler("LinearSampler_2",sampling.Get());}
 bool water(const Item& it)const{return it.kind==1&&scene.props.draws[it.index].water;}
 Bytes render(const render::WorldCamera& cam,const sh::Settings& s,bool shadowsOn,Timing* timing,std::vector<sh::Cascade>* outCascades=nullptr,const sh::View* fit=nullptr){
  auto* ctx=gpu.context();++frame;
  const auto grid=render::legacySampleGrid(cam.viewProjection,size,size),gridProj=render::legacySampleGrid(cam.projection,size,size);
  const sh::View v=fit?*fit:sh::View{cam.eye,{cam.view[2],cam.view[6],cam.view[10]},cam.fov,1,cam.nearPlane};
  const auto light=render::planetaryLightDir1(lighting);std::vector<sh::Cascade> cs;const auto profile=sh::profile(s.quality);
  if(s.enhanced){if(!maps||maps->profile().resolution!=profile.resolution||maps->profile().cascades!=profile.cascades||mapSettings.slopeBias!=s.slopeBias){maps=std::make_unique<sh::ShadowMaps>(gpu,profile,s);mapSettings=s;}cs=sh::cascades(v,light,s,profile);}
  if(outCascades)*outCascades=cs;
  if(timing){ctx->Begin(disjoint.Get());ctx->End(stamps[0].Get());}
  size_t casterDraws=0;
  if(s.enhanced&&shadowsOn)for(uint32_t c=0;c<cs.size();++c){maps->beginCascade(ctx,c);
   for(const auto& it:items){if(water(it)||!sh::intersects(cs[c],it.box))continue;auto* m=material(it.effect,it.technique,"cast",false,it.kind==2);if(!m)continue;
    const bool cutout=m->resolved.alphaTest;const uint32_t tech=cutout?1:0;auto* cm=material(it.effect,tech,"cast",false,it.kind==2);
    bindDraw(*cm->program,it,cs[c].viewProjection,cs[c].view,cs[c].projection,cam.eye);maps->bindCaster(ctx,*cm->program,cutout,m->resolved);
    meshBuffers(it.mesh).draw(ctx,it.first,it.count,layout(it.mesh,*cm,tech));++casterDraws;}
   if(timing)ctx->End(stamps[1+c].Get());}
  if(s.enhanced&&shadowsOn)maps->endShadowPass(ctx);
  if(timing)for(uint32_t c=(s.enhanced&&shadowsOn)?uint32_t(cs.size()):0;c<4;++c)ctx->End(stamps[1+c].Get());
  gpu.clear(unpack(scene.clearColor));ID3D11RenderTargetView* rt=gpu.target();ctx->OMSetRenderTargets(1,&rt,depth.Get());ctx->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vp{0,0,float(size),float(size),0,1};ctx->RSSetViewports(1,&vp);
  const auto fog=unpack(lighting.packedFogColor&0xffffffu);
  ctx->Begin(stats.Get());
  for(const auto& it:items){const bool use=s.enhanced;auto* m=material(it.effect,it.technique,use?"receive":"classic",water(it),it.kind==2);
   bindDraw(*m->program,it,grid,cam.view,gridProj,cam.eye);if(m->receiver&&m->frame!=frame){m->frame=frame;maps->bindReceiver(*m->program,cs,v,grid,light,s,shadowsOn);}
   m->state->bind(ctx,m->program.get(),fog);m->program->bind(ctx);meshBuffers(it.mesh).draw(ctx,it.first,it.count,layout(it.mesh,*m,it.technique));}
  ctx->End(stats.Get());while(ctx->GetData(stats.Get(),&lastStats,sizeof lastStats,0)!=S_OK){}
  if(timing){ctx->End(stamps[5].Get());ctx->End(disjoint.Get());
   D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(ctx->GetData(disjoint.Get(),&dj,sizeof dj,0)!=S_OK){}
   std::array<uint64_t,6> t{};for(size_t i=0;i<6;++i)while(ctx->GetData(stamps[i].Get(),&t[i],sizeof(uint64_t),0)!=S_OK){}
   const auto ms=[&](uint64_t a,uint64_t b){return dj.Disjoint?-1.0:double(b-a)*1000.0/double(dj.Frequency);};
   timing->cascades.clear();for(size_t c=0;c<cs.size()&&s.enhanced&&shadowsOn;++c)timing->cascades.push_back(ms(t[c],t[c+1]));
   const size_t last=s.enhanced&&shadowsOn?cs.size():4;timing->shadow=ms(t[0],t[last]);timing->main=ms(t[last],t[5]);timing->total=ms(t[0],t[5]);timing->casterDraws=casterDraws;}
  return gpu.readbackBgra();}
};
struct Diff {size_t channels=0,pixels=0;unsigned maximum=0;double mean=0;};
Diff compare(const Bytes& a,const Bytes& b){Diff d;uint64_t total=0;for(size_t p=0;p<a.size()/4;++p){bool any=false;for(int k=0;k<4;++k){const unsigned x=unsigned(std::abs(int(a[p*4+k])-int(b[p*4+k])));total+=x;d.channels+=x!=0;any|=x!=0;d.maximum=std::max(d.maximum,x);}d.pixels+=any;}d.mean=double(total)/a.size();return d;}
Actor loadGoblin(const render::WorldSceneData& scene,const render::WorldCamera& cam){
 const std::filesystem::path root=df64path::data(),port=df64path::port();Actor out;
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
 const auto* def=definitions.find("xml/animations/goblin_scout.xml");if(!def)throw std::runtime_error("goblin definition");const auto* shader=shaders.find(def->globalShader);if(!shader)throw std::runtime_error("goblin shader");out.effect=shader->effect();
 ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);spawner.spawn({1,"xml/animations/goblin_scout.xml","neutral_run_forward",0,0});actors.advance(1,.175f);
 const auto owner=actors.mesh(1);const auto& mesh=*owner;const auto reference=buildActorReferencePose(mesh.bones);out.mesh=prepareMesh(mesh);
 ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));const auto* rec=resolveDdsTexture(catalog,animationName(mesh.materials[0].textureNames[0]));if(!rec)throw std::runtime_error("goblin texture");out.texture=prepareTexture(readTexture(readAsset(root/rec->name)));
 const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};const auto& pose=actors.pose(1);
 std::vector<std::vector<ActorMatrix>> local;std::array<float,3> lo{1e30f,1e30f,1e30f},hi{-1e30f,-1e30f,-1e30f};
 for(const auto& sub:mesh.skinMaterials){std::vector<ActorMatrix> pal(26,identity);for(const auto& m:sub.boneMapping)pal[m[0]]=actorMultiply(reference.inverse[m[1]],pose[m[1]]);
  for(uint32_t v=sub.fields[4];v<sub.fields[4]+sub.fields[5];++v){const auto* data=mesh.vertexBytes.data()+size_t(v)*mesh.stride;float w;std::memcpy(&w,data+12,4);const auto a=transformPosition(pal[data[24]],mesh.positions[v]),b=transformPosition(pal[data[25]],mesh.positions[v]);for(int k=0;k<3;++k){const float x=a[k]*w+b[k]*(1-w);lo[k]=std::min(lo[k],x);hi[k]=std::max(hi[k],x);}}
  local.push_back(pal);out.ranges.push_back({sub.fields[2],sub.fields[3]});}
 // Ground under a point 60% of the way from the eye to the view target (vertical ray over S18 terrain triangles).
 const float px=cam.eye[0]+(cam.target[0]-cam.eye[0])*.6f,pz=cam.eye[2]+(cam.target[2]-cam.eye[2])*.6f;float ground=-1e30f;
 for(const auto& t:scene.terrain){const auto& m=scene.terrainMeshes[t.mesh];const render::Attribute* pa=nullptr;for(const auto& a:m.attributes)if(a.semantic==render::Semantic::Position)pa=&a;
  const auto P=[&](uint32_t i){std::array<float,3> p;std::memcpy(p.data(),m.vertices.data()+size_t(i)*m.stride+pa->offset,12);for(int k=0;k<3;++k)p[k]+=t.world[12+k];return p;};
  const bool wide=m.indexFormat==render::IndexFormat::UInt32;const auto I=[&](size_t i){if(wide){uint32_t x;std::memcpy(&x,m.indices.data()+i*4,4);return x;}uint16_t x;std::memcpy(&x,m.indices.data()+i*2,2);return uint32_t(x);};
  for(uint32_t f=t.range.firstFace;f<t.range.firstFace+t.range.faceCount;++f){const auto a=P(I(f*3)),b=P(I(f*3+1)),c=P(I(f*3+2));const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;
   const float u=((b[2]-c[2])*(px-c[0])+(c[0]-b[0])*(pz-c[2]))/d,w=((c[2]-a[2])*(px-c[0])+(a[0]-c[0])*(pz-c[2]))/d;if(u<-1e-4f||w<-1e-4f||1-u-w<-1e-4f)continue;ground=std::max(ground,u*a[1]+w*b[1]+(1-u-w)*c[1]);}}
 if(ground<-1e29f)throw std::runtime_error("goblin ground");
 // actor_world.cpp: palette = inverse reference * pose * Scale(0.0254) * placement (SFAnimationContainer).
 constexpr float k=.0254f;for(int a=0;a<3;++a){lo[a]*=k;hi[a]*=k;}
 const Mat place{k,0,0,0,0,k,0,0,0,0,k,0,px-(lo[0]+hi[0])*.5f,ground-lo[1],pz-(lo[2]+hi[2])*.5f,1};
 for(auto& pal:local){std::vector<Mat> world;for(const auto& m:pal)world.push_back(render::multiply4(m,place));out.palettes.push_back(world);}
 out.box={lo[0]+place[12],lo[1]+place[13],lo[2]+place[14],hi[0]+place[12],hi[1]+place[13],hi[2]+place[14]};(void)0;
 std::cout<<"goblin height "<<hi[1]-lo[1]<<" placed at "<<px<<','<<ground<<','<<pz<<"\n";return out;}
std::string fmt(double v){std::ostringstream s;s<<std::fixed<<std::setprecision(3)<<v;return s.str();}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";
 const auto scene=render::loadS18WorldScene();
 const render::WorldCamera* tent=nullptr;for(const auto& c:scene.cameras)if(c.name=="ground_tent")tent=&c;if(!tent)throw std::runtime_error("tent camera");
 const auto goblin=loadGoblin(scene,*tent);
 Renderer r(scene,goblin,warp);const auto reports=dev/L"reports/mod_shadow";std::filesystem::create_directories(reports);
 struct Sun {const char* name;float elevation,azimuth;};const Sun suns[]={{"high",62,35},{"mid",38,140},{"low",16,250}};
 const auto setSun=[&](const Sun& s){auto& l=r.lighting;l=scene.lighting;const float e=s.elevation*3.14159265f/180,a=s.azimuth*3.14159265f/180;
  l.ambient={.42f,.43f,.47f,1};l.planetaryColor={.80f,.74f,.62f,1};l.planetaryLightDir[0]={-std::cos(e)*std::sin(a),-std::sin(e),-std::cos(e)*std::cos(a)};l.present|=render::env_present::planets;l.planetCount=std::max(l.planetCount,1u);};
 std::ostringstream json;json<<"{\"device\":\""<<(warp?"warp":"hardware")<<"\",\"adapter\":"<<jsonString(r.gpu.adapterName())<<",\"size\":"<<size<<",\"views\":[";
 sh::Settings enhanced;sh::Settings classic;classic.enhanced=false;bool first=true,failed=false;
 for(const char* viewName:{"ground_forest","ground_tent","ground_metal"}){if(env("MODSHADOW_VIEW")&&std::string(viewName)!=env("MODSHADOW_VIEW"))continue;const render::WorldCamera* cam=nullptr;for(const auto& c:scene.cameras)if(c.name==viewName)cam=&c;
  for(const auto& sun:suns){setSun(sun);
   const auto a=r.render(*cam,classic,false,nullptr);
   const auto off=r.render(*cam,enhanced,false,nullptr);const auto parity=compare(a,off);
   Timing t;Bytes b;std::vector<double> totals,shadows,mains;std::vector<std::vector<double>> per;
   for(int rep=0;rep<6;++rep){b=r.render(*cam,enhanced,true,&t);if(rep){totals.push_back(t.total);shadows.push_back(t.shadow);mains.push_back(t.main);per.push_back(t.cascades);}}
   Timing tc;std::vector<double> ctot;for(int rep=0;rep<6;++rep){r.render(*cam,classic,false,&tc);if(rep)ctot.push_back(tc.total);}
   Timing toff;std::vector<double> otot;for(int rep=0;rep<6;++rep){r.render(*cam,enhanced,false,&toff);if(rep)otot.push_back(toff.total);}
   const auto c0=std::chrono::steady_clock::now();r.render(*cam,enhanced,true,nullptr);const double cpuMs=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-c0).count();
   {r.render(*cam,classic,false,nullptr);const auto c=r.lastStats;r.render(*cam,enhanced,false,nullptr);const auto e=r.lastStats;std::cout<<"stats classic VS "<<c.VSInvocations<<" PS "<<c.PSInvocations<<" prim "<<c.CPrimitives<<" | enhanced-off VS "<<e.VSInvocations<<" PS "<<e.PSInvocations<<" prim "<<e.CPrimitives<<std::endl;}
   const auto c1=std::chrono::steady_clock::now();r.render(*cam,classic,false,nullptr);const double cpuClassic=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-c1).count();
   const auto median=[](std::vector<double> v){std::sort(v.begin(),v.end());return v[v.size()/2];};
   std::vector<double> casc;for(size_t c=0;c<per[0].size();++c){std::vector<double> x;for(auto& p:per)x.push_back(p[c]);casc.push_back(median(x));}
   sh::Settings dbg=enhanced;dbg.debug=2;const auto vis=r.render(*cam,dbg,true,nullptr);
   const std::string stem=std::string(viewName)+"_"+sun.name;
   writePng(reports/(stem+"_classic_vs_enhanced.png"),sideBySide(a,b),size*2,size);writePng(reports/(stem+"_cascades.png"),rgb(vis),size,size);
   const auto shade=compare(a,b);const bool parityOk=parity.maximum<=1&&parity.channels<=size*size/1000;failed|=!parityOk;
   std::cout<<std::left<<std::setw(26)<<stem<<" parity(off==classic) ch "<<parity.channels<<" max "<<parity.maximum<<(parityOk?" ok":" FAIL")<<" | shadowed px "<<shade.pixels<<" | GPU ms classic "<<fmt(median(ctot))<<" enhanced "<<fmt(median(totals))<<" (shadow "<<fmt(median(shadows))<<" [";
   for(size_t c=0;c<casc.size();++c)std::cout<<(c?" ":"")<<fmt(casc[c]);std::cout<<"] main "<<fmt(median(mains))<<") off "<<fmt(median(otot))<<" wall "<<fmt(cpuMs)<<" classic wall "<<fmt(cpuClassic)<<" casters "<<t.casterDraws<<"\n";
   if(!first)json<<',';first=false;json<<"{\"view\":\""<<viewName<<"\",\"sun\":\""<<sun.name<<"\",\"elevation\":"<<sun.elevation<<",\"azimuth\":"<<sun.azimuth<<",\"parity_channels\":"<<parity.channels<<",\"parity_max\":"<<parity.maximum<<",\"shadowed_pixels\":"<<shade.pixels<<",\"gpu_ms_classic\":"<<median(ctot)<<",\"gpu_ms_enhanced\":"<<median(totals)<<",\"gpu_ms_shadow\":"<<median(shadows)<<",\"gpu_ms_main\":"<<median(mains)<<",\"gpu_ms_cascades\":[";
   for(size_t c=0;c<casc.size();++c)json<<(c?",":"")<<casc[c];json<<"],\"caster_draws\":"<<t.casterDraws<<"}";}}
 json<<"],\"quality\":[";
 // Quality profiles (forest, mid sun).
 {const render::WorldCamera* cam=nullptr;for(const auto& c:scene.cameras)if(c.name=="ground_forest")cam=&c;setSun(suns[1]);bool f2=true;
  for(auto q:{sh::Quality::Low,sh::Quality::Medium,sh::Quality::High,sh::Quality::Ultra}){sh::Settings s=enhanced;s.quality=q;Timing t;std::vector<double> x,y;Bytes img;for(int rep=0;rep<6;++rep){img=r.render(*cam,s,true,&t);if(rep){x.push_back(t.total);y.push_back(t.shadow);}}std::sort(x.begin(),x.end());std::sort(y.begin(),y.end());
   writePng(reports/(std::string("quality_")+sh::name(q)+".png"),rgb(img),size,size);
   std::cout<<"quality "<<sh::name(q)<<" ("<<sh::profile(q).cascades<<"x"<<sh::profile(q).resolution<<" pcf r"<<sh::profile(q).pcfRadius<<") total "<<fmt(x[2])<<" ms, shadow "<<fmt(y[2])<<" ms\n";
   json<<(f2?"":",")<<"{\"quality\":\""<<sh::name(q)<<"\",\"gpu_ms_total\":"<<x[2]<<",\"gpu_ms_shadow\":"<<y[2]<<"}";f2=false;}}
 json<<"],\"shimmer\":[";
 // Shimmer: 9 camera poses 1.3 cm apart sideways plus 0.15 degree yaw steps; visibility-only output. Stable vs unsnapped.
 {const render::WorldCamera* base=nullptr;for(const auto& c:scene.cameras)if(c.name=="ground_forest")base=&c;setSun(suns[2]);bool f3=true;
  for(bool stable:{true,false}){sh::Settings s=enhanced;s.stable=stable;s.debug=1;Bytes previous;double sum=0;size_t flips=0,frames=0;std::vector<float> radii;
   for(int k=0;k<9;++k){render::WorldCamera c=*base;const float yaw=k*.15f*3.14159265f/180,cy=std::cos(yaw),sy=std::sin(yaw);
    const std::array<float,3> f0{c.target[0]-c.eye[0],c.target[1]-c.eye[1],c.target[2]-c.eye[2]};const std::array<float,3> right{f0[2],0,-f0[0]};const float rl=std::sqrt(right[0]*right[0]+right[2]*right[2]);
    for(int a=0;a<3;a+=2)c.eye[a]+=right[a]/rl*.013f*k;c.target={c.eye[0]+f0[0]*cy-f0[2]*sy,c.eye[1]+f0[1],c.eye[2]+f0[0]*sy+f0[2]*cy};
    const auto z=[&]{std::array<float,3> v{c.target[0]-c.eye[0],c.target[1]-c.eye[1],c.target[2]-c.eye[2]};const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return std::array<float,3>{v[0]/l,v[1]/l,v[2]/l};}();
    const std::array<float,3> x0{z[2],0,-z[0]};const float xl=std::sqrt(x0[0]*x0[0]+x0[2]*x0[2]);const std::array<float,3> x{x0[0]/xl,0,x0[2]/xl},y{z[1]*x[2]-z[2]*x[1],z[2]*x[0]-z[0]*x[2],z[0]*x[1]-z[1]*x[0]};
    const auto d=[&](const std::array<float,3>& a){return a[0]*c.eye[0]+a[1]*c.eye[1]+a[2]*c.eye[2];};
    // The rendered camera stays fixed; only the camera the cascades are fitted to moves, so every pixel change is shimmer.
    const sh::View fitView{c.eye,z,c.fov,1,c.nearPlane};
    std::vector<sh::Cascade> cs;const auto img=r.render(*base,s,true,nullptr,&cs,&fitView);for(const auto& q:cs)radii.push_back(q.radius);
    if(k==0)writePng(reports/(std::string("shimmer_")+(stable?"stable":"unsnapped")+"_f0.png"),rgb(img),size,size);
    if(!previous.empty()){for(size_t p=0;p<img.size();p+=4){const int dv=std::abs(int(img[p+1])-int(previous[p+1]));sum+=dv/255.0;flips+=dv>64;}++frames;}previous=img;}
   const double mean=sum/(double(frames)*size*size);std::cout<<"shimmer "<<(stable?"stable  ":"unsnapped")<<": mean |dVis| per frame "<<std::setprecision(6)<<mean<<", pixels flipping >25% per frame "<<flips/frames<<"\n";
   json<<(f3?"":",")<<"{\"stable\":"<<(stable?"true":"false")<<",\"mean_visibility_delta\":"<<mean<<",\"flip_pixels_per_frame\":"<<flips/frames<<"}";f3=false;}}
 json<<"]}\n";{std::ofstream o(reports/(std::string("mod_shadow_")+(warp?"warp":"hardware")+".json"));o<<json.str();}
 if(failed){std::cerr<<"FAIL mod_shadow: enhanced-with-shadows-off differs from classic\n";return 2;}
 std::cout<<"DONE mod_shadow fixture ("<<r.gpu.adapterName()<<")\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL mod_shadow: "<<e.what()<<'\n';return 1;}}
