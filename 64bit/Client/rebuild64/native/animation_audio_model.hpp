#pragma once
// Original AAC phase/probability/selection laws. No audio or graphics API here.
// Not yet routed; actual animation/material/playback integration remains required.
#include <array>
#include <cstdint>
#include <functional>
#include <optional>
#include <stdexcept>
#include <string>
#include <vector>
#include <utility>
namespace df64::animation_audio {
using Random15=std::function<uint32_t()>;
struct Rule {
    std::vector<std::string> sets;
    //012cf430 native storage: left,right,left2,right2.
    std::array<float,4> thresholds{-1,-1,-1,-1};
    int32_t probability=100,type=0;
};
inline bool crosses(float previous,float current,float threshold){
    if(!(threshold>=0))return false;
    //012cfaa0 treats equal phases like wraparound, not no movement.
    return current>previous ? threshold>previous&&current>=threshold
                            : threshold>previous||current>=threshold;
}
class Phase {
    std::vector<Rule> rules_;std::string previousSet_;float previousPhase_=0;uint32_t lastPlayed_=0;
public:
    void add(Rule rule){rules_.push_back(std::move(rule));}
    const std::vector<Rule>& rules()const{return rules_;}
    int32_t sample(const std::string& set,float phase,uint32_t milliseconds,bool hasBuckets,const Random15& random){
        //012cfab4 returns0 immediately without updating remembered set/phase.
        if(!hasBuckets)return 0;
        int32_t result=-1;
        for(const auto& rule:rules_){
            bool match=false;for(const auto& name:rule.sets)if(name==set){match=true;break;}
            if(!match)continue;
            if(previousSet_==set){
                bool contact=false;for(size_t i:std::array<size_t,4>{0,1,3,2})if(crosses(previousPhase_,phase,rule.thresholds[i])){contact=true;break;}
                if(contact){
                    if(!random)throw std::runtime_error("AAC random service missing");
                    if(static_cast<int32_t>(random()%100)<rule.probability){
                        result=rule.type;
                        if(result>=0){
                            const uint32_t delta=milliseconds-lastPlayed_;
                            // Raw signed DWORD subtraction and strictly >75ms.
                            if(delta>75&&delta<=0x7fffffffu)lastPlayed_=milliseconds;else result=-1;
                        }
                    }
                }
            }
            break; // The first matching rule wins even when it produces no sound.
        }
        previousSet_=set;previousPhase_=phase;return result;
    }
};
class Choice {
    uint32_t previous_=0; //012cf300 initializes bucket+2c to0.
public:
    std::optional<uint32_t> next(uint32_t count,const Random15& random){
        if(!count)return std::nullopt;
        if(count==1)return 0;
        if(!random)throw std::runtime_error("AAC random service missing");
        previous_=(random()%(count-1)+1+previous_)%count;return previous_;
    }
};
struct Track {std::string name;double position=0,duration=0;float weight=0;int32_t priority=0;bool enabled=false,present=false;};
struct Playing {std::string name;float phase=0;};
inline std::optional<Playing> playing(double blend,const std::vector<Track>& tracks){
    //013ce100: first comparison uses double blend against float .65; lower
    // branch compares the float-stored blend against float .35.
    int priority=1;
    if(!(blend>=static_cast<double>(.65f))){if(!(static_cast<float>(blend)<=.35f))return std::nullopt;priority=0;}
    for(const auto& track:tracks)if(track.present&&track.enabled&&track.priority==priority&&track.weight>.65f)
        return Playing{track.name,static_cast<float>(track.position/track.duration)};
    return std::nullopt;
}
}
