#pragma once
// ENHANCED ground grass for the DX11 path (owner direction 2026-10-25: modernize, look better; gameplay stays original).
// The original game has no grass scattering; this adds short ground grass + a few wildflowers as GPU-instanced crossed
// cards over the terrain, behind the enhanced switch (DF64_ENHANCED) plus its own switch (DF64_GRASS=0|1).
//
// PvP FAIRNESS CONTRACT (tests enforce it):
//  - Height: every card is at most kMaxHeight (0.45 m, ankle/shin height) above the terrain point it stands on, clamped
//    on the CPU (placement) and again in the vertex shader. Wind sway only bends the card (horizontal offset <= kMaxSway,
//    tip height never grows). A crouched player (~1.1-1.2 m) is never covered.
//  - Clearance: up to kMaxClearance actor positions per frame (players, NPCs, corpses, loot) flatten the grass within
//    kClearanceRadius to kClearanceHeight, so feet, corpses and dropped bags stay visible exactly as with grass off.
//  - Visual only: no collision, no picking, no server data, no effect on line of sight queries. Off switch = no draw,
//    no resources bound. Placement is deterministic from static level data (terrain blend weights + level objects), so
//    every client with grass on sees the same tufts in the same places.
//
// Placement (API-neutral, CPU, per 16 m world cell on demand around the camera; TileSource per resident terrain tile): a global world-space jittered grid (kGridSpacing)
// hashed from integer grid coordinates (never from load order) is tested against the tile's terrain triangles; the
// terrain blend weights (BW0/BW1 x palette, exactly the terrain_new_*mat weights) give a grass mask from the grassy
// palette layers; any road/rock/sand/snow/water/stone-tile layer weight above kExcludeWeight rejects the point; slopes
// steeper than kMaxSlope are rejected; level-object footprints (solid props/buildings, tree trunks, water planes)
// reject points beneath them. Instances are grouped in 16 m world cells sorted by a stable rank so distance LOD draws a
// prefix of each cell.
#include "device.hpp"
#include "render_data.hpp"
#include <array>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64 {class TerrainMaterials;struct Level;class WorldBindings;class ShaderDefinitions;class ObjectBounds;}
namespace df64::mod::grass {
using Mat=std::array<float,16>;using V3=std::array<float,3>;using V4=std::array<float,4>;using Box=std::array<float,6>;

constexpr float kMaxHeight=0.45f;          // metres above the ground point; hard cap (CPU + vertex shader)
constexpr float kMaxSway=0.10f;            // metres of horizontal tip offset from wind
constexpr float kGridSpacing=0.40f;        // candidate grid spacing in metres (6.25 candidates / m^2)
constexpr float kCellSize=16.0f;           // culling / LOD cell size in metres (world-aligned)
constexpr float kExcludeWeight=0.30f;      // any excluded layer above this blend weight rejects the point
constexpr float kMaxSlope=0.80f;           // minimum terrain normal.y (about 37 degrees)
constexpr uint32_t kMaxClearance=16;       // actor clearance positions per frame
constexpr float kClearanceRadius=1.2f,kClearanceHeight=0.05f;
constexpr uint32_t kLayerCount=8;          // grass_cards.dds slices (compile_mod_grass.py LAYERS)

// ---- Settings: DF64_ENHANCED (0/1, classic|enhanced) gates everything; DF64_GRASS=0|1 (default 1 when enhanced),
// DF64_GRASS_DENSITY (0..3, default 1), DF64_GRASS_DISTANCE (metres, 20..200, default 80). Fade band = last 30%.
struct Settings {bool enabled=false;float density=1;float distance=80;float fadeBand=.30f;uint32_t cellsPerFrame=4;};   // cellsPerFrame: CPU cell builds per draw
Settings settingsFromEnvironment();                                 // reads the process environment
Settings settingsFrom(const std::string& enhanced,const std::string& grass,const std::string& density,const std::string& distance);

// ---- Ground classification from the terrain palette (terrain_materials.bin layer-0 texture names) ----
struct GroundMaterial {float grass=0;bool exclude=false;V3 colour{.35f,.35f,.30f};float flowers=0,dry=0;};
using MaterialTable=std::map<uint32_t,GroundMaterial>;
GroundMaterial classifyLayer(const std::string& layerTextureName);   // e.g. "terrain_grass_normal_01_dt" -> grass 1
// colourOf(materialId) returns the average gamma-space RGB of the palette texture (averageColour helps); may be null.
MaterialTable buildMaterialTable(const TerrainMaterials& materials,const std::function<V3(uint32_t)>& colourOf);
V3 averageColour(const render::TextureData& texture);              // Bgra8/BC1/BC2/BC3, smallest mip >= 4x4

// ---- Placement ----
struct Footprint {Box box{};enum Kind:uint8_t {Solid,Trunk,Water} kind=Solid;};
// A world AABB from a level object -> footprint kind: vegetation (tree) boxes shrink to a trunk disc, water planes cut
// below their top, everything else is solid where it sits within 1 m of the ground.
Footprint footprintFor(const Box& worldBox,bool vegetation,bool water);
// Every placed object of a level file (space 0, non-terrain, with object_bounds.bin bounds) -> world footprint. Static
// data only (never the streaming state), so placement does not depend on which pages happen to be loaded.
std::vector<Footprint> levelFootprints(const Level& level,const WorldBindings& bindings,const ShaderDefinitions& shaders,const ObjectBounds& bounds);
struct TileSubset {std::vector<uint32_t> palette;uint32_t firstFace=0,faceCount=0;};
struct TileInput {
 const render::MeshData* mesh=nullptr;    // prepareTerrain() layout: float3 pos, float3 normal, BGRA8 BW0, BGRA8 BW1, 32-bit indices
 V3 origin{};                             // placement translation (terrain placements are translation only)
 std::vector<TileSubset> subsets;         // authored subsets (palette + face range), as terrain_new_<n>mat draws them
};
#pragma pack(push,1)
struct Instance {                          // 32 bytes, instance-rate vertex stream
 float x,y,z,height;                      // root position (world), card height (<= kMaxHeight)
 uint32_t ground;                         // RGBA8: ground albedo under the root (gamma), A = grass mask
 uint32_t normal;                         // RGBA8 snorm-as-unorm terrain normal xyz, A = LOD rank
 uint32_t params;                         // R rotation, G layer, B width scale, A variation
 float phase;                             // wind phase
};
#pragma pack(pop)
static_assert(sizeof(Instance)==32,"grass instance layout");
struct Cell {Box box{};uint32_t first=0,count=0;int32_t ix=0,iz=0;};
struct TilePlacement {std::vector<Instance> instances;std::vector<Cell> cells;size_t candidates=0,rejectedMask=0,rejectedExclude=0,rejectedSlope=0,rejectedFootprint=0;Box bounds{};};
// A resident terrain tile as a placement source. Construction copies the tile's vertices/indices (the client's MeshData is
// only valid during the upload frame) and buckets triangles + footprints per 16 m world cell. Placement then runs per
// cell, on demand around the camera (S18 is ONE ~1 km terrain tile: whole-tile placement is seconds of CPU and tens of MB).
// Deterministic: a cell's instances depend only on (tile data, materials, footprints, density), never on call order.
class TileSource {
public:
 TileSource(const TileInput& tile,const MaterialTable& materials,const std::vector<Footprint>& footprints);
 const std::vector<std::array<int32_t,2>>& cells()const{return cellKeys_;}   // world cells (x/16, z/16) with triangles
 const Box& bounds()const{return bounds_;}
 TilePlacement placeCell(int32_t cx,int32_t cz,float density)const;           // one Cell entry (or none), rank-sorted
 TilePlacement placeAll(float density)const;                                  // every cell (tests, prewarm)
 size_t triangleCount()const{return faces_.size();}
private:
 struct Face {uint32_t a,b,c,subset;};
 std::vector<uint8_t> vertices_;uint32_t stride_=0,pos_=0,nor_=0,bw0_=0;int32_t bw1_=-1;V3 origin_{};
 std::vector<Face> faces_;std::vector<std::vector<uint32_t>> palettes_;
 MaterialTable materials_;std::vector<Footprint> footprints_;
 std::map<std::pair<int32_t,int32_t>,std::pair<std::vector<uint32_t>,std::vector<uint32_t>>> buckets_;   // cell -> faces, footprints
 std::vector<std::array<int32_t,2>> cellKeys_;Box bounds_{};float minX_=0,maxX_=0,minZ_=0,maxZ_=0;
};
// = TileSource(tile, materials, footprints).placeAll(density).
TilePlacement placeTile(const TileInput& tile,const MaterialTable& materials,const std::vector<Footprint>& footprints,float density);
uint32_t hash2(int32_t x,int32_t z,uint32_t salt);

// ---- DX11 renderer ----
struct EnhancedAssets {std::filesystem::path root=df64path::port()/L"assets_enhanced";};
struct Frame {
 Mat viewProjection{};                   // the SAME row-vector matrix the terrain pass used (incl. legacySampleGrid)
 V3 eye{};float time=0;
 // Terrain lighting semantics (terrain_new_*mat VS): diffuse = saturate(saturate(dot(N,-lightDir))*lightColour + ambient)
 V3 lightDir{0,-1,0};                    // REEnvPlanetaryLightDir1 (render::planetaryLightDir1)
 V4 lightColour{0,0,0,0};                // REEnvPlanetaryLightColor1
 V4 ambient{1,1,1,1};                    // REEnvAtmosphereAmbient
 V4 fogParams{0,1,0,1};V3 fogColour{0,0,0};bool fog=false;   // REEnvStandardFogParams + fixed-function fog colour/enable
 V4 windParams{0,0,0,0};V3 windDirection{0,0,0};             // REEnvWindParams / REEnvWindDirection (zero = gentle default)
 std::vector<V3> clearance;              // actor feet positions (first kMaxClearance used)
 uint32_t width=0,height=0,sampleCount=1;// render target size; sampleCount>1 enables alpha-to-coverage
};
class GrassRenderer11 {
public:
 GrassRenderer11(dx11::Device& device,EnhancedAssets assets={});
 ~GrassRenderer11();
 // Stream hooks: addTile at terrain tile residency (TileSource built from the upload-frame MeshData), removeTile at eviction.
 // Cells are placed lazily nearest-first (Settings::cellsPerFrame per draw), uploaded as small immutable instance buffers
 // and dropped beyond 1.25 x distance. prewarm() builds every cell in range at once (loading screen / teleport / tests).
 void addTile(uint64_t key,std::shared_ptr<const TileSource> tile);
 void removeTile(uint64_t key);
 bool hasTile(uint64_t key)const;
 size_t tileCount()const;
 void prewarm(const V3& eye,const Settings& settings);
 void clear();
 // Draws visible cells (frustum + distance culled, distance LOD prefix). Opaque cutout, depth tested + written, cull none.
 // Leaves the caller's render targets bound; restores nothing else (bind your own state for the next draws).
 void draw(ID3D11DeviceContext* context,const Frame& frame,const Settings& settings);
 struct Stats {size_t tiles=0,cells=0,visibleCells=0,instances=0,drawnInstances=0,drawCalls=0,cellsBuilt=0;double buildMs=0;uint64_t gpuBytes=0;};
 const Stats& stats()const;
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
