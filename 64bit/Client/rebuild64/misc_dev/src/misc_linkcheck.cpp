// Link check only: references every integration entry point of dfmisc. NEVER executed (compile.ps1 builds it and
// stops); running it would create a window-less D3D9 dependency on purpose-free data.
#include "misc_integration.hpp"
#include "cloud_params.hpp"
#include <cstdio>
int main(int argc,char**){
    if(argc>=0){std::puts("dfmisc link check: not meant to run");return 0;}
    using namespace df64;
    misc::MiscRequests requests{misc::MiscHost{}};
    (void)misc::MiscRequests::handles(0x6f);
    mw::Record r(0x6f);(void)requests.dispatch(r,0);requests.tick(0,0);(void)requests.stats();(void)requests.activeTimers();
    misc::CloudLayer clouds{misc::CloudAssets{}};
    render::EnvironmentRegistry registry;render::EnvironmentLighting lighting;
    (void)clouds.draw(registry,lighting,{0,0,0},misc::Mat{},misc::Mat{},0,0);(void)clouds.stats();
    misc::HemisphereLayers layers;(void)layers.select(8,.62f);
    (void)misc::planetSlots(registry,{0,0,0});
    return 0;
}
