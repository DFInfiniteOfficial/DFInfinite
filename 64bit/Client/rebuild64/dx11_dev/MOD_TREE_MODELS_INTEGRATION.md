# Enhanced tree / bush MODELS (mod_tree_models): integration note (2026-10-25, v1 API fixed, assets growing)

Owner direction: Darkfall trees and bushes are REPLACED with Unity models in the DX11 enhanced path. This is visual only.
Collision, server line of sight, placement, culling bounds and streaming all keep the ORIGINAL meshes. The replacement is
drawn with the original placement matrix, fitted so the trunk sits where the original trunk is (same base and centre,
similar diameter and height) and the canopy roughly fills the original volume. The step 1 retexture (`mod_trees`,
MOD_TREES_INTEGRATION.md) is NOT to be wired; it stays as an asset experiment.

Sources: `src/mod_tree_models.{hpp,cpp}` (library `dfdx11_mod_tree_models`). The fixture modes are `--models-unit`,
`--models-lineup` and `--models-views FILE` in `dfdx11_mod_trees_tests` (`src/mod_trees_tests.cpp`, build dir `out_mod_trees`).
Assets: `C:\DFInfinite64\rebuild64\assets_enhanced\tree_models\` (`*.dftm` meshes, `*.dds` atlases, `MANIFEST.json`,
`models.tsv` = a generated index only, `source\` = real copies of the Unity files).

## NAME SWAP rule (owner)
The replacement is found BY FILE NAME ONLY. The original `mesh\tree_pines_common007_p123.sfm` is replaced when
`assets_enhanced\tree_models\tree_pines_common007_p123.dftm` exists (case-insensitive stem match). The optional far LOD is
`tree_pines_common007_p123_lod1.dftm`, used beyond 90 m. If there is no file, the original draws. The owner adds, swaps or removes a tree
by dropping in or deleting a same-named file. Each .dftm lists the textures it uses (paths relative to `assets_enhanced`), so
atlases can be shared. Original game data is never written. `Library::load()` scans the folder (call it again to pick up new files).
Converter: `assets_enhanced\tree_models\tools\convert_unity_trees.py` (Unity YAML Mesh reader, own code).
Reports/images: `reports/mod_tree_models/`.

## Switch
`DF64_ENHANCED` (master, `<Enhanced>`) + `DF64_TREE_MODELS=0|1` (feature, XML `<EnhancedTreeModels>`), with the same strict
values as the other features. In `mw_core`: add `EnhancedSettings::treeModels` (in `any()` and `all()`) and the feature row
`{"EnhancedTreeModels",L"DF64_TREE_MODELS",&EnhancedSettings::treeModels}`. `modtreemodels::resolveSwitch` implements the same rule.

## API (`mod_tree_models.hpp`, namespace `df64::modtreemodels`)
```cpp
struct Model {render::MeshData mesh;std::vector<render::TextureData> textures;
              struct Subset {uint32_t firstIndex,indexCount,texture;bool leaf;};std::vector<Subset> subsets;
              std::array<float,6> bounds;std::string name;};          // object space of the ORIGINAL placement (fit baked in)
class Library {public: static Library load(const std::filesystem::path& root=defaultRoot());   // scans tree_models\*.dftm (name swap), lazy model loads
               static std::string key(const std::string& originalMesh);                       // lower-case stem
               const Model* replacement(const std::string& originalMesh,float distance=0)const;  // nullptr = draw original
               bool replaces(const std::string& originalMesh)const;};
bool replacedEffect(const std::string& normalizedEffect);   // treepineshader*, defaultshader_a(_cw): the subsets a replacement hides
```
Vertex layout = what `treepineshadervp` reads: POSITION float3, NORMAL float3, COLOR0 BGRA8 (green < 0.95 = flutter,
the original wind law), TEXCOORD0 float2; 32-bit indices. The textures are legacy-header DXT1 (bark) or DXT5 (leaves; coverage-preserving
mips). `dx11::uploadOriginalMeshBuffers` / `originalInputLayout` / `uploadOriginalTexture` take them as they are.

## Game renderer change (`native/middleware/world_renderer_dx11.cpp`, drawProps and the shadow caster loop)
```cpp
// member: modtreemodels::Library treeModels_;  ctor: if(enh_.treeModels)treeModels_=modtreemodels::Library::load();
// per frame: std::set<std::pair<uint32_t,std::string>> drawnTrees;   (guid, mesh)
for(const auto& d:pf.draws){
  if(enh_.treeModels&&modtreemodels::replacedEffect(ResourceCatalog::normalizeName(d.shader->effect()))){
    const float dist=distance(camera_.eye, translation(d.world));
    if(const auto* model=treeModels_.replacement(d.mesh,dist)){
      if(drawnTrees.insert({d.guid,d.mesh}).second)drawTreeModel(*model,d.world,...);   // once per object
      continue;}}                       // the original vegetation subsets of that object are skipped
  ...existing path...}
```
`drawTreeModel`: material = the existing `treepineshadervp` pack (same `material()` cache, root/shadow-receiver variant as
other props); per model: upload mesh + textures once (cache by `model->name`); per subset bind exactly what
`bindPropDraw` binds for `d.windBounds` draws, but with `REBBoundingBoxMin/Max = model->bounds`, `REPWorldMatrix = d.world`,
`LinearSampler_2 = model texture[subset.texture]`; draw `subset.firstIndex, subset.indexCount`. Shadow casters: same
substitution in the caster loop (cutout caster variant for leaf subsets). Non-vegetation subsets of the same object
(e.g. a lantern on a tree) still draw from the original. D3D9 and world_stream11 unchanged; PropWorld streaming still
uploads the original mesh (cheap) because culling and collision use it.

## Status
v1 covers the most-placed types first (the `*.dftm` files present; index in `models.tsv`; see the per-type match table in `reports/mod_tree_models/matches.json`);
unlisted types draw the original. Details and match quality: `reports/mod_tree_models/` + the agent report.

## v1 result (2026-10-25)
- 40 most-placed vegetation types are replaced: 96,910 of 242,237 tree/bush placements (40%). Fit grades are 15 good, 16 fair and 9 poor
  (`reports/mod_tree_models/matches.json` has the trunk / canopy / height distortion and the per-height canopy profile for each).
- Families: pines -> BEP Conifer; autumn forest -> BEP A_Tree / Autumn Beech; green leaf / mirdain -> BEP Beech / Oak; bushes -> BEP Bush_01..06.
  Not replaced in v1 (originals draw): jungle, palm, cactus, swamp, birch, alfar, snow/winter/ice, grass-named meshes.
- The fixture (`--models-lineup`, `--models-views`) draws original | replaced. GPU cost per tree is about 2-3x the original (0.01 -> 0.02-0.03 ms
  per isolated tree; forest views 0.02-0.04 -> 0.04-0.08 ms on the RTX 3090), because the Unity models have 2-11k vertices and
  their leaves are doubled for the CCW cull.
- Known flaws: the conifer skirts are wider than the original pines at the very bottom; some bush picks are larger and lighter than
  the originals; the giant pines (60-96 m) stretch a 18 m conifer by 3-5x. A fit is "poor" when the trunk or canopy ratio is off by more than 2x.
