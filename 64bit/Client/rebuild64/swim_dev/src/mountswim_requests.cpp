// Mount swim controller (request 0x23d, Java aeb 3342, sender biv = SFMountSwimObjectController) as a physext module.
// Dispatcher 013327c0: jump table index 8 -> 0133295c -> handler 01338740 [D]. Physics: mountswim_physics.hpp.
// Field names: XML serializer 00ffc150 [G]; mask -> controller offsets: handler 01338740 [D].
#include "physics_ext.hpp"
#include "mountswim_physics.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::mw::physext {
std::unique_ptr<Module> makeMountSwimModule(Extensions& ext);
using namespace df64::phys;
namespace {
constexpr uint16_t kMountSwim=0x23d;
V3 vec(const std::optional<Vec3>& v,const V3& fallback){return v?V3{v->x,v->y,v->z}:fallback;}
struct MountSwimCtl final : Controller {
    mountswimdev::MountSwimController c;
    const char* name()const override{return "mountswim";}
    void attach(Body&)override{c.active=true;c.attachReset();}                                  // 012df820
    void step(StepContext& x,Body& b)override{                                                  // 012df690
        c.active=active;
        if(const auto q=mountswimdev::mountSwimStep(c,b,x.water,x.dt,x.now))
            if(x.ext.host().setPose)x.ext.host().setPose(b.guid,b.cur,*q);                     // engine object rotation (+0xc -> +4), dirty +0x68/+0x69
    }
    void frameReset()override{c.resetInput();}                                                  // 012df7b0
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{mountswimdev::mountSwimRest(c,b,stable,r);return true;}   // 012df840
    std::optional<Q4> frame(Body& b,double now)override{                                        // 012df7e0 (vtbl+8)
        c.active=active;if(!c.active)return std::nullopt;
        return mountswimdev::mountSwimTurn(c,b.rotation,now);
    }
};
class MountSwimModule final : public Module {
    Extensions& ext_;
public:
    explicit MountSwimModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{return id==kMountSwim;}
    // 01338740 [D].
    int32_t request(const Record& r,uint64_t& createdGuid,bool&)override{
        const auto k=px::P573_aeb::from(r);const uint32_t mask=static_cast<uint32_t>(k.amD);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);                       // AssignGUID (0120b1c0 vtbl+4)
            createdGuid=guid;                                                                   // manager +0x28 (written before the create)
            auto ctl=std::make_shared<MountSwimCtl>();
            if(mask&0x80000)ctl->c.forwardDirection=vec(k.qk,ctl->c.forwardDirection);
            ctl->active=false;ctl->c.active=false;                                              // +0x08 = 0, object GUID -1
            if(!ext_.create(kMountSwim,guid,ctl)){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to create MountSwimPhysicsController (GUID in use)");return -1;}
            // falls into the delete / update path with the new GUID (013388c1)
        }
        // [I] the original looks the GUID up in the manager's controller map (+0x1e4) without a type check.
        Entry* e=ext_.find(kMountSwim,guid);
        if(mask&2){
            if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to find MountSwimPhysicsController to be deleted");return -1;}
            ext_.erase(guid);return 0;                                                          // 0126bdc0 + GUID release
        }
        if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to find SwimPhysicsController (sic, 0x23d update)");return -1;}
        auto& ctl=static_cast<MountSwimCtl&>(*e->ctrl);auto& c=ctl.c;bool input=false;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}                                     // Active                     +0x08
        if(mask&8)c.orientation=vec(k.Orientation,c.orientation);                              // Orientation                +0x78
        if(mask&0x10){c.forward=k.pW;input|=k.pW;}                                             // SwimForward                +0x84
        if(mask&0x20){c.backward=k.pX;input|=k.pX;}                                            // SwimBackward               +0x85
        if(mask&0x40){c.left=k.pY;input|=k.pY;}                                                // SwimLeft                   +0x86
        if(mask&0x80){c.right=k.pZ;input|=k.pZ;}                                               // SwimRight                  +0x87
        if(mask&0x100){c.jump=k.amE;input|=k.amE;}                                             // Jump                       +0x88
        if(mask&0x200)c.jumpAngle=k.qc;                                                        // JumpAngle                  +0x8c
        if(mask&0x400)c.jumpVelocity=k.qd;                                                     // JumpVelocity               +0x90
        if(mask&0x800)c.minTimeBetweenJumps=k.qe;                                              // MinTimeBetweenJumps        +0x94
        if(mask&0x1000)c.minTimeOnSurfaceBeforeJump=k.qf;                                      // MinTimeOnSurfaceBeforeJump +0x98
        if(mask&0x2000)c.minWaterDriftingSpeed=k.qi;                                           // MinWaterDriftingSpeed      +0x9c
        if(mask&0x4000)c.maxWaterDriftingSpeed=k.qj;                                           // MaxWaterDriftingSpeed      +0xa0
        if(mask&0x8000)c.yawTurnRate=k.amF;                                                    // YawTurnRate                +0xa4
        if(mask&0x10000)c.setMaxRise(k.qg);                                                    // MaxRiseAcceleration        +0xa8, +0x58
        if(mask&0x20000)c.setMaxSwim(k.qh);                                                    // MaxSwimAcceleration        +0xac, +0x68
        if(mask&0x40000)c.maxSwimVelocity=k.amG;                                               // MaxSwimVelocity            +0xb0
        if(mask&0x80000)c.forwardDirection=vec(k.qk,c.forwardDirection);                       // ForwardDirection           +0xb4
        if(input)ext_.wake(*e);                      // a true direction/Jump VALUE wakes the attached object (0133bd00(0))
        return 0;
    }
};
}
std::unique_ptr<Module> makeMountSwimModule(Extensions& ext){return std::make_unique<MountSwimModule>(ext);}
}
