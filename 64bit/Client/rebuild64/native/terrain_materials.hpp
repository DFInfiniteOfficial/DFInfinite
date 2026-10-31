#pragma once
#include "binary_reader.hpp"
#include <array>
#include <map>
namespace df64 {
struct TerrainTextureLayer {std::string name,size;};
struct TerrainMaterialDefinition {uint32_t id=0;std::array<TerrainTextureLayer,3> layers;};
class TerrainMaterials {
    std::map<uint32_t,TerrainMaterialDefinition> materials_;
public:
    explicit TerrainMaterials(const Bytes& bytes);
    const TerrainMaterialDefinition* find(uint32_t id)const;
    const auto& entries()const{return materials_;}
};
}
