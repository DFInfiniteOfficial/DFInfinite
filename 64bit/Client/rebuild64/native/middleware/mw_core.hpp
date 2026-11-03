#pragma once
// SFMiddleWare64 shared infrastructure: log (Utils::Logger equivalent), "unimplemented" accounting (every request
// or message the port does not implement is counted and logged, never dropped silently), a minimal XML reader for
// the private configuration and the configuration model.
#include <windows.h>
#include <array>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <vector>
namespace df64::mw {
const std::filesystem::path& workspaceRoot();   // 64bit\Client
const std::filesystem::path& portRoot();        // 64bit\Client\rebuild64
const std::filesystem::path& dataRoot();        // 64bit\Client\data\dev\dfdata
// The three roots are resolved at run time (df64_paths.hpp): DF64_PORT_DIR, else the DLL's location, else the build default.
const char* portRootSource();
// Developer opt-in DF64_LOOPBACK_ONLY=1: refuse a non-loopback Frontend and non-loopback addresses in the configuration.
// Off by default: a player install connects to any server the launcher's lobby block names.
bool loopbackOnly();
bool insidePort(const std::filesystem::path& p);
std::string narrow(const std::wstring& w);
std::wstring widen(const std::string& s);

// Log levels as used by Java dkh.c(level, channel, text): 0 debug .. 5 error [I].
class Log {
    std::mutex mutex_;std::ofstream file_;int required_=0;std::filesystem::path path_;
public:
    static Log& get();
    void open(const std::filesystem::path& p);
    const std::filesystem::path& path()const{return path_;}
    void requiredLevel(int level){required_=level;}
    int requiredLevel()const{return required_;}
    void write(int level,const std::string& channel,const std::string& text);
};
inline void logInfo(const std::string& channel,const std::string& text){Log::get().write(2,channel,text);}
inline void logWarn(const std::string& channel,const std::string& text){Log::get().write(4,channel,text);}
inline void logError(const std::string& channel,const std::string& text){Log::get().write(5,channel,text);}

// Explicit accounting of everything not implemented (by category and id). First occurrence is logged.
class Unimplemented {
    struct Entry {std::string name,reason,last;uint64_t count=0;};
    std::mutex mutex_;std::map<std::pair<std::string,uint32_t>,Entry> entries_;
public:
    static Unimplemented& get();
    void report(const std::string& category,uint32_t id,const std::string& name,const std::string& reason);
    uint64_t total()const;
    // Most recent reason reported for (category, id) and how often it was reported ("" / 0 when never).
    std::pair<std::string,uint64_t> latest(const std::string& category,uint32_t id);
    void dump(const std::filesystem::path& file);
};

// ---------- minimal XML ----------
struct XmlNode {
    std::string name;std::vector<std::pair<std::string,std::string>> attributes;std::vector<std::unique_ptr<XmlNode>> children;
    const std::string* attr(const std::string& n)const;          // case-insensitive
    const XmlNode* child(const std::string& n)const;              // case-insensitive
    const XmlNode* childWith(const std::string& n,const std::string& attribute,const std::string& value)const;
    std::vector<const XmlNode*> all(const std::string& n)const;
};
std::unique_ptr<XmlNode> parseXml(const std::string& text);      // throws std::runtime_error

// ---------- render backend selection (dfrender.backend, INTEGRATION_SLICE1.md) ----------
// One backend per process, chosen before GameWorld creates its device. Only d3d9 is implemented; dx11 is reserved
// and refused at startup ("not yet available") until the dx11_dev world path is integrated.
enum class RenderBackendKind {D3D9,DX11};
// ENHANCED visuals for the DX11 backend (INTEGRATION_SLICE4_5.md). Every flag off = classic (the previous DX11 frame);
// the D3D9 backend never reads these. Master: <Enhanced Value="1"/> or env DF64_ENHANCED=1 turns shadows, water, image and
// props on (NOT the sky: owner decision, the sky and the server fog colour stay classic unless <EnhancedSky Value="1"/> or
// DF64_ENHANCED_SKY=1 is set on its own); then each <EnhancedShadows|EnhancedWater|EnhancedSky|EnhancedImage|EnhancedProps
// Value="0|1"/> or env DF64_SHADOWS / DF64_WATER / DF64_ENHANCED_SKY / DF64_IMAGE (classic|enhanced|0|1) / DF64_PROPS
// overrides one feature (env beats XML). Slice 4.6: <EnhancedGrass> / DF64_GRASS (density DF64_GRASS_DENSITY 0..3, distance
// DF64_GRASS_DISTANCE 20..200 m, env only), <EnhancedTreeModels> / DF64_TREE_MODELS, <EnhancedMaterials> / DF64_MATERIALS
// (modern hair + lava actor packs; off = the exact original-law packs). Building textures are opt-in ONLY
// (<EnhancedBuildingTextures> / DF64_BUILDING_TEXTURES; the master switch does not set them). The mod_trees retexture was
// rejected by the owner and has no switch.
struct EnhancedSettings {bool shadows=false,water=false,sky=false,image=false,props=false,terrain=false,grass=false,treeModels=false,materials=false,buildings=false;std::string source="default (classic)";
    // DX11 render options outside the DF64_ENHANCED bundle (owner 2026-10-25), never part of any():
    //  fog: false = the server fog is not applied to world/props/actors/water/grass (sky unchanged)  <Fog Value="0"/> / DF64_FOG=0
    //  viewDistance: scales the render far plane, client streaming and the object-clipping reach    <ViewDistance Value="1.5"/> / DF64_VIEW_DISTANCE
    //  gaiaSky: mod_gaia_sky sky + lighting (MOD_GAIA_SKY_INTEGRATION.md)                            <GaiaSky Value="1"/> / DF64_GAIA_SKY
    //  gaiaWeather: mod_gaia_weather (MOD_GAIA_WEATHER_INTEGRATION.md)                                   <GaiaWeather Value="1"/> / DF64_GAIA_WEATHER
    bool fog=true,gaiaSky=false,gaiaWeather=false;float viewDistance=1.f;
    bool any()const{return shadows||water||sky||image||props||terrain||grass||treeModels||materials||buildings;}};
const char* renderBackendName(RenderBackendKind kind);   // "d3d9" | "dx11"
RenderBackendKind parseRenderBackend(const std::string& value);   // case-insensitive d3d9|dx11; throws std::runtime_error
// ---------- configuration (private: rebuild64\config\*.xml, copied next to the DLL as client.xml/standalone.xml) ----------
struct Config {
    std::filesystem::path file;
    std::unique_ptr<XmlNode> root;
    int width=1280,height=720;            // <ResolutionWidth>/<ResolutionHeight> SFInteger (original also reads HKCU: not here)
    bool fullScreen=false;
    // Display options (2026-10-30, mw_window.hpp). Later sources win: <ResolutionWidth>/<ResolutionHeight>/<FullScreen>/
    // <DisplayMode Value="windowed|resizable|borderless|fullscreen"/>/<Monitor Value="N"/> here; then the private
    // userdata\display.properties (display_mode=, window_mode=WxH[@Hz]|native, monitor= - the 32-bit launcher's names; written
    // by tools\launch_client64.ps1 and by the client itself); then env DF64_DISPLAY_MODE / DF64_WINDOW_MODE / DF64_MONITOR
    // (this launch only). fullScreen = displayMode=="fullscreen"; width/height become the real render size after the window.
    std::string displayMode="windowed";bool resolutionNative=false;int refreshHz=0,monitor=0;
    std::string displaySource="default";std::vector<std::string> displayNotes;std::filesystem::path displayFile;
    bool waitForVSync=false;             // original default00a3e880/Java bti; private persisted VideoOptions below
    std::string presentationPreference="original default";
    RenderBackendKind renderBackend=RenderBackendKind::D3D9;   // <RenderBackend Value="d3d9|dx11"/>; env DF64_RENDER_BACKEND overrides
    std::string renderBackendSource="default";
    // Original post-process stage (POST_PROCESS_IMPL.md): ON by default as the original (012c54a9 / 012c54c5). Private
    // A/B switches: <PostProcess><SFBool Value="false"/></PostProcess>, <PostProcessMotionBlur>, <PostProcessSSAO>;
    // env DF64_POST / DF64_POST_MOTION_BLUR / DF64_POST_SSAO = 0|1 override (test control).
    bool postProcess=true,postMotionBlur=true,postSsao=true;
    int maxFps=0;                         // <MaxFPS Value> (app+0x170); 0 = no frame limiter
    // Audit 3 L3-22: combat/position sensor evaluation rate (sensor_cadence.hpp). <SensorRate Value="N"/> or env
    // DF64_SENSOR_HZ=N (0..1000); 0 = every frame (the previous x64 behaviour). Default 60 = the 32-bit per-frame law at
    // its ~60 fps, independent of the x64 render rate.
    int sensorHz=60;std::string sensorHzSource="default";
    // ---- Modern presentation options (INTEGRATION_SLICE2_3.md "Quick wins"); every default = previous behaviour ----
    // <MaxFPS Value="refresh"/> or env DF64_MAX_FPS=N|refresh: cap to the window monitor's refresh rate (resolved at
    // window creation into maxFps). DF64_MAX_FPS=N overrides <MaxFPS>.
    bool maxFpsRefresh=false;
    std::string maxFpsSource="default";
    // <PresentInterval Value="0..4"/> or env DF64_PRESENT_INTERVAL: explicit present interval (0 = immediate, 1 = every
    // vblank, 2 = every second vblank...). -1 (absent) = from WaitForVSync (ONE / IMMEDIATE) as before.
    int presentInterval=-1;
    // env DF64_VSYNC=0|1 overrides WaitForVSync and the persisted VideoOptions preference (presentationPreference says so).
    // <TextureAnisotropy Value="1..16"/> or env DF64_ANISO: world/material sampler anisotropy. 1 = previous linear
    // filtering (default when absent); >1 = MIN anisotropic with MaxAnisotropy N (clamped to the device caps), MIP linear.
    int textureAnisotropy=1;
    // [2026-11-01] true when TextureAnisotropy / DF64_ANISO set it: Options > Video texture filtering is then not applied.
    bool textureAnisotropyExplicit=false;
    EnhancedSettings enhanced;            // DX11 only; see EnhancedSettings
    // env DF64_FREEZE_FRAME=<seconds>: render-side frozen frame for A/B capture. After N seconds of world frames the clock
    // fed to rendering/animation/shaders and the render camera stop; streaming, gameplay, physics, network keep running.
    // Then FrameProbe captures freeze_<backend>_a (+3 s) and freeze_<backend>_b (+4 s). <0 = off.
    double freezeFrameSeconds=-1;
    int proxyDebug=0;bool proxyAsserts=true;
    std::string javaConfigurationFile="configuration_client.xml";   // <Module Name='Java'><JavaConfigurationFile>
    std::string javaToNativeStub="spenefett/util/jni/SFJNStub",nativeToJavaStub="spenefett/executioncontrol/SFExecutionStub";
    bool continueAfterException=false;
    bool standaloneLoopback=true;         // <Standalone><SFBool> (ClientModule+0x4a loop-back) [I]
    uint32_t nodeId=0;                    // <Application NodeID> / standalone default [I]
    std::filesystem::path logFile;
    std::filesystem::path userData;       // read/writeConfigurationFile store (replaces the user profile path)
    std::string windowTitle="Darkfall Online";
    // Not original: a camera used only until Java creates one (so a standalone run never shows an empty frame).
    std::optional<std::array<float,3>> bootCameraEye;std::array<float,3> bootCameraTarget{0,0,1};
    const XmlNode* module(const std::string& name)const{return root?root->childWith("Module","Name",name):nullptr;}
};
// Loads and audits the config: refuses any reference to the 32-bit main build (the old C:\DFStandalone0.31 root or this
// workspace's 32bit folder) or, with DF64_LOOPBACK_ONLY=1, a non-loopback IPv4 address.
Config loadConfig(const std::filesystem::path& file);
std::filesystem::path moduleDirectory();     // directory of SFMiddleWare.dll
}
