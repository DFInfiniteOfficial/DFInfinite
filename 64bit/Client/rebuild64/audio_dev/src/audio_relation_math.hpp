#pragma once
#include "audio_integration.hpp"
#include <cmath>
#include <stdexcept>
namespace df64::audio::relation {
inline mw::Quat normalized(mw::Quat q){
    const double n=std::sqrt(double(q.x)*q.x+double(q.y)*q.y+double(q.z)*q.z+double(q.w)*q.w);
    if(!std::isfinite(n)||n<1e-12)throw std::runtime_error("invalid audio relation quaternion");
    return {static_cast<float>(q.w/n),static_cast<float>(q.x/n),static_cast<float>(q.y/n),static_cast<float>(q.z/n)};
}
inline mw::Vec3 rotate(mw::Vec3 a,mw::Quat q){
    q=normalized(q);const mw::Vec3 t{2*(q.y*a.z-q.z*a.y),2*(q.z*a.x-q.x*a.z),2*(q.x*a.y-q.y*a.x)};
    return {a.x+q.w*t.x+q.y*t.z-q.z*t.y,a.y+q.w*t.y+q.z*t.x-q.x*t.z,a.z+q.w*t.z+q.x*t.y-q.y*t.x};
}
// Hamilton product: D3DXQuaternionMultiply(out,anchor,delta) = delta*anchor.
inline mw::Quat deltaThenAnchor(mw::Quat anchor,mw::Quat delta){
    return normalized({delta.w*anchor.w-delta.x*anchor.x-delta.y*anchor.y-delta.z*anchor.z,
        delta.w*anchor.x+delta.x*anchor.w+delta.y*anchor.z-delta.z*anchor.y,
        delta.w*anchor.y-delta.x*anchor.z+delta.y*anchor.w+delta.z*anchor.x,
        delta.w*anchor.z+delta.x*anchor.y-delta.y*anchor.x+delta.z*anchor.w});
}
inline float fixed(float f){
    // cvttss2si after single-precision *65536; matches original integer-indefinite
    // sentinel when outside signed 32-bit range. Defined C++ conversion.
    const float scaled=f*65536.0f;
    if(!std::isfinite(scaled)||scaled>=2147483648.0f||scaled< -2147483648.0f)return -32768.0f;
    return static_cast<float>(static_cast<int32_t>(scaled))*(1.0f/65536.0f);
}
inline mw::Vec3 fixed(mw::Vec3 v){return {fixed(v.x),fixed(v.y),fixed(v.z)};}
inline mw::Vec3 addFixed(mw::Vec3 p,mw::Vec3 delta){
    p=fixed(p);delta=fixed(delta);
    const auto sum=[](float a,float b){const auto x=static_cast<int64_t>(a*65536.0),y=static_cast<int64_t>(b*65536.0);
        const uint32_t u=static_cast<uint32_t>(x)+static_cast<uint32_t>(y);const int64_t signedValue=u<=INT32_MAX?int64_t(u):int64_t(u)-4294967296LL;
        return static_cast<float>(signedValue)*(1.0f/65536.0f);};
    return {sum(p.x,delta.x),sum(p.y,delta.y),sum(p.z,delta.z)};
}
}
