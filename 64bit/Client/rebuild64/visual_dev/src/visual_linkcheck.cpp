// Link only. Never executed by the isolated build.
#include "visual_integration.hpp"
#include "../../native/df64_paths.hpp"
int main(int argc,char**){
    if(argc>1){ // constructor references all adapter symbols; no device is opened by the build
        df64::ActorDispatch actors;df64::ActorDefinitions definitions({});df64::ShaderDefinitions shaders({});df64::ResourceCatalog catalog({});df64::WorldBindings bindings({});
        df64::ActorSpawner spawner(actors,definitions,df64path::data());
        df64::visual::VisualSystem visuals(actors,spawner,definitions,shaders,catalog,bindings,{});
        df64::visual::VisualRenderer renderer(nullptr,visuals,catalog);visuals.track(1,"");visuals.advanceActor(1,0,0,false);visuals.tick(0);(void)visuals.dispatch(*df64::mw::makeRecord(0x61),0);(void)renderer.draw(actors,{}, {},0,0,{});
    }
    return df64::visual::VisualSystem::handles(0xa3)?0:1;
}
