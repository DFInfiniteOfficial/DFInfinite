#pragma once
// audit3 L3-04 (minimal): what the world frame does while the graphics device is lost. Frames stop (full recovery is
// W6-B) but the caller ticks level streaming first, so collision residency follows the player; the first lost frame
// tells the user to restart the client, later ones log a counter every kReportEvery frames.
// DF64_TEST_DEVICE_LOST=<world frame>: from that frame on the device reads as lost (offline test hook, off by default).
// Header-only and free of Win32/D3D so device_lost_gate_tests.cpp drives it directly.
#include <cstdint>
#include <cstdlib>
#include <string>
namespace df64::mw {
struct DeviceLostGate {
    static constexpr uint64_t kReportEvery=600;
    static constexpr const char* kMessage="graphics device lost - restart the client (frames stopped; level streaming and collision keep running)";
    int64_t simulateFrom=-1;
    bool announced=false;uint64_t lostFrames=0,levelTicksWhileLost=0;
    static int64_t parseSimulate(const char* raw){
        if(!raw||!*raw)return -1;char* end=nullptr;const long long v=std::strtoll(raw,&end,10);
        return end&&*end==0&&v>=0?static_cast<int64_t>(v):-1;
    }
    bool simulated(uint64_t frameIndex)const{return simulateFrom>=0&&frameIndex>=static_cast<uint64_t>(simulateFrom);}
    bool lost(bool backendLost,uint64_t frameIndex)const{return backendLost||simulated(frameIndex);}
    // announce(text): the once-per-session user message; log(text): the periodic counter line.
    template<class Announce,class Log>
    void lostFrame(bool levelTicked,Announce announce,Log log){
        ++lostFrames;if(levelTicked)++levelTicksWhileLost;
        if(!announced){announced=true;announce(std::string(kMessage));return;}
        if(lostFrames%kReportEvery==0)log("device lost: "+std::to_string(lostFrames)+" frames not drawn, level ticks while lost "+std::to_string(levelTicksWhileLost));
    }
};
}
