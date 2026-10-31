# 2D UI layer: integration edits (to apply after the test/fix agent finishes)

Written 2026-10-25 (Claude, isolated UI agent). Nothing outside `rebuild64\ui_dev` was modified. All edits below are
small and anchored on text (not line numbers, which the other agent may have shifted). Spec: `specs/requests/01_ui_2d.md`;
what is implemented: `ui_dev/UI_IMPL.md`.

**Scripted form:** `ui_dev/tools/integrate.ps1` performs exactly sections 1-5 as anchored text replacements (each
anchor must match once, else nothing is written). Default mode patches COPIES into `ui_dev/out/icheck`; the isolated
CMake then compiles the patched `mw_world.cpp`, `mw_engine.cpp`, `mw_natives.cpp` (target `dfui2d_icheck`): done
2026-10-25 against the tree as it was then, rc=0. `integrate.ps1 -Apply` patches the real files (coordinator only,
after the test agent is finished; rerun the check first if those files changed since). Then build with `build.ps1`.

Integration surface (`ui_dev/src/ui_integration.hpp`, `ui_dev/src/ui2d_d3d9.hpp`):

| Call | Where | Purpose |
|---|---|---|
| `ui2d::Ui2DSystem::handles(id)` / `dispatch(r)` | `ClientEngineModule::dispatch` | 0x93 0x94 0x95 0x96 0x97 0x98 0x99 0x9a 0x461 0x62d |
| `Ui2DSystem::Host{post,newGuid}` | `ClientEngineModule::init` | replies: 0xdb `ny` receipts, 0x62e `imi` via `JavaModule::post` |
| `ui2d::createD3D9Backend(device, dataRoot()/L"texture")` | `ClientEngineModule::init` | D3D9 + D3DX renderer on the GameWorld device |
| `Ui2DSystem::render()` | `GameWorld::frame` right before `EndScene` (+ 2D-only frame without a camera) | draw pass 01210be0 |
| `Ui2DSystem::deviceLost()/deviceReset()` | GameWorld device-lost path (reset not implemented in GameWorld yet) | ID3DXSprite/ID3DXFont OnLost/OnReset |
| `ui2d::setNewInputMethod(b)` | `n_setNewInputMethod` | global 0198ddb3: sprite clip -> scissor |
| `Ui2DSystem::windowActive(bool)` | `ClientEngineModule::tick` (focus poll) | re-apply hardware cursor after re-activation |

## 1. `rebuild64/CMakeLists.txt` (3 lines)

After the line `target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)` add:

```cmake
target_sources(SFMiddleWare64 PRIVATE ui_dev/src/ui2d_scene.cpp ui_dev/src/ui2d_system.cpp ui_dev/src/ui2d_d3d9.cpp)
target_include_directories(SFMiddleWare64 PRIVATE ui_dev/src)
add_custom_command(TARGET SFMiddleWare64 POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different "${CMAKE_CURRENT_SOURCE_DIR}/toolchain/d3dx-9.29.952.8/build/native/release/bin/x64/D3DX9_43.dll" "$<TARGET_FILE_DIR:SFMiddleWare64>/D3DX9_43.dll")
```

The D3DX include directory already reaches SFMiddleWare64 through `dfbackend_d3d9` (SYSTEM PUBLIC); no `d3dx9.lib` is
linked (run-time `GetProcAddress`, like `legacy_effect.cpp`). The DLL copy is only the fallback after System32
`d3dx9_39.dll` (see UI_IMPL.md 4). The existing `/W4 /WX /permissive- /guard:cf` foreach applies unchanged (the code
compiles clean under it in the isolated build).

**`build.ps1`: no change.** (Optional: delete `rebuild64\ui_dev\out` afterwards; it is the isolated build dir only.)

## 2. `native/middleware/mw_world.hpp` + `mw_world.cpp` (GameWorld render hooks)

`mw_world.hpp`: add `#include <functional>` next to `#include <memory>`, and in `class GameWorld` `public:` after
`WorldFrameStats frame(...)`:

```cpp
    // 2D UI layer (ui_dev/INTEGRATION.md): overlay() runs after the 3D scene, immediately before EndScene (01210be0 is
    // the last call before EndScene in 012c6340); lost() runs when Present reports D3DERR_DEVICELOST.
    IDirect3DDevice9* device();
    void overlay(std::function<void()> draw,std::function<void()> lost);
    // Frame without a scene camera (load screen before Java creates a camera): clear, 2D pass, present.
    WorldFrameStats overlayFrame();
```

`mw_world.cpp`:
- In `struct GameWorld::Impl` after `uint64_t frameIndex=0;uint32_t localGuid=0;` add
  `std::function<void()> overlay,onLost;`
- In `GameWorld::frame`, replace
  `    }catch(...){device->EndScene();throw;}`
  with
  `        if(m.overlay)m.overlay();`
  `    }catch(...){device->EndScene();throw;}`
  (i.e. the overlay call is the last statement inside the existing `try`, after the actor draw).
- In `GameWorld::frame`, replace
  `    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");}`
  with
  `    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");if(m.onLost)m.onLost();}`
- Append before the closing `}` of the namespace:

```cpp
IDirect3DDevice9* GameWorld::device(){return impl_->device.Get();}
void GameWorld::overlay(std::function<void()> draw,std::function<void()> lost){impl_->overlay=std::move(draw);impl_->onLost=std::move(lost);}
WorldFrameStats GameWorld::overlayFrame(){
    auto& m=*impl_;WorldFrameStats stats;auto* device=m.device.Get();
    if(m.lost)return stats;
    D3DVIEWPORT9 viewport{0,0,m.width,m.height,0,1};graphicsCheck(device->SetViewport(&viewport),"overlay viewport");
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff000000,1,0),"overlay clear");
    graphicsCheck(device->BeginScene(),"overlay begin scene");
    try{if(m.overlay)m.overlay();}catch(...){device->EndScene();throw;}
    graphicsCheck(device->EndScene(),"overlay end scene");
    const HRESULT hr=device->Present(nullptr,nullptr,nullptr,nullptr);
    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");if(m.onLost)m.onLost();}
    else{graphicsCheck(hr,"overlay present");stats.presented=true;}
    return stats;
}
```

When lost-device recovery is implemented in GameWorld (not yet: it reports and stops), call
`ui2d->deviceLost()` before `IDirect3DDevice9::Reset` and `ui2d->deviceReset()` after it succeeds (the `onLost` hook
above already calls `deviceLost()`; then only `deviceReset()` is missing).

## 3. `native/middleware/mw_engine.hpp`

- Add `#include "ui_integration.hpp"` after `#include "mw_physics.hpp"`.
- In `public:` after `GameWorld* world(){return world_.get();}` add
  `    ui2d::Ui2DSystem* ui2d(){return ui2d_.get();}`
- In `private:` directly AFTER the line `std::unique_ptr<GameWorld> world_;` add
  `    std::unique_ptr<ui2d::Ui2DSystem> ui2d_;   // after world_: destroyed first (releases D3DX objects before the device)`
  and `    int lastActive_=-1;`

## 4. `native/middleware/mw_engine.cpp`

- Add `#include "ui2d_d3d9.hpp"` after `#include "proxy_structs.gen.hpp"`.
- In `ClientEngineModule::init`, directly before `cameras_.onCreate=[this]...` add:

```cpp
    // 2D UI layer (SF2DRequestManager 01314d00 / SF2DSceneManager 01210be0): ui_dev/INTEGRATION.md.
    ui2d_=std::make_unique<ui2d::Ui2DSystem>(ui2d::Ui2DSystem::Host{
        [this](const Record& rec){if(app_.java)app_.java->post(rec);},
        [this](uint64_t hint){return world_?world_->newLocalGuid(hint):hint;}});
    if(world_){
        try{ui2d_->backend(ui2d::createD3D9Backend(world_->device(),dataRoot()/L"texture"));}
        catch(const std::exception& e){logError("ClientEngine",std::string("2D layer unavailable: ")+e.what());
            Unimplemented::get().report("2D layer",0,"D3D9 backend",e.what());}
        world_->overlay([this]{if(ui2d_)ui2d_->render();},[this]{if(ui2d_)ui2d_->deviceLost();});
    }
```

- In `ClientEngineModule::dispatch`, directly before `    switch(r.id){` add:
  `    if(ui2d::Ui2DSystem::handles(r.id)){ui2d_->dispatch(r);return;}   // receipts 0xdb ny, 0x62d -> 0x62e imi`
- In `ClientEngineModule::tick`, replace
  `    if(!have){if(!bootCamera_.valid)return;camera=bootCamera_;}`
  with

```cpp
    if(ui2d_ && app_.window){   // focus hook: hardware cursor re-applied after re-activation
        const int active=GetForegroundWindow()==app_.window->handle()?1:0;
        if(active!=lastActive_){lastActive_=active;ui2d_->windowActive(active!=0);}
    }
    if(!have){
        if(!bootCamera_.valid){
            // No scene camera yet (load screen): the original frame still runs the 2D pass on an empty scene.
            if(!(app_.window && app_.window->state()==window_state::minimized)){
                try{(void)world_->overlayFrame();}catch(const std::exception& e){Unimplemented::get().report("world frame",0,"GameWorld::overlayFrame",e.what());}
            }
            return;
        }
        camera=bootCamera_;
    }
```

(`world_` is non-null there: `tick` returns earlier with `if(!world_)return;`.)

## 5. `native/middleware/mw_natives.cpp` (n_setNewInputMethod flag)

- Add `#include "ui_integration.hpp"` after `#include "mw_window.hpp"`.
- Replace
  `void JNICALL n_setNewInputMethod(JNIEnv*,jclass,jboolean b){if(hid())hid()->newInputMethod(b!=JNI_FALSE);}`
  with
  `void JNICALL n_setNewInputMethod(JNIEnv*,jclass,jboolean b){if(hid())hid()->newInputMethod(b!=JNI_FALSE);ui2d::setNewInputMethod(b!=JNI_FALSE);}   // 00a5dcf0 also writes 0198ddb3 [D]`

## 6. Unimplemented report

Nothing to edit: the 10 ids stop appearing as "no native handler" in `reports/sfmiddleware64_unimplemented.json`
once routed; 0x95 and unknown ids are reported under category "2D request" by the layer itself.

## 7. Documentation

`HANDOFF.md` / `PLAYABLE_AB.md` were not touched (isolation rule). After integration: add a "2D UI" row to the
HANDOFF table (compile-only, unverified) and copy the "To verify later" list of `ui_dev/UI_IMPL.md`.
