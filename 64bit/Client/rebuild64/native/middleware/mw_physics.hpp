#pragma once
// Chunk C interface: native physics (SFPhysicsSystem 0127c980, 0.04 s fixed step 0133bb20/0133d9e0, dynamics objects
// 01369f30, SFWalkPhysicsController 012d7410 / request 0x17e handler 013339b0, SFPhysicsModifyObject 0x88 01332c50,
// physics-state sensor 0xa0 (Java 519 diu, handler 0130e6c0) -> response 0xd5 (Java 518 hyz, 013f6500), movement
// sensor 0x244 (Java 527 ijh, handler 0130ffc0) -> response 0x245 (Java 527 bcq, 013f62b0), sensor receipts 0xd0
// (0130b860), double-jump response 0x62f (012d7c60), global physics environment 0x57 (01318ce0)).
// Implementation: mw_physics.cpp (NativePhysics) on native/physics_sim.hpp; evidence: PLAYABLE_C_PHYSICS.md.
#include "proxy_runtime.hpp"
#include "mw_core.hpp"
#include "../camera_landing.hpp"
#include <array>
#include <memory>
#include <optional>
#include <string>
#include <vector>
namespace df64 {class WorldCollision;class WorldCollisionCatalog;class ActorCollisionShapes;}
namespace df64::mw {
namespace physics_ids {constexpr uint16_t walkController=0x17e,swimController=0x202,ladderController=0x224,modifyObject=0x88,
    physicsStateSensor=0xa0,movementSensor=0x244,environment=0x57;
// The other ids of SFPhysicsRequestManager 013327c0 [G] (not implemented: reported, failure receipt 0xce when asked).
constexpr uint16_t otherPhysicsRequests[]={0x9c,0x9d,0xa1,0x180,0x209,0x20c,0x290,0x29f,0x33a,0x33b,0x33c,0x33d,0x33e,0x48f,0x52c,0x5ba,0x684,   // swim_dev sensor module
    0x87,0x8b,0x1a1,0x203,0x204,0x221,0x230,0x236,0x23d,0x23e,0x270,0x294,0x2f9,0x313,0x37c,0x382,0x43e,0x4d3,0x578,0x59e};
inline bool isOtherPhysicsRequest(uint16_t id){for(auto x:otherPhysicsRequests)if(x==id)return true;return false;}}
// Engine services used by the physics (render/engine object of a GUID, actor definition, GUID generator stand-in).
struct PhysicsHost {
    virtual ~PhysicsHost()=default;
    virtual bool pose(uint64_t guid,std::array<int32_t,3>& fixed,std::array<float,4>& rotation)const=0;
    virtual void setPosition(uint64_t guid,const std::array<int32_t,3>& fixed)=0;
    virtual void setPose(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& rotation){(void)rotation;setPosition(guid,fixed);}
    virtual void renderPose(uint64_t,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>&){}
    // Render-only 16.16 position of a walk/physics body between the 25 Hz steps (0133c740); nullopt = draw the physical pose.
    virtual void bodyRenderPose(uint64_t,const std::optional<std::array<int32_t,3>>&){}
    // [modern ocean round 7] WAVE VISUAL of a hull / someone aboard: the drawn pose only (GameWorld::renderPose - actor drawing,
    // the Unity mirror, the camera). objectPose (Java 0x7b, sensors, the server stream) never sees it. nullopt clears it.
    struct WavePose {std::array<int32_t,3> position{};std::array<float,4> rotation{0,0,0,1};bool rotate=false;
        bool hull=false;std::array<int32_t,3> flatPosition{};std::array<float,4> flatRotation{0,0,0,1};float halfL=0,halfB=0,cx=0,cz=0;};   // hull: the drawn flat pose + footprint (round 7 picking)
    virtual void wavePose(uint64_t,const std::optional<WavePose>&){}
    // [modern ocean round 7] the actor's collision bounds in its own frame (min xyz, max xyz) from the assembled mesh: hull footprint
    virtual std::optional<std::array<float,6>> localBounds(uint64_t){return std::nullopt;}
    virtual const std::string* definition(uint64_t guid)const=0;
    virtual uint64_t attachedParent(uint64_t guid){(void)guid;return 0;}   // [modern ocean round 4] the object this one is attached to (VisualSystem attachment link), 0 = none
    virtual uint64_t newGuid(uint64_t hint)=0;
};
class PhysicsWorld {
public:
    virtual ~PhysicsWorld()=default;
    // 0x17e / 0x202 / 0x224 / 0x88 / 0xa0 / 0x244. Returns the request result (0 ok, <0 failure) for the receipt.
    virtual int32_t request(const Record& r)=0;
    // 0x57 global physics environment (mask 1 create / 4 Gravity / 8 Friction).
    virtual void environment(const std::optional<std::array<float,3>>& gravity,const std::optional<float>& friction)=0;
    // Advance to the game time (the original runs trunc(totalTime / 0.04) fixed steps, 0133bb20).
    virtual void step(double totalTime,double frameTime=0)=0;
    // Simulated 16.16 position of a dynamics object, when physics owns it.
    virtual std::optional<std::array<int32_t,3>> fixedPosition(uint64_t guid)const=0;
    virtual std::optional<CameraMotion> cameraMotion(uint64_t)const{return std::nullopt;} // read-only camera rendering input
    virtual int32_t waterState(uint64_t)const{return -1;}   // read-only (Unity mirror v1.5): body water state 0..3, -1 = no body
    // [2026-11-01 camera rebind] the body the most recently attached walk controller still drives (the controlled
    // character), 0 = none; serial = number of walk-controller attaches so far (rises on every login / teleport body).
    virtual uint64_t controlledBody(uint64_t& serial)const{serial=0;return 0;}
    // 0x7a mode 8 reset (012b19f0: zero velocities, previous = current position).
    virtual void reset(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& rotation)=0;
    // 0x7e retire (bit 0) / remove (bit 1): the object leaves the simulation, its controller is detached.
    virtual void unlink(uint64_t guid,bool removed)=0;
    // Sensor/position responses and receipts produced since the last call, posted to Java by the engine.
    virtual std::vector<RecordPtr> takeResponses()=0;
    // DF64 admin tools (admin_env.txt, NOT original): GM speed / fly for the local controlled body; body 0 = off.
    struct AdminMove {uint64_t body=0;float speed=1.0f;bool fly=false,up=false,down=false;float pitchSin=0.0f;};
    virtual void adminMove(const AdminMove&){}
};
class NoPhysics final : public PhysicsWorld {
public:
    int32_t request(const Record& r)override{
        Unimplemented::get().report("physics request",r.id,r.name(),"native physics not available");return -1;
    }
    void environment(const std::optional<std::array<float,3>>&,const std::optional<float>&)override{}
    void step(double,double=0)override{}
    std::optional<std::array<int32_t,3>> fixedPosition(uint64_t)const override{return std::nullopt;}
    void reset(uint64_t,const std::array<int32_t,3>&,const std::array<float,4>&)override{
        Unimplemented::get().report("physics",8,"0x7a mode 8 physics reset","no physics object");
    }
    void unlink(uint64_t,bool)override{}
    std::vector<RecordPtr> takeResponses()override{return {};}
};
std::unique_ptr<PhysicsWorld> makeNativePhysics(PhysicsHost& host,WorldCollision& world,const WorldCollisionCatalog& catalog,const ActorCollisionShapes& shapes);
}
