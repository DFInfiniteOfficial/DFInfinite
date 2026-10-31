#pragma once
// Original 012d5450 / 013d1eb0 / 013d7c70 / 013d7d40.
// Display prediction is separate from physical publication and the stream clock.
#include "animation_stream.hpp"
namespace df64::phys {
struct StreamAcceleration {
    float accel=10,reverse=20,decel=10,gain=5;
    float raw(float d,float v,float targetVelocity)const{
        if(d<0)return -raw(-d,-v,-targetVelocity);
        float a;
        if(targetVelocity>=0){
            if(v<0)a=reverse;
            else if(targetVelocity>v)a=accel;
            else{
                const float stop=(targetVelocity*targetVelocity-v*v)/decel*-.5f;
                const float reach=(targetVelocity-v)*(-1.0f/decel)*targetVelocity+d;
                a=reach>stop?accel:-decel;
            }
        }else{
            if(v>=0)a=-reverse;
            else if(targetVelocity>v)a=decel;
            else{
                const float stop=(targetVelocity*targetVelocity-v*v)/decel*.5f+d;
                const float reach=-((targetVelocity-v)*(-1.0f/decel)*targetVelocity);
                a=reach>stop?-accel:decel;
            }
        }
        return static_cast<float>(static_cast<double>(a)*(1.0+static_cast<double>(gain)*d));
    }
    float solve(float dt,float d,float v,float targetVelocity)const{
        const float a=raw(d,v,targetVelocity);
        if(v*targetVelocity>=0){
            const float advance=(v+a*dt*.5f)*dt;
            if((d>0&&advance>d)||(d<=0&&advance<d))return (targetVelocity-v)/dt;
        }
        return a;
    }
};
// 0125d9d0: deterministic perpendicular, including zero/axis-aligned cases.
inline V3 streamPerpendicular(const V3& v){
    constexpr float eps=1e-16f;
    if(std::fabs(v[0])<=eps){
        if(std::fabs(v[1])>eps){if(std::fabs(v[2])>eps)return {0,v[2],-v[1]};}
        else if(std::fabs(v[2])<=eps)return {};
        return {1,0,0};
    }
    if(std::fabs(v[1])>eps)return {v[1],-v[0],0};
    if(std::fabs(v[2])<=eps)return {0,1,0};
    return {v[2],0,-v[0]};
}
class StreamRender {
public:
    Fix3 displayed{},target{};
    V3 velocity{},targetVelocity{};
    StreamAcceleration longitudinal{},lateral{10,20,10,3};
    void seed(const Fix3& p){displayed=target=p;velocity=targetVelocity={};}
    Fix3 accelerate(float frameDt){
        const float dt=std::clamp(frameDt,.001f,1.f);
        const V3 error=fvec(fsub(target,displayed));const float distance=length(error);
        V3 acceleration{};
        if(distance<1e-5f)velocity=targetVelocity;
        else if(dot(targetVelocity,targetVelocity)<1e-5f){
            const V3 axis=mul(error,1/distance);
            if(length(velocity)>1e-5f){
                const float along=dot(velocity,axis);
                velocity=mul(axis,std::max(along,0.f));
                acceleration=mul(axis,longitudinal.solve(dt,distance,along,0));
            }else acceleration=mul(axis,longitudinal.solve(dt,distance,0,0));
        }else{
            const float speed=length(targetVelocity);const V3 axis=mul(targetVelocity,1/speed);
            acceleration=mul(axis,longitudinal.solve(dt,dot(error,axis),dot(velocity,axis),speed));
            V3 side1,side2;
            if(targetVelocity[0]*targetVelocity[0]+targetVelocity[2]*targetVelocity[2]<.0001f){
                side1=streamPerpendicular(error);side2=cross(side1,axis);
            }else{side2=cross(kUp,axis);side1=cross(side2,axis);}
            side1=normalize(side1);side2=normalize(side2);
            acceleration=add(acceleration,mul(side1,lateral.solve(dt,dot(error,side1),dot(velocity,side1),0)));
            acceleration=add(acceleration,mul(side2,lateral.solve(dt,dot(error,side2),dot(velocity,side2),0)));
        }
        const V3 displacement=add(mul(velocity,dt),mul(acceleration,dt*dt*.5f));
        const auto delta=fixOffset(displacement);
        for(size_t i=0;i<3;++i)displayed[i]=std::clamp(wrapAdd(displayed[i],delta[i]),-0x3fffffff,0x3fffffff);
        velocity=add(velocity,mul(acceleration,dt));return displayed;
    }
    StreamKey sample(AnimationStream& buffer,int32_t step,float alpha,float frameDt,float stepSeconds,float teleport){
        const auto a=buffer.at(step-1),b=buffer.at(step);auto out=b;
        out.position=fixLerp(a.position,b.position,alpha);out.rotation=streamSlerp(a.rotation,b.rotation,alpha);
        if(fixLength(fsub(out.position,displayed))>teleport)target=displayed=out.position;
        else if(a.predicted||b.predicted){
            target=out.position;targetVelocity=mul(fvec(fsub(b.position,a.position)),1/stepSeconds);
            if(frameDt>0)out.position=accelerate(frameDt);
        }
        displayed=out.position;return out;
    }
};
}
