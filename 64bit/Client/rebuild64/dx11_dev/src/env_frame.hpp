#pragma once
// API-neutral environment frame for the DX11 path (no Windows/D3D types). Built from the SAME native code the
// D3D9 runtime uses (read-only includes): EnvironmentState::beginFrame (scene_environment.hpp: 013c5550 collection,
// 013e5120 wind, 013a54f0 strongest-first planet slots zeroed each frame, 013cc190 fog render state) and the misc_dev
// cloud math (cloud_params.hpp: 013a4f50 one-frame-lagged REEnvCloudParams, 0136d1d0 layer selection, 013c5820 planet
// positions, 013c5ec0 hemisphere world). The sky ordering mirrors mw_world.cpp GameWorld::Impl::drawSky (100dca50):
// sky objects before planets (LogicalDistance descending, stable), planets (Intensity ascending, Visible only),
// sky objects after planets, then the hemisphere (cloud layer).
//
// Seam for world_scene (owned elsewhere): per frame
//   frame = builder.build(state,totalTime,frameTime,camera);         // replaces state.beginFrame()
//   clear colour+depth with frame.clearColor; sky.draw(context,frame);  // env_sky.hpp, before terrain
//   terrain/props: SkyRenderer11::bindEnvironment(program,frame.lighting) per draw, PassState from
//   SkyRenderer11::inherited(frame) as the inherited state, fixed fog colour = unpack(frame.lighting.packedFogColor).
#include "scene_environment.hpp"
#include "cloud_params.hpp"
#include <functional>
#include <string>
#include <vector>
namespace df64::env {
using Mat=std::array<float,16>;
struct EnvCamera {   // row-vector D3D convention, as GameWorld binds it
 std::array<float,3> eye{};
 Mat view{},projection{};
};
enum class SkyDrawKind {SkyObject,Planet};
struct SkyDraw {
 SkyDrawKind kind=SkyDrawKind::SkyObject;
 std::string xml;            // planets/*.xml (RenderInformation FileName/Normal, GlobalShader, Texture0)
 Mat world{};
 render::EnvGuid guid=0;
 float key=0;                // LogicalDistance (sky object) or Intensity (planet)
 bool afterPlanets=false;
};
struct CloudDraw {
 bool draw=false;            // a hemisphere was collected and its dome/shader exist (renderer decides the latter)
 Mat world{};
 render::EnvVec4 params{};   // REEnvCloudParams (013a4f50, previous collection's objects)
 float relative=0;           // REEnvRelativeCloudCover override (this frame's 0136d1d0 selection)
 int32_t slot0=-1,slot1=-1,current=-1;   // indices into `textures` (REPTexture0 / REPTexture1 / REPCurrentCloudTexture)
 std::vector<std::string> textures;      // hemisphere textures that actually load, original order (0129c460 skips failures)
 misc::PlanetSlots planets;              // cloud-effect planet slots (013a54f0 + 013c5820 positions)
 bool selected=false;                    // a selection ran this frame
};
struct EnvironmentFrame {
 render::EnvironmentLighting lighting;   // the snapshot every draw binds (LegacyEffect::environmentLighting rule)
 double totalTime=0,frameTime=0;
 std::array<float,4> timeParams{};       // REPTimeParams {t,dt,t,sin t}
 EnvCamera camera;Mat viewProjection{};
 std::array<float,3> cameraDirection{};  // REPCamDirection: third view column [I] (mw_world.cpp)
 uint32_t clearColor=0;                  // D3DCOLOR: packed fog colour with a fog object, else 0 (10075fd0)
 bool fogObject=false;                   // fog render state applied this frame (013cc190)
 std::vector<SkyDraw> sky;               // runtime draw order (before, planets, after)
 size_t skyBefore=0,planetDraws=0,skyAfter=0;
 CloudDraw clouds;
};
// Holds the per-frame cloud history the D3D9 CloudLayer keeps (params lag, previous relative cover, layer cache).
class EnvironmentFrameBuilder {
public:
 using TextureProbe=std::function<bool(const std::string&)>;   // true when the hemisphere texture loads
 explicit EnvironmentFrameBuilder(TextureProbe probe):probe_(std::move(probe)){}
 EnvironmentFrame build(render::EnvironmentState& state,double totalTime,double frameTime,const EnvCamera& camera);
private:
 TextureProbe probe_;
 misc::HemisphereLayers layers_;misc::CloudParamsState params_;float previousRelative_=0;
 render::EnvGuid layerOwner_=0,textureOwner_=0;bool texturesKnown_=false;
 std::vector<std::string> names_,loaded_;
};
Mat multiply(const Mat& a,const Mat& b);
}
