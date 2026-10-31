#pragma once
// DF Ocean Wave Set v1 (modern ocean, 2026-10-28): ONE deterministic wave formula shared by the Java server
// (Source/server_host/src/dfhost/OceanWaves.java), this native C++ (physics, DX11 water, Unity mirror header) and the
// Unity mirror player (Assets/DFMirror/Runtime/DFOceanWaves.cs + Shaders/DFOceanGerstnerInput.shader). Every side must
// produce the same numbers for the same (seed, scale, x, z, t) up to float rounding, so the server stays authoritative
// (it defines seed, scale and the UTC wave clock) while every client computes the surface locally.
//
// Formula (own code; the Gerstner / trochoidal wave is public textbook material, nothing copied from any product):
//   16 components i, from an xorshift32 stream seeded by `seed`:
//     wavelength   L0 = 6 m * 15^(i/15) * (1 + 0.15 (u - 0.5))         (6 .. 90 m; generation in double, components stored as float)
//     omega        w  = round( sqrt(g 2pi / L0) * 86400 / 2pi ) * 2pi / 86400   g = 9.81 (loops exactly once per UTC day)
//     wave number  k  = w^2 / g,  direction D = (cos a, sin a), a = a0 + (u - 0.5) * 70 deg, a0 = 360 u(seed) deg
//     amplitude    A  = scale * 0.005 * L^0.85 * (0.75 + 0.5 u)        (L = 2pi/k)
//     chop         c  = 0.6 A,  phase p = 2pi u
//   theta_i(P, t) = k_i (D_i . P) + p_i - w_i t      (w_i t reduced mod 2pi in double before the float sum)
//   displaced surface: Y(P) = sum A_i cos theta_i,   XZ(P) = P - sum c_i D_i sin theta_i
//   gameplay height at a world column (x, z): P0 = (x, z); 3 times P0 = (x, z) + sum c_i D_i sin theta_i(P0); h = Y(P0).
//   wave time t = (utcMillis mod 86400000) / 1000 (double).
// Where: only where the game's flat liquid surface is the sea (kSeaLevel +- kSeaTolerance): lakes, rivers, moats keep flat water.
#include <array>
#include <cmath>
#include <cstdint>
namespace df64::ocean {
constexpr int kComponents=16;
constexpr float kSeaLevel=214.8376f;     // Darkfall's sea plane (terrain_*_waterplain_coast surface height)
constexpr float kSeaTolerance=0.75f;     // a flat liquid surface within this of kSeaLevel is "the sea"
constexpr double kDaySeconds=86400.0;
constexpr float kGravity=9.81f;
constexpr double kTwoPi=6.283185307179586;
struct Component {float kdx=0,kdz=0,amp=0,chop=0,phase=0,omega=0,dx=0,dz=0,k=0;double omegaD=0;};   // omegaD: the exact grid omega (phases)
struct WaveSet {
    std::array<Component,kComponents> c{};uint32_t seed=0;float scale=1;bool valid=false;
    float amplitudeSum()const{float s=0;for(const auto& w:c)s+=w.amp;return s;}
};
// xorshift32, identical in Java (int with >>>) and C#: returns [0,1) with 24 bits.
struct Rng {
    uint32_t x;
    explicit Rng(uint32_t seed):x(seed^0x9E3779B9u){if(!x)x=1;}
    float next(){x^=x<<13;x^=x>>17;x^=x<<5;return static_cast<float>(x&0xFFFFFFu)/16777216.0f;}
};
inline WaveSet makeWaveSet(uint32_t seed,float scale){
    WaveSet s;s.seed=seed;s.scale=scale;Rng r(seed);
    const float a0=360.0f*r.next();
    for(int i=0;i<kComponents;++i){
        // generation in DOUBLE on every side (Java Math.*, C# Math.*, C++ <cmath> double): the omega rounding to the daily
        // grid must never flip between ports; only the final component values are floats.
        const double u1=r.next(),u2=r.next(),u3=r.next(),u4=r.next();
        const double L0=6.0*std::pow(15.0,static_cast<double>(i)/15.0)*(1.0+0.15*(u1-0.5));
        const double wRaw=std::sqrt(9.81*kTwoPi/L0);
        const double w=std::floor(wRaw*kDaySeconds/kTwoPi+0.5)*kTwoPi/kDaySeconds;
        const float omega=static_cast<float>(w);
        const double kd=w*w/9.81;const float k=static_cast<float>(kd);
        const double L=kTwoPi/kd;
        const double a=(static_cast<double>(a0)+(u2-0.5)*70.0)*(3.141592653589793/180.0);
        const float dx=static_cast<float>(std::cos(a)),dz=static_cast<float>(std::sin(a));
        const float amp=static_cast<float>(static_cast<double>(scale)*0.005*std::pow(L,0.85)*(0.75+0.5*u3));
        Component& w0=s.c[static_cast<size_t>(i)];
        w0.k=k;w0.dx=dx;w0.dz=dz;w0.kdx=static_cast<float>(kd*static_cast<double>(dx));w0.kdz=static_cast<float>(kd*static_cast<double>(dz));w0.amp=amp;w0.chop=0.6f*amp;w0.phase=static_cast<float>(kTwoPi*u4);w0.omega=omega;w0.omegaD=w;
    }
    s.valid=true;return s;
}
// [2026-10-28 storm swells] SEA-STATE RAMP (DF Ocean Wave Set v1, ramp extension): the server moves the amplitude scale between
// two quanta of 1/256 (q0 -> q1) from server UTC r0 to r1 ms with a smoothstep; every side (Java dfhost.OceanWaves.rampQuantum,
// this, the mirror header's oceanScale) evaluates it at the same UTC instant and builds the set with scale = q / 256 (exact in
// float), so the server, the physics, the DX11 sea and Crest compute identical heights during the ramp. The storm intensity
// (percent 0..100) uses the same function. No ramp = q1 for ever (today's constant scale).
constexpr int kScaleQuanta=256;
inline int rampQuantum(int q0,int q1,int64_t r0,int64_t r1,int64_t utc){
    if(q0==q1||r1<=r0||utc>=r1)return q1;if(utc<=r0)return q0;
    const double p=static_cast<double>(utc-r0)/static_cast<double>(r1-r0);const double e=p*p*(3.0-2.0*p);
    return q0+static_cast<int>(std::floor(static_cast<double>(q1-q0)*e+0.5));
}
inline double waveTime(int64_t utcMillis){
    const int64_t day=86400000;int64_t m=utcMillis%day;if(m<0)m+=day;return static_cast<double>(m)/1000.0;
}
// phase0_i = p_i - (w_i t mod 2pi): the only t-dependent term, computed in double (the shaders receive these).
struct Phases {std::array<float,kComponents> p{};};
inline Phases phasesAt(const WaveSet& s,double t){
    Phases ph;for(int i=0;i<kComponents;++i){const auto& w=s.c[static_cast<size_t>(i)];
        double wt=std::fmod(w.omegaD*t,kTwoPi);float v=static_cast<float>(static_cast<double>(w.phase)-wt);
        if(v<0)v+=static_cast<float>(kTwoPi);ph.p[static_cast<size_t>(i)]=v;}
    return ph;
}
struct Sample {float x=0,y=0,z=0;};   // displacement of the surface point that started at (x, z)
inline Sample displace(const WaveSet& s,const Phases& ph,float x,float z){
    Sample d;for(int i=0;i<kComponents;++i){const auto& w=s.c[static_cast<size_t>(i)];
        const float th=w.kdx*x+w.kdz*z+ph.p[static_cast<size_t>(i)];const float sn=std::sin(th),cs=std::cos(th);
        d.y+=w.amp*cs;d.x-=w.chop*w.dx*sn;d.z-=w.chop*w.dz*sn;}
    return d;
}
// Gameplay height of the displaced surface in the vertical column through (x, z): 3 fixed-point iterations.
inline float heightAt(const WaveSet& s,const Phases& ph,float x,float z){
    float px=x,pz=z;Sample d;
    for(int it=0;it<3;++it){d=displace(s,ph,px,pz);px=x-d.x;pz=z-d.z;}
    d=displace(s,ph,px,pz);return d.y;
}
inline float heightAt(const WaveSet& s,double t,float x,float z){return heightAt(s,phasesAt(s,t),x,z);}
// Surface slope of the height field (finite differences of heightAt, 1 m): for normals / ship pitch and roll.
struct Slope {float dydx=0,dydz=0;};
inline Slope slopeAt(const WaveSet& s,const Phases& ph,float x,float z){
    const float h=0.5f;Slope g;g.dydx=(heightAt(s,ph,x+h,z)-heightAt(s,ph,x-h,z))/(2*h);g.dydz=(heightAt(s,ph,x,z+h)-heightAt(s,ph,x,z-h))/(2*h);return g;
}
inline bool isSeaSurface(float flatY){return std::fabs(flatY-kSeaLevel)<=kSeaTolerance;}
}
