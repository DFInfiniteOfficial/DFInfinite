# Darkfall Infinite native x64 rebuild

**Start here for continuation or handoff: [HANDOFF.md](HANDOFF.md).** Keep that document current; milestone notes below are historical context.

This is a separate development workspace, copied from C:\DFStandalone0.31. The original project is read-only.

## Initial target

Establish a genuine x64 native build and Java/native boundary using the original game classes, then replace the native client modules incrementally. The original assets, simulation semantics, and network layout remain the compatibility contract.

The copied 32-bit binaries are references, not converted binaries. Ghidra C exports are evidence, not compilable original engine source. Do not launch the copied game or server scripts: their paths and endpoints have not been migrated.

## Milestones

1. Full physical workspace copy and isolation audit.
2. PE dependency/export inventory and JNI contract inventory.
3. Build a real x64 SFJNIUtils compatibility DLL, preserving Java int-based handle APIs with an opaque handle table rather than truncating pointers.
4. Exercise it against the original game JAR on an isolated x64 JVM without starting the game or contacting a server.
5. Recover and implement asset loading, middleware lifecycle/message dispatch, rendering and animation, physics/controllers, audio/UI, and network integration, each behind compatibility tests.
6. Only after these modules exist: headless world loading, visual comparison, and isolated playable-client validation.

No estimate of complete gameplay equivalence is implied by an early build passing.

## Current result

Latest integration: [LIVE_DISPATCH_SPATIAL_ENVIRONMENT.md](LIVE_DISPATCH_SPATIAL_ENVIRONMENT.md) covers persistent render-side actor dispatch, the binary-identified fmod timer path, shared fog state consumed by the scene, and conservative spatial prop lookup. The full client remains unplayable.

Latest continuation: [ACTOR_TRACKS_PROP_PAGES.md](ACTOR_TRACKS_PROP_PAGES.md) covers recovered track-position rules, numeric fog update masks, shared prop-page frame lifetime and texture/effect eviction. Live actor dispatch and full spatial world-prop paging remain unfinished.

Current animated-actor and world-terrain work: [ANIMATED_ACTORS_WORLD_STREAMING.md](ANIMATED_ACTORS_WORLD_STREAMING.md). The x64 bootstrap renders an original goblin run clip through its unchanged skin shader, with exact x86/x64 frame comparisons. A seven-frame traversal pages terrain meshes across the full 614-tile catalog with exact unculled-reference pixels. Original camera-relative fog conversion is recovered; live environment requests, gameplay actors and playable-client integration remain unfinished.

Earlier streaming and actor foundations: [STREAMING_ACTOR_FOUNDATIONS.md](STREAMING_ACTOR_FOUNDATIONS.md). The S18 viewer now culls rigid offscreen objects and evicts/reloads unused meshes with exact camera-travel pixel comparisons. Shared frame lighting remains visually unchanged. Reference-pose matrices are checked across 529 original skinned meshes; animated actor rendering and playable-client integration remain unfinished.

Latest resident scene and material work: [RESIDENT_SCENE_MATERIALS.md](RESIDENT_SCENE_MATERIALS.md). S18 now submits all 2,179 static placements / 6,803 object subsets, including trees, water and metal, with repeated-frame x86/x64 pixel parity. A diagnostic pan/zoom viewer and hidden presentation test exist; original-client visual fidelity and gameplay remain unverified.

Latest assembled-scene work: [WORLD_SCENE_INTEGRATION.md](WORLD_SCENE_INTEGRATION.md). The x64 bootstrap now renders all 614 terrain placements and an S18 scene with 1,280 supported object instances. Fresh bootstrap captures match the x86 harness exactly. These are offline scene captures; material coverage, interactive rendering and gameplay remain incomplete.

Latest original material, DDS and terrain integration: [MATERIAL_TERRAIN_INTEGRATION.md](MATERIAL_TERRAIN_INTEGRATION.md). Original building and terrain fixture pixels match between x86/x64 harnesses; world-wide material-reference audits pass with remaining empty-texture cases explicitly recorded. This remains component verification, not full-world or gameplay equivalence.

Latest original-effect and world-reference integration: [ORIGINAL_RENDER_INTEGRATION.md](ORIGINAL_RENDER_INTEGRATION.md). An unchanged original effect now renders in the test harness, and authored render references resolve across all levels. Full world drawing and playable-client integration remain incomplete.

Shader/material/draw separation and verification: [DRAW_PIPELINE.md](DRAW_PIPELINE.md).

The resource pipeline is now separated from the DX9 backend for future renderer modernization: [RENDER_ARCHITECTURE.md](RENDER_ARCHITECTURE.md). The current implementation and its limitations are documented there.

Latest native asset, rendering, animation and shader work: [MILESTONE_03.md](MILESTONE_03.md), following [MILESTONE_02.md](MILESTONE_02.md). Both distinguish verified component results from the remaining playable-client work.

The full independent copy and first native x64 implementation are complete. See [PORT_STATUS.md](PORT_STATUS.md) for verified results, copy drift details, limitations, and the next implementation sequence. This is not yet a playable x64 client.
