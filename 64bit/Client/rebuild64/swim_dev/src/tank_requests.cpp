// Tank controller (request 0x270, Java hxj 3344, sender kwb, owned by fth = the land vehicle / warhulk object
// controller, resource type 93) as a physext module. Dispatcher 013327c0: jump table index 10 -> 0133297d ->
// handler 01338ec0 [D]. Physics: tank_physics.hpp. Field names: XML serializer 01007a80 [G]; mask -> controller
// offsets: handler 01338ec0 [D].
#include "physics_ext.hpp"
#include "tank_physics.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::mw::physext {
std::unique_ptr<Module> makeTankModule(Extensions& ext);
using namespace df64::phys;
namespace {
constexpr uint16_t kTank=0x270;
struct TankCtl final : Controller {
    tankdev::TankController c;
    const char* name()const override{return "tank";}
    void attach(Body&)override{c.active=true;c.attachReset();}                                  // 012e0b80
    void step(StepContext& x,Body& b)override{                                                  // 012e0820
        c.active=active;
        if(const auto q=tankdev::tankStep(c,b,x.scene,x.sim.settings().gravity,x.now))
            if(x.ext.host().setPose)x.ext.host().setPose(b.guid,b.cur,*q);                     // 012e17a0 writes the engine rotation
    }
    void post(StepContext& x,Body& b)override{                                                  // 012e09a0: snap 0.25 down while touching
        if(!b.contacts.empty())x.sim.stickAlong(b,neg(kUp),0.25f);                             // [I] platform list (dyn +0xcc) empty in this port
    }
    void frameReset()override{c.resetInput();}                                                  // 012e0a40
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{tankdev::tankRest(c,b,stable,r);return true;}   // 012e0bd0
    std::optional<Q4> frame(Body& b,double now)override{c.active=active;return tankdev::tankFrame(c,b,now);}   // 012e0a60 (vtbl+8)
};
class TankModule final : public Module {
    Extensions& ext_;
public:
    explicit TankModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{return id==kTank;}
    // 01338ec0 [D].
    int32_t request(const Record& r,uint64_t& createdGuid,bool&)override{
        const auto k=px::P624_hxj::from(r);const uint32_t mask=static_cast<uint32_t>(k.iEG);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);                       // AssignGUID
            createdGuid=guid;                                                                   // manager +0x28 (written before the create)
            auto ctl=std::make_shared<TankCtl>();
            ctl->c.dt=ext_.dt();                                                                // 01262830: simulation step -> +0x30
            ctl->active=false;ctl->c.active=false;                                              // +0x08 = 0, object GUID -1
            if(!ext_.create(kTank,guid,ctl)){Unimplemented::get().report("physics controller",r.id,r.name(),"SFPhysicsTankControllerRequest: Unable to create controller (GUID in use)");return -1;}
            // falls into the delete / update path with the new GUID (01339025)
        }
        // [I] the original looks the GUID up in the manager's controller map (+0x1e4) without a type check.
        Entry* e=ext_.find(kTank,guid);
        if(mask&2){
            if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"SFPhysicsTankControllerRequest: Unable to find controller to be deleted");return -1;}
            ext_.erase(guid);return 0;                                                          // 0126bdc0 + GUID release
        }
        if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"SFPhysicsTankControllerRequest: Unable to find controller");return -1;}
        auto& ctl=static_cast<TankCtl&>(*e->ctrl);auto& c=ctl.c;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}                                     // Active                           +0x08
        if(mask&0x100)c.yawOrientation=k.elM;                                                  // YawOrientation                   +0x100
        if(mask&8)c.forward=k.elI;                                                             // Forward                          +0xfc
        if(mask&0x10)c.backward=k.elJ;                                                         // Backward                         +0xfd
        if(mask&0x20)c.right=k.elK;                                                            // Right                            +0xfe
        if(mask&0x40)c.left=k.elL;                                                             // Left                             +0xff
        if(mask&0x80)c.turnRadius=k.dqr;                                                       // TurnRadius                       +0x104
        if(mask&0x200)c.accelerationRate=k.iEH;                                                // AccelerationRate                 +0x108
        if(mask&0x400)c.decelerationRate=k.iEI;                                                // DecelerationRate                 +0x10c
        if(mask&0x800)c.rollToRestDecelerationRate=k.iEJ;                                      // RollToRestDecelerationRate       +0x110
        if(mask&0x1000)c.backwardSpeedMultiplier=k.iEK;                                        // BackwardSpeedMultiplier          +0x114
        if(mask&0x2000)c.velocityMultiplierThresholdAngle=k.iEL;                               // VelocityMultiplierThresholdAngle +0x118
        if(mask&0x4000)c.velocityMultiplierBoostFactor=k.iEM;                                  // VelocityMultiplierBoostFactor    +0x11c
        if(mask&0x8000)c.maxPitchRockAngle=k.iEN;                                              // MaxPitchRockAngle                +0x120
        if(mask&0x10000)c.maxRollRockAngle=k.iEO;                                              // MaxRollRockAngle                 +0x124
        if(mask&0x20000)c.minObjectCollisionRadius=k.fYm;                                      // MinObjectCollisionRadius         +0x128
        if(mask&0x40000)c.turnAccelerationRate=k.fVI;                                          // TurnAccelerationRate             +0x12c
        if(mask&0x80000)c.turnDecelerationRate=k.fYl;                                          // TurnDecelerationRate             +0x130
        if(mask&0x78)ext_.wake(*e);                  // any Forward/Backward/Right/Left MASK bit wakes the attached object
        return 0;
    }
};
}
std::unique_ptr<Module> makeTankModule(Extensions& ext){return std::make_unique<TankModule>(ext);}
}
