#pragma once
// Mount controllers of the x64 SFMiddleWare (swim_dev, isolated layer): SFHorsePhysicsController (request 0x1a1,
// vtbl 01611b2c) and SFHoverPhysicsController (request 0x203, vtbl 01611bec). Recovered from the UNPATCHED
// sfmiddleware_backup_pre_borderless.dll; dumps in swim_dev/evidence/<addr>.asm. Tags: [D] disassembly, [G] Ghidra
// only, [I] inference. The walk-controller helpers this layer shares with physics_sim.hpp are the SAME original
// functions (013d4e40 attenuation, 013d4ef0 alignment, 013d3f10 constraint, 0125ebf0 grounded, 0136a5b0 friction,
// 0136a120 integrator, 0133e8c0 stick); the private ones are re-stated here verbatim from physics_sim.hpp.
// Precision: the x87 parts of the original (asin/acos, the target-speed product) are evaluated in double [I].
#include "swim_physics.hpp"
#include <cmath>
#include <optional>
namespace df64::phys::mountdev {
using swimdev::qypr;using swimdev::eulerOf;
// D3DXQuaternionNormalize (0143130e).
inline Q4 qnormalize(const Q4& q){
    const float l=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);if(!(l>0.0f))return q;
    const float inv=1.0f/l;return {q[0]*inv,q[1]*inv,q[2]*inv,q[3]*inv};
}
// 013d4e40 [D] (same function as the walk controller, physics_sim.hpp Simulation::attenuation).
inline float attenuation(float angle,float limit,float start,float end){
    const float s=limit*start;
    if(angle>=0.0f){if(s>=angle)return 1.0f;if(angle>limit)return end;return (angle-s)/(limit-s)*(end-1.0f)+1.0f;}
    if(angle>-s)return 1.0f;if(-limit>angle)return 2.0f-end;
    return 2.0f-((std::fabs(angle)-s)/(limit-s)*(end-1.0f)+1.0f);
}
// 013d4ef0 [D] (same function as Simulation::alignment).
inline float alignment(const V3& push,const V3& ground){
    const float la=std::sqrt(push[2]*push[2]+push[0]*push[0]);if(9.999999747378752e-06f>la)return 0.0f;
    const float lb=std::sqrt(ground[0]*ground[0]+ground[2]*ground[2]);if(9.999999747378752e-06f>lb)return 0.0f;
    const float d=(ground[2]*(1.0f/lb))*(push[2]*(1.0f/la))+(1.0f/lb)*ground[0]*(push[0]*(1.0f/la));
    return d>0.0f?d:0.0f;
}
// ================================================================ SFHorsePhysicsController (ctor 012d8370 [D])
struct HorseController {
    bool active=false;                                        // +0x08
    float dt=0.04f;                                           // +0x30 (XMM1 at construction = step time [I], as walk)
    float throttle=0.0f,turn=0.0f;                            // +0x38 speed ramp, +0x3c turn rate (both in [-1,1])
    float yawOrientation=0.0f;                                // +0x40 YawOrientation         (0x200)
    float turnRadius=2.0f;                                    // +0x44 TurnRadius             (0x100)
    float leanAngle=0.25f;                                    // +0x48 LeanAngle              (0x400)
    float jumpHeight=1.0f;                                    // +0x4c JumpHeight             (0x800)
    float fallSteeringAcceleration=1.0f;                      // +0x50                        (0x1000)
    float fallSteeringMaxVelocity=1.0f;                       // +0x54                        (0x2000)
    float pitchSpeedStartAttenuateAngle=0.3f;                 // +0x58                        (0x4000)
    float pitchSpeedEndAttenuation=0.7f;                      // +0x5c ...FactorOfMaxSpeed    (0x8000)
    float loosingControlVelocityFactor=1.2f;                  // +0x60 ...FactorOfMaxSpeed    (0x10000)
    float timeFromZeroToMaxSpeed=0.6f;                        // +0x64                        (0x20000)
    float timeFromMaxToZeroSpeed=0.4f;                        // +0x68                        (0x40000)
    float timeToMaxTurnRate=0.2f;                             // +0x6c                        (0x80000)
    float maxYawSlideAngle=0.5235988f;                        // +0x70 (0x100000) [D: no reader in the step/frame helpers]
    float turnAttenuationFactor=0.3f;                         // +0x74                        (0x200000)
    bool forward=false,backward=false,right=false,left=false,jump=false;   // +0x78 +0x79 +0x7a +0x7b +0x7c
    // +0x80 embedded SFPhysicsContactAngleSensor (vtbl 01608a24): +0xd4 yaw offset (0, no writer found),
    // +0xd8 pitch rate 0.5, +0xdc target pitch, +0xe0 pitch, +0xe4 lean rate 0.5, +0xe8 target lean, +0xec lean.
    float sensorYaw=0.0f,pitchRate=0.5f,targetPitch=0.0f,pitch=0.0f,leanRate=0.5f,targetLean=0.0f,lean=0.0f;
    double lastLean=0.0,lastTurn=0.0;                         // +0xf0, +0xf8 (game time of the last update)
    void resetInput(){forward=backward=right=left=jump=false;}   // 012d88a0 (vtbl+0x28)
    // 012d8940 (vtbl+0x14): sensor/lean state, timers, ramps.
    void attach(){targetPitch=pitch=targetLean=lean=0.0f;lastLean=lastTurn=0.0;throttle=turn=0.0f;}
};
// 012d8a10 / 012d8da0 [D]: (0,0,-1) turned by YawOrientation + the object's yaw.
inline V3 horseForward(const HorseController& c,const Body& b){
    return rotate(qypr(c.yawOrientation+eulerOf(b.rotation).yaw,0.0f,0.0f),V3{0.0f,0.0f,-1.0f});
}
// 012d8ae0 [D]: throttle ramp from Forward/Backward and the forward speed vf.
inline void horseSpeedRamp(HorseController& c,float vf){
    float& t=c.throttle;
    if(c.forward && !c.backward){
        if(0.1f>=vf && 0.0f>t)t=0.0f;                          // pressing forward while still going backwards
        t=c.dt/c.timeFromZeroToMaxSpeed+t;
    }else if(!c.forward && c.backward){
        if(vf>=-0.1f && t>0.0f)t=0.0f;
        t=t-c.dt/c.timeFromZeroToMaxSpeed;
    }else if(t>=0.0f){
        const float s=c.dt/c.timeFromZeroToMaxSpeed;t=t-(t>s?s:t);   // [D] the positive decay uses +0x64 as well
    }else{
        const float s=c.dt/c.timeFromMaxToZeroSpeed;t=(-t>s?s:-t)+t;
    }
    if(-1.0f>t)t=-1.0f;else if(t>1.0f)t=1.0f;
}
// 012d8a10 [D]: speed ramp, only while grounded.
inline void horseRamp(HorseController& c,const Body& b,bool grounded){
    const V3 f=horseForward(c,b);
    if(grounded)horseSpeedRamp(c,b.vel[1]*f[1]+b.vel[2]*f[2]+b.vel[0]*f[0]);
}
// Decay towards zero by s (012d8c00 / 012d97d0 shared shape).
inline float decay(float v,float s){if(v>=0.0f)return v-(v>s?s:v);return (-v>s?s:-v)+v;}
// 012d8c00 [D]: grounded turn ramp from Right/Left, then clamp; Jump zeroes it.
inline void horseTurnRampGround(HorseController& c,float elapsed){
    float& r=c.turn;const float s=elapsed/c.timeToMaxTurnRate;
    if(c.right && !c.left)r=s+r;
    else if(!c.right && c.left)r=r-s;
    else r=decay(r,s);
    if(-1.0f>r)r=-1.0f;else if(r>1.0f)r=1.0f;
    if(c.jump)r=0.0f;
}
// 012d8ce0 [D]: yaw step of a turn on a circle of TurnRadius: 2 asin(arc / 2R) * turn, arc = max(speed, 2|turn|) * elapsed
// clamped to [0, R]; negated while reversing.
inline float horseYawDelta(const HorseController& c,float speed,float elapsed){
    const float t=c.turn,a=std::fabs(t);
    if(9.999999747378752e-06f>=a)return 0.0f;
    const float x=a*2.0f;float arc=(speed>x?speed:x)*elapsed;
    const float r=c.turnRadius;
    if(0.0f>arc)arc=0.0f;else if(arc>r)arc=r;
    float d=static_cast<float>(std::asin(static_cast<double>(arc)/static_cast<double>(r)*0.5)*static_cast<double>(t)*2.0);
    if(0.0f>c.throttle)d=-d;
    return d;
}
// 012d97d0 [D]: turning (step and frame). elapsed = min(now - last, 2 dt); writes the object's rotation (yaw only changes).
inline bool horseTurn(HorseController& c,Body& b,double now){
    float e=static_cast<float>(now-c.lastTurn);const float cap=c.dt*2.0f;
    if(!(cap>e))e=cap;
    c.lastTurn=now;
    if(0.0f>=e)return false;
    if(Simulation::grounded(b))horseTurnRampGround(c,e);
    else{
        c.turn=decay(c.turn,e/c.timeToMaxTurnRate);
        if(-1.0f>c.turn)c.turn=-1.0f;else if(c.turn>1.0f)c.turn=1.0f;
        if(c.jump)c.turn=0.0f;
    }
    const swimdev::Euler eu=eulerOf(b.rotation);
    const float speed=static_cast<float>(std::sqrt(static_cast<double>(b.vel[0]*b.vel[0]+b.vel[1]*b.vel[1]+b.vel[2]*b.vel[2])));
    const float yaw=horseYawDelta(c,speed,e)+eu.yaw;
    b.rotation=qnormalize(qypr(yaw,eu.pitch,eu.roll));   // + engine object dirty flags +0x68/+0x69
    return true;
}
// 0125f160 [D]: over the contacts facing up (n.up >= 0), the slope angle along dir (pi/2 - acos of the normalized
// projection on the contact plane, clamped to +-pi/2): min -> lo, max -> hi; false unless both were set.
inline bool slopeAngles(const Body& b,const V3& dir,float& lo,float& hi){
    lo=kFltMax;hi=-kFltMax;
    for(const auto& ct:b.contacts){
        const V3& n=ct.normal;
        if(0.0f>n[0]*kUp[0]+n[1]*kUp[1]+n[2]*kUp[2])continue;
        const float d=dir[1]*n[1]+dir[2]*n[2]+dir[0]*n[0];
        const V3 p=normalize(V3{dir[0]-n[0]*d,dir[1]-n[1]*d,dir[2]-n[2]*d});
        const double cosv=static_cast<double>(p[1])*kUp[1]+static_cast<double>(p[2])*kUp[2]+static_cast<double>(kUp[0])*p[0];
        float a=static_cast<float>(static_cast<double>(1.5707964f)-std::acos(cosv));
        if(std::isnan(a))continue;                             // x87 unordered compares keep the previous values
        if(-1.5707964f>a)a=-1.5707964f;else if(a>1.5707964f)a=1.5707964f;
        if(lo>a)lo=a;
        if(a>hi)hi=a;
    }
    return lo!=kFltMax && hi!=-kFltMax;
}
// 013d50e0 [D] SFPhysicsContactAngleSensor: ground slope along +z and +x turned by (sensor yaw + object yaw).
inline bool contactAngles(const HorseController& c,const Body& b,float& alongZ,float& alongX){
    alongZ=0.0f;alongX=0.0f;
    if(b.contacts.empty())return false;
    const Q4 q=qypr(c.sensorYaw+eulerOf(b.rotation).yaw,0.0f,0.0f);
    float hi=0.0f;
    if(!slopeAngles(b,rotate(q,V3{0.0f,0.0f,1.0f}),alongZ,hi))return false;
    return slopeAngles(b,rotate(q,V3{1.0f,0.0f,0.0f}),alongX,hi);
}
// 012d9060 [D]: pitch follows the ground (target -alongZ), lean into a turn while galloping forward
// (Forward and speed >= MaxVelocity/2: Right +LeanAngle, Left -LeanAngle), both slewed at rate * speed/MaxVelocity * elapsed.
inline void horseLeanUpdate(HorseController& c,const Body& b,float elapsed){
    float z=0.0f,x=0.0f;
    c.targetPitch=contactAngles(c,b,z,x)?-z:0.0f;
    const float speed=static_cast<float>(std::sqrt(static_cast<double>(b.vel[0]*b.vel[0]+b.vel[1]*b.vel[1]+b.vel[2]*b.vel[2])));
    c.targetLean=0.0f;
    if(c.forward && speed>=b.maxVelocity*0.5f){
        if(c.left){if(!c.right)c.targetLean=-c.leanAngle;}
        else if(c.right)c.targetLean=c.leanAngle;
    }
    if(b.contacts.empty()){c.targetPitch=0.0f;c.targetLean=0.0f;}
    const float k=speed/b.maxVelocity*elapsed;
    float lim=c.leanRate*k,d=c.targetLean-c.lean;
    if(-lim>d)d=-lim;
    if(d>lim)d=lim;
    c.lean=c.lean+d;
    lim=c.pitchRate*k;d=c.targetPitch-c.pitch;
    if(-lim>d)d=-lim;
    if(d>lim)d=lim;
    c.pitch=d+c.pitch;
}
// 012d9220 [D]: elapsed = min(dt, now - last); rotation = YPR(yaw, pitch, lean).
inline void horseLean(HorseController& c,Body& b,double now){
    float e=static_cast<float>(now-c.lastLean);
    if(!(c.dt>e))e=c.dt;
    c.lastLean=now;
    horseLeanUpdate(c,b,e);
    const swimdev::Euler eu=eulerOf(b.rotation);
    b.rotation=qnormalize(qypr(eu.yaw,c.pitch,c.lean));
}
// 012d8da0 [D]: push direction (reversed while the throttle is negative).
inline V3 horsePush(const HorseController& c,const Body& b){
    V3 p=horseForward(c,b);
    if(0.0f>c.throttle)p=neg(p);
    return p;
}
// 012d8e90 [D] (= walk 012d7560): push constrained by the contact planes it is not parallel to (013d3f10, eps 0.005).
inline bool horseGroundDirection(const Body& b,const V3& p,V3& out){
    std::vector<V3> planes;
    for(const auto& ct:b.contacts){
        const V3& n=ct.normal;const float d=p[0]*n[0]+p[1]*n[1]+p[2]*n[2];
        const V3 r{p[0]-n[0]*d,p[1]-n[1]*d,p[2]-n[2]*d};
        if(p[0]*r[0]+p[2]*r[2]+p[1]*r[1]>0.0f)planes.push_back(n);
    }
    if(planes.empty())return false;
    return constrainDirection(planes,p,false,0.004999999888241291f,out);
}
// 012d92e0 [D]: ground drive. V = MaxVelocity * attenuation(slope) * alignment * (1 - |turn| TurnAttenuation) * |throttle|;
// fails (gravity and friction then apply) above the slope limit, against the push, or when |v| > LoosingControl * V.
inline bool horseDrive(const HorseController& c,const Body& b,V3& force){
    force={};
    const V3 p=horsePush(c,b);V3 g{};
    if(!horseGroundDirection(b,p,g))return false;
    if(0.0f>p[1]*g[1]+g[2]*p[2]+p[0]*g[0])return false;
    float cs=g[2]*kUp[2]+g[1]*kUp[1]+kUp[0]*g[0];
    if(-1.0f>cs)cs=-1.0f;else if(cs>1.0f)cs=1.0f;
    const float angle=static_cast<float>(static_cast<double>(1.5707964f)-std::acos(static_cast<double>(cs)));
    if(angle>b.slopeLimit)return false;
    const float target=attenuation(angle,b.slopeLimit,c.pitchSpeedStartAttenuateAngle,c.pitchSpeedEndAttenuation)*b.maxVelocity;
    const float al=alignment(p,g);
    const float v=static_cast<float>(static_cast<double>(al)*target*(1.0-std::fabs(static_cast<double>(c.turn))*c.turnAttenuationFactor)*std::fabs(static_cast<double>(c.throttle)));
    const double speed=std::sqrt(static_cast<double>(b.vel[0]*b.vel[0]+b.vel[1]*b.vel[1]+b.vel[2]*b.vel[2]));
    if(speed>static_cast<double>(c.loosingControlVelocityFactor)*v)return false;
    const float idt=1.0f/c.dt;
    force={(g[0]*v-b.vel[0])*idt,(g[1]*v-b.vel[1])*idt,(g[2]*v-b.vel[2])*idt};
    return true;
}
// 012d8e50 [D]: v.y = sqrt(-2 g.y JumpHeight).
inline void horseJump(const HorseController& c,Body& b,const V3& gravity){
    b.vel[1]=static_cast<float>(std::sqrt(static_cast<double>(gravity[1])*c.jumpHeight*-2.0));
}
// 012d9550 [D]: air steering towards the pressed direction (local Forward -z, Backward +z, Right -x, Left +x).
inline V3 horseAirSteer(const HorseController& c,const Body& b){
    V3 d{};
    if(c.forward){if(!c.backward)d={0.0f,0.0f,-1.0f};}
    else if(c.backward)d={0.0f,0.0f,1.0f};
    if(c.right){if(!c.left)d[0]=-1.0f;}
    else if(c.left)d[0]=1.0f;
    d=rotate(qypr(c.yawOrientation+eulerOf(b.rotation).yaw,0.0f,0.0f),normalize(d));
    const float l=static_cast<float>(std::sqrt(static_cast<double>(d[0]*d[0]+d[2]*d[2])));
    if(!(l>9.999999974752427e-07f))return {};
    const float inv=1.0f/l;const float hx=inv*d[0],hy=inv*0.0f,hz=inv*d[2];
    const float maxV=c.fallSteeringMaxVelocity;
    if(!(maxV>b.vel[2]*hz+b.vel[1]*hy+b.vel[0]*hx))return {};
    const float idt=1.0f/c.dt;
    V3 f{(maxV*hx-b.vel[0])*idt,hy*maxV*idt,(hz*maxV-b.vel[2])*idt};
    const float fl=static_cast<float>(std::sqrt(static_cast<double>(f[0]*f[0]+f[2]*f[2]+f[1]*f[1])));
    if(fl>0.0f && fl>c.fallSteeringAcceleration){const float k=c.fallSteeringAcceleration/fl;f=mul(f,k);}
    return f;
}
// 012d8570 [D] (vtbl+0x20). now = game time of the step (param_2 +8). Returns true when the rotation was rewritten.
inline bool horseStep(HorseController& c,Body& b,const V3& gravity,double now){
    if(!c.active)return false;
    const V3 f0=b.force;
    const bool noForce=!(std::fabs(f0[0])>0.0f || std::fabs(f0[1])>0.0f || std::fabs(f0[2])>0.0f);
    b.force={};
    const bool grounded=Simulation::grounded(b);
    horseRamp(c,b,grounded);
    (void)horseTurn(c,b,now);
    horseLean(c,b,now);                                       // always rewrites the rotation
    bool driven=false;
    if(grounded){
        if(c.jump)horseJump(c,b,gravity);
        else{V3 d{};if(horseDrive(c,b,d)){b.force=add(b.force,d);driven=true;}}
    }else b.force=add(b.force,horseAirSteer(c,b));
    b.force=add(b.force,f0);
    if(!driven && noForce && !c.jump){
        b.force=add(b.force,gravity);
        b.force=add(b.force,Simulation::friction(b,b.force));
    }
    Simulation::integrate(b,c.dt);
    b.force={};
    return true;
}
// 012d8980 [D] (vtbl+0x2c): grounded with both ramps at rest -> Rest 1, Stable = no movable contact.
inline void horseRest(const HorseController& c,const Body& b,bool& stable,bool& rest){
    if(Simulation::grounded(b) && !(std::fabs(c.throttle)>9.999999974752427e-07f) && !(std::fabs(c.turn)>9.999999974752427e-07f)){
        rest=true;stable=!swimdev::movableContact(b);   // [I] the second list (+0xa0) is empty in this port
        return;
    }
    stable=false;rest=false;
}
// ================================================================ SFHoverPhysicsController (ctor 012dd490 [D])
struct HoverController {
    bool active=false;                                        // +0x08
    double lastTurn=0.0;                                      // +0x30
    bool yawTurnFromLeftRight=false;                          // +0x38 YawTurnFromLeftRight (0x400) [I: not set by the ctor]
    V3 forwardDirection{0.0f,0.0f,-1.0f};                     // +0x3c ForwardDirection (0x8000, create only)
    V3 orientation{};                                         // +0x48 Orientation (8) [I: not set by the ctor; no reader found]
    bool forward=false,backward=false,left=false,right=false,down=false,up=false;   // +0x54 +0x55 +0x56 +0x57 +0x58 +0x59
    float yawTurnRate=1.5f;                                   // +0x5c YawTurnRate (0x800)
    float maxHoverAcceleration=10.0f,maxHoverVelocity=10.0f;  // +0x60 (0x1000), +0x64 (0x2000)
    bool floatDownwards=true;                                 // +0x68 FloatDownwards (0x4000)
    void resetInput(){forward=backward=left=right=down=up=false;}   // 012dd760 (vtbl+0x28)
};
// 012dd620 [D]: yaw turn by Left (-) / Right (+) at YawTurnRate; roll is dropped. Returns true when the rotation was written.
inline bool hoverTurn(HoverController& c,Body& b,double now){
    const float e=static_cast<float>(now-c.lastTurn);c.lastTurn=now;
    if(!c.yawTurnFromLeftRight)return false;
    const swimdev::Euler eu=eulerOf(b.rotation);float yaw=eu.yaw;
    if(c.left)yaw=yaw-c.yawTurnRate*e;
    if(c.right)yaw=c.yawTurnRate*e+yaw;
    b.rotation=qnormalize(qypr(yaw,eu.pitch,0.0f));
    return true;
}
// 012dd510 [D]: (dir * maxVel - v) / dt, |force| <= maxAcc.
inline V3 hoverVelocityForce(const V3& dir,const V3& vel,float maxVel,float dt,float maxAcc){
    const float idt=1.0f/dt;
    V3 f{(dir[0]*maxVel-vel[0])*idt,(dir[1]*maxVel-vel[1])*idt,(dir[2]*maxVel-vel[2])*idt};
    const float l=static_cast<float>(std::sqrt(static_cast<double>(f[0]*f[0]+f[1]*f[1]+f[2]*f[2])));
    if(l>maxAcc){const float k=maxAcc/l;f=mul(f,k);}
    return f;
}
// 012dd780 [D] (vtbl+0x30): input -> towards dir * MaxHoverVelocity (dir from ForwardDirection turned by the FULL object
// rotation, side = cross(up, f), up); idle -> sink at MaxHoverVelocity (FloatDownwards) or brake (|v| > 1e-4).
// No gravity. Returns true when the rotation changed.
inline bool hoverForce(HoverController& c,Body& b,float dt,double now){
    if(!c.active)return false;
    const bool turned=hoverTurn(c,b,now);
    const float speed=static_cast<float>(std::sqrt(static_cast<double>(b.vel[0]*b.vel[0]+b.vel[1]*b.vel[1]+b.vel[2]*b.vel[2])));
    const bool input=(c.forward!=c.backward)||(c.right!=c.left)||(c.up!=c.down);
    V3 force{};
    if(input){
        const V3 f=normalize(rotate(b.rotation,c.forwardDirection));
        const V3 s=normalize(V3{f[2]*kUp[1]-f[1]*kUp[2],kUp[2]*f[0]-f[2]*kUp[0],f[1]*kUp[0]-kUp[1]*f[0]});
        V3 d{};
        if(c.forward)d=f;
        if(c.backward)d=sub(d,f);
        if(c.right)d=add(V3{s[0],s[1],s[2]},d);
        if(c.left)d=sub(d,s);
        if(c.up)d=add(kUp,d);
        if(c.down)d=sub(d,kUp);
        if(!within(d,0.0f))force=hoverVelocityForce(normalize(d),b.vel,c.maxHoverVelocity,dt,c.maxHoverAcceleration);
    }else if(c.floatDownwards){
        force=hoverVelocityForce(neg(kUp),b.vel,c.maxHoverVelocity,dt,c.maxHoverAcceleration);
    }else if(speed>9.999999747378752e-05f){
        force=hoverVelocityForce(mul(normalize(b.vel),-1.0f),b.vel,c.maxHoverVelocity,dt,c.maxHoverAcceleration);
    }
    b.force=add(b.force,force);
    return turned;
}
// 012dd710 [D] (vtbl+0x20): force, integrate with the simulation step (param_3 +0x20), clear the force accumulator.
inline bool hoverStep(HoverController& c,Body& b,float dt,double now){
    const bool turned=hoverForce(c,b,dt,now);
    Simulation::integrate(b,dt);
    b.force={};
    return turned;
}
}
