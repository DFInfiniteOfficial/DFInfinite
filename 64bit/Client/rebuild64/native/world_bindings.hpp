#pragma once
#include "binary_reader.hpp"
#include <map>
namespace df64 {
struct SubsetShaderBinding {uint32_t slot=0;std::string shader,authoredSelector;};
struct TextureBinding {uint32_t subset=0,slot=0;std::string authoredName;};
struct ObjectRenderBinding {
    uint32_t typeId=0;
    std::string source,kind,meshVersion,mesh,shaderVersion,globalShader,renderXml;
    bool globalEnabled=false;
    std::vector<SubsetShaderBinding> subsets;
    std::vector<TextureBinding> textures;
};
class WorldBindings {
    std::map<uint32_t,ObjectRenderBinding> objects_;
public:
    explicit WorldBindings(const Bytes& bytes);
    const ObjectRenderBinding* find(uint32_t typeId) const;
    size_t size() const {return objects_.size();}
    const std::map<uint32_t,ObjectRenderBinding>& entries() const {return objects_;}
};
}
