# Particle integration — prepared copies only

2026-10-25. Nothing outside particles_dev was modified. `tools/integrate.ps1` defaults to check mode, writes all patched files to `out/icheck`, and fails unless every anchor occurs exactly once. Read `PARTICLES_IMPL.md` before applying: this package is partial and exact rain/snow is not enabled.

## Build / check

From C:\DFInfinite64, run `rebuild64\particles_dev\tools\integrate.ps1`, then `rebuild64\particles_dev\tools\compile.ps1`. These only prepare copies and compile this package plus copied middleware objects. CMake source is particles_dev, binary directory is particles_dev/out, x64 Release, /MT /W4 /WX. TEMP/TMP are rebuild64/tmp. Never run main build.ps1, tests or client for this task.

`-Apply` exists for a future coordinator after isolation is explicitly lifted. Do not invoke it under the present instructions. It validates source and proposed-patch hashes against the last check manifest before writing any target file. If another agent changes an anchor or source, rerun check and compile. It is not a merge tool; do not weaken uniqueness checks to force a stale patch.

## Exact edits generated (review out/icheck versus current files)

1. Main rebuild64/CMakeLists.txt: after the existing region_objects.cpp/actor_world.cpp target_sources line, add_subdirectory(particles_dev), link SFMiddleWare64 to dfparticles. Parent already supplies LegacyEffect, assets/texture/catalog, generated proxy structs/runtime, and graphics implementations. No new main build script or generators.
2. native/middleware/mw_world.hpp: include particle_system.hpp and add `particles::ParticleSystem& particles()`.
3. mw_world.cpp: include particle_d3d9.hpp/particle_random.hpp; own ParticleSystem and D3D9Renderer; construct after engine object registry; original-law RNG stream with explicit independent seed 1 (fidelity limitation); visible callback checks active registry placement and hidden flag. Add getter, forget hook, draw before 2D overlay, pass view/view-projection/time/environment snapshot, report unsupported draws, release particle renderer references in both lost-device paths. Keep preview off.
4. mw_engine.cpp: configure host callbacks beside physics unlink setup: post Java receipt, allocate GUID, insert engine-only object (not actor mesh assembly), remove engine object, query pose, move engine placement, diagnostic. Dispatch only 0x84/0x85/0x129/0x27b/0x233 before default switch. Standard/Tri1 currently produce explicit -1 failure receipts. Existing 0x7a/0x7e stay in their engine handlers and share the registry. No unrelated actor/relation request is intercepted.

## Host contracts / unfinished integration

- Single engine/render thread. Call refreshPositions before drawing. Pose changes from external relations must be applied to the shared registry before this call. Retirement is hidden by the visible callback; final deletion calls forget.
- Post callback must exist before any request that can request a receipt. Insert must reject duplicates; remove must release the engine object/GUID through the coordinator's GUID service. Current host GUID service is itself a documented local stand-in.
- D3D9Renderer::Host::selectPass validates that the caller ALREADY selected the appropriate original HDR/motion render target. It must not mutate render targets. Default accepts only non-HDR/motionBlur=1. Need an actual render-pass integration for everything else.
- Frame sceneDepth is non-owning, valid throughout draw, original encoding/coordinate space. Current check copies do not provide it, so depth-aware explosions explicitly report unsupported.
- Native camera-to-object 0x235 and bone-emitter 0x1f9 are missing. Coordinate with visual_dev rather than claiming registry position polling implements their full semantics. Do not add a second owner for relation GUIDs.
- No automatic environment percentage -> generic rain substitution. The exact render-box internals must be ported before enabling real weather. Preview exists only as explicitly named development scaffolding.
- Current check copies compile against current middleware. Independently prepared visual_dev/audio_dev copies are not composed here; rerun and resolve both sets when the coordinator merges them.

See out/icheck/manifest.json for checked original/patched hashes. No live middleware was patched or launched.
