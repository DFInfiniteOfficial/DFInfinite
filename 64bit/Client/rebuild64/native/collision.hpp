#pragma once
#include "binary_reader.hpp"
#include <array>
namespace df64 {
struct AabbNode {
    std::array<float,6> box;
    uint32_t first, count;
};
struct CollisionMesh {
    uint8_t flags=0, reserved=0;
    bool navigation=false, ownsGeometry=false;
    std::vector<AabbNode> nodes;
    std::vector<uint32_t> items; // Original index-buffer offsets; do not renumber.
    std::vector<uint32_t> indices;
    std::vector<std::array<float,3>> vertices;
    std::vector<uint32_t> adjacency; // Original offsets and 0xffffffff boundary marker.
};
CollisionMesh readCollision(const Bytes& bytes,bool navigation=false);
Bytes encodeCollision(const CollisionMesh& mesh);
}
