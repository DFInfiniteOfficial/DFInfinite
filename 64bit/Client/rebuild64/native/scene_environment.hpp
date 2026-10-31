#pragma once
// Fog math, EnvironmentLighting and the request registry live in environment_types.hpp /
// environment_registry.hpp. This header keeps the render-side state boundary.
#include "environment_registry.hpp"
namespace df64::render {
// Render-side state boundary. Each frame takes one value snapshot shared by terrain, props and actors.
// The numeric fog/fog-colour calls edit the diagnostic baseline exactly as before. Environment requests
// (013183f0) go through the registry; once any request was dispatched, beginFrame() builds the snapshot
// from the registry objects over that baseline (objects override only what they feed: no object, no upload).
class EnvironmentState {
    EnvironmentLighting lighting_;
    EnvironmentRequestManager requests_;
    LightRequestManager lights_;
    EnvironmentRenderFeed feed_;
    EnvironmentLighting frame_;
    bool registryActive_=false;
public:
    const EnvironmentLighting& snapshot()const{return registryActive_?frame_:lighting_;}
    const EnvironmentLighting& baseline()const{return lighting_;}
    // Middleware 013cc030 retains raw RGB (alpha zero), but clamps/rounds
    // the fixed-function packed RGB. Disassembly uses truncation after +0.5.
    void fogColor(const std::array<float,3>& rgb){
        const auto packed=packFogColorRgb(rgb);
        lighting_.fogColor={rgb[0],rgb[1],rgb[2],0};lighting_.packedFogColor=packed;
        if(registryActive_)frame_=feedOver(frame_);
    }
    void fog(const LinearFogUpdate& update){lighting_.fogParams=updateLinearFog(lighting_.fogParams,update);if(registryActive_)frame_=feedOver(frame_);}
    EnvironmentRequestManager& requests(){return requests_;}
    const EnvironmentRequestManager& requests()const{return requests_;}
    const LightRequestManager& lights()const{return lights_;}
    EnvDispatchResult dispatch(const std::vector<EnvRequest>& requests){
        if(!requests.empty())registryActive_=true;
        return requests_.dispatch(requests);
    }
    EnvDispatchResult dispatchLights(const std::vector<LightRequest>& requests){return lights_.dispatch(requests);}
    // 013c5550 + 013e5120 + 013a54f0 at the frame TotalTime (seconds). No-op baseline until a request arrives.
    const EnvironmentLighting& beginFrame(double totalTime){
        if(!std::isfinite(totalTime))throw std::runtime_error("non-finite environment frame time");
        if(registryActive_)frame_=feed_.build(requests_.registry(),totalTime,lighting_);
        return snapshot();
    }
    bool registryActive()const{return registryActive_;}
private:
    // Re-apply baseline edits to an already built frame without advancing time.
    EnvironmentLighting feedOver(const EnvironmentLighting& built)const{
        auto next=built;
        if(!(built.present&env_present::fog)){next.fogParams=lighting_.fogParams;next.fogColor=lighting_.fogColor;next.packedFogColor=lighting_.packedFogColor;}
        return next;
    }
};
}
