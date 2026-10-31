#pragma once
// MODERN OCEAN water for the DX11 path (2026-10-28, reports/MODERN_OCEAN_2026-10-28.md): drawn only when the server runs
// `ocean = modern` (native/middleware/ocean_state.hpp). A camera-centred concentric LOD grid at the sea level is displaced in
// the vertex shader by the shared DF Ocean Wave Set v1 (ocean_wave.hpp: the SAME 16 Gerstner components and the SAME per-frame
// phases the physics uses, so what is drawn is what ships float on and arrows hit), shaded with an analytic per-pixel normal
// (the formula's derivatives) + detail wave normal maps, Schlick fresnel, sky-cube reflection (or the frame's sky / fog
// colours), sun specular, refraction of the opaque scene with depth absorption and the ocean depth ramp, whitecap foam where the
// displacement folds (Jacobian) plus shore foam from the scene depth, the game's linear fog, an underside look when the eye is
// below the surface, and a full-screen underwater fog pass. Own code throughout (no Crest / Gaia / Unity shader code; the
// Gerstner technique is textbook); the wave normal / foam / ramp textures are the owner's Gaia assets of assets_enhanced/water
// (in-game use only, as mod_water).
// GAMEPLAY: the renderer never writes anything the physics reads; it only draws the same surface the physics computes.
#include "mod_water.hpp"
#include "ocean_wave.hpp"
namespace df64::mod {
struct OceanFrame {
 WaterFrame water;                      // camera, time, sun, fog, sky, scene targets, wind (as drawEnhancedWater fills it)
 const ocean::WaveSet* waves=nullptr;   // the active wave set (ocean_state.hpp waves())
 double waveTime=0;                     // ocean_state.hpp waveTimeNow()
 float seaLevel=ocean::kSeaLevel;
 float storm=0;                         // 0..1 (foam / roughness only; never the shape)
};
class OceanRenderer11 {
public:
 explicit OceanRenderer11(dx11::Device& device,EnhancedAssets assets={});
 ~OceanRenderer11();
 // Draws the surface (opaque, depth write) with the caller's targets bound; `frame.water.scene` must hold the opaque snapshot.
 void draw(ID3D11DeviceContext* context,const OceanFrame& frame);
 // After a second scene snapshot that includes the surface: a full-screen fog when the eye is under the wave surface.
 void drawUnderwater(ID3D11DeviceContext* context,const OceanFrame& frame,float eyeDepth);
 // Eye below the wave surface? (the formula at the eye column; false when not over the sea)
 static bool eyeUnder(const OceanFrame& frame,float flatSeaUnderEye,float& depth);
 struct Stats {size_t draws=0,vertices=0,underwater=0;};
 const Stats& stats()const;
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
