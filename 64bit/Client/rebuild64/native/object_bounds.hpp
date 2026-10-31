#pragma once
#include "binary_reader.hpp"
#include <map>
#include <array>
namespace df64 {
class ObjectBounds {
    std::map<uint32_t,std::array<float,6>> records_;
public:
    explicit ObjectBounds(const Bytes& bytes){BinaryReader r(bytes);if(r.u32()!=0x42424644 || r.u32()!=1)throw std::runtime_error("unsupported object bounds");
        const auto count=r.count(28);for(uint32_t i=0;i<count;++i){const auto id=r.u32();std::array<float,6> b{};for(auto& f:b)f=r.f32();
            for(size_t a=0;a<3;++a)if(b[a]>b[a+3])throw std::runtime_error("inverted object bounds");if(!records_.emplace(id,b).second)throw std::runtime_error("duplicate object bounds");}r.end();}
    const std::array<float,6>* find(uint32_t id)const{auto it=records_.find(id);return it==records_.end()?nullptr:&it->second;}
};
}
