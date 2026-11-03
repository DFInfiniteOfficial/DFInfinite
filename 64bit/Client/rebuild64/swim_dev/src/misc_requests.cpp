// Remaining SFPhysicsRequestManager ids (dispatcher 013327c0, receipt 013326c0) as a physext module (swim_dev, topic
// "misc"): 0x87 relative force, 0x8b system modify, 0x230 force fields + the force stage of 0133f460 (0136a8a0 /
// 0133f810 / 0133f980), 0x23e object info, 0x294 animated influence, 0x2f9 volume modifiers, 0x37c simple stream
// controller, 0x4d3 physics type, 0x578 scheme swap, 0x59e scheme query; 0x221 / 0x313 / 0x43e as controller records.
// Physics: misc_physics.hpp. Evidence: SWIM_IMPL.md (misc section), evidence/*.asm. Tags: [D] [G] [J] [I].
#include "physics_ext.hpp"
#include "misc_physics.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iterator>
#include <map>
#include <string>
#include <unordered_map>
namespace df64::mw::physext {
std::unique_ptr<Module> makeMiscModule(Extensions& ext);
using namespace df64::phys;
namespace {
namespace ids {constexpr uint16_t relative=0x87,systemModify=0x8b,pingPong=0x221,forceField=0x230,objectInfo=0x23e,animatedInfluence=0x294,
    volumeModifier=0x2f9,keyFrame=0x313,simpleStream=0x37c,dragon=0x43e,physicsType=0x4d3,schemeSwap=0x578,schemeQuery=0x59e;}
// Extension controller kinds (request ids) with an SFPhysicsController type for 0133f810 (vtbl+0x1c).
constexpr uint16_t kSwimKind=0x202,kLadderKind=0x224,kHorseKind=0x1a1,kMountSwimKind=0x23d;
constexpr float kSystemStep=0.04f;   // SFPhysicsSystem +0xc (0x3d23d70a, 0127c980 [D]); 0x8b mask 2 does not change it
V3 vec(const std::optional<Vec3>& v){return v?V3{v->x,v->y,v->z}:V3{};}
Q4 quat(const std::optional<Quat>& q){return q?Q4{q->x,q->y,q->z,q->w}:Q4{0.0f,0.0f,0.0f,1.0f};}
Fix3 fixed(const V3& v){return {toFix(v[0]),toFix(v[1]),toFix(v[2])};}   // cvttss2si(v*65536) (0125c760)
constexpr uint64_t kNoGuid=0xffffffffffffffffull;
void report(uint32_t id,const char* name,const std::string& why){Unimplemented::get().report("physics misc",id,name,why);}
// ---------------------------------------------------------------- SFAnimationSimpleStreamPhysicsController (vtbl 01611ab4)
// +0x08 Active, +0x20 sample buffer, +0x30 MoveDynamicObjectsTogetherWithThis (vtbl+0x30 012d6430), +0x34 MaxHistorySize,
// +0x38 DoLerp, +0x3c step (float). An animation controller (vtbl+0xc = 2, type 6): the original steps it in the animated
// object pass 0133df70 / 0133dfe0 (kinematic, no collision); here it is attached like the other extension controllers
// and moves its body kinematically.
struct SimpleStreamCtl final : Controller {
    Extensions* ext=nullptr;miscdev::SimpleStreamBuffer buf;bool streamActive=false,carry=false,doLerp=false;int32_t maxHistory=0;float stepSize=kSystemStep;
    const char* name()const override{return "simple stream";}
    // 012d6860 [D]: fewer than two samples -> the dynamics pose = the object pose, buffer restarted at the current tick.
    void attach(Body& b)override{if(buf.s.size()<2)buf.reset(ext->sim().stepNumber(),b.cur,b.rotation);}
    // 012d6690 [D] + 0133dfe0 [G]: next pose = the sample of the current tick, committed without dynamics or collision.
    void step(StepContext& x,Body& b)override{
        buf.advance(x.sim.stepNumber());if(buf.s.empty())return;
        const auto& s=buf.s.front();b.cur=b.next=s.pos;b.rotation=s.rot;b.vel=b.nextVel=b.force={};
    }
    bool rest(const StepContext&,const Body&,bool& stable,bool& r)override{stable=false;r=false;return true;}   // [I: the animated pass never rests]
    // 012d6710 [G] (DoLerp): rendered pose = lerp of the two front samples by the step interpolation (sim +0x50).
    std::optional<Q4> frame(Body& b,double)override{
        if(buf.s.empty())return std::nullopt;
        if(doLerp && buf.s.size()>=2 && ext->host().setPose){
            const float a=static_cast<float>(ext->sim().interpolation());
            ext->host().setPose(b.guid,fixLerp(buf.s[0].pos,buf.s[1].pos,a),miscdev::slerp(buf.s[0].rot,buf.s[1].rot,a));return std::nullopt;
        }
        return buf.s.front().rot;
    }
};
// Controllers kept as records only (0x221 ping-pong, 0x313 simple key frame, 0x43e dragon): attachable, no motion.
struct RecordCtl final : Controller {
    const char* label="";bool recActive=false;size_t points=0;uint32_t lastMask=0;
    explicit RecordCtl(const char* l):label(l){}
    const char* name()const override{return label;}
    void step(StepContext&,Body&)override{}
};
class MiscModule final : public Module {
    Extensions& ext_;
    std::map<uint64_t,miscdev::ForceField> fields_;
    std::map<uint64_t,miscdev::VolumeModifier> modifiers_;
    std::unordered_map<uint64_t,std::vector<miscdev::ForceEvent>> impulses_;   // dynamics +0xcc entries from 0x87
    // SFPhysicsSimulation flags of 0x8b that the port Simulation has no switch for (0133b930 defaults [G]).
    struct SystemState {bool enableSimulation=true,enableDynamics=true,enableAnimated=true,simulationSpam=false,contactSpam=false,
        useInterpolation=true,dynamicVsDynamic=false;int32_t delayedStreamSteps=0;uint32_t ignoreTypes=0;
        Fix3 clampMin{toFix(-16384.0f),toFix(-16384.0f),toFix(-16384.0f)},clampMax{toFix(16384.0f),toFix(16384.0f),toFix(16384.0f)};} sys_;
public:
    explicit MiscModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{
        switch(id){case ids::relative:case ids::systemModify:case ids::pingPong:case ids::forceField:case ids::objectInfo:case ids::animatedInfluence:
            case ids::volumeModifier:case ids::keyFrame:case ids::simpleStream:case ids::dragon:case ids::physicsType:case ids::schemeSwap:case ids::schemeQuery:return true;
            default:return false;}   // 0x565 gaw: no dispatcher case (logged "Unknown", no receipt) [D]
    }
    int32_t request(const Record& r,uint64_t& createdGuid,bool& ownReceipt)override{
        switch(r.id){
        case ids::relative:return relative(r);
        case ids::systemModify:return systemModify(r);
        case ids::forceField:return forceField(r,createdGuid);
        case ids::volumeModifier:return volumeModifier(r,createdGuid);
        case ids::objectInfo:return objectInfo(r);
        case ids::animatedInfluence:return animatedInfluence(r);
        case ids::simpleStream:return simpleStream(r,createdGuid);
        case ids::physicsType:return physicsType(r);
        case ids::schemeSwap:return schemeSwap(r);
        case ids::schemeQuery:ownReceipt=true;return schemeQuery(r);   // 01332ac5 jumps past the 0xce receipt [D]
        case ids::pingPong:{const auto k=px::P545_mad::from(r);
            return recordController(r,ids::pingPong,"ping-pong",static_cast<uint32_t>(k.Type),k.bT,k.V,k.Active,k.lEE?k.lEE->size():0,createdGuid);}
        case ids::keyFrame:{const auto k=px::P787_kev::from(r);
            return recordController(r,ids::keyFrame,"simple key frame",static_cast<uint32_t>(k.Type),k.bT,k.V,k.Active,k.knM?k.knM->size():0,createdGuid);}
        case ids::dragon:{const auto k=px::P1086_byv::from(r);
            return recordController(r,ids::dragon,"dragon",static_cast<uint32_t>(k.dqp),k.bT,k.V,k.Active,k.dqq?k.dqq->size():0,createdGuid);}
        default:return -1;
        }
    }
    // Force stage of 0133f460 [D order]: 0136a8a0 (+0xcc impulse list, 0136aa50), 0133f810 (force fields), then the
    // block in Simulation::stepBody adds the queue to the force and sets ExternalForce (+0xe0). Done at the start of
    // the step for every body the step will integrate (not resting, collision on, not stream controlled, ForceFields
    // +0x5c) [I: before the contact refresh and the engine pose sync of the same step].
    void stepBegin()override{
        const float dt=ext_.dt();const float inv=1.0f/dt;
        for(auto& [g,b]:ext_.sim().bodies()){
            if(!b.collisionEnabled || b.streamControlled || b.rest || !b.forceFields)continue;
            // 0x88 mode 4 entries (mw_physics.cpp pushes the scaled vector): 0136aa50 divides by the step and removes the
            // up component for CapForceToXZPlane [D]; their contact flags are not kept by the queue (applied always) [I].
            for(auto& e:b.impulses){V3 f{e.first[0]*inv,e.first[1]*inv,e.first[2]*inv};if(e.second)f=miscdev::capToXZ(f);e={f,false};}
            if(const auto it=impulses_.find(g);it!=impulses_.end())
                for(const auto& ev:it->second){V3 f{};if(miscdev::impulseForce(ev,b,dt,f))b.impulses.push_back({f,false});}
            if(!fields_.empty() && fieldController(b))
                for(const auto& [fg,f]:fields_)if(miscdev::overlaps(f.area,f.position,b))b.impulses.push_back({mul(miscdev::forceFieldAcceleration(f,b.cur),b.impulseScale),false});
            if(!modifiers_.empty() && fieldController(b))
                report(ids::volumeModifier,"jki","volume modifiers are registered but not applied: stepBody clears the max-velocity override (+0xe1) before the force stage (Simulation hook needed)");
        }
    }
    // 0133bd40 [G]: the +0xcc lists of every object are emptied after the body pass of each step.
    void stepEnd()override{for(auto& [g,b]:ext_.sim().bodies())b.impulses.clear();impulses_.clear();}
    void bodyRemoved(uint64_t body)override{impulses_.erase(body);}
private:
    Body* body(uint64_t guid){if(auto* b=ext_.sim().body(guid))return b;return ext_.host().body?ext_.host().body(guid):nullptr;}
    bool exists(uint64_t guid){return ext_.sim().body(guid) || ext_.scene().findEngine(guid) || body(guid);}
    bool fieldController(const Body& b){
        if(b.controller)return miscdev::forceFieldControllerType(1);
        const Entry* e=ext_.driving(b.guid);if(!e)return false;
        const int32_t t=e->kind==kSwimKind?2:e->kind==kLadderKind?3:e->kind==kHorseKind?6:e->kind==kMountSwimKind?7:0;
        return miscdev::forceFieldControllerType(t);
    }
    uint64_t assigned(uint64_t guid,bool v){return v && ext_.host().newGuid?ext_.host().newGuid(guid):guid;}
    // ---------------- 0x87 dmf PhysicsModifyObjectRelativeRequest, 01333140 [D]
    // Native: +0x30 ApplyIfInContact (duT), +0x31 ApplyIfNotInContact (duU), +0x32 CapForceInXZPlane (duW), +0x34 force
    // (duQ), +0x40 ForcePerSecond (duV), +0x44 type (evY: 1/2/4/8/16), +0x48 EulerRotation (duR), +0x54 QuatRotation (duS).
    int32_t relative(const Record& r){
        const auto k=px::P135_dmf::from(r);
        Body* b=body(k.bT);
        if(!b){
            if(ext_.scene().findEngine(k.bT)){report(r.id,r.name(),"NOT A DYNAMICS OBJECT (static object): result 1 [D]");return 1;}
            report(r.id+0x10000u,r.name(),"Could NOT find the Object: result -5 [D]");return -5;
        }
        const float s=b->impulseScale;const V3 q0=vec(k.duQ);V3 f{q0[0]*s,q0[1]*s,q0[2]*s};
        const V3 e=vec(k.duR);const Q4 euler=swimdev::qypr(e[1],e[0],e[2]);   // D3DXQuaternionRotationYawPitchRoll(+0x4c, +0x48, +0x50)
        Q4 q{};
        switch(k.evY){
        case 1:q=k.duW?qyaw(yawOf(b->rotation)):b->rotation;break;    // object frame (yaw only when capped)
        case 2:q=qmul(b->rotation,euler);break;                        // D3DXQuaternionMultiply(object rotation, Euler)
        case 4:q=qmul(b->rotation,quat(k.duS));                        // [D: the original multiplies an uninitialised stack quaternion]
            report(r.id+0x20000u,r.name(),"type 4 (QuatRotation relative to the object): the original reads an uninitialised quaternion; QuatRotation * object rotation used [I]");break;
        case 8:q=euler;break;                                          // world Euler rotation
        case 16:q=quat(k.duS);break;                                   // world quaternion
        default:return 0;                                              // no event, no wake [D]
        }
        f=rotate(q,f);   // 0125e0b0
        if(k.duV)report(r.id+0x30000u,r.name(),"ForcePerSecond events go to the dynamics +0xbc list (0136abf0), which the step never reads and 0133bdb0 empties every frame [D]: no effect");
        else impulses_[b->guid].push_back({k.duT,k.duU,k.duW,f});      // 0136a980 -> +0xcc
        Simulation::wake(*b);   // 0133bd00(0)
        return 0;
    }
    // ---------------- 0x8b gfn PhysicsSystemModifyRequest, 01333520 [D]; names = XML serializer order [G]
    int32_t systemModify(const Record& r){
        const auto k=px::P139_gfn::from(r);const uint32_t m=static_cast<uint32_t>(k.hiu);auto& s=ext_.sim().settings();
        if(m&1)s.gravity=vec(k.cww);                                   // Gravity                      sim +0x08
        if(m&2)s.step=static_cast<double>(k.hiv);                      // ConstantTimeStepValue        sim +0x20 (double)
        if(m&4){sys_.useInterpolation=k.fin;if(!k.fin)report(r.id+0x40000u,r.name(),"UseInterpolation = 0 (sim +0x1c, 0133c740 render interpolation) is not modelled");}
        if(m&8){sys_.dynamicVsDynamic=k.hiw;ext_.includeDynamics=k.hiw;   // DoDynamicVsDynamicCollision -> SFCollisionDetector +4 (01333520 [D])
            logInfo("Physics",std::string("DoDynamicVsDynamicCollision = ")+(k.hiw?"1: characters, mounts, wildlife and monsters block each other":"0: only static and blocking dynamic types block"));}
        if(m&0x10){sys_.enableSimulation=k.hiA;if(!k.hiA)report(r.id+0x100000u,r.name(),"EnablePhysicsSimulation = 0 (sim +0: 0133bb20 runs no step) is not honoured");}
        if(m&0x20){sys_.enableDynamics=k.hiB;if(!k.hiB)report(r.id+0x200000u,r.name(),"EnableDynamics = 0 (sim +1: 0133d9e0 runs the animated pass only) is not honoured");}
        if(m&0x40){sys_.enableAnimated=k.hiC;if(!k.hiC)report(r.id+0x400000u,r.name(),"EnableAnimated = 0 (sim +2) is not honoured");}
        if((m&0x80) && k.hix){                                         // WorldClampBox (fcx: fWU min, fWV max) sim +0x5c / +0x68
            const auto b=px::P872_fcx::from(*k.hix);sys_.clampMin=fixed(vec(b.fWU));sys_.clampMax=fixed(vec(b.fWV));
            report(r.id+0x800000u,r.name(),"WorldClampBox stored (16.16, sim +0x5c..+0x70); its consumer was not located, no clamp applied");
        }
        if(m&0x100)report(r.id+0x1000000u,r.name(),"mask 0x100 (JumpHeight, value ignored [D]): the original posts an ObjectParkingRequest 0x583 for every object of the 01262ad0 / 01262b90 lists; not reproduced");
        if(m&0x200)sys_.simulationSpam=k.hiy;                          // EnableSimulationDebugSpam    sim +3
        if(m&0x400)sys_.contactSpam=k.hiz;                             // EnableContactDebugSpam       sim +4
        if(m&0x800)s.maxCatchUp=k.hiD;                                 // MaxSimulationStepsPerFrame   sim +0x2c
        if(m&0x1000){sys_.delayedStreamSteps=k.hiE;report(r.id+0x2000000u,r.name(),"NumDelayedStepsForStreamedAnimation (sim +0x30) stored, not used by the port stream controllers");}
        if(m&0x2000)s.waterRate=k.hiF;                                 // WaterCheckEveryNthFrame      sim +0x34
        if(m&0x4000)s.maxVelocity=k.hiG;                               // MaxNonContactSpeed           sim +0x38
        if(m&0x8000)s.repulsePush=k.hiH;                               // RepulsiveSpeed               sim +0x3c
        if(m&0x10000){sys_.ignoreTypes=static_cast<uint32_t>(k.hiI);report(r.id+0x4000000u,r.name(),"CollisionIgnorePhysicsObjectTypes (collision manager +8) stored; the port sweep ignore mask stays 0");}
        logInfo("Physics","system modify mask "+std::to_string(m));
        return 0;
    }
    // ---------------- 0x230 eoc PhysicsForceFieldRequest, 013379f0 [D]
    // Native: +0x34 Active (never read), +0x35 AssignGUID, +0x38 DirectionalAcceleration, +0x3c ForceDirection, +0x48
    // RadialAcceleration, +0x4c ShapeCylinder (fud: centre, direction, height, radius, capped), +0x70 ShapeOBB (fue),
    // +0xac ShapeSphere (fuf). Mask: 1 create, 2 delete, 8 sphere+directional, 0x10 OBB+directional, 0x20 sphere+radial,
    // 0x40 cylinder (directional along the axis + radial).
    int32_t forceField(const Record& r,uint64_t& createdGuid){
        const auto k=px::P560_eoc::from(r);const uint32_t m=static_cast<uint32_t>(k.fuc);
        if(m&1){
            const uint64_t guid=assigned(k.bT,k.V);createdGuid=guid;   // manager +0x28 written before the checks [D]
            miscdev::ForceField f;f.guid=guid;V3 pos{};
            std::optional<px::P763_fhy> sphere;std::optional<px::P768_fqp> cyl;
            if(m&0x10){                                                 // OBB: centre -> position, scheme centre zero
                const auto o=k.fue?px::P762_ltu::from(*k.fue):px::P762_ltu{};pos=vec(o.Center);f.area.sphere=false;
                f.area.box.axis[0]=vec(o.luq);f.area.box.axis[1]=vec(o.lur);f.area.box.axis[2]=vec(o.lus);f.area.box.extent=vec(o.eHI);
                f.area.boundRadius=length(f.area.box.extent);
            }else if(m&0x28){                                           // sphere
                sphere=k.fuf?px::P763_fhy::from(*k.fuf):px::P763_fhy{};pos=vec(sphere->Center);f.area.radius=sphere->Radius;f.area.boundRadius=sphere->Radius;
            }else if(m&0x40){                                           // cylinder: an OBB (axis, perpendicular, axis x perpendicular)
                cyl=k.fud?px::P768_fqp::from(*k.fud):px::P768_fqp{};pos=vec(cyl->Center);const V3 d=vec(cyl->Direction);
                const V3 p=miscdev::perpendicular(d);const V3 q{d[1]*p[2]-d[2]*p[1],d[2]*p[0]-d[0]*p[2],d[0]*p[1]-d[1]*p[0]};
                f.area.sphere=false;f.area.box.axis[0]=d;f.area.box.axis[1]=normalize(p);f.area.box.axis[2]=normalize(q);
                f.area.box.extent={cyl->bqB*0.5f,cyl->Radius,cyl->Radius};f.area.boundRadius=length(f.area.box.extent);   // 013dad50
            }else{report(r.id,r.name(),"ERROR: processPhysicsForceFieldRequest: must be AreaSphere, AreaObb or AreaCylinder! (-1)");return -1;}
            if((m&0x10) || (m&8)){f.type=1;f.direction=normalize(vec(k.ForceDirection));f.acceleration=k.DirectionalAcceleration;}
            else if((m&0x20) && sphere){f.type=2;f.centre=fixed(vec(sphere->Center));f.radius=sphere->Radius;f.acceleration=k.RadialAcceleration;}
            else if((m&0x40) && cyl){f.type=3;f.centre=fixed(vec(cyl->Center));f.axis=vec(cyl->Direction);f.acceleration=k.DirectionalAcceleration;
                f.radius=cyl->Radius;f.radial=k.RadialAcceleration;}     // 013f5cb0
            else{report(r.id+0x10000u,r.name(),"ERROR: processPhysicsForceFieldRequest: must be ForceDirectional or ForceRadial! (-1)");return -1;}
            f.position=fixed(pos);
            if(fields_.count(guid))report(r.id+0x20000u,r.name(),"force field GUID in use: replaced [I: the original inserts a second node]");
            fields_[guid]=f;
            logInfo("Physics","force field "+std::to_string(guid)+" type "+std::to_string(f.type)+" created");
            return 0;
        }
        if(m&2){   // node lookup 0126f090 + 0126a580 remove; a missing node is dereferenced by the original [D]
            if(!fields_.erase(k.bT))report(r.id+0x30000u,r.name(),"delete of an unknown force field (the original dereferences the missing node)");
            return 0;
        }
        return 0;   // no update path: Active and the other fields are read only at creation [D]
    }
    // ---------------- 0x2f9 jki PhysicsVolumeModifierRequest, 01339a60 [G; returns D]
    // Native: +0x34 AssignGUID, +0x38 OBB (fue), +0x74 sphere (fuf), +0x84 SpeedAbsolute (jHM, 0x20), +0x88
    // SpeedMultiplier (iQI, 0x10). Mask 4 OBB / 8 sphere.
    int32_t volumeModifier(const Record& r,uint64_t& createdGuid){
        const auto k=px::P761_jki::from(r);const uint32_t m=static_cast<uint32_t>(k.jHL);
        if(m&1){
            const uint64_t guid=assigned(k.bT,k.V);createdGuid=guid;
            miscdev::VolumeModifier v;v.guid=guid;V3 pos{};
            if(m&4){const auto o=k.fue?px::P762_ltu::from(*k.fue):px::P762_ltu{};pos=vec(o.Center);v.area.sphere=false;
                v.area.box.axis[0]=vec(o.luq);v.area.box.axis[1]=vec(o.lur);v.area.box.axis[2]=vec(o.lus);v.area.box.extent=vec(o.eHI);}
            else if(m&8){const auto o=k.fuf?px::P763_fhy::from(*k.fuf):px::P763_fhy{};pos=vec(o.Center);v.area.radius=o.Radius;}
            else{report(r.id,r.name(),"ERROR: processPhysicsVolumeModifierRequest: must be VolumeShapeOBB or VolumeShapeSphere! (-1)");return -1;}
            if(m&0x10){v.type=1;v.value=k.iQI;}else if(m&0x20){v.type=2;v.value=k.jHM;}
            else{report(r.id+0x10000u,r.name(),"ERROR: processPhysicsVolumeModifierRequest: must be TypeSpeedMultiplier! (-1)");return -1;}
            v.position=fixed(pos);modifiers_[guid]=v;return 0;
        }
        if(m&2)modifiers_.erase(k.bT);
        return 0;
    }
    // ---------------- 0x23e ivs PhysicsObjectInfoRequest, 01338c40 [D] -> response 0x23f gij (Java 5379), always posted
    int32_t objectInfo(const Record& r){
        const auto k=px::P574_ivs::from(r);const uint32_t m=static_cast<uint32_t>(k.jjg);
        px::P575_gij g;g.ada=k.ada;g.ckF=uint64_t{0};g.pt=k.GUID;g.eay=Vec3{};g.eaz=0.0f;g.hpq=false;
        const Body* b=ext_.sim().body(k.bT);const StaticObject* so=b?nullptr:ext_.scene().findEngine(k.bT);
        if(!b && !so)b=body(k.bT);
        if(!b && !so){g.cW=-5;ext_.host().post(g.to());return -5;}
        if(m&1){   // BoundingSphereCenter / Radius of the collision object (+4 / +0x10; characters 0x27 recompute via scheme vtbl+0x28)
            if(b){g.eay=Vec3{b->boundCenter[0],b->boundCenter[1],b->boundCenter[2]};g.eaz=b->boundRadius;}
            else if(so->shape){g.eay=Vec3{so->shape->boundCenter[0],so->shape->boundCenter[1],so->shape->boundCenter[2]};g.eaz=so->shape->boundRadius;}
        }
        if(m&2)g.hpq=b?b->collideLiquids:false;   // CanWalkOnWater = dynamics +0x5d (static objects have none [I])
        g.cW=0;ext_.host().post(g.to());return 0;
    }
    // ---------------- 0x294 kwh PhysicsAnimatedInfluenceRequest, 013393d0 [G] -> response 0x295 dwa (Java 5380)
    int32_t animatedInfluence(const Record& r){
        const auto k=px::P660_kwh::from(r);const uint32_t m=static_cast<uint32_t>(k.kMY);
        px::P661_dwa d;d.ada=k.ada;d.ckF=uint64_t{0};d.pt=k.GUID;d.bT=kNoGuid;d.eQ=kNoGuid;d.ResourceType=0;
        if(!exists(k.bT)){d.cW=-5;ext_.host().post(d.to());return -5;}
        d.pt=k.bT;   // response +0x10 = node GUID (node +0x20) [G]
        if(m&1)report(r.id,r.name(),"animated influence objects (node 0x27 + animated scheme +0x3c, nearest overlapping) do not exist in the port: empty answer");
        d.cW=0;ext_.host().post(d.to());return 0;
    }
    // ---------------- 0x37c emh PhysicsAnimationSimpleStreamControllerRequest, 0133a860 [D]
    // Native: +0x34 Active, +0x35 AssignGUID, +0x38 CalcMotionStatesInterpolationType, +0x3c CalcStartPos, +0x48
    // CalcStartRot, +0x58 CalcStartTime, +0x60 CalcStopPos, +0x6c CalcStopRot, +0x80 CalcStopTime, +0x88 DoLerp,
    // +0x8c MaxHistorySize, +0x90 MoveDynamicObjectsTogetherWithThis, +0x94 tick, +0x98 SFWorldPosition, +0xa4 Rotation.
    int32_t simpleStream(const Record& r,uint64_t& createdGuid){
        const auto k=px::P892_emh::from(r);const uint32_t m=static_cast<uint32_t>(k.frM);
        uint64_t guid=k.bT;const int32_t now=ext_.sim().stepNumber();
        Fix3 samplePos{};if(k.apG){const auto p=px::P634_eog::from(*k.apG);samplePos={p.x,p.y,p.fur};}
        if(m&1){
            guid=assigned(k.bT,k.V);createdGuid=guid;
            auto c=std::make_shared<SimpleStreamCtl>();c->ext=&ext_;c->carry=k.apF;c->streamActive=false;c->stepSize=kSystemStep;
            if(m&8)c->buf.reset(now-1,samplePos,quat(k.Rotation));
            if(!ext_.create(ids::simpleStream,guid,c)){report(r.id,r.name(),"Unable to create AnimationSimpleStreamPhysicsController (GUID in use): -1");return -1;}
            if(k.apF)report(r.id+0x10000u,r.name(),"MoveDynamicObjectsTogetherWithThis (+0x30, vtbl+0x30): carrying dynamics belongs to the platform layer");
        }
        Entry* e=ext_.find(ids::simpleStream,guid);
        if(m&2){
            if(!e){report(r.id+0x20000u,r.name(),"Unable to find AnimationSimpleStreamPhysicsController to be deleted: -1");return -1;}
            ext_.erase(guid);return 0;
        }
        if(!e){report(r.id+0x30000u,r.name(),"Unable to find AnimationSimpleStreamPhysicsController: -1");return -1;}
        auto& c=static_cast<SimpleStreamCtl&>(*e->ctrl);
        if(m&4)c.streamActive=k.Active;                                // +0x08 (not read by the step [D])
        if(m&8)c.buf.add(now,k.vS,samplePos,quat(k.Rotation));         // 012d6510
        if(m&0x10)c.maxHistory=k.apI;                                  // +0x34
        if(m&0x20)c.doLerp=k.apJ;                                      // +0x38
        if(m&0x40){                                                    // CalcMotionStates
            miscdev::CalcMotion cm;cm.type=k.frN;cm.startPos=vec(k.frP);cm.startRot=quat(k.frQ);cm.startTime=k.frO;
            cm.stopPos=vec(k.frS);cm.stopRot=quat(k.frT);cm.stopTime=k.frR;
            miscdev::calcMotionSamples(c.buf,cm,kSystemStep,now);
        }
        if(e->attached)ext_.wake(*e);   // [I: keep the driven body stepping]
        return 0;
    }
    // ---------------- 0x4d3 khc PhysicsModifyPhysicsObjectTypeRequest, 0133a310 [D]
    int32_t physicsType(const Record& r){
        const auto k=px::P1235_khc::from(r);const uint32_t m=static_cast<uint32_t>(k.krj);
        Body* b=body(k.bT);
        if(!b){report(r.id,r.name(),"SFPhysicsModifyPhysicsObjectTypeRequest: Could NOT find the Object: -5");return -5;}
        if(m&1){px::P1236_fpf f;f.ada=k.ada;f.ckF=k.bT;f.lN=static_cast<int32_t>(b->type);f.pt=k.GUID;f.cW=0;ext_.host().post(f.to());}   // response 0x4d4: type +0xa4
        if(m&2)b->type=static_cast<uint32_t>(k.krk);                   // dynamics +0xa4
        return 0;
    }
    // ---------------- 0x578 hal SFPhysicsSwapCollisionSchemesRequest, 01335990 [D] -> response 0x579 oc (Java 5385)
    // Native: +0x30 ForceCollisionSchemeSwap (hQm), +0x34 animated influence scheme (hQp, Java always "dummy.sfc"), +0x50
    // hQo, +0x6c hQn (the static / dynamic names of collisionschemeinfolist.xml: crouch, rest, dead, mount dead).
    // 01335990: object lookup (-5), the three schemes loaded through 01296b20 (a failure: result -5, IS 0), a non-forced
    // swap must pass the fit test 01334800 (else result -1, IS 0), schemes equal to the current ones: IS 1 only, else the
    // object leaves and re-enters the simulation (0133bfd0 / 0133c4b0) with the new schemes, IS 1.
    // Port: one sphere set per body (the StaticScheme spheres, used for the sweep and as an obstacle), so the hQn
    // spheres replace Body::spheres (hQn = hQo for every swap mapping except Standing, whose static and dynamic files
    // hold the same spheres). Mesh (AABB tree) schemes are not body shapes in this port: acknowledged, spheres kept.
    struct SchemeFile {enum Status {ok,missing,mesh} status=missing;std::vector<Sphere> spheres;};
    std::map<std::string,SchemeFile> schemes_;
    static std::string lower(std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}
    // 01296b20 for a sphere / sphere collection file of collision/partial (layouts: tools/compile_actor_collision.py).
    const SchemeFile& scheme(const std::string& rawName){
        const std::string name=lower(rawName);
        if(const auto it=schemes_.find(name);it!=schemes_.end())return it->second;
        SchemeFile f;
        if(schemes_.size()<512 && !name.empty() && name.find_first_of("/\\:")==std::string::npos && name[0]!='.'){
            if(name=="dummy.sfc" || name.find("sfdummycollisionscheme")!=std::string::npos)f.status=SchemeFile::mesh;   // no spheres: nothing to apply
            else if(name.find("sfaabbtreecollisionscheme")!=std::string::npos)f.status=SchemeFile::mesh;
            else{
                std::ifstream in(dataRoot()/"collision"/"partial"/name,std::ios::binary);
                const std::vector<unsigned char> raw((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
                const auto f32=[&](size_t at){float v=0.0f;std::memcpy(&v,raw.data()+at,4);return v;};
                const auto good=[](const Sphere& x){return std::isfinite(x.c[0])&&std::isfinite(x.c[1])&&std::isfinite(x.c[2])&&std::isfinite(x.r)&&x.r>=0.0f;};
                if(raw.size()==19 && raw[0]==0xc5 && raw[1]==2 && raw[2]==0){Sphere x{{f32(3),f32(7),f32(11)},f32(15)};if(good(x)){f.spheres.push_back(x);f.status=SchemeFile::ok;}}
                else if(raw.size()>=7 && raw[0]==0xc5 && raw[1]==0xb && raw[2]==0){
                    uint32_t n=0;std::memcpy(&n,raw.data()+3,4);
                    if(n>0 && n<=4096 && raw.size()==7+16ull*n){bool all=true;
                        for(uint32_t q=0;q<n;++q){const size_t o=7+16ull*q;Sphere x{{f32(o),f32(o+4),f32(o+8)},f32(o+12)};all=all&&good(x);f.spheres.push_back(x);}
                        f.status=all?SchemeFile::ok:SchemeFile::missing;if(!all)f.spheres.clear();}
                }else if(!raw.empty())f.status=SchemeFile::mesh;   // another scheme kind: loaded by the original, no port shape
            }
        }
        return schemes_.emplace(name,std::move(f)).first->second;
    }
    // 01334800 canInsertCollScheme [D structure, G details]: the new scheme at the object's pose (rotated, 125e0b0) against
    // every enabled collision object of the sphere trees near it (+0x14c / +0x164, types 0x1001e dropped, the object
    // itself skipped). It FAILS only for something ABOVE a new sphere: an obstacle sphere whose centre is higher than the
    // new sphere's centre and that overlaps it ((ra+rb)^2 >= d^2), or a triangle touching it whose centroid is higher and
    // whose normal faces down (dot(n, up) < -0.01). Floors and walls never refuse a swap; a ceiling refuses standing up.
    // The object's own collision off (COOB +0x2d) = always fits. [I: the triangle query is the exact sphere distance.]
    bool fits(const Body& self,const std::vector<Sphere>& local){
        if(!self.collisionEnabled)return true;
        std::vector<Sphere> mine;const V3 p=fvec(self.cur);
        for(const auto& x:local)mine.push_back({add(p,rotate(self.rotation,x.c)),x.r});
        std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
        for(const auto& x:mine)for(size_t a=0;a<3;++a){box[a]=std::min(box[a],x.c[a]-x.r-0.01f);box[a+3]=std::max(box[a+3],x.c[a]+x.r+0.01f);}
        constexpr uint32_t kSkipTypes=0x1001e;   // 012e92e0(0x1001e): liquid, waterfall, river, tombstone, targetable non collider
        bool blocked=false;
        const auto spheresAbove=[&](const std::vector<Sphere>& other){
            for(const auto& o:other)for(const auto& x:mine){
                if(!(o.c[1]>x.c[1]))continue;const V3 d=sub(o.c,x.c);const float rr=o.r+x.r;if(rr*rr>=dot(d,d))blocked=true;}
        };
        ext_.scene().query(box,[&](const StaticObject& o){
            if(blocked || !o.enabled || !o.shape || (o.physicsType&kSkipTypes))return;
            if(o.shape->mesh){
                for(const auto& x:mine){
                    const V3 lc=o.toLocal(sub(x.c,fvec(o.fixed)));const float g=x.r+0.01f;
                    o.shape->mesh->query({lc[0]-g,lc[1]-g,lc[2]-g,lc[0]+g,lc[1]+g,lc[2]+g},[&](uint32_t item){
                        if(blocked)return;std::array<V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;
                        if(length(sub(lc,closestOnTriangle(lc,t[0],t[1],t[2])))>x.r)return;
                        const V3 centroid=o.worldPoint(mul(add(add(t[0],t[1]),t[2]),1.0f/3.0f));if(!(centroid[1]>x.c[1]))return;
                        V3 n{0.0f,1.0f,0.0f};float pd=0.0f;if(!planeOf(t,n,pd))n={0.0f,1.0f,0.0f};n=normalize(o.toWorldDir(n));   // 01431380, up when degenerate
                        if(-0.01f>dot(n,kUp))blocked=true;
                    });
                }
            }else{std::vector<Sphere> w;for(const auto& q:o.shape->spheres)w.push_back({o.worldPoint(q.c),q.r});spheresAbove(w);}
        });
        for(const auto& [g,b]:ext_.sim().bodies()){
            if(blocked)break;
            if(g==self.guid || !b.collisionEnabled || (b.type&kSkipTypes) || ext_.related(self.guid,g))continue;
            spheresAbove(ext_.worldSpheres(b));
        }
        return !blocked;
    }
    int32_t schemeSwap(const Record& r){
        const auto k=px::P1400_hal::from(r);const std::string sn=k.hQn.value_or(std::string()),dn=k.hQo.value_or(std::string());
        px::P1401_oc o;o.ada=k.ada;o.ckF=uint64_t{0};o.pt=k.GUID;o.IS=false;
        const auto answer=[&](int32_t result,bool swapped){o.cW=result;o.IS=swapped;ext_.host().post(o.to());return result;};
        if(!exists(k.bT))return answer(-5,false);
        Body* b=ext_.sim().body(k.bT);   // an existing dynamics body only: a swap never creates one (ensureBody would start simulating it)
        if(!b || (ext_.unrotatedSpheres && ext_.unrotatedSpheres(*b))){   // a static object / a boat hull (oriented spheres): no body shape to swap
            report(r.id,r.name(),"collision scheme swap of a static object or boat hull: acknowledged (IS = 1), no port body shape to change");
            return answer(0,true);
        }
        const auto& st=scheme(sn);const auto& dy=scheme(dn);
        if(st.status==SchemeFile::missing){report(r.id+0x10000u,r.name(),"SFPhysicsSwapCollisionSchemesRequest: Could not load the static scheme to swap to: "+sn);return answer(-5,false);}
        if(dy.status==SchemeFile::missing){report(r.id+0x20000u,r.name(),"SFPhysicsSwapCollisionSchemesRequest: Could not load the dynamic scheme to swap to: "+dn);return answer(-5,false);}
        if(st.status!=SchemeFile::ok){report(r.id+0x30000u,r.name(),"mesh / dummy collision scheme ("+sn+") is not a body shape in the port: acknowledged (IS = 1), spheres kept");return answer(0,true);}
        if(!k.hQm && !fits(*b,st.spheres)){
            logInfo("Physics","collision scheme swap of "+std::to_string(b->guid)+" to "+sn+" refused: something above (01334800)");
            return answer(-1,false);
        }
        bool same=b->spheres.size()==st.spheres.size();
        for(size_t q=0;same && q<st.spheres.size();++q)same=b->spheres[q].c==st.spheres[q].c && b->spheres[q].r==st.spheres[q].r;
        if(same)return answer(0,true);
        // 0133bfd0 / 0133c4b0: out of the simulation and back in with the new scheme: contacts dropped, the body steps again.
        b->spheres=st.spheres;
        for(const auto& x:b->spheres)b->boundRadius=std::max(b->boundRadius,length(sub(x.c,b->boundCenter))+x.r);   // the actor bound stays unless the scheme exceeds it
        b->contacts.clear();b->hasContacts=false;Simulation::wake(*b);
        logInfo("Physics","collision scheme of "+std::to_string(b->guid)+" swapped to "+sn+" ("+std::to_string(b->spheres.size())+" spheres"+(k.hQm?", forced)":")"));
        return answer(0,true);
    }
    // ---------------- 0x59e ado CollisionSchemeRequest, 01334390 [D] -> response 0x59f lpc (Java 5386), no 0xce receipt
    // aki (+0x30): 0 static (+0x38), 1 dynamic (+0x34), 2 animated (+0x3c) scheme; lqf = scheme kind (vtbl+0x10):
    // 2 sphere / 0xb sphere collection -> spheres (jQK), 0xd -> box (lqg).
    int32_t schemeQuery(const Record& r){
        const auto k=px::P1438_ado::from(r);
        px::P1439_lpc l;l.ada=k.ada;l.ckF=uint64_t{0};l.pt=k.GUID;l.lqf=0;
        Body* b=body(k.bT);
        if(!b){l.cW=-5;ext_.host().post(l.to());return -5;}   // not found / no SFCollisionSchemeObject
        if(k.aki<0 || k.aki>2){report(r.id,r.name(),"CollisionSchemeRequest: Invalid active ModifyCollisionScheme: -5");l.cW=-5;ext_.host().post(l.to());return -5;}
        if(k.aki==2)report(r.id+0x10000u,r.name(),"animated influence scheme: none in the port (kind 0)");
        else{   // the port keeps one sphere set per body (the actor StaticScheme spheres) for both the static and dynamic scheme [I]
            l.lqf=b->spheres.size()==1?2:0xb;std::vector<RecordPtr> list;
            for(const auto& s:b->spheres){px::P763_fhy f;f.Center=Vec3{s.c[0],s.c[1],s.c[2]};f.Radius=s.r;list.push_back(f.to());}
            l.jQK=std::move(list);
        }
        l.cW=0;ext_.host().post(l.to());return 0;
    }
    // ---------------- 0x221 mad (01335ea0), 0x313 kev (0133a570), 0x43e byv (0133b0a0) [D returns]: records only
    int32_t recordController(const Record& r,uint16_t kind,const char* label,uint32_t m,uint64_t target,bool v,bool active,size_t points,uint64_t& createdGuid){
        uint64_t guid=target;
        if(m&1){
            guid=assigned(target,v);createdGuid=guid;
            if(!ext_.create(kind,guid,std::make_shared<RecordCtl>(label))){report(r.id,r.name(),std::string("Unable to create ")+label+" controller (GUID in use): -1");return -1;}
        }
        Entry* e=ext_.find(kind,guid);
        if(m&2){if(!e){report(r.id+0x10000u,r.name(),std::string("Unable to find ")+label+" controller to be deleted: -1");return -1;}ext_.erase(guid);return 0;}
        if(!e){report(r.id+0x20000u,r.name(),std::string("Unable to find ")+label+" controller: -1");return -1;}
        auto& c=static_cast<RecordCtl&>(*e->ctrl);c.lastMask=m;if(m&4)c.recActive=active;if(points)c.points=points;
        report(r.id+0x30000u,r.name(),kind==ids::pingPong?"AnimationPingPongPhysicsController (dwv elevators): recorded, the platform motion is not reproduced here":
            kind==ids::dragon?"AnimationDragonPhysicsController (012d9ec0 / 012daa00, states reported to Java as ced 5383): recorded, flight not reproduced":
            "AnimationSimpleKeyFramePhysicsController: recorded, motion not reproduced (no Java sender)");
        return 0;
    }
};
}
std::unique_ptr<Module> makeMiscModule(Extensions& ext){return std::make_unique<MiscModule>(ext);}
}
