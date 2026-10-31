#pragma once
// Enhanced visuals: cascaded sun shadow maps for the DX11 path (owner direction 2026-10-25: modern visuals behind a
// switch, enhanced on / classic off, gameplay untouched). Classic = the original packs with no shadow work at all.
//
// Programs come from compile_mod_shadow_effects.py:
//   out_mod_shadow/packs/receive/<effect>  original material + shadow lookup (sun term split lit/unlit in the original VS)
//   out_mod_shadow/packs/cast/<effect>     technique 0 opaque caster (original VS position, null PS),
//                                          technique 1 cutout caster (original VS + original PS alpha test)
// Seam for the world renderer (per frame, enhanced only):
//   auto cascades = shadow::cascades(view, sunDirection, settings, profile, reach);
//   for each cascade: maps.beginCascade(ctx, i); for each draw with shadow::intersects(cascades[i], worldBox):
//       bind cast pack program with REPViewProjectionMatrix = cascades[i].viewProjection (REPViewMatrix/
//       REPProjectionMatrix = cascades[i].view/projection), maps.bindCaster(ctx, program, cutout, materialState); draw.
//   maps.endShadowPass(ctx); restore the scene target; for each receiver program maps.bindReceiver(...); draw as classic.
// The PvP rule: shadows are rendered from the same scene the player already sees (no extra information), they never
// darken below the original ambient term, and strength/distance/quality are user settings.
#include "device.hpp"
#include "effect_state.hpp"
#include <array>
#include <string>
#include <vector>
namespace df64::dx11 {class OriginalProgram;}
namespace df64::dx11::shadow {
using Mat=std::array<float,16>;
using Vec3=std::array<float,3>;
enum class Quality {Low,Medium,High,Ultra};
struct Profile {uint32_t cascades=4,resolution=2048,pcfRadius=1;float distance=160;};
Profile profile(Quality quality);
const char* name(Quality quality);
struct Settings {
 bool enhanced=true;          // false: classic packs, no shadow pass, no shadow resources bound
 Quality quality=Quality::High;
 float strength=1;            // share of the sun term removed in full shadow (1 = correct; never below ambient)
 float distance=0;            // shadow distance override in metres (0 = quality default)
 float splitLambda=.8f;       // practical split scheme: 0 uniform .. 1 logarithmic
 float normalOffset=1.5f;     // receiver normal offset in shadow texels (scaled up at grazing sun)
 float depthBias=1.0f;        // receiver constant depth bias in shadow texels (world size of a texel)
 float slopeBias=2.0f;        // caster rasterizer slope-scaled bias
 float blendBand=.12f;        // cascade cross-fade band (fraction of the cascade depth)
 bool stable=true;            // rotation-invariant bounding spheres + texel-snapped centres (no shimmer)
 uint32_t debug=0;            // 0 off, 1 visibility, 2 cascade colours
};
// A perspective camera in the row-vector D3D convention GameWorld binds.
struct View {Vec3 eye{},forward{};float fov=.785398f,aspect=1,nearPlane=1;};
struct Cascade {Mat view{},projection{},viewProjection{};float splitNear=0,splitFar=0,radius=0,texelWorld=0,depthRange=0;Vec3 center{},axisX{},axisY{},axisZ{};};
// casterReach: metres beyond each cascade sphere toward the sun that still cast (pancaked by depth clamping).
std::vector<Cascade> cascades(const View& view,const Vec3& lightDirection,const Settings& settings,const Profile& profile,float casterReach=80);
// Conservative: true unless the world box lies entirely outside the cascade's light-space slab.
bool intersects(const Cascade& cascade,const std::array<float,6>& worldBox);
Mat multiply(const Mat& a,const Mat& b);
Mat inverse(const Mat& m);
class ShadowMaps {
 ComPtr<ID3D11Texture2D> texture_,copy_;
 std::vector<ComPtr<ID3D11DepthStencilView>> slices_;
 ComPtr<ID3D11ShaderResourceView> view_;
 ComPtr<ID3D11SamplerState> compare_;
 ComPtr<ID3D11RasterizerState> raster_;
 ComPtr<ID3D11DepthStencilState> depth_;
 ComPtr<ID3D11BlendState> noColor_;
 Profile profile_;
public:
 ShadowMaps(Device& device,const Profile& profile,const Settings& settings);
 const Profile& profile()const{return profile_;}
 ID3D11ShaderResourceView* view()const{return view_.Get();}
 ID3D11Texture2D* texture()const{return texture_.Get();}
 // Unbinds pixel resources (the array is about to be written), binds slice `index` depth-only, clears it.
 void beginCascade(ID3D11DeviceContext* context,uint32_t index);
 // Binds caster state + program. Opaque casters run no pixel shader; cutout casters keep the material's alpha test.
 void bindCaster(ID3D11DeviceContext* context,OriginalProgram& program,bool cutout,const render::EffectState& material);
 // Unbinds the depth target and copies the cascades into the sampled array (once per frame).
 void endShadowPass(ID3D11DeviceContext* context);
 // Receiver uniforms/resources. boundViewProjection = the exact matrix the vertex shader used (incl. legacy grid).
 void bindReceiver(OriginalProgram& program,const std::vector<Cascade>& cascades,const View& view,const Mat& boundViewProjection,const Vec3& lightDirection,const Settings& settings,bool enabled=true)const;
};
}
