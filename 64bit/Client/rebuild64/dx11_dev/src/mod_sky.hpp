#pragma once
// ENHANCED sky for the DX11 path (visual switch, see mod_water.hpp VisualMode). Analytic single-scattering
// atmosphere (Rayleigh + Mie, Kasten-Young air mass, sun and brightest-moon light) driven by the real environment
// registry planets (same transforms as mw_world drawSky), Gaia star/nebula layers at night rotating with the sun's
// orbit, and the horizon blended to a fog colour derived from the same atmosphere so terrain fog meets the sky.
// It REPLACES only the clear colour and the stardome sky objects: sun/moon planet meshes and the original cloud layer
// (with its REEnvCloudParams history, EnvironmentFrameBuilder) are still drawn by env::SkyRenderer11 on top, using
// cloudsAndPlanetsOnly(frame).
// Fog: only the fog COLOUR is replaced (fogColourFor); fog start/end/density (visibility) stay server-driven.
#include "mod_water.hpp"
#include "env_frame.hpp"
namespace df64::mod {
struct SkyLights {
 V3 sun{0,1,0};float sunIntensity=0;bool hasSun=false;
 V3 moon{0,1,0};float moonIntensity=0;V3 moonColor{.6f,.7f,1.f};
 float starRotation=0;   // radians, from the sun's orbit angle
 V3 tint{1,1,1};         // art direction: set to the SERVER fog colour (REEnvStandardFogColor); hue-only tint of the sky
};
// Directions TOWARD the planets from the registry (PlanetObject localRotation * distance * planetRotation).
SkyLights collectSkyLights(const render::EnvironmentRegistry& registry);
// Copy of the frame without SkyObject draws (stardome); planets + hemisphere untouched (cloud history preserved).
env::EnvironmentFrame cloudsAndPlanetsOnly(const env::EnvironmentFrame& frame);
// CPU mirror of the shader radiance (tonemapped, gamma) - used for the derived fog colour and tests.
V3 skyColourCpu(const V3& direction,const SkyLights& lights);
// Fog colour (gamma RGB 0..1): horizon sky averaged over 8 azimuths, blended 30/70 with the server fog colour.
V3 fogColourFor(const SkyLights& lights,const V3& serverFogColour);

class EnhancedSky11 {
public:
 explicit EnhancedSky11(dx11::Device& device,EnhancedAssets assets={});
 ~EnhancedSky11();
 // Full-screen sky at the far plane (no depth test/write). Call after clear, before env::SkyRenderer11::draw(cloudsAndPlanetsOnly).
 void draw(ID3D11DeviceContext* context,const Mat& viewProjection,const V3& eye,const SkyLights& lights,const V3& fogColour,float time,uint32_t width,uint32_t height);
 // 64x64 reflection cube (mipped) of the same sky (no stars) for mod_water; restores no state (caller rebinds targets).
 ID3D11ShaderResourceView* updateCube(ID3D11DeviceContext* context,const SkyLights& lights,const V3& fogColour,float time);
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
