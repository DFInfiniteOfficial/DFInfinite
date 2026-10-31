#pragma once
#include "legacy_weather_model.hpp"
namespace df64::legacy_weather {
struct Wind {Vec3 direction{};float speed=0;};
class Simulation {
    RayField rays_;std::optional<Vec3> lastPosition_;Vec3 lastAuthored_{},effective_{0,-1,0},cachedWind_{};
public:
    const RayField& rays()const{return rays_;}
    const Vec3& direction()const{return effective_;}
    void startingDirection(const Vec3& value){lastAuthored_=effective_=value;}
    bool update(Parameters p,bool useWind,float windLerp,const std::optional<Wind>& wind,const Random15& random,const Collision& collision={}){
        validate(p);if(!std::isfinite(windLerp))throw std::invalid_argument("nonfinite weather wind lerp");
        if(wind){for(float x:wind->direction)if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather wind");if(!std::isfinite(wind->speed))throw std::invalid_argument("nonfinite weather wind speed");}
        if(!lastPosition_||p.direction!=lastAuthored_)startingDirection(p.direction);
        auto changed=[](const Vec3& a,const Vec3& b){for(size_t i=0;i<3;++i)if(std::abs(a[i]-b[i])>.000001f)return true;return false;};
        bool windChanged=false;
        if(useWind&&wind&&changed(cachedWind_,wind->direction)){cachedWind_=wind->direction;windChanged=true;}
        // 013dcff0 performs refill only in the changed-position block. The
        // UpdateAllLinesEveryFrame flag selects clear vs retention INSIDE it.
        if(lastPosition_&&!changed(*lastPosition_,p.position))return false;
        if(windChanged){
            const float n=std::sqrt(cachedWind_[0]*cachedWind_[0]+cachedWind_[1]*cachedWind_[1]+cachedWind_[2]*cachedWind_[2]);
            if(n>0)for(auto& x:cachedWind_)x/=n;
            const float factor=windLerp*wind->speed;
            for(size_t i=0;i<3;++i)effective_[i]=(cachedWind_[i]-p.direction[i])*factor+p.direction[i];
            // The original normalizes a temporary vector, NOT +1a8 direction.
        }
        p.direction=effective_;rays_.refill(p,random,collision);lastPosition_=p.position;return true;
    }
};
}
