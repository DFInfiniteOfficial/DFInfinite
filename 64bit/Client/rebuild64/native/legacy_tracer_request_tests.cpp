#include "legacy_tracer_requests.hpp"
#include "proxy_structs.gen.hpp"
#include "actor_object_requests.hpp"
#include "particle_system.hpp"
#include "tracer_dispatch_phase.hpp"
#include <iostream>
using namespace df64::tracers;using namespace df64::mw;
int main()try{
    int checks=0;const auto check=[&](bool v,const char* why){++checks;if(!v)throw std::runtime_error(why);};
    bool exists=true,retired=false;System system({[&](uint64_t guid)->std::optional<Anchor>{if(!exists||guid!=20)return std::nullopt;return Anchor{{{10,20,30},{0,0,0,1}},{-1,-2,-3,1,2,3},retired,true};},[](uint64_t id){return id+1000;}});
    px::P295_coi q;q.RelationGUID=10;q.ada=30;q.GUID=40;q.amv=20;q.dRw=1;q.Enabled=true;q.MaxNumberOfTracePoints=10;
    q.FirstPoint=Vec3{1,2,3};q.SecondPoint=Vec3{-1,-2,-3};q.TracerColorStart=ColorRGBA{.1f,.2f,.3f,.4f};q.TracerColorEnd=ColorRGBA{.5f,.6f,.7f,.8f};q.Scale=2;
    q.UpperTransparencyStart=.9f;q.UpperTransparencyEnd=.8f;q.LowerTransparencyStart=.7f;q.LowerTransparencyEnd=.6f;q.FallOff=true;
    uint64_t assigned=0;check(system.request(*q.to(),assigned)==0&&assigned==10,"ordinary original tracer create");
    check(system.entries().at(10).anchor==20&&!system.entries().at(10).model.direct,"active anchor selects captured-history path");
    check(system.entries().at(10).model.first==V3{2,4,6}&&system.entries().at(10).model.second==V3{-2,-4,-6},"creation applies authored endpoint scale");
    check(system.entries().at(10).model.start==std::array<float,4>{.4f,.3f,.2f,.1f},"original RGBA proxy order preserved");
    check(system.request(*q.to(),assigned)==-1,"duplicate tracer relation rejected");
    q.V=true;check(system.request(*q.to(),assigned)==0&&assigned==1010,"GUID callback assigns requested relation");q.V=false;
    q.dRw=4;q.Enabled=false;q.FirstPoint.reset();q.SecondPoint.reset();q.Offset.reset();q.TracerColorStart.reset();q.TracerColorEnd.reset();
    check(system.request(*q.to(),assigned)==0&&!system.entries().at(10).model.enabled,"modify reads no unused create-only vectors or colours");
    q.dRw=8|0x10|0x20;q.TracerColorStart=ColorRGBA{1,0,0,1};q.TracerColorEnd=ColorRGBA{1,1,0,0};q.FallOff=false;
    check(system.request(*q.to(),assigned)==0&&!system.entries().at(10).model.fallOff,"both colour ramps and falloff modify");
    q.dRw=0x80|0x100|0x200|0x400|0x800|0x1000|0x2000|0x4000|0x8000;
    q.MaxNumberOfTracePoints=7;q.UpperTransparencyStart=.1f;q.UpperTransparencyEnd=.2f;q.LowerTransparencyStart=.3f;q.LowerTransparencyEnd=.4f;
    q.dRx=1;q.FaceCamera=true;q.MinDistanceBetweenTracePoints=.5f;q.MaxTracerPointLifeTime=2;
    check(system.request(*q.to(),assigned)==0,"all remaining tracer scalar modifications");const auto& m=system.entries().at(10).model;
    check(m.maxPoints==7&&m.upperStart==.1f&&m.upperEnd==.2f&&m.lowerStart==.3f&&m.lowerEnd==.4f&&m.relationType==1&&m.faceCamera&&m.minDistance==.5f&&m.lifetime==2,"all scalar fields reach simulation");
    for(int mode=1;mode<=6;++mode){q.dRw=0x40;q.TracerCreationType=mode;q.Offset=Vec3{4,5,6};q.Scale=.5f;
        check(system.request(*q.to(),assigned)==0,"bounding-axis creation mode modifies endpoints");
        const size_t axis=static_cast<size_t>((mode-1)%3);const auto& actual=system.entries().at(10).model;
        V3 expectedFirst{},expectedSecond{};if(mode>=4)expectedFirst=expectedSecond={2,2.5f,3};
        expectedFirst[axis]-=.5f*static_cast<float>(axis+1);expectedSecond[axis]+=.5f*static_cast<float>(axis+1);
        check(actual.first==expectedFirst&&actual.second==expectedSecond,"bounding-axis endpoints use original local min/max and optional offset");}
    q.dRw=2|0x40;q.Offset.reset();check(system.request(*q.to(),assigned)==0&&!system.entries().count(10),"delete takes precedence over unsafe unused payload");
    check(system.request(*q.to(),assigned)==-5,"missing relation returns original failure");
    q.RelationGUID=50;q.dRw=1;q.TracerCreationType=1;q.Scale=1;q.TracerColorStart=ColorRGBA{1,1,1,1};q.TracerColorEnd=ColorRGBA{};retired=true;
    check(system.request(*q.to(),assigned)==0&&system.entries().at(50).model.direct,"retired anchor selects original direct path");
    system.capture(20,{{1,2,3},{0,0,0,1}});check(!system.entries().at(50).model.direct,"engine pose writes switch retired relation to history path");
    system.forget(20);check(system.entries().empty(),"anchor cleanup removes all owned tracer relations");
    exists=false;check(system.request(*q.to(),assigned)==-5,"missing anchor create explicitly fails");
    df64::ActorDispatch actors;df64::ActorObjectRequests objects(actors);std::vector<df64::ActorPlacement> observed;
    objects.insertEngineObject(70,{});objects.poseChanged([&](uint64_t id,const df64::ActorPlacement& p){check(id==70,"pose observer retains exact engine object GUID");observed.push_back(p);});
    check(objects.setFixed(70,{65536,131072,196608})&&observed.size()==1&&observed.back().position==V3{1,2,3},"physics position write reaches tracer observer");
    const Q4 yaw{0,.70710678f,0,.70710678f};check(objects.setFixedPose(70,{65536,131072,196608},yaw)&&observed.back().rotation==yaw,"physics rotation write reaches tracer observer");
    df64::ObjectMovementRequest move;move.objectGuid=70;move.mode=df64::move_modes::setAbsolute;move.position={4,5,6};
    check(objects.move(move)==0&&observed.back().position==V3{4,5,6},"Java absolute movement reaches tracer observer");
    const auto before=observed.size();move.position[0]=40000;check(objects.move(move)<0&&observed.size()==before,"rejected movement cannot create phantom trace sample");
    check(objects.retire(70)==0&&!objects.placement(70)&&objects.anyPlacement(70)&&objects.retired(70),"retired anchor remains available for original tracer creation");
    check(!objects.setFixed(70,{0,0,0})&&observed.size()==before,"physics cannot move or sample retired anchor");
    // Actual particle insertion + tracer request, deliberately reverse Java order.
    df64::ActorDispatch chainActors;df64::ActorObjectRequests chainObjects(chainActors);
    System chain({[&](uint64_t id)->std::optional<Anchor>{const auto* p=chainObjects.anyPlacement(id);if(!p)return std::nullopt;return Anchor{{p->position,p->rotation},{},false,false};},{}});
    chainObjects.poseChanged([&](uint64_t id,const df64::ActorPlacement& p){chain.capture(id,{p.position,p.rotation});});
    std::vector<Record> replies;df64::particles::ParticleSystem::Host host;
    host.post=[&](const Record& reply){replies.push_back(reply);};
    host.insert=[&](uint64_t id,const V3& p){if(chainObjects.exists(id))return false;chainObjects.insertEngineObject(id,{p,{0,0,0,1}});return true;};
    host.remove=[&](uint64_t id){df64::ObjectRemoveRequest remove;remove.objectGuid=id;remove.mode=2;const auto status=chainObjects.remove(remove);if(status==0)chain.forget(id);return status;};
    df64::particles::ParticleSystem particles(host);
    px::P297_euu particle;particle.aYz=90;particle.fCk=1;particle.GUID=91;particle.ada=92;particle.awP=true;
    particle.fCl=Vec3{2,3,4};particle.fCo=Vec3{};particle.fCp=Vec3{};particle.StartColor=particle.EndColor=ColorRGBA{1,1,1,1};
    particle.TextureName="particle_damage_cold_f01.dds";particle.ParticleLifeTime=2;particle.AnimationFrequency=2;particle.NumTextures=1;particle.NumParticles=1;
    q.RelationGUID=93;q.amv=90;q.dRw=1;q.Enabled=true;q.TracerCreationType=0;q.FirstPoint=Vec3{0,1,0};q.SecondPoint=Vec3{0,-1,0};q.Scale=1;
    std::vector<RecordPtr> batch{q.to(),particle.to()};std::vector<uint16_t> order;std::vector<int32_t> tracerResults;
    const auto apply=[&](const RecordPtr& r){order.push_back(r->id);if(r->id==295){uint64_t id=0;tracerResults.push_back(chain.request(*r,id));}else particles.dispatch(*r);};
    // Arrival-order control demonstrates the actual missing-anchor failure.
    uint64_t control=0;check(chain.request(*batch.front(),control)==-5,"nested trail fails before its real particle exists");
    df64::dispatchTracerPhase(batch,apply);
    check(order==std::vector<uint16_t>{297,295},"original particle phase precedes tracer phase despite reversed arrival");
    check(tracerResults==std::vector<int32_t>{0}&&chain.entries().at(93).anchor==90,"nested trail binds actual inserted particle anchor");
    check(replies.size()==1&&getInt(replies[0],static_cast<size_t>(replies[0].fieldIndex("cW")))==0,"actual particle completion succeeds before child relation completion");
    chain.entries().at(93).model.update(1,0,{0,0,0,1});check(!chain.entries().at(93).model.points().empty()&&chain.entries().at(93).model.points().back().upper==V3{2,4,4},"nested tracer starts from real parent placement");
    // Particle deletion occurs before relation deletion in the original phases;
    // purging its dependents must not leave an orphan or invent delete success.
    particle.fCk=2;q.dRw=2;batch={q.to(),particle.to()};order.clear();tracerResults.clear();df64::dispatchTracerPhase(batch,apply);
    check(!chainObjects.exists(90)&&!particles.owns(90)&&chain.entries().empty(),"particle removal releases child trail and engine anchor");
    check(tracerResults==std::vector<int32_t>{-5},"already purged relation reports original missing status");
    q.dRw=4;q.RelationGUID=200;auto first=q.to();q.dRw=2;auto second=q.to();batch={first,particle.to(),second};order.clear();std::vector<int32_t> masks;
    df64::dispatchTracerPhase(batch,[&](const RecordPtr& r){order.push_back(r->id);if(r->id==295)masks.push_back(px::P295_coi::from(*r).dRw);});
    check(order==std::vector<uint16_t>{297,295,295}&&masks==std::vector<int32_t>{4,2},"phase preserves relative order of tracer modifications and deletes");
    std::cout<<checks<<" original tracer request/field checks passed; main dispatch compiled separately; live acceptance remains independent\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
