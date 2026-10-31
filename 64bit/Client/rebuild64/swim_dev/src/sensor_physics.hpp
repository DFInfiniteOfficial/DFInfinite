#pragma once
// Sensor-manager sensors (SFSensorRequestManager 0130b960, SFSensorManager) of the x64 SFMiddleWare that NativePhysics
// (0xa0 / 0x244) and CombatRuntime (0x9e / 0x9f / 0x67d / 0x67f / 0x33c / 0x39c) do not handle: swim_dev topic 'sensor'.
// Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll; dumps swim_dev/evidence/*.asm, notes SWIM_IMPL.md
// (sensor section). Tags: [D] disassembly, [G] Ghidra only, [J] Java, [I] inference.
#include "swim_physics.hpp"   // rayStatic (012ea330 family)
#include "scene_query.hpp"    // SceneNode (engine object with owner / resource type / physics type / shape)
#include "ocean_state.hpp"    // modern ocean wave surface (camera water distance)
#include <cmath>
#include <cstdint>
#include <map>
#include <vector>
namespace df64::phys::sensordev {
// Sensor kinds: vtbl+4 of the SFSensor subclasses (RTTI vtables, e.g. 012725c0 / 012df4b0 / 012d42e0 / 01271af0) [D].
// The SFDistanceOfInterestSensor vtable was not found by RTTI: port-only value.
namespace kind {constexpr int sphere=5,camera=7,objectLife=8,areaOfInterest=9,collision=0xc,heavyCollision=0xd,collisionImpact=0xe,
    motionState=0x10,contactAngle=0x11,animatedContact=0x12,level=0x15,distanceOfInterest=0x100;}
// Report window of the windowed sensors: SFSensor +0x3c WindowSize, +0x40 outstanding reports.
// 012f15d0 / 012f15e0 due = counter < window (unsigned, setb / jae) [D]; 012f1620 / 012f1630 ++counter per report [D].
struct Window {
    uint32_t size=0,counter=0;
    bool due()const{return counter<size;}
    // Modify bits of 0130ea40 (motion state, order 4, 8, 0x10) [G]; the camera sensor 0130f750 applies 8 before 4 [G].
    void modify(uint32_t mask,bool incrementFirst){
        if(incrementFirst && (mask&8))++counter;
        if((mask&4) && counter)--counter;
        if(!incrementFirst && (mask&8))++counter;
        if(mask&0x10)counter=0;
    }
};
// ---------------------------------------------------------------- SFPhysicsMotionStateSensor (kind 0x10)
// +0x48 Delta, +0x4c..+0x54 last reported velocity (initialised from the dynamics velocity at create, 0130ea40 [G]),
// +0x58 PhysicsMotionStateSensorType (stored, not read by the producer).
struct MotionState {V3 last{};float delta=0.0f;int32_t type=0;Window w;};
// 013f63d0 [D] (sensor point 0133fb40, kind 0x10, between the 0x13 and 0xf sensors of each dynamics object): report the
// dynamics velocity (dyn +0x10) when the window allows, it differs from the last report (any component !=, NaN
// counts as different) and, with Delta > 0, |last - v| >= Delta (x87 fsqrt 0124bb00, compared unrounded).
// Returns true when a 0xd6 `wo` must be posted (Velocity = v, WindowCounter = counter after the increment).
inline bool motionStateCheck(MotionState& s,const V3& v){
    if(!s.w.due())return false;
    if(!(v[0]!=s.last[0] || v[1]!=s.last[1] || v[2]!=s.last[2]))return false;
    if(s.delta>0.0f){
        const float dy=s.last[1]-v[1],dz=s.last[2]-v[2],dx=s.last[0]-v[0];
        const float sum=dy*dy+dz*dz+dx*dx;
        if(static_cast<double>(s.delta)>std::fabs(std::sqrt(static_cast<double>(sum))))return false;
    }
    ++s.w.counter;   // vtbl+0x1c 012f1620
    s.last=v;return true;
}
// ---------------------------------------------------------------- SFCameraSensor (kind 7, ctor 01271b80)
// +0x50 DistanceToWater (0.0), +0x54 WaterPlaneResourceType (0), +0x58 MinReportDistance, +0x5c MaxReportDistance
// (neither is read by 012f27a0 / 012e7020), +0x34 report interval = 0 (set by 0130f750) [D].
struct CameraWater {float distance=0.0f;int32_t resource=0;float minReport=0.0f,maxReport=0.0f;Window w;};
// 012e7020 [D]: water plane under / above the camera. The eye (camera vtbl+0x10) is quantised to 16.16 (cvttss2si
// of eye*65536); candidates are the liquid (2) / river (8) objects with collision enabled within 20 m (sphere tree
// world+0x14c, filter 01266770); a vertical line from eye + (0,20,0) (16.16 add 0125cd00) down (0,-1,0), length 40
// [I: 40.0 of the line block], is tested against each scheme (vtbl+0x54) and the first hit gives
// distance = t - 20 (> 0 surface below the eye, < 0 eye under water) and resource = obj+0xdc. Without a hit both
// outputs keep their previous values.
// [I] port: rayStatic returns the nearest hit over all candidates; the original stops at the first candidate in
// sphere-tree order that is hit (they differ only where liquid objects overlap).
inline bool cameraWaterQuery(const StaticScene& scene,const V3& eye,CameraWater& c){
    const Fix3 p=fixOffset(eye);
    const V3 origin=fvec(fadd(p,fixOffset(V3{0.0f,20.0f,0.0f})));
    swimdev::RayHit hit;
    if(!swimdev::rayStatic(scene,origin,V3{-0.0f,-1.0f,-0.0f},40.0f,~(type_bits::liquid|type_bits::river),hit))return false;
    c.distance=hit.t-20.0f;c.resource=hit.object->resourceType;
    {const float flat=eye[1]-c.distance;const float real=ocean::surfaceFor(flat,eye[0],eye[2]);c.distance-=real-flat;}   // modern ocean: the wave surface (normal: unchanged)
    if(ocean::aboard()&&c.distance<0.25f)c.distance=0.25f;   // [round 5] aboard a hull the eye is never reported under water (no underwater mode / breath bar from a rolled camera)
    return true;
}
// ---------------------------------------------------------------- sphere (kind 5) / area-of-interest (kind 9) contents
// 012f2e70 [G]: the sensor keeps a map engine GUID -> (owner GUID, life). Every sensed object not in the map is
// "entered" and inserted with life 1, a sensed object already inside gets life 1; afterwards every entry is decremented
// and the ones whose life was < 1 (not sensed in this evaluation) are "lost" (their owner GUID) and erased: an object
// is lost on the first evaluation that does not sense it (no hysteresis).
struct Contents {
    struct Item {uint64_t owner=0;int32_t life=0;};
    std::map<uint64_t,Item> items;
    void update(const std::vector<SceneNode>& sensed,std::vector<const SceneNode*>& entered,std::vector<uint64_t>& lost){
        entered.clear();lost.clear();
        for(const auto& n:sensed){
            const auto it=items.find(n.guid);
            if(it==items.end()){entered.push_back(&n);items.emplace(n.guid,Item{n.owner,1});}else it->second.life=1;
        }
        for(auto it=items.begin();it!=items.end();){
            const int32_t old=it->second.life--;
            if(old<1){lost.push_back(it->second.owner);it=items.erase(it);}else ++it;
        }
    }
    std::vector<uint64_t> owners()const{std::vector<uint64_t> o;for(const auto& [g,i]:items)o.push_back(i.owner);return o;}
};
// Which scene objects a sphere / AOI evaluation senses.
// [D] radius / physics-type mask pairs (013117d0: sphere +0xa0 radius with +0xa4 mask = PhysicsTypes / OuterPhysicsTypes;
// AOI +0x38/+0x3c inner, +0x40/+0x44 outer). [I] the mask is applied as (physicsType & mask) != 0, the radius as an
// overlap of the object's bounding sphere (sphere-tree broadphase 012ec2f0), objects whose owner is all-ones are never
// reported (+0x28 & +0x2c != -1 test of the sensor run 01273c10), ownerless ones only without OnlyReportObjectsWithOwnerGUID,
// the carrier itself is not reported.
struct SenseFilter {V3 center{};float radius=0.0f;uint32_t types=0xffffffffu;bool ownerOnly=true;uint64_t carrier=0;};
inline V3 nodeCenter(const SceneNode& n){return n.object.shape?n.object.worldPoint(n.object.shape->boundCenter):fvec(n.object.fixed);}
inline bool senses(const SenseFilter& f,const SceneNode& n){
    if(n.guid==0 || n.guid==f.carrier || n.owner==~0ull || (f.ownerOnly && n.owner==0))return false;
    if(!(n.physicsType&f.types))return false;
    const float br=n.object.shape?n.object.shape->boundRadius:0.0f;
    return length(sub(nodeCenter(n),f.center))<=f.radius+br;
}
inline std::array<float,6> boxOf(const V3& c,float r){return {c[0]-r,c[1]-r,c[2]-r,c[0]+r,c[1]+r,c[2]+r};}
// Port fallback when the engine scene (GameWorld::sceneNodes) is not connected: the static collision objects
// (engine GUID / owner / resource type of the level objects) and the dynamics bodies (owner unknown = 0).
inline std::vector<SceneNode> physicsNodes(const StaticScene& scene,const std::map<uint64_t,Body>& bodies,const std::array<float,6>& box){
    std::vector<SceneNode> out;
    scene.query(box,[&](const StaticObject& o){SceneNode n;n.guid=o.engineGuid;n.owner=o.ownerGuid;n.resource=o.resourceType;n.physicsType=o.physicsType;n.object=o;out.push_back(std::move(n));});
    for(const auto& [g,b]:bodies){
        const V3 p=fvec(b.cur);bool in=true;for(size_t a=0;a<3;++a)if(p[a]<box[a]-b.boundRadius || p[a]>box[a+3]+b.boundRadius)in=false;
        if(!in)continue;
        SceneNode n;n.guid=g;n.physicsType=b.type;n.object.key=g;n.object.engineGuid=g;n.object.fixed=b.cur;n.rotation=b.rotation;n.character=true;out.push_back(std::move(n));
    }
    return out;
}
// 012f2db0 [G]: next check time of a sphere sensor = now + rand()*3.051851e-05 * (2 * interval) (single precision);
// the first check is due at once (0130c800 passes -(rand()*3.051851e-05)).
inline double nextCheck(double now,float interval,int random){
    return static_cast<double>(static_cast<float>(random)*3.051851e-05f*(interval+interval)+static_cast<float>(now));
}
}
