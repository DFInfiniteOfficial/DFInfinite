#pragma once
#include "graphics.hpp"
#include "scene_environment.hpp"
#include "level.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include <filesystem>
#include "df64_paths.hpp"
namespace df64 {
struct RegionDrawStats {size_t instances=0,subsets=0,unsupportedSubsets=0,missingTextures=0,unresolvedInstances=0,cachedMeshes=0,cachedTextures=0,cachedEffects=0,culledInstances=0,meshUploads=0,meshEvictions=0,textureUploads=0,textureEvictions=0,effectEvictions=0;
    std::array<double,5> profileMs{};
    size_t notInserted=0,toleratedGaps=0,budgetEvictions=0;uint64_t meshBytes=0,textureBytes=0;};
// Defaults keep the established S18/region diagnostics unchanged. The level-streaming path opts into
// tolerant gap reporting (asset gaps are logged and skipped instead of aborting) and a GPU byte budget.
struct RegionRendererOptions {
    std::filesystem::path gapLog=df64path::port()/L"reports\\region_s18_unsupported.jsonl";
    bool tolerant=false;
    uint64_t gpuByteBudget=0;   // 0 = only the two-unseen-frame eviction
    bool retainWithinBudget=false; // live camera turns: retain unseen resources until the byte budget needs them
    size_t effectCacheLimit=128;   // compiled effects have no measurable texture/mesh bytes; bound their count separately
};
// One streamed level: present (optional) marks the objects inserted by the level database.
// A real perspective camera (game window). Unset, water/metal/vegetation derive the eye and view/projection from
// the established orthographic top-down diagnostic matrix (unchanged S18/region references).
struct RegionCamera {std::array<float,16> view{},projection{};std::array<float,3> eye{};};
// Original object clipping (SFRenderOptimizer; Java RenderOptimizeChangeRequest 0x49): skip a placement when R <= maxRadius,
// distance >= k*R and distance >= minDistance. Visual only.
struct RegionObjectClipping {bool enabled=true;float maxRadius=100,k=200,minDistance=10;};
struct RegionPageView {const Level* level=nullptr;const std::vector<uint8_t>* present=nullptr;std::string name;};
class RegionRenderer {
    struct Impl;std::unique_ptr<Impl> impl_;
public:
    RegionRenderer(IDirect3DDevice9* device,const WorldBindings& bindings,const ShaderDefinitions& shaders,const ResourceCatalog& catalog,const RegionRendererOptions& options={});
    ~RegionRenderer();
    // Caller owns BeginScene/EndScene for the complete frame.
    // All pages share one residency clock and one eviction sweep per rendered frame.
    RegionDrawStats drawPages(const std::vector<const Level*>& pages,const std::array<float,16>& view,float time=0,float delta=0,bool streaming=false,const render::EnvironmentLighting& lighting={});
    RegionDrawStats draw(const Level& level,const std::array<float,16>& view,float time=0,float delta=0,bool streaming=false,const render::EnvironmentLighting& lighting={});
    // Level-database residency: streaming culling/eviction, only inserted objects are submitted.
    void camera(const RegionCamera* camera);
    void objectClipping(const RegionObjectClipping& clipping);
    RegionDrawStats drawStreamed(const std::vector<RegionPageView>& pages,const std::array<float,16>& view,float time,float delta,const render::EnvironmentLighting& lighting={});
};
}
