#include "legacy_tracer_model.hpp"
#include <iostream>
#include <stdexcept>
using namespace df64::tracers;
int main()try{
    int checks=0;const auto check=[&](bool v,const char* why){++checks;if(!v)throw std::runtime_error(why);};
    const auto close=[](float a,float b){return std::abs(a-b)<.00001f;};
    Model m;m.resize(5);m.enabled=true;m.first={1,0,0};m.second={-1,0,0};m.start={1,0,0,.01f};m.end={0,0,1,.99f};
    m.upperStart=1;m.upperEnd=0;m.lowerStart=.5f;m.lowerEnd=.25f;const Q4 camera{0,0,0,1};
    m.initial({{0,0,0},camera},false);m.capture({{0,0,0},camera});m.update(1,1,camera);
    check(m.points().size()==2,"nonphysics path includes pose history plus current render head");
    auto vertices=m.vertices();check(vertices.size()==4,"two tracer pairs produce a triangle strip");
    check(vertices[0].position==V3{1,0,0}&&vertices[1].position==V3{-1,0,0},"original edge order upper then lower");
    check(vertices[0].colour==0x000000ff&&vertices[1].colour==0x400000ff,"oldest endpoint colour and independent upper/lower alpha");
    check(vertices[2].colour==0x80800080,"falloff is one-minus ordinal/count, not age or count-minus-one");
    m.update(1,100,camera);check(m.points().size()==2,"same render frame cannot append another head");
    m.capture({{2,0,0},camera});m.capture({{4,0,0},camera});m.update(2,2,camera);
    check(m.points().size()==5,"multiple position writes become ordered history without replacing prior tail");
    check(m.points()[2].upper[0]==3&&m.points()[3].upper[0]==5&&m.points()[4].upper[0]==5,"current render head follows captured pose writes");
    m.resize(3);check(m.points().size()==3&&m.points().front().upper[0]==3,"shrinking removes oldMax-minus-newMax oldest pairs");
    m.resize(8);check(m.points().size()==3,"growing preserves prior ribbon points");
    m.enabled=false;m.capture({{8,0,0},camera});m.update(3,3,camera);
    check(m.points().size()==3&&m.historyCount()==1&&m.vertices().empty(),"disabled tracer records poses but does not run render sampling");
    m.enabled=true;m.update(3,3,camera);check(m.points().back().upper[0]==9,"reenable consumes recorded poses");
    Model capacity;capacity.enabled=true;capacity.resize(4);
    for(int i=0;i<50;++i)capacity.capture({{static_cast<float>(i),0,0},camera});
    check(capacity.historyCount()==2,"original pose capture ring holds maxPoints-minus-two entries");
    capacity.update(1,0,camera);check(capacity.points().size()==3,"capture ring plus render head respects original capacity");
    Model spacing;spacing.enabled=true;spacing.resize(10);spacing.minDistance=1;
    spacing.capture({{0,0,0},camera});spacing.capture({{1,0,0},camera});check(spacing.historyCount()==1,"capture distance must be strictly greater than threshold");
    spacing.capture({{1.1f,0,0},camera});check(spacing.historyCount()==2,"capture accepts distance above threshold");
    spacing.update(1,0,camera);const auto count=spacing.points().size();spacing.capture({{1.2f,0,0},camera});spacing.update(2,.1,camera);
    check(spacing.points().size()==count&&close(spacing.points().back().upper[0],1.2f),"subthreshold current head replaces last pair rather than extending trail");
    Model oriented;oriented.enabled=true;oriented.resize(5);oriented.first={1,0,0};oriented.second={0,1,0};
    const Q4 yaw{0,.70710678f,0,.70710678f};oriented.capture({{10,20,30},yaw});oriented.update(1,0,camera);
    check(close(oriented.points().back().upper[0],10)&&close(oriented.points().back().upper[2],29),"object-local endpoints rotate with anchor");
    oriented.relationType=1;oriented.capture({{10,20,30},yaw});oriented.update(2,0,camera);
    check(oriented.points().back().upper==V3{11,20,30},"world-space endpoints ignore anchor rotation");
    oriented.faceCamera=true;oriented.capture({{10,20,30},camera});oriented.update(3,0,yaw);
    check(close(oriented.points().back().upper[2],29),"face-camera endpoints use camera rotation even in world-space mode");
    oriented.fallOff=false;oriented.start={.2f,.4f,.6f,0};oriented.upperStart=.8f;oriented.lowerStart=.1f;
    vertices=oriented.vertices();check(vertices.front().colour==0xcc336699&&vertices.back().colour==0x1a336699,"constant colours use edge alpha, not colour object's alpha");
    Model lifetime;lifetime.enabled=true;lifetime.resize(10);lifetime.initial({},true);lifetime.lifetime=1;
    lifetime.update(1,0,camera);lifetime.update(2,.1,camera);
    check(lifetime.points().size()==1,"original counterintuitive lifetime branch removes fresh front points");
    lifetime.update(3,2,camera);check(lifetime.points().size()==2,"original lifetime branch stops at expired front point");
    lifetime.capture({{3,0,0},camera});check(!lifetime.direct,"engine pose write changes direct relation to history sampling");
    Model limit;limit.enabled=true;limit.resize(1001);limit.capture({{1,2,3},camera});limit.update(1,0,camera);
    check(limit.points().empty()&&limit.historyCount()==0&&limit.vertices().empty(),"original renderer skips maxPoints above manager1000 limit; port bounds undrawn history too");
    for(int32_t size:{-1,0,1}){limit.resize(size);limit.capture({{1,2,3},camera});limit.update(2,0,camera);check(limit.vertices().empty(),"degenerate capacity cannot produce invalid geometry");}
    m.forgetHistory();check(m.points().empty()&&m.historyCount()==0,"anchor removal clears all owned history");
    std::cout<<checks<<" original tracer simulation/geometry checks passed\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
