#pragma once
#include "binary_reader.hpp"
#include <array>
#include <map>
namespace df64 {
struct ShaderTextureRequirement {uint32_t slot=0;std::string name,type,xml;};
struct ShaderDefinition {
    // Authored values remain lossless. Interpretation is explicit at the call site.
    std::array<std::string,12> fields;
    std::vector<ShaderTextureRequirement> textures;
    std::string xml;
    const std::string& name()const{return fields[0];}
    const std::string& effect()const{return fields[1];}
    uint32_t defaultTechnique()const;
};
class ShaderDefinitions {
    std::map<std::string,ShaderDefinition> definitions_;
public:
    explicit ShaderDefinitions(const Bytes& bytes);
    const ShaderDefinition* find(const std::string& name)const;
    const auto& entries()const{return definitions_;}
};
}
