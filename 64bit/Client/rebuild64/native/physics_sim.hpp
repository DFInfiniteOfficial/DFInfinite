#pragma once
// Native physics of the x64 SFMiddleWare (chunk C). Recovered from the UNPATCHED sfmiddleware_backup_pre_borderless.dll;
// addresses, evidence grades and the parts that are inferred: PLAYABLE_C_PHYSICS.md. Tags in comments:
//   [D] read from the disassembly, [G] Ghidra decompile only, [I] inference (not original evidence).
// Units: positions are 16.16 fixed point (int32, 1/65536 m) like the engine objects; vectors are float (single
// precision, SSE scalar arithmetic as in the original). Row-vector conventions as D3DX.
#include "collision.hpp"
#include <algorithm>
#include <array>
#include <cmath>
#include <functional>
#include <limits>
#include <map>
#include <memory>
#include <unordered_map>
#include <vector>
namespace df64::phys {
using V3=std::array<float,3>;
using Q4=std::array<float,4>;   // x,y,z,w (D3DXQUATERNION memory order)
using Fix3=std::array<int32_t,3>;
constexpr float kFix=65536.0f;                 // 016a95e8
constexpr float kUnfix=1.52587890625e-05f;     // 016a95fc / 016a962c / 01624448
constexpr float kFltMax=3.4028235e+38f;
constexpr V3 kUp{0.0f,1.0f,0.0f};              // 016a9688/8c/90
// PhysicsObjectType bits (012b10a0).
namespace type_bits {
constexpr uint32_t staticObject=1,liquid=2,waterfall=4,river=8,tombstone=0x10,ladder=0x20,character=0x40,mount=0x80,smallBoat=0x100,
    tank=0x200,largeBoat=0x400,elevator=0x800,spawnable=0x1000,wildLife=0x2000,repulsive=0x4000,mediumBoat=0x8000,
    targetableNonCollider=0x10000,seaMonster=0x20000,bipedMonster=0x40000,quadpedMonster=0x80000,flyingMonster=0x100000;
constexpr uint32_t ignoreDynamicMask=0x1ebfc0;  // 013de9d0 / 013dffc0 / 013d9160
}
// ---------------------------------------------------------------- math
inline V3 add(const V3& a,const V3& b){return {a[0]+b[0],a[1]+b[1],a[2]+b[2]};}
inline V3 sub(const V3& a,const V3& b){return {a[0]-b[0],a[1]-b[1],a[2]-b[2]};}
inline V3 mul(const V3& a,float s){return {a[0]*s,a[1]*s,a[2]*s};}
inline V3 neg(const V3& a){return {-a[0],-a[1],-a[2]};}
inline float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
inline V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
inline float length(const V3& a){return std::sqrt(dot(a,a));}
inline bool isZero(const V3& a){return a[0]==0.0f && a[1]==0.0f && a[2]==0.0f;}
// D3DXVec3Normalize: a zero vector stays zero.
inline V3 normalize(const V3& a){const float l=length(a);if(!(l>0.0f))return {0.0f,0.0f,0.0f};const float inv=1.0f/l;return mul(a,inv);}
// 0125d800: all |v_i| <= eps.
inline bool within(const V3& v,float eps){return std::fabs(v[0])<=eps && std::fabs(v[1])<=eps && std::fabs(v[2])<=eps;}
// CRT acos (014f8d30) of a clamped cosine; the callers clamp to [-1,1] before the call (0125dc20 and inline code).
inline float acosClamped(float c){if(-1.0f>c)c=-1.0f;else if(c>1.0f)c=1.0f;return static_cast<float>(std::acos(static_cast<double>(c)));}
// D3DXQuaternionMultiply(out,q1,q2) = Hamilton q2*q1.
inline Q4 qmul(const Q4& q1,const Q4& q2){
    const float ax=q2[0],ay=q2[1],az=q2[2],aw=q2[3],bx=q1[0],by=q1[1],bz=q1[2],bw=q1[3];
    return {aw*bx+ax*bw+ay*bz-az*by,aw*by-ax*bz+ay*bw+az*bx,aw*bz+ax*by-ay*bx+az*bw,aw*bw-ax*bx-ay*by-az*bz};
}
// 0125e0b0: v' = q (v,0) q* via two D3DXQuaternionMultiply calls (conj, v) then (.., q).
inline V3 rotate(const Q4& q,const V3& v){
    const Q4 conj{-q[0],-q[1],-q[2],q[3]};const Q4 p{v[0],v[1],v[2],0.0f};
    const Q4 r=qmul(qmul(conj,p),q);return {r[0],r[1],r[2]};
}
// D3DXQuaternionRotationYawPitchRoll(yaw,0,0).
inline Q4 qyaw(float yaw){const float h=yaw*0.5f;return {0.0f,std::sin(h),0.0f,std::cos(h)};}
// D3DXQuaternionRotationAxis (the axis is normalized).
inline Q4 qaxis(const V3& axis,float angle){const V3 n=normalize(axis);const float s=std::sin(angle*0.5f);return {n[0]*s,n[1]*s,n[2]*s,std::cos(angle*0.5f)};}
// 0125e300 [D]: yaw = atan2(2(yw+zx), w²-x²-y²+z²) (x87, stored as float).
inline float yawOf(const Q4& q){
    const double x=q[0],y=q[1],z=q[2],w=q[3];
    return static_cast<float>(std::atan2(2.0*(y*w+z*x),w*w-x*x-y*y+z*z));
}
// 0125e430 [D]: shortest arc from a to b (both normalized first); |1-d|<=1e-6 identity; |d+1|<=1e-6 half turn [I axis].
inline Q4 qarc(const V3& a0,const V3& b0){
    const V3 a=normalize(a0),b=normalize(b0);const float d=dot(a,b);
    if(std::fabs(1.0f-d)<=9.999999974752427e-07f)return {0.0f,0.0f,0.0f,1.0f};
    if(std::fabs(d+1.0f)<=9.999999974752427e-07f){   // 0125d9d0 perpendicular axis, D3DXQuaternionRotationAxis(pi) [I axis choice]
        V3 axis=cross(a,V3{1.0f,0.0f,0.0f});if(length(axis)<1e-6f)axis=cross(a,V3{0.0f,1.0f,0.0f});return qaxis(axis,3.1415927f);}
    const float s=std::sqrt((1.0f+d)*2.0f);const float inv=1.0f/s;const V3 c=cross(a,b);
    return {c[0]*inv,c[1]*inv,c[2]*inv,s*0.5f};
}
// ---------------------------------------------------------------- 16.16 fixed point
// 0125c760 cvttss2si(v*65536): out-of-range gives the integer indefinite value.
inline int32_t toFix(float v){const float s=v*kFix;if(!(s>-2147483648.0f && s<2147483648.0f))return std::numeric_limits<int32_t>::min();return static_cast<int32_t>(s);}
inline int32_t truncF(float v){if(!(v>-2147483648.0f && v<2147483648.0f))return std::numeric_limits<int32_t>::min();return static_cast<int32_t>(v);}
inline float fromFix(int32_t v){return static_cast<float>(v)*kUnfix;}
inline int32_t wrapAdd(int32_t a,int32_t b){return static_cast<int32_t>(static_cast<uint32_t>(a)+static_cast<uint32_t>(b));}
inline int32_t wrapSub(int32_t a,int32_t b){return static_cast<int32_t>(static_cast<uint32_t>(a)-static_cast<uint32_t>(b));}
inline Fix3 fadd(const Fix3& a,const Fix3& b){return {wrapAdd(a[0],b[0]),wrapAdd(a[1],b[1]),wrapAdd(a[2],b[2])};}   // 0125cd00
inline Fix3 fsub(const Fix3& a,const Fix3& b){return {wrapSub(a[0],b[0]),wrapSub(a[1],b[1]),wrapSub(a[2],b[2])};}   // 0125ccd0 (b - a order at the call sites)
inline V3 fvec(const Fix3& a){return {fromFix(a[0]),fromFix(a[1]),fromFix(a[2])};}
inline Fix3 fixOf(const V3& v){return {toFix(v[0]),toFix(v[1]),toFix(v[2])};}
// 0122ca20 [D]: x87 sqrt of the integer squares, times 1.52587890625e-05.
// Note: MSVC long double == double (53-bit), on x64 and in the SSE2 /fp:precise x86 oracle (tests/stream_x86) alike, so this is not x87 80-bit; sums of squares above 2^53 (beyond ~1.4 km) round, which can only flip an exact-boundary comparison, and passing the x86 oracle does not prove x87 parity.
inline float fixLength(const Fix3& d){
    const long double x=d[0],y=d[1],z=d[2];
    return static_cast<float>(std::sqrt(static_cast<double>(x*x+y*y+z*z))*static_cast<double>(kUnfix));
}
// 012e4330 [D]: a + cvttss2si(float(b-a)*t), clamped to [0xc0000001, 0x3fffffff] per component.
inline Fix3 fixLerp(const Fix3& a,const Fix3& b,float t){
    Fix3 out{};for(size_t i=0;i<3;++i){int32_t v=wrapAdd(truncF(static_cast<float>(wrapSub(b[i],a[i]))*t),a[i]);
        if(v<static_cast<int32_t>(0xc0000001u))v=static_cast<int32_t>(0xc0000001u);else if(v>0x3fffffff)v=0x3fffffff;out[i]=v;}
    return out;
}
// 01268d70 [D]: cvttss2si(float(v)*s).
inline Fix3 fixScale(const Fix3& v,float s){return {truncF(static_cast<float>(v[0])*s),truncF(static_cast<float>(v[1])*s),truncF(static_cast<float>(v[2])*s)};}
// cvttss2si(v_i*65536) of a float displacement.
inline Fix3 fixOffset(const V3& v){return {truncF(v[0]*kFix),truncF(v[1]*kFix),truncF(v[2]*kFix)};}
// ---------------------------------------------------------------- shapes
struct Sphere {V3 c{};float r=0.0f;};
// SFAABBTREECOLLISIONSCHEME (flags 0x0c: items index a render index buffer; 0x2c: own geometry).
struct TriangleMesh {
    CollisionMesh tree;std::vector<V3> vertices;std::vector<uint32_t> indices;
    bool triangle(uint32_t item,std::array<V3,3>& t)const{
        if(uint64_t(item)+2>=indices.size())return false;
        for(size_t k=0;k<3;++k){const auto ix=indices[item+k];if(ix>=vertices.size())return false;t[k]=vertices[ix];}
        return true;
    }
    template<class F> void query(const std::array<float,6>& box,F&& f)const{
        if(tree.nodes.empty())return;std::vector<uint32_t> stack{0};
        while(!stack.empty()){
            const auto index=stack.back();stack.pop_back();const auto& node=tree.nodes[index];bool overlap=true;
            for(size_t a=0;a<3;++a)if(node.box[a]>box[a+3]||node.box[a+3]<box[a])overlap=false;
            if(!overlap)continue;
            if(node.count==0){stack.push_back(node.first);stack.push_back(node.first+1);continue;}
            for(uint32_t k=0;k<node.count;++k)f(tree.items[node.first+k]);
        }
    }
};
namespace scheme_kind {constexpr uint32_t dummy=0,sphere=2,sphereCollection=0xb,aabbRender=0xc,aabbOwn=0x2c;}
struct Shape {uint32_t kind=scheme_kind::dummy;std::vector<Sphere> spheres;std::shared_ptr<const TriangleMesh> mesh;V3 boundCenter{};float boundRadius=0.0f;};
// A static (non-simulated) collision object: terrain, props, liquids, ladders. Placement as the level objects
// (world = local * R + position, R rows from placementMatrix).
struct StaticObject {
    uint64_t key=0,engineGuid=0,ownerGuid=0;uint32_t typeId=0,physicsType=type_bits::staticObject;int32_t resourceType=-1;bool enabled=true;
    Fix3 fixed{};std::array<float,9> rot{1,0,0,0,1,0,0,0,1};std::shared_ptr<const Shape> shape;std::array<float,6> box{};
    // SFPhysicsObject defaults (012b0f60): repulsion window +0x8c/+0x90, push scale +0x88 [D defaults].
    float repulseMin=0.0f,repulseMax=3.1415927f,pushScale=1.0f;
    V3 toLocal(const V3& worldOffset)const{return {dot(worldOffset,V3{rot[0],rot[1],rot[2]}),dot(worldOffset,V3{rot[3],rot[4],rot[5]}),dot(worldOffset,V3{rot[6],rot[7],rot[8]})};}
    V3 toWorldDir(const V3& n)const{return {n[0]*rot[0]+n[1]*rot[3]+n[2]*rot[6],n[0]*rot[1]+n[1]*rot[4]+n[2]*rot[7],n[0]*rot[2]+n[1]*rot[5]+n[2]*rot[8]};}
    // 01390c80: sphere centre of the moving object (identity rotation during the sweep, 013d8f60) in this object's space.
    V3 local(const Fix3& p,const V3& offset)const{return toLocal(add(fvec(fsub(p,fixed)),offset));}
    V3 worldPoint(const V3& l)const{return add(toWorldDir(l),fvec(fixed));}
};
// Uniform grid of static objects (port: the original keeps sphere trees world+0x14c/+0x164, not reproduced).
class StaticScene {
    std::unordered_map<uint64_t,StaticObject> objects_;std::unordered_map<int64_t,std::vector<uint64_t>> cells_;
    static constexpr float kCell=64.0f;
    static int32_t cell(float v){return static_cast<int32_t>(std::floor(v/kCell));}
    static int64_t cellKey(int32_t x,int32_t z){return (static_cast<int64_t>(x)<<32)^static_cast<uint32_t>(z);}
    static void checkFits(const std::array<float,6>& b){
        const int32_t x0=cell(b[0]),x1=cell(b[3]),z0=cell(b[2]),z1=cell(b[5]);
        if(int64_t(x1)-x0>4096 || int64_t(z1)-z0>4096)throw std::runtime_error("static collision object too large for the grid");
    }
    template<class F> static void cellsOf(const std::array<float,6>& b,F&& f){
        checkFits(b);
        const int32_t x0=cell(b[0]),x1=cell(b[3]),z0=cell(b[2]),z1=cell(b[5]);
        for(int32_t x=x0;x<=x1;++x)for(int32_t z=z0;z<=z1;++z)f(cellKey(x,z));
    }
public:
    void add(StaticObject o){
        // Reject an oversized box before anything changes, so a refused object is neither half-inserted (listed in
        // objects_ but in no cell, and then impossible to remove) nor replaces the key's current object.
        checkFits(o.box);
        remove(o.key);const auto key=o.key;const auto box=o.box;objects_.emplace(key,std::move(o));
        cellsOf(box,[&](int64_t c){cells_[c].push_back(key);});
    }
    void remove(uint64_t key){
        const auto it=objects_.find(key);if(it==objects_.end())return;
        cellsOf(it->second.box,[&](int64_t c){auto ci=cells_.find(c);if(ci==cells_.end())return;auto& v=ci->second;v.erase(std::remove(v.begin(),v.end(),key),v.end());if(v.empty())cells_.erase(ci);});
        objects_.erase(it);
    }
    const StaticObject* find(uint64_t key)const{const auto it=objects_.find(key);return it==objects_.end()?nullptr:&it->second;}
    StaticObject* find(uint64_t key){const auto it=objects_.find(key);return it==objects_.end()?nullptr:&it->second;}
    size_t size()const{return objects_.size();}
    const StaticObject* findEngine(uint64_t guid)const{for(const auto& pair:objects_)if(pair.second.engineGuid==guid)return &pair.second;return nullptr;}
    StaticObject* findEngine(uint64_t guid){for(auto& pair:objects_)if(pair.second.engineGuid==guid)return &pair.second;return nullptr;}
    template<class F> void query(const std::array<float,6>& box,F&& f)const{
        std::vector<uint64_t> keys;cellsOf(box,[&](int64_t c){auto ci=cells_.find(c);if(ci!=cells_.end())keys.insert(keys.end(),ci->second.begin(),ci->second.end());});
        std::sort(keys.begin(),keys.end());keys.erase(std::unique(keys.begin(),keys.end()),keys.end());
        for(auto k:keys){const auto& o=objects_.at(k);bool overlap=true;for(size_t a=0;a<3;++a)if(o.box[a]>box[a+3]||o.box[a+3]<box[a])overlap=false;if(overlap)f(o);}
    }
};
// ---------------------------------------------------------------- swept sphere vs triangle (013916b0 per triangle)
// Result of 01401340 / 01400f60: type 1 = embedded (initially intersecting), 2 = hit at t, 3 = none.
struct TriResult {int type=3;float t=1.0f;bool movingAway=false;V3 normal{};};
// 0124b760 [D]: roots of a t² + b t + c; returns the root count (2 sorted ascending in x1<=x2), -1 for 0=0.
inline int quadratic(float a,float b,float c,float& x1,float& x2){
    if(a==0.0f){if(b==0.0f)return c==0.0f?-1:0;if(c==0.0f){x1=0.0f;return 1;}x1=-(c/b);return 1;}
    const float disc=b*b-a*c*4.0f;
    if(0.0f>disc)return 0;
    if(disc>0.0f){const float sign=b>=0.0f?1.0f:-1.0f;const float q=static_cast<float>((std::sqrt(static_cast<double>(disc))*sign+b)*-0.5);
        float r0=q/a,r1=c/q;if(r0>r1)std::swap(r0,r1);x1=r0;x2=r1;return 2;}
    x1=-(b/(a*2.0f));return 1;
}
// 014008f0 [D partial]: sphere (c, r) moving by d against the infinite cylinder of edge v0-v1, then the segment range.
//   embedded: the plane test said embedded and the centre is within r of the edge line inside the segment.
inline void edgeTest(const V3& c,const V3& d,float r,float r2,const V3& v0,const V3& v1,bool planeEmbedded,
                     bool& hit,float& tHit,float& param,bool& embedded,bool& twoRoots){
    hit=false;embedded=false;twoRoots=false;param=std::numeric_limits<float>::quiet_NaN();
    const V3 edge=sub(v1,v0);const float len=length(edge);const V3 e=normalize(edge);const V3 m=sub(c,v0);
    const float me=dot(m,e);
    if(planeEmbedded){
        const V3 closest=add(v0,mul(e,me));const float dist=length(sub(closest,c));
        if(r>dist && me>=0.0f && len>=me){embedded=true;param=me/len;return;}
    }
    const float de=dot(d,e);
    const float a=dot(d,d)-de*de,b=(dot(m,d)-me*de)*2.0f,cc=dot(m,m)-me*me-r2;
    float x1=0.0f,x2=0.0f;
    if(quadratic(a,b,cc,x1,x2)==2){
        twoRoots=true;
        if(0.0f<x1 && x1<=1.0f){const float s=x1*de+me;if(s>=0.0f && len>=s){hit=true;tHit=x1;}param=s/len;}
    }
}
// 01400810 [D partial]: sphere against a vertex.
inline void vertexTest(const V3& c,const V3& d,float r2,const V3& v,bool& hit,float& tHit,bool& embedded){
    hit=false;embedded=false;const V3 m=sub(c,v);const float mm=dot(m,m);
    if(r2>mm){embedded=true;return;}
    const float b=dot(d,m)*2.0f;
    if(b<=0.0f){float x1=0.0f,x2=0.0f;if(quadratic(dot(d,d),b,mm-r2,x1,x2)==2 && 0.0f<x1 && x1<=1.0f){hit=true;tHit=x1;}}
}
// 01400f60 [D partial]: one edge (v0 = edge start) after the face test missed the triangle interior.
inline void edgeAndVertex(const V3& c,const V3& d,float r,float r2,const V3& v0,const V3& v1,bool planeEmbedded,TriResult& res){
    bool hit=false,embedded=false,two=false;float t=0.0f,param=0.0f;
    edgeTest(c,d,r,r2,v0,v1,planeEmbedded,hit,t,param,embedded,two);
    if(hit){
        if(t<res.t){res.type=2;res.t=t;res.normal=sub(add(c,mul(d,t)),add(v0,mul(sub(v1,v0),param)));}
        return;
    }
    if(embedded){
        res.type=1;res.t=0.0f;res.normal=sub(c,add(v0,mul(sub(v1,v0),param)));res.movingAway=dot(res.normal,d)>=0.0f;return;
    }
    // Vertex v0 only when the cylinder had two roots and the projection fell before the edge start ([I]: the original
    // reads an uninitialised projection when the root is outside (0,1]; treated as "not before the start").
    if(two && param<0.0f){
        bool vh=false,ve=false;float vt=0.0f;vertexTest(c,d,r2,v0,vh,vt,ve);
        if(ve){res.type=1;res.t=0.0f;res.normal=sub(c,v0);res.movingAway=dot(res.normal,d)>=0.0f;return;}
        if(vh && vt<res.t){res.t=vt;res.type=2;res.normal=sub(add(c,mul(d,vt)),v0);}
    }
}
// 01372c60 / 01372df0 [G]: barycentric (u,v) on the dominant plane; inside iff u>=0, v>=0, 1-u-v>=0.
inline bool insideTriangle(const V3& p,const V3& a,const V3& b,const V3& c){
    const V3 v0=sub(c,a),v1=sub(b,a),v2=sub(p,a);
    const float d00=dot(v0,v0),d01=dot(v0,v1),d11=dot(v1,v1),d20=dot(v2,v0),d21=dot(v2,v1);
    const float den=d00*d11-d01*d01;if(den==0.0f)return false;
    const float u=(d11*d20-d01*d21)/den,v=(d00*d21-d01*d20)/den;
    return u>=0.0f && v>=0.0f && (1.0f-u)-v>=0.0f;
}
// 01401340 [D]: plane (n,dist) from D3DXPlaneFromPoints; c = start centre, d = displacement, r radius;
// res.t holds the best time so far (a later hit must be earlier).
inline void sweepTriangle(const V3& c,const V3& d,float r,float r2,const std::array<V3,3>& tri,const V3& n,float planeD,TriResult& res){
    const float s0=dot(c,n)+planeD,vn=dot(n,d);
    bool embedded=false;float t=0.0f;V3 q{};
    if(vn==0.0f){
        embedded=true;if(0.0f>s0)return;if(s0>r)return;
        q=sub(c,mul(n,s0));
    }else{
        const float inv=1.0f/vn;const float t1=(r-s0)*inv,t0=-(inv*s0);
        if(t0>t1){
            if(t1>0.0f){if(t1>res.t)return;t=t1;q=sub(add(c,mul(d,t1)),mul(n,r));}
            else{if(0.0f>t0)return;t=0.0f;embedded=true;q=sub(c,mul(n,s0));}
        }else{
            if(t0>0.0f){if(t0>res.t)return;t=t0;q=add(c,mul(d,t0));}
            else{if(0.0f>t0)return;t=0.0f;embedded=true;q=sub(c,mul(n,s0));}
        }
    }
    if(insideTriangle(q,tri[0],tri[1],tri[2])){
        if(embedded){res.type=1;res.t=0.0f;res.normal=n;res.movingAway=vn>=0.0f;return;}
        if(0.0f>vn){res.type=2;res.t=t;res.normal=n;}
        return;
    }
    edgeAndVertex(c,d,r,r2,tri[0],tri[1],embedded,res);
    edgeAndVertex(c,d,r,r2,tri[1],tri[2],embedded,res);
    edgeAndVertex(c,d,r,r2,tri[2],tri[0],embedded,res);
}
// D3DXPlaneFromPoints and the 1e-5 unit check of 013916b0.
inline bool planeOf(const std::array<V3,3>& t,V3& n,float& d){
    n=normalize(cross(sub(t[1],t[0]),sub(t[2],t[0])));d=-dot(n,t[0]);
    return std::fabs(dot(n,n)-1.0f)<=9.999999747378752e-06f;
}
// Closest point on a triangle (01372760 [I: standard Ericson region test]).
inline V3 closestOnTriangle(const V3& p,const V3& a,const V3& b,const V3& c){
    const V3 ab=sub(b,a),ac=sub(c,a),ap=sub(p,a);const float d1=dot(ab,ap),d2=dot(ac,ap);
    if(d1<=0.0f && d2<=0.0f)return a;
    const V3 bp=sub(p,b);const float d3=dot(ab,bp),d4=dot(ac,bp);if(d3>=0.0f && d4<=d3)return b;
    const float vc=d1*d4-d3*d2;if(vc<=0.0f && d1>=0.0f && d3<=0.0f)return add(a,mul(ab,d1/(d1-d3)));
    const V3 cp=sub(p,c);const float d5=dot(ab,cp),d6=dot(ac,cp);if(d6>=0.0f && d5<=d6)return c;
    const float vb=d5*d2-d1*d6;if(vb<=0.0f && d2>=0.0f && d6<=0.0f)return add(a,mul(ac,d2/(d2-d6)));
    const float va=d3*d6-d5*d4;if(va<=0.0f && (d4-d3)>=0.0f && (d5-d6)>=0.0f)return add(b,mul(sub(c,b),(d4-d3)/((d4-d3)+(d5-d6))));
    const float den=1.0f/(va+vb+vc);return add(a,add(mul(ab,vb*den),mul(ac,vc*den)));
}
// ---------------------------------------------------------------- 013d3f10 [G]: direction under contact planes
// Candidates: the plane-slides of p (cross(cross(up,p),n) or the projection), the crease directions of normal pairs,
// optionally p itself; valid when no normal opposes it; the valid candidate most aligned with p wins.
inline bool constrainDirection(const std::vector<V3>& normals,const V3& p,bool includeP,float eps,V3& out){
    std::vector<V3> candidates;
    for(const auto& n:normals){
        const V3 a=cross(kUp,p);V3 c=cross(a,n);
        if(std::fabs(length(c))<=9.999999974752427e-07f || dot(c,p)<0.0f){const float k=eps-dot(n,p);c=add(p,mul(n,k));}
        else c=add(normalize(c),mul(n,eps));
        if(std::fabs(length(c))>9.999999747378752e-06f){c=normalize(c);if(dot(n,c)>=0.0f && dot(p,c)>=0.0f)candidates.push_back(c);}
    }
    for(size_t i=0;i<normals.size();++i)for(size_t j=i+1;j<normals.size();++j){
        const V3& a=normals[i];const V3& b=normals[j];
        if(!(std::fabs(1.0f-dot(a,b))>9.999999747378752e-05f))continue;
        V3 e=cross(a,b);if(!(std::fabs(length(e))>9.999999747378752e-06f))continue;
        e=normalize(e);const float s=dot(p,e);if(!(std::fabs(s)>9.999999974752427e-07f))continue;
        if(s<0.0f)e=neg(e);
        e=normalize(add(add(mul(a,eps),mul(b,eps)),e));
        if(dot(e,a)>=0.0f && dot(e,b)>=0.0f)candidates.push_back(e);
    }
    if(includeP)candidates.push_back(p);
    std::vector<V3> valid;
    for(const auto& c:candidates){bool ok=true;for(const auto& n:normals)if(dot(n,c)<0.0f){ok=false;break;}if(ok)valid.push_back(c);}
    if(valid.empty()){out=p;return false;}
    float best=-kFltMax;size_t index=0;
    for(size_t i=0;i<valid.size();++i){const float s=dot(valid[i],p);if(best<s){best=s;index=i;}}
    out=valid[index];return true;
}
// ---------------------------------------------------------------- bodies
struct Contact {
    uint64_t other=0;bool otherDynamic=false;uint32_t otherType=type_bits::staticObject;int32_t otherResource=-1;
    uint32_t sphere=0,feature=0xffffffffu;V3 normal{0.0f,1.0f,0.0f};int32_t step=0;
    float otherRepulseMin=0.0f,otherRepulseMax=3.1415927f,otherPushScale=1.0f;
};
struct WaterTransition {float submerged=2.0f,surface=1.0f,touching=0.0f,floating=1.5f;};   // +0x94/+0x9c/+0xa0/+0x98 [I mapping]
struct WalkController;
struct Body {
    uint64_t guid=0;uint32_t type=type_bits::character;
    Fix3 cur{},next{};V3 vel{},nextVel{},force{};Q4 rotation{0.0f,0.0f,0.0f,1.0f};   // dyn +0x04 +0x2c +0x10 +0x38 +0xb0; engine +0x04
    bool streamControlled=false;
    bool externalForce=false,overrideMaxVel=false;float overrideMaxVelValue=0.0f;   // +0xe0 +0xe1 +0xe4
    float maxVelocity=4.0f,slopeLimit=1.2217305f,impulseScale=1.0f,friction=3.0f;   // +0xa8 +0xac +0x88 +0x58 (01369f30, 012b0f60 [D])
    bool forceFields=true,collideLiquids=false,stable=true,rest=true,hasContacts=false,collisionEnabled=true;  // +0x5c +0x5d +0x54 +0x55 +0x56 COOB+0x2d
    int32_t waterState=0,waterResource=-1,physicsInt60=0;float waterDistance=kFltMax,originWaterDistance=kFltMax;WaterTransition water;
    std::vector<Sphere> spheres;V3 boundCenter{};float boundRadius=0.0f;
    std::vector<Contact> contacts;
    std::shared_ptr<WalkController> controller;
    std::vector<std::pair<V3,bool>> impulses;   // queued 0x88 mode 4 force events (vector, CapForceToXZPlane) [I]
    Fix3 engine{};bool engineValid=false;
    Fix3 renderPrev{};bool renderPrevValid=false;   // eng +0x9c: pre-step position, render interpolation start (0133d9e0 / 0133c740) [D]
};
// SFWalkPhysicsController (ctor 012d7410 [D], vtbl 01611af0).
struct WalkController {
    uint64_t guid=0,objectGuid=0;bool attached=false;   // +0x28 GUID, +0x18 attached object
    uint64_t requesting=0,requestGuid=0;                 // +0x50 / +0x58 (posted in 0x62f)
    bool active=false;                                   // +0x08
    float dt=0.04f;                                      // +0x30 (XMM1 at construction = step time [I])
    bool moving=false;V3 pushDir{0.0f,0.0f,-1.0f};       // +0x38, +0x3c (016a9694..9c)
    bool jump=false,sidestep=false;                      // +0x48 +0x49
    float jumpHeight=1.0f,fallSteeringAcceleration=2.5f,fallSteeringMaxVelocity=2.0f;          // +0x64 +0x68 +0x6c
    float pitchSpeedStartAttenuateAngle=0.3f,pitchSpeedEndAttenuation=0.7f,loosingControlVelocityFactor=1.2f;  // +0x70 +0x74 +0x78
    float timeFromZeroToMaxSpeed=0.3f,timeFromMaxToZeroSpeed=0.3f;                             // +0x7c +0x80
    bool canDoubleJump=false;float sidestepSpeed=6.0f,sidestepAngle=0.3f;                       // +0x84 +0x88 +0x8c
    float ramp=0.0f;int32_t airSteps=0x2a;bool doubleJumped=false;                             // +0xb0 +0xb4 +0xb8
    bool pendingDoubleJumpResponse=false;
};
// ---------------------------------------------------------------- engine object link
struct EngineLink {
    virtual ~EngineLink()=default;
    virtual bool pose(uint64_t guid,Fix3& position,Q4& rotation)const=0;   // render object +0x14 / +0x04
    virtual void setPosition(uint64_t guid,const Fix3& position)=0;        // 012e5780 reinsertion
};
// ---------------------------------------------------------------- simulation (SFPhysicsSystem 0127c980, sim 0133b860/0133b930)
class Simulation {
public:
    struct Settings {
        V3 gravity{0.0f,-9.80665f,0.0f};                // +0x08 (c11ce80a) [D]
        double step=0.03999999910593033;                // +0x20 (0x3fa47ae140000000, written by 0127c980) [D]
        int32_t maxCatchUp=25,iterations=3,waterRate=1;  // +0x2c +0x28 +0x34 [D]
        float maxVelocity=25.0f,repulsePush=15.0f;      // +0x38 +0x3c [D]
    };
    struct Stats {uint64_t steps=0,sweeps=0,hits=0,penetrations=0,groundSnaps=0,contactsAdded=0,contactsRemoved=0;};
    std::function<void()> stepEnd;                        // 0133fa80 sensor point
    // swim_dev hooks (physics extension layer; swim_dev/INTEGRATION.md):
    // controllerStep = vtbl+0x20 for bodies without a walk controller, controllerPost = vtbl+0x24 after the collision,
    // controllerRest = vtbl+0x2c (returns false when the body has none), waterQuery replaces waterUpdate,
    // frameReset = vtbl+0x28 after a frame with steps, extStepBegin / extStepEnd = start / end of every step.
    std::function<void(Body&)> controllerStep,controllerPost,waterQuery;
    std::function<bool(const Body&,bool&,bool&)> controllerRest;
    std::function<void()> frameReset,extStepBegin,extStepEnd;
    std::function<void(Body&)> doubleJump;                // 012d7c60 response 0x62f
    // DF64 diagnostics (NOT original, 2026-10-28): told every jump decision of a walk controller (ground jump, air jump
    // pulse accepted / refused, landing reset of the air jump). Read-only; unset = no cost.
    std::function<void(const char*,const WalkController&,const Body&)> jumpTrace;
    // DF64 admin tools (admin_env.txt, NOT original): GM speed multiplier / fly on ONE body (the local controlled
    // character or mount). body == 0 (default) leaves every step exactly as the original.
    struct AdminMovement {uint64_t body=0;float speed=1.0f;bool fly=false,up=false,down=false;float pitchSin=0.0f;};
    AdminMovement admin;
    // Fly applies to the local character's active walk controller only (a mount, swimming or a ladder ignore it).
    bool adminFlying(const Body& b)const{return admin.body&&admin.fly&&b.guid==admin.body&&b.type==type_bits::character&&b.controller&&b.controller->active;}
    bool adminBody(const Body& b)const{return admin.body&&b.guid==admin.body&&(admin.fly||admin.speed!=1.0f)&&(b.type==type_bits::character||b.type==type_bits::mount);}
private:
    Settings s_;StaticScene& scene_;EngineLink& engine_;std::map<uint64_t,Body> bodies_;
    int32_t stepNumber_=0,stepBase_=0,lastWater_=0;double simulated_=0.0,alpha_=0.0;bool started_=false;Stats stats_;
public:
    // swim_dev platform hooks (swim_dev/src/platform_physics.hpp): pairFilter = 013d9160 type filter of a sweep
    // candidate (false = skipped), dynamicObjects = other bodies offered as sweep candidates (012e5ae0), dynamicObject =
    // such a body by GUID for the contact refresh, ladderContact = 0125e940 facing test (0xd5 sensor).
    std::function<bool(const Body&,const StaticObject&)> pairFilter;
    std::function<void(const Body&,const std::array<float,6>&,const std::function<void(const StaticObject&)>&)> dynamicObjects;
    std::function<const StaticObject*(uint64_t)> dynamicObject;
    std::function<bool(const Body&)> ladderContact;
    // 0133d380 with an ignore mask (platform carry 0133e5a0: 0xc00c0).
    void collideMasked(Body& b,uint32_t ignoreMask){collide(b,ignoreMask);}
private:
    struct Info {float toi=1.0f;bool hit=false,pen=false;Contact contact;};
    // ---------- contacts (0133c0c0 / 0133bed0 / 0133c1f0)
    void addContact(Body& b,Contact c){
        c.step=stepNumber_;
        for(auto& e:b.contacts)if(e.other==c.other && e.otherDynamic==c.otherDynamic && e.sphere==c.sphere && e.feature==c.feature){e=c;return;}
        if(b.contacts.empty() && !b.hasContacts)b.hasContacts=true;
        b.contacts.push_back(c);++stats_.contactsAdded;
    }
    void removeContactAt(Body& b,size_t i){b.contacts.erase(b.contacts.begin()+static_cast<std::ptrdiff_t>(i));++stats_.contactsRemoved;if(b.contacts.empty() && b.hasContacts)b.hasContacts=false;}
    // 01392120 [G]: still touching when 0 <= plane distance <= r+0.01 and 1e-5 <= |c - closest| <= r+0.01.
    bool refreshContact(const Body& b,const Fix3& at,Contact& c)const{
        const StaticObject* o=nullptr;   // swim_dev platform: a dynamic contact is refreshed against the other body
        if(c.otherDynamic){if(!dynamicObject)return false;o=dynamicObject(c.other);}else o=scene_.find(c.other);
        if(!o || !o->enabled || !o->shape || c.sphere>=b.spheres.size())return false;
        const auto& sp=b.spheres[c.sphere];const V3 lc=o->local(at,sp.c);const float tol=sp.r+0.01f;
        if(o->shape->mesh){
            std::array<V3,3> t{};if(!o->shape->mesh->triangle(c.feature,t))return false;V3 n{};float d=0.0f;planeOf(t,n,d);
            const float s=dot(lc,n)+d;if(!(0.0f<=s && s<=tol))return false;
            const V3 cp=closestOnTriangle(lc,t[0],t[1],t[2]);const V3 delta=sub(lc,cp);const float dist=length(delta);
            if(!(9.999999747378752e-06f<=dist && dist<=tol))return false;
            c.normal=normalize(o->toWorldDir(mul(delta,1.0f/dist)));return true;
        }
        // Sphere schemes (013678b0 not traced) [I]: centre distance within r_a + r_b + 0.01.
        if(c.feature>=o->shape->spheres.size())return false;const auto& os=o->shape->spheres[c.feature];
        const V3 delta=sub(lc,os.c);const float dist=length(delta);if(!(dist>9.999999747378752e-06f && dist<=tol+os.r))return false;
        c.normal=normalize(o->toWorldDir(mul(delta,1.0f/dist)));return true;
    }
    void refreshContacts(Body& b,const Fix3& at){
        for(size_t i=0;i<b.contacts.size();){if(refreshContact(b,at,b.contacts[i]))++i;else removeContactAt(b,i);}
    }
    std::vector<V3> normals(const Body& b)const{std::vector<V3> n;n.reserve(b.contacts.size());for(const auto& c:b.contacts)n.push_back(c.normal);return n;}
    // ---------- sweep (012e5ae0 -> 013d9160 -> 012bb910/01366220 -> 013916b0 -> 01401340)
    std::array<float,6> sweptBox(const Body& b,const Fix3& from,const Fix3& to)const{
        const V3 a=add(fvec(from),b.boundCenter),c=add(fvec(to),b.boundCenter);const float r=b.boundRadius+0.01f;
        return {std::min(a[0],c[0])-r,std::min(a[1],c[1])-r,std::min(a[2],c[2])-r,std::max(a[0],c[0])+r,std::max(a[1],c[1])+r,std::max(a[2],c[2])+r};
    }
    Contact contactFor(const StaticObject& o,uint32_t sphere,uint32_t feature,const V3& localNormal)const{
        Contact c;c.other=o.key;c.otherType=o.physicsType;c.otherResource=o.resourceType;c.sphere=sphere;c.feature=feature;
        c.normal=normalize(o.toWorldDir(normalize(localNormal)));c.otherRepulseMin=o.repulseMin;c.otherRepulseMax=o.repulseMax;c.otherPushScale=o.pushScale;return c;
    }
    void pairSweep(const Body& b,const StaticObject& o,const Fix3& from,const Fix3& to,Info& info,std::vector<Contact>& pens)const{
        if(!o.shape || o.shape->kind==scheme_kind::dummy)return;
        for(uint32_t si=0;si<b.spheres.size();++si){
            const auto& sp=b.spheres[si];const V3 start=o.local(from,sp.c),end=o.local(to,sp.c),d=sub(end,start);
            const float r=sp.r,r2=r*r;bool found=false;float best=info.toi;uint32_t bestFeature=0;V3 bestNormal{};
            if(o.shape->mesh){
                const float g=r*1.1f;
                const std::array<float,6> box{std::min(start[0],end[0])-g,std::min(start[1],end[1])-g,std::min(start[2],end[2])-g,
                    std::max(start[0],end[0])+g,std::max(start[1],end[1])+g,std::max(start[2],end[2])+g};
                o.shape->mesh->query(box,[&](uint32_t item){
                    std::array<V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;V3 n{};float pd=0.0f;if(!planeOf(t,n,pd))return;
                    TriResult res;res.t=best;sweepTriangle(start,d,r,r2,t,n,pd,res);
                    if(res.type==1){pens.push_back(contactFor(o,si,item,res.normal));if(!res.movingAway){info.pen=true;info.hit=false;}}
                    else if(res.type==2 && !info.pen && res.t<best){best=res.t;found=true;bestFeature=item;bestNormal=res.normal;}
                });
            }else{
                // Sphere / sphere-collection schemes (01366220 inline case, 01366bf0) [I: closed-form swept sphere test].
                for(uint32_t k=0;k<o.shape->spheres.size();++k){
                    const auto& os=o.shape->spheres[k];const float rr=r+os.r;const V3 m=sub(start,os.c);const float cc=dot(m,m)-rr*rr;
                    if(cc<=0.0f){const bool away=dot(m,d)>=0.0f;pens.push_back(contactFor(o,si,k,m));if(!away){info.pen=true;info.hit=false;}continue;}
                    float x1=0.0f,x2=0.0f;if(quadratic(dot(d,d),dot(m,d)*2.0f,cc,x1,x2)>=1 && 0.0f<x1 && x1<=1.0f && !info.pen && x1<best){
                        best=x1;found=true;bestFeature=k;bestNormal=add(m,mul(d,x1));}
                }
            }
            if(found && !info.pen){info.hit=true;info.toi=best;info.contact=contactFor(o,si,bestFeature,bestNormal);}
        }
    }
    // Returns false when no pair info was selected (*toi = FLT_MAX in the original).
    bool sweep(const Body& b,const Fix3& from,const Fix3& to,uint32_t ignoreMask,Info& chosen,std::vector<Contact>& pens){
        ++stats_.sweeps;bool any=false,penFound=false;
        if(!b.collisionEnabled)return false;
        bool dynamicPass=false;   // swim_dev platform: other bodies go through the same pair test (dynamicObjects)
        const auto pair=[&](const StaticObject& o){
            if(!o.enabled || o.physicsType==type_bits::waterfall)return;
            if(!b.collideLiquids && (o.physicsType==type_bits::liquid || o.physicsType==type_bits::river))return;
            if(o.physicsType&ignoreMask)return;
            if(sweepSkip && sweepSkip(b,o))return;   // swim_dev boat: 013d9160 boat-controller pair filter
            if(pairFilter && !pairFilter(b,o))return;   // swim_dev platform: 013d9160 SFCollisionDetector type filter
            const size_t firstPen=pens.size();Info info;pairSweep(b,o,from,to,info,pens);
            if(dynamicPass){for(size_t k=firstPen;k<pens.size();++k)pens[k].otherDynamic=true;info.contact.otherDynamic=true;}
            if(penFound)return;
            if(info.pen){penFound=true;chosen=info;any=true;return;}
            if(!info.hit)return;
            if(any && !(info.toi<chosen.toi))return;
            chosen=info;any=true;
        };
        scene_.query(sweptBox(b,from,to),pair);
        if(dynamicObjects){dynamicPass=true;dynamicObjects(b,sweptBox(b,from,to),pair);}
        if(any){if(chosen.pen)++stats_.penetrations;else ++stats_.hits;}
        return any;
    }
    // ---------- commit (0136a0b0 [D])
    static void commit(Body& b){b.cur=b.next;b.vel=b.nextVel;}
    // ---------- contact response (0133ec20 [D])
public:
    // swim_dev boat hooks (boat_requests.cpp): boatConstrain returns true when it handled the body (result in ok);
    // sweepSkip drops a static pair from sweep(). Unset: behaviour unchanged.
    std::function<bool(const Body&,const std::vector<V3>&,const V3&,bool,V3&,bool&)> boatConstrain;
    std::function<bool(const Body&,const StaticObject&)> sweepSkip;
private:
    bool constrainFor(const Body& b,const V3& p,bool includeP,V3& out)const{
        const auto n=normals(b);bool ok=false;
        if(boatConstrain && boatConstrain(b,n,p,includeP,out,ok))return ok;
        return constrainDirection(n,p,includeP,0.005f,out);
    }
    void respond(Body& b,Info& info,bool& done,bool refresh){
        done=false;
        const Fix3 disp=fsub(b.next,b.cur);   // next - cur
        const float len=fixLength(disp);V3 dir{};const V3 df=fvec(disp);const float dl=std::sqrt(dot(df,df));
        if(dl!=0.0f){const float inv=1.0f/dl;dir=mul(df,inv);}
        if(std::fabs(len)<=9.999999747378752e-06f || within(dir,0.0f)){
            done=true;b.next=b.cur;b.vel={};b.nextVel={};
            if(info.hit){addContact(b,info.contact);info.hit=false;}
            return;
        }
        if(info.pen){
            V3 out{};const bool ok=constrainFor(b,dir,false,out);   // 013d3f10 (boats 013d48b0: swim_dev boatConstrain)
            if(ok){const float d=dot(out,dir);const float k=d>0.0f?d:0.0f;const float s=d*len;
                b.nextVel=mul(out,k);b.next=fadd(b.cur,Fix3{truncF(out[0]*s*kFix),truncF(out[1]*s*kFix),truncF(out[2]*s*kFix)});}
            else{done=true;b.vel={};}
            return;
        }
        if(info.hit){
            const Fix3 p=fixLerp(b.cur,b.next,info.toi);
            if(refresh)refreshContacts(b,p);   // 0133c1f0 with the collision object at p
            addContact(b,info.contact);        // 0133c1a0
            const Fix3 remFix=fsub(b.next,p);const V3 rem=fvec(remFix);const float remLen=length(rem);
            if(std::fabs(remLen)<=9.999999747378752e-06f){done=true;b.next=p;commit(b);return;}
            V3 out{};const V3 remDir=normalize(rem);
            if(constrainFor(b,remDir,true,out)){
                const float speed=length(b.nextVel);const float d=dot(out,remDir);const float k=d>0.0f?d:0.0f;const V3 w=mul(out,k);
                b.nextVel=mul(w,speed);b.cur=p;b.next=fadd(p,Fix3{truncF(w[0]*remLen*kFix),truncF(w[1]*remLen*kFix),truncF(w[2]*remLen*kFix)});
                return;
            }
            done=true;b.next=p;b.nextVel={};commit(b);return;
        }
        commit(b);
    }
    // ---------- 0133d380 [D]: up to `iterations` sweeps of cur -> next
    void collide(Body& b,uint32_t ignoreMask=0){
        std::vector<Contact> pens;
        for(int32_t i=0;i<s_.iterations;++i){
            pens.clear();Info info;const bool any=sweep(b,b.cur,b.next,ignoreMask,info,pens);
            for(auto& c:pens)addContact(b,c);
            if(!any || info.toi>1.0f){commit(b);return;}
            bool done=false;respond(b,info,done,true);
            if(done)return;
        }
    }
public:
    // ---------- 0125ebf0 [D]: grounded when a contact normal is within the slope limit of up, or two contacts form a wedge.
    static bool grounded(const Body& b){
        if(b.contacts.empty())return false;const float limit=b.slopeLimit;
        for(const auto& c:b.contacts)if(limit>=acosClamped(dot(c.normal,kUp)))return true;
        for(size_t i=0;i<b.contacts.size();++i)for(size_t j=i+1;j<b.contacts.size();++j){
            const V3& a=b.contacts[i].normal;const V3& n=b.contacts[j].normal;const float d=dot(a,n);
            if(0.7853982f>acosClamped(d))continue;
            const V3 c=cross(a,n);const float cl=std::sqrt(dot(c,c));
            if(9.999999974752427e-07f>cl){
                if(!(0.0f>d))continue;
                const V3 up=a[1]<0.0f?neg(a):a;if(limit>=acosClamped(dot(up,kUp)))return true;
            }else{
                if(!(a[1]>0.0f))continue;
                V3 e=c;if(0.0f>e[1])e=neg(e);
                const float inv=1.0f/cl;if(acosClamped(dot(mul(e,inv),kUp))>=0.7853982f-limit)return true;
            }
        }
        return false;
    }
    Simulation(StaticScene& scene,EngineLink& engine,Settings s={}):s_(s),scene_(scene),engine_(engine){}
    Settings& settings(){return s_;}
    const Stats& stats()const{return stats_;}
    int32_t stepNumber()const{return stepNumber_;}
    int32_t stepBase()const{return stepBase_;}
    double simulatedTime()const{return simulated_;}
    double interpolation()const{return alpha_;}
    Body* body(uint64_t guid){const auto it=bodies_.find(guid);return it==bodies_.end()?nullptr:&it->second;}
    const Body* body(uint64_t guid)const{const auto it=bodies_.find(guid);return it==bodies_.end()?nullptr:&it->second;}
    std::map<uint64_t,Body>& bodies(){return bodies_;}
    const std::map<uint64_t,Body>& bodies()const{return bodies_;}
    Body& addBody(Body b){const auto g=b.guid;auto& slot=bodies_[g];slot=std::move(b);slot.renderPrev=slot.cur;slot.renderPrevValid=true;return slot;}
    // 0133c740 first loop [D]: render-only position lerp(pre-step, current, (float)alpha). Never fed back into the
    // simulation, sensors or the network; before the body's first step (or after a reset) it is the current position.
    Fix3 renderPosition(const Body& b)const{return b.renderPrevValid?fixLerp(b.renderPrev,b.cur,static_cast<float>(alpha_)):b.cur;}
    void removeBody(uint64_t guid){bodies_.erase(guid);}   // retire / remove: leaves the simulation (0133bfd0/0133c4b0 [G])
    // 0133bd00(0): wake an object (Rest = 0).
    static void wake(Body& b){b.rest=false;}
    // 012b19f0 [G]: zero velocities, previous = current = the new 16.16 position.
    void reset(uint64_t guid,const Fix3& position,const Q4& rotation){
        auto* b=body(guid);if(!b)return;b->cur=b->next=b->engine=b->renderPrev=position;b->engineValid=true;b->renderPrevValid=true;b->rotation=rotation;b->vel=b->nextVel=b->force={};wake(*b);
    }
    // ---------- 0136a120 [D]: x += v t + a t²/2 (stopping at the time the force cancels v), v += a t
    static void integrate(Body& b,float dt){
        const V3 a=b.force;V3 v=b.vel;const float av=dot(a,v);float tc=0.0f;bool stop=false;
        if(av!=0.0f){tc=dot(v,v)*(-1.0f/av);if(!(tc<0.0f) && !(dt<tc))stop=true;}
        V3 x{};
        if(!stop){const float h=dt*dt*0.5f;x={v[0]*dt+a[0]*h,v[1]*dt+a[1]*h,v[2]*dt+a[2]*h};v={a[0]*dt+v[0],a[1]*dt+v[1],a[2]*dt+v[2]};}
        else{const float h=tc*tc*0.5f;x={v[0]*tc+a[0]*h,v[1]*tc+a[1]*h,v[2]*tc+a[2]*h};v={};}
        b.next={wrapAdd(b.cur[0],truncF(x[0]*kFix)),wrapAdd(b.cur[1],truncF(x[1]*kFix)),wrapAdd(b.cur[2],truncF(x[2]*kFix))};
        b.nextVel=v;
    }
    // ---------- 0136a360 [D]: clamp |next velocity| and the step displacement to maxVel (*dt)
    static void clampMotion(Body& b,float dt,float maxVel){
        if(b.overrideMaxVel)maxVel=b.overrideMaxVelValue;
        if(length(b.nextVel)>maxVel)b.nextVel=mul(normalize(b.nextVel),maxVel);
        const Fix3 d=fsub(b.next,b.cur);const float lim=maxVel*dt;
        const double dx=d[0],dy=d[1],dz=d[2];
        if(lim<static_cast<float>(std::sqrt(dx*dx+dy*dy+dz*dz)*static_cast<double>(kUnfix))){
            const V3 n=normalize(fvec(d));b.next=fadd(b.cur,Fix3{truncF(n[0]*lim*kFix),truncF(n[1]*lim*kFix),truncF(n[2]*lim*kFix)});
        }
    }
    // ---------- 0136a5b0 [D]: Coulomb friction against the tangential velocity on supporting contacts
    static V3 friction(const Body& b,const V3& force){
        if(b.contacts.empty() || !grounded(b))return {};
        V3 sum{};float maxUp=-kFltMax;int count=0;
        for(const auto& c:b.contacts){
            // 012b18c0: (collideLiquids && liquid/river) or static-like types support the body.
            const uint32_t t=c.otherType;
            const bool support=(b.collideLiquids && (t==type_bits::liquid||t==type_bits::river)) || t==type_bits::staticObject||t==type_bits::tank||
                t==type_bits::mediumBoat||t==type_bits::largeBoat||t==type_bits::elevator||t==type_bits::spawnable;
            if(!support)continue;
            sum=add(sum,c.normal);const float u=dot(c.normal,kUp);if(u>maxUp)maxUp=u;++count;
        }
        if(!count)return {};
        if(acosClamped(maxUp)>b.slopeLimit)return {};
        const V3 n=normalize(sum);const float fn=dot(force,n);
        if(within(b.vel,0.0f))return {};
        if(!(0.0f>=fn))return {};
        const float vn=dot(b.vel,n);const V3 t=sub(b.vel,mul(n,vn));
        if(within(t,9.999999974752427e-07f))return {};
        return mul(normalize(t),-(std::fabs(fn)*b.friction));
    }
private:
    // ---------- walk controller (012d7d00 and helpers)
    // 012d7730: PushDir normalized and turned by the object's yaw only.
    static V3 pushWorld(const WalkController& w,const Body& b){
        const V3 n=normalize(w.pushDir);return rotate(qyaw(yawOf(b.rotation)),n);
    }
    // 012d7560 [D]: ground direction = push constrained by the contact planes it is not parallel to.
    bool groundDirection(const Body& b,const V3& push,V3& out)const{
        std::vector<V3> planes;
        for(const auto& c:b.contacts){const float d=dot(push,c.normal);const V3 r=sub(push,mul(c.normal,d));if(dot(push,r)>0.0f)planes.push_back(c.normal);}
        if(planes.empty())return false;
        return constrainDirection(planes,push,false,0.005f,out);
    }
    // 013d4e40 [D]: slope speed attenuation.
    static float attenuation(float angle,float limit,float start,float end){
        const float s=limit*start;
        if(angle>=0.0f){if(s>=angle)return 1.0f;if(angle>limit)return end;return (angle-s)/(limit-s)*(end-1.0f)+1.0f;}
        if(angle>-s)return 1.0f;if(-limit>angle)return 2.0f-end;
        return 2.0f-((std::fabs(angle)-s)/(limit-s)*(end-1.0f)+1.0f);
    }
    // 013d4ef0 [D]: horizontal alignment of push and ground directions, max(0, a·b) of the normalized xz parts.
    static float alignment(const V3& push,const V3& ground){
        const float la=std::sqrt(push[2]*push[2]+push[0]*push[0]);if(9.999999747378752e-06f>la)return 0.0f;
        const float lb=std::sqrt(ground[0]*ground[0]+ground[2]*ground[2]);if(9.999999747378752e-06f>lb)return 0.0f;
        const float d=(ground[2]*(1.0f/lb))*(push[2]*(1.0f/la))+(1.0f/lb)*ground[0]*(push[0]*(1.0f/la));
        return d>0.0f?d:0.0f;
    }
    // 012d7800 [D]: walk force; returns true when the controller drives the body (gravity is then not added).
    bool walkForce(const WalkController& w,const Body& b,const V3& push,V3& force)const{
        V3 g{};if(!groundDirection(b,push,g))return false;
        if(0.0f>dot(push,g))return false;
        const float angle=1.5707964f-acosClamped(dot(kUp,g));
        if(angle>b.slopeLimit)return false;
        const float maxV=b.maxVelocity,speed=length(b.vel);
        float target=attenuation(angle,b.slopeLimit,w.pitchSpeedStartAttenuateAngle,w.pitchSpeedEndAttenuation)*maxV;
        target=alignment(push,g)*target;
        float v=0.0f;
        if(w.moving){float ratio=speed/target;if(0.0f>ratio)ratio=0.0f;else if(ratio>1.0f)ratio=1.0f;v=target*(ratio>w.ramp?ratio:w.ramp);}
        else v=w.ramp*target;
        if(speed>w.loosingControlVelocityFactor*maxV)return false;
        const float inv=1.0f/w.dt;
        force={inv*(g[0]*v-b.vel[0]),(g[1]*v-b.vel[1])*inv,(g[2]*v-b.vel[2])*inv};
        return true;
    }
    // 012d7a80 [D]: air steering towards the horizontal push direction.
    static V3 airSteer(const WalkController& w,const Body& b,const V3& push){
        const float l=std::sqrt(push[2]*push[2]+push[0]*push[0]);if(!(l>9.999999974752427e-07f))return {};
        const float maxV=w.fallSteeringMaxVelocity,inv=1.0f/l;
        if(!(b.vel[2]*push[2]*inv+b.vel[1]*inv*0.0f+b.vel[0]*inv*push[0]<maxV))return {};
        const float idt=1.0f/w.dt;
        V3 f{(maxV*inv*push[0]-b.vel[0])*idt,inv*0.0f*maxV*idt,(push[2]*inv*maxV-b.vel[2])*idt};
        const float fl=length(f);
        if(fl>0.0f && w.fallSteeringAcceleration<fl){const float k=w.fallSteeringAcceleration/fl;f=mul(f,k);}
        return f;
    }
    // 012d7c20 [D]: v.y = sqrt(-2 g.y JumpHeight).
    void jumpVelocity(const WalkController& w,Body& b)const{b.vel[1]=std::sqrt(s_.gravity[1]*w.jumpHeight*-2.0f);}
    // 012d7d00 [D]: controller step (vtbl+0x20).
    void walkStep(WalkController& w,Body& b){
        if(!w.active)return;
        w.ramp+=w.moving?w.dt/w.timeFromZeroToMaxSpeed:-(w.dt/w.timeFromMaxToZeroSpeed);
        if(0.0f>w.ramp)w.ramp=0.0f;else if(w.ramp>1.0f)w.ramp=1.0f;
        const bool external=b.externalForce;const V3 saved=b.force;b.force={};
        const V3 push=pushWorld(w,b);bool drives=false;V3 control{};
        if(!external){
            if(grounded(b)){
                if(w.doubleJumped && jumpTrace)jumpTrace("landed: air jump used -> ready again",w,b);
                w.doubleJumped=false;
                if(w.sidestep){
                    w.airSteps=0;
                    V3 n=b.contacts.front().normal;float best=dot(n,kUp);   // 0125f520: the most upward contact normal
                    for(const auto& c:b.contacts){const float u=dot(c.normal,kUp);if(best<u){best=u;n=c.normal;}}
                    const V3 axis{push[1]*kUp[2]-push[2]*kUp[1],push[2]*kUp[0]-kUp[2]*push[0],kUp[1]*push[0]-push[1]*kUp[0]};
                    V3 r=rotate(qaxis(axis,w.sidestepAngle),push);r=rotate(qarc(kUp,n),r);r=normalize(r);
                    b.vel=mul(r,w.sidestepSpeed);
                }else if(w.jump){w.airSteps=0;jumpVelocity(w,b);if(jumpTrace)jumpTrace("ground jump: impulse",w,b);}
                else if(w.ramp>0.0f)drives=walkForce(w,b,push,control);
            }else if(w.canDoubleJump && !w.doubleJumped && w.jump){
                w.doubleJumped=true;w.airSteps=0;jumpVelocity(w,b);w.pendingDoubleJumpResponse=true;if(doubleJump)doubleJump(b);
                if(jumpTrace)jumpTrace("AIR JUMP: accepted, impulse (0x62f posted)",w,b);
            }else{
                if(w.jump && jumpTrace)jumpTrace(!w.canDoubleJump?"air jump pulse refused: CanDoubleJump not set (Java did not trigger it)":"air jump pulse refused: already used this jump",w,b);
                if(w.moving)control=airSteer(w,b,push);
            }
        }else{
            w.airSteps=0;w.ramp=0.0f;if(w.moving)control=airSteer(w,b,push);
        }
        b.force=add(add(b.force,control),saved);
        if(!external && !drives && !w.jump){
            b.force=add(b.force,s_.gravity);
            b.force=add(b.force,friction(b,b.force));
        }
        integrate(b,w.dt);
        b.force={};
    }
    // DF64 admin fly (NOT original): no gravity / friction / ground stick; WASD along the body yaw with the camera
    // pitch on the forward part, up / down keys add vertical; the velocity eases to the target in ~0.15 s and the
    // collision sweep below stays (terrain and buildings still block).
    void adminFlyStep(WalkController& w,Body& b,float baseSpeed){
        w.ramp=0.0f;w.airSteps=0;w.doubleJumped=false;
        V3 dir{};
        if(w.moving){
            const V3 local=normalize(w.pushDir);const float forward=-local[2];   // forward is local -Z (0x17e PushDir 0,0,-1)
            const V3 world=pushWorld(w,b);const V3 bodyForward=rotate(qyaw(yawOf(b.rotation)),V3{0.0f,0.0f,-1.0f});
            const V3 side=sub(world,mul(bodyForward,forward));
            const float s=std::clamp(admin.pitchSin,-1.0f,1.0f),c=std::sqrt(std::max(0.0f,1.0f-s*s));
            dir=add(side,mul(add(mul(bodyForward,c),mul(kUp,s)),forward));
        }
        if(admin.up)dir[1]+=1.0f;if(admin.down)dir[1]-=1.0f;
        const float l=length(dir);if(l>1.0f)dir=mul(dir,1.0f/l);
        const V3 target=mul(dir,baseSpeed*admin.speed);const float k=std::min(1.0f,w.dt/0.15f);
        b.vel=add(b.vel,mul(sub(target,b.vel),k));if(within(b.vel,0.001f))b.vel={};
        b.force={};b.impulses.clear();b.externalForce=false;
        const V3 v=b.vel;
        b.next={wrapAdd(b.cur[0],truncF(v[0]*w.dt*kFix)),wrapAdd(b.cur[1],truncF(v[1]*w.dt*kFix)),wrapAdd(b.cur[2],truncF(v[2]*w.dt*kFix))};
        b.nextVel=v;
    }
public:
    // 0133e8c0 [D] with the caller's direction and distance (ladder snap 012deb50; swim_dev/INTEGRATION.md).
    bool stickAlong(Body& b,const V3& dir,float dist){
        const Fix3 delta{truncF(dir[0]*dist*kFix),truncF(dir[1]*dist*kFix),truncF(dir[2]*dist*kFix)};
        const Fix3 probe=fadd(b.cur,delta);Info info;std::vector<Contact> ignored;
        if(!sweep(b,b.cur,probe,0,info,ignored) || !info.hit)return false;
        if(!(b.slopeLimit>acosClamped(dot(info.contact.normal,kUp))))return false;
        addContact(b,info.contact);
        b.next=fadd(fixScale(delta,info.toi),b.cur);b.nextVel=b.vel;commit(b);++stats_.groundSnaps;return true;
    }
private:
    // 0133e8c0 [D]: stick to the ground up to 0.5 m below when the surface is within the slope limit.
    void groundStick(Body& b){
        const V3 dir=neg(kUp);const Fix3 delta{truncF(dir[0]*0.5f*kFix),truncF(dir[1]*0.5f*kFix),truncF(dir[2]*0.5f*kFix)};
        const Fix3 probe=fadd(b.cur,delta);Info info;std::vector<Contact> ignored;
        if(!sweep(b,b.cur,probe,0,info,ignored) || !info.hit)return;
        const float angle=acosClamped(dot(info.contact.normal,kUp));
        if(!(b.slopeLimit>angle))return;
        addContact(b,info.contact);
        b.next=fadd(fixScale(delta,info.toi),b.cur);b.nextVel=b.vel;commit(b);++stats_.groundSnaps;
    }
    // 012d8130 [D]: controller post step (vtbl+0x24).
    void walkPost(WalkController& w,Body& b){
        if(!w.active)return;
        if(w.airSteps>3 && !b.contacts.empty())groundStick(b);
        ++w.airSteps;
    }
    // 0125f350 [D]: push out of Repulsive (0x4000) contacts whose normal angle is inside the other's window.
    static bool repulsion(const Body& b,V3& dir,float& scale){
        dir={};scale=0.0f;int n=0;
        for(const auto& c:b.contacts){
            if(c.otherType!=type_bits::repulsive)continue;const float a=acosClamped(dot(c.normal,kUp));
            if(!(a>=c.otherRepulseMin) || !(c.otherRepulseMax>=a))continue;
            dir=add(dir,c.normal);scale+=c.otherPushScale;++n;
        }
        if(!n)return false;const float l=length(dir);if(9.999999747378752e-05f>l)return false;
        dir=mul(dir,1.0f/l);scale=scale/static_cast<float>(n);return true;
    }
    // ---------- 0133f460 [D]: one dynamics object
    void stepBody(Body& b,bool& stopped){
        b.overrideMaxVel=false;
        if(b.forceFields){   // 0136a8a0 / 0133f810 / 0133f980: force fields and queued force events [I: events only]
            for(const auto& [v,capXZ]:b.impulses){V3 f=v;if(capXZ)f[1]=0.0f;b.force=add(b.force,f);}   // already scaled by +0x88 (01332c50)
            b.impulses.clear();b.externalForce=!within(b.force,0.0f);
        }
        WalkController* ctrl=nullptr;V3 dir{};float scale=0.0f;
        const bool gm=adminBody(b),fly=gm&&adminFlying(b);const float javaMaxVelocity=b.maxVelocity;float maxVel=s_.maxVelocity;
        if(gm){b.maxVelocity*=admin.speed;maxVel=std::max(maxVel*admin.speed,std::max(javaMaxVelocity,6.0f)*admin.speed*1.25f);}   // DF64 admin speed
        if((b.type==type_bits::character||b.type==type_bits::mount) && repulsion(b,dir,scale)){
            const float k=s_.repulsePush*scale;const V3 v=mul(dir,k);b.nextVel=v;b.next=fadd(b.cur,fixOffset(v));b.force={};
        }else if(fly){adminFlyStep(*b.controller,b,std::max(javaMaxVelocity,6.0f));}
        else if(b.controller){ctrl=b.controller.get();walkStep(*ctrl,b);}else if(controllerStep)controllerStep(b);
        const float javaOverride=b.overrideMaxVelValue;if(gm&&b.overrideMaxVel)b.overrideMaxVelValue*=admin.speed;
        clampMotion(b,static_cast<float>(s_.step),maxVel);
        if(gm){b.maxVelocity=javaMaxVelocity;b.overrideMaxVelValue=javaOverride;}
        stopped=within(b.nextVel,0.0f);
        collide(b);
        if(ctrl)walkPost(*ctrl,b);else if(!fly&&controllerPost)controllerPost(b);
    }
    // 0133c5b0 [D]: Stable / Rest after the step.
    void restUpdate(Body& b){
        if(!within(b.vel,0.0f) || b.externalForce){
            if(b.stable)b.stable=false;
            if(b.rest){b.rest=false;if(b.controller)b.controller->ramp=0.0f;}   // controller vtbl+0x18 (012d8270)
            return;
        }
        bool stable=true,rest=true;
        if(controllerRest && controllerRest(b,stable,rest)){}   // swim_dev: extension controller vtbl+0x2c
        else if(b.controller){   // 012d8200 [D]: (obj, &Stable, &Rest); grounded -> Rest = 1, Stable = no movable contact
            if(!grounded(b)){stable=false;rest=false;}
            else{bool movable=false;for(const auto& c:b.contacts)if(c.otherDynamic)movable=true;stable=!movable;rest=true;}
        }
        b.stable=stable;
        if(b.rest!=rest){b.rest=rest;if(b.controller)b.controller->ramp=0.0f;}
    }
    // 0133ca80 / 012e67c0 [I]: water contact state from the liquid surface above or below the object origin.
    void waterUpdate(Body& b){
        const V3 origin=fvec(b.cur);float surface=-kFltMax;int32_t resource=-1;bool found=false;
        const std::array<float,6> box{origin[0]-0.01f,origin[1]-200.0f,origin[2]-0.01f,origin[0]+0.01f,origin[1]+200.0f,origin[2]+0.01f};
        scene_.query(box,[&](const StaticObject& o){
            if(!(o.physicsType==type_bits::liquid||o.physicsType==type_bits::river) || !o.enabled || !o.shape || !o.shape->mesh)return;
            const V3 lo=o.local(b.cur,V3{0.0f,200.0f,0.0f}),ld=o.toLocal(V3{0.0f,-400.0f,0.0f});
            const std::array<float,6> lb{std::min(lo[0],lo[0]+ld[0])-0.01f,std::min(lo[1],lo[1]+ld[1])-0.01f,std::min(lo[2],lo[2]+ld[2])-0.01f,
                std::max(lo[0],lo[0]+ld[0])+0.01f,std::max(lo[1],lo[1]+ld[1])+0.01f,std::max(lo[2],lo[2]+ld[2])+0.01f};
            o.shape->mesh->query(lb,[&](uint32_t item){
                std::array<V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;V3 n{};float d=0.0f;if(!planeOf(t,n,d))return;
                const float den=dot(n,ld);if(den==0.0f)return;const float s=-(dot(n,lo)+d)/den;if(s<0.0f||s>1.0f)return;
                const V3 hitLocal=add(lo,mul(ld,s));if(!insideTriangle(hitLocal,t[0],t[1],t[2]))return;
                const float y=o.worldPoint(hitLocal)[1];if(y>surface){surface=y;resource=o.resourceType;found=true;}
            });
        });
        if(!found){
            if(b.waterState==1||b.waterState==2){b.waterState=0;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterResource=-1;}
            else if(b.waterState==0){b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;}
            return;
        }
        const float depth=origin[1]-surface;   // negative below the surface
        b.waterDistance=b.water.floating+depth;b.originWaterDistance=b.boundCenter[1]+b.waterDistance;b.waterResource=resource;
        if(depth<=-b.water.touching){
            if(depth<=-b.water.surface)b.waterState=depth<=-b.water.submerged?3:2;else b.waterState=1;
        }else b.waterState=0;
    }
    // ---------- 0133d9e0 [D]: one simulation step
    void stepOnce(){
        ++stats_.steps;
        if(extStepBegin)extStepBegin();
        for(auto& [g,b]:bodies_)refreshContacts(b,b.cur);   // 0133c1f0 per world object
        if(s_.waterRate<=stepNumber_-lastWater_){lastWater_=stepNumber_;for(auto& [g,b]:bodies_)if(b.collisionEnabled && !b.collideLiquids){if(waterQuery)waterQuery(b);else waterUpdate(b);}}
        for(auto& [g,b]:bodies_){
            if(!b.collisionEnabled||b.streamControlled)continue;
            Fix3 ep{};Q4 er{};
            if(engine_.pose(g,ep,er)){if(ep!=b.cur)b.cur=ep;b.rotation=er;}
            b.renderPrev=b.cur;b.renderPrevValid=true;   // 0133d9e0 +0x9c write (stepped and rest paths)
            if(b.rest&&!adminFlying(b))continue;   // DF64 admin fly: the hovering body keeps stepping
            bool stopped=true;stepBody(b,stopped);
            if(b.cur!=ep){engine_.setPosition(g,b.cur);b.engine=b.cur;b.engineValid=true;}
            if(stopped)b.vel={};
        }
        for(auto& [g,b]:bodies_)refreshContacts(b,b.cur);
        for(auto& [g,b]:bodies_)restUpdate(b);
        if(stepEnd)stepEnd();
        if(extStepEnd)extStepEnd();
    }
public:
    // ---------- 0133bb20 [D]: fixed steps up to trunc(totalTime / step); more than 25 behind -> jump to target-1.
    int run(double totalTime){
        const int32_t target=static_cast<int32_t>(totalTime/s_.step);
        if(!started_){started_=true;stepBase_=0;}
        if(s_.maxCatchUp<target-stepNumber_)stepNumber_=target-1;
        int steps=0;
        while(stepNumber_<target){++stepNumber_;++steps;stepOnce();}
        simulated_=static_cast<double>(stepNumber_)*s_.step;
        const double a=(totalTime-simulated_)/s_.step;alpha_=(0.0<=a)?(a>1.0?1.0:a):0.0;
        if(steps){for(auto& [g,b]:bodies_)if(b.controller){b.controller->moving=false;b.controller->jump=false;b.controller->sidestep=false;}}   // vtbl+0x28 012d81c0
        if(steps && frameReset)frameReset();
        return steps;
    }
};
}
