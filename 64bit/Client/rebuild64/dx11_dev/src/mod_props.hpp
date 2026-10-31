#pragma once
// Non-water prop materials that the streamed DX11 world (world_stream11) still skips:
// alphaglowmetal, sailshader, armoursharp_cw, tarshader, plus the shaderpropsckey subset with an empty authored texture.
// API-neutral: no D3D types here except the DX11 binding helper at the end (OriginalProgram is the existing DX11 seam).
// Assets are read-only; nothing in this module edits world_stream11 or the shared generators.
// Packs: compile_mod_props.py -> out_mod_props/packs/<pack>/effect.dfe. Integration: ../MOD_PROPS_INTEGRATION.md (dx11_dev).
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "object_bounds.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "scene_environment.hpp"
#include "level.hpp"
#include <array>
#include <filesystem>
#include <map>
#include <optional>
#include <string>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace df64::dx11 {class OriginalProgram;}
namespace df64::modprops {
using Mat=std::array<float,16>;
// Per original effect: which runtime values the shader reads (from its own source, see compile_mod_props.py notes).
struct EffectInfo {
 const char* effect;      // normalized authored effect file (ShaderDefinition::effect())
 const char* pack;        // pack directory under out_mod_props/packs to use in the game
 const char* originalPack;// pack compiled from the unmodified original source (D3D9-comparable)
 bool metal;              // REEnvGlobalEnvironmentMap cube + REPViewMatrix/REPProjectionMatrix + REEnvPlanetaryLightDir1
 bool time;               // REPTimeParams {total, delta, total, sin(total)} (region_objects.cpp layout)
 bool wind;               // REEnvWindParams + REEnvWindDirectionObjectSpace (modern sail only)
 bool modern;             // pack is a documented modern replacement, not the original program
};
const std::vector<EffectInfo>& effects();
const EffectInfo* effectInfo(const std::string& normalizedEffect);
// Effects the fixture also draws as context (already routed by world_stream11, packs in out/fixed_function).
bool contextEffect(const std::string& normalizedEffect);
struct Assets {
 std::filesystem::path root=df64path::data(),port=df64path::port();
 WorldBindings bindings;ShaderDefinitions shaders;ResourceCatalog catalog;ObjectBounds bounds;
 Assets();
};
struct Draw {
 std::string level,mesh,effect,shader;uint32_t guid=0,typeId=0;size_t meshIndex=0,texture=0;
 MeshSubsetRange range;Mat world{};std::array<float,6> box{};   // world-space AABB of the subset (static positions)
 bool target=false,nullTexture=false;                            // target: one of the gap subsets; nullTexture: authored empty name
};
struct Object {std::string level,mesh;uint32_t guid=0,typeId=0;Mat world{};std::array<float,6> box{};std::vector<size_t> draws;std::string targetEffect;};
struct Scene {
 std::vector<render::MeshData> meshes;std::vector<std::string> meshNames;std::vector<render::TextureData> textures;std::vector<std::string> textureNames;
 std::vector<Draw> draws;std::vector<Object> objects;std::optional<render::TextureData> environment;
 std::map<std::string,size_t> gaps;            // reason -> count (context draws that could not be routed etc.)
 std::map<std::string,size_t> targetSubsets;   // effect -> target subset placements found
 struct EmptyTexture {std::string level,mesh,shader,effect;uint32_t guid=0,typeId=0,subset=0;std::vector<std::string> embedded;bool overrideRecord=false;};
 std::vector<EmptyTexture> emptyTextures;      // shaderpropsckey case evidence
};
// Scans the listed levels (read-only) for objects with a target subset; draws every subset of those objects that is a
// target or a context effect, plus context props within contextRadius of a target object (same level).
Scene loadScene(const Assets& assets,const std::vector<std::string>& levels,float contextRadius);
// Runtime frame values shared by both APIs.
struct Frame {
 Mat view{},projection{},viewProjection{};std::array<float,3> eye{};
 float time=0,delta=0;render::EnvironmentLighting lighting;
 std::array<float,4> timeParams()const;
};
Frame perspective(const std::array<float,3>& eye,const std::array<float,3>& target,float fovY,float zn,float zf);
// DX11: binds every runtime value the effect reads (absent semantics are ignored by OriginalProgram::floats/matrix).
// viewProjection/projection must already have legacySampleGrid applied by the caller (once, at the render boundary).
void bindDx11(dx11::OriginalProgram& program,const Draw& draw,const Frame& frame,const Mat& viewProjection,const Mat& projection);
}
