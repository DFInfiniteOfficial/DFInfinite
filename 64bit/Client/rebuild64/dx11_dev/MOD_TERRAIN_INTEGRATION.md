# MOD_TERRAIN - enhanced terrain ground textures (DX11 only)

Visual modernization behind a switch. Gameplay stays original: terrain geometry, palettes, blend weights,
collision, the `terrain_new_*mat(3).teq` effects and their UV scale are unchanged. Only the 24 most-used ground
textures are swapped for owner-owned Gaia Pro / BIG Environment Pack Reforged ground layers; 9 are kept classic.
Classic stays the default.

## Files

| What | Where |
| --- | --- |
| Override table + switch + asset root (API neutral, no D3D) | `dx11_dev/src/mod_terrain.hpp`, `mod_terrain.cpp` |
| Hidden fixture (classic vs enhanced PNGs, table/manifest/DDS checks) | `dx11_dev/src/mod_terrain_tests.cpp`, target `dfdx11_mod_terrain_tests`, build dir `dx11_dev/out_mod_terrain` |
| Enhanced DDS (24) + `MANIFEST.json` (source, package, licence, sha256, gains, mapping) | `assets_enhanced/terrain/` |
| Converter / inventory / thumbnails | `assets_enhanced/terrain/tools/` (`inventory.py`, `convert_terrain.py`, `candidates.py`) |
| Fixture output | `dx11_dev/reports/mod_terrain/` |

## Switches

* `DF64_TERRAIN_TEXTURES=0|1` (also `on/off/true/false/classic/enhanced`) - terrain textures only; wins when set.
* `DF64_ENHANCED=0|1` - master switch; turns terrain textures on with the other enhanced features when
  `DF64_TERRAIN_TEXTURES` is unset.
* XML (recommended, same pattern as the others in `mw_core.cpp`): `<Enhanced>` master, `<EnhancedTerrainTextures>`.
* `DF64_ENHANCED_ASSETS=<dir>` - optional asset root override (else `<exe dir>\assets_enhanced` if it has
  `terrain\`, else the dev tree `C:\DFInfinite64\rebuild64\assets_enhanced`).

## Facts the design relies on (verified)

* The DX11 client loads one texture per palette slot: `TerrainWorld::paletteTexture(id)` = materials `layers[0].name + ".dds"`
  (the Near layer, `world_stream11.cpp`), bound as `NearSampler<slot>` in `world_renderer_dx11.cpp bindTerrainTextures`.
  Far / NearNormal are never sampled (`terrain_new.teq` Far block is commented out).
* UVs: fixed triplanar scale 0.058 per object-space unit => one repeat = 17.24 m. Gaia layers are authored for
  2-9 m repeats, so the converter bakes `repeat` x `repeat` copies of the source into each 2048 texture
  (8.6 m per source repeat for ground and rock, 4.3 m for autumn leaves, 17.2 m for snow). `Override::uvScale` is 1.0 for every shipped
  asset: the draw path must NOT rescale UVs.
* Alpha: `NearColor.w = 0.0` after blending and the pass has AlphaTest/AlphaBlend off, so texture alpha is unused.
  The originals are DXT1 with 1-bit punch-through texels (RGB decodes black); the enhanced files are opaque DXT1.
* Format: enhanced files use the LEGACY DDS header with FourCC `DXT1`, 2048x2048, full mips to 1x1 - exactly
  what `df64::readTexture` accepts (it rejects DX10 headers), so the existing `prepareTexture` +
  `dx11::uploadOriginalTexture` path is used unchanged. Colour data is gamma-encoded like the originals (UNORM, not sRGB).

## Wiring (client: `native/middleware/world_renderer_dx11.cpp`, `mw_core.*`, root `CMakeLists.txt`)

1. Root `CMakeLists.txt`: add `${DF64_DX11_SRC}/mod_terrain.cpp` to `dfdx11_runtime` (it needs only the CRT and
   `GetModuleFileNameW`, i.e. kernel32).
2. `mw_core.hpp` `EnhancedSettings`: add `bool terrain=false;`. `mw_core.cpp`: add `e.terrain` to the `all()`
   lambda (so `DF64_ENHANCED=1` / `<Enhanced>` turns it on) and a feature row
   `{"EnhancedTerrainTextures",L"DF64_TERRAIN_TEXTURES",&EnhancedSettings::terrain}`.
   (Equivalent stand-alone: `df64::modterrain::enabledFromEnvironment()` implements the same env precedence.)
3. `DX11WorldRenderer`: `#include "mod_terrain.hpp"`, member
   `modterrain::TerrainTextureOverrides terrainOverrides_{false,{}};`, set in the constructor:
   ```cpp
   terrainOverrides_=modterrain::TerrainTextureOverrides(enh_.terrain,modterrain::defaultAssetRoot());
   if(enh_.terrain){on+=" terrain("+std::to_string(terrainOverrides_.availableCount())+"/"+std::to_string(modterrain::overrides().size())+")";
       if(!terrainOverrides_.availableCount())logWarn("GameWorld","enhanced terrain textures: no files under "+terrainOverrides_.assetRoot().string());}
   ```
4. `bindTerrainTextures` - replace the upload of a missing palette id (cache stays keyed by palette id):
   ```cpp
   if(t==terrainTextures_.end()){render::TextureData data;bool done=false;
       if(terrainOverrides_.enabled())if(const auto* m=assets_.materials.find(s.palette[slot]))
           if(const auto file=terrainOverrides_.resolve(m->layers[0].name)){
               try{data=prepareTexture(readTexture(readAsset(*file)));done=true;}
               catch(const std::exception& e){logWarn("GameWorld","enhanced terrain texture "+file->string()+": "+e.what());}}
       if(!done)data=terrain_.paletteTexture(s.palette[slot]);
       t=terrainTextures_.emplace(s.palette[slot],dx11::uploadOriginalTexture(gpu_,data)).first;}
   ```
   Any failure falls back to the classic texture for that id. Nothing else changes (effects, samplers,
   shadows receiver packs and draw order all use the same SRV). If the switch is ever toggled at runtime,
   clear `terrainTextures_`.
5. D3D9 backend: no change (enhanced features are DX11 only, `mw_world.cpp` already passes `EnhancedSettings{}` to D3D9).

Cost: 24 x 2.8 MB BC1 (2048, full mips) = ~67 MB if every biome is resident; typically 5-10 are resident.
Originals are 0.7 MB each at 1024. If VRAM matters, `convert_terrain.py` can emit 1024 (`SIZE=1024`).

## Shipping

Copy `assets_enhanced\terrain\*.dds` and `assets_enhanced\terrain\MANIFEST.json` next to the client as
`<client dir>\assets_enhanced\terrain\`. Do NOT ship `terrain\source\` (Unity source copies) or `terrain\tools\`.
Licence: Unity Asset Store EULA, owner-owned purchase, in-game use only, no redistribution of source files.
The DDS are derived game assets inside the client package, as for water/sky.

## Regenerate / test

```
set PYTHONDONTWRITEBYTECODE=1
python -I rebuild64\assets_enhanced\terrain\tools\inventory.py        (texture inventory, usage, thumbnails)
python -I rebuild64\assets_enhanced\terrain\tools\convert_terrain.py  (all, or list original names)
cmake -S rebuild64\dx11_dev -B rebuild64\dx11_dev\out_mod_terrain -A x64
cmake --build rebuild64\dx11_dev\out_mod_terrain --config Release --target dfdx11_mod_terrain_tests
rebuild64\dx11_dev\out_mod_terrain\Release\dfdx11_mod_terrain_tests.exe   (hidden, offscreen)
```
