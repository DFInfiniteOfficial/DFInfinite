#pragma once
// Camera requests (Java SFCameraManager lit -> factory csu, ids 2049-2059) onto the scene camera (chunk B).
//   2051 bjn 113 create  (FarPlane cvU, FOV cvX, InterestPercentFOV cvY, LoadPercentFOV cvZ, NearPlane cvT,
//                         RecalibrationPercentLoad cwa: alphabetical layout of 013126d0, see WORLD_STREAMING.md 1.2)
//   2054 cxg 604 modify  (efU mask; 0x10 = FOV per PLAYABLE_DESIGN.md 3.3; other bits unrecovered)
//   2049 fhv 112 transform (bnA mask 1/2/4/8/16; Position, Rotation, aDR)  [I: bit meanings]
//   2052 hnx 110 sphere controller on target bT with offset wq, distances vo/itc/itd (Java third/first person) [I]
//   2055 ekt 632 / 2059 ms 1237 mount controllers (target bT, offset wq) [I]
//   2056 dcf 642, 2057 jwh 643, 2053 gup 594 (animated path), 2050 kfx 111, 2058 ion 789 free camera
// Controller identity/lifetime and displacement: original 01312880 / 01313a50 / 01313ec0.
// Collision, smoothing, bob/lean and animated path playback remain incomplete.
#include "proxy_runtime.hpp"
#include "../camera_distance.hpp"
#include "../camera_first_person.hpp"
#include "../camera_landing.hpp"
#include <array>
#include <cmath>
#include <functional>
#include <map>
#include <optional>
namespace df64::mw {
constexpr float kHelmZoomFactor=8.0f,kHelmZoomMinMax=220.0f;   // [modern ocean round 3c] the captain may zoom out to 8 x the game's helm distance, at least 220 m (an 87 m ship of the line with margin)
struct SceneCamera {
    std::array<float,3> eye{0,0,0};
    std::array<float,4> rotation{0,0,0,1};   // x,y,z,w; camera looks along +Z of this rotation (D3D LH)
    float fov=0.78539819f,nearPlane=1,farPlane=500;
    float interest=1.3f,load=1.15f,recalibration=0.025f;
    bool valid=false;
    std::vector<uint64_t> firstPersonRoots; // render-only GUIDs, never part of wire camera state
};
class CameraManager {
public:
    enum class Controller {None,Transform,Sphere,Mount,FirstPersonConfig,LookAt,Path,Free};
    struct Camera {
        uint64_t guid=0;bool active=false;SceneCamera view;
        std::optional<std::array<float,3>> lookAt;
    };
    struct ControllerState {
        uint64_t guid=0,camera=0,target=0;Controller kind=Controller::None;bool active=false;
        std::array<float,3> offset{},displacement{};float minDistance=0,distance=0;
        CameraDistance sphere;float helmMin=0,helmMax=0;bool helmZoomInit=false,helmMode=false;double helmTrace=0;float helmSavedZoom=1,helmSavedRetract=15,helmSavedExtend=11;FirstPersonCamera firstPerson;CameraLanding landing;
        uint64_t velocityStep=0;std::array<float,3> cachedVelocity{},previousVelocity{};
        float collisionTuning=.3f;bool invertPitch=false,disableCollision=false;
        uint32_t ignoreTypes=0;std::vector<uint64_t> ignoreObjects;
        uint64_t order=0;
        uint64_t attachSerialAtCreate=0;bool synthetic=false;   // [2026-11-01 camera rebind] see safety()
    };
    struct AttachedPose {uint64_t object=0;std::array<float,3> position{};std::array<float,4> rotation{0,0,0,1};};
    using ObjectExists=std::function<bool(uint64_t)>;
    using AllocateGuid=std::function<uint64_t(uint64_t)>;
    int32_t relation(const Record&,const ObjectExists&,const AllocateGuid&,uint64_t& assigned);
    std::vector<AttachedPose> attachmentPoses()const;
    void forgetObject(uint64_t guid);
    using ObjectPose=std::function<bool(uint64_t guid,std::array<float,3>& position,std::array<float,4>& rotation)>;
    // Each returns the request result (0 ok, -1 unknown camera) for the receipt.
    int32_t handle(const Record& r);
    // Evaluates the active camera (the most recently activated one). Returns false when no camera exists.
    bool evaluate(const ObjectPose& pose,SceneCamera& out,double frameTime=1.0/60.0);
    using CameraSweep=std::function<float(const std::array<float,3>& origin,const std::array<float,3>& delta,float radius,uint32_t ignoreTypes,const std::vector<uint64_t>& exclude)>;
    CameraSweep sweep;
    std::function<std::optional<CameraMotion>(uint64_t)> motion;
    const Camera* active()const;
    // Target object of the active camera's newest active sphere / mount / first-person controller (the local character), or 0.
    uint64_t activeTarget()const;
    bool activeFirstPerson()const;
    bool activeMount()const;   // DF64_UNITY_MIRROR v1.5: the newest active controller of the active camera is a mount controller (activeTarget = the mount)   // DF64_UNITY_MIRROR: the newest active controller of the active camera is the first-person controller
    const Camera* audioLookup(uint64_t id)const{const auto found=cameras_.find(id);return found==cameras_.end()?nullptr:&found->second;} // read-only audio relation lookup
    bool created()const{return !cameras_.empty();}
    // [2026-11-01 camera rebind, NOT original] keeps the active camera on the controlled character (the body the walk
    // controller is attached to; body 0 = none, serial = how many walk attaches happened so far). Called each frame
    // before evaluate() while no area-load sensor is pending:
    //  * stale: the newest active third-person / first-person controller's target has not resolved for kStaleRebind s
    //    while the body was walk-attached after that controller was created -> the controller follows the body;
    //  * detached: the camera has no active controller and no object link for kGapRebind s after a third-person /
    //    first-person controller was removed -> that controller is re-created on the body (the game's next create of
    //    the same controller GUID replaces it, a removal removes it).
    void safety(uint64_t body,uint64_t serial,const ObjectPose& pose,double now);
    static constexpr double kStaleRebind=0.5,kGapRebind=1.0;
    void attachSerial(uint64_t serial){attachSerial_=serial;}
    // Fired after a create/modify with the streaming parameters (LoadSphere setup 013126d0 / 01313440).
    std::function<void(const SceneCamera&)> onCreate;
private:
    Camera* find(const std::optional<uint64_t>& guid);
    ControllerState* controller(uint64_t guid,const std::optional<uint64_t>& camera,Controller kind,bool create);
    void activate(ControllerState& state,bool active);
    std::map<uint64_t,Camera> cameras_;uint64_t active_=0;int logged_=0;
    std::map<uint64_t,ControllerState> controllers_;uint64_t controllerOrder_=0;
    // [2026-11-01 camera rebind] lifecycle trace (create / replace / remove / forget / rebind; capped) and safety state
    int lifeLogged_=0;void life(const std::string& what,const ControllerState& c);
    void rememberFollow(const ControllerState& c);
    std::optional<ControllerState> lastFollow_;double gapSince_=-1,staleSince_=-1;uint64_t attachSerial_=0;
    struct Attachment {uint64_t camera=0,object=0;uint16_t kind=0;bool active=true;std::array<float,3> offset{};std::array<float,4> rotation{0,0,0,1};};
    std::map<uint64_t,Attachment> attachments_;
    struct ObjectCameraLink {uint64_t object=0,camera=0;uint32_t flags=0;std::array<float,3> offset{};std::array<float,4> rotation{0,0,0,1};};
    std::map<uint64_t,ObjectCameraLink> objectCameraLinks_;
    int32_t objectCameraRelation(const Record&,const ObjectExists&,const AllocateGuid&,uint64_t&);
};
}
