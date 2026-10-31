# MOD_BUILDINGS - enhanced building textures (DX11 only)

Visual modernization behind a switch. Gameplay stays original: building meshes, UVs, collision, placement and the prop
effects (defaultshader / defaultshader_a / tentshader / prop_alphametal / armoursharp) are unchanged. Only the textures
the building subsets bind (`LinearSampler_2` = authored SF_DEFAULT texture) are swapped, keyed by the original texture.
Classic stays the default. STATUS: API and paths fixed; asset set in progress (see Status at the end).

## Files

| What | Where |
| --- | --- |
| Override table + switch + asset root (API neutral, no D3D) | `dx11_dev/src/mod_buildings.hpp`, `mod_buildings.cpp` (+ generated `mod_buildings_table.inc`, `mod_buildings_kept.inc`) |
| Hidden fixture (classic vs enhanced town PNGs, table/manifest/DDS checks) | `dx11_dev/src/mod_buildings_tests.cpp`, target `dfdx11_mod_buildings_tests`, build dir `dx11_dev/out_mod_buildings` |
| Inventory / OBJ export tool | `dx11_dev/src/mod_buildings_tool.cpp`, target `dfdx11_mod_buildings_tool` |
| Enhanced DDS + `MANIFEST.json` (source, package, licence, sha256, mapping) + `MESHY_LEDGER.json` | `assets_enhanced/buildings/` |
| Inventory, converters, Meshy client, UV bake | `assets_enhanced/buildings/tools/` |
| Fixture output | `dx11_dev/reports/mod_buildings/` |

## Switches

* `DF64_BUILDING_TEXTURES=0|1` (also `on/off/true/false/classic/enhanced`) - building textures only; wins when set.
* `DF64_ENHANCED=0|1` - master switch; turns building textures on with the other enhanced features when
  `DF64_BUILDING_TEXTURES` is unset.
* XML (same pattern as the others in `mw_core.cpp`): `<Enhanced>` master, `<EnhancedBuildingTextures>`.
* `DF64_ENHANCED_ASSETS=<dir>` - optional asset root (else `<exe dir>\assets_enhanced` if it has `buildings\`, else the dev
  tree `C:\DFInfinite64\rebuild64\assets_enhanced`).

## Key / format contract

* Key = the catalog resource the authored subset texture resolves to (`resolveDdsTexture`), by lower-case stem:
  `texture/dds/harbour_stone01.dds` -> `harbour_stone01`. `find()` / `resolve()` accept the resource name, the stem or
  the authored name (folder, extension, case ignored). A texture shared by non-building props gets the same enhanced
  file there too (same texture = same look; intended).
* Files: LEGACY DDS header, `DXT1` (opaque originals) or `DXT5` (originals whose alpha is used: `defaultshader_a*` cutout
  windows/fences/foliage, `prop_alphametal`/`armoursharp` metal masks - the original alpha is upscaled and kept, so cutout
  coverage and the metal mask stay where they were), full mip chain. `df64::readTexture` + `prepareTexture` +
  `dx11::uploadOriginalTexture` load them unchanged. UV layout is identical to the original (`scale` only says how
  much larger the file is); the draw path must NOT rescale UVs. Colour data gamma-encoded like the originals (UNORM).

## Wiring (client: `native/middleware/world_renderer_dx11.cpp`, `mw_core.*`, root `CMakeLists.txt`)

1. Root `CMakeLists.txt`: add `${DF64_DX11_SRC}/mod_buildings.cpp` to `dfdx11_runtime` (CRT + `GetModuleFileNameW` only).
2. `mw_core.hpp` `EnhancedSettings`: add `bool buildings=false;`. `mw_core.cpp`: add `e.buildings` to the `all()` lambda and a
   feature row `{"EnhancedBuildingTextures",L"DF64_BUILDING_TEXTURES",&EnhancedSettings::buildings}`.
   (Stand-alone equivalent: `df64::modbuildings::enabledFromEnvironment()`.)
3. `DX11WorldRenderer`: `#include "mod_buildings.hpp"`, member
   `modbuildings::BuildingTextureOverrides buildingOverrides_{false,{}};`, set in the constructor:
   ```cpp
   buildingOverrides_=modbuildings::BuildingTextureOverrides(enh_.buildings,modbuildings::defaultAssetRoot());
   if(enh_.buildings){on+=" buildings("+std::to_string(buildingOverrides_.availableCount())+"/"+std::to_string(modbuildings::overrides().size())+")";
       if(!buildingOverrides_.availableCount())logWarn("GameWorld","enhanced building textures: no files under "+buildingOverrides_.assetRoot().string());}
   ```
4. Prop texture upload (currently `for(const auto id:pf_.textureUploads)propTextures_[id]=dx11::uploadOriginalTexture(gpu_,props_.textureData(id));`):
   ```cpp
   for(const auto id:pf_.textureUploads){bool done=false;
       if(buildingOverrides_.enabled())if(const auto* r=data_.catalog->byId(id))if(const auto file=buildingOverrides_.resolve(r->name)){
           try{propTextures_[id]=dx11::uploadOriginalTexture(gpu_,prepareTexture(readTexture(readAsset(*file))));done=true;}
           catch(const std::exception& e){logWarn("GameWorld","enhanced building texture "+file->string()+": "+e.what());}}
       if(!done)propTextures_[id]=dx11::uploadOriginalTexture(gpu_,props_.textureData(id));}
   ```
   The model (`world_stream11` PropWorld) is NOT changed: residency, budgets, culling and the D3D9 parity counters still
   see the original texture (its measured bytes); only the GPU copy differs. Any failure falls back to classic for that id.
   If the switch is toggled at runtime, clear `propTextures_` (ids re-upload on the next frame's uploads).
5. D3D9 backend: no change (enhanced features are DX11 only).

## Shipping

Copy `assets_enhanced\buildings\*.dds` + `MANIFEST.json` next to the client as `<client dir>\assets_enhanced\buildings\`.
Do NOT ship `buildings\source\` (Unity source copies), `buildings\tools\` or `buildings\meshy\` (raw Meshy downloads).
Licences per file in MANIFEST.json: Unity Asset Store EULA (owner-owned, in-game use only, no source redistribution);
Meshy outputs generated on the owner's accounts (Meshy terms).

## Regenerate / test

```
set PYTHONDONTWRITEBYTECODE=1
dx11_dev\out_mod_buildings\Release\dfdx11_mod_buildings_tool.exe inventory assets_enhanced\buildings\tools\mesh_inventory_all.json
python -I assets_enhanced\buildings\tools\inventory.py
python -I assets_enhanced\buildings\tools\convert_tiling.py      (owned PBR tiling materials)
python -I assets_enhanced\buildings\tools\build_manifest.py      (MANIFEST.json + mod_buildings_table.inc)
cmake --build dx11_dev\out_mod_buildings --config Release --target dfdx11_mod_buildings_tests
dx11_dev\out_mod_buildings\Release\dfdx11_mod_buildings_tests.exe   (hidden, offscreen)
```

## Status (2026-10-25)

* Inventory: 2,834 building meshes (xml/building/* + wall/house/tower/keep/harbour/pier/bridge props), 85,962 placements,
  822 textures: 596 TILING (UVs wrap: plain materials AND trim sheets), 226 ATLAS (detail sheets: windows, doors, statues).
  The buildings are modular and use shared textures. Even the "atlases" are shared by many meshes, so no building owns a unique atlas.
* Shipped: 822 overrides (all building textures), 603 MiB on disk, 208 DXT5 (alpha kept) + 614 DXT1.
  - 3 `unity` replacements (plain plank textures -> Hivemind WoodPlank, plank count and grain matched, colour matched).
    10 more replacements were tried and REJECTED on sight (banded, carved, log, wattle and sett originals would change
    character; listed in MANIFEST `rejected_unity_replacements`).
  - 819 `enhance`: original layout x2 (cap 1024), seamless wrap/reflect Lanczos in linear light, unsharp 0.35, faint
    owned micro-detail overlay (wood / stone / roof). The result is visibly crisper at close range and identical at distance.
* Meshy: pilot only (3 models, 30 credits), REJECTED. See `assets_enhanced/buildings/MESHY_LEDGER.json` and
  `reports/mod_buildings/meshy_pilot_*.png`. Nothing from Meshy ships.
* Fixture `dfdx11_mod_buildings_tests`: PASS (12 checks). Town views (s18/t18/u18 + u21/n04) are at
  `reports/mod_buildings/*_town_{overview,street,close}.png`. Known fixture limits: level terrain is not drawn in these
  views (the tiles are not placed in these level files), and metal-mask subsets use the defaultshader_a pack on both sides.
* VRAM: the GPU copies are about 4x the originals' bytes for the swapped textures. The world_stream11 budget still measures
  the original bytes. Watch the budget with DF64_BUILDING_TEXTURES=1. A 1x "sharpen only" build would need a
  `convert_buildings.py` variant.
