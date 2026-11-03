#pragma once
// Platform physics of the x64 SFMiddleWare (swim_dev topic "platform"): the dynamic-vs-dynamic type filter of the
// collision detector, other bodies as sweep candidates, the platform carry of riders, the LadderContact facing test.
// Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll. Tags: [D] disassembly, [G] Ghidra only,
// [I] inference. Dumps: swim_dev/evidence/{013d9160,012e5ae0,012cbda0,012cbde0,012e4890,0133e1a0,0133e5a0,01340010,
// 0125e940,0125e760,012cbef0,0125e300,012e9250,0100e750,01332c50}.asm.
// The Simulation hooks used here (pairFilter, dynamicObjects, dynamicObject, ladderContact, collideMasked) are added
// to native/physics_sim.hpp by swim_dev/tools/edits_platform.ps1.
#include "physics_ext.hpp"
#include <cmath>
#include <cstdint>
#include <functional>
#include <memory>
#include <set>
#include <unordered_map>
namespace df64::mw::physext::platform {
namespace ph=df64::phys;
using ph::V3;using ph::Q4;using ph::Fix3;
// ---------------------------------------------------------------- SFCollisionDetector (world +0x15c, ctor in 012e4890 [D])
constexpr uint32_t kDynamicTypes=0x1ebfc0;     // 013d9160 [D]: character, mount, boats, tank, elevator, spawnable, wildlife, monsters
constexpr uint32_t kBlockingDynamic=0x9e20;    // 013d9160 [D]: ladder, tank, large boat, elevator, spawnable, medium boat
constexpr uint32_t kDetectorMask=0x10010;      // detector +8 (012e4890 [D]): tombstone, targetable non collider
constexpr uint32_t kCarryIgnore=0xc00c0;       // 0133e5a0 [D]: 0133d380 ignore mask of the carry sweep
constexpr uint16_t kTankKind=0x270;            // SFTankPhysicsController request id (controller subtype 9 in 013d9160)
constexpr float kLadderFacing=0.7853982f;      // SFLocalConstraintManager +0x34 = COOB +0xbc (0125e760 [D]); no writer found [G]
// 013d9160 [D]: a candidate passes the detector when the include-dynamics flag (+4, 0 except during 013dffc0 spawn
// placement) is set, or its type is not a dynamic type, or it is one of the blocking dynamic types; and it is not in
// the detector mask (+8). With the flag 0, characters, mounts, small boats, wildlife and monsters never block any mover.
// But the client turns the flag on: 0x8b mask 8 DoDynamicVsDynamicCollision = 1 writes detector +4 (01333520 [D], LIVE
// 2026-10-31), so in the game every dynamic type blocks (player-vs-player body blocking, mounts, monsters).
inline bool detectorAccepts(uint32_t otherType,bool includeDynamics=false,uint32_t mask=kDetectorMask){
    if(!includeDynamics && (otherType&kDynamicTypes)!=0 && (otherType&kBlockingDynamic)==0)return false;
    return (otherType&mask)==0;
}
// 013d9160 [D]: extra filter when the mover's controller is of kind 1 (0136a080) with subtype (vtbl+0x1c) 8 = boat
// (threshold = controller +0x6c) or 9 = tank (+0x128): static/spawnable candidates whose bound radius (collision +0x20)
// is below the threshold and the listed dynamic types are skipped. Installed by the boat fragment (Simulation::sweepSkip),
// kept here as the reference of the recovered rule.
inline bool controllerAccepts(int subtype,float threshold,uint32_t moverType,uint32_t otherType,float otherBoundRadius){
    if(subtype==8){
        if((otherType==ph::type_bits::staticObject || otherType==ph::type_bits::spawnable) && threshold>otherBoundRadius)return false;
        if(otherType==0x20 || otherType==0x40 || otherType==0x80 || otherType==0x100 || otherType==0x800)return false;
        if(moverType==0x400 && otherType==0x8000)return false;
    }else if(subtype==9){
        if((otherType==ph::type_bits::staticObject || otherType==ph::type_bits::spawnable) && threshold>otherBoundRadius)return false;
        if(otherType==0x20 || otherType==0x40 || otherType==0x80 || otherType==0x100 || otherType==0x8000 || otherType==0x400 || otherType==0x800)return false;
    }
    return true;
}
// 012cbda0 / 012cbde0 [D]: scheme slot used in a pair (0 = StaticScheme +0x34, 1 = DynamicScheme +0x38). The port has
// only the StaticScheme spheres of bodies; kept for the report and the test phase.
inline int moverScheme(uint32_t mover,uint32_t other){
    return ((mover&0x20000)==0 && (mover&0xc0000)!=0 && (other&0xc87c0)==0)?1:0;
}
inline int otherScheme(uint32_t mover,uint32_t other){
    if(other&0x20000)return 1;
    if(mover&0x1c0)return (other&0x1c0)?0:1;
    if(mover&0x8600)return (other&0x87c0)?0:1;
    if(mover&0xc0000)return ((other&0x1c0)||(other&0xc0000))?0:1;
    return 1;
}
// ---------------------------------------------------------------- platform carry (0133e1a0 / 0133e5a0)
// 0133e1a0 [D]: rider types carried by a platform of type `platform`.
inline bool riderType(uint32_t platform,uint32_t rider){
    return rider==0x40 || rider==0x80 || rider==0x100 || (platform==0x400 && rider==0x8000);
}
// D3DXQuaternionInverse (01431314): conjugate / |q|².
inline Q4 qinverse(const Q4& q){
    const float n=q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3];
    return {-q[0]/n,-q[1]/n,-q[2]/n,q[3]/n};
}
// 0133e5a0 [D]: target position of a rider when the platform goes from (pc, qc) to (pn, qn):
//   D = pn - pc; Qd = D3DXQuaternionMultiply(inverse(qc), qn); r = float(rider - pc) * 2^-16 rotated by Qd;
//   target = D + (cvttss2si(r * 65536) + pc). The rider's rotation and velocity are not changed.
inline Fix3 carryTarget(const Fix3& pc,const Q4& qc,const Fix3& pn,const Q4& qn,const Fix3& rider){
    const Fix3 d=ph::fsub(pn,pc);
    const Q4 qd=ph::qmul(qinverse(qc),qn);
    const Fix3 rel=ph::fsub(rider,pc);
    const V3 r=ph::rotate(qd,V3{static_cast<float>(rel[0])*ph::kUnfix,static_cast<float>(rel[1])*ph::kUnfix,static_cast<float>(rel[2])*ph::kUnfix});
    const Fix3 rf{ph::truncF(r[0]*ph::kFix),ph::truncF(r[1]*ph::kFix),ph::truncF(r[2]*ph::kFix)};
    return ph::fadd(d,ph::fadd(rf,pc));
}
// 0133e5a0 [D]: x87 sqrt of the integer squares times 2^-16 against 0.0001 (0x1624378 [G value]): carried only above it.
inline bool carryMoves(const Fix3& target,const Fix3& rider){
    const Fix3 e=ph::fsub(target,rider);const long double x=e[0],y=e[1],z=e[2];
    return std::sqrt(static_cast<double>(x*x+y*y+z*z))*static_cast<double>(ph::kUnfix)>static_cast<double>(0.0001f);
}
// ---------------------------------------------------------------- LadderContact (0125e940 [D])
// Facing f = (0,0,-1) turned by the yaw of the object's rotation (0125e300 + D3DXQuaternionRotationYawPitchRoll(yaw,0,0));
// for each contact with a ladder (type 0x20): n = plane normal (D3DXPlaneFromPoints) of the contact triangle of the
// ladder's mesh scheme turned by the ladder's rotation (local up when the triangle is not found), or the contact normal
// for a non-mesh scheme; true when limit > acos(clamp(-(f·n))). limit = COOB +0xbc = pi/4.
inline bool ladderContact(const ph::Body& b,const ph::StaticScene& scene,float limit=kLadderFacing){
    if(b.contacts.empty())return false;
    const V3 f=ph::rotate(ph::qyaw(ph::yawOf(b.rotation)),V3{0.0f,0.0f,-1.0f});   // 016a9694
    for(const auto& c:b.contacts){
        if(c.otherType!=ph::type_bits::ladder)continue;
        V3 n=c.normal;
        if(!c.otherDynamic)if(const auto* o=scene.find(c.other);o && o->shape && o->shape->mesh){
            std::array<V3,3> t{};V3 local=ph::kUp;float d=0.0f;
            if(o->shape->mesh->triangle(c.feature,t))(void)ph::planeOf(t,local,d);   // 012cbef0: the plane is used as returned
            n=o->toWorldDir(local);                                                  // 0125e0b0 with the ladder rotation
        }
        const float dot=(f[1]*n[1]+f[2]*n[2])+n[0]*f[0];
        if(limit>ph::acosClamped(-dot))return true;
    }
    return false;
}
// ---------------------------------------------------------------- module (platform_requests.cpp)
// No request ids: it installs the Simulation hooks and carries riders at the start of every step (0133e1a0 runs
// before 0133dfe0 / the contact refresh in 0133d9e0). Other modules use the public API through
// ext.module<platform::PlatformModule>().
class PlatformModule final : public Module {
public:
    explicit PlatformModule(Extensions& ext);
    ~PlatformModule()override;
    PlatformModule(const PlatformModule&)=delete;PlatformModule& operator=(const PlatformModule&)=delete;
    bool handles(uint16_t)const override{return false;}
    int32_t request(const Record&,uint64_t&,bool&)override{return -1;}
    void stepBegin()override;
    void bodyRemoved(uint64_t body)override;
    // A body whose pose changes is a platform (kind-2 animation controller with vtbl+0x28 true: ping-pong 0x221,
    // key-frame 0x313, dragon 0x43e; stream controllers by their +0x30 / +0xb4 flag). Stream-controlled bodies of
    // NativePhysics count as platforms [I: flag not mapped].
    void setCarrier(uint64_t body,bool on){if(on)carriers_.insert(body);else carriers_.erase(body);}
    struct Stats {uint64_t carries=0,dynamicCandidates=0,filtered=0;};
    const Stats& stats()const{return stats_;}
private:
    struct Pose {Fix3 position{};Q4 rotation{0.0f,0.0f,0.0f,1.0f};};
    Extensions& ext_;
    std::unordered_map<uint64_t,ph::StaticObject> snapshot_;
    std::unordered_map<uint64_t,Pose> last_;
    std::set<uint64_t> carriers_;
    uint64_t excluded_=0;bool reported_=false;Stats stats_;
    bool accept(const ph::Body& mover,const ph::StaticObject& o);
    const ph::StaticObject* object(const ph::Body& b);
    void candidates(const ph::Body& mover,const std::array<float,6>& box,const std::function<void(const ph::StaticObject&)>& f);
    bool carrier(const ph::Body& b)const{return b.collisionEnabled && (b.streamControlled || carriers_.count(b.guid)!=0);}
    void carry(ph::Body& platform,const Pose& from);
};
}
