# MOD_GRASS - enhanced short ground grass (DX11 only): integration note

The original game has no grass. This adds short GPU-instanced grass/wildflower cards on grassy terrain, behind the
enhanced switch. Visual only: no collision, no picking, no server data, no line-of-sight effect. Classic = nothing drawn,
nothing allocated.

## Files

| What | Where |
| --- | --- |
| API + PvP contract (header comment) | `dx11_dev/src/mod_grass.hpp` |
| Placement (API-neutral CPU) + `GrassRenderer11` (runtime-compiled SM5 shader, no packs) | `dx11_dev/src/mod_grass.cpp` (lib `dfdx11_mod_grass`, links `dfdx11` only) |
| Hidden fixture (S18 grass off/on PNGs, GPU ms, contract checks) | `dx11_dev/src/mod_grass_tests.cpp`, target `dfdx11_mod_grass_tests`, build dir `dx11_dev/out_mod_grass` |
| Card texture array (8 slices BC3, coverage-preserving alpha mips) + `MANIFEST.json` | `assets_enhanced/grass/grass_cards.dds` (2.8 MB), sources copied to `assets_enhanced/grass/source/` |
| Asset converter | `dx11_dev/compile_mod_grass.py` (`python -I compile_mod_grass.py`) |
| Fixture output | `dx11_dev/reports/mod_grass/` |

## PvP contract (tested)

* Max card height **0.45 m** (`kMaxHeight`) above the ground point it stands on: clamped at placement and again in the
  vertex shader (`world.y = min(world.y, root.y + 0.45)`). Wind sway is a horizontal tip offset <= 0.10 m (`kMaxSway`),
  never upward. Crouched players (~1.1-1.2 m) are never covered; the fixture measures a 1.1 m crouch proxy box.
* **Clearance**: pass up to 16 actor positions per frame (`Frame::clearance`: players, NPCs, corpses, loot bags near the
  camera, nearest first). Grass within 1.2 m of each is flattened to 5 cm, so feet/corpses/bags are as visible as with
  grass off.
* Deterministic placement from static data only (terrain blend weights + level objects): every client with grass on sees
  identical tufts; density changes keep a subset (lower density never adds tufts elsewhere).
* Settings are local, client-only; turning grass off removes it entirely.

## Switches

* `DF64_ENHANCED=1` turns grass on with the other enhanced features; `DF64_GRASS=0|1` overrides (also
  `on/off/true/false/classic/enhanced`). `DF64_GRASS=1` alone works unless `DF64_ENHANCED=0` is set explicitly.
* `DF64_GRASS_DENSITY` 0..3 (default 1; 0 = off), `DF64_GRASS_DISTANCE` metres 20..200 (default 80, smooth fade over the
  last 30%: cards sink into the ground + ordered dither, then distance LOD thins to 35% from 35% of the distance on).
* `grass::settingsFromEnvironment()` implements this. XML (same pattern as `mw_core.cpp` features):
  `<EnhancedGrass Value="0|1"/>` -> `EnhancedSettings::grass`, plus `<GrassDensity>` / `<GrassDistance>` if wanted.

## Wiring (client: `native/middleware/world_renderer_dx11.cpp`, `mw_core.*`, root `CMakeLists.txt`)

1. Root `CMakeLists.txt`: add `${DF64_DX11_SRC}/mod_grass.cpp` to `dfdx11_runtime` (needs `d3dcompiler`, already linked).
2. `mw_core.hpp` `EnhancedSettings`: `bool grass=false;` (+ `all()` lambda and feature row
   `{"EnhancedGrass",L"DF64_GRASS",&EnhancedSettings::grass}`); keep `density/distance` from
   `grass::settingsFromEnvironment()` (or XML).
3. `DX11WorldRenderer` members:
   ```cpp
   std::unique_ptr<mod::grass::GrassRenderer11> grass_;mod::grass::Settings grassSettings_;mod::grass::MaterialTable grassMaterials_;
   std::map<std::string,std::vector<mod::grass::Footprint>> grassFootprints_;   // per level file, built once (static data)
   ```
   Constructor (enhanced only): `grassSettings_=grass::settingsFromEnvironment(); grassSettings_.enabled&=enh_.grass;`
   `if(grassSettings_.enabled){grass_=std::make_unique<grass::GrassRenderer11>(gpu_,{assetRoot});`
   `grassMaterials_=grass::buildMaterialTable(assets_.materials,[&](uint32_t id){return grass::averageColour(terrain_.paletteTexture(id));});}`
   (with mod_terrain on, pass the colour of the texture actually bound for that palette id, i.e. the enhanced one).
   Catch exceptions like water: on failure log once and run without grass.
4. **Streaming hook (create)** in `ensureTerrainFrame`, right after `terrainMeshes_[name]=upload(terrain_.uploadData(name))`
   (the only moment the CPU `MeshData` is valid; TileSource copies it): for every catalogue index `i` with
   `terrain_.instances()[i].binding->mesh==name` and `!grass_->hasTile(i)`:
   ```cpp
   const auto& inst=terrain_.instances()[i];grass::TileInput t;t.mesh=&terrain_.uploadData(name);
   t.origin={inst.placement.position[0],inst.placement.position[1],inst.placement.position[2]};
   for(const auto& s:terrain_.subsets(i))t.subsets.push_back({s.palette,s.range.firstFace,s.range.faceCount});
   auto& fp=grassFootprints_[inst.level];if(fp.empty())fp=grass::levelFootprints(readLevel(readAsset(levelPath(inst.level))),assets_.bindings,assets_.shaders,assets_.bounds);
   grass_->addTile(i,std::make_shared<grass::TileSource>(t,grassMaterials_,fp));
   ```
   `TileSource` copies the tile's vertices/indices and buckets triangles + footprints per 16 m world cell (S18: one ~1 km
   tile, 4,225 cells, ~10-15 ms once). No grass is placed here: `draw()` places the missing cells within the draw distance
   nearest-first, `Settings::cellsPerFrame` (default 4, ~0.2-0.6 ms CPU each) per frame, uploads each as a small immutable
   instance buffer and drops cells beyond 1.25 x distance. Call `grass_->prewarm(eye,settings)` behind a loading screen
   or after a teleport to fill everything at once. Tiles at a level border: also concatenate the footprints of
   neighbouring levels (boxes are filtered per cell). `placeCell` is const and thread-safe, so a worker thread can take
   over the builds later (only the buffer creation must stay on the device thread).
5. **Streaming hook (destroy)** in `drawTerrain` where `tf.evictions` erase `terrainMeshes_`: `grass_->removeTile(i)` for
   every catalogue index whose mesh name was evicted (residency follows world_stream11 exactly).
6. **Draw** in `drawTerrain`, after the terrain loop and before the evictions (so: after terrain, before props, depth
   tested + written against the terrain depth):
   ```cpp
   if(grass_){grass::Frame gf;gf.viewProjection=grid;gf.eye=camera eye;gf.time=total time;
       gf.lightDir=render::planetaryLightDir1(lighting);gf.lightColour=lighting.planetaryColor;gf.ambient=lighting.ambient;
       gf.fogParams=lighting.fogParams;gf.fogColour={fogColor[0],fogColor[1],fogColor[2]};gf.fog=<terrain pass fog enable>;
       gf.windParams=render::windParams(lighting);const auto wd=render::windDirection(lighting);gf.windDirection={wd[0],wd[1],wd[2]};
       gf.clearance=<actor positions near the camera, nearest first>;gf.width=width_;gf.height=height_;gf.sampleCount=<RT samples>;
       grass_->draw(context,gf,grassSettings_);}
   ```
   `grid` is the same `legacySampleGrid(viewProj)` the terrain used (identical depth). `fogColor` is the terrain's
   `unpack(lighting.packedFogColor)` - with mod_sky's derived fog, pass the colour the terrain pass binds. The draw binds its
   own VS/PS/IA/blend/depth/raster state and leaves the render targets alone; the next draws must bind their own state
   (the prop loop already does via `PassState::bind`).
7. Shadows: not wired (mod_shadow exposes receivers only for `OriginalProgram` packs). Grass is lit like the
   un-shadowed terrain under it; with sun shadows on, grass inside a shadow keeps the lit colour (known limit, see
   fixture notes). A receiver hook would bind `ShadowMaps::view()` + cascade matrices into the grass CB.

## Assets to ship

`assets_enhanced/grass/grass_cards.dds` (+ `MANIFEST.json`). Do NOT ship `assets_enhanced/grass/source/` (Asset Store EULA:
no redistribution of source files). The renderer throws if the DDS is missing or not BC3 x 8 slices (catch -> grass off).

## Fixture results (2026-10-25, RTX 3090, `dfdx11_mod_grass_tests`, density 1, distance 80 m)

* S18 = one ~1 km terrain tile, 4,225 cells; TileSource 13 ms; ~0.24 ms CPU per cell; lazy fill from cold 23-26 frames at
  4 cells/frame (worst 2.3 ms CPU/frame); resident 50-74 cells, 3-5 MB instance buffers + 2.8 MB cards.
* Grass pass GPU: <= 0.03 ms at 512x512, <= 0.11 ms at 1920x1080 (meadow views, 10-16k drawn tufts); target < 1 ms.
* Crouch proxy (1.1 m box, crouched eye 1.1 m, 9 m away, densest meadow): band above 0.45 m 100% visible with grass on;
  band below 0.45 m 6.6% hidden without clearance, 0% with clearance.
* Off switch frame byte-identical to no grass; placement deterministic (reversed footprints, reversed cell order);
  half density is a strict subset; no instance under a solid footprint; max height 0.45 m.
* Known limits: 3-quad cards still read as tufts right at the camera; colour slightly darker/olive than very bright
  ground textures; no shadow receive; `ground_wide` view (sand/road/stone region) correctly gets no grass.
