#pragma once
// SFMountSwimPhysicsController (request 0x23d, Java aeb / biv) of the x64 SFMiddleWare (swim_dev, isolated layer).
// Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll. Disassembly dumps: swim_dev/evidence/
// 012df510 (ctor), 012df690 (step), 012df8e0 (force), 012e0420 / 012e00d0 (yaw turn), 012df7e0 (vtbl+8),
// 012df820 (attach), 012df7b0 (frame reset), 012df840 (rest, shared with the swim controller).
// Tags: [D] disassembly, [G] Ghidra only, [J] Java, [I] inference.
// The force is a reduced copy of the swim force 012dc920: no SwimUp/SwimDown (Jump only), Left/Right turn the yaw
// instead of strafing, the speed is the controller's MaxSwimVelocity (not the body MaxVelocity), the jump uses
// +ForwardDirection (the swim controller negates it), a contact slide skips the vertical force, no "hold depth" /
// dive branches and no final contact/overspeed cut.
#include "swim_physics.hpp"
namespace df64::phys::mountswimdev {
using swimdev::ApproachGains;using swimdev::WaterInfo;
// ---------------------------------------------------------------- SFMountSwimPhysicsController (ctor 012df510 [D], vtbl 01611cac, size 0xc0)
struct MountSwimController {
    bool active=false;                                        // +0x08
    V3 base{};                                                // +0x20 base velocity (012e0170) [I: no writer found]
    double stepTime=0.04;                                     // +0x30 (DAT_01624580); turn time cap = 2x
    double unk38=0.0;                                         // +0x38 zeroed by ctor and attach, no reader found
    double lastJump=0.0,surfaceTime=0.0,lastTurn=0.0;         // +0x40, +0x48, +0x50
    ApproachGains rise{4.0f,12.0f,12.0f,0.0f};                // +0x58 (MaxRiseAcceleration, x3, x3, 0)
    ApproachGains swim{5.0f,10.0f,5.0f,0.0f};                 // +0x68 (MaxSwimAcceleration, x2, x1, 0)
    V3 orientation{};                                         // +0x78 Orientation (mask 8; not set by the ctor, no reader found)
    bool forward=false,backward=false,left=false,right=false,jump=false;   // +0x84..+0x88
    float jumpAngle=1.0995574f,jumpVelocity=10.0f;            // +0x8c, +0x90
    float minTimeBetweenJumps=1.0f,minTimeOnSurfaceBeforeJump=1.0f;   // +0x94, +0x98
    float minWaterDriftingSpeed=3.0f,maxWaterDriftingSpeed=8.0f;      // +0x9c (DAT_0169bf7c), +0xa0
    float yawTurnRate=1.0471976f;                             // +0xa4 (rad/s)
    float maxRiseAcceleration=4.0f,maxSwimAcceleration=5.0f,maxSwimVelocity=3.0f;   // +0xa8, +0xac, +0xb0
    V3 forwardDirection{0.0f,0.0f,-1.0f};                     // +0xb4 (DAT_016a9694)
    // 01338740 [D]: 0x10000 / 0x20000 also rebuild the gain blocks (same as the swim handler).
    void setMaxRise(float v){maxRiseAcceleration=v;rise={v,v*3.0f,v*3.0f,0.0f};}
    void setMaxSwim(float v){maxSwimAcceleration=v;swim={v,v*2.0f,v,0.0f};}
    void resetInput(){forward=backward=left=right=jump=false;}   // 012df7b0 (vtbl+0x28)
    void attachReset(){resetInput();unk38=0.0;lastTurn=0.0;}     // 012df820 (vtbl+0x14)
};
// 012e0420 + 012e00d0 [D]: yaw turn of the engine object. t = min(now - lastTurn, 2 * stepTime); with exactly one of
// Left/Right and Forward or Backward held, the object rotation becomes YPR(yaw + delta, 0, 0) normalized (pitch and
// roll are dropped; delta = +-YawTurnRate*t, Right positive, mirrored while reversing, 0 with Forward+Backward).
// Called by the step (simulation time) and by vtbl+8 (frame time); both share lastTurn.
inline std::optional<Q4> mountSwimTurn(MountSwimController& c,const Q4& rotation,double now){
    const double diff=now-c.lastTurn;const double cap=c.stepTime+c.stepTime;
    const float t=cap>diff?static_cast<float>(diff):static_cast<float>(cap);
    c.lastTurn=now;
    if(0.0f>=t)return std::nullopt;
    if(!c.forward && !c.backward)return std::nullopt;
    if(c.right==c.left)return std::nullopt;
    const float yaw=swimdev::eulerOf(rotation).yaw;           // 0125e300 [1]
    float delta=0.0f;
    if(c.forward!=c.backward){
        if(c.left)delta=-(c.yawTurnRate*t);
        if(c.right)delta=c.yawTurnRate*t;
        if(c.backward)delta=-delta;
    }
    Q4 q=swimdev::qypr(yaw+delta,0.0f,0.0f);                  // 01431284
    const float l=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);   // 0143130e D3DXQuaternionNormalize
    if(l>0.0f){const float inv=1.0f/l;q={q[0]*inv,q[1]*inv,q[2]*inv,q[3]*inv};}
    return q;
}
// 012df8e0 [D]: adds the mount swim force to b.force. now = game time of the step (param_2 +8).
inline void mountSwimForce(MountSwimController& c,Body& b,const WaterInfo& w,float dt,double now){
    if(!c.active)return;
    float d=b.waterDistance;
    if(d==-kFltMax)d=-10.0f;else if(d==kFltMax)d=10.0f;
    const int32_t state=b.waterState;const bool s3=state==3;
    const float yaw=swimdev::eulerOf(b.rotation).yaw;
    if(state==2)c.surfaceTime=static_cast<double>(dt)+c.surfaceTime;else c.surfaceTime=0.0;
    if(c.jump && !s3 && now-c.lastJump>static_cast<double>(c.minTimeBetweenJumps) && c.surfaceTime>=static_cast<double>(c.minTimeOnSurfaceBeforeJump)){
        c.lastJump=now;c.surfaceTime=0.0;
        V3 j=rotate(swimdev::qypr(0.0f,c.jumpAngle,0.0f),c.forwardDirection);   // not negated (swim: -ForwardDirection)
        j=normalize(rotate(swimdev::qypr(yaw,0.0f,0.0f),j));
        b.force=add(b.force,swimdev::velocityForce(c.base,j,c.jumpVelocity,b.vel,dt,150.0f));
        return;
    }
    const V3 n=w.normal;
    V3 f=rotate(swimdev::qypr(yaw,0.0f,0.0f),c.forwardDirection);
    {const float k=n[2]*f[2]+n[1]*f[1]+n[0]*f[0];f=normalize(V3{f[0]-n[0]*k,f[1]-n[1]*k,f[2]-n[2]*k});}
    // [D] 012dfb86..012dfc09 also builds side = normalize(cross(n, f)) like the swim force; nothing reads it.
    const V3& v=b.vel;
    const float vn=v[2]*n[2]+v[1]*n[1]+n[0]*v[0];
    const float drift=static_cast<float>(std::acos(static_cast<double>(n[1]))*57.29577951308232*
        (static_cast<double>(c.maxWaterDriftingSpeed)-static_cast<double>(c.minWaterDriftingSpeed))*static_cast<double>(0.014285714f)+static_cast<double>(c.minWaterDriftingSpeed));
    const float speed=c.maxSwimVelocity;                      // +0xb0
    V3 force{};bool vertical=true;
    const auto planar=[&]{const float k=v[2]*n[2]+v[1]*n[1]+n[0]*v[0];return V3{v[0]-k*n[0],v[1]-k*n[1],v[2]-k*n[2]};};
    if(c.forward==c.backward && within(w.flow,0.0f)){
        // No forward/backward motion, still water: brake the velocity in the surface plane.
        const V3 vt=planar();const float len=std::sqrt(vt[1]*vt[1]+vt[0]*vt[0]+vt[2]*vt[2]);
        if(len>9.999999974752427e-07f){
            const float inv=1.0f/len;const float r=swimdev::approach(c.swim,dt,0.0f,len,0.0f);
            force={vt[0]*inv*r,vt[1]*inv*r,vt[2]*inv*r};
        }
    }else{
        V3 dir{};
        if(c.forward)dir=f;
        if(c.backward)dir=sub(dir,f);                          // not normalized (f is unit; 0 with both)
        const V3 target{w.flow[0]*drift+dir[0]*speed,w.flow[1]*drift+dir[1]*speed,w.flow[2]*drift+dir[2]*speed};
        const float len=std::sqrt(target[0]*target[0]+target[2]*target[2]+target[1]*target[1]);
        if(len>9.999999974752427e-07f){
            const float inv=1.0f/len;const V3 tdir{target[0]*inv,target[1]*inv,target[2]*inv};
            force=swimdev::velocityForce(c.base,tdir,len,planar(),dt,c.maxSwimAcceleration);
            V3 slide{};
            if(swimdev::contactSlide(b,tdir,slide))vertical=false;   // pushing along a contact: no vertical force
        }
    }
    // Vertical: float to the Floating depth (rise at MaxSwimVelocity while submerged).
    if(vertical && (speed>vn || d>=-0.2f)){
        const float r=swimdev::approach(c.rise,dt,-d,vn,s3?speed:0.0f);
        force={n[0]*r+force[0],n[1]*r+force[1],n[2]*r+force[2]};
    }
    b.force=add(b.force,force);
}
// 012df690 [D] (vtbl+0x20): turn (012e0420, may return a new engine rotation), force, integrate (0136a120),
// settle at the surface without input, clear the force accumulator.
inline std::optional<Q4> mountSwimStep(MountSwimController& c,Body& b,const WaterInfo& w,float dt,double now){
    const auto q=mountSwimTurn(c,b.rotation,now);
    if(q)b.rotation=*q;                                       // written into the engine object before the force reads it
    mountSwimForce(c,b,w,dt,now);
    Simulation::integrate(b,dt);
    if(0.001f>std::fabs(b.waterDistance) && !c.left && !c.right && !c.forward && !c.backward && 0.001f>length(b.vel))b.nextVel={};
    b.force={};
    return q;
}
// 012df840 [D] (vtbl+0x2c, the same function as the swim controller's): Rest when floating at the surface with no
// base velocity.
inline void mountSwimRest(const MountSwimController& c,const Body& b,bool& stable,bool& rest){
    if(b.waterState==2 && !(std::fabs(b.waterDistance)>0.01f) && within(c.base,9.999999974752427e-07f)){
        rest=true;stable=!swimdev::movableContact(b);         // [I] the second list (+0xa0) of 012df840 is empty in this port
        return;
    }
    stable=false;rest=false;
}
}
