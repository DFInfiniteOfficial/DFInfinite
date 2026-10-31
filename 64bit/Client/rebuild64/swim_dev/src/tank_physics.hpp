#pragma once
// SFTankPhysicsController (request 0x270, Java hxj / kwb: the land vehicles "warhulks", landvehicleinfolist.xml
// SFTank* keys) of the x64 SFMiddleWare (swim_dev, isolated layer). Recovered from the UNPATCHED
// sfmiddleware_backup_pre_borderless.dll. Disassembly dumps: swim_dev/evidence/ 012e0600 (ctor), 012e0820 (step),
// 012e17a0 / 012e0c30 (turn), 012e18e0 / 012e72f0 (ground tilt targets), 012e15f0 / 012e0e90 / 012e13c0 /
// 0125f160 / 012e1070 / 012e0f30 (drive force), 012e09a0 (post), 012e0a40 (frame reset), 012e0a60 / 013d7ec0
// (vtbl+8 rocking), 012e0b80 (attach), 012e0bd0 (rest). Tags: [D] disassembly, [G] Ghidra only, [I] inference.
#include "swim_physics.hpp"
namespace df64::phys::tankdev {
using swimdev::Euler;
// ---------------------------------------------------------------- SFTankPhysicsController (ctor 012e0600 [D], vtbl 01611ce0, size 0x138)
struct TankController {
    bool active=false;                                        // +0x08
    V3 base{};                                                // +0x20 (SFPhysicsController base velocity; no tank reader)
    float dt=0.04f;                                           // +0x30 simulation step (+0x20 of the simulation) at creation
    float unk88=kFltMax;                                      // +0x88 (no reader found)
    float steer=0.0f;                                         // +0x90 turn state, -1 (left) .. 1 (right)
    double lastRock=0.0,lastTurn=0.0;                         // +0x98, +0xa0
    float unkA8=0.0f;                                         // +0xa8 (zeroed by attach, no reader found)
    // 013d7ec0 spring block at +0xb8: stiffness, damping, targets (+0xc0 pitch, +0xc4 roll), state, velocity.
    struct Spring {float k=25.0f,c=6.0f;std::array<float,2> target{},pos{},vel{};} rock;
    bool reverse=false;                                       // +0xd8 driving backwards
    bool forward=false,backward=false,right=false,left=false; // +0xfc..+0xff
    float yawOrientation=0.0f,turnRadius=1.0f;                // +0x100, +0x104
    float accelerationRate=2.0f,decelerationRate=3.0f,rollToRestDecelerationRate=3.0f;   // +0x108, +0x10c, +0x110
    float backwardSpeedMultiplier=0.75f;                      // +0x114
    float velocityMultiplierThresholdAngle=0.4f,velocityMultiplierBoostFactor=0.3f;      // +0x118, +0x11c
    float maxPitchRockAngle=0.7853982f,maxRollRockAngle=0.7853982f;                      // +0x120, +0x124
    float minObjectCollisionRadius=3.0f;                      // +0x128 (no reader in the controller functions)
    float turnAccelerationRate=0.95f,turnDecelerationRate=0.55f;                         // +0x12c, +0x130
    float minTurnSpeed=0.75f;                                 // +0x134 (no request field)
    void resetInput(){forward=backward=right=left=false;}    // 012e0a40 (vtbl+0x28)
    void attachReset(){rock.target={0.0f,0.0f};lastRock=0.0;lastTurn=0.0;unkA8=0.0f;resetInput();}   // 012e0b80 (vtbl+0x14)
};
inline Q4 qnormalize(Q4 q){   // 0143130e D3DXQuaternionNormalize
    const float l=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);
    if(l>0.0f){const float inv=1.0f/l;q={q[0]*inv,q[1]*inv,q[2]*inv,q[3]*inv};}
    return q;
}
// 012e0c30 [D]: steering state update and yaw change for time t at speed. Right (or Left while only reversing) turns
// the state up at TurnAccelerationRate (x2 when it points the other way), otherwise it decays at
// TurnDecelerationRate. Yaw change = 2 asin(clamp(max(speed, 0.75) t, 0, TurnRadius) / TurnRadius / 2) * state
// (the angle of a chord of that length on the turn circle; [I] 015215d0 is the CRT x87 asin intrinsic).
inline float tankYawDelta(TankController& c,float t,float speed){
    const bool f=c.forward,bk=c.backward,r=c.right,l=c.left;
    const bool up=(!bk && r && !l) || (!f && bk && !r && l);
    const bool down=!up && ((!bk && !r && l) || (!f && bk && r && !l));
    if(up)c.steer=c.turnAccelerationRate*(0.0f>c.steer?2.0f:1.0f)*t+c.steer;
    else if(down)c.steer=c.steer-c.turnAccelerationRate*(c.steer>0.0f?2.0f:1.0f)*t;
    else{
        const int32_t sign=c.steer<0.0f?-1:1;
        float a=c.turnDecelerationRate*t;const float m=std::fabs(c.steer);
        if(0.0f>a)a=0.0f;else if(a>m)a=m;
        c.steer=c.steer-static_cast<float>(sign)*a;
    }
    if(-1.0f>c.steer)c.steer=-1.0f;else if(c.steer>1.0f)c.steer=1.0f;
    float x=(speed>c.minTurnSpeed?speed:c.minTurnSpeed)*t;
    if(0.0f>x)x=0.0f;else if(x>c.turnRadius)x=c.turnRadius;
    const double s=static_cast<double>(x)/static_cast<double>(c.turnRadius)*0.5;
    const double a=std::asin(s)*static_cast<double>(c.steer);
    return static_cast<float>(a+a);
}
// 012e17a0 [D]: with contacts only, t = min(now - lastTurn, 2 dt); rotation = YPR(yaw + delta, pitch, roll).
inline std::optional<Q4> tankTurn(TankController& c,const Body& b,double now){
    if(b.contacts.empty())return std::nullopt;
    const float frame=static_cast<float>(now-c.lastTurn);const float cap=c.dt*2.0f;
    const float t=cap>frame?frame:cap;
    c.lastTurn=now;
    if(0.0f>=t)return std::nullopt;
    const V3& v=b.vel;const float speed=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);
    const float delta=tankYawDelta(c,t,speed);
    const Euler e=swimdev::eulerOf(b.rotation);
    return qnormalize(swimdev::qypr(e.yaw+delta,e.pitch,e.roll));
}
// 012e0e90 [D]: heading direction (0,0,-1) turned by yaw, negated while reversing.
inline V3 tankHeading(const TankController& c,float yaw){
    V3 h=rotate(swimdev::qypr(yaw,0.0f,0.0f),V3{0.0f,0.0f,-1.0f});
    if(c.reverse)h={h[0]*-1.0f,h[1]*-1.0f,h[2]*-1.0f};
    return h;
}
// 012e13c0 [D]: dir constrained (013d3f10, eps 0.02) by the contact planes it does not run along away from.
inline bool tankGroundDir(const Body& b,const V3& d,V3& out){
    std::vector<V3> kept;
    for(const auto& ct:b.contacts){
        const V3& n=ct.normal;const float k=d[0]*n[0]+d[1]*n[1]+d[2]*n[2];
        V3 r{d[0]-n[0]*k,d[1]-n[1]*k,d[2]-n[2]*k};
        const float len=std::sqrt(r[2]*r[2]+r[1]*r[1]+r[0]*r[0]);
        if(!(std::fabs(len)>9.999999747378752e-06f))continue;
        r=normalize(r);
        if(d[1]*r[1]+d[0]*r[0]+r[2]*d[2]>0.0f)kept.push_back(n);
    }
    if(kept.empty())return false;
    return constrainDirection(kept,d,false,0.02f,out);
}
// 0125f160 [D]: min / max over the contacts facing up of the slope angle of dir projected on the contact plane,
// pi/2 - acos(p.up) clamped to +-pi/2; false without such a contact.
inline bool tankSlopeRange(const Body& b,const V3& d,float& mn,float& mx){
    mn=kFltMax;mx=-kFltMax;
    for(const auto& ct:b.contacts){
        const V3& n=ct.normal;
        if(0.0f>n[0]*kUp[0]+n[1]*kUp[1]+n[2]*kUp[2])continue;
        const float k=d[1]*n[1]+d[2]*n[2]+d[0]*n[0];
        const V3 p=normalize(V3{d[0]-n[0]*k,d[1]-n[1]*k,d[2]-n[2]*k});
        const double cs=static_cast<double>(p[1])*kUp[1]+static_cast<double>(p[2])*kUp[2]+static_cast<double>(kUp[0])*p[0];
        float a=static_cast<float>(static_cast<double>(1.5707963705062866f)-std::acos(cs));   // NaN (|cs| > 1) is ignored below
        if(-1.5707963705062866f>a)a=-1.5707963705062866f;else if(a>1.5707963705062866f)a=1.5707963705062866f;
        if(mn>a)mn=a;
        if(a>mx)mx=a;
    }
    return mn!=kFltMax && mx!=-kFltMax;
}
// 012e0f30 [D]: slope speed factor: uphill above the threshold angle down to 1 - Boost at the slope limit, downhill
// up to 1 + Boost.
inline float tankSlopeFactor(const TankController& c,float a,float limit){
    const float th=c.velocityMultiplierThresholdAngle,bo=c.velocityMultiplierBoostFactor;
    if(a>=0.0f){
        if(th>=a)return 1.0f;
        if(a>=limit)return 1.0f-bo;
        float k=(a-th)/(limit-th);if(0.0f>k)k=0.0f;else if(k>1.0f)k=1.0f;
        return 1.0f-bo*k;
    }
    if(a>=-th)return 1.0f;
    if(-limit>=a)return bo+1.0f;
    float k=static_cast<float>((static_cast<double>(std::fabs(a))-th)/(static_cast<double>(limit)-th));
    if(0.0f>k)return bo*0.0f+1.0f;
    if(k>1.0f)k=1.0f;
    return bo*k+1.0f;
}
// 012e1070 [D]: target speed along the ground direction g (h = heading). Forward accelerates (at least 0.1),
// Backward decelerates through zero into reverse (at most -0.1 once reversing), Forward while reversing brakes at
// AccelerationRate, no / both keys roll to rest at RollToRestDecelerationRate (no slope factor). The magnitude is
// capped at body MaxVelocity (x BackwardSpeedMultiplier reversing), scaled by the slope factor of g and by the
// xz alignment max(0, g.h).
inline float tankSpeed(TankController& c,const Body& b,const V3& g,const V3& h){
    const V3& v=b.vel;float s=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);
    const bool f=c.forward,bk=c.backward;bool slope=true,rev=false;
    if(!c.reverse){
        if(f && !bk){s=c.accelerationRate*c.dt+s;if(!(s>0.1f))s=0.1f;rev=0.0f>s;}
        else if(!f && bk){s=s-c.decelerationRate*c.dt;rev=0.0f>s;}
        else{s=s-c.rollToRestDecelerationRate*c.dt;slope=false;if(0.0f>s)s=0.0f;}
    }else{
        if(f && !bk){s=c.accelerationRate*c.dt-s;rev=0.0f>s;}
        else if(!f && bk){s=-s-c.decelerationRate*c.dt;if(!(-0.1f>s))s=-0.1f;rev=0.0f>s;}
        else{s=c.rollToRestDecelerationRate*c.dt-s;slope=false;if(s>0.0f)s=0.0f;else rev=0.0f>s;}
    }
    c.reverse=rev;
    float speed=std::fabs(s);                                 // 0125dd80
    const float cap=b.maxVelocity*(rev?c.backwardSpeedMultiplier:1.0f);
    if(speed>cap)speed=cap;
    if(slope){
        float mn=0.0f,mx=0.0f;
        if(!tankSlopeRange(b,g,mn,mx))mn=0.0f;
        speed=tankSlopeFactor(c,mn,b.slopeLimit)*speed;
    }
    float hx=h[0],hz=h[2],gx=g[0],gz=g[2];
    const float eps=9.999999747378752e-06f;
    if(!(eps<std::fabs(hx)) && !(eps<std::fabs(hz)))return speed;
    if(!(eps<std::fabs(gx)) && !(eps<std::fabs(gz)))return speed;
    {const float l=std::sqrt(hx*hx+hz*hz);if(l>0.0f){hx/=l;hz/=l;}}   // 01431398 D3DXVec2Normalize
    {const float l=std::sqrt(gx*gx+gz*gz);if(l>0.0f){gx/=l;gz/=l;}}
    const float d=gz*hz+gx*hx;
    return (d>0.0f?d:0.0f)*speed;
}
// 012e15f0 [D]: drive force (target g*speed reached in one step, no cap); false (-> gravity) without contacts, ground
// direction or upward contact. Forward is ignored while even the gentlest contact slope along the heading is above
// the body slope limit (+0xac).
inline bool tankDrive(TankController& c,const Body& b,V3& out){
    out={};
    if(b.contacts.empty())return false;
    const float heading=c.yawOrientation+swimdev::eulerOf(b.rotation).yaw;
    const V3 h=tankHeading(c,heading);
    V3 g{1.0f,0.0f,0.0f};
    if(!tankGroundDir(b,h,g))return false;
    float mn=0.0f,mx=0.0f;
    if(!tankSlopeRange(b,h,mn,mx))return false;
    const bool fwd=c.forward;
    if(mn>b.slopeLimit)c.forward=false;
    const float v=tankSpeed(c,b,g,h);
    c.forward=fwd;
    const float inv=1.0f/c.dt;
    out={inv*(g[0]*v-b.vel[0]),(g[1]*v-b.vel[1])*inv,(g[2]*v-b.vel[2])*inv};
    return true;
}
// 012e72f0 [D]: ground normal under the object: 13 rays (offsets -2..2 in a diamond, world axes) straight down, length
// 2, over all static objects (ignore mask 0); sum of the hit normals, normalized, up when |sum| < 1e-4.
inline V3 tankGroundNormal(const StaticScene& scene,const Fix3& position){
    static constexpr std::array<std::array<float,3>,13> offsets{{{0.0f,0.0f,-2.0f},{-1.0f,0.0f,-1.0f},{0.0f,0.0f,-1.0f},{1.0f,0.0f,-1.0f},
        {-2.0f,0.0f,0.0f},{-1.0f,0.0f,0.0f},{0.0f,0.0f,0.0f},{1.0f,0.0f,0.0f},{2.0f,0.0f,0.0f},{-1.0f,0.0f,1.0f},{0.0f,0.0f,1.0f},{1.0f,0.0f,1.0f},{0.0f,0.0f,2.0f}}};
    const V3 p=fvec(position);const V3 down=neg(kUp);V3 sum{};
    for(const auto& o:offsets){
        swimdev::RayHit hit;
        if(!swimdev::rayStatic(scene,V3{o[0]+p[0],o[1]+p[1],o[2]+p[2]},down,2.0f,0u,hit))continue;
        sum=add(sum,swimdev::hitNormal(hit));
    }
    const float l=std::sqrt(sum[2]*sum[2]+sum[1]*sum[1]+sum[0]*sum[0]);
    if(9.999999747378752e-05f>l)return kUp;
    const float inv=1.0f/l;return {inv*sum[0],inv*sum[1],inv*sum[2]};
}
// 012e18e0 [D]: rocking targets: pitch / roll of the ground plane along the body's back (0,0,1) and left (-1,0,0)
// axes (heading = YawOrientation + yaw), clamped to +-MaxPitch/RollRockAngle, then to +-pi/2; 0 when the ground
// normal does not point up.
inline float tankPlaneAngle(const V3& axis,const V3& n,float limit){
    const float d=axis[2]*n[2]+axis[1]*n[1]+axis[0]*n[0];
    const V3 p=normalize(V3{axis[0]-n[0]*d,axis[1]-n[1]*d,axis[2]-n[2]*d});
    float cs=p[1]*kUp[1]+p[2]*kUp[2]+p[0]*kUp[0];
    if(-1.0f>cs)cs=-1.0f;else if(cs>1.0f)cs=1.0f;
    const float a=static_cast<float>(static_cast<double>(1.5707963705062866f)-std::acos(static_cast<double>(cs)));
    return -limit>a?-limit:(a>limit?limit:a);
}
inline void tankTiltTargets(TankController& c,const StaticScene& scene,const Body& b){
    const V3 n=tankGroundNormal(scene,b.cur);
    float pitch=0.0f,roll=0.0f;
    if(n[1]>0.0f){
        const Q4 q=swimdev::qypr(c.yawOrientation+swimdev::eulerOf(b.rotation).yaw,0.0f,0.0f);
        pitch=tankPlaneAngle(rotate(q,V3{0.0f,0.0f,1.0f}),n,c.maxPitchRockAngle);
        roll=tankPlaneAngle(rotate(q,V3{-1.0f,0.0f,0.0f}),n,c.maxRollRockAngle);
    }
    constexpr float h=1.5707963705062866f;
    c.rock.target={-h>pitch?-h:(pitch>h?h:pitch),-h>roll?-h:(roll>h?h:roll)};
}
// 013d7ec0 [D]: damped spring of the pitch / roll state towards the targets, state clamped to +-pi/2.
inline std::array<float,2> tankSpring(TankController::Spring& s,float t){
    const float d0=(s.pos[0]-s.target[0])*s.k,d1=(s.pos[1]-s.target[1])*s.k,nc=-s.c;
    const float a0=(s.vel[0]*nc-d0)*t,a1=(s.vel[1]*nc-d1)*t;
    s.vel[0]=s.vel[0]+a0;s.vel[1]=s.vel[1]+a1;
    s.pos[0]=s.pos[0]+s.vel[0]*t;s.pos[1]=s.pos[1]+s.vel[1]*t;
    constexpr float h=1.5707963705062866f;
    for(auto& p:s.pos){if(-h>p)p=-h;else if(p>h)p=h;}
    return s.pos;
}
// 012e0820 [D] (vtbl+0x20). Returns the turned rotation (written to the engine object) when 012e17a0 turned it.
inline std::optional<Q4> tankStep(TankController& c,Body& b,const StaticScene& scene,const V3& gravity,double now){
    if(!c.active)return std::nullopt;                         // inactive: nothing (no integration)
    if(b.waterState==2 || b.waterState==3){                   // in water: stop dead (next = cur, no velocity)
        b.force={};b.next=b.cur;b.nextVel={};
        return std::nullopt;
    }
    const auto q=tankTurn(c,b,now);
    if(q)b.rotation=*q;
    tankTiltTargets(c,scene,b);
    V3 drive{};
    if(tankDrive(c,b,drive))b.force=add(b.force,drive);else b.force=add(b.force,gravity);
    Simulation::integrate(b,c.dt);
    b.force={};
    return q;
}
// 012e0a60 [D] (vtbl+8, once per frame): turn (012e17a0 with the frame time), then for t = min(now - lastRock,
// 2 dt) > 0 the rocking spring; rotation = YPR(yaw, spring pitch, spring roll). The object pose is then written
// back (012e5780).
inline std::optional<Q4> tankFrame(TankController& c,Body& b,double now){
    if(!c.active)return std::nullopt;
    std::optional<Q4> out=tankTurn(c,b,now);
    if(out)b.rotation=*out;
    const double diff=now-c.lastRock;const double cap=static_cast<double>(c.dt)+static_cast<double>(c.dt);
    const double t=cap>diff?diff:cap;
    c.lastRock=now;
    if(t>0.0){
        const Euler e=swimdev::eulerOf(b.rotation);
        const auto pr=tankSpring(c.rock,static_cast<float>(t));
        out=swimdev::qypr(e.yaw,pr[0],pr[1]);                 // 0125cbc0 copy (not normalized)
        b.rotation=*out;
    }
    return out;
}
// 012e0bd0 [D] (vtbl+0x2c): grounded (0125ebf0) and not steering -> Stable = Rest = 1, else 0 / 0.
inline void tankRest(const TankController& c,const Body& b,bool& stable,bool& rest){
    if(Simulation::grounded(b) && !(std::fabs(c.steer)>9.999999974752427e-07f)){stable=true;rest=true;return;}
    stable=false;rest=false;
}
}
