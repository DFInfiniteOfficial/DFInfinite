#include "object_type_request.hpp"
#include "mw_world.hpp"
#include "world_renderer_d3d9.hpp"
#include "../particle_forward.hpp"
#include "../frame_probe.hpp"
#include "../camera_layers.hpp"
#include "../camera_layer_d3d9.hpp"
#include "../legacy_tracer_d3d9.hpp"
#include "../spherical_light_d3d9.hpp"
#include "../projected_light_d3d9.hpp"
#include "../particle_bone_relations.hpp"
#include "particle_random.hpp"
#include "mw_profile.hpp"
#include "proxy_structs.gen.hpp"
#include <cstdio>
#include <cstdlib>
#include "mw_core.hpp"
#include "assembled_collision.hpp"
#include "../legacy_effect.hpp"
#include "../shader_definitions.hpp"
#include "../world_bindings.hpp"
#include "../material_resolution.hpp"
#include "../terrain_materials.hpp"
#include "../level.hpp"
#include "../world_transform.hpp"
#include "../scene_visibility.hpp"
#include "../asset_io.hpp"
#include "../animation_templates.hpp"
#include "../collision.hpp"
#include "../bitmap.hpp"
#include "../texture.hpp"
#include "misc_integration.hpp"
#include "ocean_state.hpp"
#include "unity_mirror.hpp"
#include "unity_mirror_effects.hpp"
#include "cloud_params.hpp"   // round 2 mirror planets: misc::planetPosition (013c5820)
#include "../environment_driver.hpp"   // DF64 admin time of day (private inf/aqk driver)
#include "admin_env.hpp"
#include "device_lost_gate.hpp"   // audit3 L3-04 minimal
#include "../animation_audio_controller.hpp"
#include <regex>
#include <chrono>
#include <cstdio>
#include <algorithm>
#include <cmath>
#include <set>
#include <unordered_map>
namespace df64::mw {
namespace {
using Mat=std::array<float,16>;
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){float s=0;for(int k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
// D3DXMatrixPerspectiveFovLH (row-vector convention, as the scene/effects use).
Mat perspective(float fov,float aspect,float zn,float zf){
    const float h=1.0f/std::tan(fov*.5f),w=h/aspect;Mat m{};
    m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;
}
// View = inverse(Rotation(q) * Translation(eye)).
Mat viewMatrix(const std::array<float,3>& eye,const std::array<float,4>& q0){
    float x=q0[0],y=q0[1],z=q0[2],w=q0[3];const float n=std::sqrt(x*x+y*y+z*z+w*w);if(n>0){x/=n;y/=n;z/=n;w/=n;}else{x=y=z=0;w=1;}
    const float r00=1-2*(y*y+z*z),r01=2*(x*y+z*w),r02=2*(x*z-y*w);
    const float r10=2*(x*y-z*w),r11=1-2*(x*x+z*z),r12=2*(y*z+x*w);
    const float r20=2*(x*z+y*w),r21=2*(y*z-x*w),r22=1-2*(x*x+y*y);
    // rows of R are the camera axes (right, up, forward) in world space; view = transpose(R) with translation.
    Mat m{r00,r10,r20,0, r01,r11,r21,0, r02,r12,r22,0, 0,0,0,1};
    m[12]=-(eye[0]*r00+eye[1]*r01+eye[2]*r02);m[13]=-(eye[0]*r10+eye[1]*r11+eye[2]*r12);m[14]=-(eye[0]*r20+eye[1]*r21+eye[2]*r22);
    return m;
}
// D3DXMatrixRotationQuaternion / Translation / Scaling (row-vector convention, no normalization as D3DX).
Mat quaternionMatrix(float x,float y,float z,float w){
    return {1-2*(y*y+z*z),2*(x*y+z*w),2*(x*z-y*w),0, 2*(x*y-z*w),1-2*(x*x+z*z),2*(y*z+x*w),0, 2*(x*z+y*w),2*(y*z-x*w),1-2*(x*x+y*y),0, 0,0,0,1};
}
Mat translationMatrix(float x,float y,float z){return {1,0,0,0,0,1,0,0,0,0,1,0,x,y,z,1};}
Mat scalingMatrix(float x,float y,float z){return {x,0,0,0,0,y,0,0,0,0,z,0,0,0,0,1};}
}
struct GameWorld::Impl {
    UINT width=0,height=0;
    // Render backend (INTEGRATION_SLICE1.md) in the former api/device slot, so the device is still released last.
    // device/effects: D3D9 handles for the subsystems still on their own D3D9 paths (sky, clouds, actors, effects,
    // lights, first-person, FrameProbe); fetched once at construction, never per draw.
    std::unique_ptr<RenderBackend> backend;IDirect3DDevice9* device=nullptr;LegacyEffectCache* effects=nullptr;
    std::filesystem::path root=dataRoot(),port=portRoot();
    std::unique_ptr<WorldBindings> bindings;std::unique_ptr<ShaderDefinitions> shaders;std::unique_ptr<TerrainMaterials> materials;std::unique_ptr<ResourceCatalog> catalog;
    std::unique_ptr<render::ShaderSources> sources;
    using TerrainInstance=WorldTerrainInstance;
    std::vector<TerrainInstance> terrain;   // CPU placements (collision + renderer); terrain GPU residency is in the renderer
    struct CollisionPageStamp {std::weak_ptr<const Level> owner;std::vector<uint8_t> present;};
    std::map<std::string,CollisionPageStamp> collisionPages;
    std::unique_ptr<WorldLevelStreamer> levels;std::unique_ptr<WorldRenderer> renderer;LevelFrameClock levelClock;float viewDistance=1.f;
    std::unique_ptr<ActorDefinitions> definitions;std::unique_ptr<AnimationTemplates> templates;std::unique_ptr<ActorDispatch> actors;
    std::unique_ptr<ActorSpawner> spawner;std::unique_ptr<ResourceAssembleSpawnService> assemble;std::unique_ptr<visual::VisualSystem> visuals;std::unique_ptr<visual::VisualRenderer> actorRenderer;
    std::unique_ptr<ActorObjectRequests> objects;std::unique_ptr<WorldCollisionCatalog> collisionCatalog;std::unique_ptr<WorldCollision> collision;std::unique_ptr<ActorCollisionShapes> shapes;
    MsvcRand rand;std::unique_ptr<SpawnPlacementService> placement;
    std::map<uint64_t,ActorPlacement> streamPlacements;
    std::map<uint64_t,std::array<float,3>> bodyRenderPositions;   // 0133c740 render-only body positions (physics bodies)
    std::map<uint64_t,GameWorld::WavePose> wavePoses;   // [modern ocean round 7] wave visual (hull + everyone aboard): drawn pose only, never objectPose
    void applyWave(uint64_t guid,ActorPlacement& p)const{const auto w=wavePoses.find(guid);if(w==wavePoses.end())return;p.position=w->second.position;if(w->second.rotate)p.rotation=w->second.rotation;}
    bool visualRenderPoses=false;   // visualPose() answers the drawn pose (set by RenderPoseScope inside frame())
    struct RenderPoseScope {bool& flag;explicit RenderPoseScope(bool& f,bool on=true):flag(f){flag=on;}~RenderPoseScope(){flag=false;}RenderPoseScope(const RenderPoseScope&)=delete;RenderPoseScope& operator=(const RenderPoseScope&)=delete;};
    // DF64_DISTANCE_TIMER_PHYSICAL=1: the distance timer samples the physical (25 Hz) position instead of the drawn one.
    static bool distanceTimerPhysical(){static const bool yes=[](){char* p=nullptr;size_t n=0;_dupenv_s(&p,&n,"DF64_DISTANCE_TIMER_PHYSICAL");const bool v=p&&*p=='1';free(p);return v;}();return yes;}
    // DF64_FACING_LOG=1 (or DF64_PROFILE=1): stream actor drawn yaw vs movement direction, rate-limited.
    static bool facingLogEnabled(){static const bool yes=[](){char* p=nullptr;size_t n=0;_dupenv_s(&p,&n,"DF64_FACING_LOG");const bool v=p&&*p=='1';free(p);return v||PhaseProfile::enabled();}();return yes;}
    struct FacingTrack {std::array<float,3> from{};std::chrono::steady_clock::time_point at{};bool valid=false;};
    std::map<uint64_t,FacingTrack> facing;uint32_t facingLines=0;
    void facingLog(uint64_t guid,const ActorPlacement& v);
    std::map<uint64_t,std::string> actorDefinitions;std::map<uint64_t,std::pair<uint64_t,int32_t>> nodeInfo;std::map<std::string,std::shared_ptr<const phys::Shape>> queryShapes;std::set<uint64_t> hidden;
    std::unique_ptr<AssembledMeshCollisions> assembledCollisions;
    std::map<uint64_t,ActorTextureOverrides> textureOverrides;std::set<uint64_t> timerInactive;
    render::EnvironmentState environment;
    uint64_t frameIndex=0,localGuid=0;
    double propCacheReportAt=0;uint64_t propMeshUploads=0,propTextureUploads=0,propCacheEvictions=0;
    std::unique_ptr<particles::ParticleSystem> particleSystem;
    lights::Spheres sphericalLights;std::unique_ptr<lights::SphereRenderer> sphericalRenderer;
    lights::ProjectedLights projectedLights;std::unique_ptr<lights::ProjectedRenderer> projectedRenderer;
    void drawProjectedDx11(const Mat& view,const Mat& vp,bool staticOnly){
        try{const auto stats=renderer->drawProjected(projectedLights,view,vp,staticOnly);
            if(stats.invalidPalette)Unimplemented::get().report("projected light",361,"palette","instance palette outside0..2");
            for(const auto& reason:stats.reasons)Unimplemented::get().report("dx11 projected light draw",361,"light_volumes11",reason.first);
        }catch(const std::exception& e){Unimplemented::get().report("dx11 projected light draw",361,"light_volumes11",e.what());}
    }
    void drawProjected(const Mat& view,const Mat& vp,bool staticOnly){
        try{const auto stats=projectedRenderer->draw(projectedLights,view,vp,staticOnly);
            if(stats.invalidPalette)Unimplemented::get().report("projected light",361,"palette","instance palette outside0..2");
            for(const auto& reason:stats.reasons)Unimplemented::get().report("projected light draw",361,"original mesh/shader",reason.first);
        }catch(const std::exception& e){Unimplemented::get().report("projected light draw",361,"pass",e.what());}
    }
    std::unique_ptr<tracers::System> tracers;std::unique_ptr<tracers::Renderer> tracerRenderer;
    double tracerReportAt=0;uint64_t tracerDraws=0,tracerVertices=0;
    std::optional<tracers::Anchor> tracerAnchor(uint64_t guid){
        const auto* p=objects->anyPlacement(guid);if(!p)return std::nullopt;
        tracers::Anchor out;out.pose={p->position,p->rotation};out.retired=objects->retired(guid);
        out.bounds={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
        if(visuals->renderable(guid))for(const auto& part:visuals->object(guid).parts)if(part.mesh){
            const float scale=part.mesh->animated?.0254f:1.0f;
            for(const auto& position:part.mesh->positions){out.boundsPresent=true;for(size_t k=0;k<3;++k){const float v=position[k]*scale;out.bounds[k]=std::min(out.bounds[k],v);out.bounds[k+3]=std::max(out.bounds[k+3],v);}}
        }
        if(!out.boundsPresent)out.bounds={};return out;
    }
    ParticleBoneRelations particleBones;double lastParticleBoneLog=-1;unsigned particleBoneLogCount=0;
    std::unique_ptr<particles::ForwardRenderer> particleRenderer;
    particles::ForwardHost dx11ParticleHost;   // dx11: the same host callbacks, consumed by WorldRenderer::drawParticles
    double weatherReportAt=0;
    FrameProbe frameProbe;
    // Slice 2/3 (INTEGRATION_SLICE2_3.md): DX11 backend = no D3D9 device; the D3D9-only renderers (actors, first person,
    // lights, tracers, particles, D3D9 sky/clouds) are not created; frameDx11 draws them through the WorldRenderer.
    bool dx11=false;std::optional<double> frozenTotal;
    WorldFrameStats frameDx11(const SceneCamera& camera,double totalTime,double frameTime,double streamTotal,double streamDelta);
    // DF64_UNITY_MIRROR=1 (unity_mirror.hpp): null otherwise, and then nothing below runs.
    std::unique_ptr<unity_mirror::MirrorWriter> mirror;uint64_t mirrorHwnd=0,mirrorTarget=0;bool mirrorFailed=false,mirrorFirstPersonController=false,mirrorCameraUnderwater=false;
    // v1.5: mounted camera controller, last non-mount target (the rider fallback), render-lost frame sent, mapping name,
    // publish cap (DF64_UNITY_MIRROR_MAX_HZ), spawn serials, physics water state, persistent frame / lookup scratch.
    bool mirrorMounted=false,mirrorLostSent=false;uint64_t mirrorLastCharacter=0;std::wstring mirrorName;uint32_t mirrorMaxHz=0;
    std::chrono::steady_clock::time_point mirrorLastPublish{},mirrorLastUi{},mirrorFailureLogAt{};uint64_t mirrorFailureCount=0;
    std::unordered_map<uint64_t,uint32_t> mirrorSerial;uint32_t mirrorSerialCounter=0;std::function<int32_t(uint64_t)> mirrorWaterState;
    unity_mirror::Frame mirrorFrame;std::unordered_map<std::string,uint16_t> mirrorShaderIndex;/* v1.7 material shader table (per frame) */std::unordered_map<uint64_t,visual::VisualSystem::AttachmentLink> mirrorLinks;std::unordered_map<uint64_t,size_t> mirrorDrawnIndex[2];
    struct MirrorMeshInfo {std::weak_ptr<const StaticMesh> mesh;std::string name;std::vector<std::string> own;};   // v1.1 parts: resource path + material textures
    std::unordered_map<const StaticMesh*,MirrorMeshInfo> mirrorMeshes;
    bool mirrorDue(std::chrono::steady_clock::time_point& last){   // v1.5 publish cap
        if(!mirrorMaxHz)return true;const auto now=std::chrono::steady_clock::now();
        // W3-F (L3-13): last += period (unity_mirror::capDue), no longer last = now.
        return unity_mirror::capDue(last,now,std::chrono::duration_cast<std::chrono::steady_clock::duration>(std::chrono::microseconds(1000000/mirrorMaxHz)));}
    void mirrorNote(const char* what,const std::string& model,const char* reason){   // v1.5: counted, logged at most every 10 s
        ++mirrorFailureCount;const auto now=std::chrono::steady_clock::now();
        if(now>=mirrorFailureLogAt){mirrorFailureLogAt=now+std::chrono::seconds(10);
            logWarn("UnityMirror",std::to_string(mirrorFailureCount)+" mirror item(s) skipped so far; last: "+what+" "+model+": "+reason);}}
    void mirrorLost(){   // v1.5 header flag bit5: the client stopped rendering (DXGI device removed)
        if(!mirror||mirrorLostSent)return;mirrorLostSent=true;try{mirror->publishFlags(unity_mirror::header_flags::renderLost);}catch(...){}}
    // v1.2 mirror-only (DF64_UNITY_MIRROR_ONLY=1, DX11): world/actor/effect GPU draws skipped, UI drawn offscreen and shared.
    bool mirrorOnly=false,mirrorUiConfigured=false;std::vector<uint8_t> mirrorUiPixels;
    // Round 2 (mirror-only): frames the CLIENT draws in full (classic world + UI on its swapchain) although mirror-only is on:
    //  - client scenes: a streamed level page Unity has no copy of (the character creator zz_charcreator.lvl, W4-A the dungeon
    //    pages *_dungeon*.lvl; patterns DF64_UNITY_MIRROR_CLIENT_SCENES, default "charcreator,dungeon") -> the Unity child windows are hidden (SetWindowPos HIDE, no activation) while the eye is in it;
    //  - the Unity player this client launched is not running or has no window yet (crashed / closed / still starting):
    //    the game stays playable on the client's own renderer; the watchdog relaunches it (DF64_UNITY_PLAYER_RESTART, default
    //    3 times, 3 s after the exit) and the client hands the world back when the new player's window exists.
    // Header flag bit6 (clientScene) marks those frames. Unset patterns / no launched player: unchanged v1.5 behaviour.
    bool mirrorClientScene=false,mirrorChildrenHidden=false,mirrorPlayerUp=false,mirrorPlayerDownLogged=false,mirrorClientDrawing=false;
    bool mirrorCreatorScene=false;   // 2026-10-31 header bit7: the eye is inside the character creator page (Unity loads its creator scene)
    uint64_t mirrorWatchAt=0;unity_mirror::PlayerWatch mirrorWatch;
    std::unordered_map<uint64_t,uint32_t> mirrorLife;   // round 2: Java life states (DfMirrorLife bridge), copied per publish
    std::unordered_map<std::string,uint32_t> mirrorShaderUse;   // round 2: shader definition name -> shaderUse bits
    uint32_t mirrorShaderUseFor(const std::string& name){
        if(name.empty())return 0;const auto found=mirrorShaderUse.find(name);if(found!=mirrorShaderUse.end())return found->second;
        uint32_t use=0;
        try{if(const auto* d=shaders->find(name)){const auto file=ResourceCatalog::normalizeName(d->effect());const auto& b=sources->file(file);
                use=unity_mirror::shaderUseOf(file,std::string(reinterpret_cast<const char*>(b.data()),b.size()));}}
        catch(const std::exception&){use=0;}   // unknown shader / source: unresolved (bit4 clear)
        mirrorShaderUse.emplace(name,use);return use;}
    bool mirrorClientFrame(){
        if(!mirror||!mirrorOnly)return false;
        namespace um=unity_mirror;const uint64_t now=GetTickCount64();bool playerDown=false;
        // W3-F (L3-06): playerWanted, not playerLaunched: a failed (re)launch leaves no process, which used to switch the
        // watchdog off and keep mirror-only on a black world for the session. Now it is a player that is down: the client draws.
        if(mirror->playerWanted()){
            if(!mirrorWatchAt||now-mirrorWatchAt>=500){mirrorWatchAt=now;mirrorWatch.budget=um::playerRestartBudgetFromProcess();
                const bool running=mirror->playerRunning();
                if(!running&&!mirrorPlayerDownLogged){mirrorPlayerDownLogged=true;
                    logWarn("UnityMirror",(mirror->playerLaunched()?"Unity player exited (code "+std::to_string(mirror->playerExitCode())+")":std::string("Unity player is not running (launch failed)"))
                        +"; the client draws the world until it is back"
                        +(mirrorWatch.restarts<mirrorWatch.budget?" (restart in "+std::to_string(mirrorWatch.currentDelayMs()/1000)+" s)":std::string(" (no restart: DF64_UNITY_PLAYER_RESTART budget used)")));}
                if(mirrorWatch.tick(running,now)){
                    const auto e=mirror->relaunchPlayer(mirror->windowWidth(),mirror->windowHeight());mirrorWatch.launchResult(e.empty());
                    if(e.empty()){logInfo("UnityMirror","Unity player restarted ("+std::to_string(mirrorWatch.restarts)+"/"+std::to_string(mirrorWatch.budget)+")");
                        mirrorUiRenew("Unity player relaunched");}   // W3-F (L3-07): a player that died inside its copy left the keyed mutex abandoned
                    else if(mirrorWatch.failedLaunches==1||mirrorWatch.restarts>=mirrorWatch.budget)   // logged once (+ once when the budget is used)
                        logWarn("UnityMirror","Unity player restart failed: "+e+(mirrorWatch.restarts<mirrorWatch.budget?" (retrying with back-off, next in "+std::to_string(mirrorWatch.currentDelayMs()/1000)+" s)":std::string(" (restart budget used; the client keeps drawing the world)")));}
                const bool up=running&&um::MirrorWriter::hasForeignChild(mirrorHwnd);
                if(up&&!mirrorPlayerUp&&mirrorPlayerDownLogged){mirrorPlayerDownLogged=false;logInfo("UnityMirror","Unity player window is back; mirror-only resumed");}
                mirrorPlayerUp=up;
                if(mirrorChildrenHidden)um::MirrorWriter::setForeignChildrenVisible(mirrorHwnd,false);}   // a restarted player's new window stays hidden too
            playerDown=!mirrorPlayerUp;}
        if(mirrorClientScene!=mirrorChildrenHidden){mirrorChildrenHidden=mirrorClientScene;
            const auto n=um::MirrorWriter::setForeignChildrenVisible(mirrorHwnd,!mirrorChildrenHidden);
            logInfo("UnityMirror",std::string(mirrorChildrenHidden?"client scene: Unity window(s) hidden, the client draws the frame":"client scene left: Unity window(s) shown, mirror-only resumed")+" ("+std::to_string(n)+" window(s))");}
        mirrorClientDrawing=mirrorClientScene||playerDown;return mirrorClientDrawing;
    }
    bool mirrorUiBegin(){
        if(!mirrorOnly)return false;
        if(backend->mirrorUiBegin())return true;
        mirrorOnly=false;logWarn("UnityMirror","mirror-only off: the backend has no UI target; drawing the world as usual");return false;
    }
    // The backend's UI share -> header UI fields (uiGeneration = generation; the CPU block is opened once, per-pid name).
    void mirrorUiApply(uint32_t generation){
        namespace um=unity_mirror;const auto info=backend->mirrorUiInfo();const bool hadBlock=mirror->ui().mode==um::ui_mode::cpu;
        um::MirrorWriter::UiInfo ui;ui.mode=info.mode;ui.width=info.width;ui.height=info.height;ui.name=info.name;ui.flags=um::ui_flags::mirrorOnly|(info.keyedMutex?um::ui_flags::keyedMutex:0u);ui.textureCount=info.textureCount;
        ui.generation=generation;
        if(ui.mode==um::ui_mode::cpu){ui.pitch=ui.width*4;if(!hadBlock){const auto e=mirror->openUiBlock(ui.width,ui.height,um::mirrorUiBlockName().c_str());if(!e.empty()){logWarn("UnityMirror","UI block: "+e);ui.mode=um::ui_mode::none;}}}
        mirror->setUi(ui);}
    // W3-F (L3-07 / L5-03 client half): new shared UI textures under a new name + uiGeneration+1 (Unity reopens on the change).
    void mirrorUiRenew(const char* why){
        namespace um=unity_mirror;
        if(!mirror||!mirrorUiConfigured||mirror->ui().mode!=um::ui_mode::sharedTexture)return;
        const uint32_t generation=mirror->ui().generation+1;
        if(!backend->mirrorUiRecreate(generation))return;
        mirrorUiApply(generation);logInfo("UnityMirror",std::string("UI share renewed (")+why+"): uiGeneration "+std::to_string(generation)+", "+mirror->ui().name);}
    void mirrorUiFinish(){
        namespace um=unity_mirror;
        if(!mirrorUiConfigured){mirrorUiConfigured=true;mirrorUiApply(0);}
        const bool cpu=mirror->ui().mode==unity_mirror::ui_mode::cpu;
        // v1.5: shared at most DF64_UNITY_MIRROR_MAX_HZ (the game window still gets every UI frame); shared-texture images
        // alternate between the two textures (image n -> texture n % 2), the copy never waits for Unity.
        const bool share=mirrorDue(mirrorLastUi);const uint32_t texture=share?mirror->nextUiTexture():RenderBackend::kMirrorUiNoShare;
        if(backend->mirrorUiEnd(cpu&&share?&mirrorUiPixels:nullptr,texture))mirror->publishUi(cpu?mirrorUiPixels.data():nullptr);
        if(backend->mirrorUiAbandoned())mirrorUiRenew("keyed mutex abandoned");   // W3-F (L3-07): WAIT_ABANDONED = recreate, never "busy"
    }
    void mirrorPublish(const SceneCamera& camera,float nearPlane,float farPlane,const render::EnvironmentLighting& lighting,const std::vector<WorldActor>& placed,const std::vector<WorldActor>& firstPersonPlaced,double totalTime);
    // v1.3 effects (mirror only): particles evaluated with the original vertex-shader laws, glows, lights, tracers, blood.
    std::vector<std::array<float,4>> mirrorLaunches;
    void mirrorEffects(unity_mirror::Frame::Effects& out,const render::EnvironmentLighting& lighting,double totalTime);
    // v1.3 mirror-only: the tracer simulation of WorldRenderer::drawTracers (order, visibility, model update) without the draw.
    void mirrorTracerUpdate(const SceneCamera& camera,double totalTime){
        std::vector<tracers::System::Entry*> ordered;for(auto& item:tracers->entries())ordered.push_back(&item.second);
        std::sort(ordered.begin(),ordered.end(),[](const auto* a,const auto* b){return a->order<b->order;});
        for(auto* entry:ordered){if(!(objects->placement(entry->anchor)!=nullptr&&visuals->visible(entry->anchor)))continue;entry->model.update(frameIndex,totalTime,camera.rotation);}
    }
    std::optional<ActorMatrix> particleBoneFrame(uint64_t guid,const std::string& name){
        if(!actors->contains(guid))return std::nullopt;const auto* actorPlacement=objects->placement(guid);if(!actorPlacement)return std::nullopt;
        const auto& bones=actors->mesh(guid)->bones;size_t index=bones.size();
        for(size_t i=0;i<bones.size();++i)if(animationName(bones[i].nameBytes,64)==name){index=i;break;}
        const auto pose=visuals->pose(guid);if(index>=pose.size())return std::nullopt;
        auto placed=*actorPlacement;const auto stream=streamPlacements.find(guid);if(stream!=streamPlacements.end())placed=stream->second;
        return actorMultiply(pose[index],actorMultiply(actorContainerScale(),visuals->world(guid,placed)));
    }
    std::function<void()> overlay,onLost;
    // audit3 L3-02: one actor whose animation advance throws keeps its last pose and is reported once; the frame goes on.
    std::set<uint64_t> actorAdvanceFailed;
    void advanceActors(double totalTime,double frameTime){
        for(const auto& [guid,key]:actorDefinitions){
            (void)key;if(!objects->placement(guid) || !visuals->renderable(guid))continue;
            try{visuals->advanceActor(guid,totalTime,frameTime,!timerInactive.count(guid));}
            catch(const std::exception& e){if(actorAdvanceFailed.insert(guid).second){
                logWarn("GameWorld","actor "+std::to_string(guid)+" animation advance failed (last pose kept, reported once): "+e.what());
                Unimplemented::get().report("actor animation",0,actorDefinitions.count(guid)?actorDefinitions.at(guid):std::string(),e.what());}}
        }
    }
    // audit3 L3-04 minimal: lost-device frames (device_lost_gate.hpp); the window title carries the restart prompt.
    HWND window=nullptr;DeviceLostGate lostGate;
    void deviceLostFrame(bool levelTicked){
        lostGate.lostFrame(levelTicked,[this](const std::string& text){
                logError("GameWorld",text);Unimplemented::get().report("device",0,"graphics device lost",text);
                if(window&&IsWindow(window)){const int n=GetWindowTextLengthW(window);std::wstring t(static_cast<size_t>(n)+1,L'\0');t.resize(static_cast<size_t>(GetWindowTextW(window,t.data(),n+1)));
                    SetWindowTextW(window,(t+L" - graphics device lost, restart the client").c_str());}},
            [](const std::string& text){logWarn("GameWorld",text);});
    }
    // Ids 0x80000..0xfffff of the hint's node/space, unchanged for the first 0x80000 allocations; after that the counter
    // cycles inside the same local range (reusing the oldest stand-in ids) instead of wrapping into 0..0x7ffff, where
    // server and Java objects of the same node/space live.
    // ---- DF64_TEST_WEATHER (local preview only, off when unset): a client-side 0x233 render box built from the Java rain
    // (iua) / snow (ead) atom values and their intensity laws, dispatched through the same ParticleSystem path as the server's,
    // kept on the camera every frame. rain|snow|storm[:0..1] holds one state; cycle steps rain 0.2..1.0, storm, snow 0.2..1.0
    // and loops (DF64_TEST_WEATHER_INTERVAL seconds per step, default 30). The weather module also gets a matching local
    // cloud cover (rain 0.6, storm 0.95, snow 0.6) so it reacts as to server weather; nothing is sent to the server.
    struct TestWeatherStep {int kind=0;float amount=0;bool storm=false;};   // kind 1 rain, 2 snow
    std::vector<TestWeatherStep> testSteps;bool testCycle=false;float testInterval=30;size_t testIndex=0;double testStepStart=-1;uint64_t testGuid=0;bool testFailed=false;
    void testWeatherInit(){char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,"DF64_TEST_WEATHER")!=0||!v)return;std::string raw=v;free(v);
        for(auto& c:raw)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));if(raw.empty()||raw=="0"||raw=="off")return;
        char* iv=nullptr;if(_dupenv_s(&iv,&n,"DF64_TEST_WEATHER_INTERVAL")==0&&iv){const float s=static_cast<float>(std::atof(iv));free(iv);if(s>=1&&s<=3600)testInterval=s;}
        if(raw=="cycle"){testCycle=true;for(float a:{.2f,.4f,.6f,.8f,1.f})testSteps.push_back({1,a,false});testSteps.push_back({1,1.f,true});for(float a:{.2f,.4f,.6f,.8f,1.f})testSteps.push_back({2,a,false});}
        else{const auto colon=raw.find(':');const auto kind=raw.substr(0,colon);float amount=kind=="storm"?1.f:.6f;if(colon!=std::string::npos)amount=std::clamp(static_cast<float>(std::atof(raw.c_str()+colon+1)),0.f,1.f);
            if(kind=="rain")testSteps.push_back({1,amount,false});else if(kind=="snow")testSteps.push_back({2,amount,false});else if(kind=="storm")testSteps.push_back({1,amount,true});
            else{logWarn("GameWorld","DF64_TEST_WEATHER ignored (rain|snow|storm[:0..1]|cycle): "+raw);return;}}
        logInfo("GameWorld",std::string("TEST WEATHER (local only, not from the server): ")+(testCycle?"cycle rain 0.2..1.0, storm, snow 0.2..1.0, "+std::to_string(int(testInterval))+" s per step":raw));}
    static std::string testStepName(const TestWeatherStep& s){const char* level=s.amount<=.3f?"light":s.amount<=.5f?"moderate":s.amount<=.7f?"medium":s.amount<=.9f?"heavy":"maximum";
        char amount[16];std::snprintf(amount,sizeof amount,"%.1f",s.amount);return s.storm?std::string("storm (")+amount+")":std::string(level)+(s.kind==1?" rain (":" snow (")+amount+")";}
    void testWeatherRemove(){weatherBoxRemove(testGuid);}
    void weatherBoxRemove(uint64_t& guid){if(!guid)return;particleSystem->forget(guid);ObjectRemoveRequest r;r.objectGuid=guid;r.mode=2;(void)objects->remove(r);guid=0;}
    void testWeatherCreate(const TestWeatherStep& s,const std::array<float,3>& eye){if(!weatherBoxCreate(s,eye,testGuid,"TEST WEATHER"))testFailed=true;}
    bool weatherBoxCreate(const TestWeatherStep& s,const std::array<float,3>& eye,uint64_t& guid,const char* label){
        namespace px=mw::px;px::P563_aqo p;p.bT=newGuid(0);p.aPz=1;   // create; every field of the atom (update() applies them all on create)
        const auto lerp=[](float a,float b,float t){return a+(b-a)*t;};const auto lerpInt=[](int a,int b,float t){return static_cast<int32_t>(static_cast<float>(a)+static_cast<float>(b-a)*t);};
        // The Java atom sends every field of its aqo request; unset ones keep aqo's defaults (aqo.java: colours BRIGHT_WHITE,
        // vectors ZERO, textures "", floats 0). Snow (ead) never sets the impact fields, so they go out as those defaults.
        p.MainColor=mw::ColorRGBA{1,1,1,1};p.ImpactStartColor=mw::ColorRGBA{1,1,1,1};p.ImpactEndColor=mw::ColorRGBA{1,1,1,1};p.TextureRepeat=p.TextureScale=p.TextureScrollSpeed=mw::Vec2{0,0};
        p.ImpactTextureStartScale=p.ImpactTextureEndScale=mw::Vec2{0,0};p.MainTexture=std::string();p.ImpactTexture=std::string();p.ImpactLifeTime=0;p.OffsetValues=mw::Vec3{0,0,0};
        const float a=s.amount;p.Position=mw::Vec3{eye[0],eye[1],eye[2]};p.StartingDirection=mw::Vec3{0,-1,0};p.MaxWindLerp=.5f;p.UseWindInfluence=false;p.UpdateAllLinesEveryFrame=false;p.UseCollisionTest=true;
        if(s.kind==1){   // iua.ayf + aye (rain): sfx_rain_drip_04, impacts, rays lerp(100,500,a)
            p.aPA=0;p.MainTexture=std::string("sfx_rain_drip_04.dds");p.ImpactTexture=std::string("sfx_rain_splash_03.dds");p.UseImpact=true;p.MainColor=mw::ColorRGBA{1.f,.61567f,.5764f,.572f};
            p.TextureRepeat=mw::Vec2{1,lerp(8,8,a)};p.NumberOfRays=lerpInt(100,500,a);p.TextureScale=mw::Vec2{.18f,lerp(.1f,.5f,a)};p.TextureScrollSpeed=mw::Vec2{0,lerp(-1.8f,-2.7f,a)};
            p.MaxParticleSwingFrequency=lerp(.1f,1.1f,a);p.MaxParticleSwingRadius=lerp(.1f,2.f,a);p.ImpactLifeTime=3;p.ImpactTextureStartScale=mw::Vec2{.1f,.1f};p.ImpactTextureEndScale=mw::Vec2{.25f,.25f};
            p.OffsetValues=mw::Vec3{20,50,20};p.ImpactStartColor=mw::ColorRGBA{1,1,1,1};p.ImpactEndColor=mw::ColorRGBA{0,1,1,1};p.NumParticlesPerLine=1;}
        else{   // ead (snow): sfx_snow_flake_01, 300 rays, per line lerp(2,20,a)
            p.aPA=1;p.MainTexture=std::string("sfx_snow_flake_01.dds");p.NumberOfRays=300;p.UseImpact=false;p.MainColor=mw::ColorRGBA{1,1,1,1};p.OffsetValues=mw::Vec3{20,30,20};
            p.TextureRepeat=mw::Vec2{1,1};p.TextureScale=mw::Vec2{lerp(.1f,.18f,a),lerp(.1f,.18f,a)};p.TextureScrollSpeed=mw::Vec2{.4f,-.01f};
            p.MaxParticleSwingFrequency=lerp(.2f,.4f,a);p.NumParticlesPerLine=lerpInt(2,20,a);p.MaxParticleSwingRadius=lerp(5.f,7.f,a);}
        const auto before=Unimplemented::get().latest("particles",px::P563_aqo::kId).second;const auto record=p.to();
        if(!particleSystem->dispatch(*record)||!particleSystem->owns(p.bT)){const auto after=Unimplemented::get().latest("particles",px::P563_aqo::kId);
            logWarn("GameWorld",std::string(label)+": the local "+std::string(s.kind==1?"rain":"snow")+" render box was refused: "+(after.second>before?after.first:std::string("particle host not ready (no engine insertion callback yet)"))+"; retrying at the next step");return false;}
        guid=p.bT;return true;}
    void testWeatherTick(const std::array<float,3>& eye,double totalTime){
        if(testSteps.empty())return;
        if(testStepStart<0||(totalTime-testStepStart>=testInterval&&(testCycle||!testGuid))){   // fixed mode: retry a refused box once per interval
            if(testStepStart>=0&&testCycle)testIndex=(testIndex+1)%testSteps.size();
            testStepStart=totalTime;testFailed=false;const auto& s=testSteps[testIndex];
            testWeatherRemove();testWeatherCreate(s,eye);
            if(renderer)renderer->testWeatherSky(s.storm?.95f:.6f,s.storm?.9f:s.kind==1?.75f:.5f);
            logInfo("GameWorld",std::string("TEST WEATHER ")+(testCycle?"cycle":"fixed")+": "+testStepName(s)+" (local only)");}
        weatherBoxFollow(testGuid,eye);}
    void weatherBoxFollow(uint64_t& guid,const std::array<float,3>& eye){
        if(!guid)return;   // follow the camera (the Java atom is attached to the camera)
        auto found=particleSystem->emitters().find(guid);if(found==particleSystem->emitters().end()){guid=0;return;}
        if(auto* box=std::get_if<particles::BoxState>(&found->second.data))box->parameters.position={eye[0],eye[1],eye[2]};
        ObjectMovementRequest move;move.objectGuid=guid;move.mode=move_modes::setAbsolute;move.position={eye[0],eye[1],eye[2]};(void)objects->move(move);}
    // ---- DF64 admin tools (admin_env.txt; NOT original; local render only, nothing is sent to the server) ----
    // Time of day: a private EnvironmentClientDriver (the port of the Java inf/aqk environment client) is evaluated afresh at
    // the shown hour into its own EnvironmentState; while the override shows, the renderer and the Unity mirror read that
    // state instead of the Java-fed one (it carries the default timeline: the server's area / weather timeline is not in
    // it). A change eases over ~1 s along the shorter way round the clock; "off" eases back to the game's hour, then the
    // Java state is used again. Weather: a cloud cover patched into the active atmosphere object for the frame only, a
    // local rain box (the DF64_TEST_WEATHER atom laws) and the mirror's rain / storm values; the weight eases over 1 s.
    struct AdminSky {
        bool loadTried=false;std::unique_ptr<render::EnvironmentData> data;double gameSecondsPerReal=8;
        std::unique_ptr<render::EnvironmentState> state;double shown=-1,from=0,rampStart=-1;float target=-1;bool returning=false;
        float cameraNear=0,cameraFar=1;render::EnvGuid cameraGuid=0;
        float weight=0,cover=0,thickness=0,rain=0,storm=0;double lastTime=-1;
        uint64_t rainGuid=0;int rainKey=-1;double rainRetryAt=0;
    } adminSky;
    render::EnvironmentState& activeEnvironment(){return adminSky.state?*adminSky.state:environment;}
    static double wrapHour(double h){h=std::fmod(h,24.0);if(h<0)h+=24;return h>=24?0:h;}
    static double hourDelta(double from,double to){double d=std::fmod(to-from,24.0);if(d>12)d-=24;else if(d<-12)d+=24;return d;}
    bool adminLoad(){
        if(adminSky.data)return true;if(adminSky.loadTried)return false;adminSky.loadTried=true;
        try{const auto path=portRoot()/L"out"/L"assets"/L"environment_data.bin";
            adminSky.data=std::make_unique<render::EnvironmentData>(render::readEnvironmentData(readAsset(path)));
            if(adminSky.data->realSecondsInGametimeSeconds>0&&std::isfinite(adminSky.data->realSecondsInGametimeSeconds))adminSky.gameSecondsPerReal=adminSky.data->realSecondsInGametimeSeconds;
            logInfo("AdminEnv","time of day override: "+path.string()+" ("+std::to_string(adminSky.data->defaultRecords.size())+" default records, "+std::to_string(adminSky.gameSecondsPerReal)+" game s per s)");return true;}
        catch(const std::exception& e){adminSky.data.reset();logWarn("AdminEnv",std::string("time of day override unavailable: ")+e.what());return false;}
    }
    double gameHour(double totalTime)const{return wrapHour((50400.0+totalTime*adminSky.gameSecondsPerReal)/3600.0);}   // ejd.D
    std::unique_ptr<render::EnvironmentState> adminEvaluate(double hour){
        auto st=std::make_unique<render::EnvironmentState>();render::EnvironmentClientDriver driver(*adminSky.data);
        adminSky.cameraGuid=driver.cameraGuid();st->requests().camera(driver.cameraGuid(),adminSky.cameraNear,adminSky.cameraFar);driver.cameraReady(true);
        const double k=adminSky.gameSecondsPerReal,day=86400.0/k,lead=1800.0/k+0.5;   // lead: the stardome fade (1800 game s) is complete at `at`
        double at=(hour*3600.0-50400.0)/k;while(at<lead+1)at+=day;
        for(int pass=0;pass<3;++pass)(void)st->dispatch(driver.tick(at-lead));   // create / bind / first tick (world_terrain_scene order)
        (void)st->dispatch(driver.tick(at));
        return st;
    }
    void adminSkyTick(double totalTime,const std::array<float,3>& eye){
        const auto& s=admin::current();
        const float dt=adminSky.lastTime<0?0.f:static_cast<float>(std::clamp(totalTime-adminSky.lastTime,0.0,0.25));adminSky.lastTime=totalTime;
        if((s.timeOn()||adminSky.state)&&adminLoad()){
            const double real=gameHour(totalTime);
            if(s.timeOn()){
                if(!adminSky.state||adminSky.returning||adminSky.target!=s.hour){adminSky.from=adminSky.state?adminSky.shown:real;adminSky.target=s.hour;adminSky.rampStart=totalTime;adminSky.returning=false;}}
            else if(!adminSky.returning){adminSky.from=adminSky.shown;adminSky.rampStart=totalTime;adminSky.returning=true;adminSky.target=-1;}
            const double to=adminSky.returning?real:double(adminSky.target);
            const double p=std::clamp(totalTime-adminSky.rampStart,0.0,1.0),e=p*p*(3-2*p);
            const double hour=wrapHour(adminSky.from+hourDelta(adminSky.from,to)*e);
            if(!adminSky.state||std::fabs(hourDelta(adminSky.shown,hour))>1e-4){
                try{adminSky.state=adminEvaluate(hour);adminSky.shown=hour;}
                catch(const std::exception& ex){logWarn("AdminEnv",std::string("time of day override failed: ")+ex.what());adminSky.state.reset();adminSky.data.reset();adminSky.returning=false;}}
            if(adminSky.returning&&p>=1){adminSky.state.reset();adminSky.returning=false;adminSky.shown=-1;}
        }
        const auto approach=[dt](float& v,float to){v+=std::clamp(to-v,-dt,dt);};   // a full 0..1 change in 1 s
        // [storm swells 2026-10-28] modern ocean: the SERVER's sea state (storm 0..1 of the [ocean] ramp, ocean_state.hpp stormNow)
        // is the weather the player sees when the admin weather is off - overcast, rain, and a storm with the big swells (the server
        // ramps it over ~45 s, so this follows smoothly). Normal servers: stormNow() is 0, nothing changes.
        const float seaStorm=ocean::stormNow();const bool seaOn=!s.weatherOn()&&seaStorm>0.02f;
        if(seaOn){
            const float i=seaStorm,st=std::clamp((i-.45f)/.5f,0.f,1.f);
            const float cover=.5f+.5f*i,thickness=.6f+.3f*i,rain=i>.08f?.25f+.75f*i:0.f,storm=st*st*(3-2*st);
            if(adminSky.weight<=0){adminSky.cover=cover;adminSky.thickness=thickness;adminSky.rain=rain;adminSky.storm=storm;}
            else{approach(adminSky.cover,cover);approach(adminSky.thickness,thickness);approach(adminSky.rain,rain);approach(adminSky.storm,storm);}
        }
        else if(s.weatherOn()){
            const float i=s.intensity;float cover=.05f,thickness=.2f,rain=0,storm=0;
            switch(s.weather){
            case admin::weather_kind::cloud:cover=.35f+.55f*i;thickness=.4f+.4f*i;break;
            case admin::weather_kind::rain:cover=.6f+.3f*i;thickness=.7f+.2f*i;rain=i>0?.2f+.8f*i:0.f;break;
            case admin::weather_kind::storm:cover=.9f+.1f*i;thickness=.9f;rain=.6f+.4f*i;storm=i;break;
            default:break;}
            if(adminSky.weight<=0){adminSky.cover=cover;adminSky.thickness=thickness;adminSky.rain=rain;adminSky.storm=storm;}   // the weight eases it in
            else{approach(adminSky.cover,cover);approach(adminSky.thickness,thickness);approach(adminSky.rain,rain);approach(adminSky.storm,storm);}
        }
        approach(adminSky.weight,(s.weatherOn()||seaOn)?1.f:0.f);
        if(renderer)renderer->adminWeatherActive(adminSky.weight>0);
        // Local rain render box (the classic view; the mirror reads the values directly): steps of 0.1, storm = maximum.
        int key=-1;TestWeatherStep step;
        if(adminSky.weight>=.5f&&adminSky.rain>.05f){const bool stormy=adminSky.storm>=.3f;const float amount=stormy?1.f:std::round(std::clamp((adminSky.rain-.2f)/.8f,0.f,1.f)*10.f)/10.f;
            key=(stormy?100:0)+static_cast<int>(amount*10.f+.5f);step.kind=1;step.amount=amount;step.storm=stormy;}
        if(key!=adminSky.rainKey||(key>=0&&!adminSky.rainGuid&&totalTime>=adminSky.rainRetryAt)){
            weatherBoxRemove(adminSky.rainGuid);adminSky.rainKey=key;
            if(key>=0&&!weatherBoxCreate(step,eye,adminSky.rainGuid,"ADMIN WEATHER"))adminSky.rainRetryAt=totalTime+5;}
        weatherBoxFollow(adminSky.rainGuid,eye);
    }
    // Cloud cover / thickness of the active atmosphere object for this frame's collection; restored when the frame ends
    // (Java's environment requests are dispatched outside the frame).
    struct AdminCoverPatch {render::AtmosphereObject* a=nullptr;float cover=0,thickness=0;
        ~AdminCoverPatch(){if(a){a->cloudCover=cover;a->cloudThickness=thickness;}}};
    void adminCover(AdminCoverPatch& patch){
        if(adminSky.weight<=0)return;
        render::AtmosphereObject* last=nullptr;
        for(const auto& o:activeEnvironment().requests().registry().order())if(o->type==render::EnvObjectType::Atmosphere)last=static_cast<render::AtmosphereObject*>(o.get());
        if(!last)return;patch.a=last;patch.cover=last->cloudCover;patch.thickness=last->cloudThickness;const float w=adminSky.weight;
        last->cloudCover=std::clamp(patch.cover+(adminSky.cover-patch.cover)*w,0.f,1.f);last->cloudThickness=std::clamp(patch.thickness+(adminSky.thickness-patch.thickness)*w,0.f,1.f);
    }
    // W3-F (L3-14): the 19-bit local id space wraps after 524,288 allocations. The first pass is unchanged; after the wrap a
    // candidate still in use (actor, placement, node metadata, emitter) is skipped, and a reissued id loses any stale mirror life
    // state (a recycled GUID used to be published dead).
    uint64_t newGuid(uint64_t hint){
        for(uint32_t tries=0;;++tries){const uint64_t n=localGuid++;const uint64_t g=(hint&~0xfffffull)|(0x80000u|(n&0x7ffffu));
            if(n<0x80000u)return g;
            if(tries<64&&localGuidInUse(g))continue;
            if(mirror)unity_mirror::forgetLifeState(g);return g;}}
    bool localGuidInUse(uint64_t g)const{
        return actorDefinitions.count(g)||nodeInfo.count(g)||(objects&&objects->placement(g))||(particleSystem&&particleSystem->emitters().count(g));}
    bool isTerrainType(uint32_t typeId)const{const auto* b=bindings->find(typeId);return b && std::filesystem::path(b->mesh).extension()==".ter";}

    // ---------------- environment sky pass (SF3DEngine SFEnvironmentRenderManager 100dca50 [D] order: sky objects
    // before planets 100dd850, planets 100dce90, sky objects after planets 100dd900, hemisphere 100dd530).
    struct SkyAsset {bool ok=false;std::string why;GpuMesh gpu;std::vector<MeshSubsetRange> ranges;const ShaderDefinition* shader=nullptr;
        std::string textureName;GpuTexture texture;bool textureOk=false;};
    std::map<std::string,SkyAsset> skyAssets;
    std::unique_ptr<misc::CloudLayer> clouds;   // misc_dev cloud hemisphere (released before the device)
    static std::string firstStringAfter(const std::string& t,size_t at){
        if(at==std::string::npos)return {};
        static const std::regex value(R"rx(<SFString Value="([^"]*)")rx");std::smatch m;const std::string rest=t.substr(at);
        return std::regex_search(rest,m,value)?m[1].str():std::string();
    }
    SkyAsset& skyAsset(const std::string& xmlName){
        auto it=skyAssets.find(xmlName);if(it!=skyAssets.end())return it->second;
        SkyAsset a;
        try{
            std::string rel=xmlName;for(auto& c:rel){if(c=='\\')c='/';c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
            const auto bytes=readAsset(root/L"xml"/std::filesystem::u8path(rel));const std::string t(bytes.begin(),bytes.end());
            // RenderInformation: FileName/Normal (the active version of every sky/planet XML), GlobalShader, DefaultTextures Texture0.
            const auto fileAt=t.find("<FileName>");const auto normalAt=fileAt==std::string::npos?std::string::npos:t.find("<Normal>",fileAt);
            const auto meshName=firstStringAfter(t,normalAt);if(meshName.empty())throw std::runtime_error("no FileName/Normal mesh");
            std::filesystem::path mesh(meshName);if(ResourceCatalog::normalizeName(mesh.extension().string())==".x")mesh.replace_extension(".sfm");   // converted .X asset [I]
            const auto shaderName=firstStringAfter(t,t.find("<GlobalShader>"));
            a.shader=shaders->find(shaderName);if(!a.shader)throw std::runtime_error("shader definition absent: "+shaderName);
            a.textureName=firstStringAfter(t,t.find("<Texture0>"));
            const auto source=readStaticMesh(readAsset(root/L"mesh"/mesh));
            a.gpu=uploadMesh(device,prepareMesh(source));for(size_t i=0;i<source.materials.size();++i)a.ranges.push_back(meshSubsetRange(source,i));
            if(!a.textureName.empty()){
                const auto* r=resolveDdsTexture(*catalog,a.textureName);if(!r)r=catalog->byName("texture/"+ResourceCatalog::normalizeName(a.textureName));
                if(r){const auto tb=readAsset(root/r->name);const auto ext=ResourceCatalog::normalizeName(std::filesystem::path(r->name).extension().string());
                    a.texture=uploadTexture(device,tb.size()>=2&&tb[0]=='B'&&tb[1]=='M'?readBmp24(tb):ext==".tga"?readTga(tb):readTexture(tb));a.textureOk=true;}
                else Unimplemented::get().report("sky",0,xmlName,"texture not resolved: "+a.textureName);
            }
            a.ok=true;
            logInfo("GameWorld","sky asset "+xmlName+": mesh "+mesh.string()+", shader "+a.shader->name()+" ("+a.shader->effect()+"), texture "+a.textureName+(a.textureOk?"":" (missing)"));
        }catch(const std::exception& e){a.why=e.what();Unimplemented::get().report("sky",0,xmlName,std::string("sky/planet mesh not drawn: ")+e.what());}
        return skyAssets.emplace(xmlName,std::move(a)).first->second;
    }
    void drawSkyMesh(SkyAsset& a,const Mat& w,const SceneCamera& camera,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
        auto& owned=(*effects)[a.shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(device,*sources,a.shader->effect(),LegacyCompiler::ExperimentalD3DX31);owned->technique(a.shader->defaultTechnique());}
        auto& e=*owned;
        e.environmentLighting(lighting);
        if(e.declares("REPWorldMatrix"))e.matrix("REPWorldMatrix",w);
        if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",viewProj);
        if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",view);
        if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",projection);
        if(e.declares("REPEyePos"))e.vector3("REPEyePos",camera.eye);
        if(e.declares("REPWorldEyePos"))e.vector3("REPWorldEyePos",camera.eye);
        if(e.declares("REPCamDirection"))e.vector3("REPCamDirection",{view[2],view[6],view[10]});   // camera forward (third view column) [I]
        if(e.declares("REPTimeParams"))e.vector("REPTimeParams",{static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))});
        if(e.declares("REPObjectWorldPosition"))e.vector3("REPObjectWorldPosition",{w[12],w[13],w[14]});
        if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",a.textureOk?a.texture.base():nullptr);
        graphicsCheck(device->SetVertexDeclaration(a.gpu.declaration.Get()),"sky declaration");graphicsCheck(device->SetStreamSource(0,a.gpu.vertices.Get(),0,a.gpu.stride),"sky vertices");graphicsCheck(device->SetIndices(a.gpu.indices.Get()),"sky indices");
        for(const auto& r:a.ranges){UINT passes=0;graphicsCheck(e.get()->Begin(&passes,0),"sky effect");
            for(UINT pass=0;pass<passes;++pass){graphicsCheck(e.get()->BeginPass(pass),"sky pass");graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"sky draw");graphicsCheck(e.get()->EndPass(),"sky end pass");}
            graphicsCheck(e.get()->End(),"sky end effect");}
        if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",nullptr);
    }
    size_t drawSky(const SceneCamera& camera,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
        const auto& order=activeEnvironment().requests().registry().order();
        std::vector<const render::SkyObjectObject*> before,after;std::multimap<float,const render::PlanetObject*> planets;
        for(const auto& o:order){
            if(o->type==render::EnvObjectType::SkyObject){const auto* s=static_cast<const render::SkyObjectObject*>(o.get());
                auto& list=s->renderAfterPlanets?after:before;   // sorted by LogicalDistance, descending insertion
                auto at=list.begin();while(at!=list.end() && (*at)->logicalDistance>=s->logicalDistance)++at;list.insert(at,s);}
            else if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());planets.emplace(p->intensity,p);}   // 1007bd90: map keyed by Intensity
        }
        size_t drawn=0;const auto& eye=camera.eye;
        // 100dd9b0 [D]: world = Scaling(+0x34) * RotationQuaternion(+0x5c) * Translation(eye + Position(+0x6c)).
        const auto sky=[&](const render::SkyObjectObject* s){auto& a=skyAsset(s->xmlName);if(!a.ok)return;
            const Mat W=multiply(multiply(scalingMatrix(s->scale[0],s->scale[1],s->scale[2]),quaternionMatrix(s->rotation[0],s->rotation[1],s->rotation[2],s->rotation[3])),
                translationMatrix(eye[0]+s->position[0],eye[1]+s->position[1],eye[2]+s->position[2]));
            drawSkyMesh(a,W,camera,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;};
        for(const auto* s:before)sky(s);
        // 100dce90 [D]: world = RotationQuaternion(LocalRotation +0x84) * Translation(Distance +0x5c) *
        // RotationQuaternion(PlanetRotation +0x74) * Translation(eye); no scale is applied here.
        for(const auto& [intensity,p]:planets){(void)intensity;
            if(!p->visible)continue;   // [I] Visible (+0xd0) gate; the draw loop itself does not test it
            auto& a=skyAsset(p->xmlName);if(!a.ok)continue;
            const Mat W=multiply(multiply(multiply(quaternionMatrix(p->localRotation[0],p->localRotation[1],p->localRotation[2],p->localRotation[3]),translationMatrix(p->distance[0],p->distance[1],p->distance[2])),
                quaternionMatrix(p->planetRotation[0],p->planetRotation[1],p->planetRotation[2],p->planetRotation[3])),translationMatrix(eye[0],eye[1],eye[2]));
            drawSkyMesh(a,W,camera,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;}
        for(const auto* s:after)sky(s);
        // misc_dev CloudLayer: 013c5ec0 draw, 0129c460 fill, 013a4f50 REEnvCloudParams (misc_dev/MISC_IMPL.md).
        if(!clouds)clouds=std::make_unique<misc::CloudLayer>(misc::CloudAssets{device,root,sources.get(),shaders.get(),catalog.get()});
        drawn+=clouds->draw(activeEnvironment().requests().registry(),lighting,camera.eye,view,projection,totalTime,frameTime);
        return drawn;
    }
    void loadTerrain(){
        std::vector<std::filesystem::path> files;
        for(const auto& f:std::filesystem::directory_iterator(root/L"level"))if(f.is_regular_file()&&f.path().extension()==L".lvl")files.push_back(f.path());
        std::sort(files.begin(),files.end());
        std::map<std::string,std::array<float,6>> meshBoxes;
        for(const auto& path:files)for(const auto& o:readLevel(readAsset(path)).objects){
            const auto* b=bindings->find(o.typeId);if(!b || std::filesystem::path(b->mesh).extension()!=".ter")continue;
            if(o.space || o.flags!=1 || std::any_of(o.rotation.begin(),o.rotation.end(),[](float f){return f!=0;})){
                Unimplemented::get().report("terrain placement",o.typeId,b->mesh,"rotated/flagged terrain placement not supported by the terrain path");continue;}
            TerrainInstance t;t.placement=o;t.binding=b;
            auto it=meshBoxes.find(b->mesh);
            if(it==meshBoxes.end()){
                std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
                for(const auto& v:readTerrain(readAsset(root/L"mesh"/b->mesh)).vertices)for(size_t a=0;a<3;++a){box[a]=std::min(box[a],v.position[a]);box[a+3]=std::max(box[a+3],v.position[a]);}
                it=meshBoxes.emplace(b->mesh,box).first;
            }
            t.box=it->second;terrain.push_back(t);
        }
        logInfo("GameWorld",std::to_string(terrain.size())+" terrain placements");
    }
};
GameWorld::GameWorld(HWND window,int width,int height,bool waitForVSync,RenderBackendKind backend,const PostProcessSettings& post,int presentInterval,uint32_t anisotropy,const EnhancedSettings& enhanced):impl_(std::make_unique<Impl>()){
    auto& m=*impl_;m.width=static_cast<UINT>(std::max(width,64));m.height=static_cast<UINT>(std::max(height,64));
    m.window=window;{char raw[32]{};const DWORD n=GetEnvironmentVariableA("DF64_TEST_DEVICE_LOST",raw,sizeof(raw));
        if(n>0&&n<sizeof(raw)){m.lostGate.simulateFrom=DeviceLostGate::parseSimulate(raw);if(m.lostGate.simulateFrom>=0)logWarn("GameWorld","DF64_TEST_DEVICE_LOST: the device reads as lost from world frame "+std::to_string(m.lostGate.simulateFrom)+" (test hook)");}}
    // Device creation and the presentation/vertex-processing log lines are in the backend (unchanged text and order).
    m.backend=createRenderBackend(backend,RenderBackendCreateInfo{window,m.width,m.height,waitForVSync,presentInterval,anisotropy,backend==RenderBackendKind::DX11?enhanced:EnhancedSettings{}});
    m.dx11=backend==RenderBackendKind::DX11;m.viewDistance=m.dx11?enhanced.viewDistance:1.f;
    if(!m.dx11){auto* legacy=m.backend->d3d9();if(!legacy)throw std::runtime_error(std::string("render backend ")+renderBackendName(backend)+" has no world path yet");m.device=legacy->device;m.effects=legacy->effects;}
    m.bindings=std::make_unique<WorldBindings>(readAsset(m.port/L"out/assets/world_bindings.bin"));
    m.shaders=std::make_unique<ShaderDefinitions>(readAsset(m.port/L"out/assets/shader_definitions.bin"));
    m.materials=std::make_unique<TerrainMaterials>(readAsset(m.port/L"out/assets/terrain_materials.bin"));
    m.catalog=std::make_unique<ResourceCatalog>(readAsset(m.port/L"out/assets/archive_index.raw"));
    m.sources=std::make_unique<render::ShaderSources>(loadOriginalShaderSources());
    // Post stage (POST_PROCESS_IMPL.md) before any renderer compiles an effect: it may set the process-wide
    // SSAO_ENABLE / SHADER_MB_ENABLE effect macros exactly as 013cbcc0 does for every loaded effect.
    logInfo("GameWorld","post process: "+m.backend->createPostStage(WorldRenderData{m.root,m.bindings.get(),m.shaders.get(),m.materials.get(),m.catalog.get(),m.sources.get()},post));
    m.loadTerrain();
    WorldLevelStreamer::Options options;options.eventLog=m.port/L"reports/game_world_levels.jsonl";
    if(m.viewDistance>1.f)options.camera.create(500.f*m.viewDistance,1.3f,1.15f,0.025f);   // DF64_VIEW_DISTANCE: client streaming reach scales with the far plane
    m.levels=std::make_unique<WorldLevelStreamer>(m.root/L"level",options);
    if(m.dx11)logInfo("GameWorld","dx11 render options: fog "+std::string(enhanced.fog?"server":"OFF (DF64_FOG=0)")+", view distance x"+std::to_string(m.viewDistance).substr(0,4)+", gaia sky "+(enhanced.gaiaSky?"on":"off")+", gaia weather "+(enhanced.gaiaWeather?"on":"off"));
    RegionRendererOptions ro;ro.gapLog=m.port/L"reports/game_world_unsupported.jsonl";ro.tolerant=true;ro.gpuByteBudget=512ull<<20;ro.retainWithinBudget=true;
    m.renderer=m.backend->createWorldRenderer(WorldRenderData{m.root,m.bindings.get(),m.shaders.get(),m.materials.get(),m.catalog.get(),m.sources.get()},ro);
    m.testWeatherInit();
    if(unity_mirror::mirrorEnabledFromProcess()){   // DF64_UNITY_MIRROR=1 only; default: no mapping, no player
        m.mirror=std::make_unique<unity_mirror::MirrorWriter>();m.mirrorHwnd=reinterpret_cast<uint64_t>(window);
        // v1.5: DF64_UNITY_MIRROR_NAME (pid / Local\...); the default name already written by another live client -> per-PID name.
        m.mirrorName=unity_mirror::mirrorNameFromProcess();
        if(m.mirrorName==unity_mirror::kMappingName&&unity_mirror::MirrorWriter::mappingBusy(m.mirrorName.c_str())){
            m.mirrorName=unity_mirror::mirrorPerProcessName();logWarn("UnityMirror","Local\\DF64UnityMirror_v1 is being written by another client; using "+unity_mirror::asciiName(m.mirrorName));}
        const auto opened=m.mirror->open(m.mirrorName.c_str());
        if(!m.mirror->isOpen()){logWarn("UnityMirror","shared memory unavailable: "+opened);m.mirror.reset();}
        else{m.mirrorMaxHz=unity_mirror::mirrorMaxHzFromProcess();m.mirror->setPublishHz(m.mirrorMaxHz);
            logInfo("UnityMirror","writing "+unity_mirror::asciiName(m.mirrorName)+" (v1.5, "+std::to_string(m.mirror->slotCount())+" slot(s)) at most "
                +(m.mirrorMaxHz?std::to_string(m.mirrorMaxHz)+" Hz":std::string("every world frame"))+(opened.empty()?std::string():" ("+opened+")"));
            wchar_t* player=nullptr;size_t n=0;
            if(_wdupenv_s(&player,&n,L"DF64_UNITY_PLAYER")==0&&player&&*player){
                const std::wstring args=m.mirrorName==unity_mirror::kMappingName?std::wstring():L"-dfMirrorName "+m.mirrorName;
                const auto launched=m.mirror->launchPlayer(player,m.mirrorHwnd,m.width,m.height,args);
                if(launched.empty())logInfo("UnityMirror","Unity player started as a child of the game window ("+std::to_string(m.width)+"x"+std::to_string(m.height)+")");
                else{m.mirrorWatch.launchResult(false);   // W3-F (L3-06): mirror-only then draws the world on the client; the watchdog retries
                    logWarn("UnityMirror","DF64_UNITY_PLAYER: "+launched);}}
            free(player);
            logInfo("UnityMirror","client scenes (the client draws these pages itself): "+unity_mirror::clientScenePatternsFromProcess());
            if(unity_mirror::mirrorOnlyFromProcess()){   // v1.2 DF64_UNITY_MIRROR_ONLY=1
                if(m.dx11){m.mirrorOnly=true;logInfo("UnityMirror","DF64_UNITY_MIRROR_ONLY: world/actor/effect draws skipped, UI shared with Unity");}
                else logWarn("UnityMirror","DF64_UNITY_MIRROR_ONLY needs DF64_RENDER_BACKEND=dx11; the d3d9 client draws the world as usual");}}
    }
    m.definitions=std::make_unique<ActorDefinitions>(readAsset(m.port/L"out/assets/actor_definitions.bin"));
    m.templates=std::make_unique<AnimationTemplates>(readAsset(m.port/L"out/assets/animation_templates.bin"));
    m.actors=std::make_unique<ActorDispatch>();
    m.spawner=std::make_unique<ActorSpawner>(*m.actors,*m.definitions,m.root);
    // 0x20 spawns under a GUID from the engine GUID service (GUIDGen 0120b1c0, not recovered): local stand-in keeps the
    // node/space of the request GUID and numbers ids from 0x80000 [I].
    m.assemble=std::make_unique<ResourceAssembleSpawnService>(*m.spawner,*m.actors,*m.definitions,m.root,[this](uint64_t hint){
        return impl_->newGuid(hint);});
    m.visuals=std::make_unique<visual::VisualSystem>(*m.actors,*m.spawner,*m.definitions,*m.shaders,*m.catalog,*m.bindings,visual::VisualSystem::Host{});
    if(!m.dx11)m.actorRenderer=std::make_unique<visual::VisualRenderer>(m.device,*m.visuals,*m.catalog);
    m.objects=std::make_unique<ActorObjectRequests>(*m.actors);
    m.tracers=std::make_unique<tracers::System>(tracers::System::Host{
        [this](uint64_t id){return impl_->tracerAnchor(id);},[this](uint64_t hint){return impl_->newGuid(hint);}});
    const auto* tracerShader=m.shaders->find("shadertracer.xml");if(!tracerShader)throw std::runtime_error("original tracer shader definition absent");
    if(!m.dx11)m.tracerRenderer=std::make_unique<tracers::Renderer>(m.device,*m.sources,*tracerShader);
    m.objects->poseChanged([this](uint64_t id,const ActorPlacement& pose){impl_->tracers->capture(id,{pose.position,pose.rotation});});
    m.particleSystem=std::make_unique<particles::ParticleSystem>();
    if(!m.dx11){m.sphericalRenderer=std::make_unique<lights::SphereRenderer>(m.device,*m.catalog);
    m.projectedRenderer=std::make_unique<lights::ProjectedRenderer>(m.device,*m.catalog);}
    particles::ForwardRenderer::Host particleHost;
    // Original random law; isolated seed is a fidelity limitation (PARTICLES_IMPL.md).
    auto particleRandom=std::make_shared<particles::LegacyRandom>(1);
    particleHost.random=[particleRandom](float lo,float hi){return particleRandom->range(lo,hi);};
    particleHost.visible=[this](uint64_t g){return impl_->objects->placement(g)!=nullptr&&visible(g);};
    // Weather013dd930 uses five raw CRT draws per ray, not range(). Original
    // global seed is unrecovered; this private sequence is an explicit limit.
    auto weatherRandom=std::make_shared<uint32_t>(1);
    particleHost.random15=[weatherRandom]{*weatherRandom=*weatherRandom*214013u+2531011u;return (*weatherRandom>>16u)&32767u;};
    particleHost.weatherCollision=[this](const particles::V3& origin,const particles::V3& direction,float length)->std::optional<float>{
        SceneQueries queries([this](const auto& bounds){return sceneNodes(bounds);});SceneLine q;q.origin=origin;q.direction=direction;q.length=length;
        if(const auto hit=queries.parameterLine(q))return hit->distance;return {};
    };
    // 013c0220 -> 013c1af0/013c1c80: the original unbatched forward fallback draws both
    // effect lists using T0/T1 on the current target. HDR bloom and motion postprocessing
    // are separate unsupported stages; they must not suppress the normal colour draw.
    // Original render-box ray/geometry path; approximate preview remains disabled.
    if(!m.dx11)m.particleRenderer=std::make_unique<particles::ForwardRenderer>(m.device,*m.catalog,std::move(particleHost));
    else m.dx11ParticleHost=std::move(particleHost);

    // DF64 collision overlay (not original, off by default): DF64_COLLISION_OVERLAY=<folder> serves collision/partial/*.sfc
    // from that folder first; DF64_COLLISION_CATALOG=<file> picks a catalog compiled with the overlay XMLs
    // (tools/compile_world_collision.py --overlay <folder> --out <file>). Both unset = the shipped catalog and data only.
    std::filesystem::path collisionOverlay,collisionCatalogPath=m.port/L"out/assets/world_collision.bin";
    try{collisionOverlay=WorldCollision::overlayFromEnvironment();}catch(const std::exception& e){logInfo("GameWorld",std::string("collision overlay ignored: ")+e.what());}
    if(!collisionOverlay.empty()){
        const auto custom=WorldCollision::environment(L"DF64_COLLISION_CATALOG");
        if(!custom.empty())collisionCatalogPath=isolatedPath(custom);
        else logInfo("GameWorld","collision overlay without DF64_COLLISION_CATALOG: types whose XML the overlay changes keep the shipped catalog entry");
        size_t files=0;std::error_code ec;for(const auto& e:std::filesystem::directory_iterator(collisionOverlay/L"collision/partial",ec))if(e.is_regular_file(ec))++files;
        logInfo("GameWorld","collision overlay "+collisionOverlay.u8string()+": "+std::to_string(files)+" scheme files; catalog "+collisionCatalogPath.u8string());
    }
    m.collisionCatalog=std::make_unique<WorldCollisionCatalog>(readAsset(collisionCatalogPath));
    m.collision=std::make_unique<WorldCollision>(m.root,*m.collisionCatalog,collisionOverlay);
    m.collision->reporter([](uint32_t typeId,const std::string& what){Unimplemented::get().report("static collision",typeId,"collision object",what);});
    {std::vector<WorldCollision::TerrainTile> tiles;for(const auto& t:m.terrain)tiles.push_back({t.placement,t.box,false});m.collision->terrain(std::move(tiles));}
    m.shapes=std::make_unique<ActorCollisionShapes>(readAsset(m.port/L"out/assets/actor_collision.bin"));
    m.placement=std::make_unique<SpawnPlacementService>(*m.collision,m.rand);
    logInfo("GameWorld",std::to_string(m.levels->stats().registered)+" levels registered");
    if(m.dx11){const auto pending=m.backend->pendingSubsystems();if(!pending.empty())logInfo("GameWorld","dx11: pending subsystems: "+pending);}
}
GameWorld::~GameWorld(){
    if(impl_&&impl_->collision&&!impl_->collision->overlay().empty())try{const auto& st=impl_->collision->stats();
        logInfo("GameWorld","collision overlay: "+std::to_string(st.overlayShapes)+" of "+std::to_string(st.shapes)+" collision shapes came from the overlay");}catch(...){}
    if(impl_&&impl_->mirror){try{impl_->mirror->publishFlags(unity_mirror::header_flags::shuttingDown);impl_->mirror->stopPlayer(1000);}catch(...){}}   // v1.5: the player may exit on its own first
}
bool GameWorld::mirrorActive()const{return impl_->mirror!=nullptr;}
void GameWorld::adminCameraRange(float nearPlane,float farPlane){   // DF64 admin time of day: the private driver's fog camera
    if(!std::isfinite(nearPlane)||!std::isfinite(farPlane))return;auto& a=impl_->adminSky;a.cameraNear=nearPlane;a.cameraFar=farPlane;
    if(a.state&&a.cameraGuid)a.state->requests().camera(a.cameraGuid,nearPlane,farPlane);}
void GameWorld::mirrorFocus(uint64_t target,bool firstPersonController,bool mounted){impl_->mirrorTarget=target;impl_->mirrorFirstPersonController=firstPersonController;impl_->mirrorMounted=mounted;}
void GameWorld::mirrorWaterState(std::function<int32_t(uint64_t)> query){impl_->mirrorWaterState=std::move(query);}
particles::ParticleSystem& GameWorld::particles(){return *impl_->particleSystem;}
void GameWorld::particleRequestCommitted(const Record& request){
    if(request.id!=px::P563_aqo::kId)return;
    const auto q=px::P563_aqo::from(request);const auto mask=static_cast<uint32_t>(q.aPz);
    // Original012ff980 resets +1a8 even when the new authored direction equals
    // its old value. Comparing parameter snapshots alone misses that case.
    if((mask&0x1001u)!=0x1000u)return;
    const auto found=impl_->particleSystem->emitters().find(request.header[0]);
    if(found==impl_->particleSystem->emitters().end())return;
    if(const auto* box=std::get_if<particles::BoxState>(&found->second.data)){if(impl_->particleRenderer)impl_->particleRenderer->boxStartingDirection(found->first,box->parameters.direction);
        else if(impl_->dx11)impl_->renderer->particleBoxStartingDirection(found->first,box->parameters.direction);}
}
lights::Spheres& GameWorld::sphericalLights(){return impl_->sphericalLights;}
lights::ProjectedLights& GameWorld::projectedLights(){return impl_->projectedLights;}
void GameWorld::forgetParticleRelations(uint64_t guid){impl_->particleBones.forget(guid);impl_->tracers->forget(guid);}
int32_t GameWorld::tracerRelation(const Record& r,uint64_t& assigned){
    const auto result=impl_->tracers->request(r,assigned);const auto q=px::P295_coi::from(r);
    if(PhaseProfile::enabled()&&(q.dRw&3))logInfo("Tracer","request mask="+std::to_string(q.dRw)+" relation="+std::to_string(assigned)+" anchor="+std::to_string(q.amv.value_or(0))+" result="+std::to_string(result));
    return result;
}
int32_t GameWorld::particleBoneRelation(const Record& r,uint64_t& assigned){
    auto& m=*impl_;const auto q=px::P505_lkx::from(r);
    const auto result=m.particleBones.request(q,[&m](uint64_t id,const std::string& bone){return m.particleBoneFrame(id,bone);},
        [&m](uint64_t id){const auto found=m.particleSystem->emitters().find(id);return found!=m.particleSystem->emitters().end()&&std::holds_alternative<particles::Quad>(found->second.data);},
        [&m](uint64_t hint){return m.newGuid(hint);},assigned);
    if(PhaseProfile::enabled()&&(q.lmX&3))logInfo("ParticleBone","request mask "+std::to_string(q.lmX)+" relation "+std::to_string(assigned)+" parent "+std::to_string(q.amv.value_or(0))+" emitter "+std::to_string(q.amw.value_or(0))+" bone "+q.li.value_or("")+" result "+std::to_string(result));
    return result;
}

ActorDispatch& GameWorld::actors(){return *impl_->actors;}
ActorSpawner& GameWorld::spawner(){return *impl_->spawner;}
ResourceAssembleSpawnService& GameWorld::assemble(){return *impl_->assemble;}
SpawnPlacementService& GameWorld::placement(){return *impl_->placement;}
visual::VisualSystem& GameWorld::visuals(){return *impl_->visuals;}
ActorObjectRequests& GameWorld::objects(){return *impl_->objects;}
const ActorCollisionShapes& GameWorld::collisionShapes()const{return *impl_->shapes;}
const AnimationTemplates& GameWorld::animationTemplates()const{return *impl_->templates;}
render::EnvironmentState& GameWorld::environment(){return impl_->environment;}
WorldLevelStreamer& GameWorld::levels(){return *impl_->levels;}
void GameWorld::registerActor(uint64_t guid,const std::string& key){
    impl_->actorDefinitions[guid]=key;impl_->visuals->track(guid,key);
    if(impl_->mirror)impl_->mirrorSerial[guid]=++impl_->mirrorSerialCounter;   // v1.5 actor extras spawnSerial (mirror only)
    try{if(!impl_->assembledCollisions)impl_->assembledCollisions=std::make_unique<AssembledMeshCollisions>(*impl_->collision,impl_->root);impl_->assembledCollisions->track(guid,key);}
    catch(const std::exception& e){Unimplemented::get().report("assembled collision",0,key,e.what());}
}
void GameWorld::forgetActor(uint64_t guid){if(impl_->mirror){impl_->mirrorSerial.erase(guid);unity_mirror::forgetLifeState(guid);}   // W3-F (L3-14): no stale life state for a recycled GUID
    impl_->tracers->forget(guid);if(impl_->assembledCollisions)impl_->assembledCollisions->forget(guid);impl_->particleBones.forget(guid);impl_->particleSystem->forget(guid);impl_->nodeInfo.erase(guid);impl_->streamPlacements.erase(guid);impl_->bodyRenderPositions.erase(guid);impl_->wavePoses.erase(guid);impl_->facing.erase(guid);impl_->visuals->forget(guid);impl_->actorDefinitions.erase(guid);impl_->hidden.erase(guid);impl_->textureOverrides.erase(guid);impl_->timerInactive.erase(guid);}
ActorTextureOverrides& GameWorld::textureOverrides(uint64_t guid){return impl_->textureOverrides[guid];}
void GameWorld::animationTimerActive(uint64_t guid,bool active){if(active)impl_->timerInactive.erase(guid);else impl_->timerInactive.insert(guid);}
void GameWorld::setVisible(uint64_t guid,bool v){if(v)impl_->hidden.erase(guid);else impl_->hidden.insert(guid);}
bool GameWorld::visible(uint64_t guid)const{return impl_->hidden.count(guid)==0;}
const std::string* GameWorld::actorDefinition(uint64_t guid)const{const auto it=impl_->actorDefinitions.find(guid);return it==impl_->actorDefinitions.end()?nullptr:&it->second;}
void GameWorld::streamRenderPose(uint64_t guid,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>& p){if(!p){impl_->streamPlacements.erase(guid);impl_->facing.erase(guid);return;}ActorPlacement v;for(size_t i=0;i<3;++i)v.position[i]=objectUnfixed(p->first[i]);v.rotation=p->second;impl_->streamPlacements[guid]=v;if(Impl::facingLogEnabled())impl_->facingLog(guid,v);}
// Akathar facing diagnosis: the drawn yaw (forward = rotation * +Z, the convention of the camera and the actor
// matrices) against the yaw of the drawn position delta over at least 0.5 s and 0.5 m. Off by default.
void GameWorld::Impl::facingLog(uint64_t guid,const ActorPlacement& v){
    if(facingLines>=4000)return;const auto now=std::chrono::steady_clock::now();auto& t=facing[guid];
    if(!t.valid){t.from=v.position;t.at=now;t.valid=true;return;}
    const double seconds=std::chrono::duration<double>(now-t.at).count();if(seconds<0.5)return;
    if(seconds>5){t.from=v.position;t.at=now;return;}   // stale window (actor stood still or was hidden): restart it
    const float dx=v.position[0]-t.from[0],dz=v.position[2]-t.from[2],moved=std::sqrt(dx*dx+dz*dz);
    if(moved<0.5f)return;
    const auto& q=v.rotation;   // xyzw
    const float fx=-2*(q[0]*q[2]+q[3]*q[1]),fz=-(1-2*(q[0]*q[0]+q[1]*q[1]));   // rotate(q,{0,0,-1}) x / z: skeletons face -Z
    const double deg=57.29577951308232,drawn=std::atan2(fx,fz)*deg,move=std::atan2(dx,dz)*deg;
    double diff=drawn-move;while(diff>180)diff-=360;while(diff<=-180)diff+=360;
    const auto def=actorDefinitions.find(guid);
    char line[512];std::snprintf(line,sizeof(line),"guid=%llu def=%s drawnYaw=%.1f moveYaw=%.1f diff=%.1f speed=%.2f q=(%.4f,%.4f,%.4f,%.4f) pos=(%.2f,%.2f,%.2f)",
        static_cast<unsigned long long>(guid),def==actorDefinitions.end()?"?":def->second.c_str(),drawn,move,diff,moved/seconds,q[0],q[1],q[2],q[3],v.position[0],v.position[1],v.position[2]);
    logInfo("Facing",line);++facingLines;t.from=v.position;t.at=now;
}
void GameWorld::bodyRenderPose(uint64_t guid,const std::optional<std::array<int32_t,3>>& p){if(!p){impl_->bodyRenderPositions.erase(guid);return;}std::array<float,3> v{};for(size_t i=0;i<3;++i)v[i]=objectUnfixed((*p)[i]);impl_->bodyRenderPositions[guid]=v;}
void GameWorld::wavePose(uint64_t guid,const std::optional<WavePose>& p){if(!p)impl_->wavePoses.erase(guid);else impl_->wavePoses[guid]=*p;}
std::optional<GameWorld::HullFrame> GameWorld::hullFrameNear(const std::array<float,3>& point)const{
    std::optional<HullFrame> best;float bestD=0;
    for(const auto& [g,w]:impl_->wavePoses){if(!w.hull)continue;
        const float dx=point[0]-w.position[0],dz=point[2]-w.position[2];const float d=std::sqrt(dx*dx+dz*dz);
        if(d>w.halfL+w.halfB+40.f||std::fabs(point[1]-w.position[1])>120.f)continue;
        if(!best||d<bestD){best=HullFrame{g,w};bestD=d;}}
    return best;
}
std::optional<std::array<float,6>> GameWorld::actorLocalBounds(uint64_t guid)const{
    if(!impl_->assembledCollisions)return std::nullopt;const phys::Shape* s=impl_->assembledCollisions->shape(guid);if(!s)return std::nullopt;
    static std::map<const phys::Shape*,std::array<float,6>> cache;static std::mutex m;std::lock_guard<std::mutex> l(m);
    if(const auto it=cache.find(s);it!=cache.end())return it->second;
    constexpr float big=3.4e38f;std::array<float,6> b{big,big,big,-big,-big,-big};bool any=false;
    if(s->mesh)for(const auto& v:s->mesh->vertices){any=true;for(size_t k=0;k<3;++k){b[k]=std::min(b[k],v[k]);b[k+3]=std::max(b[k+3],v[k]);}}
    for(const auto& sp:s->spheres){any=true;for(size_t k=0;k<3;++k){b[k]=std::min(b[k],sp.c[k]-sp.r);b[k+3]=std::max(b[k+3],sp.c[k]+sp.r);}}
    if(!any)return std::nullopt;if(cache.size()>4096)cache.clear();cache[s]=b;return b;
}
bool GameWorld::objectPose(uint64_t guid,std::array<float,3>& p,std::array<float,4>& q)const{
    const auto* placed=impl_->objects->placement(guid);if(!placed)return false;const auto stream=impl_->streamPlacements.find(guid);if(stream!=impl_->streamPlacements.end())placed=&stream->second;p=placed->position;q=placed->rotation;return true;
}
bool GameWorld::renderPose(uint64_t guid,std::array<float,3>& p,std::array<float,4>& q)const{
    if(!objectPose(guid,p,q))return false;
    if(!impl_->streamPlacements.count(guid))if(const auto body=impl_->bodyRenderPositions.find(guid);body!=impl_->bodyRenderPositions.end())p=body->second;
    if(const auto w=impl_->wavePoses.find(guid);w!=impl_->wavePoses.end()){p=w->second.position;if(w->second.rotate)q=w->second.rotation;}   // [modern ocean round 7] wave visual
    return true;
}
bool GameWorld::visualPose(uint64_t guid,std::array<float,3>& p,std::array<float,4>& q)const{return impl_->visualRenderPoses?renderPose(guid,p,q):objectPose(guid,p,q);}
void GameWorld::prepareSpawnCollision(const std::array<float,3>& p,float radius){impl_->collision->ensureTerrain(p,radius);}
WorldCollision& GameWorld::collision(){return *impl_->collision;}
const WorldCollisionCatalog& GameWorld::collisionCatalog()const{return *impl_->collisionCatalog;}
void GameWorld::syncCollision(){
    auto& m=*impl_;const auto pages=m.levels->frame();
    if(m.assembledCollisions)m.assembledCollisions->sync([&m](uint64_t guid)->std::optional<AssembledCollisionPose>{const auto* p=m.objects->placement(guid);if(!p)return std::nullopt;return AssembledCollisionPose{p->position,p->rotation};},[&m](uint64_t guid){const auto it=m.nodeInfo.find(guid);return it==m.nodeInfo.end()?std::pair<uint64_t,int32_t>{0,-1}:it->second;});
    restoreObjectResourceTypes(*m.objects,m.collision->scene());
    bool unchanged=pages.size()==m.collisionPages.size();
    if(unchanged)for(const auto& page:pages){const auto prior=m.collisionPages.find(page.name);
        if(prior==m.collisionPages.end() || prior->second.owner.lock()!=page.page || prior->second.present!=*page.present){unchanged=false;break;}}
    if(unchanged)return;
    // Static collision residency only changes when a page or its insertion mask changes.
    // Compare the complete mask, not just its count (remove+insert can preserve the count).
    m.collision->syncLevels(pages,[&m](uint32_t typeId){return m.isTerrainType(typeId);});
    std::map<std::string,Impl::CollisionPageStamp> next;
    for(const auto& page:pages)next.emplace(page.name,Impl::CollisionPageStamp{page.page,*page.present});
    m.collisionPages=std::move(next);
}
uint64_t GameWorld::newLocalGuid(uint64_t hint){return impl_->newGuid(hint);}
void GameWorld::cameraStreaming(const SceneCamera& c){
    if(c.farPlane>0)impl_->levels->cameraSpheres(c.farPlane*std::max(1.f,impl_->viewDistance),c.interest,c.load,c.recalibration);
}
WorldFrameStats GameWorld::frame(const SceneCamera& camera,double totalTime,double frameTime){
    auto& m=*impl_;
    const double streamTotal=totalTime,streamDelta=frameTime;
    if(m.frozenTotal){totalTime=*m.frozenTotal;frameTime=0;}   // DF64_FREEZE_FRAME: render clock only
    if(!m.testSteps.empty())m.testWeatherTick(camera.eye,streamTotal);   // DF64_TEST_WEATHER (local preview only)
    m.adminSkyTick(streamTotal,camera.eye);Impl::AdminCoverPatch adminCover;m.adminCover(adminCover);   // DF64 admin tools (admin_env.txt)
    if(m.dx11)return m.frameDx11(camera,totalTime,frameTime,streamTotal,streamDelta);
    PhaseProfile profile("world");WorldFrameStats stats;++m.frameIndex;
    auto* device=m.device;
    // Level database: original amortizer driven by the camera eye; the clock is the frame clock [I]. audit3 L3-04: it
    // runs before the lost-device check so streaming and collision residency continue while frames are stopped.
    m.levelClock.previousDelta=m.levelClock.delta;m.levelClock.delta=streamDelta;m.levelClock.totalTime=streamTotal;
    m.levels->tick(camera.eye,m.levelClock);
    if(m.lostGate.lost(m.backend->lost(),m.frameIndex)){
        if(m.backend->lost()&&m.backend->resetPending())Unimplemented::get().report("device",0,"D3D9 device reset","lost-device recovery of D3DPOOL_DEFAULT resources is not implemented; frames stop");
        m.deviceLostFrame(true);return stats;
    }
    const float aspect=static_cast<float>(m.width)/static_cast<float>(m.height);
    RegionCamera regionCamera;regionCamera.eye=camera.eye;regionCamera.view=viewMatrix(camera.eye,camera.rotation);
    regionCamera.projection=perspective(camera.fov>0?camera.fov:0.785398f,aspect,camera.nearPlane>0?camera.nearPlane:1.0f,camera.farPlane>camera.nearPlane?camera.farPlane:500.0f);
    const auto viewProj=multiply(regionCamera.view,regionCamera.projection);
    m.renderer->propCamera(&regionCamera);
    profile.mark("level_tick");const auto& lighting=m.activeEnvironment().beginFrame(totalTime);
    // Viewport, target encoding, sampler 0..6 defaults, fog states, clear with the packed fog colour, BeginScene.
    m.backend->beginWorldFrame(lighting);
    try{
        profile.mark("setup");stats.skyDrawn=m.drawSky(camera,regionCamera.view,regionCamera.projection,viewProj,lighting,totalTime,frameTime);
        profile.mark("sky");{const auto terrainPass=m.renderer->drawTerrain(m.terrain,viewProj,lighting,m.frameIndex);stats.terrainDrawn+=terrainPass.drawn;stats.terrainCulled+=terrainPass.culled;}profile.mark("terrain");
        const auto pages=m.levels->frame();std::vector<RegionPageView> views;for(const auto& page:pages)views.push_back({page.page.get(),page.present,page.name});
        const auto props=m.renderer->drawProps(views,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting);
        profile.mark("props");for(size_t i=0;i<5;++i)profile.add("prop_stage"+std::to_string(i),props.profileMs[i]);stats.levels=pages.size();stats.propInstances=props.instances;
        if(PhaseProfile::enabled()){
            m.propMeshUploads+=props.meshUploads;m.propTextureUploads+=props.textureUploads;m.propCacheEvictions+=props.budgetEvictions;
            if(totalTime-m.propCacheReportAt>=5){
                logInfo("PropCache","interval uploads meshes="+std::to_string(m.propMeshUploads)+" textures="+std::to_string(m.propTextureUploads)
                    +" budgetEvictions="+std::to_string(m.propCacheEvictions)+" resident meshes="+std::to_string(props.cachedMeshes)
                    +" textures="+std::to_string(props.cachedTextures)+" effects="+std::to_string(props.cachedEffects)
                    +" meshTextureBytes="+std::to_string(props.meshBytes+props.textureBytes));
                m.propCacheReportAt=totalTime;m.propMeshUploads=m.propTextureUploads=m.propCacheEvictions=0;
            }
        }
        // Sample the current animation before resolving dependent bone attachments; then snapshot
        // placements after relation write-back so equipment does not render one frame behind.
        {   // 012f4960 is fed by the 0133c740 interpolated set-position: the distance timer sees the drawn body
            const Impl::RenderPoseScope drawn(m.visualRenderPoses,!Impl::distanceTimerPhysical());
            m.advanceActors(totalTime,frameTime);
        }
        m.visuals->tick(totalTime);   // physical: attachment write-back into the engine objects
        m.particleBones.tick([&m](uint64_t id,const std::string& bone){return m.particleBoneFrame(id,bone);},
            [&m,totalTime](uint64_t id,const auto& position,const auto& direction){
                const auto found=m.particleSystem->emitters().find(id);if(found==m.particleSystem->emitters().end())return;
                auto* quad=std::get_if<particles::Quad>(&found->second.data);if(!quad||!m.objects->placement(id))return;
                ObjectMovementRequest move;move.objectGuid=id;move.mode=move_modes::setAbsolute;move.position=position;
                if(m.objects->move(move)!=0)return;quad->position=position;if(direction)quad->direction=*direction;
                if(PhaseProfile::enabled()&&m.particleBoneLogCount<32&&totalTime-m.lastParticleBoneLog>=.2){m.lastParticleBoneLog=totalTime;++m.particleBoneLogCount;logInfo("ParticleBone","publish emitter "+std::to_string(id)+" position "+std::to_string(position[0])+" "+std::to_string(position[1])+" "+std::to_string(position[2]));}
            });
        std::vector<WorldActor> placed,firstPersonPlaced;
        const Impl::RenderPoseScope drawnPoses(m.visualRenderPoses);   // actor drawing resolves bone attachments on the drawn body
        for(const auto& [guid,key]:m.actorDefinitions){
            const auto* p=m.objects->placement(guid);
            if(!p || !m.visuals->renderable(guid))continue;
            const auto stream=m.streamPlacements.find(guid);if(stream!=m.streamPlacements.end())p=&stream->second;
            ActorPlacement interpolated;
            if(stream==m.streamPlacements.end())if(const auto body=m.bodyRenderPositions.find(guid);body!=m.bodyRenderPositions.end()){interpolated=*p;interpolated.position=body->second;p=&interpolated;}
            if(!m.wavePoses.empty()&&m.wavePoses.count(guid)){if(p!=&interpolated){interpolated=*p;p=&interpolated;}m.applyWave(guid,interpolated);}   // [modern ocean round 7] wave visual
            if(placed.empty())stats.firstActor=p->position;
            const auto overrides=m.textureOverrides.find(guid);
            auto& list=cameraLayerContains(guid,camera.firstPersonRoots,[&m](uint64_t id){return m.visuals->attachmentParent(id);})?firstPersonPlaced:placed;
            list.push_back({guid,key,*p,overrides==m.textureOverrides.end()?nullptr:&overrides->second});
        }
        //012c6340 ->01411ee0: static-only splats see terrain/props depth before actor draws.
        m.drawProjected(regionCamera.view,viewProj,true);
        if(!placed.empty()){
            const auto a=m.actorRenderer->draw(*m.actors,placed,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting,&regionCamera.view,&regionCamera.projection);stats.actorsDrawn=a.drawn;
            for(size_t i=0;i<placed.size() && i<12;++i){
                auto name=placed[i].definition;const auto slash=name.find_last_of("/\\");if(slash!=std::string::npos)name=name.substr(slash+1);
                stats.actorSummary+=(i?" ":"")+name+"@"+std::to_string(int(placed[i].placement.position[0]))+","+std::to_string(int(placed[i].placement.position[2]));
            }
            if(a.unsupported){stats.actorSummary+="; unsupported "+std::to_string(a.unsupported);for(const auto& [why,n]:a.reasons)stats.actorSummary+=" ["+why+" x"+std::to_string(n)+"]";}
        }
        profile.mark("actors");
        //013ad7d0: general splats see actor depth, before spherical lights.
        m.drawProjected(regionCamera.view,viewProj,false);
        const auto sphereStats=m.sphericalRenderer->draw(m.sphericalLights,regionCamera.view,viewProj,&m.environment.lights().palette(),totalTime);
        if(sphereStats.outerPending)Unimplemented::get().report("spherical light",94,"outer receiver shading","outer light needs a valid palette0..7");
        for(const auto& reason:sphereStats.reasons)Unimplemented::get().report("spherical light draw",94,"inner",reason.first);
        profile.mark("lights");
        try{const auto t=m.tracerRenderer->draw(*m.tracers,m.frameIndex,totalTime,camera.rotation,viewProj,lighting,
                [&m](uint64_t id){return m.objects->placement(id)!=nullptr&&m.visuals->visible(id);});
            m.tracerDraws+=t.drawn;m.tracerVertices+=t.vertices;
        }catch(const std::exception& e){Unimplemented::get().report("tracer draw",295,"original shader",e.what());}
        if(PhaseProfile::enabled()&&totalTime-m.tracerReportAt>=5){
            if(!m.tracers->entries().empty()||m.tracerDraws)logInfo("Tracer","relations="+std::to_string(m.tracers->entries().size())+" draws="+std::to_string(m.tracerDraws)+" vertices="+std::to_string(m.tracerVertices));
            m.tracerReportAt=totalTime;m.tracerDraws=m.tracerVertices=0;
        }
        profile.mark("tracers");
        particles::Frame particleFrame;particleFrame.view=regionCamera.view;particleFrame.viewProjection=viewProj;
        particleFrame.totalTime=static_cast<float>(totalTime);particleFrame.accurateTime=static_cast<float>(totalTime);
        particleFrame.delta=static_cast<float>(frameTime);particleFrame.lighting=lighting;
        const auto particleStats=m.particleRenderer->draw(*m.particleSystem,particleFrame,totalTime);
        if(PhaseProfile::enabled()&&totalTime-m.weatherReportAt>=5){
            const auto c=m.particleRenderer->cacheStats();if(c.weatherEmitters||c.weatherMainQuads)logInfo("Weather","emitters="+std::to_string(c.weatherEmitters)+" rays="+std::to_string(c.weatherRays)+" updates="+std::to_string(c.weatherUpdates)+" mainQuads="+std::to_string(c.weatherMainQuads)+" impactQuads="+std::to_string(c.weatherImpactQuads));m.weatherReportAt=totalTime;
        }
        for(const auto& reason:particleStats.reasons)Unimplemented::get().report("particles",0,"draw",reason.first);
        profile.mark("particles");
        if(!firstPersonPlaced.empty()){
            // 012c6340 -> Clear(flags=2) -> 012c88f0(1), 0122c430 near=.01.
            // Camera roots and their bone attachments never consume world depth.
            beginCameraLayer(device);
            const auto handProjection=cameraLayerProjection(regionCamera.projection,camera.farPlane>camera.nearPlane?camera.farPlane:500.0f);
            const auto handViewProjection=multiply(regionCamera.view,handProjection);
            const auto a=m.actorRenderer->draw(*m.actors,firstPersonPlaced,handViewProjection,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting,&regionCamera.view,&handProjection);
            stats.actorsDrawn+=a.drawn;
            stats.actorSummary+="; firstPerson="+std::to_string(firstPersonPlaced.size())+" drawn="+std::to_string(a.drawn);
            if(a.unsupported)for(const auto& reason:a.reasons)Unimplemented::get().report("first-person render",0,"camera layer",reason.first);
        }
        profile.mark("first_person");
        if(m.mirror)m.mirrorPublish(camera,camera.nearPlane>0?camera.nearPlane:1.0f,camera.farPlane>camera.nearPlane?camera.farPlane:500.0f,lighting,placed,firstPersonPlaced,totalTime);
        // 012c6e72 side targets end + 012c6e7a SFPostProcessManager, after first person / camera-layer particles and
        // before SceneManager2D_renderPipe (012c6e9f): the UI is not post-processed.
        m.backend->runPostStage(PostFrame{camera.nearPlane>0?camera.nearPlane:1.0f,camera.farPlane>camera.nearPlane?camera.farPlane:500.0f,totalTime,frameTime,&lighting});
        profile.mark("post");if(m.overlay)m.overlay();profile.mark("ui");
    }catch(...){m.backend->abortScene();throw;}
    m.backend->endScene("game end scene");
    try{if(const auto capture=m.frameProbe.poll(device))logInfo("FrameProbe",capture->tag+" rgbNonblack="+std::to_string(capture->nonblack)+" swapchainTarget="+(capture->targetIsBackBuffer?"yes":"no"));}
    catch(const std::exception& e){logWarn("FrameProbe",e.what());}
    profile.mark("end_scene");const auto presented=m.backend->present();profile.mark("present");
    if(presented==PresentStatus::DeviceLost){logWarn("GameWorld","D3D9 device lost");m.particleRenderer->lost();m.tracerRenderer->lost();m.sphericalRenderer->lost();m.projectedRenderer->lost();m.clouds.reset();if(m.onLost)m.onLost();}
    else{if(presented==PresentStatus::Failed)m.backend->raisePresentFailure("game present");stats.presented=true;}
    return stats;
}
RenderBackend& GameWorld::renderBackend(){return *impl_->backend;}
std::pair<int,int> GameWorld::size()const{return {static_cast<int>(impl_->width),static_cast<int>(impl_->height)};}
bool GameWorld::resize(int width,int height){
    auto& m=*impl_;namespace um=unity_mirror;
    if(width<64||height<64)return false;if(UINT(width)==m.width&&UINT(height)==m.height)return true;
    if(!m.backend->resize(RenderSize{static_cast<uint32_t>(width),static_cast<uint32_t>(height)}))return false;
    m.width=UINT(width);m.height=UINT(height);
    if(m.renderer)m.renderer->resize(m.width,m.height);
    if(m.mirror&&m.mirrorUiConfigured){
        if(m.mirror->ui().mode==um::ui_mode::sharedTexture&&m.backend->mirrorUiInfo().mode!=0)m.mirrorUiRenew(("render size "+std::to_string(width)+"x"+std::to_string(height)).c_str());
        if(m.backend->mirrorUiInfo().mode==0&&m.mirror->ui().mode!=um::ui_mode::none)m.mirrorUiApply(m.mirror->ui().generation+1);}   // UI target lost: share nothing
    return true;
}
void GameWorld::freezeRenderClock(std::optional<double> totalTime){impl_->frozenTotal=totalTime;}
void GameWorld::captureFrame(const std::string& tag){impl_->frameProbe.arm(tag);}
bool GameWorld::cameraUnderwater()const{return impl_->mirror&&impl_->mirrorCameraUnderwater;}
// DX11 world frame (INTEGRATION_SLICE2_3.md). Same CPU work, order and clocks as frame(); draws what the DX11 backend
// implements: environment (sky objects, planets, clouds) -> terrain -> streamed props (water included) -> static
// splats -> actors -> general splats -> spherical lights -> tracers -> particles/weather -> first person (depth-only
// camera layer) -> post -> UI (frame() order).
WorldFrameStats GameWorld::Impl::frameDx11(const SceneCamera& camera,double totalTime,double frameTime,double streamTotal,double streamDelta){
    PhaseProfile profile("world");auto& m=*this;WorldFrameStats stats;++m.frameIndex;
    // audit3 L3-04: level streaming + collision residency first, so they continue while the device is lost.
    m.levelClock.previousDelta=m.levelClock.delta;m.levelClock.delta=streamDelta;m.levelClock.totalTime=streamTotal;
    m.levels->tick(camera.eye,m.levelClock);
    // DXGI device removed: frames stop (as the D3D9 lost-device stub); mirror: render-lost frame
    if(m.lostGate.lost(m.backend->lost(),m.frameIndex)){m.mirrorLost();m.deviceLostFrame(true);return stats;}
    const float aspect=static_cast<float>(m.width)/static_cast<float>(m.height);
    RegionCamera regionCamera;regionCamera.eye=camera.eye;regionCamera.view=viewMatrix(camera.eye,camera.rotation);
    const float farPlane=(camera.farPlane>camera.nearPlane?camera.farPlane:500.0f)*m.viewDistance;   // DF64_VIEW_DISTANCE (dx11 render only)
    regionCamera.projection=perspective(camera.fov>0?camera.fov:0.785398f,aspect,camera.nearPlane>0?camera.nearPlane:1.0f,farPlane);
    const auto viewProj=multiply(regionCamera.view,regionCamera.projection);
    m.renderer->propCamera(&regionCamera);
    profile.mark("level_tick");
    const auto* environmentLighting=m.renderer->beginEnvironment(WorldRenderer::EnvironmentPass{&m.activeEnvironment(),camera.eye,regionCamera.view,regionCamera.projection,totalTime,frameTime});
    if(!environmentLighting)throw std::runtime_error("dx11 world renderer has no environment pass");
    const auto& lighting=*environmentLighting;
    // v1.2 mirror-only: the offscreen UI target replaces the world frame; GPU world/actor/effect draws are skipped below
    // (CPU animation, streaming, attachments, mirror publish unchanged). Off (default): uiOnly=false, the frame is unchanged.
    // Round 2: client scenes (character creator) and a missing Unity player: the client draws the classic frame itself.
    const bool uiOnly=!m.mirrorClientFrame()&&m.mirrorUiBegin();
    if(!uiOnly)m.backend->beginWorldFrame(lighting);
    try{
        profile.mark("setup");if(!uiOnly)stats.skyDrawn=m.renderer->drawSky();profile.mark("sky");
        // CPU animation state as in frame() (attachments, bone relations). On dx11 it runs before the terrain pass (no
        // draw reads it earlier) so the enhanced shadow pass sees this frame's poses; the same work, same clocks.
        {   // 012f4960 is fed by the 0133c740 interpolated set-position: the distance timer sees the drawn body
            const Impl::RenderPoseScope drawn(m.visualRenderPoses,!Impl::distanceTimerPhysical());
            m.advanceActors(totalTime,frameTime);
        }
        m.visuals->tick(totalTime);   // physical: attachment write-back into the engine objects
        m.particleBones.tick([&m](uint64_t id,const std::string& bone){return m.particleBoneFrame(id,bone);},
            [&m](uint64_t id,const auto& position,const auto& direction){
                const auto found=m.particleSystem->emitters().find(id);if(found==m.particleSystem->emitters().end())return;
                auto* quad=std::get_if<particles::Quad>(&found->second.data);if(!quad||!m.objects->placement(id))return;
                ObjectMovementRequest move;move.objectGuid=id;move.mode=move_modes::setAbsolute;move.position=position;
                if(m.objects->move(move)!=0)return;quad->position=position;if(direction)quad->direction=*direction;
            });
        std::vector<WorldActor> placed,firstPersonPlaced;
        const Impl::RenderPoseScope drawnPoses(m.visualRenderPoses);   // actor drawing resolves bone attachments on the drawn body
        for(const auto& [guid,key]:m.actorDefinitions){
            const auto* p=m.objects->placement(guid);
            if(!p || !m.visuals->renderable(guid))continue;
            const auto stream=m.streamPlacements.find(guid);if(stream!=m.streamPlacements.end())p=&stream->second;
            ActorPlacement interpolated;
            if(stream==m.streamPlacements.end())if(const auto body=m.bodyRenderPositions.find(guid);body!=m.bodyRenderPositions.end()){interpolated=*p;interpolated.position=body->second;p=&interpolated;}
            if(!m.wavePoses.empty()&&m.wavePoses.count(guid)){if(p!=&interpolated){interpolated=*p;p=&interpolated;}m.applyWave(guid,interpolated);}   // [modern ocean round 7] wave visual
            if(placed.empty())stats.firstActor=p->position;
            const auto overrides=m.textureOverrides.find(guid);
            auto& list=cameraLayerContains(guid,camera.firstPersonRoots,[&m](uint64_t id){return m.visuals->attachmentParent(id);})?firstPersonPlaced:placed;
            list.push_back({guid,key,*p,overrides==m.textureOverrides.end()?nullptr:&overrides->second});
        }
        WorldRenderer::ActorPass actorPass;actorPass.actors=m.actors.get();actorPass.visuals=m.visuals.get();actorPass.time=static_cast<float>(totalTime);actorPass.delta=static_cast<float>(frameTime);actorPass.lighting=&lighting;
        actorPass.view=regionCamera.view;actorPass.placed=&placed;actorPass.viewProj=viewProj;actorPass.projection=regionCamera.projection;
        const auto pages=m.levels->frame();std::vector<RegionPageView> views;for(const auto& page:pages)views.push_back({page.page.get(),page.present,page.name});
        if(m.mirror){   // round 2: a client scene page decides the NEXT frame (one frame late, before any Unity frame of it)
            bool scene=false,creator=false;const auto& patterns=unity_mirror::clientScenePatternsFromProcess();
            // Only while the eye is inside that page's LevelBoundingSphere (at least 100 m): the creator scene sits on real terrain
            // (zz_charcreator.lvl: centre -1872, 284, 1872, radius 729; creator eye about -1848, 220, 1863), so a player passing by in the world must not switch Unity off.
            // W4-A (L5-01): dungeon pages (default pattern "dungeon", e.g. n23_dungeon1: centre -2573, -2005, -6652, r 124-194 m) use their
            // own sphere ~2 km under the surface tile, so walking over a dungeon on the surface never matches.
            const std::string* matched=nullptr;
            // 2026-10-31: the creator page also sets header bit7 (creatorScene) in every mirror mode, whether or not it is a client
            // scene: an HDRP player with the creator scene (DFMirrorScenes.txt) loads it then and hides the world tiles.
            for(const auto& page:pages){
                if(!page.page)continue;
                const bool asScene=m.mirrorOnly&&!scene&&unity_mirror::clientScenePage(page.name,patterns),asCreator=!creator&&unity_mirror::clientScenePage(page.name,unity_mirror::kCreatorPattern);
                if(!asScene&&!asCreator)continue;
                double d2=0;for(size_t k=0;k<3;++k){const double e=double(camera.eye[k])-page.page->center[k];d2+=e*e;}
                const double r=std::max(100.0,double(page.page->radius));
                if(d2<=r*r){if(asScene){scene=true;matched=&page.name;}if(asCreator)creator=true;}}
            if(creator!=m.mirrorCreatorScene){m.mirrorCreatorScene=creator;
                logInfo("UnityMirror",std::string(creator?"creator scene on (header bit7)":"creator scene off")+(creator?(unity_mirror::clientScenePage("zz_charcreator.lvl",patterns)?"; the client draws it (client scene)":"; Unity draws it"):std::string()));}
            if(m.mirrorOnly&&scene!=m.mirrorClientScene){m.mirrorClientScene=scene;logInfo("UnityMirror",std::string(scene?"client scene loaded":"client scene unloaded")+(matched?" "+*matched:std::string())+" ("+patterns+")");}}
        if(!uiOnly){
        m.renderer->prepareFrame(WorldRenderer::FramePrepare{&views,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),&lighting,&actorPass});
        profile.mark("prepare");{const auto terrainPass=m.renderer->drawTerrain(m.terrain,viewProj,lighting,m.frameIndex);stats.terrainDrawn+=terrainPass.drawn;stats.terrainCulled+=terrainPass.culled;}profile.mark("terrain");
        const auto props=m.renderer->drawProps(views,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting);
        profile.mark("props");stats.levels=pages.size();stats.propInstances=props.instances;
        if(PhaseProfile::enabled()){
            m.propMeshUploads+=props.meshUploads;m.propTextureUploads+=props.textureUploads;m.propCacheEvictions+=props.budgetEvictions;
            if(totalTime-m.propCacheReportAt>=5){
                logInfo("PropCache","dx11 interval uploads meshes="+std::to_string(m.propMeshUploads)+" textures="+std::to_string(m.propTextureUploads)
                    +" budgetEvictions="+std::to_string(m.propCacheEvictions)+" resident meshes="+std::to_string(props.cachedMeshes)
                    +" textures="+std::to_string(props.cachedTextures)+" effects="+std::to_string(props.cachedEffects)
                    +" meshTextureBytes="+std::to_string(props.meshBytes+props.textureBytes));
                m.propCacheReportAt=totalTime;m.propMeshUploads=m.propTextureUploads=m.propCacheEvictions=0;
            }
        }
        //012c6340 ->01411ee0: static-only splats see terrain/props depth before actor draws.
        m.drawProjectedDx11(regionCamera.view,viewProj,true);
        if(!placed.empty()){const auto a=m.renderer->drawActors(actorPass);stats.actorsDrawn=a.drawn;if(a.unsupported){stats.actorSummary+="dx11 unsupported "+std::to_string(a.unsupported);for(const auto& [why,count]:a.reasons)stats.actorSummary+=" ["+why+" x"+std::to_string(count)+"]";}}
        profile.mark("actors");
        //013ad7d0: general splats see actor depth, before spherical lights.
        m.drawProjectedDx11(regionCamera.view,viewProj,false);
        try{const auto sphereStats=m.renderer->drawSpheres(m.sphericalLights,regionCamera.view,viewProj,&m.environment.lights().palette(),totalTime);
            if(sphereStats.outerPending)Unimplemented::get().report("spherical light",94,"outer receiver shading","outer light needs a valid palette0..7");
            for(const auto& reason:sphereStats.reasons)Unimplemented::get().report("dx11 spherical light draw",94,"light_volumes11",reason.first);
        }catch(const std::exception& e){Unimplemented::get().report("dx11 spherical light draw",94,"light_volumes11",e.what());}
        }   // !uiOnly
        if(uiOnly)stats.levels=pages.size();
        profile.mark("lights");
        try{if(uiOnly)m.mirrorTracerUpdate(camera,totalTime);   // v1.3 mirror-only: simulate, Unity draws them (effects block)
            else{const auto t=m.renderer->drawTracers(*m.tracers,m.frameIndex,totalTime,camera.rotation,viewProj,lighting,
                [&m](uint64_t id){return m.objects->placement(id)!=nullptr&&m.visuals->visible(id);});
            m.tracerDraws+=t.first;m.tracerVertices+=t.second;}
        }catch(const std::exception& e){Unimplemented::get().report("dx11 tracer draw",295,"fx_tracer11",e.what());}
        profile.mark("tracers");
        try{WorldRenderer::ParticlePass pp;pp.system=m.particleSystem.get();pp.host=&m.dx11ParticleHost;pp.lighting=&lighting;pp.view=regionCamera.view;pp.viewProj=viewProj;
            pp.totalTime=static_cast<float>(totalTime);pp.accurateTime=static_cast<float>(totalTime);pp.delta=static_cast<float>(frameTime);pp.accurateClock=totalTime;
            pp.skipDraw=uiOnly;   // v1.3 mirror-only: emitter loop + weather simulation run, no GPU draw (Unity draws the effects block)
            const auto ps=m.renderer->drawParticles(pp);
            if(PhaseProfile::enabled()&&totalTime-m.weatherReportAt>=5){if(ps.weatherEmitters||ps.weatherMainQuads)logInfo("Weather","dx11 emitters="+std::to_string(ps.weatherEmitters)+" rays="+std::to_string(ps.weatherRays)+" updates="+std::to_string(ps.weatherUpdates)+" mainQuads="+std::to_string(ps.weatherMainQuads)+" impactQuads="+std::to_string(ps.weatherImpactQuads));m.weatherReportAt=totalTime;}
            for(const auto& reason:ps.reasons)Unimplemented::get().report("particles",0,"dx11 draw",reason.first);
        }catch(const std::exception& e){Unimplemented::get().report("particles",0,"dx11 draw",e.what());}
        profile.mark("particles");
        // mirror-only (v1.3): tracers and particles above only simulated (no draw into the UI target); the mirror publishes
        // them as the effects block and Unity draws them with the scene depth.
        if(!uiOnly&&!firstPersonPlaced.empty()){   // camera layer: depth-only clear, near .01 projection (frame() first-person block)
            const auto handProjection=cameraLayerProjection(regionCamera.projection,farPlane);
            actorPass.placed=&firstPersonPlaced;actorPass.projection=handProjection;actorPass.viewProj=multiply(regionCamera.view,handProjection);actorPass.firstPerson=true;
            const auto a=m.renderer->drawActors(actorPass);stats.actorsDrawn+=a.drawn;stats.actorSummary+="; firstPerson="+std::to_string(firstPersonPlaced.size())+" drawn="+std::to_string(a.drawn);}
        profile.mark("first_person");
        if(m.mirror)m.mirrorPublish(camera,camera.nearPlane>0?camera.nearPlane:1.0f,farPlane,lighting,placed,firstPersonPlaced,totalTime);
        if(uiOnly)m.backend->mirrorUiClear();
        else m.backend->runPostStage(PostFrame{camera.nearPlane>0?camera.nearPlane:1.0f,farPlane,totalTime,frameTime,&lighting});
        profile.mark("post");if(m.overlay)m.overlay();profile.mark("ui");
    }catch(...){m.backend->abortScene();throw;}
    m.backend->endScene("game end scene");
    if(uiOnly)m.mirrorUiFinish();
    try{if(const auto tag=m.frameProbe.takeRequest()){uint32_t w=0,h=0;std::vector<uint8_t> pixels;bool swapchain=false;
            if(!m.backend->readBack(w,h,pixels,swapchain))throw std::runtime_error("dx11 frame probe read-back failed");
            const auto capture=m.frameProbe.store(*tag,w,h,0x10000u+87u,pixels,swapchain);   // DXGI_FORMAT_B8G8R8A8_UNORM
            logInfo("FrameProbe",capture.tag+" rgbNonblack="+std::to_string(capture.nonblack)+" swapchainTarget="+(capture.targetIsBackBuffer?"yes":"no"));}}
    catch(const std::exception& e){logWarn("FrameProbe",e.what());}
    profile.mark("end_scene");const auto presented=m.backend->present();profile.mark("present");
    if(presented==PresentStatus::DeviceLost){logWarn("GameWorld","DX11 device removed; frames stop");m.mirrorLost();if(m.onLost)m.onLost();}
    else{if(presented==PresentStatus::Failed)m.backend->raisePresentFailure("game present");stats.presented=true;}
    return stats;
}
// DF64_UNITY_MIRROR: the drawn scene state of this frame (MIRROR_PROTOCOL.md v1). Runs inside the frame after the actor and
// first-person passes (the drawn-pose scope is still open, so attachments resolve on the drawn body). Read-only on the
// world; a failure skips the frame (logged once) and never affects rendering.
void GameWorld::Impl::mirrorPublish(const SceneCamera& camera,float nearPlane,float farPlane,const render::EnvironmentLighting& lighting,const std::vector<WorldActor>& placed,const std::vector<WorldActor>& firstPersonPlaced,double totalTime){
    namespace um=unity_mirror;
    if(!mirrorDue(mirrorLastPublish))return;   // v1.5 DF64_UNITY_MIRROR_MAX_HZ: frames Unity would never read are not built
    try{
        mirror->syncChildWindows(mirrorHwnd);   // v1.5: the Unity child window follows the game window's client size
        auto& f=mirrorFrame;f.reset();   // v1.5: one persistent frame (vector capacity reused)
        f.frameIndex=frameIndex;f.gameTimeSeconds=totalTime;f.hostHwnd=mirrorHwnd;f.viewportWidth=width;f.viewportHeight=height;
        f.flags=um::header_flags::inWorld|(camera.firstPersonRoots.empty()?0u:um::header_flags::firstPerson)|(mirrorClientDrawing?um::header_flags::clientScene:0u)|(mirrorCreatorScene?um::header_flags::creatorScene:0u);
        // Round 2: Java life states (DfMirrorLife bridge, keyed by engine GUID); stale ids are pruned when they pile up.
        um::lifeStates(mirrorLife,4*actorDefinitions.size()+1024,[this](uint64_t id){return actorDefinitions.count(id)!=0;});
        for(size_t i=0;i<3;++i)f.cameraPosition[i]=camera.eye[i];
        f.cameraRotation=um::normalizedQuat(camera.rotation);   // D3DX quaternion == Unity quaternion (export.py mat_to_quat of its matrix)
        f.verticalFovDegrees=(camera.fov>0?camera.fov:0.785398f)*57.2957795f;f.nearPlane=nearPlane;f.farPlane=farPlane;
        // Sun: REEnvPlanetaryLightDir1 (light direction, from the sun towards the world) / REEnvPlanetaryLightColor1.
        auto d=render::planetaryLightDir1(lighting);const float dl=std::sqrt(d[0]*d[0]+d[1]*d[1]+d[2]*d[2]);
        if(dl>1e-6f&&std::isfinite(dl)){for(auto& v:d)v/=dl;}else d={0,-1,0};
        f.sunDirection=d;
        // Time of day from the sun orbit (Darkfall's sun turns in the X/Y plane and rises at +X): 6h at +X, 12h overhead.
        if((lighting.present&render::env_present::planets)&&lighting.planetCount){
            const double a=std::atan2(-d[1],-d[0]);double h=std::fmod(6.0+a*12.0/3.14159265358979,24.0);if(h<0)h+=24;f.timeOfDayHours=static_cast<float>(h);}
        for(size_t i=0;i<3;++i){f.sunColor[i]=lighting.planetaryColor[i];f.ambientColor[i]=lighting.ambient[i];f.fogColor[i]=lighting.fogColor[i];}
        // DF64_UNITY_MIRROR_HOUR=h (mirror only, local preview): fixed time of day for Unity; sun on the same orbit, light dimmed at night.
        // v1.5: non-numeric values ("off", "no") mean unset (they used to force midnight).
        static const float forcedHour=[]{char* v=nullptr;size_t n=0;_dupenv_s(&v,&n,"DF64_UNITY_MIRROR_HOUR");const float h=um::parseMirrorHour(v);free(v);return h;}();
        if(forcedHour>=0&&!adminSky.state){   // admin_env.txt hour wins
            const double a=(forcedHour-6.0)*3.14159265358979/12.0;f.sunDirection={static_cast<float>(-std::cos(a)),static_cast<float>(-std::sin(a)),0.f};f.timeOfDayHours=forcedHour;
            const float day=std::clamp(static_cast<float>(std::sin(a))*4.f+0.5f,0.f,1.f),k=0.12f+0.88f*day;
            for(size_t i=0;i<3;++i){f.sunColor[i]*=k;f.ambientColor[i]*=k;f.fogColor[i]*=k;}
            if(day<1){f.sunColor[2]=std::min(1.f,f.sunColor[2]+0.08f*(1-day));f.ambientColor[2]=std::min(1.f,f.ambientColor[2]+0.04f*(1-day));}}
        // Round 2 sky planets (sun + moons) for Unity's sky: every planet of the environment registry, highest Intensity first.
        try{std::multimap<float,const render::PlanetObject*> byIntensity;
            for(const auto& o:activeEnvironment().requests().registry().order())if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());byIntensity.emplace(p->intensity,p);}
            const render::EnvVec3 eye{static_cast<float>(camera.eye[0]),static_cast<float>(camera.eye[1]),static_cast<float>(camera.eye[2])};
            for(auto it=byIntensity.rbegin();it!=byIntensity.rend()&&f.planets.size()<um::kMaxPlanets;++it){const auto& p=*it->second;um::Planet out{};
                const auto pos=misc::planetPosition(p,eye);double v[3]{double(pos[0])-eye[0],double(pos[1])-eye[1],double(pos[2])-eye[2]};
                const double len=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);if(!(len>1e-6)||!std::isfinite(len))continue;
                for(int k=0;k<3;++k)out.dirToPlanet[k]=static_cast<float>(v[k]/len);
                out.kind=um::planetKindOf(p.xmlName);const float scale=std::max({std::fabs(p.scale[0]),std::fabs(p.scale[1]),std::fabs(p.scale[2])});
                out.angularRadius=static_cast<float>(std::atan(double(um::planetMeshRadius(out.kind))*(scale>0?scale:1.f)/len));
                for(int k=0;k<3;++k)out.selfLightDir[k]=p.selfLightDir[k];out.glare=p.glare;
                for(int k=0;k<4;++k)out.planetColor[k]=p.planetColor[k];for(int k=0;k<3;++k)out.lightColor[k]=p.lightColor[k];out.lightColor[3]=p.intensity;
                out.flags=(p.visible?um::planet_flags::visible:0u)|(p.active?um::planet_flags::active:0u)|(out.kind==um::planet_kind::sun?um::planet_flags::sun:0u);
                f.planets.push_back(out);}}
        catch(const std::exception& e){f.planets.clear();mirrorNote("planets","sky",e.what());}
        // HDRP pass 6: timeOfDayHours = the game clock, read off the sun planet's orbit phase. The derivation above uses the STRONGEST
        // light (a moon from 00:00 to 04:48) on an assumed symmetric 6..18 orbit; at midnight the blue moon and the sun both sit on
        // the western horizon (orbit phase 0), so it read exactly 18.00 all night. The DF64_UNITY_MIRROR_HOUR preview hour stays.
        if(!(forcedHour>=0&&!adminSky.state))for(const auto& pl:f.planets)if(pl.kind==um::planet_kind::sun){f.timeOfDayHours=um::darkfallHourFromSun(pl.dirToPlanet);break;}
        f.fogStart=lighting.fogParams[0];f.fogEnd=lighting.fogParams[1];
        f.cloudCover=(lighting.present&render::env_present::atmosphere)?std::clamp(lighting.cloudCover,0.f,1.f):-1.f;
        // Weather: the live 0x233 render boxes the JAR creates (and DF64_TEST_WEATHER), mod_gaia_weather's inverse laws.
        {float rain=-1,snow=-1;
            for(const auto& [id,emitter]:particleSystem->emitters()){if(id==adminSky.rainGuid&&id)continue;const auto* box=std::get_if<particles::BoxState>(&emitter.data);if(!box)continue;
                std::string t=box->parameters.texture;for(auto& c:t)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                if(t.find("sfx_rain_drip_04")!=std::string::npos)rain=std::max(rain,std::clamp((float(box->parameters.rays)-100.f)/400.f,0.f,1.f));
                else if(t.find("sfx_snow_flake_01")!=std::string::npos)snow=std::max(snow,std::clamp((float(box->parameters.perLine)-2.f)/18.f,0.f,1.f));}
            const auto smooth=[](float a,float b,float x){const float t=std::clamp((x-a)/(b-a),0.f,1.f);return t*t*(3-2*t);};
            f.rainIntensity=rain>=0?.2f+.8f*rain:0.f;f.snowIntensity=snow>=0?.2f+.8f*snow:0.f;f.stormIntensity=rain>=0?smooth(.6f,.85f,rain):0.f;
            if(const float w=adminSky.weight;w>0){   // DF64 admin weather (admin_env.txt) over the server weather
                f.rainIntensity+=(adminSky.rain-f.rainIntensity)*w;f.stormIntensity+=(adminSky.storm-f.stormIntensity)*w;f.snowIntensity*=1-w;}}
        // Player: the active camera controller's target (local character), drawn position; else the camera eye.
        f.playerPosition=f.cameraPosition;
        const auto baseName=[](const std::string& def){auto n=def;const auto slash=n.find_last_of("/\\");if(slash!=std::string::npos)n=n.substr(slash+1);const auto dot=n.rfind('.');if(dot!=std::string::npos)n=n.substr(0,dot);for(auto& c:n)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return n;};
        // v1.5: one pass over the VisualSystem attachments per published frame (was a linear scan per actor).
        mirrorLinks.clear();visuals->forEachAttachmentLink([this](uint64_t child,const visual::VisualSystem::AttachmentLink& link){mirrorLinks.emplace(child,link);});
        const auto linkOf=[this](uint64_t g)->const visual::VisualSystem::AttachmentLink*{const auto it=mirrorLinks.find(g);return it==mirrorLinks.end()?nullptr:&it->second;};
        // v1.5 mounted: the mount controller's target is the mount; the rider (kind 1) is the race body attached to it (either
        // direction), else the last non-mount camera target.
        uint64_t character=mirrorTarget,mount=0;
        if(mirrorMounted&&mirrorTarget){mount=mirrorTarget;
            std::vector<std::pair<uint64_t,uint64_t>> pairs;for(const auto& [child,link]:mirrorLinks)if(child==mount||link.parent==mount)pairs.push_back({child,link.parent});
            character=um::mountedRider(mount,pairs,[&](uint64_t g){if(!actors->contains(g))return false;const auto def=actorDefinitions.find(g);return def!=actorDefinitions.end()&&um::raceBody(baseName(def->second));},
                mirrorLastCharacter,[&](uint64_t g){return actorDefinitions.count(g)!=0;});}
        else if(mirrorTarget)mirrorLastCharacter=mirrorTarget;
        f.localCharacterId=character;f.localMountId=mount;
        {   // v1.6 modern ocean: mode + wave set + the wave clock of this frame (the Unity player drives Crest from the same formula)
            const bool modern=ocean::modern();const auto ws=modern?ocean::waves():nullptr;f.oceanMode=modern?1u:0u;f.oceanSeed=ws?ws->seed:0u;f.oceanScale=ws?ws->scale:1.f;f.oceanFlags=(ws?1u:0u)|(modern&&ocean::aboard()?2u:0u);f.oceanWaveTime=modern?ocean::waveTimeNow():0.0;}   // bit1: the local character is aboard a hull (round 7)
        // v1.1 parts: what each mirrored actor is drawn with (root matrix as Unity rebuilds it, pose), for the parts pass.
        struct Drawn {const WorldActor* actor=nullptr;ActorMatrix root{};std::vector<ActorMatrix> pose;bool animated=false,firstPerson=false;};
        std::vector<Drawn> drawn;drawn.reserve(placed.size()+firstPersonPlaced.size());mirrorDrawnIndex[0].clear();mirrorDrawnIndex[1].clear();
        const auto add=[&](const WorldActor& a,bool firstPerson){
            try{
                um::Actor out{};out.actorId=a.handle;const bool animated=actors->contains(a.handle);
                const ActorMatrix world=visuals->world(a.handle,a.placement);const auto trs=um::decompose(world);
                const float container=animated?0.0254f:1.f;   // SFAnimationContainer Scale(0.0254): skinned meshes / bones are in inches
                for(size_t i=0;i<3;++i){out.position[i]=trs.position[i];out.scale[i]=trs.scale[i]*container;}
                for(size_t i=0;i<4;++i)out.rotation[i]=trs.rotation[i];
                std::string lower=a.definition;for(auto& c:lower)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                out.kind=um::actorKindOf(baseName(a.definition),lower,animated,firstPerson,a.handle,character,mount);   // v1.5: ship 5, first-person body 7, mounted rider 1 / mount 4
                if(out.kind==um::actor_kind::localPlayer||(!character&&mount&&a.handle==mount))f.playerPosition={world[12],world[13],world[14]};
                out.flags=visuals->visible(a.handle)?um::actor_flags::visible:0u;out.reserved=firstPerson?um::actor_reserved::firstPersonLayer:0u;
                um::setModelName(out,a.definition);
                // v1.5 actor extras
                um::ActorExtra x{};x.actorId=a.handle;
                if(const auto serial=mirrorSerial.find(a.handle);serial!=mirrorSerial.end())x.spawnSerial=serial->second;
                if(visuals->renderable(a.handle)&&visuals->object(a.handle).shadow)x.flags|=um::actor_extra_flags::castsShadow;
                x.waterState=mirrorWaterState?mirrorWaterState(a.handle):-1;
                if(x.waterState>=1)x.flags|=um::actor_extra_flags::inWater;if(x.waterState>=2)x.flags|=um::actor_extra_flags::swimming;if(x.waterState>=3)x.flags|=um::actor_extra_flags::submerged;
                if(const auto* link=linkOf(a.handle))x.attachParentId=link->parent;
                if(mount&&a.handle==character)x.mountId=mount;
                if(const auto life=mirrorLife.find(a.handle);life!=mirrorLife.end()){x.lifeState=life->second;   // round 2: dead / downed
                    if(um::lifeDead(life->second)){x.flags|=um::actor_extra_flags::dead;out.flags|=um::actor_flags::dead;}
                    else if(life->second==um::life_state::downed)x.flags|=um::actor_extra_flags::downed;}
                const auto boneFirst=static_cast<uint32_t>(f.bones.size());
                Drawn entry;entry.actor=&a;entry.animated=animated;entry.firstPerson=firstPerson;entry.root=animated?actorMultiply(actorContainerScale(),world):world;
                if(animated){
                    auto pose=visuals->pose(a.handle);const auto& bones=actors->mesh(a.handle)->bones;
                    if(pose.size()==bones.size()&&!pose.empty()){
                        try{for(size_t i=0;i<pose.size();++i){   // local = pose[i] * inverse(pose[parent]) (row vectors); root = pose[0]
                                const auto local=i?actorMultiply(pose[i],actorInverse(pose[bones[i].parent])):pose[0];const auto b=um::decompose(local);um::Bone o{};
                                for(size_t k=0;k<3;++k){o.position[k]=b.position[k];o.scale[k]=b.scale[k];}
                                for(size_t k=0;k<4;++k)o.rotation[k]=b.rotation[k];
                                f.bones.push_back(o);}
                            out.boneCount=static_cast<uint32_t>(pose.size());out.flags|=um::actor_flags::skinned;}
                        catch(const std::exception&){f.bones.resize(boneFirst);}
                    }
                    if(pose.size()==bones.size())entry.pose=std::move(pose);
                }
                mirrorDrawnIndex[firstPerson?1:0][a.handle]=f.actors.size();drawn.push_back(std::move(entry));
                f.boneFirst.push_back(boneFirst);f.actors.push_back(out);f.actorExtras.push_back(x);
            }catch(const std::exception& e){mirrorNote("actor",a.definition,e.what());}   // actor without a resolvable transform this frame: not mirrored
        };
        for(const auto& a:placed)add(a,false);
        for(const auto& a:firstPersonPlaced)add(a,true);
        // v1.4: header bit1 = the first-person VIEW, not "a camera-layer relation exists": DfAim keeps the camera->hands relation
        // active in third person (hands parked 500 m away and sent invisible), which used to keep bit1 set and made the Unity
        // reader hide the local body in third person. View = the first-person controller is active, or a visible camera-layer
        // actor is near the eye. cameraLayerNear: the camera layer projection (same FOV / far, near 0.01, depth cleared).
        {uint32_t view=mirrorFirstPersonController?um::view_flags::firstPersonController:0u;
            for(const auto& a:f.actors){if(!(a.reserved&um::actor_reserved::firstPersonLayer)||!(a.flags&um::actor_flags::visible))continue;
                double d2=0;for(size_t k=0;k<3;++k){const double e=a.position[k]-f.cameraPosition[k];d2+=e*e;}
                if(d2<=double(um::kCameraLayerInViewMetres)*um::kCameraLayerInViewMetres){view|=um::view_flags::cameraLayerInView;break;}}
            f.viewFlags=view;f.cameraLayerNear=firstPersonPlaced.empty()?0.f:um::kCameraLayerNear;
            f.flags=(f.flags&~um::header_flags::firstPerson)|(view?um::header_flags::firstPerson:0u);}
        // v1.5 water: the highest liquid / river surface on the vertical through the eye (the physics water query law), and the
        // local character's physics water state.
        try{const phys::V3 eye{static_cast<float>(camera.eye[0]),static_cast<float>(camera.eye[1]),static_cast<float>(camera.eye[2])};const auto eyeFix=phys::fixOf(eye);
            float surface=-1e30f;bool found=false;
            const std::array<float,6> box{eye[0]-0.01f,eye[1]-200.0f,eye[2]-0.01f,eye[0]+0.01f,eye[1]+200.0f,eye[2]+0.01f};
            collision->scene().query(box,[&](const phys::StaticObject& o){
                if(!(o.physicsType==phys::type_bits::liquid||o.physicsType==phys::type_bits::river)||!o.enabled||!o.shape||!o.shape->mesh)return;
                const phys::V3 lo=o.local(eyeFix,phys::V3{0.0f,200.0f,0.0f}),ld=o.toLocal(phys::V3{0.0f,-400.0f,0.0f});
                const std::array<float,6> lb{std::min(lo[0],lo[0]+ld[0])-0.01f,std::min(lo[1],lo[1]+ld[1])-0.01f,std::min(lo[2],lo[2]+ld[2])-0.01f,
                    std::max(lo[0],lo[0]+ld[0])+0.01f,std::max(lo[1],lo[1]+ld[1])+0.01f,std::max(lo[2],lo[2]+ld[2])+0.01f};
                o.shape->mesh->query(lb,[&](uint32_t item){
                    std::array<phys::V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;phys::V3 nrm{};float dd=0.0f;if(!phys::planeOf(t,nrm,dd))return;
                    const float den=phys::dot(nrm,ld);if(den==0.0f)return;const float k=-(phys::dot(nrm,lo)+dd)/den;if(k<0.0f||k>1.0f)return;
                    const phys::V3 hit=phys::add(lo,phys::mul(ld,k));if(!phys::insideTriangle(hit,t[0],t[1],t[2]))return;
                    const float y=o.worldPoint(hit)[1];if(y>surface){surface=y;found=true;}});});
            if(found)surface=ocean::surfaceFor(surface,eye[0],eye[2]);   // modern ocean: the wave surface at the eye (normal: unchanged)
            if(found){f.waterSurfaceY=surface;f.waterFlags|=um::water_flags::surfaceFound;if(eye[1]<surface&&!ocean::aboard())f.waterFlags|=um::water_flags::cameraUnderwater;}   // [round 7] aboard a hull the eye is never under water (the deck is drawn on the wave, the physics eye is on the flat frame)
        }catch(const std::exception& e){mirrorNote("water","camera",e.what());}
        mirrorCameraUnderwater=(f.waterFlags&um::water_flags::cameraUnderwater)!=0;   // [underwater audio] read by the engine's audio tick
        if(character&&mirrorWaterState){const auto w=mirrorWaterState(character);if(w>=2)f.waterFlags|=um::water_flags::localSwimming;if(w>=3)f.waterFlags|=um::water_flags::localSubmerged;}
        if(ocean::helmActive()&&character){   // [round 3d] captain vs hull diagnostic (5 Hz): drawn poses + the attach link
            static double lastHelmDiag=-1;if(lastHelmDiag<0||f.gameTimeSeconds-lastHelmDiag>=0.5){lastHelmDiag=f.gameTimeSeconds;
                const um::Actor* me=nullptr;for(const auto& a:f.actors)if(a.actorId==character){me=&a;break;}
                if(me){const auto* link=linkOf(character);const um::Actor* par=nullptr;if(link)for(const auto& a:f.actors)if(a.actorId==link->parent){par=&a;break;}
                    logInfo("Helm","captain drawn "+std::to_string(me->position[0])+" "+std::to_string(me->position[1])+" "+std::to_string(me->position[2])+(link?" parent "+std::to_string(link->parent):std::string(" no attach link"))
                        +(par?" parent drawn "+std::to_string(par->position[0])+" "+std::to_string(par->position[1])+" "+std::to_string(par->position[2])+" dy "+std::to_string(me->position[1]-par->position[1]):std::string("")));}}}
        // v1.1 parts: every mesh part each actor is drawn with (after mesh swaps), its effective textures (material texture,
        // part override, actor override: the renderer's order), and unskinned attached objects folded into their parent
        // (local TRS relative to the parent's bone / root as Unity rebuilds them).
        const auto meshInfo=[&](const std::shared_ptr<const StaticMesh>& mesh)->const MirrorMeshInfo&{   // v1.5: names cached per mesh
            auto found=mirrorMeshes.find(mesh.get());
            if(found==mirrorMeshes.end()||found->second.mesh.expired()){MirrorMeshInfo info;info.mesh=mesh;info.name=visuals->meshName(mesh.get());
                for(const auto& material:mesh->materials)info.own.push_back(material.textureNames.empty()?std::string():animationName(material.textureNames[0]));
                found=mirrorMeshes.insert_or_assign(mesh.get(),std::move(info)).first;}
            return found->second;};
        if(mirrorMeshes.size()>4096)for(auto i=mirrorMeshes.begin();i!=mirrorMeshes.end();)if(i->second.mesh.expired())i=mirrorMeshes.erase(i);else ++i;
        // v1.5 folding: an unanimated attached object folds into the FIRST NON-FOLDED ancestor (nested attachments: an arrow on
        // the bow in the hand, an effect mesh on the staff) at that ancestor's bone; reference = the world matrix of that bone
        // (or root), so local = object world * inverse(reference) holds for every level of the chain.
        std::vector<um::FoldNode> nodes(drawn.size());
        for(size_t i=0;i<drawn.size();++i){const auto& dr=drawn[i];auto& node=nodes[i];node.animated=dr.animated;node.root=&dr.root;node.pose=&dr.pose;
            if(const auto* link=linkOf(dr.actor->handle)){const auto& index=mirrorDrawnIndex[dr.firstPerson?1:0];
                if(const auto parent=index.find(link->parent);parent!=index.end()){node.parent=static_cast<int32_t>(parent->second);node.bone=link->bone;}}}
        const auto folds=um::foldAttachments(nodes);
        const auto isDefault=[](const visual::MaterialState& m){return m.ambient==std::array<float,4>{0,0,0,0}&&m.diffuse==std::array<float,4>{1,1,1,1}&&m.power==0;};
        // v1.7: index of a shader name in this frame's material shader table (kMaterialShaderNone once the table is full).
        mirrorShaderIndex.clear();
        const auto shaderIndexOf=[&](const std::string& name)->uint16_t{if(name.empty())return um::kMaterialShaderNone;
            if(const auto it=mirrorShaderIndex.find(name);it!=mirrorShaderIndex.end())return it->second;
            if(f.materialShaderNames.size()>=um::kMaxMaterialShaderNames)return um::kMaterialShaderNone;
            const auto index=static_cast<uint16_t>(f.materialShaderNames.size());f.materialShaderNames.push_back(name);mirrorShaderIndex.emplace(name,index);return index;};
        for(size_t index=0;index<drawn.size();++index){const auto& dr=drawn[index];const auto& a=*dr.actor;const size_t partsBefore=f.parts.size();
            try{if(!visuals->renderable(a.handle))continue;const auto& visual=visuals->object(a.handle);
                const auto& fold=folds[index];
                uint32_t owner=static_cast<uint32_t>(index);int32_t bone=-1;uint64_t source=0;um::Trs local;uint32_t extra=0;
                if(fold.folded){local=um::decompose(actorMultiply(dr.root,actorInverse(fold.reference)));owner=fold.owner;bone=fold.bone;source=a.handle;
                    extra=um::part_flags::attachedObject|(bone>=0?um::part_flags::boneAttached:0u);}
                for(size_t partIndex=0;partIndex<visual.parts.size();++partIndex){const auto& part=visual.parts[partIndex];if(!part.mesh)continue;
                    const auto& info=meshInfo(part.mesh);
                    um::Part out{};out.actorIndex=owner;out.sourceObjectId=source;out.attachBone=bone;out.partIndex=static_cast<uint32_t>(partIndex);
                    out.flags=extra|(part.visible&&visual.visible?um::part_flags::visible:0u)|(dr.animated&&part.mesh->animated?um::part_flags::skinned:0u);
                    um::setPartLocal(out,local);out.materialCount=static_cast<uint32_t>(part.mesh->materials.size());um::setFixedString(out.meshName,info.name);
                    um::setFixedString(out.shaderName,part.globalEnabled||part.materialShaders.empty()?part.globalShader:part.materialShaders[0]);
                    for(uint32_t material=0;material<part.mesh->materials.size();++material){
                        static const std::string none;const std::string& own=material<info.own.size()?info.own[material]:none;const std::string* name=&own;
                        if(const auto t=part.textures.find(material);t!=part.textures.end())name=&t->second;
                        if(a.textures){const auto t=a.textures->find({static_cast<uint32_t>(partIndex),material});if(t!=a.textures->end())name=&t->second;}
                        if(*name!=own)um::addPartTexture(out,material,*name);}
                    // v1.5 part extras: shadow flag, 0xa7 material state (object + per material), per-material shaders 1..3.
                    um::PartExtra x{};x.flags=(visual.shadow?um::part_extra_flags::castsShadow:0u)|(part.globalEnabled?um::part_extra_flags::globalShader:0u);
                    // Round 2: per material the constants its effective shader reads (shaderUse) and what AmbMaterial means there
                    // (never an additive colour in the original shaders). bit1 = a constant some material's shader READS differs from
                    // its default (local diffuse 1 / ambient 0, global diffuse 1 / ambient 0, power 0); unresolved shaders: any value.
                    const auto objectChanged=[&](uint32_t use){const auto& g=part.objectMaterial;
                        return ((use&um::shader_use::globalDiffuse)&&g.diffuse!=std::array<float,4>{1,1,1,1})||((use&um::shader_use::globalAmbient)&&g.ambient!=std::array<float,4>{0,0,0,0});};
                    const auto localChanged=[&](uint32_t use,const visual::MaterialState& ms){
                        return ((use&um::shader_use::localDiffuse)&&ms.diffuse!=std::array<float,4>{1,1,1,1})||((use&um::shader_use::localAmbient)&&ms.ambient!=std::array<float,4>{0,0,0,0});};
                    bool changed=false;
                    for(size_t k=0;k<4;++k){x.objectAmbient[k]=part.objectMaterial.ambient[k];x.objectDiffuse[k]=part.objectMaterial.diffuse[k];}x.objectPower=part.objectMaterial.power;
                    x.materialStateCount=static_cast<uint32_t>(std::min<size_t>(part.materials.size(),um::kMaxPartMaterialStates));
                    for(uint32_t m=0;m<part.materials.size();++m){const auto& ms=part.materials[m];
                        const std::string& shader=part.globalEnabled||m>=part.materialShaders.size()||part.materialShaders[m].empty()?part.globalShader:part.materialShaders[m];
                        const uint32_t use=mirrorShaderUseFor(shader);
                        changed=changed||(use&um::shader_use::resolved?objectChanged(use)||localChanged(use,ms):!isDefault(ms)||!isDefault(part.objectMaterial));
                        if(m>=x.materialStateCount)continue;
                        for(size_t k=0;k<4;++k){x.materials[m].ambient[k]=ms.ambient[k];x.materials[m].diffuse[k]=ms.diffuse[k];}x.materials[m].power=ms.power;x.materials[m].shaderUse=use;}
                    if(part.materials.empty())changed=!isDefault(part.objectMaterial);
                    if(changed)x.flags|=um::part_extra_flags::materialState;
                    if(!part.globalEnabled)for(size_t m=1;m<=um::kMaxPartMaterialShaders&&m<part.materialShaders.size();++m)um::setFixedString(x.materialShaders[m-1],part.materialShaders[m]);
                    // v1.7: every material's effective shader (the extras above carry only materials 1..3)
                    {const size_t row=f.partMaterialShaders.size();f.partMaterialShaders.resize(row+um::kMaterialShaderSlots,um::kMaterialShaderNone);
                        for(uint32_t m=0;m<part.mesh->materials.size()&&m<um::kMaterialShaderSlots;++m)
                            f.partMaterialShaders[row+m]=shaderIndexOf(part.globalEnabled||m>=part.materialShaders.size()||part.materialShaders[m].empty()?part.globalShader:part.materialShaders[m]);}
                    f.parts.push_back(out);f.partExtras.push_back(x);}
                if(fold.folded&&f.parts.size()>partsBefore)f.actors[index].reserved|=um::actor_reserved::partOfParent;   // v1.5: only once its parts exist
            }catch(const std::exception& e){f.parts.resize(partsBefore);f.partExtras.resize(partsBefore);f.partMaterialShaders.resize(partsBefore*um::kMaterialShaderSlots);mirrorNote("parts",a.definition,e.what());}   // never half an object
        }
        try{mirrorEffects(f.effects,lighting,totalTime);}catch(const std::exception& e){f.effects=um::Frame::Effects{};mirrorNote("effects","",e.what());}   // v1.3
        mirror->publish(f);
    }catch(const std::exception& e){
        if(!mirrorFailed){mirrorFailed=true;logWarn("UnityMirror",std::string("frame not mirrored: ")+e.what());}
    }
}
// v1.3 effects block (MIRROR_PROTOCOL.md "## v1.3 effects"): what the effect passes of this frame draw (or, in mirror-only,
// would draw). Read-only on the simulation: tracer models were updated by this frame's tracer pass; quad / explosion particles
// are pure functions of time (their simulation is the vertex shader), evaluated here with unity_mirror_effects.hpp.
void GameWorld::Impl::mirrorEffects(unity_mirror::Frame::Effects& out,const render::EnvironmentLighting& lighting,double totalTime){
    namespace um=unity_mirror;namespace fx=unity_mirror::effects;
    out.flags=mirrorOnly?um::effects_flags::clientDoesNotDraw:0u;
    const auto drawn=[this](uint64_t g){return objects->placement(g)!=nullptr&&hidden.count(g)==0;};   // particle host visible()
    const std::array<float,3> wind=(lighting.present&render::env_present::wind)?std::array<float,3>{lighting.windDirection[0],lighting.windDirection[1],lighting.windDirection[2]}:std::array<float,3>{0,0,0};
    const float t=static_cast<float>(totalTime);
    const auto origin=[](um::EffectBatch& b,const std::array<float,3>& p){for(int i=0;i<3;++i)b.origin[i]=p[i];};
    for(const auto& [guid,emitter]:particleSystem->emitters()){
        if(!drawn(guid))continue;
        if(const auto* q=std::get_if<particles::Quad>(&emitter.data)){
            if(q->count<=0)continue;
            if(mirrorLaunches.empty()){particles::LegacyRandom random(1);const auto mesh=particles::launchMesh(particles::forward::maxQuads,[&random](float lo,float hi){return random.range(lo,hi);});
                mirrorLaunches.reserve(particles::forward::maxQuads);for(size_t i=0;i<mesh.size();i+=4)mirrorLaunches.push_back(mesh[i].launch);}
            um::EffectBatch b{};b.emitterId=guid;b.kind=um::effect_kind::quad;b.blend=um::effect_blend::alpha;b.atlas=static_cast<uint32_t>(std::max(q->atlas,1));
            b.flags=um::effect_batch_flags::fog|um::effect_batch_flags::alphaTest|(q->hdr?um::effect_batch_flags::hdr:0u);origin(b,q->position);um::setFixedString(b.texture,q->texture);
            const size_t n=std::min<size_t>(static_cast<size_t>(q->count),mirrorLaunches.size());if(out.particles.size()+n>um::kMaxEffectParticles)continue;   // the writer would drop it: not evaluated
            b.firstParticle=static_cast<uint32_t>(out.particles.size());b.particleCount=static_cast<uint32_t>(n);
            for(size_t i=0;i<n;++i)out.particles.push_back(fx::quadParticle(*q,mirrorLaunches[i],t,wind));
            out.batches.push_back(b);
        }else if(const auto* x=std::get_if<particles::Explosion>(&emitter.data)){
            um::EffectBatch b{};b.emitterId=guid;b.kind=um::effect_kind::explosion;b.blend=um::effect_blend::alpha;b.atlas=static_cast<uint32_t>(std::max(x->atlas,1));
            b.flags=um::effect_batch_flags::fog|(x->hdr?um::effect_batch_flags::hdr|um::effect_batch_flags::alphaTest:0u);origin(b,x->position);um::setFixedString(b.texture,x->texture);
            b.firstParticle=static_cast<uint32_t>(out.particles.size());b.particleCount=1;out.particles.push_back(fx::explosionParticle(*x,t));out.batches.push_back(b);
        }   // render boxes (rain / snow) = weather: header intensities, not effects
    }
    // Spherical lights: outer = a point light (palette colour, the slot-3 lerp as drawSpheres), inner = a glow sprite.
    const auto& palette=environment.lights().palette();
    std::array<std::array<float,4>,8> colors{};
    {std::array<float,4> lerpColor{};const float k=static_cast<float>(std::abs(std::sin(totalTime*double(palette.lerpFrequency))));
        for(size_t i=0;i<4;++i)lerpColor[i]=palette.lerpColorStart[i]+(palette.lerpColorEnd[i]-palette.lerpColorStart[i])*k;
        colors={palette.color0,palette.color1,palette.color2,lerpColor,palette.color4,palette.color5,palette.color6,palette.color7};}
    for(const auto& [id,light]:sphericalLights.all()){
        if(!light.on||(!light.outerOn&&!light.innerOn))continue;
        um::EffectLight l{};l.lightId=id;for(int i=0;i<3;++i)l.position[i]=light.position[i];l.radius=light.outerRadius;l.innerRadius=light.innerRadius;l.intensity=light.innerIntensity;
        if(light.outerOn&&light.outerColor>=0&&light.outerColor<=7){l.flags|=um::effect_light_flags::outer;for(int i=0;i<4;++i)l.color[i]=colors[size_t(light.outerColor)][size_t(i)];}
        else for(int i=0;i<4;++i)l.color[i]=light.innerColor[size_t(i)];
        if(light.innerOn){l.flags|=um::effect_light_flags::inner;
            um::EffectBatch b{};b.emitterId=id;b.kind=um::effect_kind::glow;b.blend=um::effect_blend::alpha;b.atlas=1;origin(b,light.position);um::setFixedString(b.texture,light.texture);
            b.firstParticle=static_cast<uint32_t>(out.particles.size());b.particleCount=1;out.particles.push_back(fx::glowParticle(light.innerColor,light.innerRadius,light.innerIntensity));out.batches.push_back(b);}
        out.lights.push_back(l);
    }
    // Tracers: the strips the tracer pass built this frame (same order and visibility).
    {std::vector<std::pair<const tracers::System::Entry*,uint64_t>> all;for(const auto& item:tracers->entries())all.push_back({&item.second,item.first});
        std::sort(all.begin(),all.end(),[](const auto& a,const auto& b){return a.first->order<b.first->order;});
        for(const auto& [entry,id]:all){if(!(objects->placement(entry->anchor)!=nullptr&&visuals->visible(entry->anchor)))continue;
            const auto vertices=entry->model.vertices();if(vertices.size()<3)continue;
            um::EffectTracer tr{};tr.tracerId=id;tr.anchorId=entry->anchor;tr.firstVertex=static_cast<uint32_t>(out.tracerVertices.size());tr.vertexCount=static_cast<uint32_t>(vertices.size());
            tr.topology=0;tr.blend=um::effect_blend::alpha;tr.flags=1;for(int i=0;i<3;++i)tr.origin[i]=vertices[0].position[size_t(i)];
            for(const auto& v:vertices){um::EffectTracerVertex o{};for(int i=0;i<3;++i)o.position[i]=v.position[size_t(i)]-vertices[0].position[size_t(i)];fx::tracerColor(o,v.colour);out.tracerVertices.push_back(o);}
            out.tracers.push_back(tr);}}
    // Projected lights (blood splats): palette colour 0..2.
    for(const auto id:projectedLights.order()){const auto found=projectedLights.all().find(id);if(found==projectedLights.all().end())continue;const auto& p=found->second;
        if(!p.on||p.color<0||p.color>2)continue;
        um::EffectDecal d{};d.decalId=id;for(int i=0;i<3;++i){d.position[i]=p.position[size_t(i)];d.scale[i]=p.scale[size_t(i)];}
        for(int i=0;i<4;++i){d.rotation[i]=p.rotation[size_t(i)];d.color[i]=projectedLights.palette()[size_t(p.color)][size_t(i)];}
        d.radius=p.radius;d.flags=p.staticOnly?um::effect_decal_flags::staticOnly:0u;um::setFixedString(d.mesh,p.mesh);out.decals.push_back(d);}
}
void GameWorld::overlay(std::function<void()> draw,std::function<void()> lost){impl_->overlay=std::move(draw);impl_->onLost=std::move(lost);}
WorldFrameStats GameWorld::overlayFrame(){
    auto& m=*impl_;WorldFrameStats stats;
    if(m.lostGate.lost(m.backend->lost(),m.frameIndex)){m.mirrorLost();m.deviceLostFrame(false);return stats;}
    // DF64_UNITY_MIRROR: load screen, no scene (v1.5: new frameIndex). W3-F (L3-17): after mirrorClientFrame, so the header-only
    // frame carries bit6 when the client draws it (player down / client scene), and under the same publish cap as world frames.
    const bool clientDraws=m.mirror&&m.mirrorClientFrame();
    if(m.mirror){m.mirror->syncChildWindows(m.mirrorHwnd);if(m.mirrorDue(m.mirrorLastPublish))m.mirror->publishFlags(clientDraws?unity_mirror::header_flags::clientScene:0u);}
    const bool uiOnly=m.mirror&&!clientDraws&&m.mirrorUiBegin();   // v1.2 mirror-only: the loading UI goes to Unity too (round 2: not while the client draws)
    if(!uiOnly)m.backend->beginOverlayFrame();   // viewport, clear black + depth, BeginScene
    try{if(m.overlay)m.overlay();}catch(...){m.backend->abortScene();throw;}
    m.backend->endScene("overlay end scene");
    if(uiOnly)m.mirrorUiFinish();
    // DX11 loading frame: the same FrameProbe request path as the world frame (no camera yet).
    if(m.dx11){try{if(const auto tag=m.frameProbe.takeRequest()){uint32_t w=0,h=0;std::vector<uint8_t> pixels;bool swapchain=false;
            if(!m.backend->readBack(w,h,pixels,swapchain))throw std::runtime_error("dx11 frame probe read-back failed");
            const auto capture=m.frameProbe.store(*tag,w,h,0x10000u+87u,pixels,swapchain);
            logInfo("FrameProbe",capture.tag+" rgbNonblack="+std::to_string(capture.nonblack)+" swapchainTarget="+(capture.targetIsBackBuffer?"yes":"no")+" (overlay)");}}
        catch(const std::exception& e){logWarn("FrameProbe",e.what());}}
    const auto presented=m.backend->present();
    if(presented==PresentStatus::DeviceLost&&m.dx11){logWarn("GameWorld","DX11 device removed; frames stop");m.mirrorLost();if(m.onLost)m.onLost();return stats;}
    if(presented==PresentStatus::DeviceLost){logWarn("GameWorld","D3D9 device lost");m.particleRenderer->lost();m.tracerRenderer->lost();m.sphericalRenderer->lost();m.projectedRenderer->lost();m.clouds.reset();if(m.onLost)m.onLost();}
    else{if(presented==PresentStatus::Failed)m.backend->raisePresentFailure("overlay present");stats.presented=true;}
    return stats;
}
}
namespace df64::mw {
void GameWorld::nodeMetadata(uint64_t guid,uint64_t owner,int32_t resource){impl_->nodeInfo[guid]={owner,resource};}
void GameWorld::objectClipping(bool enabled,float maxRadius,float function){if(impl_->renderer)impl_->renderer->objectClipping(enabled,maxRadius,function);
    logInfo("GameWorld",std::string("object clipping (0x49): ")+(enabled?"on":"off")+" max radius "+std::to_string(maxRadius)+" function "+std::to_string(function));}
void GameWorld::videoOptions(const LiveVideoOptions& o){
    std::string note=impl_->backend?impl_->backend->videoOptions(o):std::string();
    if(impl_->renderer){const auto w=impl_->renderer->videoOptions(o);if(!w.empty())note+=(note.empty()?"":", ")+w;}
    logInfo("VideoOptions",std::string("applied (")+(impl_->dx11?"dx11":"d3d9")+"): "+(note.empty()?"no change on this backend":note));}
int32_t GameWorld::objectType(const Record& r){return objectTypeRequest(r,*impl_->objects,impl_->collision->scene());}
std::optional<SceneNode> GameWorld::sceneNode(uint64_t guid){
 if(const auto* p=impl_->objects->placement(guid)){const float r=64;const auto& c=p->position;for(const auto& n:sceneNodes({c[0]-r,c[1]-r,c[2]-r,c[0]+r,c[1]+r,c[2]+r}))if(n.guid==guid)return n;}
 if(const auto* o=impl_->collision->scene().findEngine(guid)){SceneNode n;n.guid=guid;n.owner=o->ownerGuid;n.resource=o->resourceType;n.physicsType=o->physicsType;n.object=*o;return n;}return {};
}
std::vector<SceneNode> GameWorld::sceneNodes(const std::array<float,6>& bounds){
 auto& m=*impl_;std::vector<SceneNode> result;
 const std::array<float,3> center{(bounds[0]+bounds[3])*0.5f,(bounds[1]+bounds[4])*0.5f,(bounds[2]+bounds[5])*0.5f};
 m.collision->ensureTerrain(center,std::max(bounds[3]-bounds[0],bounds[5]-bounds[2])*0.5f+1);
 m.collision->scene().query(bounds,[&](const phys::StaticObject& o){SceneNode n;n.guid=o.engineGuid;n.owner=o.ownerGuid;n.resource=o.resourceType;n.physicsType=o.physicsType;n.object=o;result.push_back(std::move(n));});
 for(const auto& entry:m.actorDefinitions){const auto* p=m.objects->placement(entry.first);if(!p)continue;
  auto cached=m.queryShapes.find(entry.second);if(cached==m.queryShapes.end()){auto shape=std::make_shared<phys::Shape>();if(const auto* c=m.shapes->find(entry.second)){shape->kind=phys::scheme_kind::sphereCollection;shape->boundCenter=c->boundingCenter;shape->boundRadius=c->boundingRadius;for(const auto& sp:c->spheres)shape->spheres.push_back({sp.center,sp.radius});}cached=m.queryShapes.emplace(entry.second,std::move(shape)).first;}
  const auto shape=cached->second;if(shape->spheres.empty())continue;SceneNode n;n.guid=entry.first;n.visible=visible(n.guid);n.object.key=n.guid;n.object.fixed=phys::fixOf(p->position);n.object.shape=shape;n.rotation=p->rotation;
  const auto* info=m.collisionCatalog->actor(entry.second);n.physicsType=info?info->physicsType:phys::type_bits::staticObject;n.character=info!=nullptr;
  n.resource=info?info->resourceType:-1;
  if(auto v=m.nodeInfo.find(n.guid);v!=m.nodeInfo.end()){n.owner=v->second.first;if(v->second.second>0)n.resource=v->second.second;}
  if(const auto type=m.objects->resourceType(n.guid))n.resource=*type;n.object.resourceType=n.resource;
  const auto x=phys::rotate(p->rotation,{1,0,0}),y=phys::rotate(p->rotation,{0,1,0}),z=phys::rotate(p->rotation,{0,0,1});n.object.rot={x[0],x[1],x[2],y[0],y[1],y[2],z[0],z[1],z[2]};
  const auto c=n.object.worldPoint(shape->boundCenter);bool intersects=true;for(size_t i=0;i<3;++i)if(c[i]+shape->boundRadius<bounds[i]||c[i]-shape->boundRadius>bounds[i+3])intersects=false;if(intersects)result.push_back(std::move(n));
 }
 return result;
}
// ---- AAC material probe (audit 3 L3-08) ----
// 012cfcb0 [D]: origin (x, y + Height, z), direction (0,-1,0), length Height + 0.5, 012ea330 mask 1 (static objects;
// mask 3 when SFAAC+0x9e, never set by a request), empty exclusion list; nearest hit -> 013d1750(face, object):
//  terrain (0127db10) -> 013d1a20 [D]: the attribute-table entry (subset) whose face range holds the face; the 8 bytes
//    at vertex offset 0x18 (port: TerrainVertex blendWeights, blendIndices) summed over the face's 3 vertices; the
//    strictly greatest (first on ties) index, remapped through [2,1,0,3,6,5,4,7] (016b033c) -> the subset palette
//    entry -> its near texture (port: TerrainMaterials layers[0]); an index past the palette logs "footsteps error"
//    and uses entry 0.
//  other mesh objects -> 013610b0 face -> subset, material texture 0 name [D] (013d1850 for multi-material objects is not
//    recovered [I]). The port's static collision triangles index the render mesh only for 0x0c schemes built from that
//    same mesh (compile_world_collision.py), so props whose collision mesh is another file give "" (default bucket) [I].
std::optional<std::string> GameWorld::footstepMaterial(const std::array<float,3>& origin,float length){
 auto& m=*impl_;if(!(length>0)||!std::isfinite(length))return std::nullopt;for(float v:origin)if(!std::isfinite(v))return std::nullopt;
 SceneLine q;q.origin=origin;q.direction={0,-1,0};q.length=length;q.nearest=true;
 std::optional<SceneHit> best;std::optional<SceneNode> bestNode;
 for(const auto& node:sceneNodes({origin[0]-.01f,origin[1]-length-.01f,origin[2]-.01f,origin[0]+.01f,origin[1]+.01f,origin[2]+.01f})){
  if(!(node.physicsType&phys::type_bits::staticObject)||node.character)continue;
  if(auto h=sceneLineNode(q,node))if(!best||h->distance<best->distance){best=h;bestNode=node;}}
 if(!best)return std::nullopt;
 const auto* binding=m.bindings->find(bestNode->object.typeId);if(!binding||best->triangle<0)return std::string();
 const uint32_t face=static_cast<uint32_t>(best->triangle);
 static std::map<std::string,std::shared_ptr<const Terrain>> terrainCache;static std::map<std::string,std::shared_ptr<const StaticMesh>> meshCache;
 const auto lower=[](std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;};
 try{
  if(std::filesystem::path(binding->mesh).extension()==".ter"){
   std::shared_ptr<const Terrain> t;if(const auto it=terrainCache.find(binding->mesh);it!=terrainCache.end())t=it->second;
   else{if(terrainCache.size()>=8)terrainCache.clear();t=std::make_shared<const Terrain>(readTerrain(readAsset(m.root/L"mesh"/binding->mesh)));terrainCache.emplace(binding->mesh,t);}
   std::string warning;auto name=animation_audio::terrainFootstepTexture(*t,face,*m.materials,warning);
   if(!warning.empty())logWarn("AAC",warning+" (mesh "+binding->mesh+")");return name;
  }
  const auto* type=m.collisionCatalog->type(bestNode->object.typeId);if(!type||lower(type->mesh)!=lower(binding->mesh))return std::string();
  std::shared_ptr<const StaticMesh> mesh;if(const auto it=meshCache.find(binding->mesh);it!=meshCache.end())mesh=it->second;
  else{if(meshCache.size()>=32)meshCache.clear();mesh=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(m.root/L"mesh"/binding->mesh)));meshCache.emplace(binding->mesh,mesh);}
  for(size_t s=0;s<mesh->materials.size();++s){const auto r=meshSubsetRange(*mesh,s);if(face<r.firstFace||face>=r.firstFace+r.faceCount)continue;
   if(const auto* o=authoredTextureOverride(*binding,static_cast<uint32_t>(s),0))return o->authoredName;
   return mesh->materials[s].textureNames.empty()?std::string():animationName(mesh->materials[s].textureNames[0]);}
  return std::string();
 }catch(const std::exception& e){Unimplemented::get().report("aac material probe",bestNode->object.typeId,binding->mesh,e.what());return std::string();}
}
}
