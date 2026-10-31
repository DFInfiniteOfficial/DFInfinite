#pragma once
#include "resource_catalog.hpp"
#include "static_mesh.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
namespace df64 {
// Original DDS request path: SF3DEngine 10298000/10298110, middleware 01250b70/01250bc0.
// Input is relative to the texture manager, not relative to the whole archive.
std::string ddsTextureRequest(const std::string& authoredName);
const ResourceRecord* resolveDdsTexture(const ResourceCatalog& catalog,const std::string& authoredName);
struct MeshSubsetRange {
    uint32_t attribute=0,firstFace=0,faceCount=0,firstVertex=0,vertexCount=0;
};
// The trailing D3DXATTRIBUTERANGE is retained verbatim by the original SFME loader.
MeshSubsetRange meshSubsetRange(const StaticMesh& mesh,size_t materialIndex);
// Authored active-version selection only; dynamic quality and runtime overrides are separate.
const ShaderDefinition* authoredSubsetShader(const ObjectRenderBinding& object,uint32_t subset,const ShaderDefinitions& shaders);
const TextureBinding* authoredTextureOverride(const ObjectRenderBinding& object,uint32_t subset,uint32_t slot);
}
