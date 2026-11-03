#pragma once
// Physics extension layer of the x64 SFMiddleWare (swim_dev): the SFPhysicsController subclasses and the request /
// sensor ids that native/middleware/mw_physics.cpp (NativePhysics) does not implement. One object (`Extensions`) is
// owned by NativePhysics (integration: swim_dev/INTEGRATION.md); it installs the Simulation hooks added to
// native/physics_sim.hpp by swim_dev/tools/integrate.ps1 and routes them to the controller attached to each body.
//
// Modules (one per request family) register in Extensions' constructor (physics_ext.cpp):
//   water_requests.cpp swim 0x202 / ladder 0x224, mount_requests.cpp horse 0x1a1 / hover 0x203, mountswim_requests.cpp
//   0x23d, tank_requests.cpp 0x270, boat_requests.cpp 0x204 + boat water query, platform_requests.cpp (no ids: dynamic
//   pairs, platform carry, ladder facing), misc_requests.cpp (remaining physics-manager ids), sensor_requests.cpp
//   (remaining sensor-manager ids). See SWIM_IMPL.md section 1.
// Evidence and coverage: swim_dev/SWIM_IMPL.md. Tags: [D] disassembly, [G] Ghidra only, [J] Java, [I] inference.
#include "swim_physics.hpp"
#include "proxy_runtime.hpp"
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <optional>
#include <unordered_map>
#include <vector>
namespace df64::mw::physext {
namespace ph=df64::phys;
// NativePhysics services.
struct Host {
    std::function<uint64_t(uint64_t)> newGuid;                       // GUID service stand-in (0120b1c0), as for 0x17e
    std::function<void(uint64_t,const ph::Fix3&,const ph::Q4&)> setPose;   // engine object pose write (012e5780 + rotation)
    std::function<void(RecordPtr)> post;                             // a response / receipt to Java (NativePhysics responses_)
    std::function<ph::Body*(uint64_t)> body;                         // NativePhysics::ensureBody (dynamics object on demand)
    ph::swimdev::RiverUv riverUv;                                    // optional river triangle UVs (flow direction)
    std::function<uint64_t(uint64_t)> attachedParent;               // [modern ocean round 4] visual attachment parent (0 = none)
    std::function<bool(uint64_t)> isShipObject;                      // [modern ocean round 4] the object's definition is a boat
};
class Extensions;
// Arguments of one controller call inside a simulation step (param_2 / param_3 of the original vtbl calls).
struct StepContext {
    Extensions& ext;ph::Simulation& sim;const ph::StaticScene& scene;
    float dt;          // simulation step (+0x20, 0.04)
    double now;        // simulated time of the step (game time used by the jump timers) [I]
    ph::swimdev::WaterInfo& water;   // dynamics +0x70 surface normal / +0x7c flow of this body
};
// One SFPhysicsController subclass instance (vtable slots as in the original, see SWIM_IMPL.md 2.1).
struct Controller {
    virtual ~Controller()=default;
    bool active=false;                                               // +0x08 Active
    virtual const char* name()const=0;
    virtual void attach(ph::Body&){}                                 // vtbl+0x14, after Active = 1 and the object GUID (012e8750)
    virtual void step(StepContext&,ph::Body&)=0;                     // vtbl+0x20: force, integrate (0136a120), clear the force
    virtual void post(StepContext&,ph::Body&){}                      // vtbl+0x24 after the collision
    virtual void frameReset(){}                                      // vtbl+0x28 after a frame with steps (0133bb20)
    // vtbl+0x2c (Stable, Rest) of a body that did not move; false = keep the Simulation default.
    virtual bool rest(const StepContext&,const ph::Body&,bool& stable,bool& rest){(void)stable;(void)rest;return false;}
    // vtbl+0x08 once per engine frame (alignment); a value = new engine rotation of the object.
    virtual std::optional<ph::Q4> frame(ph::Body&,double now){(void)now;return std::nullopt;}
};
// Registry entry. .object/.attached are the fields visual_dev's AttachmentPhysicsState::change() toggles
// (same shape as NativePhysics::OtherController).
struct Entry {uint16_t kind=0;uint64_t guid=0,object=0;bool attached=false,stepped=false;std::shared_ptr<Controller> ctrl;};
// A family of request ids (physics manager 013327c0 or sensor manager 0130b960).
struct Module {
    virtual ~Module()=default;
    virtual bool handles(uint16_t id)const=0;
    // Returns the handler result. For physics-manager ids NativePhysics posts the 0xce receipt with ckF = createdGuid;
    // a module that posts its own receipt (sensor family 0xd0, 0130b860) sets ownReceipt.
    virtual int32_t request(const Record& r,uint64_t& createdGuid,bool& ownReceipt)=0;
    virtual void stepBegin(){}                                       // start of a simulation step (0133d9e0), before the bodies
    virtual void stepEnd(){}                                         // after Stable/Rest (sensor point 0133fa80)
    virtual void frame(double totalTime){(void)totalTime;}           // once per engine frame after Simulation::run
    virtual void bodyRemoved(uint64_t body){(void)body;}             // 0x7e retire / remove
};
class Extensions {
public:
    Extensions(ph::Simulation& sim,const ph::StaticScene& scene,Host host);
    ~Extensions();
    Extensions(const Extensions&)=delete;Extensions& operator=(const Extensions&)=delete;
    // ---- NativePhysics interface (INTEGRATION.md)
    bool handles(uint16_t id)const;
    int32_t request(const Record& r,uint64_t& createdGuid,bool& ownReceipt);
    bool owns(uint64_t controller)const{return entries_.count(controller)!=0;}
    // 0x88 mask 8 with one of these controllers (012e85d0 / 012e8750). The caller detached the walk/stream controller.
    bool attach(uint64_t controller,ph::Body& body);
    // Any other attach, 0x88 mask 0x10 (012e8df0): the body is no longer driven by an extension controller.
    void detachBody(uint64_t body);
    void bodyRemoved(uint64_t body);                                 // 0x7e retire / remove
    void frame(double totalTime);                                    // once per engine frame after Simulation::run
    std::map<uint64_t,Entry>& controllers(){return entries_;}
    // ---- module API
    ph::Simulation& sim(){return sim_;}
    const ph::StaticScene& scene()const{return scene_;}
    Host& host(){return host_;}
    // Creates a controller entry; nullptr when the GUID is in use.
    Entry* create(uint16_t kind,uint64_t guid,std::shared_ptr<Controller> c);
    Entry* find(uint16_t kind,uint64_t guid);
    bool erase(uint64_t guid);
    void wake(const Entry& e);                                       // 0133bd00(0) of the attached object
    Entry* driving(uint64_t body);
    const Entry* driving(uint64_t body)const;
    ph::swimdev::WaterInfo& water(uint64_t body){return water_[body];}
    double stepTime()const{return static_cast<double>(sim_.stepNumber())*sim_.settings().step;}
    float dt()const{return static_cast<float>(sim_.settings().step);}
    // Water query of the body types that do not use 012e67c0 (boats 0x400/0x8000 -> 012e6140). Set by the boat module.
    std::function<bool(ph::Body&,ph::swimdev::WaterInfo&)> boatWaterQuery;
    // Unrotated StaticScheme spheres of a body whose Body::spheres a module keeps oriented (boats, 0133d640); nullptr
    // = Body::spheres are local. Set by the boat module, read by the platform module (other bodies as obstacles).
    std::function<const std::vector<ph::Sphere>*(const ph::Body&)> unrotatedSpheres;
    // SFCollisionDetector (world +0x15c) +4: when set, the pair filter 013d9160 lets every dynamic type block (characters,
    // mounts, small boats, wildlife, monsters). 0 at construction (012e4890 [D]); PhysicsSystemModifyRequest 0x8b mask 8
    // DoDynamicVsDynamicCollision writes it (01333520 [D]; the client sends 1); 013dffc0 saves / sets 1 / restores it.
    bool includeDynamics=false;
    // Attachment chain test (visual relations, Host::attachedParent): true when one body hangs below the other (rider and
    // mount, captain and hull). Such pairs never block each other [I: the original keeps attached children out of the
    // parent's pairs, COOB +0x20/+0x38, not traced]; without it a mount would be blocked by its own rider.
    bool related(uint64_t a,uint64_t b)const{
        if(a==b)return true;if(!host_.attachedParent)return false;
        for(uint64_t g=a,n=0;g && n<16;++n){g=host_.attachedParent(g);if(g==b)return true;}
        for(uint64_t g=b,n=0;g && n<16;++n){g=host_.attachedParent(g);if(g==a)return true;}
        return false;
    }
    // World spheres (centre, radius) of a body as a collision object at its current pose: the StaticScheme spheres (the
    // unrotated template for boats) turned by its rotation, as the platform module offers them to the sweep.
    std::vector<ph::Sphere> worldSpheres(const ph::Body& b)const{
        const std::vector<ph::Sphere>* local=unrotatedSpheres?unrotatedSpheres(b):nullptr;const auto& s=local?*local:b.spheres;
        std::vector<ph::Sphere> out;out.reserve(s.size());const ph::V3 p=ph::fvec(b.cur);
        for(const auto& x:s)out.push_back({ph::add(p,ph::rotate(b.rotation,x.c)),x.r});
        return out;
    }
    template<class M> M* module(){for(auto& m:modules_)if(auto* p=dynamic_cast<M*>(m.get()))return p;return nullptr;}
    const ph::swimdev::WaterQueryStats& waterStats()const{return waterStats_;}
private:
    ph::Simulation& sim_;const ph::StaticScene& scene_;Host host_;
    std::vector<std::unique_ptr<Module>> modules_;
    std::map<uint64_t,Entry> entries_;
    std::unordered_map<uint64_t,ph::swimdev::WaterInfo> water_;
    ph::swimdev::WaterQueryStats waterStats_;bool flowReported_=false;
    StepContext context(ph::Body& b){return StepContext{*this,sim_,scene_,dt(),stepTime(),water_[b.guid]};}
    void step(ph::Body& b);
    void post(ph::Body& b);
    bool rest(const ph::Body& b,bool& stable,bool& rest);
    void query(ph::Body& b);
    void oceanAdjust(ph::Body& b);   // modern ocean: a swimmer's flat query becomes the wave surface (physics_ext.cpp); hulls keep the flat query
public:
    bool aboardShip(uint64_t body)const;        // [round 4] modern: the body is attached to a boat-controlled / boat-defined object
    const std::map<uint64_t,Entry>& entriesView()const{return entries_;}
private:
    void frameReset();
};
// Module factories (one translation unit each; SWIM_IMPL.md section 1).
std::unique_ptr<Module> makeWaterModule(Extensions& ext);       // 0x202 swim, 0x224 ladder
std::unique_ptr<Module> makeMountModule(Extensions& ext);       // 0x1a1 horse, 0x203 hover
std::unique_ptr<Module> makeMountSwimModule(Extensions& ext);   // 0x23d mount swim
std::unique_ptr<Module> makeTankModule(Extensions& ext);        // 0x270 tank (warhulks)
std::unique_ptr<Module> makeBoatModule(Extensions& ext);        // 0x204 boat, boat water query 012e6140, 013d48b0, 0133d640
std::unique_ptr<Module> makePlatformModule(Extensions& ext);    // dynamic pairs 013d9160, platform carry 0133e1a0, ladder facing
std::unique_ptr<Module> makeMiscModule(Extensions& ext);        // 0x87 0x8b 0x221 0x230 0x23e 0x294 0x2f9 0x313 0x37c 0x43e 0x4d3 0x578 0x59e
std::unique_ptr<Module> makeSensorModule(Extensions& ext);      // sensor manager ids not handled elsewhere
}
