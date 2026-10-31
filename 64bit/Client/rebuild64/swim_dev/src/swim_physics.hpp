#pragma once
// Swim and ladder physics controllers and the water query of the x64 SFMiddleWare (swim_dev, isolated layer).
// Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll; addresses, evidence grades and gaps:
// swim_dev/SWIM_IMPL.md. Disassembly dumps: swim_dev/evidence/*.asm. Tags: [D] disassembly, [G] Ghidra only,
// [I] inference. Builds on native/physics_sim.hpp (Body, Simulation, StaticScene, 16.16 helpers) without changing it;
// the Simulation hooks this layer needs are added by swim_dev/tools/integrate.ps1 (INTEGRATION.md).
#include "physics_sim.hpp"
#include <cmath>
#include <functional>
#include <optional>
namespace df64::phys::swimdev {
// ---------------------------------------------------------------- math helpers
// D3DXQuaternionRotationYawPitchRoll (01431284): roll about z, then pitch about x, then yaw about y.
inline Q4 qypr(float yaw,float pitch,float roll){
    const float sy=std::sin(yaw*0.5f),cy=std::cos(yaw*0.5f),sp=std::sin(pitch*0.5f),cp=std::cos(pitch*0.5f),sr=std::sin(roll*0.5f),cr=std::cos(roll*0.5f);
    return {cy*sp*cr+sy*cp*sr,sy*cp*cr-cy*sp*sr,cy*cp*sr-sy*sp*cr,cy*cp*cr+sy*sp*sr};
}
// 0125e300 [D]: Euler angles of a quaternion: [0] pitch = asin(clamp(-2(zy - xw))), [1] yaw (port yawOf),
// [2] roll = atan2(2(xy + zw), w² - x² + y² - z²) (x87).
struct Euler {float pitch=0.0f,yaw=0.0f,roll=0.0f;};
inline Euler eulerOf(const Q4& q){
    const double x=q[0],y=q[1],z=q[2],w=q[3];Euler e;
    e.roll=static_cast<float>(std::atan2(2.0*(x*y+z*w),w*w-x*x+y*y-z*z));
    e.yaw=yawOf(q);
    const float s=(q[2]*q[1]-q[0]*q[3])*-2.0f;
    e.pitch=-1.0f>s?-1.5707964f:(s>1.0f?1.5707964f:std::asin(s));
    return e;
}
// 012e0170 [D]: force that reaches base + dir*speed from vel in one step, |force| <= maxForce.
// base is SFPhysicsController +0x20..+0x28 (zero in every recovered writer; see SWIM_IMPL.md).
inline V3 velocityForce(const V3& base,const V3& dir,float speed,const V3& vel,float dt,float maxForce){
    const float inv=1.0f/dt;
    V3 f{(base[0]+dir[0]*speed-vel[0])*inv,(base[1]+dir[1]*speed-vel[1])*inv,(base[2]+dir[2]*speed-vel[2])*inv};
    const float l=length(f);
    if(l>maxForce){const float k=maxForce/l;f=mul(f,k);}
    return f;
}
// 013d7d40 [D]: acceleration profile that moves a displacement x with velocity v towards target velocity vt
// (accel = +0x0, reverse = +0x4, brake = +0x8, scale = +0xc of a 4-float gain block).
struct ApproachGains {float accel=0.0f,reverse=0.0f,brake=0.0f,scale=0.0f;};
inline float approachRaw(const ApproachGains& g,float dt,float x,float v,float vt){
    if(0.0f>x)return -approachRaw(g,dt,-x,-v,-vt);
    float acc=0.0f;
    if(vt>=0.0f){
        if(0.0f>v)acc=g.reverse;
        else if(vt>v)acc=g.accel;
        else{
            const float need=(vt*vt-v*v)/g.brake*-0.5f;
            const float rest=(vt-v)*(-1.0f/g.brake)*vt+x;
            acc=rest>need?g.accel:-g.brake;
        }
    }else{
        if(v>=0.0f)acc=-g.reverse;
        else if(vt>v)acc=g.brake;
        else{
            const float a4=(vt*vt-v*v)/g.brake*0.5f+x;
            const float a3=-((vt-v)*(-1.0f/g.brake)*vt);
            if(a3>a4)return (g.scale*dt+1.0f)*-g.accel;
            acc=g.brake;
        }
    }
    return (g.scale*dt+1.0f)*acc;
}
// 013d7c70 [D]: the profile above, replaced by the exact one-step velocity change when the predicted step
// displacement (R dt/2 + v) dt would pass the target displacement.
inline float approach(const ApproachGains& g,float dt,float x,float v,float vt){
    const float r=approachRaw(g,dt,x,v,vt);
    if(x>0.0f){
        if(v*vt>=0.0f){const float pred=(r*dt*0.5f+v)*dt;if(pred>x)return (vt-v)/dt;}
        return r;
    }
    if(v*vt<0.0f)return r;
    const float pred=(r*dt*0.5f+v)*dt;
    return x>pred?(vt-v)/dt:r;
}
// ---------------------------------------------------------------- contact helpers
// 0125f0d0 [D]: sum of the normals of contacts with Ladder (0x20) objects, normalized; false without one.
inline bool ladderNormal(const Body& b,V3& n){
    n={};bool any=false;
    for(const auto& c:b.contacts)if(c.otherType==type_bits::ladder){n=add(n,c.normal);any=true;}
    if(!any)return false;
    n=normalize(n);return true;
}
// 0125eb70 [D]: any contact with a non-ladder object.
inline bool nonLadderContact(const Body& b){for(const auto& c:b.contacts)if(c.otherType!=type_bits::ladder)return true;return false;}
// 0125e900 [D]: any contact with a movable object (vtbl+8 of the other dynamics object; port: dynamic contacts).
inline bool movableContact(const Body& b){for(const auto& c:b.contacts)if(c.otherDynamic)return true;return false;}
// 012e02a0 [D]: direction dir slid along the contacts it pushes into (normals with n·dir <= 0), 013d3f10 eps 0.005.
inline bool contactSlide(const Body& b,const V3& dir,V3& out){
    std::vector<V3> normals;
    for(const auto& c:b.contacts)if(!(0.0f<dot(c.normal,dir)))normals.push_back(c.normal);
    if(normals.empty())return false;
    return constrainDirection(normals,dir,false,0.005f,out);
}
// ---------------------------------------------------------------- water query (0133ca80 -> 012e67c0)
// Per-body results the original keeps in the dynamics object (+0x70 surface normal, +0x7c flow direction); the
// state/distances/resource go to Body (+0x60/+0x68/+0x6c/+0x64).
struct WaterInfo {V3 normal{0.0f,1.0f,0.0f};V3 flow{};};
struct RayHit {float t=kFltMax;const StaticObject* object=nullptr;uint32_t feature=0;std::array<V3,3> tri{};bool sphere=false;V3 sphereNormal{};};
// Texture coordinates of a river triangle (01391210 vtbl+0x30 of the scheme). The x64 collision data has none yet.
using RiverUv=std::function<bool(const StaticObject&,uint32_t triangle,std::array<std::array<float,2>,3>& uv)>;
// 012ea330 / 012ea1d0: closest hit along origin + dir*t, t in [0, length], over static objects whose type is not
// in ignoreMask (the original masks are ignore masks: (type & mask) == 0 is tested).
// [I] both faces are hit (the cull/mode argument 1/3 of 012ea330 is not decoded); dummy schemes are skipped.
inline bool rayStatic(const StaticScene& scene,const V3& origin,const V3& dir,float length,uint32_t ignoreMask,RayHit& hit){
    hit=RayHit{};
    const V3 end=add(origin,mul(dir,length));
    const std::array<float,6> box{std::min(origin[0],end[0]),std::min(origin[1],end[1]),std::min(origin[2],end[2]),std::max(origin[0],end[0]),std::max(origin[1],end[1]),std::max(origin[2],end[2])};
    scene.query(box,[&](const StaticObject& o){
        if(!o.enabled || !o.shape || o.shape->kind==scheme_kind::dummy || (o.physicsType&ignoreMask))return;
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
    });
    return hit.object!=nullptr;
}
// 01391180 / 01391210 [D]: world normal of the hit (D3DXPlaneFromPoints of the triangle, rotated by the object).
inline V3 hitNormal(const RayHit& h){
    if(!h.object)return kUp;
    V3 n{};float d=0.0f;
    if(h.sphere)n=h.sphereNormal;else if(!planeOf(h.tri,n,d))return kUp;
    return normalize(h.object->toWorldDir(n));
}
// 01391210 [D] river part: flow along increasing v on the triangle. Edge A-B is the first with |uA - uB| > 1e-5;
// Q = A + (B - A)(uA - uC)/(uA - uB) has u = uC; flow = Q - C, reversed when vC > vQ; normalized, rotated.
inline V3 riverFlow(const RayHit& h,const RiverUv& uvOf){
    if(!h.object || h.sphere || h.object->physicsType!=type_bits::river || !uvOf)return {};
    std::array<std::array<float,2>,3> uv{};if(!uvOf(*h.object,h.feature,uv))return {};
    for(uint32_t i=0;i<3;++i){
        const uint32_t a=i,b=(i+1)%3,c=(i+2)%3;const float diff=uv[a][0]-uv[b][0];
        if(!(9.999999747378752e-06f<=std::fabs(diff)))continue;
        const float t=(uv[a][0]-uv[c][0])/diff;
        const V3 q=add(h.tri[a],mul(sub(h.tri[b],h.tri[a]),t));
        V3 f=sub(q,h.tri[c]);
        const float vq=(1.0f-t)*uv[a][1]+uv[b][1]*t;
        if(uv[c][1]>vq)f=neg(f);
        return normalize(h.object->toWorldDir(normalize(f)));
    }
    return {};
}
// 012e67c0 [D] (non-boat path; boats 0x400/0x8000 use 012e6140, not reproduced: state left unchanged).
struct WaterQueryStats {uint64_t queries=0,surfaces=0,waterfallRejects=0,boats=0;};
inline void waterQuery(const StaticScene& scene,const Simulation::Settings& s,Body& b,WaterInfo& info,const RiverUv& uvOf,WaterQueryStats* stats=nullptr){
    if(stats)++stats->queries;
    info.normal=kUp;info.flow={};
    if(b.type==type_bits::largeBoat || b.type==type_bits::mediumBoat){if(stats)++stats->boats;return;}
    int32_t state=b.waterState;
    if(state==0){b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;}
    else if(state==3){b.waterDistance=-kFltMax;b.originWaterDistance=-kFltMax;}
    // Probe length: max(|Touching|, |Submerged|, MaxVelocity * MaxCatchUp * step) + 1 ([I] the object read at
    // world+0x160 -> +0x1c0 -> +4 is taken to be the simulation: its +0x38 / +0x2c match 0133b930).
    const float a=s.maxVelocity*static_cast<float>(static_cast<uint32_t>(s.maxCatchUp))*static_cast<float>(s.step);
    const float bq=std::max(std::fabs(b.water.touching),std::fabs(b.water.submerged));
    const float r=std::max(bq,a)+1.0f;
    const V3 p=fvec(b.cur);
    constexpr uint32_t onlyStatic=0xfffffffeu,staticLiquids=0xfffffff5u,onlyWaterfall=0xfffffffbu;
    RayHit h;
    const float t0=rayStatic(scene,p,kUp,r,onlyStatic,h)?h.t:r;               // ceiling
    const V3 top=add(p,mul(kUp,t0*0.9998999834060669f));
    const V3 down=normalize(neg(kUp));
    const float t1=rayStatic(scene,top,down,t0+r,onlyStatic,h)?h.t:t0+r;       // floor
    // Five probes (static table 019c6660: centre, +-0.1 z, +-0.1 x) for the first surface within 70 deg of up.
    static constexpr std::array<std::array<float,3>,5> offsets{{{0.0f,0.0f,0.0f},{0.0f,0.0f,0.1f},{0.0f,0.0f,-0.1f},{0.1f,0.0f,0.0f},{-0.1f,0.0f,0.0f}}};
    bool found=false;float tHit=0.0f;RayHit surface;
    for(const auto& o:offsets){
        if(!rayStatic(scene,add(top,V3{o[0],o[1],o[2]}),down,t1,staticLiquids,h))continue;
        info.normal=hitNormal(h);
        info.flow=riverFlow(h,uvOf);   // 01391210 zeroes the flow, then writes it for rivers (kept for a rejected hit)
        if(static_cast<float>(std::acos(static_cast<double>(info.normal[1])))>1.2217304706573486f){info.normal=kUp;continue;}
        found=true;tHit=h.t;surface=h;break;
    }
    // Waterfall below: out of the water unless its surface is steeper than 45 deg.
    if(rayStatic(scene,top,down,t1,onlyWaterfall,h)){
        bool ignore=false;
        if(found){const V3 n=hitNormal(h);ignore=static_cast<float>(std::acos(static_cast<double>(n[1])))>0.7853981852531433f;}
        if(!ignore){
            if(stats)++stats->waterfallRejects;
            b.waterState=0;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterResource=-1;return;
        }
    }
    if(found){
        if(stats)++stats->surfaces;
        const float depth=tHit-t0;                     // negative below the surface
        b.waterDistance=b.water.floating+depth;        // +0x98 Floating
        b.originWaterDistance=b.boundCenter[1]+b.waterDistance;
        b.waterResource=surface.object->resourceType;  // hit object +0xdc
        if(depth>-b.water.touching){state=0;b.waterResource=-1;}
        else if(depth>-b.water.surface)state=1;
        else if(depth>-b.water.submerged)state=2;
        else state=3;
        b.waterState=state;
        return;
    }
    if(state==1 || state==2){b.waterState=0;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterResource=-1;}
}
// ---------------------------------------------------------------- SFSwimPhysicsController (ctor 012dc6f0, vtbl 01611bac)
struct SwimController {
    bool active=false;                                        // +0x08
    V3 base{};                                                // +0x20 base velocity (012e0170) [I: no writer found]
    double lastJump=0.0,surfaceTime=0.0;                      // +0x30, +0x38
    ApproachGains rise{4.0f,12.0f,12.0f,0.0f};                // +0x40 (MaxRiseAcceleration, x3, x3, 0)
    ApproachGains swim{5.0f,10.0f,5.0f,0.0f};                 // +0x50 (MaxSwimAcceleration, x2, x1, 0)
    bool forward=false,backward=false,left=false,right=false,down=false,up=false;   // +0x60..+0x65
    float jumpAngle=1.0995574f,jumpVelocity=10.0f;            // +0x68, +0x6c
    float minTimeBetweenJumps=1.0f,minTimeOnSurfaceBeforeJump=1.0f;   // +0x70, +0x74
    float maxRiseAcceleration=4.0f,maxSwimAcceleration=5.0f;  // +0x78, +0x7c
    float minWaterDriftingSpeed=3.0f,maxWaterDriftingSpeed=8.0f;      // +0x80 (DAT_0169bf7c), +0x84
    V3 forwardDirection{0.0f,0.0f,-1.0f};                     // +0x88
    bool anyInput()const{return forward||backward||left||right||down||up;}
    // 01336810 [G]: 0x1000 / 0x2000 also rebuild the gain blocks.
    void setMaxRise(float v){maxRiseAcceleration=v;rise={v,v*3.0f,v*3.0f,0.0f};}
    void setMaxSwim(float v){maxSwimAcceleration=v;swim={v,v*2.0f,v,0.0f};}
    void resetInput(){forward=backward=left=right=down=up=false;}   // 012dc900 (vtbl+0x28)
};
// 012dc920 [D] (vtbl+0x30): adds the swim force to b.force. now = game time of the step (param_2 +8).
inline void swimForce(SwimController& c,Body& b,const WaterInfo& w,float dt,double now){
    if(!c.active)return;
    float d=b.waterDistance;
    if(d==-kFltMax)d=-10.0f;else if(d==kFltMax)d=10.0f;
    const bool s3=b.waterState==3,s2=b.waterState==2;
    const float yaw=yawOf(b.rotation);
    if(s2)c.surfaceTime=static_cast<double>(dt)+c.surfaceTime;else c.surfaceTime=0.0;
    if(c.up && !s3 && now-c.lastJump>static_cast<double>(c.minTimeBetweenJumps) && c.surfaceTime>=static_cast<double>(c.minTimeOnSurfaceBeforeJump)){
        c.lastJump=now;c.surfaceTime=0.0;
        V3 j=rotate(qypr(0.0f,c.jumpAngle,0.0f),neg(c.forwardDirection));
        j=normalize(rotate(qypr(yaw,0.0f,0.0f),j));
        b.force=add(b.force,velocityForce(c.base,j,c.jumpVelocity,b.vel,dt,150.0f));
        return;
    }
    const V3 n=w.normal;
    V3 f=rotate(qypr(yaw,0.0f,0.0f),c.forwardDirection);
    f=normalize(sub(f,mul(n,dot(n,f))));
    const V3 side=normalize(cross(n,f));
    bool horizontal=(c.forward!=c.backward)||(c.left!=c.right);
    const bool vertical=c.up!=c.down;
    const float vn=dot(b.vel,n);
    const float drift=static_cast<float>(std::acos(static_cast<double>(n[1]))*57.29577951308232*
        (static_cast<double>(c.maxWaterDriftingSpeed)-static_cast<double>(c.minWaterDriftingSpeed))*static_cast<double>(0.014285714f)+static_cast<double>(c.minWaterDriftingSpeed));
    float speed=b.maxVelocity;                                // dynamics +0xa8
    if(horizontal && vertical)speed=static_cast<float>(std::sqrt(2.0)*static_cast<double>(speed));
    bool normalSurface=true;V3 force{};
    if(!horizontal && within(w.flow,0.0f)){
        // No horizontal input, still water: brake the velocity in the surface plane.
        const V3 vt=sub(b.vel,mul(n,vn));const float len=length(vt);
        if(len>9.999999974752427e-07f){
            const float inv=1.0f/len;const float r=approach(c.swim,dt,0.0f,len,0.0f);
            force={vt[0]*inv*r,vt[1]*inv*r,vt[2]*inv*r};
        }
    }else{
        V3 dir{};
        if(c.forward)dir=f;
        if(c.backward)dir=sub(dir,f);
        if(c.right)dir=add(dir,side);
        if(c.left)dir=sub(dir,side);
        dir=normalize(dir);
        const V3 target=add(mul(dir,speed),mul(w.flow,drift));
        const float len=length(target);
        if(len>9.999999974752427e-07f){
            const V3 tdir=mul(target,1.0f/len);
            const V3 vt=sub(b.vel,mul(n,vn));
            force=velocityForce(c.base,tdir,len,vt,dt,c.maxSwimAcceleration);
            V3 slide{};
            if(contactSlide(b,tdir,slide) && dot(n,slide)>0.0f){normalSurface=false;c.down=false;c.up=true;}   // climb out at a shore
        }else horizontal=false;
    }
    // Vertical (along the surface normal).
    bool apply=true;float r=0.0f;
    if(!c.up && c.down){
        if(vn>-speed){
            r=approach(c.rise,dt,0.0f,vn,-speed);
            if(!b.contacts.empty()){const float m=c.maxRiseAcceleration;if(-m>r)r=-m;else if(r>m)r=m;}
        }else apply=false;
    }else if(!s2 && ((c.up && c.down) || (!c.up && !c.down && horizontal))){
        r=approach(c.rise,dt,0.0f,vn,0.0f);                   // hold the depth
        const float m=c.rise.brake;if(-m>r)r=-m;else if(r>m)r=m;
    }else{
        if(speed>vn || d>=-0.2f){                             // float up to Floating depth (or climb out)
            const float x=-(normalSurface?d:kFltMax);
            const float vt=(s3 || !normalSurface)?speed:0.0f;
            r=approach(c.rise,dt,x,vn,vt);
        }else apply=false;
    }
    if(apply)force=add(force,mul(n,r));
    if(!b.contacts.empty() && dot(b.vel,force)>0.0f && length(b.vel)>b.maxVelocity)force={};
    b.force=add(b.force,force);
}
// 012dc7f0 [D] (vtbl+0x20): force, integrate (0136a120), settle at the surface, clear the force accumulator.
inline void swimStep(SwimController& c,Body& b,const WaterInfo& w,float dt,double now){
    swimForce(c,b,w,dt,now);
    Simulation::integrate(b,dt);
    if(0.001f>std::fabs(b.waterDistance) && !c.anyInput() && 0.001f>length(b.vel))b.nextVel={};
    b.force={};
}
// 012df840 [D] (vtbl+0x2c): Rest when floating at the surface with no base velocity.
inline void swimRest(const SwimController& c,const Body& b,bool& stable,bool& rest){
    if(b.waterState==2 && !(std::fabs(b.waterDistance)>0.01f) && within(c.base,9.999999974752427e-07f)){
        rest=true;stable=!movableContact(b);   // [I] the second list (+0xa0) of 012df840 is empty in this port
        return;
    }
    stable=false;rest=false;
}
// ---------------------------------------------------------------- SFClimbLadderPhysicsController (ctor 012de640, vtbl 01611c6c)
struct LadderController {
    bool active=false;                                        // +0x08
    bool up=false,down=false,left=false,right=false,exit=false;   // +0x30 MoveUp, +0x31 MoveDown, +0x32 MoveLeft, +0x33 MoveRight, +0x34 MoveExit
    float alignRate=3.0f;                                     // +0x38 (DAT_0169bf7c, no request field)
    float targetPitch=0.0f,pitch=0.0f;                        // +0x3c, +0x40
    double lastAlign=0.0;                                     // +0x48
    V3 forwardDir{0.0f,0.0f,-1.0f};                           // +0x50
    float exitLadderAcceleration=50.0f,snapToLadderSurfaceDistance=0.2f;   // +0x5c, +0x60
    bool alignObjectWithContact=false;                        // +0x64
    float minClimbAngle=0.31415927f,maxClimbAngle=2.3561945f,forwardVsSidewaysSpeedFraction=0.7f;   // +0x68, +0x6c, +0x70
    void resetInput(){up=down=left=right=false;}             // 012dec40 (vtbl+0x28): MoveExit is cleared by the post step
};
// 012df460 [D]: ForwardDir turned by the object's yaw.
inline V3 ladderForward(const LadderController& c,const Body& b){return rotate(qypr(yawOf(b.rotation),0.0f,0.0f),c.forwardDir);}
// 012deef0 [D]: climbing force: (up/down * fraction, mirrored when not facing the ladder) + sideways * (1 - fraction),
// projected on the ladder plane, at the body MaxVelocity.
inline V3 ladderClimbForce(const LadderController& c,const Body& b,const V3& n,float dt){
    const bool facing=0.0f>=dot(ladderForward(c,b),n);
    const V3 s=cross(n,kUp);const float sl=length(s);
    if(9.999999974752427e-07f>sl)return {};
    const V3 sn=mul(s,1.0f/sl);const float fv=c.forwardVsSidewaysSpeedFraction;
    V3 a{};
    if(c.up)a=mul(kUp,fv);
    if(c.down)a=sub(a,mul(kUp,fv));
    if(!facing)a=neg(a);
    if(c.right)a=add(a,mul(sn,1.0f-fv));
    if(c.left)a=sub(a,mul(sn,1.0f-fv));
    a=normalize(a);
    const V3 p=sub(a,mul(n,dot(a,n)));const float pl=length(p);
    if(9.999999974752427e-07f>pl)return {};
    const float inv=1.0f/pl,idt=1.0f/dt,v=b.maxVelocity;
    return {(p[0]*inv*v-b.vel[0])*idt,(p[1]*inv*v-b.vel[1])*idt,(p[2]*inv*v-b.vel[2])*idt};
}
// 012df350 [D]: brake: (dir*2 - v)/dt, |force| <= 10.
inline V3 ladderBrake(const V3& dir,const V3& vel,float dt){
    const float idt=1.0f/dt;V3 f{(dir[0]*2.0f-vel[0])*idt,(dir[1]*2.0f-vel[1])*idt,(dir[2]*2.0f-vel[2])*idt};
    const float l=length(f);if(l>10.0f){const float k=10.0f/l;f=mul(f,k);}
    return f;
}
// 012de6f0 [D] (vtbl+0x20).
inline void ladderStep(LadderController& c,Body& b,const V3& gravity,float dt){
    if(!c.active)return;
    V3 n{};
    if(!ladderNormal(b,n))b.force=add(b.force,gravity);                         // off the ladder: fall
    else if(c.exit)b.force=add(b.force,mul(n,c.exitLadderAcceleration));      // push off
    else{
        const bool moving=(c.down!=c.up)||(c.left!=c.right);
        const bool other=nonLadderContact(b);
        const float angle=acosClamped(dot(kUp,n));
        V3 dir=ladderForward(c,b);if(c.down)dir=neg(dir);
        if(other && dot(dir,n)>=0.0f)b.force=add(b.force,mul(n,c.exitLadderAcceleration*0.5f));   // walking away while standing
        else if(angle>c.maxClimbAngle)b.force=add(b.force,gravity);
        else if(moving)b.force=add(b.force,ladderClimbForce(c,b,n,dt));
        else if(length(b.vel)>9.999999747378752e-05f)b.force=add(b.force,ladderBrake(neg(normalize(b.vel)),b.vel,dt));
        else b.vel={};
    }
    Simulation::integrate(b,dt);
    b.force={};
}
// 012deeb0 [D] (vtbl+0x2c): Rest while touching anything.
inline void ladderRest(const Body& b,bool& stable,bool& rest){stable=false;rest=!b.contacts.empty();}
// 012dec50 [D] (vtbl+0x8, AlignObjectWithContact only): pitch the object towards the ladder at alignRate * speed factor.
// Returns the new engine rotation. [I] the vtbl+8 call site is not traced; called once per frame with the game time.
inline std::optional<Q4> ladderAlign(LadderController& c,const Body& b,double now){
    if(!c.active || !c.alignObjectWithContact)return std::nullopt;
    const float frame=static_cast<float>(now-c.lastAlign);c.lastAlign=now;
    if(!(frame>0.0f))return std::nullopt;
    float target=0.0f;V3 n{};
    if(!c.exit && !b.contacts.empty() && ladderNormal(b,n)){   // [I] the platform list (+0xcc, 012d8340) is empty in this port
        const float a=acosClamped(dot(kUp,n));
        target=(c.minClimbAngle>a?c.minClimbAngle:(a>c.maxClimbAngle?c.maxClimbAngle:a))-1.5707964f;
    }
    c.targetPitch=target;
    float k=length(b.vel)/b.maxVelocity;
    if(0.5f>k)k=0.5f;else if(k>1.0f)k=1.0f;
    k*=frame;
    const Euler e=eulerOf(b.rotation);
    const float lim=c.alignRate*k;float stepP=c.targetPitch-c.pitch;
    if(-lim>stepP)stepP=-lim;
    if(stepP>lim)stepP=lim;
    c.pitch+=stepP;
    return qypr(e.yaw,c.pitch,e.roll);   // [I] 0125cbc0 taken as the quaternion copy into the engine object
}
}
