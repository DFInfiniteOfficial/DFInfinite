#include "texture.hpp"
#include <algorithm>
namespace df64 {
Texture readTexture(const Bytes& bytes) {
    // DDS specification: learn.microsoft.com/windows/win32/direct3ddds/dds-file-layout-for-textures
    // Keep original block-compressed pixels, mip levels, alpha mode and cubemap face order.
    BinaryReader r(bytes); Texture t; t.header=r.take(128); BinaryReader h(t.header);
    if(h.u32()!=0x20534444 || h.u32()!=124) throw std::runtime_error("invalid DDS header");
    h.u32(); t.height=h.u32(); t.width=h.u32(); h.u32(); auto depth=h.u32(); t.mips=std::max(1u,h.u32());
    h.take(44); if(h.u32()!=32) throw std::runtime_error("invalid DDS pixel-format header");
    const auto flags=h.u32(), four=h.u32(), bits=h.u32(), red=h.u32(), green=h.u32(), blue=h.u32(), alpha=h.u32();
    h.u32(); auto caps2=h.u32();
    if(!t.width || !t.height || t.width>65536 || t.height>65536 || depth>1 || (caps2&0x200000))
        throw std::runtime_error("unsupported DDS dimensions/volume");
    uint32_t maxMips=1; for(auto n=std::max(t.width,t.height);n>1;n>>=1) ++maxMips;
    if(t.mips>maxMips) throw std::runtime_error("excessive DDS mip count");
    uint32_t blockBytes=0;
    if(flags&4) {
        t.format=four;
        if(four==0x31545844) blockBytes=8;
        else if(four==0x32545844 || four==0x33545844 || four==0x34545844 || four==0x35545844) blockBytes=16;
        else throw std::runtime_error("unsupported DDS FourCC");
    } else if((flags&0x41)==0x41 && bits==32 && red==0xff0000 && green==0xff00 && blue==0xff && alpha==0xff000000) {
        t.format=21; // D3DFMT_A8R8G8B8; raw bytes preserved, never swizzled.
    } else throw std::runtime_error("unsupported DDS pixel format");
    t.cube=(caps2&0x200)!=0;
    if(t.cube && (t.width!=t.height || !(caps2&0xfc00))) throw std::runtime_error("invalid DDS cubemap");
    if(!t.cube && (caps2&0xfc00)) throw std::runtime_error("DDS faces without cubemap flag");
    for(uint32_t face=0;face<(t.cube?6u:1u);++face) {
        if(t.cube && !(caps2&(0x400u<<face))) continue;
        auto w=t.width, height=t.height;
        for(uint32_t mip=0;mip<t.mips;++mip) {
            TextureSurface s; s.face=face;s.mip=mip;s.width=w;s.height=height;
            s.rowBytes=blockBytes?std::max(1u,(w+3)/4)*blockBytes:w*4;
            s.rows=blockBytes?std::max(1u,(height+3)/4):height;
            const auto size=uint64_t(s.rowBytes)*s.rows; r.need(size); s.data=r.take(static_cast<size_t>(size));
            t.surfaces.push_back(std::move(s)); w=std::max(1u,w/2);height=std::max(1u,height/2);
        }
    }
    r.end();return t;
}
Bytes encodeTexture(const Texture& t) {
    Bytes b=t.header;
    for(const auto& s:t.surfaces) b.insert(b.end(),s.data.begin(),s.data.end());
    return b;
}
}
