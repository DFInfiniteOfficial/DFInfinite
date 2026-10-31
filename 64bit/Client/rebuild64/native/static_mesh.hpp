#pragma once
#include "binary_reader.hpp"
#include <array>
#include <string>

namespace df64 {
struct MeshMaterial {
    Bytes properties; // Original 76 bytes, including colors/power and attribute range.
    std::vector<Bytes> textureNames; // Original encoded names, including terminators.
};
struct VertexElement {
    uint16_t stream, offset;
    uint8_t type, method, usage, usageIndex;
};
struct SkinMaterial {
    std::array<uint32_t,7> fields{};
    std::vector<std::array<uint32_t,2>> boneMapping;
};
struct ReferenceBone {
    Bytes nameBytes;
    uint32_t id=0,parent=0;
    std::array<float,3> position{};
    std::array<float,4> rotation{};
};
struct StaticMesh {
    bool animated=false;
    uint32_t vertexCount=0, indexCount=0, fvf=0, stride=0, indexBits=0, kind=0;
    std::vector<MeshMaterial> materials;
    std::vector<VertexElement> declaration;
    Bytes vertexBytes;
    std::vector<uint32_t> indices;
    std::vector<std::array<float,3>> positions;
    std::array<uint32_t,6> skinInfo{};
    std::vector<SkinMaterial> skinMaterials;
    std::vector<ReferenceBone> bones;
};
StaticMesh readStaticMesh(const Bytes& bytes);
Bytes encodeStaticMesh(const StaticMesh& mesh); // Lossless verification, no asset rewriting in normal use.
}
