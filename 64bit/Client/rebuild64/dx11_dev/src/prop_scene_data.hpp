#pragma once
#include "render_assets.hpp"
#include "material_resolution.hpp"
#include "level.hpp"
#include <optional>
namespace df64::render {
struct PropSceneDraw {
 size_t mesh=0,texture=0;
 std::string effect;
 uint32_t technique=0,object=0;
 MeshSubsetRange range;
 std::array<float,16> world{};
 std::array<float,6> bounds{};
 bool vegetation=false;
 bool metal=false,textureAnimation=false;
 // Water: authored REPTexture<slot> layers (slot, scene texture index), loaded as region_objects.cpp does.
 bool water=false;
 std::vector<std::pair<uint32_t,size_t>> layers;
};
struct PropSceneData {
 std::array<float,16> view{};
 std::vector<MeshData> meshes;
 std::vector<TextureData> textures;
 std::vector<PropSceneDraw> draws;
 std::optional<TextureData> environment;
 std::map<std::string,size_t> gaps;
 size_t objects=0;
};
// Explicit recovered opaque/cutout subset. Gaps are reported, never substituted.
PropSceneData loadS18PropScene(bool includeVegetation=true,bool includeExtendedMaterials=true,bool includeWater=true);
}
