#pragma once
// Original third-person distance controller: 012d1110, 012d0ff0, 012d16f0.
// No renderer, wall clock, or physics backend dependency.
#include <algorithm>
#include <cmath>
namespace df64::mw {
struct CameraDistance {
    float minimum=.5f,maximum=3.5f,current=0;
    float retractSpeed=15,extendSpeed=11;
    float requestedZoom=1,zoom=0,zoomVelocity=0;
    void addZoom(float delta){requestedZoom=std::clamp(requestedZoom+delta,0.0f,1.0f);}
    float update(double elapsed,float fullLength,float collisionFraction,bool active){
        if(!std::isfinite(elapsed)||elapsed<0||!std::isfinite(fullLength)||fullLength<0)return current;
        if(active){
            const float dt=std::clamp(static_cast<float>(elapsed),.0001f,.1f);
            // 012d0ff0 integrates position using OLD velocity, then clamps NEW velocity.
            const float acceleration=std::clamp(2*((requestedZoom-zoom)-zoomVelocity*.3f)/(.3f*.3f),-50.0f,50.0f);
            const float velocity=zoomVelocity+dt*acceleration;
            zoom+=dt*zoomVelocity;
            zoomVelocity=std::clamp(velocity,-10.0f,10.0f);
            const float fraction=std::min(std::clamp(zoom,0.0f,1.25f),std::max(0.0f,collisionFraction));
            const float target=fullLength*fraction;
            const float step=static_cast<float>(elapsed*(current>target?retractSpeed:extendSpeed));
            current=current>target?std::max(target,current-step):std::min(target,current+step);
        }else current-=static_cast<float>(elapsed*retractSpeed);
        current=std::max(minimum,current);
        return current;
    }
};
}
