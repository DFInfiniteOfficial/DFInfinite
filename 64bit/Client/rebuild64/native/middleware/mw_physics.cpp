// NativePhysics: the request layer of the x64 physics (chunk C) on native/physics_sim.hpp.
// Evidence per function: PLAYABLE_C_PHYSICS.md. [D] disassembly, [G] decompile, [I] inference.
#include "ocean_state.hpp"
#include "mw_physics.hpp"
#include "../animation_stream.hpp"
#include "../animation_stream_render.hpp"
#include "attachment_physics.hpp"
#include "proxy_structs.gen.hpp"
#include "../physics_sim.hpp"
#include "../world_collision.hpp"
#include "physics_ext.hpp"
#include "platform_physics.hpp"
#include "boat_physics.hpp"
#include <chrono>
#include <map>
#include <set>
namespace df64::mw {
namespace {
using namespace df64::phys;
V3 v3(const std::optional<Vec3>& v){return v?V3{v->x,v->y,v->z}:V3{};}
bool flagField(const Record& r,const char* name){const int i=r.fieldIndex(name);return i>=0 && getInt(r,static_cast<size_t>(i))!=0;}
std::optional<uint64_t> guidField(const Record& r,const char* name){const int i=r.fieldIndex(name);if(i<0)return std::nullopt;return getGuid(r,static_cast<size_t>(i));}
class NativePhysics final : public PhysicsWorld, private EngineLink, public visual::AttachmentPhysics {
    visual::AttachmentPhysicsState visualAttachments_;
    PhysicsHost& host_;WorldCollision& world_;const WorldCollisionCatalog& catalog_;const ActorCollisionShapes& shapes_;
    Simulation sim_;
    // Physics extension layer (swim_dev): controllers/requests/sensors NativePhysics does not implement. Declared after
    // sim_ (destroyed first); the lambdas run only after construction.
    physext::Extensions ext_{sim_,world_.scene(),physext::Host{
        [this](uint64_t hint){return host_.newGuid(hint);},
        [this](uint64_t guid,const Fix3& p,const Q4& q){host_.setPose(guid,p,q);},
        [this](RecordPtr rec){responses_.push_back(std::move(rec));},
        [this](uint64_t guid){std::string why;return ensureBody(guid,why);},{},
        [this](uint64_t guid){return host_.attachedParent(guid);},
        [this](uint64_t guid){return isShipObject(guid);}}};
    bool isShipObject(uint64_t guid)const{const auto* k=host_.definition(guid);if(!k)return false;std::string s=*k;for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s.find("boat")!=std::string::npos||s.find("ship")!=std::string::npos;}
    std::set<uint64_t> aboard_;   // [round 4] bodies frozen because they are attached to a hull
    // Controllers by GUID (SFWalkPhysicsController 0x17e; swim 0x202 / ladder 0x224 are kept as records only).
    std::map<uint64_t,std::shared_ptr<WalkController>> walk_;
    uint64_t lastWalkAttach_=0,walkAttachSerial_=0;   // [2026-11-01 camera rebind] controlledBody()
    struct OtherController {uint16_t kind=0;uint64_t guid=0,object=0;bool attached=false;};
    std::map<uint64_t,OtherController> other_;
    struct StreamController {AnimationStream buffer;StreamRender render;uint64_t object=0;bool active=false,attached=false,apF=false,apJ=true,apM=false,apN=false;float step=0.04f,teleport=4,groundStart=0.8f,groundDistance=0.8f,groundMin=0.15f;};
    std::map<uint64_t,StreamController> streams_;int streamLogged_=0;
    void detachStream(StreamController& c){if(!c.attached)return;host_.renderPose(c.object,std::nullopt);if(auto* b=sim_.body(c.object))b->streamControlled=false;c.attached=false;}
    bool sample(StreamController& c,int32_t step,const RecordPtr& position,const std::optional<Quat>& rotation,bool stopped){
        if(!position||position->id!=px::P634_eog::kId||!rotation)return false;
        const auto p=px::P634_eog::from(*position);Q4 q{rotation->x,rotation->y,rotation->z,rotation->w};float n=0;for(float v:q){if(!std::isfinite(v))return false;n+=v*v;}if(n<0.000001f)return false;
        n=1/std::sqrt(n);for(float& v:q)v*=n;c.buffer.insert({step,{p.x,p.y,p.fur},q,stopped,false});
        if(streamLogged_<40){++streamLogged_;logInfo("AnimationStream","sample object "+std::to_string(c.object)+" tick "+std::to_string(step)+" local "+std::to_string(sim_.stepNumber())+" pos "+std::to_string(fromFix(p.x))+" "+std::to_string(fromFix(p.y))+" "+std::to_string(fromFix(p.fur)));}return true;
    }
    int32_t streamRequest(const Record& r){
        if(r.id==0x382){const auto q=px::P898_gag::from(r);auto it=streams_.find(q.bT);return it==streams_.end()?-1:sample(it->second,q.vS,q.apG,q.Rotation,q.apH)?0:-1;}
        const auto q=px::P566_afq::from(r);const auto mask=static_cast<uint32_t>(q.Type);uint64_t id=q.bT;
        if(mask&1){id=q.V?host_.newGuid(id):id;if(streams_.count(id))return -1;StreamController c;c.apF=q.apF;c.step=static_cast<float>(sim_.settings().step);streams_.emplace(id,std::move(c));lastControllerGuid_=id;}
        const auto it=streams_.find(id);if(it==streams_.end())return -1;auto& c=it->second;
        if(mask&2){detachStream(c);streams_.erase(it);return 0;}
        if(mask&4)c.active=q.Active;
        if(mask&8)if(!sample(c,q.vS,q.apG,q.Rotation,q.apH))return -1;
        if(mask&0x10)c.buffer.maxFrames=q.apI;
        if(mask&0x20)c.apJ=q.apJ;
        if(mask&0x40)c.buffer.maxPredictionDistance=q.apK;
        if(mask&0x80)c.teleport=q.apL;
        if(mask&0x100)c.apM=q.apM;
        if(mask&0x200)c.apN=q.apN;
        if(mask&0x400)c.groundStart=q.apO;
        if(mask&0x800)c.groundDistance=q.apP;
        if(mask&0x1000)c.groundMin=q.apQ;
        if(mask&0x2000)c.buffer.positionPrediction=q.apR;
        if(mask&0x4000)c.buffer.velocityPrediction=q.apS;
        if(mask&0x8000)c.buffer.rotationPrediction=q.apT;
        return 0;
    }

    // Sensors (0xa0 type 0xf physics state, 0x244 type 0x13 movement), attached to an object (+0x68 list).
    struct Sensor {uint16_t kind=0;uint64_t guid=0,object=0,requesting=0,requestGuid=0;int32_t value=0,counter=0,offset=0,stableRun=0;};
    std::map<uint64_t,Sensor> sensors_;
    std::vector<RecordPtr> responses_;
    float defaultFriction_=3.0f;bool frictionSet_=false;
    // Request-manager +0x28: the engine GUID of the last created controller / sensor, reported as ckF in the receipts.
    uint64_t lastControllerGuid_=0,lastSensorGuid_=0;int walkLogged_=0,receiptLogged_=0,modifyLogged_=0;
    // ---------------- EngineLink
    bool pose(uint64_t guid,Fix3& p,Q4& q)const override{std::array<int32_t,3> f{};std::array<float,4> r{};if(!host_.pose(guid,f,r))return false;p=f;q=r;return true;}
    void setPosition(uint64_t guid,const Fix3& p)override{host_.setPosition(guid,p);}
    // ---------------- bodies
    Body* ensureBody(uint64_t guid,std::string& why){
        if(auto* b=sim_.body(guid))return b;
        Fix3 p{};Q4 q{};if(!pose(guid,p,q)){why="object not found";return nullptr;}
        const auto* key=host_.definition(guid);if(!key){why="object has no actor definition (not a dynamics object in this port)";return nullptr;}
        const auto* shape=shapes_.find(*key);const auto* info=catalog_.actor(*key);
        Body b;b.guid=guid;b.cur=b.next=b.engine=p;b.engineValid=true;b.rotation=q;
        if(info){b.type=info->physicsType;b.water=info->water;}
        else Unimplemented::get().report("physics body",0,*key,"no PhysicsInformation record; Character assumed [I]");
        if(shape){b.boundCenter=shape->boundingCenter;b.boundRadius=shape->boundingRadius;for(const auto& s:shape->spheres)b.spheres.push_back({s.center,s.radius});}
        if(b.spheres.empty())Unimplemented::get().report("physics body",0,*key,"no StaticScheme spheres: the body has no collision");
        if(frictionSet_)b.friction=defaultFriction_;
        world_.ensureTerrain(fvec(p),64.0f);
        return &sim_.addBody(std::move(b));
    }
    // ---------------- responses
    void receiptFwe(uint64_t requesting,const std::optional<uint64_t>& requestGuid,int32_t result,bool receipt,bool conditional){
        // 0130b860 [D]: posted when the receipt flag is set, or the conditional flag and result != 0.
        if(!receipt && !(conditional && result!=0))return;
        px::P208_fwe f;f.ada=requesting;f.ckF=lastSensorGuid_;f.pt=requestGuid;f.cW=result;responses_.push_back(f.to());
    }
    // 013326c0 [G]: physics request receipt 0xce (Java 5376 cdg): ada requesting, ckF = manager +0x28 (the GUID of the
    // controller created by 013339b0), pt request GUID, cW result; posted for awP, or jse with a failure.
    void receiptCdg(const Record& r,int32_t result){
        if(!flagField(r,"awP") && !(flagField(r,"jse") && result!=0))return;
        px::P206_cdg c;c.ada=r.desc->headerCount==2?r.header[1]:r.header[0];c.ckF=lastControllerGuid_;c.pt=guidField(r,"GUID");c.cW=result;responses_.push_back(c.to());
        if(receiptLogged_<40){++receiptLogged_;logInfo("Physics","receipt 0xce for request "+std::to_string(r.id)+" to "+std::to_string(c.ada)+" engine "+std::to_string(lastControllerGuid_)+" request GUID "+std::to_string(c.pt.value_or(0))+" result "+std::to_string(result));}
    }
    void sensorResponses(){
        for(auto& [g,s]:sensors_){
            const auto* b=sim_.body(s.object);if(!b)continue;
            if(s.kind==physics_ids::physicsStateSensor){   // 013f6500 [D]
                px::P213_hyz h;h.ada=s.requesting;h.ckF=s.guid;h.pt=s.requestGuid;h.cW=0;
                bool ladder=false,nonLadder=false;std::set<int32_t> resources;
                for(const auto& c:b->contacts){if(c.otherType==type_bits::ladder)ladder=true;else nonLadder=true;if(c.otherResource>=0)resources.insert(c.otherResource);}
                if(sim_.ladderContact)ladder=sim_.ladderContact(*b);   // swim_dev platform: 0125e940 facing test [D]
                h.brP=ladder;                                    // LadderContact
                h.brO=nonLadder?b->hasContacts:ladder;           // Contact (0125eb70 ? +0x56 : LadderContact)
                if(sim_.adminFlying(*b))h.brO=true;               // DF64 admin fly: Java never starts a fall (no local fall state / damage)
                h.brU=std::vector<int32_t>(resources.begin(),resources.end());   // ContactResourceTypes (0125f6e0) [I: type id as resource]
                h.iGy=b->waterDistance;h.iGz=b->originWaterDistance;h.brQ=b->rest;h.brR=b->stable;h.brT=b->waterResource;h.brS=b->waterState;
                responses_.push_back(h.to());
            }else if(s.kind==physics_ids::movementSensor){  // 013f62b0 [D]
                if(b->stable)++s.stableRun;else s.stableRun=0;
                px::P581_bcq m;m.ada=s.requesting;m.ckF=s.guid;m.pt=s.requestGuid;m.cW=0;m.vT=b->stable;
                m.vS=sim_.stepNumber()-sim_.stepBase()+s.offset;
                px::P634_eog pos;pos.x=b->cur[0];pos.y=b->cur[1];pos.fur=b->cur[2];m.apG=pos.to();
                m.Rotation=Quat{b->rotation[3],b->rotation[0],b->rotation[1],b->rotation[2]};
                responses_.push_back(m.to());
            }
        }
    }
    // ---------------- 0x17e (013339b0 [G], field mapping by the kzf wire conditions)
    int32_t walkRequest(const Record& r){
        const auto k=px::P382_kzf::from(r);const uint32_t mask=static_cast<uint32_t>(k.kQO);
        if(mask&1){
            const uint64_t guid=k.V?host_.newGuid(k.bT):k.bT;
            auto c=std::make_shared<WalkController>();c->guid=guid;c->requesting=k.ada;c->requestGuid=k.GUID.value_or(0);
            c->dt=static_cast<float>(sim_.settings().step);c->active=false;walk_[guid]=c;lastControllerGuid_=guid;return 0;
        }
        const auto it=walk_.find(k.bT);
        if(it==walk_.end())return k.jse?-5:-1;   // (+0x10 == 0)*4 - 5
        auto& c=*it->second;
        if(mask&2){
            if(c.attached)if(auto* b=sim_.body(c.objectGuid))if(b->controller.get()==&c)b->controller.reset();
            walk_.erase(it);return 0;
        }
        if(mask&4)c.active=k.Active;
        if(mask&0x20)c.jumpHeight=k.elO;
        if(mask&0x40)c.fallSteeringAcceleration=k.elP;
        if(mask&0x80)c.fallSteeringMaxVelocity=k.elQ;
        if(mask&0x100)c.pitchSpeedStartAttenuateAngle=k.elR;
        if(mask&0x200)c.pitchSpeedEndAttenuation=k.elS;
        if(mask&0x400)c.loosingControlVelocityFactor=k.elT;
        if(mask&0x800)c.timeFromZeroToMaxSpeed=k.elU;
        if(mask&0x1000)c.timeFromMaxToZeroSpeed=k.elV;
        if(mask&0x2000){c.canDoubleJump=k.kQR;jumpLog(std::string("Java set CanDoubleJump=")+(k.kQR?"1":"0")+" (0x2000) on controller "+std::to_string(k.bT)+bodyState(c));}
        if(mask&0x8000)c.sidestepSpeed=k.kQS;
        if(mask&0x10000)c.sidestepAngle=k.kQT;
        const bool dirBit=(mask&8)!=0,jumpBit=(mask&0x10)!=0,sideBit=(mask&0x4000)!=0;
        if(dirBit){c.moving=true;c.pushDir=v3(k.kQP);}
        if(jumpBit){c.jump=k.amE;if(k.amE)jumpLog("Java jump pulse (0x10) on controller "+std::to_string(k.bT)+bodyState(c));}
        if(sideBit){c.moving=true;c.pushDir=v3(k.kQP);c.sidestep=k.kQQ;}
        if(!dirBit && !jumpBit && !sideBit)return 0;
        if(c.attached)if(auto* b=sim_.body(c.objectGuid))Simulation::wake(*b);   // 0133bd00(0)
        return 0;
    }
    // ---------------- 0x202 / 0x224: controller records only (simulation not implemented)
    int32_t otherController(const Record& r){
        uint32_t mask=0;uint64_t guid=0;bool assign=false,jse=false;
        if(r.id==physics_ids::swimController){const auto k=px::P514_kf::from(r);mask=static_cast<uint32_t>(k.pV);guid=k.bT;assign=k.V;jse=k.jse;}
        else{const auto k=px::P548_kel::from(r);mask=static_cast<uint32_t>(k.knm);guid=k.bT;assign=k.V;jse=k.jse;}
        if(mask&1){const uint64_t g=assign?host_.newGuid(guid):guid;OtherController o;o.kind=r.id;o.guid=g;other_[g]=o;lastControllerGuid_=g;return 0;}
        const auto it=other_.find(guid);if(it==other_.end())return jse?-5:-1;
        if(mask&2){other_.erase(it);return 0;}
        if(it->second.attached)Unimplemented::get().report("physics controller",r.id,r.name(),"swim/ladder controller simulation not implemented (fields accepted, no movement)");
        return 0;
    }
    // ---------------- 0x88 (01332c50 [G], field mapping by the igp wire conditions)
    int32_t modifyRequest(const Record& r){
        const auto m=px::P136_igp::from(r);const uint32_t mask=static_cast<uint32_t>(m.iQR);
        std::string why;Body* b=ensureBody(m.bT,why);
        if(modifyLogged_<40){++modifyLogged_;logInfo("Physics","modify 0x88 object "+std::to_string(m.bT)+" mask "+std::to_string(mask)+(b?"":" no body: "+why));}
        if(!b){
            Fix3 p{};Q4 q{};if(!pose(m.bT,p,q))return -5;
            Unimplemented::get().report("physics modify",r.id,r.name(),"SFPhysicsModifyObjectRequest: NOT A DYNAMICS OBJECT ("+why+")");return -1;
        }
        if(mask&4){   // force event (0136a980/0136a9d0/0136abf0 -> 0136ac40) [I: applied as one force at the next step]
            if(m.iQT || m.duV)Unimplemented::get().report("physics modify",r.id,"igp impulse variant","relative/position impulse variants (iQT/duV) applied as a plain force [I]");
            b->impulses.push_back({mul(v3(m.duQ),b->impulseScale),m.CapForceToXZPlane});Simulation::wake(*b);
        }
        if(mask&2){float v=m.iQS;if(0.1f<=v){if(25.0f<v)v=25.0f;}else v=0.1f;b->maxVelocity=v;}
        if(mask&1)b->collisionEnabled=m.fWp;
        if(mask&8)ext_.detachBody(b->guid);   // swim_dev: an attach replaces the controller of the body (dyn +0xdc)
        if((mask&8) && ext_.owns(m.iQX.value_or(0))){   // swim_dev: extension controller (012e85d0)
            for(auto& entry:streams_)if(entry.second.object==b->guid)detachStream(entry.second);
            if(b->controller){b->controller->attached=false;b->controller.reset();}
            ext_.attach(m.iQX.value_or(0),*b);Simulation::wake(*b);
        }else        if(mask&8){   // 012e85d0: attach controller
            const uint64_t cg=m.iQX.value_or(0);const auto w=walk_.find(cg);
            if(w!=walk_.end()){
                for(auto& entry:streams_)if(entry.second.object==b->guid)detachStream(entry.second);
                auto& c=*w->second;
                if(b->controller && b->controller.get()!=&c)b->controller->attached=false;
                b->controller=w->second;c.attached=true;c.active=true;c.objectGuid=b->guid;c.airSteps=0x2a;   // 012e8750 [D] sets controller +0x08 Active = 1 and +0x18 object GUID; 012d81d0: counter 42, position from the engine
                Fix3 p{};Q4 q{};if(pose(b->guid,p,q)){b->cur=b->next=p;b->rotation=q;}
                Simulation::wake(*b);
                lastWalkAttach_=cg;++walkAttachSerial_;
                logInfo("Physics","walk controller "+std::to_string(cg)+" attached to "+std::to_string(b->guid)+" spheres "+std::to_string(b->spheres.size()));
            }else if(auto stream=streams_.find(cg);stream!=streams_.end()){
                for(auto& entry:streams_)if(entry.second.object==b->guid)detachStream(entry.second);
                if(b->controller){b->controller->attached=false;b->controller.reset();}
                auto& c=stream->second;detachStream(c);c.object=b->guid;c.active=true;c.attached=true;
                b->streamControlled=true;b->vel={};c.buffer.seed(sim_.stepNumber(),b->cur,b->rotation);c.render.seed(b->cur);
                logInfo("AnimationStream","attached controller "+std::to_string(cg)+" object "+std::to_string(b->guid));
            }else{
                const auto o=other_.find(cg);if(o==other_.end())return -5;
                if(b->controller){b->controller->attached=false;b->controller.reset();}
                o->second.attached=true;o->second.object=b->guid;
                Unimplemented::get().report("physics controller",o->second.kind,"attach","swim/ladder controller attached: no simulation in this port");
            }
        }
        if(mask&0x10){   // 012e8df0: detach
            ext_.detachBody(b->guid);
            for(auto& entry:streams_)if(entry.second.object==b->guid)detachStream(entry.second);
            if(b->controller){b->controller->attached=false;b->controller.reset();}
            for(auto& [g,o]:other_)if(o.object==b->guid)o.attached=false;
        }
        if(mask&0x20){   // swim_dev platform: 012e9250 [D] -> response 0x387 ffs (0100e750 [D])
            bool driven=b->controller!=nullptr || ext_.driving(b->guid)!=nullptr;   // dynamics +0xdc != 0
            for(const auto& entry:streams_)if(entry.second.attached && entry.second.object==b->guid)driven=true;
            if(!driven)return -1;   // no controller: the handler returns -1 (0x40 / 0x80 not applied)
            // gbg: 1, or for a compound object (+0x84 active, boats/tanks) its 0x13 movement sensor +0x54 >= +0x50
            // (no compound objects in this port). ada/pt = request +8 / +0x18 [I field mapping], ckF 0, cW 0.
            px::P903_ffs f;f.ada=m.ada;f.ckF=0;f.pt=m.GUID;f.cW=0;f.gbg=true;responses_.push_back(f.to());
        }
        if(mask&0x40)b->forceFields=m.iQY;
        if(mask&0x80)b->waterState=m.brS;
        return 0;
    }
    // ---------------- sensors 0xa0 (0130e6c0) / 0x244 (0130ffc0) [G]
    int32_t sensorRequest(const Record& r){
        uint32_t mask=0;uint64_t requesting=0,object=0,sensorGuid=0;std::optional<uint64_t> requestGuid;bool assign=false,receipt=false,conditional=false;int32_t value=0;
        if(r.id==physics_ids::physicsStateSensor){const auto d=px::P160_diu::from(r);mask=static_cast<uint32_t>(d.ess);value=d.est;requesting=d.ada;object=d.dzd.value_or(0);
            sensorGuid=d.ab.value_or(0);requestGuid=d.GUID;assign=d.V;receipt=d.awP;conditional=d.jse;}
        else{const auto d=px::P580_ijh::from(r);mask=static_cast<uint32_t>(d.iTW);value=d.aJg;requesting=d.ada;object=d.dzd.value_or(0);
            sensorGuid=d.ab.value_or(0);requestGuid=d.GUID;assign=d.V;receipt=d.awP;conditional=d.jse;}
        int32_t result=0;
        if(mask&1){
            std::string why;if(!ensureBody(object,why)){result=-1;Unimplemented::get().report("physics sensor",r.id,r.name(),"Could not find object ("+why+")");}
            else{Sensor s;s.kind=r.id;s.guid=assign?host_.newGuid(sensorGuid?sensorGuid:object):sensorGuid;s.object=object;s.requesting=requesting;s.requestGuid=requestGuid.value_or(0);
                if(r.id==physics_ids::physicsStateSensor)s.value=value;else s.offset=value;   // +0x48 / +0x50
                if(auto* b=sim_.body(object))b->waterState=r.id==physics_ids::physicsStateSensor?0:b->waterState;   // 0130e6c0 resets +0x60
                sensors_[s.guid]=s;lastSensorGuid_=s.guid;}
        }else{
            const auto it=sensors_.find(sensorGuid);
            if(it==sensors_.end() || it->second.kind!=r.id)result=it==sensors_.end()?-5:-1;
            else if(mask&2)sensors_.erase(it);
            else if(r.id==physics_ids::movementSensor){auto& s=it->second;if((mask&4) && s.counter)--s.counter;if(mask&8)++s.counter;if(mask&0x10)s.counter=0;}
        }
        receiptFwe(requesting,requestGuid,result,receipt,conditional);
        return result;
    }
public:
    NativePhysics(PhysicsHost& host,WorldCollision& world,const WorldCollisionCatalog& catalog,const ActorCollisionShapes& shapes)
        :host_(host),world_(world),catalog_(catalog),shapes_(shapes),sim_(world.scene(),*this){
        world_.simulation(&sim_);
        sim_.stepEnd=[this]{sensorResponses();};
        sim_.jumpTrace=[this](const char* what,const WalkController& c,const Body& b){
            jumpLog(std::string(what)+" | body "+std::to_string(c.objectGuid)+" vel.y "+std::to_string(b.vel[1])+" contacts "+std::to_string(b.contacts.size())
                +" canDoubleJump "+(c.canDoubleJump?"1":"0")+" used "+(c.doubleJumped?"1":"0")+" jumpHeight "+std::to_string(c.jumpHeight));
        };
        sim_.doubleJump=[this](Body& b){   // 012d7c60 [D]: response 0x62f
            if(!b.controller)return;const auto& c=*b.controller;
            px::P1583_emp e;e.ada=c.requesting;e.fsc=true;e.ckF=c.objectGuid;e.pt=c.requestGuid;e.cW=0;responses_.push_back(e.to());
        };
    }
    ~NativePhysics()override{world_.simulation(nullptr);}
    bool visualAttach(uint64_t g,bool attach,bool collision)override{return visualAttachments_.change(sim_,walk_,ext_.controllers(),g,attach,collision);}
    void visualFollow(uint64_t g,const ActorPlacement& p)override{visualAttachments_.follow(sim_,g,p);}

    int32_t request(const Record& r)override{
        int32_t result=0;
        if(r.id==physics_ids::physicsStateSensor || r.id==physics_ids::movementSensor)lastSensorGuid_=~0ull;   // 0130b960 resets +0x28
        else lastControllerGuid_=~0ull;                                                                            // 013327c0 resets +0x28
        if(ext_.handles(r.id)){   // swim_dev modules; receipt 0xce (013326c0) unless the module posts its own (sensors 0xd0)
            bool own=false;uint64_t created=lastControllerGuid_;result=ext_.request(r,created,own);
            lastControllerGuid_=created;if(!own)receiptCdg(r,result);return result;
        }        switch(r.id){
        case physics_ids::walkController:result=walkRequest(r);if(walkLogged_<30){++walkLogged_;logInfo("Physics","walk controller request mask "+std::to_string(getInt(r,static_cast<size_t>(std::max(0,r.fieldIndex("kQO")))))+" result "+std::to_string(result));}receiptCdg(r,result);return result;
        case physics_ids::swimController:case physics_ids::ladderController:result=otherController(r);receiptCdg(r,result);return result;
        case 0x236:case 0x382:result=streamRequest(r);receiptCdg(r,result);return result;
        case physics_ids::modifyObject:result=modifyRequest(r);receiptCdg(r,result);return result;
        case physics_ids::physicsStateSensor:case physics_ids::movementSensor:return sensorRequest(r);
        default:
            Unimplemented::get().report("physics request",r.id,r.name(),physics_ids::isOtherPhysicsRequest(r.id)?"SFPhysicsRequestManager handler not implemented":"not a physics request");
            receiptCdg(r,-1);return -1;
        }
    }
    void environment(const std::optional<std::array<float,3>>& gravity,const std::optional<float>& friction)override{
        // [I] the reader of SFGlobalPhysicsEnvironment (+0x18 gravity, +0x24 friction) inside the simulation is not traced.
        if(gravity)sim_.settings().gravity=*gravity;
        if(friction){defaultFriction_=*friction;frictionSet_=true;for(auto& [g,b]:sim_.bodies())b.friction=*friction;}
    }
    void adminMove(const AdminMove& a)override{
        auto& s=sim_.admin;s.body=a.body;s.speed=a.speed;s.fly=a.fly;s.up=a.up;s.down=a.down;s.pitchSin=a.pitchSin;}
    void step(double totalTime,double frameTime)override{
        for(const auto& [g,b]:sim_.bodies())world_.ensureTerrain(fvec(b.cur),64.0f);
        // [modern ocean 2026-10-28] cross-client probe: every 10 s of the wave clock the formula's height at a fixed column is
        // logged for the 10 s-aligned wave time, so two clients (and the server) can be compared line for line.
        if(ocean::modern()){const double t=ocean::waveTimeNow();const long long t10=static_cast<long long>(t/10.0)*10;
            if(t10!=oceanProbe_){oceanProbe_=t10;if(const auto ws=ocean::waves()){const auto ph=ocean::phasesAt(*ws,static_cast<double>(t10));
                logInfo("Physics","ocean probe t="+std::to_string(t10)+" seed="+std::to_string(ws->seed)+" scale="+std::to_string(ws->scale)+" h(5000,5000)="+std::to_string(ocean::heightAt(*ws,ph,5000.f,5000.f))+" h(10000,8500)="+std::to_string(ocean::heightAt(*ws,ph,10000.f,8500.f)));}}}
        const auto streamStep=static_cast<int32_t>(totalTime/sim_.settings().step);
        for(auto& entry:streams_){auto& c=entry.second;if(!c.active||!c.attached||c.buffer.empty())continue;
            const auto key=c.buffer.at(streamStep);host_.setPose(c.object,key.position,key.rotation);
            if(auto* b=sim_.body(c.object)){b->cur=b->next=key.position;b->rotation=key.rotation;b->stable=key.stopped;b->rest=key.stopped;}
        }
        // [modern ocean round 4] ABOARD: a character attached to a hull (the captain at the helm, a passenger relation) is not
        // simulated (its body used to walk / fall off the deck into the sea and swim while it was drawn at the helm): it is
        // marked streamControlled so stepOnce skips it, its pose follows the engine (the Java relation), and its render pose
        // is the HULL's interpolated render pose plus the engine offset, so it rides the drawn hull without the one-step lag.
        for(auto& [g,b]:sim_.bodies()){
            bool realStream=false;for(const auto& [sg,c]:streams_)if(c.attached&&c.object==g){realStream=true;break;}
            if(realStream)continue;
            const bool aboard=ext_.aboardShip(g);
            if(aboard){if(aboard_.insert(g).second)logInfo("Physics","aboard: body "+std::to_string(g)+" frozen on its hull");b.streamControlled=true;Fix3 ep{};Q4 er{};if(host_.pose(g,ep,er)){b.cur=b.next=ep;b.rotation=er;}b.vel={};b.nextVel={};b.force={};}
            else if(aboard_.erase(g)){b.streamControlled=false;aboardLocal_.erase(g);logInfo("Physics","aboard: body "+std::to_string(g)+" released");}
        }
        sim_.run(totalTime);
        ext_.frame(totalTime);
        for(auto& entry:streams_){auto& c=entry.second;if(!c.active||!c.attached||c.buffer.empty())continue;
            // 012d5495..012d54be: disabled render or a future-only stream
            // leaves the last render pose intact; publication above is separate.
            if(!c.apJ||!c.buffer.renderReady(streamStep))continue;
            const auto key=c.render.sample(c.buffer,streamStep,static_cast<float>(sim_.interpolation()),static_cast<float>(frameTime),c.step,c.teleport);
            host_.renderPose(c.object,std::make_optional(std::make_pair(key.position,key.rotation)));streamDrawn_[c.object]=key.position;
        }
        publishBodyRenderPoses();
        oceanCarry();                   // [modern ocean round 7] deck walkers ride the sailing frame (engine poses)
        oceanPresentation(frameTime);   // [modern ocean round 7] the wave visual of every hull + everyone aboard (drawn poses only)
        // Test-phase trace (1 Hz): bodies with an attached walk controller.
        if(totalTime>=nextTrace_){nextTrace_=totalTime+1.0;
            for(const auto& [g,b]:sim_.bodies()){if(!b.controller)continue;const auto p=fvec(b.cur);const auto& c=*b.controller;
                logInfo("Physics","trace body "+std::to_string(g)+" pos "+std::to_string(p[0])+" "+std::to_string(p[1])+" "+std::to_string(p[2])+" vel "+std::to_string(b.vel[0])+" "+std::to_string(b.vel[1])+" "+std::to_string(b.vel[2])
                    +" stable "+(b.stable?"1":"0")+" rest "+(b.rest?"1":"0")+" contacts "+std::to_string(b.contacts.size())+" spheres "+std::to_string(b.spheres.size())+" active "+(c.active?"1":"0")+" moving "+(c.moving?"1":"0")
                    +" push "+std::to_string(c.pushDir[0])+" "+std::to_string(c.pushDir[1])+" "+std::to_string(c.pushDir[2])+" jump "+(c.jump?"1":"0"));}}
    }
    double nextTrace_=0;long long oceanProbe_=-1;
    // DF64 Double Jump diagnostics (2026-10-28): "DoubleJump" lines, at most 30 per 10 s, 3000 per run.
    std::chrono::steady_clock::time_point jumpWindow_{};int jumpInWindow_=0,jumpSuppressed_=0,jumpTotal_=0;
    void jumpLog(const std::string& s){
        const auto now=std::chrono::steady_clock::now();
        if(now-jumpWindow_>std::chrono::seconds(10)){
            if(jumpSuppressed_>0)logInfo("DoubleJump","("+std::to_string(jumpSuppressed_)+" lines suppressed)");
            jumpWindow_=now;jumpInWindow_=0;jumpSuppressed_=0;
        }
        if(jumpTotal_>=3000)return;
        if(jumpInWindow_>=30){++jumpSuppressed_;return;}
        ++jumpInWindow_;++jumpTotal_;logInfo("DoubleJump",s);
    }
    std::string bodyState(const WalkController& c){
        if(!c.attached)return " (not attached)";
        const auto* b=sim_.body(c.objectGuid);if(!b)return " (no body)";
        return " body "+std::to_string(c.objectGuid)+" contacts "+std::to_string(b->contacts.size())+" vel.y "+std::to_string(b->vel[1])
            +" canDoubleJump "+(c.canDoubleJump?"1":"0")+" used "+(c.doubleJumped?"1":"0");
    }
    // 0133c740 [D] first loop: every stepped (non-stream) body is drawn at lerp(pre-step, current, alpha). The port keeps
    // that render position out of the engine object (camera + actor drawing read it through the host), so sensors,
    // network, collision and spawn placement keep the physical position. A body moved by Java since its last step
    // (engine pose != simulated) is drawn at the physical pose, so teleports never lerp.
    std::set<uint64_t> bodyRenderPublished_;
    // ---------------------------------------------------------------------------------------------------------------------------
    // [modern ocean round 7] SAILING FRAME / WAVE VISUAL (ocean_state.hpp). A hull is every body with a boat / ship definition or an
    // attached boat controller: piloted here, streamed from the server (other players' / unmanned) or idle. Its ENGINE pose is the
    // flat sailing frame (the boat controller moves it on flat water; the stream brings the server's flat pose; Java, the server
    // and the sensors only ever see this). Everyone standing on its deck is CARRIED by the sailing frame (oceanCarry: the original
    // platform carry law applied to every hull, right after the engine pose changed, so a rider's own walking keeps its render
    // interpolation). The WAVE VISUAL (oceanPresentation) is a rigid transform per hull - heave + pitch + roll from the formula over
    // the footprint, lightly smoothed - published as a DRAWN pose for the hull and for everyone aboard (PhysicsHost::wavePose ->
    // GameWorld::renderPose): the hull, deck walkers (their drawn offset to the drawn flat hull is rotated and lifted with it) and the
    // relation-attached captain (a fixed hull-local offset captured when he froze: the camera rides the drawn hull without a lag).
    // Attached non-body objects (cannons, flags) follow through the visual attachment chain, which composes from the parent's drawn
    // pose. Nothing here touches objectPose / the stream / the server; a normal server runs none of it.
    struct HullTrack {Fix3 last{};Q4 lastRot{0,0,0,1};bool valid=false;Fix3 prev{};Q4 prevRot{0,0,0,1};ocean::HullWave wave;bool waveValid=false;double trace=-1;ocean::HullDims dims;bool dimsValid=false;};
    std::map<uint64_t,HullTrack> hulls_;
    bool lastMeAboard_=false;
    std::map<uint64_t,V3> aboardLocal_;   // attached (frozen) riders: hull-local offset of the engine pose when frozen
    std::set<uint64_t> wavePublished_;
    std::map<uint64_t,Fix3> streamDrawn_;   // this frame's stream render position per streamed object (other players on a deck are drawn from it)
    bool isHull(uint64_t g){for(const auto& [cg,e]:ext_.entriesView())if(e.kind==0x204&&e.attached&&e.object==g)return true;return isShipObject(g)&&host_.attachedParent(g)==0;}   // a ship's attached parts (masts, ladders, cannons: ship-named too) are not hulls
    ocean::HullDims dimsOf(uint64_t g,const Body& h){auto& t=hulls_[g];if(!t.dimsValid){t.dimsValid=true;if(const auto box=host_.localBounds(g))t.dims=ocean::hullDims(*box,h.boundRadius);else t.dims=ocean::hullDims(h.boundRadius);}return t.dims;}
    static bool riderType(const Body& b){return b.type==type_bits::character||b.type==type_bits::mount;}
    // A deck walker of hull `h` (engine frame): a character / mount body that is not attached, not streamed, inside the footprint.
    bool deckWalker(uint64_t hg,const Body& h,uint64_t rg,const Body& rb,bool allowStreamed=false){
        if(rg==hg||(rb.streamControlled&&!allowStreamed)||aboard_.count(rg)||!riderType(rb)||isShipObject(rg))return false;
        const V3 hp=fvec(h.cur),p=fvec(rb.cur);return ocean::onDeck(hp[0],hp[1],hp[2],yawOf(h.rotation),dimsOf(hg,h),p[0],p[1],p[2]);
    }
    void oceanCarry(){
        // [pirate ships 2026-10-28] the deck carry runs on NORMAL servers too: a player standing on a hull that is moved by the
        // server stream (a server-piloted pirate ship, another player's ship) was passed through - the original platform carry of
        // the port only carries riders with a DYNAMIC contact on the platform, which a hull deck never gives. Only the carry: the
        // wave presentation (oceanPresentation) stays modern-only, so a normal server draws exactly what it drew before.
        for(auto it=hulls_.begin();it!=hulls_.end();)if(!sim_.body(it->first))it=hulls_.erase(it);else ++it;
        for(auto& [hg,h]:sim_.bodies()){
            if(!isHull(hg))continue;const auto dims=dimsOf(hg,h);auto& t=hulls_[hg];
            if(!t.valid){t.last=t.prev=h.cur;t.lastRot=t.prevRot=h.rotation;t.valid=true;continue;}
            if(t.last==h.cur&&t.lastRot==h.rotation)continue;
            const Fix3 from=t.last;const Q4 fromRot=t.lastRot;t.prev=from;t.prevRot=fromRot;t.last=h.cur;t.lastRot=h.rotation;
            for(auto& [rg,rb]:sim_.bodies()){
                if(!rb.collisionEnabled)continue;
                // on deck BEFORE the move (the hull's previous engine pose): the footprint test at the old pose
                const V3 hp=fvec(from),p=fvec(rb.cur);
                if(rg==hg||rb.streamControlled||aboard_.count(rg)||!riderType(rb)||isShipObject(rg)||!ocean::onDeck(hp[0],hp[1],hp[2],yawOf(fromRot),dims,p[0],p[1],p[2]))continue;
                const Fix3 target=physext::platform::carryTarget(from,fromRot,h.cur,h.rotation,rb.cur);
                if(target==rb.cur)continue;
                rb.cur=rb.next=target;rb.engine=target;rb.engineValid=true;   // renderPrev untouched: the rider's render lerp keeps his own walking smooth (the hull's drawn pose lerps the same step)
                host_.setPose(rg,target,rb.rotation);Simulation::wake(rb);
            }
        }
    }
    void oceanPresentation(double frameTime){
        if(!ocean::modern()){for(const auto g:wavePublished_)host_.wavePose(g,std::nullopt);wavePublished_.clear();streamDrawn_.clear();ocean::setAboard(false);return;}
        std::set<uint64_t> now;int riders=0;const uint64_t me=ocean::localBody();bool meRiding=false;const float alpha=static_cast<float>(sim_.interpolation());
        const float k=frameTime>0?1.f-std::exp(static_cast<float>(-frameTime/0.25)):1.f;   // light first-order follow (chop / probe direction changes), 0.25 s
        for(const auto& [hg,h]:sim_.bodies()){
            const auto t=hulls_.find(hg);if(t==hulls_.end()||!t->second.valid)continue;auto& tr=t->second;
            // the DRAWN flat pose: the engine pose interpolated over the last change (= the body render lerp of a stepped hull; a streamed
            // hull's engine pose moves once per stream step, in the same cadence)
            const Fix3 flatPos=tr.prev==tr.last?tr.last:fixLerp(tr.prev,tr.last,alpha);
            const Q4 flatRot=tr.prevRot==tr.lastRot?tr.lastRot:boatdev::qslerp(boatdev::qnormalize(tr.prevRot),boatdev::qnormalize(tr.lastRot),alpha);
            const V3 fp=fvec(flatPos);const float yaw=yawOf(flatRot);const auto dims=dimsOf(hg,h);
            ocean::HullWave w;if(!ocean::hullWaveNow(fp[0],fp[2],yaw,dims,w))continue;
            if(!tr.waveValid){tr.wave=w;tr.waveValid=true;}else{tr.wave.heave+=(w.heave-tr.wave.heave)*k;tr.wave.pitch+=(w.pitch-tr.wave.pitch)*k;tr.wave.roll+=(w.roll-tr.wave.roll)*k;}
            const Q4 waveRot=swimdev::qypr(yaw,tr.wave.pitch,tr.wave.roll);const Fix3 wavePos=fadd(flatPos,fixOffset(V3{0,tr.wave.heave,0}));
            PhysicsHost::WavePose hp;hp.position=wavePos;hp.rotation=waveRot;hp.rotate=true;hp.hull=true;hp.flatPosition=flatPos;hp.flatRotation=flatRot;hp.halfL=dims.halfL;hp.halfB=dims.halfB;hp.cx=dims.cx;hp.cz=dims.cz;host_.wavePose(hg,hp);now.insert(hg);
            // the rigid transform of the hull: flat drawn frame -> wave drawn frame
            const Q4 conjFlat{-flatRot[0],-flatRot[1],-flatRot[2],flatRot[3]};
            const auto onWave=[&](const V3& relWorld){return fadd(wavePos,fixOffset(rotate(waveRot,rotate(conjFlat,relWorld))));};
            const auto onWaveLocal=[&](const V3& local){return fadd(wavePos,fixOffset(rotate(waveRot,local)));};
            int hullRiders=0;
            for(const auto& [rg,rb]:sim_.bodies()){
                if(rg==hg||!riderType(rb)||now.count(rg)||isShipObject(rg))continue;   // one hull per rider per frame; a ship's parts follow the attachment chain
                PhysicsHost::WavePose rp;rp.rotation=rb.rotation;rp.rotate=false;
                if(aboard_.count(rg)){
                    if(host_.attachedParent(rg)!=hg)continue;
                    // a frozen (attached) rider: his hull-local offset, captured from the engine poses when first seen and re-captured
                    // only when the relation moved him more than 0.5 m (the Java relation places him, 0x7b-paced; this stays rigid)
                    const Q4 conjEng{-h.rotation[0],-h.rotation[1],-h.rotation[2],h.rotation[3]};const V3 local=rotate(conjEng,fvec(fsub(rb.cur,h.cur)));
                    auto al=aboardLocal_.find(rg);if(al==aboardLocal_.end())al=aboardLocal_.emplace(rg,local).first;else if(length(sub(local,al->second))>0.5f)al->second=local;
                    rp.position=onWaveLocal(al->second);
                }else{
                    if(!deckWalker(hg,h,rg,rb,true))continue;
                    Fix3 rr=rb.renderPrevValid&&!rb.streamControlled?fixLerp(rb.renderPrev,rb.cur,alpha):rb.cur;   // the rider's own render lerp (walking)
                    if(rb.streamControlled){const auto sd=streamDrawn_.find(rg);if(sd!=streamDrawn_.end())rr=sd->second;}   // another player's character: his stream render pose
                    rp.position=onWave(fvec(fsub(rr,flatPos)));
                }
                host_.wavePose(rg,rp);now.insert(rg);++riders;++hullRiders;if(rg==me)meRiding=true;
            }
            if(tr.trace<0||ext_.stepTime()-tr.trace>=2.0){tr.trace=ext_.stepTime();
                logInfo("Ocean","hull "+std::to_string(hg)+" flat y "+std::to_string(fp[1])+" heave "+std::to_string(tr.wave.heave)+" pitch "+std::to_string(tr.wave.pitch*57.2958f)+" roll "+std::to_string(tr.wave.roll*57.2958f)+" deg footprint "+std::to_string(2*dims.halfL)+"x"+std::to_string(2*dims.halfB)+" m centre "+std::to_string(dims.cx)+","+std::to_string(dims.cz)+" riders "+std::to_string(hullRiders)+(h.streamControlled?" streamed":" local"));}
        }
        for(const auto g:wavePublished_)if(!now.count(g))host_.wavePose(g,std::nullopt);
        wavePublished_=std::move(now);streamDrawn_.clear();
        // [storm swells / underwater fix 2026-10-28] "aboard" is the LOCAL character (or his mount) on a deck / at a helm: it used to be
        // "anybody on any deck" (riders > 0, any attached body), so a crew on a nearby (pirate) ship kept the local swimmer's camera out
        // of the water (sensor clamp, mirror cameraUnderwater bit, Unity oceanFlags bit1) - no underwater look, no dive breath bar.
        const bool meAboard=me?(meRiding||aboard_.count(me)>0||ocean::helmActive()):(riders>0||!aboard_.empty()||ocean::helmActive());
        if(meAboard!=lastMeAboard_){lastMeAboard_=meAboard;logInfo("Ocean",std::string("local character ")+(meAboard?"ABOARD":"not aboard")+" (body "+std::to_string(me)+", riders "+std::to_string(riders)+", attached "+std::to_string(aboard_.size())+")");}
        ocean::setAboard(meAboard);
    }
    void publishBodyRenderPoses(){
        for(const auto& [g,b]:sim_.bodies()){
            std::array<int32_t,3> f{};std::array<float,4> r{};
            const bool interpolate=!b.streamControlled&&b.collisionEnabled&&b.renderPrevValid&&host_.pose(g,f,r)&&f==b.cur;
            if(interpolate){host_.bodyRenderPose(g,sim_.renderPosition(b));bodyRenderPublished_.insert(g);}
            else if(bodyRenderPublished_.erase(g))host_.bodyRenderPose(g,std::nullopt);
        }
        for(auto it=bodyRenderPublished_.begin();it!=bodyRenderPublished_.end();){if(!sim_.body(*it)){host_.bodyRenderPose(*it,std::nullopt);it=bodyRenderPublished_.erase(it);}else ++it;}
    }
    std::optional<std::array<int32_t,3>> fixedPosition(uint64_t guid)const override{const auto* b=sim_.body(guid);if(!b)return std::nullopt;return b->cur;}
    uint64_t controlledBody(uint64_t& serial)const override{
        serial=walkAttachSerial_;const auto it=walk_.find(lastWalkAttach_);if(it==walk_.end()||!it->second->attached)return 0;
        const auto* b=sim_.body(it->second->objectGuid);return b&&b->controller==it->second?b->guid:0;
    }
    int32_t waterState(uint64_t guid)const override{const auto* b=sim_.body(guid);return b?b->waterState:-1;}
    std::optional<CameraMotion> cameraMotion(uint64_t guid)const override{
        const auto* b=sim_.body(guid);if(!b)return std::nullopt;
        CameraMotion out;out.physicsStep=static_cast<uint64_t>(sim_.stepNumber());out.velocity=b->vel;
        // 0125f520 selects the contact most aligned with the original world-up.
        for(const auto& c:b->contacts)if(!out.supportNormal||c.normal[1]>(*out.supportNormal)[1])out.supportNormal=c.normal;
        return out;
    }
    void reset(uint64_t guid,const std::array<int32_t,3>& fixed,const std::array<float,4>& rotation)override{sim_.reset(guid,fixed,rotation);if(bodyRenderPublished_.erase(guid))host_.bodyRenderPose(guid,std::nullopt);for(auto& entry:streams_)if(entry.second.object==guid){entry.second.buffer.seed(sim_.stepNumber(),fixed,rotation);entry.second.render.seed(fixed);host_.renderPose(guid,std::nullopt);}}
    void unlink(uint64_t guid,bool removed)override{
        for(auto& entry:streams_)if(entry.second.object==guid)detachStream(entry.second);
        visualAttachments_.erase(guid);
        if(auto* b=sim_.body(guid))if(b->controller){b->controller->attached=false;b->controller.reset();}
        for(auto& [g,o]:other_)if(o.object==guid)o.attached=false;
        ext_.bodyRemoved(guid);
        sim_.removeBody(guid);hulls_.erase(guid);aboardLocal_.erase(guid);if(wavePublished_.erase(guid))host_.wavePose(guid,std::nullopt);
        if(bodyRenderPublished_.erase(guid))host_.bodyRenderPose(guid,std::nullopt);
        if(removed)for(auto it=sensors_.begin();it!=sensors_.end();){if(it->second.object==guid)it=sensors_.erase(it);else ++it;}
    }
    std::vector<RecordPtr> takeResponses()override{auto out=std::move(responses_);responses_.clear();return out;}
};
}
std::unique_ptr<PhysicsWorld> makeNativePhysics(PhysicsHost& host,WorldCollision& world,const WorldCollisionCatalog& catalog,const ActorCollisionShapes& shapes){
    return std::make_unique<NativePhysics>(host,world,catalog,shapes);
}
}
