// Platform module (swim_dev topic "platform"): dynamic-vs-dynamic candidates and the 013d9160 type filter in the
// Simulation sweep, contact refresh of dynamic contacts, the platform carry of riders (0133e1a0 / 0133e5a0), the
// LadderContact facing test (0125e940) for the 0xd5 sensor. Evidence: platform_physics.hpp, swim_dev/evidence.
#include "platform_physics.hpp"
#include "mw_core.hpp"
#include <algorithm>
#include <string>
namespace df64::mw::physext {
std::unique_ptr<Module> makePlatformModule(Extensions& ext);
namespace platform {
using namespace df64::phys;
namespace {
// Rotation rows (world = local * R) of a quaternion: row i = q applied to the unit axis i (0125e0b0 convention).
std::array<float,9> rows(const Q4& q){
    const V3 x=rotate(q,V3{1.0f,0.0f,0.0f}),y=rotate(q,V3{0.0f,1.0f,0.0f}),z=rotate(q,V3{0.0f,0.0f,1.0f});
    return {x[0],x[1],x[2],y[0],y[1],y[2],z[0],z[1],z[2]};
}
bool overlap(const std::array<float,6>& a,const std::array<float,6>& b){
    for(size_t i=0;i<3;++i)if(a[i]>b[i+3] || a[i+3]<b[i])return false;
    return true;
}
}
PlatformModule::PlatformModule(Extensions& ext):ext_(ext){
    auto& sim=ext_.sim();
    sim.pairFilter=[this](const Body& mover,const StaticObject& o){return accept(mover,o);};
    sim.dynamicObjects=[this](const Body& mover,const std::array<float,6>& box,const std::function<void(const StaticObject&)>& f){candidates(mover,box,f);};
    sim.dynamicObject=[this](uint64_t guid)->const StaticObject*{const auto* b=ext_.sim().body(guid);return b?object(*b):nullptr;};
    sim.ladderContact=[this](const Body& b){return ladderContact(b,ext_.scene());};
}
PlatformModule::~PlatformModule(){
    auto& sim=ext_.sim();
    sim.pairFilter=nullptr;sim.dynamicObjects=nullptr;sim.dynamicObject=nullptr;sim.ladderContact=nullptr;
}
// 013d9160 [D] for every candidate of the sweep (static objects and bodies).
bool PlatformModule::accept(const Body& mover,const StaticObject& o){
    // The boat part of the mover's controller-subtype filter (subtype 8) is the boat fragment's sweepSkip. Tank part
    // (subtype 9, 0x270 controller): only the type list (the +0x128 MinObjectCollisionRadius part is the tank's own).
    if(!detectorAccepts(o.physicsType,ext_.includeDynamics)){++stats_.filtered;return false;}
    if(const Entry* e=ext_.driving(mover.guid);e && e->kind==kTankKind && !controllerAccepts(9,0.0f,mover.type,o.physicsType,0.0f)){++stats_.filtered;return false;}
    return true;
}
// A body as a collision object at its current pose: its StaticScheme spheres (the port has no DynamicScheme, see
// otherScheme) turned by its rotation. The moving body itself is swept axis aligned (013d8f60).
const StaticObject* PlatformModule::object(const Body& b){
    // Boats keep Body::spheres oriented (boat module, 0133d640): use their unrotated template with the rotation.
    const std::vector<Sphere>* local=ext_.unrotatedSpheres?ext_.unrotatedSpheres(b):nullptr;
    const auto& spheres=local?*local:b.spheres;
    if(spheres.empty())return nullptr;
    auto& o=snapshot_[b.guid];
    // Rebuilt when the sphere set changed (a collision scheme swap 0x578 keeps the count: standing -> crouching is 2 -> 2).
    const auto same=[&](){if(!o.shape || o.shape->spheres.size()!=spheres.size())return false;
        for(size_t i=0;i<spheres.size();++i)if(o.shape->spheres[i].c!=spheres[i].c || o.shape->spheres[i].r!=spheres[i].r)return false;
        return o.shape->boundRadius==b.boundRadius && o.shape->boundCenter==b.boundCenter;};
    if(!same()){
        auto shape=std::make_shared<Shape>();shape->kind=scheme_kind::sphereCollection;shape->spheres=spheres;
        shape->boundCenter=b.boundCenter;shape->boundRadius=b.boundRadius;o.shape=std::move(shape);
        o.key=b.guid;o.engineGuid=b.guid;o.resourceType=-1;
    }
    o.physicsType=b.type;o.enabled=b.collisionEnabled;o.fixed=b.cur;o.rot=rows(b.rotation);
    std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
    for(const auto& s:spheres){const V3 c=o.worldPoint(s.c);for(size_t a=0;a<3;++a){box[a]=std::min(box[a],c[a]-s.r-0.01f);box[a+3]=std::max(box[a+3],c[a]+s.r+0.01f);}}
    o.box=box;
    return &o;
}
// 012e5ae0 [G]: the world sphere tree +0x14c holds the dynamic objects too; only the types that pass the detector
// can block: the blocking dynamic types (boats, tanks, elevators, spawnables), and with DoDynamicVsDynamicCollision
// (detector +4, 0x8b mask 8) every dynamic type - characters, mounts, wildlife, monsters (PvP body blocking).
void PlatformModule::candidates(const Body& mover,const std::array<float,6>& box,const std::function<void(const StaticObject&)>& f){
    for(auto& [g,b]:ext_.sim().bodies()){
        if(g==mover.guid || g==excluded_ || !b.collisionEnabled)continue;
        if(!detectorAccepts(b.type,ext_.includeDynamics))continue;   // never accepted by 013d9160
        if(ext_.related(mover.guid,g))continue;                      // rider / mount, captain / hull
        const auto* o=object(b);if(!o || !overlap(o->box,box))continue;
        ++stats_.dynamicCandidates;f(*o);
    }
}
// 0133e5a0 [D] for the riders of one platform. Support test [I]: the original asks the platform's AnimatedInfluence
// scheme (COOB +0x10 -> +0x3c, an OBB / sphere volume, vtbl+0x2c against the rider's StaticScheme); influence schemes
// are not compiled in this port, so a rider is a body with a contact on the platform.
void PlatformModule::carry(Body& platform,const Pose& from){
    if(!reported_){reported_=true;Unimplemented::get().report("physics platform",0,"carry","AnimatedInfluence scheme not compiled: riders are bodies in contact with the platform [I]; children of the platform (COOB +0x20/+0x38) not excluded from the carry sweep");}
    for(auto& [g,r]:ext_.sim().bodies()){
        if(g==platform.guid || !r.collisionEnabled || r.streamControlled)continue;
        if(!riderType(platform.type,r.type))continue;
        bool on=false;for(const auto& c:r.contacts)if(c.otherDynamic && c.other==platform.guid){on=true;break;}
        if(!on)continue;
        const Fix3 target=carryTarget(from.position,from.rotation,platform.cur,platform.rotation,r.cur);
        if(!carryMoves(target,r.cur))continue;
        r.next=target;r.nextVel=r.vel;                        // ebx +0x2c = target, +0x38 = +0x10
        excluded_=platform.guid;                              // 01340010: the platform does not collide during the sweep
        ext_.sim().collideMasked(r,kCarryIgnore);             // 0133d380(sim, rider, +0x28, 0, 0xc00c0)
        excluded_=0;
        r.engine=r.cur;r.engineValid=true;
        if(ext_.host().setPose)ext_.host().setPose(r.guid,r.cur,r.rotation);   // 012e5780 (engine +0x80)
        ++stats_.carries;
    }
}
// 0133e1a0 position in 0133d9e0 [D]: before the contact refresh and the bodies. The platform's step delta is the pose
// change since the previous step (the platform controllers of this port move their bodies outside this module).
void PlatformModule::stepBegin(){
    for(auto& [g,b]:ext_.sim().bodies()){
        if(!carrier(b)){last_.erase(g);continue;}
        const auto it=last_.find(g);
        if(it==last_.end()){last_[g]=Pose{b.cur,b.rotation};continue;}
        const Pose from=it->second;it->second=Pose{b.cur,b.rotation};
        if(from.position==b.cur && from.rotation==b.rotation)continue;
        carry(b,from);
    }
}
void PlatformModule::bodyRemoved(uint64_t body){snapshot_.erase(body);last_.erase(body);carriers_.erase(body);}
}
std::unique_ptr<Module> makePlatformModule(Extensions& ext){return std::make_unique<platform::PlatformModule>(ext);}
}
