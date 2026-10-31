// Link check only (built, never run as part of the build-first phase): references the whole integration surface so
// that unresolved symbols show up at link time in the isolated ui_dev build.
#include "ui_integration.hpp"
#include "ui2d_d3d9.hpp"
#include "proxy_structs.gen.hpp"
#include "../../native/df64_paths.hpp"
int main(int argc,char**){
    using namespace df64;
    size_t posted=0;
    ui2d::Ui2DSystem::Host host;
    host.post=[&posted](const mw::Record&){++posted;};
    host.newGuid=[](uint64_t g){return g;};
    ui2d::Ui2DSystem ui(host);
    if(argc>1){   // only with an argument: needs a window/device, so never exercised by default
        auto backend=ui2d::createD3D9Backend(nullptr,std::filesystem::path(df64path::data()/L"texture"));
        ui.backend(std::move(backend));
    }
    ui2d::setNewInputMethod(true);
    mw::px::P153_eep text;text.bsG=1;text.bT=1;text.awP=true;text.Visible=true;text.bsK=std::string("x");
    ui.dispatch(*text.to());
    mw::px::P1581_jog info;info.jMS=3;info.TextureName=std::string("gui/none.dds");
    ui.dispatch(*info.to());
    ui.render();ui.windowActive(true);ui.deviceLost();ui.deviceReset();
    return ui2d::Ui2DSystem::handles(0x99) && posted==2 ? 0 : 1;
}
