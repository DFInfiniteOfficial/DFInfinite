# DFUnityWorld: Darkfall's world layout rebuilt in Unity with Gaia assets

## Game project (since 2026-10-27): work happens in 64bit\UnityClient\Project

The world is now generated directly inside the GAME project `64bit\UnityClient\Project` (Unity 6000.0.37f1,
URP, Crest). The old world project (`Project` next to `Tools`, a **read-only backup** of the state handed over on 2026-10-26) was not copied into this workspace.
`Tools\`, `Export\`, `Reference\`, `Screenshots\`, `Logs\` stay here and are used by the game project's generator.

- **Ownership:** the world chat owns `Assets\DFWorld` (generator, tiles, scenes, World.unity, world/water/terrain shaders
  + materials). Never edit `Assets\DFMirror` (game chat). Shared settings (`Assets\Settings`, ProjectSettings, Packages)
  only when needed, logged in `64bit\UnityClient\reports\WORLD_NOTES.md`.
- **One Unity at a time:** every Unity run on the game project goes through `Tools\unity_game.ps1` (checks no Unity.exe has
  the project open, creates `64bit\UnityClient\unity.lock` = "WORLD <what> <time>", waits if it exists, deletes it
  after). Never delete someone else's lock. Keep the project compiling between runs.
  `powershell -File Tools\unity_game.ps1 -What "fix N23" -Jobs "DFWorldGen.FixMaterialAlpha; DFWorldGen.Batch -dfTiles N23 -dfWorldMode"`
  (`-dfWorldMode` = rebuild tiles without touching the build settings.)
- **Whole-world builds:** `Tools\world_build.ps1` copies the game project to `64bit\UnityClient\World\Project_w1..wN` (real
  copies, under the lock), builds there, then merges tiles + scenes back and builds World.unity under the lock.
- **Publishing a playable build:** under the lock, `Unity.exe -batchmode -quit -projectPath 64bit\UnityClient\Project
  -executeMethod DFMirrorWorld.Build -dfMirrorBuildExe 64bit\UnityClient\Builds\Build_<yyyyMMdd_HHmm>_world\DFMirror.exe
  -logFile <log>` into a NEW folder (run `DFMirrorWorld.Setup` first if World.unity changed); check it with
  `<folder>\DFMirror.exe -batchmode -dfMirrorWorldTest <outDir> -dfMirrorName Local\DF64UnityMirror_v1_worldtest`
  ("WORLDTEST done, 0 failures"); then change only `player=` and `notes=` in `64bit\UnityClient\LATEST_BUILD.txt`.
  Never delete or overwrite `Build*` folders. Never touch `64bit\Client\rebuild64` or the game client; tests that open
  the game's shared memory use a private name, never `Local\DF64UnityMirror_v1`.
- **Materials:** cut-out only where Darkfall's shader technique has `AlphaTestEnable = true` (CKey props, tents, pines -
  read from `data\dev\dfdata\xml\shader` -> `xml-files\shaders\*.teq`). prop_alphametal / alphaglow are solid and use the
  texture alpha as URP smoothness. `DFWorldGen.FixMaterialAlpha` repairs existing shared materials; `DFWorldGen.StampMaterials`
  writes URP's material version block so builds / play mode stop re-saving generator materials.
- **Rocks (2026-10-27):** Darkfall's own rock models at Darkfall's placement (their shape is the game's collision),
  shader `DFWorld/RockDetail` (Darkfall texture + triplanar Gaia rock detail). Meshes + materials table from
  `python -I Tools\export_rocks.py` (Export\_shared\rock_materials.csv). No rocks are skipped any more (cavern tiles too).
- **Cliffs (2026-10-27):** terrain material `Assets\DFWorld\Shared\DF_TerrainCliff.mat`, shaders `DFWorld/TerrainCliff` +
  `Hidden/DFWorld/TerrainCliff (Add Pass)` (copies of URP 17 Terrain/Lit, cliff code in `DFTerrainCliffPasses.hlsl`).
  Steep slopes get side-projected grey cliff rock matched to the ground's brightness/colour. Tune values in
  `DFWorldGen.CliffTerrainMaterial`, apply with `DFWorldGen.UpdateCliffMaterial` (no tile rebuild). Check in the BUILT player
  (world test), not only editor shots: the game's lighting shows cliff contrast much more strongly.


Everything here is isolated from the live game and from 64bit\Client. The exporter only *reads*
`64bit\Client\data\dev\dfdata`. Copies of the metadata it needs live in `Tools\ref` (copied from
`rebuild64\out\assets` and `assets_enhanced\terrain\tools\inventory.json` on 2026-10-25).

```
64bit\UnityClient\World
  Tools\            exporter (Python 3.12 + numpy + Pillow)
    dfread.py       Darkfall readers (.lvl, .ter, .sfm, world_bindings, object_bounds, archive index), ported from rebuild64\native
    export.py       tile exporter
    copy_assets.ps1 how the Gaia/GeNa/Flora assets were copied out of Character Controller22
    ref\            copied metadata (world_bindings.bin, archive_index.raw, object_bounds.bin, inventory.json, ...)
  Export\<TILE>\    exported data per tile (see below)
  Project\          Unity 6000.0.37f1 / URP 17 project (Gaia Pro, GeNa, Flora copied from Character Controller22)
    Assets\DFWorld\Editor\DFWorldGen.cs   the generator
    Assets\DFWorld\Scenes\                S18.unity, R18.unity, ..., Area_S18_R18_T18_S17_S19.unity
    Assets\DFWorld\<TILE>\                generated terrain data, Darkfall meshes / prefabs / materials / textures, manifest.csv
    Assets\DFWorld\Shared\                Gaia terrain layers, water, sky and grass materials shared by every tile
  Screenshots\      batch-mode renders
  Logs\             Unity batch logs
```

## Open it

Open `64bit\UnityClient\World\Project` in Unity Hub (editor 6000.0.37f1), then open
`Assets/DFWorld/Scenes/Area_S18_R18_T18_S17_S19.unity` (five tiles together) or `Assets/DFWorld/Scenes/S18.unity` (one tile).
The first editor open has to compile shaders, so expect a few minutes.

## Re-run

1. Export one or more tiles (about 10 s each):

   ```
   cd 64bit\UnityClient\World\Tools
   python export.py S18 T18 R18 S17 S19
   ```

2. Build the scenes. In the editor, use the **Darkfall** menu: *Build S18*, *Build S18 + neighbours*, *Re-stitch area scene*,
   *Render screenshots of open scene*. Or run it in batch mode (no window; about 90 s per tile):

   ```
   "C:\Program Files\Unity\Hub\Editor\6000.0.37f1\Editor\Unity.exe" -batchmode -quit -projectPath 64bit\UnityClient\World\Project ^
     -executeMethod DFWorldGen.Batch -dfTiles S18,R18,T18,S17,S19 -dfShots -logFile 64bit\UnityClient\World\Logs\build.log
   ```

   `-dfShots` writes renders to `Screenshots\`. If more than one tile is given, an `Area_...` scene with all of them is built too.

The build is deterministic: the same export gives the same scene. Re-running overwrites the generated assets in `Assets\DFWorld`.
To change which Gaia asset replaces which Darkfall object, edit the rule tables at the top of `DFWorldGen.cs`
(`GroundRules`, `TreeRules`, `BushRules`, `RockRules`, decoration lists) and re-run.

## Export format (`Export\<TILE>\`)

| file | content |
|---|---|
| `meta.json` | tile name, origin X/Z (tile centre), corner X/Z, size 1024 m, resolution 1025, min/max height, sea level (-100000 means no ocean in this tile), ground layers with their share of the tile |
| `heights.f32` | 1025x1025 float32, row = +Z starting at corner_z, column = +X starting at corner_x, 1 m spacing, absolute heights. These are exact barycentric samples of Darkfall's own terrain triangles. |
| `heightmap.r16` | the same grid as uint16: `h = min + v/65535*(max-min)` (about 2 mm steps) |
| `splat_<id>.png` | one weight map per Darkfall ground material (id = inventory.json id), same grid, rows written top = corner_z |
| `placements.csv` | category (tree/bush/rock/building/prop/water/other), mesh, type id, position, rotation quaternion (Unity xyzw), scale (always 1 in Darkfall), local bounds min/max, guid, source xml |
| `meshes\*.obj/.mtl` | Darkfall building / prop / water meshes (OBJ is right-handed: X is negated and the winding flipped; Unity's importer undoes both) |
| `textures\*.png` | their textures, converted from DDS |
| `materials.csv/.json` | per-subset texture, Darkfall shader, alpha-test and water flags |
| `manifest.csv` | which Unity asset replaced which Darkfall object type (written by the generator) |

Axes: Darkfall and Unity are both left-handed with Y up, so world positions are used as-is (metres). Tile letters run along +X
(R18 → S18 → T18, 1024 m apart) and the numbers run along −Z (S17 is north of S18). The rotation is Darkfall's
yaw(Y)/pitch(X)/roll(Z) matrix (rebuild64 `world_transform.hpp`), converted to a quaternion.

## Rules kept

- **Ground heights are exact.** They are sampled from Darkfall's terrain triangles and imported into Unity as floats. Neighbouring tiles agree to within 0.3 mm on their shared edges.
  S18's own mesh leaves 97 samples on its west edge uncovered; those are taken from R18's mesh, which is the same edge.
- **Footprints are kept.** Buildings and props are Darkfall's own meshes at Darkfall's exact transforms, with MeshColliders on buildings.
  Rocks are Gaia stones fitted to each Darkfall rock's bounding box: same centre and rotation, size per axis, shape distortion limited to 0.6–1.6.
  Trees and bushes are Gaia trees at Darkfall's exact positions and yaw.
- **Decoration is procedural.** Grass, flowers, ferns, undergrowth, logs and river rocks are scattered from the Darkfall ground types, off roads,
  building footprints and slopes steeper than about 30°, with a fixed seed.

## Polish pass (2026-10-26)

After the first whole-world build, four review agents inspected renders across every biome. Fixes applied to the generator and rebuilt into all tiles:
- **Biome-aware vegetation mapping** (`TreeRules`/`BushRules`/`RockRules`, much expanded): palms and jungle giants → Gaia sequoia, frozen/winter → spruce, swamp/dead/burned/dark-elf → Gaia dead trees, elf (mirdain) → birch, etc. Previously ~125k placements fell through to a single generic oak/spruce.
- **Rock colour tinting** (`TintedRock`): snow rocks lightened, desert rocks warmed, obsidian darkened, magma reddened; grey rocks left untinted.
- **Ground + rock tint tamed** (`TameTint`): the earlier tint over-saturated some layers into purple/magenta hillsides and cyan snow — now clamped and desaturated.
- **Biome-suppressed detail**: grass, ferns, flowers and green bushes no longer scatter on snow, lava, volcanic or burned ground (`wBarren`).
- **Lava/magma materials made emissive** so they glow instead of reading as a flat red plane.
- **Foliage lit softly from both sides** (`FixFoliageMeshes`) so Darkfall's leaf cards are not near-black silhouettes; trunk/bark no longer mis-tinted.

Known remaining items (bigger efforts, deferred): jungle still reads temperate because Gaia has no palms/tropical broadleaf — importing the owned **BIG Environment Pack** would fix this; cliff faces show vertical texture stretching (Unity terrain is not triplanar — needs a triplanar/height-blend terrain shader); water is still a plain reflective surface.

## Approximate / known limits

- **Tree size.** Gaia trees are scaled to each Darkfall tree's own height and canopy width (Darkfall trees reach 130 m; Gaia's are 15–30 m, so a few are scaled up to 10×).
  The canopy shape is limited to 0.6–1.6× as wide as it is tall. Trunk positions and yaw are exact.
- **Tree and bush species** are matched by keywords in the Darkfall mesh name (pine → spruce/pine, leaves → oak/maple/birch, dead → Gaia dead trees, palm/jungle → sequoia, mirdain → birch, ...). The per-plant leaf colour is tinted toward the Darkfall texture's own colour.
- **Water** uses a URP transparent material with Gaia's wave normal maps, on Darkfall's own lake, river and swamp meshes. Gaia's
  `Gaia Ocean` shader is not used because it needs Gaia's runtime water system (`PWS_WaterSystem`) and renders white without it.
  No S18-area tile has open ocean (`sea_level` is -100000). Sea-level water for coast tiles is still to do.
- **Ground textures** come from Gaia Pro's ground sets, matched by name (see `GroundRules`). Gaia has no sand texture, so sand uses Gaia's forest path.
- **Lighting** is a Gaia HDR sky (GaiaSampleDay), a directional sun, exponential fog, Gaia's URP post-processing profile and a realtime reflection probe.
  This is not Gaia's full time-of-day / weather system; that can be added in the editor via Gaia's Lighting menu.
- **Gaia/GeNa spawners are not used.** The extra detail comes from the generator's own deterministic scatter (Gaia/Flora assets, Gaia grass textures),
  because Gaia's spawners are editor-UI driven and not reliably scriptable in batch mode.
- **Not exported:** animated Darkfall meshes (SFAM actors) and Darkfall's own decals and particle effects. The swamp leaf decal is exported with alpha.

## Whole world (613 tiles)

1. Export everything (about 10 minutes, 8 processes; resumes, skips tiles already exported):

   ```
   python 64bit\UnityClient\World\Tools\export.py --world
   ```

   Darkfall meshes and textures are written once to `Export\_shared\` and shared by all tiles.

2. Build every tile in Unity, about 35 minutes with 6 parallel project copies (hidden, low priority):

   ```
   powershell -ExecutionPolicy Bypass -File 64bit\UnityClient\World\Tools\world_build.ps1 -Workers 6
   ```

   The steps are copy → prepare (shared Darkfall models and tinted Gaia variants, split between the copies so each asset has one GUID) → gather → tiles → merge → world scene.
   Progress goes to `Logs\world_build.txt` and `Logs\world_build_<worker>.txt`. `-From tiles` (or `merge`, `world`) restarts at a step.
   A tile is rebuilt only when its export is newer than its scene; touch `Export\<TILE>\meta.json` to force it.
   `Project_w1..w5` are build copies only; open `Project`.

3. `Assets/DFWorld/Scenes/World.unity` streams the tile scenes around the camera (DFWorldStreamer, about 1.6 km load radius) with a floating origin:
   the world shifts back to 0 whenever you travel 2 km. The tile scenes themselves stay in exact Darkfall coordinates.
   Press Play and fly with the right mouse button + WASD/QE (Shift is fast, the mouse wheel sets speed). It starts at the S18 settlement.
   Each tile scene also opens on its own, with its own sun, sky and camera.

## Checking against Darkfall

- `Reference\` holds world-only renders of the original game (D3D9, original shaders) plus `camera.json`.
  *Darkfall > Render reference cameras* (or `-executeMethod DFWorldCompare.Run`) renders the same cameras in Unity into
  `Screenshots\compare\`; `Screenshots\compare\pairs\` has side-by-side images.
- `-executeMethod DFWorldPrefabTest.Run` renders every Gaia replacement prefab alone and flags materials that come out white in URP.
  `PW_Plants_Berry_Bushes_01/02` and `PW_Plants_Bushes_01` do, so they are excluded.
- `-executeMethod DFWorldKeepCheck.Run` measures Unity's terrain under every S18 building against Darkfall's exact heights (worst case 2 mm).

## Full map (615 terrain tiles): plan

- **Export:** `python export.py` with all tile names. A tile takes about 10 s, so the full map is about 2 hours single-threaded and runs in parallel per tile.
  The output is about 25 MB per tile, plus meshes and textures shared across tiles.
- **Unity:** build one scene per tile (as now), then stream them as additive scenes. A small runtime loader keeps the 3x3 tiles around the player loaded,
  using `SceneManager.LoadSceneAsync(..., Additive)` and calling `Terrain.SetNeighbors` on load.
- **Floating origin:** Darkfall coordinates reach about ±20 km, which loses float precision far from 0. Keep tile scenes in Darkfall coordinates
  (so the data stays exact) and, at runtime, shift all loaded tile roots by −(current tile origin) whenever the player crosses a tile,
  so the active area is always near 0.
- **Shared assets:** Darkfall meshes and textures used by many tiles should move to `Assets/DFWorld/Shared` (keyed by mesh name) instead of being copied per tile.

## Water (Crest 5.9.4)

Crest is an embedded package (`Project/Packages/com.waveharmonic.crest`, copied from the user's unpacked v5.9.4).

- **Sea level = 214.8376** (`DFWaterWeather.SeaLevel`): the height of every `terrain_XX_waterplain_coast` mesh. `sea_level` in meta.json is a placeholder (-100000) on all tiles and is not used.
- **World scene** (`DFWorldScene.Build` -> `DFWorldWater.CreateWater`): one Crest `WaterRenderer` at sea level. ClipLod default = EverythingClipped, LevelLod on (blurred), DepthLod reads the Unity terrains (shore foam + depth colour), ocean `ShapeFFT` (Sea Level Only) + "Inland ripples" `ShapeFFT`. Material `Assets/DFWorld/Shared/DF_CrestWater.mat`, foam `DF_CrestFoam.asset` (values re-applied by the generator).
- **Tiles** (`DFWorldWater.ConvertTileWater`): every water mesh is classed from the original client data by `Tools/water_audit.py` (physics type + water shader + name) into `Tools/ref/water_types.json`: sea (coast planes at 214.8376, clip include), lake (swimmable still water incl. moats/swamps/baths, clip + level from the mesh), river (physics River or sloped water, clip + level), surf (shore wave strips on top of real water, hidden), keep (lava, tar, acid, mud, poison, waterfalls, decorative water: Darkfall mesh as before). Full inventory with heights and swim thresholds: `Tools/ref/water_audit.csv` (1,621 objects).
- **Weather API**: `DFWaterWeather` on the water object. Waves: `SetWeather(strength 0..1, windDirectionDeg)` or the `waveStrength` / `windDirection` / `inlandFactor` fields (0.35 = normal day, 1 = storm; inland water gets `inlandFactor` of it). Swell (long rolling sea waves from distant storms, own direction, sea only): `SetSwell(strength 0..1, directionDeg)` or `swellStrength` (default 0.5) / `swellDirection` (default 200).
- **URP**: the Opaque Texture is on in all `Assets/Settings/*_PipelineAsset.asset` files (Crest refraction / clear shallows).
- **Shots**: `DFWaterShots.RunPlay -dfTag after -dfOnly <tag>`, run without `-quit`. It ticks the editor so Crest simulates, renders, logs a Crest-vs-Darkfall height check, and exits. Tags come from `Tools/ref/water_shots.json`. Plain `DFWaterShots.Run` (no ticking) cannot render Crest.
- **Underwater**: `DFUnderwater` on the water object turns Crest underwater on only when the camera is inside a loaded `DFWaterBody`, below the surface, with nothing solid above (caves under the sea such as Shoal stay dry).
- **Not done**: river flow (Crest Flow, or the Shallow Water add-on in Downloads), underwater fog tuning (too dense), per-type colours (swamp / moat).
