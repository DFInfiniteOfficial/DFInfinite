// RESEARCH CANDIDATE ONLY: unbuilt/unrouted; physical/render ordering still needs recovery.
#pragma once
//012d4fd0 ground projection shared by sample insertion and physical/render poses.
// Rendering/simulation remain separate; this does not change the stream clock.
#include "physics_sim.hpp"
namespace df64::phys {
class StreamProjection {
    Fix3 previousRaw_{};
public:
    float start=.8f,distance=.8f,minMovement=.15f;
    static constexpr uint32_t ignoreTypes=0xd20de;
    template<class Cast> bool apply(Fix3& position,Cast&& cast){
        if(!std::isfinite(start)||!std::isfinite(distance)||!std::isfinite(minMovement)||distance<0)return false;
        if(fixLength(fsub(position,previousRaw_))<minMovement)return false;
        previousRaw_=position; // Recorded before the ray, including misses.
        const auto origin=fvec(fadd(position,fixOf({0,start,0})));
        const auto hit=cast(origin,V3{0,-1,0},distance,ignoreTypes);
        if(!hit||!(*hit>0&&*hit<distance))return false;
        const auto delta=fixOf({0,start-*hit,0});
        for(size_t axis=0;axis<3;++axis)position[axis]=std::clamp(wrapAdd(position[axis],delta[axis]),-0x3fffffff,0x3fffffff);
        return true;
    }
};
}
