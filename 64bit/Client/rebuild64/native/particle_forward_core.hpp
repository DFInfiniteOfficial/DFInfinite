// API-neutral half of the coordinated particle forward pass (particle_forward.cpp, 013c0220 -> 013c1af0/013c1c80):
// emitter order, per-frame render-box weather simulation (legacy_weather_*), the original effect constants of the
// quad / explosion ramps, the launch mesh and quad index patterns. The D3D9 ForwardRenderer and the DX11 renderer
// (world_renderer_dx11.cpp + dx11_dev fx_particle11 / fx_weather11) both drive THIS code, so the CPU work and every
// constant value are the same on both APIs. No D3D/DXGI type appears here.
#pragma once
#include "particle_system.hpp"
#include "scene_environment.hpp"
#include "legacy_weather_geometry.hpp"
#include "legacy_weather_state.hpp"
#include <functional>
#include <map>
#include <optional>
#include <string>
#include <vector>
namespace df64::particles {
// Host callbacks of the forward pass (ForwardRenderer::Host is this type).
struct ForwardHost {
 RandomRange random;
 Collision collision;
 // Raw CRT15 draws are distinct from the two-draw range helper.
 std::function<uint32_t()> random15;
 std::function<std::optional<float>(const V3&,const V3&,float)> weatherCollision;
 // Optional validation for the forward base pass, not an HDR target switch.
 std::function<bool(bool,float)> selectPass;
 std::function<bool(uint64_t)> visible;
 bool allowApproximateBoxPreview=false; // compatibility only; MAIN always uses recovered weather.
 size_t textureLimit=128; // bounded LRU residency; not a lifetime limit on distinct effects.
};
namespace forward {
constexpr size_t maxQuads=16383;   // 16-bit index batches (launch mesh size, weather batch size)
// Named effect constants in the original D3DX call order. Setters ignore names the effect does not declare.
struct ConstantSink {
 virtual ~ConstantSink()=default;
 virtual void scalar(const char* name,float value)=0;
 virtual void vector(const char* name,const float* values,size_t count)=0;
 virtual void integer(const char* name,int value)=0;
};
void rampConstants(ConstantSink&,const Ramp&);
void quadConstants(ConstantSink&,const Quad&);          // ramp, then the quad-only constants (no texture)
void explosionConstants(ConstantSink&,const Explosion&); // ramp, then ParticlePosition/StartTime/DepthModifier
Mat transpose(const Mat& view);                           // REPViewMatrixTranspose
std::array<float,4> timeParams(float total,float delta,float accurate);   // REPTimeParams {t,dt,accurate,sin t}
// Quad index pattern: particles {0,1,2,0,2,3}, render boxes (box=true) {0,1,2,2,1,3}.
std::vector<uint16_t> indices(size_t count,bool box=false);
// Base-pass validation (host selectPass, else a finite motion multiplier). Throws as the D3D9 renderer did.
void validatePass(const ForwardHost&,bool hdr,float motion);
// Per-emitter render-box simulations (keyed by emitter GUID) and the counters the D3D9 renderer reports.
class Weather {
public:
 struct Counters {uint64_t updates=0,mainQuads=0,impactQuads=0;};
 // Drop simulations whose emitter is gone or no longer a render box.
 void prune(const ParticleSystem&);
 // Rays update before visibility rejection, independently of the graphics API.
 void update(uint64_t guid,BoxState&,const render::EnvironmentLighting&,const ForwardHost&);
 // Main + impact quads of one box for this frame (view = row-major view matrix).
 legacy_weather::Geometry geometry(uint64_t guid,const BoxState&,const Mat& view,double accurateTime)const;
 void counted(size_t mainQuads,size_t impactQuads);
 void startingDirection(uint64_t guid,const V3&);
 size_t emitters()const{return sims_.size();}
 size_t rays()const;
 const Counters& counters()const{return counters_;}
private:
 std::map<uint64_t,legacy_weather::Simulation> sims_;Counters counters_;
};
struct LoopStats {size_t drawn=0,unsupported=0;std::map<std::string,size_t> reasons;};
// The forward emitter loop: refresh positions, prune weather, then per emitter (map order) the box update, the
// visibility test and the API draw. Exceptions count as unsupported with their reason (as before the split).
LoopStats run(ParticleSystem&,Weather&,const ForwardHost&,const render::EnvironmentLighting&,const std::function<void(uint64_t,Emitter&)>& draw);
}
}
