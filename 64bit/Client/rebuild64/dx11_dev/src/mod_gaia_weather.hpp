#pragma once
// GAIA WEATHER + DAY/NIGHT POLISH for the DX11 path (visual modernization behind DF64_GAIA_WEATHER / XML <GaiaWeather>,
// default OFF). Data from the owner's Gaia Pro (Procedural Worlds) copy, imported by dx11_dev/mod_gaia_weather_tool.py
// into assets_enhanced/gaia_weather (MANIFEST.json): the PW Sky rain/snow weather settings vs the clear time-of-day curves
// (sun / ambient / fog / skybox multipliers, fog colour, cloud thickness, particle alpha), the thunder settings and the
// textures (rain streak, snow flake, lightning atlas, tiling cloud-noise layers, rain map). No Gaia/Unity shader code is
// used: the storm sky is a re-implementation of standard techniques (cloud plane projected from the view ray, layered
// noise coverage threshold, overcast veil, lightning flash + atlas bolt sprite), all written here.
//
// SERVER-DRIVEN ONLY (PvP fairness). Nothing here simulates weather. Inputs, all already on the client:
//  * EnvironmentLighting (server area timeline, 1802 records): atmosphere CloudCover / CloudThickness (REEnvCloudCover /
//    REEnvCloudThickness), hemisphere RelativeCloudCover, wind direction / speed. TotalTime = the environment frame clock.
//  * the live 0x233 render-box emitters created by the JAR's iua (rain) / ead (snow) objects: their authored texture
//    names classify them, and the authored Java laws are inverted to recover the server amount:
//      rain  NumberOfRays      = lerp(100, 500, amount)   (iua.aye, izc.e)  -> amount = (rays - 100) / 400
//      snow  NumParticlesPerLine = lerp(2, 20, amount)    (ead.aye)         -> amount = (perLine - 2) / 18
//    acid rain (spell SFX se_wat_acid_rain, sfx_rain_drip_03.dds) is NOT weather and is ignored here.
//  * storm: the server has no storm flag; storm = smoothstep(0.6, 0.85, rain amount) (the JAR already gates rain on cover).
//  * the area records (ilt) carry CloudColor / AtmosphericLight / fog / planet light only - CloudCover / CloudThickness stay
//    at the JAR default 0.62 / 0.9, so only cover above 0.65 (GM / 1805 configs) adds overcast.
//  * lightning: only while storm > 0; strike times / bolt placement are a pure hash of TotalTime (no client RNG), so every
//    client on the same clock sees the same strikes.
// Visual intensity follows that state with smoothing (WeatherTracker, frame-rate independent exponentials).
//
// Bounds (checked by the fixture every frame): lighting written through weatherLighting() keeps every patched luminance
// in [GaiaLimits::floor, cap] x the CLASSIC value (same rule as mod_gaia_sky: at most 8% darker than classic); light
// directions, fog start/end/density/enable are never written; fog COLOUR only, bounded. The storm sky overlay never
// draws below the horizon and fades to nothing at the horizon, so the horizon stays the (bounded) fog colour. Wet surfaces
// only rescale the surface albedo of terrain/props (never actors), floor 0.82. DF64_FOG=0: nothing here adds fog/haze to
// the world; the sky overlay is sky only.
#include "mod_gaia_sky.hpp"   // TimeOfDayWeights, GaiaLimits, V3/V4/Mat/ComPtr, env::EnvironmentFrame
#include "../../native/df64_paths.hpp"
#include <array>
#include <filesystem>
#include <memory>
#include <string>
#include <vector>
namespace df64::mod::gaia_weather {


struct GaiaWeatherPresetRow {float sunMul,ambientMul,fogMul,exposureMul;V3 sunColor,ambientColor,fogColor;float cloudDensity,cloudThickness,domeMul,particleAlpha,bloom;};
struct GaiaWeatherPreset {const char* name;std::array<GaiaWeatherPresetRow,4> rows;};   // rows: Morning, Day, Evening, Night
struct GaiaThunderPreset {float waitSeconds,chance;V3 color;float intensity;};
#include "mod_gaia_weather_presets.inc"   // gaiaWeatherPresets() {rain, snow}, gaiaThunderPreset, gaiaWeatherFadeSeconds (generated)

// Switch: DF64_GAIA_WEATHER=0|1 (environment, wins) else XML <GaiaWeather>0|1</GaiaWeather>; default OFF.
// Independent of DF64_GAIA_SKY (works on classic lighting too) and not part of DF64_ENHANCED.
bool gaiaWeatherEnabled(const char* environmentValue,const std::string& xmlValue);
bool gaiaWeatherEnabledFromProcess(const std::string& xmlValue);

// ---------------------------------------------------------------------------------------------------- inputs
enum class BoxKind {Rain,Snow,AcidRain,Other};
// One live 0x233 render box (particles::BoxState::parameters). texture = MainTexture name as authored.
struct BoxObservation {std::string texture;int rays=0,perLine=1,usage=0;};
BoxKind classifyBox(const std::string& mainTexture);   // sfx_rain_drip_04 rain, sfx_snow_flake_01 snow, sfx_rain_drip_03 acid
float boxAmount(const BoxObservation& box);           // inverse Java law (above), clamped to [0,1]; 0 for acid/other
struct WeatherInputs {
 double totalTime=0;                      // environment frame TotalTime (server-synchronised clock)
 bool atmosphere=false;float cloudCover=0,cloudThickness=0,relativeCloudCover=0;
 bool rainBox=false,snowBox=false;float rain=0,snow=0;   // server amounts 0..1 recovered from the boxes
 V3 windDirection{1,0,0};float windSpeed=0;
};
WeatherInputs gatherInputs(const render::EnvironmentLighting& lighting,double totalTime,const std::vector<BoxObservation>& boxes);

// ---------------------------------------------------------------------------------------------------- state
struct WeatherState {
 float rain=0,snow=0;          // smoothed server amounts
 float overcast=0;             // smoothed cloud-cover factor 0..1 (server CloudCover x thickness, plus precipitation)
 float storm=0;                // derived storm factor 0..1 (no server flag)
 float wetness=0;              // surface wetness 0..1 (rises during rain, dries slowly afterwards)
 float precipitationFade=0;    // 0..1 alpha ramp of the drawn precipitation after a box appears
 double totalTime=0;
};
struct WeatherTiming {
 float overcastSeconds=10.f;   // time constant: gaiaWeatherFadeSeconds (30 s) / 3 -> 95% in Gaia's fade time
 float precipitationSeconds=8.f,stormSeconds=8.f;
 float wetSeconds=25.f,drySeconds=150.f;
 float particleFadeSeconds=3.f;
};
WeatherState targetState(const WeatherInputs&);   // the un-smoothed state the tracker approaches
class WeatherTracker {
public:
 explicit WeatherTracker(WeatherTiming timing={}):timing_(timing){}
 // dtSeconds: real frame time. The first call snaps to the target (no fade from an unknown past). rain / snow / overcast /
 // storm use two cascaded exponentials (eased start), wetness / precipitation fade a single one.
 const WeatherState& update(const WeatherInputs& inputs,double dtSeconds);
 const WeatherState& state()const{return state_;}
 void reset(){first_=true;state_={};}
private:
 WeatherTiming timing_;WeatherState state_,stage_;bool first_=true;bool rainBox_=false,snowBox_=false;
};

// ---------------------------------------------------------------------------------------------------- per-frame result
struct Lightning {float flash=0;bool bolt=false;V3 direction{0,1,0};int column=0;float boltAlpha=0,boltSize=0;double strikeTime=-1;};
// Deterministic strike schedule: slots of waitSeconds/2 (15 s), a strike in a slot with probability chance x storm
// (Gaia 0.5), at a hashed offset; double pulse ~0.6 s; bolt azimuth / atlas column / size hashed from the slot.
Lightning lightningAt(double totalTime,float storm);

struct WetSurface {float albedoScale=1,specularBoost=0,reflectionBoost=0,glossBoost=0,rippleStrength=0;};
enum class SurfaceClass {Terrain,Rock,Prop};

struct WeatherFrame {
 WeatherState state;gaia::TimeOfDayWeights tod;Lightning lightning;
 float rainWeight=0,snowWeight=0;           // weights of the Gaia rain/snow presets (overcast without precipitation uses rain at 0.6)
 // lighting targets (luminance multipliers vs the input lighting, Gaia presets blended by tod and weather weight)
 float sunMul=1,ambientMul=1,fogMul=1;V3 sunChroma{1,1,1},ambientChroma{1,1,1},fogChroma{1,1,1};float chromaAmount=0;
 // sky overlay
 float veil=0,cover=0,cloudOpacity=0,cloudDarkness=0;V3 cloudWind{0,0,0};
 float skyExposure=1;                        // Gaia preset skybox exposure multiplier (weather / clear), for the Gaia HDRI layers
 float moonAlpha=1;                          // twilight fade of the original moon meshes (MoonFade11)
 float precipitationAlpha=1;                 // multiplies the authored MainColor alpha of the rain/snow boxes
};
// tod: from mod_gaia_sky (gaia.tod) or gaia::timeOfDayWeights(lights.sun, lights.hasSun, classic sun luminance).
WeatherFrame evaluate(const WeatherState& state,const gaia::TimeOfDayWeights& tod,const WeatherInputs& inputs);
// Moon opacity: smoothstep of the Night weight (0.2..0.75) - replaces mod_gaia_sky's hard Night>=0.5 cut (the pop-in).
float moonAlpha(const gaia::TimeOfDayWeights& tod);

// Patched lighting for every world/actor draw: `lit` = the lighting you would bind otherwise (gaia litFrame lighting or
// the classic frame lighting), `classic` = the classic frame lighting (bounds reference). Sun / ambient / fog colour get
// the weather multipliers + chroma, then each luminance is clamped to [GaiaLimits::floor, cap] x classic (caps: sun /
// ambient 1.30, fog 1.25). Lightning adds a short ambient flash inside the same cap. Directions / fog params untouched.
render::EnvironmentLighting weatherLighting(const render::EnvironmentLighting& lit,const render::EnvironmentLighting& classic,const WeatherFrame& w);
uint32_t clearColor(const render::EnvironmentLighting& weatherLit,uint32_t frameClearColor);   // packed fog colour when the frame had one
// Wet response for world shaders that support it (mod_terrain / mod_materials / mod_props): albedo multiplier, extra
// specular / reflection / gloss, ripple strength (rain map). For the ORIGINAL terrain/prop shaders (no wet inputs),
// wetClassicLighting() is the classic-shader fallback: diffuse lighting x albedoScale on terrain / rock / prop draws only.
WetSurface wetSurface(const WeatherFrame& w,SurfaceClass surface);
render::EnvironmentLighting wetClassicLighting(const render::EnvironmentLighting& weatherLit,const WetSurface& wet);

// mod_gaia_sky frame for GaiaSky11::draw under weather: horizon fog colour = weatherLit fog colour (so sky and world fog
// still meet), HDRI layer exposure x skyExposure, analytic sun disk faded by the overcast veil. Lighting fields untouched.
gaia::GaiaFrame weatherGaiaFrame(const gaia::GaiaFrame& gaia,const WeatherFrame& w,const render::EnvironmentLighting& weatherLit);

// Sky frame helpers for the moon fade: `full` = gaia::skyFrame(frame, gaia, settings with moonsInDaylight=true)
// (or the classic frame). withoutMoons() drops the moon planet draws (keeps sun / stardome / hemisphere order).
env::EnvironmentFrame withoutMoons(const env::EnvironmentFrame& full);
size_t moonDraws(const env::EnvironmentFrame& frame);

// ---------------------------------------------------------------------------------------------------- GPU
struct WeatherAssets {std::filesystem::path root=df64path::port()/L"assets_enhanced\\gaia_weather";};
// Texture override for one 0x233 box drawn through fx_weather11 (dx11::Weather11::Inputs): replace mainTexture /
// impactTexture when non-null, use `diffuse` instead of the authored MainColor. Acid rain / unknown boxes: no override.
struct PrecipitationOverride {ID3D11ShaderResourceView* mainTexture=nullptr,*impactTexture=nullptr;std::array<float,4> diffuse{1,1,1,1};bool overridden=false;};

class GaiaWeather11 {
public:
 explicit GaiaWeather11(dx11::Device& device,WeatherAssets assets={});
 ~GaiaWeather11();
 PrecipitationOverride precipitation(const std::string& boxMainTexture,const std::array<float,4>& authoredDiffuse,const WeatherFrame& w)const;
 // Storm/overcast sky overlay (veil, Gaia cloud layers, lightning flash + bolt). Premultiplied alpha over the current
 // target, no depth. Call after the sky (GaiaSky11::draw + SkyRenderer11::draw [+ MoonFade11]) and before terrain.
 // weatherLit = weatherLighting(...) of this frame (its fog colour anchors the horizon). Skips itself when nothing to draw.
 void drawSky(ID3D11DeviceContext* context,const Mat& viewProjection,const V3& eye,const WeatherFrame& w,const render::EnvironmentLighting& weatherLit,
  uint32_t width,uint32_t height,bool hdrOutput=false);
 ID3D11ShaderResourceView* rainTexture()const;ID3D11ShaderResourceView* snowTexture()const;ID3D11ShaderResourceView* lightningTexture()const;
 ID3D11ShaderResourceView* cloudTexture()const;ID3D11ShaderResourceView* rainMapTexture()const;   // rain map: for wet world shaders
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};

// Moon fade (fixes the twilight pop-in without touching env_sky/mod_gaia_sky): draw the sky WITHOUT moons, capture(),
// draw the sky again WITH moons, composite(1 - moonAlpha) puts the moonless copy back over it -> moons at moonAlpha.
// Only needed while 0 < moonAlpha < 1 (else draw the right frame once). Non-MSAA targets only (returns false otherwise).
class MoonFade11 {
public:
 explicit MoonFade11(dx11::Device& device);
 ~MoonFade11();
 bool capture(ID3D11DeviceContext* context,ID3D11RenderTargetView* target);
 void composite(ID3D11DeviceContext* context,ID3D11RenderTargetView* target,float moonAlpha,uint32_t width,uint32_t height);
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
