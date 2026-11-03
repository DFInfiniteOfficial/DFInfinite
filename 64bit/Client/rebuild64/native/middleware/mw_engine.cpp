#include "mw_engine.hpp"
#include "mw_combat.hpp"
#include "mw_profile.hpp"
#include "tracer_dispatch_phase.hpp"
#include <algorithm>
#include "mw_world.hpp"
#include "render_fallback.hpp"
#include "world_renderer_d3d9.hpp"
#include "mw_window.hpp"
#include "proxy_structs.gen.hpp"
#include "ui2d_d3d9.hpp"
#include "attachment_physics.hpp"
#include "ocean_state.hpp"
#include "misc_integration.hpp"
#include "../animation_audio_controller.hpp"
#include "../asset_io.hpp"
#include <chrono>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <cmath>
#include <initializer_list>
#include <map>
namespace df64::mw {
// Defined by swim_dev sensor_requests.cpp in THIS namespace. Block-scope externs
// inside ClientEngineModule::init bind to global symbols on this MSVC toolchain.
extern std::function<std::vector<SceneNode>(const std::array<float,6>&)> physicsSensorNodes;
extern std::function<bool(uint64_t,std::array<float,3>&)> physicsSensorObject,physicsSensorCamera;
namespace {
render::EnvVec4 rgba(const std::optional<ColorRGBA>& c){return c?render::EnvVec4{c->r,c->g,c->b,c->a}:render::EnvVec4{};}
render::EnvVec3 vec(const std::optional<Vec3>& v){return v?render::EnvVec3{v->x,v->y,v->z}:render::EnvVec3{};}
render::EnvQuat quat(const std::optional<Quat>& q){return q?render::EnvQuat{q->x,q->y,q->z,q->w}:render::EnvQuat{0,0,0,1};}
std::array<float,3> arr(const std::optional<Vec3>& v){return v?std::array<float,3>{v->x,v->y,v->z}:std::array<float,3>{};}
std::array<float,4> arrq(const std::optional<Quat>& q){return q?std::array<float,4>{q->x,q->y,q->z,q->w}:std::array<float,4>{0,0,0,1};}
Vec3 vec3(const std::array<float,3>& a){return {a[0],a[1],a[2]};}
Quat jei(const std::array<float,4>& q){return {q[3],q[0],q[1],q[2]};}
// Test-phase trace: all fields of a record (strings and nested records included), header GUIDs first.
std::string describe(const Record& r,int depth=0){
    std::string out=std::string(r.name())+"("+std::to_string(r.id)+") h0="+std::to_string(r.header[0]);
    for(uint16_t i=0;i<r.desc->fieldCount;++i){const auto& v=r.fields[i];out+=std::string(" ")+r.desc->fields[i].name+"=";
        if(auto* n=std::get_if<int64_t>(&v))out+=std::to_string(*n);else if(auto* d=std::get_if<double>(&v))out+=std::to_string(*d);
        else if(auto* t=std::get_if<std::string>(&v))out+="'"+*t+"'";
        else if(auto* rec=std::get_if<RecordPtr>(&v)){if(!*rec)out+="null";else if(depth<2)out+="{"+describe(**rec,depth+1)+"}";else out+=(*rec)->name();}
        else if(auto* ss=std::get_if<std::vector<std::string>>(&v)){out+="[";for(const auto& x:*ss)out+="'"+x+"' ";out+="]";}
        else if(auto* rs=std::get_if<std::vector<RecordPtr>>(&v)){out+="["+std::to_string(rs->size())+" records]";}
        else if(std::holds_alternative<std::monostate>(v))out+="-";else out+="[array]";}
    return out;
}
bool flag(const Record& r,const char* name){const int i=r.fieldIndex(name);return i>=0 && getInt(r,static_cast<size_t>(i))!=0;}
uint64_t guidField(const Record& r,const char* name){const int i=r.fieldIndex(name);if(i<0)return 0;const auto g=getGuid(r,static_cast<size_t>(i));return g.value_or(0);}
// Java gng -> native ObjectSpawnTemplate (names: resource_assemble_spawn.hpp, alphabetical reflection list 00fbbxxx).
// Engine objects for the physics: the ActorObjectRequests placement (16.16 position, rotation) of a GUID.
class EnginePhysicsHost final : public PhysicsHost {
    GameWorld& world_;
public:
    explicit EnginePhysicsHost(GameWorld& w):world_(w){}
    bool pose(uint64_t guid,std::array<int32_t,3>& fixed,std::array<float,4>& rotation)const override{
        const auto* f=world_.objects().fixedPosition(guid);const auto* q=world_.objects().rotation(guid);if(!f||!q)return false;fixed=*f;rotation=*q;return true;
    }
    void setPosition(uint64_t guid,const std::array<int32_t,3>& fixed)override{world_.objects().setFixed(guid,fixed);}
    void setPose(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& rotation)override{world_.objects().setFixedPose(guid,fixed,rotation);}
    uint64_t attachedParent(uint64_t guid)override{const auto l=world_.visuals().attachmentLink(guid);return l?l->parent:0;}   // [modern ocean round 4]
    void renderPose(uint64_t guid,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>& p)override{world_.streamRenderPose(guid,p);}
    void bodyRenderPose(uint64_t guid,const std::optional<std::array<int32_t,3>>& p)override{world_.bodyRenderPose(guid,p);}
    std::optional<std::array<float,6>> localBounds(uint64_t guid)override{return world_.actorLocalBounds(guid);}   // [modern ocean round 7]
    void wavePose(uint64_t guid,const std::optional<WavePose>& p)override{   // [modern ocean round 7] drawn pose only
        if(!p){world_.wavePose(guid,std::nullopt);return;}
        GameWorld::WavePose w;for(size_t i=0;i<3;++i){w.position[i]=objectUnfixed(p->position[i]);w.flatPosition[i]=objectUnfixed(p->flatPosition[i]);}w.rotation=p->rotation;w.rotate=p->rotate;
        w.hull=p->hull;w.flatRotation=p->flatRotation;w.halfL=p->halfL;w.halfB=p->halfB;w.cx=p->cx;w.cz=p->cz;world_.wavePose(guid,w);}
    const std::string* definition(uint64_t guid)const override{return world_.actorDefinition(guid);}
    uint64_t newGuid(uint64_t hint)override{return world_.newLocalGuid(hint);}
};
// The spawned object's spawn shape with its WaterTransition Floating height (013dffc0 +0x98).
SpawnShape spawnShapeFor(GameWorld& world,const std::string& key,const SpawnShape* shape){
    SpawnShape out=shape?*shape:SpawnShape{};
    if(const auto* info=world.collisionCatalog().actor(key))out.waterFloating=info->water.floating;
    return out;
}
ObjectSpawnTemplate spawnTemplate(const px::P470_gng& g){
    ObjectSpawnTemplate s;s.type=static_cast<uint32_t>(g.Type);s.allowSpawnOnResourceTypes=g.huW.value_or(std::vector<int32_t>{});s.alignWithTriNormal=g.gfR;
    s.contactSweepConeAngle=g.fhS;s.forceInsertExactlyAtPosition=g.huX;s.forceSpawn=g.fhZ;s.ignoreDynamicObjects=g.eCD;s.ignorePhysicsObjectTypes=static_cast<uint32_t>(g.fe);
    s.numContactSweepTries=g.fhR;s.numRandomSpawnTries=g.fhL;s.numSphereShells=g.huY;s.position=arr(g.Position);s.positionIsInLiquid=g.fhD;s.radius=g.Radius;
    s.rayDir=arr(g.fhK);s.rayLength=g.fhQ;s.rotation=arrq(g.Rotation);s.sweepToTriCenter=g.gfQ;
    return s;
}
}
ClientEngineModule::ClientEngineModule(Application& app):Module(app,"ClientEngine"),physics_(std::make_unique<NoPhysics>()){}
ClientEngineModule::~ClientEngineModule()=default;
bool ClientEngineModule::init(const XmlNode*){
    if(!app_.window){logError("ClientEngine","no game window");return false;}
    // dfrender.backend (INTEGRATION_SLICE1.md, INTEGRATION_SLICE2_3.md): one backend per process, chosen before the device
    // exists. d3d9 = default (no log line); dx11 = dx11_dev swapchain + ui11 + streamed world (pending subsystems logged).
    if(app_.config.renderBackend!=RenderBackendKind::D3D9)logInfo("ClientEngine",std::string("render backend ")+renderBackendName(app_.config.renderBackend)+" (from "+app_.config.renderBackendSource+")");
    try{
        const auto size=app_.window->renderSize();
        // audit3 L3-03: a dx11 start failure retries the whole world host once with d3d9 (render_fallback.hpp); the
        // config then says d3d9 so later backend-name users (frame captures) match what runs.
        world_=createWithD3D9Fallback(app_.config.renderBackend,RenderBackendKind::DX11,RenderBackendKind::D3D9,[&](RenderBackendKind kind){
            return std::make_unique<GameWorld>(app_.window->handle(),app_.config.width>0?app_.config.width:size.cx,app_.config.height>0?app_.config.height:size.cy,app_.config.waitForVSync,kind,PostProcessSettings{app_.config.postProcess,app_.config.postMotionBlur,app_.config.postSsao},app_.config.presentInterval,static_cast<uint32_t>(app_.config.textureAnisotropy),app_.config.enhanced);},
            [&](const std::string& why){logError("ClientEngine",why);Unimplemented::get().report("engine",0,"dx11 backend",why);app_.config.renderBackendSource="d3d9 fallback after dx11 start failure";});
        logInfo("ClientEngine","presentation preference: "+app_.config.presentationPreference);
    }catch(const std::exception& e){
        logError("ClientEngine",std::string("world host unavailable: ")+e.what());
        Unimplemented::get().report("engine",0,"GameWorld","world host failed to initialize: "+std::string(e.what()));
        world_.reset();
    }
    if(world_){
        combat_=std::make_unique<CombatRuntime>(*world_,cameras_,[this](const Record& rec){if(app_.java)app_.java->post(rec);},app_.config.width,app_.config.height);
        combat_->sensorRate(app_.config.sensorHz);
        persistedVideoOptions();
        physicsHost_=std::make_unique<EnginePhysicsHost>(*world_);
        {   // swim_dev sensor module (swim_dev/src/sensor_requests.cpp): sphere / AOI scene, carrier positions, camera eye (0x209)
            physicsSensorNodes=[this](const std::array<float,6>& box){return world_->sceneNodes(box);};
            physicsSensorObject=[this](uint64_t g,std::array<float,3>& p){std::array<float,4> q{};return world_->objectPose(g,p,q);};
            physicsSensorCamera=[this](uint64_t g,std::array<float,3>& p){const auto* c=cameras_.audioLookup(g);if(!c)return false;p=c->view.eye;return true;};
        }
        try{physics_=makeNativePhysics(*physicsHost_,world_->collision(),world_->collisionCatalog(),world_->collisionShapes());}
        catch(const std::exception& e){logError("ClientEngine",std::string("native physics unavailable: ")+e.what());physics_=std::make_unique<NoPhysics>();}
        cameras_.motion=[this](uint64_t guid){return physics_->cameraMotion(guid);};
        if(world_->mirrorActive())world_->mirrorWaterState([this](uint64_t guid){return physics_->waterState(guid);});   // DF64_UNITY_MIRROR v1.5 only
        world_->objects().physicsReset([this](uint64_t g,const std::array<int32_t,3>& f,const std::array<float,4>& q){physics_->reset(g,f,q);});
        world_->objects().physicsUnlink([this](uint64_t g,bool removed){physics_->unlink(g,removed);});
        world_->particles().host(particles::ParticleSystem::Host{
            [this](const Record& response){if(app_.java)app_.java->post(response);},
            [this](uint64_t hint){return world_->newLocalGuid(hint);},
            [this](uint64_t id,const particles::V3& position){
                if(world_->objects().exists(id))return false;
                world_->objects().insertEngineObject(id,ActorPlacement{position,{0,0,0,1}});return true;},
            [this](uint64_t id){ObjectRemoveRequest r;r.objectGuid=id;r.mode=2;const auto result=world_->objects().remove(r);
                if(result==0){world_->forgetParticleRelations(id);cameras_.forgetObject(id);}return result;},
            [this](uint64_t id,particles::V3& position){std::array<float,4> rotation{};return world_->objectPose(id,position,rotation);},
            [this](uint64_t id,const particles::V3& position){ObjectMovementRequest r;r.objectGuid=id;r.mode=move_modes::setAbsolute;r.position=position;return world_->objects().move(r)==0;},
            [this](uint16_t id,const std::string& why){particleDispatchFailed_=true;Unimplemented::get().report("particles",id,"request",why);}});

        world_->visuals().host(visual::VisualSystem::Host{
            [this](const Record& rec){if(app_.java)app_.java->post(rec);},
            [this](uint64_t g,ActorPlacement& p){return world_->visualPose(g,p.position,p.rotation);},
            [this](uint64_t g){return world_->visible(g);},
            [this](uint64_t g,bool attach,bool collision){
                auto* bridge=dynamic_cast<visual::AttachmentPhysics*>(physics_.get());
                return bridge?bridge->visualAttach(g,attach,collision):!physics_->fixedPosition(g).has_value();},
            [this](uint64_t g,const ActorPlacement& p){
                if(auto* bridge=dynamic_cast<visual::AttachmentPhysics*>(physics_.get()))bridge->visualFollow(g,p);
                ObjectMovementRequest move;move.objectGuid=g;move.mode=move_modes::setAbsolute;move.position=p.position;move.rotation=p.rotation;
                (void)world_->objects().move(move);},
            [this](uint64_t g,bool visible){world_->setVisible(g,visible);}});

    }
    // 2D UI layer (SF2DRequestManager 01314d00 / SF2DSceneManager 01210be0): ui_dev/INTEGRATION.md.
    // Audio is independent of D3D initialization; resource length replies work in NOSOUND mode.
    audio_=std::make_unique<audio::AudioSystem>(audio::AudioSystem::Host{
        [this](const Record& r){if(app_.java)app_.java->post(r);},
        audio::AudioSystem::originalGuid,
        audio::AudioSystem::originalReleaseGuid,
        [this](uint64_t id){if(audio_)audio_->removeRelations(id);},
        [this](uint64_t id,audio::AudioSystem::Pose& p){
            std::array<float,3> position{};std::array<float,4> rotation{};
            if(!world_||!world_->objectPose(id,position,rotation))return false;
            p.position={position[0],position[1],position[2]};p.rotation={rotation[3],rotation[0],rotation[1],rotation[2]};return true;},
        [this](uint64_t id,audio::AudioSystem::Pose& p){
            const auto* c=cameras_.audioLookup(id);if(!c)return false;
            p.position={c->view.eye[0],c->view.eye[1],c->view.eye[2]};
            p.rotation={c->view.rotation[3],c->view.rotation[0],c->view.rotation[1],c->view.rotation[2]};return true;}
    },dataRoot());
    (void)audio_->initializeOutput();
    {   // Audit 3 L3-08: animation-driven sounds (footsteps), on by default since unity29 (DF64_ANIM_AUDIO=0 turns them off).
        wchar_t flag[8];const DWORD n=GetEnvironmentVariableW(L"DF64_ANIM_AUDIO",flag,8);
        const bool off=n>0&&n<8&&std::wstring(flag,n)==L"0";
        if(world_&&!off){
            auto random=std::make_shared<animation_audio::MsvcRand>();
            aac_=std::make_unique<animation_audio::Controllers>(animation_audio::ControllerHost{
                [this](uint64_t object,double& blend,std::vector<animation_audio::Track>& tracks){
                    if(!world_||!world_->actors().contains(object))return false;const auto* mixer=world_->actors().mixer(object);if(!mixer)return false;
                    blend=mixer->priorityBlend();tracks.clear();
                    for(size_t i=0;i<ActorTrackMixer::maxTracks;++i){const auto& t=mixer->track(i);animation_audio::Track a;
                        a.present=t.clip!=nullptr&&t.clip->duration>0;if(a.present){a.name=ActorClipLibrary::lower(animationName(t.clip->header));a.duration=t.clip->duration;}
                        a.position=t.position;a.weight=t.weight;a.priority=t.priority;a.enabled=t.enabled;tracks.push_back(std::move(a));}
                    return true;},
                [this](uint64_t object,std::array<float,3>& p){std::array<float,4> q{};return world_&&world_->objectPose(object,p,q);},
                [this](const std::array<float,3>& origin,float length)->std::optional<std::string>{if(!world_)return std::nullopt;return world_->footstepMaterial(origin,length);},
                [this](uint64_t sound,const std::array<float,3>& p,double now){return audio_&&audio_->playAt(sound,{p[0],p[1],p[2]},now);},
                [this](uint64_t sound){if(audio_)(void)audio_->stopSound(sound);},
                []{return static_cast<uint32_t>(std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count());},
                [random]{return (*random)();}});
            logInfo("AAC","animation audio controllers enabled (default on, DF64_ANIM_AUDIO=0 = off): footsteps / animation-phase sounds routed (012cf640)");
        }
    }    ui2d_=std::make_unique<ui2d::Ui2DSystem>(ui2d::Ui2DSystem::Host{
        [this](const Record& rec){if(app_.java)app_.java->post(rec);},
        [this](uint64_t hint){return world_?world_->newLocalGuid(hint):hint;}});
    if(world_){
        try{auto* legacy=world_->renderBackend().d3d9();
            if(legacy)ui2d_->backend(ui2d::createD3D9Backend(legacy->device,dataRoot()/L"texture"));
            else{auto ui=world_->renderBackend().createUiBackend(dataRoot()/L"texture");if(!ui)throw std::runtime_error("render backend has no 2D layer");ui2d_->backend(std::move(ui));}}
        catch(const std::exception& e){logError("ClientEngine",std::string("2D layer unavailable: ")+e.what());
            Unimplemented::get().report("2D layer",0,"D3D9 backend",e.what());}
        world_->overlay([this]{if(ui2d_)ui2d_->render();},[this]{if(ui2d_)ui2d_->deviceLost();});
    }    misc_=std::make_unique<misc::MiscRequests>(misc::MiscHost{   // misc_dev/INTEGRATION.md
        [this](const Record& rec){if(app_.java)app_.java->post(rec);},
        [this](uint64_t hint){return world_?world_->newLocalGuid(hint):hint;},
        [this](uint64_t g,std::array<float,3>& p,std::array<float,4>& q){   // engine 16.16 placement, not the stream render pose
            const auto* pl=world_?world_->objects().placement(g):nullptr;if(!pl)return false;p=pl->position;q=pl->rotation;return true;},
        [this](uint64_t g,const std::array<float,3>& p,const std::array<float,4>& q){
            if(!world_)return false;ObjectMovementRequest move;move.objectGuid=g;move.mode=move_modes::setAbsolute;move.position=p;move.rotation=q;
            return world_->objects().move(move)==0;},
        [this](uint64_t g)->std::optional<misc::MiscCamera>{
            const auto* c=cameras_.audioLookup(g);if(!c)return std::nullopt;
            misc::MiscCamera v;v.eye=c->view.eye;v.rotation=c->view.rotation;v.fov=c->view.fov;v.nearPlane=c->view.nearPlane;v.farPlane=c->view.farPlane;v.active=c->active;return v;},
        [this]()->std::array<int,2>{
            SIZE s{app_.config.width,app_.config.height};if(app_.window)s=app_.window->renderSize();
            return {app_.config.width>0?app_.config.width:static_cast<int>(s.cx),app_.config.height>0?app_.config.height:static_cast<int>(s.cy)};},
        [this]{return world_!=nullptr;}});
    cameras_.onCreate=[this](const SceneCamera& c){if(world_)world_->cameraStreaming(c);};
    cameras_.sweep=[this](const auto& origin,const auto& delta,float radius,uint32_t ignoreTypes,const auto& exclude){
        if(!world_)return 1.0f;
        world_->prepareSpawnCollision(origin,phys::length(delta)+radius);
        SceneQueries queries([this](const auto& bounds){return world_->sceneNodes(bounds);});
        return queries.sweepSphere(origin,delta,radius,ignoreTypes,exclude);
    };
    if(app_.config.bootCameraEye){
        // NOT original: an operator-configured view used only until Java creates a camera.
        bootCamera_.eye=*app_.config.bootCameraEye;const auto& t=app_.config.bootCameraTarget;
        const float dx=t[0]-bootCamera_.eye[0],dy=t[1]-bootCamera_.eye[1],dz=t[2]-bootCamera_.eye[2];const float len=std::sqrt(dx*dx+dy*dy+dz*dz);
        if(len>1e-6f){const float yaw=std::atan2(dx,dz),pitch=-std::asin(dy/len);const float cy=std::cos(yaw*.5f),sy=std::sin(yaw*.5f),cp=std::cos(pitch*.5f),sp=std::sin(pitch*.5f);
            bootCamera_.rotation={cy*sp,sy*cp,-sy*sp,cy*cp};}
        bootCamera_.valid=true;
    }
    return true;
}
void ClientEngineModule::shutdown(){physicsSensorNodes={};physicsSensorObject={};physicsSensorCamera={};if(audio_)audio_->shutdown();Unimplemented::get().dump(portRoot()/L"reports"/L"sfmiddleware64_unimplemented.json");}
void ClientEngineModule::enqueue(std::vector<RecordPtr>&& list){for(auto& r:list)pending_.push_back(std::move(r));list.clear();}
bool ClientEngineModule::receiptWanted(const Record& r,int32_t result)const{return flag(r,"awP") || (flag(r,"jse") && result!=0);}
// Engine-request receipts are per family [D]: payload {ada, ckF engine GUID, pt request GUID, cW result}, sent when
// Receipt is set or ConditionalReceipt and result != 0. Object 1024 -> 0xcb agy (012ffb30), light 1536 -> 0xda jng
// (012fdfc0), camera 2048 -> 0xbe djr (01311e90), sensor -> 0xd0 fwe (0130b860), environment -> 0xc1 aig (013182f0).
namespace {
template<class R> RecordPtr receiptRecord(uint64_t requesting,uint64_t objectGuid,uint64_t requestGuid,int32_t result){R a;a.ada=requesting;a.ckF=objectGuid;a.pt=requestGuid;a.cW=result;return a.to();}
RecordPtr familyReceipt(uint16_t receiptId,uint64_t requesting,uint64_t objectGuid,uint64_t requestGuid,int32_t result){
    switch(receiptId){
    case px::P203_agy::kId:return receiptRecord<px::P203_agy>(requesting,objectGuid,requestGuid,result);
    case px::P218_jng::kId:return receiptRecord<px::P218_jng>(requesting,objectGuid,requestGuid,result);
    case px::P190_djr::kId:return receiptRecord<px::P190_djr>(requesting,objectGuid,requestGuid,result);
    case px::P194_gku::kId:return receiptRecord<px::P194_gku>(requesting,objectGuid,requestGuid,result);   // animation 01322530
    case px::P216_cuz::kId:return receiptRecord<px::P216_cuz>(requesting,objectGuid,requestGuid,result);   // shader 013202a0
    case px::P208_fwe::kId:return receiptRecord<px::P208_fwe>(requesting,objectGuid,requestGuid,result);
    case px::P221_gbx::kId:return receiptRecord<px::P221_gbx>(requesting,objectGuid,requestGuid,result);
    default:return receiptRecord<px::P193_aig>(requesting,objectGuid,requestGuid,result);
    }
}
}
void ClientEngineModule::receipt(const Record& r,uint16_t receiptId,uint64_t requesting,uint64_t objectGuid,int32_t result){
    if(!receiptWanted(r,result) || !app_.java)return;
    app_.java->post(*familyReceipt(receiptId,requesting,objectGuid,guidField(r,"GUID"),result));
}
// DF64 admin tools (NOT original): admin_env.txt poll (250 ms, write-time check) and the GM movement of the local
// controlled body (camera target; mounted = the mount, which ignores fly). Space = up, Ctrl = down (a_Walk) while flying:
// C is a_Crouch (a toggle) in the game's bindings, Space is a_Jump (the fly step ignores the jump).
void ClientEngineModule::adminTick(const GameClock& clock){
    auto& s=admin::current();
    if(adminWatcher_.poll(clock.totalTime,s))logInfo("AdminEnv","admin_env: "+admin::describe(s));
    ocean::setLocalBody(cameras_.activeTarget());   // [2026-10-28] "the LOCAL character is aboard" (mw_physics oceanPresentation); read only on a modern server
    PhysicsWorld::AdminMove a;
    if(s.moveOn()){
        a.body=cameras_.activeTarget();a.speed=s.speed;a.fly=s.fly&&!cameras_.activeMount();
        a.up=admin::keys().up();a.down=admin::keys().down();
        if(lastCamera_.valid){const auto& q=lastCamera_.rotation;   // camera forward = rotation * +Z (D3D LH); its y = sin(pitch)
            const float fy=2.0f*(q[1]*q[2]-q[3]*q[0]);if(std::isfinite(fy))a.pitchSin=std::clamp(fy,-1.0f,1.0f);}
    }
    physics_->adminMove(a);
}
void ClientEngineModule::tick(const GameClock& clock){
    PhaseProfile profile("engine");
    clockTotal_=clock.totalTime;
    auto work=std::move(pending_);pending_.clear();
    dispatchTracerPhase(work,[this](const RecordPtr& r){
        try{dispatch(r);}catch(const std::exception& e){
            logError("ClientEngine",std::string("request ")+std::to_string(r->id)+" ("+r->name()+") failed: "+e.what());
            Unimplemented::get().report("engine request failure",r->id,r->name(),e.what());
        }
    });
    publishDisplayMode();   // Alt+Enter and the first frame (cheap: a string compare when unchanged)
    followWindowSize(clock.totalTime);   // [2026-10-30] resize / Alt+Enter / Options > Video: the renderer follows the window
    if(misc_)misc_->tick(clock.totalTime,clock.frameTime);   // 0126ac60 interpolating timers after the request dispatch
    profile.mark("requests");if(world_){try{world_->syncCollision();}catch(const std::exception& e){Unimplemented::get().report("static collision",0,"syncCollision",e.what());}}
    profile.mark("collision_sync");adminTick(clock);physics_->step(clock.totalTime,clock.frameTime);profile.mark("physics");
    for(auto& response:physics_->takeResponses())if(app_.java)app_.java->post(*response);
    if(!world_){if(audio_)audio_->tick(clock.totalTime);return;}
    SceneCamera camera;
    // [2026-11-01 camera rebind] (not original) after a teleport / login / respawn the camera must follow the controlled
    // character even if the game's controller hand-over failed (CameraManager::safety); idle while an area loads.
    if(areaLoad_.empty()){uint64_t serial=0;const auto body=physics_->controlledBody(serial);
        cameras_.safety(body,serial,[this](uint64_t g,std::array<float,3>& p,std::array<float,4>& q){return world_->renderPose(g,p,q);},clock.totalTime);}
    // 012d2c90 reads the target's eng+0x14, the 0133c740 interpolated position: the camera follows the drawn body.
    const bool have=cameras_.evaluate([this](uint64_t g,std::array<float,3>& p,std::array<float,4>& q){return world_->renderPose(g,p,q);},camera,clock.frameTime);
    for(const auto& attached:cameras_.attachmentPoses()){
        ObjectMovementRequest move;move.objectGuid=attached.object;move.mode=move_modes::setAbsolute;
        move.position=attached.position;move.rotation=attached.rotation;
        (void)world_->objects().move(move);
    }
    if(aac_){   // SFAAC per-frame update (012cf640) before the audio tick that starts the chosen 3D sounds
        try{aac_->tick(clock.totalTime);}catch(const std::exception& e){Unimplemented::get().report("animation audio",0,"Controllers::tick",e.what());}
        if(clock.totalTime>=nextAacLog_){if(nextAacLog_>0){const auto& s=aac_->stats();std::string groups;for(const auto& [g,n]:s.playsByGroup)groups+=" "+g+"="+std::to_string(n);
                logInfo("AAC","last 30 s: controllers "+std::to_string(aac_->size())+", evaluations "+std::to_string(s.evaluations)+", phase triggers "+std::to_string(s.triggers)+", sounds started "+std::to_string(s.plays)+(groups.empty()?std::string():" ("+groups.substr(1)+")")
                    +", material probes "+std::to_string(s.probes)+" (misses "+std::to_string(s.probeMisses)+"), no bucket "+std::to_string(s.noBucket)+", waiting for object "+std::to_string(s.objectMissing));aac_->resetStats();}
            nextAacLog_=clock.totalTime+30.0;}
    }
    if(audio_){
        audio_->setListenerUnderwater(world_->cameraUnderwater());   // [2026-11-01] rain / wind ambience muffled under water
        audio_->tick(clock.totalTime); // evaluates actual camera/object audio relations before minimized/no-camera returns
    }
    if(ui2d_ && app_.window){   // focus hook: hardware cursor re-applied after re-activation
        const int active=GetForegroundWindow()==app_.window->handle()?1:0;
        if(active!=lastActive_){lastActive_=active;ui2d_->windowActive(active!=0);}
    }
    if(!have){
        if(!bootCamera_.valid){
            // No scene camera yet (load screen): the original frame still runs the 2D pass on an empty scene.
            if(!(app_.window && app_.window->state()==window_state::minimized)){
                try{(void)world_->overlayFrame();}catch(const std::exception& e){Unimplemented::get().report("world frame",0,"GameWorld::overlayFrame",e.what());}
            }
            return;
        }
        camera=bootCamera_;
    }
    profile.mark("camera_audio_ui_focus");lastCamera_=camera;lastCamera_.valid=true;
    const SceneCamera liveCamera=camera;
    runAreaLoadSensors(clock);
    if(combat_)combat_->tick(clock.totalTime);
    if(app_.window && app_.window->state()==window_state::minimized)return;
    // A render failure is reported and the frame dropped; it does not end the application tick (Java keeps running).
    world_->levels().fastLoading(app_.firstLoadFast());   //00a5df80 ->0198dda4 ->01265dc0 budget x10
    if(app_.config.freezeFrameSeconds>=0){   // DF64_FREEZE_FRAME: render camera + render clock only
        if(firstWorldFrameAt_<0)firstWorldFrameAt_=clock.totalTime;
        if(frozenAt_<0&&clock.totalTime-firstWorldFrameAt_>=app_.config.freezeFrameSeconds){
            frozenAt_=clock.totalTime;frozenCamera_=liveCamera;world_->freezeRenderClock(clock.totalTime);
            logInfo("ClientEngine","freeze frame: render clock and camera frozen at "+std::to_string(clock.totalTime)+" s (gameplay, physics, network and streaming keep running)");}
        if(frozenAt_>=0){camera=frozenCamera_;
            const char* suffix[]={"a","b"};const double at[]={3.0,4.0};
            if(freezeCaptures_<2&&clock.totalTime-frozenAt_>=at[freezeCaptures_]){
                world_->captureFrame(std::string("freeze_")+renderBackendName(app_.config.renderBackend)+"_"+suffix[freezeCaptures_]);++freezeCaptures_;}}
    }
    if(world_->mirrorActive())world_->mirrorFocus(cameras_.activeTarget(),cameras_.activeFirstPerson(),cameras_.activeMount());   // DF64_UNITY_MIRROR only
    try{const auto st=world_->frame(camera,clock.totalTime,clock.frameTime);
        if(clock.totalTime>=nextFrameLog_){nextFrameLog_=clock.totalTime+5.0;
            logInfo("GameWorld","frame: eye "+std::to_string(camera.eye[0])+" "+std::to_string(camera.eye[1])+" "+std::to_string(camera.eye[2])+" rot "+std::to_string(camera.rotation[0])+" "+std::to_string(camera.rotation[1])+" "+std::to_string(camera.rotation[2])+" "+std::to_string(camera.rotation[3])
                +" fov "+std::to_string(camera.fov)+" near "+std::to_string(camera.nearPlane)+" far "+std::to_string(camera.farPlane)+"; sky "+std::to_string(st.skyDrawn)+", terrain drawn "+std::to_string(st.terrainDrawn)+" culled "+std::to_string(st.terrainCulled)
                +", levels "+std::to_string(st.levels)+", props "+std::to_string(st.propInstances)+", actors "+std::to_string(st.actorsDrawn)+" (first at "+std::to_string(st.firstActor[0])+" "+std::to_string(st.firstActor[1])+" "+std::to_string(st.firstActor[2])+")"+", presented "+(st.presented?"yes":"no")+(st.actorSummary.empty()?std::string():"; actors: "+st.actorSummary));}}
    catch(const std::exception& e){Unimplemented::get().report("world frame",0,"GameWorld::frame",e.what());}
    profile.mark("render");if(clock.totalTime>=nextCountLog_){nextCountLog_=clock.totalTime+30.0;   // test phase 4: requests per id and 0x7a outcomes
        std::vector<std::pair<uint64_t,uint16_t>> v;for(const auto& [id,n]:handled_)v.push_back({n,id});std::sort(v.rbegin(),v.rend());
        std::string line;for(size_t i=0;i<v.size() && i<20;++i){const auto* d=proxyClass(v[i].second);line+=(i?" ":"")+std::string(d?d->shortName:"?")+"/"+std::to_string(v[i].second)+"="+std::to_string(v[i].first);}
        std::string moves;for(const auto& [k,n]:moveResults_)moves+=" mode 0x"+[](unsigned x){char b[16];snprintf(b,sizeof b,"%x",x);return std::string(b);}(k.first)+" result "+std::to_string(k.second)+" x"+std::to_string(n);
        logInfo("ClientEngine","requests by id: "+line+(moves.empty()?std::string():"; 0x7a:"+moves));
    }
    if(clock.totalTime>=nextDump_){nextDump_=clock.totalTime+10.0;Unimplemented::get().dump(portRoot()/L"reports"/L"sfmiddleware64_unimplemented.json");}
}
std::shared_ptr<const animation_audio::Texgroups> ClientEngineModule::texgroups(const std::string& name){
    // 01290630: one texgroup config per file name (reference counted in the original), relative to the xml root.
    std::string key=name;for(auto& c:key){if(c=='\\')c='/';c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
    if(const auto it=texgroups_.find(key);it!=texgroups_.end())return it->second;
    std::shared_ptr<const animation_audio::Texgroups> loaded;
    try{if(key.empty()||key.front()=='/'||key.find("..")!=std::string::npos||key.find(':')!=std::string::npos)throw std::runtime_error("unsafe texgroup path");
        const auto bytes=readAsset(dataRoot()/L"xml"/std::filesystem::path(key));auto t=animation_audio::Texgroups::parse(std::string(bytes.begin(),bytes.end()));
        logInfo("AAC","texgroups "+key+": "+std::to_string(t.groups())+" groups, "+std::to_string(t.textures())+" textures");loaded=std::make_shared<const animation_audio::Texgroups>(std::move(t));}
    catch(const std::exception& e){logWarn("AAC","texgroup config "+key+" not loaded: "+e.what()+" (only \"default\" buckets can play)");}
    texgroups_[key]=loaded;return loaded;
}
void ClientEngineModule::animationAudioRequest(const Record& r){
    int32_t result=0;
    try{switch(r.id){
    case px::P1398_iwt::kId:{const auto p=px::P1398_iwt::from(r);
        // [D] 013249e0 refuses a missing object. Port deviation (footstep fix 2026-10-31): Java posts 0x576 from igg.initialize()
        // BEFORE the object's 0xad assemble reaches this single in-order dispatcher (live log: every iwt preceded its 0xad), so
        // the original check refused every controller and all 0x56e / 0x571 failed ("Could not find the controller").
        // The controller is created anyway; its update finds no animated object (no evaluation) until the actor exists.
        if(!world_->actors().contains(p.bT))logInfo("AAC","AAC: animated object "+std::to_string(p.bT)+" not assembled yet; controller "+std::to_string(p.wp.value_or(0))+" waits for it");
        result=aac_->create(p.wp.value_or(0),p.bT,p.bqB,p.jkH?texgroups(*p.jkH):nullptr);break;}
    case px::P1390_cg::kId:{const auto p=px::P1390_cg::from(r);animation_audio::Rule rule;rule.sets=p.dl.value_or(std::vector<std::string>{});
        rule.thresholds={p.dm,p.dn,p.dp,p.dq};rule.probability=p.do_;rule.type=p.type;   // native order left, right, left2, right2
        result=aac_->sets(p.bT,std::move(rule));if(result<0)logWarn("AAC","AAC: Could not find the controller "+std::to_string(p.bT));break;}
    case px::P1393_hdy::kId:{const auto p=px::P1393_hdy::from(r);
        result=aac_->materialSounds(p.bT,p.hVt.value_or(""),p.hVs.value_or(std::vector<uint64_t>{}),p.type);if(result<0)logWarn("AAC","AAC: Could not find the controller "+std::to_string(p.bT));break;}
    case px::P1397_aus::kId:result=aac_->remove(r.header[0]);break;
    default:return;
    }}catch(const std::exception& e){result=-1;Unimplemented::get().report("animation audio request",r.id,r.name(),e.what());}
    receipt(r,px::P194_gku::kId,r.header[1],r.header[0],result);
}
void ClientEngineModule::dispatch(const RecordPtr& rp){
    const auto& r=*rp;if(++handled_[r.id]==1)logInfo("ClientEngine","first request "+std::to_string(r.id)+" ("+r.name()+")");
    if(ui2d::Ui2DSystem::handles(r.id)){ui2d_->dispatch(r);return;}   // receipts 0xdb ny, 0x62d -> 0x62e imi
    if(audio_ && audio_->tryDispatch(r,clockTotal_))return; // includes audio relations, shared cache config observation
    if(combat_&&combat_->dispatch(r,clockTotal_))return;
    if(aac_&&(r.id==px::P1390_cg::kId||r.id==px::P1393_hdy::kId||r.id==px::P1397_aus::kId||r.id==px::P1398_iwt::kId)){animationAudioRequest(r);return;}
    if(world_ && visual::VisualSystem::handles(r.id)){world_->visuals().dispatch(r,clockTotal_);return;}
    if(world_&&particles::ParticleSystem::handles(r.id)){particleDispatchFailed_=false;world_->particles().dispatch(r);if(!particleDispatchFailed_)world_->particleRequestCommitted(r);return;}
    if(misc_ && misc_->dispatch(r,clockTotal_))return;   // misc_dev ids (MiscRequests::handles)
    switch(r.id){
    case 0xad:plainAssemble(r);return;
    case px::P98_hbg::kId:case px::P100_kxf::kId:case px::P101_emv::kId:case px::P102_fn::kId:animationRequest(r);return;
    case px::P164_inq::kId:shaderTexture(r);return;
    case 0xae:assemble(r);return;
    case px::P124_kwa::kId:objectProperty(r);return;
    case 0x1d6:spawn(r);return;
    case 0x7a:movement(r);return;
    case 0x7e:removal(r);return;
    case px::P370_bft::kId:{const auto q=px::P370_bft::from(r);const auto result=world_?world_->objectType(r):-1;
        if(PhaseProfile::enabled())logInfo("ObjectType","object="+std::to_string(q.bT)+" resource="+std::to_string(q.ObjectType)+" mask="+std::to_string(q.cpd)+" result="+std::to_string(result));
        receipt(r,0xcb,q.ada,q.bT,result);return;}

    case px::P295_coi::kId:{uint64_t assigned=r.header[0];const auto result=world_?world_->tracerRelation(r,assigned):-5;
        receipt(r,0xdd,r.header[1],assigned,result);return;}
    case px::P505_lkx::kId:{uint64_t assigned=r.header[0];const auto result=world_?world_->particleBoneRelation(r,assigned):-5;
        receipt(r,0xdd,r.header[1],assigned,result);return;}
    case px::P140_bxk::kId:case px::P317_lln::kId:case px::P565_kun::kId:{
        uint64_t assigned=r.header[0];
        const auto result=world_?cameras_.relation(r,[this](uint64_t g){return world_->objects().exists(g);},
            [this](uint64_t hint){return world_->newLocalGuid(hint);},assigned):-5;
        receipt(r,0xdd,r.header[1],assigned,result);return;}
    case 0x4c:case 0x4d:case 0x4f:case 0x50:case 0x51:case 0x52:case 0x56:case 0x57:case 0x58:case 0x234:environment(r);return;
    case px::P73_kim::kId:{   // RenderOptimizeChangeRequest (012c7ce0): flag 2 = object clipping (enable +0x60, funcval +0x30, max radius +0x48)
        const auto p=px::P73_kim::from(r);if((p.kss&2)&&world_)world_->objectClipping(p.ksI,p.ksz,p.ksA);return;}
    case 0x5a:case 0x5c:case 0x5d:case 0x5e:case 0x169:case 0x2ae:light(r);return;
    case px::P113_bjn::kId:case px::P604_cxg::kId:case px::P112_fhv::kId:case px::P110_hnx::kId:case px::P632_ekt::kId:case px::P1237_ms::kId:
    case px::P642_dcf::kId:case px::P643_jwh::kId:case px::P789_ion::kId:case px::P594_gup::kId:case px::P111_kfx::kId:{
        const auto result=cameras_.handle(r);
        // The environment fog mapping (01318690) resolves its camera GUID through the camera manager: register the
        // created camera with its near/far planes.
        if(r.id==px::P113_bjn::kId && result==0 && world_){const auto c=px::P113_bjn::from(r);if(c.anu){world_->environment().requests().camera(*c.anu,c.cvT,c.cvU);world_->adminCameraRange(c.cvT,c.cvU);}}
        receipt(r,px::P190_djr::kId,r.desc->headerCount==2?r.header[1]:r.header[0],guidField(r,"anu"),result);return;}
    case physics_ids::walkController:case physics_ids::swimController:case physics_ids::ladderController:case physics_ids::modifyObject:{
        (void)physics_->request(r);return;}   // receipt 0xce (013326c0) by the physics
    case physics_ids::physicsStateSensor:case physics_ids::movementSensor:(void)physics_->request(r);return;   // receipts 0xd0 by the physics (0130b860)
    case px::P1302_kos::kId:case px::P338_brf::kId:case px::P344_hlz::kId:case px::P72_dur::kId:
    case px::P559_fbx::kId:case px::P833_ghm::kId:case px::P558_hvj::kId:videoOptions(r);return;
    case px::P376_kkc::kId:level(r);return;
    case px::P420_pd::kId:areaLoadSensor(r);return;
    case px::P377_ela::kId:objectLoadSensor(r);return;
    default:
        if(physics_ids::isOtherPhysicsRequest(r.id)){(void)physics_->request(r);return;}
        if(visualTraceLogged_<300){   // test phase 3: trace the unhandled animation/shader/relation requests
            switch(r.id){case 0xa3:case 0x28f:case 0x165:case 0x8f:case 0x3b2:case 0x1d4:
                ++visualTraceLogged_;logInfo("ClientEngine","unhandled visual request "+describe(r));break;default:break;}
        }
        Unimplemented::get().report("engine request",r.id,r.name(),std::string("no native handler (root ")+std::to_string(r.root())+")");
    }
}
// ---- Options > Video (2026-10-30; Java dad = SFRenderOptionsSensorManager, fip = SFVideoResolutionOptions) ----
// dad sends brf (adapters) and hlz (display modes) once and subscribes with kos (kFE 1 / 2 = on / off, ab = its key).
// jpi answers with the kkz adapters (one ahP = current), khu with the acv mode lists (the ahP one with ahN 1 is used; its
// ivd modes with format jiC 22 / 21 are listed, by area). kqs reports the current state; dad copies it into the options
// (resolution hWy x hWz, kHz = windowed, and triple buffering hWB, vsync cPT, AA cPV / cPX, post process hWC|hWD, gamma
// hWE, shadows hWF, filtering kHA) and has them persisted, so those other members are echoed from the private
// userdata\gui_manager_persistence.xml (what Java itself saved) and never changed here. The native kqs has no refresh
// field (Java kHy stays 0: "WxH@0"; fip compares sizes only). fip applies a choice with dur: mask 32 eHb = fullscreen,
// mask 64 eGX x eGY = resolution. Other dur masks (1/2/4/8/16) are not native display settings here.
namespace {
struct PersistedVideo {bool tripleBuffering=false,vsync=false,antialiasing=false,postProcess=true,shadows=true;int aaQuality=2,filtering=2;float gamma=1.0f;
    std::map<std::string,std::string> members;};   // [2026-11-01] every VideoOptions member's Value (persistedVideoOptions)
PersistedVideo persistedVideo(const std::filesystem::path& file,bool vsync){
    PersistedVideo v;v.vsync=vsync;
    try{std::error_code ec;if(file.empty()||!std::filesystem::exists(file,ec)||std::filesystem::file_size(file,ec)>2u*1024u*1024u)return v;
        std::ifstream in(file,std::ios::binary);const std::string text((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
        const auto doc=parseXml(text);const auto* engine=doc->child("EngineOptions");const auto* video=engine?engine->child("VideoOptions"):nullptr;if(!video)return v;
        const auto value=[&](const char* member)->const std::string*{const auto* m=video->child(member);const auto* x=m?m->child("Value"):nullptr;return x?x->attr("Value"):nullptr;};
        for(const char* member:{"MEMBER_MAXNUMDYNAMICLIGHTS","MEMBER_MAXNUMBLOODSTAINS","MEMBER_MAXNUMPARTICLES","MEMBER_VEGETATION_AREA_SIZE","MEMBER_VEGETATION_DENSITY",
            "MEMBER_ENABLE_SHADOWS","MEMBER_ENABLE_SCENERY_SHADOWS","MEMBER_ENABLE_CHARACTER_SHADOWS","MEMBER_SHADOW_QUALITY","MEMBER_SHADOW_SMOOTHING",
            "MEMBER_TEXTURE_FILTERING","MEMBER_TEXTURE_ANISOTROPY_LEVEL","MEMBER_GAMMA_CORRECTION","MEMBER_ENABLE_POST_PROCESS_EFFECT"})if(const auto* x=value(member))v.members[member]=*x;
        const auto boolean=[&](const char* member,bool& out){if(const auto* s=value(member)){std::string l=*s;for(auto& ch:l)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));out=l=="true"||l=="1";}};
        boolean("MEMBER_ENABLE_TRIPLE_BUFFERING",v.tripleBuffering);boolean("MEMBER_ENABLE_ANTIALIASING",v.antialiasing);
        boolean("MEMBER_ENABLE_POST_PROCESS_EFFECT",v.postProcess);boolean("MEMBER_ENABLE_SHADOWS",v.shadows);
        if(const auto* s=value("MEMBER_ANTIALIASING_QUALITY"))v.aaQuality=std::clamp(std::atoi(s->c_str()),2,16);
        if(const auto* s=value("MEMBER_GAMMA_CORRECTION")){const float g=static_cast<float>(std::atof(s->c_str()));if(g>=0.5f&&g<=2.0f)v.gamma=g;}
        if(const auto* s=value("MEMBER_TEXTURE_FILTERING")){if(*s=="Point")v.filtering=0;else if(*s=="Linear")v.filtering=1;else if(*s=="Anisotropic")v.filtering=2;}
    }catch(const std::exception& e){logWarn("VideoOptions",std::string("persisted video options unreadable (defaults reported): ")+e.what());}
    return v;}
}
// [2026-10-30] The Options > Video "Display mode" dropdown (override_ui DfDisplayMode) reads the window's mode from the Java
// System property df64.display_mode (windowed | resizable | borderless | fullscreen; maximized = resizable). Set on the run
// thread (the JNIEnv owner) at the kos subscribe, after every dur and from tick (Alt+Enter), only when it changed.
void ClientEngineModule::followWindowSize(double now){
    if(!world_||!app_.window||app_.window->state()==window_state::minimized)return;
    const SIZE c=app_.window->clientSize(),r=app_.window->renderSize();
    if(c.cx<64||c.cy<64)return;
    if(c.cx==r.cx&&c.cy==r.cy){sizePending_={0,0};return;}
    if(c.cx==sizeRefused_.cx&&c.cy==sizeRefused_.cy)return;   // this backend keeps its size: the picture is scaled (as before)
    if(c.cx!=sizePending_.cx||c.cy!=sizePending_.cy){sizePending_=c;sizePendingAt_=now;return;}
    if(now-sizePendingAt_<0.15)return;   // a drag / mode switch still settling
    sizePending_={0,0};bool ok=false;
    try{ok=world_->resize(c.cx,c.cy);}catch(const std::exception& e){logWarn("ClientEngine",std::string("render resize failed: ")+e.what());}
    if(!ok){sizeRefused_=c;logInfo("ClientEngine","render size stays "+std::to_string(r.cx)+"x"+std::to_string(r.cy)+" (window "+std::to_string(c.cx)+"x"+std::to_string(c.cy)+": scaled, "+renderBackendName(app_.config.renderBackend)+" backend)");return;}
    sizeRefused_={0,0};
    const auto s=world_->size();app_.window->followRender(SIZE{s.first,s.second});
    app_.config.width=s.first;app_.config.height=s.second;
    if(combat_)combat_->screenSize(s.first,s.second);
    logInfo("ClientEngine","render size "+std::to_string(r.cx)+"x"+std::to_string(r.cy)+" -> "+std::to_string(s.first)+"x"+std::to_string(s.second)+" (follows the window; UI drawn 1:1)");
}
void ClientEngineModule::publishDisplayMode(){
    if(!app_.window||!app_.java||!app_.java->attached())return;
    JNIEnv* e=app_.java->env();if(!e)return;
    const std::string mode=app_.window->displayMode();if(mode==publishedDisplayMode_)return;
    jclass sys=e->FindClass("java/lang/System");if(!sys){e->ExceptionClear();return;}
    const jmethodID set=e->GetStaticMethodID(sys,"setProperty","(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if(!set){e->ExceptionClear();e->DeleteLocalRef(sys);return;}
    jstring k=e->NewStringUTF("df64.display_mode");jstring v=e->NewStringUTF(mode.c_str());
    jobject old=(k&&v)?e->CallStaticObjectMethod(sys,set,k,v):nullptr;
    if(e->ExceptionCheck())e->ExceptionClear();else publishedDisplayMode_=mode;
    if(old)e->DeleteLocalRef(old);
    if(k)e->DeleteLocalRef(k);
    if(v)e->DeleteLocalRef(v);
    e->DeleteLocalRef(sys);
}
// [2026-11-01] Options > Video at start. Java's sensors (awz, eem, ksi, kjd, bnx, hxu, ixm) send fbx / ghm / hvj only when the
// persisted value differs from their built-in default, so a persisted default never reaches native: the persisted
// userdata\gui_manager_persistence.xml (what Java itself saved) is applied once here, Java defaults for absent members.
// Vsync is already a start parameter (mw_core.cpp); explicit TextureAnisotropy / DF64_ANISO keeps the filtering.
void ClientEngineModule::persistedVideoOptions(){
    if(!world_)return;
    const auto p=persistedVideo(app_.config.userData/L"gui_manager_persistence.xml",app_.config.waitForVSync);
    const auto text=[&](const char* m,const char* fallback){const auto f=p.members.find(m);return f==p.members.end()?std::string(fallback):f->second;};
    const auto number=[&](const char* m,int fallback){const auto f=p.members.find(m);if(f==p.members.end())return fallback;try{return static_cast<int>(std::stod(f->second));}catch(const std::exception&){return fallback;}};
    const auto boolean=[&](const char* m,bool fallback){const auto f=p.members.find(m);if(f==p.members.end())return fallback;std::string l=f->second;for(auto& ch:l)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));return l=="true"||l=="1";};
    const auto ordinal=[&](const char* m,std::initializer_list<const char*> names,int fallback){const auto v=text(m,"");int i=0;for(const char* n:names){if(v==n)return i;++i;}return fallback;};
    LiveVideoOptions o;
    o.maxDynamicLights=std::clamp(number("MEMBER_MAXNUMDYNAMICLIGHTS",1000),0,2000);o.maxBloodstains=std::clamp(number("MEMBER_MAXNUMBLOODSTAINS",1000),0,2000);
    o.maxParticles=std::clamp(number("MEMBER_MAXNUMPARTICLES",1000),150,2000);
    o.vegetationArea=std::clamp(number("MEMBER_VEGETATION_AREA_SIZE",50),50,200);o.vegetationDensity=std::clamp(number("MEMBER_VEGETATION_DENSITY",30000),10000,100000);
    o.shadows=boolean("MEMBER_ENABLE_SHADOWS",true);o.sceneryShadows=boolean("MEMBER_ENABLE_SCENERY_SHADOWS",true);o.characterShadows=boolean("MEMBER_ENABLE_CHARACTER_SHADOWS",true);
    o.shadowQuality=ordinal("MEMBER_SHADOW_QUALITY",{"Low","Medium","High","Max"},2);o.shadowSmoothing=ordinal("MEMBER_SHADOW_SMOOTHING",{"Low","Medium","High","Max"},2);
    if(!app_.config.textureAnisotropyExplicit){o.filtering=ordinal("MEMBER_TEXTURE_FILTERING",{"Point","Linear","Anisotropic"},2);o.anisotropyLevel=ordinal("MEMBER_TEXTURE_ANISOTROPY_LEVEL",{"Low","Medium","High","Maximum"},2);}
    o.gamma=p.gamma;o.postProcess=p.postProcess;
    world_->videoOptions(o);
}
void ClientEngineModule::videoOptions(const Record& r){
    // [2026-11-01] render options (fbx / ghm / hvj, dur 8 / 16) need the world, not the window
    if(r.id==px::P559_fbx::kId||r.id==px::P833_ghm::kId||r.id==px::P558_hvj::kId){renderOptions(r);return;}
    if(!app_.window||!app_.java){Unimplemented::get().report("video options",r.id,r.name(),"no game window / Java bridge");return;}
    auto& window=*app_.window;
    switch(r.id){
    case px::P1302_kos::kId:{const auto q=px::P1302_kos::from(r);
        if(q.kFE!=1)return;   // 2 = unsubscribe (dad clean-up); nothing is pushed later (a later kqs would re-persist the other members)
        const auto now=window.currentVideoMode();const auto p=persistedVideo(app_.config.userData/L"gui_manager_persistence.xml",app_.config.waitForVSync);
        px::P1303_kqs k;k.ada=q.ada;k.erA=q.pt;k.ab=q.ab;k.hWy=now.width;k.hWz=now.height;k.kHz=!window.exclusive();
        k.hWB=p.tripleBuffering;k.cPT=p.vsync;k.cPV=p.antialiasing;k.cPX=p.aaQuality;k.hWC=p.postProcess;k.hWD=false;k.hWE=p.gamma;k.hWF=p.shadows;k.kHA=p.filtering;
        app_.java->post(*k.to());publishDisplayMode();
        logInfo("VideoOptions","current "+std::to_string(now.width)+"x"+std::to_string(now.height)+(window.exclusive()?" exclusive fullscreen":" windowed ("+window.displayMode()+")"));
        return;}
    case px::P338_brf::kId:{const auto q=px::P338_brf::from(r);
        px::P328_kkz a;a.ahO=0;a.ahP=true;a.cIj=std::string("Display adapter");a.kzk=std::string("");a.kzj=std::string("");
        px::P345_jpi j;j.ada=q.ada;j.erA=q.pt;j.ekn=std::vector<RecordPtr>{a.to()};app_.java->post(*j.to());return;}
    case px::P344_hlz::kId:{const auto q=px::P344_hlz::from(r);
        std::vector<RecordPtr> list;std::string text;
        for(const auto& m:window.videoModes()){px::P331_ivd d;d.jiC=22;d.hFm=m.width;d.bE=m.height;d.jiB=m.refreshHz;list.push_back(d.to());
            text+=" "+std::to_string(m.width)+"x"+std::to_string(m.height)+"@"+std::to_string(m.refreshHz);}
        px::P330_acv a;a.ahO=0;a.ahP=true;a.ahN=1;a.ahQ=std::move(list);
        px::P346_khu k;k.ada=q.ada;k.erA=q.pt;k.eko=std::vector<RecordPtr>{a.to()};app_.java->post(*k.to());
        logInfo("VideoOptions","resolution list:"+text);return;}
    case px::P72_dur::kId:{const auto q=px::P72_dur::from(r);
        // [2026-10-30] override_ui DfDisplayMode: mask 32 with eHf = 0x44460000 | pick (0 windowed, 1 exclusive fullscreen,
        // 2 borderless) and eGX x eGY = the resolution shown; mask 64 = the player picked that resolution in this Apply.
        // The original fip never sets eHf (0), so its plain mask 32 / 64 keep the old meaning.
        if((q.eGW&32)&&(static_cast<uint32_t>(q.eHf)&0xffff0000u)==0x44460000u){window.videoDisplay(q.eHf&0xff,q.eGX,q.eGY,(q.eGW&64)!=0);publishDisplayMode();return;}
        if(q.eGW&32)window.videoFullscreen(q.eHb);
        if(q.eGW&64)window.videoResolution(q.eGX,q.eGY);
        publishDisplayMode();
        // [2026-11-01] bti: mask 16 eHg = MEMBER_WAIT_FOR_VSYNC (live present interval, unless DF64_VSYNC / PresentInterval
        // pin it for this launch); mask 8 cPR = triple buffering: no-op (the DX11 flip-model swapchain keeps its 2 buffers,
        // D3D9 fixes its buffers at device creation). Masks 1/2/4 are never sent by the Java client (fip / bti use 8..64).
        if(q.eGW&16){if(app_.config.presentInterval>=0||app_.config.presentationPreference=="DF64_VSYNC")logInfo("VideoOptions",std::string("vsync ")+(q.eHg?"on":"off")+" not applied: pinned by "+(app_.config.presentInterval>=0?"PresentInterval":"DF64_VSYNC"));
            else if(world_){LiveVideoOptions o;o.vsync=q.eHg?1:0;world_->videoOptions(o);}}
        if(q.eGW&8)logInfo("VideoOptions",std::string("triple buffering ")+(q.cPR?"on":"off")+": no-op (DX11 flip-model swapchain / D3D9 device buffers fixed)");
        if(q.eGW&~(8|16|32|64))Unimplemented::get().report("video options",r.id,r.name(),"dur mask "+std::to_string(q.eGW&~(8|16|32|64))+" (not a native display setting)");
        return;}
    default:return;
    }
}
// [2026-11-01] Options > Video render records (Java SFRenderOptionsSensorManager sensors, bhL fbx / bhM ghm / bLj hvj):
//  fbx fVg mask: 0x20 drop shadows (hxu, fVm), 0x20000 max dynamic lights (awz, fVz 0..2000), 0x40000 max bloodstains
//  (awz, fVA 0..2000), 0x80000 max particles (eem, 150..2000), 0x100000 post process (bnx, fVy), 0x600000 texture filtering
//  fVB (Point/Linear/Anisotropic) + anisotropy level fVC (Low/Medium/High/Maximum) (ixm), 0x800000 gamma fVD (kjd, 0.5..2).
//  ghm hoz mask: 1 shadows fVw, 0x180 scenery hoo + character hop shadows, 0x200 quality hoq, 0x400 smoothing hor (hxu).
//  hvj iBO mask 3: vegetation area iBP (50..200) + density iBQ (10000..100000) (ksi).
void ClientEngineModule::renderOptions(const Record& r){
    if(!world_){Unimplemented::get().report("video options",r.id,r.name(),"world host unavailable");return;}
    LiveVideoOptions o;
    switch(r.id){
    case px::P559_fbx::kId:{const auto q=px::P559_fbx::from(r);const uint32_t m=static_cast<uint32_t>(q.fVg);
        if(m&0x20)logInfo("VideoOptions",std::string("drop shadows ")+(q.fVm?"on":"off")+": no-op (no drop-shadow pass in the x64 renderers)");
        if(m&0x20000)o.maxDynamicLights=std::clamp(q.fVz,0,2000);
        if(m&0x40000)o.maxBloodstains=std::clamp(q.fVA,0,2000);
        if(m&0x80000)o.maxParticles=std::clamp(q.MaxNumParticles,150,2000);
        if(m&0x100000)o.postProcess=q.fVy?1:0;
        if(m&0x600000){if(app_.config.textureAnisotropyExplicit)logInfo("VideoOptions","texture filtering not applied: pinned by TextureAnisotropy / DF64_ANISO");
            else{o.filtering=std::clamp(q.fVB,0,2);o.anisotropyLevel=std::clamp(q.fVC,0,3);}}
        if(m&0x800000)o.gamma=std::clamp(q.fVD,.5f,2.f);
        if(m&~0xfe0020u)Unimplemented::get().report("video options",r.id,r.name(),"fbx mask "+std::to_string(m&~0xfe0020u)+" (not sent by the Options sensors)");
        break;}
    case px::P833_ghm::kId:{const auto q=px::P833_ghm::from(r);const uint32_t m=static_cast<uint32_t>(q.hoz);
        if(m&1)o.shadows=q.fVw?1:0;
        if(m&0x180){o.sceneryShadows=q.hoo?1:0;o.characterShadows=q.hop?1:0;}
        if(m&0x200)o.shadowQuality=std::clamp(q.hoq,0,3);
        if(m&0x400)o.shadowSmoothing=std::clamp(q.hor,0,3);
        if(m&~0x781u)Unimplemented::get().report("video options",r.id,r.name(),"ghm mask "+std::to_string(m&~0x781u)+" (not sent by the Options sensors)");
        break;}
    case px::P558_hvj::kId:{const auto q=px::P558_hvj::from(r);
        if(q.iBO&1)o.vegetationArea=std::clamp(static_cast<int>(q.iBP),50,200);
        if(q.iBO&2)o.vegetationDensity=std::clamp(q.iBQ,10000,100000);
        break;}
    default:return;
    }
    world_->videoOptions(o);
}
void ClientEngineModule::assemble(const Record& r){
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");return;}
    const auto p=px::P174_gws::from(r);
    ResourceAssembleSpawnRequest q;q.requestingObjectGuid=p.ada;q.assignGuid=p.V;q.meshVersion=p.ajv.value_or("");q.objectType=p.ObjectType;q.ownerGuid=p.eQ.value_or(0);
    q.preload=p.ajt;q.actionType=p.hLs;q.type=p.hLr;q.shaderVersion=p.aju.value_or("");q.xmlFilename=p.aeI.value_or("");q.objectGuid=p.bT.value_or(0);
    if(p.cvc){if(p.cvc->id==px::P470_gng::kId)q.spawn=spawnTemplate(px::P470_gng::from(*p.cvc));
        else Unimplemented::get().report("engine request field",r.id,"gws.cvc","nested spawn template of class "+std::string(p.cvc->name())+" (expected gng)");}
    const auto respond=[&](const ResourceAssembleSpawnResponse& s){
        if(assembleLogged_<100){++assembleLogged_;logInfo("ClientEngine","assemble "+q.xmlFilename+" guid "+std::to_string(s.objectGuid)+" status "+std::to_string(s.status)+" pos "+std::to_string(s.position[0])+" "+std::to_string(s.position[1])+" "+std::to_string(s.position[2])+(s.error.empty()?"":" error "+s.error));}
        px::P183_eyu e;e.bT=s.objectGuid;e.ada=s.requestingObjectGuid;e.rX=s.error;e.Position=vec3(s.position);e.ResourceType=s.objectType;e.cW=s.status;e.Rotation=jei(s.rotation);
        if(app_.java)app_.java->post(*e.to());
    };
    // The Java object template that names this XML as its SFWorldMeshObject selects the initial clip (igg.bDV) [I: first match].
    const auto key=ResourceAssembleSpawnService::catalogKey(q.xmlFilename);
    std::string templateName;
    for(const auto& [name,t]:world_->animationTemplates().all())if(ResourceAssembleSpawnService::catalogKey(t.worldMesh)==key){templateName=name;break;}
    AssembleSpawnOutcome outcome;
    try{
        if(templateName.empty()){
            ResourceAssembleSpawnResponse s;s.requestingObjectGuid=q.requestingObjectGuid;s.objectGuid=q.objectGuid;s.objectType=-1;s.status=assemble_ids::statusFailed;
            s.error="rebuild64: no animation template names "+q.xmlFilename;s.rebuildUnsupported=true;outcome.immediate=s;
        }else outcome=world_->assemble().process(q,world_->animationTemplates(),templateName);
    }catch(const std::exception& e){
        ResourceAssembleSpawnResponse s;s.requestingObjectGuid=q.requestingObjectGuid;s.objectGuid=q.objectGuid;s.objectType=-1;s.status=assemble_ids::statusFailed;s.error=std::string("rebuild64: ")+e.what();s.rebuildUnsupported=true;
        outcome.immediate=s;
    }
    if(outcome.immediate){
        if(outcome.immediate->rebuildUnsupported)Unimplemented::get().report("assemble",r.id,q.xmlFilename,outcome.immediate->error);
        respond(*outcome.immediate);return;
    }
    if(outcome.renderObjectCreated){const auto id=outcome.spawn?outcome.spawn->objectGuid:q.objectGuid;world_->registerActor(id,key);world_->nodeMetadata(id,q.ownerGuid,q.objectType);}
    if(!outcome.spawn)return;   // 01234a10 posts no response for non-spawning action types
    const auto& spawnRequest=*outcome.spawn;
    world_->prepareSpawnCollision(spawnRequest.spawn.position,std::max(spawnRequest.spawn.radius,8.0f));
    const auto* shape=world_->collisionShapes().find(key);
    if(!shape)Unimplemented::get().report("spawn shape",r.id,key,"actor collision shape absent (empty shape used)");
    const auto placed=world_->placement().place(spawnRequest,spawnShapeFor(*world_,key,shape),world_->actors().contains(spawnRequest.objectGuid));
    if(!placed.rebuildGap.empty())Unimplemented::get().report("spawn placement",0x1d6,key,placed.rebuildGap);
    const auto response=world_->assemble().complete(placed.reply);
    if(response.status>=0 && world_->actors().contains(response.objectGuid))world_->objects().place(response.objectGuid,{response.position,response.rotation});
    else world_->forgetActor(response.objectGuid);
    respond(response);
}
void ClientEngineModule::spawn(const Record& r){
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");return;}
    const auto g=px::P470_gng::from(r);
    ObjectSpawnRequest q;q.requestingObjectGuid=g.ada;q.objectGuid=g.bT;q.spawn=spawnTemplate(g);
    const auto* key=world_->actorDefinition(q.objectGuid);
    const auto* shape=key?world_->collisionShapes().find(*key):nullptr;
    if(!shape)Unimplemented::get().report("spawn shape",r.id,key?*key:std::string("?"),"object collision shape unknown (empty shape used)");
    world_->prepareSpawnCollision(q.spawn.position,std::max(q.spawn.radius,8.0f));
    const auto placed=world_->placement().place(q,key?spawnShapeFor(*world_,*key,shape):(shape?*shape:SpawnShape{}),world_->actors().contains(q.objectGuid));
    if(!placed.rebuildGap.empty())Unimplemented::get().report("spawn placement",r.id,key?*key:std::string("?"),placed.rebuildGap);
    if(placed.reply.result>=0 && world_->actors().contains(q.objectGuid))world_->objects().place(q.objectGuid,{placed.reply.position,placed.reply.rotation});
    px::P553_kqg k;k.ada=q.requestingObjectGuid;k.ckF=q.objectGuid;k.pt=g.GUID.value_or(0);k.cW=placed.reply.result;k.jNR=vec3(placed.reply.position);k.kGF=jei(placed.reply.rotation);
    if(app_.java)app_.java->post(*k.to());
}
void ClientEngineModule::movement(const Record& r){
    const auto b=px::P122_bog::from(r);
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");receipt(r,px::P203_agy::kId,b.ada,b.bT,-1);return;}
    // Java bog -> native 0x7a: bT object (+0x28), cIB mode (+0x30), cIF/cym/cyn/cyo = w,x,y,z (+0x34..+0x40),
    // cIC/cID/cIE position (+0x44..+0x4c, on the wire only for modes & 0x11f) [I: alphabetical original names].
    ObjectMovementRequest m;m.requestingObjectGuid=b.ada;m.objectGuid=b.bT;m.mode=static_cast<uint32_t>(b.cIB);
    m.rotation={b.cym,b.cyn,b.cyo,b.cIF};m.position={b.cIC,b.cID,b.cIE};
    const int result=world_->objects().move(m);++moveResults_[{m.mode,result}];
    receipt(r,px::P203_agy::kId,b.ada,b.bT,result);
}
void ClientEngineModule::removal(const Record& r){
    const auto d=px::P126_dyu::from(r);
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");receipt(r,px::P203_agy::kId,d.ada,d.bT,-1);return;}
    ObjectRemoveRequest m;m.requestingObjectGuid=d.ada;m.objectGuid=d.bT;m.mode=static_cast<uint32_t>(d.aMl);
    const auto result=world_->objects().remove(m);
    if(result==0 && !(m.mode&1) && (m.mode&2)){cameras_.forgetObject(m.objectGuid);world_->forgetActor(m.objectGuid);}
    receipt(r,px::P203_agy::kId,d.ada,d.bT,result);
}
void ClientEngineModule::environment(const Record& r){
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");return;}
    using namespace render;
    EnvRequest q;auto& h=q.header;
    h.environmentGuid=r.header[0];h.requesting=r.header[1];h.assignGuid=flag(r,"V");h.conditionalReceipt=flag(r,"jse");h.receipt=flag(r,"awP");h.requestGuid=guidField(r,"GUID");
    switch(r.id){
    case 0x4c:{const auto p=px::P76_khk::from(r);h.mask=static_cast<uint32_t>(p.dTz);AtmosphereRequest a;a.atmosphericLight=rgba(p.dTA);a.cloudColor=rgba(p.aNV);a.cloudCover=p.aNT;a.cloudThickness=p.aNU;q.body=a;break;}
    case 0x4d:{const auto p=px::P77_bbp::from(r);h.mask=static_cast<uint32_t>(p.bvC);EnvironmentMapRequest a;a.fileName=p.bvD.value_or("");q.body=a;break;}
    case 0x4f:{const auto p=px::P79_dmd::from(r);h.mask=static_cast<uint32_t>(p.evP);HazeRequest a;a.color44=rgba(p.evR);a.hazeMap=p.evU.value_or("");a.color70=rgba(p.evQ);
        a.float80=p.evS;a.float84=p.evV;a.float88=p.evT;q.body=a;break;}   // [I] field order (editor-only request)
    case 0x50:{const auto p=px::P80_nj::from(r);h.mask=static_cast<uint32_t>(p.Hf);HemisphereRequest a;a.rotation=vec(p.Rotation);a.scale=p.Scale;a.textures=p.Hh.value_or(std::vector<std::string>{});a.translation=vec(p.Hg);q.body=a;break;}
    case 0x51:{const auto p=px::P81_aub::from(r);h.mask=static_cast<uint32_t>(p.aQq);PlanetRequest a;a.active=p.Active;a.glareIntensity=p.bhF;a.intensity=p.aQx;a.logicalDistance=p.aQv;a.visible=p.Visible;
        a.lightColor=rgba(p.aQw);a.planetColor=rgba(p.bhE);a.distance=vec(p.aQr);a.groundLightRotation=quat(p.bhG);a.localRotation=quat(p.bhD);a.planetRotation=quat(p.bhC);
        a.scale=vec(p.bhH);a.selfLightDir=vec(p.aQu);a.xmlName=p.aQy.value_or("");q.body=a;break;}
    case 0x52:{const auto p=px::P82_duj::from(r);h.mask=static_cast<uint32_t>(p.eGc);WindRequest a;a.direction=vec(p.Direction);a.gustSpeed=p.eyA;a.speed=p.Speed;a.strength=p.UR;a.turbidity=p.eyz;q.body=a;break;}
    case 0x56:{const auto p=px::P86_bxs::from(r);h.mask=static_cast<uint32_t>(p.dew);LinearFogRequest a;a.camera=p.anu.value_or(0);a.color=rgba(p.dex);a.density=p.dey;a.end=p.aNG;a.fogOn=p.aNH;
        a.start=p.aNF;a.method=p.deB;a.rangeBased=p.dez;a.useCamera=p.deC;a.vertexFog=p.deA;q.body=a;break;}
    case 0x57:{const auto p=px::P87_krc::from(r);h.mask=static_cast<uint32_t>(p.kIb);PhysicsRequest a;a.friction=p.hNA;a.gravity=vec(p.cww);q.body=a;if(combat_&&(h.mask&4))combat_->gravity(arr(p.cww));
        // 01318ce0: mask 1 create (Gravity +0x48, Friction +0x40), 4 Gravity, 8 Friction -> the simulation [I consumer].
        std::optional<std::array<float,3>> gravity;std::optional<float> friction;
        if((h.mask&5) && p.cww)gravity=std::array<float,3>{p.cww->x,p.cww->y,p.cww->z};
        if(h.mask&9)friction=p.hNA;
        if(gravity||friction)physics_->environment(gravity,friction);
        break;}
    case 0x58:{const auto p=px::P88_ktg::from(r);h.mask=static_cast<uint32_t>(p.ddO);RenderObjectRequest a;a.rotation=vec(p.Rotation);a.xmlName=p.aQy.value_or("");q.body=a;
        if(p.Position || p.ddP)Unimplemented::get().report("environment field",r.id,"ktg Position/ddP","render-object Position and ddP are not mapped to the native request (+0x50 unrecovered)");break;}
    case 0x234:{const auto p=px::P564_fci::from(r);h.mask=static_cast<uint32_t>(p.fWa);SkyObjectRequest a;a.logicalDistance=p.fWc;a.position=vec(p.Position);a.renderAfterPlanets=p.fWb;
        a.rotation=quat(p.Rotation);a.scale=vec(p.bhH);a.color=rgba(p.fWd);a.xmlName=p.aQy.value_or("");q.body=a;break;}
    default:return;
    }
    if((h.mask&1) && envCreateLogged_<60){++envCreateLogged_;   // test-phase trace of environment creates
        std::string what="environment create 0x"+[](unsigned v){char b[16];snprintf(b,sizeof b,"%x",v);return std::string(b);}(r.id)+" guid "+std::to_string(h.environmentGuid);
        if(r.id==0x51){const auto& a=std::get<PlanetRequest>(q.body);what+=" planet "+a.xmlName+" intensity "+std::to_string(a.intensity)+" active "+(a.active?"1":"0")+" visible "+(a.visible?"1":"0")+" dist "+std::to_string(a.distance[0])+" "+std::to_string(a.distance[1])+" "+std::to_string(a.distance[2])+" scale "+std::to_string(a.scale[0]);}
        if(r.id==0x234){const auto& a=std::get<SkyObjectRequest>(q.body);what+=" sky "+a.xmlName+" after "+(a.renderAfterPlanets?"1":"0")+" scale "+std::to_string(a.scale[0])+" pos "+std::to_string(a.position[1]);}
        if(r.id==0x50){const auto& a=std::get<HemisphereRequest>(q.body);what+=" hemisphere textures "+std::to_string(a.textures.size())+(a.textures.empty()?"":" first "+a.textures.front())+" scale "+std::to_string(a.scale)+" y "+std::to_string(a.translation[1]);}
        logInfo("Environment",what);}
    const auto out=world_->environment().dispatch({q});
    for(const auto& line:out.log)Log::get().write(1,"Environment",line);
    for(const auto& e:out.receipts){px::P193_aig a;a.ada=e.requesting;a.ckF=e.object;a.pt=e.requestGuid;a.cW=e.result;if(app_.java)app_.java->post(*a.to());}
}
void ClientEngineModule::light(const Record& r){
    if(!world_){Unimplemented::get().report("engine request",r.id,r.name(),"world host unavailable");return;}
    if(r.id==px::P94_iny::kId){const auto q=px::P94_iny::from(r);uint64_t assigned=q.LightGUID;
        const auto result=world_->sphericalLights().request(q,[this](uint64_t hint){return world_->newLocalGuid(hint);},assigned);
        if(PhaseProfile::enabled()&&(q.iZS&3))logInfo("SphereLight","mask "+std::to_string(q.iZS)+" guid "+std::to_string(assigned)+" result "+std::to_string(result)+" outer "+std::to_string(q.OuterOn)+" inner "+std::to_string(q.InnerOn)+" palette "+std::to_string(q.OuterColorNumber)+" texture "+q.TextureName.value_or(""));
        receipt(r,px::P218_jng::kId,r.header[1],lights::Spheres::receiptGuid(static_cast<uint32_t>(q.iZS),result,assigned),result);return;
    }
    if(r.id==px::P361_iob::kId){const auto q=px::P361_iob::from(r);uint64_t assigned=q.LightGUID;
        const auto result=world_->projectedLights().request(q,[this](uint64_t hint){return world_->newLocalGuid(hint);},assigned);
        if(PhaseProfile::enabled()&&(q.jaa&0x203))logInfo("ProjectedLight","mask "+std::to_string(q.jaa)+" guid "+std::to_string(assigned)+" result "+std::to_string(result)+" mesh "+q.afr.value_or("")+" palette "+std::to_string(q.jab)+" static "+std::to_string(q.ivg));
        receipt(r,px::P218_jng::kId,r.header[1],lights::ProjectedLights::receiptGuid(static_cast<uint32_t>(q.jaa),result,assigned),result);return;
    }
    render::LightRequest q;q.type=r.id;
    q.header.requesting=r.desc->headerCount==2?r.header[1]:r.header[0];q.header.environmentGuid=r.header[0];
    q.header.conditionalReceipt=flag(r,"jse");q.header.receipt=flag(r,"awP");q.header.requestGuid=guidField(r,"GUID");
    if(r.id==0x5d){const auto p=px::P93_kyj::from(r);q.header.mask=static_cast<uint32_t>(p.dDb);auto& s=q.setup;
        // mask -> field from the wire conditions of kyj (dDc 1, dDd 2, dDe 4, dDf 8, dDg 0x10, LerpFrequency 0x20, dDh 0x40, dDi 0x80, dDj 0x100, dDk 0x200)
        s.color0=rgba(p.dDc);s.color1=rgba(p.dDd);s.color2=rgba(p.dDe);s.lerpColorStart=rgba(p.dDf);s.lerpColorEnd=rgba(p.dDg);s.lerpFrequency=p.LerpFrequency;
        s.color4=rgba(p.dDh);s.color5=rgba(p.dDi);s.color6=rgba(p.dDj);s.color7=rgba(p.dDk);}
    const auto out=world_->environment().dispatchLights({q});
    for(const auto& line:out.log){Log::get().write(1,"Light",line);}
    if(r.id!=0x5d)Unimplemented::get().report("light request",r.id,r.name(),"light layout/render path not recovered (receipt -1)");
    for(const auto& e:out.receipts){px::P218_jng a;a.ada=e.requesting;a.ckF=e.object;a.pt=e.requestGuid;a.cW=e.result;if(app_.java)app_.java->post(*a.to());}   // 0xda (012fdfc0)
}
void ClientEngineModule::level(const Record& r){
    const auto k=px::P376_kkc::from(r);
    // "Adding Level ... from pipe": the port registers every level header at start (WorldLevelStreamer), so the request
    // only checks the name; the resource response to Java is not recovered.
    std::error_code ec;const auto name=k.dYt.value_or("");
    const bool known=!name.empty() && std::filesystem::is_regular_file(dataRoot()/L"level"/std::filesystem::u8path(std::filesystem::u8path(name).filename().u8string()),ec);
    logInfo("ClientEngine","level resource request "+name+(known?" (registered at start)":" (not found)"));
    Unimplemented::get().report("resource response",r.id,"kkc","level resource response to Java not recovered");
}
}
namespace df64::mw {
// 0x1a4 pd SFAreaLoadSensorRequest (0130f4c0 [G], specs/requests/04_other.md): Kt 1 create / 2 delete; receipt 0xd0.
void ClientEngineModule::areaLoadSensor(const Record& r){
    const auto p=px::P420_pd::from(r);int32_t result=0;uint64_t engineGuid=~0ull;
    if(p.Kt&1){
        AreaLoadSensor s;s.guid=p.V&&world_?world_->newLocalGuid(p.ada):p.ab.value_or(0);s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);
        s.minimumWait=p.Kv;s.radius=p.Radius;s.useCamera=p.Ku;if(p.Position)s.position={p.Position->x,p.Position->y,p.Position->z};
        areaLoad_[s.guid]=s;engineGuid=s.guid;
        logInfo("ClientEngine","area-load sensor created (camera sphere "+std::string(s.useCamera?"yes":"no")+", wait "+std::to_string(s.minimumWait)+" s)");
    }else if(p.Kt&2){
        const auto it=areaLoad_.find(p.ab.value_or(0));
        if(it==areaLoad_.end()){logWarn("ClientEngine","We didn't find the AreaLoadSensor for deletion");result=-5;}else{engineGuid=it->first;areaLoad_.erase(it);}
    }
    receipt(r,px::P208_fwe::kId,p.ada,engineGuid,result);
}
// 0x179 ela SFObjectLoadSensorRequest: one global callback (register 1 / unregister 2), receipt 0. The per-object
// 0x17a im notifications (01270110) are not produced yet [gap: reported].
void ClientEngineModule::objectLoadSensor(const Record& r){
    const auto p=px::P377_ela::from(r);
    if(p.fqL&1)objectLoadCallback_=p.fqK.value_or(0);else if(p.fqL&2)objectLoadCallback_.reset();
    Unimplemented::get().report("sensor response",0x17a,"im","object load notifications (01270110) are not produced; only the callback registration is kept");
    receipt(r,px::P208_fwe::kId,p.ada,~0ull,0);
}
// Each sensor run posts 0x1a5 jna per area-load sensor: AllLoaded once LoadCount == TotalCount has held for longer
// than MinimumTimeToWaitBeforeSendingResponse (and the frame time is below it). Counts [I]: objects of the level
// database's current levels (total) and the inserted ones (loaded); the original counts sphere-tree objects.
void ClientEngineModule::runAreaLoadSensors(const GameClock& clock){
    if(areaLoad_.empty() || !world_ || clock.totalTime<nextSensorRun_)return;
    nextSensorRun_=clock.totalTime+0.04;
    const auto [loaded,total]=world_->levels().currentLoadCounts();
    for(auto& [guid,s]:areaLoad_){
        bool all=false;
        if(total>0 && loaded==total){
            if(!s.counting){s.counting=true;s.allLoadedSince=clock.totalTime;}
            all=(clock.totalTime-s.allLoadedSince>s.minimumWait) && (clock.frameTime<s.minimumWait);
        }else s.counting=false;
        px::P421_jna j;j.ada=s.requesting;j.ckF=guid;j.pt=s.requestGuid;j.cW=0;j.jKN=all;j.bli=static_cast<int32_t>(loaded);j.dI=static_cast<int32_t>(total);
        if(app_.java)app_.java->post(*j.to());
    }
}
}

namespace df64::mw {
// 0xad adf ResourceAssembleRequest, handler 01235140 [D] (reports/test_phase2/disasm_01235140.txt). Native fields:
// +0x00 requesting GUID, +0x30/+0x34 OwnerGUID, +0x38 Preload, +0x3c ActionType (Java adf.ajs), +0x60 Visible,
// +0x64 XMLFilename, +0x80 ObjectGUID, +0x88 ObjectType (override when > 0), +0x8c position, +0x98 rotation.
// The response 0xbd exm (0129bbb0, +0x10 object GUID, +0x34 ObjectType, +0x38 result) is posted
//   ActionType 1:           at once (assembled object not inserted)
//   0x40 / 0x80:            at once after the object is posted to the scene queue (+0xb0); 0x80 with a new engine GUID
//   2 / 4 / 8:              after the object is posted to the scene queue (+0xac) and an internal 0x7a (2: mode 1 and,
//                           without Visible, 0x7c mode 2 hide; 4/8: mode 0x100; 8 with a new GUID) with Receipt; the
//                           pending response is completed by 01236290 on the 0xcb receipt (result = receipt result,
//                           ObjectType -1)
//   0x10 / 0x20:            internal 0x1d6 spawn (flags 0x211, 0x32 tries, radius 10) -> 0x229 -> 0xb7 (not seen yet)
// Missing XML: result -5, ObjectType -1 ("Could not load the xml: "). Port deviations [I]: the object of a plain
// assemble is an engine object for movement/physics only (no render actor is created for it); the deferred
// response is posted in the same tick as the internal 0x7a (the original completes it on the next resource tick);
// the assembler's GameInfo ResourceType is not compiled, so an immediate response reports the request ObjectType or -1.
void ClientEngineModule::plainAssemble(const Record& r){
    const auto p=px::P173_adf::from(r);
    const uint32_t action=static_cast<uint32_t>(p.ajs);const std::string xml=p.aeI.value_or("");
    px::P189_exm e;e.ada=p.ada;e.bT=p.bT.value_or(0);e.ResourceType=-1;e.cW=0;
    const auto post=[&]{
        if(plainAssembleLogged_<60){++plainAssembleLogged_;logInfo("ClientEngine","plain assemble 0xad "+xml+" action "+std::to_string(action)+" guid "+std::to_string(e.bT)+" requesting "+std::to_string(p.ada)+" preload "+(p.ajt?"1":"0")+" type "+std::to_string(p.ObjectType)+" result "+std::to_string(e.cW)+" pos "+(p.Position?std::to_string(p.Position->x)+" "+std::to_string(p.Position->y)+" "+std::to_string(p.Position->z):std::string("-"))+(e.rX?" error "+*e.rX:""));}
        if(app_.java)app_.java->post(*e.to());
    };
    if(!world_){e.cW=-1;e.rX="rebuild64: world host unavailable";post();return;}
    const auto name=ResourceAssembleSpawnService::relativeXmlPath(xml);
    std::error_code ec;
    const bool safe=!name.empty() && name.find(':')==std::string::npos && name.find("..")==std::string::npos && name[0]!='/';
    if(!safe || !std::filesystem::is_regular_file(dataRoot()/L"xml"/std::filesystem::u8path(name),ec)){e.cW=-5;e.rX="Could not load the xml: "+xml;post();return;}
    const auto key=ResourceAssembleSpawnService::catalogKey(xml);
    const std::array<float,3> position=arr(p.Position);const std::array<float,4> rotation=arrq(p.Rotation);
    // Preload (+0x38): 0127e870 fills the render object and the object is posted to a scene queue (+0xac for 2/4/8,
    // +0xb0 for 0x40/0x80), so it is drawn. Port: a render actor from the actor catalog; its first clip comes from the
    // animation template naming this XML (igg.bDV rule), else the first clip of the first set [I]. Objects without a
    // catalog entry stay engine objects (reported).
    const auto insert=[&](uint64_t guid){
        bool rendered=false;
        if(p.ajt && !world_->actors().contains(guid)){
            try{
                std::string templateName;
                for(const auto& [name,t]:world_->animationTemplates().all())if(ResourceAssembleSpawnService::catalogKey(t.worldMesh)==key){templateName=name;break;}
                ActorSpawnSelection sel;
                bool chosen=false;
                if(!templateName.empty()){try{sel=world_->spawner().locateClip(guid,key,world_->animationTemplates().initial(templateName,AnimationTemplates::defaultStateId).clip);chosen=true;}catch(const std::exception&){}}
                if(!chosen)sel=world_->spawner().firstClip(guid,key);
                world_->spawner().spawn(sel);rendered=true;
            }catch(const std::exception& ex){Unimplemented::get().report("plain assemble render",r.id,key,std::string("no render object: ")+ex.what());}
        }
        if(rendered || world_->actors().contains(guid))world_->objects().place(guid,{position,rotation});
        else world_->objects().insertEngineObject(guid,{position,rotation});
        world_->registerActor(guid,key);world_->nodeMetadata(guid,p.eQ.value_or(0),p.ObjectType);
    };
    switch(action){
    case 1:e.ResourceType=p.ObjectType>0?p.ObjectType:-1;post();return;
    case 0x40:case 0x80:{
        if(action==0x80)e.bT=world_->newLocalGuid(e.bT?e.bT:p.ada);
        insert(e.bT);
        e.ResourceType=p.ObjectType>0?p.ObjectType:-1;post();return;}
    case 2:case 4:case 8:{
        if(action==8)e.bT=world_->newLocalGuid(e.bT?e.bT:p.ada);
        insert(e.bT);
        ObjectMovementRequest m;m.requestingObjectGuid=p.ada;m.objectGuid=e.bT;m.mode=action==2?move_modes::absolute:move_modes::absoluteAlt;m.position=position;m.rotation=rotation;
        e.cW=world_->objects().move(m);
        if(action==2 && !p.Visible)world_->setVisible(e.bT,false);
        post();return;}
    default:
        e.cW=-1;e.rX="rebuild64: plain assemble action type "+std::to_string(action)+" (0x1d6 spawn path) not implemented";
        Unimplemented::get().report("plain assemble",r.id,xml,*e.rX);post();return;
    }
}
// Animation family (dispatcher 01322630, receipt 01322530 -> 0xc2 gku; specs/requests/03_animation_actor_visual.md A).
// Object lookup 0126f090: unknown -> -5; the port only knows render actors (type 0x14 SFAnimatedMeshObject), so any
// other object is -5 as well [I]. The first request switches the actor from its spawn clip to the track mixer
// (ActorTrackMixer = the SFAnimationController model) driven by the Java game clock.
//   0x66 fn  013231e0 [D]: ActorTrackMixer::apply; mask 0x400 alone gives -5 (the set-name branch forces -5, later
//            bits overwrite it [D]); 0x20 / 0x800 are not modelled (reported by the mixer).
//   0x65 emv 01323520 [D]: always answers 0xc5 fl (EventID, Result), no receipt; 0x80 KeyPriorityBlend, 0x20/0x40 clear
//            all events; 1/2/4/8/0x10 (track-keyed events, unkey) are not modelled (reported, Result 0 / -5).
//   0x62 hbg 01323120 [D]: mask 2 sets the controller time to GlobalTime. Port: setTime only (the original resets the
//            controller time to 0 and advances by GlobalTime, i.e. also advances the tracks) [deviation].
//   0x64 kxf 01322ae0 [D]: 0x10 create auto timer (Active), 0x40 set active, 0x80 remove; 1/4 local time add/set ignored.
void ClientEngineModule::animationRequest(const Record& r){
    const uint64_t object=r.header[0];
    int32_t result=0;
    ActorTrackMixer* mixer=nullptr;
    const bool known=world_ && world_->actors().contains(object) && world_->actorDefinition(object);
    const auto ensureMixer=[&]{
        mixer=world_->actors().mixer(object);
        if(!mixer)mixer=&world_->actors().enableTracks(object,world_->spawner().clipLibrary(*world_->actorDefinition(object)),clockTotal_);
    };
    if(r.id==px::P101_emv::kId){
        const auto p=px::P101_emv::from(r);
        px::P197_fl f;f.ada=p.ada;f.ckF=object;f.pt=p.GUID.value_or(0);f.iW=0;f.cW=0;
        try{
            if(!known)f.cW=-5;
            else{
                ensureMixer();
                if(p.fsG&0x80){
                    ActorPriorityBlendEvent e;e.startTime=p.XB;e.duration=p.Duration;e.weight=p.fsK;e.transition=p.fsF;
                    mixer->apply(e);f.iW=++nextAnimationEvent_;
                }
                if(p.fsG&0x60)mixer->clearEvents();
                if(p.fsG&0x10)f.cW=-5;   // UnkeyEvent: event ids are not kept per event in the port
                if(p.fsG&0x1f)Unimplemented::get().report("animation track event",r.id,r.name(),"track-keyed events (1/2/4/8) and unkey (0x10) not modelled");
            }
        }catch(const std::exception& e){f.cW=-1;Unimplemented::get().report("animation request failure",r.id,r.name(),e.what());}
        if(app_.java)app_.java->post(*f.to());
        return;
    }
    try{
        if(!known)result=-5;
        else switch(r.id){
        case px::P102_fn::kId:{
            const auto p=px::P102_fn::from(r);ensureMixer();
            ActorTrackRequest t;t.mask=static_cast<uint32_t>(p.jq);t.priority=p.jr;t.playback=p.js;t.multiplier=p.ju;t.setName=p.SetName.value_or("");
            t.enabled=p.jv;t.track=static_cast<uint32_t>(p.jw);t.relativeTrack=static_cast<uint32_t>(p.jA);t.position=p.jx;t.speed=p.jy;t.weight=p.jz;
            result=mixer->apply(t);
            if(animationLogged_<150){++animationLogged_;logInfo("ClientEngine","animation track object "+std::to_string(object)+" track "+std::to_string(t.track)+" mask 0x"+[](uint32_t v){char b[16];snprintf(b,sizeof b,"%x",v);return std::string(b);}(t.mask)+" set '"+t.setName+"' enabled "+std::to_string(t.enabled?1:0)+" priority "+std::to_string(t.priority)+" weight "+std::to_string(t.weight)+" result "+std::to_string(result));}
            if(result==0 && t.mask==track_mask::setName)result=-5;
            break;}
        case px::P98_hbg::kId:{
            const auto p=px::P98_hbg::from(r);ensureMixer();
            if(p.hRt&2)mixer->setTime(p.hRs);
            break;}
        case px::P100_kxf::kId:{
            const auto p=px::P100_kxf::from(r);ensureMixer();
            if(p.kOR&0x50)world_->animationTimerActive(object,p.Active);
            if(p.kOR&0x80)world_->animationTimerActive(object,false);
            break;}
        default:break;
        }
    }catch(const std::exception& e){result=-1;Unimplemented::get().report("animation request failure",r.id,r.name(),e.what());}
    receipt(r,px::P194_gku::kId,r.header[1],object,result);
}
// 0xa4 inq ModifyShaderTextureRequest (01320e70) [G]: unknown object -5; mask 2: texture slot IDKey of subset SubsetID
// <- NewTextureName; mask 1: every texture of the subset named OldTextureName (case-insensitive) <- NewTextureName.
// Port: runtime override consumed by ActorWorldRenderer (render actors only; others -5) [I: slot = material index].
void ClientEngineModule::shaderTexture(const Record& r){
    const uint64_t object=r.header[0];int32_t result=0;
    try{
        const auto p=px::P164_inq::from(r);
        if(!world_ || !world_->actors().contains(object))result=-5;
        else{
            const auto& parts=world_->actors().parts(object);
            const uint32_t part=static_cast<uint32_t>(p.lh);
            if(p.lh<0 || part>=parts.size())result=-1;
            else{
                auto& overrides=world_->textureOverrides(object);const std::string name=p.iXx.value_or("");
                const auto lower=[](std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;};
                if(p.iXv&2){
                    if(p.iXw<0 || static_cast<size_t>(p.iXw)>=parts[part]->materials.size())result=-1;
                    else overrides[{part,static_cast<uint32_t>(p.iXw)}]=name;
                }
                if(p.iXv&1){
                    const auto old=lower(p.iXy.value_or(""));
                    for(uint32_t m=0;m<parts[part]->materials.size();++m)for(const auto& t:parts[part]->materials[m].textureNames)
                        if(lower(animationName(t))==old)overrides[{part,m}]=name;
                }
            }
        }
    }catch(const std::exception& e){result=-1;Unimplemented::get().report("shader request failure",r.id,r.name(),e.what());}
    receipt(r,px::P216_cuz::kId,r.header[1],object,result);
}
// 0x7c kwa ObjectPropertyRequest, handler 013009b0 [G]: bit 1 Scale, bit 2 Visible (object + children), bit 4
// subset visibility (SubsetNumber + Visible); unknown object -5; receipt 0xcb. Port: visibility of the whole object is
// applied to drawing; scale and per-subset visibility are accepted but not rendered (reported).
void ClientEngineModule::objectProperty(const Record& r){
    const auto k=px::P124_kwa::from(r);int32_t result=0;
    if(!world_ || !world_->objects().exists(k.bT))result=-5;
    else{
        const uint32_t mask=static_cast<uint32_t>(k.jHi);
        if(mask&2)world_->setVisible(k.bT,k.Visible);
        if(mask&1)Unimplemented::get().report("object property",r.id,"kwa scale","object scale (0122cf10) is not applied to drawing");
        if(mask&4)Unimplemented::get().report("object property",r.id,"kwa subset","per-subset visibility (render object vtbl+0xc4) is not applied to drawing");
        if(propertyLogged_<40){++propertyLogged_;logInfo("ClientEngine","object property 0x7c guid "+std::to_string(k.bT)+" mask "+std::to_string(mask)+" visible "+(k.Visible?"1":"0"));}
    }
    receipt(r,px::P203_agy::kId,k.ada,k.bT,result);
}
}
