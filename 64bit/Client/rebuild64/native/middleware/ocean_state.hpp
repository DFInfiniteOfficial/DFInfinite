#pragma once
// Modern ocean state of this client process (2026-10-28, reports/MODERN_OCEAN_2026-10-28.md): the server's ocean mode, wave
// set and UTC clock as received after login through the Java bridge (DfUiOcean -> SFJNStub.log channel "DF64Ocean", see
// mw_natives.cpp n_log) from the server's "[ocean] mode=modern seed=<u32> scale=<f> utc=<ms>" machine line. Default = normal:
// every consumer (physics water queries, boat buoyancy, missiles, camera water, the DX11 ocean, the Unity mirror header) asks
// `modern()` first and does nothing on a normal server, so a normal server keeps today's flat-water behaviour bit for bit.
// Test override (no server): DF64_OCEAN=modern[,seed[,scale]] (read once); a server line always wins over it.
#include "../../dx11_dev/src/ocean_wave.hpp"   // shared formula (works from every target: no include dir needed)
#include <algorithm>
#include <array>
#include <atomic>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <string>
#include <cstring>
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
namespace df64::ocean {
struct State {
    std::atomic<int> mode{0};                      // 0 normal, 1 modern
    std::atomic<long long> clockOffsetMs{0};       // server UTC - local UTC (ms), from the login line
    std::atomic<bool> helmActive{false};           // [round 3d] a local boat controller is active (the player is steering): helm camera
    std::atomic<bool> aboard{false};               // [round 5] the local character is aboard a hull (helm or deck): the camera is never "under water"
    std::shared_ptr<const WaveSet> set;            // the active wave set (modern only)
    std::mutex m;std::string source;bool envRead=false;uint32_t seed=0;float scale=1;
    // [storm swells 2026-10-28] the server's sea-state ramp ("ramp=r0,r1,q0,q1 storm=i0,i1" in the [ocean] line): scale quanta of
    // 1/256 and storm percent, evaluated at the server UTC (rampQuantum in ocean_wave.hpp). null = the constant scale of the line.
    struct Ramp {long long r0=0,r1=0;int q0=256,q1=256,i0=0,i1=0;};
    std::shared_ptr<const Ramp> ramp;
    std::atomic<uint64_t> localBody{0};            // the local controlled body (camera target), for "the LOCAL character is aboard"
};
inline State& state(){static State s;return s;}
inline long long utcNowMs(){FILETIME ft;GetSystemTimeAsFileTime(&ft);ULARGE_INTEGER u;u.LowPart=ft.dwLowDateTime;u.HighPart=ft.dwHighDateTime;return static_cast<long long>(u.QuadPart/10000ULL)-11644473600000LL;}
inline void setModern(uint32_t seed,float scale,long long serverUtcMs,const std::string& source){
    auto& s=state();std::lock_guard<std::mutex> l(s.m);
    if(!(scale>=0.f&&scale<=4.f))scale=1.f;
    s.seed=seed;s.scale=scale;s.source=source;
    std::atomic_store(&s.set,std::shared_ptr<const WaveSet>(std::make_shared<WaveSet>(makeWaveSet(seed,scale))));
    if(serverUtcMs>0)s.clockOffsetMs.store(serverUtcMs-utcNowMs());
    s.mode.store(1);
}
inline void setNormal(const std::string& source){auto& s=state();std::lock_guard<std::mutex> l(s.m);s.source=source;s.mode.store(0);std::atomic_store(&s.set,std::shared_ptr<const WaveSet>());std::atomic_store(&s.ramp,std::shared_ptr<const State::Ramp>());}
inline void initFromEnv(){
    auto& s=state();{std::lock_guard<std::mutex> l(s.m);if(s.envRead)return;s.envRead=true;}
    char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,"DF64_OCEAN")!=0||!v)return;std::string e(v);free(v);
    if(e.rfind("modern",0)!=0)return;uint32_t seed=1;float scale=1;
    size_t c=e.find(',');if(c!=std::string::npos){seed=static_cast<uint32_t>(std::strtoul(e.c_str()+c+1,nullptr,10));size_t c2=e.find(',',c+1);if(c2!=std::string::npos)scale=std::strtof(e.c_str()+c2+1,nullptr);}
    setModern(seed,scale,0,"DF64_OCEAN");
}
inline bool modern(){initFromEnv();return state().mode.load(std::memory_order_relaxed)==1;}
inline bool helmActive(){return modern()&&state().helmActive.load(std::memory_order_relaxed);}
inline void setHelmActive(bool v){state().helmActive.store(v,std::memory_order_relaxed);}
inline bool aboard(){return modern()&&state().aboard.load(std::memory_order_relaxed);}
inline void setAboard(bool v){state().aboard.store(v,std::memory_order_relaxed);}
inline long long serverUtcNow(){return utcNowMs()+state().clockOffsetMs.load();}
// The active wave set. With a sea-state ramp the set follows the ramp's scale quantum at the server UTC now (rebuilt when the
// quantum changes: at most a few hundred rebuilds over a ramp, ~1 us each); without one it is the set of the line.
inline std::shared_ptr<const WaveSet> waves(){
    auto& s=state();auto cur=std::atomic_load(&s.set);if(!cur)return cur;
    const auto r=std::atomic_load(&s.ramp);if(!r)return cur;
    const int q=rampQuantum(r->q0,r->q1,r->r0,r->r1,serverUtcNow());const float sc=static_cast<float>(q)/static_cast<float>(kScaleQuanta);
    if(cur->scale==sc)return cur;
    std::lock_guard<std::mutex> l(s.m);cur=std::atomic_load(&s.set);if(!cur||s.mode.load()!=1)return cur;if(cur->scale==sc)return cur;
    auto next=std::shared_ptr<const WaveSet>(std::make_shared<WaveSet>(makeWaveSet(cur->seed,sc)));s.scale=sc;std::atomic_store(&s.set,next);return next;
}
// The server's storm intensity 0..1 now (sea-state ramp; 0 without one or on a normal server).
inline float stormNow(){auto& s=state();if(s.mode.load(std::memory_order_relaxed)!=1)return 0.f;const auto r=std::atomic_load(&s.ramp);if(!r)return 0.f;
    return std::clamp(static_cast<float>(rampQuantum(r->i0,r->i1,r->r0,r->r1,serverUtcNow()))/100.f,0.f,1.f);}
inline void setLocalBody(uint64_t g){state().localBody.store(g,std::memory_order_relaxed);}
inline uint64_t localBody(){return state().localBody.load(std::memory_order_relaxed);}
inline double waveTimeNow(){return waveTime(utcNowMs()+state().clockOffsetMs.load());}
// "[ocean] mode=modern seed=123 scale=1.0 utc=1761650000000" (the "[ocean] " prefix may be present or not). Returns a log line.
inline std::string applyServerLine(const std::string& textIn){
    std::string text=textIn;if(text.rfind("[ocean] ",0)==0)text=text.substr(8);
    std::string mode;uint32_t seed=0;float scale=1;long long utc=0;size_t pos=0;std::shared_ptr<State::Ramp> ramp;bool stormSeen=false;int i0=0,i1=0;
    while(pos<text.size()){size_t sp=text.find(' ',pos);if(sp==std::string::npos)sp=text.size();std::string tok=text.substr(pos,sp-pos);pos=sp+1;
        size_t eq=tok.find('=');if(eq==std::string::npos)continue;const std::string k=tok.substr(0,eq),v=tok.substr(eq+1);
        if(k=="mode")mode=v;else if(k=="seed")seed=static_cast<uint32_t>(std::strtoul(v.c_str(),nullptr,10));else if(k=="scale")scale=std::strtof(v.c_str(),nullptr);else if(k=="utc")utc=std::strtoll(v.c_str(),nullptr,10);
        else if(k=="ramp"){long long a[4]{};int n=0;size_t p0=0;while(n<4&&p0<=v.size()){size_t c=v.find(',',p0);if(c==std::string::npos)c=v.size();a[n++]=std::strtoll(v.c_str()+p0,nullptr,10);p0=c+1;}
            if(n==4&&a[1]>=a[0]&&a[2]>=0&&a[2]<=4*kScaleQuanta&&a[3]>=0&&a[3]<=4*kScaleQuanta){ramp=std::make_shared<State::Ramp>();ramp->r0=a[0];ramp->r1=a[1];ramp->q0=static_cast<int>(a[2]);ramp->q1=static_cast<int>(a[3]);}}
        else if(k=="storm"){const size_t c=v.find(',');i0=std::clamp(static_cast<int>(std::strtol(v.c_str(),nullptr,10)),0,100);i1=c==std::string::npos?i0:std::clamp(static_cast<int>(std::strtol(v.c_str()+c+1,nullptr,10)),0,100);stormSeen=true;}}
    if(mode=="modern"){
        if(ramp&&stormSeen){ramp->i0=i0;ramp->i1=i1;}
        if(ramp&&utc>0){scale=static_cast<float>(rampQuantum(ramp->q0,ramp->q1,ramp->r0,ramp->r1,utc))/static_cast<float>(kScaleQuanta);}   // the set of the line's instant (no extra rebuild)
        setModern(seed,scale,utc,"server");std::atomic_store(&state().ramp,std::shared_ptr<const State::Ramp>(ramp));
        std::string rs=ramp?" ramp "+std::to_string(ramp->q0)+"->"+std::to_string(ramp->q1)+"/256 over "+std::to_string(ramp->r1-ramp->r0)+" ms from utc "+std::to_string(ramp->r0)+" storm "+std::to_string(ramp->i0)+"->"+std::to_string(ramp->i1)+"%":"";
        return "ocean MODERN: seed "+std::to_string(seed)+" scale "+std::to_string(scale)+" server utc "+std::to_string(utc)+" (clock offset "+std::to_string(state().clockOffsetMs.load())+" ms, wave time "+std::to_string(waveTimeNow())+" s)"+rs;}
    if(mode=="normal"){setNormal("server");return "ocean normal (flat water)";}
    return "ocean line ignored: '"+textIn+"'";
}
// Wave height (m) above the flat sea at the world column (x, z) now; false when not modern (or no set yet).
inline bool heightNow(float x,float z,float& h){if(!modern())return false;auto s=waves();if(!s)return false;h=heightAt(*s,waveTimeNow(),x,z);return true;}
// Surface slope of the wave field at (x, z) now (false when not modern).
inline bool slopeNow(float x,float z,float& dydx,float& dydz){if(!modern())return false;auto s=waves();if(!s)return false;const auto g=slopeAt(*s,phasesAt(*s,waveTimeNow()),x,z);dydx=g.dydx;dydz=g.dydz;return true;}
// ---------------------------------------------------------------------------------------------------------------------------
// [round 7, 2026-10-28: SAILING FRAME / WAVE VISUAL] A ship is two things. (1) The SAILING FRAME: the engine object pose the
// physics, the Java, the server and the stream own - a flat pose (sea level, yaw only) moved by the ordinary flat-water boat
// controller. Nothing of the wave ever reaches it. (2) The WAVE VISUAL: heave / pitch / roll from the shared formula over the
// hull's footprint, applied ONLY to what is drawn (GameWorld::renderPose: the hull, the attached captain / cannons through the
// visual attachment chain, deck walkers through the same rigid transform). The helpers below are the whole wave visual law:
// every client computes the same numbers for the same hull pose and clock.
struct HullDims {float halfL=10.f,halfB=4.f,cx=0.f,cz=0.f;};   // half length (local Z), half beam (local X), footprint centre in the hull frame
// Hull half length / half beam from the body's bounding radius (the warships / rafts have no PhysicsInformation record, so the
// collision bounding sphere is the only size the client knows): a 40 m radius raft -> 34 x 16 m half dims.
inline HullDims hullDims(float boundRadius){const float r=boundRadius>0.5f?boundRadius:10.f;return {std::clamp(r*0.85f,4.f,70.f),std::clamp(r*0.4f,2.f,30.f),0.f,0.f};}
// ...and the real footprint when the hull's assembled collision mesh is known (min xyz, max xyz in the hull frame; the ships' long axis is local Z)
inline HullDims hullDims(const std::array<float,6>& box,float boundRadius){const float ex=(box[3]-box[0])*0.5f,ez=(box[5]-box[2])*0.5f;if(!(ex>1.f&&ez>1.f&&ex<400.f&&ez<400.f))return hullDims(boundRadius);
    return {std::clamp(ez,4.f,120.f),std::clamp(ex,2.f,60.f),(box[0]+box[3])*0.5f,(box[2]+box[5])*0.5f};}
// Presentation gains (DF64_OCEAN_WOBBLE=heaveGain,tiltGain,baselineMax; read once): the owner wants the wobble CLEARLY readable on
// every ship, not a naval-architecture simulation - the tilt is read over a baseline of at most `baseline` m (a 130 m hull reacts
// to the swell it sits on, not only to 130 m waves) and scaled by tiltGain, clamped to maxPitch / maxRoll.
struct Wobble {float heaveGain=1.2f,tiltGain=2.5f,baseline=15.f,maxPitch=0.1047f,maxRoll=0.1571f;};   // 6 deg / 9 deg
inline const Wobble& wobble(){static const Wobble w=[](){Wobble o;char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,"DF64_OCEAN_WOBBLE")==0&&v){std::string e(v);free(v);
    float a[3]={o.heaveGain,o.tiltGain,o.baseline};size_t p=0;for(int i=0;i<3&&p<=e.size();++i){size_t c=e.find(',',p);if(c==std::string::npos)c=e.size();if(c>p)a[i]=std::strtof(e.c_str()+p,nullptr);p=c+1;}
    o.heaveGain=std::clamp(a[0],0.f,3.f);o.tiltGain=std::clamp(a[1],0.f,6.f);o.baseline=std::clamp(a[2],3.f,80.f);}return o;}();return w;}
struct HullWave {float heave=0,pitch=0,roll=0;};   // metres, radians (engine YPR signs: ready for swimdev::qypr(yaw, pitch, roll))
namespace detail {   // the engine's quaternion conventions (physics_sim.hpp qmul / rotate, swim_physics.hpp qypr), local so this header stays standalone
inline std::array<float,4> qypr(float yaw,float pitch,float roll){const float sy=std::sin(yaw*0.5f),cy=std::cos(yaw*0.5f),sp=std::sin(pitch*0.5f),cp=std::cos(pitch*0.5f),sr=std::sin(roll*0.5f),cr=std::cos(roll*0.5f);
    return {cy*sp*cr+sy*cp*sr,sy*cp*cr-cy*sp*sr,cy*cp*sr-sy*sp*cr,cy*cp*cr+sy*sp*sr};}
inline std::array<float,4> qmul(const std::array<float,4>& q1,const std::array<float,4>& q2){const float ax=q2[0],ay=q2[1],az=q2[2],aw=q2[3],bx=q1[0],by=q1[1],bz=q1[2],bw=q1[3];
    return {aw*bx+ax*bw+ay*bz-az*by,aw*by-ax*bz+ay*bw+az*bx,aw*bz+ax*by-ay*bx+az*bw,aw*bw-ax*bx-ay*by-az*bz};}
inline std::array<float,3> rotate(const std::array<float,4>& q,const std::array<float,3>& v){const std::array<float,4> c{-q[0],-q[1],-q[2],q[3]},p{v[0],v[1],v[2],0.f};const auto r=qmul(qmul(c,p),q);return {r[0],r[1],r[2]};}
// +pitch raises the forward point (-Z)? +roll raises the starboard point (cross(forward, up) = +X for forward -Z)?
inline float pitchSign(){static const float s=rotate(qypr(0,0.1f,0),{0,0,-1})[1]>0?1.f:-1.f;return s;}
inline float rollSign(){static const float s=rotate(qypr(0,0,0.1f),{1,0,0})[1]>0?1.f:-1.f;return s;}
}
// The wave visual of a hull at the flat column (x, z) with heading yaw (rad, engine convention: forward = yaw-rotated -Z) now.
// heave = footprint average (centre 40 %, 4 x 15 %); pitch / roll = the slope read between the probes, signed so that the drawn
// bow / port side rise with the wave under them. false on a normal server.
inline bool hullWaveNow(float x0,float z0,float yaw,const HullDims& d,HullWave& out){
    if(!modern())return false;auto s=waves();if(!s)return false;const auto ph=phasesAt(*s,waveTimeNow());const auto& g=wobble();
    // [storm swells] the drawn tilt limits grow with the sea state: x1 up to scale 1.5 (the 6 / 9 deg of round 7), x1.5 at 3.0
    // (9 / 13.5 deg), at most x2 (12 / 18 deg); presentation only (the sailing frame stays flat)
    const float tiltLimit=std::clamp(0.5f+s->scale/3.f,1.f,2.f);
    const float sy=std::sin(yaw),cy=std::cos(yaw);
    const float fwdX=-sy,fwdZ=-cy;   // rotate(qypr(yaw,0,0), {0,0,-1})
    const float sdX=-fwdZ,sdZ=fwdX;  // starboard = cross(forward, up) (= +X for forward -Z)
    const float x=x0+sdX*d.cx-fwdX*d.cz,z=z0+sdZ*d.cx-fwdZ*d.cz;   // the footprint centre (local (cx, cz) turned by the yaw; local +Z is aft)
    const float aL=std::min(d.halfL,g.baseline),aB=std::min(d.halfB,g.baseline*0.6f);
    const float hC=heightAt(*s,ph,x,z),hB=heightAt(*s,ph,x+fwdX*aL,z+fwdZ*aL),hS=heightAt(*s,ph,x-fwdX*aL,z-fwdZ*aL),hP=heightAt(*s,ph,x+sdX*aB,z+sdZ*aB),hQ=heightAt(*s,ph,x-sdX*aB,z-sdZ*aB);
    out.heave=(0.4f*hC+0.15f*(hB+hS+hP+hQ))*g.heaveGain;
    out.pitch=std::clamp(detail::pitchSign()*std::atan2(hB-hS,2*aL)*g.tiltGain,-g.maxPitch*tiltLimit,g.maxPitch*tiltLimit);   // bow rises with the wave under it
    out.roll=std::clamp(detail::rollSign()*std::atan2(hP-hQ,2*aB)*g.tiltGain,-g.maxRoll*tiltLimit,g.maxRoll*tiltLimit);        // starboard rises with the wave under it
    return true;
}
// A character / mount standing on the deck: inside the hull's footprint (oriented box, with margin) and not far below / above it.
inline bool onDeck(float hx,float hy,float hz,float yaw,const HullDims& d,float px,float py,float pz){
    const float sy=std::sin(yaw),cy=std::cos(yaw);const float fwdX=-sy,fwdZ=-cy,sdX=-fwdZ,sdZ=fwdX;
    const float rx=px-hx-(sdX*d.cx-fwdX*d.cz),rz=pz-hz-(sdZ*d.cx-fwdZ*d.cz);const float along=rx*fwdX+rz*fwdZ,across=rx*sdX+rz*sdZ;
    return std::fabs(along)<=d.halfL*1.15f+2.f&&std::fabs(across)<=d.halfB*1.3f+2.f&&py>=hy-3.f&&py<=hy+60.f;
}
// The real surface height for a flat liquid level: flat + wave when that level is the sea (modern), else flat.
inline float surfaceFor(float flatY,float x,float z){float h=0;if(isSeaSurface(flatY)&&heightNow(x,z,h))return flatY+h;return flatY;}
}
