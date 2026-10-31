#pragma once
// Enhanced tree / bush MODELS: visual-only replacement of original Darkfall vegetation meshes by fitted Unity models
// (BIG Environment Pack Reforged, owner-owned) in the DX11 enhanced path. Collision, server LOS, streaming and culling keep
// the ORIGINAL meshes; the replacement is drawn with the original placement matrix through the original treepineshadervp
// pack (same wind law, lighting, fog and alpha test). Switch: DF64_ENHANCED + DF64_TREE_MODELS=0|1.
// Assets: rebuild64\assets_enhanced\tree_models (models.tsv, *.dftm, *.dds). Integration: ../MOD_TREE_MODELS_INTEGRATION.md.
#include "render_data.hpp"
#include <array>
#include <filesystem>
#include <map>
#include <memory>
#include <string>
#include <vector>
namespace df64::modtreemodels {
struct Switch {bool models=false;std::string source="default (classic)";};
Switch resolveSwitch(const char* enhanced,const char* models);   // strict 0|1|true|false|on|off|classic|enhanced; throws
Switch switchFromEnvironment();                                  // DF64_ENHANCED, DF64_TREE_MODELS
struct Model {
 std::string name;render::MeshData mesh;std::vector<render::TextureData> textures;std::vector<std::string> textureNames;
 struct Subset {uint32_t firstIndex=0,indexCount=0,texture=0;bool leaf=false;};std::vector<Subset> subsets;
 std::array<float,6> bounds{};   // object space of the original placement (fit baked in): REBBoundingBoxMin/Max
};
Model readModel(const std::filesystem::path& file,const std::filesystem::path& assetRoot);   // .dftm v1 + its DDS
// The original subsets a replacement hides (vegetation effects only; other subsets of the object still draw).
bool replacedEffect(const std::string& normalizedEffect);
class Library {
 struct Entry {std::filesystem::path lod0,lod1;float lod1Distance=90;mutable std::shared_ptr<Model> m0,m1;mutable bool failed=false;};
 std::filesystem::path root_;std::map<std::string,Entry> entries_;
public:
 static std::filesystem::path defaultRoot();   // rebuild64\assets_enhanced
 // Name swap: every <root>\tree_models\<original mesh stem>.dftm (+ optional <stem>_lod1.dftm) replaces the original mesh
 // with that file name. No table needed (models.tsv is only a generated index). Missing folder = nothing replaced.
 static Library load(const std::filesystem::path& root=defaultRoot());
 static std::string key(const std::string& originalMesh);   // lower-case stem: "Tree_Oak_03.sfm" -> "tree_oak_03"
 bool replaces(const std::string& originalMesh)const;
 // Lazily loads; nullptr = draw the original (no entry or unreadable asset). distance selects LOD1 beyond lod1Distance.
 const Model* replacement(const std::string& originalMesh,float distance=0)const;
 // PERF P7: both LODs resolved once (lod0 null = draw the original). replacement(mesh,d) == lod1&&d>lod1Distance ? lod1 : lod0
 // whenever both loaded (a failing LOD1 falls back to null like replacement()).
 struct Choice {const Model* lod0=nullptr;const Model* lod1=nullptr;float lod1Distance=0;};
 Choice choice(const std::string& originalMesh)const;
 size_t size()const{return entries_.size();}
 std::vector<std::string> meshes()const;
};
}
