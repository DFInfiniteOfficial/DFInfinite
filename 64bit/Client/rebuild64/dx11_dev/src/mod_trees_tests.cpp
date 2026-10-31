// Hidden fixture + tests for the enhanced vegetation texture overrides (mod_trees.*).
//  --unit       : switch parsing + override table contract (no GPU).
//  --inventory  : world-wide scan of every level page (read-only) -> reports/mod_trees/inventory.json + uv_triangles.bin.
//  --views FILE : forest views, classic vs enhanced (DX11 hardware, offscreen) -> reports/mod_trees/*.png + views.json.
//                 FILE lines: name level cx cy cz radius eyeX eyeY eyeZ targetX targetY targetZ
//  --footprint  : trunk footprints of the tree meshes (step 2) -> reports/mod_trees/footprints.json
// Offscreen DX11 target, no window, no game launch.
#include "mod_trees.hpp"
#include "mod_tree_models.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "static_mesh.hpp"
#include "scene_environment.hpp"
#include "world_collision.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT width=768;
const std::filesystem::path dev=df64path::port()/L"dx11_dev",reports=df64path::port()/L"dx11_dev\\reports\\mod_trees";
void checked(HRESULT s,const char* what){if(FAILED(s))throw std::runtime_error(std::string("mod trees fixture: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
std::string json(const std::string& s){std::string o="\"";for(const char c:s){if(c=='"'||c=='\\'){o+='\\';o+=c;}else if(static_cast<unsigned char>(c)<32)o+=' ';else o+=c;}return o+"\"";}
void writePng(const std::filesystem::path& path,uint32_t w,uint32_t h,const std::vector<uint8_t>& rgb){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(h)*(w*3+1));for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("mod trees png");}
void writeStrip(const std::filesystem::path& path,const std::vector<const Bytes*>& frames){const uint32_t w=width*static_cast<uint32_t>(frames.size());std::vector<uint8_t> rgb(size_t(w)*width*3);
 for(size_t f=0;f<frames.size();++f)for(size_t y=0;y<width;++y)for(size_t x=0;x<width;++x){const auto* s=&(*frames[f])[(y*width+x)*4];auto* d=&rgb[(y*w+f*width+x)*3];d[0]=s[2];d[1]=s[1];d[2]=s[0];}writePng(path,w,width,rgb);}
using V3=std::array<float,3>;
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
modtrees::Mat multiply(const modtrees::Mat& a,const modtrees::Mat& b){modtrees::Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
struct Camera {modtrees::Mat view{},projection{},viewProjection{};V3 eye{};};
Camera perspective(const V3& eye,const V3& target,float fov,float zn,float zf){Camera f;f.eye=eye;const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 f.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};const float h=1.0f/std::tan(fov*.5f);f.projection={};f.projection[0]=h;f.projection[5]=h;f.projection[10]=zf/(zf-zn);f.projection[11]=1;f.projection[14]=-zn*zf/(zf-zn);
 f.viewProjection=multiply(f.view,f.projection);return f;}
render::EnvironmentLighting lighting(){render::EnvironmentLighting l;l.present|=render::env_present::planets|render::env_present::wind;l.planetCount=1;
 const float n=std::sqrt(.36f*.36f+.8f*.8f+.48f*.48f);l.planetaryLightDir[0]={.36f/n,-.8f/n,.48f/n};l.planetaryColor={1,.94f,.84f,1};l.ambient={.34f,.36f,.42f,1};l.windParams={.26f,.4f,.2f,.29f};l.windDirection={-.7071068f,0,-.7071068f};return l;}
const uint32_t clearColor=0xff8fa9c4;
struct DX11 {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;std::string error;std::map<std::string,dx11::ComPtr<ID3D11InputLayout>> layouts;};
 std::map<std::string,Material> materials;std::map<std::string,dx11::OriginalMesh> meshes;std::map<std::string,dx11::ComPtr<ID3D11ShaderResourceView>> textures;
 DX11():gpu(dx11::Driver::Hardware){gpu.resize(width,width);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=width;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"depth view");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");}
 Material& material(const std::string& effect){auto f=materials.find(effect);if(f!=materials.end())return f->second;Material m;try{
   const auto pack=dev/L"out/fixed_function"/std::filesystem::path(effect).stem()/L"effect.dfe";if(!std::filesystem::exists(pack))throw std::runtime_error("pack absent: "+pack.string());m.data=render::readEffectData(readAsset(pack));
   if(m.data.techniques.empty()||m.data.techniques[0].passes.size()!=1)throw std::runtime_error("multipass/absent technique");const auto& pass=m.data.pass(0,0);
   std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});
   m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(pass.states,pass.indexed,render::EffectState{}));}
  catch(const std::exception& e){m.program.reset();m.state.reset();m.error=e.what();}return materials.emplace(effect,std::move(m)).first->second;}
 ID3D11ShaderResourceView* texture(const modtrees::Scene& s,const modtrees::Draw& d,const modtrees::OverrideTable* table,size_t& overridden){
  const bool use=table&&d.vegetation&&table->find(d.texture);const auto key=(use?"E:":"C:")+d.texture;auto f=textures.find(key);
  if(f==textures.end()){dx11::ComPtr<ID3D11ShaderResourceView> v;if(use){if(auto t=table->texture(d.texture))v=dx11::uploadOriginalTexture(gpu,*t);}if(!v)v=dx11::uploadOriginalTexture(gpu,s.textures[d.textureIndex]);f=textures.emplace(key,v).first;}
  if(use)++overridden;return f->second.Get();}
 // Replacement models (mod_tree_models): GPU resources per model name.
 struct ModelGpu {dx11::OriginalMesh mesh;dx11::ComPtr<ID3D11InputLayout> layout;std::vector<dx11::ComPtr<ID3D11ShaderResourceView>> textures;};std::map<std::string,ModelGpu> modelGpu;
 dx11::ComPtr<ID3D11Query> disjoint,t0,t1;double lastMs=-1;
 void bindCommon(dx11::OriginalProgram& p,const modtrees::Mat& world,const modtrees::Mat& vp,const render::EnvironmentLighting& l){p.matrix("REPWorldMatrix",world);p.matrix("REPViewProjectionMatrix",vp);p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);
  p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);const auto light=render::planetaryLightDir1(l);p.floats("REEnvPlanetaryLightDir1",light.data(),3);}
 void bindWind(dx11::OriginalProgram& p,const std::array<float,6>& b,const modtrees::Mat& world,const render::EnvironmentLighting& l,const Camera& cam){const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto w=render::windParams(l);const auto dir=render::windDirection(l);const auto o=render::windDirectionObjectSpace(l,world);
  p.floats("REBBoundingBoxMin",low,3);p.floats("REBBoundingBoxMax",high,3);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",o.data(),3);p.floats("REPEyePos",cam.eye.data(),3);}
 void drawModel(const modtreemodels::Model& model,const modtrees::Mat& world,const modtrees::Mat& vp,const render::EnvironmentLighting& l,const Camera& cam,const std::array<float,4>& fog,std::map<std::string,size_t>& errors){
  auto* c=gpu.context();auto& m=material("treepineshadervp.teq");if(!m.program){++errors["model pack: "+m.error];return;}
  auto g=modelGpu.find(model.name);if(g==modelGpu.end()){ModelGpu x;x.mesh=dx11::uploadOriginalMeshBuffers(gpu,model.mesh);x.layout=dx11::originalInputLayout(gpu,model.mesh,m.data.programs[m.data.pass(0,0).vertex].bytecode);
   for(const auto& t:model.textures)x.textures.push_back(dx11::uploadOriginalTexture(gpu,t));g=modelGpu.emplace(model.name,std::move(x)).first;}
  auto& p=*m.program;bindCommon(p,world,vp,l);bindWind(p,model.bounds,world,l,cam);
  for(const auto& sub:model.subsets){p.texture("LinearSampler_2",g->second.textures[sub.texture].Get());p.sampler("LinearSampler_2",sampling.Get());m.state->bind(c,&p,fog);p.bind(c);
   try{g->second.mesh.draw(c,sub.firstIndex,sub.indexCount,g->second.layout.Get());}catch(const std::exception& e){++errors[model.name+": "+e.what()];}}}
 Bytes render(const modtrees::Scene& s,const Camera& cam,const modtrees::OverrideTable* table,std::map<std::string,size_t>& errors,size_t& overridden,const modtreemodels::Library* models=nullptr,int repetitions=1){
  auto* c=gpu.context();const auto l=lighting();const auto vp=render::legacySampleGrid(cam.viewProjection,width,width);const auto fog=unpack(l.packedFogColor&0xffffffu);
  if(!disjoint){D3D11_QUERY_DESC q{};q.Query=D3D11_QUERY_TIMESTAMP_DISJOINT;checked(gpu.device()->CreateQuery(&q,&disjoint),"disjoint");q.Query=D3D11_QUERY_TIMESTAMP;checked(gpu.device()->CreateQuery(&q,&t0),"ts0");checked(gpu.device()->CreateQuery(&q,&t1),"ts1");}
  Bytes out;double total=0;int measured=0;
  for(int rep=0;rep<repetitions;++rep){
  gpu.clear(unpack(clearColor));ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,depth.Get());c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT v{0,0,float(width),float(width),0,1};c->RSSetViewports(1,&v);
  c->Begin(disjoint.Get());c->End(t0.Get());std::set<std::pair<std::string,std::array<float,3>>> drawnModels;
  for(const auto& d:s.draws){
   if(models&&modtreemodels::replacedEffect(d.effect)){const std::array<float,3> at{d.world[12],d.world[13],d.world[14]};const float dist=std::hypot(at[0]-cam.eye[0],at[1]-cam.eye[1],at[2]-cam.eye[2]);
    if(const auto* model=models->replacement(d.mesh,dist)){if(drawnModels.insert({d.mesh,at}).second){drawModel(*model,d.world,vp,l,cam,fog,errors);++overridden;}continue;}}
   auto& m=material(d.effect);if(!m.program){++errors[d.effect+": "+m.error];continue;}
   auto mesh=meshes.find(d.mesh);if(mesh==meshes.end())mesh=meshes.emplace(d.mesh,dx11::uploadOriginalMeshBuffers(gpu,s.meshes[d.meshIndex])).first;
   auto& layout=m.layouts[d.mesh];if(!layout){try{layout=dx11::originalInputLayout(gpu,s.meshes[d.meshIndex],m.data.programs[m.data.pass(0,0).vertex].bytecode);}catch(const std::exception& e){++errors[d.effect+" layout: "+e.what()];continue;}}
   auto& p=*m.program;p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",vp);p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);
   p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);const auto light=render::planetaryLightDir1(l);p.floats("REEnvPlanetaryLightDir1",light.data(),3);
   if(d.tree){const auto& b=d.bounds;const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto w=render::windParams(l);const auto dir=render::windDirection(l);const auto o=render::windDirectionObjectSpace(l,d.world);
    p.floats("REBBoundingBoxMin",low,3);p.floats("REBBoundingBoxMax",high,3);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",o.data(),3);p.floats("REPEyePos",cam.eye.data(),3);}
   p.texture("LinearSampler_2",texture(s,d,table,overridden));p.sampler("LinearSampler_2",sampling.Get());m.state->bind(c,&p,fog);p.bind(c);try{mesh->second.draw(c,d.range.firstFace*3,d.range.faceCount*3,layout.Get());}catch(const std::exception& e){++errors[d.mesh+": "+e.what()];}}
  c->End(t1.Get());c->End(disjoint.Get());D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(c->GetData(disjoint.Get(),&dj,sizeof(dj),0)==S_FALSE){}
  UINT64 a=0,b=0;while(c->GetData(t0.Get(),&a,sizeof(a),0)==S_FALSE){}while(c->GetData(t1.Get(),&b,sizeof(b),0)==S_FALSE){}if(!dj.Disjoint&&(rep>0||repetitions==1)){total+=double(b-a)*1000.0/double(dj.Frequency);++measured;}
  if(rep==0)out=gpu.readbackBgra();}
  lastMs=measured?total/measured:-1;return out;}
};
size_t painted(const Bytes& b){size_t n=0;const uint8_t cc[4]={uint8_t(clearColor&255u),uint8_t((clearColor>>8)&255u),uint8_t((clearColor>>16)&255u),uint8_t((clearColor>>24)&255u)};for(size_t p=0;p<b.size()/4;++p)n+=std::memcmp(&b[p*4],cc,4)!=0;return n;}
size_t coverageXor(const Bytes& a,const Bytes& b){size_t n=0;const uint8_t cc[4]={uint8_t(clearColor&255u),uint8_t((clearColor>>8)&255u),uint8_t((clearColor>>16)&255u),uint8_t((clearColor>>24)&255u)};for(size_t p=0;p<a.size()/4;++p)n+=(std::memcmp(&a[p*4],cc,4)!=0)!=(std::memcmp(&b[p*4],cc,4)!=0);return n;}
int unit(){int failures=0;const auto expect=[&](bool ok,const char* what){if(!ok){++failures;std::cerr<<"FAIL "<<what<<"\n";}};
 expect(!modtrees::resolveSwitch(nullptr,nullptr).trees,"default classic");expect(modtrees::resolveSwitch("1",nullptr).trees,"master on");expect(!modtrees::resolveSwitch("1","0").trees,"feature off wins");
 expect(modtrees::resolveSwitch("classic","enhanced").trees,"feature on wins");bool threw=false;try{modtrees::resolveSwitch("2",nullptr);}catch(const std::exception&){threw=true;}expect(threw,"strict values");
 expect(modtrees::vegetation("treepineshadervp.teq","x.sfm","y.dds"),"tree effect");expect(!modtrees::vegetation("defaultshader_a.teq","grass_tuft.sfm","bush.dds"),"grass excluded");
 expect(modtrees::vegetation("defaultshader_a.teq","bush_01.sfm","a.dds"),"bush");expect(!modtrees::vegetation("defaultshader.teq","bush_01.sfm","a.dds"),"opaque not cutout");
 const auto t=modtrees::OverrideTable::load();std::cout<<"override table entries: "<<t.size()<<"\n";size_t loaded=0;
 for(const auto& [k,o]:t.entries()){const auto tex=t.texture(k);expect(tex.has_value(),"enhanced dds loads");if(tex){++loaded;expect(tex->mips>1,"enhanced has mips");}}
 std::cout<<"enhanced loaded "<<loaded<<"/"<<t.size()<<"\n"<<(failures?"FAILED":"unit OK")<<"\n";return failures?1:0;}
int inventoryMode(){modtrees::Assets a;const auto levels=modtrees::allLevels(a);const auto inv=modtrees::inventory(a,levels,true);std::filesystem::create_directories(reports);
 std::ofstream j(reports/L"inventory.json");j<<"{\"levels\":"<<inv.levels<<",\"objects\":"<<inv.objects<<",\"gaps\":{";bool first=true;for(const auto& [k,v]:inv.gaps){j<<(first?"":",")<<json(k)<<":"<<v;first=false;}j<<"},\"textures\":[\n";
 std::ofstream uv(reports/L"uv_triangles.bin",std::ios::binary);first=true;
 for(const auto& [name,u]:inv.textures){j<<(first?"":",\n")<<"{\"resource\":"<<json(name)<<",\"authored\":"<<json(u.authored)<<",\"vegetation\":"<<(u.vegetation?"true":"false")<<",\"placements\":"<<u.placements<<",\"levels\":"<<u.levels.size()
  <<",\"uv\":["<<u.uv[0]<<","<<u.uv[1]<<","<<u.uv[2]<<","<<u.uv[3]<<"],\"effects\":[";bool f2=true;for(const auto& e:u.effects){j<<(f2?"":",")<<json(e);f2=false;}j<<"],\"shaders\":[";f2=true;for(const auto& e:u.shaders){j<<(f2?"":",")<<json(e);f2=false;}
  j<<"],\"subsets\":[";f2=true;for(const auto& [k,s]:u.subsets){j<<(f2?"":",")<<"{\"mesh\":"<<json(s.mesh)<<",\"subset\":"<<s.subset<<",\"placements\":"<<s.placements<<",\"triangles\":"<<s.uvTriangles.size()<<",\"box\":["<<s.localBox[0]<<","<<s.localBox[1]<<","<<s.localBox[2]<<","<<s.localBox[3]<<","<<s.localBox[4]<<","<<s.localBox[5]<<"]}";f2=false;
   const uint32_t nl=static_cast<uint32_t>(name.size()),ml=static_cast<uint32_t>(k.size()),n=static_cast<uint32_t>(s.uvTriangles.size());uv.write(reinterpret_cast<const char*>(&nl),4);uv.write(name.data(),nl);uv.write(reinterpret_cast<const char*>(&ml),4);uv.write(k.data(),ml);uv.write(reinterpret_cast<const char*>(&n),4);
   uv.write(reinterpret_cast<const char*>(s.uvTriangles.data()),std::streamsize(n)*24);}
  j<<"]}";first=false;}
 j<<"\n]}\n";std::cout<<"levels "<<inv.levels<<" objects "<<inv.objects<<" textures "<<inv.textures.size()<<"\n";return 0;}
int views(const std::filesystem::path& file){modtrees::Assets a;const auto table=modtrees::OverrideTable::load();DX11 gpu;std::filesystem::create_directories(reports);std::ifstream in(file);if(!in)throw std::runtime_error("views file");
 std::ofstream j(reports/L"views.json");j<<"{\"overrides\":"<<table.size()<<",\"views\":[\n";std::string line;bool first=true;
 while(std::getline(in,line)){if(line.empty()||line[0]=='#')continue;std::istringstream s(line);std::string name,level;V3 c{},eye{},target{};float r=0;s>>name>>level>>c[0]>>c[1]>>c[2]>>r>>eye[0]>>eye[1]>>eye[2]>>target[0]>>target[1]>>target[2];if(!s)throw std::runtime_error("bad view line: "+line);
  const auto scene=modtrees::loadScene(a,level,c,r);const auto cam=perspective(eye,target,1.0f,.5f,1200);std::map<std::string,size_t> errors;size_t o0=0,o1=0;
  const auto classic=gpu.render(scene,cam,nullptr,errors,o0),enhanced=gpu.render(scene,cam,&table,errors,o1);writeStrip(reports/(name+"_classic_vs_enhanced.png"),{&classic,&enhanced});
  size_t veg=0;for(const auto& d:scene.draws)veg+=d.vegetation;
  j<<(first?"":",\n")<<"{\"name\":"<<json(name)<<",\"level\":"<<json(level)<<",\"draws\":"<<scene.draws.size()<<",\"vegetation_draws\":"<<veg<<",\"overridden_draws\":"<<o1<<",\"painted_classic\":"<<painted(classic)<<",\"painted_enhanced\":"<<painted(enhanced)<<",\"coverage_xor\":"<<coverageXor(classic,enhanced)<<",\"errors\":{";
  bool f2=true;for(const auto& [k,v]:errors){j<<(f2?"":",")<<json(k)<<":"<<v;f2=false;}j<<"},\"gaps\":{";f2=true;for(const auto& [k,v]:scene.gaps){j<<(f2?"":",")<<json(k)<<":"<<v;f2=false;}j<<"}}";first=false;
  std::cout<<name<<": draws "<<scene.draws.size()<<" veg "<<veg<<" overridden "<<o1<<" xor "<<coverageXor(classic,enhanced)<<"\n";}
 j<<"\n]}\n";return 0;}
int hotspots(){modtrees::Assets a;struct Cell {size_t n=0;double y=0;std::map<std::string,size_t> meshes;};std::map<std::string,std::map<std::pair<int,int>,Cell>> cells;
 for(const auto& levelName:modtrees::allLevels(a)){Level level;try{level=readLevel(readAsset(a.root/L"level"/levelName));}catch(const std::exception&){continue;}
  for(const auto& o:level.objects){const auto* b=a.bindings.find(o.typeId);if(!b||o.space||o.flags)continue;bool tree=false;const auto check=[&](const std::string& n){const auto* sd=n.empty()?nullptr:a.shaders.find(n);if(sd&&modtrees::treeEffect(ResourceCatalog::normalizeName(sd->effect())))tree=true;};
   if(b->globalEnabled)check(b->globalShader);else for(const auto& x:b->subsets)check(x.shader);if(!tree)continue;
   auto& c=cells[levelName][{int(std::floor(o.position[0]/48)),int(std::floor(o.position[2]/48))}];++c.n;c.y+=o.position[1];++c.meshes[b->mesh];}}
 std::vector<std::tuple<size_t,std::string,int,int,double,std::string>> all;for(const auto& [l,m]:cells)for(const auto& [k,c]:m){std::string top;size_t best=0;for(const auto& [n,v]:c.meshes)if(v>best){best=v;top=n;}all.emplace_back(c.n,l,k.first,k.second,c.y/double(c.n),top);}
 std::sort(all.rbegin(),all.rend());for(size_t i=0;i<std::min<size_t>(60,all.size());++i){const auto& [n,l,x,z,y,top]=all[i];std::cout<<n<<" "<<l<<" "<<(x*48+24)<<" "<<y<<" "<<(z*48+24)<<" "<<top<<'\n';}return 0;}
// Step 2: trunk footprint + canopy volume per tree mesh (render mesh, local space) and the collision scheme of its type.
int footprint(){modtrees::Assets a;const WorldCollisionCatalog collision(readAsset(a.port/L"out/assets/world_collision.bin"));
 struct Use {size_t placements=0;std::set<uint32_t> types;};std::map<std::string,Use> uses;
 for(const auto& levelName:modtrees::allLevels(a)){Level level;try{level=readLevel(readAsset(a.root/L"level"/levelName));}catch(const std::exception&){continue;}
  for(const auto& o:level.objects){const auto* b=a.bindings.find(o.typeId);if(!b)continue;bool tree=false;const auto check=[&](const std::string& n){const auto* sd=n.empty()?nullptr:a.shaders.find(n);if(sd&&modtrees::treeEffect(ResourceCatalog::normalizeName(sd->effect())))tree=true;};
   if(b->globalEnabled)check(b->globalShader);else for(const auto& x:b->subsets)check(x.shader);if(!tree)continue;auto& u=uses[b->mesh];++u.placements;u.types.insert(o.typeId);}}
 std::filesystem::create_directories(reports);std::ofstream j(reports/L"footprints.json");j<<"[\n";bool first=true;
 for(const auto& [mesh,u]:uses){StaticMesh m;try{m=readStaticMesh(readAsset(a.root/L"mesh"/mesh));}catch(const std::exception&){continue;}if(m.positions.empty())continue;
  const auto* b=a.bindings.find(*u.types.begin());float ymin=1e30f,ymax=-1e30f;for(const auto& p:m.positions){ymin=std::min(ymin,p[1]);ymax=std::max(ymax,p[1]);}
  std::vector<std::array<float,3>> bark,leaf;
  for(size_t i=0;i<m.materials.size();++i){const auto range=meshSubsetRange(m,i);const auto* over=authoredTextureOverride(*b,range.attribute,0);std::string t=over?over->authoredName:"";for(auto& c:t)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
   const bool isBark=t.find("trunk")!=std::string::npos||t.find("bark")!=std::string::npos;
   for(uint32_t v=range.firstVertex;v<range.firstVertex+range.vertexCount&&v<m.positions.size();++v)(isBark?bark:leaf).push_back(m.positions[v]);}
  // trunk: bark vertices between 0.3 m and 1.8 m above the mesh bottom (player body height)
  double cx=0,cz=0;size_t n=0;for(const auto& p:bark)if(p[1]<ymin+2.0f){cx+=p[0];cz+=p[2];++n;}
  float rMed=0,rMax=0;if(n){cx/=double(n);cz/=double(n);std::vector<float> r;for(const auto& p:bark)if(p[1]<ymin+2.0f)r.push_back(float(std::hypot(p[0]-cx,p[2]-cz)));std::sort(r.begin(),r.end());rMed=r[r.size()/2];rMax=r.back();}
  float canopyLow=1e30f,canopyHigh=-1e30f;std::vector<float> rr;for(const auto& p:leaf){canopyLow=std::min(canopyLow,p[1]);canopyHigh=std::max(canopyHigh,p[1]);rr.push_back(float(std::hypot(p[0]-cx,p[2]-cz)));}std::sort(rr.begin(),rr.end());
  const float canopyR=rr.empty()?0:rr[rr.size()*9/10];
  {static std::ofstream pts(reports/L"footprint_points.bin",std::ios::binary);const uint32_t nl=uint32_t(mesh.size()),pl=uint32_t(u.placements),nb=uint32_t(bark.size()),nf=uint32_t(leaf.size());
   pts.write(reinterpret_cast<const char*>(&nl),4);pts.write(mesh.data(),nl);pts.write(reinterpret_cast<const char*>(&pl),4);pts.write(reinterpret_cast<const char*>(&nb),4);pts.write(reinterpret_cast<const char*>(&nf),4);
   pts.write(reinterpret_cast<const char*>(bark.data()),std::streamsize(nb)*12);pts.write(reinterpret_cast<const char*>(leaf.data()),std::streamsize(nf)*12);pts.flush();}
  const auto* ct=collision.type(*u.types.begin());
  j<<(first?"":",\n")<<"{\"mesh\":"<<json(mesh)<<",\"placements\":"<<u.placements<<",\"types\":"<<u.types.size()<<",\"height\":"<<(ymax-ymin)<<",\"trunk_center\":["<<cx<<","<<cz<<"],\"trunk_radius_median\":"<<rMed<<",\"trunk_radius_max\":"<<rMax<<",\"trunk_samples\":"<<n
   <<",\"canopy_low\":"<<(leaf.empty()?0:canopyLow-ymin)<<",\"canopy_high\":"<<(leaf.empty()?0:canopyHigh-ymin)<<",\"canopy_radius_p90\":"<<canopyR<<",\"collision_kind\":"<<(ct?int(ct->kind):-1)<<",\"collision_file\":"<<json(ct?ct->file:"")<<",\"collision_spheres\":"<<(ct?ct->spheres.size():0)<<"}";first=false;}
 j<<"\n]\n";std::cout<<"tree meshes "<<uses.size()<<"\n";return 0;}
}
// Line-ups: the most placed vegetation types (real meshes/bindings), two per image, framed by their authored bounds,
// classic | enhanced. Also a half-height close-up of the first of each pair (bark + lower canopy).
int lineup(size_t count){modtrees::Assets a;const auto table=modtrees::OverrideTable::load();DX11 gpu;std::map<uint32_t,size_t> types;std::map<std::string,std::pair<size_t,uint32_t>> byMesh;
 for(const auto& levelName:modtrees::allLevels(a)){Level level;try{level=readLevel(readAsset(a.root/L"level"/levelName));}catch(const std::exception&){continue;}
  for(const auto& o:level.objects){const auto* b=a.bindings.find(o.typeId);if(!b||o.space||o.flags)continue;bool veg=false;const auto check=[&](const std::string& n){const auto* sd=n.empty()?nullptr:a.shaders.find(n);if(sd&&modtrees::treeEffect(ResourceCatalog::normalizeName(sd->effect())))veg=true;};
   if(b->globalEnabled)check(b->globalShader);else for(const auto& x:b->subsets)check(x.shader);if(!veg)continue;const auto low=[](std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}(b->mesh);if(modtrees::grassName(low))continue;
   auto& e=byMesh[b->mesh];++e.first;e.second=o.typeId;}}
 std::vector<std::pair<size_t,uint32_t>> order;for(const auto& [m,e]:byMesh)if(a.bounds.find(e.second))order.push_back(e);std::sort(order.rbegin(),order.rend());if(order.size()>count)order.resize(count);
 std::ofstream j(reports/L"lineup.json");j<<"[\n";bool first=true;
 for(size_t g=0;g+1<order.size()+1;g+=2){std::vector<LevelObject> objects;float x=0,height=0;std::vector<std::array<float,6>> boxes;
  for(size_t k=g;k<std::min(order.size(),g+2);++k){const auto& b=*a.bounds.find(order[k].second);const float w=std::max(b[3]-b[0],b[5]-b[2]);LevelObject o;o.typeId=order[k].second;o.guid=uint32_t(k+1);
   o.position={x-(b[0]+b[3])*.5f+w*.5f,-b[1],-(b[2]+b[5])*.5f};objects.push_back(o);boxes.push_back({x,0,0,x+w,b[4]-b[1],0});x+=w*1.08f;height=std::max(height,b[4]-b[1]);}
  if(objects.empty())break;const auto scene=modtrees::loadObjects(a,objects);const float cx=x*.5f,cy=height*.5f,span=std::max(x,height)*1.15f;
  const auto cam=perspective({cx,cy,-span*.5f/std::tan(.5f)},{cx,cy,0},1.0f,.3f,4000);std::map<std::string,size_t> errors;size_t o0=0,o1=0;
  const auto classic=gpu.render(scene,cam,nullptr,errors,o0),enhanced=gpu.render(scene,cam,&table,errors,o1);
  const auto b0=boxes[0];const float h0=b0[4],cx0=(b0[0]+b0[3])*.5f,s0=std::max(b0[3]-b0[0],h0)*.55f;const auto close=perspective({cx0,h0*.3f,-s0*.5f/std::tan(.5f)},{cx0,h0*.3f,0},1.0f,.3f,4000);
  const auto classicClose=gpu.render(scene,close,nullptr,errors,o0),enhancedClose=gpu.render(scene,close,&table,errors,o1);
  std::ostringstream name;name<<"lineup_"<<std::setw(2)<<std::setfill('0')<<g/2;writeStrip(reports/(name.str()+".png"),{&classic,&enhanced});writeStrip(reports/(name.str()+"_close.png"),{&classicClose,&enhancedClose});
  j<<(first?"":",\n")<<"{\"image\":"<<json(name.str())<<",\"meshes\":[";for(size_t k=g;k<std::min(order.size(),g+2);++k)j<<(k>g?",":"")<<json(a.bindings.find(order[k].second)->mesh);
  j<<"],\"placements\":["<<order[g].first<<(g+1<order.size()?","+std::to_string(order[g+1].first):"")<<"],\"painted_classic\":"<<painted(classic)<<",\"painted_enhanced\":"<<painted(enhanced)<<",\"coverage_xor\":"<<coverageXor(classic,enhanced)
   <<",\"close_painted_classic\":"<<painted(classicClose)<<",\"close_painted_enhanced\":"<<painted(enhancedClose)<<",\"errors\":"<<errors.size()<<"}";first=false;
  std::cout<<name.str()<<" painted "<<painted(classic)<<" -> "<<painted(enhanced)<<" close "<<painted(classicClose)<<" -> "<<painted(enhancedClose)<<" errors "<<errors.size()<<"\n";}
 j<<"\n]\n";return 0;}
// ---------------- tree MODELS (mod_tree_models) ----------------
const std::filesystem::path modelReports=df64path::port()/L"dx11_dev\\reports\\mod_tree_models";
std::map<std::string,uint32_t> typeForMesh(const modtrees::Assets& a,const std::set<std::string>& meshes){std::map<std::string,uint32_t> out;
 for(const auto& levelName:modtrees::allLevels(a)){Level level;try{level=readLevel(readAsset(a.root/L"level"/levelName));}catch(const std::exception&){continue;}
  for(const auto& o:level.objects){const auto* b=a.bindings.find(o.typeId);if(!b||o.space||o.flags)continue;std::string low=b->mesh;for(auto& c:low)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
   if(meshes.count(low)&&!out.count(low)&&a.bounds.find(o.typeId))out[low]=o.typeId;}if(out.size()==meshes.size())break;}
 return out;}
int modelsUnit(){int failures=0;const auto expect=[&](bool ok,const std::string& what){if(!ok){++failures;std::cerr<<"FAIL "<<what<<"\n";}};
 expect(!modtreemodels::resolveSwitch(nullptr,nullptr).models,"default classic");expect(modtreemodels::resolveSwitch("1",nullptr).models,"master");expect(!modtreemodels::resolveSwitch("1","0").models,"feature off");
 bool threw=false;try{modtreemodels::resolveSwitch(nullptr,"maybe");}catch(const std::exception&){threw=true;}expect(threw,"strict");
 expect(modtreemodels::replacedEffect("treepineshadervp.teq")&&modtreemodels::replacedEffect("defaultshader_a.teq")&&!modtreemodels::replacedEffect("defaultshader.teq"),"replaced effects");
 const auto lib=modtreemodels::Library::load();size_t ok=0;for(const auto& m:lib.meshes()){const auto* a=lib.replacement(m,0);const auto* b=lib.replacement(m,1000);expect(a&&b,"model loads: "+m);if(a&&b)++ok;}
 std::cout<<"models "<<ok<<"/"<<lib.size()<<(failures?" FAILED":" unit OK")<<"\n";return failures?1:0;}
// Line-ups of the replaced types: original | replaced (two per image) + a ground-level close-up; GPU ms of each.
int modelsLineup(){modtrees::Assets a;const auto lib=modtreemodels::Library::load();DX11 gpu;std::filesystem::create_directories(modelReports);
 std::vector<std::string> order;{std::ifstream in(modtreemodels::Library::defaultRoot()/L"tree_models/models.tsv");std::string line;while(std::getline(in,line)){if(line.empty()||line[0]=='#')continue;std::string m=line.substr(0,line.find('\t'));for(auto& c:m)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));order.push_back(m);}}
 const auto types=typeForMesh(a,std::set<std::string>(order.begin(),order.end()));std::ofstream j(modelReports/L"lineup.json");j<<"[\n";bool first=true;
 for(size_t g=0;g<order.size();g+=2){std::vector<LevelObject> objects;float x=0,height=0;std::vector<std::array<float,6>> boxes;
  for(size_t k=g;k<std::min(order.size(),g+2);++k){auto t=types.find(order[k]);if(t==types.end())continue;const auto& b=*a.bounds.find(t->second);const float w=std::max(b[3]-b[0],b[5]-b[2]);LevelObject o;o.typeId=t->second;o.guid=uint32_t(k+1);
   o.position={x-(b[0]+b[3])*.5f+w*.5f,-b[1],-(b[2]+b[5])*.5f};objects.push_back(o);boxes.push_back({x,0,0,x+w,b[4]-b[1],0});x+=w*1.08f;height=std::max(height,b[4]-b[1]);}
  if(objects.empty())continue;const auto scene=modtrees::loadObjects(a,objects);const float cx=x*.5f,cy=height*.5f,span=std::max(x,height)*1.12f;
  const auto cam=perspective({cx,cy,-span*.5f/std::tan(.5f)},{cx,cy,0},1.0f,.3f,4000);std::map<std::string,size_t> errors;size_t o0=0,o1=0;
  const auto original=gpu.render(scene,cam,nullptr,errors,o0,nullptr,6);const double ms0=gpu.lastMs;const auto replaced=gpu.render(scene,cam,nullptr,errors,o1,&lib,6);const double ms1=gpu.lastMs;
  const auto b0=boxes[0];const float cx0=(b0[0]+b0[3])*.5f;const auto ground=perspective({cx0,1.7f,-std::max(8.f,(b0[3]-b0[0])*0.9f)},{cx0,std::min(b0[4]*.35f,12.f),0},1.2f,.2f,4000);
  const auto originalClose=gpu.render(scene,ground,nullptr,errors,o0),replacedClose=gpu.render(scene,ground,nullptr,errors,o1,&lib);
  std::ostringstream name;name<<"models_"<<std::setw(2)<<std::setfill('0')<<g/2;writeStrip(modelReports/(name.str()+".png"),{&original,&replaced});writeStrip(modelReports/(name.str()+"_ground.png"),{&originalClose,&replacedClose});
  j<<(first?"":",\n")<<"{\"image\":"<<json(name.str())<<",\"meshes\":["<<json(order[g])<<(g+1<order.size()?","+json(order[g+1]):"")<<"],\"painted_original\":"<<painted(original)<<",\"painted_replaced\":"<<painted(replaced)
   <<",\"coverage_xor\":"<<coverageXor(original,replaced)<<",\"gpu_ms_original\":"<<ms0<<",\"gpu_ms_replaced\":"<<ms1<<",\"replaced_objects\":"<<o1<<",\"errors\":{";bool f2=true;for(const auto& [k,v]:errors){j<<(f2?"":",")<<json(k)<<":"<<v;f2=false;}j<<"}}";first=false;
  std::cout<<name.str()<<" "<<order[g]<<" painted "<<painted(original)<<" -> "<<painted(replaced)<<" ms "<<ms0<<" -> "<<ms1<<" errors "<<errors.size()<<"\n";}
 j<<"\n]\n";return 0;}
// Forest views on real level pages: camera at player height outside/inside a dense cluster, original | replaced.
int modelsViews(const std::filesystem::path& file){modtrees::Assets a;const auto lib=modtreemodels::Library::load();DX11 gpu;std::filesystem::create_directories(modelReports);std::ifstream in(file);if(!in)throw std::runtime_error("views file");
 std::ofstream j(modelReports/L"views.json");j<<"[\n";std::string line;bool first=true;
 while(std::getline(in,line)){if(line.empty()||line[0]=='#')continue;std::istringstream s(line);std::string name,level;V3 c{};float r=0,dist=0,eyeH=0,yaw=0;s>>name>>level>>c[0]>>c[1]>>c[2]>>r>>dist>>eyeH>>yaw;if(!s)throw std::runtime_error("bad view line: "+line);
  const auto scene=modtrees::loadScene(a,level,c,r);float ground=1e30f;for(const auto& d:scene.draws)ground=std::min(ground,d.world[13]);if(scene.draws.empty())continue;
  const V3 eye{c[0]+dist*std::cos(yaw),ground+eyeH,c[2]+dist*std::sin(yaw)},target{c[0],ground+eyeH*0.6f+6,c[2]};const auto cam=perspective(eye,target,1.1f,.3f,3000);
  std::map<std::string,size_t> errors;size_t o0=0,o1=0;const auto original=gpu.render(scene,cam,nullptr,errors,o0,nullptr,6);const double ms0=gpu.lastMs;const auto replaced=gpu.render(scene,cam,nullptr,errors,o1,&lib,6);const double ms1=gpu.lastMs;
  writeStrip(modelReports/(name+".png"),{&original,&replaced});
  j<<(first?"":",\n")<<"{\"name\":"<<json(name)<<",\"draws\":"<<scene.draws.size()<<",\"replaced_objects\":"<<o1<<",\"painted_original\":"<<painted(original)<<",\"painted_replaced\":"<<painted(replaced)<<",\"gpu_ms_original\":"<<ms0<<",\"gpu_ms_replaced\":"<<ms1<<",\"errors\":"<<errors.size()<<"}";first=false;
  std::cout<<name<<": draws "<<scene.draws.size()<<" replaced objects "<<o1<<" ms "<<ms0<<" -> "<<ms1<<" errors "<<errors.size()<<"\n";for(const auto& [k,v]:errors)std::cout<<"  "<<k<<" x"<<v<<"\n";}
 j<<"\n]\n";return 0;}
int main(int argc,char** argv){try{const std::string mode=argc>1?argv[1]:"--unit";
  if(mode=="--models-unit")return modelsUnit();if(mode=="--models-lineup")return modelsLineup();if(mode=="--models-views"&&argc>2)return modelsViews(argv[2]);if(mode=="--footprint")return footprint();if(mode=="--lineup")return lineup(argc>2?std::stoul(argv[2]):24);
  if(mode=="--unit")return unit();if(mode=="--inventory")return inventoryMode();if(mode=="--views"&&argc>2)return views(argv[2]);if(mode=="--hotspots")return hotspots();
  std::cerr<<"usage: --unit | --inventory | --views FILE\n";return 2;}
 catch(const std::exception& e){std::cerr<<"mod trees: "<<e.what()<<"\n";return 1;}}
