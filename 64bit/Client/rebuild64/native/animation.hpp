#pragma once
#include "binary_reader.hpp"
#include <array>
namespace df64 {
struct AnimationSegment {
    uint8_t span=0;
    std::vector<float> coefficients;
};
struct AnimationChannel {
    uint8_t mode=0, order=0;
    std::vector<float> values;
    std::vector<AnimationSegment> segments;
};
struct BoneTrack {
    Bytes header; // v1=152 bytes; v2=148 bytes. Retain names and legacy padding verbatim.
    uint32_t boneId=0, keyCount=0, format=0;
    double keyInterval=0;
    std::array<AnimationChannel,7> channels;
    std::vector<std::array<float,7>> uncompressedKeys;
};
struct AnimationClip {
    Bytes header;
    double duration=0;
    std::vector<BoneTrack> tracks;
};
struct AnimationSet { uint32_t version=0; std::vector<AnimationClip> clips; };
AnimationSet readAnimation(const Bytes& bytes);
Bytes encodeAnimation(const AnimationSet& set);
Bytes animationValues(const AnimationSet& set);
// Compressed SFAS v2 channel evaluator. Time is the original absolute clip time,
// not a segment-local or normalized spline coordinate.
float sampleAnimationChannel(const AnimationChannel& channel, uint32_t keyCount,
                             uint32_t interval, float time, float fraction);
}
