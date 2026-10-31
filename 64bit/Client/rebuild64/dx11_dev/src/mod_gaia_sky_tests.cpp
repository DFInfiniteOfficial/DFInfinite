// Gaia sky + lighting fixtures (hidden, offscreen DX11; one never-shown D3D9 popup only to decode skydome4.x with D3DX
// exactly as env_tests / mod_water_tests do). Real data: the S18 unified world scene (world_scene_data loaders,
// read-only) through the real environment driver at dawn / day / dusk / night: CLASSIC (original sky + lighting) vs GAIA
// (mod_gaia_sky sky + original clouds/moons + patched lighting). CPU contract checks: time-of-day weights (sum, continuity,
// dawn/dusk side), PvP bounds (fog params untouched, luminance floors/caps), SH9 from the DDS vs the import tool, switch
// parsing. Outputs: dx11_dev/reports/mod_gaia_sky/ (PNGs + mod_gaia_sky_tests.json).
//   --probe : print the sun path / classic lighting over one game day (used to pick the preset times)
#include "mod_gaia_sky.hpp"
#include "env_sky.hpp"
#include "world_scene_data.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "environment_driver.hpp"
#include "misc_integration.hpp"
#include "d3dx_runtime.hpp"
#include "asset_io.hpp"
#include <d3d9.h>
#include <d3dx9.h>
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
// Preset times (seconds of TotalTime from a fresh driver), picked from --probe output (sun elevation): see MOD_GAIA_SKY_INTEGRATION.md.
#define DF64_GAIA_DAWN 6900.0
#define DF64_GAIA_DAY 8400.0
#define DF64_GAIA_DUSK 4200.0
#define DF64_GAIA_NIGHT 5400.0
#define DF64_GAIA_STRIP_START 3600.0
#define DF64_GAIA_STRIP_STEP 200.0
using dx11::ComPtr;
namespace {
constexpr UINT W=640,H=400;constexpr size_t N=size_t(W)*H;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dataRoot=df64path::data(),portRoot=df64path::port(),reports=df64path::port()/L"dx11_dev\\reports\\mod_gaia_sky",
 packs=df64path::port()/L"dx11_dev\\out\\fixed_function";
void checked(HRESULT s,const char* what){if(FAILED(s))throw std::runtime_error(std::string("mod gaia sky tests: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb,uint32_t w,uint32_t h){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("png");}
std::vector<uint8_t> rgbOf(const Bytes& bgra){std::vector<uint8_t> rgb(bgra.size()/4*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){rgb[j]=bgra[i+2];rgb[j+1]=bgra[i+1];rgb[j+2]=bgra[i];}return rgb;}

std::pair<render::MeshData,std::vector<env::DomeSubset>> loadDome(){
 HWND window=CreateWindowExW(0,L"STATIC",L"DF64 hidden dome loader",WS_POPUP,0,0,8,8,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("dome window");
 struct Cleanup {HWND w;~Cleanup(){DestroyWindow(w);}} cleanup{window};
 ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=8;pp.BackBufferHeight=8;
 ComPtr<IDirect3DDevice9> device;checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"D3D9 device");
 const auto bytes=readAsset(dataRoot/L"mesh/skydome4.x");ID3DXBuffer* materials=nullptr;DWORD materialCount=0;ID3DXMesh* raw=nullptr;
 checked(misc::D3DXRuntime::get().loadMeshFromXInMemory(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,device.Get(),nullptr,&materials,nullptr,&materialCount,&raw),"skydome4.x");
 if(materials)materials->Release();ComPtr<ID3DXMesh> mesh;mesh.Attach(raw);D3DVERTEXELEMENT9 decl[MAX_FVF_DECL_SIZE]{};checked(mesh->GetDeclaration(decl),"dome decl");
 render::MeshData out;out.stride=mesh->GetNumBytesPerVertex();out.vertexCount=mesh->GetNumVertices();out.indexCount=mesh->GetNumFaces()*3;out.indexFormat=(mesh->GetOptions()&D3DXMESH_32BIT)?render::IndexFormat::UInt32:render::IndexFormat::UInt16;
 for(const auto* e=decl;e->Stream!=0xff;++e){render::Attribute a;a.offset=e->Offset;a.semanticIndex=e->UsageIndex;
  switch(e->Type){case D3DDECLTYPE_FLOAT2:a.format=render::VertexFormat::Float2;break;case D3DDECLTYPE_FLOAT3:a.format=render::VertexFormat::Float3;break;case D3DDECLTYPE_FLOAT4:a.format=render::VertexFormat::Float4;break;case D3DDECLTYPE_D3DCOLOR:a.format=render::VertexFormat::Bgra8Unorm;break;default:throw std::runtime_error("dome type");}
  switch(e->Usage){case D3DDECLUSAGE_POSITION:a.semantic=render::Semantic::Position;break;case D3DDECLUSAGE_NORMAL:a.semantic=render::Semantic::Normal;break;case D3DDECLUSAGE_TEXCOORD:a.semantic=render::Semantic::TexCoord;break;case D3DDECLUSAGE_COLOR:a.semantic=render::Semantic::Color;break;default:throw std::runtime_error("dome usage");}
  out.attributes.push_back(a);}
 void* p=nullptr;checked(mesh->LockVertexBuffer(D3DLOCK_READONLY,&p),"vb");out.vertices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+size_t(out.stride)*out.vertexCount);mesh->UnlockVertexBuffer();
 const size_t ib=out.indexFormat==render::IndexFormat::UInt32?4:2;checked(mesh->LockIndexBuffer(D3DLOCK_READONLY,&p),"ib");out.indices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+ib*out.indexCount);mesh->UnlockIndexBuffer();
 DWORD attributes=0;checked(mesh->GetAttributeTable(nullptr,&attributes),"attr");std::vector<D3DXATTRIBUTERANGE> table(attributes);if(attributes)checked(mesh->GetAttributeTable(table.data(),&attributes),"attr table");
 DWORD subsets=std::max<DWORD>(std::max(materialCount,attributes),1);std::vector<env::DomeSubset> list;for(DWORD s=0;s<subsets;++s){env::DomeSubset d;for(const auto& r:table)if(r.AttribId==s){d.firstFace=r.FaceStart;d.faceCount=r.FaceCount;}list.push_back(d);}
 return {std::move(out),std::move(list)};}

render::WorldCamera makeCamera(const std::string& name,const V3& eye,const V3& target,float zf=500){
 render::WorldCamera c;c.name=name;c.eye=eye;c.target=target;c.fov=1.0472f;c.nearPlane=1;c.farPlane=zf;
 const auto nz=[](V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return V3{v[0]/l,v[1]/l,v[2]/l};};
 const auto cr=[](const V3& a,const V3& b){return V3{a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};};const auto dt=[](const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];};
 const auto z=nz({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=nz(cr({0,1,0},z)),y=cr(z,x);
 c.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dt(x,eye),-dt(y,eye),-dt(z,eye),1};
 const float h=1/std::tan(c.fov*.5f),a=float(H)/W;c.projection={h*a,0,0,0,0,h,0,0,0,0,zf/(zf-1),1,0,0,-zf/(zf-1),0};c.viewProjection=mod::multiply(c.view,c.projection);return c;}

struct Session {
 render::EnvironmentClientDriver driver;render::EnvironmentState state;double now=-1;
 Session(const render::EnvironmentData& data,float zn,float zf):driver(data){state.requests().camera(driver.cameraGuid(),zn,zf);driver.cameraReady(true);}
 void dispatch(const std::vector<render::EnvRequest>& r){if(!r.empty())state.dispatch(r);}
 void advance(double t){if(now<0)for(double s:{0.0,0.1,0.2}){dispatch(driver.tick(s));now=s;}while(now+1.0<t){now+=1.0;dispatch(driver.tick(now));}if(t>now){now=t;dispatch(driver.tick(t));}}
};

struct Renderer {
 dx11::Device gpu;mod::SceneTargets11 targets;dx11::ComPtr<ID3D11SamplerState> sampling;env::SkyRenderer11 sky;std::unique_ptr<env::EnvironmentFrameBuilder> builder;mod::gaia::GaiaSky11 gaia;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::map<bool,std::unique_ptr<dx11::PassState>> states;};
 std::map<std::pair<std::string,uint32_t>,Material> materials;std::map<std::pair<const void*,std::string>,dx11::OriginalMesh> meshes;std::map<const void*,dx11::ComPtr<ID3D11ShaderResourceView>> textures;
 dx11::ComPtr<ID3D11Query> disjoint,t0,t1;double skyMs=0;
 Renderer():gpu(dx11::Driver::Hardware),targets((gpu.resize(W,H),gpu),W,H),sky(gpu),gaia(gpu){
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
  D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};checked(gpu.device()->CreateQuery(&q,&disjoint),"query");q.Query=D3D11_QUERY_TIMESTAMP;checked(gpu.device()->CreateQuery(&q,&t0),"ts");checked(gpu.device()->CreateQuery(&q,&t1),"ts");resetHistory();}
 void resetHistory(){builder=std::make_unique<env::EnvironmentFrameBuilder>([this](const std::string& n){return sky.cloudTextureLoads(n);});}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[{effect,technique}];if(m.program)return m;
  m.data=render::readEffectData(readAsset(packs/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass effect: "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);return m;}
 dx11::PassState& state(Material& m,uint32_t technique,const render::EffectState& inherited){auto& s=m.states[inherited.fog];if(!s){const auto& pass=m.data.pass(technique,0);auto states=pass.states;states.erase("DitherEnable");s=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,inherited));}return *s;}
 ID3D11ShaderResourceView* texture(const render::TextureData& t){auto& v=textures[&t];if(!v)v=dx11::uploadOriginalTexture(gpu,t);return v.Get();}
 const dx11::OriginalMesh& mesh(const render::MeshData& data,const std::string& effect,const std::vector<uint8_t>& vs){auto it=meshes.find({&data,effect});if(it==meshes.end())it=meshes.emplace(std::make_pair(static_cast<const void*>(&data),effect),dx11::uploadOriginalMesh(gpu,data,vs)).first;return it->second;}
 // Original terrain + props, env-bound exactly as mod_water_tests' classic path (classic water routing).
 void drawOriginal(const render::WorldSceneData& s,const env::EnvironmentFrame& f,const Mat& viewProjection){
  auto* c=gpu.context();const auto fogColor=unpack(f.lighting.packedFogColor&0xffffffu);const auto inherited=env::SkyRenderer11::inherited(f);const auto& l=f.lighting;
  for(const auto& ref:s.order){
   if(ref.kind==render::WorldDrawKind::Terrain){const auto& t=s.terrain[ref.index];auto& m=material(t.effect,t.technique);auto& p=*m.program;const auto& mm=mesh(s.terrainMeshes[t.mesh],t.effect,m.data.programs[m.data.pass(t.technique,0).vertex].bytecode);
    p.matrix("REPWorldMatrix",t.world);p.matrix("REPViewProjectionMatrix",viewProjection);env::SkyRenderer11::bindEnvironment(p,l);
    for(size_t k=0;k<t.textures.size();++k){const auto n="NearSampler"+std::to_string(k);p.texture(n,texture(s.terrainTextures[t.textures[k]]));p.sampler(n,sampling.Get());}
    state(m,t.technique,inherited).bind(c,&p,fogColor);p.bind(c);mm.draw(c,t.range.firstFace*3,t.range.faceCount*3);continue;}
   const auto& d=s.props.draws[ref.index];
   if(mod::waterKindForEffect(d.effect)!=mod::WaterKind::None&&d.effect!="water_coast.teq"&&d.effect!="water_mud.teq")continue;
   if(d.metal||d.textureAnimation)continue;
   auto& m=material(d.effect,d.technique);auto& p=*m.program;const auto& mm=mesh(s.props.meshes[d.mesh],d.effect,m.data.programs[m.data.pass(d.technique,0).vertex].bytecode);
   p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",viewProjection);env::SkyRenderer11::bindEnvironment(p,l);
   const std::array<float,4> tp=f.timeParams;
   if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto wind=render::windParams(l);const auto dir=render::windDirection(l);const auto ow=render::windDirectionObjectSpace(l,d.world);
    p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);p.floats("REPEyePos",f.camera.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);}
   if(d.water){const auto wind=render::windParams(l);p.floats("REPTimeParams",tp.data(),4);p.floats("REEnvWindParams",wind.data(),4);for(const auto& layer:d.layers){const auto n="DF64_REPTexture"+std::to_string(layer.first);p.texture(n,texture(s.props.textures[layer.second]));p.sampler(n,sampling.Get());}}
   p.texture("LinearSampler_2",texture(s.props.textures[d.texture]));p.sampler("LinearSampler_2",sampling.Get());
   state(m,d.technique,inherited).bind(c,&p,fogColor);p.bind(c);mm.draw(c,d.range.firstFace*3,d.range.faceCount*3);}
 }
 struct Result {Bytes image;env::EnvironmentFrame frame;mod::gaia::GaiaFrame gaia;mod::SkyLights lights;};
 Result frame(const render::WorldSceneData* s,Session& session,double t,const render::WorldCamera& cam,bool useGaia,const mod::gaia::GaiaSettings& settings={}){
  Result r;env::EnvCamera ec;ec.eye=cam.eye;ec.view=cam.view;ec.projection=cam.projection;r.frame=builder->build(session.state,t,1.0/60,ec);auto* c=gpu.context();
  const auto viewProjection=render::legacySampleGrid(cam.viewProjection,W,H);r.lights=mod::collectSkyLights(session.state.requests().registry());
  r.gaia=mod::gaia::evaluate(r.frame,r.lights,settings);
  const auto sf=useGaia?mod::gaia::skyFrame(r.frame,r.gaia,settings):r.frame;const auto lf=useGaia?mod::gaia::litFrame(r.frame,r.gaia):r.frame;
  gpu.clear(env::SkyRenderer11::clearColor(sf));ID3D11RenderTargetView* target=gpu.target();c->OMSetRenderTargets(1,&target,targets.depthView());c->ClearDepthStencilView(targets.depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
  D3D11_VIEWPORT vp{0,0,float(W),float(H),0,1};c->RSSetViewports(1,&vp);
  c->Begin(disjoint.Get());c->End(t0.Get());
  if(useGaia)gaia.draw(c,viewProjection,cam.eye,r.gaia,W,H);
  c->End(t1.Get());c->End(disjoint.Get());
  sky.draw(c,sf);c->RSSetViewports(1,&vp);
  if(s)drawOriginal(*s,lf,viewProjection);
  D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(c->GetData(disjoint.Get(),&dj,sizeof dj,0)==S_FALSE){}
  UINT64 a=0,b=0;while(c->GetData(t0.Get(),&a,8,0)==S_FALSE){}while(c->GetData(t1.Get(),&b,8,0)==S_FALSE){}if(!dj.Disjoint&&dj.Frequency)skyMs=double(b-a)*1000/dj.Frequency;
  r.image=gpu.readbackBgra();return r;}
};
float lum3(const V3& c){return mod::gaia::luminance(c);}
std::string j3(const V3& v){std::ostringstream o;o<<std::setprecision(4)<<"["<<v[0]<<","<<v[1]<<","<<v[2]<<"]";return o.str();}
}
int main(int argc,char** argv){try{
 bool probe=false,quick=false;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--probe")probe=true;else if(a=="--quick")quick=true;else throw std::runtime_error("unknown argument "+a);}
 std::filesystem::create_directories(reports);size_t failures=0;std::ostringstream json;json<<std::setprecision(6)<<"{";
 const auto fail=[&](const std::string& m){++failures;std::cerr<<"FAIL "<<m<<"\n";};
 // ---- CPU contracts
 using namespace mod::gaia;
 if(gaiaSkyEnabled(nullptr,"")||!gaiaSkyEnabled("1","0")||gaiaSkyEnabled("0","1")||!gaiaSkyEnabled(nullptr," 1 ")||gaiaSkyEnabled("junk","0")||!gaiaSkyEnabled("junk","on"))fail("switch parsing");
 {float worst=0;TimeOfDayWeights prev{};for(int k=0;k<=3600;++k){const float a=k*2*3.14159265f/3600;const V3 sun{std::cos(a),std::sin(a),.05f};const auto t=timeOfDayWeights(sun,true,.634f);float sum=0;for(float w:t.w)sum+=w;
   if(std::abs(sum-1)>1e-4f)fail("weights sum");if(k){for(int s=0;s<4;++s)worst=std::max(worst,std::abs(t.w[s]-prev.w[s]));}prev=t;
   if(t.sunElevationDeg>2&&t.sunElevationDeg<5){if(sun[0]>0&&t.w[int(TimeOfDay::Morning)]<.5f)fail("rising side not Morning");if(sun[0]<0&&t.w[int(TimeOfDay::Evening)]<.5f)fail("setting side not Evening");}}
  if(worst>.02f)fail("weights not continuous ("+std::to_string(worst)+" per 0.1 deg)");json<<"\"weights_max_step_per_0p1deg\":"<<worst<<",";}
 Renderer r;{auto dome=loadDome();r.sky.cloudDome(dome.first,dome.second);}
 {json<<"\"sh9_check\":[";double worst=0;const auto& images=gaiaSkyImages();
  for(size_t i=0;i<images.size();++i){const auto& a=images[i].sh9;const auto& b=r.gaia.computedSh(SkyImage(i));double e=0,m=0;for(int k=0;k<9;++k)for(int c=0;c<3;++c){e=std::max(e,double(std::abs(a[k][c]-b[k][c])));m=std::max(m,double(std::abs(a[k][c])));}
   const double rel=e/std::max(m,1e-6);worst=std::max(worst,rel);json<<(i?",":"")<<"{\"sky\":\""<<images[i].name<<"\",\"max_rel_diff\":"<<rel<<",\"irradiance_up\":"<<j3(irradianceSH(b,{0,1,0}))<<"}";}
  json<<"],";if(worst>.01)fail("SH9 DDS vs tool differs "+std::to_string(worst));}
 const auto data=render::readEnvironmentData(readAsset(portRoot/L"out/assets/environment_data.bin"));
 if(probe){Session s(data,1,500);const auto cam=makeCamera("probe",{0,10,0},{0,10,10});
  for(double t=0;t<=9000;t+=150){s.advance(t);r.resetHistory();const auto res=r.frame(nullptr,s,t,cam,false);const auto& l=res.frame.lighting;
   std::cout<<std::fixed<<std::setprecision(3)<<"t "<<std::setw(6)<<t<<" sun "<<res.lights.sun[0]<<","<<res.lights.sun[1]<<","<<res.lights.sun[2]<<" el "<<std::setw(7)<<res.gaia.tod.sunElevationDeg<<" w M/D/E/N "<<res.gaia.tod.w[0]<<"/"<<res.gaia.tod.w[1]<<"/"<<res.gaia.tod.w[2]<<"/"<<res.gaia.tod.w[3]
    <<" pc "<<l.planetaryColor[0]<<","<<l.planetaryColor[1]<<","<<l.planetaryColor[2]<<" amb "<<l.ambient[0]<<","<<l.ambient[1]<<","<<l.ambient[2]<<" fog "<<l.fogColor[0]<<","<<l.fogColor[1]<<","<<l.fogColor[2]<<" moonI "<<res.lights.moonIntensity<<"\n";}
  return 0;}
 // ---- GPU fixtures: real S18 views at dawn / day / dusk / night (times from --probe; see the integration note)
 const auto s18=render::loadS18WorldScene();
 struct Preset {const char* name;double time;};const Preset presets[]={{"dawn",DF64_GAIA_DAWN},{"day",DF64_GAIA_DAY},{"dusk",DF64_GAIA_DUSK},{"night",DF64_GAIA_NIGHT}};
 std::vector<render::WorldCamera> views;for(const auto& c:s18.cameras)if(c.name=="ground_wide"||c.name=="ground_forest"||c.name=="ground_water_coast")views.push_back(makeCamera(c.name,c.eye,c.target,c.farPlane));
 const auto& wide=*std::find_if(s18.cameras.begin(),s18.cameras.end(),[](const render::WorldCamera& c){return c.name=="ground_wide";});
 json<<"\"size\":["<<W<<","<<H<<"],\"views\":[";bool first=true;
 for(const auto& p:presets){
  Session s(data,1,500);s.advance(p.time);
  // view toward the sun's side of the sky (horizontal), slightly up: the HDRI orientation / sun disk / horizon glow check
  r.resetHistory();const auto probeFrame=r.frame(nullptr,s,p.time,views[0],false);const auto sun=probeFrame.lights.sun;
  float hx=sun[0],hz=sun[2];if(p.name==std::string("night")){hx=-1;hz=0.2f;}const float hl=std::max(1e-3f,std::sqrt(hx*hx+hz*hz));hx/=hl;hz/=hl;
  const auto& e=wide.eye;auto all=views;all.push_back(makeCamera("toward_sun",{e[0],e[1]+6,e[2]},{e[0]+hx*10,e[1]+6+1.4f,e[2]+hz*10},wide.farPlane));
  for(const auto& cam:all){
   if(quick&&cam.name!="toward_sun"&&cam.name!="ground_wide")continue;
   r.resetHistory();const auto classic=r.frame(&s18,s,p.time,cam,false);r.resetHistory();const auto g=r.frame(&s18,s,p.time,cam,true);const double ms=r.skyMs;
   const auto& G=g.gaia;const auto& L=G.lighting;const auto& C=classic.frame.lighting;
   // PvP / darkness contracts
   if(L.fogParams!=C.fogParams||L.fogRender.enable!=C.fogRender.enable||L.fogRender.start!=C.fogRender.start||L.fogRender.end!=C.fogRender.end)fail(std::string(p.name)+" fog params changed");
   const auto ratio=[](const V3& a,const V3& b){return lum3(b)>1e-6f?lum3(a)/lum3(b):1.f;};
   const float rs=ratio(G.sun,G.classicSun),ra=ratio(G.ambient,G.classicAmbient),rf=ratio(G.fog,G.classicFog);
   if(rs<GaiaLimits::floor-1e-3f||ra<GaiaLimits::floor-1e-3f||rf<GaiaLimits::floor-1e-3f||rs>GaiaLimits::sunLiftMax+1e-3f||ra>GaiaLimits::ambientLiftMax+1e-3f||rf>GaiaLimits::fogLumMax+1e-3f)fail(std::string(p.name)+" luminance bounds");
   for(int k=0;k<3;++k)if(L.planetaryLightDir[0][k]!=C.planetaryLightDir[0][k])fail("light direction changed");
   size_t black=0,classicBlack=0;double meanC=0,meanG=0;for(size_t i=0;i<N;++i){const auto* a=&classic.image[i*4];const auto* b=&g.image[i*4];black+=b[0]==0&&b[1]==0&&b[2]==0;classicBlack+=a[0]==0&&a[1]==0&&a[2]==0;meanC+=.0722*a[0]+.7152*a[1]+.2126*a[2];meanG+=.0722*b[0]+.7152*b[1]+.2126*b[2];}
   meanC/=N;meanG/=N;if(black>classicBlack+N/200)fail(cam.name+"_"+p.name+" black pixels");
   if(std::string(p.name)=="night"&&meanG<meanC*0.85)fail(cam.name+" night darker than classic beyond margin");
   const std::string stem=cam.name+"_"+p.name;const auto a=rgbOf(classic.image),b=rgbOf(g.image);
   writePng(reports/(stem+"_classic.png"),a,W,H);writePng(reports/(stem+"_gaia.png"),b,W,H);
   {std::vector<uint8_t> both;both.reserve(N*6);for(size_t y=0;y<H;++y){both.insert(both.end(),a.begin()+y*W*3,a.begin()+(y+1)*W*3);both.insert(both.end(),b.begin()+y*W*3,b.begin()+(y+1)*W*3);}writePng(reports/(stem+"_side_by_side.png"),both,W*2,H);}
   json<<(first?"":",")<<"{\"view\":\""<<cam.name<<"\",\"time\":\""<<p.name<<"\",\"t\":"<<p.time<<",\"sun\":"<<j3(classic.lights.sun)<<",\"elevation\":"<<G.tod.sunElevationDeg<<",\"weights\":["<<G.tod.w[0]<<","<<G.tod.w[1]<<","<<G.tod.w[2]<<","<<G.tod.w[3]<<"]"
    <<",\"classic\":{\"sun\":"<<j3(G.classicSun)<<",\"ambient\":"<<j3(G.classicAmbient)<<",\"fog\":"<<j3(G.classicFog)<<"},\"gaia\":{\"sun\":"<<j3(G.sun)<<",\"ambient\":"<<j3(G.ambient)<<",\"fog\":"<<j3(G.fog)<<",\"fog_shaping\":"<<G.fogShaping<<",\"irradiance_up\":"<<j3(irradianceSH(G.sh9,{0,1,0}))<<"}"
    <<",\"ratios\":{\"sun\":"<<rs<<",\"ambient\":"<<ra<<",\"fog\":"<<rf<<"},\"mean_luma\":{\"classic\":"<<meanC<<",\"gaia\":"<<meanG<<"},\"gaia_sky_ms\":"<<ms<<",\"black\":"<<black<<"}";first=false;
   std::cout<<std::left<<std::setw(28)<<stem<<std::setprecision(3)<<" el "<<G.tod.sunElevationDeg<<" w "<<G.tod.w[0]<<"/"<<G.tod.w[1]<<"/"<<G.tod.w[2]<<"/"<<G.tod.w[3]<<" ratios "<<rs<<"/"<<ra<<"/"<<rf<<" luma "<<meanC<<" -> "<<meanG<<" sky "<<ms<<" ms\n";}
 }
 json<<"]";
 // ---- time-of-day strip: one sky view toward the setting side over a whole day (blending check)
 if(!quick){Session s(data,1,500);const auto& e=wide.eye;const auto cam=makeCamera("strip",{e[0],e[1]+6,e[2]},{e[0]-10,e[1]+8.5f,e[2]+1},wide.farPlane);const UINT tw=160,th=100,cols=8,rows=3;std::vector<uint8_t> strip(size_t(tw)*cols*th*rows*3);
  for(UINT k=0;k<cols*rows;++k){const double t=DF64_GAIA_STRIP_START+k*DF64_GAIA_STRIP_STEP;s.advance(t);r.resetHistory();const auto img=rgbOf(r.frame(&s18,s,t,cam,true).image);
   for(UINT y=0;y<th;++y)for(UINT x=0;x<tw;++x)for(int ch=0;ch<3;++ch){int acc=0;for(int dy=0;dy<4;++dy)for(int dx=0;dx<4;++dx)acc+=img[((size_t(y)*4+dy)*W+x*4+dx)*3+ch];strip[((size_t(k/cols)*th+y)*tw*cols+(k%cols)*tw+x)*3+ch]=uint8_t(acc/16);}}
  writePng(reports/"time_of_day_strip.png",strip,tw*cols,th*rows);}
 json<<",\"failures\":"<<failures<<"}\n";{std::ofstream o(reports/"mod_gaia_sky_tests.json");o<<json.str();}
 if(failures){std::cerr<<"FAIL mod gaia sky tests: "<<failures<<"\n";return 2;}
 std::cout<<"DONE mod gaia sky tests\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL mod gaia sky tests: "<<e.what()<<"\n";return 1;}}
