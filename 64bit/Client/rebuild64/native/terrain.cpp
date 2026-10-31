#include "terrain.hpp"
#include "binary_reader.hpp"
#include <cmath>
#include <cstring>
#include <stdexcept>

namespace df64 {
static_assert(sizeof(float) == 4 && sizeof(uint32_t) == 4, "Asset fields remain 32-bit on x64");
static uint32_t word(const std::vector<uint8_t>& b, size_t p) {
    if (p > b.size() || b.size() - p < 4) throw std::runtime_error("truncated SFTE word");
    return uint32_t(b[p]) | uint32_t(b[p+1]) << 8 | uint32_t(b[p+2]) << 16 | uint32_t(b[p+3]) << 24;
}
static float real(const std::vector<uint8_t>& b, size_t p) {
    uint32_t bits = word(b, p); float v; std::memcpy(&v, &bits, sizeof(v));
    if (!std::isfinite(v)) throw std::runtime_error("non-finite SFTE vertex component");
    return v;
}
Terrain readTerrain(const std::vector<uint8_t>& b) {
    // Format evidence: copied MeshFiles.java readTer and native SFTerrain export.
    // This loads original positions, normals, blend bytes and indices without changing any values.
    if (b.size() < 24 || word(b, 0) != 0x45544653) throw std::runtime_error("not SFTE terrain");
    if (word(b, 4) != 1) throw std::runtime_error("unsupported SFTE version");
    const uint32_t nv = word(b, 8), ni = word(b, 12);
    if (nv == 0 || ni == 0 || ni % 3 != 0) throw std::runtime_error("invalid SFTE counts");
    const uint64_t dataBytes = uint64_t(nv) * 32 + uint64_t(ni) * 4;
    if (dataBytes > b.size() - 24) throw std::runtime_error("SFTE counts exceed file size");
    const size_t start = b.size() - static_cast<size_t>(dataBytes);
    Terrain t; t.materialChunks = word(b, 16);
    t.materialHeader.assign(b.begin(), b.begin() + start);
    // SF middleware 01354c10: count-prefixed palettes, then 16-byte range records
    // for each chunk. Keep the range dimension explicit; no LOD selection is inferred.
    BinaryReader header(t.materialHeader);header.take(20);t.rangesPerChunk=header.u32();
    header.need(uint64_t(t.materialChunks)*4);
    for(uint32_t i=0;i<t.materialChunks;++i){TerrainMaterialChunk chunk;const auto count=header.count(4);
        for(uint32_t j=0;j<count;++j)chunk.palette.push_back(header.u32());t.materials.push_back(std::move(chunk));}
    header.need(uint64_t(t.materialChunks)*t.rangesPerChunk*16);
    for(auto& chunk:t.materials)for(uint32_t j=0;j<t.rangesPerChunk;++j){
        TerrainRange range{header.u32(),header.u32(),header.u32(),header.u32()};
        if(uint64_t(range.firstFace)+range.faceCount>ni/3 || uint64_t(range.firstVertex)+range.vertexCount>nv)
            throw std::runtime_error("terrain material range out of bounds");
        chunk.ranges.push_back(range);
    }header.end();
    t.vertices.reserve(nv); t.indices.reserve(ni);
    size_t p = start;
    for (uint32_t i = 0; i < nv; ++i, p += 32) {
        TerrainVertex v{};
        for (size_t k = 0; k < 3; ++k) { v.position[k] = real(b, p + k*4); v.normal[k] = real(b, p + 12 + k*4); }
        v.blendWeights = word(b, p+24); v.blendIndices = word(b, p+28);
        t.vertices.push_back(v);
    }
    for (uint32_t i = 0; i < ni; ++i, p += 4) {
        uint32_t ix = word(b, p);
        if (ix >= nv) throw std::runtime_error("SFTE triangle index out of range");
        t.indices.push_back(ix);
    }
    for(const auto& chunk:t.materials)for(const auto& range:chunk.ranges)
        for(uint64_t i=uint64_t(range.firstFace)*3;i<uint64_t(range.firstFace+range.faceCount)*3;++i){
            const auto index=t.indices[static_cast<size_t>(i)];
            if(index<range.firstVertex || uint64_t(index)>=uint64_t(range.firstVertex)+range.vertexCount)
                throw std::runtime_error("terrain material vertex range mismatch");
        }
    return t;
}
}
