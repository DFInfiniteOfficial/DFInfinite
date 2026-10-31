#pragma once
// Distance animation timer sample step (012f4960 [D]; reports/anim_movement/MOVEMENT_ANIM_REPORT.md 2.2).
// 0133bb20 -> 0133bc80 notifies every simulated body every frame (012e5780 notify=1 -> 012e7ce0 -> 012f4960): one lagged
// sample per frame stamp, moving or not (a still frame pushes a 0 sample; the advance keeps its 0.0001 minimum).
// onlyWhenMoved=true keeps the earlier "moved frames only" gate, used only with DF64_DISTANCE_TIMER_PHYSICAL=1.
#include "physics_sim.hpp"
#include <array>
#include <deque>
namespace df64::visual {
struct DistanceWindow {
    std::array<int32_t,3> previous{},observed{};
    std::deque<float> samples=std::deque<float>(10,0);
    void seed(const std::array<int32_t,3>& at){previous=observed=at;}
    // One lagged sample (observed - previous); sum = the window sum. onlyWhenMoved: false (no sample) on a still frame.
    bool sample(const std::array<int32_t,3>& current,int type,float& sum,bool onlyWhenMoved=true){
        if(onlyWhenMoved&&current==observed)return false;
        auto delta=phys::fsub(observed,previous);previous=observed;observed=current;if(type==1)delta[1]=0;
        samples.pop_front();samples.push_back(phys::fixLength(delta));sum=0;for(float s:samples)sum+=s;
        return true;
    }
};
}
