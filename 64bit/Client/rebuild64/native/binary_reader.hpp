#pragma once
#include <cmath>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

namespace df64 {
using Bytes = std::vector<uint8_t>;
class BinaryReader {
    const Bytes& bytes_;
    size_t offset_ = 0;
public:
    explicit BinaryReader(const Bytes& bytes) : bytes_(bytes) {}
    size_t offset() const { return offset_; }
    size_t remaining() const { return bytes_.size() - offset_; }
    void need(uint64_t count) const {
        if (count > remaining()) throw std::runtime_error("truncated asset at byte " + std::to_string(offset_));
    }
    uint8_t u8() { need(1); return bytes_[offset_++]; }
    uint16_t u16() { auto lo=u8(); return uint16_t(lo | uint16_t(u8())<<8); }
    uint32_t u32() { auto lo=u16(); return uint32_t(lo) | uint32_t(u16())<<16; }
    uint64_t u64() { auto lo=u32(); return uint64_t(lo) | uint64_t(u32())<<32; }
    double f64() {
        uint64_t bits=u64(); double value; std::memcpy(&value,&bits,8);
        if (!std::isfinite(value)) throw std::runtime_error("non-finite asset double");
        return value;
    }
    float f32() {
        uint32_t bits=u32(); float value; std::memcpy(&value,&bits,4);
        if (!std::isfinite(value)) throw std::runtime_error("non-finite asset float");
        return value;
    }
    Bytes take(size_t count) {
        need(count); auto first=bytes_.begin()+offset_; offset_+=count;
        return Bytes(first,first+count);
    }
    uint32_t count(size_t stride) { auto n=u32(); need(uint64_t(n)*stride); return n; }
    void end() const { if (remaining()) throw std::runtime_error("unexpected trailing asset bytes"); }
};
inline void append32(Bytes& out,uint32_t v) {
    for (unsigned k=0;k<4;++k) out.push_back(static_cast<uint8_t>(v>>(8*k)));
}
inline void appendFloat(Bytes& out,float value) {
    uint32_t bits; std::memcpy(&bits,&value,4); append32(out,bits);
}
inline void appendDouble(Bytes& out,double value) {
    uint64_t bits; std::memcpy(&bits,&value,8);
    append32(out,static_cast<uint32_t>(bits)); append32(out,static_cast<uint32_t>(bits>>32));
}
}
