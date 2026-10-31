#include "legacy_weather_geometry.hpp"
#include <iostream>
using namespace df64::legacy_weather;
namespace {int checks=0;void check(bool b,const char* message){++checks;if(!b)throw std::runtime_error(message);}bool close(float a,float b){return std::abs(a-b)<.00001f;}}
int main(){try{
    Ray ray;ray.start={.25f,10,.25f};ray.hit=Vec3{.25f,0,.25f};DrawParameters p;p.extent={10,10,10};p.scale={2,3};p.repeat={4,5};p.scroll={2,4};View v;v.time=.25;
    auto g=geometry({ray},p,v);check(g.main.size()==4&&g.impact.empty(),"rain one quad per ray");
    check(g.main[0].position==Vec3{-.75f,13,.25f}&&g.main[1].position==Vec3{1.25f,13,.25f},"top offsets around ray origin");
    check(g.main[2].position==Vec3{-.75f,0,.25f}&&g.main[3].position==Vec3{1.25f,0,.25f},"bottom offsets around actual roof/terrain hit");
    check(g.main[0].uv==Vec2{1.5f,3}&&g.main[3].uv==Vec2{5.5f,8},"original repeating UV scroll phase");
    p.impact=true;p.impactStartScale={2,4};p.impactEndScale={6,8};p.impactStart={1,0,0,1};p.impactEnd={0,1,0,0};p.impactLife=.5f;
    g=geometry({ray},p,v);check(g.impact.size()==4,"contact emits impact quad");
    check(g.impact[0].color==0xbfbf4000u,"impact phase multiply and original saturated rounded ARGB");
    check(g.impact[0].position==Vec3{-1.25f,3.5f,.25f},"impact camera-facing vertical placement law");
    p.impactLife=2;g=geometry({ray},p,v);check(g.impact[0].color==0xffff0000u,"impact life is multiplier, not inverse lifetime");
    ray.hit.reset();g=geometry({ray},p,v);check(g.impact.empty(),"misses never fabricate impacts");check(g.main[2].position[1]==0,"miss bottom uses direction times corresponding extent");
    p.usage=1;p.perLine=3;p.swingFrequency=1;g=geometry({ray},p,v);check(g.main.size()==12&&g.impact.empty(),"per-line sprites, impacts only for line mode");
    check(close(g.main[0].position[1],3.25f)&&close(g.main[4].position[1],9.75f),"particle phase and full ray distance plus sprite height");
    check(g.main[0].uv==Vec2{0,0}&&g.main[3].uv==Vec2{4,5},"sprite repeat does not use rain scroll");
    p.usage=0;p.swingFrequency=2;p.swingRadius=4;g=geometry({ray},p,v);const auto delta=sub(g.main[0].position,Vec3{-.75f,13,.25f});check(close(std::sqrt(delta[0]*delta[0]+delta[2]*delta[2]),2*std::sin(.25f)),"original sinusoidal phase-scaled swing amplitude");
    check(delta[0]<0&&delta[2]<0,"quaternion yaw axis signs");
    p.swingRadius=0;v.right={0,0,-1};v.up={0,1,0};g=geometry({ray},p,v);check(g.main[0].position==Vec3{.25f,13,1.25f},"camera-rotated quad corners");
    check(packedColor({-1,.5f,2,1})==0xff0080ffu,"safe original color clamp and +.5 truncation");
    p.usage=2;bool rejected=false;try{geometry({ray},p,v);}catch(const std::invalid_argument&){rejected=true;}check(rejected,"unknown original usage explicit rejection");
    p.usage=1;p.perLine=1024;std::vector<Ray> many(65,ray);rejected=false;try{geometry(many,p,v);}catch(const std::invalid_argument&){rejected=true;}check(rejected,"per-line geometry bounded before allocation");
    std::cout<<"PASS "<<checks<<" original weather geometry checks; no captured original image parity claim\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}

