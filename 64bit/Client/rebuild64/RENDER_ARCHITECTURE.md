# Renderer boundary for the x64 rebuild

## Direction

The goal is a maintainable 64-bit engine that can gain a modern graphics backend and later modernized assets. DX9 remains the compatibility reference while the native client is reconstructed. Gameplay and wire formats are independent of graphics modernization. Resource import/upload and initial shader/material/indexed-draw contracts are implemented. This is not a complete renderer or a modern DirectX backend.

## Implemented dependency structure

`dfassets` reads the original formats without graphics APIs. `dfrender_data` converts decoded assets to validated, owning CPU upload data. `dfbackend_d3d9` translates that data into DX9 resources. The original-Java resource bridge links only to `dfassets`.

- `native/render_data.hpp`: standalone mesh/texture descriptions with no Windows, COM or DirectX types. Vertex attributes, semantics, index widths, BC compression, mip/face layout and alpha encoding are explicit. Original bytes are preserved. Color encoding is explicitly unspecified for legacy files; no automatic sRGB reinterpretation.
- `native/render_assets.cpp`: legacy import adapter and validation before GPU access. Bounds, buffer sizes, index values, duplicate semantics, duplicate subresources, cube dimensions and mip layouts are checked.
- `native/render_device.hpp`: owning opaque mesh/texture resources and an upload interface. Consumers do not receive backend device pointers. The uploader takes ownership of GPU allocations, not caller-owned CPU buffers; CPU packets can be released after synchronous upload.
- `native/d3d9_uploader.cpp`: concrete DX9 implementation and device retention. `graphics.hpp/cpp` remain explicitly backend-specific inspection and low-level APIs.
- `native/render_upload_test.cpp`: real consumer compiled with a guard against Windows headers; uploads original goblin geometry and texture using only the portable interface, then releases CPU and GPU resources independently.

The packet currently owns a copy of source data. This favors explicit lifetime and correctness during reconstruction. Streaming can later move owned buffers or use upload jobs with explicit lifetime/fence ownership; no performance gain is claimed for this refactor.

## Future backend rules

1. Add a separate backend target consuming the same CPU data and resource interfaces. Keep graphics headers and device-specific synchronization inside that backend.
2. Keep legacy file decoding separate from modern authoring/import formats. New asset importers should produce the same semantic data, extending supported formats deliberately when needed.
3. Introduce scene instances, materials, lighting and render-pass inputs without copying DX9 fixed-function state into the public API. Define these from actual scene requirements as they are implemented.
4. Treat the original `.teq` effects as a compatibility implementation, not a portable shader format. Modern shaders and their material parameter bindings require explicit work and visual qualification. Resource separation does not automatically translate shaders.
5. Keep animation/game simulation transforms and timing outside the backend. Projection conventions, texture sampling, color-space handling and shader packing require backend-specific comparison tests.
6. Qualify each new backend with upload checks, then image comparisons and representative scenes, before changing the client default. Performance claims require measured frame time, memory use and streaming behavior.

## Verified at the initial resource-separation milestone

- Full x64 build and existing integration checks passed: 1,316 geometry assertions, 815 resource JNI assertions, 1,024 native utility assertions, plus terrain checks.
- 16 new CPU contract checks passed, including malformed buffer/index/attribute/subresource rejection. Public contract compilation uses no Windows headers.
- 21,458 geometry/collision/navmesh files passed regression; all 12,474 static meshes now also pass upload-data conversion. Collision/navigation are not routed through the renderer.
- 897 animation/skinned assets passed regression; all 529 skinned meshes now also pass conversion.
- All 11,696 DDS textures pass conversion, independent payload checks and lossless source serialization.
- Actual RTX 3090 DX9 checks passed after the refactor: original resource byte readback, 1,024 exact offscreen pixels and the platform-independent resource consumer.
- Existing JDK startup local-reference warning remains. No game client, server or deployment was run. No copied assets or main-project files were changed.

Reproduce with `build.ps1 -Test -GraphicsTest`, `tools/test_geometry_assets.py`, `tools/test_animation_assets.py`, and `tools/test_texture_assets.py` under this isolated rebuild directory. The x86 shader comparison harness was updated to include the new adapter source; its full shader suite was not rerun because shader compilation logic did not change.

## Remaining boundary work

Resource upload and the first shader/material/indexed-draw path now have this abstraction; see [DRAW_PIPELINE.md](DRAW_PIPELINE.md) for current tests and limits. Original material XML/effect semantics, complete world rendering, presentation, device loss and asynchronous resource retirement remain. The client remains incomplete and cannot yet establish full visual/gameplay equivalence.
