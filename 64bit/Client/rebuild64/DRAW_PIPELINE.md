# Shader, material and draw separation

Subsequent original-effect and world-reference integration is recorded in [ORIGINAL_RENDER_INTEGRATION.md](ORIGINAL_RENDER_INTEGRATION.md); the milestone counts below describe the preceding command-path implementation.

All work is inside `C:\DFInfinite64\rebuild64`. No game/client/stack was launched. Original copied assets and gameplay code remain unchanged.

## Implemented

`render_commands.hpp` defines API-independent logical shader selection, material descriptions, indexed triangle draws and render passes. Materials bind a shader, texture, tint, filter, addressing and blend mode. Draws carry an explicit row-major world/view/projection transform. Shared immutable resource references keep a submitted batch alive independently of caller-owned import data. Order is preserved; no transparent-draw sorting or batching changes were introduced.

`d3d9_shaders.cpp` is the backend implementation of two explicit utility programs: clip-space textured and world-transformed textured. They compile to real vertex/pixel shaders and are cached per backend instance. DX9's half-texel correction lives here. The logical program and draw descriptions contain no DX9 bytecode, register numbers, COM types or compiler flags. These utility programs do NOT replace Darkfall's authored effects or lighting.

`d3d9_uploader.cpp` now implements the draw device as well as uploads. It preflights the whole batch for ownership, layout, ranges and target compatibility before clearing/drawing. State capture/restore covers the shader, constants, sampler and render-state changes. Resources from another backend instance are rejected, even on the same physical device. Additional active render targets are rejected so a single-target clear cannot silently change other attachments. Execution is synchronous and must be serialized by the caller on the render thread; thread scheduling and asynchronous retirement are not implemented.

`shader_sources.hpp/cpp` owns a frozen source bundle with explicit legacy-effect language metadata. The original 449 effect files and 50 include files are read into it without conversion. The legacy compiler now resolves includes solely from the bundle; traversal, missing files and duplicate normalized names are rejected. Original source language remains explicitly backend-specific. A modern backend will need its own shader implementations/artifacts, not pretend that legacy FX is portable.

## Verification

- Full x64 build passed with warnings treated as errors.
- 28 platform-independent contract checks passed, including invalid material state, non-finite transforms, shader traversal/missing/duplicate source rejection.
- Existing terrain, 1,316 geometry, 815 resource JNI and 1,024 utility JNI assertions passed. Existing JDK startup warning remains.
- New programmable command tests: 2,048 exact GPU pixels across two indexed subranges, world-transform scaling and material tint. Additional 3,072 pixels verify straight-alpha, premultiplied-alpha and additive blend equations within one integer step per channel.
- Four invalid batch cases reject before changing target pixels: overflowing index start, malformed triangle count, oversized viewport and foreign material. Render-state restoration and material lifetime checks passed.
- Existing 1,024-pixel fixed-function reference and original mesh/texture upload readbacks remain passing.
- All these GPU checks also passed in the isolated x86 comparison harness.
- All 449 original effects still produce byte-identical compilation reports before/after the source-bundle change in both compiler modes (`shader_bundle_parity.json`). x86/x64 outcomes and diagnostics also match (`shader_architecture_parity.json`). Original flags compile 307/449; experimental legacy flags compile 441/449. Existing failures were retained, not hidden or fixed by shader edits.

Commands: `build.ps1 -Test -GraphicsTest`, `test-shader-architecture.ps1`.

## Limits and next integration work

The new draw path is a tested foundation, not a playable scene or completed port. Its current material schema covers the two utility programs only. Original shader XML, material/effect semantic binding, technique selection, skeleton skinning, lights, depth attachments, shadows, water, terrain and UI passes still need integration. Render-target creation and presentation remain backend-specific. No visual equivalence claim is supported for a whole game scene.

The broader native client also still needs engine JNI/message lifecycle, physics/controllers, networking, audio and complete UI. Component tests do not establish a 100% complete or playable client. The next work must connect original authored materials/effects and scene instances without substituting the utility shaders for them.
