#pragma once
// ENHANCED (modern) water for the DX11 path - a visual modernization behind a switch, NOT original parity.
// Classic mode keeps the original water effects (water_coast/water_mud through out/fixed_function packs; the other
// water effects stay unrouted exactly as in the playable x64 client). Enhanced mode draws every water effect
// (coast, mud, river, waterfall, lake, plain, waterwaves_static, waverwaves surf, moat, swamp) with one family of
// SM5 shaders: layered scrolling wave normals (Gaia), Schlick fresnel, sky-cube + screen-space reflection, refraction
// with depth-based absorption (Gaia depth colour ramps), shore foam from the depth difference, caustics on shallow
// beds (Gaia 16-frame sequence), river flow along the mesh V direction (same axis the original Water_river.teq
// scrolls), waterfall streaks (GeNa river foam) and soft mist billboards at the waterfall base.
//
// GAMEPLAY SAFETY: water height, collision, swim and boat queries come from level/server data (world_collision,
// swim controllers) and are never read or written here. The only geometric change is a small visual Gerstner
// displacement in the vertex shader, bounded by WaterAmplitude (6 cm vertical, 4 cm horizontal), applied only to
// near-horizontal surfaces (|normal.y| > 0.7) and never to waterfalls or surf strips. Original water_coast/water_mud
// have no vertex displacement at all; the original waverwaves/waterwaves_static already slide vertices ~decimetres.
//
// Integration hook (scene depth): draw opaque terrain/props into SceneTargets11::depthView() (any colour target),
// call SceneTargets11::resolve(context, colourRTV) after the last opaque draw, then WaterRenderer11::begin/draw/end.
// The water pass binds the scene colour/depth COPIES as SRVs, so the live depth buffer stays writable.
#include "device.hpp"
#include "original_geometry.hpp"
#include "render_data.hpp"
#include <array>
#include <filesystem>
#include <map>
#include <memory>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64::mod {
using Mat=std::array<float,16>;using V3=std::array<float,3>;using V4=std::array<float,4>;
template<class T> using ComPtr=dx11::ComPtr<T>;

enum class VisualMode {Classic,Enhanced};
// Config value ("enhanced"/"classic", "1"/"0", "on"/"off"); anything unrecognized falls back to Classic.
VisualMode visualModeFromConfig(const std::string& value);
const char* visualModeName(VisualMode mode);

enum class WaterKind {None,Coast,Mud,River,Waterfall,Lake,Plain,WavesStatic,Surf,Moat,Swamp};
WaterKind waterKindForEffect(const std::string& effectFile);   // normalized or not, e.g. "Water_river.teq"
const char* waterKindName(WaterKind kind);

// Visual wave amplitude limits in metres (documented contract; tests check the shader constants against these).
struct WaterAmplitude {static constexpr float verticalMax=0.06f,horizontalMax=0.04f;};
struct GerstnerWave {float amplitude,wavelength,steepness,directionDegrees,speedScale;};
const std::vector<GerstnerWave>& gerstnerWaves();       // the waves the vertex shader sums (same table)
V3 gerstnerDisplacement(float x,float z,float time);    // CPU mirror of the vertex shader displacement
float gerstnerVerticalBound();float gerstnerHorizontalBound();

Mat multiply(const Mat& a,const Mat& b);
Mat inverse(const Mat& m);                               // general 4x4 inverse (throws if singular)

struct EnhancedAssets {std::filesystem::path root=df64path::port()/L"assets_enhanced";};
struct DdsTexture {ComPtr<ID3D11ShaderResourceView> view;uint32_t width=0,height=0,mips=0,arraySize=1;DXGI_FORMAT format=DXGI_FORMAT_UNKNOWN;};
// DX10-header DDS (BC1/BC3/BC4/BC5/RGBA8, 2D or 2D array) as written by assets_enhanced/tools/convert_assets.py.
DdsTexture loadDds(dx11::Device& device,const std::filesystem::path& file);
// The original fresnel_water_linear*.bmp (256x1, 8-bit palettized - "unsupported bitmap encoding" for the x64
// loaders). Decoded read-only for comparison; the enhanced path uses analytic Schlick fresnel instead.
std::vector<float> decodePalettizedBmpRow(const std::vector<uint8_t>& bytes);

// Scene-depth hook: depth target the opaque pass renders into, plus colour/depth snapshots for the water pass.
class SceneTargets11 {
public:
 SceneTargets11(dx11::Device& device,uint32_t width,uint32_t height);
 ID3D11DepthStencilView* depthView()const{return dsv_.Get();}
 void resolve(ID3D11DeviceContext* context,ID3D11RenderTargetView* colour);   // copy colour + depth after opaque
 // Client integration (INTEGRATION_SLICE4_5.md): snapshot the CALLER's colour target (any format, same size; the copy is
 // re-created in that format) and the caller's depth-stencil (D24S8 family), so the live frame keeps its own targets.
 void resolveFrom(ID3D11DeviceContext* context,ID3D11RenderTargetView* colour,ID3D11DepthStencilView* depth);
 ID3D11ShaderResourceView* colour()const{return colourSrv_.Get();}
 ID3D11ShaderResourceView* depth()const{return depthSrv_.Get();}
 uint32_t width()const{return width_;}uint32_t height()const{return height_;}
private:
 uint32_t width_=0,height_=0;
 ComPtr<ID3D11Texture2D> depth_,depthCopy_,colourCopy_;DXGI_FORMAT colourFormat_=DXGI_FORMAT_B8G8R8A8_UNORM;ComPtr<ID3D11DepthStencilView> dsv_;ComPtr<ID3D11ShaderResourceView> depthSrv_,colourSrv_;
};

struct WaterFrame {
 Mat view{},viewProjection{};  // row-vector; viewProjection must be the SAME matrix the opaque pass used (incl. legacySampleGrid)
 V3 eye{};float time=0;
 V3 sunDirection{0,1,0};       // towards the dominant light (sun by day, brightest moon by night)
 V3 sunColor{1,1,1};float sunIntensity=1;   // REEnvPlanetaryLightColor1.rgb, .w
 V3 ambient{.3f,.3f,.3f};      // REEnvAtmosphereAmbient
 V3 fogColor{0,0,0};V4 fogParams{0,1,0,1};bool fog=false;   // original linear fog (REEnvStandardFog*), fog object state
 V3 skyZenith{.25f,.45f,.8f},skyHorizon{.7f,.8f,.9f};       // reflection fallback when no cube
 ID3D11ShaderResourceView* skyCube=nullptr;                  // mod_sky reflection cube (linear radiance, tonemapped)
 const SceneTargets11* scene=nullptr;                        // required for the enhanced pass
 V3 windDirection{1,0,0};float windSpeed=0;
};

class WaterRenderer11 {
public:
 explicit WaterRenderer11(dx11::Device& device,EnhancedAssets assets={});
 ~WaterRenderer11();
 struct Item {
  WaterKind kind=WaterKind::None;
  const render::MeshData* mesh=nullptr;         // CPU mesh (layout + mist bounds), same object for the same buffers
  const dx11::OriginalMesh* buffers=nullptr;    // uploaded vertex/index buffers (uploadOriginalMeshBuffers)
  uint32_t firstIndex=0,indexCount=0;
  Mat world{};
  ID3D11ShaderResourceView* originalLayer=nullptr;  // optional authored texture (e.g. Waterfall_B_001) tinted in
 };
 void begin(ID3D11DeviceContext* context,const WaterFrame& frame);
 void draw(ID3D11DeviceContext* context,const Item& item);           // opaque surfaces first, then blended (surf/waterfall)
 void drawMist(ID3D11DeviceContext* context,const Item& waterfall);  // soft billboards at the base of a waterfall subset
 void end(ID3D11DeviceContext* context);
 struct Stats {size_t draws=0,mist=0;std::map<std::string,size_t> byKind;};
 const Stats& stats()const;void resetStats();
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
