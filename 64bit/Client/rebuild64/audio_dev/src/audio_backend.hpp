#pragma once
#include "audio_decode.hpp"
#include <array>
#include <memory>
#include <string>
#include <vector>
namespace df64::audio {
enum class Group {Sample2D,Sample3D,Stream};
struct VoiceFrame {
    uint64_t id=0,revision=0;
    Group group=Group::Sample2D;
    std::shared_ptr<const Sample> sample;
    std::filesystem::path stream;
    double offsetSeconds=0;
    bool loop=false;
    float gain=1,pan=0; // stereo spatial pan [-1,+1]; 2D retains authored stereo
};
class Backend {
public:
    virtual ~Backend()=default;
    virtual void update(const std::vector<VoiceFrame>& voices,float group2D,float group3D)=0;
    virtual std::vector<std::string> errors()=0;
    // audit3 L3-12 test hooks: raise the device-lost callback (the next failingReopens re-creations fail), count the
    // completed re-creations, count live voices.
    virtual void simulateDeviceLoss(unsigned failingReopens=0){(void)failingReopens;}
    virtual uint64_t recoveries(){return 0;}
    virtual size_t voices(){return 0;}
};
// Creates stereo XAudio2 graph (2D/3D submixes + independent stream sends).
// Throws on device failure; integration keeps duration/logic services available.
std::unique_ptr<Backend> makeXAudio2();
}
