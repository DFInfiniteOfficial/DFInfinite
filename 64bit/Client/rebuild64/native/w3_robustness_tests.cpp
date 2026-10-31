// audit3 W3-A / W3-B unit tests (no window, no device): module tick guard (L3-01), animation exception sources (L3-02),
// lost-device gate (L3-04 minimal), dx11 -> d3d9 fallback helper (L3-03). Reads the shipped goblin mesh/animations only.
#include "actor_track_mixer.hpp"
#include "asset_io.hpp"
#include "static_mesh.hpp"
#include "middleware/module_tick_guard.hpp"
#include "middleware/device_lost_gate.hpp"
#include "middleware/render_fallback.hpp"
#include <cmath>
#include <cstring>
#include <iostream>
#include <limits>
#include <memory>
#include <stdexcept>
#include <vector>
#include "df64_paths.hpp"
using namespace df64;
namespace {
int failures=0;
void check(bool ok,const char* what){std::cout<<(ok?"PASS ":"FAIL ")<<what<<"\n";if(!ok)++failures;}
template<class F>bool throws(F f){try{f();}catch(const std::exception&){return true;}return false;}

struct FakeClock {int tick=0;};
struct FakeModule {
    std::string name_;bool throwing=false,throwUnknown=false;int ticks=0;
    const std::string& name()const{return name_;}
    void tick(const FakeClock&){++ticks;if(throwUnknown)throw 7;if(throwing)throw std::runtime_error("fake module failure");}
};

void moduleGuard(){
    std::vector<std::unique_ptr<FakeModule>> modules;
    for(const char* n:{"Client","Bad","Java","Engine"}){auto m=std::make_unique<FakeModule>();m->name_=n;modules.push_back(std::move(m));}
    modules[1]->throwing=true;
    mw::ModuleTickGuard guard(5);FakeClock clock;
    int first=0,marks=0;std::string firstName,firstWhat;
    std::vector<mw::ModuleTickGuard::Verdict> verdicts;
    for(int i=0;i<10;++i)verdicts.push_back(guard.tick(modules,clock,[&](const std::string& n,const std::string& w){++first;firstName=n;firstWhat=w;},[&](const std::string&){++marks;}));
    check(first==1&&firstName=="Bad"&&firstWhat=="fake module failure","a module that throws every tick is reported once");
    check(modules[0]->ticks==10&&modules[2]->ticks==10&&modules[3]->ticks==10,"modules after the failing one still tick every frame");
    check(marks==40,"profile mark after every module, failed or not");
    check(verdicts[0]==mw::ModuleTickGuard::Verdict::failed&&verdicts[3]==mw::ModuleTickGuard::Verdict::failed,"failed ticks below the limit only report");
    check(verdicts[4]==mw::ModuleTickGuard::Verdict::requestShutdown,"N consecutive failed ticks request shutdown");
    check(verdicts[9]==mw::ModuleTickGuard::Verdict::forceShutdown,"2N consecutive failed ticks force asShutdown");
    modules[1]->throwing=false;
    check(guard.tick(modules,clock,[&](const std::string&,const std::string&){++first;},[](const std::string&){})==mw::ModuleTickGuard::Verdict::ok&&guard.consecutive()==0,"a clean tick resets the streak");
    modules[3]->throwUnknown=true;
    guard.tick(modules,clock,[&](const std::string& n,const std::string& w){++first;firstName=n;firstWhat=w;},[](const std::string&){});
    check(first==2&&firstName=="Engine"&&firstWhat=="unknown exception","a non-std exception is caught and reported");
    check(guard.failures(1)==10&&guard.failures(3)==1,"per-module failure counters");
}

void animation(){
    const auto mesh=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(df64path::data()/L"mesh/sfa/goblin_fighter.sfam")));
    auto bytes=readAsset(df64path::data()/L"mesh/sfa/goblins.sfas");
    const auto original=std::make_shared<const AnimationSet>(readAnimation(bytes));
    // First clip header starts after magic, version and the clip count; its duration is the f64 at +136.
    const size_t durationAt=12+136;double d=0;std::memcpy(&d,bytes.data()+durationAt,8);
    check(d==original->clips[0].duration&&d>0,"located the first clip duration in the SFAS bytes");
    auto nanBytes=bytes;const double nan=std::numeric_limits<double>::quiet_NaN();std::memcpy(nanBytes.data()+durationAt,&nan,8);
    check(throws([&]{(void)readAnimation(nanBytes);}),"a NaN clip duration is rejected at load (was accepted)");
    auto zeroBytes=bytes;const double zero=0;std::memcpy(zeroBytes.data()+durationAt,&zero,8);
    const auto zeroSet=std::make_shared<const AnimationSet>(readAnimation(zeroBytes));
    const auto& clip=zeroSet->clips[0];check(clip.duration==0,"a zero-length clip still loads");
    ActorClipLibrary library;library.add(std::shared_ptr<const AnimationClip>(zeroSet,&clip));
    ActorTrackMixer mixer(mesh,library);
    const std::string name=animationName(clip.header);
    bool partial=clip.tracks.size()!=mesh->bones.size();
    ActorTrackRequest setup;setup.mask=track_mask::priority|track_mask::speed|track_mask::weight|track_mask::enable|track_mask::setName;
    setup.priority=2;setup.setName=name;setup.enabled=true;setup.track=0;setup.speed=1;setup.weight=1;
    check(mixer.apply(setup)==0&&mixer.track(0).clip!=nullptr,"zero-length clip bound to track 0");
    check(!throws([&]{mixer.advanceTo(0.5);mixer.advanceTo(1.0);}),"advancing a zero-length clip does not throw (threw every frame)");
    check(mixer.track(0).position==0,"a zero-length clip keeps position 0 (static pose)");
    std::vector<ActorMatrix> pose;
    check(!throws([&]{pose=mixer.pose();}),"a zero-length clip samples (threw every frame)");
    if(!partial){const auto& source=original->clips[0];check(pose==sampleFullActorPose(*mesh,source,0),"zero-length clip pose == the clip's first key");}
    else std::cout<<"note: first clip is partial, first-key comparison skipped\n";
    check(throws([&]{(void)sampleCompressedBone(clip.tracks[0],0,0);}),"the original-law kernel still rejects duration 0 for direct callers");
    ActorTrackRequest bad;bad.track=0;bad.mask=track_mask::playback;bad.playback=5;
    check(throws([&]{mixer.apply(bad);}),"an out-of-range playback value is refused");
    check(mixer.track(0).playback==0,"the refused playback value is not stored");
    ActorTrackRequest good=bad;good.playback=2;
    check(mixer.apply(good)==0&&mixer.track(0).playback==2,"a valid playback value is stored");
    check(!throws([&]{mixer.advanceTo(1.5);}),"later advances keep working after a refused playback");
}

void lostGate(){
    mw::DeviceLostGate gate;
    check(mw::DeviceLostGate::parseSimulate(nullptr)==-1&&mw::DeviceLostGate::parseSimulate("")==-1&&mw::DeviceLostGate::parseSimulate("x")==-1&&mw::DeviceLostGate::parseSimulate("-3")==-1,"DF64_TEST_DEVICE_LOST rejects junk");
    gate.simulateFrom=mw::DeviceLostGate::parseSimulate("120");check(gate.simulateFrom==120,"DF64_TEST_DEVICE_LOST=120 parsed");
    check(!gate.lost(false,119)&&gate.lost(false,120)&&gate.lost(false,5000)&&gate.lost(true,0),"simulated loss from frame 120; a real loss always counts");
    mw::DeviceLostGate off;check(!off.lost(false,1000000),"no hook: only the backend decides");
    // A world-frame stand-in in the new order: level tick first, then the lost check (mw_world.cpp frame / frameDx11).
    uint64_t levelTicks=0,drawn=0;int announced=0,counters=0;std::string message;
    for(uint64_t frame=1;frame<=2000;++frame){
        ++levelTicks;
        if(gate.lost(false,frame)){gate.lostFrame(true,[&](const std::string& t){++announced;message=t;},[&](const std::string&){++counters;});continue;}
        ++drawn;
    }
    check(drawn==119,"frames before the simulated loss are drawn");
    check(levelTicks==2000&&gate.levelTicksWhileLost==1881,"the level tick keeps running on every lost frame");
    check(announced==1&&message.find("restart the client")!=std::string::npos,"the restart prompt is shown once");
    check(counters==static_cast<int>(1881/mw::DeviceLostGate::kReportEvery),"the lost counter is logged every kReportEvery frames");
}

enum class Kind {D3D9,DX11};
void fallback(){
    std::vector<Kind> made;std::string logged;
    auto make=[&](Kind k){made.push_back(k);if(k==Kind::DX11)throw std::runtime_error("no feature level 11_0");return std::make_unique<int>(9);};
    Kind kind=Kind::DX11;
    auto world=mw::createWithD3D9Fallback(kind,Kind::DX11,Kind::D3D9,make,[&](const std::string& w){logged=w;});
    check(world&&*world==9&&kind==Kind::D3D9,"dx11 start failure: built again with d3d9, kind reports d3d9");
    check(made.size()==2&&made[0]==Kind::DX11&&made[1]==Kind::D3D9,"exactly one retry");
    check(logged.find("no feature level 11_0")!=std::string::npos,"the dx11 error is logged");
    made.clear();kind=Kind::D3D9;
    check(throws([&]{(void)mw::createWithD3D9Fallback(kind,Kind::DX11,Kind::D3D9,[&](Kind k){made.push_back(k);if(k==Kind::D3D9)throw std::runtime_error("d3d9 down");return std::make_unique<int>(1);},[](const std::string&){});})&&made.size()==1,"a d3d9 failure propagates, no retry");
    made.clear();kind=Kind::DX11;
    auto ok=mw::createWithD3D9Fallback(kind,Kind::DX11,Kind::D3D9,[&](Kind k){made.push_back(k);return std::make_unique<int>(11);},[](const std::string&){});
    check(ok&&*ok==11&&kind==Kind::DX11&&made.size()==1,"a working dx11 start is untouched");
}
}
int main(){
    try{moduleGuard();animation();lostGate();fallback();}
    catch(const std::exception& e){std::cout<<"FAIL exception: "<<e.what()<<"\n";return 2;}
    std::cout<<(failures?"FAILED ":"OK ")<<failures<<"\n";return failures?1:0;
}
