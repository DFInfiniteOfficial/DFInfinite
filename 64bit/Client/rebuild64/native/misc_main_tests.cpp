#include "misc_integration.hpp"
#include "proxy_structs.gen.hpp"
#include <cmath>
#include <iostream>
using namespace df64;
int main(){try{
    int checks=0;auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
    auto near=[](float a,float b){return std::abs(a-b)<.0001f;};
    std::vector<mw::Record> posts;std::array<float,3> position{0,0,0};std::array<float,4> rotation{0,0,0,1};
    misc::MiscHost host;host.post=[&](const mw::Record& r){posts.push_back(r);};host.newGuid=[](uint64_t){return uint64_t(31);};
    host.camera=[](uint64_t g)->std::optional<misc::MiscCamera>{if(g!=10)return {};misc::MiscCamera c;c.eye={10,20,30};c.nearPlane=.25f;c.farPlane=380;c.active=true;return c;};
    host.viewport=[](){return std::array<int,2>{640,480};};
    host.objectPose=[&](uint64_t g,auto& p,auto& q){if(g!=20)return false;p=position;q=rotation;return true;};
    host.place=[&](uint64_t g,const auto& p,const auto& q){if(g!=20)return false;position=p;rotation=q;return true;};
    misc::MiscRequests requests(std::move(host));
    mw::px::P111_kfx camera;camera.ada=100;camera.GUID=101;camera.anu=10;camera.kpM=3;camera.erQ=320;camera.erR=240;
    check(requests.dispatch(*camera.to(),0)&&posts.size()==1&&posts.back().id==0xbf,"one typed camera reply");
    auto c=mw::px::P191_cwr::from(posts.back());
    check(c.cW==0&&c.ada==100&&c.pt==101&&c.Active,"camera routing and result");
    check(c.Position&&near(c.Position->x,10)&&near(c.Position->y,20)&&near(c.Position->z,30),"camera position");
    check(c.efm&&c.efn&&c.efo&&c.efp&&c.efm->size()==16&&c.efn->size()==16&&c.efo->size()==16&&c.efp->size()==16,"all four camera matrices");
    check(c.efq&&c.efr&&near(c.efr->x,10)&&near(c.efr->y,20)&&near(c.efr->z,30),"ray origin uses inverse view");
    check(c.efs&&near(c.efs->x,0)&&near(c.efs->y,0)&&near(c.efs->z,1),"center crosshair ray");
    camera.erQ=640;requests.dispatch(*camera.to(),0);c=mw::px::P191_cwr::from(posts.back());check(c.efs&&c.efs->x>0&&near(c.efs->z,1),"off-center ray remains unnormalized");
    camera.anu=999;const auto before=posts.size();requests.dispatch(*camera.to(),0);c=mw::px::P191_cwr::from(posts.back());check(posts.size()==before+1&&c.cW==-5&&c.pt==101,"missing camera still replies");
    mw::px::P168_fpt timer;timer.ada=100;timer.GUID=200;timer.bT=20;timer.dt=30;timer.gmy=1|0x800|0x10;timer.gmz=true;timer.gmA=2;timer.gmC=mw::Vec3{4,0,0};timer.awP=true;
    requests.dispatch(*timer.to(),0);auto receipt=mw::px::P222_om::from(posts.back());check(posts.back().id==0xde&&receipt.cW==0&&receipt.ckF==30&&receipt.pt==200&&requests.activeTimers()==1,"timer creation receipt");
    requests.tick(1,1);check(near(position[0],2)&&near(rotation[3],1),"timer halfway position and rotation");requests.tick(2,1);check(near(position[0],4),"timer endpoint");
    timer.gmy=2|0x800|0x10;timer.gmC=mw::Vec3{8,0,0};timer.gmA=4;requests.dispatch(*timer.to(),2);requests.tick(3,2);check(near(position[0],4),"timer update resets interpolation clock");
    timer.gmy=0x8000;requests.dispatch(*timer.to(),3);receipt=mw::px::P222_om::from(posts.back());check(requests.activeTimers()==0&&receipt.ckF==30&&receipt.cW==0,"timer deletion retains last created GUID in receipt");
    timer.awP=false;timer.jse=true;requests.dispatch(*timer.to(),3);receipt=mw::px::P222_om::from(posts.back());check(receipt.cW==-5&&receipt.pt==200,"conditional missing timer reply");
    timer.gmy=1;timer.V=true;timer.bT=20;requests.dispatch(*timer.to(),3);check(requests.activeTimers()==1,"generated timer create");timer.gmy=0x8000;timer.dt=31;timer.awP=true;requests.dispatch(*timer.to(),3);receipt=mw::px::P222_om::from(posts.back());check(receipt.ckF==31&&receipt.cW==0&&requests.activeTimers()==0,"generated timer GUID used on deletion");
    timer.bT=999;timer.gmy=1;requests.dispatch(*timer.to(),3);receipt=mw::px::P222_om::from(posts.back());check(receipt.cW==-5&&requests.activeTimers()==0,"missing object create failure replies");
    std::cout<<checks<<" misc main integration checks passed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
