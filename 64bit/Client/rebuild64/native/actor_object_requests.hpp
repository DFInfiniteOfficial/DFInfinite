#pragma once
#include "actor_dispatch.hpp"
#include "actor_world.hpp"
#include <cmath>
#include <functional>
#include <limits>
#include <map>
#include <optional>
namespace df64 {
// Original object requests on placed actors, recovered from the UNPATCHED sfmiddleware.dll:
//   SFObjectMovementRequest 0x7a (ctor 00fa3000, 0x50 bytes) handled by 01300200:
//     +0x28 object GUID, +0x30 mode, +0x34 w, +0x38 x, +0x3c y, +0x40 z (copied to a D3DXQUATERNION
//     x,y,z,w), +0x44/+0x48/+0x4c position. Positions outside [-32768, 32768] are rejected (-1).
//   SFObjectRemoveRequest 0x7e handled by 013008f0: +0x28 object GUID, +0x30 mode; bit 0 = retire (0126a640),
//     else bit 1 = remove the object (0126a580) and release its GUID through the engine GUID service.
// Mode table (01300200, PLAYABLE_DESIGN.md 4.1, disassembly-proven): no mode performs a collision check.
//   1 / 0x100  bounds(request), unit quaternion, 01269700 on the ALL-objects map (reactivates a retired object);
//              lookup failure -5
//   other      lookup in the ACTIVE map first (0126f090): missing -> -5
//   2, 4       bounds(current + d), unit quaternion, 012e5940: 16.16 position += cvttss2si(d*65536),
//              rotation = D3DXQuaternionMultiply(current, request)
//   8          bounds, unit quaternion, 012e5520 absolute set, then the physics object's vtbl+0x10 reset (012b19f0)
//   0x10       bounds, unit quaternion, absolute set
//   0x20       unit quaternion, rotation only
//   0x40/0x80  unit quaternion, rotation = Multiply(current, req) / Multiply(req, current)
//   other      -2 "UNKNOWN ObjectMoveRequest!"
// Every failed bounds/quaternion test returns -1. The engine keeps the object position as 16.16 integers.
namespace move_modes {
constexpr uint32_t absolute=1,absoluteAlt=0x100,translate=2,translateChecked=4,setChecked=8,setPositionChecked=0x10,
    resetChecked=0x20,rotateAfter=0x40,rotateBefore=0x80;
// Original-behaviour names (the "Checked" names above are historical: the original does not check collision).
constexpr uint32_t translateAlt=4,teleport=8,setAbsolute=0x10,setRotation=0x20;
}
namespace object_request_status {constexpr int32_t ok=0,failed=-1,unknownMove=-2,notFound=-5;}
struct ObjectMovementRequest {uint64_t requestingObjectGuid=0,objectGuid=0;uint32_t mode=0;std::array<float,4> rotation{0,0,0,1};std::array<float,3> position{};};
struct ObjectRemoveRequest {uint64_t requestingObjectGuid=0,objectGuid=0;uint32_t mode=0;};
// D3DXQuaternionMultiply(out,q1,q2): rotation q1 followed by q2 (Hamilton product q2*q1), x,y,z,w order.
inline std::array<float,4> d3dxQuaternionMultiply(const std::array<float,4>& q1,const std::array<float,4>& q2){
    const float ax=q2[0],ay=q2[1],az=q2[2],aw=q2[3],bx=q1[0],by=q1[1],bz=q1[2],bw=q1[3];
    return {aw*bx+ax*bw+ay*bz-az*by,aw*by-ax*bz+ay*bw+az*bx,aw*bz+ax*by-ay*bx+az*bw,aw*bw-ax*bx-ay*by-az*bz};
}
// 0125e170 [D]: s = ((x*x + y*y) + z*z) + w*w in single precision (x,y,z,w memory order), x87 fsqrt, fsub 1.0f, fabs,
// pass when 1e-4f (015cc904 / 01624378) >= |sqrt(s) - 1|; NaN fails (fcomi unordered -> jb taken).
inline bool unitQuaternion(const std::array<float,4>& q){
    float s=q[0]*q[0];s+=q[1]*q[1];s+=q[2]*q[2];s+=q[3]*q[3];
    const double d=std::fabs(std::sqrt(static_cast<double>(s))-1.0);
    return d<=static_cast<double>(9.999999747378752e-05f);   // NaN compares false
}
// 0125c760: cvttss2si(v * 65536.0f); out-of-range conversions give the x86 integer indefinite value.
inline int32_t objectFixed(float v){
    const float scaled=v*65536.0f;
    if(!(scaled>-2147483648.0f && scaled<2147483648.0f))return std::numeric_limits<int32_t>::min();
    return static_cast<int32_t>(scaled);
}
inline float objectUnfixed(int32_t v){return static_cast<float>(v)*1.52587890625e-05f;}   // DAT_016a95fc
inline std::array<float,4> objectNormalize(const std::array<float,4>& q){
    const float n=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);
    if(!(n>0) || !std::isfinite(n))return q;
    return {q[0]/n,q[1]/n,q[2]/n,q[3]/n};
}
class ActorObjectRequests {
public:
    // Mode 8 physics reset (012b19f0: zero velocities, previous = current 16.16 position). Physics is chunk C;
    // without a hook the reset is counted, the absolute set is still applied.
    using PhysicsReset=std::function<void(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& rotation)>;
    using GuidRelease=std::function<void(uint64_t guid)>;
    using PoseChanged=std::function<void(uint64_t,const ActorPlacement&)>;
    // Retire/remove leave the physics simulation (0126a640: 012e8df0 detach, 0133bfd0/0133c4b0 [G]); removed=true for 0x7e bit 1.
    using PhysicsUnlink=std::function<void(uint64_t guid,bool removed)>;
    struct Stats {size_t moves=0,removes=0,retires=0,reactivations=0,physicsResetsWithoutPhysics=0,guidReleasesWithoutService=0;};
private:
    struct Object {std::array<int32_t,3> fixed{};std::array<float,4> rotation{0,0,0,1};bool retired=false;ActorPlacement view;std::optional<int32_t> resourceType;};
    ActorDispatch& actors_;
    std::map<uint64_t,Object> objects_;    // all objects (active + retired); the original keeps two maps
    PhysicsReset physicsReset_;GuidRelease guidRelease_;PhysicsUnlink unlink_;PoseChanged poseChanged_;Stats stats_;
    int32_t moved(uint64_t guid){if(poseChanged_)poseChanged_(guid,objects_.at(guid).view);return object_request_status::ok;}
    static bool inRange(const std::array<float,3>& p){for(auto f:p)if(!(f>=-32768.f && f<=32768.f))return false;return true;}
    static void refresh(Object& o){o.view.position={objectUnfixed(o.fixed[0]),objectUnfixed(o.fixed[1]),objectUnfixed(o.fixed[2])};o.view.rotation=o.rotation;}
    static void setAbsolute(Object& o,const std::array<float,3>& p,const std::array<float,4>& q){
        for(size_t a=0;a<3;++a)o.fixed[a]=objectFixed(p[a]);o.rotation=objectNormalize(q);refresh(o);
    }
public:
    explicit ActorObjectRequests(ActorDispatch& actors):actors_(actors){}
    void poseChanged(PoseChanged hook){poseChanged_=std::move(hook);}
    void physicsReset(PhysicsReset hook){physicsReset_=std::move(hook);}
    void guidRelease(GuidRelease hook){guidRelease_=std::move(hook);}
    void physicsUnlink(PhysicsUnlink hook){unlink_=std::move(hook);}
    // Physics write-back of the simulated 16.16 position (0133d9e0 -> 012e5780); the rotation stays engine-owned.
    bool setFixed(uint64_t guid,const std::array<int32_t,3>& fixed){const auto it=objects_.find(guid);if(it==objects_.end()||it->second.retired)return false;it->second.fixed=fixed;refresh(it->second);if(poseChanged_)poseChanged_(guid,it->second.view);return true;}
    bool setFixedPose(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& q){const auto it=objects_.find(guid);if(it==objects_.end()||it->second.retired)return false;it->second.fixed=fixed;it->second.rotation=q;refresh(it->second);if(poseChanged_)poseChanged_(guid,it->second.view);return true;}
    const std::array<float,4>* rotation(uint64_t guid)const{const auto it=objects_.find(guid);return it==objects_.end()||it->second.retired?nullptr:&it->second.rotation;}
    const Stats& stats()const{return stats_;}
    // Object+dc in01304830 is ResourceType, not PhysicsObjectType category bits.
    // Retired objects keep this metadata until actual deletion/replacement.
    bool resourceType(uint64_t guid,int32_t value){const auto i=objects_.find(guid);if(i==objects_.end())return false;i->second.resourceType=value;return true;}
    std::optional<int32_t> resourceType(uint64_t guid)const{const auto i=objects_.find(guid);return i==objects_.end()?std::nullopt:i->second.resourceType;}
    template<class F> void resourceTypes(F&& consume)const{for(const auto& item:objects_)if(item.second.resourceType)consume(item.first,*item.second.resourceType);}

    // Placement after a successful 0x229 spawn reply (the object now exists in the physics world).
    void place(uint64_t guid,const ActorPlacement& placement){
        if(!actors_.contains(guid))throw std::runtime_error("placement for unknown actor");
        Object o;for(size_t a=0;a<3;++a)o.fixed[a]=objectFixed(placement.position[a]);o.rotation=placement.rotation;refresh(o);
        objects_[guid]=o;
    }
    // Engine object inserted by a plain assemble 0xad (01235140 posts the assembled object to the scene queue
    // manager+0xac/+0xb0) without a render actor in this port: it exists for movement/physics (0x7a/0x88) only.
    void insertEngineObject(uint64_t guid,const ActorPlacement& placement){
        Object o;for(size_t a=0;a<3;++a)o.fixed[a]=objectFixed(placement.position[a]);o.rotation=objectNormalize(placement.rotation);refresh(o);
        objects_[guid]=o;
    }
    // Active (drawn, simulated) objects only; retired objects keep their GUID but are not drawn.
    const ActorPlacement* anyPlacement(uint64_t guid)const{const auto it=objects_.find(guid);return it==objects_.end()?nullptr:&it->second.view;}
    const ActorPlacement* placement(uint64_t guid)const{const auto it=objects_.find(guid);return it==objects_.end()||it->second.retired?nullptr:&it->second.view;}
    const std::array<int32_t,3>* fixedPosition(uint64_t guid)const{const auto it=objects_.find(guid);return it==objects_.end()?nullptr:&it->second.fixed;}
    bool retired(uint64_t guid)const{const auto it=objects_.find(guid);return it!=objects_.end() && it->second.retired;}
    bool exists(uint64_t guid)const{return objects_.count(guid)!=0;}
    size_t size()const{return objects_.size();}
    int32_t move(const ObjectMovementRequest& r){
        ++stats_.moves;
        if(r.mode==move_modes::absolute || r.mode==move_modes::absoluteAlt){
            if(!inRange(r.position) || !unitQuaternion(r.rotation))return object_request_status::failed;
            const auto it=objects_.find(r.objectGuid);
            if(it==objects_.end())return object_request_status::notFound;
            if(it->second.retired){it->second.retired=false;++stats_.reactivations;}
            setAbsolute(it->second,r.position,r.rotation);return moved(r.objectGuid);
        }
        const auto it=objects_.find(r.objectGuid);
        if(it==objects_.end() || it->second.retired)return object_request_status::notFound;
        auto& o=it->second;
        switch(r.mode){
        case move_modes::translate:case move_modes::translateAlt:{
            std::array<float,3> next{};for(size_t a=0;a<3;++a)next[a]=objectUnfixed(o.fixed[a])+r.position[a];
            if(!inRange(next) || !unitQuaternion(r.rotation))return object_request_status::failed;
            for(size_t a=0;a<3;++a)o.fixed[a]=static_cast<int32_t>(static_cast<uint32_t>(o.fixed[a])+static_cast<uint32_t>(objectFixed(r.position[a])));
            o.rotation=objectNormalize(d3dxQuaternionMultiply(o.rotation,r.rotation));refresh(o);return moved(r.objectGuid);}
        case move_modes::teleport:
            if(!inRange(r.position) || !unitQuaternion(r.rotation))return object_request_status::failed;
            setAbsolute(o,r.position,r.rotation);
            if(physicsReset_)physicsReset_(r.objectGuid,o.fixed,o.rotation);else ++stats_.physicsResetsWithoutPhysics;
            return moved(r.objectGuid);
        case move_modes::setAbsolute:
            if(!inRange(r.position) || !unitQuaternion(r.rotation))return object_request_status::failed;
            setAbsolute(o,r.position,r.rotation);return moved(r.objectGuid);
        case move_modes::setRotation:
            if(!unitQuaternion(r.rotation))return object_request_status::failed;
            o.rotation=objectNormalize(r.rotation);refresh(o);return moved(r.objectGuid);
        case move_modes::rotateAfter:
            if(!unitQuaternion(r.rotation))return object_request_status::failed;
            o.rotation=objectNormalize(d3dxQuaternionMultiply(o.rotation,r.rotation));refresh(o);return moved(r.objectGuid);
        case move_modes::rotateBefore:
            if(!unitQuaternion(r.rotation))return object_request_status::failed;
            o.rotation=objectNormalize(d3dxQuaternionMultiply(r.rotation,o.rotation));refresh(o);return moved(r.objectGuid);
        default:return object_request_status::unknownMove;  // "UNKNOWN ObjectMoveRequest!"
        }
    }
    // 0126a640: active -> retired (keeps the GUID); already retired -> 0; unknown -> -5 ("Could not find object for retirement").
    int32_t retire(uint64_t guid){
        const auto it=objects_.find(guid);
        if(it==objects_.end())return object_request_status::notFound;
        if(!it->second.retired){it->second.retired=true;++stats_.retires;if(unlink_)unlink_(guid,false);}
        return object_request_status::ok;
    }
    int32_t remove(const ObjectRemoveRequest& r){
        ++stats_.removes;
        if(r.mode&1)return retire(r.objectGuid);              // bit 0 set: bit 1 ignored
        if(!(r.mode&2))return object_request_status::ok;      // neither bit -> no action, success
        // 0126a580: retire first, then delete from the all-objects map; missing -> -5 (passed through by 013008f0).
        retire(r.objectGuid);
        const auto it=objects_.find(r.objectGuid);
        if(it==objects_.end())return object_request_status::notFound;
        objects_.erase(it);if(unlink_)unlink_(r.objectGuid,true);
        if(actors_.contains(r.objectGuid))actors_.remove(r.objectGuid);
        if(guidRelease_)guidRelease_(r.objectGuid);else ++stats_.guidReleasesWithoutService;
        return object_request_status::ok;
    }
};
}
