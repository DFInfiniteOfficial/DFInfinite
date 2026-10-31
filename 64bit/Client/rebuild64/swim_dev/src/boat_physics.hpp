#pragma once
// SFBoatPhysicsController (request 0x204), the boat water query, the boat contact-plane solver and the boat rotation
// sweep of the x64 SFMiddleWare (swim_dev, isolated layer). Recovered from the UNPATCHED
// sfmiddleware_backup_pre_borderless.dll; dumps in swim_dev/evidence/*.asm, notes in the boat section of SWIM_IMPL.md.
// Tags: [D] disassembly, [G] Ghidra only, [J] Java, [I] inference.
// Only LargeBoat (0x400) and MediumBoat (0x8000) bodies get the boat paths (0133b7e0 [D]); SmallBoat (0x100) uses the
// ordinary water query / 013d3f10 and never gets its engine rotation written (see boatRotates).
#include "ocean_state.hpp"
#include "swim_physics.hpp"
#include <cmath>
#include <functional>
#include <vector>
namespace df64::phys::boatdev {
using swimdev::WaterInfo;
// 0133b7e0 [D]: the body types with the boat water query, the 013d48b0 solver and the rotation sweep.
inline bool boatType(uint32_t t){return t==type_bits::mediumBoat || t==type_bits::largeBoat;}
// ---------------------------------------------------------------- quaternion helpers
// D3DXQuaternionNormalize (0143130e): a zero quaternion stays zero.
inline Q4 qnormalize(const Q4& q){
    const float l=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);if(!(l>0.0f))return {0.0f,0.0f,0.0f,0.0f};
    const float inv=1.0f/l;return {q[0]*inv,q[1]*inv,q[2]*inv,q[3]*inv};
}
// D3DXQuaternionSlerp (01431386) [I: d3dx9 reference algorithm: shortest arc, linear below 1 - dot = 0.001].
inline Q4 qslerp(const Q4& a,const Q4& b,float t){
    float d=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3];float sign=1.0f;
    if(d<0.0f){sign=-1.0f;d=-d;}
    float k0=1.0f-t,k1=t;
    if(1.0f-d>0.001f){const float th=std::acos(d),s=std::sin(th);k0=std::sin(th*k0)/s;k1=std::sin(th*k1)/s;}
    k1*=sign;
    return {k0*a[0]+k1*b[0],k0*a[1]+k1*b[1],k0*a[2]+k1*b[2],k0*a[3]+k1*b[3]};
}
// ---------------------------------------------------------------- SFBoatPhysicsController (ctor 012ddc70 [D], vtbl 01611c2c)
struct BoatController {
    bool active=false;                                        // +0x08 Active
    V3 base{};                                                // +0x20 base velocity (012de220) [I: no writer found, 0]
    float dt=0.04f;                                           // +0x30 = (float) simulation step (01262710 [D])
    float turn=0.0f;                                          // +0x38 steering state in [-1, 1]
    V3 forwardDirection{0.0f,0.0f,-1.0f};                     // +0x3c ForwardDirection
    bool forward=false,backward=false,left=false,right=false; // +0x48 Forward, +0x49 Backward, +0x4a Left, +0x4b Right
    float yawTurnRate=0.4f;                                   // +0x4c YawTurnRate
    float maxAcceleration=1.0f;                               // +0x50 MaxAcceleration
    float maxForwardVelocity=3.0f;                            // +0x54 MaxForwardVelocity (DAT_0169bf7c = 3.0)
    float maxBackwardVelocity=0.0f;                           // +0x58 MaxBackwardVelocity [I: not written by the ctor; Java creates with it]
    float maxDistFromSurface=10.0f;                           // +0x5c MaxDistFromSurface
    float turnAccelerationRate=0.75f,turnDecelerationRate=0.35f;   // +0x60, +0x64
    float zeroVelocityTurnFraction=0.0f;                      // +0x68 ZeroVelocityTurnFraction
    float minObjectCollisionRadius=10.0f;                     // +0x6c MinObjectCollisionRadius (create only; 013d9160)
    bool anyInput()const{return forward||backward||left||right;}
    void resetInput(){forward=backward=left=right=false;}     // 012dde30 (vtbl+0x28)
};
// 012de5c0 [D]: direction bent towards the water surface by the distance from it, normalized.
inline V3 towardsSurface(const V3& dir,float distance){return normalize(sub(dir,mul(kUp,distance)));}
// 012de340 [D]: steering state and the next rotation (dynamics +0x44) = YPR(yaw + YawTurnRate dt turn k, pitch, 0) of the
// engine rotation (0125e300 Euler; the roll is dropped). Reversing alone (Backward without Forward) mirrors the steering.
inline Q4 boatTurn(BoatController& c,const Body& b){
    const bool F=c.forward,B=c.backward,L=c.left,R=c.right;
    if((!B && R && !L) || (!F && B && L && !R))c.turn=c.dt/c.turnAccelerationRate+c.turn;        // 012de39a
    else if((!B && L && !R) || (!F && B && R && !L))c.turn=c.turn-c.dt/c.turnAccelerationRate;   // 012de3f8
    else{                                                                                         // 012de418: decay to 0
        const float t=c.turn;const float sign=t>=0.0f?1.0f:-1.0f;
        float s=c.dt/c.turnDecelerationRate;const float at=std::fabs(t);
        if(0.0f>s)s=0.0f;else if(s>at)s=at;
        c.turn=t-sign*s;
    }
    if(-1.0f>c.turn)c.turn=-1.0f;else if(c.turn>1.0f)c.turn=1.0f;
    float k=static_cast<float>(static_cast<double>(length(b.vel))/static_cast<double>(c.maxForwardVelocity)*2.0);   // x87 fdiv, fadd st,st
    if(c.zeroVelocityTurnFraction>k)k=c.zeroVelocityTurnFraction;else if(k>1.0f)k=1.0f;
    if(ocean::modern()&&k<0.6f)k=0.6f;   // [modern ocean round 4] a hull answers the helm from a standstill (the original needs half speed for full rudder)
    const swimdev::Euler e=swimdev::eulerOf(b.rotation);
    const float yaw=c.yawTurnRate*c.dt*c.turn*k+e.yaw;
    return swimdev::qypr(yaw,ocean::modern()?0.0f:e.pitch,0.0f);   // [modern ocean round 7] the sailing frame is yaw-only (a tilted server pose is flattened, never kept)
}
// [modern ocean round 7] SAILING FRAME step (modern servers only; a normal server runs boatForce / boatStep below bit for bit).
// The hull sails on flat water with the original controller's inputs and limits, written as velocities instead of the original
// force + state machine: (1) vertical: settle to the floating depth (waterDistance 0, where the original rests) in ~0.25 s, fall
// with gravity when there is no water under the hull, rise when the query says sunk; (2) horizontal: toward dir x limit (the
// original's Forward / Backward mapping and limit) at 1.5 x MaxAcceleration, brake to 0 without input; (3) the yaw from boatTurn
// (rudder from a standstill). No water-state branches, no 100 m/s2 "back to the surface" shove, no bounce: the hulls without a
// PhysicsInformation record (warships, rafts: "Character assumed", a 1 m state band) oscillated 1 m at 1 Hz under the original law
// and their thrust died in every trough. The wave never reaches this frame (it is drawn, NativePhysics::oceanPresentation).
inline bool sailStep(BoatController& c,Body& b,const V3& gravity,float dt,Q4& next){
    bool turned=false;V3 v=b.vel;
    const float d=b.waterDistance;
    if(d==kFltMax)v[1]+=gravity[1]*dt;                                   // no water under the hull: falls (beached / spawning in the air)
    else if(d==-kFltMax)v[1]=2.0f;                                        // sunk below the query thresholds: up to the surface
    else{const float target=-d/0.25f;v[1]=target<-3.0f?-3.0f:(target>3.0f?3.0f:target);}   // settle at the floating depth
    V3 h{v[0],0.0f,v[2]};V3 target{};
    if(c.active&&c.forward!=c.backward&&d!=kFltMax){
        const float limit=c.backward?c.maxForwardVelocity:c.maxBackwardVelocity;   // as the original decodes it (boatForce)
        const V3 f=c.forward?c.forwardDirection:neg(c.forwardDirection);
        V3 dir=rotate(swimdev::qypr(swimdev::eulerOf(b.rotation).yaw,0,0),f);dir[1]=0;dir=normalize(dir);
        target=mul(dir,limit);
    }
    const V3 dv=sub(target,h);const float m=length(dv);const float maxDv=c.maxAcceleration*1.5f*dt;
    if(m>maxDv)h=add(h,mul(dv,maxDv/m));else h=target;
    v={h[0],v[1],h[2]};
    if(c.active){next=boatTurn(c,b);turned=true;}
    b.vel=v;b.force={};b.impulses.clear();b.externalForce=false;
    b.next={wrapAdd(b.cur[0],truncF(v[0]*dt*kFix)),wrapAdd(b.cur[1],truncF(v[1]*dt*kFix)),wrapAdd(b.cur[2],truncF(v[2]*dt*kFix))};
    b.nextVel=v;
    if(!c.anyInput()&&length(h)<9.999999747378752e-05f){b.nextVel[0]=0;b.nextVel[2]=0;}
    return turned;
}
// 012ddea0 [D] (Active only): the force added to the accumulator. waterState / waterDistance are the boat water
// query results (012e6140). Speed limit: Backward ? MaxForwardVelocity : MaxBackwardVelocity (as decoded).
inline V3 boatForce(const BoatController& c,const Body& b,const V3& gravity){
    const float speed=length(b.vel);
    const float limit=c.backward?c.maxForwardVelocity:c.maxBackwardVelocity;
    const float d=b.waterDistance;
    if(b.waterState==0)return gravity;                                         // out of the water: falls (+0x34 -> gravity)
    if(b.waterState==2){
        if(c.forward!=c.backward){                                             // thrust along +-ForwardDirection
            const V3 f=c.forward?c.forwardDirection:neg(c.forwardDirection);
            const V3 dir=towardsSurface(normalize(rotate(b.rotation,f)),d);  // 0125e0b0 full engine rotation
            return swimdev::velocityForce(c.base,dir,limit,b.vel,c.dt,c.maxAcceleration);
        }
        // Neither or both: brake to the base velocity (target speed 0; the direction is computed but has no effect).
        const V3 src=speed>9.999999747378752e-05f?b.vel:c.base;
        const float l=length(src);if(!(l>0.0f))return {};
        const float inv=1.0f/l;const V3 dir=towardsSurface(V3{src[0]*inv,src[1]*inv,src[2]*inv},d);
        return swimdev::velocityForce(c.base,dir,0.0f,b.vel,c.dt,c.maxAcceleration);
    }
    // Other states (1 touching, 3 submerged).
    if(!(d<-c.maxDistFromSurface) && !(c.maxDistFromSurface<d)){
        const V3 dir=d>0.0f?neg(kUp):kUp;                                      // back to the surface at the speed limit, max 100
        return swimdev::velocityForce(c.base,dir,limit,b.vel,c.dt,100.0f);
    }
    if(!(speed>9.999999747378752e-05f))return {};
    const V3 dir=mul(normalize(b.vel),-1.0f);                                  // far from the surface: against the motion
    return swimdev::velocityForce(c.base,dir,limit,b.vel,c.dt,c.maxAcceleration);
}
// 012ddd30 [D] (vtbl+0x20): force + steering (012ddea0, Active only), external force event -> accumulator cleared,
// 0136a120 with the step, no input and |v| < 1e-4 -> next velocity 0, accumulator cleared. Returns true and the next
// rotation when the controller steered (Active).
inline bool boatStep(BoatController& c,Body& b,const V3& gravity,float dt,Q4& next){
    bool turned=false;
    if(c.active){b.force=add(b.force,boatForce(c,b,gravity));next=boatTurn(c,b);turned=true;}
    if(b.externalForce)b.force={};
    Simulation::integrate(b,dt);
    if(!c.anyInput() && 9.999999747378752e-05f>length(b.vel))b.nextVel={};
    b.force={};
    return turned;
}
// 012df840 [D] (vtbl+0x2c, shared with the swim controller): Rest at the surface with no base velocity.
inline void boatRest(const BoatController& c,const Body& b,bool& stable,bool& rest){
    if(b.waterState==2 && !(std::fabs(b.waterDistance)>0.01f) && within(c.base,9.999999974752427e-07f)){
        rest=true;stable=!swimdev::movableContact(b);   // [I] the second list (+0xa0) of 012df840 is empty in this port
        return;
    }
    stable=false;rest=false;
}
// ---------------------------------------------------------------- 013d48b0 [D]: boat direction under contact planes
// Used by 0133ec20 instead of 013d3f10 for boats (both the penetration and the blocking-hit case). Candidates: per normal
// the horizontal tangent cross(up, n) turned towards p, + (n + up) 1e-5, normalized when longer than 1e-5, kept when
// n·c >= 0 and c·p >= 0; p itself when includeP. Valid = no normal opposes it; the valid one most aligned with p wins.
inline bool boatConstrain(const std::vector<V3>& normals,const V3& p,bool includeP,V3& out){
    constexpr float eps=9.999999747378752e-06f;   // 016244d4
    std::vector<V3> candidates;
    for(const auto& n:normals){
        V3 c=cross(kUp,n);
        if(0.0f>dot(p,c))c=neg(c);
        c={(n[0]+kUp[0])*eps+c[0],c[1]+(n[1]+kUp[1])*eps,c[2]+(n[2]+kUp[2])*eps};
        if(!(std::fabs(length(c))>eps))continue;
        c=normalize(c);
        if(!(0.0f>dot(n,c)) && !(dot(c,p)<0.0f))candidates.push_back(c);
    }
    if(includeP)candidates.push_back(p);
    std::vector<V3> valid;
    for(const auto& c:candidates){bool ok=true;for(const auto& n:normals)if(0.0f>dot(n,c)){ok=false;break;}if(ok)valid.push_back(c);}
    if(valid.empty()){out=p;return false;}
    float best=-kFltMax;size_t index=0;
    for(size_t i=0;i<valid.size();++i){const float s=dot(valid[i],p);if(best<s){best=s;index=i;}}
    out=valid[index];return true;
}
// ---------------------------------------------------------------- 013d9160 [D]: pair filter of a boat-controller body
// The moving body's controller has type 8 (vtbl+0x1c = 01271bf0): static/spawnable objects whose bounding radius
// (other +0x10 -> +0x20; port: the shape bound radius [I]) is below MinObjectCollisionRadius, ladders, characters, mounts,
// small boats and elevators are not collided with; a LargeBoat ignores MediumBoats.
inline bool boatPairSkip(float minObjectCollisionRadius,uint32_t selfType,const StaticObject& o){
    const uint32_t t=o.physicsType;
    if((t==type_bits::staticObject || t==type_bits::spawnable) && o.shape && minObjectCollisionRadius>o.shape->boundRadius)return true;
    if(t==type_bits::ladder || t==type_bits::character || t==type_bits::mount || t==type_bits::smallBoat || t==type_bits::elevator)return true;
    return selfType==type_bits::largeBoat && t==type_bits::mediumBoat;
}
// ---------------------------------------------------------------- boat water query 012e6140 [D]
// Thirteen probes (static table 019c65b8: centre, (+-0.25, +-0.25), (+-0.75, +-0.75), (0, +-1), (+-1, 0) in x/z, not
// rotated with the boat) cast 2R down from position + (0, R, 0) against every liquid / river / waterfall object near the
// body; hits with a normal y >= 0.5 are averaged (depth = t - R, negative below the surface).
struct BoatWaterStats {uint64_t queries=0,hits=0;};
// One ray against one static object (the per-object part of swimdev::rayStatic; scheme vtbl+0x54 mode 1 [I both faces]).
inline bool rayObject(const StaticObject& o,const V3& origin,const V3& dir,float length,swimdev::RayHit& hit){
    hit=swimdev::RayHit{};
    if(!o.shape || o.shape->kind==scheme_kind::dummy)return false;
    const V3 lo=o.toLocal(sub(origin,fvec(o.fixed))),ld=o.toLocal(dir);
    if(o.shape->mesh){
        const V3 le=add(lo,mul(ld,length));
        const std::array<float,6> lb{std::min(lo[0],le[0]),std::min(lo[1],le[1]),std::min(lo[2],le[2]),std::max(lo[0],le[0]),std::max(lo[1],le[1]),std::max(lo[2],le[2])};
        o.shape->mesh->query(lb,[&](uint32_t item){
            std::array<V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;
            const V3 e1=sub(t[1],t[0]),e2=sub(t[2],t[0]),p=cross(ld,e2);const float det=dot(e1,p);
            if(std::fabs(det)<1e-12f)return;
            const float inv=1.0f/det;const V3 s=sub(lo,t[0]);const float u=dot(s,p)*inv;if(u<0.0f||u>1.0f)return;
            const V3 q=cross(s,e1);const float v=dot(ld,q)*inv;if(v<0.0f||u+v>1.0f)return;
            const float d=dot(e2,q)*inv;if(d<0.0f||d>length||!(d<hit.t))return;
            hit.t=d;hit.object=&o;hit.feature=item;hit.tri=t;hit.sphere=false;
        });
    }else{
        for(uint32_t k=0;k<o.shape->spheres.size();++k){
            const auto& sp=o.shape->spheres[k];const V3 m=sub(lo,sp.c);const float b=dot(m,ld),c=dot(m,m)-sp.r*sp.r;
            if(c>0.0f && b>0.0f)continue;const float disc=b*b-c;if(disc<0.0f)continue;
            float d=-b-std::sqrt(disc);if(d<0.0f)d=0.0f;if(d>length||!(d<hit.t))continue;
            hit.t=d;hit.object=&o;hit.feature=k;hit.sphere=true;hit.sphereNormal=normalize(add(m,mul(ld,d)));
        }
    }
    return hit.object!=nullptr;
}
inline void boatWaterQuery(const StaticScene& scene,const Simulation::Settings& s,Body& b,WaterInfo& info,BoatWaterStats* stats=nullptr){
    if(stats)++stats->queries;
    info.normal=kUp;info.flow={};                                   // 012e67c0 before the boat branch
    b.waterResource=-1;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterState=0;   // 012e6140 start
    // R = max(|Touching|, |Submerged|, MaxCatchUp * MaxVelocity * step) + 1 (as 012e67c0; x87 product).
    const float a=static_cast<float>(static_cast<double>(s.maxVelocity)*static_cast<double>(static_cast<uint32_t>(s.maxCatchUp))*static_cast<double>(static_cast<float>(s.step)));
    const float at=std::fabs(b.water.touching),as=std::fabs(b.water.submerged);
    float m=at>as?at:as;if(!(m>a))m=a;
    const float r=m+1.0f;
    static constexpr std::array<std::array<float,3>,13> offsets{{{0.0f,0.0f,0.0f},{0.25f,0.0f,0.25f},{0.25f,0.0f,-0.25f},{-0.25f,0.0f,0.25f},
        {-0.25f,0.0f,-0.25f},{0.75f,0.0f,0.75f},{0.75f,0.0f,-0.75f},{-0.75f,0.0f,0.75f},{-0.75f,0.0f,-0.75f},{0.0f,0.0f,1.0f},{0.0f,0.0f,-1.0f},
        {1.0f,0.0f,0.0f},{-1.0f,0.0f,0.0f}}};
    const V3 p=fvec(b.cur);
    // Candidates: objects of the sphere trees within (p, R) (port: grid box p +- R [I]); liquid 2, river 8 or waterfall 4.
    const std::array<float,6> box{p[0]-r,p[1]-r,p[2]-r,p[0]+r,p[1]+r,p[2]+r};
    const Fix3 up=Fix3{truncF(0.0f*kFix),truncF(kFix*r),truncF(0.0f*kFix)};
    const V3 down=neg(kUp);const float len=r*2.0f;
    uint32_t count=0;float sum=0.0f;int32_t resource=-1;
    scene.query(box,[&](const StaticObject& o){
        if(!o.enabled)return;
        const uint32_t t=o.physicsType;if(t!=type_bits::liquid && t!=type_bits::river && t!=type_bits::waterfall)return;
        for(const auto& off:offsets){
            const Fix3 of{truncF(off[0]*kFix),truncF(off[1]*kFix),truncF(kFix*off[2])};
            const V3 start=fvec(fadd(fadd(b.cur,up),of));
            swimdev::RayHit h;if(!rayObject(o,start,down,len,h))continue;
            if(!(swimdev::hitNormal(h)[1]>=0.5f))continue;              // 01391180 normal, 01624318
            ++count;sum=(h.t-r)+sum;resource=o.resourceType;          // hit object +0xdc
        }
    });
    if(!count)return;
    if(stats)++stats->hits;
    const float avg=sum/static_cast<float>(count);
    b.waterDistance=b.water.floating+avg;
    b.originWaterDistance=b.boundCenter[1]+b.waterDistance;
    b.waterResource=resource;
    if(avg>-b.water.touching){b.waterState=0;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterResource=-1;}
    else if(avg>-b.water.surface)b.waterState=1;
    else if(avg>-b.water.submerged)b.waterState=2;
    else{b.waterState=3;b.waterDistance=-kFltMax;b.originWaterDistance=-kFltMax;}
}
// ---------------------------------------------------------------- rotation sweep 0133d640 [D] (012e5ae0 [G], 013d9160 [D])
// Boats keep their rotation in the sweeps (013d9160 skips the identity-rotation 013d8f60 for 0133b7e0 types): the body
// spheres (unrotated template) are swept at the current position from the current rotation to the next one, ignore
// mask 2 (liquids; waterfalls are never swept, rivers only with CollideLiquids). The port sweeps the sphere centres along
// the straight line between the two rotations [I: per-pair 013d9080/vtbl+0x30 not decoded].
struct RotationSweep {bool any=false;float toi=kFltMax;bool hit=false,pen=false;Contact contact;std::vector<Contact> pens;};
inline Contact boatContact(const StaticObject& o,uint32_t sphere,uint32_t feature,const V3& localNormal){   // as Simulation::contactFor
    Contact c;c.other=o.key;c.otherType=o.physicsType;c.otherResource=o.resourceType;c.sphere=sphere;c.feature=feature;
    c.normal=normalize(o.toWorldDir(normalize(localNormal)));c.otherRepulseMin=o.repulseMin;c.otherRepulseMax=o.repulseMax;c.otherPushScale=o.pushScale;return c;
}
inline void rotationSweep(const StaticScene& scene,const Body& b,const std::vector<Sphere>& spheres,const Q4& from,const Q4& to,
                          const std::function<bool(const StaticObject&)>& skip,RotationSweep& out){
    out=RotationSweep{};
    if(!b.collisionEnabled || spheres.empty())return;
    std::vector<V3> s0,s1;s0.reserve(spheres.size());s1.reserve(spheres.size());
    const V3 p=fvec(b.cur);std::array<float,6> box{kFltMax,kFltMax,kFltMax,-kFltMax,-kFltMax,-kFltMax};
    for(const auto& sp:spheres){
        s0.push_back(rotate(from,sp.c));s1.push_back(rotate(to,sp.c));
        for(const V3& c:{s0.back(),s1.back()})for(size_t i=0;i<3;++i){box[i]=std::min(box[i],p[i]+c[i]-sp.r-0.01f);box[i+3]=std::max(box[i+3],p[i]+c[i]+sp.r+0.01f);}
    }
    bool penFound=false;
    scene.query(box,[&](const StaticObject& o){
        if(!o.enabled || o.physicsType==type_bits::waterfall)return;
        if(!b.collideLiquids && (o.physicsType==type_bits::liquid || o.physicsType==type_bits::river))return;
        if(o.physicsType&type_bits::liquid)return;                                    // ignore mask 2 (0133d7b8)
        if(skip && skip(o))return;
        if(!o.shape || o.shape->kind==scheme_kind::dummy)return;
        float pairToi=1.0f;bool pairHit=false,pairPen=false;Contact pairContact;   // pair info starts with toi 1.0
        for(uint32_t si=0;si<spheres.size();++si){
            const V3 start=o.local(b.cur,s0[si]),end=o.local(b.cur,s1[si]),d=sub(end,start);
            const float rr=spheres[si].r,r2=rr*rr;bool found=false;float best=pairToi;uint32_t bestFeature=0;V3 bestNormal{};
            if(o.shape->mesh){
                const float g=rr*1.1f;
                const std::array<float,6> lb{std::min(start[0],end[0])-g,std::min(start[1],end[1])-g,std::min(start[2],end[2])-g,
                    std::max(start[0],end[0])+g,std::max(start[1],end[1])+g,std::max(start[2],end[2])+g};
                o.shape->mesh->query(lb,[&](uint32_t item){
                    std::array<V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;V3 n{};float pd=0.0f;if(!planeOf(t,n,pd))return;
                    TriResult res;res.t=best;sweepTriangle(start,d,rr,r2,t,n,pd,res);
                    if(res.type==1){out.pens.push_back(boatContact(o,si,item,res.normal));if(!res.movingAway){pairPen=true;pairHit=false;}}
                    else if(res.type==2 && !pairPen && res.t<best){best=res.t;found=true;bestFeature=item;bestNormal=res.normal;}
                });
            }else{
                for(uint32_t k=0;k<o.shape->spheres.size();++k){
                    const auto& os=o.shape->spheres[k];const float rs=rr+os.r;const V3 m=sub(start,os.c);const float cc=dot(m,m)-rs*rs;
                    if(cc<=0.0f){const bool away=dot(m,d)>=0.0f;out.pens.push_back(boatContact(o,si,k,m));if(!away){pairPen=true;pairHit=false;}continue;}
                    float x1=0.0f,x2=0.0f;if(quadratic(dot(d,d),dot(m,d)*2.0f,cc,x1,x2)>=1 && 0.0f<x1 && x1<=1.0f && !pairPen && x1<best){
                        best=x1;found=true;bestFeature=k;bestNormal=add(m,mul(d,x1));}
                }
            }
            if(found && !pairPen){pairHit=true;pairToi=best;pairContact=boatContact(o,si,bestFeature,bestNormal);}
        }
        // 012e5ae0 selection: the first penetration wins; otherwise the earliest blocking hit.
        if(penFound)return;
        if(pairPen){penFound=true;out.any=true;out.pen=true;out.hit=false;out.toi=pairToi;return;}
        if(!pairHit)return;
        if(out.any && !(pairToi<out.toi))return;
        out.any=true;out.hit=true;out.toi=pairToi;out.contact=pairContact;
    });
}
// Simulation::addContact without the statistics (0133c0c0 / 0133c1a0): persistent per (other, sphere, feature).
inline void addContact(Body& b,Contact c,int32_t step){
    c.step=step;
    for(auto& e:b.contacts)if(e.other==c.other && e.otherDynamic==c.otherDynamic && e.sphere==c.sphere && e.feature==c.feature){e=c;return;}
    if(b.contacts.empty() && !b.hasContacts)b.hasContacts=true;
    b.contacts.push_back(c);
}
// 0133d640 [D]: the engine rotation after the rotation sweep. Penetration contacts are added; no blocking pair (or
// toi > 1) -> the next rotation (normalized); a blocking hit -> its contact and slerp(current, next, toi * 0.999)
// (016246c4); a penetration pair -> the current rotation is kept.
inline Q4 sweptRotation(const StaticScene& scene,Body& b,const std::vector<Sphere>& spheres,const Q4& next,int32_t step,
                        const std::function<bool(const StaticObject&)>& skip){
    const Q4 cur=qnormalize(b.rotation);
    RotationSweep r;rotationSweep(scene,b,spheres,cur,next,skip,r);
    for(auto& c:r.pens)addContact(b,c,step);                                        // 0133c1c0
    if(!r.any || r.toi>1.0f)return qnormalize(next);                                // 0133d8e0
    if(r.hit){addContact(b,r.contact,step);return qslerp(cur,next,r.toi*0.9990000128746033f);}   // 0133d86c (0125cbc0 [I] copy)
    return cur;                                                                     // 0133d8cb
}
// Body spheres of a boat in world orientation (the port's Simulation sweeps unrotated spheres; boats are rotated by the
// original, 013d9160): template centres rotated by the engine rotation.
inline void orientSpheres(Body& b,const std::vector<Sphere>& tmpl,const Q4& q){
    b.spheres.resize(tmpl.size());
    for(size_t i=0;i<tmpl.size();++i){b.spheres[i].c=rotate(q,tmpl[i].c);b.spheres[i].r=tmpl[i].r;}
}
}
