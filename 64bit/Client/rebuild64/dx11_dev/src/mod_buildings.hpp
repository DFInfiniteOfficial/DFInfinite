#pragma once
// ENHANCED building textures for the DX11 path (houses, walls, towers, keeps, city structures, docks, bridges) - a visual
// modernization behind a switch, NOT original parity. API-neutral override table: original prop texture (the catalog
// resource the authored subset texture resolves to, e.g. "texture/dds/harbour_stone01.dds", keyed by its lower-case stem
// "harbour_stone01") -> enhanced DDS in assets_enhanced/buildings (see assets_enhanced/buildings/MANIFEST.json for the
// source of every file: owner-owned Unity Asset Store PBR materials, Meshy.ai retextures baked onto the ORIGINAL UV
// layout, or a layout-keeping enhancement of the original).
// Enhanced files are LEGACY-header DXT1 (opaque) or DXT5 (the original's alpha kept: cutout windows/fences, metal masks)
// with a full mip chain - the same container family as the originals, so the unchanged readTexture/prepareTexture/
// uploadOriginalTexture path and the unchanged prop effects load and draw them. Same UV layout as the original:
// the draw path must NOT rescale UVs. Meshes, collision, placement and effects are the originals.
// Switches: DF64_BUILDING_TEXTURES=0|1 overrides; when it is unset DF64_ENHANCED=0|1 decides; default classic.
// Integration: ../MOD_BUILDINGS_INTEGRATION.md. Nothing here edits native/, world_* or other mod_* modules.
#include <filesystem>
#include <optional>
#include <string>
#include <string_view>
#include <vector>
namespace df64::modbuildings {
struct Override {
 const char* original;   // original texture stem, lower case, e.g. "harbour_stone01" (resource texture/dds/harbour_stone01.dds)
 const char* dds;        // path relative to the enhanced asset root, e.g. "buildings/harbour_stone01.dds"
 const char* surface;    // surface class (stone, brick, plaster, planks, roof, trim, atlas, ...; documentation / reports)
 const char* source;     // "unity" (owned PBR material), "meshy" (Meshy retexture baked to the original UVs), "enhance"
 bool alpha;             // true: DXT5 with the original's alpha semantics kept (cutout / metal mask); false: opaque DXT1
 unsigned scale;         // enhanced width / original width (1, 2 or 4); UV layout identical, uvScale is always 1
};
// Built-in table (generated with assets_enhanced/buildings/MANIFEST.json "overrides"; mod_buildings_tests checks they agree).
const std::vector<Override>& overrides();
// Originals deliberately kept classic (no better result than the original); informational.
const std::vector<std::string_view>& keptClassic();
// Accepts "harbour_stone01", "harbour_stone01.dds", "texture/dds/Harbour_Stone01.dds" (folder, extension and case ignored).
const Override* find(std::string_view originalName);
std::string normalizeName(std::string_view name);

// Switch: value "1"/"on"/"true"/"enhanced"/"modern" -> on, "0"/"off"/"false"/"classic" -> off.
// buildingValue (DF64_BUILDING_TEXTURES) wins when set and recognized; else enhancedValue (DF64_ENHANCED); else off.
bool enabledFromConfig(const std::optional<std::string>& enhancedValue,const std::optional<std::string>& buildingValue);
bool enabledFromEnvironment();   // reads DF64_ENHANCED / DF64_BUILDING_TEXTURES

// Enhanced asset root: DF64_ENHANCED_ASSETS if set; else <exe dir>\assets_enhanced if it has buildings\; else the dev
// tree rebuild64\assets_enhanced.
std::filesystem::path defaultAssetRoot();

// The query object the prop draw path holds (one per client/session; cheap, immutable after construction).
class BuildingTextureOverrides {
public:
 BuildingTextureOverrides(bool enabled,std::filesystem::path assetRoot);
 static BuildingTextureOverrides fromEnvironment();   // enabledFromEnvironment() + defaultAssetRoot()
 bool enabled()const{return enabled_;}
 const std::filesystem::path& assetRoot()const{return root_;}
 // Full path of the enhanced DDS for an original texture (stem or catalog resource name), or nullopt (classic texture
 // is used) when disabled, unmapped, or the file is missing (missing files are counted, never fatal).
 std::optional<std::filesystem::path> resolve(std::string_view originalName)const;
 const Override* entry(std::string_view originalName)const{return enabled_?find(originalName):nullptr;}
 size_t availableCount()const{return available_;}
private:
 bool enabled_=false;std::filesystem::path root_;size_t available_=0;std::vector<bool> present_;
};
}
