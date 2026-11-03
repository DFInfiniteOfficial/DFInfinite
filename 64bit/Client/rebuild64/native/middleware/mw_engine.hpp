#pragma once
// Client::ClientEngineModule (ctor 00a31130; canChangeState 00a321e0): the request distributor keyed by proxy id.
// Messages the router 00a36d90 leaves in the list (every root except 0x188/0x40/0x23/0x20e) are posted here
// (FUN_00a32290) and dispatched by id to the existing native components:
//   0xae ResourceAssembleSpawnRequest -> ResourceAssembleSpawnService (+ nested 0x1d6 placement) -> 0xb7 response
//   0x1d6 SFObjectSpawnRequest -> SpawnPlacementService -> 0x229 reply
//   0x7a / 0x7e -> ActorObjectRequests
//   0x4c 0x4d 0x4f 0x50 0x51 0x52 0x56 0x57 0x58 0x234 -> EnvironmentRequestManager -> 0xc1 receipts
//   0x5d (+ 0x5a 0x5c 0x5e 0x169 0x2ae reported) -> LightRequestManager
//   camera 2049-2059 -> CameraManager -> scene camera (and LoadSphere setup of the level streamer)
//   0x17e 0x202 0x224 0x88 0xa0 0x244 (+ 0x57 gravity/friction) -> PhysicsWorld (chunk C, NativePhysics in mw_physics.cpp)
// Everything else is counted per id in Unimplemented (reports/sfmiddleware64_unimplemented.json).
#include "mw_app.hpp"
#include "mw_camera.hpp"
#include "mw_physics.hpp"
#include "admin_env.hpp"
#include "audio_integration.hpp"
#include "ui_integration.hpp"
#include <set>
namespace df64::misc {class MiscRequests;}
namespace df64::animation_audio {class Controllers;class Texgroups;}
namespace df64::mw {
class GameWorld;class CombatRuntime;
class ClientEngineModule final : public Module {
public:
    explicit ClientEngineModule(Application& app);
    ~ClientEngineModule()override;
    bool init(const XmlNode* config)override;
    void tick(const GameClock& clock)override;
    void shutdown()override;
    void enqueue(std::vector<RecordPtr>&& list);
    GameWorld* world(){return world_.get();}
    audio::AudioSystem* audio(){return audio_.get();}
    ui2d::Ui2DSystem* ui2d(){return ui2d_.get();}
    void physics(std::unique_ptr<PhysicsWorld> p){physics_=std::move(p);}   // chunk C plugs in here
private:
    void dispatch(const RecordPtr& r);
    bool receiptWanted(const Record& r,int32_t result)const;
    void receipt(const Record& r,uint16_t receiptId,uint64_t requesting,uint64_t objectGuid,int32_t result);
    void assemble(const Record& r);
    void plainAssemble(const Record& r);    // 0xad adf (01235140)
    void objectProperty(const Record& r);   // 0x7c kwa (013009b0)
    void animationRequest(const Record& r); // 0x62 hbg, 0x64 kxf, 0x65 emv, 0x66 fn (SFAnimationRequestManager 01322630)
    void shaderTexture(const Record& r);    // 0xa4 inq ModifyShaderTextureRequest (01320e70)
    void spawn(const Record& r);
    void movement(const Record& r);
    void removal(const Record& r);
    void environment(const Record& r);
    void light(const Record& r);
    void level(const Record& r);
    void videoOptions(const Record& r);   // Options > Video: 0x516 kos -> 0x517 kqs, 0x152 brf -> 0x159 jpi, 0x158 hlz -> 0x15a khu, 0x48 dur (8/16/32/64), 0x22f fbx, 0x341 ghm, 0x22e hvj
    void renderOptions(const Record& r);  // [2026-11-01] Options > Video fbx / ghm / hvj -> GameWorld::videoOptions
    void persistedVideoOptions();         // [2026-11-01] startup: the persisted Options > Video settings -> GameWorld::videoOptions
    void publishDisplayMode();            // [2026-10-30] Java System property df64.display_mode = the window's mode (Options > Video dropdown)
    std::string publishedDisplayMode_;
    // [2026-10-30] live render size: the renderer follows the window's client size once it has been stable for 150 ms
    // (GameWorld::resize, then GameWindow::followRender, config width/height, combat pick rays). A refused size is not retried.
    void followWindowSize(double now);
    SIZE sizePending_{0,0},sizeRefused_{0,0};double sizePendingAt_=0;
    void areaLoadSensor(const Record& r);     // 0x1a4 pd (0130f4c0)
    void objectLoadSensor(const Record& r);   // 0x179 ela (0130b960 inline)
    void runAreaLoadSensors(const GameClock& clock);
    // Animation audio controllers (audit 3 L3-08; native/animation_audio_controller.hpp), on unless DF64_ANIM_AUDIO=0:
    // 0x576 iwt create, 0x56e cg sets, 0x571 hdy material sounds, 0x575 aus remove; per-frame update before the audio tick.
    void animationAudioRequest(const Record& r);
    std::shared_ptr<const animation_audio::Texgroups> texgroups(const std::string& name);
    std::unique_ptr<animation_audio::Controllers> aac_;std::map<std::string,std::shared_ptr<const animation_audio::Texgroups>> texgroups_;double nextAacLog_=0;
    struct AreaLoadSensor {uint64_t guid=0,requesting=0,requestGuid=0;float minimumWait=15.0f,radius=100.0f;bool useCamera=false;std::array<float,3> position{};
        bool counting=false;double allLoadedSince=0;};
    std::map<uint64_t,AreaLoadSensor> areaLoad_;
    std::optional<uint64_t> objectLoadCallback_;
    SceneCamera lastCamera_;double nextSensorRun_=0;
    std::vector<RecordPtr> pending_;
    std::unique_ptr<GameWorld> world_;
    std::unique_ptr<audio::AudioSystem> audio_; // destroy voices/worker before world
    std::unique_ptr<ui2d::Ui2DSystem> ui2d_;   // after world_: destroyed first (releases D3DX objects before the device)
    int lastActive_=-1;int visualTraceLogged_=0;bool particleDispatchFailed_=false;
    std::unique_ptr<CombatRuntime> combat_;
    std::unique_ptr<misc::MiscRequests> misc_;   // misc_dev: camera info, interpolating timer, system, terrain editor
    std::unique_ptr<PhysicsHost> physicsHost_;
    std::unique_ptr<PhysicsWorld> physics_;
    CameraManager cameras_;
    admin::Watcher adminWatcher_;   // DF64 admin tools (admin_env.txt, NOT original)
    void adminTick(const GameClock& clock);
    SceneCamera bootCamera_;
    // DF64_FREEZE_FRAME (INTEGRATION_SLICE2_3.md): render-side frozen frame; gameplay keeps the live camera/clock.
    double firstWorldFrameAt_=-1,frozenAt_=-1;SceneCamera frozenCamera_;int freezeCaptures_=0;
    double nextDump_=0,nextFrameLog_=0;double clockTotal_=0;int32_t nextAnimationEvent_=0;int animationLogged_=0;int assembleLogged_=0,plainAssembleLogged_=0,propertyLogged_=0,envCreateLogged_=0;
    std::map<uint16_t,uint64_t> handled_;
    std::map<std::pair<uint32_t,int>,uint64_t> moveResults_;double nextCountLog_=30;   // test phase 4 diagnostics (requests per id, 0x7a mode/result)
};
}
