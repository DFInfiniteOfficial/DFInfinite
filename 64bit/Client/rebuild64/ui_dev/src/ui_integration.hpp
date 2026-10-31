#pragma once
// Narrow integration interface of the 2D UI layer (SF2DRequestManager 01314d00 + SF2DSceneManager 01210be0) for the
// x64 SFMiddleWare. Called by:
//   - the engine-request router (mw_engine.cpp ClientEngineModule::dispatch): Ui2DSystem::handles(id) -> dispatch(r)
//     for 0x93 0x94 0x95 0x96 0x97 0x98 0x99 0x9a 0x461 0x62d; replies are posted through Host::post
//     (receipt 0xdb ny for every type except 0x62d, which answers 0x62e imi);
//   - the render host (mw_world.cpp GameWorld::frame): render() after the 3D scene, immediately before EndScene;
//     deviceLost()/deviceReset() around a D3D9 device reset;
//   - n_setNewInputMethod (mw_natives.cpp): ui2d::setNewInputMethod(b) (global 0198ddb3: sprite clip -> scissor);
//   - window activation (focus) changes: windowActive(bool).
// No D3D type appears here; the D3D9 backend is created with ui2d_d3d9.hpp createD3D9Backend.
#include "ui2d_backend.hpp"
#include <cstdint>
#include <functional>
#include <memory>
namespace df64::mw {struct Record;}
namespace df64::ui2d {
class Scene;
// Global "new GUI" flag DAT_0198ddb3, written by setNewInputMethod 00a5dcf0 together with HID+0x31 [D]. Process-wide
// like the original so it does not depend on module creation order.
void setNewInputMethod(bool on);
bool newInputMethod();
// [2026-10-28] SF2DSpriteDC pixel source (the browser host, native/middleware/mw_browser.cpp, registers it; none = blank surface).
// Called for every drawn SpriteDC with its CallID (= the browser handle) before the draw; full = the surface has never been
// filled. Returns true with BGRA rows (frame.strideBytes per row) and the rectangle to copy into the surface texture.
struct SurfaceFrame {const uint8_t* pixels=nullptr;uint32_t strideBytes=0;RectI rect{};};
using SurfaceSource=bool(*)(uint64_t callId,bool full,SurfaceFrame& frame);
void setSurfaceSource(SurfaceSource source);

struct Ui2DStats {uint64_t requests=0,receipts=0,textureInfos=0,unknown=0,framesDrawn=0,sprites=0,texts=0,polyLines=0,missingFonts=0;};

class Ui2DSystem {
public:
    struct Host {
        std::function<void(const mw::Record&)> post;      // JavaModule::post (response queue root 0xc0)
        std::function<uint64_t(uint64_t)> newGuid;        // AssignGUID: GUIDGen 0120b1c0 vtbl[1] stand-in; null = ObjectGUID
    };
    explicit Ui2DSystem(Host host);
    ~Ui2DSystem();
    Ui2DSystem(const Ui2DSystem&)=delete;Ui2DSystem& operator=(const Ui2DSystem&)=delete;
    static bool handles(uint16_t id);
    // Attach (or replace with nullptr) the renderer. Without a backend, font/texture requests fail (-1 / imi -5).
    void backend(std::unique_ptr<Backend> b);
    Backend* backend()const{return backend_.get();}
    // One 2D request (any of handles()). Never throws for malformed requests; the result goes into the receipt.
    void dispatch(const mw::Record& r);
    // Scene manager +0x08 enable byte (writer unknown; default on).
    void enabled(bool on){enabled_=on;}
    bool enabled()const{return enabled_;}
    // Draw pass: between BeginScene and EndScene, after the 3D scene and post effects.
    void render();
    void deviceLost();
    void deviceReset();
    // Focus/activation hook: the hardware cursor properties are re-applied on the next frame after re-activation.
    void windowActive(bool active);
    const Ui2DStats& stats()const{return stats_;}
private:
    struct Manager;
    Host host_;std::unique_ptr<Backend> backend_;std::unique_ptr<Scene> scene_;std::unique_ptr<Manager> manager_;
    bool enabled_=true;Ui2DStats stats_;
};
}
