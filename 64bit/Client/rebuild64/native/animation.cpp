#include "animation.hpp"
#include <cmath>
namespace df64 {
AnimationSet readAnimation(const Bytes& bytes) {
    BinaryReader r(bytes);
    if(r.u32()!=0x53414653) throw std::runtime_error("not SFAS animation");
    AnimationSet set; set.version=r.u32();
    if(set.version!=1 && set.version!=2) throw std::runtime_error("unsupported SFAS version");
    auto clips=r.count(152);
    for(uint32_t i=0;i<clips;++i) {
        AnimationClip clip; clip.header=r.take(152); BinaryReader h(clip.header);
        h.take(128); auto tracks=h.u32(); h.u32(); clip.duration=h.f64();
        if(!(clip.duration>=0) || !std::isfinite(clip.duration)) throw std::runtime_error("negative animation duration");   // audit3 L3-02: NaN/inf rejected too
        r.need(uint64_t(tracks)*(set.version==1?152:148));
        for(uint32_t j=0;j<tracks;++j) {
            BoneTrack track; track.header=r.take(set.version==1?152:148); BinaryReader t(track.header);
            t.take(128); track.boneId=t.u32(); if(set.version==1) t.u32();
            track.keyInterval=t.f64(); track.keyCount=t.u32();
            if(!(track.keyInterval>=0) || !std::isfinite(track.keyInterval)) throw std::runtime_error("negative animation key interval");
            if(set.version==1) {
                r.need(uint64_t(track.keyCount)*28);
                for(uint32_t k=0;k<track.keyCount;++k) {
                    std::array<float,7> key{}; for(auto& f:key) f=r.f32(); track.uncompressedKeys.push_back(key);
                }
            } else {
                track.format=t.u32();
                // Original FUN_103128c0 + FUN_10313180: each nibble stores mode/order.
                for(unsigned c=0;c<7;++c) {
                    auto& channel=track.channels[c]; const auto nibble=track.format>>(4*c);
                    channel.mode=static_cast<uint8_t>(nibble&3); channel.order=static_cast<uint8_t>((nibble>>2)&3);
                    if(channel.mode<2) {
                        auto values=channel.mode==0?1u:track.keyCount; r.need(uint64_t(values)*4);
                        for(uint32_t k=0;k<values;++k) channel.values.push_back(r.f32());
                    } else if(channel.mode==2) {
                        auto segments=r.u16(); r.need(uint64_t(segments)*(1+4*(channel.order+1)));
                        for(uint32_t k=0;k<segments;++k) {
                            AnimationSegment segment; segment.span=r.u8();
                            for(unsigned a=0;a<=channel.order;++a) segment.coefficients.push_back(r.f32());
                            channel.segments.push_back(std::move(segment));
                        }
                    } else throw std::runtime_error("unsupported animation channel encoding");
                }
            }
            clip.tracks.push_back(std::move(track));
        }
        set.clips.push_back(std::move(clip));
    }
    r.end(); return set;
}
Bytes encodeAnimation(const AnimationSet& set) {
    Bytes b; append32(b,0x53414653); append32(b,set.version); append32(b,static_cast<uint32_t>(set.clips.size()));
    for(const auto& clip:set.clips) {
        b.insert(b.end(),clip.header.begin(),clip.header.end());
        for(const auto& track:clip.tracks) {
            b.insert(b.end(),track.header.begin(),track.header.end());
            if(set.version==1) { for(const auto& key:track.uncompressedKeys) for(auto f:key) appendFloat(b,f); }
            else for(const auto& channel:track.channels) {
                if(channel.mode<2) { for(auto f:channel.values) appendFloat(b,f); }
                else {
                    const auto n=channel.segments.size(); b.push_back(static_cast<uint8_t>(n)); b.push_back(static_cast<uint8_t>(n>>8));
                    for(const auto& s:channel.segments) {b.push_back(s.span); for(auto f:s.coefficients) appendFloat(b,f);}
                }
            }
        }
    }
    return b;
}
Bytes animationValues(const AnimationSet& set) {
    Bytes b;
    for(const auto& clip:set.clips) {
        appendDouble(b,clip.duration); append32(b,static_cast<uint32_t>(clip.tracks.size()));
        for(const auto& t:clip.tracks) {
            append32(b,t.boneId); appendDouble(b,t.keyInterval); append32(b,t.keyCount);
            if(set.version==1) {for(const auto& key:t.uncompressedKeys) for(auto f:key) appendFloat(b,f);}
            else {
                append32(b,t.format);
                for(const auto& c:t.channels) {
                    if(c.mode<2) {for(auto f:c.values) appendFloat(b,f);}
                    else {append32(b,static_cast<uint32_t>(c.segments.size())); for(const auto& s:c.segments) {b.push_back(s.span); for(auto f:s.coefficients) appendFloat(b,f);}}
                }
            }
        }
    }
    return b;
}
}
