#include "mw_combat.hpp"
#include "line_sensor.hpp"
#include "mw_world.hpp"
#include "proxy_structs.gen.hpp"
#include "mw_core.hpp"
#include <set>
#include "../position_report.hpp"
#include "sensor_cadence.hpp"
#include "ocean_state.hpp"
namespace df64::mw {
namespace {
using namespace phys;
V3 v(const std::optional<Vec3>& a){return a?V3{a->x,a->y,a->z}:V3{};}
Q4 q(const std::optional<Quat>& a){return a?Q4{a->x,a->y,a->z,a->w}:Q4{0,0,0,1};}
Vec3 v3(const V3& a){return {a[0],a[1],a[2]};}
uint64_t id(const Record& r,const char* name){const int i=r.fieldIndex(name);return i<0?0:getGuid(r,static_cast<size_t>(i)).value_or(0);}
bool flag(const Record& r,const char* name){const int i=r.fieldIndex(name);return i>=0&&getInt(r,static_cast<size_t>(i))!=0;}
uint64_t requesting(const Record& r){for(uint8_t i=0;i<r.desc->headerCount;++i)if(std::string(r.desc->header[i])=="ada")return r.header[i];return 0;}
template<class T> void header(T& out,const Record& r,uint64_t engine=0,int32_t result=0){out.ada=requesting(r);out.pt=id(r,"GUID");out.ckF=engine;out.cW=result;}
template<class T> void arrays(T& out,const std::vector<SceneHit>& hits){out.cKp=std::vector<uint64_t>{};out.cKq=std::vector<uint64_t>{};out.ResourceTypes=std::vector<int32_t>{};out.cKu=std::vector<int32_t>{};out.cKs=std::vector<Vec3>{};for(const auto& h:hits){out.cKp->push_back(h.guid);out.cKq->push_back(h.owner);out.ResourceTypes->push_back(h.resource);out.cKu->push_back(h.location);out.cKs->push_back(v3(h.point));}}
SceneHit nodeHit(const SceneNode& n,const V3& origin){SceneHit h;h.guid=n.guid;h.owner=n.owner;h.resource=n.resource;h.point=fvec(n.object.fixed);h.origin=h.point;h.distance=length(sub(h.point,origin));h.location=sceneHitLocation(n,sub(h.point,origin));return h;}
}
struct CombatRuntime::Impl {
 GameWorld& world;CameraManager& cameras;Post post;int width,height;SceneQueries queries;V3 gravity{0,-9.81f,0};
 struct PoseSensor {uint64_t guid=0,request=0,requesting=0,carrier=0;int attach=0;PositionReport state;};std::map<uint64_t,PoseSensor> poses;int poseLogged=0;
 bool sensorPose(int attach,uint64_t carrier,V3& pos,Q4& rot){if(attach==1)return pose(carrier,pos,rot);if(attach==2){const auto* c=cameras.audioLookup(carrier);if(!c)return false;pos=c->view.eye;rot=c->view.rotation;return true;}return false;}
 int positionSensor(const Record& r,uint64_t& engine){const auto p=px::P159_kef::from(r);engine=((p.kmQ&1)&&p.V)?world.newLocalGuid(p.ada):p.ab;
  if(p.kmQ&1){if(poses.count(engine))return -1;PoseSensor s;s.guid=engine;s.request=p.GUID.value_or(0);s.requesting=p.ada;s.carrier=p.dzd.value_or(0);s.attach=p.kmS;
   if(!sensorPose(s.attach,s.carrier,s.state.position,s.state.rotation))return s.attach==1?-5:-1;
   s.state.mode=p.kmT;s.state.checks=p.kmR&3;s.state.positionDelta=p.hBu;s.state.rotationDelta=p.hBv;s.state.interval=p.kmT==2?0:p.kmU;s.state.window=static_cast<uint32_t>(p.aJg);
   if(!std::isfinite(s.state.interval)||!std::isfinite(p.hBu)||!std::isfinite(p.hBv))return -1;poses.emplace(engine,std::move(s));return 0;}
  auto it=poses.find(p.ab);if(it==poses.end())return -5;if(p.kmQ&2){poses.erase(it);return 0;}auto& s=it->second.state;
  if(p.kmQ&0x20)s.positionDelta=p.hBu;if(p.kmQ&0x40)s.rotationDelta=p.hBv;if(p.kmQ&0x80)s.interval=p.kmU;if(p.kmQ&0x100)s.window=static_cast<uint32_t>(p.aJg);s.modify(static_cast<uint32_t>(p.kmQ));return 0;
 }
 void runPositions(double now){for(auto& item:poses){auto& s=item.second;V3 pos;Q4 rot;if(!sensorPose(s.attach,s.carrier,pos,rot)||!s.state.sample(now,pos,rot))continue;
   px::P212_dit out;out.ada=s.requesting;out.ckF=s.guid;out.pt=s.request;out.cW=0;out.Position=v3(pos);out.Rotation=Quat{rot[3],rot[0],rot[1],rot[2]};out.Vs=static_cast<int32_t>(s.state.counter);send(out.to());++stats.positionReplies;
   if(poseLogged<12){++poseLogged;logInfo("PositionReport","carrier "+std::to_string(s.carrier)+" position "+std::to_string(pos[0])+" "+std::to_string(pos[1])+" "+std::to_string(pos[2])+" outstanding "+std::to_string(s.state.counter));}
  }}
 LineSensors lines;   // 0x9e sensors (line_sensor.hpp)
 // L3-22: position / line / area sensors run on a fixed clock (sensor_cadence.hpp); missiles stay per frame (their
 // replies are hit / max-distance events, not per evaluation, and they drive the hooked projectile object).
 SensorCadence cadence;struct Stats{uint64_t frames=0,evaluations=0,lineReplies=0,positionReplies=0,areaReplies=0;}stats;double statsSince=-1;
 struct Area{uint64_t guid=0,request=0,requesting=0,carrier=0;V3 center{};float radius=0,rate=0;bool active=false;int rays=1;double next=0;std::set<uint64_t> previous;};std::map<uint64_t,Area> areas;
 struct Missile{uint64_t guid=0,request=0,requesting=0,object=0;bool physics=false,collision=false,hook=false,rotate=false,stopHit=false,stopMax=false,maxSent=false;double start=0;float speed=0,maxDistance=0,lookAhead=0,mass=0,maxVelocity=0;V3 origin{},previous{},velocity{},direction{0,0,1};Q4 rotation{0,0,0,1};uint32_t ignore=0;std::vector<uint64_t> exclude;};std::map<uint64_t,Missile> missiles;int logged=0;
 Impl(GameWorld& w,CameraManager& c,Post p,int x,int y):world(w),cameras(c),post(std::move(p)),width(x),height(y),queries([&w](const auto& b){return w.sceneNodes(b);}){}
 void send(const RecordPtr& r){if(post)post(*r);}
 void receipt(const Record& r,uint16_t family,uint64_t engine,int result){if(!flag(r,"awP")&&!(flag(r,"jse")&&result))return;auto out=makeRecord(family);out->header[0]=requesting(r);const auto set=[&](const char* name,RecordPtr val){setRecord(*out,static_cast<size_t>(out->fieldIndex(name)),std::move(val));};set("pt",valueRecord(id(r,"GUID")));set("ckF",valueRecord(engine));setInt(*out,static_cast<size_t>(out->fieldIndex("cW")),result);send(out);}
 bool pose(uint64_t guid,V3& p,Q4& rot){return world.objectPose(guid,p,rot);}
 bool screenLine(int x,int y,SceneLine& line){const auto* active=cameras.active();if(!active)return false;const auto& c=active->view;const float py=std::tan(c.fov*.5f);const float aspect=static_cast<float>(width)/static_cast<float>(height);line.origin=c.eye;line.direction=rotate(c.rotation,{(2.0f*static_cast<float>(x)/static_cast<float>(width)-1)*py*aspect,(1-2.0f*static_cast<float>(y)/static_cast<float>(height))*py,1});return true;}
 // [modern ocean round 7] A ship is DRAWN at its wave pose while its collision (the hull, the helm, the ladders, the cannons: the
 // assembled meshes of the hull and its attached parts) lives at the flat sailing-frame pose. A pick ray from the eye - which rides
 // the drawn deck - aimed at the drawn wheel therefore misses the wheel's collision by the heave / tilt. For the hull nearest the
 // ray's origin the ray is mapped into the hull's flat frame (inverse wave transform, then the flat pose), the hits ON that hull
 // (inside its footprint box in the flat frame) are taken from the mapped ray and mapped back to the drawn frame, every other hit
 // (shore, sea, other ships) from the unmapped ray. Normal servers: no hull frame exists, the plain query runs.
 std::vector<SceneHit> hullAwareLine(const SceneLine& line){
  const auto hf=world.hullFrameNear(line.origin);
  if(!hf)return queries.line(line);
  const auto& w=hf->w;const Q4 wave=w.rotation,flat=w.flatRotation;const Q4 waveInv{-wave[0],-wave[1],-wave[2],wave[3]},flatInv{-flat[0],-flat[1],-flat[2],flat[3]};
  const V3 wp{w.position[0],w.position[1],w.position[2]},fp{w.flatPosition[0],w.flatPosition[1],w.flatPosition[2]};
  const auto toFlat=[&](const V3& p){return add(fp,rotate(flat,rotate(waveInv,sub(p,wp))));};
  const auto toDrawn=[&](const V3& p){return add(wp,rotate(wave,rotate(flatInv,sub(p,fp))));};
  const auto onHull=[&](const V3& flatPoint){const V3 l=rotate(flatInv,sub(flatPoint,fp));return std::fabs(l[0]-w.cx)<=w.halfB+3.f&&std::fabs(l[2]-w.cz)<=w.halfL+3.f&&l[1]>=-20.f&&l[1]<=100.f;};
  SceneLine mapped=line;mapped.origin=toFlat(line.origin);mapped.direction=rotate(flat,rotate(waveInv,line.direction));
  std::vector<SceneHit> hits;
  for(const auto& h:queries.line(line))if(!onHull(h.point))hits.push_back(h);
  for(auto h:queries.line(mapped))if(onHull(h.point)){h.point=toDrawn(h.point);h.normal=rotate(wave,rotate(flatInv,h.normal));h.origin=line.origin;hits.push_back(h);}
  std::stable_sort(hits.begin(),hits.end(),[](const auto& a,const auto& c){return a.distance<c.distance;});
  if(line.nearest&&hits.size()>1)hits.resize(1);
  return hits;
 }
 int lineRequest(const Record& r){const auto p=px::P116_dho::from(r);SceneLine line;line.length=p.Length;line.place=p.hdj;line.front=p.erO;line.back=p.erP;line.liquids=p.erS;line.ignoreInvisible=p.erT;line.nearest=p.erM==1;
  if(p.erN==1){if(!screenLine(p.erQ,p.erR,line))return -1;}else if(p.erN==2){line.origin=v(p.GS);line.direction=v(p.Direction);}else if(p.erN==4){line.origin=v(p.GS);line.direction=rotate(q(p.Rotation),{0,0,1});}else return -1;
  px::P200_bpi out;header(out,r);const auto hits=(p.erM==1||p.erM==2)?hullAwareLine(line):std::vector<SceneHit>{};arrays(out,hits);out.cKr=std::vector<float>{};out.cKt=std::vector<float>{};out.cKv=std::vector<int32_t>{};for(const auto& h:hits){out.cKr->push_back(h.distance);out.cKt->push_back(h.angle);out.cKv->push_back(h.triangle);}send(out.to());return 0;
 }
 int sphereRequest(const Record& r,double now){const auto p=px::P119_czo::from(r);const auto origin=v(p.eiH);const auto exclude=p.eiK.value_or(std::vector<uint64_t>{});std::vector<SceneHit> hits;for(const auto& n:queries.sphere(origin,p.SphereRadius)){if(std::find(exclude.begin(),exclude.end(),n.guid)!=exclude.end()||(p.eiJ&&n.resource!=p.ObjectType))continue;if(p.dzf&&!queries.reachable(origin,n,exclude))continue;hits.push_back(nodeHit(n,origin));}px::P202_gtz out;header(out,r);out.hFW=now;arrays(out,hits);send(out.to());return 0;}
 int discRequest(const Record& r){const auto p=px::P115_lou::from(r);SceneLine line;line.origin=v(p.lpx);line.direction=v(p.lpy);line.length=p.dpc;line.place=p.hdj;line.front=(p.lpw&1)!=0;line.back=(p.lpw&2)!=0;line.ignoreTypes=static_cast<uint32_t>(p.glW);line.exclude=p.eiK.value_or(std::vector<uint64_t>{});px::P199_cfi out;header(out,r);arrays(out,queries.disc(line,v(p.dvV),p.liF,p.lpz));send(out.to());return 0;}
 int rayObjectRequest(const Record& r){const auto p=px::P118_dkg::from(r);px::P201_bwu out;header(out,r);out.ddn=std::vector<bool>{};out.ddo=std::vector<Vec3>{};out.ddp=std::vector<int32_t>{};out.ddq=std::vector<float>{};bool known=false,mesh=false;if(const auto node=world.sceneNode(p.bT.value_or(0))){const auto& n=*node;known=true;mesh=n.object.shape&&n.object.shape->mesh!=nullptr;for(const auto& point:p.etu.value_or(std::vector<Vec3>{})){SceneLine line;line.origin=v(std::optional<Vec3>(point));line.direction={0,-1,0};line.length=65536;const auto hit=sceneLineNode(line,n);out.ddn->push_back(hit.has_value());out.ddo->push_back(v3(hit?hit->point:V3{}));out.ddp->push_back(hit?hit->triangle:-1);out.ddq->push_back(hit?hit->angle:0);}}out.cW=!known?-5:mesh?0:-1;send(out.to());return out.cW;}
 int lineSensor(const Record& r,uint64_t& engine){const auto p=px::P158_fpk::from(r);const uint64_t key=((p.glQ&1)&&p.V)?world.newLocalGuid(p.ada):p.ab.value_or(0);engine=key;std::optional<LineSensor> created;if(p.glQ&1){V3 pos;Q4 rot;if(p.glS==2||p.glS==3){if(!cameras.audioLookup(p.bT.value_or(0)))return -5;}else if(!pose(p.bT.value_or(0),pos,rot))return -5;LineSensor s;s.request=p.GUID.value_or(0);s.requesting=p.ada;s.carrier=p.bT.value_or(0);s.attach=p.glS;s.hitType=p.glR;s.place=p.glT;s.length=p.Length;s.offset=v(p.DeltaPos);s.euler=v(p.dee);s.direction=v(p.StartDirection);s.ignore=static_cast<uint32_t>(p.glW);created=std::move(s);}
  // A create for a live SensorGUID replaces that sensor (01275f10), see line_sensor.hpp.
  return lineSensorRequest(lines,key,static_cast<uint32_t>(p.glQ),std::move(created),p.glR,p.ObjectType,p.glU.value_or(std::vector<uint64_t>{}));
 }
 template<class P> int areaCreate(const Record& r,const P& p,V3 center,uint64_t carrier,uint64_t& engine){engine=p.V?world.newLocalGuid(p.ada):p.ab.value_or(0);if(areas.count(engine))return -1;Area a;a.guid=engine;a.requesting=p.ada;a.request=p.GUID.value_or(0);a.carrier=carrier;a.center=center;a.radius=p.Radius;a.rate=p.emH;a.active=p.wE;a.rays=p.eiI;if(!queryFinite(center)||!std::isfinite(a.radius)||a.radius<0||!std::isfinite(a.rate)||a.rate<0)return -1;if(carrier){Q4 rot;if(!pose(carrier,a.center,rot))return -5;}areas.emplace(engine,std::move(a));(void)r;return 0;}
 template<class P> int missileCreate(const Record&,const P& p,bool physics,uint64_t& engine){engine=p.V?world.newLocalGuid(p.ada):p.dt.value_or(0);if(missiles.count(engine)||missiles.size()>=10000)return -1;Missile t;t.guid=engine;t.request=p.GUID.value_or(0);t.requesting=p.ada;t.object=p.bT.value_or(0);t.start=p.eT;t.origin=t.previous=v(p.Position);t.rotation=q(p.Rotation);t.direction=normalize(rotate(t.rotation,v(p.StartDirection)));t.maxDistance=p.eR;t.lookAhead=p.eS;t.collision=p.eX;t.hook=p.eY;t.stopHit=p.fd;t.stopMax=p.fc;t.ignore=static_cast<uint32_t>(p.fe);t.physics=physics;if(p.fa)t.exclude=p.fb.value_or(std::vector<uint64_t>{});if(t.object)t.exclude.push_back(t.object);if(!queryFinite(t.origin)||!queryFinite(t.direction)||!std::isfinite(t.start)||!std::isfinite(t.maxDistance)||t.maxDistance<0||!std::isfinite(t.lookAhead)||t.lookAhead<0)return -1;missiles.emplace(engine,std::move(t));return 0;}
 void runLines(){for(const auto& item:lines){const auto& s=item.second;V3 pos;Q4 rotation;if(s.attach==2||s.attach==3){const auto* c=cameras.audioLookup(s.carrier);if(!c)continue;pos=c->view.eye;rotation=c->view.rotation;}else if(!pose(s.carrier,pos,rotation))continue;const auto local=qmul(qyaw(s.euler[1]),qmul(qaxis({1,0,0},s.euler[0]),qaxis({0,0,1},s.euler[2])));const auto rot=qmul(local,rotation);SceneLine line;line.origin=add(pos,rotate(rotation,s.offset));line.direction=rotate(rot,s.direction);line.length=s.length;line.place=s.place;line.ignoreTypes=s.ignore;const auto hits=lineSensorHits(queries,s,line);px::P211_bxg out;out.ada=s.requesting;out.ckF=s.guid;out.pt=s.request;out.SourcePosition=v3(line.origin);out.ddH=std::vector<RecordPtr>{};for(const auto& h:hits){if(s.hitType!=0&&(s.hitType!=1||(s.resource!=-1&&s.resource!=h.resource)))continue;px::P1415_cyv hit;hit.GUID=h.guid;hit.eQ=h.owner;hit.ResourceType=h.resource;hit.Position=v3(h.origin);hit.lB=h.distance;out.ddH->push_back(hit.to());}send(out.to());++stats.lineReplies;}}
 void runAreas(double now){for(auto& item:areas){auto& s=item.second;if(!s.active||now<s.next)continue;s.next=now+s.rate;if(s.carrier){Q4 rot;if(!pose(s.carrier,s.center,rot))continue;}px::P1659_cxy out;out.ada=s.requesting;out.ckF=s.guid;out.pt=s.request;out.egu=std::vector<uint64_t>{};out.egv=std::vector<int32_t>{};out.egw=std::vector<Vec3>{};out.egx=std::vector<uint64_t>{};std::set<uint64_t> current;for(const auto& n:queries.sphere(s.center,s.radius)){if(!n.owner||n.guid==s.carrier||current.count(n.owner))continue;if(s.rays>0&&!queries.reachable(s.center,n,{s.carrier}))continue;current.insert(n.owner);if(!s.previous.count(n.owner)){out.egu->push_back(n.owner);out.egv->push_back(n.resource);out.egw->push_back(v3(fvec(n.object.fixed)));}}for(auto old:s.previous)if(!current.count(old))out.egx->push_back(old);s.previous=std::move(current);if(!out.egu->empty()||!out.egx->empty()){send(out.to());++stats.areaReplies;}}}
 void moveMissile(const Missile& t,const V3& pos,const V3& velocity){if(!t.hook||!t.object||!world.objects().placement(t.object))return;ObjectMovementRequest r;r.objectGuid=t.object;r.mode=move_modes::setAbsolute;r.position=pos;r.rotation=t.rotation;if(t.rotate&&length(velocity)>1e-5f)r.rotation=qarc({0,0,1},velocity);(void)world.objects().move(r);}
 // Modern ocean (ocean_state.hpp; never on a normal server): a shot meets the WAVE surface of the sea, not its flat mesh. The
 // sea liquid under the step's midpoint gives the flat level and the water object's identity (so Java sees the same water object
 // as on flat water); a nearest hit on that object above the wave (a trough) is dropped, and the first sample of the step under
 // the wave surface after one above it becomes the hit (position interpolated, normal from the formula's slope).
 void oceanMissile(const SceneLine& line,std::vector<SceneHit>& hits){
  if(line.ignoreTypes&phys::type_bits::liquid)return;   // this shot ignores water
  const V3 from=line.origin,to=add(line.origin,mul(line.direction,line.length));
  if(std::min(from[1],to[1])>ocean::kSeaLevel+8||std::max(from[1],to[1])<ocean::kSeaLevel-6)return;
  const V3 mid=mul(add(from,to),0.5f);SceneLine down;down.origin={mid[0],ocean::kSeaLevel+4,mid[2]};down.direction={0,-1,0};down.length=8;down.nearest=true;down.ignoreTypes=~static_cast<uint32_t>(phys::type_bits::liquid);
  const auto water=queries.line(down);if(water.empty()||!ocean::isSeaSurface(water.front().point[1]))return;
  const SceneHit node=water.front();const float flat=node.point[1];
  const auto surf=[&](const V3& p){float h=0;ocean::heightNow(p[0],p[2],h);return flat+h;};
  if(!hits.empty()&&hits.front().guid==node.guid&&hits.front().point[1]>surf(hits.front().point)+0.001f)hits.clear();
  const float maxT=hits.empty()?line.length:hits.front().distance;const int n=std::clamp(static_cast<int>(std::ceil(maxT/0.5f)),1,64);
  bool above=from[1]>surf(from);float tPrev=0;float dPrev=from[1]-surf(from);
  for(int i=1;i<=n;++i){const float tt=maxT*static_cast<float>(i)/static_cast<float>(n);const V3 p=add(line.origin,mul(line.direction,tt));const float d=p[1]-surf(p);
   if(d<0){if(above){const float f=dPrev/(dPrev-d);const float th=tPrev+(tt-tPrev)*std::clamp(f,0.f,1.f);
     SceneHit h=node;h.distance=th;h.point=add(line.origin,mul(line.direction,th));float sx=0,sz=0;ocean::slopeNow(h.point[0],h.point[2],sx,sz);h.normal=normalize({-sx,1,-sz});h.angle=std::acos(std::clamp(h.normal[1],-1.0f,1.0f));h.location=-1;
     hits.clear();hits.push_back(h);}
    return;}
   above=true;tPrev=tt;dPrev=d;}
 }
 void runMissiles(double now){std::vector<uint64_t> remove;for(auto& item:missiles){auto& t=item.second;const float dt=static_cast<float>(std::max(0.0,now-t.start));V3 velocity=t.velocity,displacement;bool reached=false;
   if(t.physics){const auto a=mul(gravity,t.mass);const float g=length(a);const float cap=g>1e-8f?t.maxVelocity/g:kFltMax;if(dt<=cap){displacement=add(mul(t.velocity,dt),mul(a,dt*dt));velocity=add(t.velocity,mul(a,dt));}else{displacement=add(mul(t.velocity,dt),add(mul(a,cap*cap),mul(normalize(gravity),t.maxVelocity*(dt-cap))));velocity=add(t.velocity,mul(a,cap));}reached=std::sqrt(displacement[0]*displacement[0]+displacement[2]*displacement[2])>t.maxDistance||length(displacement)>2000;}
   else{const float distance=std::min(dt*t.speed,t.maxDistance);reached=dt*t.speed>t.maxDistance;displacement=mul(t.direction,distance);velocity=mul(t.direction,t.speed);}
   auto pos=add(t.origin,displacement);for(auto& x:pos)x=std::clamp(x,-32768.0f,32768.0f);const auto delta=sub(pos,t.previous);const float len=length(delta);SceneLine line;line.origin=t.previous;line.direction=len>1e-6f?mul(delta,1/len):t.direction;line.length=len+t.lookAhead;line.ignoreTypes=t.ignore;line.exclude=t.exclude;line.nearest=true;std::vector<SceneHit> hits;if(t.collision&&!reached){hits=queries.line(line);if(ocean::modern())oceanMissile(line,hits);}const bool hit=!hits.empty();V3 point=pos;if(hit)point=add(t.previous,mul(line.direction,std::max(0.0f,hits.front().distance-.01f)));
   if(hit||(reached&&!t.maxSent)){if(reached)t.maxSent=true;const auto fill=[&](auto& out){out.ada=t.requesting;out.ckF=t.guid;out.pt=t.request;out.aKQ=hit;out.aKR=reached;out.aKS=hit?length(sub(point,t.origin)):kFltMax;out.aKP=hit?hits.front().location:-1;out.bT=hit?hits.front().guid:0;out.eQ=hit?hits.front().owner:0;out.ResourceType=hit?hits.front().resource:-1;out.Position=v3(point);out.SourcePosition=v3(pos);};if(t.physics){px::P314_ecr out;fill(out);out.feN=v3(hit?hits.front().normal:V3{});out.Vt=v3(velocity);send(out.to());}else{px::P223_anr out;fill(out);send(out.to());}if(logged++<100)logInfo("Combat","missile "+std::to_string(t.guid)+(hit?" hit "+std::to_string(hits.front().guid):" max distance"));if((hit&&t.stopHit)||(reached&&t.stopMax))remove.push_back(t.guid);}
   moveMissile(t,hit?point:pos,velocity);t.previous=pos;
  }for(auto guid:remove)missiles.erase(guid);}
};
CombatRuntime::CombatRuntime(GameWorld& w,CameraManager& c,Post p,int width,int height):impl_(std::make_unique<Impl>(w,c,std::move(p),width,height)){}
CombatRuntime::~CombatRuntime()=default;
void CombatRuntime::gravity(const std::array<float,3>& g){impl_->gravity=g;}
void CombatRuntime::screenSize(int width,int height){if(width>0&&height>0){impl_->width=width;impl_->height=height;}}
void CombatRuntime::sensorRate(double hz){impl_->cadence.rate(hz);logInfo("Combat",hz>0?"sensor cadence "+std::to_string(hz)+" Hz (L3-22; 32-bit per-frame law at its ~60 fps)":std::string("sensor cadence: every frame (DF64_SENSOR_HZ=0)"));}
void CombatRuntime::tick(double now){auto& m=*impl_;++m.stats.frames;
 if(m.cadence.due(now)){++m.stats.evaluations;m.runPositions(now);m.runLines();m.runAreas(now);}
 m.runMissiles(now);
 // Measurement line (W3-C): sensor evaluations and replies per second over the last 30 s of game time.
 if(m.statsSince<0)m.statsSince=now;else if(now-m.statsSince>=30){const double s=now-m.statsSince;const auto rate=[s](uint64_t n){return std::to_string(static_cast<double>(n)/s);};
  logInfo("Combat","sensor rate: frames "+rate(m.stats.frames)+"/s evaluations "+rate(m.stats.evaluations)+"/s line replies "+rate(m.stats.lineReplies)+"/s ("+std::to_string(m.lines.size())+" line sensors) position replies "+rate(m.stats.positionReplies)+"/s ("+std::to_string(m.poses.size())+" position sensors) area replies "+rate(m.stats.areaReplies)+"/s");
  m.stats={};m.statsSince=now;}
}
bool CombatRuntime::dispatch(const Record& r,double now){auto& m=*impl_;int result=0;uint64_t engine=~uint64_t(0);uint16_t receipt=0xc6;
 switch(r.id){case 0x74:result=m.lineRequest(r);break;case 0x77:result=m.sphereRequest(r,now);break;case 0x73:result=m.discRequest(r);break;case 0x76:result=m.rayObjectRequest(r);break;
 case 0x9f:receipt=0xd0;result=m.positionSensor(r,engine);break;
 case 0x9e:receipt=0xd0;result=m.lineSensor(r,engine);break;
 case 0x67d:{receipt=0xd0;const auto p=px::P1661_ick::from(r);result=m.areaCreate(r,p,{},p.dzd.value_or(0),engine);break;}
 case 0x67f:{receipt=0xd0;const auto p=px::P1663_fzb::from(r);result=m.areaCreate(r,p,v(p.ggh),0,engine);break;}
 case 0x33c:{if(!m.areas.count(r.header[1]))return false;receipt=0xd0;engine=r.header[1];result=m.areas.erase(engine)?0:-5;break;}
 case 0x39c:{receipt=0xd0;const auto p=px::P924_jlc::from(r);engine=p.ab;const auto it=m.areas.find(p.ab);if(it==m.areas.end())result=-5;else it->second.center=v(p.gmY);break;}
 case 0xaa:{receipt=0xde;const auto p=px::P170_jdj::from(r);result=m.missileCreate(r,p,false,engine);if(result==0)m.missiles.at(engine).speed=p.jwz;break;}
 case 0x13b:{receipt=0xde;const auto p=px::P315_dc::from(r);result=m.missileCreate(r,p,true,engine);if(result==0){auto& t=m.missiles.at(engine);t.mass=p.eU;t.maxVelocity=p.MaxVelocity;t.rotate=p.eZ;t.velocity=add(v(p.eW),mul(t.direction,p.eV));}break;}
 case 0x534:{receipt=0xde;engine=id(r,"dt");result=m.missiles.erase(engine)?0:-5;break;}
 default:return false;
 }
 if(receipt==0xc6)engine=0;m.receipt(r,receipt,engine,result);return true;
}
}
