#pragma once
// ENHANCED terrain ground textures for the DX11 path - a visual modernization behind a switch, NOT original parity.
// API-neutral override table: original terrain palette texture name (terrainmaterials.xml Near layer, the name the
// DX11 path resolves as layers[0].name+".dds") -> enhanced DDS in assets_enhanced/terrain (owner-owned Gaia Pro /
// BIG Environment Pack Reforged ground layers; see assets_enhanced/terrain/MANIFEST.json).
// The enhanced files are LEGACY-header DXT1 with a full mip chain, i.e. the same container and format as the
// originals, so the unchanged df64::readTexture/prepareTexture/uploadOriginalTexture path loads them and the
// unchanged terrain_new_*mat effects draw them (alpha is unused by those effects; enhanced files are opaque).
// Gameplay is untouched: geometry, palettes, blend weights, collision and the shader are the originals.
// Switches: DF64_TERRAIN_TEXTURES=0|1 overrides; when it is unset DF64_ENHANCED=0|1 decides; default classic.
// Integration: ../MOD_TERRAIN_INTEGRATION.md. Nothing here edits native/, world_* or other mod_* modules.
#include <filesystem>
#include <optional>
#include <string>
#include <string_view>
#include <vector>
namespace df64::modterrain {
struct Override {
 const char* original;   // original texture name without extension, lower case, e.g. "terrain_dirt_01_dt"
 const char* dds;        // path relative to the enhanced asset root, e.g. "terrain/terrain_dirt_01_dt.dds"
 const char* surface;    // surface class (documentation / reports)
 unsigned repeat;        // source repeats baked into the texture (r x r); the shader's 17.24 m repeat is unchanged
 float uvScale;          // extra UV multiplier the draw path MAY apply (1.0 = none; the shipped assets need none)
};
// Built-in table (mirrors assets_enhanced/terrain/MANIFEST.json "overrides"; mod_terrain_tests checks they agree).
const std::vector<Override>& overrides();
// Originals deliberately kept classic (no good modern match); informational.
const std::vector<std::string_view>& keptClassic();
// Accepts "terrain_dirt_01_dt", "terrain_dirt_01_dt.dds", "dds/Terrain_Dirt_01_DT.dds" (folder and case ignored).
const Override* find(std::string_view originalName);
std::string normalizeName(std::string_view name);

// Switch: value "1"/"on"/"true"/"enhanced"/"modern" -> on, "0"/"off"/"false"/"classic" -> off.
// terrainValue (DF64_TERRAIN_TEXTURES) wins when set and recognized; else enhancedValue (DF64_ENHANCED); else off.
bool enabledFromConfig(const std::optional<std::string>& enhancedValue,const std::optional<std::string>& terrainValue);
bool enabledFromEnvironment();   // reads DF64_ENHANCED / DF64_TERRAIN_TEXTURES

// Enhanced asset root: DF64_ENHANCED_ASSETS if set; else <exe dir>\assets_enhanced if it has terrain\; else the dev
// tree rebuild64\assets_enhanced.
std::filesystem::path defaultAssetRoot();

// The query object the terrain draw path holds (one per client/session; cheap, immutable after construction).
class TerrainTextureOverrides {
public:
 TerrainTextureOverrides(bool enabled,std::filesystem::path assetRoot);
 static TerrainTextureOverrides fromEnvironment();   // enabledFromEnvironment() + defaultAssetRoot()
 bool enabled()const{return enabled_;}
 const std::filesystem::path& assetRoot()const{return root_;}
 // Full path of the enhanced DDS for an original palette texture name, or nullopt (classic texture is used) when
 // disabled, unmapped, or the file is missing (missing files are counted, never fatal).
 std::optional<std::filesystem::path> resolve(std::string_view originalName)const;
 const Override* entry(std::string_view originalName)const{return enabled_?find(originalName):nullptr;}
 size_t availableCount()const{return available_;}
private:
 bool enabled_=false;std::filesystem::path root_;size_t available_=0;std::vector<bool> present_;
};
}
