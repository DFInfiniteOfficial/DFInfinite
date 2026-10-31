#pragma once
// Audit 3 L3-22 (W3-C): fixed-rate clock for the combat/position sensors (mw_combat.cpp CombatRuntime::tick).
// The 32-bit client evaluates its sensors once per frame (FUN_01273240 -> 01276000 / 012732d0 / 012735d0 / 012738a0 /
// 01273c10 / 01274650, unconditionally per call) at the VSync-ish ~60 fps of 2008 hardware; Java treats every 0xd3 bxg /
// 0xd4 dit reply as "the current state" (handleLineSweepSensorResponse). The x64 client runs 300-2000+ fps, so the
// per-frame law multiplied the JNI reply traffic 5-30x. This clock restores the 32-bit cadence independent of the
// render rate: at most one evaluation per frame, phase-locked (next += period) so the average is exactly `hz`, and a
// frame slower than the period evaluates every frame (the previous behaviour). hz <= 0 = every frame (A/B switch).
#include <cmath>
namespace df64::mw {
class SensorCadence {
    double period_=0,next_=-1;
public:
    explicit SensorCadence(double hz=60){rate(hz);}
    void rate(double hz){period_=(hz>0&&std::isfinite(hz))?1.0/hz:0;next_=-1;}
    double period()const{return period_;}
    double hz()const{return period_>0?1.0/period_:0;}
    // True when the sensors run in this frame.
    bool due(double now){
        if(period_<=0||!std::isfinite(now))return true;
        if(next_>=0&&now<next_-2*period_)next_=-1;           // clock moved backwards (Java time reset): resynchronise
        if(next_>=0&&now<next_)return false;
        next_=(next_<0||now-next_>=period_)?now+period_:next_+period_;   // late by a whole period: do not burst
        return true;
    }
};
}
