#pragma once
// GAIA SKY + LIGHTING for the DX11 path (visual modernization behind DF64_GAIA_SKY / XML <GaiaSky>, default OFF).
// Data from the owner's Gaia Pro (Procedural Worlds) copy, imported by dx11_dev/mod_gaia_sky_tool.py into
// assets_enhanced/gaia_sky (MANIFEST.json): the Gaia Lighting System Profile states Morning / Day / Evening / Night
// (sun colour + intensity, trilight ambient, fog, skybox tint/exposure, sun size/convergence, post-process grading) and
// the Gaia HDRI skies as R9G9B9E5 cubemaps with the baked sun/moon core removed. No Gaia/Unity shader code is used: the
// sky is a re-implementation of the standard techniques (HDRI cubemap skybox rotated about Y, sky-to-fog horizon
// gradient, analytic sun disk + halo, SH9 irradiance).
//
// Time of day: Darkfall's environment frame stays the authority. The sun direction from the environment registry
// (mod::collectSkyLights, same transforms as mw_world drawSky) gives the elevation; the side of the sky it is on gives
// rising (Morning) vs setting (Evening). Weights blend at most two adjacent Gaia states smoothly (no time is invented).
//
// Lighting: the original shaders keep binding the same EnvironmentLighting fields; evaluate() returns a patched copy:
//   REEnvPlanetaryLightColor1 (+ planetaryLightColor[0], averaged): Gaia sun colour (chroma) at the classic luminance
//     reshaped by Gaia's sun intensity curve, clamped to [GaiaLimits::floor, sunLiftMax] x classic.
//   REEnvAtmosphereAmbient: Gaia trilight (sky/equator/ground, up-facing weights) chroma, same luminance rule.
//   REEnvStandardFogColor / packed fog / clear colour: Gaia fog colour chroma, luminance within
//     [GaiaLimits::floor, fogLumMax] x the server fog colour.
//   Light DIRECTIONS, fog START/END/params, fog enable, wind, cloud cover: unchanged (server/registry values).
// Image-based ambient: sh9 (blended SH9 radiance of the active skies, in the same display units as the sky) +
// irradianceSH(); cube views for consumers (mod_shadow/mod_water/mod_image may adopt them read-only).
//
// PvP: fog start/end/density params are never written. Night: every patched luminance >= floor (0.92) x classic, i.e.
// at most 8% darker than classic, and the sky is anchored to the (bounded) fog colour at the horizon.
#include "mod_water.hpp"   // V3/V4/Mat/ComPtr, dx11::Device
#include "../../native/df64_paths.hpp"
#include "mod_sky.hpp"     // SkyLights / collectSkyLights (read-only use)
#include "env_frame.hpp"
#include <array>
#include <filesystem>
#include <memory>
#include <string>
namespace df64::mod::gaia {

struct GaiaColourGrading {float temperature,tint,saturation,contrast,postExposure;int tonemapper;V4 lift,gamma,gain;float bloomIntensity,bloomThreshold,vignette;};
struct GaiaProfile {
 const char* name;V3 sunColor;float sunIntensity,sunPitch,sunRotation,kelvin;V3 skyboxTint;float skyboxExposure,sunSize,sunConvergence,atmosphereThickness;
 float ambientIntensity;V3 skyAmbient,equatorAmbient,groundAmbient;int fogMode;V3 fogColor;float fogDensity,fogStart,fogEnd,skyboxFogGradient,postProcessExposure;
 GaiaColourGrading grading;const char* skyboxHdri;
};
struct GaiaSkyImage {const char* name;const char* dds;const char* source;uint32_t face;float anchorAzimuthDeg,anchorElevationDeg,logAverageUpper;V3 horizon,zenith;std::array<V3,9> sh9;};
#include "mod_gaia_sky_profiles.inc"   // gaiaProfiles() Morning/Day/Evening/Night, gaiaSkyImages() (generated)

enum class TimeOfDay {Morning=0,Day=1,Evening=2,Night=3};
enum class SkyImage {Day=0,MorningEvening=1,EveningClear=2,Night=3};

// Documented PvP / darkness bounds (tests check every patched frame against them).
struct GaiaLimits {
 static constexpr float floor=0.92f;        // patched sun / ambient / fog luminance >= 0.92 x classic (night margin 8%)
 static constexpr float sunLiftMax=1.30f,ambientLiftMax=1.30f,fogLumMax=1.25f;
 static constexpr float fogShapeMin=0.85f,fogShapeMax=1.20f;   // modern-shader fog curve exponent (start/end unchanged)
};

// Switch: DF64_GAIA_SKY=0|1 (environment, wins) else XML <GaiaSky>0|1</GaiaSky>; default off. Not part of DF64_ENHANCED.
bool gaiaSkyEnabled(const char* environmentValue,const std::string& xmlValue);
bool gaiaSkyEnabledFromProcess(const std::string& xmlValue);   // reads DF64_GAIA_SKY itself

struct TimeOfDayWeights {std::array<float,4> w{};float sunElevationDeg=0;bool rising=false;};
// sun = direction TOWARD the sun (registry). Rising = the sun is on the +X side of its orbit (Darkfall's sun rotates in
// the X/Y plane, rising at +X: measured with --probe, see MOD_GAIA_SKY_INTEGRATION.md).
// lightLuminance = luminance of the CLASSIC REEnvPlanetaryLightColor1 (server timeline), or <0 to use the sun only.
// Darkfall's lighting timeline (game clock) and its sun orbit (celestial phase) are not in step: the timeline turns the
// light night-blue while the sun is still ~45 degrees up. The darker signal wins: Night = max(sun, light) and Day
// requires both a high sun and daylight-bright light; the remainder is twilight (Morning/Evening by the sun's side).
TimeOfDayWeights timeOfDayWeights(const V3& sun,bool hasSun=true,float lightLuminance=-1);

struct GaiaSettings {
 float strength=1;                  // 0 = classic values, 1 = full Gaia mapping (bounded by GaiaLimits either way)
 std::array<SkyImage,4> skyFor{SkyImage::EveningClear,SkyImage::Day,SkyImage::EveningClear,SkyImage::Night};   // per TimeOfDay
 bool keepDarkfallClouds=true;      // original hemisphere (server cloud cover / weather) drawn over the Gaia sky
 bool keepStardome=true;            // original stardome sky objects (fade in/out by the original driver)
 bool keepDarkfallSun=false;        // the analytic Gaia sun disk replaces the original sun planet mesh
 bool moonsInDaylight=false;        // original moon meshes only while Night weight >= 0.5 (they render as dark discs on a bright sky)
};

struct SkyLayer {int image=-1;float weight=0,rotation=0,exposure=0;V3 tint{1,1,1};};
struct GaiaFrame {
 TimeOfDayWeights tod;
 // blended Gaia profile values (raw, Unity units)
 V3 gaiaSun{},gaiaAmbient{},gaiaFog{},skyAmbient{},equatorAmbient{},groundAmbient{};float fogDensity=0,skyboxFogGradient=0,sunSize=0,sunConvergence=0,postExposure=1;
 GaiaColourGrading grading{};   // blended Gaia PP values (hints for mod_image; not applied here)
 // results
 render::EnvironmentLighting lighting;   // patched copy (bind this instead of frame.lighting)
 uint32_t clearColor=0;
 V3 classicSun{},classicAmbient{},classicFog{},sun{},ambient{},fog{};   // gamma RGB as bound
 V3 sunDirection{0,1,0};float sunVisible=0;   // disk visibility (0 below the horizon)
 std::array<SkyLayer,2> layers;
 std::array<V3,9> sh9{};                      // SH9 radiance of the displayed sky (linear, sky display units)
 V3 trilightSky{},trilightEquator{},trilightGround{};   // mapped trilight (gamma RGB, same scale as ambient)
 float fogShaping=1;                          // exponent for modern shaders: f' = pow(f, fogShaping) with f in [0,1] between server start/end
};
GaiaFrame evaluate(const env::EnvironmentFrame& frame,const SkyLights& lights,const GaiaSettings& settings={});
// Frame for env::SkyRenderer11::draw after GaiaSky11::draw: patched lighting + clear colour, sun planet removed (unless
// keepDarkfallSun), stardome / hemisphere per settings. Planet transforms and the cloud history are untouched.
env::EnvironmentFrame skyFrame(const env::EnvironmentFrame& frame,const GaiaFrame& gaia,const GaiaSettings& settings={});
// Patched lighting/clear/fog only (for terrain/props: bind frame.lighting of this copy). Sky draws untouched.
env::EnvironmentFrame litFrame(const env::EnvironmentFrame& frame,const GaiaFrame& gaia);

V3 irradianceSH(const std::array<V3,9>& sh,const V3& normal);   // cosine-convolved, divided by pi (diffuse colour for albedo 1)
float luminance(const V3& c);

struct GaiaAssets {std::filesystem::path root=df64path::port()/L"assets_enhanced\\gaia_sky";};

class GaiaSky11 {
public:
 explicit GaiaSky11(dx11::Device& device,GaiaAssets assets={});
 ~GaiaSky11();
 // Full-screen sky at the far plane (no depth test/write). Call after the clear and before env::SkyRenderer11::draw(skyFrame(...)).
 // hdrOutput=false: gamma display colour like the classic scene; true: linear radiance for an HDR target (mod_image).
 void draw(ID3D11DeviceContext* context,const Mat& viewProjection,const V3& eye,const GaiaFrame& gaia,uint32_t width,uint32_t height,bool hdrOutput=false);
 ID3D11ShaderResourceView* cube(SkyImage image)const;   // linear radiance cubemap (unrotated; rotate with SkyLayer.rotation)
 const std::array<V3,9>& computedSh(SkyImage image)const;   // SH9 of the loaded DDS (32px mip), native image units
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
