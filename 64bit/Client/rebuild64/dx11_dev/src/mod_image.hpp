#pragma once
// Darkfall Infinite "enhanced" image pipeline (modernisation, NOT original parity; gameplay untouched).
//
// Two layers:
//  * df64::modimage      API-neutral settings, switches and the pure CPU laws (tonemap curves, scene->HDR mapping,
//                        mid-grey calibration, exposure adaptation, TAA jitter hook). No graphics-API types.
//  * df64::dx11::modimage ImagePipeline11: the DX11 implementation. Same seam as post11::PostGraph11
//                        (begin / endSideTargets / run into the back buffer), so the client picks one or the other:
//                        Mode::Classic -> PostGraph11 (original-faithful, unchanged), Mode::Enhanced -> ImagePipeline11.
//
// Enhanced frame (see ImagePipeline11::run):
//   scene RT0 R16G16B16A16F (materials' LDR-ish colour, alpha = original glow mask, additive blends may exceed 1)
//   [classic SSAO / motion blur kept AS IS: the ORIGINAL pp_finalhdrl_3 program with a black bloom input, into float]
//   -> prepare: display-gamma decode + inverse of the neutral curve (scene -> HDR, hue preserving, alpha kept)
//   -> [auto-exposure: weighted log-luminance mips + clamped, smoothed adaptation; manual EV always]
//   -> bloom: 13-tap Karis prefilter (soft threshold + glow-alpha emissive boost) -> N-level down chain -> tent up chain
//   -> tonemap (ACES fitted / AgX / Neutral) + bloom composite + saturation + display encode + 3D LUT grade
//   -> SMAA 1x (luma edges, preset HIGH) or straight into the back buffer.
// PvP fairness defaults: mid-grey calibrated to the classic look per tonemapper, auto-exposure OFF and, when on, it may
// only darken (maxEv 0) by at most 1 EV; fog is never touched (it is baked into the scene colour before this stage).
#include "device.hpp"
#include "post_process_law.hpp"
#include <array>
#include <filesystem>
#include <memory>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64::modimage {
enum class Mode {Classic,Enhanced};
enum class Tonemap {AcesFitted,AgX,AgXPunchy,Neutral};
enum class AntiAlias {None,Smaa1x};
enum class BloomMode {Threshold,EnergyConserving};
struct ExposureSettings {
    float ev=0.0f;                 // manual exposure offset (EV), added on top of the mid-grey calibration
    bool autoExposure=false;       // optional; OFF by default (PvP)
    float minEv=-1.0f,maxEv=0.0f;  // auto range (EV relative to the calibrated classic exposure); maxEv 0 = never brighter
    float keyLuminance=0.18f;      // auto target: weighted log-average HDR luminance that maps to EV 0
    float speedUp=1.2f,speedDown=2.5f;   // adaptation rates (1/s): brightening slower than darkening (eye-like)
    float centreWeight=2.0f;       // weight of the screen centre in the average (1 = flat)
};
struct HdrMapping {
    float decodeGamma=2.2f;        // the original targets are non-sRGB display values: decode with a 2.2 power
    float white=2.5f;              // highlight_expand: HDR value that the classic display white (1.0) expands to (inverse neutral curve); 4.0 made polished metal bloom like a light
};
struct BloomSettings {
    bool enabled=true;BloomMode mode=BloomMode::Threshold;
    float intensity=0.18f;         // threshold mode: additive weight; energy mode: lerp factor
    float threshold=2.4f,knee=0.8f;// HDR (exposed) threshold with soft knee (classic-white metal highlights stay below it)
    float glowBoost=3.0f;          // material alpha -> emissive multiplier (world metal glow, owner 2026-10-25); 0 = alpha never glows
    float actorGlow=0.2f;          // actor_glow: actors / first person store alpha * this (armour specular would glow like a light at glow x3)
    uint32_t levels=6;             // 1/2 .. 1/64
    float radius=1.0f;             // tent upsample radius (texels of the lower level)
};
struct GradeSettings {
    float saturation=1.05f,contrast=1.0f;   // applied in exposed HDR around mid grey before the curve
    std::filesystem::path lut;     // optional .cube (Adobe/Resolve 3D LUT, display-encoded in/out); empty = neutral
    float lutStrength=1.0f;
};
struct AntiAliasSettings {AntiAlias mode=AntiAlias::Smaa1x;};
// TAA design hooks (NOT implemented): the projection jitter law and the history contract are fixed here so the client
// can thread a frame index and previous view-projection now. `enabled` is refused by validate() until TAA exists.
struct TaaHooks {bool enabled=false;uint32_t phases=8;};
struct Settings {
    Mode mode=Mode::Classic;
    Tonemap tonemap=Tonemap::AcesFitted;
    // Shadow/mid preservation: 1 = display luma below preserveFrom keeps the classic curve exactly, the filmic curve takes
    // over by preserveTo (highlight shoulder only); 0 = pure filmic (crushes this LDR-authored content's shadows).
    float shadowPreserve=1.0f,preserveFrom=0.3f,preserveTo=0.8f;
    HdrMapping hdr;ExposureSettings exposure;BloomSettings bloom;GradeSettings grade;AntiAliasSettings aa;TaaHooks taa;
    bool timings=false;            // D3D11 timestamp queries per pass (fixture; resolving them stalls)
};
// "key=value" lines / ';' separated (client.xml text or env). Keys: mode, tonemap, exposure_ev, auto_exposure,
// auto_min_ev, auto_max_ev, auto_key, bloom, bloom_mode, bloom_intensity, bloom_threshold, bloom_knee, glow_boost,
// bloom_levels, actor_glow (0..1), saturation, contrast, lut, lut_strength, aa, hdr_white (= highlight_expand), taa. Unknown key / bad value -> false + error.
bool parseSettings(const std::string& text,Settings& settings,std::string& error);
// Env overrides: DF64_IMAGE=classic|enhanced, DF64_IMAGE_SETTINGS="k=v;k=v". Returns false (+error) on bad values.
bool applyEnvironment(Settings& settings,std::string& error);
bool validate(const Settings& settings,std::string& error);
std::string describe(const Settings& settings);   // one log line

// ---- pure laws (mirrored exactly by the HLSL; used by the tests and for calibration) ----
float neutralCurve(float x,float white);          // extended Reinhard x(1+x/W^2)/(1+x); neutralCurve(W)=1
float inverseNeutral(float y,float white);        // positive root; finite for y >= 1 (overbright additive input)
std::array<float,3> sceneToHdr(const std::array<float,3>& display,const HdrMapping& m);   // max-channel, hue kept
std::array<float,3> tonemap(Tonemap t,const std::array<float,3>& hdr,float white);        // -> display LINEAR [0,1]
// Exposure scale k so that the classic display mid grey (0.46 ~ 18% linear) is reproduced by tonemap t.
float midGreyCalibration(Tonemap t,const HdrMapping& m,float grey=0.46f);
// Full display law (display-encoded in -> display-encoded out, no bloom/grade) as the shader applies it.
std::array<float,3> displayLaw(const Settings& s,float k,const std::array<float,3>& display);
// One adaptation step (EV). First frame: snap.
float adaptExposure(float current,float target,float dtSeconds,const ExposureSettings& e);
// Halton(2,3) sub-pixel jitter in pixels, centred ([-0.5,0.5)); and the clip-space projection offset law.
std::array<float,2> taaJitter(uint32_t frameIndex,uint32_t phases);
std::array<float,16> jitterProjection(std::array<float,16> rowVectorProjection,std::array<float,2> pixels,uint32_t width,uint32_t height);
}

namespace df64::dx11::modimage {
struct Options {
    df64::modimage::Settings settings;
    post::Settings classicEffects{true,false,false};   // SSAO / motion blur "as is" (side targets + original S4 program)
    std::filesystem::path postPacks=df64path::port()/L"dx11_dev/out_post/post_effects";
    std::filesystem::path smaaSource=df64path::port()/L"dx11_dev/mod_image_third_party/smaa/SMAA.hlsl";
};
struct PassTime {std::string pass;double ms=0;};
class ImagePipeline11 {
public:
    ImagePipeline11(Device& device,uint32_t width,uint32_t height,const Options& options);
    ~ImagePipeline11();
    ImagePipeline11(const ImagePipeline11&)=delete;ImagePipeline11& operator=(const ImagePipeline11&)=delete;
    // Same contract as PostGraph11::begin: RT0 = HDR scene cleared to clearColor & 0xFFFFFF (alpha 0); with classic
    // effects RT1 velocity / RT2 depth cleared 0 (MRT); the caller's depth-stencil stays bound.
    void begin(ID3D11DeviceContext* context,uint32_t clearColor,ID3D11DepthStencilView* depth);
    void endSideTargets(ID3D11DeviceContext* context);
    // Whole enhanced stage into `backBuffer` (width x height, any 8-bit UNORM non-sRGB target). dtSeconds drives the
    // exposure adaptation; resetHistory snaps the exposure (teleport / login / first frame).
    void run(ID3D11DeviceContext* context,const post::Frame& frame,ID3D11RenderTargetView* backBuffer,float dtSeconds,bool resetHistory=false);
    void setSettings(const df64::modimage::Settings& settings);   // live changes except size/AA-mode/levels (rebuild)
    const df64::modimage::Settings& settings()const;
    // Fixture / diagnostics.
    std::vector<PassTime> resolveTimings(ID3D11DeviceContext* context);   // last run(); blocks; empty unless timings
    float readExposureEv(ID3D11DeviceContext* context);                    // adapted EV (blocks)
    ID3D11Texture2D* scene()const;ID3D11Texture2D* hdr()const;ID3D11Texture2D* bloom()const;ID3D11Texture2D* toneMapped()const;
    ID3D11RenderTargetView* sceneTarget()const;
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
