#pragma once
#include "proxy_runtime.hpp"
#include <filesystem>
#include <functional>
#include <memory>
namespace df64::audio {
// Caller-thread API. tick() uses the same seconds clock as dispatch(); no device
// is opened by the constructor. initializeOutput() is explicit and failure-safe.
class AudioSystem {
public:
    struct Pose {mw::Vec3 position{};mw::Quat rotation{};};
    struct Host {
        std::function<void(const mw::Record&)> post;
        std::function<uint64_t(uint64_t)> newGuid;
        std::function<void(uint64_t)> releaseGuid;
        std::function<void(uint64_t)> removeRelations;
        std::function<bool(uint64_t,Pose&)> objectPose;
        std::function<bool(uint64_t,Pose&)> cameraPose;
    };
    AudioSystem(Host host,const std::filesystem::path& dataRoot);
    ~AudioSystem();
    AudioSystem(const AudioSystem&)=delete;
    AudioSystem& operator=(const AudioSystem&)=delete;
    static bool handles(uint16_t id);
    bool initializeOutput(); // false: NOSOUND substitute, requests/durations still work
    void dispatch(const mw::Record& request,double gameSeconds);
    // Observe shared resource configuration without swallowing other managers' flags.
    bool tryDispatch(const mw::Record& request,double gameSeconds);
    void removeRelations(uint64_t objectOrRelation);
    void tick(double gameSeconds);
    // Relation layer owns placement policy. Camera fallback is opt-in, and never
    // overrides an explicit relation pose on the same frame.
    bool listenerPose(uint64_t microphone,mw::Vec3 position,mw::Vec3 front,mw::Vec3 up);
    bool emitterPose(uint64_t sound,mw::Vec3 position);
    // Animation-driven sounds (AAC 012cf640, audit 3 L3-08): 012eb4a0 places an existing 3D audio object and 01232c80
    // starts it exactly like the 0x69 Play command; false when the GUID is not a 3D audio object. stopSound = 0126a120
    // (the object leaves the scenegraph: its channel stops), like the 0x69 Stop command.
    bool playAt(uint64_t sound,mw::Vec3 position,double gameSeconds);
    bool stopSound(uint64_t sound);
    void cameraFallback(mw::Vec3 position,mw::Vec3 front,mw::Vec3 up);
    void cameraFallback(const std::array<float,3>& position,const std::array<float,4>& xyzw);
    void useAudioCache(bool enabled);
    // [2026-11-01 underwater audio] (not original) the camera is under water (the mirror's cameraUnderwater bit): the weather
    // ambience (rain under audio/weather, wind / gust loops) is ducked to kUnderwaterAmbienceGain, eased over ~0.25 s.
    void setListenerUnderwater(bool underwater);
    static constexpr float kUnderwaterAmbienceGain=0.12f;
    // true for a weather ambience asset (pure; the tests check it): audio/weather/..., or an environmental/ asset whose leaf
    // has the word "rain" or "wind" (not windmill)
    static bool weatherAmbience(const std::filesystem::path& file);
    void shutdown();
    // Actual SFGUIDClientServer service in the copied client: allocate copies
    // the supplied seed (RET 8), release is RET 4 (0120d910 / 0125cd30).
    static uint64_t originalGuid(uint64_t seed){return seed;}
    static void originalReleaseGuid(uint64_t){}
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
