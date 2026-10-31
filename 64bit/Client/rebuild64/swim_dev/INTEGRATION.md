# swim_dev: integration edits (apply after the other agent finishes)

Written 2026-10-25 (Claude, isolated agents). Nothing outside `rebuild64\swim_dev` was modified. What is implemented:
`SWIM_IMPL.md` (physics extension layer: swim, ladder, horse, hover, mount swim, tank, boat, platforms / dynamic pairs,
remaining physics-manager and sensor-manager ids).

**Scripted form:** `swim_dev\tools\integrate.ps1` performs exactly the edits below as anchored text replacements: the
base edits (sections 1-3) inline, the topic edits from `tools\edits_boat.ps1`, `edits_platform.ps1`, `edits_sensor.ps1`
(dot-sourced in name order, same `Edit` function). Each anchor must match exactly once, else nothing is written. Default
mode patches COPIES into `swim_dev\out\icheck` (plus unmodified copies of every other `native\*.hpp` and
`native\middleware\*.hpp`, so relative includes resolve to the patched headers); `swim_dev\tools\compile.ps1` runs that
check and compiles the patched `mw_physics.cpp`, `mw_engine.cpp`, `mw_combat.cpp` (target `dfswim_icheck`) and the layer
(`dfswim`): done 2026-10-25 against the tree as it was then, rc 0, 0 warnings. Not linked, not run.

**Codex is editing `physics_sim.hpp`, `mw_physics.*`, `mw_engine.cpp`, `mw_combat.cpp`. Rerun `tools\compile.ps1`
(check mode) immediately before `integrate.ps1 -Apply`.** If an anchor fails, re-place that one edit by hand (each is a
short hook) and rerun the check. `-Apply` refuses to run twice (`controllerStep` already present) and refuses when
any patched file or swim_dev source changed after the last successful `compile.ps1` (stamp `out\icheck.ok`). Then build with
`build.ps1`. Optional: delete `swim_dev\out` (isolated build dir).

## 1. `rebuild64/CMakeLists.txt`
After `target_sources(SFMiddleWare64 PRIVATE native/middleware/net_codec.cpp native/middleware/mw_net.cpp)`:
```cmake
file(GLOB DF64_PHYSEXT_SOURCES CONFIGURE_DEPENDS swim_dev/src/physics_ext.cpp swim_dev/src/*_requests.cpp)
target_sources(SFMiddleWare64 PRIVATE ${DF64_PHYSEXT_SOURCES})
target_include_directories(SFMiddleWare64 PRIVATE swim_dev/src)
```

## 2. `native/physics_sim.hpp` (class `Simulation`; behaviour unchanged while the hooks are empty)
| Source | Anchor | Edit |
| --- | --- | --- |
| base | `    std::function<void(Body&)> doubleJump;` | before it: hooks `controllerStep, controllerPost, waterQuery`, `controllerRest`, `frameReset, extStepBegin, extStepEnd` |
| base | `}else if(b.controller){ctrl=b.controller.get();walkStep(*ctrl,b);}` (stepBody) | append `else if(controllerStep)controllerStep(b);` |
| base | `if(ctrl)walkPost(*ctrl,b);` | append `else if(controllerPost)controllerPost(b);` |
| base | `if(b.controller){   // 012d8200 [D]` (restUpdate) | prefix `if(controllerRest && controllerRest(b,stable,rest)){}` + `else ` |
| base | `)waterUpdate(b);}` (stepOnce) | `){if(waterQuery)waterQuery(b);else waterUpdate(b);}}` |
| base | `        ++stats_.steps;` / `        if(stepEnd)stepEnd();` | append `extStepBegin()` / `extStepEnd()` calls |
| base | `        return steps;` (run) | prefix `if(steps && frameReset)frameReset();` |
| base | `    // 0133e8c0 [D]: stick to the ground` | insert public `bool stickAlong(Body&,const V3& dir,float dist)` (groundStick with the caller's direction/distance) |
| boat | `    void respond(Body& b,Info& info,bool& done,bool refresh){` | before it: public `boatConstrain`, `sweepSkip` hooks + private `constrainFor()` (013d48b0 for boats) |
| boat | the two `constrainDirection(normals(b),…)` calls in `respond` | `constrainFor(…)` |
| boat | `            if(o.physicsType&ignoreMask)return;` (sweep) | append the `sweepSkip` call (013d9160 boat part) |
| platform | `    struct Info {float toi=1.0f;bool hit=false,pen=false;Contact contact;};` | before it: public `pairFilter`, `dynamicObjects`, `dynamicObject`, `ladderContact` hooks and `collideMasked()` |
| platform | `        if(c.otherDynamic)return false;   // dynamic-vs-dynamic …` (refreshContact, 2 lines) | refresh dynamic contacts against the other body |
| platform | `        scene_.query(sweptBox(b,from,to),[&](const StaticObject& o){` and the lines up to `if(any)…` in sweep | named pair lambda + filter + `otherDynamic` marking; static query then the dynamic candidates |
| platform | first lines of `void collide(Body& b){` | ignore-mask parameter (default 0) |

## 3. `native/middleware/mw_physics.cpp` (NativePhysics)
| Source | Anchor | Edit |
| --- | --- | --- |
| base | `#include "../world_collision.hpp"` | add `#include "physics_ext.hpp"` |
| base | `    Simulation sim_;` | member `physext::Extensions ext_{sim_,world_.scene(),Host{newGuid, setPose, post -> responses_, body -> ensureBody, {}}}` (declared after sim_, destroyed first) |
| base | `        switch(r.id){` + `        case physics_ids::walkController:` (request) | before the switch: `if(ext_.handles(r.id))` -> `ext_.request`, `lastControllerGuid_` = created GUID, receipt 0xce unless the module posted its own |
| base | `        if(mask&8){   // 012e85d0: attach controller` | prefix `ext_.detachBody` + `if((mask&8) && ext_.owns(iQX)){detach streams + walk controller; ext_.attach; wake}else ` |
| base | `        if(mask&0x10){   // 012e8df0: detach` | first statement `ext_.detachBody(b->guid);` |
| base | `        sim_.removeBody(guid);` (unlink) | prefix `ext_.bodyRemoved(guid);` |
| base | `visualAttachments_.change(sim_,walk_,other_,g,attach,collision)` | `other_` -> `ext_.controllers()` |
| base | `        sim_.run(totalTime);` (step) | append `ext_.frame(totalTime);` |
| platform | `                h.brP=ladder;   // LadderContact [I: …]` (0xd5) | `sim_.ladderContact` (0125e940 facing test) when set |
| platform | `        if(mask&0x20)Unimplemented::get().report("physics modify",…` | 0x88 mask 0x20 (012e9250: −1 without controller, else response 0x387 `ffs`) |
`otherController()` / `other_` become dead (left in place). The 0x202/0x224 switch case is unreachable after the hook.

## 4. `native/middleware/mw_physics.hpp` (sensor)
Anchor `constexpr uint16_t otherPhysicsRequests[]={0x87,`: prepend the sensor-module ids 0x9c, 0x9d, 0xa1, 0x180, 0x209,
0x20c, 0x290, 0x29f, 0x33a-0x33e, 0x48f, 0x52c, 0x5ba, 0x684 so `mw_engine.cpp` routes them to the physics (whose
request() gives the extension layer first refusal).

## 5. `native/middleware/mw_engine.cpp` (sensor)
Anchor `        physicsHost_=std::make_unique<EnginePhysicsHost>(*world_);`: append a block setting the three engine-query
functions the sensor module defines (`df64::mw::physicsSensorNodes` = `world_->sceneNodes`, `physicsSensorObject` =
`world_->objectPose`, `physicsSensorCamera` = `cameras_.audioLookup(g)->view.eye`). No engine behaviour change.

## 6. `native/middleware/mw_combat.cpp` (sensor) — **riskiest anchor (Codex edits this file)**
Anchor ` case 0x33c:{receipt=0xd0;engine=r.header[1];`: prefix `if(!m.areas.count(r.header[1]))return false;` so a 0x33c
for a sensor that is not one of CombatRuntime's areas falls through to the physics -> sensor module (01310b30 deletes any
kind). If dropped, 0x33c for sphere/AOI sensors returns −5 (only server-side senders use them).

## 7. Integration surface (`physext::Extensions`, `swim_dev/src/physics_ext.hpp`)
| Call | Purpose |
| --- | --- |
| `handles(id)` / `request(r, ckF, ownReceipt)` | all ids of the modules (SWIM_IMPL.md 3.1 / 3.2) |
| `owns(guid)` / `attach(guid, body)` / `detachBody(body)` / `bodyRemoved(body)` | 0x88 mask 8 / 0x10, 0x7e |
| `frame(totalTime)` | per-frame vtbl+0x08 (ladder/horse/tank alignment) and module frame work (0x209) |
| `controllers()` | map for visual_dev `AttachmentPhysicsState::change` (`.object` / `.attached`) |
| `Host::riverUv` | optional: river triangle UVs for the flow direction (none in the x64 collision data yet) |
New modules: add `src/<topic>_requests.cpp` (picked up by the CMake glob) and register its factory in `physics_ext.cpp`.
