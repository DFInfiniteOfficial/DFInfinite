// Hidden classic-look reference shots of an S18 location: streamed terrain + props (D3D9 reference path: RegionRenderer +
// GameWorld terrain copy) + the classic sky/clouds (mw_world drawSky transcription + CloudLayer) at a day preset.
// D3D9 only, never-shown popup window, no game launch. Usage: dfdx11_reference_shots [--out dir] [--shots file]
//  shots file lines: name ex gy ez tx ty tz [fovDeg]   (gy = eye height above ground; ty absolute) - appended to the built-in set.
#include "world_stream11.hpp"
#include "world_level_streamer.hpp"
#include "region_objects.hpp"
#include "original_geometry.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "world_transform.hpp"
#include "environment_driver.hpp"
#include "misc_integration.hpp"
#include "d3dx_runtime.hpp"
#include "mw_core.hpp"
#include "cloud_params.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "bitmap.hpp"
#include "bmp_texture.hpp"
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iostream>
#include <regex>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
using Mat=std::array<float,16>;
constexpr UINT W=1920,H=1080;
const std::filesystem::path dataRoot=df64path::data(),portRoot=df64path::port();
void checked(HRESULT s,const char* what){if(FAILED(s))throw std::runtime_error(std::string("reference shots: ")+what);}
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb,UINT w,UINT h){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(h)*(w*3+1));for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("png write");}

struct Session {
 render::EnvironmentClientDriver driver;render::EnvironmentState state;double now=-1;
 Session(const render::EnvironmentData& data,float zn,float zf):driver(data){state.requests().camera(driver.cameraGuid(),zn,zf);driver.cameraReady(true);}
 void dispatch(const std::vector<render::EnvRequest>& r){if(!r.empty())state.dispatch(r);}
 void advance(double t){if(now<0)for(double s:{0.0,0.1,0.2}){dispatch(driver.tick(s));now=s;}while(now+1.0<t){now+=1.0;dispatch(driver.tick(now));}if(t>now){now=t;dispatch(driver.tick(t));}}
 void fog(bool on){render::LinearFogRequest q;q.fogOn=on;q.camera=driver.cameraGuid();q.useCamera=true;dispatch({render::envRequest(render::envHeader(render::makeEnvGuid(0,13,210),0x20,false),q)});}
};

struct Ref {
 struct WindowOwner {HWND handle=nullptr;~WindowOwner(){if(handle)DestroyWindow(handle);}} owner;
 ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;render::ShaderSources sources;
 const stream11::Assets& assets;
 struct SkyAsset {bool ok=false;std::string why;GpuMesh gpu;std::vector<MeshSubsetRange> ranges;const ShaderDefinition* shader=nullptr;std::string textureName;GpuTexture texture;bool textureOk=false;};
 std::map<std::string,SkyAsset> skyAssets;std::map<std::string,std::unique_ptr<LegacyEffect>> skyEffects;std::unique_ptr<misc::CloudLayer> clouds;
 std::map<std::string,GpuMesh> terrainMeshes;std::map<uint32_t,GpuTexture> terrainTextures;std::map<std::string,std::unique_ptr<LegacyEffect>> terrainEffects;
 std::unique_ptr<RegionRenderer> props;RegionDrawStats stats;size_t skyDrawn=0;
 Ref(const stream11::Assets& a,const RegionRendererOptions& options):sources(loadOriginalShaderSources()),assets(a){
  owner.handle=CreateWindowExW(0,L"STATIC",L"DF64 hidden reference shots",WS_POPUP,0,0,W,H,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!owner.handle)throw std::runtime_error("window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=owner.handle;pp.BackBufferWidth=W;pp.BackBufferHeight=H;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,owner.handle,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"device");
  checked(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"target");checked(device->CreateDepthStencilSurface(W,H,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"depth");
  checked(device->CreateOffscreenPlainSurface(W,H,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"staging");checked(device->SetRenderTarget(0,target.Get()),"bind");checked(device->SetDepthStencilSurface(depth.Get()),"bind depth");
  checked(device->SetRenderState(D3DRS_ZENABLE,D3DZB_TRUE),"zenable");
  props=std::make_unique<RegionRenderer>(device.Get(),assets.bindings,assets.shaders,assets.catalog,options);}
 static std::string firstStringAfter(const std::string& t,size_t at){if(at==std::string::npos)return {};static const std::regex value(R"rx(<SFString Value="([^"]*)")rx");std::smatch m;const std::string rest=t.substr(at);return std::regex_search(rest,m,value)?m[1].str():std::string();}
 SkyAsset& skyAsset(const std::string& xmlName){
  auto it=skyAssets.find(xmlName);if(it!=skyAssets.end())return it->second;SkyAsset a;
  try{
   std::string rel=xmlName;for(auto& c:rel){if(c=='\\')c='/';c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
   const auto bytes=readAsset(dataRoot/L"xml"/std::filesystem::u8path(rel));const std::string t(bytes.begin(),bytes.end());
   const auto fileAt=t.find("<FileName>");const auto normalAt=fileAt==std::string::npos?std::string::npos:t.find("<Normal>",fileAt);
   const auto meshName=firstStringAfter(t,normalAt);if(meshName.empty())throw std::runtime_error("no FileName/Normal mesh");
   std::filesystem::path mesh(meshName);if(ResourceCatalog::normalizeName(mesh.extension().string())==".x")mesh.replace_extension(".sfm");
   const auto shaderName=firstStringAfter(t,t.find("<GlobalShader>"));a.shader=assets.shaders.find(shaderName);if(!a.shader)throw std::runtime_error("shader definition absent: "+shaderName);
   a.textureName=firstStringAfter(t,t.find("<Texture0>"));
   const auto source=readStaticMesh(readAsset(dataRoot/L"mesh"/mesh));a.gpu=uploadMesh(device.Get(),prepareMesh(source));for(size_t i=0;i<source.materials.size();++i)a.ranges.push_back(meshSubsetRange(source,i));
   if(!a.textureName.empty()){const auto* r=resolveDdsTexture(assets.catalog,a.textureName);if(!r)r=assets.catalog.byName("texture/"+ResourceCatalog::normalizeName(a.textureName));
    if(r){const auto tb=readAsset(dataRoot/r->name);const auto ext=ResourceCatalog::normalizeName(std::filesystem::path(r->name).extension().string());a.texture=uploadTexture(device.Get(),tb.size()>=2&&tb[0]=='B'&&tb[1]=='M'?readBmp24(tb):ext==".tga"?readTga(tb):readTexture(tb));a.textureOk=true;}}
   a.ok=true;
  }catch(const std::exception& e){a.why=e.what();std::cerr<<"sky asset "<<xmlName<<": "<<a.why<<"\n";}
  return skyAssets.emplace(xmlName,std::move(a)).first->second;}
 void drawSkyMesh(SkyAsset& a,const Mat& w,const std::array<float,3>& eye,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
  auto& owned=skyEffects[a.shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(device.Get(),sources,a.shader->effect(),LegacyCompiler::ExperimentalD3DX31);owned->technique(a.shader->defaultTechnique());}
  auto& e=*owned;e.environmentLighting(lighting);
  if(e.declares("REPWorldMatrix"))e.matrix("REPWorldMatrix",w);
  if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",viewProj);
  if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",view);
  if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",projection);
  if(e.declares("REPEyePos"))e.vector3("REPEyePos",eye);
  if(e.declares("REPWorldEyePos"))e.vector3("REPWorldEyePos",eye);
  if(e.declares("REPCamDirection"))e.vector3("REPCamDirection",{view[2],view[6],view[10]});
  if(e.declares("REPTimeParams"))e.vector("REPTimeParams",{static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))});
  if(e.declares("REPObjectWorldPosition"))e.vector3("REPObjectWorldPosition",{w[12],w[13],w[14]});
  if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",a.textureOk?a.texture.base():nullptr);
  checked(device->SetVertexDeclaration(a.gpu.declaration.Get()),"sky declaration");checked(device->SetStreamSource(0,a.gpu.vertices.Get(),0,a.gpu.stride),"sky vertices");checked(device->SetIndices(a.gpu.indices.Get()),"sky indices");
  for(const auto& r:a.ranges){UINT passes=0;checked(e.get()->Begin(&passes,0),"sky effect");
   for(UINT pass=0;pass<passes;++pass){checked(e.get()->BeginPass(pass),"sky pass");checked(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"sky draw");checked(e.get()->EndPass(),"sky end pass");}
   checked(e.get()->End(),"sky end effect");}
  if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",nullptr);}
 size_t drawSky(render::EnvironmentState& environment,const std::array<float,3>& eye,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
  const auto& order=environment.requests().registry().order();
  std::vector<const render::SkyObjectObject*> before,after;std::multimap<float,const render::PlanetObject*> planets;
  for(const auto& o:order){
   if(o->type==render::EnvObjectType::SkyObject){const auto* s=static_cast<const render::SkyObjectObject*>(o.get());auto& list=s->renderAfterPlanets?after:before;auto at=list.begin();while(at!=list.end()&&(*at)->logicalDistance>=s->logicalDistance)++at;list.insert(at,s);}
   else if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());planets.emplace(p->intensity,p);}
  }
  size_t drawn=0;
  const auto sky=[&](const render::SkyObjectObject* s){auto& a=skyAsset(s->xmlName);if(!a.ok)return;
   const Mat Wm=misc::multiply(misc::multiply(misc::Mat{s->scale[0],0,0,0,0,s->scale[1],0,0,0,0,s->scale[2],0,0,0,0,1},misc::rotationMatrix(s->rotation)),misc::translation(eye[0]+s->position[0],eye[1]+s->position[1],eye[2]+s->position[2]));
   drawSkyMesh(a,Wm,eye,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;};
  for(const auto* s:before)sky(s);
  for(const auto& [intensity,p]:planets){(void)intensity;if(!p->visible)continue;auto& a=skyAsset(p->xmlName);if(!a.ok)continue;
   const Mat Wm=misc::multiply(misc::multiply(misc::multiply(misc::rotationMatrix(p->localRotation),misc::translation(p->distance[0],p->distance[1],p->distance[2])),misc::rotationMatrix(p->planetRotation)),misc::translation(eye[0],eye[1],eye[2]));
   drawSkyMesh(a,Wm,eye,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;}
  for(const auto* s:after)sky(s);
  if(!clouds)clouds=std::make_unique<misc::CloudLayer>(misc::CloudAssets{device.Get(),dataRoot,&sources,&assets.shaders,&assets.catalog});
  drawn+=clouds->draw(environment.requests().registry(),lighting,eye,view,projection,totalTime,frameTime);
  return drawn;}
 static void applyFog(IDirect3DDevice9* d,const render::FogRenderState& fog){
  auto floatState=[&](D3DRENDERSTATETYPE state,float value,const char* what){DWORD bits;std::memcpy(&bits,&value,sizeof(bits));checked(d->SetRenderState(state,bits),what);};
  checked(d->SetRenderState(fog.vertexFog?D3DRS_FOGVERTEXMODE:D3DRS_FOGTABLEMODE,fog.mode),"fog mode");
  D3DCAPS9 caps{};checked(d->GetDeviceCaps(&caps),"fog caps");
  checked(d->SetRenderState(D3DRS_RANGEFOGENABLE,fog.rangeEnable((caps.RasterCaps&D3DPRASTERCAPS_FOGRANGE)!=0)?TRUE:FALSE),"range fog");
  floatState(D3DRS_FOGSTART,fog.start,"fog start");floatState(D3DRS_FOGEND,fog.end,"fog end");if(fog.method!=1)floatState(D3DRS_FOGDENSITY,fog.density,"fog density");
  checked(d->SetRenderState(D3DRS_FOGCOLOR,fog.packedColor),"fog color");checked(d->SetRenderState(D3DRS_FOGENABLE,fog.enable?TRUE:FALSE),"fog enable");}
 std::vector<uint8_t> render(render::EnvironmentState& env,double t,double dt,const stream11::Camera& camera,stream11::TerrainWorld& terrain,const std::vector<RegionPageView>& pages,bool withSky,render::EnvironmentLighting* outLighting){
  auto* d=device.Get();const auto& lighting=env.beginFrame(t);if(outLighting)*outLighting=lighting;
  D3DVIEWPORT9 viewport{0,0,W,H,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
  for(DWORD slot=0;slot<7;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"tex srgb");}
  checked(d->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"frame fog color");
  const bool fog=(lighting.present&render::env_present::fog)!=0;if(fog)applyFog(d,lighting.fogRender);else checked(d->SetRenderState(D3DRS_FOGENABLE,FALSE),"fog off");
  const D3DCOLOR clear=fog?static_cast<D3DCOLOR>(lighting.packedFogColor):0;
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clear,1,0),"clear");checked(d->BeginScene(),"begin scene");
  if(withSky)skyDrawn=drawSky(env,camera.eye,camera.view,camera.projection,camera.viewProjection,lighting,t,dt);
  const auto tf=terrain.frame(camera.viewProjection);
  for(const auto& name:tf.uploads)terrainMeshes[name]=uploadMesh(d,terrain.uploadData(name));
  for(const auto index:tf.visible){const auto& instance=terrain.instances()[index];const auto& gpu=terrainMeshes.at(instance.binding->mesh);const auto world=placementMatrix(instance.placement);
   checked(d->SetVertexDeclaration(gpu.declaration.Get()),"terrain declaration");checked(d->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"terrain vertices");checked(d->SetIndices(gpu.indices.Get()),"terrain indices");
   for(const auto& s:terrain.subsets(index)){auto& owned=terrainEffects[s.shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,s.shader->effect());owned->technique(s.shader->defaultTechnique());}auto& effect=*owned;
    effect.matrix("REPWorldMatrix",world);effect.matrix("REPViewProjectionMatrix",camera.viewProjection);effect.environmentLighting(lighting);
    for(size_t slot=0;slot<s.palette.size();++slot){auto tx=terrainTextures.find(s.palette[slot]);if(tx==terrainTextures.end())tx=terrainTextures.emplace(s.palette[slot],uploadTexture(d,terrain.paletteTexture(s.palette[slot]))).first;effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),tx->second.base());}
    UINT passes=0;checked(effect.get()->Begin(&passes,0),"terrain begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"terrain pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,s.range.firstVertex,s.range.vertexCount,s.range.firstFace*3,s.range.faceCount),"terrain draw");checked(effect.get()->EndPass(),"terrain end pass");}checked(effect.get()->End(),"terrain end");}}
  for(const auto& name:tf.evictions)terrainMeshes.erase(name);
  RegionCamera rc;rc.view=camera.view;rc.projection=camera.projection;rc.eye=camera.eye;props->camera(&rc);
  stats=props->drawStreamed(pages,camera.viewProjection,0,0,lighting);
  checked(d->EndScene(),"end scene");checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"readback map");
  std::vector<uint8_t> rgb(size_t(W)*H*3);for(size_t y=0;y<H;++y){const auto* row=static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch;for(size_t x=0;x<W;++x){auto* o=&rgb[(y*W+x)*3];o[0]=row[x*4+2];o[1]=row[x*4+1];o[2]=row[x*4];}}
  checked(staging->UnlockRect(),"readback unmap");return rgb;}
};
struct Shot {std::string name;std::array<float,3> eye{},target{};float fovDeg=55;bool noFogToo=false;double groundAtEye=0;std::string note;};
}
int main(int argc,char** argv){try{
 std::filesystem::path out=df64path::port()/L"reports\\unity_reference",extra;
 for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--out"&&i+1<argc)out=argv[++i];else if(a=="--shots"&&i+1<argc)extra=argv[++i];else throw std::runtime_error("unknown argument "+a);}
 std::filesystem::create_directories(out);
 const std::filesystem::path reports=df64path::port()/L"dx11_dev\\reports\\reference_shots";std::filesystem::create_directories(reports);
 mw::Log::get().open(reports/"mw.log");
 stream11::Assets assets;stream11::GapLog gaps(reports/"model_gaps.jsonl");
 stream11::TerrainWorld terrain(assets,gaps,3,1);
 RegionRendererOptions ro;ro.gapLog=reports/"runtime_gaps.jsonl";ro.tolerant=true;ro.gpuByteBudget=1024ull<<20;ro.retainWithinBudget=true;
 WorldLevelStreamer::Options so;so.eventLog=reports/"levels.jsonl";WorldLevelStreamer streamer(assets.root/L"level",so);LevelFrameClock clock;
 Ref ref(assets,ro);
 const auto data=render::readEnvironmentData(readAsset(portRoot/L"out/assets/environment_data.bin"));
 const float zn=.3f,zf=2000.f;const double tod=225;   // ejd.D: T=225 -> 14:30 day
 const std::array<float,3> C{2933,228,-1801};
 std::vector<Shot> shots;
 const auto G=[&](float x,float z){return terrain.groundAt(x,z);};
 {Shot s;s.name="s18_keep_A";float x=2813,z=-1921,g=G(x,z);float y=std::fabs(g-236)<3?g+1.7f:236;s.eye={x,y,z};s.target=C;s.groundAtEye=g;s.note=std::string("eye ")+(std::fabs(g-236)<3?"ground+1.7":"236 as given")+"; ground "+std::to_string(g);shots.push_back(s);}
 {Shot s;s.name="s18_keep_B";float x=C[0]-62,z=C[2]-62,g=G(x,z);s.eye={x,std::max(C[1]+50,g+25),z};s.target=C;s.groundAtEye=g;shots.push_back(s);}
 const char* dirs[8]={"N","NE","E","SE","S","SW","W","NW"};const float dx[8]={0,1,1,1,0,-1,-1,-1},dz[8]={1,1,0,-1,-1,-1,0,1};
 for(int i=0;i<8;++i){const float n=(dx[i]!=0&&dz[i]!=0)?.70710678f:1.f;float x=C[0]+dx[i]*n*70,z=C[2]+dz[i]*n*70,g=G(x,z);Shot s;s.name=std::string("s18_keep_ring_")+dirs[i];s.eye={x,g+1.8f,z};s.target={C[0],C[1]+8,C[2]};s.groundAtEye=g;shots.push_back(s);}
 for(int i=0;i<8;++i){const float n=(dx[i]!=0&&dz[i]!=0)?.70710678f:1.f;float x=C[0]+dx[i]*n*150,z=C[2]+dz[i]*n*150,g=G(x,z);Shot s;s.name=std::string("s18_keep_ringfar_")+dirs[i];s.eye={x,g+2.5f,z};s.target={C[0],C[1]+10,C[2]};s.groundAtEye=g;s.note="outer ring 150 m, outside the town footprint";shots.push_back(s);}
 {float x=2813-18,z=-1921-18,g=G(x,z);Shot s;s.name="s18_keep_A_alt";s.eye={x,g+1.7f,z};s.target=C;s.groundAtEye=g;s.note="A moved 25 m further SW (away from the keep) because A as given is hard against a wall";shots.push_back(s);}
 for(int i=0;i<8;i+=2){const float x=C[0]+dx[i]*87,z=C[2]+dz[i]*87,g=G(x,z);Shot s;s.name=std::string("s18_keep_high_")+dirs[i];s.eye={x,std::max(C[1]+50,g+30),z};s.target=C;s.groundAtEye=g;shots.push_back(s);}
 {Shot s;s.name="s18_keep_top";s.eye={C[0],C[1]+260,C[2]-1.f};s.target={C[0],C[1],C[2]};s.fovDeg=60;shots.push_back(s);}
 if(!extra.empty()){std::ifstream in(extra);std::string line;while(std::getline(in,line)){std::istringstream ls(line);Shot s;float ex,gy,ez;if(!(ls>>s.name>>ex>>gy>>ez>>s.target[0]>>s.target[1]>>s.target[2]))continue;float fov=55;if(ls>>fov)s.fovDeg=fov;const float g=G(ex,ez);s.eye={ex,g+gy,ez};s.groundAtEye=g;shots.push_back(s);}}
 std::ostringstream json;json<<"{\"renderer\":\"D3D9 reference (RegionRenderer + GameWorld terrain copy + mw_world sky/CloudLayer), hidden window, hardware\",\"resolution\":["<<W<<','<<H<<"],\"time_of_day_driver_seconds\":"<<tod<<",\"time_of_day_note\":\"human_test.xml timeline T=225 -> 14:30 day\",\"near\":"<<zn<<",\"far\":"<<zf<<",\"coords\":\"Darkfall world X,Y-up,Z metres\",\"keep_centre\":[2933,228,-1801],\"shots\":[";
 bool first=true;int serial=0;
 for(const auto& s:shots)for(int variant=0;variant<(s.noFogToo?2:1);++variant){
  const bool fog=variant==0;const std::string name=s.name+(fog?"":"_nofog");
  Session session(data,zn,zf);session.advance(tod);session.fog(fog);
  const std::array<float,3> observer=s.eye;streamer.settle(observer,clock,1.0/64);
  const auto pages=streamer.frame();std::vector<RegionPageView> views;std::vector<std::string> names;for(const auto& p:pages){views.push_back({p.page.get(),p.present,p.name});names.push_back(p.name);}
  const float aspect=float(W)/H;const float fov=s.fovDeg*3.14159265f/180.f;
  const auto camera=stream11::perspectiveCamera(s.eye,s.target,fov,zn,zf,aspect);
  render::EnvironmentLighting lighting;std::vector<uint8_t> rgb;
  for(int k=0;k<3;++k){session.advance(tod+(k+1)/60.0);rgb=ref.render(session.state,tod+(k+1)/60.0,1.0/60,camera,terrain,views,true,&lighting);}
  writePng(out/(name+".png"),rgb,W,H);
  std::cout<<name<<" eye "<<s.eye[0]<<' '<<s.eye[1]<<' '<<s.eye[2]<<" ground "<<s.groundAtEye<<" pages "<<pages.size()<<" props "<<ref.stats.instances<<"/"<<ref.stats.subsets<<" sky "<<ref.skyDrawn<<" fog "<<((lighting.present&render::env_present::fog)?1:0)<<"\n";
  if(!first)json<<',';first=false;++serial;
  json<<"{\"name\":\""<<name<<"\",\"file\":\""<<name<<".png\",\"eye\":["<<s.eye[0]<<','<<s.eye[1]<<','<<s.eye[2]<<"],\"target\":["<<s.target[0]<<','<<s.target[1]<<','<<s.target[2]<<"],\"fov_vertical_deg\":"<<s.fovDeg<<",\"aspect\":"<<aspect<<",\"ground_at_eye\":"<<s.groundAtEye<<",\"fog_object\":"<<(fog?"true":"false")<<",\"sky_draws\":"<<ref.skyDrawn<<",\"note\":"<<jsonString(s.note)<<",\"pages\":[";
  for(size_t i=0;i<names.size();++i)json<<(i?",":"")<<jsonString(names[i]);
  json<<"],\"prop_instances_drawn\":"<<ref.stats.instances<<",\"prop_subsets\":"<<ref.stats.subsets<<",\"unsupported_subsets\":"<<ref.stats.unsupportedSubsets<<",\"missing_textures\":"<<ref.stats.missingTextures<<"}";
 }
 json<<"],\"approximations\":[\"actors/players/NPCs absent (static world only)\",\"no post-process / HDR / bloom pass (plain world frame)\",\"fov 55 deg vertical is an assumption (client default not read)\",\"objects with unsupported effects are skipped (see unsupported_subsets)\"]}\n";
 {std::ofstream o(out/"camera.json");o<<json.str();}
 std::cout<<"DONE "<<serial<<" images\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL reference shots: "<<e.what()<<'\n';return 1;}}
