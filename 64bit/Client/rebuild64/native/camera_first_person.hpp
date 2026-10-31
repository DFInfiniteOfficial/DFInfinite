#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <limits>
namespace df64 {
// SFFirstPersonCameraController 012d2ad0 / 012d2c90. Simulation only;
// landing is a separate model; authored bob tracks remain unrecovered.
struct FirstPersonCamera {
    std::array<float,3> crouchOffset{0,1,0};
    float crouchSpeed=3,leanDistance=.4f,leanSpeed=5,leanHeight=.1f;
    float crouch=0,lean=0;
    bool crouchHeld=false,leftHeld=false,rightHeld=false;
    // These are one-frame commands, cleared only after a successful active update.
    void step(double dt){
        if(!std::isfinite(dt)||dt<0)return;
        crouch=std::clamp(static_cast<float>(double(crouch)+(crouchHeld?dt:-dt)*crouchSpeed),0.0f,1.0f);
        if(leftHeld!=rightHeld)lean=static_cast<float>(double(lean)+(rightHeld?dt:-dt)*leanSpeed);
        else{
            // 012d2eb3: preserve the signed return step, including its asymmetric
            // negative-side overshoot before the original final [-1,1] clamp.
            const float amount=static_cast<float>((lean<0?-1.0:1.0)*leanSpeed*dt);
            lean-=std::abs(lean)<=amount?std::abs(lean):amount;
        }
        lean=std::clamp(lean,-1.0f,1.0f);
        crouchHeld=leftHeld=rightHeld=false;
    }
    std::array<float,3> eye(const std::array<float,3>& body,const std::array<float,3>& offset,
                            const std::array<float,3>& displacement,float targetYaw,const std::array<float,3>& landing={})const{
        constexpr float pi=3.1415927410125732421875f,halfPi=1.57079637050628662109375f;
        const float blend=static_cast<float>((std::cos((double(crouch)+1)*pi)+1)*.5);
        // Original yaw-only forward crossed with world up: (-cos(yaw),0,sin(yaw)).
        const std::array<float,3> lateral{-std::cos(targetYaw),0,std::sin(targetYaw)};
        const float distance=leanDistance*lean;
        const float height=static_cast<float>(std::cos(double(lean)*halfPi)*leanHeight);
        std::array<float,3> result{};
        for(size_t k=0;k<3;++k){
            // 012d2d25/012d2e12/012d3042: each contribution separately truncated
            // to 16.16 before addition. Do not round a summed float world origin.
            const auto fixed=[](float v){return std::trunc(double(v)*65536);};
            const double value=fixed(body[k])+fixed(offset[k])+fixed(blend*(crouchOffset[k]-offset[k]))
                +fixed(lateral[k]*distance)+fixed(k==1?height:0)+fixed(landing[k])+fixed(displacement[k]);
            if(!std::isfinite(value)||value<std::numeric_limits<int32_t>::min()||value>std::numeric_limits<int32_t>::max())return body;
            result[k]=static_cast<float>(value/65536);
        }
        return result;
    }
};
}
