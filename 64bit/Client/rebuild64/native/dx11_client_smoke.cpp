// Hidden smoke of the real-client DX11 backend (INTEGRATION_SLICE2_3.md). Drives the SAME code SFMiddleWare uses
// (createRenderBackend(DX11) -> DX11Backend + DX11WorldRenderer + ui11 + post11) on a never-shown window: the loading
// (no-camera) overlay frame, then streamed world frames at S18 (WorldLevelStreamer pages, real terrain/props/water).
// Captures through readBack() (the FrameProbe path) into reports/integration/dx11_smoke/*.png. No game, no network.
#include "middleware/world_renderer.hpp"
#include "middleware/mw_core.hpp"
#include "region_objects.hpp"
#include "scene_environment.hpp"
#include "shader_definitions.hpp"
#include "terrain_materials.hpp"
#include "resource_catalog.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "world_level_streamer.hpp"
#include "world_stream11.hpp"
#include "ui2d_backend.hpp"
#include "actor_definitions.hpp"
#include "actor_spawn.hpp"
#include "visual_integration.hpp"
#include "legacy_tracer_requests.hpp"
#include "middleware/world_renderer_d3d9.hpp"
#include "animation_templates.hpp"
#include "resource_assemble_spawn.hpp"
#include "particle_forward_core.hpp"
#include "projected_light.hpp"
#include "spherical_light.hpp"
#include "environment_registry.hpp"
#include "mod_grass.hpp"
#include "level.hpp"
#include <chrono>
#include <cstring>
#include <iostream>
#include <map>
using namespace df64;using namespace df64::mw;
namespace {
std::wstring gTag;   // --tag suffix (also for the facing line-up images)
void writePng(const std::filesystem::path& path,uint32_t w,uint32_t h,const std::vector<uint8_t>& bgra){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(h)*(w*3+1));for(size_t y=0;y<h;++y){raw.push_back(0);for(size_t x=0;x<w;++x){const auto* p=&bgra[(y*w+x)*4];raw.push_back(p[2]);raw.push_back(p[1]);raw.push_back(p[0]);}}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("png write");}
// The smoke has no server environment registry (no planets): give the frame snapshot a fixed afternoon sun so the
// lighting and the enhanced shadow pass have a light (mod_shadow_tests values). Smoke-only; classic and enhanced alike.
void smokeSun(const render::EnvironmentLighting* lighting){auto& l=const_cast<render::EnvironmentLighting&>(*lighting);const float e=.75f,a=.9f;
 l.ambient={.42f,.43f,.47f,1};l.planetaryColor={.80f,.74f,.62f,1};l.planetaryLightDir[0]={-std::cos(e)*std::sin(a),-std::sin(e),-std::cos(e)*std::cos(a)};l.present|=render::env_present::planets;l.planetCount=std::max(l.planetCount,1u);}
uint64_t nonblack(const std::vector<uint8_t>& p){uint64_t n=0;for(size_t i=0;i+3<p.size();i+=4)n+=(p[i]|p[i+1]|p[i+2])!=0;return n;}
// D3D9 back buffer -> BGRA (X8R8G8B8 = B,G,R,X in memory).
bool readD3D9(IDirect3DDevice9* device,uint32_t w,uint32_t h,std::vector<uint8_t>& out){
 ComPtr<IDirect3DSurface9> back,sys;if(FAILED(device->GetBackBuffer(0,0,D3DBACKBUFFER_TYPE_MONO,&back)))return false;
 if(FAILED(device->CreateOffscreenPlainSurface(w,h,D3DFMT_X8R8G8B8,D3DPOOL_SYSTEMMEM,&sys,nullptr))||FAILED(device->GetRenderTargetData(back.Get(),sys.Get())))return false;
 D3DLOCKED_RECT r{};if(FAILED(sys->LockRect(&r,nullptr,D3DLOCK_READONLY)))return false;out.resize(size_t(w)*h*4);
 for(uint32_t y=0;y<h;++y){std::memcpy(out.data()+size_t(y)*w*4,static_cast<const uint8_t*>(r.pBits)+size_t(y)*r.Pitch,size_t(w)*4);for(uint32_t x=0;x<w;++x)out[(size_t(y)*w+x)*4+3]=255;}
 sys->UnlockRect();return true;}
// Facing line-up: the same actors/pose/matrices through the DX11 renderer and the D3D9 VisualRenderer.
void facingLineup(RenderBackend& dx11Backend,const std::filesystem::path& root,const std::filesystem::path& reports,const WorldBindings& bindings,const ShaderDefinitions& shaders,const ResourceCatalog& catalog,
                  const WorldRenderData& data,const RegionRendererOptions& ro,stream11::TerrainWorld& ground,float ex,float ez,uint32_t W,uint32_t H){
 const auto port=portRoot();ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);
 std::map<uint64_t,ActorPlacement> places;AnimationTemplates templates(readAsset(port/L"out/assets/animation_templates.bin"));
 visual::VisualSystem visuals(actors,spawner,definitions,shaders,catalog,bindings,visual::VisualSystem::Host{});
 visuals.host(visual::VisualSystem::Host{{},[&](uint64_t g,ActorPlacement& p){const auto f=places.find(g);if(f==places.end())return false;p=f->second;return true;},[](uint64_t){return true;},{},{},{}});
 const std::vector<std::string> keys{"xml/animations/goblin_fighter.xml","xml/animations/akathar.xml","xml/animations/ork_m.xml","xml/animations/mahirim_m.xml"};
 const float gx=ex+60,gz=ez;const float base=ground.groundAt(gx,gz);std::vector<WorldActor> placed;
 for(size_t i=0;i<keys.size();++i){const uint64_t guid=0x90001+i;bool spawned=false;std::string why;
  for(const auto& [name,tpl]:templates.all())if(ResourceAssembleSpawnService::catalogKey(tpl.worldMesh)==keys[i]){try{const auto clip=templates.initial(name,AnimationTemplates::defaultStateId).clip;spawner.spawn(spawner.locateClip(guid,keys[i],clip));spawned=true;std::cout<<"facing: "<<keys[i]<<" template "<<name<<" clip "<<clip<<"\n";}catch(const std::exception& e){why=e.what();}break;}
  if(!spawned){try{spawner.spawn(spawner.firstClip(guid,keys[i]));spawned=true;}catch(const std::exception& e){why=e.what();}}
  if(!spawned){std::cout<<"facing: "<<keys[i]<<" spawn failed: "<<why<<"\n";continue;}visuals.track(guid,keys[i]);
  ActorPlacement p;p.position={gx-4.5f+3.f*float(i),base,gz};p.rotation={0,0,0,1};places[guid]=p;placed.push_back({guid,keys[i],p,nullptr});}
 const std::array<float,3> eye{gx,base+1.7f,gz-7.f},target{gx,base+1.0f,gz};
 const auto cam=stream11::perspectiveCamera(eye,target,.785398f,.1f,500,float(W)/float(H));
 // Hidden D3D9 device (second never-shown window) + the D3D9 VisualRenderer.
 WNDCLASSW wc{};wc.lpfnWndProc=DefWindowProcW;wc.hInstance=GetModuleHandleW(nullptr);wc.lpszClassName=L"DF64Dx11SmokeD3D9";RegisterClassW(&wc);
 HWND window9=CreateWindowExW(0,wc.lpszClassName,L"DF64 hidden d3d9 reference",WS_OVERLAPPEDWINDOW,0,0,int(W),int(H),nullptr,nullptr,wc.hInstance,nullptr);
 auto backend9=createRenderBackend(RenderBackendKind::D3D9,RenderBackendCreateInfo{window9,W,H,false,-1,1});auto* device9=backend9->d3d9()->device;
 visual::VisualRenderer renderer9(device9,visuals,catalog);
 auto renderer=dx11Backend.createWorldRenderer(data,ro);render::EnvironmentState env11,env9;
 // yaw 0 (identity) and yaw 180 about +Y: the second set must show the opposite side of every actor on both APIs.
 for(int pass=0;pass<2;++pass){const float s=pass?1.f:0.f,c=pass?0.f:1.f;
  for(auto& w:placed){w.placement.rotation={0,s,0,c};places[w.handle].rotation=w.placement.rotation;}
  for(int frame=1;frame<=3;++frame){const double t=frame/30.0;for(const auto& w:placed){visuals.advanceActor(w.handle,t,1/30.0,true);}visuals.tick(t);
   RegionCamera rc;rc.view=cam.view;rc.projection=cam.projection;rc.eye=cam.eye;renderer->propCamera(&rc);
   const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&env11,eye,cam.view,cam.projection,t,1/30.0});
   dx11Backend.beginWorldFrame(*lighting);
   WorldRenderer::ActorPass ap;ap.actors=&actors;ap.visuals=&visuals;ap.placed=&placed;ap.viewProj=cam.viewProjection;ap.view=cam.view;ap.projection=cam.projection;ap.time=float(t);ap.delta=1/30.f;ap.lighting=lighting;
   const auto as=renderer->drawActors(ap);dx11Backend.runPostStage(PostFrame{.1f,500,t,1/30.0,lighting});dx11Backend.endScene("facing");
   uint32_t w=0,h=0;std::vector<uint8_t> px;bool chain=false;if(!dx11Backend.readBack(w,h,px,chain))throw std::runtime_error("readBack");(void)dx11Backend.present();
   const auto& lighting9=env9.beginFrame(t);backend9->beginWorldFrame(lighting9);
   const auto a9=renderer9.draw(actors,placed,cam.viewProjection,float(t),1/30.f,lighting9,&cam.view,&cam.projection);backend9->endScene("facing d3d9");
   std::vector<uint8_t> px9;const bool ok9=readD3D9(device9,W,H,px9);
   if(frame==3){writePng(reports/(std::wstring(pass?L"facing_dx11_yaw180":L"facing_dx11_yaw0")+gTag+L".png"),w,h,px);if(ok9)writePng(reports/(std::wstring(pass?L"facing_d3d9_yaw180":L"facing_d3d9_yaw0")+gTag+L".png"),W,H,px9);
    std::cout<<"facing yaw "<<(pass?180:0)<<": dx11 drawn "<<as.drawn<<" subsets "<<as.subsets<<" unsupported "<<as.unsupported;for(const auto& [why,n]:as.reasons)std::cout<<" ["<<why<<" x"<<n<<"]";
    std::cout<<" | d3d9 drawn "<<a9.drawn<<" subsets "<<a9.subsets<<" unsupported "<<a9.unsupported<<" readback "<<ok9<<"\n";}}}
 renderer.reset();DestroyWindow(window9);}
}
int main(int argc,char** argv){try{
 // --enhanced: the DF64_ENHANCED=1 set (shadows, water, image, props; sky stays classic); images get the _enhanced suffix.
 // --tag NAME: every output file gets an extra _NAME suffix (parallel runs keep their own images/logs).
 bool enhanced=false,d3d9Perf=false;std::wstring tag;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--enhanced")enhanced=true;else if(a=="--d3d9-perf")d3d9Perf=true;else if(a=="--tag"&&i+1<argc){const std::string t=argv[++i];tag=L"_"+std::wstring(t.begin(),t.end());}}
 const std::wstring sfx=(enhanced?std::wstring(L"_enhanced"):std::wstring())+tag;gTag=tag;
 const auto port=portRoot(),root=dataRoot(),reports=port/L"reports/integration/dx11_smoke";std::filesystem::create_directories(reports);
 Log::get().open(reports/(L"dx11_smoke_mw"+sfx+L".log"));
 constexpr uint32_t W=1280,H=720;
 WNDCLASSW wc{};wc.lpfnWndProc=DefWindowProcW;wc.hInstance=GetModuleHandleW(nullptr);wc.lpszClassName=L"DF64Dx11Smoke";RegisterClassW(&wc);
 HWND window=CreateWindowExW(0,wc.lpszClassName,L"DF64 hidden dx11 smoke",WS_OVERLAPPEDWINDOW,0,0,W,H,nullptr,nullptr,wc.hInstance,nullptr);   // never shown
 if(!window)throw std::runtime_error("window");
 wchar_t anisoText[8]{};const DWORD anisoLength=GetEnvironmentVariableW(L"DF64_ANISO",anisoText,8);const uint32_t anisoLevel=anisoLength&&anisoLength<8?static_cast<uint32_t>(_wtoi(anisoText)):16u;
 EnhancedSettings enh;if(enhanced){enh.shadows=enh.water=enh.image=enh.props=enh.terrain=enh.grass=enh.treeModels=enh.materials=true;enh.sky=false;enh.source="smoke --enhanced (= DF64_ENHANCED=1, sky classic)";}
 // PERF P5: DF64_VIEW_DISTANCE=<scale> also applies here: the dense-view timing camera uses far 380 m x scale (the live far
 // plane) instead of the fixture's 500 m, and the renderer scales its object-clipping reach. DF64_FOG=0 turns fog off.
 float viewScale=0;{wchar_t b[16]{};const DWORD n=GetEnvironmentVariableW(L"DF64_VIEW_DISTANCE",b,16);if(n&&n<16)viewScale=static_cast<float>(_wtof(b));}
 if(viewScale>0)enh.viewDistance=viewScale;{wchar_t b[4]{};const DWORD n=GetEnvironmentVariableW(L"DF64_FOG",b,4);if(n&&n<4&&b[0]==L'0')enh.fog=false;}{wchar_t b[4]{};const DWORD n=GetEnvironmentVariableW(L"DF64_GAIA_SKY",b,4);if(n&&n<4&&b[0]==L'1')enh.gaiaSky=true;}{wchar_t b[4]{};const DWORD n=GetEnvironmentVariableW(L"DF64_GAIA_WEATHER",b,4);if(n&&n<4&&b[0]==L'1')enh.gaiaWeather=true;}
 auto backend=createRenderBackend(RenderBackendKind::DX11,RenderBackendCreateInfo{window,W,H,false,-1,anisoLevel,enh});
 WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
 TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 const auto sources=loadOriginalShaderSources();const WorldRenderData data{root,&bindings,&shaders,&materials,&catalog,&sources};
 std::cout<<"post: "<<backend->createPostStage(data,PostProcessSettings{})<<"\n";
 RegionRendererOptions ro;ro.gapLog=reports/(L"smoke_unsupported"+tag+L".jsonl");ro.tolerant=true;ro.gpuByteBudget=512ull<<20;ro.retainWithinBudget=true;
 auto renderer=backend->createWorldRenderer(data,ro);
 std::cout<<"pending: "<<backend->pendingSubsystems()<<"\n";
 auto ui=backend->createUiBackend(root/L"texture");if(!ui)throw std::runtime_error("no ui11 backend");
 uint32_t w=0,h=0;std::vector<uint8_t> px;bool chain=false;
 // 1. Loading frame (no camera): black clear + the 2D pass, as GameWorld::overlayFrame.
 backend->beginOverlayFrame();if(ui->ready()){ui->begin();ui->end();ui->finish();}backend->endScene("overlay");
 if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");writePng(reports/(L"loading_frame"+sfx+L".png"),w,h,px);
 std::cout<<"loading frame "<<w<<"x"<<h<<" nonblack "<<nonblack(px)<<" swapchain "<<chain<<" present "<<int(backend->present())<<"\n";
 // 2. World at S18 (the world-stream-smoke focus), streamed pages settled.
 stream11::Assets assets;stream11::GapLog focusGaps(reports/(L"focus_gaps"+tag+L".jsonl"));stream11::TerrainWorld focusTerrain(assets,focusGaps,3,1);
 const stream11::TerrainInstance* focus=nullptr;for(const auto& t:focusTerrain.instances())if(t.level=="s18.lvl"){focus=&t;break;}if(!focus)throw std::runtime_error("S18 terrain absent");
 const float cx=focus->placement.position[0]+(focus->box[0]+focus->box[3])*.5f,cz=focus->placement.position[2]+(focus->box[2]+focus->box[5])*.5f;
 WorldLevelStreamer::Options so;so.eventLog=reports/(L"levels"+tag+L".jsonl");WorldLevelStreamer streamer(root/L"level",so);LevelFrameClock clock;
 const std::array<float,3> observer{cx,0,cz};streamer.settle(observer,clock,1.0/64);
 const float ex=cx-300,ez=cz;const std::array<float,3> eye{ex,focusTerrain.groundAt(ex,ez)+30.f,ez},target{ex+100,eye[1]-15,ez};
 const auto camera=stream11::perspectiveCamera(eye,target,.785398f,1,500,float(W)/float(H));
 render::EnvironmentState environment;std::vector<WorldTerrainInstance> unused;
 RegionCamera rc;rc.view=camera.view;rc.projection=camera.projection;rc.eye=camera.eye;
 for(int frame=1;frame<=3;++frame){
  renderer->propCamera(&rc);const double t=frame/60.0;
  const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,eye,camera.view,camera.projection,t,1/60.0});
  smokeSun(lighting);backend->beginWorldFrame(*lighting);const auto sky=renderer->drawSky();
  std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
  renderer->prepareFrame(WorldRenderer::FramePrepare{&views,camera.viewProjection,static_cast<float>(t),1/60.f,lighting,nullptr});
  const auto tp=renderer->drawTerrain(unused,camera.viewProjection,*lighting,static_cast<uint64_t>(frame));
  const auto ps=renderer->drawProps(views,camera.viewProjection,static_cast<float>(t),1/60.f,*lighting);
  backend->runPostStage(PostFrame{1,500,t,1/60.0,lighting});
  if(ui->ready()){ui->begin();ui->end();ui->finish();}backend->endScene("world");
  if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");
  if(frame==3)writePng(reports/(L"world_s18"+sfx+L".png"),w,h,px);
  const auto st=backend->present();
  std::cout<<"frame "<<frame<<": sky "<<sky<<" terrain drawn "<<tp.drawn<<" culled "<<tp.culled<<" pages "<<views.size()<<" props "<<ps.instances<<" subsets "<<ps.subsets<<" unsupported "<<ps.unsupportedSubsets<<" nonblack "<<nonblack(px)<<" present "<<int(st)<<"\n";
 }
 // 2a. CPU submission timing (warm caches, same camera): environment + sky + prepare + terrain + props, 120 frames, no readback.
 {using clk=std::chrono::steady_clock;double world=0,terrainMs=0,propsMs=0,full=0;constexpr int N=120;(void)renderer->perfReport(true);
  for(int frame=0;frame<N;++frame){renderer->propCamera(&rc);const double t=(4+frame)/60.0;
   const auto t0=clk::now();const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,eye,camera.view,camera.projection,t,1/60.0});
   smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
   std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
   renderer->prepareFrame(WorldRenderer::FramePrepare{&views,camera.viewProjection,static_cast<float>(t),1/60.f,lighting,nullptr});
   const auto t1=clk::now();renderer->drawTerrain(unused,camera.viewProjection,*lighting,static_cast<uint64_t>(4+frame));const auto t2=clk::now();
   renderer->drawProps(views,camera.viewProjection,static_cast<float>(t),1/60.f,*lighting);const auto t3=clk::now();
   backend->runPostStage(PostFrame{1,500,t,1/60.0,lighting});backend->endScene("world timing");(void)backend->present();
   world+=std::chrono::duration<double,std::milli>(t3-t0).count();terrainMs+=std::chrono::duration<double,std::milli>(t2-t1).count();propsMs+=std::chrono::duration<double,std::milli>(t3-t2).count();full+=std::chrono::duration<double,std::milli>(clk::now()-t0).count();}
  std::cout<<"perf: world cpu avg "<<world/N<<" ms/frame (terrain "<<terrainMs/N<<" ms, props "<<propsMs/N<<" ms) over "<<N<<" frames\n";
  std::cout<<"perf frame s18: "<<full/N<<" ms/frame = "<<1000.0/(full/N)<<" fps (environment..present)\n";
  std::cout<<"perf breakdown s18: "<<renderer->perfReport(true)<<"\n";}
 // 2b. Ground close-up (MOD_GRASS shows here with --enhanced; classic = the same view without grass). Grass cells fill
 //     lazily nearest-first (4 per frame), so 45 frames are drawn before the capture.
 // The view is aimed with the mod_grass fixture rule (densest S18 grass cell, eye 1.8 m, 14 m away): placement is
 // deterministic static data, so classic and enhanced runs get the same camera.
 std::array<float,3> meadow{ex+40,0,ez+10};
 {stream11::GapLog probeGaps(reports/(L"grass_probe_gaps"+tag+L".jsonl"));stream11::TerrainWorld probe(assets,probeGaps,3,1);const auto pf=probe.frame(camera.viewProjection);
  const auto table=mod::grass::buildMaterialTable(assets.materials,nullptr);size_t best=0;
  for(const auto& name:pf.uploads)for(size_t i=0;i<probe.instances().size();++i){const auto& inst=probe.instances()[i];if(inst.binding->mesh!=name||inst.level!="s18.lvl")continue;
   mod::grass::TileInput ti;ti.mesh=&probe.uploadData(name);ti.origin={inst.placement.position[0],inst.placement.position[1],inst.placement.position[2]};
   for(const auto& s:probe.subsets(i))ti.subsets.push_back({s.palette,s.range.firstFace,s.range.faceCount});
   const auto fp=mod::grass::levelFootprints(readLevel(readAsset(assets.root/L"level"/inst.level)),assets.bindings,assets.shaders,assets.bounds);
   const auto placed=mod::grass::TileSource(ti,table,fp).placeAll(1);
   for(const auto& c:placed.cells)if(c.count>best){best=c.count;double sx=0,sz=0;for(uint32_t k=c.first;k<c.first+c.count;++k){sx+=placed.instances[k].x;sz+=placed.instances[k].z;}meadow={float(sx/c.count),0,float(sz/c.count)};}}
  std::cout<<"grass probe: densest S18 cell "<<best<<" instances at "<<meadow[0]<<","<<meadow[2]<<"\n";}
 {const float gx=meadow[0]-10,gz=meadow[2]-10;const float g=focusTerrain.groundAt(gx,gz);const std::array<float,3> geye{gx,g+1.8f,gz},gtarget{meadow[0]+6,focusTerrain.groundAt(meadow[0],meadow[2])+.3f,meadow[2]+6};
  const auto gc=stream11::perspectiveCamera(geye,gtarget,.785398f,.1f,viewScale>0?380.f*viewScale:500.f,float(W)/float(H));RegionCamera grc;grc.view=gc.view;grc.projection=gc.projection;grc.eye=gc.eye;
  for(int frame=0;frame<45;++frame){renderer->propCamera(&grc);const double t=2+frame/60.0;
   const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,geye,gc.view,gc.projection,t,1/60.0});
   smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
   std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
   renderer->prepareFrame(WorldRenderer::FramePrepare{&views,gc.viewProjection,static_cast<float>(t),1/60.f,lighting,nullptr});
   const auto tp=renderer->drawTerrain(unused,gc.viewProjection,*lighting,static_cast<uint64_t>(200+frame));const auto ps=renderer->drawProps(views,gc.viewProjection,static_cast<float>(t),1/60.f,*lighting);
   backend->runPostStage(PostFrame{.1f,500,t,1/60.0,lighting});backend->endScene("ground");
   if(frame==44){if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");writePng(reports/(L"ground_s18"+sfx+L".png"),w,h,px);
    std::cout<<"ground close-up: terrain drawn "<<tp.drawn<<" props "<<ps.instances<<" nonblack "<<nonblack(px)<<"\n";}
   (void)backend->present();}
  // 2c. PERF P5 dense-view timing (the ground close-up, ~1,800 props in view): 120 frames, no readback.
  {using clk=std::chrono::steady_clock;double world=0,full=0,propsMs=0;constexpr int N=120;(void)renderer->perfReport(true);
   for(int frame=0;frame<N;++frame){renderer->propCamera(&grc);const double t=3+frame/60.0;const auto t0=clk::now();
    const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,geye,gc.view,gc.projection,t,1/60.0});
    smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
    std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
    renderer->prepareFrame(WorldRenderer::FramePrepare{&views,gc.viewProjection,static_cast<float>(t),1/60.f,lighting,nullptr});
    renderer->drawTerrain(unused,gc.viewProjection,*lighting,static_cast<uint64_t>(300+frame));const auto t2=clk::now();renderer->drawProps(views,gc.viewProjection,static_cast<float>(t),1/60.f,*lighting);const auto t3=clk::now();
    backend->runPostStage(PostFrame{.1f,500,t,1/60.0,lighting});backend->endScene("ground timing");(void)backend->present();
    world+=std::chrono::duration<double,std::milli>(t3-t0).count();propsMs+=std::chrono::duration<double,std::milli>(t3-t2).count();full+=std::chrono::duration<double,std::milli>(clk::now()-t0).count();}
   std::cout<<"perf dense: world cpu avg "<<world/N<<" ms/frame (props "<<propsMs/N<<" ms); full "<<full/N<<" ms/frame = "<<1000.0/(full/N)<<" fps\n";
   std::cout<<"perf breakdown dense: "<<renderer->perfReport(true)<<"\n";}
  // 2d. --d3d9-perf: the D3D9 world renderer (RegionRenderer) on a hidden D3D9 device, same pages and cameras: props only
  //     (beginWorldFrame + drawProps + present), 120 timed frames per view; last frame saved as region_d3d9_<view>.png.
  //     DF64_D3D9_LEGACY_SUBMIT=1 / DF64_OBJECT_CLIPPING=0 select the previous paths (read once per process).
  if(d3d9Perf){WNDCLASSW wc9{};wc9.lpfnWndProc=DefWindowProcW;wc9.hInstance=GetModuleHandleW(nullptr);wc9.lpszClassName=L"DF64Dx11SmokeD3D9Perf";RegisterClassW(&wc9);
   HWND window9=CreateWindowExW(0,wc9.lpszClassName,L"DF64 hidden d3d9 perf",WS_OVERLAPPEDWINDOW,0,0,int(W),int(H),nullptr,nullptr,wc9.hInstance,nullptr);
   {auto backend9=createRenderBackend(RenderBackendKind::D3D9,RenderBackendCreateInfo{window9,W,H,false,-1,anisoLevel});auto* device9=backend9->d3d9()->device;
    auto renderer9=backend9->createWorldRenderer(data,ro);render::EnvironmentState env9;
    const auto run=[&](const char* name,const stream11::Camera& cam){RegionCamera c9;c9.view=cam.view;c9.projection=cam.projection;c9.eye=cam.eye;using clk=std::chrono::steady_clock;double ms=0,full=0;size_t instances=0,subsets=0;constexpr int N=120;
     for(int frame=0;frame<N+5;++frame){const double t=5+frame/60.0;renderer9->propCamera(&c9);const auto& l9=env9.beginFrame(t);smokeSun(&l9);const auto t0=clk::now();backend9->beginWorldFrame(l9);
      std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
      const auto t1=clk::now();const auto ps=renderer9->drawProps(views,cam.viewProjection,static_cast<float>(t),1/60.f,l9);const auto t2=clk::now();backend9->endScene("d3d9 perf");
      if(frame==N+4){std::vector<uint8_t> px9;if(readD3D9(device9,W,H,px9))writePng(reports/(L"region_d3d9_"+std::wstring(name,name+std::strlen(name))+gTag+L".png"),W,H,px9);}
      (void)backend9->present();if(frame>=5){ms+=std::chrono::duration<double,std::milli>(t2-t1).count();full+=std::chrono::duration<double,std::milli>(clk::now()-t0).count();instances=ps.instances;subsets=ps.subsets;}}
     std::cout<<"perf d3d9 "<<name<<": props "<<ms/N<<" ms/frame, frame "<<full/N<<" ms = "<<1000.0/(full/N)<<" fps, instances "<<instances<<" subsets "<<subsets<<"\n";};
    run("s18",camera);run("dense",gc);}
   DestroyWindow(window9);}}
 // 3. Actor pass (slice 4): one goblin_fighter through the real ActorSpawner + VisualSystem, camera at head height.
 {ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);
  visual::VisualSystem visuals(actors,spawner,definitions,shaders,catalog,bindings,visual::VisualSystem::Host{});
  const std::string key="xml/animations/goblin_fighter.xml";const uint64_t guid=0x80001;
  spawner.spawn(spawner.firstClip(guid,key));visuals.track(guid,key);
  const float gx=ex+60,gz=ez;ActorPlacement place;place.position={gx,focusTerrain.groundAt(gx,gz),gz};place.rotation={0,0.7071068f,0,0.7071068f};
  visuals.host(visual::VisualSystem::Host{{},[&](uint64_t,ActorPlacement& p){p=place;return true;},[](uint64_t){return true;},{},{},{}});
  const std::array<float,3> aeye{gx-4.f,place.position[1]+1.6f,gz+.5f},atarget{gx,place.position[1]+.9f,gz};
  const auto ac=stream11::perspectiveCamera(aeye,atarget,.785398f,.1f,500,float(W)/float(H));RegionCamera arc;arc.view=ac.view;arc.projection=ac.projection;arc.eye=ac.eye;
  std::vector<WorldActor> placed{{guid,key,place,nullptr}};
  for(int frame=4;frame<=6;++frame){const double t=frame/60.0;visuals.advanceActor(guid,t,1/60.0,true);visuals.tick(t);renderer->propCamera(&arc);
   const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,aeye,ac.view,ac.projection,t,1/60.0});
   smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
   WorldRenderer::ActorPass pass;pass.actors=&actors;pass.visuals=&visuals;pass.placed=&placed;pass.viewProj=ac.viewProjection;pass.view=ac.view;pass.projection=ac.projection;pass.time=static_cast<float>(t);pass.delta=1/60.f;pass.lighting=lighting;
   std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
   renderer->prepareFrame(WorldRenderer::FramePrepare{&views,ac.viewProjection,static_cast<float>(t),1/60.f,lighting,&pass});
   renderer->drawTerrain(unused,ac.viewProjection,*lighting,static_cast<uint64_t>(frame));renderer->drawProps(views,ac.viewProjection,static_cast<float>(t),1/60.f,*lighting);
   const auto as=renderer->drawActors(pass);
   tracers::System tracerSystem(tracers::System::Host{});const auto tr=renderer->drawTracers(tracerSystem,static_cast<uint64_t>(frame),t,{0,0,0,1},ac.viewProjection,*lighting,{});
   backend->runPostStage(PostFrame{.1f,500,t,1/60.0,lighting});backend->endScene("actor");
   if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");if(frame==6)writePng(reports/(L"actor_goblin"+sfx+L".png"),w,h,px);(void)backend->present();
   std::cout<<"actor frame "<<frame<<": drawn "<<as.drawn<<" subsets "<<as.subsets<<" unsupported "<<as.unsupported;for(const auto& [why,n]:as.reasons)std::cout<<" ["<<why<<" x"<<n<<"]";std::cout<<" tracers "<<tr.first<<"\n";}
  // 3b. Effects (DX11 ports of particles / projected splats / spherical lights) next to the same goblin, same camera:
  //     fx_particles (one fire-spell-like quad emitter + explosion sprite at the goblin's hand), fx_blood (squirt_ball_05
  //     splat on visible terrain beside it), fx_sphere (outer palette light between camera and goblin + inner glow). The emitter / light
  //     values are smoke stand-ins (no server spell definition here), driven through the real WorldRenderer calls.
  {particles::ForwardHost host;auto seed=std::make_shared<uint32_t>(7u);
   host.random=[seed](float lo,float hi){*seed=*seed*214013u+2531011u;return lo+(hi-lo)*float((*seed>>16)&32767u)/32767.f;};
   host.random15=[seed]{*seed=*seed*214013u+2531011u;return (*seed>>16)&32767u;};
   const float ground=place.position[1];
   // Own camera: the section-3 eye (gx-4, goblin ground+1.6) is ~0.9 m UNDER this slope (terrain rises toward -x),
   // which hides the ground around the goblin. Lift the eye above the terrain under it.
   const std::array<float,3> feye{gx-4.f,std::max(ground+1.6f,focusTerrain.groundAt(gx-4.f,gz+.5f)+1.7f),gz+.5f},ftarget{gx,ground+.8f,gz};
   const auto fc=stream11::perspectiveCamera(feye,ftarget,.785398f,.1f,500,float(W)/float(H));RegionCamera frc;frc.view=fc.view;frc.projection=fc.projection;frc.eye=fc.eye;
   for(int kind=0;kind<3;++kind){
    particles::ParticleSystem system;lights::ProjectedLights blood;lights::Spheres spheres;render::LightPalette palette;
    palette.color0={.7f,.45f,.25f,1};palette.color1={.3f,.5f,1,1};palette.lerpColorStart={.2f,.2f,.2f,1};palette.lerpColorEnd={1,1,1,1};palette.lerpFrequency=.7f;palette.written=true;
    if(kind==0){
     particles::Emitter e;e.guid=0x70001;particles::Quad q;q.position={gx-.35f,ground+1.25f,gz-.15f};q.direction={0,1,0};q.pull=q.position;q.count=600;q.life=1.2f;q.startScale=.35f;q.endScale=.05f;q.startRotation=0;q.endRotation=3;
     q.startColor={1,.75f,.3f,1};q.endColor={1,.15f,0,0};q.speed=.6f;q.offset=.15f;q.acceleration=.4f;q.gravity=0;q.wind=0;q.scaleTurbulence=.3f;q.rotationTurbulence=.5f;q.colorTurbulence=.1f;q.animation=1;q.atlas=1;q.motionBlur=0;q.texture="particle_explosion_07_f01.dds";
     e.data=q;system.emitters().emplace(e.guid,std::move(e));
     particles::Emitter x;x.guid=0x70002;particles::Explosion s;s.position={gx-.6f,ground+1.4f,gz-.3f};s.startTime=0;s.life=2.f;s.startScale=.4f;s.endScale=1.6f;s.startColor={1,.8f,.4f,1};s.endColor={1,.2f,0,0};s.atlas=1;s.motionBlur=0;s.texture="particle_explosion_07_f01.dds";
     x.data=s;system.emitters().emplace(x.guid,std::move(x));}
    // Six splats like the original Java SFSpecialEffectSplatterManager atoms (random rotation, 70% squirt_ball_05 / 30%
    // squirt_ball_04, scale ~1) on visible ground beside the goblin; palette slot 0 = the ProjectedLights default.
    if(kind==1)for(int n=0;n<6;++n){mw::px::P361_iob r;r.jaa=1;r.jab=0;r.LightGUID=0x71001u+uint32_t(n);r.Sk=true;
     const float sx=gx+.2f+.45f*float(n%3),sz=gz-1.1f-.6f*float(n/3);r.Position=mw::Vec3{sx,focusTerrain.groundAt(sx,sz),sz};
     const float a=1.7f*float(n)+.4f,b=.9f*float(n)+1.1f;const float qx=std::sin(a)*std::cos(b),qy=std::sin(a)*std::sin(b),qz=std::cos(a)*.5f,qw=std::cos(a*.7f);const float ql=std::sqrt(qx*qx+qy*qy+qz*qz+qw*qw);
     mw::Quat q;q.x=qx/ql;q.y=qy/ql;q.z=qz/ql;q.w=qw/ql;r.Rotation=q;   /* proxy Quat field order w,x,y,z */r.bhH=mw::Vec3{1.f,1.f,1.f};r.Radius=1;r.afr=n%3==2?"squirt_ball_04.x":"squirt_ball_05.x";
     uint64_t assigned=0;if(blood.request(r,{},assigned)!=0)throw std::runtime_error("smoke blood splat request");}
    if(kind==2){mw::px::P94_iny r;r.LightGUID=0x72001;r.iZS=1;r.Sk=true;r.InnerOn=true;r.OuterOn=true;r.InnerRadius=.5f;r.OuterRadius=2.5f;r.InnerIntensity=1;r.OuterColorNumber=0;
     r.Position=mw::Vec3{feye[0]+(gx-feye[0])*.65f,feye[1]+(ground+1.2f-feye[1])*.65f,feye[2]+(gz-feye[2])*.65f};mw::ColorRGBA inner;inner.r=1;inner.g=.7f;inner.b=.3f;inner.a=1;r.InnerColor=inner;/*ColorRGBA wire order a,b,g,r*/r.TextureName="particle_explosion_07_f01.dds";
     uint64_t assigned=0;if(spheres.request(r,[](uint64_t h){return h;},assigned)!=0)throw std::runtime_error("smoke sphere light request");}
    WorldRenderer::ParticlePassStats ps;WorldRenderer::LightPassStats st0,st1,ss;
    for(int frame=0;frame<3;++frame){const double t=.5+frame/30.0;renderer->propCamera(&frc);
     const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,feye,fc.view,fc.projection,t,1/30.0});
     smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
     WorldRenderer::ActorPass pass;pass.actors=&actors;pass.visuals=&visuals;pass.placed=&placed;pass.viewProj=fc.viewProjection;pass.view=fc.view;pass.projection=fc.projection;pass.time=static_cast<float>(t);pass.delta=1/30.f;pass.lighting=lighting;
     std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
     renderer->prepareFrame(WorldRenderer::FramePrepare{&views,fc.viewProjection,static_cast<float>(t),1/30.f,lighting,&pass});
     renderer->drawTerrain(unused,fc.viewProjection,*lighting,static_cast<uint64_t>(10+frame));renderer->drawProps(views,fc.viewProjection,static_cast<float>(t),1/30.f,*lighting);
     st0=renderer->drawProjected(blood,fc.view,fc.viewProjection,true);renderer->drawActors(pass);st1=renderer->drawProjected(blood,fc.view,fc.viewProjection,false);
     ss=renderer->drawSpheres(spheres,fc.view,fc.viewProjection,&palette,t);
     WorldRenderer::ParticlePass pp;pp.system=&system;pp.host=&host;pp.lighting=lighting;pp.view=fc.view;pp.viewProj=fc.viewProjection;pp.totalTime=static_cast<float>(t);pp.accurateTime=static_cast<float>(t);pp.delta=1/30.f;pp.accurateClock=t;
     ps=renderer->drawParticles(pp);
     backend->runPostStage(PostFrame{.1f,500,t,1/30.0,lighting});backend->endScene("effects");
     if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");
     if(frame==2)writePng(reports/((kind==0?L"fx_particles":kind==1?L"fx_blood":L"fx_sphere")+sfx+L".png"),w,h,px);(void)backend->present();}
    const auto reasons=[](const std::map<std::string,size_t>& r){std::string s;for(const auto& [why,n]:r)s+=" ["+why+" x"+std::to_string(n)+"]";return s;};
    if(kind==0)std::cout<<"fx particles: drawn "<<ps.drawn<<" unsupported "<<ps.unsupported<<reasons(ps.reasons)<<"\n";
    if(kind==1)std::cout<<"fx blood: static drawn "<<st0.drawn<<" general drawn "<<st1.drawn<<" failed "<<st0.failed+st1.failed<<reasons(st1.reasons)<<"\n";
    if(kind==2)std::cout<<"fx sphere: outer drawn "<<ss.drawn<<" inner drawn "<<ss.innerDrawn<<" failed "<<ss.failed<<" pending "<<ss.outerPending<<reasons(ss.reasons)<<"\n";
    if((kind==0&&(ps.drawn!=2||ps.unsupported))||(kind==1&&(st1.drawn!=6||st1.failed))||(kind==2&&(ss.drawn!=1||ss.innerDrawn!=1||ss.failed)))throw std::runtime_error("dx11 effect draw incomplete");}}
  // 3c. MOD_MATERIALS: the hair item (hairshader) and the dwarf signature weapon (lavashadersoft subset 1) as static
  //     visuals next to the goblin (exact packs classic, modern packs --enhanced). materials_items*.png.
  {const std::vector<std::pair<uint64_t,std::string>> items{{0x81001,"xml/waw/hum_f_hair01.xml"},{0x81002,"xml/waw/waw_signature_dwarf_01.xml"}};
   std::map<uint64_t,ActorPlacement> itemPlace;std::vector<WorldActor> itemList;const float ground=place.position[1];
   for(size_t i=0;i<items.size();++i){visuals.track(items[i].first,items[i].second);if(!visuals.renderable(items[i].first)){std::cout<<"materials: "<<items[i].second<<" not renderable\n";continue;}
    ActorPlacement p;p.position={gx-1.6f,ground+1.4f,gz-.45f+.9f*float(i)};p.rotation={0,0.7071068f,0,0.7071068f};itemPlace[items[i].first]=p;itemList.push_back({items[i].first,items[i].second,p,nullptr});}
   visuals.host(visual::VisualSystem::Host{{},[&](uint64_t g,ActorPlacement& p){const auto f=itemPlace.find(g);if(f!=itemPlace.end()){p=f->second;return true;}p=place;return true;},[](uint64_t){return true;},{},{},{}});
   const std::array<float,3> meye{gx-3.2f,ground+1.55f,gz},mtarget{gx-1.6f,ground+1.35f,gz};
   const auto mc=stream11::perspectiveCamera(meye,mtarget,.6f,.05f,500,float(W)/float(H));RegionCamera mrc;mrc.view=mc.view;mrc.projection=mc.projection;mrc.eye=mc.eye;
   for(int frame=0;frame<3;++frame){const double t=1.5+frame/30.0;renderer->propCamera(&mrc);
    const auto* lighting=renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&environment,meye,mc.view,mc.projection,t,1/30.0});
    smokeSun(lighting);backend->beginWorldFrame(*lighting);renderer->drawSky();
    WorldRenderer::ActorPass pass;pass.actors=&actors;pass.visuals=&visuals;pass.placed=&itemList;pass.viewProj=mc.viewProjection;pass.view=mc.view;pass.projection=mc.projection;pass.time=static_cast<float>(t);pass.delta=1/30.f;pass.lighting=lighting;
    std::vector<RegionPageView> views;for(const auto& p:streamer.frame())views.push_back({p.page.get(),p.present,p.name});
    renderer->prepareFrame(WorldRenderer::FramePrepare{&views,mc.viewProjection,static_cast<float>(t),1/30.f,lighting,&pass});
    renderer->drawTerrain(unused,mc.viewProjection,*lighting,static_cast<uint64_t>(300+frame));renderer->drawProps(views,mc.viewProjection,static_cast<float>(t),1/30.f,*lighting);
    const auto as=renderer->drawActors(pass);backend->runPostStage(PostFrame{.05f,500,t,1/30.0,lighting});backend->endScene("materials");
    if(!backend->readBack(w,h,px,chain))throw std::runtime_error("readBack");
    if(frame==2){writePng(reports/(L"materials_items"+sfx+L".png"),w,h,px);std::cout<<"materials items: placed "<<itemList.size()<<" drawn "<<as.drawn<<" subsets "<<as.subsets<<" unsupported "<<as.unsupported;for(const auto& [why,n]:as.reasons)std::cout<<" ["<<why<<" x"<<n<<"]";std::cout<<"\n";}
    (void)backend->present();}}
  renderer.reset();}
 // 4. Actor facing line-up (live bug 2026-10-25: akathar seen running backwards on dx11). Four actor types side by side,
 //    all with the SAME placement rotation, camera on the -Z side looking +Z. Drawn by the DX11 renderer and by the D3D9
 //    VisualRenderer (second hidden window, same view/projection/pose): facing_dx11_yaw*.png vs facing_d3d9_yaw*.png.
 if(!enhanced)facingLineup(*backend,root,reports,bindings,shaders,catalog,data,ro,focusTerrain,ex,ez,W,H);
 renderer.reset();ui.reset();backend.reset();DestroyWindow(window);
 std::cout<<"DONE dx11 client smoke\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL dx11 client smoke: "<<e.what()<<"\n";return 1;}}
