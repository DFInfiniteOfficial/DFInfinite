#include "middleware/mw_physics.hpp"
#include "world_collision.hpp"
#include "proxy_structs.gen.hpp"
#include "distance_timer.hpp"
#include "middleware/game_clock.hpp"
#include "middleware/ocean_state.hpp"
#include "swim_physics.hpp"
#include "attachment_physics.hpp"
#include "physics_ext.hpp"
#include "middleware/assembled_collision.hpp"
#include <map>
#include <cmath>
#include <iostream>
using namespace df64;using namespace df64::mw;
namespace {
void text(Bytes& b,const std::string& s){append32(b,static_cast<uint32_t>(s.size()));b.insert(b.end(),s.begin(),s.end());}
Bytes catalogBytes(){Bytes b;for(uint32_t x:{0x43574644u,2u,0u,3u})append32(b,x);text(b,"fixture");append32(b,phys::type_bits::character);append32(b,999);for(float f:{2.f,1.f,0.f,1.5f})appendFloat(b,f);
    text(b,"boat");append32(b,phys::type_bits::largeBoat);append32(b,998);for(float f:{2.f,1.f,0.f,1.5f})appendFloat(b,f);
    text(b,"raft_boat");append32(b,phys::type_bits::character);append32(b,997);for(float f:{2.f,1.f,0.f,1.5f})appendFloat(b,f);append32(b,0);return b;}   // "boat": catalogued hull; "raft_boat": a character-typed hull as the warships / rafts (round 7)
Bytes shapeBytes(){Bytes b;for(uint32_t x:{0x4c434644u,1u,3u})append32(b,x);text(b,"fixture");for(float f:{0.f,.5f,0.f,1.f})appendFloat(b,f);append32(b,2);append32(b,1);for(float f:{0.f,.5f,0.f,.5f})appendFloat(b,f);
    text(b,"boat");for(float f:{0.f,0.f,0.f,8.f})appendFloat(b,f);append32(b,2);append32(b,1);for(float f:{0.f,0.f,0.f,2.f})appendFloat(b,f);
    text(b,"raft_boat");for(float f:{0.f,0.f,0.f,40.f})appendFloat(b,f);append32(b,2);append32(b,1);for(float f:{0.f,0.f,0.f,2.f})appendFloat(b,f);return b;}
class Host final:public PhysicsHost,public phys::EngineLink {
public:
    phys::Fix3 position=phys::fixOf({0,-2,0});phys::Q4 rotation{0,0,0,1};std::string key="fixture";int writes=0;
    int renderWrites=0;
    phys::Fix3 lastRender{};
    int bodyRenders=0,bodyRenderClears=0;std::optional<phys::Fix3> bodyRender;
    void bodyRenderPose(uint64_t guid,const std::optional<std::array<int32_t,3>>& pose)override{if(guid!=100)return;bodyRender=pose;if(pose)++bodyRenders;else ++bodyRenderClears;}
    void renderPose(uint64_t guid,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>& pose)override{if(guid==100&&pose){++renderWrites;lastRender=pose->first;}}
    bool pose(uint64_t guid,phys::Fix3& p,phys::Q4& q)const override{if(guid!=100)return false;p=position;q=rotation;return true;}
    void setPosition(uint64_t guid,const phys::Fix3& p)override{if(guid==100){position=p;++writes;}}
    const std::string* definition(uint64_t guid)const override{return guid==100?&key:nullptr;}
    uint64_t newGuid(uint64_t hint)override{return hint+1000;}
};
}
int run(){
    int checks=0;auto check=[&](bool value,const char* message){++checks;if(!value)throw std::runtime_error(message);};
    WorldCollisionCatalog catalog(catalogBytes());ActorCollisionShapes shapes(shapeBytes());WorldCollision world(dataRoot(),catalog);Host host;
    {   // [ships 2026-11-01] the hull definitions arrive as the original resource spelling "xml/prop//all//boats_playercontrolled//..."
        Bytes b;for(uint32_t x:{0x43574644u,2u,0u,1u})append32(b,x);text(b,"xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_medium_warship_01.xml");
        append32(b,phys::type_bits::largeBoat);append32(b,102085);for(float f:{45.95f,-45.95f,-61.27f,0.f})appendFloat(b,f);append32(b,0);
        WorldCollisionCatalog hulls(b);
        const auto* w=hulls.actor("xml/prop//all//boats_playercontrolled//all_boat_playercontrolled_medium_warship_01.xml");
        check(w&&w->physicsType==phys::type_bits::largeBoat&&w->water.floating==0.f,"catalog: the doubled-slash warship definition finds its PhysicsInformation record (LargeBoat, Floating 0)");
        check(hulls.actor("xml\\prop\\all\\boats_playercontrolled\\ALL_BOAT_PLAYERCONTROLLED_MEDIUM_WARSHIP_01.xml")!=nullptr,"catalog: backslash / upper-case spellings fold too");
        check(hulls.actor("xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_warship_01.xml")==nullptr,"catalog: an unknown hull still has no record");
    }
    auto mesh=std::make_shared<phys::TriangleMesh>();mesh->vertices={{{-100,0,-100}},{{-100,0,100}},{{100,0,100}},{{100,0,-100}}};mesh->indices={0,1,2,0,2,3};mesh->tree.nodes.push_back({{-100,0,-100,100,0,100},0,2});mesh->tree.items={0,3};
    auto waterShape=std::make_shared<phys::Shape>();waterShape->kind=phys::scheme_kind::aabbOwn;waterShape->mesh=mesh;
    phys::StaticObject water;water.key=1;water.typeId=68969;water.physicsType=phys::type_bits::liquid;water.resourceType=777;water.shape=waterShape;water.box={-100,0,-100,100,0,100};world.scene().add(water);
    {   // DF64 admin tools (NOT original): GM fly holds a body in the air, Space rises, WASD + speed multiply, fly off falls,
        // admin.body 0 leaves the original step.
        Host h;h.position=phys::fixOf({500,50,500});phys::Simulation sim(world.scene(),h);phys::Body body;body.guid=100;body.cur=body.next=h.position;
        body.controller=std::make_shared<phys::WalkController>();body.controller->active=true;sim.addBody(body);
        sim.admin.body=100;sim.admin.fly=true;sim.run(1.0);
        const float y0=phys::fvec(sim.body(100)->cur)[1];check(std::fabs(y0-50)<1e-3f&&sim.adminFlying(*sim.body(100)),"admin fly: no gravity, hovering");
        sim.admin.up=true;sim.run(2.0);const float y1=phys::fvec(sim.body(100)->cur)[1];check(y1>y0+4&&y1<y0+6.5f,"admin fly: up key rises at the fly speed");
        sim.admin.up=false;sim.run(2.5);sim.admin.speed=4;const auto p0=phys::fvec(sim.body(100)->cur);
        sim.body(100)->controller->moving=true;sim.body(100)->controller->pushDir={0,0,-1};sim.run(3.5);const auto p1=phys::fvec(sim.body(100)->cur);
        const float moved=std::hypot(p1[0]-p0[0],p1[2]-p0[2]);check(moved>18&&moved<25&&std::fabs(p1[1]-p0[1])<.5f,"admin fly: forward x speed 4, level with pitch 0");
        sim.admin.pitchSin=1;sim.body(100)->controller->moving=true;sim.run(4.5);check(phys::fvec(sim.body(100)->cur)[1]>p1[1]+15,"admin fly: forward climbs along the camera pitch");
        sim.admin.pitchSin=0;sim.run(5.0);sim.admin.fly=false;sim.admin.speed=1;phys::Simulation::wake(*sim.body(100));const float y2=phys::fvec(sim.body(100)->cur)[1];sim.run(6.0);
        check(phys::fvec(sim.body(100)->cur)[1]<y2-2&&!sim.adminFlying(*sim.body(100)),"admin fly off: the body falls again");
        Host h2;h2.position=phys::fixOf({500,50,500});phys::Simulation ref(world.scene(),h2);phys::Body rb;rb.guid=100;rb.cur=rb.next=h2.position;rb.controller=std::make_shared<phys::WalkController>();rb.controller->active=true;ref.addBody(rb);
        phys::Simulation::wake(*ref.body(100));ref.admin.body=100;ref.run(1.0);
        Host h3;h3.position=phys::fixOf({500,50,500});phys::Simulation orig(world.scene(),h3);phys::Body ob=rb;ob.cur=ob.next=h3.position;ob.controller=std::make_shared<phys::WalkController>();ob.controller->active=true;orig.addBody(ob);
        phys::Simulation::wake(*orig.body(100));orig.run(1.0);
        check(ref.body(100)->cur==orig.body(100)->cur,"admin speed 1 / fly 0 = the original step bit for bit");
    }
    {   // [2026-10-28] Double Jump (012d7fbb..012d7fee, original branch): in the air a jump pulse gives a second full jump
        // only with CanDoubleJump set and the air jump not used yet; the DF64 jumpTrace hook reports every decision.
        Host h;h.position=phys::fixOf({500,50,500});phys::Simulation sim(world.scene(),h);phys::Body body;body.guid=100;body.cur=body.next=h.position;
        body.controller=std::make_shared<phys::WalkController>();body.controller->active=true;sim.addBody(body);
        std::vector<std::string> trace;sim.jumpTrace=[&](const char* w,const phys::WalkController&,const phys::Body&){trace.push_back(w);};
        int posted=0;sim.doubleJump=[&](phys::Body&){++posted;};
        double t=1.0;sim.run(t);auto* b=sim.body(100);auto& c=*b->controller;
        check(b->vel[1]<-1.0f,"double jump fixture: the body is falling (airborne)");
        c.jump=true;phys::Simulation::wake(*b);t+=sim.settings().step;sim.run(t);
        check(!trace.empty()&&trace.back().find("CanDoubleJump not set")!=std::string::npos&&!c.doubleJumped&&posted==0,"air jump pulse without CanDoubleJump is refused (and traced)");
        c.canDoubleJump=true;c.jump=true;t+=sim.settings().step;sim.run(t);
        const float vj=std::sqrt(9.80665f*2.0f*c.jumpHeight);
        check(c.doubleJumped&&posted==1&&trace.back().find("AIR JUMP")==0,"CanDoubleJump + pulse in the air = the air jump (0x62f posted, traced)");
        check(b->vel[1]>vj-1.0f&&b->vel[1]<=vj+1e-3f,"the air jump sets the full jump velocity again");
        c.jump=true;t+=sim.settings().step;sim.run(t);
        check(posted==1&&trace.back().find("already used")!=std::string::npos,"a second air pulse in the same jump is refused (traced)");
    }
    {
        // 0133c740 render interpolation: render position = lerp(pre-step, current, alpha) between the 25 Hz steps; the
        // physical position (body, engine object) is never changed by it, and a reset never lerps across the jump.
        Host coreHost;phys::Simulation core(world.scene(),coreHost);phys::Body body;body.guid=100;body.cur=body.next=coreHost.position;
        core.addBody(body);core.run(.4);auto* b=core.body(100);check(b&&core.renderPosition(*b)==b->cur,"render position before any motion is the physical one");
        const phys::Fix3 a=phys::fixOf({10,0,10}),c=phys::fixOf({10.22f,0,10});b->renderPrev=a;b->cur=c;const int writes=coreHost.writes;
        core.run(.4+.5*core.settings().step);check(core.stepNumber()==10,"no new step inside the frame");
        const auto mid=phys::fvec(core.renderPosition(*b));check(std::fabs(mid[0]-10.11f)<1e-3f&&std::fabs(mid[2]-10)<1e-4f,"render position is the alpha lerp between the last two steps");
        check(b->cur==c&&coreHost.writes==writes,"render interpolation leaves the physical pose untouched");
        core.run(.4+.9*core.settings().step);check(phys::fvec(core.renderPosition(*b))[0]>mid[0],"render position advances every frame between steps");
        core.reset(100,phys::fixOf({50,0,50}),{0,0,0,1});check(core.renderPosition(*b)==phys::fixOf({50,0,50}),"reset (teleport) never lerps");
    }
    {
        // Game clock (00a59ff0 / 00a5a360): TimeSync offset filter and microsecond precision.
        TimeSyncFilter f;using A=TimeSyncFilter::Action;
        check(f.decide(1000,1020)==A::ignore&&f.decide(1000,980)==A::ignore,"corrections of 20 ms or less are ignored");
        check(f.decide(1000,1021)==A::apply&&f.decide(1000,-4000)==A::apply&&f.failCount==0,"21..5000 ms corrections are applied");
        check(f.decide(0,5001)==A::skip&&f.decide(0,-9000)==A::skip&&f.decide(0,6000)==A::skip&&f.failCount==3,"larger jumps are skipped three times");
        check(f.decide(0,6000)==A::applyTooHigh&&f.decide(0,7000)==A::applyTooHigh&&f.failCount==5,"the fourth large jump is used (fail count kept)");
        check(f.decide(0,10)==A::ignore&&f.failCount==5&&f.decide(0,100)==A::apply&&f.failCount==0,"a normal correction resets the fail count");
        check(std::fabs(gameSeconds(std::chrono::microseconds(1500),0)-.0015)<1e-12&&std::fabs(gameSeconds(std::chrono::microseconds(1500),250)-.2515)<1e-12,"game time keeps microseconds (not whole ms)");
        // 25 Hz catch-up (0133bb20) and the stream step index trunc(totalTime / step) are the same function of time:
        // the microsecond clock only moves a step boundary earlier by less than 1 ms; the 25-step catch-up is unchanged.
        Host ha,hb;phys::Simulation ms(world.scene(),ha),us(world.scene(),hb);const double step=ms.settings().step;int differ=0,wrong=0;
        for(int frame=0;frame<1000;++frame){const double t=5+frame*.0104729;const double tms=std::floor(t*1000)/1000;ms.run(tms);us.run(t);
            if(ms.stepNumber()!=us.stepNumber()){++differ;const double boundary=us.stepNumber()*step;if(!(us.stepNumber()==ms.stepNumber()+1&&t-boundary<.001))++wrong;}}
        check(wrong==0,"ms and us clocks give the same step count except within 1 ms after a step boundary");
        std::cout<<"clock precision: frames where the step lands <1 ms earlier="<<differ<<"/1000\n";
        const int ja=ms.run(std::floor(30.0*1000)/1000),jb=us.run(30.0);check(ja==jb&&ja==1&&ms.stepNumber()==us.stepNumber(),"catch-up after a long stall jumps identically");
        check(static_cast<int32_t>(30.0/step)==ms.stepNumber(),"stream step index matches the physics step");
    }
    {
        // 012f4960 distance timer: frames without movement take no sample (walk foot slide fix).
        visual::DistanceWindow w;w.seed(phys::fixOf({0,0,0}));float sum=-1;int samples=0;
        for(int frame=1;frame<=12;++frame){const auto at=phys::fixOf({.2f*static_cast<float>(frame/4),0,0});if(w.sample(at,0,sum))++samples;}
        check(samples==3,"distance timer samples only frames in which the object moved");
        check(!w.sample(w.observed,0,sum),"a still frame gives no advance");
        check(std::fabs(sum-.4f)<1e-3f,"window holds movement samples only (one lagged sample each)");
        // Default drawn mode (0133bc80 every frame): a still frame still samples (0 pushed).
        visual::DistanceWindow e;e.seed(phys::fixOf({0,0,0}));int every=0;for(int frame=1;frame<=12;++frame){const auto at=phys::fixOf({.2f*static_cast<float>(frame/4),0,0});if(e.sample(at,0,sum,false))++every;}
        check(every==12,"distance timer samples every frame in drawn mode");
    }
    {
        // Standalone core simulation must preserve GameInfo IDs too, without
        // relying on the integrated extension's waterQuery callback.
        Host coreHost;phys::Simulation core(world.scene(),coreHost);phys::Body body;body.guid=100;body.cur=body.next=coreHost.position;body.boundCenter={0,.5f,0};
        core.addBody(body);check(!core.waterQuery,"fallback fixture has no extension water hook");
        core.run(.08);const auto* reported=core.body(100);
        check(reported && reported->waterState==3,"fallback detects submerged water contact");
        check(reported->waterResource==777,"fallback water reports GameInfo resource, not archive mesh ID");
    }
    auto physics=makeNativePhysics(host,world,catalog,shapes);
    px::P514_kf swim;swim.bT=200;swim.ada=400;swim.GUID=300;swim.awP=true;swim.pV=1|4|8|0x4000|0x1000|0x2000;swim.Active=true;swim.pW=true;swim.qk=Vec3{0,0,1};swim.qg=4;swim.qh=5;
    check(physics->request(*swim.to())==0,"swim dispatch creates original controller");
    auto replies=physics->takeResponses();check(replies.size()==1&&replies[0]->id==0xce,"swim typed Java receipt");
    auto receipt=px::P206_cdg::from(*replies[0]);check(receipt.ada==400&&receipt.ckF==200&&receipt.pt==300&&receipt.cW==0,"swim receipt GUIDs and success");
    check(physics->request(*swim.to())==-1,"duplicate swim controller rejected");physics->takeResponses();
    px::P136_igp attach;attach.bT=100;attach.iQR=8;attach.iQX=200;check(physics->request(*attach.to())==0,"native modify attaches swim controller to body");
    // Original attach clears direction flags; Java supplies fresh input afterwards.
    swim.pV=8;swim.awP=false;check(physics->request(*swim.to())==0,"post-attach swim input update");
    px::P160_diu sensor;sensor.ada=400;sensor.ab=401;sensor.dzd=100;sensor.ess=1;sensor.awP=true;sensor.GUID=301;
    check(physics->request(*sensor.to())==0,"water-state sensor create");replies=physics->takeResponses();check(replies.size()==1&&replies[0]->id==0xd0,"sensor receipt typed for Java");
    physics->step(0);physics->step(1);
    const auto end=phys::fvec(host.position);std::cout<<"native swim displacement="<<end[2]<<" height="<<end[1]<<" writes="<<host.writes<<"\n";
    check(end[2]>.1f,"original forward request drives simulation, unlike former inert controller");
    check(std::isfinite(end[1])&&host.writes>0,"swim commits bounded native poses");
    const int writesBeforeMotion=host.writes;const auto cameraMotion=physics->cameraMotion(100);
    check(cameraMotion&&cameraMotion->physicsStep>0&&std::isfinite(cameraMotion->velocity[2]),"native camera motion exposes actual fixed-step body velocity");
    check(host.writes==writesBeforeMotion,"camera motion query is read-only and does not advance physics");
    check(!physics->cameraMotion(999),"camera motion never fabricates an absent physics body");
    {   // NativePhysics publishes the render-only body pose; the physical pose and the engine writes stay as stepped.
        const int writes=host.writes;const auto physical=host.position;const int published=host.bodyRenders;
        physics->step(1+.5*.04);
        check(host.writes==writes&&host.position==physical,"render pose publication never writes the engine object");
        check(host.bodyRenders>published&&host.bodyRender,"stepped body publishes a render pose");
        check(physics->fixedPosition(100)==std::optional<std::array<int32_t,3>>(physical),"physics position stays the physical one");
        const auto r=phys::fvec(*host.bodyRender),p=phys::fvec(physical);const float gap=std::sqrt((r[0]-p[0])*(r[0]-p[0])+(r[1]-p[1])*(r[1]-p[1])+(r[2]-p[2])*(r[2]-p[2]));
        std::cout<<"render interpolation gap="<<gap<<"\n";check(gap>0&&gap<1,"moving body renders between its last two steps");
        host.position=phys::fixOf({p[0]+5,p[1],p[2]});physics->step(1+.6*.04);
        check(!host.bodyRender,"a body moved outside physics (teleport) is drawn at its physical pose");
        host.position=physical;physics->step(1+.7*.04);
    }
    bool waterResponse=false,waterCenter=false;replies=physics->takeResponses();for(const auto& r:replies)if(r->id==0xd5){const auto h=px::P213_hyz::from(*r);if(h.ckF==401&&h.brT==777&&h.brS!=0&&std::isfinite(h.iGy)){waterResponse=true;if(std::fabs((h.iGz-h.iGy)-.5f)<.0001f)waterCenter=true;}}
    check(waterResponse,"original water surface reaches actual Java physics-state response");
    check(waterCenter,"water response includes authored bounding-center offset");
    attach.iQR=0x20;attach.GUID=302;check(physics->request(*attach.to())==0,"controller status query succeeds for driven body");
    replies=physics->takeResponses();check(replies.size()==1&&replies[0]->id==0x387,"controller status returns awaited typed reply");
    const auto status=px::P903_ffs::from(*replies[0]);check(status.pt==302&&status.cW==0&&status.gbg,"controller status payload");
    attach.iQR=0x10;check(physics->request(*attach.to())==0,"swim detach");attach.iQR=0x20;check(physics->request(*attach.to())==-1,"status query fails explicitly when detached");
    swim.pV=2;check(physics->request(*swim.to())==0,"swim deletion");check(physics->request(*swim.to())==-1,"missing swim deletion returns original failure");
    px::P548_kel ladder;ladder.bT=210;ladder.knm=1;ladder.awP=true;ladder.GUID=303;check(physics->request(*ladder.to())==0,"ladder request dispatch");
    replies=physics->takeResponses();bool ladderReceipt=false;for(const auto& r:replies)if(r->id==0xce&&px::P206_cdg::from(*r).pt==303)ladderReceipt=true;check(ladderReceipt,"ladder receipt does not leave Java waiting");
    ladder.knm=2;check(physics->request(*ladder.to())==0,"ladder deletion");
    physics->unlink(100,true);check(!physics->fixedPosition(100),"body removal clears simulation and attached extension state");
    check(!physics->cameraMotion(100),"removed body loses camera dynamics input");
    {
        Host streamHost;auto streamPhysics=makeNativePhysics(streamHost,world,catalog,shapes);
        px::P566_afq stream;stream.bT=220;stream.Type=1|0x20;stream.apJ=false;
        check(streamPhysics->request(*stream.to())==0,"stream create with rendering disabled");
        attach.iQR=8;attach.iQX=220;check(streamPhysics->request(*attach.to())==0,"attach real stream request");
        streamPhysics->step(0);check(streamHost.renderWrites==0,"disabled stream does not publish render override");
        stream.Type=0x20;stream.apJ=true;check(streamPhysics->request(*stream.to())==0,"enable original stream render flag");
        streamPhysics->step(.04);check(streamHost.renderWrites==1,"enabled ready stream publishes render override");
        stream.Type=8|0x10;stream.apI=3;stream.vS=200;px::P634_eog fixed;fixed.x=65536;fixed.y=0;fixed.fur=0;stream.apG=fixed.to();stream.Rotation=Quat{1,0,0,0};
        check(streamPhysics->request(*stream.to())==0,"future real sample enters bounded native buffer");
        streamPhysics->step(.08);check(streamHost.renderWrites==1,"future-only native buffer preserves last render override");
        streamPhysics->step(8);check(streamHost.renderWrites==2,"native render resumes when local step reaches buffer");
        stream.Type=0x20;stream.apJ=false;check(streamPhysics->request(*stream.to())==0,"disable original render flag again");
        streamPhysics->step(8.04);check(streamHost.renderWrites==2,"disabled stream retains last render pose");
        stream.Type=8|0x20;stream.apJ=true;stream.vS=201;fixed.x=2*65536;stream.apG=fixed.to();
        check(streamPhysics->request(*stream.to())==0,"native stream accepts adjacent real sample");
        streamPhysics->step(8.04,.01);check(streamHost.lastRender==phys::fixOf({1,0,0}),"native real samples bypass prediction acceleration");
        streamPhysics->step(8.08,.01);check(streamHost.lastRender[0]>65536&&streamHost.lastRender[0]<2*65536,"native frame delta reaches original predicted render solver");
        check(streamHost.position[0]>=2*65536,"physical publication stays separate from smoothed display");
        streamPhysics->reset(100,phys::fixOf({20,0,0}),phys::Q4{0,0,0,1});
        streamPhysics->step(8.08,.01);check(streamHost.lastRender==phys::fixOf({20,0,0}),"teleport reset seeds displayed state and stream together");
    }
    {   // [modern ocean round 7] SAILING FRAME / WAVE VISUAL (ocean_state.hpp, boat_physics.hpp sailStep, mw_physics.cpp oceanCarry /
        // oceanPresentation): on a modern server a hull's ENGINE pose sails on flat water (yaw only, the original limits), the wave
        // is a DRAWN transform (PhysicsHost::wavePose) of the hull and everyone aboard; a swimmer still floats on the wave surface;
        // in normal mode nothing of it runs (flat level, the original boat law, no wave pose ever published).
        auto oceanMesh=std::make_shared<phys::TriangleMesh>();const float S=df64::ocean::kSeaLevel;
        oceanMesh->vertices={{{1000,S,1000}},{{1000,S,1400}},{{1400,S,1400}},{{1400,S,1000}}};oceanMesh->indices={0,1,2,0,2,3};oceanMesh->tree.nodes.push_back({{1000,S,1000,1400,S,1400},0,2});oceanMesh->tree.items={0,3};
        auto seaShape=std::make_shared<phys::Shape>();seaShape->kind=phys::scheme_kind::aabbOwn;seaShape->mesh=oceanMesh;
        phys::StaticObject sea;sea.key=2;sea.typeId=68969;sea.physicsType=phys::type_bits::liquid;sea.resourceType=778;sea.shape=seaShape;sea.box={1000,S,1000,1400,S,1400};world.scene().add(sea);
        // an unmanned raft's deck: a static plane 4 m above the sea around (1300, 1300) (the raft hull body sits at S - 1.5 under it)
        const float D=S+4.0f;auto deckMesh=std::make_shared<phys::TriangleMesh>();
        deckMesh->vertices={{{1270,D,1270}},{{1270,D,1330}},{{1330,D,1330}},{{1330,D,1270}}};deckMesh->indices={0,1,2,0,2,3};deckMesh->tree.nodes.push_back({{1270,D,1270,1330,D,1330},0,2});deckMesh->tree.items={0,3};
        auto deckShape=std::make_shared<phys::Shape>();deckShape->kind=phys::scheme_kind::aabbOwn;deckShape->mesh=deckMesh;
        phys::StaticObject deck;deck.key=3;deck.typeId=1;deck.physicsType=phys::type_bits::staticObject;deck.resourceType=5;deck.shape=deckShape;deck.box={1270,D,1270,1330,D,1330};world.scene().add(deck);
        class SeaHost final:public PhysicsHost,public phys::EngineLink {
        public:
            std::map<uint64_t,std::pair<phys::Fix3,phys::Q4>> poses;std::map<uint64_t,std::string> keys;std::map<uint64_t,uint64_t> parents;
            std::map<uint64_t,WavePose> waves;std::map<uint64_t,phys::Fix3> bodyRender;int waveWrites=0;
            void bodyRenderPose(uint64_t g,const std::optional<std::array<int32_t,3>>& p)override{if(p)bodyRender[g]=*p;else bodyRender.erase(g);}
            void renderPose(uint64_t,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>&)override{}
            void wavePose(uint64_t g,const std::optional<WavePose>& p)override{if(p){waves[g]=*p;++waveWrites;}else waves.erase(g);}
            uint64_t attachedParent(uint64_t g)override{const auto it=parents.find(g);return it==parents.end()?0:it->second;}
            std::optional<std::array<float,6>> localBounds(uint64_t g)override{const auto k=keys.find(g);if(k==keys.end()||k->second!="raft_boat")return std::nullopt;return std::array<float,6>{-20,-4,-40,20,45,40};}   // the raft: 80 x 40 m footprint (as the assembled collision mesh gives it live)
            bool pose(uint64_t g,phys::Fix3& p,phys::Q4& q)const override{const auto it=poses.find(g);if(it==poses.end())return false;p=it->second.first;q=it->second.second;return true;}
            void setPosition(uint64_t g,const phys::Fix3& p)override{poses[g].first=p;}
            void setPose(uint64_t g,const std::array<int32_t,3>& p,const std::array<float,4>& q)override{poses[g]={p,q};}   // the boat module writes the hull rotation here
            const std::string* definition(uint64_t g)const override{const auto it=keys.find(g);return it==keys.end()?nullptr:&it->second;}
            uint64_t newGuid(uint64_t hint)override{return hint+1000;}
        };
        const auto heightNow=[&](float x,float z){float h=0;df64::ocean::heightNow(x,z,h);return h;};
        const auto v3=[](const phys::Fix3& f){return phys::fvec(f);};
        const auto dist=[&](const phys::Fix3& a,const phys::Fix3& b){return phys::length(phys::sub(phys::fvec(a),phys::fvec(b)));};
        // the drawn pose a rider must have: the hull's rigid flat -> wave transform applied to his flat drawn offset
        const auto onWave=[&](const PhysicsHost::WavePose& hull,const phys::Fix3& hullFlat,const phys::Q4& hullFlatRot,const phys::Fix3& riderFlat){
            const phys::Q4 c{-hullFlatRot[0],-hullFlatRot[1],-hullFlatRot[2],hullFlatRot[3]};
            return phys::fadd(hull.position,phys::fixOffset(phys::rotate(hull.rotation,phys::rotate(c,phys::fvec(phys::fsub(riderFlat,hullFlat))))));};
        // a deterministic wave clock: the instant (from a fixed UTC) at which the fixtures sit on a wave of >= 0.15 m
        long long utcWave=1761650000123LL;{const auto ws=df64::ocean::makeWaveSet(12345,1.5f);for(int k=0;k<4000;++k){const double t=df64::ocean::waveTime(utcWave);
            if(std::fabs(df64::ocean::heightAt(ws,t,1200,1200))>0.15f&&std::fabs(df64::ocean::heightAt(ws,t,1300,1300))>0.12f)break;utcWave+=500;}}
        // helpers: requests
        const auto boatCreate=[&](PhysicsWorld& ph,uint64_t ctl,float fwd,float back){px::P516_fea b;b.bT=ctl;b.ada=400;b.GUID=ctl+100;b.awP=true;b.fYh=1|0x800|0x200|0x400|0x1000|0x100;b.qk=Vec3{0,0,-1};b.fYi=fwd;b.fYj=back;b.fYk=10;b.fVG=1.0f;
            check(ph.request(*b.to())==0,"ocean: boat controller created");ph.takeResponses();};
        const auto attachTo=[&](PhysicsWorld& ph,uint64_t body,uint64_t ctl){px::P136_igp a;a.bT=body;a.iQR=8;a.iQX=ctl;check(ph.request(*a.to())==0,"ocean: controller attached");ph.takeResponses();};
        const auto boatInput=[&](PhysicsWorld& ph,uint64_t ctl,bool fwd,bool back,bool left,bool right){px::P516_fea b;b.bT=ctl;b.fYh=4|8|0x10|0x20|0x40;b.Active=true;b.elI=fwd;b.elJ=back;b.elL=left;b.elK=right;ph.request(*b.to());ph.takeResponses();};
        {   // (A) normal server: unchanged - the swimmer and a catalogued hull sit at the flat sea at the floating depth, level, no wave pose
            df64::ocean::setNormal("test");
            SeaHost sh;sh.keys[100]="fixture";sh.keys[101]="boat";sh.poses[100]={phys::fixOf({1200,S-1.5f,1200}),{0,0,0,1}};sh.poses[101]={phys::fixOf({1300,S-1.5f,1300}),{0,0,0,1}};
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            px::P514_kf sw;sw.bT=200;sw.ada=400;sw.GUID=300;sw.awP=true;sw.pV=1|4|0x4000|0x1000|0x2000;sw.Active=true;sw.qk=Vec3{0,0,1};sw.qg=4;sw.qh=5;
            check(ph->request(*sw.to())==0,"ocean: swim controller created");ph->takeResponses();attachTo(*ph,100,200);
            boatCreate(*ph,201,3,0);attachTo(*ph,101,201);
            float maxTilt=0;double t=0;for(int i=0;i<300;++i){t+=0.04;ph->step(t);phys::Fix3 p;phys::Q4 q;if(sh.pose(101,p,q)){const auto e=phys::swimdev::eulerOf(q);maxTilt=std::max(maxTilt,std::fabs(e.pitch)+std::fabs(e.roll));}}
            const float swimY=v3(sh.poses[100].first)[1],hullY=v3(sh.poses[101].first)[1];
            std::cout<<"ocean normal: swimmer y "<<swimY<<" (flat "<<S-1.5f<<") hull y "<<hullY<<" tilt "<<maxTilt<<" wave poses "<<sh.waveWrites<<"\n";
            check(std::fabs(swimY-(S-1.5f))<0.05f,"ocean normal: the swimmer floats at the flat sea (floating depth)");
            check(std::fabs(hullY-(S-1.5f))<0.05f&&maxTilt<1e-4f,"ocean normal: the hull sits level at the flat sea");
            check(sh.waveWrites==0&&sh.waves.empty(),"ocean normal: no wave pose is ever published");
        }
        {   // [ladder 2026-11-01] a swimmer touching a ship's net ladder (climbing_net_ladder_warship_03.xml: PhysicsObjectType Ladder,
            // the assembled collision of the net) reports LadderContact (0xd5 brP, 0125e940 facing test), Java then attaches the
            // SFClimbLadderPhysicsController (0x224 kel, 012de6f0) with MoveUp every frame, and the body climbs the net to the deck.
            const float netZ=1150.0f,netBottom=S-3.0f,netTop=S+4.0f;
            auto netMesh=std::make_shared<phys::TriangleMesh>();   // a vertical net facing +z (plane normal +z): x 1146..1154
            netMesh->vertices={{{1154,netBottom,netZ}},{{1154,netTop,netZ}},{{1146,netTop,netZ}},{{1146,netBottom,netZ}}};netMesh->indices={0,1,2,0,2,3};
            netMesh->tree.nodes.push_back({{1146,netBottom,netZ,1154,netTop,netZ},0,2});netMesh->tree.items={0,3};
            auto netShape=std::make_shared<phys::Shape>();netShape->kind=phys::scheme_kind::aabbOwn;netShape->mesh=netMesh;
            phys::StaticObject net;net.key=4;net.typeId=2;net.physicsType=phys::type_bits::ladder;net.resourceType=102587;net.shape=netShape;net.box={1146,netBottom,netZ,1154,netTop,netZ};world.scene().add(net);
            auto topMesh=std::make_shared<phys::TriangleMesh>();   // the deck behind the net (z < netZ) at the net's top
            topMesh->vertices={{{1140,netTop,1125}},{{1140,netTop,netZ}},{{1160,netTop,netZ}},{{1160,netTop,1125}}};topMesh->indices={0,1,2,0,2,3};
            topMesh->tree.nodes.push_back({{1140,netTop,1125,1160,netTop,netZ},0,2});topMesh->tree.items={0,3};
            auto topShape=std::make_shared<phys::Shape>();topShape->kind=phys::scheme_kind::aabbOwn;topShape->mesh=topMesh;
            phys::StaticObject top;top.key=5;top.typeId=1;top.physicsType=phys::type_bits::staticObject;top.resourceType=5;top.shape=topShape;top.box={1140,netTop,1125,1160,netTop,netZ};world.scene().add(top);
            SeaHost sh;sh.keys[100]="fixture";sh.poses[100]={phys::fixOf({1150,S-1.5f,netZ+1.5f}),{0,0,0,1}};   // facing -z, towards the net
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            px::P514_kf sw;sw.bT=200;sw.ada=400;sw.GUID=300;sw.awP=true;sw.pV=1|4|8|0x4000|0x1000|0x2000;sw.Active=true;sw.pW=true;sw.qk=Vec3{0,0,-1};sw.qg=4;sw.qh=5;
            check(ph->request(*sw.to())==0,"ladder: swim controller created");ph->takeResponses();attachTo(*ph,100,200);
            px::P160_diu sen;sen.ada=400;sen.ab=401;sen.dzd=100;sen.ess=1;sen.awP=true;sen.GUID=301;check(ph->request(*sen.to())==0,"ladder: physics-state sensor");ph->takeResponses();
            double t=0;bool contact=false;
            for(int i=0;i<150&&!contact;++i){sw.pV=8;sw.awP=false;sw.pW=true;ph->request(*sw.to());t+=0.04;ph->step(t);
                for(const auto& r:ph->takeResponses())if(r->id==0xd5&&px::P213_hyz::from(*r).brP)contact=true;}
            const auto atNet=v3(sh.poses[100].first);
            std::cout<<"ladder: swimmer at "<<atNet[0]<<","<<atNet[1]<<","<<atNet[2]<<" LadderContact "<<contact<<" after "<<t<<" s\n";
            check(contact,"ladder: a swimmer pushing into the net reports LadderContact (0xd5 brP)");
            check(atNet[1]<S,"ladder: the contact happens in the water (below the sea surface)");
            // Java (the swim state read LadderContact): detach the swim controller, attach the ladder controller, MoveUp every frame
            px::P136_igp det;det.bT=100;det.iQR=0x10;check(ph->request(*det.to())==0,"ladder: swim controller detached");ph->takeResponses();
            px::P548_kel lad;lad.bT=210;lad.ada=400;lad.GUID=302;lad.awP=true;lad.knm=1|0x200;lad.kny=Vec3{0,0,-1};
            check(ph->request(*lad.to())==0,"ladder: climb-ladder controller created");ph->takeResponses();attachTo(*ph,100,210);
            float maxY=atNet[1];
            for(int i=0;i<200;++i){lad.knm=4|0x10|0x20;lad.awP=false;lad.Active=true;lad.knn=true;lad.kno=false;ph->request(*lad.to());t+=0.04;ph->step(t);ph->takeResponses();
                maxY=std::max(maxY,v3(sh.poses[100].first)[1]);if(maxY>=netTop-0.6f)break;}
            const auto climbed=v3(sh.poses[100].first);
            std::cout<<"ladder: climbed to "<<climbed[0]<<","<<climbed[1]<<","<<climbed[2]<<" (max y "<<maxY<<", deck "<<netTop<<") after "<<t<<" s\n";
            check(maxY>=netTop-0.6f,"ladder: MoveUp climbs the net from the water to the deck height");
            check(std::fabs(climbed[2]-netZ)<1.5f&&std::fabs(climbed[0]-1150)<1.0f,"ladder: the climber stays on the net while climbing");
            world.scene().remove(4);world.scene().remove(5);
        }
        {   // [ladder 2026-11-01] the real warship net (r_Ship Fishnet Big, resource spelling "prop//all//ladders//...") loads as a Ladder collision object
            const auto d=readAssembledCollision(dataRoot(),"xml/prop//all//ladders//climbing_net_ladder_warship_03.xml",world);
            check(d&&d->physicsType==phys::type_bits::ladder&&d->shape&&d->shape->mesh,"ladder: the warship net definition is an assembled Ladder object with its AABB mesh");
        }
        {   // (B) modern: a swimmer floats on the WAVE surface (physics_ext.cpp oceanAdjust, unchanged by round 7)
            df64::ocean::setModern(12345,1.5f,utcWave,"test");
            SeaHost sh;sh.keys[100]="fixture";sh.poses[100]={phys::fixOf({1200,S-1.5f,1200}),{0,0,0,1}};
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            px::P514_kf sw;sw.bT=200;sw.ada=400;sw.GUID=300;sw.awP=true;sw.pV=1|4|0x4000|0x1000|0x2000;sw.Active=true;sw.qk=Vec3{0,0,1};sw.qg=4;sw.qh=5;
            check(ph->request(*sw.to())==0,"ocean: swim controller created");ph->takeResponses();attachTo(*ph,100,200);
            double t=0;for(int i=0;i<300;++i){t+=0.04;ph->step(t);}
            const float h=heightNow(1200,1200),y=v3(sh.poses[100].first)[1];
            std::cout<<"ocean modern: wave at swimmer "<<h<<" m, swimmer y "<<y<<" (expect "<<S+h-1.5f<<")\n";
            check(std::fabs(h)>0.02f,"ocean modern: a wave of measurable height at the fixture (seed 12345)");
            check(std::fabs(y-(S+h-1.5f))<0.45f&&std::fabs(y-(S-1.5f))>0.02f,"ocean modern: the swimmer rides the wave surface (within the rise controller's lag)");
        }
        {   // (C) SAILING FRAME: a character-typed hull (the warships / rafts: no PhysicsInformation record) with a boat controller sails
            // on flat water under Forward input - forward progress, y at the floating depth, no bounce, yaw only; the same run with
            // the waves scaled to nothing gives the SAME engine poses bit for bit (the wave never reaches the sailing frame).
            bool helmSeen=false;
            const auto sail=[&](float scale,std::vector<phys::Fix3>& track,float& yMin,float& yMax,float& maxTilt,float& yawEnd){
                df64::ocean::setModern(12345,scale,utcWave,"test");
                SeaHost sh;sh.keys[110]="raft_boat";sh.poses[110]={phys::fixOf({1300,S,1300}),{0,0,0,1}};   // spawned AT the surface, as the server does
                auto ph=makeNativePhysics(sh,world,catalog,shapes);boatCreate(*ph,210,4,4);attachTo(*ph,110,210);
                yMin=1e9f;yMax=-1e9f;maxTilt=0;double t=0;
                for(int i=0;i<250;++i){boatInput(*ph,210,true,false,false,i>=150);t+=0.04;ph->step(t,0.04);   // 6 s straight, then 4 s with the rudder
                    const auto p=sh.poses[110].first;track.push_back(p);const float y=v3(p)[1];if(i>=40){yMin=std::min(yMin,y);yMax=std::max(yMax,y);}
                    const auto e=phys::swimdev::eulerOf(sh.poses[110].second);maxTilt=std::max(maxTilt,std::fabs(e.pitch)+std::fabs(e.roll));}
                yawEnd=phys::yawOf(sh.poses[110].second);helmSeen=df64::ocean::helmActive();
            };
            std::vector<phys::Fix3> a,b;float yMin=0,yMax=0,tilt=0,yaw=0,yMin2=0,yMax2=0,tilt2=0,yaw2=0;
            sail(1.5f,a,yMin,yMax,tilt,yaw);sail(0.001f,b,yMin2,yMax2,tilt2,yaw2);
            const float moved=std::hypot(v3(a[149])[0]-v3(a[0])[0],v3(a[149])[2]-v3(a[0])[2]);
            std::cout<<"sailing frame: 6 s straight -> "<<moved<<" m, y band ["<<yMin<<", "<<yMax<<"] (float depth "<<S-1.5f<<"), engine tilt "<<tilt<<" rad, yaw after 4 s rudder "<<yaw<<" rad\n";
            check(moved>16.f&&moved<24.f,"sailing frame: Forward drives the hull at the controller's limit (4 m/s, 1.5 x 1 m/s2 ramp: ~19 m in 6 s)");
            check(yMax-yMin<0.05f&&std::fabs(yMin-(S-1.5f))<0.1f,"sailing frame: the hull settles at the floating depth and never bounces (the original law oscillated 1 m at 1 Hz)");
            check(tilt<1e-5f,"sailing frame: the ENGINE rotation is yaw only (no pitch / roll ever reaches the physics, Java or the server)");
            check(std::fabs(yaw)>0.8f,"sailing frame: the rudder turns the hull (0.4 rad/s, full rudder from the modern speed floor)");
            check(a==b,"sailing frame: the engine track is bit-identical with and without waves (forward progress into the swell = flat water)");
            check(helmSeen,"helm flag (helm camera) follows the attached boat controller while it is attached");
        }
        {   // (D) DECK WALKER on an UNMANNED (server-streamed, idle) raft: he walks on the flat deck, is never in water, and is DRAWN
            // by the same rigid wave transform as the hull (feet on the drawn deck), while the hull visibly wobbles; no jitter.
            df64::ocean::setModern(12345,1.5f,utcWave,"test");
            SeaHost sh;sh.keys[111]="raft_boat";sh.keys[100]="fixture";
            sh.poses[111]={phys::fixOf({1300,S-1.5f,1300}),{0,0,0,1}};sh.poses[100]={phys::fixOf({1305,D,1298}),{0,0,0,1}};
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            px::P566_afq stream;stream.bT=220;stream.Type=1|0x20;stream.apJ=true;check(ph->request(*stream.to())==0,"deck: stream controller for the unmanned hull");ph->takeResponses();
            attachTo(*ph,111,220);
            {stream.Type=8;stream.vS=0;px::P634_eog pos;pos.x=phys::toFix(1300);pos.y=phys::toFix(S-1.5f);pos.fur=phys::toFix(1300);stream.apG=pos.to();stream.Rotation=Quat{1,0,0,0};stream.apH=true;check(ph->request(*stream.to())==0,"deck: idle hull sample");ph->takeResponses();}
            px::P382_kzf walk;walk.bT=230;walk.ada=400;walk.GUID=330;walk.awP=true;walk.kQO=1|4;walk.Active=true;check(ph->request(*walk.to())==0,"deck: walk controller created");ph->takeResponses();
            attachTo(*ph,100,230);
            double t=0;float maxHeave=0,maxTilt=0,worstFeet=0,worstJump=0;int frames=0,onDeckFrames=0;std::optional<phys::Fix3> lastDrawn;
            for(int i=0;i<520;++i){   // 7 s at ~73 fps (steps every ~3 frames: the render lerp is exercised), walking a square
                const int leg=(i/130)%4;const float dx=leg==0?1.f:leg==2?-1.f:0.f,dz=leg==1?1.f:leg==3?-1.f:0.f;
                walk.kQO=8;walk.kQP=Vec3{dx,0,dz};ph->request(*walk.to());ph->takeResponses();
                t+=0.0137;ph->step(t,0.0137);++frames;
                const auto* wb=ph.get();(void)wb;
                check(ph->waterState(100)==0,"deck: a deck walker is never in the water (no swim / breath state)");
                const auto hull=sh.waves.find(111),me=sh.waves.find(100);
                check(hull!=sh.waves.end()&&hull->second.rotate,"deck: the unmanned hull is drawn with a wave pose every frame");
                check(me!=sh.waves.end()&&!me->second.rotate,"deck: the walker is drawn with the hull's wave transform every frame (upright)");
                ++onDeckFrames;
                const auto e=phys::swimdev::eulerOf(hull->second.rotation);maxTilt=std::max(maxTilt,std::fabs(e.pitch)+std::fabs(e.roll));
                maxHeave=std::max(maxHeave,std::fabs(v3(hull->second.position)[1]-(S-1.5f)));
                const phys::Fix3 flat=sh.poses[111].first;const auto br=sh.bodyRender.find(100);const phys::Fix3 myFlat=br!=sh.bodyRender.end()?br->second:*ph->fixedPosition(100);
                worstFeet=std::max(worstFeet,dist(onWave(hull->second,flat,sh.poses[111].second,myFlat),me->second.position));
                if(lastDrawn)worstJump=std::max(worstJump,dist(*lastDrawn,me->second.position));lastDrawn=me->second.position;
            }
            const float walkerY=v3(*ph->fixedPosition(100))[1];
            std::cout<<"deck walker (unmanned raft): "<<frames<<" frames, hull heave up to "<<maxHeave<<" m, tilt up to "<<maxTilt*57.3f<<" deg, worst feet-to-deck "<<worstFeet<<" m, worst frame jump "<<worstJump<<" m, walker y "<<walkerY<<" (deck "<<D<<")\n";
            check(std::fabs(walkerY-D)<0.6f,"deck: the walker stands on the flat deck (physics on the sailing frame)");
            check(maxHeave>0.08f&&maxTilt>0.004f,"deck: the wobble is visible (heave > 8 cm, tilt > 0.2 deg) at scale 1.5 for a 40 m-radius raft");
            check(worstFeet<0.01f,"deck: feet-to-deck distance stays ~0 in the drawn frame (walker drawn by the hull's rigid wave transform)");
            check(worstJump<0.25f,"deck: no pose jitter - the drawn walker never jumps more than 25 cm between frames (walking 4 m/s at 73 fps = 5.5 cm + the swell)");
            ph->unlink(100,true);ph->step(t+0.04,0.04);check(!sh.waves.count(100),"deck: a removed walker's wave pose is cleared");
        }
        {   // (E) CAPTAIN at the helm of a sailing, turning raft + a passenger carried on its deck: the captain is a relation-attached
            // (frozen) body placed by the Java at hull + offset; he is drawn rigidly at the hull's wave pose + his hull-local offset
            // (no jitter, no water); the passenger is carried by the sailing frame (his hull-local offset stays put while the hull
            // sails and turns) and drawn through the same transform; the hull itself keeps sailing like flat water.
            df64::ocean::setModern(12345,1.5f,utcWave,"test");
            SeaHost sh;sh.keys[110]="raft_boat";sh.keys[102]="fixture";sh.keys[103]="fixture";
            sh.poses[110]={phys::fixOf({1300,S-1.5f,1300}),{0,0,0,1}};
            const phys::V3 helm{0,6,-3};sh.poses[102]={phys::fadd(sh.poses[110].first,phys::fixOffset(helm)),{0,0,0,1}};sh.parents[102]=110;
            sh.poses[103]={phys::fadd(sh.poses[110].first,phys::fixOffset({4,5.5f,8})),{0,0,0,1}};
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            boatCreate(*ph,210,4,4);attachTo(*ph,110,210);
            {px::P136_igp mk;mk.bT=102;mk.iQR=0;check(ph->request(*mk.to())==0,"helm: captain body");ph->takeResponses();}   // a dynamics object with no controller (the relation moves him)
            px::P382_kzf walk;walk.bT=231;walk.ada=400;walk.GUID=331;walk.awP=true;walk.kQO=1;check(ph->request(*walk.to())==0,"helm: passenger walk controller");ph->takeResponses();
            attachTo(*ph,103,231);{px::P382_kzf off;off.bT=231;off.kQO=4;off.Active=false;ph->request(*off.to());ph->takeResponses();}   // standing still (inactive controller: no gravity step; the carry moves him)
            double t=0;float worstCaptain=0,worstCaptainJump=0,maxTilt=0;phys::V3 passengerLocal0{};bool haveLocal=false;float passengerDrift=0;
            std::optional<phys::V3> lastCaptainLocal;
            for(int i=0;i<700;++i){   // ~10 s at 73 fps: 5 s straight into the swell, then the rudder
                boatInput(*ph,210,true,false,false,i>=365);
                // the Java relation: the captain's engine pose follows the hull's ENGINE pose (hull + offset in the hull frame)
                sh.poses[102]={phys::fadd(sh.poses[110].first,phys::fixOffset(phys::rotate(sh.poses[110].second,helm))),sh.poses[110].second};
                t+=0.0137;ph->step(t,0.0137);
                check(ph->waterState(102)==0,"helm: the captain is never in the water");
                const auto hull=sh.waves.find(110),cap=sh.waves.find(102),pas=sh.waves.find(103);
                check(hull!=sh.waves.end()&&cap!=sh.waves.end()&&pas!=sh.waves.end(),"helm: hull, captain and passenger all get a drawn wave pose every frame");
                const auto e=phys::swimdev::eulerOf(hull->second.rotation);maxTilt=std::max(maxTilt,std::fabs(e.pitch)+std::fabs(e.roll));
                // captain: drawn = hull wave pose + rotate(wave rotation, helm offset) exactly (rigid: the camera rides the drawn deck)
                const phys::Fix3 expectCap=phys::fadd(hull->second.position,phys::fixOffset(phys::rotate(hull->second.rotation,helm)));
                worstCaptain=std::max(worstCaptain,dist(expectCap,cap->second.position));
                {const phys::Q4 c{-hull->second.rotation[0],-hull->second.rotation[1],-hull->second.rotation[2],hull->second.rotation[3]};
                    const phys::V3 local=phys::rotate(c,phys::fvec(phys::fsub(cap->second.position,hull->second.position)));
                    if(lastCaptainLocal)worstCaptainJump=std::max(worstCaptainJump,phys::length(phys::sub(local,*lastCaptainLocal)));lastCaptainLocal=local;}
                // passenger: carried by the sailing frame - his offset in the hull's ENGINE frame is constant while sailing / turning
                {const phys::Q4 hr=sh.poses[110].second;const phys::Q4 c{-hr[0],-hr[1],-hr[2],hr[3]};const phys::V3 local=phys::rotate(c,phys::fvec(phys::fsub(*ph->fixedPosition(103),sh.poses[110].first)));
                    if(!haveLocal){passengerLocal0=local;haveLocal=true;}else passengerDrift=std::max(passengerDrift,phys::length(phys::sub(local,passengerLocal0)));
                    const auto br=sh.bodyRender.find(103);const phys::Fix3 myFlat=br!=sh.bodyRender.end()?br->second:*ph->fixedPosition(103);
                    // the hull's drawn flat pose this frame: the wave pose minus the heave, un-tilted (yaw only) - recovered from the wave pose
                    const float yaw=phys::yawOf(hull->second.rotation);const phys::Q4 flatRot=phys::swimdev::qypr(yaw,0,0);
                    phys::Fix3 flatPos=hull->second.position;const phys::Fix3 cur=sh.poses[110].first;
                    // the engine pose moves once per step; the drawn flat pose lerps it, so compare in the ENGINE frame instead (exact at step frames)
                    (void)flatRot;(void)flatPos;(void)myFlat;(void)cur;}
                if(i==364){const float moved=std::hypot(v3(sh.poses[110].first)[0]-1300.f,v3(sh.poses[110].first)[2]-1300.f);std::cout<<"helm: 5 s straight into the swell -> "<<moved<<" m\n";check(moved>13.f&&moved<19.f,"helm: sailing into the swell = flat-water progress (4 m/s limit, ~16 m in 5 s)");}
            }
            const auto e=phys::swimdev::eulerOf(sh.poses[110].second);
            std::cout<<"helm: hull wave tilt up to "<<maxTilt*57.3f<<" deg, engine tilt "<<std::fabs(e.pitch)+std::fabs(e.roll)<<" rad, yaw "<<e.yaw<<" rad; captain worst drawn offset error "<<worstCaptain<<" m, worst frame jump (hull frame) "<<worstCaptainJump<<" m; passenger hull-frame drift "<<passengerDrift<<" m\n";
            check(worstCaptain<0.01f,"helm: the captain is drawn rigidly at the hull's wave pose + his helm offset (no lag against the hull)");
            check(worstCaptainJump<0.005f,"helm: the captain never jitters against the drawn hull (< 5 mm frame to frame in the hull frame)");
            check(passengerDrift<0.05f,"helm: a deck passenger is carried by the sailing frame while the hull sails and turns (hull-frame offset drift < 5 cm)");
            check(std::fabs(e.pitch)+std::fabs(e.roll)<1e-5f&&std::fabs(e.yaw)>0.8f,"helm: the sailing frame turned under the rudder and stayed yaw-only");
            check(maxTilt>0.004f,"helm: the drawn hull wobbles while sailing (tilt > 0.2 deg)");
        }
        {   // (F) TAKE -> SAIL -> RELEASE -> WALK -> RETAKE the helm (the owner 21:27: stuck in place after letting go, unable to retake).
            // The helm is a visual relation: VisualSystem -> AttachmentPhysics::visualAttach(captain, true, collision) saves and
            // drops his walk controller, the Java places him through visualFollow, our aboard freeze keeps him unsimulated; at the
            // release the Java re-attaches the walk controller (0x88) and deletes the relation (visualAttach false) - in EITHER
            // order, possibly with a 0x88 collision toggle around it. After every ordering he must stand on the deck and walk.
            for(int order=0;order<4;++order){   // 3 = collision off before the relation, walk attach + collision ON, THEN the relation delete (the toggle precedes the delete)
                df64::ocean::setModern(12345,1.5f,utcWave,"test");
                SeaHost sh;sh.keys[111]="raft_boat";sh.keys[102]="fixture";
                sh.poses[111]={phys::fixOf({1300,S-1.5f,1300}),{0,0,0,1}};sh.poses[102]={phys::fixOf({1305,D,1298}),{0,0,0,1}};
                auto ph=makeNativePhysics(sh,world,catalog,shapes);auto* bridge=dynamic_cast<visual::AttachmentPhysics*>(ph.get());check(bridge!=nullptr,"helm: the physics is the attachment bridge");
                boatCreate(*ph,210,4,4);attachTo(*ph,111,210);
                px::P382_kzf walk;walk.bT=231;walk.ada=400;walk.GUID=331;walk.awP=true;walk.kQO=1|4;walk.Active=true;check(ph->request(*walk.to())==0,"helm: walk controller");ph->takeResponses();
                attachTo(*ph,102,231);
                double t=0;const auto step=[&](int frames){for(int i=0;i<frames;++i){t+=0.0137;ph->step(t,0.0137);}};
                const auto walkFor=[&](int frames,float dx,float dz){for(int i=0;i<frames;++i){walk.kQO=8;walk.kQP=Vec3{dx,0,dz};ph->request(*walk.to());ph->takeResponses();t+=0.0137;ph->step(t,0.0137);}};
                step(30);const auto p0=phys::fvec(*ph->fixedPosition(102));walkFor(73,1,0);const auto p1=phys::fvec(*ph->fixedPosition(102));
                check(p1[0]-p0[0]>1.5f&&std::fabs(p1[1]-D)<0.6f,"helm F: before the helm he walks on the deck");
                // TAKE: optional collision-off 0x88 first (order 2), then the relation
                if(order>=2){px::P136_igp c;c.bT=102;c.iQR=1;c.fWp=false;ph->request(*c.to());ph->takeResponses();}
                const phys::V3 helm{2,5.5f,-5};sh.parents[102]=111;check(bridge->visualAttach(102,true,order==1),"helm F: relation attached");
                const auto follow=[&](){const phys::Fix3 hp=phys::fadd(sh.poses[111].first,phys::fixOffset(phys::rotate(sh.poses[111].second,helm)));ActorPlacement pl;pl.position=phys::fvec(hp);pl.rotation=sh.poses[111].second;sh.poses[102]={hp,pl.rotation};bridge->visualFollow(102,pl);};
                for(int i=0;i<40;++i){boatInput(*ph,210,true,false,false,false);follow();t+=0.0137;ph->step(t,0.0137);}   // sail forward
                check(sh.waves.count(102)&&ph->waterState(102)==0,"helm F: at the helm he is drawn on the wave pose and never in water");
                for(int i=0;i<40;++i){boatInput(*ph,210,false,true,false,false);follow();t+=0.0137;ph->step(t,0.0137);}  // and back
                for(int i=0;i<60;++i){follow();t+=0.0137;ph->step(t,0.0137);}
                const auto hullP=phys::fvec(sh.poses[111].first);check(std::fabs(hullP[0]-1300)<25&&std::fabs(hullP[2]-1300)<25,"helm F: the hull came back near its berth (the deck plane)");
                // RELEASE: order 0 = 0x88 walk attach, then relation delete; order 1 = relation delete, then walk attach; order 2 = walk attach, relation delete, 0x88 collision on
                const auto walkAttach=[&](){px::P136_igp a;a.bT=102;a.iQR=8;a.iQX=231;check(ph->request(*a.to())==0,"helm F: walk controller re-attached");ph->takeResponses();};
                const auto relationOff=[&](){sh.parents.erase(102);check(bridge->visualAttach(102,false,true),"helm F: relation deleted");};
                const auto collisionOn=[&](){px::P136_igp c;c.bT=102;c.iQR=1;c.fWp=true;ph->request(*c.to());ph->takeResponses();};
                if(order==1){relationOff();walkAttach();}else if(order==3){walkAttach();collisionOn();relationOff();}else{walkAttach();relationOff();}
                if(order==2)collisionOn();
                step(150);   // 2 s: he must settle on the deck, simulated again
                const auto pr=phys::fvec(*ph->fixedPosition(102));
                std::cout<<"helm F order "<<order<<": released at y "<<pr[1]<<" (deck "<<D<<"), x "<<pr[0]<<"\n";
                check(std::fabs(pr[1]-D)<0.6f,"helm F: after the release he stands on the deck (simulated, not frozen at the helm)");
                check(ph->waterState(102)==0,"helm F: not in water after the release");
                const auto q0=phys::fvec(*ph->fixedPosition(102));walkFor(73,0,1);const auto q1=phys::fvec(*ph->fixedPosition(102));
                check(q1[2]-q0[2]>1.5f&&std::fabs(q1[1]-D)<0.6f,"helm F: after the release he WALKS again (not stuck in place)");
                check(sh.waves.count(102)&&!sh.waves[102].rotate,"helm F: a released captain is a deck walker again (drawn with the hull's wave transform, upright)");
                // RETAKE
                sh.parents[102]=111;check(bridge->visualAttach(102,true,false),"helm F: retake - relation attached again");
                for(int i=0;i<40;++i){follow();t+=0.0137;ph->step(t,0.0137);}
                const phys::Fix3 expect=phys::fadd(sh.poses[111].first,phys::fixOffset(phys::rotate(sh.poses[111].second,helm)));
                check(*ph->fixedPosition(102)==expect&&ph->waterState(102)==0,"helm F: retaken - frozen at the helm again, never in water");
                relationOff();walkAttach();step(150);const auto r0=phys::fvec(*ph->fixedPosition(102));walkFor(73,0,-1);const auto r1=phys::fvec(*ph->fixedPosition(102));
                check(r0[2]-r1[2]>1.5f&&std::fabs(r1[1]-D)<0.6f,"helm F: released a second time he walks again");
            }
        }
        df64::ocean::setNormal("test");
        check(!df64::ocean::modern(),"ocean: back to normal for the remaining checks");
        {   // (G) [pirate ships 2026-10-28] NORMAL server: a passenger standing on a sailing, turning hull is carried by it (the owner on the
            // server-piloted pirate warship at 48000: "the ship passes through me"). Same fixture as (E) without the waves.
            SeaHost sh;sh.keys[110]="raft_boat";sh.keys[103]="fixture";
            sh.poses[110]={phys::fixOf({1300,S-1.5f,1300}),{0,0,0,1}};
            sh.poses[103]={phys::fadd(sh.poses[110].first,phys::fixOffset({4,5.5f,8})),{0,0,0,1}};
            auto ph=makeNativePhysics(sh,world,catalog,shapes);
            boatCreate(*ph,210,4,4);attachTo(*ph,110,210);
            px::P382_kzf walk;walk.bT=231;walk.ada=400;walk.GUID=331;walk.awP=true;walk.kQO=1;check(ph->request(*walk.to())==0,"normal carry: passenger walk controller");ph->takeResponses();
            attachTo(*ph,103,231);{px::P382_kzf off;off.bT=231;off.kQO=4;off.Active=false;ph->request(*off.to());ph->takeResponses();}
            double t=0;phys::V3 l0{};bool have=false;float drift=0;
            for(int i=0;i<700;++i){
                boatInput(*ph,210,true,false,false,i>=365);
                t+=0.0137;ph->step(t,0.0137);
                const phys::Q4 hr=sh.poses[110].second;const phys::Q4 c{-hr[0],-hr[1],-hr[2],hr[3]};
                const phys::V3 local=phys::rotate(c,phys::fvec(phys::fsub(*ph->fixedPosition(103),sh.poses[110].first)));
                if(!have){l0=local;have=true;}else drift=std::max(drift,phys::length(phys::sub(local,l0)));
            }
            const float moved=std::hypot(v3(sh.poses[110].first)[0]-1300.f,v3(sh.poses[110].first)[2]-1300.f);
            std::cout<<"normal carry: hull moved "<<moved<<" m, yaw "<<phys::yawOf(sh.poses[110].second)<<" rad, passenger hull-frame drift "<<drift<<" m\n";
            check(moved>10.f,"normal carry: the hull sailed");
            check(drift<0.05f,"normal carry: the deck passenger is carried by the hull on a normal server (hull-frame drift < 5 cm)");
            check(sh.waves.empty(),"normal carry: no wave pose is drawn on a normal server");
        }
    }
    {   // [2026-11-01 C08 / C06] dynamic-vs-dynamic collision (0x8b mask 8 -> detector +4, 013d9160) and collision scheme
        // swaps (0x578 hal, 01335990 + fit test 01334800), on the extension layer with a floor and a low ceiling.
        struct NoEngine final:phys::EngineLink{bool pose(uint64_t,phys::Fix3&,phys::Q4&)const override{return false;}void setPosition(uint64_t,const phys::Fix3&)override{}} eng;
        phys::StaticScene scene;
        const auto plane=[&](uint64_t key,float x0,float z0,float x1,float z1,float y,bool down){
            auto m=std::make_shared<phys::TriangleMesh>();m->vertices={{{x0,y,z0}},{{x0,y,z1}},{{x1,y,z1}},{{x1,y,z0}}};
            m->indices=down?std::vector<uint32_t>{0,2,1,0,3,2}:std::vector<uint32_t>{0,1,2,0,2,3};m->tree.nodes.push_back({{x0,y,z0,x1,y,z1},0,2});m->tree.items={0,3};
            auto sh=std::make_shared<phys::Shape>();sh->kind=phys::scheme_kind::aabbOwn;sh->mesh=m;
            phys::StaticObject o;o.key=key;o.physicsType=phys::type_bits::staticObject;o.shape=sh;o.box={x0,y,z0,x1,y,z1};scene.add(o);
        };
        plane(1,-200,-200,200,200,0,false);   // floor (normal up)
        plane(2,5,5,15,15,1.3f,true);         // ceiling 1.3 m above (10, 0, 10), facing down
        phys::Simulation sim(scene,eng);
        std::map<uint64_t,uint64_t> parents;std::vector<RecordPtr> posted;
        physext::Host xh{[](uint64_t h){return h+1000;},{},[&](RecordPtr r){posted.push_back(std::move(r));},[&](uint64_t g){return sim.body(g);},{},
            [&](uint64_t g)->uint64_t{const auto it=parents.find(g);return it==parents.end()?0:it->second;},[](uint64_t){return false;}};
        physext::Extensions ext(sim,scene,xh);
        const auto character=[&](uint64_t g,phys::V3 at,bool walker){
            phys::Body b;b.guid=g;b.type=phys::type_bits::character;b.cur=b.next=phys::fixOf(at);b.spheres={{{0,.45f,0},.45f},{{0,1.09f,0},.45f}};b.boundCenter={0,.8f,0};b.boundRadius=1.2f;
            if(walker){b.controller=std::make_shared<phys::WalkController>();b.controller->guid=g+500;b.controller->objectGuid=g;b.controller->attached=b.controller->active=true;}
            else b.streamControlled=true;   // another player: positioned by its stream, an obstacle only
            phys::Simulation::wake(sim.addBody(b));
        };
        const auto request=[&](const RecordPtr& r){uint64_t created=0;bool own=false;return ext.request(*r,created,own);};
        const auto dvd=[&](bool on){px::P139_gfn g;g.hiu=8;g.hiw=on;check(request(g.to())==0,"0x8b mask 8 accepted");check(ext.includeDynamics==on,"DoDynamicVsDynamicCollision sets detector +4");};
        const auto walkInto=[&](double& t,uint64_t g){auto* b=sim.body(g);b->controller->moving=true;b->controller->pushDir={0,0,-1};phys::Simulation::wake(*b);
            for(int i=0;i<100;++i){t+=0.04;sim.run(t);b->controller->moving=true;}return phys::fvec(b->cur);};
        double t=0.04;sim.run(t);
        // (A) flag 0 (the detector default): a character walks through another one
        character(10,{0,0,0},true);character(11,{0,0,-3},false);
        auto p=walkInto(t,10);check(p[2]<-5.f,"flag 0: characters pass through each other (013d9160 default)");
        // (B) flag 1 (what the client sends): body blocking
        dvd(true);sim.removeBody(10);ext.bodyRemoved(10);character(10,{0,0,0},true);
        p=walkInto(t,10);std::cout<<"dynamic-vs-dynamic: walker stopped at z "<<p[2]<<" (other player at -3)\n";
        check(p[2]>-2.2f && p[2]<-1.f,"flag 1: the walker is stopped by the other character (spheres 0.45 + 0.45)");
        // (C) attached pair (rider on its mount): never blocked by each other
        parents[11]=10;sim.removeBody(10);ext.bodyRemoved(10);character(10,{0,0,0},true);
        p=walkInto(t,10);check(p[2]<-5.f,"flag 1: a body attached to the mover (rider / mount) does not block it");
        parents.clear();
        // (D) a character dropped on top of a mount (after a dismount) walks off it, never stuck there
        {phys::Body m;m.guid=20;m.type=phys::type_bits::mount;m.cur=m.next=phys::fixOf({30,0,30});m.spheres={{{0,1.1f,0},1.1f}};m.boundCenter={0,1.1f,0};m.boundRadius=1.1f;m.streamControlled=true;sim.addBody(m);}
        character(21,{30,2.25f,30},true);
        {double t0=t;for(int i=0;i<10;++i){t+=0.04;sim.run(t);}(void)t0;}
        const float onTop=phys::fvec(sim.body(21)->cur)[1];
        auto* rider=sim.body(21);rider->controller->moving=true;rider->controller->pushDir={0,0,-1};phys::Simulation::wake(*rider);
        for(int i=0;i<100;++i){t+=0.04;sim.run(t);rider->controller->moving=true;}
        p=phys::fvec(rider->cur);std::cout<<"dismount on top of a mount: y "<<onTop<<" -> walked to z "<<p[2]<<" y "<<p[1]<<"\n";
        check(onTop>1.f,"a character above a mount lands on the mount (it blocks with the flag on)");
        check(p[2]<27.f && p[1]<.2f,"... and walks off it to the ground (not stuck on top)");
        {   // (D2) released at the seat, INSIDE the mount's sphere (the relation pose): moving away is always allowed
            phys::Body m;m.guid=22;m.type=phys::type_bits::mount;m.cur=m.next=phys::fixOf({60,0,60});m.spheres={{{0,1.1f,0},1.1f}};m.boundCenter={0,1.1f,0};m.boundRadius=1.1f;m.streamControlled=true;sim.addBody(m);
            character(23,{60,1.2f,60},true);auto* r2=sim.body(23);r2->controller->moving=true;r2->controller->pushDir={0,0,-1};
            for(int i=0;i<100;++i){t+=0.04;sim.run(t);r2->controller->moving=true;}
            const auto q=phys::fvec(r2->cur);std::cout<<"dismount inside the mount sphere: walked to z "<<q[2]<<" y "<<q[1]<<"\n";
            check(q[2]<57.f,"a character released inside the mount's sphere walks out of it");
            sim.removeBody(23);ext.bodyRemoved(23);
        }
        // (E) scheme swaps on a character under the 1.3 m ceiling
        character(30,{10,0,10},false);sim.body(30)->streamControlled=false;
        const std::string crouch="alfar_f_crouch.static.sfspherecollectioncollisionscheme.sfc",stand="alfar_f.static.SFSPHERECOLLECTIONCOLLISIONSCHEME.sfc";
        const auto swap=[&](uint64_t g,const std::string& name,bool forced,bool& is){
            px::P1400_hal h;h.bT=g;h.ada=900;h.hQn=name;h.hQo=name;h.hQp=std::string("dummy.sfc");h.hQm=forced;posted.clear();const int32_t r=request(h.to());
            is=false;for(const auto& rec:posted)if(rec->id==px::P1401_oc::kId){const auto o=px::P1401_oc::from(*rec);is=o.IS;check(o.cW==r,"0x579 carries the result");}
            return r;
        };
        bool is=false;
        check(swap(30,crouch,false,is)==0 && is && sim.body(30)->spheres.size()==2 && std::fabs(sim.body(30)->spheres[1].c[1]-.7f)<1e-4f,"crouch scheme applied (spheres 0.45 / 0.70)");
        check(swap(30,stand,false,is)==-1 && !is && std::fabs(sim.body(30)->spheres[1].c[1]-.7f)<1e-4f,"standing up under the ceiling is refused (01334800: something above), crouch kept");
        check(swap(30,stand,true,is)==0 && is && std::fabs(sim.body(30)->spheres[0].c[1]-1.09f)<1e-4f,"a forced swap ignores the fit test");
        check(swap(10,crouch,false,is)==0 && is && swap(10,stand,false,is)==0 && is,"crouch and stand up again in the open: both swaps fit (floor and walls never refuse)");
        check(swap(10,stand,false,is)==0 && is,"a swap to the current scheme is answered IS 1");
        check(swap(10,"no_such_scheme.static.sfspherecollectioncollisionscheme.sfc",true,is)==-5 && !is,"an unknown scheme file: -5, IS 0 (01296b20 failed)");
        check(swap(10,"human_fighter_m_dead.static.sfaabbtreecollisionscheme.sfc",true,is)==0 && is && sim.body(10)->spheres.size()==2,"a mesh scheme is acknowledged, spheres kept");
        check(swap(77,crouch,true,is)==-5 && !is,"an unknown object: -5");
        bool mountIs=false;check(swap(20,"aaa_mount_collscheme_dead.static.SFSPHERECOLLECTIONCOLLISIONSCHEME.sfc",true,mountIs)==0 && mountIs && sim.body(20)->spheres.size()==3 && sim.body(20)->spheres[0].c[1]<.31f,
            "dead mount (ber.KP, forced): the low 3-sphere dead scheme replaces the standing sphere");
        // the dead mount is low now: a walker steps over its old standing shape height
        sim.removeBody(21);ext.bodyRemoved(21);
        check(swap(11,"aaa_character_collscheme_dead.static.sfspherecollectioncollisionscheme.sfc",true,is)==0 && is && sim.body(11)->spheres.size()==3,"dead character scheme applied");
    }
    std::cout<<checks<<" native physics extension checks passed\n";return 0;
}
int main(){try{return run();}catch(const std::exception& e){std::cerr<<"FAIL native physics extension: "<<e.what()<<std::endl;return 1;}}
