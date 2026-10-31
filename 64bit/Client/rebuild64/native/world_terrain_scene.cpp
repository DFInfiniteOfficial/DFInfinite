#include "legacy_effect.hpp"
#include "shader_definitions.hpp"
#include "world_bindings.hpp"
#include "material_resolution.hpp"
#include "terrain_materials.hpp"
#include "level.hpp"
#include "world_transform.hpp"
#include "region_objects.hpp"
#include "world_prop_pages.hpp"
#include "scene_visibility.hpp"
#include "asset_io.hpp"
#include "actor_world.hpp"
#include "resource_assemble_spawn.hpp"
#include "actor_object_requests.hpp"
#include "spawn_placement.hpp"
#include "actor_animation_state.hpp"
#include "environment_driver.hpp"
#include "world_level_streamer.hpp"
#include <algorithm>
#include <iostream>
#include <set>
#include <chrono>
#include "df64_paths.hpp"
namespace df64 {
namespace {
// 013cc190: fixed-function fog render states of the collected fog object (only when one exists).
void applyFogRenderState(IDirect3DDevice9* device,const render::FogRenderState& fog){
    auto floatState=[&](D3DRENDERSTATETYPE state,float value,const char* what){DWORD bits;std::memcpy(&bits,&value,sizeof(bits));graphicsCheck(device->SetRenderState(state,bits),what);};
    graphicsCheck(device->SetRenderState(fog.vertexFog?D3DRS_FOGVERTEXMODE:D3DRS_FOGTABLEMODE,fog.mode),"environment fog mode");
    D3DCAPS9 caps{};graphicsCheck(device->GetDeviceCaps(&caps),"environment fog caps");
    graphicsCheck(device->SetRenderState(D3DRS_RANGEFOGENABLE,fog.rangeEnable((caps.RasterCaps&D3DPRASTERCAPS_FOGRANGE)!=0)?TRUE:FALSE),"environment range fog");
    floatState(D3DRS_FOGSTART,fog.start,"environment fog start");floatState(D3DRS_FOGEND,fog.end,"environment fog end");
    if(fog.method!=1)floatState(D3DRS_FOGDENSITY,fog.density,"environment fog density");
    graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,fog.packedColor),"environment fog color");
    graphicsCheck(device->SetRenderState(D3DRS_FOGENABLE,fog.enable?TRUE:FALSE),"environment fog enable");
}
}
// An assembled world terrain scene. Environment/camera are diagnostic, not gameplay.
void renderWorldTerrain(IDirect3DDevice9* device,bool region,uint32_t frameCount,HWND viewer,bool boundedViewer){
    const bool worldStream=!region && frameCount==7;
    if(!frameCount || frameCount>120 || (!region && frameCount!=1 && !worldStream))throw std::runtime_error("invalid diagnostic frame count");
    const std::filesystem::path root=df64path::data(),port=df64path::port();
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));
    ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
    TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));
    ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
    struct Instance {LevelObject placement;const ObjectRenderBinding* binding;std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};bool focus=false;};
    std::vector<Instance> instances;std::vector<std::filesystem::path> levels;
    for(const auto& f:std::filesystem::directory_iterator(root/L"level"))if(f.is_regular_file()&&f.path().extension()==L".lvl"&&(!region||f.path().filename()==L"s18.lvl"))levels.push_back(f.path());
    std::sort(levels.begin(),levels.end());
    for(const auto& path:levels)for(const auto& o:readLevel(readAsset(path)).objects){
        const auto* b=bindings.find(o.typeId);if(!b || std::filesystem::path(b->mesh).extension()!=".ter")continue;
        if(o.space || o.flags!=1 || std::any_of(o.rotation.begin(),o.rotation.end(),[](float f){return f!=0;}))throw std::runtime_error("unsupported terrain placement transform/flags");
        instances.push_back({o,b});instances.back().focus=path.filename()==L"s18.lvl";
    }
    if(instances.empty())throw std::runtime_error("no world terrain placements");
    std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};
    Bytes placementIdentity;size_t vertices=0,triangles=0;
    for(auto& instance:instances){
        const auto t=readTerrain(readAsset(root/L"mesh"/instance.binding->mesh));
        vertices+=t.vertices.size();triangles+=t.indices.size()/3;
        append32(placementIdentity,instance.placement.guid);append32(placementIdentity,instance.placement.typeId);
        for(auto f:instance.placement.position)appendFloat(placementIdentity,f);
        for(const auto& v:t.vertices)for(size_t a=0;a<3;++a){const auto f=v.position[a]+instance.placement.position[a];instance.box[a]=std::min(instance.box[a],v.position[a]);instance.box[a+3]=std::max(instance.box[a+3],v.position[a]);low[a]=std::min(low[a],f);high[a]=std::max(high[a],f);}
    }
    // A top-down orthographic overview keeps the whole world in one diagnostic frame.
    const float extent=std::max(high[0]-low[0],high[2]-low[2]);
    if(extent<=0 || high[1]<=low[1])throw std::runtime_error("degenerate world terrain bounds");
    std::array<float,16> view{};view[0]=1.9f/extent;view[9]=1.9f/extent;view[6]=-0.8f/(high[1]-low[1]);
    view[12]=-(low[0]+high[0])*0.5f*view[0];view[13]=-(low[2]+high[2])*0.5f*view[9];view[14]=0.1f-high[1]*view[6];view[15]=1;
    render::EnvironmentState environment;
    wchar_t fogTestValue[2]{};
    const bool fogTest=GetEnvironmentVariableW(L"DF64_TEST_FOG_REQUESTS",fogTestValue,2)!=0;
    const bool directFog=fogTest && fogTestValue[0]==L'2';
    // Diagnostic only: run the native port of the Java environment driver (default config, frame time as
    // TotalTime) into the request dispatcher. Unset, no request is dispatched and the baseline stays.
    wchar_t environmentDriverValue[2]{};
    std::unique_ptr<render::EnvironmentClientDriver> environmentDriver;
    if(GetEnvironmentVariableW(L"DF64_TEST_ENVIRONMENT_DRIVER",environmentDriverValue,2)){
        environmentDriver=std::make_unique<render::EnvironmentClientDriver>(render::readEnvironmentData(readAsset(port/L"out/assets/environment_data.bin")));
        environment.requests().camera(environmentDriver->cameraGuid(),0.0f,1.0f);   // diagnostic projected-depth camera range, not an original camera
        environmentDriver->cameraReady(true);
    }
    const auto sources=loadOriginalShaderSources();
    std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
    std::map<uint32_t,GpuTexture> textures;
    constexpr UINT width=1024,height=1024;
    ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(width,height,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"world target");
    graphicsCheck(device->CreateDepthStencilSurface(width,height,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"world depth");
    graphicsCheck(device->CreateOffscreenPlainSurface(width,height,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"world readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"bind world target");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"bind world depth");
    D3DVIEWPORT9 viewport{0,0,width,height,0,1};graphicsCheck(device->SetViewport(&viewport),"world viewport");
    graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"world target encoding");
    graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,0),"world fog color");
    for(DWORD slot=0;slot<7;++slot){
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"world min filter");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"world mag filter");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"world mip filter");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"world texture encoding");
    }
    std::unique_ptr<RegionRenderer> regionRenderer;Level regionLevel;
    if(region){regionRenderer=std::make_unique<RegionRenderer>(device,bindings,shaders,catalog);regionLevel=readLevel(readAsset(root/L"level/s18.lvl"));}
    // DF64_TEST_WORLD_ACTORS (region only): 1 = assemble goblin_fighter actors through the recovered
    // ResourceAssembleSpawnRequest path and draw them at their placements; 2 = same camera, no actors.
    // The 0x229 placement replies are computed by SpawnPlacementService (013de9d0) against the S18 terrain
    // AABB-tree collision scheme. The requests are test-shaped (type 1|0x10|0x100: exact candidate + contact
    // sweep, 1 m above the nearest terrain vertex); the original Java senders use cyb.alI() (random shells).
    wchar_t worldActorsMode[2]{};
    const bool actorTest=region && GetEnvironmentVariableW(L"DF64_TEST_WORLD_ACTORS",worldActorsMode,2);
    std::unique_ptr<ActorDefinitions> actorDefinitions;std::unique_ptr<AnimationTemplates> animationTemplates;
    std::unique_ptr<ActorDispatch> worldActors;std::unique_ptr<ActorSpawner> worldSpawner;std::unique_ptr<ResourceAssembleSpawnService> assembleService;
    std::unique_ptr<ActorWorldRenderer> actorRenderer;std::vector<WorldActor> placedActors;std::unique_ptr<ActorObjectRequests> actorObjects;
    // Mode 3: as mode 1, but every actor's pose comes from the ported Java animation-state machine (igg) driving
    // the SFAnimationController track mixer; frame 1 starts state 14 on actor 1, frame 2 stops it again.
    std::vector<std::unique_ptr<ActorAnimationStateMachine>> stateMachines;
    std::unique_ptr<TerrainSpawnCollision> spawnWorld;std::unique_ptr<ActorCollisionShapes> collisionShapes;MsvcRand spawnRand;std::unique_ptr<SpawnPlacementService> spawnPlacement;
    if(actorTest){
        const auto& focus=instances.front();const auto terrain=readTerrain(readAsset(root/L"mesh"/focus.binding->mesh));
        const float cx=focus.placement.position[0]+(focus.box[0]+focus.box[3])*.5f,cz=focus.placement.position[2]+(focus.box[2]+focus.box[5])*.5f;
        const auto groundAt=[&](float x,float z){float best=1e30f,height=0;for(const auto& v:terrain.vertices){const float dx=v.position[0]+focus.placement.position[0]-x,dz=v.position[2]+focus.placement.position[2]-z,d=dx*dx+dz*dz;if(d<best){best=d;height=v.position[1]+focus.placement.position[1];}}return height;};
        actorDefinitions=std::make_unique<ActorDefinitions>(readAsset(port/L"out/assets/actor_definitions.bin"));
        animationTemplates=std::make_unique<AnimationTemplates>(readAsset(port/L"out/assets/animation_templates.bin"));
        worldActors=std::make_unique<ActorDispatch>();worldSpawner=std::make_unique<ActorSpawner>(*worldActors,*actorDefinitions,root);
        assembleService=std::make_unique<ResourceAssembleSpawnService>(*worldSpawner,*worldActors,*actorDefinitions,root,ResourceAssembleSpawnService::GuidService{});
        actorRenderer=std::make_unique<ActorWorldRenderer>(device,*actorDefinitions,shaders,catalog);actorObjects=std::make_unique<ActorObjectRequests>(*worldActors);
        // Terrain object static scheme (xml/terrain/terrain_s18.xml CollisionInformation): <mesh stem>.static.sfaabbtreecollisionscheme.sfc.
        spawnWorld=std::make_unique<TerrainSpawnCollision>();
        spawnWorld->addPage(focus.placement.position,readCollision(readAsset(root/L"collision/partial"/(std::filesystem::path(focus.binding->mesh).stem().wstring()+L".static.sfaabbtreecollisionscheme.sfc"))),terrain);
        collisionShapes=std::make_unique<ActorCollisionShapes>(readAsset(port/L"out/assets/actor_collision.bin"));
        spawnPlacement=std::make_unique<SpawnPlacementService>(*spawnWorld,spawnRand);
        if(worldActorsMode[0]==L'1' || worldActorsMode[0]==L'3'){
            const std::array<std::array<float,3>,3> offsets{{{-4,0,0},{0,0,3},{4,0,-2}}};
            const std::array<float,3> yaw{0.f,1.5707964f,3.1415927f};
            for(size_t i=0;i<offsets.size();++i){
                ResourceAssembleSpawnRequest request;request.requestingObjectGuid=100+i;request.objectGuid=0x5000+i;request.xmlFilename="animations/goblin_fighter.xml";
                request.preload=true;request.actionType=assemble_ids::spawnWithObjectGuid;request.type=1;
                const float x=cx+offsets[i][0],z=cz+offsets[i][2];
                request.spawn=javaSpawnDefaults();request.spawn.type=spawn_flags::createObject|spawn_flags::contactSweep|spawn_flags::exactCandidate;
                request.spawn.position={x,groundAt(x,z)+1.0f,z};request.spawn.rotation={0,std::sin(yaw[i]*.5f),0,std::cos(yaw[i]*.5f)};
                const auto outcome=assembleService->process(request,*animationTemplates,"goblin_fighter.xml");
                if(outcome.immediate || !outcome.spawn || !outcome.renderObjectCreated)throw std::runtime_error("world actor assemble failed");
                const auto* shape=collisionShapes->find(ResourceAssembleSpawnService::catalogKey(request.xmlFilename));
                if(!shape)throw std::runtime_error("world actor collision shape absent");
                const auto placed=spawnPlacement->place(*outcome.spawn,*shape,worldActors->contains(outcome.spawn->objectGuid));
                if(!placed.rebuildGap.empty())throw std::runtime_error("world actor placement gap: "+placed.rebuildGap);
                std::cout<<"World actor placement: result "<<placed.reply.result<<", "<<(placed.forcedInsert?"forced insert":"contact sweep")<<", tries "<<placed.tries
                    <<", requested y "<<request.spawn.position[1]<<", placed "<<placed.reply.position[0]<<" "<<placed.reply.position[1]<<" "<<placed.reply.position[2]<<"\n";
                const auto response=assembleService->complete(placed.reply);if(response.status!=0)throw std::runtime_error("world actor placement failed");
                placedActors.push_back({response.objectGuid,ResourceAssembleSpawnService::catalogKey(request.xmlFilename),{response.position,response.rotation}});
                actorObjects->place(response.objectGuid,{response.position,response.rotation});
            }
        }
        if(worldActorsMode[0]==L'3')for(const auto& actor:placedActors){
            auto& mixer=worldActors->enableTracks(actor.handle,worldSpawner->clipLibrary(actor.definition),0);
            stateMachines.push_back(std::make_unique<ActorAnimationStateMachine>(*animationTemplates,"goblin_fighter.xml",actor.handle));
            auto& machine=*stateMachines.back();machine.initialize();
            for(int tick=0;tick<5;++tick)ActorAnimationStateMachine::apply(machine.tick(0,true),mixer);  // igg countdown (3) + setup + control setup
            worldActors->advanceTracksTo(actor.handle,0);
        }
        // Top-down scene camera framed on a 32 m square around the actors.
        const float zoomExtent=32.f;view[0]=1.9f/zoomExtent;view[9]=1.9f/zoomExtent;view[12]=-cx*view[0];view[13]=-cz*view[9];
    }
    // Diagnostic paging preserves authored object order, including empty pages.
    // It exercises a shared frame across pages rather than advancing cache age per page.
    std::vector<Level> propPages;std::vector<const Level*> propPageViews;
    wchar_t splitPages[2]{};
    const bool pageTest=region && GetEnvironmentVariableW(L"DF64_TEST_PROP_PAGES",splitPages,2);
    if(pageTest){
        propPages.resize(19);
        const size_t pageSize=(regionLevel.objects.size()+16)/17;
        for(size_t i=0;i<regionLevel.objects.size();++i)propPages[1+i/pageSize].objects.push_back(regionLevel.objects[i]);
        for(const auto& page:propPages)propPageViews.push_back(&page);
    }
    wchar_t realPagesMode[2]{};
    const bool realPageTest=region && GetEnvironmentVariableW(L"DF64_TEST_WORLD_PROP_PAGES",realPagesMode,2);
    WorldPropPages worldPages(2,[&](const std::string& name){return readAsset(root/L"level"/name);});
    // DF64_WORLD_LEVEL_STREAMING (--world-stream-smoke only): props come from the original level-database
    // selection around the camera (world_level_streamer.hpp) instead of no props. 1 = original amortizer rate
    // (24 runs of 1/64 s per captured frame, asynchronous pages); 2 = settled (run until no level is pending,
    // waiting for pages) for complete-residency captures. The camera walks east from S18 across real level
    // boundaries and returns. Optional: DF64_WORLD_PAGE_BUDGET_MB, DF64_WORLD_GPU_BUDGET_MB, DF64_LEVEL_SPHERES=c.
    wchar_t levelStreamMode[2]{};
    const bool levelStream=worldStream && GetEnvironmentVariableW(L"DF64_WORLD_LEVEL_STREAMING",levelStreamMode,2);
    const auto envMegabytes=[](const wchar_t* name,uint64_t fallback){wchar_t value[16]{};const DWORD n=GetEnvironmentVariableW(name,value,16);
        if(!n||n>=16)return fallback<<20;const auto parsed=std::wcstoull(value,nullptr,10);return (parsed?parsed:fallback)<<20;};
    std::unique_ptr<WorldLevelStreamer> levelStreamer;std::unique_ptr<RegionRenderer> streamRenderer;LevelFrameClock levelClock;
    if(levelStream){
        WorldLevelStreamer::Options options;options.pageByteBudget=static_cast<size_t>(envMegabytes(L"DF64_WORLD_PAGE_BUDGET_MB",64));
        wchar_t sphereMode[2]{};options.conservativeSpheres=GetEnvironmentVariableW(L"DF64_LEVEL_SPHERES",sphereMode,2) && sphereMode[0]==L'c';
        options.eventLog=port/L"reports/world_levels_stream.jsonl";
        levelStreamer=std::make_unique<WorldLevelStreamer>(root/L"level",options);
        RegionRendererOptions renderOptions;renderOptions.gapLog=port/L"reports/world_levels_unsupported.jsonl";renderOptions.tolerant=true;
        renderOptions.gpuByteBudget=envMegabytes(L"DF64_WORLD_GPU_BUDGET_MB",512);
        streamRenderer=std::make_unique<RegionRenderer>(device,bindings,shaders,catalog,renderOptions);
        std::cout<<"World level streaming: "<<levelStreamer->stats().registered<<" levels registered, "<<levelStreamer->stats().skippedFiles<<" skipped; LoadSphere "<<levelStreamer->camera().loadRadius
            <<" m x "<<levelStreamer->database().settings().loadSphereMultiply<<", recalibration "<<levelStreamer->camera().recalibration<<" m\n";
    }
    std::map<std::string,std::pair<Terrain,GpuMesh>> residentTerrain;
    std::map<std::string,uint32_t> terrainUse;
    const bool streamTest=viewer && boundedViewer && frameCount==7;
    wchar_t disableCulling[2]{};
    const bool streaming=(worldStream || (viewer && (!boundedViewer || streamTest))) && !GetEnvironmentVariableW(L"DF64_DISABLE_CULLING",disableCulling,2);
    RegionDrawStats firstFrameStats;
    const auto baseView=view;float panX=0,panZ=0,zoom=1;
    const auto start=std::chrono::steady_clock::now();auto previous=start;
    for(uint32_t frame=0;frame<frameCount || (viewer&&!boundedViewer);++frame){
    float time=frame*0.375f,delta=frame?0.375f:0;
    if(viewer){MSG message{};while(PeekMessageW(&message,viewer,0,0,PM_REMOVE)){TranslateMessage(&message);DispatchMessageW(&message);}if(!IsWindow(viewer))break;
        if(boundedViewer){panX=extent*0.04f*frame;zoom=1+frame*0.1f;
            if(streamTest){panX=(frame==0 || frame==6)?0:extent*0.2f;zoom=(frame==0 || frame==6)?1.f:4.f;}
        }
        else{const auto now=std::chrono::steady_clock::now();time=std::chrono::duration<float>(now-start).count();delta=std::chrono::duration<float>(now-previous).count();previous=now;
            if(GetForegroundWindow()==viewer){const auto pressed=[](int k){return (GetAsyncKeyState(k)&0x8000)!=0;};
                if(pressed(VK_ESCAPE)){DestroyWindow(viewer);break;}
                const float step=std::min(delta,0.1f)*extent*0.5f/zoom;panX+=(pressed('D')-pressed('A'))*step;panZ+=(pressed('W')-pressed('S'))*step;
                zoom=std::clamp(zoom*std::exp((pressed('E')-pressed('Q'))*std::min(delta,0.1f)),0.25f,16.f);}
        }
        view=baseView;view[0]*=zoom;view[9]*=zoom;view[12]=(baseView[12]-panX*baseView[0])*zoom;view[13]=(baseView[13]-panZ*baseView[9])*zoom;
    }
    if(worldStream){const auto focus=std::find_if(instances.begin(),instances.end(),[](const Instance& i){return i.focus;});if(focus==instances.end())throw std::runtime_error("world streaming focus absent");
        const float tile=focus->box[3]-focus->box[0];zoom=extent/(tile*1.25f);
        static constexpr float walk[7]{0,.5f,1,1.5f,2,3,0};   // level streaming only: cross S18->T18->U18 and return
        const float centerX=focus->placement.position[0]+(focus->box[0]+focus->box[3])*.5f+(levelStream?tile*walk[frame]:((frame==0||frame==6)?0:tile*3));
        const float centerZ=focus->placement.position[2]+(focus->box[2]+focus->box[5])*.5f;
        view=baseView;view[0]*=zoom;view[9]*=zoom;view[12]=-centerX*view[0];view[13]=-centerZ*view[9];
        if(levelStream){
            // Diagnostic observer: a camera standing at the view centre at the S18 terrain mid height.
            const std::array<float,3> eye{centerX,focus->placement.position[1]+(focus->box[1]+focus->box[4])*.5f,centerZ};
            constexpr double run=1.0/64;size_t runs=0;
            if(levelStreamMode[0]==L'2')runs=levelStreamer->settle(eye,levelClock,run);
            else for(;runs<24;++runs){levelClock.previousDelta=levelClock.delta;levelClock.delta=run;levelClock.totalTime+=run;levelStreamer->tick(eye,levelClock);}
            const auto& st=levelStreamer->stats();
            std::cout<<"World level streaming frame "<<frame<<": "<<runs<<" runs, "<<st.current<<" current, "<<st.adding<<" adding, "<<st.removing<<" removing, "
                <<st.presentObjects<<" objects inserted, pages "<<st.residentPages<<" resident ("<<st.residentBytes<<" B, peak "<<st.peakBytes<<" B), "<<st.inFlight<<" in flight, "
                <<st.pageLoads<<" loads, "<<st.pageEvictions<<" evictions, "<<st.pageFailures<<" failures\n";
        }
    }
    if(fogTest){environment.fogColor({.25f,.5f,.75f});render::LinearFogUpdate update;update.fields=0x58;update.start=.25f;update.end=.75f;update.density=frame?.5f:0;update.useCamera=true;update.cameraNear=.125f;update.cameraFar=.875f;environment.fog(update);}
    if(environmentDriver){
        // The first frame runs the create / bind / apply ticks of inf.doTick at the same TotalTime.
        for(int pass=frame?2:0;pass<3;++pass){const auto dispatched=environment.dispatch(environmentDriver->tick(time));
            for(const auto& line:dispatched.log)std::cout<<"Environment request: "<<line<<std::endl;}
    }
    auto lighting=environment.beginFrame(time);
    if(directFog){lighting.fogParams=render::resolveLinearFog(.3125f,.6875f,frame?.5f:0,false);lighting.fogColor={.25f,.5f,.75f,0};lighting.packedFogColor=0x004080bf;}
    graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"frame fog color");
    if(lighting.present&render::env_present::fog)applyFogRenderState(device,lighting.fogRender);
    graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"bind frame depth");
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"world clear");
    if(region || worldStream)graphicsCheck(device->BeginScene(),"begin resident region frame");
    size_t chunks=0,draws=0,terrainCulled=0,terrainUploads=0,terrainEvictions=0;
    for(const auto& instance:instances){
        if(worldStream && streaming && !boxVisible(instance.box,placementMatrix(instance.placement),view)){++terrainCulled;continue;}
        std::pair<Terrain,GpuMesh> transient;std::pair<Terrain,GpuMesh>* loaded=&transient;
        if(region || (worldStream && streaming)){terrainUse[instance.binding->mesh]=frame;auto it=residentTerrain.find(instance.binding->mesh);if(it==residentTerrain.end()){
            auto source=readTerrain(readAsset(root/L"mesh"/instance.binding->mesh));auto uploaded=uploadMesh(device,prepareTerrain(source));++terrainUploads;it=residentTerrain.emplace(instance.binding->mesh,std::make_pair(std::move(source),std::move(uploaded))).first;}loaded=&it->second;
        }else{transient.first=readTerrain(readAsset(root/L"mesh"/instance.binding->mesh));transient.second=uploadMesh(device,prepareTerrain(transient.first));}
        const auto& terrain=loaded->first;const auto& gpu=loaded->second;
        const auto world=placementMatrix(instance.placement);
        graphicsCheck(device->SetVertexDeclaration(gpu.declaration.Get()),"world declaration");
        graphicsCheck(device->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"world vertices");graphicsCheck(device->SetIndices(gpu.indices.Get()),"world indices");
        for(size_t subset=0;subset<terrain.materials.size();++subset){
            const auto& chunk=terrain.materials[subset];if(chunk.ranges.size()!=1)throw std::runtime_error("unimplemented terrain range selection");
            const auto* shader=authoredSubsetShader(*instance.binding,static_cast<uint32_t>(subset),shaders);if(!shader)throw std::runtime_error("world terrain shader absent");
            if(ResourceCatalog::normalizeName(shader->effect())!="terrain_new_"+std::to_string(chunk.palette.size())+"mat.teq")throw std::runtime_error("world terrain shader/palette mismatch");
            auto& owned=effects[shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(device,sources,shader->effect());owned->technique(shader->defaultTechnique());}
            auto& effect=*owned;effect.matrix("REPWorldMatrix",world);effect.matrix("REPViewProjectionMatrix",view);
            effect.environmentLighting(lighting);
            for(size_t slot=0;slot<chunk.palette.size();++slot){const auto id=chunk.palette[slot];
                auto it=textures.find(id);if(it==textures.end()){
                    const auto* material=materials.find(id);if(!material)throw std::runtime_error("world palette ID absent");
                    const auto* resource=resolveDdsTexture(catalog,material->layers[0].name+".dds");if(!resource)throw std::runtime_error("world terrain texture absent");
                    it=textures.emplace(id,uploadTexture(device,readTexture(readAsset(root/resource->name)))).first;
                }
                effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),it->second.base());
            }
            if(!region && !worldStream)graphicsCheck(device->BeginScene(),"begin world chunk");UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"begin world effect");
            for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect.get()->BeginPass(pass),"world pass");const auto& r=chunk.ranges[0];
                graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"world terrain draw");++draws;
                graphicsCheck(effect.get()->EndPass(),"end world pass");}
            graphicsCheck(effect.get()->End(),"end world effect");if(!region && !worldStream)graphicsCheck(device->EndScene(),"end world chunk");++chunks;
        }
    }
    RegionDrawStats regionStats;
    std::vector<StreamedLevelPage> streamedPages;   // shared owners keep this frame's pages alive through eviction
    if(levelStream){
        streamedPages=levelStreamer->frame();std::vector<RegionPageView> views;
        for(const auto& page:streamedPages)views.push_back({page.page.get(),page.present,page.name});
        regionStats=streamRenderer->drawStreamed(views,view,time,delta,lighting);
        std::cout<<"World level props: "<<streamedPages.size()<<" levels, "<<regionStats.instances<<" instances, "<<regionStats.subsets<<" subsets, "<<regionStats.unsupportedSubsets<<" unsupported subsets, "
            <<regionStats.unresolvedInstances<<" unresolved, "<<regionStats.toleratedGaps<<" tolerated gaps, GPU "<<regionStats.meshBytes<<" + "<<regionStats.textureBytes<<" B, "<<regionStats.budgetEvictions<<" budget evictions\n";
    }
    if(realPageTest){
        const std::vector<std::string> names=(frame==0||frame==6)?std::vector<std::string>{"s18.lvl"}:frame==5?std::vector<std::string>{"s18.lvl","t18.lvl"}:std::vector<std::string>{"t18.lvl"};
        WorldPropPages::Frame selected;
        if(realPagesMode[0]==L'2')for(const auto& name:names)selected.pages.push_back(std::make_shared<const Level>(readLevel(readAsset(root/L"level"/name))));
        else selected=worldPages.request(names);
        std::vector<const Level*> views;for(const auto& page:selected.pages)views.push_back(page.get());
        regionStats=regionRenderer->drawPages(views,view,time,delta,streaming,lighting);
        std::cout<<"World prop pages: "<<selected.loads<<" loads, "<<selected.evictions<<" evictions, "<<selected.resident<<" resident\n";
    }else if(region)regionStats=pageTest?regionRenderer->drawPages(propPageViews,view,time,delta,streaming,lighting):regionRenderer->draw(regionLevel,view,time,delta,streaming,lighting);
    if(actorTest){
        // Frame 1: SFObjectMovementRequest 0x7a mode 2 moves the first actor +1 m along X.
        // Frame 2: SFObjectRemoveRequest 0x7e mode 2 removes the third actor.
        if((worldActorsMode[0]==L'1' || worldActorsMode[0]==L'3') && frame==1){ObjectMovementRequest move;move.objectGuid=placedActors[0].handle;move.mode=move_modes::translate;move.position={1,0,0};if(actorObjects->move(move)!=0)throw std::runtime_error("world actor move failed");}
        if((worldActorsMode[0]==L'1' || worldActorsMode[0]==L'3') && frame==2){ObjectRemoveRequest removal;removal.objectGuid=placedActors[2].handle;removal.mode=2;if(actorObjects->remove(removal)!=0)throw std::runtime_error("world actor removal failed");placedActors.erase(placedActors.begin()+2);}
        if(worldActorsMode[0]==L'3'){
            if(frame==1)stateMachines[0]->receive(ActorAnimationStateMachine::StartMessage{14,0});
            if(frame==2)stateMachines[0]->receive(ActorAnimationStateMachine::StopMessage{14});
            if(frame==2)stateMachines.erase(stateMachines.begin()+2);  // its actor was removed above
            for(size_t i=0;i<placedActors.size();++i){
                auto* mixer=worldActors->mixer(placedActors[i].handle);
                ActorAnimationStateMachine::apply(stateMachines[i]->tick(time,true),*mixer);
                worldActors->advanceTracksTo(placedActors[i].handle,time);
                std::cout<<"World actor state: actor "<<i<<" primary "<<stateMachines[i]->primaryState()<<", blend "<<mixer->priorityBlend()<<"\n";
                if(GetEnvironmentVariableA("DF64_PROBE_MIXER",nullptr,0)){for(size_t k=0;k<4;++k){const auto& t=mixer->track(k);std::cout<<"  PROBE track "<<k<<" en "<<t.enabled<<" clip "<<(t.clip?double(t.clip->duration):-1.0)<<" pri "<<t.priority<<" w "<<t.weight<<" pos "<<t.position<<" spd "<<t.speed<<"\n";}for(const auto& g:mixer->gaps())std::cout<<"  PROBE gap "<<g<<"\n";for(const auto& l:stateMachines[i]->log())std::cout<<"  PROBE log "<<l<<"\n";}
            }
            for(auto& actor:placedActors)actor.placement=*actorObjects->placement(actor.handle);
        }else for(auto& actor:placedActors){actor.placement=*actorObjects->placement(actor.handle);if(frame)worldActors->advanceTime(actor.handle,delta,1);}
        const auto actorStats=actorRenderer->draw(*worldActors,placedActors,view,time,delta,lighting);
        std::cout<<"World actors: "<<actorStats.actors<<" placed, "<<actorStats.drawn<<" drawn, "<<actorStats.subsets<<" subsets, "<<actorStats.unsupported<<" unsupported\n";
        for(const auto& [why,count]:actorStats.reasons)std::cout<<"World actor unsupported: "<<why<<" x"<<count<<"\n";
    }
    if(region || worldStream)graphicsCheck(device->EndScene(),"end resident region frame");
    if(worldStream && streaming)for(auto it=residentTerrain.begin();it!=residentTerrain.end();){if(frame-terrainUse.at(it->first)>2){it=residentTerrain.erase(it);++terrainEvictions;}else ++it;}
    if(!frame)firstFrameStats=regionStats;
    else if(!streaming && !levelStream && (regionStats.cachedMeshes!=firstFrameStats.cachedMeshes || regionStats.cachedTextures!=firstFrameStats.cachedTextures || regionStats.cachedEffects!=firstFrameStats.cachedEffects))throw std::runtime_error("resident region resources grew after first frame");
    if(viewer){ComPtr<IDirect3DSurface9> back;graphicsCheck(device->GetBackBuffer(0,0,D3DBACKBUFFER_TYPE_MONO,&back),"viewer back buffer");graphicsCheck(device->StretchRect(target.Get(),nullptr,back.Get(),nullptr,D3DTEXF_NONE),"viewer presentation copy");graphicsCheck(device->Present(nullptr,nullptr,viewer,nullptr),"present resident scene");if(!boundedViewer)continue;}
    graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"read world pixels");D3DLOCKED_RECT lock{};
    graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock world pixels");Bytes pixels(width*height*4);size_t covered=0;
    for(size_t y=0;y<height;++y){const auto* row=static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch;std::memcpy(pixels.data()+y*width*4,row,width*4);
        for(size_t x=0;x<width;++x){uint32_t p;std::memcpy(&p,row+x*4,4);if(p!=0xff102030)++covered;}}
    graphicsCheck(readback->UnlockRect(),"unlock world pixels");if(covered<100000)throw std::runtime_error("insufficient world coverage");
    const std::string prefix=std::string(region?"region_s18_":levelStream?"world_levels_":"world_terrain_")+((streamTest||worldStream)?"stream_":viewer?"viewer_":"")+(frameCount>1?"frame"+std::to_string(frame)+"_":"")+(sizeof(void*)==8?"x64":"x86");
    std::ofstream output(port/("reports/"+prefix+".bgra"),std::ios::binary);output.write(reinterpret_cast<const char*>(pixels.data()),pixels.size());
    std::ofstream report(port/("reports/"+prefix+".json"));
    report<<"{";
    if(levelStream){const auto& st=levelStreamer->stats();const auto& db=levelStreamer->database().stats();
        report<<"\"level_stream\":{\"mode\":"<<int(levelStreamMode[0]-L'0')<<",\"registered\":"<<st.registered<<",\"current\":"<<st.current<<",\"adding\":"<<st.adding<<",\"removing\":"<<st.removing
            <<",\"present_objects\":"<<st.presentObjects<<",\"page_loads\":"<<st.pageLoads<<",\"page_evictions\":"<<st.pageEvictions<<",\"page_failures\":"<<st.pageFailures<<",\"resident_pages\":"<<st.residentPages
            <<",\"resident_page_bytes\":"<<st.residentBytes<<",\"peak_page_bytes\":"<<st.peakBytes<<",\"sphere_outliers\":"<<st.sphereOutliers<<",\"duplicate_inserts\":"<<st.duplicateInserts<<",\"absent_removals\":"<<st.absentRemovals
            <<",\"db_updates\":"<<db.updates<<",\"levels_added\":"<<db.added<<",\"levels_removed\":"<<db.removed<<",\"objects_inserted\":"<<db.objectsInserted<<",\"objects_removed\":"<<db.objectsRemoved
            <<",\"deferred_for_page\":"<<db.deferredForPage<<",\"interrupted_adds\":"<<db.interruptedAdds<<",\"leftover_warnings\":"<<db.leftoverWarnings<<",\"invalid_queries\":"<<db.invalidQueries
            <<",\"load_center\":["<<levelStreamer->camera().loadCenter[0]<<","<<levelStreamer->camera().loadCenter[1]<<","<<levelStreamer->camera().loadCenter[2]<<"],\"level_load_radius\":"<<levelStreamer->database().loadRadius()
            <<",\"levels\":[";
        for(size_t i=0;i<streamedPages.size();++i)report<<(i?",":"")<<"{\"name\":"<<jsonString(streamedPages[i].name)<<",\"present\":"<<streamedPages[i].presentCount<<",\"objects\":"<<streamedPages[i].page->objects.size()<<"}";
        report<<"],\"gpu_mesh_bytes\":"<<regionStats.meshBytes<<",\"gpu_texture_bytes\":"<<regionStats.textureBytes<<",\"budget_evictions\":"<<regionStats.budgetEvictions<<",\"not_inserted\":"<<regionStats.notInserted<<",\"tolerated_gaps\":"<<regionStats.toleratedGaps<<"},";
    }
    report<<"\"object_texture_uploads\":"<<regionStats.textureUploads<<",\"object_texture_evictions\":"<<regionStats.textureEvictions<<",\"object_effect_evictions\":"<<regionStats.effectEvictions<<",\"terrain_culled\":"<<terrainCulled<<",\"terrain_uploads\":"<<terrainUploads<<",\"terrain_evictions\":"<<terrainEvictions<<",\"resident_terrain\":"<<residentTerrain.size()<<",\"culled_instances\":"<<regionStats.culledInstances<<",\"mesh_uploads\":"<<regionStats.meshUploads<<",\"mesh_evictions\":"<<regionStats.meshEvictions<<",\"frame\":"<<frame<<",\"time\":"<<frame*0.375f<<",\"object_cached_meshes\":"<<regionStats.cachedMeshes<<",\"object_cached_textures\":"<<regionStats.cachedTextures<<",\"object_cached_effects\":"<<regionStats.cachedEffects<<",\"scene\":";
    report<<"{\"instances\":"<<instances.size()<<",\"chunks\":"<<chunks<<",\"draws\":"<<draws<<",\"vertices\":"<<vertices<<",\"triangles\":"<<triangles<<",\"cached_effects\":"<<effects.size()<<",\"cached_textures\":"<<textures.size()<<",\"covered_pixels\":"<<covered<<",\"object_instances_drawn\":"<<regionStats.instances<<",\"object_subsets_drawn\":"<<regionStats.subsets<<",\"unsupported_object_subsets\":"<<regionStats.unsupportedSubsets<<",\"missing_object_textures\":"<<regionStats.missingTextures<<",\"unresolved_object_instances\":"<<regionStats.unresolvedInstances<<",\"placement_sha256\":"<<jsonString(sha256(placementIdentity))<<",\"sha256\":"<<jsonString(sha256(pixels))<<"}";
    graphicsCheck(device->SetStreamSource(0,nullptr,0,0),"release world stream");graphicsCheck(device->SetIndices(nullptr),"release world indices");graphicsCheck(device->SetDepthStencilSurface(nullptr),"release world depth");
    std::cout<<"PASS assembled world terrain: "<<instances.size()<<" placements, "<<chunks<<" chunks, "<<draws<<" draws, "<<covered<<" pixels\n";
    report<<"}";
    if(region)std::cout<<"Region objects: "<<regionStats.instances<<" instances, "<<regionStats.subsets<<" subsets drawn with explicit experimental D3DX31 compiler; "<<regionStats.unsupportedSubsets<<" unsupported subsets, "<<regionStats.missingTextures<<" unresolved texture slots\n";
    }
}
}
