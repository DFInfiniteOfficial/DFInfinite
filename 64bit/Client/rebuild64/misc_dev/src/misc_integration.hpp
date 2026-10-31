#pragma once
// Public surface of misc_dev (INTEGRATION.md): the cloud layer (SFGlobalHemisphere draw) for mw_world.cpp and the
// remaining "other" engine requests (MISC_IMPL.md) for mw_engine.cpp. Nothing here changes an existing route: the
// engine calls MiscRequests::dispatch after the audio/combat/visual/particle layers and before its own switch.
#include "proxy_runtime.hpp"
#include "scene_environment.hpp"
#include <array>
#include <filesystem>
#include <functional>
#include <map>
#include <memory>
#include <optional>
#include <set>
#include <string>
struct IDirect3DDevice9;
namespace df64 {class ShaderDefinitions;class ResourceCatalog;namespace render {class ShaderSources;}}
namespace df64::misc {
using Record=mw::Record;
using Mat=std::array<float,16>;

// ---------------------------------------------------------------- cloud layer (013c5ec0, 0129c460, 013a4f50)
struct CloudAssets {
    IDirect3DDevice9* device=nullptr;
    std::filesystem::path root;                 // dataRoot(): xml/, mesh/, texture/
    const render::ShaderSources* sources=nullptr;
    const ShaderDefinitions* shaders=nullptr;
    const ResourceCatalog* catalog=nullptr;
};
class CloudLayer {
public:
    explicit CloudLayer(const CloudAssets& assets);
    ~CloudLayer();
    CloudLayer(const CloudLayer&)=delete;CloudLayer& operator=(const CloudLayer&)=delete;
    // The hemisphere step of the environment pass (after sky objects / planets / sky objects, 012c6340 order).
    // `lighting` is this frame's EnvironmentLighting (main feed); view/projection are the scene camera's.
    // Returns the number of hemisphere draws (0 or 1). Asset failures are reported once, never thrown.
    size_t draw(const render::EnvironmentRegistry& registry,const render::EnvironmentLighting& lighting,const std::array<float,3>& eye,
        const Mat& view,const Mat& projection,double totalTime,double frameTime);
    struct Stats {size_t frames=0,draws=0,selections=0,assetFailures=0,drawFailures=0;std::array<float,4> cloudParams{};};
    const Stats& stats()const;
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};

// ---------------------------------------------------------------- other engine requests
struct MiscCamera {
    std::array<float,3> eye{0,0,0};std::array<float,4> rotation{0,0,0,1};   // x,y,z,w
    float fov=0.78539819f,nearPlane=1,farPlane=500;bool active=false;
};
struct MiscHost {
    std::function<void(const Record&)> post;                                              // Java receive queue
    std::function<uint64_t(uint64_t)> newGuid;                                            // GUID service 0120b1c0 vtbl+4 stand-in
    std::function<bool(uint64_t,std::array<float,3>&,std::array<float,4>&)> objectPose;    // engine placement (16.16 -> float)
    std::function<bool(uint64_t,const std::array<float,3>&,const std::array<float,4>&)> place;   // 012e5520 = 0x7a absolute set
    std::function<std::optional<MiscCamera>(uint64_t)> camera;                            // camera manager map (01312350)
    std::function<std::array<int,2>()> viewport;                                          // camera+0x330/+0x334
    std::function<bool()> sceneExists;                                                    // system manager +0x1c
};
class MiscRequests {
public:
    explicit MiscRequests(MiscHost host);
    ~MiscRequests();
    static bool handles(uint16_t id);
    // Returns true when the id belongs to this layer (it is then fully handled, including receipts).
    bool dispatch(const Record& r,double totalTime);
    // Per-frame timer driver (0126ac60 -> 012ef680 for SFInterpolatingTimerObject), after request dispatch.
    void tick(double totalTime,double frameTime);
    struct Stats {size_t cameraInfo=0,timersCreated=0,timersModified=0,timersDeleted=0,timerPlacements=0,systemRequests=0,terrainEditor=0,dropped=0;};
    const Stats& stats()const;
    size_t activeTimers()const;
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
