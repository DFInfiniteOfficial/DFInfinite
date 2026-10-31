#include "legacy_standard_requests.hpp"
#include "proxy_structs.gen.hpp"
#include <iostream>
#include <set>
using namespace df64;using namespace df64::mw;using namespace df64::legacy_particles;
int main(){try{
    int checks=0;auto check=[&](bool v,const char* m){++checks;if(!v)throw std::runtime_error(m);};
    std::vector<RecordPtr> replies;std::set<uint64_t> objects;bool retireFails=false;int inserts=0,textureCalls=0;
    StandardRequests system({[&](const Record& r){replies.push_back(std::make_shared<Record>(r));},[](uint64_t g){return g+1000;},
        [&](uint64_t g){++inserts;return objects.insert(g).second;},[&](uint64_t g){if(retireFails)return -7;objects.erase(g);return 0;},
        [&](const std::string& name){++textureCalls;return name=="original.dds";},[]{return 0u;}});
    px::P132_ces q;q.aYz=10;q.ada=20;q.GUID=30;q.V=true;q.awP=true;q.dBv=1;
    q.cww=mw::Vec3{0,-9,0};q.cwx=mw::Vec3{2,8,2};q.cwy=ColorRGBA{1,1,1,1};q.cwz=ColorRGBA{.1f,.1f,.1f,.1f};
    q.aAE=2;q.cwH=100;q.cwG=5;q.cwA=500;q.cwB=500;q.cwC=1.2f;q.cwF=1;q.cwJ=3.1415927f;q.cwK=6.2831855f;q.TextureName="original.dds";
    check(system.request(*q.to())==0,"standard create succeeds");check(system.find(1010)&&inserts==1,"assigned GUID inserted at original local origin");
    check(replies.size()==1&&replies[0]->id==0xd9,"correct Java awaited receipt family");auto reply=px::P217_cx::from(*replies.back());check(reply.ada==20&&reply.ckF==1010&&reply.pt==30&&reply.cW==0,"receipt GUIDs and status");
    q.aYz=1010;q.V=false;q.awP=false;q.jse=true;q.dBv=0x10;q.cww=mw::Vec3{1,-2,3};check(system.request(*q.to())==0,"gravity modify");check(replies.size()==1,"conditional receipt suppresses successful modify");check(system.find(1010)->emitter->parameters().gravity==legacy_particles::Vec3{1,-2,3},"gravity field applied");
    q.dBv=8|0x40000;q.TextureName="missing.dds";q.cwG=7;check(system.request(*q.to())==-5,"missing texture reassignment returns original failure");check(system.find(1010)->texture=="original.dds"&&system.find(1010)->emitter->parameters().emitPerFrame==7,"texture failure preserves texture but still applies following fields");
    check(replies.size()==2&&px::P217_cx::from(*replies.back()).cW==-5,"conditional failure reply delivered");
    q.dBv=0x40|4;q.Position.reset();q.cww.reset();check(system.request(*q.to())==0,"unused position and masks not interpreted as movement");
    system.step(0,0);check(system.find(1010)->emitter->size()==7,"typed request reaches recovered per-frame simulation");
    q.dBv=2|0x10;retireFails=true;check(system.request(*q.to())==-7,"engine retirement failure forwarded");check(!system.find(1010)->active&&system.find(1010)->emitter->size()==0,"failed retirement still stops original simulation first");
    retireFails=false;check(system.request(*q.to())==0&&!system.find(1010),"retirement clears owned state");check(system.request(*q.to())==-5,"missing object retirement explicit failure");
    q.aYz=40;q.dBv=1;q.TextureName="missing.dds";q.cww=mw::Vec3{0,-9,0};check(system.request(*q.to())==0,"create permits original empty texture resource fallback");check(!system.find(40)->textureLoaded,"missing creation texture remains explicit");
    q.aYz=50;q.aAE=0;const auto oldInserts=inserts;check(system.request(*q.to())==-1&&inserts==oldInserts,"invalid lifetime rejected before engine mutation");
    check(textureCalls>=3,"real texture service called for create and reassignment");
    std::cout<<"PASS "<<checks<<" original standard request/reply checks; main routing/drawing still disabled\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
