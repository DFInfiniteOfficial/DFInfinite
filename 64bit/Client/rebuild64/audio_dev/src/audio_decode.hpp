#pragma once
#include <cstdint>
#include <filesystem>
#include <memory>
#include <vector>
namespace df64::audio {
struct Sample {
    uint32_t rate=0,channels=0;
    std::vector<float> pcm;
    uint64_t frames()const{return channels?pcm.size()/channels:0;}
    int32_t lengthMs()const;
};
std::shared_ptr<const Sample> decodeSample(const std::filesystem::path& path);
// File-backed Vorbis decoder, bounded decoded memory. Owned by backend worker.
class VorbisStream {
public:
    explicit VorbisStream(const std::filesystem::path& path);
    ~VorbisStream();
    uint32_t rate()const;
    uint32_t channels()const;
    uint32_t frames()const;
    void seek(uint32_t frame);
    size_t read(float* destination,size_t frameCount);
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
