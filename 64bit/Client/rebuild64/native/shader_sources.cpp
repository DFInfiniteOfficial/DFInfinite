#include "shader_sources.hpp"
#include "resource_catalog.hpp"
namespace df64::render {
ShaderSources::ShaderSources(std::vector<ShaderFile> files) {
    uint64_t total=0;
    for(auto& source:files) {
        total+=source.bytes.size();
        if(source.bytes.empty() || total>256ULL*1024*1024) throw std::runtime_error("invalid shader source bundle size");
        if(!files_.emplace(ResourceCatalog::normalizeName(source.name),std::move(source.bytes)).second)
            throw std::runtime_error("duplicate shader virtual filename");
    }
    if(files_.empty())throw std::runtime_error("empty shader bundle");
}
const Buffer& ShaderSources::file(const std::string& name) const {
    const auto found=files_.find(ResourceCatalog::normalizeName(name));
    if(found==files_.end()) throw std::runtime_error("shader include is absent from source bundle");
    return found->second;
}
}
