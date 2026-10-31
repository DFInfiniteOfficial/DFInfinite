# mod_gaia_weather - Gaia weather + day/night polish for the DX11 renderer (integration note)

Status: module + hidden fixture built and run (dx11_dev/out_mod_gaia_weather, all checks pass). Switch default OFF, not part of DF64_ENHANCED.
Nothing in native/, world_*, env_*, fx_* or other mod_* files was changed (additive only).

## Files
- `src/mod_gaia_weather.hpp/.cpp` - API + GPU passes (namespace `df64::mod::gaia_weather`), library `dfdx11_mod_gaia_weather`
  (links `dfdx11_mod_gaia_sky` for `TimeOfDayWeights` / `GaiaLimits`).
- `src/mod_gaia_weather_presets.inc` - GENERATED Gaia weather multipliers / thunder / fade (rerun the tool, do not edit).
- `src/mod_gaia_weather_tests.cpp` - hidden fixture `dfdx11_mod_gaia_weather_tests` (`--quick`).
- `mod_gaia_weather_tool.py` - import tool (`python -I mod_gaia_weather_tool.py`), reads the Unity project read-only.
- Assets: `rebuild64/assets_enhanced/gaia_weather/` (MANIFEST.json: source path, package, licence, sha256).
  Ship `rain_streak.dds, snow_flake.dds, lightning.dds, storm_clouds.dds, rain_map.dds` (~8.5 MB). Never ship `source/`
  (EULA: no redistribution of source files) or `preview/`.

## Server-driven inputs (PvP rule: no client weather simulation)
What the client actually receives / runs today:
- **Area weather (1802 `ktc`, server `ebn` from `xml-files/zones/env_weather_settings.xml`)**: per-tile area timelines
  (10 areas). The XML files list CloudCover/Thickness (e.g. `rainy_01` 0.92/0.83) but the server's record builder `ilt`
  emits only Atmosphere CloudColor + AtmosphericLight, Fog colour/start/end and Planet LightColor. So on the wire the area
  weather is COLOUR ONLY; `EnvironmentLighting.cloudCover / cloudThickness` stay at the JAR default 0.62 / 0.9 for every
  player (verified in the fixture: 0.62 in clearday_01 and rainy_01). Only cover above 0.65 (GM / 1805 config) adds
  overcast here. **None of the 77 weather files contains a Rain or Snow object**: areas never make precipitation.
- **Rain / snow**: the JAR's `iua` (rain, GUID 211) / `ead` (snow, 212) objects create the 0x233 render box when enabled
  (GM env commands or timeline records with AllowedEffects rain/snow; rain additionally gated by CloudCover >= 0.5 and
  CloudThickness >= 0.7, snow >= 0.5 / >= 0.4). The amount is not sent to the renderer, but the box carries it through the
  authored laws, which `boxAmount()` inverts exactly: rain `NumberOfRays = lerp(100,500,a)` (live 0.35 -> 240 rays, as
  logged), snow `NumParticlesPerLine = lerp(2,20,a)`.
- **Acid rain** (`se_wat_acid_rain`, `sfx_rain_drip_03.dds`, 5 s spell SFX) is a spell effect: ignored (no sky/light change).
- **No storm flag exists**: storm = smoothstep(0.6, 0.85, rain amount) (the JAR already gates rain on CloudCover >= 0.5).
- **Time of day**: unchanged mod_gaia_sky weights from the registry sun + classic light (server timeline / TotalTime).

## Switch
`mod::gaia_weather::gaiaWeatherEnabledFromProcess(xmlValue)`: env `DF64_GAIA_WEATHER=0|1` (also on/off/true/false) wins,
else XML `<GaiaWeather>0|1</GaiaWeather>`; default OFF. Works with DF64_GAIA_SKY on or off.

## Per-frame use in world_renderer_dx11 (when ON)
```cpp
#include "mod_gaia_weather.hpp"
namespace gw = mod::gaia_weather;
// once: gw::GaiaWeather11 weather(device); gw::MoonFade11 moonFade(device); gw::WeatherTracker tracker;
//       (GaiaWeather11 throws if assets_enhanced/gaia_weather is missing -> leave the switch off for this session)

// 1. inputs: the env frame + every live 0x233 box of the particle system (Emitter.data holds particles::BoxState)
std::vector<gw::BoxObservation> boxes;   // for each box emitter: {box.parameters.texture, rays, perLine, usage}
const auto inputs = gw::gatherInputs(frame.lighting, frame.totalTime, boxes);
const auto& state = tracker.update(inputs, frame.frameTime /*real seconds*/);
const auto tod    = gaiaOn ? gaia.tod : mod::gaia::timeOfDayWeights(lights.sun, lights.hasSun, mod::gaia::luminance(classicSun));
const auto w      = gw::evaluate(state, tod, inputs);

// 2. lighting (replaces litF.lighting for EVERY world / actor draw; classic = frame.lighting)
render::EnvironmentLighting lit = gw::weatherLighting(gaiaOn ? litF.lighting : frame.lighting, frame.lighting, w);
//    clear colour: gw::clearColor(lit, frame.clearColor)

// 3. sky: the full sky frame must keep the moons (gaia settings.moonsInDaylight = true), the fade decides
auto full = gaiaOn ? mod::gaia::skyFrame(frame, gaia, settingsWithMoons) : frame;  full.lighting = lit;
if (w.moonAlpha <= 0.001f || gw::moonDraws(full) == 0) { [gaiaSky.draw]; skyRenderer.draw(ctx, gw::withoutMoons(full)); }
else if (w.moonAlpha >= 0.999f || !moonFade.capture(...)) { [gaiaSky.draw]; skyRenderer.draw(ctx, full); }
else { [gaiaSky.draw]; skyRenderer.draw(ctx, gw::withoutMoons(full)); moonFade.capture(ctx, rtv);
       [gaiaSky.draw]; skyRenderer.draw(ctx, full); moonFade.composite(ctx, rtv, w.moonAlpha, width, height); }
weather.drawSky(ctx, viewProjection /*same legacySampleGrid VP as the world*/, eye, w, lit, width, height, hdrOutput);
//    then terrain / props / actors as today (bound with `lit`; restore viewport + states after drawSky)

// 4. 0x233 boxes (world_renderer_dx11 drawBox): before weather11_->draw
//    auto o = weather.precipitation(b.texture, b.color, w);
//    if (o.overridden) { if (o.mainTexture) in.mainTexture = o.mainTexture; if (o.impactTexture) in.impactTexture = o.impactTexture; in.diffuse = o.diffuse; }
//    (fx_weather11 itself is unchanged: Weather11::Inputs already takes the SRVs + diffuse)

// 5. wet surfaces (terrain / rock / props only, never actors):
//    modern shaders: gw::wetSurface(w, SurfaceClass) -> albedoScale / specularBoost / reflectionBoost / glossBoost /
//    rippleStrength + weather.rainMapTexture();  original shaders: bind gw::wetClassicLighting(lit, wet) for that draw.
```
DF64_FOG=0: unchanged rule - the world fog stays off; this module adds no fog or haze to the world (sky overlay only).

## Day / night polish
- Moon pop-in (mod_gaia_sky drops the moon meshes while Night < 0.5, so they appear at once): `moonAlpha()` =
  smoothstep(0.2, 0.75, Night weight) and MoonFade11 cross-fades a moonless and a moonlit sky image (one CopyResource + one
  full-screen pass, only during twilight). mod_gaia_sky is untouched; pass `moonsInDaylight=true` and let this decide.
- Stars and moons disappear behind the storm cloud layer / overcast veil (drawn on top of the original sky).
- Dawn / dusk follow the server clock through mod_gaia_sky's continuous weights; weather presets are blended with the
  same weights (Gaia time windows Morning 0.27-0.33, Day 0.45-0.55, Evening 0.67-0.73, Night 0.95-1.05).

## Smoothing (WeatherTracker, frame-rate independent)
rain / snow / storm: two cascaded exponentials, total tau 8 s (eased start); overcast: tau 10 s (Gaia m_weatherFadeDuration
30 s = 95%); wetness: rise tau 25 s, dry tau 150 s; drawn precipitation alpha: tau 3 s after a box appears. First update
snaps (no fade from an unknown past). Lightning: slots of 15 s (Gaia ThunderWaitDuration 30 / 2), strike chance
0.5 x storm (Gaia m_thunderChance), double pulse ~0.6 s, all hashed from TotalTime (no RNG; ~112 strikes/hour at storm 1).

## Fixture (`out_mod_gaia_weather/Release/dfdx11_mod_gaia_weather_tests.exe`, ~6 min; `--quick` ~1 min)
Outputs `dx11_dev/reports/mod_gaia_weather/`: `{ground_wide,sky_view}_{day,dusk,night}_{clear,rain,storm,snow}_{classic,gaia,
side_by_side}.png`, `transition_clear_rain_clear.png` (10 s per frame: server 1802 clearday->rainy at 20 s, rain box
30..130 s, rainy->clearday at 140 s), `twilight_moon_strip.png` (top mod_gaia_sky hard cut, bottom MoonFade11),
`mod_gaia_weather_tests.json`, `run.log`. Server data: 1802 records of clearday_01 / rainy_01 through the real driver;
rain amount 0.4 / storm 1.0 / snow 0.6 boxes built with the iua/ead laws, shared legacy_weather simulation, fx_weather11.
Checks: switch, inverse box laws, acid rain ignored, tracker max step 0.003/frame at 60 fps, wetness rise/dry, lightning
deterministic + none without storm, 20k random lighting combos inside [0.92, 1.30] x classic with fog params / light
directions untouched, every rendered case inside the bounds, 1 s mean-luma steps of the transition <= 1.5 x classic + 1.5
(measured 2.2 vs classic 1.24: the weather darkening rides on top of the server's 20 s crossfade).
Fixture simplifications: rain collides with a plane 1.8 m under the camera (no world collision query here); the wet
response is shown only through wetClassicLighting (albedo darkening), as the original shaders have no specular input.

## Honest limits
- The light-rain day sky still shows the Gaia HDRI cumulus through the veil (soft, slightly pink): reads as showers under
  broken cloud, not full overcast. Storm reads as a dark grey cloud deck with structure and the bolt.
- Snow: the Gaia flake (64 px soft) at the authored 0.1-0.18 m quads is dimmer than the original 8x8 dot.
- mod_gaia_sky's Night weight counts dim server light: in the dark rainy_01 colours dusk is already 32% "night" (moon at
  13%). Its Night weight also rises from 0.2 to 0.75 within ~40 s of server time, so the moon fade lasts ~40 s.
- The lightning flash lifts the night sky (sky view mean luma 11 -> 18) for ~0.5 s; world ambient stays inside the 1.30 cap.
- Wet specular / reflection / ripples need a modern world shader to consume wetSurface() + rainMapTexture().
- TotalTime must be the same server-synchronised clock on every client for strikes to coincide (ENVIRONMENT_DESIGN.md
  open item 2); if it is a local clock, strikes differ per player (visual only: flash bounded, no fog/visibility change).
