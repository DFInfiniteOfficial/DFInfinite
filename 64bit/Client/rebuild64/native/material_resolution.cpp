#include "material_resolution.hpp"
namespace df64 {
const ShaderDefinition* authoredSubsetShader(const ObjectRenderBinding& object,uint32_t subset,const ShaderDefinitions& shaders) {
    if(object.globalEnabled)return object.globalShader.empty()?nullptr:shaders.find(object.globalShader);
    const SubsetShaderBinding* chosen=nullptr;
    for(const auto& s:object.subsets)if(s.slot==subset){
        if(chosen)throw std::runtime_error("ambiguous authored subset shader");chosen=&s;
    }
    if(!chosen || chosen->shader.empty())return nullptr;
    // The shipped records use 1. Preserve other selector modes as unsupported, never reinterpret as a subset ID.
    if(chosen->authoredSelector!="1")throw std::runtime_error("unimplemented authored shader selector mode");
    return shaders.find(chosen->shader);
}
const TextureBinding* authoredTextureOverride(const ObjectRenderBinding& object,uint32_t subset,uint32_t slot) {
    const TextureBinding* chosen=nullptr;
    for(const auto& t:object.textures)if(t.subset==subset && t.slot==slot){
        if(chosen)throw std::runtime_error("ambiguous authored texture override");chosen=&t;
    }
    return chosen;
}
std::string ddsTextureRequest(const std::string& authoredName) {
    auto name=ResourceCatalog::normalizeName(authoredName);
    if(name.back()=='/')throw std::runtime_error("texture name ends in separator");
    const auto dot=name.find_last_of('.');
    // Legacy leaves extensionless requests unchanged. Do not invent an extension.
    if(dot!=std::string::npos)name.replace(dot,std::string::npos,".dds");
    return ResourceCatalog::normalizeName("texture/dds/"+name);
}
const ResourceRecord* resolveDdsTexture(const ResourceCatalog& catalog,const std::string& name) {
    return catalog.byName(ddsTextureRequest(name));
}
MeshSubsetRange meshSubsetRange(const StaticMesh& mesh,size_t index) {
    if(index>=mesh.materials.size())throw std::runtime_error("mesh material index out of range");
    const auto& bytes=mesh.materials[index].properties;
    if(bytes.size()!=76)throw std::runtime_error("mesh material record size mismatch");
    BinaryReader r(bytes);r.take(56);
    MeshSubsetRange range{r.u32(),r.u32(),r.u32(),r.u32(),r.u32()};r.end();
    if(uint64_t(range.firstFace)+range.faceCount>mesh.indexCount/3 ||
       uint64_t(range.firstVertex)+range.vertexCount>mesh.vertexCount)
        throw std::runtime_error("mesh subset range out of bounds");
    if(mesh.indices.size()!=mesh.indexCount)throw std::runtime_error("mesh index count mismatch");
    for(uint64_t i=uint64_t(range.firstFace)*3;i<uint64_t(range.firstFace+range.faceCount)*3;++i)
        if(mesh.indices[static_cast<size_t>(i)]<range.firstVertex ||
           uint64_t(mesh.indices[static_cast<size_t>(i)])>=uint64_t(range.firstVertex)+range.vertexCount)
            throw std::runtime_error("mesh subset references a vertex outside its range");
    return range;
}
}
