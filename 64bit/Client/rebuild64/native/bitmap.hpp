#pragma once
#include "texture.hpp"
namespace df64 {
// Exact uncompressed 24-bit BMP pixels; no resampling or invented mip chain.
inline Texture readBmp24(const Bytes& bytes){
    BinaryReader r(bytes);if(r.u16()!=0x4d42)throw std::runtime_error("not a bitmap");
    const auto declared=r.u32();r.u32();const auto offset=r.u32();if(r.u32()!=40)throw std::runtime_error("unsupported bitmap DIB");
    const auto width=r.u32(),rawHeight=r.u32();const bool topDown=(rawHeight&0x80000000u)!=0;
    const uint32_t height=topDown?(~rawHeight+1u):rawHeight;
    if(!width || width>16384 || !height || height>16384)throw std::runtime_error("invalid bitmap dimensions");
    if(r.u16()!=1 || r.u16()!=24 || r.u32()!=0)throw std::runtime_error("unsupported bitmap encoding");r.take(20);
    const uint64_t stride=(uint64_t(width)*3+3)&~uint64_t(3);
    if(declared!=bytes.size() || offset<54 || uint64_t(offset)+stride*height>bytes.size())throw std::runtime_error("truncated bitmap pixels");
    Texture t;t.width=width;t.height=height;t.mips=1;t.format=21;
    TextureSurface surface;surface.width=width;surface.height=height;surface.rowBytes=width*4;surface.rows=height;surface.data.resize(size_t(width)*height*4);
    for(uint32_t y=0;y<height;++y){const auto source=offset+stride*(topDown?y:height-1-y);
        for(uint32_t x=0;x<width;++x){const auto from=source+x*3;const auto to=(size_t(y)*width+x)*4;for(size_t c=0;c<3;++c)surface.data[to+c]=bytes[static_cast<size_t>(from)+c];surface.data[to+3]=255;}}
    t.surfaces.push_back(std::move(surface));return t;
}
// Exact uncompressed true-colour TGA (image type 2, 24/32 bpp); no resampling or invented mip chain.
inline Texture readTga(const Bytes& bytes){
    if(bytes.size()<18)throw std::runtime_error("truncated targa header");
    const uint8_t idLength=bytes[0],mapType=bytes[1],type=bytes[2],bpp=bytes[16],descriptor=bytes[17];
    const uint32_t width=bytes[12]|(bytes[13]<<8),height=bytes[14]|(bytes[15]<<8);
    if(type!=2 || mapType!=0 || (bpp!=24 && bpp!=32))throw std::runtime_error("unsupported targa encoding");
    if(!width || width>16384 || !height || height>16384)throw std::runtime_error("invalid targa dimensions");
    const size_t pixel=bpp/8,offset=18+idLength;if(offset+size_t(width)*height*pixel>bytes.size())throw std::runtime_error("truncated targa pixels");
    const bool topDown=(descriptor&0x20)!=0;
    Texture t;t.width=width;t.height=height;t.mips=1;t.format=21;
    TextureSurface surface;surface.width=width;surface.height=height;surface.rowBytes=width*4;surface.rows=height;surface.data.resize(size_t(width)*height*4);
    for(uint32_t y=0;y<height;++y){const size_t source=offset+size_t(topDown?y:height-1-y)*width*pixel;
        for(uint32_t x=0;x<width;++x){const size_t from=source+x*pixel,to=(size_t(y)*width+x)*4;for(size_t c=0;c<3;++c)surface.data[to+c]=bytes[from+c];surface.data[to+3]=pixel==4?bytes[from+3]:255;}}
    t.surfaces.push_back(std::move(surface));return t;
}
}
