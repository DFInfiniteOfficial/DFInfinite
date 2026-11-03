#pragma once
// Render/world host of the x64 ClientEngine (chunk B): owns the D3D9 device on the game window and the existing
// native components (WORLD_STREAMING.md, ENVIRONMENT_IMPL.md, ACTOR_INTEGRATION_2.md):
//   terrain   all world terrain placements, frustum-culled, mesh residency evicted after 3 unseen frames
//   props     WorldLevelStreamer (original level database: LoadSphere from the camera create) + RegionRenderer
//   actors    ActorDispatch/ActorSpawner/ResourceAssembleSpawnService/SpawnPlacementService/ActorObjectRequests +
//             ActorWorldRenderer
//   environment EnvironmentState (registry/dispatcher/feed)
// Port deviations (not original): async level pages with byte budgets, tolerant unsupported-asset skipping, terrain
// residency, static collision = terrain tiles + inserted level objects (world_collision.hpp). The back buffer keeps the configured resolution; Present scales.
#include "mw_camera.hpp"
#include "../spherical_light.hpp"
#include "../projected_light.hpp"
#include "../scene_query.hpp"
#include "../graphics.hpp"
#include "../actor_world.hpp"
#include "../actor_object_requests.hpp"
#include "../resource_assemble_spawn.hpp"
#include "../spawn_placement.hpp"
#include "../world_collision.hpp"
#include "../scene_environment.hpp"
#include "../world_level_streamer.hpp"
#include "../region_objects.hpp"
#include "world_renderer.hpp"
#include <memory>
#include "particle_system.hpp"
#include "visual_integration.hpp"
#include <functional>
namespace df64::mw {
struct WorldFrameStats {size_t skyDrawn=0,terrainDrawn=0,terrainCulled=0,levels=0,propInstances=0,actorsDrawn=0;bool presented=false;std::array<float,3> firstActor{};
    std::string actorSummary;};   // diagnostic (test phase 4): placed actors (definition@x,z) and renderer skip reasons
class GameWorld {
public:
    // presentInterval -1 = from waitForVSync; anisotropy 1 = previous linear samplers (INTEGRATION_SLICE2_3.md).
    GameWorld(HWND window,int width,int height,bool waitForVSync=false,RenderBackendKind backend=RenderBackendKind::D3D9,const PostProcessSettings& post=PostProcessSettings{},int presentInterval=-1,uint32_t anisotropy=1,const EnhancedSettings& enhanced=EnhancedSettings{});
    ~GameWorld();
    ActorDispatch& actors();
    particles::ParticleSystem& particles();
    void particleRequestCommitted(const Record&);
    lights::Spheres& sphericalLights();
    lights::ProjectedLights& projectedLights();
    int32_t tracerRelation(const Record&,uint64_t& assigned);
    int32_t particleBoneRelation(const Record&,uint64_t& assigned);
    void forgetParticleRelations(uint64_t guid);
    visual::VisualSystem& visuals();
    ActorSpawner& spawner();
    ResourceAssembleSpawnService& assemble();
    SpawnPlacementService& placement();
    ActorObjectRequests& objects();
    const ActorCollisionShapes& collisionShapes()const;
    const AnimationTemplates& animationTemplates()const;
    render::EnvironmentState& environment();
    void adminCameraRange(float nearPlane,float farPlane);   // DF64 admin tools: camera range for the private time-of-day driver
    WorldLevelStreamer& levels();
    // Spawn collision for a position: adds the terrain collision tiles around it (lazy).
    void prepareSpawnCollision(const std::array<float,3>& position,float radius);
    // Static collision world (terrain + inserted level objects) shared by the physics and the spawn placement.
    WorldCollision& collision();
    const WorldCollisionCatalog& collisionCatalog()const;
    // Level database insertion -> static collision (call before the physics step).
    void syncCollision();
    void streamRenderPose(uint64_t,const std::optional<std::pair<std::array<int32_t,3>,std::array<float,4>>>&);
    // Render-only position of a stepped physics body between the 25 Hz steps (0133c740); nullopt clears it.
    void bodyRenderPose(uint64_t,const std::optional<std::array<int32_t,3>>&);
    // [modern ocean round 7] Wave visual of a hull / someone aboard: replaces the DRAWN position (and rotation when `rotate`)
    // in renderPose / the actor frame only; objectPose (Java, sensors, stream) stays the flat sailing frame. nullopt clears it.
    struct WavePose {std::array<float,3> position{};std::array<float,4> rotation{0,0,0,1};bool rotate=false;
        bool hull=false;std::array<float,3> flatPosition{};std::array<float,4> flatRotation{0,0,0,1};float halfL=0,halfB=0,cx=0,cz=0;};
    void wavePose(uint64_t,const std::optional<WavePose>&);
    // [modern ocean round 7] the wobbling hull nearest to a point (within its footprint + margin): its drawn flat pose and wave pose,
    // so a pick ray aimed at the DRAWN ship can be mapped into the flat frame the collision scene lives in (mw_combat.cpp)
    struct HullFrame {uint64_t guid=0;WavePose w;};
    std::optional<HullFrame> hullFrameNear(const std::array<float,3>& point)const;
    // [modern ocean round 7] the actor's assembled collision bounds in its own frame (min xyz, max xyz); nullopt = no assembled collision
    std::optional<std::array<float,6>> actorLocalBounds(uint64_t guid)const;
    // Engine GUID service stand-in (GUIDGen 0120b1c0 not recovered) [I].
    uint64_t newLocalGuid(uint64_t hint);
    // Actor bookkeeping for drawing: definition key per GUID (from the 0xae request XML).
    void registerActor(uint64_t guid,const std::string& definitionKey);
    void forgetActor(uint64_t guid);
    void nodeMetadata(uint64_t guid,uint64_t owner,int32_t resource);
    int32_t objectType(const Record&);
    void objectClipping(bool enabled,float maxRadius,float function);   // 0x49 RenderOptimizeChangeRequest flag 2 (012c7ce0)
    // [2026-11-01] Options > Video live settings (world_renderer.hpp LiveVideoOptions): backend + world renderer; logged.
    void videoOptions(const LiveVideoOptions& options);
    std::optional<SceneNode> sceneNode(uint64_t guid);
    std::vector<SceneNode> sceneNodes(const std::array<float,6>& bounds);
    // Animation audio material probe (AAC 012cfcb0, audit 3 L3-08): ray from `origin` straight down `length` against
    // static objects (mask 1). nullopt = no hit; "" = hit without a recovered material; else the surface texture name.
    std::optional<std::string> footstepMaterial(const std::array<float,3>& origin,float length);
    // ModifyShaderTextureRequest 0xa4 runtime texture overrides per actor ((part, slot) -> texture path).
    ActorTextureOverrides& textureOverrides(uint64_t guid);
    // AnimationTimerRequest 0x64 auto timer (0x40 Active): a track-mixer actor advances with the frame clock only while
    // its auto timer is active (default active once the mixer exists) [I: SFAnimationAutoTimer tick not traced].
    void animationTimerActive(uint64_t guid,bool active);
    const std::string* actorDefinition(uint64_t guid)const;
    // 0x7c bit 2 object visible flag (+0x34, 013009b0): hidden actors are not drawn.
    void setVisible(uint64_t guid,bool visible);
    bool visible(uint64_t guid)const;
    // Physical pose (stream actors: their stream render pose, as before). Sensors, particles, audio, Java queries.
    bool objectPose(uint64_t guid,std::array<float,3>& position,std::array<float,4>& rotation)const;
    // Drawn pose: objectPose with the interpolated body position of a stepped physics body (camera + actor drawing only).
    bool renderPose(uint64_t guid,std::array<float,3>& position,std::array<float,4>& rotation)const;
    // Visual-system placement lookup: renderPose while the frame resolves the distance timer and draws actors
    // (bone attachments then follow the drawn body), objectPose otherwise (0x7b replies, attachment tick write-back).
    bool visualPose(uint64_t guid,std::array<float,3>& position,std::array<float,4>& rotation)const;
    void cameraStreaming(const SceneCamera& camera);   // 013126d0 LoadSphere setup on camera create
    WorldFrameStats frame(const SceneCamera& camera,double totalTime,double frameTime);
    // DF64_FREEZE_FRAME (INTEGRATION_SLICE2_3.md): while set, frame() feeds this total time and a zero frame time to
    // rendering, animation, environment and shaders; level streaming keeps the real clock. nullopt = live clock.
    void freezeRenderClock(std::optional<double> totalTime);
    // Arms one FrameProbe capture (works on every backend) for the next world frame.
    void captureFrame(const std::string& tag);
    // [2026-11-01 underwater audio] the mirror's last cameraUnderwater bit (water_flags, the HDRP weather gate's flag); false
    // without the Unity mirror
    bool cameraUnderwater()const;
    // 2D UI layer (ui_dev/INTEGRATION.md): overlay() runs after the 3D scene, immediately before EndScene (01210be0 is
    // the last call before EndScene in 012c6340); lost() runs when Present reports D3DERR_DEVICELOST.
    // Render backend (INTEGRATION_SLICE1.md): device lifecycle; subsystems still on D3D9 paths use renderBackend().d3d9().
    RenderBackend& renderBackend();
    // [2026-10-30] live render-size change (the game window's client size after a resize / Alt+Enter / Options > Video):
    // backend targets, world renderer targets and the projection aspect follow; mirror-only shares a new UI texture pair at
    // the new size under a new uiGeneration (Unity reopens it). false = this backend keeps its size (D3D9: Present scales).
    bool resize(int width,int height);
    std::pair<int,int> size()const;
    void overlay(std::function<void()> draw,std::function<void()> lost);
    // Frame without a scene camera (load screen before Java creates a camera): clear, 2D pass, present.
    WorldFrameStats overlayFrame();
    // DF64_UNITY_MIRROR=1 (unity_mirror.hpp): true when the scene mirror is writing; mirrorFocus = the local character
    // (active camera controller target) for the mirror's local-player kind / playerPosition. No effect without the mirror.
    bool mirrorActive()const;
    void mirrorFocus(uint64_t target,bool firstPersonController=false,bool mounted=false);   // v1.4: + the active controller is the first-person one; v1.5: + it is the mount controller (target = the mount)
    // v1.5: physics water state of an object (-1 unknown, 0 dry .. 3 submerged) for the mirror's actor extras / header water flags.
    void mirrorWaterState(std::function<int32_t(uint64_t)> query);
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
