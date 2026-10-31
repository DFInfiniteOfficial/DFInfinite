# Enhanced vegetation textures (mod_trees): integration note (2026-10-25)

Scope: trees, bushes, shrubs, plants that use treepineshader / treepineshadervp / defaultshader_a(_cw). Grass is NOT
included (other agent; meshes/textures named grass/wheat/straw are excluded). Module name stays `mod_trees` and ONE
switch covers all vegetation. Texture-only: same meshes, UVs, effects, packs, alpha-test law, wind. Collision and
server line of sight untouched. Classic path never consults the table.

Sources: `src/mod_trees.{hpp,cpp}` (library `dfdx11_mod_trees`), `src/mod_trees_tests.cpp` (`dfdx11_mod_trees_tests`,
build dir `out_mod_trees`). Assets: `C:\DFInfinite64\rebuild64\assets_enhanced\trees\` (`overrides.tsv`, `*.dds`,
`MANIFEST.json`, `preview\`, `source\` = real copies of the Unity files). Converter: `assets_enhanced\trees\tools\convert_trees.py`.
Reports/images: `reports/mod_trees/`.

## Switch

`DF64_ENHANCED` (master, also `<Enhanced>`) + `DF64_TREE_TEXTURES=0|1` (feature override, XML `<EnhancedTrees>`), same
strict values as the other features (0|1|true|false|on|off|classic|enhanced). In `native/middleware/mw_core.{hpp,cpp}`:
1. `EnhancedSettings`: add `bool trees=false;` and include it in `any()`.
2. `all()` lambda: also set `e.trees=on`.
3. `features[]`: add `{"EnhancedTrees",L"DF64_TREE_TEXTURES",&EnhancedSettings::trees}`.
4. log line in world_renderer_dx11.cpp (`dx11 visuals:`): add `" trees="+(enh_.trees?"on":"off")`.
(`modtrees::resolveSwitch/switchFromEnvironment` implement the same rule for fixtures/tools.)

## The one code change in the game renderer (`native/middleware/world_renderer_dx11.cpp`)

Link `dfdx11_mod_trees` (or compile `dx11_dev/src/mod_trees.cpp` into the same target as mod_props), `#include "mod_trees.hpp"`.
Member: `modtrees::OverrideTable trees_;` loaded once when the renderer is created:
```cpp
if(enh_.trees)trees_=modtrees::OverrideTable::load(portRoot()/L"assets_enhanced");   // reads assets_enhanced\trees\overrides.tsv
```
Prop texture upload (currently line ~464, `for(const auto id:pf_.textureUploads)...`):
```cpp
for(const auto id:pf_.textureUploads){std::optional<render::TextureData> enhanced;
    if(enh_.trees&&trees_.size())if(const auto* r=data_.catalog->byId(id))enhanced=trees_.texture(r->name);   // nullopt = keep original
    propTextures_[id]=dx11::uploadOriginalTexture(gpu_,enhanced?*enhanced:props_.textureData(id));}
```
That is all: key = the authored resource name the stream already resolved (`texture/dds/<name>.dds`, normalized inside
`find`), value = a legacy-header DDS that `readTexture`/`prepareTexture`/`uploadOriginalTexture` already accept
(bark DXT1 = BC1_UNORM, leaves DXT5 = BC3_UNORM straight alpha, full mips to 4x4). No shader/pack change: leaves keep
`LinearSampler_2` + the original alpha test (alpha > 127/255). An unreadable/missing enhanced file silently falls back to
the original (never a hole). world_stream11 and region_objects.cpp need NO change (D3D9 stays classic, so the D3D9 parity
counters are unaffected: same draws, same texture ids; only the bytes behind an id differ).

GPU budget note: enhanced barks are 2048 (DXT1 2.8 MB with mips) vs 0.17 MB originals; leaves 1024 DXT5 (1.4 MB) vs 0.17 MB.
PropWorld's `gpuByteBudget` counts the ORIGINAL bytes, so total resident vegetation VRAM can be up to ~10x the accounted
value for those ids (whole set on disk: see MANIFEST bytes, roughly 100-130 MB). Fine on the owner's GPU; if the budget must
be exact, add `enhanced->surfaces` bytes to the accounting at the same place.

## What is replaced (MANIFEST.json is authoritative; `overrides.tsv` is what the game reads)

- BARK (tiling trunk textures, ~31 of them incl. the top 15 by placement): detail transfer. The ORIGINAL low frequencies
  (colour, moss bands, root/ground gradients, 2-column atlases) are kept exactly in place; the high-frequency relief comes
  from a seamless Unity bark of matching type (Flora PW_Tree_Spruce_D for pines, BEP Conifer/Oak/Beech/Crackle/Dry/Dead/
  Gnarly bark, Gaia birch). UV layout identical by construction; periodic filters keep the wrap seamless. 4x resolution.
- LEAVES (single-branch cards): card swap with BEP branch cards (Conifer_01, AutumnBrench_01/02, Oak/Beech branch, Bush_01..06,
  Shrub_03, Old_Branch). Fitted per card (mirror/scale/offset, scored on an 8x8 cutout-coverage grid so canopy mass stays
  where it was); cutout coverage is EXACTLY the original's (rank threshold, binary mip0, verified after BC3 decode); mips are
  coverage-preserving (per-level alpha scale) so distance density does not change; colours mean/std-matched to the original
  (keeps biome palette, autumn/green, and the shader's colour-as-pseudo-normal term). PvP: same silhouette area per card.
- KEPT ORIGINAL (reported, not replaced): snow/ice barks and needles (no Unity snow equivalent), real multi-cell leaf atlases
  (jungle_veg*, palm fronds, pod/arum, pine001 with sub-cells, bush_dead001, cactus), bare twig cards (pine_tree_broken_branches,
  veg_branches_dead), blossom cards (almond), flowers, building/prop textures that merely sit on vegetation meshes.

## Verification

`dfdx11_mod_trees_tests --unit` (switch + table + every enhanced DDS loads with mips), `--inventory` (world scan),
`--views reports/mod_trees/views.txt` (classic | enhanced PNG strips, `views.json`: overridden draws and painted-pixel
coverage per view). Regenerate assets: `python -I assets_enhanced\trees\tools\convert_trees.py [stems...] [-stem to drop]`.
