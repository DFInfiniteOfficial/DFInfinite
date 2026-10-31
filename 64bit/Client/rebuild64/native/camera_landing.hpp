#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <optional>
namespace df64 {
struct CameraMotion {uint64_t physicsStep=0;std::array<float,3> velocity{};std::optional<std::array<float,3>> supportNormal;};
// Original SFFirstPersonCameraController 012d3560 trigger and 012d30a8..012d32bf
// three-stage response. This changes only the rendered eye, never the body.
struct CameraLanding {
    float minVelocity=0,maxVelocity=20,minDistance=.1f,maxDistance=.5f;
    float minTime=.025f,maxTime=.2f,holdMultiplier=1,returnMultiplier=5;
    int phase=0;float remaining=0,duration=0,baseDuration=0,distance=0;
    std::array<float,3> normal{0,1,0},offset{};
    bool trigger(const std::array<float,3>& previousVelocity,const std::array<float,3>& contactNormal){
        if(phase)return false;
        float length=0;for(float v:contactNormal)length+=v*v;
        if(!std::isfinite(length)||length<=0)return false;
        length=std::sqrt(length);for(size_t k=0;k<3;++k)normal[k]=contactNormal[k]/length;
        const float velocity=previousVelocity[2]*normal[2]+previousVelocity[1]*normal[1]+previousVelocity[0]*normal[0];
        if(!std::isfinite(velocity)||velocity>=0||!std::isfinite(maxVelocity-minVelocity)||maxVelocity<=minVelocity)return false;
        // Raw 012d363b..012d3664 clamps speed, then DIVIDES by (max-min).
        // The original does not subtract minVelocity from the numerator.
        const float ratio=std::clamp(std::abs(velocity),minVelocity,maxVelocity)/(maxVelocity-minVelocity);
        baseDuration=(maxTime-minTime)*ratio+minTime;distance=(maxDistance-minDistance)*ratio+minDistance;
        if(!std::isfinite(baseDuration)||!std::isfinite(distance)||baseDuration<=0)return false;
        remaining=duration=baseDuration;phase=1;return true;
    }
    void step(double dt){
        offset={};if(!std::isfinite(dt)||dt<0)return;
        if(remaining<=0){
            if(phase==1){if(holdMultiplier>0){phase=2;remaining=duration=baseDuration*holdMultiplier;}
                else{phase=3;remaining=duration=baseDuration*returnMultiplier;}}
            else if(phase==2){phase=3;remaining=duration=baseDuration*returnMultiplier;}
            else if(phase==3)phase=0;
        }
        if(phase&&remaining>0&&duration>0){
            constexpr float pi=3.1415927410125732421875f,halfPi=1.57079637050628662109375f;
            float amount=0;
            if(phase==1)amount=static_cast<float>(std::sin((double(duration)-remaining)/duration*halfPi+pi)*distance);
            else if(phase==2)amount=-distance;
            else if(phase==3)amount=static_cast<float>((1-std::cos(double(remaining)/duration*pi))*distance*-.5);
            for(size_t k=0;k<3;++k)offset[k]=normal[k]*amount;
        }
        remaining=std::max(0.0f,static_cast<float>(double(remaining)-dt));
    }
};
}
