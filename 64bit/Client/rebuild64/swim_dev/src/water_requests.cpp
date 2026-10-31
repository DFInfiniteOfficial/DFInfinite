// Swim (0x202, Java kf) and climb-ladder (0x224, Java kel) controllers as physext modules (swim_dev).
// Handlers: swim 01336810 [G+D returns], ladder 013375b0 [G+D returns]. Physics: swim_physics.hpp.
// Evidence: SWIM_IMPL.md 2.2-2.6.
#include "physics_ext.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::mw::physext {
using namespace df64::phys;
namespace {
constexpr uint16_t kSwim=0x202,kLadder=0x224;
V3 vec(const std::optional<Vec3>& v,const V3& fallback){return v?V3{v->x,v->y,v->z}:fallback;}
struct SwimCtl final : Controller {
    swimdev::SwimController c;
    const char* name()const override{return "swim";}
    void attach(Body&)override{c.active=true;c.resetInput();}                       // 012dd470 -> vtbl+0x28
    void step(StepContext& x,Body& b)override{c.active=active;swimdev::swimStep(c,b,x.water,x.dt,x.now);}   // 012dc7f0
    void frameReset()override{c.resetInput();}                                     // 012dc900
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{swimdev::swimRest(c,b,stable,r);return true;}   // 012df840
};
struct LadderCtl final : Controller {
    swimdev::LadderController c;
    const char* name()const override{return "ladder";}
    void attach(Body&)override{c.active=true;c.resetInput();c.exit=false;c.targetPitch=0.0f;c.pitch=0.0f;c.lastAlign=0.0;}   // 012dee80
    void step(StepContext& x,Body& b)override{c.active=active;swimdev::ladderStep(c,b,x.sim.settings().gravity,x.dt);}   // 012de6f0
    void post(StepContext& x,Body& b)override{   // 012deb50 [D]: snap towards the ladder within Min/MaxClimbAngle ([I] platform list +0xcc empty)
        if(!c.exit){
            V3 n{};
            if(!b.contacts.empty() && swimdev::ladderNormal(b,n)){
                const float a=acosClamped(dot(kUp,n));
                if(!(a<c.minClimbAngle) && !(c.maxClimbAngle<a))x.sim.stickAlong(b,neg(n),c.snapToLadderSurfaceDistance);
            }
        }
        c.exit=false;
    }
    void frameReset()override{c.resetInput();}                                     // 012dec40
    bool rest(const StepContext&,const Body& b,bool& stable,bool& r)override{swimdev::ladderRest(b,stable,r);return true;}   // 012deeb0
    std::optional<Q4> frame(Body& b,double now)override{c.active=active;return swimdev::ladderAlign(c,b,now);}   // 012dec50 (vtbl+8)
};
class WaterModule final : public Module {
    Extensions& ext_;
public:
    explicit WaterModule(Extensions& ext):ext_(ext){}
    bool handles(uint16_t id)const override{return id==kSwim || id==kLadder;}
    int32_t request(const Record& r,uint64_t& createdGuid,bool&)override{return r.id==kSwim?swim(r,createdGuid):ladder(r,createdGuid);}
private:
    // 01336810 [G; the -1 failure returns D].
    int32_t swim(const Record& r,uint64_t& createdGuid){
        const auto k=px::P514_kf::from(r);const uint32_t mask=static_cast<uint32_t>(k.pV);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);
            auto ctl=std::make_shared<SwimCtl>();
            if(mask&0x4000)ctl->c.forwardDirection=vec(k.qk,ctl->c.forwardDirection);   // ForwardDirection: create only
            if(!ext_.create(kSwim,guid,ctl)){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to create SwimPhysicsController (GUID in use)");return -1;}
            createdGuid=guid;   // falls into the update path with the new GUID (0133699a)
        }
        Entry* e=ext_.find(kSwim,guid);
        if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),(mask&2)?"Unable to find SwimPhysicsController to be deleted":"Unable to find SwimPhysicsController");return -1;}
        if(mask&2){ext_.erase(guid);return 0;}   // 0126bdc0 + GUID release
        auto& ctl=static_cast<SwimCtl&>(*e->ctrl);auto& c=ctl.c;bool input=false;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}
        if(mask&8){c.forward=k.pW;input|=k.pW;}       // SwimForward  +0x60
        if(mask&0x10){c.backward=k.pX;input|=k.pX;}   // SwimBackward +0x61
        if(mask&0x20){c.left=k.pY;input|=k.pY;}       // SwimLeft     +0x62
        if(mask&0x40){c.right=k.pZ;input|=k.pZ;}      // SwimRight    +0x63
        if(mask&0x80){c.down=k.qa;input|=k.qa;}       // SwimDown     +0x64
        if(mask&0x100){c.up=k.qb;input|=k.qb;}        // SwimUp       +0x65
        if(mask&0x200)c.jumpAngle=k.qc;
        if(mask&0x400)c.jumpVelocity=k.qd;
        if(mask&0x800)c.minTimeBetweenJumps=k.qe;
        if(mask&0x8000)c.minTimeOnSurfaceBeforeJump=k.qf;
        if(mask&0x1000)c.setMaxRise(k.qg);
        if(mask&0x2000)c.setMaxSwim(k.qh);
        if(mask&0x10000)c.minWaterDriftingSpeed=k.qi;
        if(mask&0x20000)c.maxWaterDriftingSpeed=k.qj;
        if(input)ext_.wake(*e);                      // a pressed direction wakes the object (values, not mask bits)
        return 0;
    }
    // 013375b0 [G; the -1 failure returns D].
    int32_t ladder(const Record& r,uint64_t& createdGuid){
        const auto k=px::P548_kel::from(r);const uint32_t mask=static_cast<uint32_t>(k.knm);
        uint64_t guid=k.bT;
        if(mask&1){
            if(k.V && ext_.host().newGuid)guid=ext_.host().newGuid(guid);
            auto ctl=std::make_shared<LadderCtl>();
            if(mask&0x200)ctl->c.forwardDir=vec(k.kny,ctl->c.forwardDir);
            if(!ext_.create(kLadder,guid,ctl)){Unimplemented::get().report("physics controller",r.id,r.name(),"Unable to create ClimbladderPhysicsController (GUID in use)");return -1;}
            createdGuid=guid;return 0;                // create applies ForwardDir only
        }
        Entry* e=ext_.find(kLadder,guid);
        if(!e){Unimplemented::get().report("physics controller",r.id,r.name(),(mask&2)?"Unable to find ClimbLadderPhysicsController to be deleted":"Unable to find ClimbLadderPhysicsController");return -1;}
        if(mask&2){ext_.erase(guid);return 0;}
        auto& ctl=static_cast<LadderCtl&>(*e->ctrl);auto& c=ctl.c;
        if(mask&4){ctl.active=k.Active;c.active=k.Active;}
        if(mask&0x20)c.down=k.kno;                    // MoveDown  +0x31
        if(mask&0x10)c.up=k.knn;                      // MoveUp    +0x30
        if(mask&0x40)c.left=k.knp;                    // MoveLeft  +0x32
        if(mask&0x80)c.right=k.knq;                   // MoveRight +0x33
        if(mask&0x100)c.exit=k.knr;                   // MoveExit  +0x34
        if(mask&0x200)c.forwardDir=vec(k.kny,c.forwardDir);
        if(mask&0x400)c.exitLadderAcceleration=k.kns;
        if(mask&0x800)c.snapToLadderSurfaceDistance=k.knt;
        if(mask&0x1000)c.alignObjectWithContact=k.knu;
        if(mask&0x2000)c.minClimbAngle=k.knv;
        if(mask&0x4000)c.maxClimbAngle=k.knw;
        if(mask&0x8000)c.forwardVsSidewaysSpeedFraction=k.knx;
        if(mask&0x1f0)ext_.wake(*e);                  // any Move* bit present (mask bits, not values)
        return 0;
    }
};
}
std::unique_ptr<Module> makeWaterModule(Extensions& ext){return std::make_unique<WaterModule>(ext);}
}
