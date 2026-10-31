#pragma once
#include "render_data.hpp"
#include <map>
#include <string>
namespace df64::render {
// Backend-specific source language is explicit. A source bundle is not portable bytecode.
enum class ShaderLanguage { LegacyD3D9Effect };
struct ShaderFile {std::string name;Buffer bytes;};
class ShaderSources {
    std::map<std::string,Buffer> files_;
public:
    explicit ShaderSources(std::vector<ShaderFile> files);
    const Buffer& file(const std::string& name) const;
    ShaderLanguage language() const {return ShaderLanguage::LegacyD3D9Effect;}
    size_t size() const {return files_.size();}
};
}
