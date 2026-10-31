#pragma once
#include "binary_reader.hpp"
#include <array>
#include <string>
#include <unordered_map>
namespace df64 {
struct ResourceRecord {
    uint32_t id=0;
    std::string name;
    std::array<uint32_t,7> metadata{};
    uint8_t extra=0;
};
class ResourceCatalog {
    std::unordered_map<uint32_t,ResourceRecord> records_;
    std::unordered_map<std::string,uint32_t> names_;
public:
    static std::string normalizeName(const std::string& name);
    explicit ResourceCatalog(const Bytes& inflatedIndex);
    const ResourceRecord* byId(uint32_t id) const;
    const ResourceRecord* byName(const std::string& name) const;
    size_t size() const {return records_.size();}
};
}
