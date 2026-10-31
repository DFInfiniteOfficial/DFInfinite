#pragma once
// Force fields, volume modifiers, force events and the simple-stream sample buffer of the x64 SFMiddleWare (swim_dev,
// topic "misc"). Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll; dumps in swim_dev/evidence/*.asm,
// evidence summary in the misc section of SWIM_IMPL.md. Tags: [D] disassembly, [G] Ghidra only, [I] inference.
// Header-only; builds on native/physics_sim.hpp (Body, Fix3, Q4, 16.16 helpers) without changing it.
#include "physics_sim.hpp"
#include <cmath>
#include <cstdint>
#include <vector>
namespace df64::phys::miscdev {
// ---------------------------------------------------------------- math
// 0125d9d0 [D]: a vector perpendicular to v (not normalized); |c| <= 1e-16 counts as zero (016244fc).
inline V3 perpendicular(const V3& v){
    const float c=1.0000000168623835e-16f;const float ax=std::fabs(v[0]),ay=std::fabs(v[1]),az=std::fabs(v[2]);
    if(!(c<ax)){
        if(!(c<ay)){if(!(c<az))return {0.0f,0.0f,0.0f};return {1.0f,0.0f,0.0f};}
        if(!(c<az))return {1.0f,0.0f,0.0f};
        return {0.0f,v[2],-v[1]};
    }
    if(c<ay)return {v[1],-v[0],0.0f};
    if(c<az)return {v[2],0.0f,-v[0]};
    return {0.0f,1.0f,0.0f};
}
// D3DXQuaternionSlerp [I: standard shortest-arc slerp; the d3dx9 internals were not traced].
inline Q4 slerp(const Q4& a,const Q4& b0,float t){
    Q4 b=b0;float d=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3];
    if(d<0.0f){d=-d;for(auto& v:b)v=-v;}
    float k0=1.0f-t,k1=t;
    if(1.0f-d>1e-6f){const float th=std::acos(d),s=std::sin(th);k0=std::sin((1.0f-t)*th)/s;k1=std::sin(t*th)/s;}
    return {a[0]*k0+b[0]*k1,a[1]*k0+b[1]*k1,a[2]*k0+b[2]*k1,a[3]*k0+b[3]*k1};
}
// Up-component removal of 0136aa50 [D]: f -= up (up·f) with up = (016a9688, 016a968c, 016a9690) = (0,1,0).
inline V3 capToXZ(const V3& f){
    const V3 up=kUp;const float d=(up[0]*f[0]+up[2]*f[2])+up[1]*f[1];
    return {f[0]-up[0]*d,f[1]-up[1]*d,f[2]-up[2]*d};
}
// ---------------------------------------------------------------- areas (collision schemes of the field / modifier node)
// SFOBB3 (15 floats: centre, three axes, half extents). The scheme centre is zero: the node's physics object holds
// the position (013379f0 / 01339a60 [D]).
struct Obb {V3 axis[3]{{1.0f,0.0f,0.0f},{0.0f,1.0f,0.0f},{0.0f,0.0f,1.0f}};V3 extent{};};
struct Area {bool sphere=true;float radius=0.0f;Obb box;float boundRadius=0.0f;};
// Overlap of the body's spheres with an area at `at` (012ea970 -> collision scheme vtbl+0x2c "checkStaticStaticCollision"
// [D call]; the per-scheme tests were not traced [I: sphere-sphere and sphere-OBB closest point]). The body spheres are
// placed as in the sweep (identity rotation, centre = position + local centre).
inline bool sphereInArea(const Area& a,const V3& c,float r){
    if(a.sphere){const float rr=r+a.radius;return dot(c,c)<=rr*rr;}
    float d2=0.0f;
    for(size_t i=0;i<3;++i){
        const float p=dot(c,a.box.axis[i]);const float e=a.box.extent[i];
        const float q=p>e?p-e:(p<-e?p+e:0.0f);d2+=q*q;
    }
    return d2<=r*r;
}
inline bool overlaps(const Area& a,const Fix3& at,const Body& b){
    const V3 rel=fvec(fsub(b.cur,at));
    if(b.spheres.empty())return sphereInArea(a,add(rel,b.boundCenter),b.boundRadius);
    for(const auto& s:b.spheres)if(sphereInArea(a,add(rel,s.c),s.r))return true;
    return false;
}
// ---------------------------------------------------------------- SFPhysicsForceFieldObject (vtbl 01622cdc, ctor 013f5c30)
struct ForceField {
    uint64_t guid=0;Fix3 position{};Area area;     // node physics object +0x80 / collision scheme
    int32_t type=0;                                // +0xa8: 1 directional, 2 radial, 3 cylinder
    Fix3 centre{};                                 // +0xac
    V3 direction{};                                // +0xb8 (normalized at creation)
    float acceleration=0.0f,radius=0.0f,radial=0.0f;   // +0xc4 / +0xc8 / +0xcc
    V3 axis{};                                     // +0xd0 (cylinder direction as sent, not normalized)
};
// 013f5d20 [D] (vtbl+0x18): acceleration of the field on an object at `pos` (dynamics +0x04).
inline V3 forceFieldAcceleration(const ForceField& f,const Fix3& pos){
    V3 out{};
    if(f.type==1)return {f.direction[0]*f.acceleration,f.direction[1]*f.acceleration,f.direction[2]*f.acceleration};
    const Fix3 di=fsub(pos,f.centre);   // 0125ccd0: position - centre
    const V3 d{static_cast<float>(di[0])*kUnfix,static_cast<float>(di[1])*kUnfix,static_cast<float>(di[2])*kUnfix};
    if(f.type==2){
        const float len=static_cast<float>(std::sqrt(static_cast<double>((d[0]*d[0]+d[2]*d[2])+d[1]*d[1])));   // 0124bb00
        if(!(len>0.0f) || f.radius<len)return out;
        const V3 n=normalize(d);float k=0.0f;
        if(f.acceleration>0.0f){const float x=1.0f-len/f.radius;k=0.0f>x?0.0f:(x>1.0f?1.0f:x);}
        else{const float x=len/f.radius;k=0.0f>x?0.0f:(x>1.0f?1.0f:x);}
        return {n[0]*k*f.acceleration,n[1]*k*f.acceleration,n[2]*k*f.acceleration};
    }
    if(f.type!=3)return out;
    const V3& ax=f.axis;
    out={ax[0]*f.acceleration,ax[1]*f.acceleration,ax[2]*f.acceleration};
    const float p=(ax[2]*d[2]+ax[1]*d[1])+d[0]*ax[0];
    const V3 r{d[0]-p*ax[0],d[1]-ax[1]*p,d[2]-ax[2]*p};
    const float len=static_cast<float>(std::sqrt(static_cast<double>((r[0]*r[0]+r[2]*r[2])+r[1]*r[1])));
    if(9.999999747378752e-06f>len){   // on the axis (016244d4): push along a perpendicular when RadialAcceleration > 0 (015bf574)
        if(!(f.radial>0.0f))return out;
        const V3 q=perpendicular(ax);
        return {out[0]+f.radial*q[0],q[1]*f.radial+out[1],out[2]+q[2]*f.radial};
    }
    if(f.radius<len)return out;
    const V3 n=normalize(r);float k=0.0f;
    if(0.0f>f.radial){const float x=len/f.radius;k=0.0f>x?0.0f:(x>1.0f?1.0f:x);}
    else{const float x=1.0f-len/f.radius;k=0.0f>x?0.0f:(x>1.0f?1.0f:x);}
    return {n[0]*k*f.radial+out[0],n[1]*k*f.radial+out[1],n[2]*k*f.radial+out[2]};
}
// 0133f810 [D]: force fields act only on bodies with a physics controller (vtbl+0xc == 1) of type (vtbl+0x1c)
// 1 walk, 2 swim, 3 ladder, 6 horse or 7 mount swim (not 5 hover, 8 boat, 9 tank, nor animation controllers).
inline bool forceFieldControllerType(int32_t t){return t==1 || t==3 || t==2 || t==6 || t==7;}
// ---------------------------------------------------------------- SFPhysicsVolumeModiferObject (vtbl 01622cfc)
struct VolumeModifier {uint64_t guid=0;Fix3 position{};Area area;int32_t type=0;float value=1.0f;};   // +0xa8 type, +0xac value
// 013f6220 [D] (vtbl+0x18): type 1 SpeedMultiplier: override = min(MaxVelocity (+0xa8) * value, override); type 2
// SpeedAbsolute: override = min(value, override); both set +0xe1 (override active). +0xe4 is never reset by the
// original between steps (the minimum ratchets) [D].
inline void applyVolumeModifier(const VolumeModifier& m,Body& b){
    if(m.type==1){b.overrideMaxVel=true;const float v=b.maxVelocity*m.value;if(!(v>b.overrideMaxVelValue))b.overrideMaxVelValue=v;}
    else if(m.type==2){b.overrideMaxVel=true;if(!(m.value>b.overrideMaxVelValue))b.overrideMaxVelValue=m.value;}
}
// ---------------------------------------------------------------- force events (dynamics +0xcc / +0xbc lists, 0x24 bytes)
// 0136a980 / 0136abf0 [D]: +0 ApplyIfInContact, +1 ApplyIfNotInContact, +2 CapForceInXZPlane, +3 contact-angle
// variant (0x88 only, 0136a9d0), +0x18 force (already times the impulse scale +0x88).
struct ForceEvent {bool inContact=true,notInContact=false,cap=false;V3 force{};};
// 0136aa50 [D]: one event of the +0xcc (impulse) list: applied when the contact state allows it, as force / step.
inline bool impulseForce(const ForceEvent& e,const Body& b,float dt,V3& out){
    const bool contact=!b.contacts.empty();   // static list of the contact normals (obj +0x90) non-empty
    if(contact?!e.inContact:!e.notInContact)return false;
    const float inv=1.0f/dt;out={e.force[0]*inv,e.force[1]*inv,e.force[2]*inv};
    if(e.cap)out=capToXZ(out);
    return true;
}
// ---------------------------------------------------------------- SFAnimationSimpleStreamPhysicsController samples
// Sample (0x24 bytes): +0 tick, +4 flag, +8 position (16.16), +0x14 rotation. Index i of the buffer is tick front+i.
struct StreamSample {int32_t tick=0;bool flag=false;Fix3 pos{};Q4 rot{0.0f,0.0f,0.0f,1.0f};};
struct SimpleStreamBuffer {
    std::vector<StreamSample> s;   // controller +0x20 (begin +0x24, end +0x28)
    // 012d6930 [D]: restart at `tick` with two copies of (pos, rot), flag 1.
    void reset(int32_t tick,const Fix3& pos,const Q4& rot){s.clear();StreamSample a{tick,true,pos,rot};s.push_back(a);a.tick=tick+1;s.push_back(a);}
    // 012d6a40 [D]: drop the samples before `tick`; fewer than two left -> the last one twice (tick, tick+1).
    void advance(int32_t tick){
        if(s.empty())return;   // the original faults (01229490) [I: guard]
        const int32_t d=tick-s.front().tick;if(d==0)return;
        if(d<0)return;         // [I: the original indexes before the buffer]
        const int64_t remaining=static_cast<int64_t>(s.size())-d;
        if(remaining<2){StreamSample l=s.back();s.assign(2,l);s[0].tick=tick;s[1].tick=tick+1;return;}
        s.erase(s.begin(),s.begin()+d);
    }
    // 012d6510 [D]: a sample for tick T >= the current tick, written at index T - front tick (the buffer grows; gaps
    // repeat the last sample [I: the fill value of 012d6ce0 was not traced]).
    void add(int32_t current,int32_t t,const Fix3& pos,const Q4& rot){
        if(t<current)return;
        if(s.empty()){reset(current,pos,rot);}   // [I: the original requires a buffer]
        advance(current);
        const int64_t idx=static_cast<int64_t>(t)-s.front().tick;if(idx<0)return;
        while(static_cast<int64_t>(s.size())<=idx){StreamSample f=s.back();f.tick=s.front().tick+static_cast<int32_t>(s.size());s.push_back(f);}
        auto& e=s[static_cast<size_t>(idx)];e.flag=false;e.pos=pos;e.rot=rot;e.tick=s.front().tick+static_cast<int32_t>(idx);
    }
};
// 0133a860 mask 0x40 [D]: samples of a start -> stop motion. Ticks = trunc(time * (1/step)) (x87, chop); one sample per
// tick from start to stop (inclusive), t = i/(stop-start) clamped; type 1 eases with (cos((t+1)pi)+1)/2;
// position = trunc(((stop-start)*t + start)*65536), rotation = D3DXQuaternionSlerp(start, stop, t).
struct CalcMotion {int32_t type=0;V3 startPos{},stopPos{};Q4 startRot{0.0f,0.0f,0.0f,1.0f},stopRot{0.0f,0.0f,0.0f,1.0f};double startTime=0.0,stopTime=0.0;};
inline void calcMotionSamples(SimpleStreamBuffer& buf,const CalcMotion& m,float step,int32_t current){
    const long double inv=1.0L/static_cast<long double>(step);
    const int32_t t0=static_cast<int32_t>(static_cast<int64_t>(static_cast<long double>(m.startTime)*inv));
    const int32_t t1=static_cast<int32_t>(static_cast<int64_t>(inv*static_cast<long double>(m.stopTime)));
    buf.reset(current,Fix3{truncF(m.startPos[0]*kFix),truncF(m.startPos[1]*kFix),truncF(m.startPos[2]*kFix)},m.startRot);
    const uint32_t n=static_cast<uint32_t>(t1)-static_cast<uint32_t>(t0);
    if(n<=1 || static_cast<uint32_t>(t1)<static_cast<uint32_t>(t0))return;
    uint32_t i=0;
    for(uint32_t tick=static_cast<uint32_t>(t0);tick<=static_cast<uint32_t>(t1);++tick,++i){
        const long double q=static_cast<long double>(i)/static_cast<long double>(n);
        float t=static_cast<float>(q);t=0.0L<=q?(t>1.0f?1.0f:t):0.0f;
        if(m.type==1){const long double e=(std::cos((static_cast<long double>(t)+1.0L)*3.1415927410125732L)+1.0L)*0.5L;
            const float ef=static_cast<float>(e);t=0.0L<=e?(ef>1.0f?1.0f:ef):0.0f;}
        const Fix3 p{truncF(((m.stopPos[0]-m.startPos[0])*t+m.startPos[0])*kFix),truncF(((m.stopPos[1]-m.startPos[1])*t+m.startPos[1])*kFix),
            truncF(((m.stopPos[2]-m.startPos[2])*t+m.startPos[2])*kFix)};
        buf.add(current,static_cast<int32_t>(tick),p,slerp(m.startRot,m.stopRot,t));
        if(tick==0xffffffffu)break;
    }
}
}
