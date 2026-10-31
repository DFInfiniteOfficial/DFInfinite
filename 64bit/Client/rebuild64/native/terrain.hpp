#pragma once
#include <array>
#include <cstdint>
#include <vector>
namespace df64 {
struct TerrainRange {uint32_t faceCount=0,firstFace=0,firstVertex=0,vertexCount=0;};
struct TerrainMaterialChunk {
    std::vector<uint32_t> palette;
    std::vector<TerrainRange> ranges;
};
struct TerrainVertex {
    std::array<float, 3> position;
    std::array<float, 3> normal;
    uint32_t blendWeights;
    uint32_t blendIndices;
};
struct Terrain {
    uint32_t materialChunks;
    std::vector<uint8_t> materialHeader; // preserve exact original header/table bytes
    uint32_t rangesPerChunk=0;
    std::vector<TerrainMaterialChunk> materials;
    std::vector<TerrainVertex> vertices;
    std::vector<uint32_t> indices;
};
Terrain readTerrain(const std::vector<uint8_t>& bytes);
}
