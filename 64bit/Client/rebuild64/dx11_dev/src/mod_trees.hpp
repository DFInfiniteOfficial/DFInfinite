#pragma once
// Enhanced vegetation textures (trees, bushes, shrubs, ferns, flowers, plants; NOT grass) for the DX11 enhanced path.
// Design: a pure texture-override table, original authored DDS resource -> enhanced DDS under rebuild64\assets_enhanced\trees.
// Same meshes, same UVs, same effects (treepineshader / treepineshadervp / defaultshader_a / defaultshader_a_cw), same
// alpha-test law (alpha > 127/255 visible). Replacement leaf atlases keep the original atlas layout and per-cell cutout
// coverage, so tree density / visibility does not change (PvP). Classic path: table never consulted.
// Switch: DF64_ENHANCED (master) + DF64_TREE_TEXTURES=0|1 (covers all vegetation). Integration: ../MOD_TREES_INTEGRATION.md.
// Game data is read-only; nothing here edits world_stream11, prop_scene_data or the shared generators.
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "object_bounds.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "level.hpp"
#include <array>
#include <filesystem>
#include <map>
#include <optional>
#include <set>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64::modtrees {
using Mat=std::array<float,16>;
// ---------------- switch ----------------
struct Switch {bool trees=false;std::string source="default (classic)";};
// Strict values (0|1|true|false|on|off|classic|enhanced, case-insensitive); throws std::runtime_error otherwise.
// enhanced = DF64_ENHANCED (or <Enhanced>), trees = DF64_TREE_TEXTURES (or <EnhancedTrees>); absent = nullptr.
Switch resolveSwitch(const char* enhanced,const char* trees);
Switch switchFromEnvironment();   // reads the two environment variables
// ---------------- override table ----------------
struct Override {
 std::string original;          // normalized authored resource name, e.g. "texture/props/trees/pine_bark.dds"
 std::filesystem::path enhanced;// absolute path of the enhanced DDS (legacy DDS header, DXT1/DXT5 UNORM, full mips)
 std::string kind;              // "bark" | "leaves"
};
class OverrideTable {
 std::map<std::string,Override> entries_;
public:
 static std::filesystem::path defaultRoot();   // rebuild64\assets_enhanced
 // Reads <root>/trees/overrides.tsv (original<TAB>relative dds<TAB>kind; '#' comments). Missing file = empty table.
 static OverrideTable load(const std::filesystem::path& root=defaultRoot());
 const Override* find(const std::string& resourceName)const;   // name is normalized internally
 size_t size()const{return entries_.size();}
 const std::map<std::string,Override>& entries()const{return entries_;}
 // Decoded enhanced texture ready for dx11::uploadOriginalTexture, or nullopt (no entry / unreadable -> keep original).
 std::optional<render::TextureData> texture(const std::string& resourceName)const;
};
// ---------------- classification ----------------
bool treeEffect(const std::string& normalizedEffect);        // treepineshader*.teq
bool cutoutEffect(const std::string& normalizedEffect);      // defaultshader_a(.teq|_cw.teq)
bool grassName(const std::string& lowerName);                // handled by the grass agent, never overridden here
// Vegetation = tree effect, or a cutout effect whose mesh / texture name says plant. Grass excluded.
bool vegetation(const std::string& effect,const std::string& mesh,const std::string& texture);
// ---------------- assets ----------------
struct Assets {
 std::filesystem::path root=df64path::data(),port=df64path::port();
 WorldBindings bindings;ShaderDefinitions shaders;ResourceCatalog catalog;ObjectBounds bounds;
 Assets();
};
// ---------------- world-wide inventory (read-only) ----------------
struct SubsetUse {std::string mesh;uint32_t subset=0;size_t placements=0;std::vector<std::array<float,6>> uvTriangles;std::array<float,6> localBox{};};
struct TextureUse {
 std::string resource,authored;std::set<std::string> effects,shaders;std::map<std::string,SubsetUse> subsets;  // key mesh#subset
 size_t placements=0;std::set<std::string> levels;std::array<float,4> uv{1e30f,1e30f,-1e30f,-1e30f};bool vegetation=false;
};
struct Inventory {std::map<std::string,TextureUse> textures;std::map<std::string,size_t> gaps;size_t levels=0,objects=0;};
Inventory inventory(const Assets& assets,const std::vector<std::string>& levels,bool keepUvs);
std::vector<std::string> allLevels(const Assets& assets);
// ---------------- fixture scene ----------------
struct Draw {
 std::string mesh,effect,shader,texture;uint32_t typeId=0;size_t meshIndex=0,textureIndex=0;MeshSubsetRange range;Mat world{};
 std::array<float,6> bounds{};bool tree=false,vegetation=false;   // tree: treepine wind contract (authored object bounds)
};
struct Scene {std::vector<render::MeshData> meshes;std::vector<render::TextureData> textures;std::vector<std::string> textureNames;std::vector<Draw> draws;std::map<std::string,size_t> gaps;};
// Every routed subset of every object within radius (horizontal) of center on one level page.
Scene loadScene(const Assets& assets,const std::string& level,const std::array<float,3>& center,float radius);
// Same routing for an explicit object list (fixture line-ups: synthetic placements of real types).
Scene loadObjects(const Assets& assets,const std::vector<LevelObject>& objects);
}
