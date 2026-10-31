#pragma once
// DX11 environment binding + sky pass (stardome / sun two passes / moons / cloud layer) through the original
// effects (out_env/env_effects packs from compile_env_effects.py). Mirrors the D3D9 runtime: mw_world.cpp
// skyAsset/drawSkyMesh/drawSky and misc_dev cloud_layer.cpp CloudLayer::draw; LegacyEffect::environmentLighting.
// Call order (GameWorld::frame): clear(frame.clearColor, depth 1) -> draw() -> terrain -> props -> ...
#include "env_frame.hpp"
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include <filesystem>
#include <map>
#include <memory>
#include <set>
#include "../../native/df64_paths.hpp"
namespace df64 {class ShaderDefinitions;class ResourceCatalog;}
namespace df64::env {
struct SkyAssets11 {
 std::filesystem::path data=df64path::data();              // xml/, mesh/, texture/
 std::filesystem::path port=df64path::port();                     // out/assets/*.bin
 std::filesystem::path packs=df64path::port()/L"dx11_dev\\out_env\\env_effects";
};
// One subset of the cloud dome as D3DX DrawSubset draws it (attribute-table face range).
struct DomeSubset {uint32_t firstFace=0,faceCount=0;};
class SkyRenderer11 {
public:
 SkyRenderer11(dx11::Device& device,SkyAssets11 assets={});
 ~SkyRenderer11();
 // skydome4.x is a binary .X (0129c460 loads it with D3DXLoadMeshFromXInMemory). No API-neutral .X reader
 // exists yet: the caller supplies the decoded dome (vertex/index data + attribute ranges, in DrawSubset order).
 void cloudDome(const render::MeshData& mesh,const std::vector<DomeSubset>& subsets);
 bool cloudTextureLoads(const std::string& name);   // EnvironmentFrameBuilder probe (same resolution as 0129c460)
 // LegacyEffect::environmentLighting (013a6b70 rule): the four baseline semantics, then the optional ones only
 // for the present bits; D3DX SetFloatArray truncation to the declared size; float4x4 via SetMatrix.
 // Returns the semantics actually bound (used by the program).
 static std::set<std::string> bindEnvironment(dx11::OriginalProgram& program,const render::EnvironmentLighting& lighting);
 // Inherited device state for pass resolution: fresh device (+auto depth) with the frame's fog enable (013cc190).
 static render::EffectState inherited(const EnvironmentFrame& frame);
 static std::array<float,4> clearColor(const EnvironmentFrame& frame);   // unpacked D3DCOLOR (alpha 0 from packFogColorRgb)
 struct DrawRecord {std::string what,effect;uint32_t passes=0;std::set<std::string> environment;};
 struct Stats {size_t skyObjects=0,planets=0,clouds=0,passes=0;std::vector<DrawRecord> draws;std::vector<std::string> gaps;};
 // Sky objects before planets, planets, sky objects after, hemisphere. Matrices get the D3D9 pixel-grid
 // conversion here (legacySampleGrid), once, at the render boundary.
 Stats draw(ID3D11DeviceContext* context,const EnvironmentFrame& frame);
private:
 struct Impl;std::unique_ptr<Impl> impl_;
};
}
