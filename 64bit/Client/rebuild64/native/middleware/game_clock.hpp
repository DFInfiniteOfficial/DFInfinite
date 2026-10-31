#pragma once
// Client game clock (Modules::ApplicationTime, 00a55560 / 00a55fc0 / 00a59ff0 / 00a5a360 [G]).
// The original keeps the application clock in microseconds (app+0x1a0 / 1 000 000) and filters the TimeSync offset:
// 00a59ff0 returns without a change when the new value is within 0x14 (20 ms); 00a5a360 accepts a change of at most
// 5000 ms (0x1389) and resets the fail count, skips a larger one ("TimeSync offset ... skipped. Fail count is N") until
// the fail count exceeds 3, then uses it ("... used - fail count N too high"). The time-source switch of 00a5a360
// (mmtimer / RDTSC / QPC) is not ported: steady_clock is QPC on MSVC. The RTT-stability gate 00a56200 is not ported.
// Render / client timing only: the wire (ping game time in ms) and the server's MovementClock are unchanged.
#include <chrono>
#include <cstdint>
namespace df64::mw {
struct TimeSyncFilter {
    enum class Action {ignore,apply,applyTooHigh,skip};
    static constexpr int64_t ignoreMs=20,maxChangeMs=5000;static constexpr int maxFails=3;
    int failCount=0;
    Action decide(int64_t currentOffsetMs,int64_t proposedOffsetMs){
        const int64_t d=proposedOffsetMs-currentOffsetMs;
        if(d>=-ignoreMs&&d<=ignoreMs)return Action::ignore;          // 00a59ff0
        const bool bounded=d>=-maxChangeMs&&d<=maxChangeMs;
        if(!bounded&&++failCount<=maxFails)return Action::skip;          // 00a5a360 skipped branch
        if(bounded){failCount=0;return Action::apply;}
        return Action::applyTooHigh;                                   // fail count kept until a small change
    }
};
// Synced game time in seconds at microsecond (QPC) precision: local monotonic time since the connection epoch plus
// the accepted offset (ms).
inline double gameSeconds(std::chrono::steady_clock::duration sinceEpoch,int64_t offsetMs){
    return static_cast<double>(std::chrono::duration_cast<std::chrono::microseconds>(sinceEpoch).count())/1e6+static_cast<double>(offsetMs)/1000.0;
}
}
