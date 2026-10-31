#pragma once
#include "eye_modes.hpp"
#include "physics_sim.hpp"
#include "actor_reference_pose.hpp"
#include <cstdlib>
#include <cfloat>
namespace df64::visual {
using VisualQuat=std::array<float,4>;
inline VisualQuat visualYpr(const std::array<float,3>& r){const float x=r[0]*.5f,y=r[1]*.5f,z=r[2]*.5f;const float sx=std::sin(x),cx=std::cos(x),sy=std::sin(y),cy=std::cos(y),sz=std::sin(z),cz=std::cos(z);return {cy*sx*cz+sy*cx*sz,sy*cx*cz-cy*sx*sz,cy*cx*sz-sy*sx*cz,cy*cx*cz+sy*sx*sz};}
inline VisualQuat visualNormalize(VisualQuat q){const float length=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);if(!(length>0))return {0,0,0,1};for(auto& v:q)v/=length;return q;}
inline VisualQuat visualMatrixRotation(ActorMatrix a){
    for(size_t row=0;row<3;++row){const size_t k=row*4;const float len=std::sqrt(a[k]*a[k]+a[k+1]*a[k+1]+a[k+2]*a[k+2]);if(!(len>0))throw std::runtime_error("degenerate visual orientation");for(size_t j=0;j<3;++j)a[k+j]/=len;}
    VisualQuat q{};const float trace=a[0]+a[5]+a[10];if(trace>0){const float s=std::sqrt(trace+1)*2;q={(a[6]-a[9])/s,(a[8]-a[2])/s,(a[1]-a[4])/s,s*.25f};}
    else{size_t k=0;if(a[5]>a[0])k=1;if(a[10]>a[k*5])k=2;const size_t j=(k+1)%3,l=(j+1)%3;const float v=std::sqrt(1+a[k*5]-a[j*5]-a[l*5])*2;q[k]=v*.25f;q[j]=(a[k*4+j]+a[j*4+k])/v;q[l]=(a[k*4+l]+a[l*4+k])/v;q[3]=(a[j*4+l]-a[l*4+j])/v;}return visualNormalize(q);
}
inline VisualQuat visualFromTo(phys::V3 from,phys::V3 to){from=phys::normalize(from);to=phys::normalize(to);const auto dot=phys::dot(from,to);if(std::abs(dot-1)<=.000001f)return {0,0,0,1};if(std::abs(dot+1)<=.000001f){auto axis=phys::cross(from,{1,0,0});if(phys::length(axis)<.000001f)axis=phys::cross(from,{0,1,0});return phys::qaxis(axis,3.14159265358979323846f);}const float s=std::sqrt((dot+1)*2);const auto axis=phys::cross(from,to);return {axis[0]/s,axis[1]/s,axis[2]/s,s*.5f};}
inline float eyeUniform(){return static_cast<float>(std::rand())*(1.0f/32767.0f);}
inline float eyeNormal(){float x,r;do{x=eyeUniform()*2-1;const float y=eyeUniform()*2-1;r=x*x+y*y;}while(r>=1||r<=0);return std::sqrt(-2*std::log(r)/r)*x;}
struct EyeMotion {
    int mode=1,state=2;float deadline=-FLT_MAX,duration=0,nearFrom=.1f,nearTo=.1f;
    phys::V3 from{0,0,1},to{0,0,1};
    void trigger(){if(eyeModes.at(static_cast<size_t>(mode))[7]>0){state=3;deadline=-FLT_MAX;}}
    void transition(float now){
        const auto& m=eyeModes.at(static_cast<size_t>(mode));
        if(state==1){const float r=eyeUniform();state=r<m[5]?2:r<m[5]+m[6]?0:3;}
        duration=eyeUniform()*(m[14]-m[13])+m[13];
        if(state==0){nearFrom=nearTo;from=to;state=1;}
        else if(state==2){nearFrom=nearTo;state=1;nearTo=std::clamp(nearTo+eyeUniform()*m[2],m[3],m[4]);from=to;
            const float ax=std::clamp((eyeNormal()/eyeNormal())*.25f,-m[0],m[0]),ay=std::clamp((eyeNormal()/eyeNormal())*.1f,-m[1],m[1]);
            const float x=std::sin(ax),y=std::sin(ay);to={x,y,std::sqrt(y*y+1-x*x)};}
        else if(state==3){nearFrom=nearTo;from=to;state=4;nearTo=2;to={m[15],m[16],m[17]};}
        else if(state==4){from=to;state=5;to={m[18],m[19],m[20]};duration=m[9];}
        else if(state==5){from=to;state=6;if(eyeUniform()<m[8])duration=eyeUniform()*(m[12]-m[11])+m[11];else duration=m[10];}
        else if(state==6){from=to;state=1;to={m[15],m[16],m[17]};duration=m[9];}
        deadline=now+duration;
    }
    std::array<VisualQuat,2> sample(float now){
        if(deadline<=now)transition(now);
        const float t=duration>0?std::clamp(1-(deadline-now)/duration,0.0f,1.0f):1;
        auto dir=phys::normalize(phys::add(phys::mul(from,1-t),phys::mul(to,t)));dir=phys::mul(dir,(1-t)*nearFrom+t*nearTo);
        const auto& m=eyeModes.at(static_cast<size_t>(mode));const phys::V3 axis{m[15],m[16],m[17]};
        auto left=dir,right=dir;left[0]+=.07f;right[0]-=.07f;
        return {visualFromTo(phys::normalize(left),axis),visualFromTo(phys::normalize(right),axis)};
    }
};
}
