#pragma once
#include <cmath>
#include <stdexcept>
namespace df64 {
enum class ActorPlayback {Forward=0,Backward=1,PingPong=2};
// 102f9300 calls 1046b0a0(delta,duration); its original CRT table at
// 105f88d0 contains the name "fmod". Disassembly 102f933f/102f934e/102f9351
// stores a double remainder, loads float speed and multiplies by that double.
// The decompiler float casts are misleading; do not narrow the remainder.
inline double actorScaledDisplacement(double elapsed,double duration,float speed){
    if(!std::isfinite(elapsed)||!std::isfinite(duration)||duration<=0||!std::isfinite(speed))throw std::runtime_error("invalid actor elapsed time");
    const double displacement=std::fmod(elapsed,duration)*static_cast<double>(speed);
    if(!std::isfinite(displacement))throw std::runtime_error("actor elapsed time overflow");
    return displacement;
}
struct ActorTrackPosition {double position=0;bool forward=true;};
// Position-update kernel from SF3DEngine 102f9300, after timer reduction and
// float speed multiplication. The caller supplies that already-scaled displacement.
// This is deliberately not a replacement for event dispatch or the timer thunk.
inline ActorTrackPosition advanceActorTrack(ActorTrackPosition state,double displacement,double duration,ActorPlayback playback){
    if(!std::isfinite(state.position)||!std::isfinite(displacement)||!std::isfinite(duration)||duration<=0)throw std::runtime_error("invalid actor track clock");
    switch(playback){
    case ActorPlayback::Forward:
        state.position+=displacement;
        if(state.position>=duration)state.position=(state.position-duration)+0.0;
        state.forward=true;break;
    case ActorPlayback::Backward:
        state.position-=displacement;
        if(state.position<0)state.position=duration-1e-5;
        state.forward=false;break;
    case ActorPlayback::PingPong:
        if(state.forward){
            state.position+=displacement;
            if(state.position>=duration){double overshoot=state.position-duration;if(overshoot==0)overshoot=1e-5;state.position=duration-overshoot;state.forward=false;}
        }else{
            state.position-=displacement;
            if(state.position<0){state.position=-state.position;state.forward=true;}
        }
        break;
    default:throw std::runtime_error("unknown actor playback");
    }
    if(!std::isfinite(state.position))throw std::runtime_error("actor track clock overflow");
    return state;
}
}
