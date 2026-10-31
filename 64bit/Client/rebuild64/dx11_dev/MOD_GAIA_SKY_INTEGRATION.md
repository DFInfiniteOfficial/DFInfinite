# mod_gaia_sky - Gaia sky + lighting for the DX11 renderer (integration note)

Status: module + hidden fixture built and run (dx11_dev/out_mod_gaia_sky). Switch default OFF. NOT part of DF64_ENHANCED
until the owner approves. Nothing in world_*, env_*, native/ or other mod_* files was changed.

## Files
- `src/mod_gaia_sky.hpp/.cpp` - API + renderer (namespace `df64::mod::gaia`), library `dfdx11_mod_gaia_sky`
  (links `dfdx11_mod` for `mod::SkyLights`/`collectSkyLights`, `dfdx11_env`, `dfdx11`).
- `src/mod_gaia_sky_profiles.inc` - GENERATED Gaia profile values + per-sky metadata (do not edit; rerun the tool).
- `src/mod_gaia_sky_tests.cpp` - hidden fixture `dfdx11_mod_gaia_sky_tests` (`--quick`, `--probe`).
- `mod_gaia_sky_tool.py` - import/convert tool (`python -I mod_gaia_sky_tool.py`), reads the Unity project read-only.
- Assets: `rebuild64/assets_enhanced/gaia_sky/` (MANIFEST.json with source path, package, licence, sha256).

## Data used (owner's Gaia Pro copy, Character Controller22, Asset Store EULA, in-game use only)
- `Gaia/Lighting/Gaia Lighting System Profile.asset`: states Morning / Day / Evening / Night - sun colour, intensity,
  pitch, kelvin, skybox tint/exposure, sun size/convergence, trilight ambient (sky/equator/ground), fog mode/colour/
  density/start/end, skybox fog gradient, post-process exposure.
- Builtin PP profiles `Gaia Default {Morning,Day,Evening,Night} Post Processing.asset`: colour grading (temperature,
  tint, saturation, contrast, lift/gamma/gain, tonemapper), bloom, vignette -> exposed as `GaiaFrame::grading` hints only.
- HDRIs: `GaiaSampleDay.hdr` (Day), `GaiaSampleMorningAndEvening.hdr` (the profiles' Morning/Evening sky, imported as an
  option), `PW_Sky_Evening_Clear.hdr` (used for Morning/Evening: a real low-sun sky, judged far better at Darkfall's
  sunrise/sunset than the profile's cloud sky which has no sun glow), `GaiaSampleNight.hdr` (Night).
  Converted to R9G9B9E5 cubemaps with mips (1024/face; night 512), baked sun/moon core inpainted (glow kept).
- No Gaia/Unity shader code: HDRI skybox rotation, sky->fog horizon gradient, analytic sun disk/halo, SH9 irradiance are
  re-implemented standard techniques.

## Assets to ship (client data, `assets_enhanced/gaia_sky/`)
`sky_day.dds` (33.5 MB), `sky_evening_clear.dds` (33.5 MB), `sky_night.dds` (8.4 MB) are required with the default
settings; `sky_morning_evening.dds` (33.5 MB) is needed because GaiaSky11 loads all four (drop it + its table row if size
matters). Do NOT ship `source/` (Unity originals: EULA forbids redistributing source files) or `preview/`.

## Switch
`mod::gaia::gaiaSkyEnabledFromProcess(xmlValue)`: env `DF64_GAIA_SKY=0|1` (also on/off/true/false) wins, else XML
`<GaiaSky>0|1</GaiaSky>`; anything else / missing = OFF. Keep it out of the DF64_ENHANCED bundle until approved.

## Per-frame use in world_renderer_dx11 (when ON)
```cpp
#include "mod_gaia_sky.hpp"
// once: mod::gaia::GaiaSky11 gaiaSky(device);   (throws if assets_enhanced/gaia_sky is missing -> fall back to classic)
env::EnvironmentFrame frame = builder.build(state, totalTime, frameTime, camera);           // unchanged
const auto lights = mod::collectSkyLights(state.requests().registry());                    // read-only
const auto gaia   = mod::gaia::evaluate(frame, lights, settings);                           // CPU only, cheap
const auto skyF   = mod::gaia::skyFrame(frame, gaia, settings);   // patched lighting/clear, sun planet removed, moons by night only
const auto litF   = mod::gaia::litFrame(frame, gaia);              // patched lighting/clear for terrain/props/actors
clear(env::SkyRenderer11::clearColor(skyF), depth 1);
gaiaSky.draw(ctx, viewProjection /*same legacySampleGrid VP as the world*/, eye, gaia, width, height, hdrOutput);
skyRenderer.draw(ctx, skyF);          // original stardome + moons + cloud layer on top (replaces sky.draw(frame))
// every world draw: SkyRenderer11::bindEnvironment(program, litF.lighting); fixed fog colour from litF.lighting.packedFogColor;
// PassState inherited state from SkyRenderer11::inherited(litF) (fog enable/start/end identical to frame).
```
- Replaces the classic sky clear + `SkyRenderer11::draw(frame)`, and the enhanced `mod::EnhancedSky11` when Gaia is on
  (do not run both; if both switches are on, Gaia wins).
- `hdrOutput=true` writes linear radiance (for the mod_image HDR target); false writes gamma colour like the classic scene.
- Cloud history: always pass the SAME builder frame; skyFrame/litFrame are copies, the builder's state is untouched.
- Optional consumers (read-only, later): `gaia.sh9` + `mod::gaia::irradianceSH(sh, normal)` (image-based diffuse
  ambient, display units), `gaia.trilightSky/Equator/Ground`, `gaiaSky.cube(SkyImage)` + `gaia.layers[i]`
  (image, weight, rotation about Y, exposure, tint) for specular IBL / water reflections, `gaia.grading` for mod_image,
  `gaia.fogShaping` (exponent for modern shaders' fog factor, start/end unchanged).

## Time of day
`timeOfDayWeights(sunDir, hasSun, classicPlanetaryLightLuminance)`. Probe (`--probe`, default environment data): Darkfall's
sun orbits in the X/Y plane, rising at +X (t=6750 el +2), noon overhead, setting at -X (t=4500 el 0); a day is ~9100 s
TotalTime. The lighting TIMELINE (game clock) is not in step with the orbit: it turns night-blue at t~2100 while the sun is
still at 50 degrees. Weights therefore use the darker signal: Night = max(sun-based, light-based), Day needs a high sun AND
daylight-bright light, the remainder is twilight (Morning if the sun is on +X, else Evening). At most two adjacent states
blend; all ramps are smoothsteps (continuity checked in the fixture). Fixture presets: dawn 6900, day 8400, dusk 4200,
night 5400.

## Lighting mapping and PvP / darkness bounds (GaiaLimits, checked every fixture frame)
- Written: `planetaryColor` (+ `planetaryLightColor[0]`, `planetaryLightColorAveraged`), `ambient`, `fogColor`,
  `packedFogColor`, `fogRender.packedColor`, clear colour. Gaia chroma at the classic luminance reshaped by Gaia's curve.
- Never written: light directions, `fogParams`, `fogRender.enable/start/end/density/mode`, wind, clouds, cloud cover.
  Fog visibility is entirely the server's.
- Luminance vs classic: sun [0.92, 1.30], ambient [0.92, 1.30], fog colour [0.92, 1.25]. Night is at most 8% darker
  than classic in any bound value (fixture also checks mean frame luminance at night >= 0.85 x classic; measured above
  classic, +9..10%). The sky's horizon is the (bounded) fog colour, so distant silhouettes meet the same colour as classic.
- `fogShaping` in [0.85, 1.20] only for shaders that opt in; original shaders keep the linear server fog.

## Fixture
`out_mod_gaia_sky/Release/dfdx11_mod_gaia_sky_tests.exe` -> `dx11_dev/reports/mod_gaia_sky/` : per view
(ground_wide, ground_forest, ground_water_coast, toward_sun) x (dawn, day, dusk, night): `*_classic.png`, `*_gaia.png`,
`*_side_by_side.png`; `time_of_day_strip.png` (24 frames t=3600..8200); `mod_gaia_sky_tests.json` (weights, classic vs
Gaia colours, ratios, mean luma, SH9 DDS-vs-tool check, sky GPU ms).
