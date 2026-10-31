// Boat controller (request 0x204, Java fea 3337, sender fby = SFBoatController, owner grm) as a physext module, plus the
// boat water query (012e6140), the boat contact-plane solver (013d48b0), the boat-controller pair filter (013d9160) and
// the boat rotation sweep (0133d640). Handler 013370e0 [G+D], controller SFBoatPhysicsController vtbl 01611c2c,
// ctor 012ddc70 [D]. Field names: XML serializer 00febd70 [G]. Physics: boat_physics.hpp. Simulation hooks
// (boatConstrain, sweepSkip): tools/edits_boat.ps1.
#include "physics_ext.hpp"
#include "platform_physics.hpp"
#include "boat_physics.hpp"
#include "mw_core.hpp"
#include "ocean_state.hpp"
#include "proxy_structs.gen.hpp"
#include <unordered_map>
namespace df64::mw::physext {
std::unique_ptr<Module> makeBoatModule(Extensions& ext);
using namespace df64::phys;
namespace {
constexpr uint16_t kBoat=0x204;
V3 vec(const std::optional<Vec3>& v,const V3& fallback){return v?V3{v->x,v->y,v->z}:fallback;}
class BoatModule;
struct BoatCtl final : Controller {
    boatdev::BoatController c;BoatModule& m;
    double oceanTrace_=0;             // [round 3b] 2 Hz hull trace (modern only)
    explicit BoatCtl(BoatModule& module,float dt):m(module){c.dt=dt;}
    const char* name()const override{return "boat";}
    // 012dde40 [D]: vtbl+0x28 (input reset), then the engine pose is copied into the dynamics object (the port reads the
    // engine pose every step). The template spheres are captured and oriented.
    void attach(Body& b)override;
    void step(StepContext& x,Body& b)override;                                                    // 012ddd30 (+ 0133d640)
    void frameReset()override{c.resetInput();}                                                    // 012dde30
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{boatdev::boatRest(c,b,stable,r);return true;}   // 012df840 (the wobble is drawn, a resting hull still wobbles)
};
class BoatModule final : public Module {
    Extensions& ext_;
    std::unordered_map<uint64_t,std::vector<Sphere>> templates_;   // unrotated StaticScheme spheres per boat body
    std::unordered_map<uint64_t,float> driven_;                    // body -> MinObjectCollisionRadius of its boat controller
    boatdev::BoatWaterStats waterStats_;
public:
    explicit BoatModule(Extensions& ext):ext_(ext){
        ext_.boatWaterQuery=[this](Body& b,swimdev::WaterInfo& w){   // 012e67c0 -> 012e6140 for 0x400 / 0x8000
            boatdev::boatWaterQuery(ext_.scene(),ext_.sim().settings(),b,w,&waterStats_);return true;};
        ext_.sim().boatConstrain=[](const Body& b,const std::vector<V3>& n,const V3& p,bool includeP,V3& out,bool& ok){
            if(!boatdev::boatType(b.type))return false;                // 0133ec20: 013d48b0 for boats, 013d3f10 otherwise
            ok=boatdev::boatConstrain(n,p,includeP,out);return true;};
        ext_.sim().sweepSkip=[this](const Body& b,const StaticObject& o){return skip(b,o);};
        ext_.unrotatedSpheres=[this](const Body& b)->const std::vector<Sphere>*{const auto it=templates_.find(b.guid);return it==templates_.end()?nullptr:&it->second;};
    }
    ~BoatModule()override{ocean::setHelmActive(false);ext_.unrotatedSpheres=nullptr;ext_.boatWaterQuery=nullptr;ext_.sim().boatConstrain=nullptr;ext_.sim().sweepSkip=nullptr;}
    bool handles(uint16_t id)const override{return id==kBoat;}
    int32_t request(const Record& r,uint64_t& createdGuid,bool&)override;
    // The pair filter applies to bodies whose dynamics controller (+0xdc) is a boat controller (vtbl+0x1c = 8).
    void stepBegin()override{
        driven_.clear();bool helm=false;
        for(const auto& [g,e]:ext_.controllers())
            if(e.kind==kBoat && e.attached){driven_[e.object]=static_cast<const BoatCtl&>(*e.ctrl).c.minObjectCollisionRadius;helm|=e.ctrl->active;}
        ocean::setHelmActive(helm);   // [round 3d] the helm camera (mw_camera.cpp) follows this
        // [round 7] the deck carry and the wave presentation live in NativePhysics (oceanCarry / oceanPresentation) for EVERY hull.
    }
    void bodyRemoved(uint64_t body)override{templates_.erase(body);driven_.erase(body);}
    bool skip(const Body& b,const StaticObject& o)const{
        const auto it=driven_.find(b.guid);if(it==driven_.end())return false;
        return boatdev::boatPairSkip(it->second,b.type,o);
    }
    const std::vector<Sphere>& spheres(Body& b){
        auto it=templates_.find(b.guid);if(it==templates_.end())it=templates_.emplace(b.guid,b.spheres).first;
        return it->second;
    }
    // 0133d640 [D] for 0x400 / 0x8000 bodies: rotation sweep, engine rotation write (012de340 -> dynamics +0x44 ->
    // engine +4 via 0133d640; 0133d9e0 then reinserts the engine object), spheres oriented with the new rotation.
    void rotate(StepContext& x,Body& b,const Q4& next){
        if(!boatdev::boatType(b.type)&&!(ocean::modern()&&b.type==type_bits::character))return;   // [D-derived] only 0133d640 writes the engine rotation: SmallBoat never turns. [round 3d] modern: a boat-controlled body WITHOUT a catalog record ("Character assumed": the warships) turns too (pre-existing x64 gap in normal mode, left as is there)
        const auto& tmpl=spheres(b);
        const Q4 q=boatdev::sweptRotation(x.scene,b,tmpl,next,x.sim.stepNumber(),[this,&b](const StaticObject& o){return skip(b,o);});
        b.rotation=q;boatdev::orientSpheres(b,tmpl,q);
        if(ext_.host().setPose)ext_.host().setPose(b.guid,b.cur,q);
    }
    void attached(Body& b){if(boatdev::boatType(b.type))boatdev::orientSpheres(b,spheres(b),boatdev::qnormalize(b.rotation));}
};
void BoatCtl::attach(Body& b){c.resetInput();m.attached(b);}
void BoatCtl::step(StepContext& x,Body& b){
    c.active=active;Q4 next{};
    // [round 7] modern server: the SAILING FRAME law (boat_physics.hpp sailStep) - flat water, yaw only, the original inputs and
    // limits, 1.5 x throttle acceleration, rudder from a standstill; the wave is drawn by NativePhysics::oceanPresentation and
    // never reaches this body. Normal server: the original boatStep (force + water-state machine), unchanged.
    const bool modern=ocean::modern();
    const bool turned=modern?boatdev::sailStep(c,b,x.sim.settings().gravity,x.dt,next):boatdev::boatStep(c,b,x.sim.settings().gravity,x.dt,next);
    if(modern&&(oceanTrace_<=0.0||x.now-oceanTrace_>=0.5)){oceanTrace_=x.now;const auto p=fvec(b.cur);
        logInfo("Physics","ocean hull "+std::to_string(b.guid)+" t="+std::to_string(x.now)+" y="+std::to_string(p[1])+" wd="+std::to_string(b.waterDistance)+" v="+std::to_string(length(b.vel))+" fwd="+std::to_string(c.forward)+" back="+std::to_string(c.backward)+" state="+std::to_string(b.waterState));}
    if(turned)m.rotate(x,b,next);   // inactive: dynamics +0x44 = current rotation, the sweep is a no-op [I equivalent]
}
// 013370e0 [G; the -1 returns, offsets and the wake test D].
int32_t BoatModule::request(const Record& r,uint64_t& createdGuid,bool&){
    const auto k=px::P516_fea::from(r);const uint32_t mask=static_cast<uint32_t>(k.fYh);
    uint64_t guid=k.bT;
    if(mask&1){
        if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);                             // AssignGUID (0120b1c0 vtbl+4)
        createdGuid=guid;                                                                         // manager +0x28, written before the create
        auto ctl=std::make_shared<BoatCtl>(*this,ext_.dt());                                    // 01262710: +0x30 = (float) step
        auto& c=ctl->c;
        if(mask&0x800)c.forwardDirection=vec(k.qk,c.forwardDirection);                         // ForwardDirection          +0x3c
        if(mask&0x80)c.yawTurnRate=k.amF;                                                      // YawTurnRate               +0x4c
        if(mask&0x100)c.maxAcceleration=k.fVG;                                                 // MaxAcceleration           +0x50
        if(mask&0x200)c.maxForwardVelocity=k.fYi;                                              // MaxForwardVelocity        +0x54
        if(mask&0x400)c.maxBackwardVelocity=k.fYj;                                             // MaxBackwardVelocity       +0x58
        if(mask&0x1000)c.maxDistFromSurface=k.fYk;                                             // MaxDistFromSurface        +0x5c
        if(mask&0x2000)c.turnAccelerationRate=k.fVI;                                           // TurnAccelerationRate      +0x60
        if(mask&0x4000)c.turnDecelerationRate=k.fYl;                                           // TurnDecelerationRate      +0x64
        if(mask&0x8000)c.zeroVelocityTurnFraction=k.fVK;                                       // ZeroVelocityTurnFraction  +0x68
        if(mask&0x10000)c.minObjectCollisionRadius=k.fYm;                                      // MinObjectCollisionRadius  +0x6c (create only)
        ctl->active=false;c.active=false;                                                        // +0x08 = 0, object -1 (not attached)
        if(!ext_.create(kBoat,guid,ctl)){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to create BoatPhysicsController (GUID in use)");return -1;}
        return 0;                                                                                 // create does not fall into the update path
    }
    Entry* e=ext_.find(kBoat,guid);
    if(mask&2){
        if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to find BoatPhysicsController to be deleted");return -1;}
        if(e->attached)driven_.erase(e->object);
        ext_.erase(guid);return 0;                                                                // 0126bdc0 + GUID release
    }
    if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to find BoatPhysicsController");return -1;}
    auto& ctl=static_cast<BoatCtl&>(*e->ctrl);auto& c=ctl.c;bool input=false;
    if(mask&4){ctl.active=k.Active;c.active=k.Active;}                                         // Active                    +0x08
    if(mask&8){c.forward=k.elI;input=k.elI;}                                                   // Forward                   +0x48
    if(mask&0x10){c.backward=k.elJ;input|=k.elJ;}                                              // Backward                  +0x49
    if(mask&0x20){c.left=k.elL;input|=k.elL;}                                                  // Left                      +0x4a
    if(mask&0x40){c.right=k.elK;input|=k.elK;}                                                 // Right                     +0x4b
    if(mask&0x800)c.forwardDirection=vec(k.qk,c.forwardDirection);
    if(mask&0x80)c.yawTurnRate=k.amF;
    if(mask&0x100)c.maxAcceleration=k.fVG;
    if(mask&0x200)c.maxForwardVelocity=k.fYi;
    if(mask&0x400)c.maxBackwardVelocity=k.fYj;
    if(mask&0x1000)c.maxDistFromSurface=k.fYk;
    if(mask&0x2000)c.turnAccelerationRate=k.fVI;
    if(mask&0x4000)c.turnDecelerationRate=k.fYl;
    if(mask&0x8000)c.zeroVelocityTurnFraction=k.fVK;                                           // (0x10000 is ignored on update)
    if(input)ext_.wake(*e);                                                                       // a true direction value wakes the attached object
    return 0;
}
}
std::unique_ptr<Module> makeBoatModule(Extensions& ext){return std::make_unique<BoatModule>(ext);}
}
