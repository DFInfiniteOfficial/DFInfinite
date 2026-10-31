// Mount controllers as a physext module (swim_dev): horse 0x1a1 (Java dba 3334, sender cja) and hover 0x203 (Java eyf
// 3336, never created by Java: the Java factory cgb even maps 3336 to `new dba()`). Dispatcher 013327c0 [D]:
// 0x1a1 -> 01333e40, 0x203 -> 01336ca0 (0x23d -> 01338740 is SFMountSwim, another module).
// Handlers: horse 01333e40 [D], hover 01336ca0 [D]. Physics: mount_physics.hpp. Evidence: swim_dev/evidence/*.asm.
#include "physics_ext.hpp"
#include "mount_physics.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::mw::physext {
std::unique_ptr<Module> makeMountModule(Extensions& ext);
using namespace df64::phys;
namespace {
constexpr uint16_t kHorse=0x1a1,kHover=0x203;
// The original writes the engine object's rotation (+0x04, dirty flags +0x68/+0x69) inside the step; the port's
// Simulation re-reads the engine pose every step, so the new rotation is pushed through the host.
void writeRotation(StepContext& x,const Body& b){if(x.ext.host().setPose)x.ext.host().setPose(b.guid,b.cur,b.rotation);}
struct HorseCtl final : Controller {
    mountdev::HorseController c;
    const char* name()const override{return "horse";}
    void attach(Body&)override{c.active=true;c.attach();}                          // 012d8940 (vtbl+0x14)
    void step(StepContext& x,Body& b)override{                                     // 012d8570 (vtbl+0x20)
        c.active=active;c.dt=x.dt;
        if(mountdev::horseStep(c,b,x.sim.settings().gravity,x.now))writeRotation(x,b);
    }
    void post(StepContext& x,Body& b)override{                                     // 012d87e0 [D] (vtbl+0x24, no Active test)
        // [I] the dynamics platform list (+0xcc, 0x24-byte entries) must be empty: the port has no platform carry.
        if(!c.jump && !b.contacts.empty())(void)x.sim.stickAlong(b,neg(kUp),0.25f);
        c.jump=false;
    }
    void frameReset()override{c.resetInput();}                                     // 012d88a0 (vtbl+0x28)
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{mountdev::horseRest(c,b,stable,r);return true;}   // 012d8980
    std::optional<Q4> frame(Body& b,double now)override{                           // 012d88c0 [D] (vtbl+0x08): turn + lean, pose write (012e5780)
        c.active=active;if(!c.active)return std::nullopt;
        (void)mountdev::horseTurn(c,b,now);mountdev::horseLean(c,b,now);
        return b.rotation;
    }
};
struct HoverCtl final : Controller {
    mountdev::HoverController c;
    const char* name()const override{return "hover";}
    void attach(Body&)override{c.active=true;c.lastTurn=0.0;}                     // 012ddc40 (vtbl+0x14)
    void step(StepContext& x,Body& b)override{                                     // 012dd710 -> 012dd780 (vtbl+0x30)
        c.active=active;
        if(mountdev::hoverStep(c,b,x.dt,x.now))writeRotation(x,b);
    }
    void frameReset()override{c.resetInput();}                                     // 012dd760 (vtbl+0x28)
    // 012ddc50 (vtbl+0x2c) is `ret 0xc`: Stable / Rest keep the values 0133c5b0 initialised (1, 1) [D].
    bool rest(const StepContext&,const Body&,bool& stable,bool& r)override{stable=true;r=true;return true;}
    std::optional<Q4> frame(Body& b,double now)override{                           // 012ddbe0 [D] (vtbl+0x08)
        c.active=active;if(!c.active)return std::nullopt;
        const bool turned=mountdev::hoverTurn(c,b,now);
        c.resetInput();                                                            // the per-frame call also clears the six inputs
        if(!turned)return std::nullopt;
        return b.rotation;
    }
};
class MountModule final : public Module {
    Extensions& ext_;
public:
    explicit MountModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{return id==kHorse || id==kHover;}
    int32_t request(const Record& r,uint64_t& createdGuid,bool&)override{return r.id==kHorse?horse(r,createdGuid):hover(r,createdGuid);}
private:
    void fail(const Record& r,const char* text){Unimplemented::get().report("physics controller",r.id,r.name(),text);}
    // 01333e40 [D]. Create (mask 1) goes on into delete/update with the new GUID; failures return -1 whatever jse is.
    int32_t horse(const Record& r,uint64_t& createdGuid){
        const auto k=px::P417_dba::from(r);const uint32_t mask=static_cast<uint32_t>(k.elH);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);          // AssignGUID: GUID service 0120b1c0
            if(!ext_.create(kHorse,guid,std::make_shared<HorseCtl>())){fail(r,"Unable to create HorsePhysicsController (GUID in use)");return -1;}
            createdGuid=guid;                                                      // manager +0x28 (0xce ckF)
        }
        Entry* e=ext_.find(kHorse,guid);
        if(mask&2){
            if(!e){fail(r,"Unable to find HorsePhysicsController to be deleted");return -1;}
            ext_.erase(guid);return 0;                                             // 0126bdc0 + GUID release
        }
        if(!e){fail(r,"Unable to find HorsePhysicsController");return -1;}
        auto& ctl=static_cast<HorseCtl&>(*e->ctrl);auto& c=ctl.c;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}                         // Active                  +0x08
        if(mask&0x100)c.turnRadius=k.dqr;                                          // TurnRadius              +0x44
        if(mask&0x200)c.yawOrientation=k.elM;                                      // YawOrientation          +0x40
        if(mask&0x400)c.leanAngle=k.elN;                                           // LeanAngle               +0x48
        if(mask&0x800)c.jumpHeight=k.elO;                                          // JumpHeight              +0x4c
        if(mask&0x1000)c.fallSteeringAcceleration=k.elP;                           // FallSteeringAcceleration +0x50
        if(mask&0x2000)c.fallSteeringMaxVelocity=k.elQ;                            // FallSteeringMaxVelocity +0x54
        if(mask&0x4000)c.pitchSpeedStartAttenuateAngle=k.elR;                      // PitchSpeedStartAttenuateAngle +0x58
        if(mask&0x8000)c.pitchSpeedEndAttenuation=k.elS;                           // PitchSpeedEndAttenuationFactorOfMaxSpeed +0x5c
        if(mask&0x10000)c.loosingControlVelocityFactor=k.elT;                      // LoosingControlVelocityFactorOfMaxSpeed +0x60
        if(mask&0x20000)c.timeFromZeroToMaxSpeed=k.elU;                            // TimeFromZeroToMaxSpeed  +0x64
        if(mask&0x40000)c.timeFromMaxToZeroSpeed=k.elV;                            // TimeFromMaxToZeroSpeed  +0x68
        if(mask&0x80000)c.timeToMaxTurnRate=k.elW;                                 // TimeToMaxTurnRate       +0x6c
        if(mask&0x100000)c.maxYawSlideAngle=k.elX;                                 // MaxYawSlideAngle        +0x70
        if(mask&0x200000)c.turnAttenuationFactor=k.elY;                            // TurnAttenuationFactor   +0x74
        if(mask&8)c.forward=k.elI;                                                 // Forward                 +0x78
        if(mask&0x10)c.backward=k.elJ;                                             // Backward                +0x79
        if(mask&0x20)c.right=k.elK;                                                // Right                   +0x7a
        if(mask&0x40)c.left=k.elL;                                                 // Left                    +0x7b
        if(mask&0x80)c.jump=k.amE;                                                 // Jump                    +0x7c
        if(mask&0xf8)ext_.wake(*e);                                                // a direction/Jump mask bit wakes the attached object
        return 0;
    }
    // 01336ca0 [D]. Create applies ForwardDirection only and returns 0; failures return -1.
    int32_t hover(const Record& r,uint64_t& createdGuid){
        const auto k=px::P515_eyf::from(r);const uint32_t mask=static_cast<uint32_t>(k.fIa);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);
            auto ctl=std::make_shared<HoverCtl>();
            if((mask&0x8000) && k.qk)ctl->c.forwardDirection={k.qk->x,k.qk->y,k.qk->z};   // ForwardDirection +0x3c
            if(!ext_.create(kHover,guid,ctl)){fail(r,"Unable to create HoverPhysicsController (GUID in use)");return -1;}
            createdGuid=guid;return 0;
        }
        Entry* e=ext_.find(kHover,guid);
        if(mask&2){
            if(!e){fail(r,"Unable to find HoverPhysicsController to be deleted");return -1;}
            ext_.erase(guid);return 0;
        }
        if(!e){fail(r,"Unable to find HoverPhysicsController");return -1;}
        auto& ctl=static_cast<HoverCtl&>(*e->ctrl);auto& c=ctl.c;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}                         // Active          +0x08
        if((mask&8) && k.Orientation)c.orientation={k.Orientation->x,k.Orientation->y,k.Orientation->z};   // Orientation +0x48
        if(mask&0x10)c.forward=k.fIb;                                              // HoverForward    +0x54
        if(mask&0x20)c.backward=k.fIc;                                             // HoverBackward   +0x55
        if(mask&0x40)c.left=k.fId;                                                 // HoverLeft       +0x56
        if(mask&0x80)c.right=k.fIe;                                                // HoverRight      +0x57
        if(mask&0x100)c.down=k.fIf;                                                // HoverDown       +0x58
        if(mask&0x200)c.up=k.fIg;                                                  // HoverUp         +0x59
        if(mask&0x400)c.yawTurnFromLeftRight=k.fIi;                                // YawTurnFromLeftRight +0x38
        if(mask&0x800)c.yawTurnRate=k.amF;                                         // YawTurnRate     +0x5c
        if(mask&0x1000)c.maxHoverAcceleration=k.fIj;                               // MaxHoverAcceleration +0x60
        if(mask&0x2000)c.maxHoverVelocity=k.fIk;                                   // MaxHoverVelocity +0x64
        if(mask&0x4000)c.floatDownwards=k.fIl;                                     // FloatDownwards  +0x68
        if(mask&0x3f8)ext_.wake(*e);                                               // Orientation or a Hover* bit wakes the object
        return 0;
    }
};
}
std::unique_ptr<Module> makeMountModule(Extensions& ext){return std::make_unique<MountModule>(ext);}
// Compile-only instantiation of the header entry points (never executed).
namespace mountcheck {
void instantiate(){
    Body b;mountdev::HorseController h;mountdev::HoverController v;bool s=false,rr=false;
    (void)mountdev::horseStep(h,b,V3{0.0f,-9.80665f,0.0f},1.0);mountdev::horseRest(h,b,s,rr);
    (void)mountdev::horseTurn(h,b,1.0);mountdev::horseLean(h,b,1.0);(void)mountdev::hoverStep(v,b,0.04f,1.0);
}
}
}
