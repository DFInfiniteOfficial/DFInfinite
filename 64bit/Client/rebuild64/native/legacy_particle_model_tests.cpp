#include "legacy_particle_model.hpp"
#include <iostream>
#include <limits>
using namespace df64::legacy_particles;
namespace {int checks=0;void check(bool v,const char* m){++checks;if(!v)throw std::runtime_error(m);}bool close(float a,float b){return std::abs(a-b)<.00001f;}}
int main(){try{
    StandardParams p;p.emitPerFrame=2;p.angle1=p.angle2=0;size_t randomCalls=0;
    StandardEmitter e(p,[&]{++randomCalls;return 12345u;});e.step(0,1);
    check(e.size()==2&&randomCalls==4,"exact two CRT draws per birth, two emissions per frame");
    auto live=e.particles();check(live[0].position==Vec3{}&&live[0].velocity==Vec3{0,8,0}&&live[0].remaining==1,"new births are local origin with full life, even after large frame delta");
    p.emitPerFrame=0;e.configure(p);e.step(1,.5);live=e.particles();
    check(close(live[0].position[1],3.5f)&&close(live[0].velocity[1],-1),"original analytic constant acceleration");
    check(close(live[0].remaining,.75f),"remaining life integrates frame delta, not total age");
    p.gravity={0,0,0};p.emitColor={1,0,0,1};e.configure(p);e.step(2,.5);live=e.particles();
    check(close(live[0].position[1],16),"gravity modification recomputes all existing trajectories from birth");
    check(live[0].emitColor==Color{1,1,1,1},"existing particles retain birth colors after parameter changes");
    p.emitPerFrame=1;e.configure(p);e.step(2,0);live=e.particles();
    check(live.size()==3&&live.front().emitColor==Color{1,0,0,1}&&live.front().born==2,"newest-first list and new birth color");
    p.emitPerFrame=0;e.configure(p);e.step(4,2);check(e.size()==0,"expired particles removed and returned to pool");
    p.emitPerFrame=3000;p.maxInAction=5000;e.configure(p);e.step(4,0);
    check(e.size()==2048,"native hard capacity distinct from requested maximum");e.clear();check(e.size()==0,"pool clear");e.step(4,0);check(e.size()==2048,"all pool slots reusable without lifetime unique limit");
    StandardParams q;q.emitPerFrame=100;q.maxInAction=3;StandardEmitter limited(q,[]{return 0u;});limited.step(1,0);check(limited.size()==3,"requested active cap honored");
    q.emitPerFrame=0;limited.configure(q);limited.step(100,2);check(limited.size()==0,"fade expiration does not emit with zero per-frame count");
    q.emitPerFrame=1;StandardEmitter precision(q,[]{return 0u;});precision.step(100000000.25,0);q.emitPerFrame=0;precision.configure(q);precision.step(100000000.5,0);check(precision.particles()[0].born==100000000.f,"original float birth clock retained");
    bool rejected=false;q.fadeTime=0;try{limited.configure(q);}catch(const std::invalid_argument&){rejected=true;}check(rejected,"zero fade divisor rejected atomically");check(limited.parameters().fadeTime==2,"failed configure leaves prior valid parameters");
    rejected=false;try{e.step(0,std::numeric_limits<double>::quiet_NaN());}catch(const std::invalid_argument&){rejected=true;}check(rejected,"invalid clock rejected");
    std::cout<<"PASS "<<checks<<" recovered standard emitter checks; no game routing/drawing claimed\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}}
