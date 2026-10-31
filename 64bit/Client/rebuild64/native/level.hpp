#pragma once
#include "collision.hpp"
namespace df64 {
struct LevelObject {
    uint32_t guid=0,space=0,typeId=0;
    uint8_t flags=0;
    std::array<float,3> position{},rotation{};
};
struct Level {
    std::array<float,3> center{};
    float radius=0;
    std::vector<LevelObject> objects;
    std::vector<std::array<uint32_t,3>> slots;
    std::vector<AabbNode> nodes;
    std::vector<uint32_t> items;
};
Level readLevel(const Bytes& bytes);
Bytes encodeLevel(const Level& level);
}
