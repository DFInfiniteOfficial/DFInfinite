#pragma once
#include "resource_assemble_spawn.hpp"
#include "collision.hpp"
#include "terrain.hpp"
#include <cmath>
#include <limits>
#include <memory>
namespace df64 {
// SFObjectSpawnRequest 0x1d6 placement (handler 013de9d0, UNPATCHED sfmiddleware.dll), reply 0x229.
// Evidence and the parts that are NOT reproduced: ACTOR_INTEGRATION_2.md section 1.
//   013df6e0 request validation, 013df780 object lookup/initial placement (01269700),
//   013def60 placement search (candidates 013df9c0, segment test 013dfe60, sphere query 013e0c90/012e9c70,
//   contact sweep 013e0710), quantization 0125c760 (cvttss2si(v*65536)) / reply v*1.52587890625e-05,
//   012e5780 forced insert. The collision world is an interface: the rebuild implements terrain only
//   (AABB-tree terrain collision scheme over the terrain mesh); other objects are absent.
namespace spawn_flags {
constexpr uint32_t createObject=1,existingObject=2,contactSweep=0x10,contactSweepTriangle=0x20,overlapOnly=0x40,overlapOnlyLiquid=0x80,
    exactCandidate=0x100,sphereShellCandidates=0x200,rayCandidate=0x400;
}
namespace spawn_status {constexpr int32_t ok=0,invalid=-1,notPlaced=-5;}
// 16.16 fixed point of the engine object position: 0125c760 cvttss2si(v * 65536.0f). Out-of-range
// conversions produce the x86 integer indefinite value 0x80000000.
inline int32_t spawnFixed(float v){
    const float scaled=v*65536.0f;
    if(!(scaled>-2147483648.0f && scaled<2147483648.0f))return std::numeric_limits<int32_t>::min();
    return static_cast<int32_t>(scaled);
}
inline float spawnUnfixed(int32_t v){return static_cast<float>(v)*1.52587890625e-05f;}
inline std::array<float,3> spawnQuantize(const std::array<float,3>& p){return {spawnUnfixed(spawnFixed(p[0])),spawnUnfixed(spawnFixed(p[1])),spawnUnfixed(spawnFixed(p[2]))};}
// D3DXQuaternionNormalize (x,y,z,w); the engine/middleware objects store normalized rotations
// (012e5520, 01269700, 012e5780, SF3DEngine 103c8c00).
inline std::array<float,4> d3dxQuaternionNormalize(const std::array<float,4>& q){
    const float n=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);
    if(!(n>0) || !std::isfinite(n))return q;
    return {q[0]/n,q[1]/n,q[2]/n,q[3]/n};
}
// MSVC CRT rand() (014f497c): per-thread state * 0x343fd + 0x269ec3, (state >> 16) & 0x7fff; CRT seed 1.
class MsvcRand {
    uint32_t state_;
public:
    explicit MsvcRand(uint32_t seed=1):state_(seed){}
    int next(){state_=state_*0x343fdu+0x269ec3u;return static_cast<int>((state_>>16)&0x7fffu);}
    uint32_t state()const{return state_;}
};
// 013dae90: random unit direction scaled by `scale` (z uniform in [-1,1], azimuth uniform).
inline std::array<float,3> spawnRandomDirection(MsvcRand& rng,float scale){
    const float z=static_cast<float>(rng.next())*3.0518509e-05f*2.0f-1.0f;
    const double phi=static_cast<float>(static_cast<double>(rng.next())*3.0518509447574615e-05*6.2831854820251465);
    const float s=static_cast<float>(std::sqrt(static_cast<double>(1.0f-z*z)));
    return {static_cast<float>(std::cos(phi)*s*scale),static_cast<float>(std::sin(phi)*s*scale),z*scale};
}
// The collision shape of the object being placed: collision-information bounding radius (object
// +0x10 -> +0x20, used by the raise 1.5R and sweep length 4R) and its collision-scheme spheres in
// object space (SFSPHERECOLLISIONSCHEME type 2 / SFSPHERECOLLECTIONCOLLISIONSCHEME type 0xb).
struct SpawnSphere {std::array<float,3> center{};float radius=0;};
// slopeLimit: the physics object's +0xac when it is a dynamics object (01369f30 default 1.2217305 rad = 70 deg [D]);
// waterFloating: SFPhysicsObject +0x98 (WaterTransition Floating, default 1.5, 012b0f60 [D default, I mapping]).
struct SpawnShape {float boundingRadius=0;std::vector<SpawnSphere> spheres;float slopeLimit=1.2217305f;float waterFloating=1.5f;std::array<float,3> boundingCenter{};};
struct SpawnSweepHit {bool hit=false;float fraction=1;std::array<float,3> normal{0,1,0};uint32_t objectType=1;int32_t resourceType=-1;};
class SpawnCollisionWorld {
public:
    virtual ~SpawnCollisionWorld()=default;
    // 012ea330 single-ray test between two points (013dfe60); mask 0x1ebfc0 when IgnoreDynamicObjects.
    virtual bool segmentBlocked(const std::array<float,3>& a,const std::array<float,3>& b,bool ignoreDynamic)const=0;
    // 012e9c70 sphere query against object collision schemes (types 2 / 0xb / 0xc objects).
    virtual bool sphereOccupied(const std::array<float,3>& center,float radius,bool ignoreDynamic)const=0;
    // 012e5e60 sweep of the object's collision spheres along `delta`; first contact.
    virtual SpawnSweepHit sweep(const std::vector<SpawnSphere>& worldSpheres,const std::array<float,3>& delta,bool ignoreDynamic)const=0;
    // 013dfcf0 ray from origin along normalized dir up to maxLength; distance of the first hit.
    virtual std::optional<float> ray(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength)const=0;
    // 012ea330 with the hit object's PhysicsObjectType (013dffc0); worlds without types report Static.
    virtual std::optional<std::pair<float,uint32_t>> typedRay(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength,bool)const{
        const auto r=ray(origin,dir,maxLength);if(!r)return std::nullopt;return std::make_pair(*r,1u);}
};
namespace spawn_math {
using V=std::array<float,3>;
inline V add(const V& a,const V& b){return {a[0]+b[0],a[1]+b[1],a[2]+b[2]};}
inline V sub(const V& a,const V& b){return {a[0]-b[0],a[1]-b[1],a[2]-b[2]};}
inline V mul(const V& a,float s){return {a[0]*s,a[1]*s,a[2]*s};}
inline float dot(const V& a,const V& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
inline V cross(const V& a,const V& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
inline float length(const V& a){return std::sqrt(dot(a,a));}
// Row-vector rotation of an object-space offset by quaternion (x,y,z,w), as D3DXMatrixRotationQuaternion.
inline V rotate(const std::array<float,4>& q,const V& v){
    const float x=q[0],y=q[1],z=q[2],w=q[3];
    return {v[0]*(1-2*(y*y+z*z))+v[1]*(2*(x*y-z*w))+v[2]*(2*(x*z+y*w)),
            v[0]*(2*(x*y+z*w))+v[1]*(1-2*(x*x+z*z))+v[2]*(2*(y*z-x*w)),
            v[0]*(2*(x*z-y*w))+v[1]*(2*(y*z+x*w))+v[2]*(1-2*(x*x+y*y))};
}
// Smallest t in [0,1] where sphere (c + t*d, r) touches triangle (a,b,e); contact normal out.
inline bool sweepSphereTriangle(const V& c,float r,const V& d,const V& a,const V& b,const V& e,float& tOut,V& normalOut){
    bool found=false;float best=tOut;V bestNormal{};
    const auto consider=[&](float t,const V& closest){
        if(!(t>=0 && t<=best))return;
        const V center=add(c,mul(d,t));V n=sub(center,closest);const float l=length(n);
        if(l>0)n=mul(n,1/l);else n={0,1,0};
        best=t;bestNormal=n;found=true;
    };
    V n=cross(sub(b,a),sub(e,a));const float nl=length(n);
    if(nl<=0)return false;
    n=mul(n,1/nl);
    const float dist0=dot(sub(c,a),n),denom=dot(d,n);
    const auto inside=[&](const V& p){
        const V c0=cross(sub(b,a),sub(p,a)),c1=cross(sub(e,b),sub(p,b)),c2=cross(sub(a,e),sub(p,e));
        return dot(c0,n)>=0 && dot(c1,n)>=0 && dot(c2,n)>=0;
    };
    if(std::abs(dist0)<=r){
        const V p=sub(c,mul(n,dist0));
        if(inside(p))consider(0,p);
    }else if(denom!=0){
        const float side=dist0>0?r:-r;const float t=(side-dist0)/denom;
        if(t>=0 && t<=1){const V center=add(c,mul(d,t));const V p=sub(center,mul(n,side));if(inside(p))consider(t,p);}
    }
    const auto vertex=[&](const V& v){
        const V m=sub(c,v);const float qa=dot(d,d),qb=2*dot(d,m),qc=dot(m,m)-r*r;
        if(qc<=0){consider(0,v);return;}
        if(qa<=0)return;
        const float disc=qb*qb-4*qa*qc;if(disc<0)return;
        consider((-qb-std::sqrt(disc))/(2*qa),v);
    };
    const auto edge=[&](const V& p0,const V& p1){
        const V axis=sub(p1,p0);const float al=length(axis);if(al<=0)return;
        const V u=mul(axis,1/al);const V m=sub(c,p0);
        const V mp=sub(m,mul(u,dot(m,u))),dp=sub(d,mul(u,dot(d,u)));
        const float qa=dot(dp,dp),qb=2*dot(dp,mp),qc=dot(mp,mp)-r*r;
        float t=-1;
        if(qc<=0)t=0;
        else if(qa>0){const float disc=qb*qb-4*qa*qc;if(disc>=0)t=(-qb-std::sqrt(disc))/(2*qa);}
        if(t<0)return;
        const float s=dot(add(m,mul(d,t)),u);
        if(s>=0 && s<=al)consider(t,add(p0,mul(u,s)));
    };
    vertex(a);vertex(b);vertex(e);edge(a,b);edge(b,e);edge(e,a);
    if(found){tOut=best;normalOut=bestNormal;}
    return found;
}
// Moller-Trumbore, two-sided; distance along normalized dir.
inline bool rayTriangle(const V& o,const V& dir,const V& a,const V& b,const V& e,float& t){
    const V e1=sub(b,a),e2=sub(e,a),p=cross(dir,e2);const float det=dot(e1,p);
    if(std::abs(det)<1e-12f)return false;
    const float inv=1/det;const V s=sub(o,a);const float u=dot(s,p)*inv;if(u<0||u>1)return false;
    const V q=cross(s,e1);const float v=dot(dir,q)*inv;if(v<0||u+v>1)return false;
    t=dot(e2,q)*inv;return t>=0;
}
}
// Terrain collision pages: the original terrain object's static scheme is SFAABBTREECOLLISIONSCHEME
// (e.g. xml/terrain/terrain_s18.xml -> collision/partial/terrain_s18.static.sfaabbtreecollisionscheme.sfc,
// flags 0x0c: the tree indexes the render mesh index buffer). Terrain placements have no rotation.
class TerrainSpawnCollision : public SpawnCollisionWorld {
    struct Page {std::array<float,3> offset{};CollisionMesh tree;std::vector<std::array<float,3>> vertices;std::vector<uint32_t> indices;};
    std::vector<Page> pages_;
    template<class Visit> void triangles(const std::array<float,6>& box,Visit visit)const{
        for(const auto& page:pages_){
            if(page.tree.nodes.empty())continue;
            std::array<float,6> local{};for(size_t a=0;a<3;++a){local[a]=box[a]-page.offset[a];local[a+3]=box[a+3]-page.offset[a];}
            std::vector<uint32_t> stack{0};
            while(!stack.empty()){
                const auto index=stack.back();stack.pop_back();const auto& node=page.tree.nodes[index];
                bool overlap=true;for(size_t a=0;a<3;++a)if(node.box[a]>local[a+3]||node.box[a+3]<local[a])overlap=false;
                if(!overlap)continue;
                if(node.count==0){stack.push_back(node.first);stack.push_back(node.first+1);continue;}
                for(uint32_t k=0;k<node.count;++k){
                    const auto item=page.tree.items[node.first+k];
                    if(uint64_t(item)+2>=page.indices.size())throw std::runtime_error("terrain collision item outside mesh");
                    std::array<std::array<float,3>,3> tri{};
                    for(size_t v=0;v<3;++v){const auto ix=page.indices[item+v];if(ix>=page.vertices.size())throw std::runtime_error("terrain collision vertex outside mesh");tri[v]=spawn_math::add(page.vertices[ix],page.offset);}
                    visit(tri[0],tri[1],tri[2]);
                }
            }
        }
    }
public:
    void addPage(const std::array<float,3>& offset,CollisionMesh tree,const Terrain& terrain){
        if(tree.ownsGeometry)throw std::runtime_error("terrain collision with own geometry not expected");
        Page page;page.offset=offset;page.tree=std::move(tree);page.indices=terrain.indices;
        for(const auto& v:terrain.vertices)page.vertices.push_back(v.position);
        pages_.push_back(std::move(page));
    }
    size_t pages()const{return pages_.size();}
    bool segmentBlocked(const std::array<float,3>& a,const std::array<float,3>& b,bool)const override{
        const auto delta=spawn_math::sub(b,a);const float l=spawn_math::length(delta);if(!(l>0))return false;
        const auto dir=spawn_math::mul(delta,1/l);bool hit=false;
        std::array<float,6> box{std::min(a[0],b[0]),std::min(a[1],b[1]),std::min(a[2],b[2]),std::max(a[0],b[0]),std::max(a[1],b[1]),std::max(a[2],b[2])};
        triangles(box,[&](const auto& p,const auto& q,const auto& r){float t=0;if(!hit && spawn_math::rayTriangle(a,dir,p,q,r,t) && t<=l)hit=true;});
        return hit;
    }
    // Terrain is an AABB-tree scheme, not one of the sphere/collection/box object schemes 012e9c70 tests.
    bool sphereOccupied(const std::array<float,3>&,float,bool)const override{return false;}
    SpawnSweepHit sweep(const std::vector<SpawnSphere>& spheres,const std::array<float,3>& delta,bool)const override{
        SpawnSweepHit out;
        for(const auto& s:spheres){
            std::array<float,6> box{};
            for(size_t a=0;a<3;++a){box[a]=std::min(s.center[a],s.center[a]+delta[a])-s.radius;box[a+3]=std::max(s.center[a],s.center[a]+delta[a])+s.radius;}
            triangles(box,[&](const auto& p,const auto& q,const auto& r){float t=out.fraction;std::array<float,3> n{};
                if(spawn_math::sweepSphereTriangle(s.center,s.radius,delta,p,q,r,t,n) && (!out.hit || t<out.fraction)){out.hit=true;out.fraction=t;out.normal=n;}});
        }
        return out;
    }
    std::optional<float> ray(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength)const override{
        const auto end=spawn_math::add(origin,spawn_math::mul(dir,maxLength));std::optional<float> best;
        std::array<float,6> box{std::min(origin[0],end[0]),std::min(origin[1],end[1]),std::min(origin[2],end[2]),std::max(origin[0],end[0]),std::max(origin[1],end[1]),std::max(origin[2],end[2])};
        triangles(box,[&](const auto& p,const auto& q,const auto& r){float t=0;if(spawn_math::rayTriangle(origin,dir,p,q,r,t) && t<=maxLength && (!best || t<*best))best=t;});
        return best;
    }
};
// Result of 013de9d0 for one 0x1d6 request: the 0x229 reply plus the object's engine placement.
struct SpawnPlacementResult {
    ObjectSpawnReply reply;
    bool objectPlaced=false;          // the engine object exists at `objectPosition`/`objectRotation`
    std::array<float,3> objectPosition{};std::array<float,4> objectRotation{0,0,0,1};
    bool removeObject=false;          // failure with type bit 1: 0126a640 (assumed: remove the created object)
    bool forcedInsert=false,searched=false,onWaterSurface=false;int tries=0;   // onWaterSurface: 013dffc0 sets WaterContactState 2
    std::string rebuildGap;           // NOT original: a branch that needs physics the rebuild lacks
};
class SpawnPlacementService {
    const SpawnCollisionWorld& world_;MsvcRand& rng_;
    using V=std::array<float,3>;
    static constexpr V up{0.0f,1.0f,0.0f};  // 016a9688/8c/90
public:
    SpawnPlacementService(const SpawnCollisionWorld& world,MsvcRand& rng):world_(world),rng_(rng){}
    // 013df6e0.
    static int32_t validate(const ObjectSpawnTemplate& s){
        for(auto f:s.position)if(!(f>=-32768.0f && f<=32768.0f))return spawn_status::invalid;
        const uint32_t t=s.type;
        if((t&3)==0)return spawn_status::invalid;
        if(s.forceInsertExactlyAtPosition)return spawn_status::ok;
        const bool liquid=s.positionIsInLiquid;
        const bool a=(t&0x80)||(t&0x70),b=(t&0x100)||(t&0x600),c=!(t&0x40)||(t&0x100),d=!(t&0x40)||liquid,e=(!(t&0x80)&&!(t&0x30))||!liquid;
        return (a&&b&&c&&d&&e)?spawn_status::ok:spawn_status::invalid;
    }
private:
    struct Search {V position{};std::array<float,4> rotation{0,0,0,1};bool found=false,onWaterSurface=false;int tries=0;std::string gap;};
    // 013dfe60: equal endpoints are never blocked.
    bool blocked(const V& a,const V& b,bool ignoreDynamic)const{if(a==b)return false;return world_.segmentBlocked(a,b,ignoreDynamic);}
    // 013df9c0: candidate for try `i`.
    bool candidate(const ObjectSpawnTemplate& s,int i,V& out,bool ignoreDynamic){
        if(s.type&spawn_flags::exactCandidate){out=s.position;return true;}
        if(s.type&spawn_flags::sphereShellCandidates){
            if(s.numSphereShells==0 || s.numRandomSpawnTries==0)throw std::runtime_error("spawn shell division by zero (original faults)");
            const int shell=(s.numSphereShells*i)/s.numRandomSpawnTries;
            const float step=s.radius/static_cast<float>(s.numSphereShells);
            auto dir=spawnRandomDirection(rng_,1.0f);
            const float ballScale=static_cast<float>(std::sqrt(static_cast<double>(rng_.next())*3.0518509447574615e-05))*1.0f;  // 013daf50
            dir=spawn_math::mul(dir,ballScale);
            const float scale=(static_cast<float>(rng_.next())*3.0518509e-05f+static_cast<float>(shell))*step;
            out=spawn_math::add(spawn_math::mul(dir,scale),s.position);
            // Ten jittered line-of-sight rays from the spawn centre to the candidate; any blocked ray rejects it.
            for(int k=0;k<10;++k){
                const auto jitterDir=spawnRandomDirection(rng_,1.0f);
                const float jitter=static_cast<float>(std::sqrt(static_cast<double>(rng_.next())*3.0518509447574615e-05)*0.15);
                const auto offset=spawn_math::mul(jitterDir,jitter);
                if(blocked(spawn_math::add(s.position,offset),spawn_math::add(out,offset),ignoreDynamic))return false;
            }
            return true;
        }
        if(s.type&spawn_flags::rayCandidate){
            const float l=spawn_math::length(s.rayDir);const V dir=l>0?spawn_math::mul(s.rayDir,1/l):V{0,0,0};
            const auto hit=l>0?world_.ray(s.position,dir,s.rayLength):std::optional<float>{};
            if(hit){out=spawn_math::add(s.position,spawn_math::mul(s.rayDir,*hit*0.9999f));
                // type 0x20 additionally requires the hit object's physics type 2 or 8 (or none); terrain's type is unknown.
                return true;}
            out=spawn_math::add(s.position,spawn_math::mul(s.rayDir,s.rayLength));return false;
        }
        return false;
    }
    std::vector<SpawnSphere> worldSpheres(const SpawnShape& shape,const V& position,const std::array<float,4>& rotation)const{
        std::vector<SpawnSphere> out;for(const auto& s:shape.spheres)out.push_back({spawn_math::add(position,spawn_math::rotate(rotation,s.center)),s.radius});return out;
    }
    // 013e0710: contact sweep from the current (raised) position along -up for 4R.
    bool contactSweep(const ObjectSpawnTemplate& s,const SpawnShape& shape,V& position,const std::array<float,4>& rotation,bool ignoreDynamic,std::string& gap){
        if(s.numContactSweepTries<=0)return false;
        for(int i=0;i<s.numContactSweepTries;++i){
            V dir{-up[0],-up[1],-up[2]};
            // Tries 2..n perturb the direction within ContactSweepConeAngle (013dafa0): random direction
            // until its angle to -up is within the cone (100 attempts, else unchanged).
            if(i>1)for(uint32_t k=0;k<=100;++k){const auto r=spawnRandomDirection(rng_,1.0f);
                const float c=spawn_math::dot(r,V{-up[0],-up[1],-up[2]});const float angle=static_cast<float>(std::acos(std::max(-1.0f,std::min(1.0f,c))));
                if(angle<=s.contactSweepConeAngle){dir=r;break;}}
            const V delta=spawn_math::mul(dir,shape.boundingRadius*4.0f);
            if(shape.spheres.empty()){gap="object collision scheme has no spheres";return false;}
            const auto hit=world_.sweep(worldSpheres(shape,position,rotation),delta,ignoreDynamic);
            if(!hit.hit)continue;
            // 013e0710: liquid (2), river (8) and waterfall (4) hits are not ground; IgnorePhysicsObjectTypes masks types.
            if(hit.objectType==2 || hit.objectType==8 || hit.objectType==4)continue;
            if(s.ignorePhysicsObjectTypes & hit.objectType)continue;
            if(!s.allowSpawnOnResourceTypes.empty()){gap="AllowSpawnOnResourceTypes needs the hit object's resource type (not mapped)";continue;}
            // The physics object's slope limit +0xac (70 degrees unless changed; no XML key sets it).
            const float c=spawn_math::dot(hit.normal,up);const float slope=static_cast<float>(std::acos(std::max(-1.0f,std::min(1.0f,c))));
            if(slope>shape.slopeLimit)continue;
            position=spawn_math::add(position,spawn_math::mul(delta,hit.fraction));
            return true;
        }
        return false;
    }
    // 013def60.
    Search search(const ObjectSpawnTemplate& s,const SpawnShape& shape,const V& start,const std::array<float,4>& rotation,bool ignoreDynamic){
        Search out;out.rotation=rotation;out.position=start;
        int tries=s.numRandomSpawnTries;if(s.type&spawn_flags::exactCandidate)tries=1;
        for(int i=0;i<tries;++i){
            ++out.tries;V c{};
            if(s.type&spawn_flags::contactSweep){
                if(!candidate(s,i,c,ignoreDynamic))continue;
                const V raised=spawn_math::add(c,spawn_math::mul(up,1.5f*shape.boundingRadius));
                if(blocked(raised,c,ignoreDynamic))continue;
                if(world_.sphereOccupied(raised,shape.boundingRadius+0.0001f,ignoreDynamic))continue;
                V position=spawnQuantize(raised);  // 012e5520 stores the raised position in 16.16
                if(!contactSweep(s,shape,position,rotation,ignoreDynamic,out.gap))continue;
                // 013def60 then re-tests objects whose physics type is 0x80/0x200/0x1000 with five 500 m rays;
                // that branch is not reproduced (ACTOR_INTEGRATION_2.md).
                out.position=spawnQuantize(position);out.found=true;return out;
            }
            if(s.type&spawn_flags::contactSweepTriangle){
                // 013dffc0 [G]: liquid-surface spawn. NumContactSweepTries rays of 4R from the object position along -up
                // (tries 2.. perturbed in the cone); a hit on nothing typed / Liquid / River places the object at the hit
                // plus up * WaterTransition Floating (+0x98) when the sphere query there is free; water state 2.
                V origin=start;if((s.type&(spawn_flags::exactCandidate|spawn_flags::sphereShellCandidates|spawn_flags::rayCandidate)) && !candidate(s,i,origin,ignoreDynamic))continue;
                for(int k=0;k<s.numContactSweepTries;++k){
                    V dir{-up[0],-up[1],-up[2]};
                    if(k>1)for(uint32_t n=0;n<=100;++n){const auto r=spawnRandomDirection(rng_,1.0f);
                        const float cosine=spawn_math::dot(r,V{-up[0],-up[1],-up[2]});if(static_cast<float>(std::acos(std::max(-1.0f,std::min(1.0f,cosine))))<=s.contactSweepConeAngle){dir=r;break;}}
                    const auto hit=world_.typedRay(origin,dir,shape.boundingRadius*4.0f,ignoreDynamic);
                    if(!hit)continue;
                    if(!(hit->second==0 || hit->second==2 || hit->second==8))continue;   // [I] non-liquid tail of 013dffc0 not read
                    if(!s.allowSpawnOnResourceTypes.empty()){out.gap="AllowSpawnOnResourceTypes needs the hit object's resource type (not mapped)";continue;}
                    const V p=spawn_math::add(spawn_math::add(origin,spawn_math::mul(dir,hit->first)),spawn_math::mul(up,shape.waterFloating));
                    if(world_.sphereOccupied(p,shape.boundingRadius,ignoreDynamic))continue;
                    out.position=spawnQuantize(p);out.found=true;out.onWaterSurface=true;return out;
                }
                continue;
            }
            if(s.type&(spawn_flags::overlapOnly|spawn_flags::overlapOnlyLiquid)){
                if(!candidate(s,i,c,ignoreDynamic))continue;
                if(blocked(c,s.position,ignoreDynamic))continue;
                if(world_.sphereOccupied(c,shape.boundingRadius+0.0001f,ignoreDynamic))continue;
                out.position=spawnQuantize(c);out.found=true;return out;
            }
        }
        return out;
    }
public:
    // 013de9d0. `objectExists` is the 013df780 lookup of the request's object GUID (bit 1: the assembled
    // object, which 01269700 then places at the request position/rotation).
    SpawnPlacementResult place(const ObjectSpawnRequest& request,const SpawnShape& shape,bool objectExists){
        const auto& s=request.spawn;SpawnPlacementResult out;
        out.reply.requestingObjectGuid=request.requestingObjectGuid;out.reply.objectGuid=request.objectGuid;
        if(validate(s)!=spawn_status::ok){out.reply.result=spawn_status::invalid;return out;}
        if(!(s.type&3) || !objectExists){out.reply.result=spawn_status::notPlaced;return out;}
        if(!(s.type&spawn_flags::createObject)){out.rebuildGap="spawn type bit 2 (existing physics object) not modelled";out.reply.result=spawn_status::notPlaced;return out;}
        // 01269700: initial placement at the requested position with the normalized rotation.
        const auto rotation=d3dxQuaternionNormalize(s.rotation);
        out.objectPlaced=true;out.objectPosition=spawnQuantize(s.position);out.objectRotation=rotation;
        const auto forced=[&](){  // 012e5780 at the quantized request position; reply keeps the raw request rotation
            out.forcedInsert=true;out.objectPosition=spawnQuantize(s.position);out.objectRotation=rotation;
            out.reply.result=spawn_status::ok;out.reply.position=out.objectPosition;out.reply.rotation=s.rotation;
        };
        if(s.forceInsertExactlyAtPosition){forced();return out;}
        out.searched=true;
        auto found=search(s,shape,out.objectPosition,rotation,s.ignoreDynamicObjects);out.tries=found.tries;
        if(!found.found && !found.gap.empty())out.rebuildGap=found.gap;
        if(!found.found && s.forceSpawn && !s.ignoreDynamicObjects){
            // Second search with IgnoreDynamicObjects forced on (013de9d0 writes +0x4e = 1).
            found=search(s,shape,out.objectPosition,rotation,true);out.tries+=found.tries;
            if(!found.found && !found.gap.empty())out.rebuildGap=found.gap;
        }
        if(found.found){
            out.objectPosition=found.position;out.objectRotation=found.rotation;out.onWaterSurface=found.onWaterSurface;
            out.reply.result=spawn_status::ok;out.reply.position=found.position;out.reply.rotation=found.rotation;return out;
        }
        if(!s.forceSpawn){
            // Restore the object state captured after 013df780; reply -5 with zero position/rotation.
            out.reply.result=spawn_status::notPlaced;out.reply.position={};out.reply.rotation={0,0,0,0};
            out.removeObject=(s.type&spawn_flags::createObject)!=0;return out;
        }
        forced();return out;
    }
};
// Compiled by tools/compile_actor_collision.py (out/assets/actor_collision.bin, DFCL v1).
class ActorCollisionShapes {
    std::map<std::string,SpawnShape> shapes_;
    static std::string text(BinaryReader& r){const auto n=r.count(1);if(n>4096)throw std::runtime_error("collision string limit");const auto b=r.take(n);return {b.begin(),b.end()};}
public:
    explicit ActorCollisionShapes(const Bytes& bytes){
        BinaryReader r(bytes);if(r.u32()!=0x4c434644 || r.u32()!=1)throw std::runtime_error("invalid actor collision catalog");
        const auto count=r.u32();if(count>100000)throw std::runtime_error("actor collision count limit");
        for(uint32_t i=0;i<count;++i){
            const auto source=text(r);SpawnShape shape;
            for(auto& v:shape.boundingCenter)v=r.f32();  // preserved for containment; spawning uses the radius
            shape.boundingRadius=r.f32();(void)r.u32();  // scheme type (2 / 0xb / 0 dummy)
            const auto spheres=r.u32();if(spheres>4096)throw std::runtime_error("collision sphere limit");
            for(uint32_t k=0;k<spheres;++k){SpawnSphere s;for(auto& f:s.center)f=r.f32();s.radius=r.f32();if(!(s.radius>=0)||!std::isfinite(s.radius))throw std::runtime_error("invalid collision sphere");shape.spheres.push_back(s);}
            if(!(shape.boundingRadius>=0) || !std::isfinite(shape.boundingRadius))throw std::runtime_error("invalid bounding radius");
            shapes_[source]=std::move(shape);
        }
        r.end();
    }
    const SpawnShape* find(const std::string& source)const{const auto it=shapes_.find(source);return it==shapes_.end()?nullptr:&it->second;}
    size_t size()const{return shapes_.size();}
};
}
