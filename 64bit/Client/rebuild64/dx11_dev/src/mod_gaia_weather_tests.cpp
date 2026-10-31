// Gaia weather fixtures (hidden, offscreen DX11; one never-shown D3D9 popup only to decode skydome4.x with D3DX, exactly
// as mod_gaia_sky_tests / env_tests do). Real data: the S18 unified world scene through the real environment driver, with
// SERVER area weather delivered as the 1802 message the client receives (clearday_01 / rainy_01 records from
// env_weather_settings.xml), and the 0x233 rain / snow render boxes built with the JAR's iua / ead laws (amount -> rays /
// particles per line), simulated by the shared legacy_weather model and drawn by fx_weather11.
//   CLASSIC = original sky + lighting + original weather textures.  GAIA = mod_gaia_sky + mod_gaia_weather.
// Views x {day, dusk, night} x {clear, rain, storm, snow}; transition strip clear -> rain -> clear (server crossfade +
// box on/off + tracker smoothing); twilight moon strip (mod_gaia_sky hard cut vs MoonFade11).
// CPU contracts: switch parsing, inverse box laws, tracker smoothness, lightning determinism/rate, PvP lighting bounds.
// Outputs: dx11_dev/reports/mod_gaia_weather/ (PNGs + mod_gaia_weather_tests.json).
#include "mod_gaia_weather.hpp"
#include "env_sky.hpp"
#include "world_scene_data.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "environment_driver.hpp"
#include "misc_integration.hpp"
#include "d3dx_runtime.hpp"
#include "asset_io.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "fx_weather11.hpp"
#include "legacy_weather_state.hpp"
#include "legacy_weather_geometry.hpp"
#include <d3d9.h>
#include <d3dx9.h>
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <random>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace gw=mod::gaia_weather;
#define DF64_GW_DAY 8400.0
#define DF64_GW_DUSK 4200.0
#define DF64_GW_NIGHT 5400.0
using dx11::ComPtr;
namespace {
constexpr UINT W=640,H=400;constexpr size_t N=size_t(W)*H;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dataRoot=df64path::data(),portRoot=df64path::port(),reports=df64path::port()/L"dx11_dev\\reports\\mod_gaia_weather",
 packs=df64path::port()/L"dx11_dev\\out\\fixed_function",fxPacks=df64path::port()/L"dx11_dev\\out_fx\\fx_effects";
void checked(HRESULT s,const char* what){if(FAILED(s))throw std::runtime_error(std::string("mod gaia weather tests: ")+what);}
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
double meanLuma(const std::vector<uint8_t>& rgb){double m=0;for(size_t i=0;i<rgb.size();i+=3)m+=.2126*rgb[i]+.7152*rgb[i+1]+.0722*rgb[i+2];return m/(rgb.size()/3);}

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

// Environment client driver fed with SERVER area updates (1802) exactly as the client receives them.
struct Session {
 const render::EnvironmentData& data;render::EnvironmentClientDriver driver;render::EnvironmentState state;double now=-1;
 Session(const render::EnvironmentData& d,float zn,float zf):data(d),driver(d){state.requests().camera(driver.cameraGuid(),zn,zf);driver.cameraReady(true);}
 void dispatch(const std::vector<render::EnvRequest>& r){if(!r.empty())state.dispatch(r);}
 void tickTo(double t){if(now<0)for(double s:{0.0,0.1,0.2}){dispatch(driver.tick(s));now=s;}while(now+1.0<t){now+=1.0;dispatch(driver.tick(now));}if(t>now){now=t;dispatch(driver.tick(t));}}
 int32_t areaOf(const std::string& name)const{for(const auto& [id,index]:data.areas)if(data.settings[index].name==name)return id;throw std::runtime_error("no area "+name);}
 void area(const std::string& name){tickTo(std::max(now,0.25));const auto id=areaOf(name);render::ClientEnvironmentUpdate m;m.areaId=id;m.periodStart=0;m.periodEnd=3600;
  m.records=data.settings[data.areas.at(id)].variants.at(0);driver.clientArea(id);driver.receive(m);}
};

// One 0x233 render box as the JAR builds it (iua rain / ead snow, authored values + aye() amount laws).
struct BoxSpec {gw::BoxKind kind=gw::BoxKind::Rain;float amount=.5f;};
struct BoxDraw {legacy_weather::Geometry g;gw::BoxObservation obs;std::array<float,4> color{};std::string texture,impactTexture;};
int ilerp(int a,int b,float f){return int(float(a)+float(b-a)*f);}
BoxDraw buildBox(const BoxSpec& spec,const V3& eye,const Mat& view,double time){
 BoxDraw out;legacy_weather::Parameters p;legacy_weather::DrawParameters dp;const float a=spec.amount;
 if(spec.kind==gw::BoxKind::Rain){
  p.extent={20,50,20};p.rays=uint32_t(ilerp(100,500,a));dp.scale={.18f,.1f+(.5f-.1f)*a};dp.repeat={1,8};dp.scroll={0,-1.8f+(-2.7f+1.8f)*a};
  dp.swingFrequency=.1f+(1.1f-.1f)*a;dp.swingRadius=.1f+(2.f-.1f)*a;dp.impact=true;dp.impactLife=3;dp.impactStartScale={.1f,.1f};dp.impactEndScale={.25f,.25f};dp.impactStart={1,1,1,1};dp.impactEnd={1,1,1,0};
  out.color={.572f,.5764f,.61567f,1};out.texture="sfx_rain_drip_04.dds";out.impactTexture="sfx_rain_splash_03.dds";out.obs={out.texture,int(p.rays),1,0};
 }else{
  p.extent={20,30,20};p.rays=300;dp.usage=1;dp.perLine=uint32_t(ilerp(2,20,a));const float s=.1f+(.18f-.1f)*a;dp.scale={s,s};dp.repeat={1,1};dp.scroll={.4f,-.01f};
  dp.swingFrequency=.2f+(.4f-.2f)*a;dp.swingRadius=5.f+(7.f-5.f)*a;out.color={1,1,1,1};out.texture="sfx_snow_flake_01.dds";out.obs={out.texture,300,int(dp.perLine),1};}
 p.position=eye;p.direction={0,-1,0};p.collision=true;dp.extent=p.extent;dp.direction={0,-1,0};
 uint32_t seed=7;const legacy_weather::Random15 rnd=[&]{seed=seed*214013u+2531011u;return (seed>>16)&0x7fffu;};
 const float ground=eye[1]-1.8f;const legacy_weather::Collision col=[&](const legacy_weather::Vec3& s,const legacy_weather::Vec3& d,float len)->std::optional<float>{if(d[1]==0)return std::nullopt;const float t=(ground-s[1])/d[1];return t>=0&&t<=len?std::optional<float>{t}:std::nullopt;};
 legacy_weather::Simulation sim;sim.update(p,false,.5f,std::nullopt,rnd,col);
 legacy_weather::View v;v.right={view[0],view[4],view[8]};v.up={view[1],view[5],view[9]};v.time=time;
 out.g=legacy_weather::geometry(sim.rays().lines(),dp,v);return out;}

struct Renderer {
 dx11::Device gpu;mod::SceneTargets11 targets;dx11::ComPtr<ID3D11SamplerState> sampling;env::SkyRenderer11 sky;std::unique_ptr<env::EnvironmentFrameBuilder> builder;mod::gaia::GaiaSky11 gaia;
 gw::GaiaWeather11 weather;gw::MoonFade11 moonFade;dx11::Weather11 weather11;dx11::TransientRing vring,iring;std::map<std::string,ComPtr<ID3D11ShaderResourceView>> fxTextures;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::map<bool,std::unique_ptr<dx11::PassState>> states;};
 std::map<std::pair<std::string,uint32_t>,Material> materials;std::map<std::pair<const void*,std::string>,dx11::OriginalMesh> meshes;std::map<const void*,dx11::ComPtr<ID3D11ShaderResourceView>> textures;
 Renderer():gpu(dx11::Driver::Hardware),targets((gpu.resize(W,H),gpu),W,H),sky(gpu),gaia(gpu),weather(gpu),moonFade(gpu),weather11(gpu,fxPacks),
  vring(gpu,D3D11_BIND_VERTEX_BUFFER,1u<<16,64u<<20),iring(gpu,D3D11_BIND_INDEX_BUFFER,1u<<14,16u<<20){
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");resetHistory();}
 void resetHistory(){builder=std::make_unique<env::EnvironmentFrameBuilder>([this](const std::string& n){return sky.cloudTextureLoads(n);});}
 ID3D11ShaderResourceView* fxTexture(const std::string& n){auto& v=fxTextures[n];if(!v)v=dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(dataRoot/L"texture/dds"/n))));return v.Get();}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[{effect,technique}];if(m.program)return m;
  m.data=render::readEffectData(readAsset(packs/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass effect: "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);return m;}
 dx11::PassState& state(Material& m,uint32_t technique,const render::EffectState& inherited){auto& s=m.states[inherited.fog];if(!s){const auto& pass=m.data.pass(technique,0);auto states=pass.states;states.erase("DitherEnable");s=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,inherited));}return *s;}
 ID3D11ShaderResourceView* texture(const render::TextureData& t){auto& v=textures[&t];if(!v)v=dx11::uploadOriginalTexture(gpu,t);return v.Get();}
 const dx11::OriginalMesh& mesh(const render::MeshData& data,const std::string& effect,const std::vector<uint8_t>& vs){auto it=meshes.find({&data,effect});if(it==meshes.end())it=meshes.emplace(std::make_pair(static_cast<const void*>(&data),effect),dx11::uploadOriginalMesh(gpu,data,vs)).first;return it->second;}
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
 void drawBoxes(const std::vector<BoxDraw>& boxes,const env::EnvironmentFrame& f,const Mat& vp,const gw::WeatherFrame* w){
  for(const auto& b:boxes){if(b.g.main.empty()&&b.g.impact.empty())continue;
   dx11::FxFrame ff;ff.viewProjection=vp;ff.width=W;ff.height=H;ff.fogParams=f.lighting.fogParams;const auto fc=unpack(f.lighting.packedFogColor);ff.packedFogColor={fc[0],fc[1],fc[2],0};ff.target=gpu.target();ff.depth=targets.depthView();
   dx11::Weather11::Inputs in;in.diffuse=b.color;in.sampler=sampling.Get();in.mainTexture=fxTexture(b.texture);if(!b.impactTexture.empty())in.impactTexture=fxTexture(b.impactTexture);
   if(w){const auto o=weather.precipitation(b.texture,b.color,*w);if(o.overridden){if(o.mainTexture)in.mainTexture=o.mainTexture;if(o.impactTexture)in.impactTexture=o.impactTexture;in.diffuse=o.diffuse;}}
   weather11.draw(gpu.context(),vring,iring,b.g,ff,in);}}
 struct Result {Bytes image;env::EnvironmentFrame frame;render::EnvironmentLighting lit;gw::WeatherFrame w;mod::SkyLights lights;mod::gaia::GaiaFrame gaia;};
 enum class Mode {Classic,Gaia,GaiaSkyOnly};
 // tracker: null -> snapped state (the weather has been like this for a while)
 Result frame(const render::WorldSceneData* s,Session& session,double t,const render::WorldCamera& cam,Mode mode,const std::vector<BoxSpec>& specs,gw::WeatherTracker* tracker=nullptr,double dt=0){
  Result r;env::EnvCamera ec;ec.eye=cam.eye;ec.view=cam.view;ec.projection=cam.projection;r.frame=builder->build(session.state,t,1.0/60,ec);auto* c=gpu.context();
  const auto vp=render::legacySampleGrid(cam.viewProjection,W,H);r.lights=mod::collectSkyLights(session.state.requests().registry());
  std::vector<BoxDraw> boxes;std::vector<gw::BoxObservation> obs;for(const auto& b:specs){boxes.push_back(buildBox(b,cam.eye,cam.view,t));obs.push_back(boxes.back().obs);}
  mod::gaia::GaiaSettings settings;settings.moonsInDaylight=(mode==Mode::Gaia);
  r.gaia=mod::gaia::evaluate(r.frame,r.lights,settings);
  const auto inputs=gw::gatherInputs(r.frame.lighting,t,obs);gw::WeatherTracker local;auto& tr=tracker?*tracker:local;const auto& st=tr.update(inputs,dt);
  r.w=gw::evaluate(st,r.gaia.tod,inputs);
  ID3D11RenderTargetView* target=gpu.target();D3D11_VIEWPORT vpt{0,0,float(W),float(H),0,1};
  const auto begin=[&](const env::EnvironmentFrame& f){gpu.clear(env::SkyRenderer11::clearColor(f));c->OMSetRenderTargets(1,&target,targets.depthView());c->ClearDepthStencilView(targets.depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);c->RSSetViewports(1,&vpt);};
  if(mode==Mode::Classic){r.lit=r.frame.lighting;begin(r.frame);sky.draw(c,r.frame);c->RSSetViewports(1,&vpt);if(s)drawOriginal(*s,r.frame,vp);drawBoxes(boxes,r.frame,vp,nullptr);r.image=gpu.readbackBgra();return r;}
  if(mode==Mode::GaiaSkyOnly){const auto sf=mod::gaia::skyFrame(r.frame,r.gaia,settings);const auto lf=mod::gaia::litFrame(r.frame,r.gaia);r.lit=lf.lighting;begin(sf);gaia.draw(c,vp,cam.eye,r.gaia,W,H);sky.draw(c,sf);c->RSSetViewports(1,&vpt);if(s)drawOriginal(*s,lf,vp);drawBoxes(boxes,lf,vp,nullptr);r.image=gpu.readbackBgra();return r;}
  // ---- Gaia sky + Gaia weather (the integration sequence of MOD_GAIA_WEATHER_INTEGRATION.md)
  r.lit=gw::weatherLighting(mod::gaia::litFrame(r.frame,r.gaia).lighting,r.frame.lighting,r.w);
  auto full=mod::gaia::skyFrame(r.frame,r.gaia,settings);full.lighting=r.lit;full.clearColor=gw::clearColor(r.lit,r.frame.clearColor);
  const auto g2=gw::weatherGaiaFrame(r.gaia,r.w,r.lit);const auto moonless=gw::withoutMoons(full);
  const float ma=r.w.moonAlpha;const bool moons=gw::moonDraws(full)>0;
  if(!moons||ma<=.001f){begin(full);gaia.draw(c,vp,cam.eye,g2,W,H);sky.draw(c,moonless);}
  else if(ma>=.999f){begin(full);gaia.draw(c,vp,cam.eye,g2,W,H);sky.draw(c,full);}
  else{begin(full);gaia.draw(c,vp,cam.eye,g2,W,H);sky.draw(c,moonless);if(!moonFade.capture(c,target))throw std::runtime_error("moon fade capture");
   c->OMSetRenderTargets(1,&target,targets.depthView());c->RSSetViewports(1,&vpt);gaia.draw(c,vp,cam.eye,g2,W,H);sky.draw(c,full);c->OMSetRenderTargets(1,&target,targets.depthView());moonFade.composite(c,target,ma,W,H);}
  c->OMSetRenderTargets(1,&target,targets.depthView());weather.drawSky(c,vp,cam.eye,r.w,r.lit,W,H);c->RSSetViewports(1,&vpt);
  auto world=r.frame;world.lighting=gw::wetClassicLighting(r.lit,gw::wetSurface(r.w,gw::SurfaceClass::Terrain));world.clearColor=full.clearColor;
  if(s)drawOriginal(*s,world,vp);
  auto boxFrame=r.frame;boxFrame.lighting=r.lit;drawBoxes(boxes,boxFrame,vp,&r.w);
  r.image=gpu.readbackBgra();return r;}
};
float lum3(const std::array<float,4>& c){return mod::gaia::luminance({c[0],c[1],c[2]});}
std::string j3(const V3& v){std::ostringstream o;o<<std::setprecision(4)<<"["<<v[0]<<","<<v[1]<<","<<v[2]<<"]";return o.str();}
void blit(std::vector<uint8_t>& dst,UINT dw,UINT x0,UINT y0,const std::vector<uint8_t>& img,UINT f){   // downscale W x H by f into dst at (x0,y0)
 for(UINT y=0;y<H/f;++y)for(UINT x=0;x<W/f;++x)for(int ch=0;ch<3;++ch){int acc=0;for(UINT dy=0;dy<f;++dy)for(UINT dx=0;dx<f;++dx)acc+=img[((size_t(y)*f+dy)*W+x*f+dx)*3+ch];dst[((size_t(y0)+y)*dw+x0+x)*3+ch]=uint8_t(acc/int(f*f));}}
}

int main(int argc,char** argv){try{
 bool quick=false;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--quick")quick=true;else throw std::runtime_error("unknown argument "+a);}
 std::filesystem::create_directories(reports);size_t failures=0;std::ostringstream json;json<<std::setprecision(6)<<"{";
 const auto fail=[&](const std::string& m){++failures;std::cerr<<"FAIL "<<m<<"\n";};
 using L=mod::gaia::GaiaLimits;
 // ---- CPU contracts
 if(gw::gaiaWeatherEnabled(nullptr,"")||!gw::gaiaWeatherEnabled("1","0")||gw::gaiaWeatherEnabled("0","1")||!gw::gaiaWeatherEnabled(nullptr,"on"))fail("switch parsing");
 if(std::abs(gw::boxAmount({"sfx_rain_drip_04.dds",240,1,0})-.35f)>1e-5f||gw::boxAmount({"sfx_rain_drip_04.dds",500,1,0})!=1.f||gw::boxAmount({"SFX_SNOW_FLAKE_01.dds",300,20,1})!=1.f
  ||gw::boxAmount({"sfx_snow_flake_01.dds",300,2,1})!=0.f||gw::classifyBox("sfx_rain_drip_03.dds")!=gw::BoxKind::AcidRain||gw::boxAmount({"sfx_rain_drip_03.dds",40,1,0})!=0.f)fail("inverse box laws");
 {render::EnvironmentLighting l;l.present=render::env_present::atmosphere;l.cloudCover=.92f;l.cloudThickness=.83f;const auto acid=gw::gatherInputs(l,0,{{"sfx_rain_drip_03.dds",40,1,0}});if(acid.rainBox||acid.snowBox)fail("acid rain counted as weather");}
 {  // tracker: 60 fps, rain box on at 10 s off at 70 s; no step > 1.2% per frame, wetness dries slowly
  render::EnvironmentLighting l;l.present=render::env_present::atmosphere;l.cloudCover=.92f;l.cloudThickness=.83f;gw::WeatherTracker tr;float worst=0;gw::WeatherState prev{};float wetAt100=0,wetAt250=0;
  for(int k=0;k<=60*300;++k){const double t=k/60.0;std::vector<gw::BoxObservation> b;if(t>=10&&t<70)b.push_back({"sfx_rain_drip_04.dds",500,1,0});const auto& s=tr.update(gw::gatherInputs(l,t,b),1/60.0);
   if(k){for(float d:{s.rain-prev.rain,s.overcast-prev.overcast,s.storm-prev.storm,s.wetness-prev.wetness})worst=std::max(worst,std::abs(d));}prev=s;if(k==6000)wetAt100=s.wetness;if(k==15000)wetAt250=s.wetness;}
  if(worst>.012f)fail("tracker step too large "+std::to_string(worst));if(!(wetAt100>.5f&&wetAt250<wetAt100&&wetAt250>.1f))fail("wetness rise/dry");
  json<<"\"tracker_max_step_per_frame\":"<<worst<<",\"wetness_t100\":"<<wetAt100<<",\"wetness_t250\":"<<wetAt250<<",";}
 {  // lightning: deterministic, none without storm, rate ~ chance/slot
  int strikes=0;double last=-1;for(int k=0;k<3600*20;++k){const double t=k/20.0;const auto a=gw::lightningAt(t,1),b=gw::lightningAt(t,1);if(a.flash!=b.flash)fail("lightning not deterministic");
   if(gw::lightningAt(t,0).flash!=0)fail("lightning without storm");if(a.strikeTime>=0&&a.strikeTime!=last){++strikes;last=a.strikeTime;}}
  json<<"\"lightning_strikes_per_hour_storm1\":"<<strikes<<",";if(strikes<80||strikes>160)fail("lightning rate "+std::to_string(strikes));}
 {  // lighting bounds over random lighting / weather combinations
  std::mt19937 rng(5);std::uniform_real_distribution<float> u(0,1);float worstLo=10,worstHi=0;
  for(int k=0;k<20000;++k){render::EnvironmentLighting c;for(int i=0;i<3;++i){c.planetaryColor[i]=u(rng);c.ambient[i]=u(rng)*.6f;c.fogColor[i]=u(rng);}c.planetCount=1;c.planetaryLightDir[0]={u(rng),-1,u(rng)};c.fogParams={50,400,0,350};
   auto lit=c;for(int i=0;i<3;++i){lit.planetaryColor[i]=std::min(1.f,c.planetaryColor[i]*(.92f+.38f*u(rng)));lit.ambient[i]=std::min(1.f,c.ambient[i]*(.92f+.38f*u(rng)));}
   gw::WeatherState s;s.rain=u(rng);s.snow=u(rng)<.3f?u(rng):0;s.overcast=u(rng);s.storm=u(rng)*s.rain;s.totalTime=u(rng)*5000;mod::gaia::TimeOfDayWeights tod;const int a=int(u(rng)*4)%4;tod.w[a]=1-u(rng)*.5f;tod.w[(a+1)%4]=1-tod.w[a];
   gw::WeatherInputs in;in.totalTime=s.totalTime;auto w=gw::evaluate(s,tod,in);w.lightning.flash=u(rng)<.1f?1.f:w.lightning.flash;const auto o=gw::weatherLighting(lit,c,w);
   if(o.fogParams!=c.fogParams||o.planetaryLightDir[0]!=c.planetaryLightDir[0])fail("fog params / light direction written");
   for(auto [a2,b2,cap]:{std::tuple{o.planetaryColor,c.planetaryColor,L::sunLiftMax},{o.ambient,c.ambient,L::ambientLiftMax},{o.fogColor,c.fogColor,L::fogLumMax}}){const float lc=lum3(b2);if(lc<.01f)continue;const float r=lum3(a2)/lc;
    if(lc*cap<=.999f){worstLo=std::min(worstLo,r);worstHi=std::max(worstHi,r);}}}
  json<<"\"bounds_ratio_min\":"<<worstLo<<",\"bounds_ratio_max\":"<<worstHi<<",";if(worstLo<L::floor-2e-3f||worstHi>L::sunLiftMax+2e-3f)fail("lighting bounds");}
 {float worst=0;float prev=0;for(int k=0;k<=1000;++k){mod::gaia::TimeOfDayWeights t;t.w[3]=k/1000.f;t.w[1]=1-t.w[3];const float a=gw::moonAlpha(t);if(k)worst=std::max(worst,std::abs(a-prev));prev=a;}json<<"\"moon_alpha_max_step_per_0p001\":"<<worst<<",";if(worst>.004f)fail("moon alpha step");}

 // ---- GPU
 Renderer r;{auto dome=loadDome();r.sky.cloudDome(dome.first,dome.second);}
 const auto data=render::readEnvironmentData(readAsset(portRoot/L"out/assets/environment_data.bin"));
 const auto s18=render::loadS18WorldScene();
 const auto& wide=*std::find_if(s18.cameras.begin(),s18.cameras.end(),[](const render::WorldCamera& c){return c.name=="ground_wide";});
 struct Preset {const char* name;double time;};const Preset presets[]={{"day",DF64_GW_DAY},{"dusk",DF64_GW_DUSK},{"night",DF64_GW_NIGHT}};
 struct Weather {const char* name;const char* area;std::vector<BoxSpec> boxes;};
 const Weather weathers[]={{"clear","clearday_01",{}},{"rain","rainy_01",{{gw::BoxKind::Rain,.4f}}},{"storm","rainy_01",{{gw::BoxKind::Rain,1.f}}},{"snow","rainy_01",{{gw::BoxKind::Snow,.6f}}}};
 const auto& e=wide.eye;const V3 fwd{wide.target[0]-e[0],0,wide.target[2]-e[2]};const float fl=std::sqrt(fwd[0]*fwd[0]+fwd[2]*fwd[2]);const V3 f{fwd[0]/fl,0,fwd[2]/fl};
 std::vector<render::WorldCamera> views{makeCamera("ground_wide",wide.eye,wide.target,wide.farPlane),makeCamera("sky_view",{e[0],e[1],e[2]},{e[0]+f[0]*10,e[1]+4.2f,e[2]+f[2]*10},wide.farPlane)};
 json<<"\"size\":["<<W<<","<<H<<"],\"cases\":[";bool first=true;
 for(const auto& p:presets)for(const auto& wt:weathers){
  if(quick&&std::string(p.name)!="day"&&std::string(wt.name)!="storm")continue;
  double t=p.time;
  if(std::string(wt.name)=="storm"){   // a strike in front of the camera (strike schedule is a pure function of server time)
   for(double s=p.time;s<p.time+900;s+=.02){const auto l=gw::lightningAt(s,1.f);if(l.bolt&&l.flash>.75f&&l.direction[0]*f[0]+l.direction[2]*f[2]>.85f){t=s;break;}}}
  Session session(data,1,500);session.area(wt.area);session.tickTo(t);
  for(const auto& cam:views){
   if(quick&&cam.name!="ground_wide")continue;
   r.resetHistory();const auto classic=r.frame(&s18,session,t,cam,Renderer::Mode::Classic,wt.boxes);
   r.resetHistory();const auto g=r.frame(&s18,session,t,cam,Renderer::Mode::Gaia,wt.boxes);
   const auto& C=classic.frame.lighting;const auto& Lw=g.lit;
   if(Lw.fogParams!=C.fogParams||Lw.fogRender.enable!=C.fogRender.enable||Lw.fogRender.start!=C.fogRender.start||Lw.fogRender.end!=C.fogRender.end)fail(std::string(p.name)+"/"+wt.name+" fog params changed");
   const float rs=lum3(Lw.planetaryColor)/std::max(lum3(C.planetaryColor),1e-6f),ra=lum3(Lw.ambient)/std::max(lum3(C.ambient),1e-6f),rf=lum3(Lw.fogColor)/std::max(lum3(C.fogColor),1e-6f);
   if(rs<L::floor-1e-3f||ra<L::floor-1e-3f||rf<L::floor-1e-3f||rs>L::sunLiftMax+1e-3f||ra>L::ambientLiftMax+1e-3f||rf>L::fogLumMax+1e-3f)fail(std::string(p.name)+"/"+wt.name+" luminance bounds");
   const auto a=rgbOf(classic.image),b=rgbOf(g.image);const double mc=meanLuma(a),mg=meanLuma(b);
   const std::string stem=cam.name+"_"+p.name+"_"+wt.name;
   writePng(reports/(stem+"_classic.png"),a,W,H);writePng(reports/(stem+"_gaia.png"),b,W,H);
   {std::vector<uint8_t> both;both.reserve(N*6);for(size_t y=0;y<H;++y){both.insert(both.end(),a.begin()+y*W*3,a.begin()+(y+1)*W*3);both.insert(both.end(),b.begin()+y*W*3,b.begin()+(y+1)*W*3);}writePng(reports/(stem+"_side_by_side.png"),both,W*2,H);}
   const auto& s=g.w.state;
   json<<(first?"":",")<<"{\"view\":\""<<cam.name<<"\",\"time\":\""<<p.name<<"\",\"weather\":\""<<wt.name<<"\",\"t\":"<<t<<",\"area\":\""<<wt.area<<"\",\"cloud_cover\":"<<C.cloudCover<<",\"cloud_thickness\":"<<C.cloudThickness
    <<",\"state\":{\"rain\":"<<s.rain<<",\"snow\":"<<s.snow<<",\"overcast\":"<<s.overcast<<",\"storm\":"<<s.storm<<",\"wetness\":"<<s.wetness<<"},\"tod\":["<<g.w.tod.w[0]<<","<<g.w.tod.w[1]<<","<<g.w.tod.w[2]<<","<<g.w.tod.w[3]<<"]"
    <<",\"veil\":"<<g.w.veil<<",\"cover\":"<<g.w.cover<<",\"flash\":"<<g.w.lightning.flash<<",\"moon_alpha\":"<<g.w.moonAlpha<<",\"ratios_vs_classic\":{\"sun\":"<<rs<<",\"ambient\":"<<ra<<",\"fog\":"<<rf<<"},\"mean_luma\":{\"classic\":"<<mc<<",\"gaia\":"<<mg<<"}}";first=false;
   std::cout<<std::left<<std::setw(30)<<stem<<std::setprecision(3)<<" t "<<t<<" cover "<<C.cloudCover<<" state r/s/o/st "<<s.rain<<"/"<<s.snow<<"/"<<s.overcast<<"/"<<s.storm<<" ratios "<<rs<<"/"<<ra<<"/"<<rf<<" flash "<<g.w.lightning.flash<<" luma "<<mc<<" -> "<<mg<<"\n";}
 }
 json<<"]";
 // ---- transition strip: clear -> rain -> clear (server area update + rain box on/off, tracker at 30 fps)
 if(!quick){constexpr UINT sc=4,tw=W/sc,th=H/sc,cols=8,rows=3;std::vector<uint8_t> strip(size_t(tw)*cols*th*rows*3);
  Session session(data,1,500);session.area("clearday_01");const double t0=DF64_GW_DAY-60;session.tickTo(t0);gw::WeatherTracker tr;
  std::vector<double> lumas,classicLumas;double worst=0,worstClassic=0;size_t shot=0;json<<",\"transition\":[";
  for(int k=0;k<240*30;++k){const double tt=t0+k/30.0,rel=k/30.0;
   if(k==20*30)session.area("rainy_01");if(k==140*30)session.area("clearday_01");   // server 1802 at 20 s and 140 s (client crossfade 20 s)
   std::vector<BoxSpec> boxes;if(rel>=30&&rel<130)boxes.push_back({gw::BoxKind::Rain,.6f});   // GM rain on 30..130 s (box present)
   session.tickTo(tt);
   if(k%30==0){const bool isShot=k%300==0;r.resetHistory();const auto img=r.frame(&s18,session,tt,views[0],Renderer::Mode::Gaia,boxes,&tr,1/30.0);const auto rgb=rgbOf(img.image);const double m=meanLuma(rgb);
    r.resetHistory();const double mc=meanLuma(rgbOf(r.frame(&s18,session,tt,views[0],Renderer::Mode::Classic,boxes).image));
    if(!lumas.empty()){worst=std::max(worst,std::abs(m-lumas.back()));worstClassic=std::max(worstClassic,std::abs(mc-classicLumas.back()));}lumas.push_back(m);classicLumas.push_back(mc);
    if(!isShot)continue;
    blit(strip,tw*cols,(UINT(shot)%cols)*tw,(UINT(shot)/cols)*th,rgb,sc);
    json<<(shot?",":"")<<"{\"s\":"<<rel<<",\"rain\":"<<img.w.state.rain<<",\"overcast\":"<<img.w.state.overcast<<",\"wetness\":"<<img.w.state.wetness<<",\"precip_alpha\":"<<img.w.precipitationAlpha<<",\"luma\":"<<m<<",\"classic_luma\":"<<mc<<"}";++shot;}
   else{env::EnvCamera ec;ec.eye=views[0].eye;ec.view=views[0].view;ec.projection=views[0].projection;const auto fr=r.builder->build(session.state,tt,1/30.0,ec);std::vector<gw::BoxObservation> obs;for(const auto& b:boxes)obs.push_back(b.kind==gw::BoxKind::Rain?gw::BoxObservation{"sfx_rain_drip_04.dds",ilerp(100,500,b.amount),1,0}:gw::BoxObservation{});
    tr.update(gw::gatherInputs(fr.lighting,tt,obs),1/30.0);}}
  json<<"],\"transition_luma_1s\":[";for(size_t q=0;q<lumas.size();++q)json<<(q?",":"")<<"["<<lumas[q]<<","<<classicLumas[q]<<"]";json<<"],\"transition_max_luma_step_per_1s\":{\"gaia\":"<<worst<<",\"classic\":"<<worstClassic<<"}";writePng(reports/"transition_clear_rain_clear.png",strip,tw*cols,th*rows);
  std::cout<<"transition strip: max mean-luma step per 1 s gaia "<<worst<<" classic "<<worstClassic<<"\n";if(worst>worstClassic*1.5+1.5)fail("transition less smooth than classic");}
 // ---- twilight moon strip: top mod_gaia_sky alone (moons cut at Night 0.5), bottom Gaia weather MoonFade11
 if(!quick){constexpr UINT sc=4,tw=W/sc,th=H/sc,cols=8;std::vector<uint8_t> strip(size_t(tw)*cols*th*2*3);
  Session probe(data,1,500);probe.area("clearday_01");std::vector<double> times;double prevNight=-1;
  for(double t=4300;t<6200&&times.size()<cols;t+=1){probe.tickTo(t);r.resetHistory();env::EnvCamera ec;ec.eye=views[0].eye;ec.view=views[0].view;ec.projection=views[0].projection;const auto fr=r.builder->build(probe.state,t,1/60.0,ec);
   const auto li=mod::collectSkyLights(probe.state.requests().registry());const auto gf=mod::gaia::evaluate(fr,li);const float n=gf.tod.w[3];
   const float want=.1f+.1f*float(times.size());if(n>=want&&prevNight<want)times.push_back(t);prevNight=n;}
  Session s(data,1,500);s.area("clearday_01");json<<",\"moon_strip\":[";
  for(size_t k=0;k<times.size();++k){s.tickTo(times[k]);const auto li=mod::collectSkyLights(s.state.requests().registry());
   const V3 m=li.moon;const auto cam=makeCamera("moon",{e[0],e[1]+90,e[2]},{e[0]+m[0]*10,e[1]+90+m[1]*10+.8f,e[2]+m[2]*10},wide.farPlane);
   r.resetHistory();const auto a=r.frame(&s18,s,times[k],cam,Renderer::Mode::GaiaSkyOnly,{});r.resetHistory();const auto b=r.frame(&s18,s,times[k],cam,Renderer::Mode::Gaia,{});
   blit(strip,tw*cols,UINT(k)*tw,0,rgbOf(a.image),sc);blit(strip,tw*cols,UINT(k)*tw,th,rgbOf(b.image),sc);
   json<<(k?",":"")<<"{\"t\":"<<times[k]<<",\"night\":"<<b.w.tod.w[3]<<",\"moon_alpha\":"<<b.w.moonAlpha<<",\"moon_el\":"<<m[1]<<"}";}
  json<<"]";writePng(reports/"twilight_moon_strip.png",strip,tw*cols,th*2);}
 json<<",\"failures\":"<<failures<<"}\n";{std::ofstream o(reports/"mod_gaia_weather_tests.json");o<<json.str();}
 if(failures){std::cerr<<"FAIL mod gaia weather tests: "<<failures<<"\n";return 2;}
 std::cout<<"DONE mod gaia weather tests\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL mod gaia weather tests: "<<e.what()<<"\n";return 1;}}
