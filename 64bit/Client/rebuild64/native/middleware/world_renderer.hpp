#pragma once
// Render-backend seam of the playable client (INTEGRATION_SLICE1.md). GameWorld keeps collision, streaming, actor and
// environment state; it owns one RenderBackend (device lifecycle: create, frame begin/end, present, size, the lost-device
// stub) and one WorldRenderer (terrain and streamed-prop passes with their GPU caches). Dispatch is per pass, never per
// draw. This header is API-neutral: no D3D9/D3D11/DXGI types. The only implementation is the existing D3D9 code
// (world_renderer_d3d9.cpp); RenderBackendKind::DX11 is refused at creation ("not yet available").
#include "mw_core.hpp"
#include "../level.hpp"
#include "../world_bindings.hpp"
#include <array>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <vector>
namespace df64 {
class ShaderDefinitions;class TerrainMaterials;class ResourceCatalog;
struct RegionDrawStats;struct RegionCamera;struct RegionPageView;struct RegionRendererOptions;
namespace render {struct EnvironmentLighting;class ShaderSources;class EnvironmentState;}
namespace ui2d {class Backend;}
class ActorDispatch;struct WorldActor;
namespace visual {class VisualSystem;}
namespace tracers {class System;}
namespace lights {class ProjectedLights;class Spheres;}
namespace particles {class ParticleSystem;struct ForwardHost;}
namespace render {struct LightPalette;}
}
namespace df64::mw {
// CPU-side terrain placement (GameWorld state shared with static collision); the renderer only reads it.
struct WorldTerrainInstance {LevelObject placement;const ObjectRenderBinding* binding=nullptr;std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};bool collisionAdded=false;};
// Read-only data the world passes resolve against (all owned by GameWorld and outliving the renderer; never null).
struct WorldRenderData {
    std::filesystem::path root;
    const WorldBindings* bindings=nullptr;const ShaderDefinitions* shaders=nullptr;const TerrainMaterials* materials=nullptr;
    const ResourceCatalog* catalog=nullptr;const render::ShaderSources* sources=nullptr;
};
struct TerrainPassStats {size_t drawn=0,culled=0;};
struct RenderSize {uint32_t width=0,height=0;};
enum class PresentStatus {Presented,DeviceLost,Failed};
// Opaque handle for the subsystems that still draw on their own D3D9 paths in this slice (sky, clouds, actors,
// effects, lights, first-person, FrameProbe, UI): the device and the effect cache shared by sky and terrain.
// Defined in world_renderer_d3d9.hpp; null for any other backend.
struct D3D9Legacy;
// [2026-11-01] Options > Video settings applied live (Java fbx 0x22f / ghm 0x341 / hvj 0x22e / dur 0x48, mw_engine.cpp
// videoOptions, and the persisted userdata\gui_manager_persistence.xml at start). Every field < 0 = unchanged.
// Enum ordinals are the Java ones: shadow quality / smoothing Low 0, Medium 1, High 2, Max 3; filtering Point 0, Linear 1,
// Anisotropic 2; anisotropy level Low 0 (x2), Medium 1 (x4), High 2 (x8), Maximum 3 (x16).
struct LiveVideoOptions {
    int vsync=-1,postProcess=-1;float gamma=-1;
    int shadows=-1,sceneryShadows=-1,characterShadows=-1,shadowQuality=-1,shadowSmoothing=-1;
    int filtering=-1,anisotropyLevel=-1;
    int maxParticles=-1,maxDynamicLights=-1,maxBloodstains=-1;
    int vegetationArea=-1,vegetationDensity=-1;
};

// World passes in original frame order (terrain after sky, streamed props after terrain). Each call is one pass.
class WorldRenderer {
public:
    virtual ~WorldRenderer()=default;
    // [2026-10-30] live render-size change (RenderBackend::resize succeeded): size-dependent targets follow. Default: nothing.
    virtual void resize(uint32_t width,uint32_t height){(void)width;(void)height;}
    virtual TerrainPassStats drawTerrain(const std::vector<WorldTerrainInstance>& terrain,const std::array<float,16>& viewProj,const render::EnvironmentLighting& lighting,uint64_t frameIndex)=0;
    // Camera used by the prop pass for this frame (set before the level tick, as before the seam).
    virtual void propCamera(const RegionCamera* camera)=0;
    virtual RegionDrawStats drawProps(const std::vector<RegionPageView>& pages,const std::array<float,16>& viewProj,float time,float delta,const render::EnvironmentLighting& lighting)=0;
    // Environment pass owned by the renderer (dx11, INTEGRATION_SLICE2_3.md): beginEnvironment runs the frame's single
    // EnvironmentState::beginFrame (through the API-neutral EnvironmentFrameBuilder) and returns its lighting; GameWorld
    // then clears (beginWorldFrame) and calls drawSky before the terrain. The D3D9 renderer returns nullptr: GameWorld
    // keeps its own beginFrame + D3D9 drawSky, unchanged.
    struct EnvironmentPass {render::EnvironmentState* state=nullptr;std::array<float,3> eye{};std::array<float,16> view{},projection{};double totalTime=0,frameTime=0;};
    virtual const render::EnvironmentLighting* beginEnvironment(const EnvironmentPass&){return nullptr;}
    virtual size_t drawSky(){return 0;}
    // Actor pass owned by the renderer (dx11 slice 4): VisualSystem actors with the original skin/static effects. The
    // first-person layer clears depth only (camera layer, 012c6340 Clear flags 2) before drawing. D3D9 keeps
    // VisualRenderer in GameWorld and never calls this.
    struct ActorPass {ActorDispatch* actors=nullptr;visual::VisualSystem* visuals=nullptr;const std::vector<WorldActor>* placed=nullptr;
        std::array<float,16> viewProj{},view{},projection{};float time=0,delta=0;const render::EnvironmentLighting* lighting=nullptr;bool firstPerson=false;};
    struct ActorPassStats {size_t drawn=0,subsets=0,unsupported=0;std::map<std::string,size_t> reasons;};
    virtual ActorPassStats drawActors(const ActorPass&){return {};}
    // Tracer ribbons (dx11 slice 5, fx_tracer11): the legacy_tracer_d3d9.cpp loop (order, visibility, model update).
    // Returns {ribbons drawn, vertices}. D3D9 keeps tracers::Renderer in GameWorld and never calls this.
    // Frame preparation (dx11 enhanced shadows, INTEGRATION_SLICE4_5.md): called once after drawSky and before drawTerrain
    // with this frame's pages and actor list, so the renderer can resolve the terrain/prop frames and render the sun
    // shadow cascades before the receivers draw. Default: nothing (D3D9 never calls it).
    struct FramePrepare {const std::vector<RegionPageView>* pages=nullptr;std::array<float,16> viewProj{};float time=0,delta=0;const render::EnvironmentLighting* lighting=nullptr;const ActorPass* actors=nullptr;};
    virtual void prepareFrame(const FramePrepare&){}
    virtual std::pair<size_t,size_t> drawTracers(tracers::System&,uint64_t,double,const std::array<float,4>&,const std::array<float,16>&,const render::EnvironmentLighting&,const std::function<bool(uint64_t)>&){return {0,0};}
    // Stencil light volumes (dx11, dx11_dev light_volumes11): projected splats (ProjectedRenderer::draw groups/order,
    // staticOnly as D3D9: true before actors, false after) and spherical lights (SphereRenderer::draw: outer palette
    // groups 0..7, then inner glows). D3D9 keeps its renderers in GameWorld and never calls these.
    struct LightPassStats {size_t drawn=0,failed=0,invalidPalette=0,outerPending=0,innerDrawn=0;std::map<std::string,size_t> reasons;};
    virtual LightPassStats drawProjected(const lights::ProjectedLights&,const std::array<float,16>&,const std::array<float,16>&,bool){return {};}
    virtual LightPassStats drawSpheres(const lights::Spheres&,const std::array<float,16>&,const std::array<float,16>&,const render::LightPalette*,double){return {};}
    // Forward particles + render-box weather (dx11, fx_particle11 / fx_weather11) through the shared
    // particle_forward_core loop. D3D9 keeps particles::ForwardRenderer in GameWorld and never calls these.
    struct ParticlePass {particles::ParticleSystem* system=nullptr;const particles::ForwardHost* host=nullptr;const render::EnvironmentLighting* lighting=nullptr;
        std::array<float,16> view{},viewProj{};float totalTime=0,accurateTime=0,delta=0;double accurateClock=0;
        bool skipDraw=false;};   // v1.3 mirror-only: run the emitter loop / weather simulation, submit no GPU draw
    struct ParticlePassStats {size_t drawn=0,unsupported=0;std::map<std::string,size_t> reasons;size_t weatherEmitters=0,weatherRays=0;uint64_t weatherUpdates=0,weatherMainQuads=0,weatherImpactQuads=0;};
    virtual ParticlePassStats drawParticles(const ParticlePass&){return {};}
    virtual void particleBoxStartingDirection(uint64_t,const std::array<float,3>&){}
    // Original object clipping settings (Java VideoOptions -> RenderOptimizeChangeRequest 0x49, handler 012c7ce0 flag 2):
    // enabled, MaxRadiusToClip, ClippingMaxFunctionVal (radius/distance; 1/200 by default). DF64_OBJECT_CLIPPING=0 overrides.
    virtual void objectClipping(bool,float,float){}
    // [2026-11-01] Options > Video (LiveVideoOptions): world-side settings (shadows, filtering, particle / light caps,
    // vegetation). Returns a short note of what changed for the log ("" = nothing here). Default (D3D9): nothing.
    virtual std::string videoOptions(const LiveVideoOptions&){return {};}
    // DF64_TEST_WEATHER (local preview only): cloud cover / thickness the weather module should assume (< 0 = server values).
    virtual void testWeatherSky(float,float){}
    // DF64 admin weather (admin_env.txt) is active: its cloud cover (patched into the atmosphere object) wins over DF64_TEST_WEATHER.
    virtual void adminWeatherActive(bool){}
    // DF64_PROFILE diagnostics (dx11): one-line prop/shadow pass breakdown since the last reset. Default: none.
    virtual std::string perfReport(bool){return {};}
};

// presentInterval -1 = from waitForVSync (ONE / IMMEDIATE, the previous behaviour); 0..4 explicit. anisotropy 1 = the
// previous linear world samplers; >1 = anisotropic MIN filter, MaxAnisotropy = anisotropy (INTEGRATION_SLICE2_3.md).
// enhanced: DX11-only modern visuals (mw_core.hpp EnhancedSettings); the D3D9 backend ignores it.
struct RenderBackendCreateInfo {HWND window=nullptr;uint32_t width=0,height=0;bool waitForVSync=false;int presentInterval=-1;uint32_t anisotropy=1;EnhancedSettings enhanced{};};
// Original post-process stage (SFPostProcessManager + effect side targets, POST_PROCESS_IMPL.md). Default = original (all
// on); the private switches exist only for A/B and as a safety valve.
struct PostProcessSettings {bool enabled=true,motionBlur=true,ssao=true;};
// Per-frame values the composite reads (camera near/far of the main projection, frame clock, environment fog).
struct PostFrame {float nearPlane=1,farPlane=500;double totalTime=0,frameTime=0;const render::EnvironmentLighting* lighting=nullptr;};
class RenderBackend {
public:
    virtual ~RenderBackend()=default;
    virtual RenderBackendKind kind()const=0;
    virtual RenderSize size()const=0;
    // [2026-10-30] live render-size change (window resize / Alt+Enter / Options > Video). DX11: swapchain + depth, post stage,
    // mirror UI target follow (true). D3D9: no resize, the back buffer keeps its size and Present scales (false).
    virtual bool resize(RenderSize size)=0;
    // Lost-device stub (as before): Present latches lost; recovery is not implemented, frames stop.
    virtual bool lost()const=0;
    virtual bool resetPending()=0;   // lost device that reports it could be reset
    // Frame setup through BeginScene: viewport, target encoding, sampler defaults, fog states, clear (packed fog colour).
    virtual void beginWorldFrame(const render::EnvironmentLighting& lighting)=0;
    // UI-only frame (no camera): viewport, clear black + depth, BeginScene.
    virtual void beginOverlayFrame()=0;
    virtual void endScene(const char* what)=0;
    virtual void abortScene()=0;   // exception path: end the scene without checking
    virtual PresentStatus present()=0;
    virtual void raisePresentFailure(const char* what)=0;   // throws for the last Failed present
    virtual std::unique_ptr<WorldRenderer> createWorldRenderer(const WorldRenderData& data,const RegionRendererOptions& props)=0;
    // Post stage. Created once, after the shader data is loaded and BEFORE any world/actor/effect renderer compiles an
    // effect (it may set the process-wide SSAO_ENABLE/SHADER_MB_ENABLE effect macros, 013cbcc0). Returns a one-line
    // status for the log. While active, beginWorldFrame redirects the scene into the post scene target (and binds the
    // side targets) and runPostStage composites into the back buffer: call it after first person, before the UI.
    virtual std::string createPostStage(const WorldRenderData& data,const PostProcessSettings& settings)=0;
    virtual bool postStageActive()const=0;
    virtual void runPostStage(const PostFrame& frame)=0;
    virtual D3D9Legacy* d3d9()=0;
    // ---- slice 2/3 (INTEGRATION_SLICE2_3.md); defaults keep the D3D9 backend unchanged ----
    // 2D layer for backends without a D3D9 device (the D3D9 UI stays created by ClientEngine from d3d9()).
    virtual std::unique_ptr<ui2d::Backend> createUiBackend(const std::filesystem::path& textureRoot);   // default: none (world_renderer_d3d9.cpp)
    // FrameProbe equivalent for backends without a D3D9 device: the presented target's pixels (BGRA), before Present.
    virtual bool readBack(uint32_t&,uint32_t&,std::vector<uint8_t>&,bool& targetIsSwapchain){targetIsSwapchain=false;return false;}
    // One-line list of subsystems this backend does not draw yet ("" = none).
    virtual std::string pendingSubsystems()const{return {};}
    // [2026-11-01] Options > Video (LiveVideoOptions): presentation-side settings (vsync, post process, gamma). Returns a
    // short note for the log ("" = nothing here). Default (D3D9): nothing (its present interval is fixed at device creation).
    virtual std::string videoOptions(const LiveVideoOptions&){return {};}
    // ---- Unity mirror-only (DF64_UNITY_MIRROR_ONLY=1, 64bit\UnityClient\MIRROR_PROTOCOL.md v1.2) ----
    // Defaults = unsupported (D3D9): GameWorld then draws the world as usual. Never called when the env var is off.
    struct MirrorUi {uint32_t mode=0,width=0,height=0;std::string name;bool keyedMutex=false;uint32_t textureCount=1;};   // mode: unity_mirror::ui_mode; v1.5 textureCount (texture 1 = name + "_1")
    static constexpr uint32_t kMirrorUiNoShare=0xffffffffu;   // mirrorUiEnd texture: show the UI in the game window only, share nothing
    // Binds the offscreen UI target (BGRA8, premultiplied alpha) + the depth buffer, clears to transparent; false = unsupported.
    virtual bool mirrorUiBegin(){return false;}
    // Clears the bound UI target to transparent again (after passes that still run for their simulation side effects).
    virtual void mirrorUiClear(){}
    // After the UI: shows the UI on the swapchain (black behind) and shares it. Shared mode: copies into the shared texture
    // under its keyed mutex (true = updated). CPU mode: tight top-down BGRA rows into *bgra (true = read).
    // v1.5: texture = the shared texture this image goes to (MirrorWriter::nextUiTexture); its keyed mutex is tried with 0 ms
    // (busy = image skipped, never a wait). kMirrorUiNoShare = publish cap: game window only.
    virtual bool mirrorUiEnd(std::vector<uint8_t>* bgra,uint32_t texture=0){(void)bgra;(void)texture;return false;}
    virtual MirrorUi mirrorUiInfo()const{return {};}
    // W3-F (L3-07 / L5-03): a shared texture's keyed mutex came back WAIT_ABANDONED (its other holder died inside its copy).
    // DXGI: such a surface + mutex must be released and recreated, so the backend stops using them until mirrorUiRecreate.
    virtual bool mirrorUiAbandoned()const{return false;}
    // Releases the shared UI textures and creates new ones named unity_mirror::mirrorUiTextureName(generation) (+ "_1");
    // falls back to the CPU block when that fails. true = mirrorUiInfo changed (the caller republishes it with that generation).
    virtual bool mirrorUiRecreate(uint32_t generation){(void)generation;return false;}
};
// Throws std::runtime_error when the device cannot be created.
std::unique_ptr<RenderBackend> createRenderBackend(RenderBackendKind kind,const RenderBackendCreateInfo& info);
// world_renderer_dx11.cpp (dx11_dev Swapchain + ui11 + world_stream11 + env + post11).
std::unique_ptr<RenderBackend> createDX11Backend(const RenderBackendCreateInfo& info);
}
