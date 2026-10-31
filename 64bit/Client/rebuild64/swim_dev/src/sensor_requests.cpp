// Sensor requests of SFSensorRequestManager (dispatcher 0130b960, receipt 0130b860) that no other x64 module handles
// (swim_dev topic 'sensor'): motion state 0xa1, camera / water 0x209, sphere 0x33a / 0x33b, area of interest 0x33d /
// 0x33e, delete 0x33c (sensors of this module; CombatRuntime keeps its area sensors), modify radius 0x5ba, and the
// bookkeeping-only kinds 0x9c / 0x9d / 0x180 / 0x20c / 0x290 / 0x29f / 0x48f / 0x684, no-op 0x52c.
// Evidence: SWIM_IMPL.md (sensor section), swim_dev/evidence/*.asm, sensor_physics.hpp.
#include "physics_ext.hpp"
#include "sensor_physics.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <cstdlib>
#include <string>
namespace df64::mw {
// Engine-side queries the physics layer cannot see. Set by ClientEngineModule::init (tools/edits_sensor.ps1); while
// empty the module falls back to the physics bodies / static collision scene and the camera sensor reports nothing.
std::function<std::vector<SceneNode>(const std::array<float,6>&)> physicsSensorNodes;     // GameWorld::sceneNodes
std::function<bool(uint64_t,std::array<float,3>&)> physicsSensorObject;                   // GameWorld::objectPose
std::function<bool(uint64_t,std::array<float,3>&)> physicsSensorCamera;                   // CameraManager camera eye
}
namespace df64::mw::physext {
std::unique_ptr<Module> makeSensorModule(Extensions& ext);
namespace {
using namespace df64::phys;
namespace sd=df64::phys::sensordev;
constexpr uint16_t kCollision=0x9c,kHeavy=0x9d,kMotion=0xa1,kContactAngle=0x180,kCamera=0x209,kAnimated=0x20c,kLife=0x290,kImpact=0x29f,
    kStaticSphere=0x33a,kAttachedSphere=0x33b,kDelete=0x33c,kStaticAoi=0x33d,kAttachedAoi=0x33e,kLevel=0x48f,kRouter=0x52c,kRadius=0x5ba,kDoi=0x684;
V3 vec(const std::optional<Vec3>& v){return v?V3{v->x,v->y,v->z}:V3{};}
Vec3 v3(const V3& a){return {a[0],a[1],a[2]};}
struct Sensor {
    int kind=0;uint64_t guid=0,requesting=0,requestGuid=0,object=0;bool reportRemove=false;
    sd::MotionState motion;sd::CameraWater camera;sd::Window window;int32_t subtype=0;
    // sphere / AOI (0130c800 / 0130c4d0 / 0130c380 / 0130c120)
    bool attached=false,active=true,ownerOnly=true;int32_t place=0;float radius=0.0f,inner=0.0f,interval=0.0f;
    uint32_t types=0xffffffffu,innerTypes=0xffffffffu;V3 center{},offset{};std::vector<int32_t> fineTypes;double next=0.0;
    sd::Contents outer,innerSet;
};
class SensorModule final : public Module {
    Extensions& ext_;std::map<uint64_t,Sensor> sensors_;uint64_t ckF_=~0ull;int logged_=0;
    struct Head {uint64_t requesting=0;std::optional<uint64_t> requestGuid;bool receipt=false,conditional=false;};
    Head head_;
    template<class P> void head(const P& p){head_.requesting=p.ada;head_.requestGuid=p.GUID;head_.receipt=p.awP;head_.conditional=p.jse;}
    void report(const Record& r,const std::string& why){Unimplemented::get().report("physics sensor",r.id,r.name(),why);}
    void log(const std::string& s){if(logged_<60){++logged_;logInfo("Physics","sensor "+s);}}
    // 0130b860 [D]: fwe 0xd0 when Receipt, or ConditionalReceipt and result != 0; ckF = manager +0x28.
    void receipt(int32_t result){
        if(!head_.receipt && !(head_.conditional && result!=0))return;
        px::P208_fwe f;f.ada=head_.requesting;f.ckF=ckF_;f.pt=head_.requestGuid;f.cW=result;post(f.to());
    }
    void post(RecordPtr rec){if(ext_.host().post)ext_.host().post(std::move(rec));}
    uint64_t sensorGuid(bool assign,const std::optional<uint64_t>& ab){   // AssignGUID -> GUID service 0120b1c0 vtbl+4
        const uint64_t g=ab.value_or(0);return assign && ext_.host().newGuid?ext_.host().newGuid(g):g;
    }
    Sensor& add(Sensor s){const auto g=s.guid;ckF_=g;auto& slot=sensors_[g];slot=std::move(s);return slot;}   // manager +0x28 = sensor GUID
    Sensor* find(uint64_t g){const auto it=sensors_.find(g);return it==sensors_.end()?nullptr:&it->second;}
    // Engine object position (object maps of the original): dynamics body, engine placement, static collision object.
    bool objectPosition(uint64_t g,V3& p)const{
        if(const auto* b=ext_.sim().body(g)){p=fvec(b->cur);return true;}
        if(physicsSensorObject){std::array<float,3> a{};if(physicsSensorObject(g,a)){p={a[0],a[1],a[2]};return true;}}
        if(const auto* o=ext_.scene().findEngine(g)){p=fvec(o->fixed);return true;}
        return false;
    }
    std::vector<SceneNode> nodes(const std::array<float,6>& box)const{
        if(physicsSensorNodes)return physicsSensorNodes(box);
        return sd::physicsNodes(ext_.scene(),ext_.sim().bodies(),box);
    }
    std::vector<SceneNode> sensed(const sd::SenseFilter& f,const std::vector<SceneNode>& all)const{
        std::vector<SceneNode> out;for(const auto& n:all)if(sd::senses(f,n))out.push_back(n);return out;
    }
    // Delete / modify of a windowed or bookkeeping sensor: -5 unknown, -1 wrong kind [G].
    int32_t existing(uint64_t g,int k,Sensor*& s){s=find(g);if(!s)return -5;if(s->kind!=k){s=nullptr;return -1;}return 0;}
    // ---------------- 0xa1 jgd (0130ea40 [G], kind 0x10)
    int32_t motion(const Record& r){
        const auto p=px::P161_jgd::from(r);head(p);const uint32_t mask=static_cast<uint32_t>(p.jyO);
        if(mask&1){
            const uint64_t object=p.dzd.value_or(0);
            Body* b=ext_.host().body?ext_.host().body(object):ext_.sim().body(object);   // as 0xa0 in NativePhysics: dynamics on demand
            if(!b){report(r,"Could not find object with guid (no dynamics object in this port)");return -1;}
            Sensor s;s.kind=sd::kind::motionState;s.guid=sensorGuid(p.V,p.ab);s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);s.object=object;s.reportRemove=p.aa;
            s.motion.last=b->vel;s.motion.delta=p.foF;s.motion.type=p.jyP;s.motion.w.size=static_cast<uint32_t>(p.aJg);
            add(std::move(s));log("motion state "+std::to_string(ckF_)+" on "+std::to_string(object));return 0;
        }
        Sensor* s=nullptr;const int32_t e=existing(p.ab.value_or(0),sd::kind::motionState,s);if(e)return e;
        if(mask&2){sensors_.erase(s->guid);return 0;}                              // detach (obj +0x68), release GUID, 01272cf0
        s->motion.w.modify(mask,false);return 0;
    }
    // ---------------- 0x209 gxv (0130f750 [G], kind 7, attached to the camera +0x488)
    int32_t camera(const Record& r){
        const auto p=px::P521_gxv::from(r);head(p);const uint32_t mask=static_cast<uint32_t>(p.hMR);
        if(mask&1){
            const uint64_t cam=p.dzd.value_or(0);
            if(physicsSensorCamera){std::array<float,3> eye{};if(!physicsSensorCamera(cam,eye))return -1;}   // "Could not find camera with guid"
            else report(r,"camera position not connected to the physics layer (edits_sensor.ps1 not applied): no eiq reports");
            Sensor s;s.kind=sd::kind::camera;s.guid=sensorGuid(p.V,p.ab);s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);s.object=cam;s.reportRemove=p.aa;
            s.camera.minReport=p.hMS;s.camera.maxReport=p.hMT;s.camera.w.size=static_cast<uint32_t>(p.aJg);
            add(std::move(s));log("camera "+std::to_string(ckF_)+" on camera "+std::to_string(cam));return 0;
        }
        Sensor* s=find(p.ab.value_or(0));if(!s)return -5;   // "Could not find the camerasensor"
        if(s->kind!=sd::kind::camera)return -1;
        if(mask&2){sensors_.erase(s->guid);return 0;}
        s->camera.w.modify(mask,true);return 0;
    }
    // ---------------- 0x33a fkv / 0x33b elo (0130c800 / 0130c4d0 [G], SFSphereSensor kind 5)
    template<class P> void sphereFields(Sensor& s,const P& p){
        s.kind=sd::kind::sphere;s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);s.reportRemove=p.aa;
        s.active=p.wE;s.radius=p.wC;s.types=static_cast<uint32_t>(p.wG);s.interval=p.wB;s.place=p.wA;s.ownerOnly=p.wD;s.offset=vec(p.wH);
        s.fineTypes=p.wI.value_or(std::vector<int32_t>{});s.next=-static_cast<double>(static_cast<float>(std::rand())*3.051851e-05f);
        if(p.wF)Unimplemented::get().report("physics sensor",kStaticSphere,"sphere sensor","AlsoSenseAutoTimers: auto timers (missiles) are not scene objects of the physics layer");
        if(p.wA!=0)Unimplemented::get().report("physics sensor",kStaticSphere,"sphere sensor","SphereSensorPlace != 0 (fine collision test 012eab40) evaluated as bounding-sphere overlap [I]");
    }
    int32_t sphere(const Record& r){
        Sensor s;
        if(r.id==kStaticSphere){const auto p=px::P826_fkv::from(r);head(p);sphereFields(s,p);s.guid=sensorGuid(p.V,p.ab);s.center=vec(p.ggh);}
        else{
            const auto p=px::P827_elo::from(r);head(p);V3 at{};
            if(!objectPosition(p.dzd.value_or(0),at)){report(r,"Could not find the object to attach the spheresensor to");return -5;}
            sphereFields(s,p);s.guid=sensorGuid(p.V,p.ab);s.attached=true;s.object=p.dzd.value_or(0);s.center=at;
        }
        add(std::move(s));log("sphere "+std::to_string(ckF_));return 0;
    }
    // ---------------- 0x33d geb / 0x33e eij (0130c380 / 0130c120 [G], SFAreaOfInterestSensor kind 9)
    int32_t aoi(const Record& r){
        Sensor s;s.kind=sd::kind::areaOfInterest;s.ownerOnly=true;
        const auto fill=[&](const auto& p){
            head(p);s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);s.reportRemove=p.aa;s.active=p.wE;s.fineTypes=p.wI.value_or(std::vector<int32_t>{});
            s.radius=p.OuterRadius;s.types=static_cast<uint32_t>(p.hKF);s.inner=p.OuterRadius<p.InnerRadius?p.OuterRadius:p.InnerRadius;   // min(Inner, Outer) [G]
            s.innerTypes=static_cast<uint32_t>(p.hKE);s.guid=sensorGuid(p.V,p.ab);
        };
        if(r.id==kStaticAoi){const auto p=px::P829_geb::from(r);fill(p);s.center=vec(p.ggh);}
        else{
            const auto p=px::P830_eij::from(r);fill(p);V3 at{};
            if(!objectPosition(p.dzd.value_or(0),at)){report(r,"Could not find the object to attach the area of interest sensor to");return -5;}
            s.attached=true;s.object=p.dzd.value_or(0);s.center=at;
        }
        add(std::move(s));log("area of interest "+std::to_string(ckF_));return 0;
    }
    // Final "lost" report of 01310cd0 -> 012f1a40 (ReportAllSensedObjectsAsLost) for kinds 5 and 9 [G; I: proxies].
    void reportAllLost(Sensor& s){
        if(s.kind==sd::kind::sphere){
            px::P922_kqf k;k.ada=s.requesting;k.ckF=s.guid;k.pt=s.requestGuid;k.cW=0;k.kGB=std::vector<uint64_t>{};k.kGC=std::vector<uint64_t>{};
            k.egv=std::vector<int32_t>{};k.kGD=std::vector<Vec3>{};k.kGE=s.outer.owners();post(k.to());
        }else if(s.kind==sd::kind::areaOfInterest){
            px::P806_fif f;f.ada=s.requesting;f.ckF=s.guid;f.pt=s.requestGuid;f.cW=0;f.egu=std::vector<uint64_t>{};f.egv=std::vector<int32_t>{};f.egx=s.outer.owners();post(f.to());
            px::P860_joe j;j.ada=s.requesting;j.ckF=s.guid;j.pt=s.requestGuid;j.cW=0;j.jMN=std::vector<uint64_t>{};j.jMO=s.innerSet.owners();post(j.to());
        }
    }
    // ---------------- 0x33c agc (01310b30 -> 01310cd0 [G]): any kind of this module; ckF = the deleted sensor.
    int32_t remove(const Record& r){
        const auto p=px::P828_agc::from(r);head(p);
        Sensor* s=find(p.ab);
        if(!s){report(r,"Could not find the sensor for deletion (not a sensor of this module; NativePhysics 0xa0/0x244 sensors are not reachable)");return -5;}
        if(p.aqi)reportAllLost(*s);
        ckF_=s->guid;sensors_.erase(s->guid);return 0;
    }
    // ---------------- 0x5ba hqy (013117d0 [G]): AOI inner/outer, sphere radius = Outer with mask = OuterPhysicsTypes.
    int32_t radius(const Record& r){
        const auto p=px::P1466_hqy::from(r);head(p);
        const float inner=p.OuterRadius<p.InnerRadius?p.OuterRadius:p.InnerRadius;   // clamped before the lookup
        Sensor* s=find(p.ab);if(!s)return -5;
        if(s->kind==sd::kind::areaOfInterest){s->inner=inner;s->innerTypes=static_cast<uint32_t>(p.hKE);s->radius=p.OuterRadius;s->types=static_cast<uint32_t>(p.hKF);ckF_=s->guid;return 0;}
        if(s->kind==sd::kind::sphere){s->inner=inner;s->innerTypes=static_cast<uint32_t>(p.hKE);s->radius=p.OuterRadius;s->types=static_cast<uint32_t>(p.hKF);ckF_=s->guid;return 0;}
        report(r,"Modifying radius is unsupported for this sensor");return -5;
    }
    // ---------------- bookkeeping kinds (no data producer in this port; no Java sender in 1048 except where noted)
    template<class P> int32_t simple(const Record& r,const P& p,uint32_t mask,int k,uint64_t object,bool needObject,int32_t missing,const char* what){
        head(p);
        if(mask&1){
            V3 at{};if(needObject && !objectPosition(object,at)){report(r,std::string("Could not find object for the ")+what);return missing;}
            Sensor s;s.kind=k;s.guid=sensorGuid(p.V,p.ab);s.requesting=p.ada;s.requestGuid=p.GUID.value_or(0);s.object=object;s.reportRemove=p.aa;
            add(std::move(s));report(r,std::string(what)+" accepted (create/delete only): its reports are not produced by the x64 physics");return 0;
        }
        Sensor* s=nullptr;const int32_t e=existing(p.ab.value_or(0),k,s);if(e)return e;
        if(mask&2){sensors_.erase(s->guid);return 0;}
        s->window.modify(mask,false);return 0;
    }
    int32_t collision(const Record& r){   // 0130d0c0 [G]: fwz 1 create / 2 delete, else -2; kind 0xc
        const auto p=px::P156_eqr::from(r);const auto mask=static_cast<uint32_t>(p.fwz);
        if(!(mask&3)){head(p);report(r,"Unknown collisionsensor request");return -2;}
        const int32_t res=simple(r,p,mask&3,sd::kind::collision,p.dzd.value_or(0),true,-5,"collision sensor (ky 0xd2 / ees 0xd1 hit reports)");
        if(res==0 && (mask&1))if(auto* s=find(ckF_)){
            const int32_t t=p.fwA;s->subtype=t==1?1:t==2?2:t==4?3:t==8?4:t==0x10?5:0;   // +0x30 mode
        }
        return res;
    }
public:
    explicit SensorModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{
        switch(id){case kCollision:case kHeavy:case kMotion:case kContactAngle:case kCamera:case kAnimated:case kLife:case kImpact:case kStaticSphere:case kAttachedSphere:
            case kDelete:case kStaticAoi:case kAttachedAoi:case kLevel:case kRouter:case kRadius:case kDoi:return true;default:return false;}
    }
    int32_t request(const Record& r,uint64_t&,bool& own)override{
        own=true;ckF_=~0ull;head_=Head{};   // 0130b960: manager +0x28 = -1 per request
        int32_t result=0;
        switch(r.id){
        case kRouter:return 0;   // 0130b960: falls out of the switch, no handler, no receipt [G]
        case kMotion:result=motion(r);break;
        case kCamera:result=camera(r);break;
        case kStaticSphere:case kAttachedSphere:result=sphere(r);break;
        case kStaticAoi:case kAttachedAoi:result=aoi(r);break;
        case kDelete:result=remove(r);break;
        case kRadius:result=radius(r);break;
        case kCollision:result=collision(r);break;
        case kHeavy:{const auto p=px::P157_iga::from(r);result=simple(r,p,static_cast<uint32_t>(p.iOQ)&3,sd::kind::heavyCollision,p.dzd.value_or(0),true,-5,"heavy collision sensor");break;}   // 0130d4d0
        case kContactAngle:{const auto p=px::P384_fai::from(r);result=simple(r,p,static_cast<uint32_t>(p.fTD),sd::kind::contactAngle,p.dzd.value_or(0),true,-1,"physics contact angle sensor (ckb 0x17f)");break;}   // 0130ef90
        case kAnimated:{const auto p=px::P524_jmi::from(r);result=simple(r,p,static_cast<uint32_t>(p.jKD),sd::kind::animatedContact,p.dzd.value_or(0),true,-1,"physics animated contact sensor (ffo 0x20d)");break;}   // 0130fa90
        case kLife:{const auto p=px::P656_jbm::from(r);result=simple(r,p,static_cast<uint32_t>(p.jua)&3,sd::kind::objectLife,p.dzU.value_or(0),false,0,"object life sensor (iby 0x291 on removal)");break;}   // 013104a0
        case kImpact:{const auto p=px::P671_cyx::from(r);   // 01310790: an unknown object is logged and answered 0 without a sensor
            if((p.Type&1)){V3 at{};if(!objectPosition(p.dzd.value_or(0),at)){head(p);report(r,"processCollisionImpactSensorRequest: Could not find object");result=0;break;}}
            result=simple(r,p,static_cast<uint32_t>(p.Type)&3,sd::kind::collisionImpact,p.dzd.value_or(0),false,0,"collision impact sensor (dcx 0x29e)");break;}
        case kLevel:{const auto p=px::P1167_fsi::from(r);result=simple(r,p,static_cast<uint32_t>(p.gQY)&3,sd::kind::level,0,false,0,"level sensor (doy 0x490 streaming statistics)");break;}   // 013115b0
        case kDoi:{const auto p=px::P1668_jnp::from(r);result=simple(r,p,1u,sd::kind::distanceOfInterest,p.dzd.value_or(0),true,-5,"distance of interest sensor (hoy 0x681)");break;}   // 0130cc90 (create only)
        default:report(r,"not a sensor of this module");return -1;
        }
        receipt(result);return result;
    }
    // Sensor point 0133fa80 -> 0133fb40 [D]: kind 0x10 of every dynamics object, after Stable/Rest of the step.
    void stepEnd()override{
        for(auto& [g,s]:sensors_){
            if(s.kind!=sd::kind::motionState)continue;
            const auto* b=ext_.sim().body(s.object);if(!b)continue;
            if(!sd::motionStateCheck(s.motion,b->vel))continue;
            px::P214_wo w;w.ada=s.requesting;w.ckF=s.guid;w.pt=s.requestGuid;w.cW=0;w.Vt=v3(s.motion.last);w.Vs=static_cast<int32_t>(s.motion.w.counter);post(w.to());   // 01275770 header
        }
    }
    // Sensor-manager run (01273c10 / 012732d0) once per engine frame [I: after the physics steps of the frame].
    void frame(double now)override{
        std::vector<const SceneNode*> entered;std::vector<uint64_t> lost;
        for(auto& [g,s]:sensors_){
            if(s.kind==sd::kind::camera){   // 012732d0 -> 012f27a0 [D]
                if(!physicsSensorCamera || !s.camera.w.due())continue;
                std::array<float,3> eye{};if(!physicsSensorCamera(s.object,eye))continue;
                sd::cameraWaterQuery(ext_.scene(),V3{eye[0],eye[1],eye[2]},s.camera);
                ++s.camera.w.counter;   // vtbl+0x18 012f1630
                px::P522_eiq e;e.ada=s.requesting;e.ckF=s.guid;e.pt=s.requestGuid;e.cW=0;e.fnB=s.camera.distance;e.fnC=s.camera.resource;e.Vs=static_cast<int32_t>(s.camera.w.counter);post(e.to());
                continue;
            }
            if(s.kind!=sd::kind::sphere && s.kind!=sd::kind::areaOfInterest)continue;
            if(!s.active)continue;
            if(s.kind==sd::kind::sphere && now<s.next)continue;
            if(s.attached){V3 at{};if(!objectPosition(s.object,at))continue;s.center=phys::add(at,s.offset);}
            const float reach=s.radius>s.inner?s.radius:s.inner;
            const auto all=nodes(sd::boxOf(s.center,reach+16.0f));   // + margin for the objects' bounding radii [I]
            sd::SenseFilter f;f.center=s.center;f.radius=s.radius;f.types=s.types;f.ownerOnly=s.ownerOnly;f.carrier=s.attached?s.object:0;
            const auto in=sensed(f,all);
            s.outer.update(in,entered,lost);
            if(s.kind==sd::kind::sphere){   // 012f2db0 -> 012f30e0 [G]: kqf only when something entered or left
                if(!entered.empty() || !lost.empty()){
                    px::P922_kqf k;k.ada=s.requesting;k.ckF=s.guid;k.pt=s.requestGuid;k.cW=0;
                    std::vector<uint64_t> gb,gc;std::vector<int32_t> types;std::vector<Vec3> pos;
                    for(const auto* n:entered){gb.push_back(n->guid);gc.push_back(n->owner);types.push_back(n->resource);pos.push_back(v3(fvec(n->object.fixed)));}
                    k.kGB=gb;k.kGC=gc;k.egv=types;k.kGD=pos;k.kGE=lost;post(k.to());
                }
                s.next=sd::nextCheck(now,s.interval,std::rand());
                continue;
            }
            // AOI: outer set -> fif 0x326 (012f1b50), inner set -> joe 0x35c (012f1d00) [G; I: same contents rule].
            if(!entered.empty() || !lost.empty()){
                px::P806_fif o;o.ada=s.requesting;o.ckF=s.guid;o.pt=s.requestGuid;o.cW=0;std::vector<uint64_t> eu;std::vector<int32_t> ev;
                for(const auto* n:entered){eu.push_back(n->owner);ev.push_back(n->resource);}
                o.egu=eu;o.egv=ev;o.egx=lost;post(o.to());
            }
            sd::SenseFilter fi=f;fi.radius=s.inner;fi.types=s.innerTypes;
            const auto inside=sensed(fi,all);s.innerSet.update(inside,entered,lost);
            if(!entered.empty() || !lost.empty()){
                px::P860_joe j;j.ada=s.requesting;j.ckF=s.guid;j.pt=s.requestGuid;j.cW=0;std::vector<uint64_t> jn;
                for(const auto* n:entered)jn.push_back(n->owner);
                j.jMN=jn;j.jMO=lost;post(j.to());
            }
        }
    }
    // 0x7e retire/remove: an object life sensor reports the removal (01275aa0 iby) [G; I: retire is not distinguished].
    void bodyRemoved(uint64_t body)override{
        for(auto& [g,s]:sensors_){
            if(s.kind!=sd::kind::objectLife || s.object!=body)continue;
            px::P657_iby i;i.ada=s.requesting;i.ckF=s.guid;i.pt=s.requestGuid;i.cW=0;i.dqy=true;i.dzU=body;post(i.to());
        }
    }
};
}
std::unique_ptr<Module> makeSensorModule(Extensions& ext){return std::make_unique<SensorModule>(ext);}
}
