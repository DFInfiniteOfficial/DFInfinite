// Compile-only check (never executed): the swim_physics.hpp entry points against the PATCHED physics_sim.hpp
// (Simulation hooks + stickAlong) and the Extensions hook wiring. Topic headers add their own instantiations in
// their *_requests.cpp (compiled with the same patched header).
#include "physics_ext.hpp"
namespace df64::swimcheck {
using namespace df64::phys;
struct NullLink final : EngineLink {
    bool pose(uint64_t,Fix3&,Q4&)const override{return false;}
    void setPosition(uint64_t,const Fix3&)override{}
};
void instantiate(){
    StaticScene scene;NullLink link;Simulation sim(scene,link);
    mw::physext::Extensions ext(sim,scene,mw::physext::Host{});
    Body b;swimdev::WaterInfo w;swimdev::SwimController s;swimdev::LadderController l;
    swimdev::waterQuery(scene,sim.settings(),b,w,swimdev::RiverUv{});
    swimdev::swimStep(s,b,w,0.04f,1.0);
    bool stable=false,rest=false;swimdev::swimRest(s,b,stable,rest);swimdev::ladderRest(b,stable,rest);
    swimdev::ladderStep(l,b,sim.settings().gravity,0.04f);
    (void)swimdev::ladderAlign(l,b,1.0);
    (void)sim.stickAlong(b,V3{0.0f,-1.0f,0.0f},0.2f);
    (void)swimdev::eulerOf(b.rotation);
    ext.frame(0.0);(void)sim.run(0.0);
}
}
