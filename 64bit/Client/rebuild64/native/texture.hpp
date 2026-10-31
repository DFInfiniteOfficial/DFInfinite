#pragma once
#include "binary_reader.hpp"
namespace df64 {
struct TextureSurface {
    uint32_t face=0,mip=0,width=0,height=0,rowBytes=0,rows=0;
    Bytes data;
};
struct Texture {
    Bytes header;
    uint32_t width=0,height=0,mips=0,format=0;
    bool cube=false;
    std::vector<TextureSurface> surfaces;
};
Texture readTexture(const Bytes& bytes);
Bytes encodeTexture(const Texture& texture);
}
