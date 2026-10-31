#pragma once
// Unity scene mirror v1.3 effects (MIRROR_PROTOCOL.md "## v1.3 effects"): CPU evaluation of the original particle vertex
// shaders, so the mirror sends the particle instances the GPU would draw this frame. API-neutral and header-only; the
// emitter types are templates (duck-typed on the particles::Quad / particles::Explosion field names) so the unit test does
// not need the particle headers.
//  * quadparticle.teq Particle_VS (dx11_dev/out_fx/fx_effects/quadparticle/0_wrapped_vs.hlsl): life/anim fractions from
//    TimeParams.x and the launch vector w, scale/rotation/colour ramps with turbulence, offset midpoint, trajectory,
//    gravity (0,-1,0) and wind (REEnvWindDirection) with pow(influence, halfLife)*saturate(influence), pull point, texture
//    atlas frame from the anim fraction. vs_1_1 COLOR output is saturated.
//  * eparticle.teq: life = saturate((TimeParams.z - StartTime)/life) (>= 1 -> 0.99999), colour ramp by life^3, atlas by life.
//  * spherelight.teq inner glow: D3DXCreatePolygon(1,4) diamond (circumradius 0.7071) * LightRadius with the port's corner
//    UVs = a quad of side radius rotated by pi/4; colour = LightColor * Intensity (saturated); no fog.
// The launch vectors are the launch mesh's (particles::launchMesh(16383, LegacyRandom(1).range)): the client builds the same
// table on its first quad draw, and that table is the only consumer of the particle RNG, so the mirror's copy is identical.
#include "unity_mirror.hpp"
#include <cmath>
namespace df64::unity_mirror::effects {
inline float frac(float x){return x-std::floor(x);}
inline float sat(float x){return x<0?0.f:x>1?1.f:x;}
inline float lerp(float a,float b,float t){return a+(b-a)*t;}
// HLSL pow(x,e)*saturate(x) for an influence: 0 (no contribution) when x <= 0 (pow of a non-positive base is undefined there).
inline float influence(float x,float e){return x>0?std::pow(x,e)*sat(x):0.f;}
// Texture atlas: side N, frame = floor(N*N*t), origin (X/N, Y/N) in D3D uv (v down), scale 1/N.
inline void atlasFrame(EffectParticle& p,int side,float t){
    const int n=side<1?1:side;const float f=1.0f/static_cast<float>(n);const float current=std::floor(static_cast<float>(n*n)*t);
    const float y=std::floor(current/static_cast<float>(n)),x=current-y*static_cast<float>(n);p.uvOrigin[0]=x*f;p.uvOrigin[1]=y*f;p.uvScale=f;
}
// One quad-emitter particle at time t (TimeParams.x). launch = the launch vector (direction xyz, phase w). Position is
// returned relative to the emitter position (the batch origin).
template<class Quad> EffectParticle quadParticle(const Quad& q,const std::array<float,4>& v,float t,const std::array<float,3>& wind){
    EffectParticle out{};
    const float life=q.life>0?q.life:1.f,anim=q.animation>0?q.animation:1.f;
    const float lifeScale=frac(t/life+v[3]),animScale=frac(t/anim+v[3]);
    const float lifeTime=lifeScale*life,half=lifeTime*.5f;
    out.size=lerp(q.startScale+q.startScale*v[0]*q.scaleTurbulence,q.endScale+q.endScale*v[0]*q.scaleTurbulence,lifeScale);
    out.rotation=lerp(q.startRotation+q.startRotation*v[1]*q.rotationTurbulence,q.endRotation+q.endRotation*v[1]*q.rotationTurbulence,lifeScale);
    for(int i=0;i<4;++i)out.color[i]=sat(lerp(q.startColor[i]+v[2]*q.colorTurbulence,q.endColor[i]+v[2]*q.colorTurbulence,lifeScale));
    float mid[3]={q.offset*v[0],q.offset*v[1]*q.scaleY,q.offset*v[2]};
    const float g=influence(q.gravity,half),w=influence(q.wind,half);
    for(int i=0;i<3;++i)mid[i]+=q.speed*v[i]*lifeTime+q.direction[i]*q.acceleration*lifeTime+wind[i]*w;
    mid[1]-=g;
    float full[3];for(int i=0;i<3;++i)full[i]=mid[i]+q.position[i];
    float d[3];for(int i=0;i<3;++i)d[i]=q.pull[i]-full[i];
    const float n=std::sqrt(d[0]*d[0]+d[1]*d[1]+d[2]*d[2]),pull=influence(q.pullAcceleration,half);
    if(n>0&&pull!=0)for(int i=0;i<3;++i)mid[i]+=d[i]/n*pull;
    for(int i=0;i<3;++i)out.position[i]=mid[i];
    atlasFrame(out,q.atlas,animScale);return out;
}
// The explosion sprite at accurate time t (TimeParams.z); position relative to the explosion position.
template<class Explosion> EffectParticle explosionParticle(const Explosion& x,float t){
    EffectParticle out{};const float life=x.life>0?x.life:1.f;float l=sat((t-x.startTime)/life);if(l>=1)l=.99999f;const float expo=l*l*l;
    out.size=lerp(x.startScale,x.endScale,l);out.rotation=lerp(x.startRotation,x.endRotation,l);
    for(int i=0;i<4;++i)out.color[i]=sat(lerp(x.startColor[i],x.endColor[i],expo));
    atlasFrame(out,x.atlas,l);return out;
}
// Spherical light inner glow as one particle (size = inner radius, rotation pi/4, the whole texture).
inline EffectParticle glowParticle(const std::array<float,4>& color,float radius,float intensity){
    EffectParticle out{};out.size=radius;out.rotation=.78539816f;for(int i=0;i<4;++i)out.color[i]=sat(color[i]*intensity);out.uvScale=1;return out;
}
// Tracer vertex colour: D3DCOLOR (A8R8G8B8) -> RGBA bytes.
inline void tracerColor(EffectTracerVertex& v,uint32_t argb){v.color[0]=uint8_t(argb>>16);v.color[1]=uint8_t(argb>>8);v.color[2]=uint8_t(argb);v.color[3]=uint8_t(argb>>24);}
}
