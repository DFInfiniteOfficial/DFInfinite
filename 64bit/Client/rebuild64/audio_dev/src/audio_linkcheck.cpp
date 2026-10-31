// Compile/link only. No build step runs this executable.
#include "audio_integration.hpp"
#include "audio_backend.hpp"
#include "proxy_structs.gen.hpp"
#include "../../native/df64_paths.hpp"
int main(int argc,char**){
    df64::audio::AudioSystem::Host host;host.post=[](const df64::mw::Record&){};host.newGuid=[](uint64_t value){return value;};
    df64::audio::AudioSystem system(std::move(host),df64path::data());
    if(argc>1)(void)system.initializeOutput();
    df64::mw::px::P294_kge mic;mic.kqJ=1;mic.Active=true;mic.fVT=1;mic.fTm=df64::mw::Vec3{0,0,1};mic.fTl=df64::mw::Vec3{0,1,0};
    system.dispatch(*mic.to(),0);system.cameraFallback({},{0,0,1},{0,1,0});
    (void)system.listenerPose(1,{},{0,0,1},{0,1,0});(void)system.emitterPose(2,{});system.useAudioCache(true);system.tick(0);system.shutdown();
    return df64::audio::AudioSystem::handles(0x138)?0:1;
}
