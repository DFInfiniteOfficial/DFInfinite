# Integration — misc_dev (cloud layer + other engine requests)

**Not applied.** Check mode only prepared copies under `misc_dev/out/icheck` (manifest with source hashes:
`out/icheck/manifest.json`). No existing file was modified.

## Workflow (from `C:\DFInfinite64`)

```powershell
& rebuild64\misc_dev\tools\compile.ps1          # check copies + own CMake (misc_dev\out) + compile, /W4 /WX; runs nothing
& rebuild64\misc_dev\tools\integrate.ps1        # check copies only
& rebuild64\misc_dev\tools\integrate.ps1 -Apply # coordinator only: rerun the check first; refuses if any source hash changed
```

TEMP/TMP are set to `rebuild64\tmp`. `-Apply` writes the four files in place (line endings/BOM preserved) and records
`out/applied.json`; then the normal `build.ps1` builds `dfmisc` inside SFMiddleWare64 (link check disabled there). Every
anchor must occur exactly once, otherwise nothing is written.

## Edits (minimal anchors)

| File | Anchor | Edit |
|---|---|---|
| `CMakeLists.txt` | `target_link_libraries(SFMiddleWare64 PRIVATE dfaudio)` | after it: link check OFF, `add_subdirectory(misc_dev ...)`, link `dfmisc` |
| `native/middleware/mw_engine.hpp` | `namespace df64::mw {` + `class GameWorld;class CombatRuntime;` | forward declaration `df64::misc::MiscRequests` |
| | `std::unique_ptr<CombatRuntime> combat_;` | member `std::unique_ptr<misc::MiscRequests> misc_;` |
| `native/middleware/mw_engine.cpp` | `#include "attachment_physics.hpp"` | `#include "misc_integration.hpp"` |
| | `cameras_.onCreate=...cameraStreaming(c);};` (init) | construct `MiscRequests` with host lambdas: Java post, local GUID, engine placement (`objects().placement`), 0x7a absolute set, camera map lookup (`audioLookup`), back-buffer size, scene exists |
| | `switch(r.id){` + `case 0xad:` (dispatch) | `if(misc_ && misc_->dispatch(r,clockTotal_))return;` — after ui2d/audio/combat/visual/particles, so none of their ids move; intercepts 0x6f before the camera case |
| | `profile.mark("requests");` (tick) | `misc_->tick(totalTime, frameTime)` (interpolating timers after request dispatch) |
| `native/middleware/mw_world.cpp` | `#include "../texture.hpp"` | `#include "misc_integration.hpp"` |
| | `std::map<std::string,SkyAsset> skyAssets;` | member `std::unique_ptr<misc::CloudLayer> clouds;` (destroyed before the device) |
| | the hemisphere `Unimplemented ... not reconstructed` line in `drawSky` | lazily create `CloudLayer{device, root, sources, shaders, catalog}` and `drawn += clouds->draw(registry, lighting, eye, view, projection, totalTime, frameTime)` |

Ids taken by `MiscRequests::handles`: 0x6f, 0xa8, 0x52e, 0x52d, 0x2f5, 0x521, 0x384, 0x388, 0x513, 0x493, 0x519, 0x52b,
0x2cc–0x2d1, 0x34c–0x34e, 0x3bf, 0x3c1, 0x6e9–0x6ec, 0x6f0. None of them is handled by the main code today
(0x6f returned -1 from `cameras_.handle`).

## Coordination notes
- Codex (combat/main) concurrently edits mw_engine.cpp/mw_world.cpp: rerun the check right before `-Apply`; a changed
  anchor fails loudly. `swim_dev` and `visual_dev`/`particles_dev`/`audio_dev` anchors are untouched by these edits.
- Behaviour visible after integration: `stats.skyDrawn` counts the hemisphere (+1); the sky log line changes accordingly.
  Default regression captures do not go through mw_world.cpp.
- Not part of this package (findings for the main feed, see MISC_IMPL.md 1.5): planet slot order and per-frame zeroing.
