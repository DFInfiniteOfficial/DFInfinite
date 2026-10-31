#include "legacy_weather_state.hpp"
#include <iostream>
using namespace df64::legacy_weather;
namespace {int checks=0;void check(bool v,const char* message){++checks;if(!v)throw std::runtime_error(message);}bool same(const Rect& a,const Rect& b){return a.x0==b.x0&&a.z0==b.z0&&a.x1==b.x1&&a.z1==b.z1;}}
int main(){try{
    Bounds old{{-10,-5,-10},{10,5,10}},next=old;
    check(same(exposedStrips({},old).first,{-10,-10,10,10}),"first fill whole footprint");
    next.lo[0]+=2;next.hi[0]+=2;auto s=exposedStrips(old,next);
    check(same(s.first,{10,-10,12,10})&&same(s.first,s.second),"east exposed strip");
    next=old;next.lo[0]-=2;next.hi[0]-=2;s=exposedStrips(old,next);check(same(s.first,{-12,-10,-10,10}),"west strip");
    next=old;next.lo[2]+=3;next.hi[2]+=3;s=exposedStrips(old,next);check(same(s.first,{-10,10,10,13}),"north strip");
    next=old;next.lo[2]-=3;next.hi[2]-=3;s=exposedStrips(old,next);check(same(s.first,{-10,-13,10,-10}),"south strip");
    next={{-8,-5,-7},{12,5,13}};s=exposedStrips(old,next);
    check(same(s.first,{-8,10,12,13})&&same(s.second,{10,-7,12,13}),"diagonal strips overlap original corner instead of area-weighting");
    check(s.scratch.lo==Vec3{-8,-5,-7}&&s.scratch.hi==Vec3{10,5,10},"diagonal scratch overlap");
    next={{30,-5,30},{50,5,50}};check(same(exposedStrips(old,next).first,footprint(next)),"teleport/disjoint whole footprint");
    next={{-2,-2,-2},{2,2,2}};check(same(exposedStrips(old,next).first,footprint(next)),"contained resize whole footprint");
    next={{-20,-20,-20},{20,20,20}};check(same(exposedStrips(old,next).first,footprint(next)),"containing resize whole footprint");
    Parameters p;p.position={0,10,0};p.extent={10,5,10};p.rays=5;RayField field;size_t draws=0;
    auto rng=[&](){++draws;return 0u;};field.refill(p,rng);
    check(field.lines().size()==3&&draws==15,"no-collision original +2 counter, exactly five CRT draws per actual ray");
    check(field.lines()[0].start==Vec3{-10,14.5f,-10}&&!field.lines()[0].hit,"top origin uses center plus .9 extent; no fabricated hit");
    draws=0;p.position[0]=1;field.refill(p,rng);check(field.lines().size()==3&&draws==15,"miss sentinel rays are removed on next movement");
    field.clear();p.position={0,10,0};p.collision=true;size_t queries=0;
    auto hit=[&](const Vec3& origin,const Vec3& dir,float length)->std::optional<float>{++queries;check(origin[1]==14.5f&&dir==Vec3{0,-1,0}&&length==10,"original collision origin/direction/range");return 5.f;};
    field.refill(p,rng,hit);check(field.lines().size()==5&&queries==5,"collision-enabled emits requested ray count");
    check(field.lines()[0].hit==std::optional<Vec3>{Vec3{-10,9.5f,-10}},"actual collision ray parameter controls endpoint");
    queries=0;draws=0;p.position[0]=-1;field.refill(p,rng,hit);check(queries==0&&draws==0&&field.lines().size()==5,"existing hit rays retained in new half-open bounds");
    p.position[0]=-20;queries=0;field.refill(p,rng,hit);check(queries==5,"upper boundary excluded and replaced");
    p.updateAll=true;queries=0;field.refill(p,rng,hit);check(queries==5,"update-all clears rather than retaining rays");
    p.updateAll=false;p.rays=2;queries=0;field.refill(p,rng,hit);check(field.lines().size()==5&&queries==0,"original does not trim retained rays after count decrease");
    bool rejected=false;try{field.refill(p,rng);}catch(const std::invalid_argument&){rejected=true;}check(rejected,"collision mode requires real host callback");
    check(field.lines().size()==5,"invalid callback rejected before mutation");
    p.rays=16384;rejected=false;try{field.refill(p,rng,hit);}catch(const std::invalid_argument&){rejected=true;}check(rejected,"bounded allocation");
    // Every compass direction preserves the precise exposed XZ domain.
    for(int x=-9;x<=9;++x)for(int z=-9;z<=9;++z){if(!x&&!z)continue;next=old;next.lo[0]+=static_cast<float>(x);next.hi[0]+=static_cast<float>(x);next.lo[2]+=static_cast<float>(z);next.hi[2]+=static_cast<float>(z);s=exposedStrips(old,next);
        for(const auto& r:{s.first,s.second})check(r.x0>=next.lo[0]&&r.x1<=next.hi[0]&&r.z0>=next.lo[2]&&r.z1<=next.hi[2]&&r.x0<=r.x1&&r.z0<=r.z1,"strip domain in moved bounds");
    }
    Simulation simulation;Parameters update;update.extent={1,1,1};update.rays=1;update.direction={0,-1,0};update.updateAll=true;
    size_t updates=0;auto randomUpdate=[&]{++updates;return 0u;};
    check(simulation.update(update,true,.5f,Wind{{2,0,0},1},randomUpdate),"first weather position refills");
    check(simulation.direction()==Vec3{.5f,-.5f,0},"original wind blend is not normalized");
    const auto birthDraws=updates;
    check(!simulation.update(update,true,.5f,Wind{{0,0,2},1},randomUpdate)&&updates==birthDraws,"stationary wind change caches direction without refilling even with update-all");
    update.position[0]=.1f;simulation.update(update,true,.5f,Wind{{0,0,2},1},randomUpdate);
    check(simulation.direction()==Vec3{.5f,-.5f,0},"unit/raw cached wind change consumed while stationary, original no later blend");
    update.position[0]=.2f;simulation.update(update,true,.5f,Wind{{0,0,3},2},randomUpdate);
    check(simulation.direction()==Vec3{0,0,1},"wind speed multiplies max lerp before interpolation");
    simulation.startingDirection({0,-1,0});check(simulation.direction()==Vec3{0,-1,0},"explicit same-value direction setter resets wind blend");
    std::cout<<"PASS "<<checks<<" recovered weather ray/strip/state checks\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
