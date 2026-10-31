#pragma once
// Remaining rejected actor/equipment materials on DX11: hairshader (human female hair etc.) and lavashadersoft
// (waw_signature_dwarf_01 lava subset), plus the BMP texture fallback both the actor and world paths need
// (bmp_texture.hpp). API-neutral except bindDx11 (OriginalProgram is the existing DX11 seam).
// Packs: compile_mod_materials.py -> out_mod_materials/packs/<pack>/effect.dfe. Integration: ../MOD_MATERIALS_INTEGRATION.md.
// Nothing here edits the shared generators, actor tests or world_*; assets are read-only.
#include "render_data.hpp"
#include "scene_environment.hpp"
#include "resource_catalog.hpp"
#include <array>
#include <filesystem>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64::dx11 {class OriginalProgram;}
namespace df64::modmaterials {
using Mat=std::array<float,16>;
struct EffectInfo {
 const char* effect;       // normalized authored effect file
 const char* pack;         // pack to use in the game (modern where the owner direction asks for it)
 const char* exactPack;    // pack that reproduces the original D3D9 pixels (comparison / "classic" visuals)
 bool modern;              // `pack` is a documented modern replacement
 bool hairInputs;          // REPLerpPositionDirection + REBBoundingBoxMin/Max + wind + REPMaterialDiffuse (hair VS)
 bool time;                // REPTimeParams {total, delta, total, sin(total)}
 const char* texture1;     // sampler fed by the shader XML Texture1 record (nullptr: none sampled)
};
const std::vector<EffectInfo>& effects();
const EffectInfo* effectInfo(const std::string& normalizedEffect);
inline const std::filesystem::path packRoot=df64path::port()/L"dx11_dev\\out_mod_materials\\packs";
// Texture file loader with the BMP fallback: BMP (any encoding in bmp_texture.hpp), TGA (native readTga), else DDS.
render::TextureData loadTextureFile(const std::filesystem::path& file);
// Authored texture name -> archive file the original texture manager loads (DDS request first, then texture/<name>).
std::filesystem::path resolveTexture(const ResourceCatalog& catalog,const std::filesystem::path& root,const std::string& authoredName);
// Per-draw runtime values (same on both APIs).
struct DrawInputs {
 Mat world{};std::array<float,4> diffuse{1,1,1,1};     // REPWorldMatrix, REPMaterialDiffuse (mesh material diffuse)
 std::array<float,3> boxMin{},boxMax{};                // REBBoundingBoxMin/Max (object space)
 std::array<float,3> lerpPosition{0,.01f,0};           // REPLerpPositionDirection (motion lag; small = at rest)
};
struct Frame {Mat view{},projection{},viewProjection{};float time=0,delta=0;render::EnvironmentLighting lighting;std::array<float,4> timeParams()const;};
Frame perspective(const std::array<float,3>& eye,const std::array<float,3>& target,float fovY,float zn,float zf);
// viewProjection must already carry legacySampleGrid (applied once at the render boundary by the caller).
void bindDx11(dx11::OriginalProgram& program,const DrawInputs& draw,const Frame& frame,const Mat& viewProjection);
}
