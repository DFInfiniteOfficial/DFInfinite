#pragma once
// API-neutral unified S18 world frame: the main D3D9 GameWorld::frame() order (mw_world.cpp) with no
// environment requests: clear(target+depth) -> sky/planets/clouds (none without registry objects) ->
// terrain (level order, subset order) -> region props (page/object/subset order). No reordering,
// batching or instancing. Actors, splats, lights, tracers, particles and first-person are not included.
#include "prop_scene_data.hpp"
#include "environment_types.hpp"
#include "terrain.hpp"
namespace df64::render {
struct WorldTerrainDraw {
 size_t mesh=0;                 // index into terrainMeshes (resident per mesh name, as GameWorld::residentTerrain)
 std::string effect;            // normalized authored effect file, e.g. terrain_new_4mat.teq
 uint32_t technique=0,object=0,subset=0;
 TerrainRange range;
 std::array<float,16> world{};
 std::vector<size_t> textures;  // REPNearTexture<slot> -> terrainTextures index
};
enum class WorldDrawKind {Terrain,Prop};
struct WorldDrawRef {WorldDrawKind kind=WorldDrawKind::Terrain;size_t index=0;};
struct WorldCamera {
 std::string name,purpose;
 bool orthographic=false;
 // Row-vector D3D convention, as GameWorld/RegionRenderer bind them. viewProjection = view*projection
 // (the overview keeps the diagnostics' direct orthographic matrix). Pixel-grid conversion is NOT applied here.
 std::array<float,16> view{},projection{},viewProjection{};
 std::array<float,3> eye{},target{};
 float fov=0,nearPlane=0,farPlane=0;
 uint32_t focusObject=0;
 std::string focusEffect;
};
struct WorldSceneData {
 std::vector<MeshData> terrainMeshes;
 std::vector<std::string> terrainMeshNames;
 std::vector<TextureData> terrainTextures;
 std::vector<WorldTerrainDraw> terrain;
 size_t terrainTiles=0,terrainTriangles=0;
 PropSceneData props;
 std::vector<WorldDrawRef> order;
 EnvironmentLighting lighting;  // GameWorld default snapshot (no registry requests)
 uint32_t clearColor=0;         // D3DCOLOR: packed fog colour when a fog object exists, else 0 (mw_world.cpp)
 std::array<float,3> low{},high{};
 std::vector<WorldCamera> cameras;
};
WorldSceneData loadS18WorldScene();
std::array<float,16> multiply4(const std::array<float,16>& a,const std::array<float,16>& b);
}
