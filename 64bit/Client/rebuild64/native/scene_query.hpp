#pragma once
// API-independent collision queries shared by targeting, containment and missile timers.
// Original entry points: 0132ddc0, 0132d100, 01276000, 012ef800, 012f0240.
#include "physics_sim.hpp"
#include <functional>
#include <optional>
#include <limits>
namespace df64 {
struct SceneNode {
 uint64_t guid=0,owner=0;int32_t resource=-1;uint32_t physicsType=0;
 phys::StaticObject object;bool visible=true,collidable=true,character=false;
 phys::Q4 rotation{0,0,0,1};
};
struct SceneHit {uint64_t guid=0,owner=0;int32_t resource=-1,location=-1,triangle=-1;float distance=0,angle=0;phys::V3 point{},normal{},origin{};};
struct SceneLine {phys::V3 origin{},direction{0,0,1};float length=0;int place=0;uint32_t ignoreTypes=0;bool front=true,back=true,liquids=true,ignoreInvisible=false,nearest=false;std::vector<uint64_t> exclude;};
inline bool queryFinite(const phys::V3& v){for(float x:v)if(!std::isfinite(x))return false;return true;}
inline bool queryExcluded(const SceneLine& q,uint64_t guid){return std::find(q.exclude.begin(),q.exclude.end(),guid)!=q.exclude.end();}
inline int sceneHitLocation(const SceneNode& node,const phys::V3& incoming){
 if(!node.character || !(node.physicsType&0xc00c0))return -1;
 const auto facing=phys::rotate(node.rotation,{0,0,-1});const float n=std::sqrt(incoming[0]*incoming[0]+incoming[2]*incoming[2]),m=std::sqrt(facing[0]*facing[0]+facing[2]*facing[2]);
 if(n<0.0001f||m<0.0001f)return -1;const float a=std::acos(std::clamp((incoming[0]*facing[0]+incoming[2]*facing[2])/(n*m),-1.0f,1.0f));
 return a>=1.3707963f?0:1; // 012efbe0 missile FRONT/BACK rule.
}
inline bool sceneSphereRay(const phys::V3& o,const phys::V3& d,const phys::V3& c,float r,float& t){const auto m=phys::sub(o,c);const float b=phys::dot(m,d),a=phys::dot(m,m)-r*r;if(a<=0){t=0;return true;}const float disc=b*b-a;if(disc<0)return false;t=-b-std::sqrt(disc);return t>=0;}
inline std::optional<SceneHit> sceneLineNode(const SceneLine& q,const SceneNode& node){
 using namespace phys;if(!node.collidable||!node.object.enabled||!node.object.shape||queryExcluded(q,node.guid)||(node.physicsType&q.ignoreTypes)||(q.ignoreInvisible&&!node.visible))return {};
 if(!q.liquids&&(node.physicsType&(type_bits::liquid|type_bits::river|type_bits::waterfall)))return {};
 const auto& o=node.object;const auto& shape=*o.shape;const auto origin=o.toLocal(sub(q.origin,fvec(o.fixed))),dir=o.toLocal(q.direction);
 float best=q.length;bool found=false;V3 normal{};int32_t triangle=-1;
 if(q.place==1){const auto c=shape.boundCenter;float t=0;if(sceneSphereRay(origin,dir,c,shape.boundRadius,t)&&t<=best){best=std::max(0.0f,length(sub(origin,c))-shape.boundRadius);normal=normalize(sub(add(origin,mul(dir,best)),c));found=true;}}
 else if(q.place==0&&shape.mesh){const auto end=add(origin,mul(dir,q.length));const std::array<float,6> box{std::min(origin[0],end[0]),std::min(origin[1],end[1]),std::min(origin[2],end[2]),std::max(origin[0],end[0]),std::max(origin[1],end[1]),std::max(origin[2],end[2])};
  shape.mesh->query(box,[&](uint32_t item){std::array<V3,3> v{};if(!shape.mesh->triangle(item,v))return;const auto e1=sub(v[1],v[0]),e2=sub(v[2],v[0]),p=cross(dir,e2);const float det=dot(e1,p);if(std::fabs(det)<1e-8f||(!q.front&&det>0)||(!q.back&&det<0))return;const float inv=1/det;const auto s=sub(origin,v[0]);const float u=dot(s,p)*inv;if(u<0||u>1)return;const auto k=cross(s,e1);const float w=dot(dir,k)*inv;if(w<0||u+w>1)return;const float t=dot(e2,k)*inv;if(t<0||t>best)return;best=t;normal=normalize(cross(e1,e2));triangle=static_cast<int32_t>(item/3);found=true;});
 }else if(q.place==0){for(const auto& s:shape.spheres){float t=0;if(sceneSphereRay(origin,dir,s.c,s.r,t)&&t<=best){best=t;normal=normalize(sub(add(origin,mul(dir,t)),s.c));found=true;}}}
 if(!found)return {};SceneHit h;h.guid=node.guid;h.owner=node.owner;h.resource=node.resource;h.distance=best;h.point=add(q.origin,mul(q.direction,best));h.normal=o.toWorldDir(normal);h.angle=std::acos(std::clamp(h.normal[1],-1.0f,1.0f));h.triangle=triangle;h.origin=fvec(o.fixed);h.location=sceneHitLocation(node,q.direction);return h;
}
class SceneQueries {
public:
 using Nodes=std::function<std::vector<SceneNode>(const std::array<float,6>&)>;
 explicit SceneQueries(Nodes nodes):nodes_(std::move(nodes)){}
 // Camera collision: 012d1d10 -> 012e99a0 -> the same 013d9160 sphere sweep
 // used by body physics. Initial overlap retracts to fraction zero.
 float sweepSphere(const phys::V3& origin,const phys::V3& delta,float radius,uint32_t ignoreTypes,const std::vector<uint64_t>& exclude)const{
  using namespace phys;
  if(!queryFinite(origin)||!queryFinite(delta)||!std::isfinite(radius)||radius<0||radius>65536)return 1;
  const auto end=add(origin,delta);const float g=radius*1.1f;
  const std::array<float,6> box{std::min(origin[0],end[0])-g,std::min(origin[1],end[1])-g,std::min(origin[2],end[2])-g,std::max(origin[0],end[0])+g,std::max(origin[1],end[1])+g,std::max(origin[2],end[2])+g};
  float best=1;bool hit=false;
  for(const auto& node:nodes_(box)){
   const auto& o=node.object;
   if(!node.collidable||!o.enabled||!o.shape||(node.physicsType&ignoreTypes)||std::find(exclude.begin(),exclude.end(),node.guid)!=exclude.end())continue;
   const auto start=o.toLocal(sub(origin,fvec(o.fixed))),d=o.toLocal(delta),finish=add(start,d);
   if(o.shape->mesh){
    const std::array<float,6> local{std::min(start[0],finish[0])-g,std::min(start[1],finish[1])-g,std::min(start[2],finish[2])-g,std::max(start[0],finish[0])+g,std::max(start[1],finish[1])+g,std::max(start[2],finish[2])+g};
    o.shape->mesh->query(local,[&](uint32_t item){std::array<V3,3> tri{};V3 normal{};float plane=0;if(!o.shape->mesh->triangle(item,tri)||!planeOf(tri,normal,plane))return;
     TriResult result;result.t=best;sweepTriangle(start,d,radius,radius*radius,tri,normal,plane,result);
     if(result.type==1){best=0;hit=true;}else if(result.type==2){best=std::min(best,result.t);hit=true;}
    });
   }else for(const auto& sphere:o.shape->spheres){
    const auto m=sub(start,sphere.c);const float rr=radius+sphere.r,cc=dot(m,m)-rr*rr;
    if(cc<=0){best=0;hit=true;continue;}
    float a=0,b=0;if(quadratic(dot(d,d),2*dot(m,d),cc,a,b)>=1&&a>0&&a<=best){best=a;hit=true;}
   }
  }
  return hit?best:std::numeric_limits<float>::max(); // Original no-contact sentinel, allows zoom overshoot up to 1.25.
 }
 std::vector<SceneHit> line(SceneLine q)const{using namespace phys;std::vector<SceneHit> hits;if(!queryFinite(q.origin)||!queryFinite(q.direction)||!std::isfinite(q.length)||q.length<0||q.length>65536)return hits;const float n=length(q.direction);if(n<1e-8f)return hits;q.direction=mul(q.direction,1/n);const auto end=add(q.origin,mul(q.direction,q.length));const std::array<float,6> b{std::min(q.origin[0],end[0]),std::min(q.origin[1],end[1]),std::min(q.origin[2],end[2]),std::max(q.origin[0],end[0]),std::max(q.origin[1],end[1]),std::max(q.origin[2],end[2])};for(const auto& node:nodes_(b))if(auto h=sceneLineNode(q,node))hits.push_back(*h);std::stable_sort(hits.begin(),hits.end(),[](const auto& a,const auto& c){return a.distance<c.distance;});if(q.nearest&&hits.size()>1)hits.resize(1);return hits;}
 // Weather013dd730 uses the collision-scheme ray parameter with the authored
 // (potentially non-unit wind-blended) direction. line() normalizes for combat;
 // using it here would change both endpoints and the extent-limited segment.
 std::optional<SceneHit> parameterLine(SceneLine q)const{
  using namespace phys;
  if(!queryFinite(q.origin)||!queryFinite(q.direction)||!std::isfinite(q.length)||q.length<0||q.length>65536||dot(q.direction,q.direction)<1e-16f)return {};
  const auto end=add(q.origin,mul(q.direction,q.length));if(!queryFinite(end))return {};
  const std::array<float,6> b{std::min(q.origin[0],end[0]),std::min(q.origin[1],end[1]),std::min(q.origin[2],end[2]),std::max(q.origin[0],end[0]),std::max(q.origin[1],end[1]),std::max(q.origin[2],end[2])};
  std::optional<SceneHit> best;
  for(const auto& node:nodes_(b)){
   const auto& o=node.object;
   if(!node.collidable||!o.enabled||!o.shape||queryExcluded(q,node.guid)||(node.physicsType&q.ignoreTypes)||(q.ignoreInvisible&&!node.visible))continue;
   if(!q.liquids&&(node.physicsType&(type_bits::liquid|type_bits::river|type_bits::waterfall)))continue;
   std::optional<SceneHit> h;
   if(o.shape->mesh)h=sceneLineNode(q,node);
   else{
    const auto origin=o.toLocal(sub(q.origin,fvec(o.fixed))),direction=o.toLocal(q.direction);float nearest=q.length;bool found=false;V3 normal{};
    for(const auto& sphere:o.shape->spheres){const auto toCenter=sub(sphere.c,origin);const float d2=dot(toCenter,toCenter),r2=sphere.r*sphere.r;
     float t=0;
     // Original012e2ba0 deliberately assumes unit direction. Weather passes
     // its authored blend unchanged; retain that historical behavior here.
     if(r2<=d2){const float projection=direction[1]*toCenter[1]+direction[2]*toCenter[2]+direction[0]*toCenter[0];
      if(projection<0&&r2<d2)continue;const float perpendicular=d2-projection*projection;if(r2<perpendicular)continue;
      const float root=std::sqrt(r2-perpendicular);t=r2<d2?projection-root:projection+root;
     }
     // 012e2cc0 is strict at the ray endpoint, unlike the triangle path.
     if(t<0||t>=q.length||t>nearest)continue;nearest=t;found=true;normal=normalize(sub(add(origin,mul(direction,t)),sphere.c));
    }
    if(found){SceneHit hit;hit.guid=node.guid;hit.owner=node.owner;hit.resource=node.resource;hit.distance=nearest;hit.point=add(q.origin,mul(q.direction,nearest));hit.normal=o.toWorldDir(normal);hit.origin=fvec(o.fixed);h=hit;}
   }
   if(h&&(!best||h->distance<best->distance))best=std::move(h);
  }
  return best;
 }
 std::vector<SceneNode> sphere(const phys::V3& c,float radius)const{std::vector<SceneNode> out;if(!queryFinite(c)||!std::isfinite(radius)||radius<0||radius>65536)return out;const std::array<float,6> b{c[0]-radius,c[1]-radius,c[2]-radius,c[0]+radius,c[1]+radius,c[2]+radius};for(auto& n:nodes_(b)){if(!n.collidable||!n.object.enabled||!n.object.shape)continue;const auto center=n.object.worldPoint(n.object.shape->boundCenter);if(phys::length(phys::sub(center,c))<=radius+n.object.shape->boundRadius)out.push_back(std::move(n));}return out;}
 // 0132f570 / 012ea6a0: lpz is ray count, not a target limit. The
 // fan rotates in the supplied 3D plane; no XZ-only sector or height slack.
 std::vector<SceneHit> disc(SceneLine q,const phys::V3& axis,float angle,int rays)const{
  using namespace phys;std::vector<SceneHit> out;
  if(!queryFinite(q.origin)||!queryFinite(q.direction)||!queryFinite(axis)||!std::isfinite(angle)||!std::isfinite(q.length)||q.length<=0||q.length>65536||rays<2||rays>4096||length(axis)<1e-8f||length(q.direction)<1e-8f)return out;
  const auto candidates=sphere(q.origin,q.length);const auto direction=normalize(q.direction);const float half=std::clamp(angle*.5f,0.0f,3.1415927f);
  for(int i=0;i<rays;++i){q.direction=rotate(qaxis(axis,(static_cast<float>(i)/static_cast<float>(rays-1)-.5f)*2*half),direction);
   std::optional<SceneHit> nearest;
   for(const auto& node:candidates)if(auto h=sceneLineNode(q,node))if(!nearest||h->distance<nearest->distance)nearest=h;
   if(nearest&&std::none_of(out.begin(),out.end(),[&](const auto& h){return h.guid==nearest->guid;})){nearest->point=nearest->origin;
    if(nearest->location!=-1)for(const auto& node:candidates)if(node.guid==nearest->guid){auto bearing=normalize(sub(q.origin,nearest->origin));bearing[1]=0;bearing=normalize(bearing);const auto facing=normalize(rotate(node.rotation,{0,0,1}));nearest->location=std::acos(std::clamp(dot(bearing,facing),-1.0f,1.0f))<=2.0943952f?0:1;break;}
    out.push_back(*nearest);}
  }return out;
 }
 bool reachable(const phys::V3& origin,const SceneNode& target,const std::vector<uint64_t>& exclude)const{SceneLine q;q.origin=origin;const auto end=target.object.worldPoint(target.object.shape->boundCenter);q.direction=phys::sub(end,origin);q.length=phys::length(q.direction);q.exclude=exclude;q.nearest=true;q.liquids=false;const auto hits=line(q);return hits.empty()||hits.front().guid==target.guid;}
private:Nodes nodes_;
};
}
