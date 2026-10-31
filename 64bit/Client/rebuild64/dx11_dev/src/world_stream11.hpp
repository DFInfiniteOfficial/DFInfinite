#pragma once
#include <functional>
// API-neutral streamed world for the DX11 port (no D3D types). It mirrors, decision for decision, the main D3D9
// runtime's world renderer (native/middleware/mw_world.cpp GameWorld::frame):
//  - level pages: native WorldLevelStreamer (read-only include; LoadSphere 575 m x 1.1, 14.375 m recentre,
//    250 objects/s, max 16 per level per run). Page I/O runs on the streamer's worker thread; everything here runs
//    on the frame thread, as in the runtime.
//  - terrain: GameWorld::loadTerrain/drawTerrain - the all-world .ter catalogue (every level file, sorted), per
//    placement boxVisible culling, one resident mesh per mesh name, evicted after `unseen` frames; terrain textures and
//    effects stay resident.
//  - props: region_objects.cpp RegionRenderer::Impl::draw (streaming, tolerant) - presence mask, per-page
//    PropSpatialIndex, rigid/shader-bounds culling, the same supported effect set and material contracts, gap
//    reporting, mesh/texture/effect residency (two-unseen-frame expiry, or the warm LRU under a byte budget with
//    the 128-effect bound) and the measured-byte budget eviction order.
// The model emits per frame: the ordered draw list, upload/eviction events and RegionDrawStats-equivalent counters.
// Each API backend applies the events (uploads before the draws, evictions after) and draws the list unchanged.
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "terrain_materials.hpp"
#include "resource_catalog.hpp"
#include "object_bounds.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "terrain.hpp"
#include "static_mesh.hpp"
#include "level.hpp"
#include "scene_environment.hpp"
#include "prop_spatial_index.hpp"
#include "terrain_residency.hpp"
#include <filesystem>
#include <fstream>
#include <map>
#include <memory>
#include <optional>
#include <set>
#include "../../native/df64_paths.hpp"
namespace df64 {class JobPool;}
namespace df64::stream11 {
using Mat=std::array<float,16>;
struct Assets {
 std::filesystem::path root=df64path::data(),port=df64path::port();
 WorldBindings bindings;ShaderDefinitions shaders;TerrainMaterials materials;ResourceCatalog catalog;ObjectBounds bounds;
 Assets();
};
// Row-vector D3D convention (GameWorld RegionCamera). viewProjection = view*projection.
struct Camera {Mat view{},projection{},viewProjection{};std::array<float,3> eye{},target{};float fov=.785398f,nearPlane=1,farPlane=500;};
Camera perspectiveCamera(const std::array<float,3>& eye,const std::array<float,3>& target,float fov=.785398f,float nearPlane=1,float farPlane=500,float aspect=1);
// ---- Environment seam ----
// The environment agent's frame (sky objects, planets, clouds, fog) plugs in here: begin() returns the frame's
// lighting snapshot and clear colour; a backend draws its sky pass between the clear and the terrain (GameWorld
// order: clear -> drawSky -> drawTerrain -> props). The default is GameWorld with an empty registry: the
// EnvironmentState baseline, clear 0 without a fog object, no sky draws.
struct EnvironmentFrame {render::EnvironmentLighting lighting;uint32_t clearColor=0;};
class EnvironmentSource {public:virtual ~EnvironmentSource()=default;virtual EnvironmentFrame begin(double totalTime)=0;};
class BaselineEnvironment final:public EnvironmentSource {
 render::EnvironmentState state_;
public:
 EnvironmentFrame begin(double totalTime)override{EnvironmentFrame f;f.lighting=state_.beginFrame(totalTime);f.clearColor=(f.lighting.present&render::env_present::fog)?f.lighting.packedFogColor:0;return f;}
};
// ---- Gap log (region_objects.cpp gap(): deduplicated by level|guid|subset|reason|shader, bounded) ----
class GapLog {
 std::set<std::string> keys_;std::ofstream out_;size_t lines_=0;bool truncated_=false;
public:
 explicit GapLog(const std::filesystem::path& path);
 // Returns true when the record was new.
 bool add(uint64_t frame,const std::string& level,uint32_t guid,uint32_t typeId,const char* reason,long long subset=-1,const std::string& shader={},const std::string& mesh={});
 std::map<std::string,size_t> reasons;   // distinct records per reason
};
// ---- Terrain (GameWorld) ----
struct TerrainInstance {LevelObject placement;const ObjectRenderBinding* binding=nullptr;std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};std::string level;};
struct TerrainSubset {const ShaderDefinition* shader=nullptr;std::string effect;uint32_t technique=0;TerrainRange range;std::vector<uint32_t> palette;};
struct TerrainFrame {
 std::vector<size_t> visible;              // instance indices, catalogue order (drawTerrain order)
 std::vector<std::string> uploads,evictions;  // mesh names: uploads applied before the draws, evictions after
 size_t culled=0,resident=0;uint64_t frameIndex=0;
};
class TerrainWorld {
 const Assets& assets_;std::vector<TerrainInstance> instances_;GapLog& gaps_;
 struct Resident {Terrain source;uint64_t used=0;};
 std::map<std::string,Resident> resident_;std::map<std::string,render::MeshData> pending_;
 std::map<std::pair<std::string,const ObjectRenderBinding*>,std::vector<TerrainSubset>> subsets_;std::map<uint32_t,const ResourceRecord*> paletteTextures_;
 std::map<std::string,Terrain> ground_;uint64_t frameIndex_;const uint64_t unseen_;
 std::unique_ptr<TerrainResidency> residency_;std::vector<TerrainTileRef> tiles_;   // L3-11 client law (null = the unseen-frame law above)
 TerrainFrame residentFrame(const Mat& viewProjection);
public:
 // unseen: GameWorld evicts when frameIndex-use > 3 (frameIndex starts at 1); the world-stream-smoke uses > 2 from 0.
 TerrainWorld(const Assets& assets,GapLog& gaps,uint64_t unseen,uint64_t firstFrame);
 const std::vector<TerrainInstance>& instances()const{return instances_;}
 TerrainFrame frame(const Mat& viewProjection);
 // Audit 3 L3-11: switch to the terrain_residency.hpp law (time/budget eviction, worker loads, prefetch ring). Not called
 // by the world-stream parity gate, which keeps the unseen-frame law. The frame rule keeps `unseen` from the constructor.
 void residency(TerrainResidencyOptions options);
 const TerrainResidency* residencyState()const{return residency_.get();}
 // Resolved subsets of a resident mesh (gaps reported once: range selection, absent shader, absent palette texture).
 const std::vector<TerrainSubset>& subsets(size_t instance);
 const render::MeshData& uploadData(const std::string& mesh)const;   // valid for the current frame's uploads
 render::TextureData paletteTexture(uint32_t id)const;                 // decoded on demand (backends keep GPU copies)
 size_t residentCount()const{return resident_.size();}
 std::set<std::string> residentNames()const;
 float groundAt(float x,float z);
 const TerrainInstance* instanceAt(float x,float z)const;
};
// ---- Props (RegionRenderer) ----
// enhancedProps / enhancedWater: the client's ENHANCED switches (INTEGRATION_SLICE4_5.md). Both default off = the exact
// previous routing (the dfdx11_world_stream parity gate runs with the defaults).
//  enhancedProps: alphaglowmetal / sailshader / armoursharp_cw / tarshader routed (MOD_PROPS_INTEGRATION.md) and an
//                 authored EMPTY texture override drawn with the reserved black 1x1 texture id inkTextureId.
//  enhancedWater: every subset whose effect the predicate accepts becomes a PropDraw with enhancedWater=true (no
//                 original-material contract, authored texture optional) for the mod_water renderer.
struct PropOptions {bool retainWithinBudget=false;uint64_t gpuByteBudget=0;size_t effectCacheLimit=128;bool enhancedProps=false;std::function<bool(const std::string&)> enhancedWater;};
constexpr uint32_t inkTextureId=0xFFFFFFFFu;
struct PageView {const Level* level=nullptr;const std::vector<uint8_t>* present=nullptr;std::string name;};
struct PropStats {size_t instances=0,subsets=0,unsupportedSubsets=0,missingTextures=0,unresolvedInstances=0,cachedMeshes=0,cachedTextures=0,cachedEffects=0,culledInstances=0,
 meshUploads=0,meshEvictions=0,textureUploads=0,textureEvictions=0,effectEvictions=0,notInserted=0,toleratedGaps=0,budgetEvictions=0;uint64_t meshBytes=0,textureBytes=0;};
struct PropDraw {
 const ShaderDefinition* shader=nullptr;std::string mesh,effect,level;uint32_t guid=0,texture=0;MeshSubsetRange range;Mat world{};
 bool metal=false,water=false,windBounds=false,timeParams=false;std::array<float,6> bounds{};
 bool wind=false,enhancedWater=false,hasTexture=true;   // enhanced switches only (PropOptions)
 std::vector<std::pair<uint32_t,uint32_t>> layers;   // water: REPTexture<slot> -> texture id
 const void* meshKey=nullptr;   // PERF P5: stable identity of `mesh` (the binding's name string) for pointer-keyed caches; null = unknown
 uint32_t subsetId=0;           // PERF P5: dense id of the static (binding, subset) resolution: shader, texture, mesh are fixed per id; 0 = none
};
// Original object clipping (SF3DEngine SFRenderOptimizer 1009aa00/1009ac70, applied in the SFRenderObjectSorter collect
// loops; enabled by the shipped VideoOptions: ObjectClipping=true, MaxSizeToClip 100, MaxFunctionValue 200 -> 1/200):
// a placement is not drawn when its bounding-sphere radius R <= maxRadius, R / distance(eye, sphere centre) <= 1/k and the
// distance >= minDistance (10 m, the native default Java never changes; mw 013b1490). All comparisons inclusive.
// Visual only. Default off here (the world-stream parity gate); the clients enable it (world_renderer_dx11.cpp).
struct ObjectClipping {bool enabled=false;float maxRadius=100,k=200,minDistance=10;};
struct PropFrame {
 PropStats stats;std::vector<PropDraw> draws;
 std::vector<std::string> meshUploads,meshEvictions,effectCreates,effectEvictions;std::vector<uint32_t> textureUploads,textureEvictions;
 size_t spatialRejected=0,clippedInstances=0,clippedSubsets=0;
 double spatialMs=0,objectsMs=0,lifetimeMs=0,cullMs=0;   // PERF P5/P7 diagnostics (cullMs: parallel rejection phase, inside objectsMs): CPU time of the spatial query, the object walk, the residency pass
};
class PropWorld {
public:
 PropWorld(const Assets& assets,GapLog& gaps,PropOptions options);
 ~PropWorld();
 PropFrame frame(const std::vector<PageView>& pages,const Mat& viewProjection,const render::EnvironmentLighting& lighting);
 // Object clipping for the following frame() calls (eye = the camera position of that frame).
 void objectClipping(const ObjectClipping& clipping,const std::array<float,3>& eye);
 // PERF P5: hand back a consumed frame's draw list; the next frame() overwrites its elements in place (no reallocation).
 void recycle(std::vector<PropDraw>&& draws);
 // PERF P7: worker pool for the read-only culling phase of frame() (null = serial). The pool must outlive its use.
 void jobPool(df64::JobPool* pool);
 const render::MeshData& meshData(const std::string& mesh)const;       // current frame's uploads
 const render::TextureData& textureData(uint32_t id)const;             // current frame's uploads
 const ShaderDefinition& effectShader(const std::string& name)const;
 render::TextureData environment()const;                                // authored metal environment cube
 // Enhanced texture overrides (DX11 only): the budget counts the bytes actually uploaded for this resident id.
 void textureBytesOverride(uint32_t id,uint64_t bytes);
 std::set<std::string> residentMeshes()const;std::set<uint32_t> residentTextures()const;std::set<std::string> residentEffects()const;
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
// D3D9-equivalent measured bytes (RegionRenderer::measure: vertex+index buffer sizes; every mip/face by format).
uint64_t meshBytes(const render::MeshData& mesh);
uint64_t textureBytes(const render::TextureData& texture);
}
