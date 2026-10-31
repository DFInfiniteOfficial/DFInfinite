#include "level.hpp"
namespace df64 {
Level readLevel(const Bytes& bytes) {
    BinaryReader r(bytes);
    if(r.u32()!=0x564c4653 || r.u32()!=1) throw std::runtime_error("unsupported SFLV header/version");
    Level level; for(auto& f:level.center) f=r.f32(); level.radius=r.f32();
    if(level.radius<0) throw std::runtime_error("negative level radius");
    auto count=r.count(37);
    for(uint32_t i=0;i<count;++i) {
        LevelObject object; object.guid=r.u32(); object.space=r.u32(); object.flags=r.u8();
        for(auto& f:object.position) f=r.f32(); for(auto& f:object.rotation) f=r.f32();
        object.typeId=r.u32(); level.objects.push_back(object);
    }
    count=r.count(12);
    for(uint32_t i=0;i<count;++i) level.slots.push_back({r.u32(),r.u32(),r.u32()});
    count=r.count(32);
    for(uint32_t i=0;i<count;++i) {
        AabbNode node{}; for(auto& f:node.box) f=r.f32(); node.first=r.u32(); node.count=r.u32();
        for(size_t k=0;k<3;++k) if(node.box[k]>node.box[k+3]) throw std::runtime_error("inverted level AABB");
        level.nodes.push_back(node);
    }
    count=r.count(4); for(uint32_t i=0;i<count;++i) level.items.push_back(r.u32());
    for(size_t i=0;i<level.nodes.size();++i) {
        const auto& node=level.nodes[i];
        if(node.count==0 ? (node.first<=i || uint64_t(node.first)+1>=level.nodes.size()) :
                          (uint64_t(node.first)+node.count>level.items.size()))
            throw std::runtime_error("invalid level tree span");
    }
    for(const auto& slot:level.slots) if(slot[2]>=level.items.size()) throw std::runtime_error("level slot out of range");
    r.end(); return level;
}
Bytes encodeLevel(const Level& l) {
    Bytes b; append32(b,0x564c4653); append32(b,1);
    for(auto f:l.center) appendFloat(b,f); appendFloat(b,l.radius); append32(b,static_cast<uint32_t>(l.objects.size()));
    for(const auto& o:l.objects) {
        append32(b,o.guid); append32(b,o.space); b.push_back(o.flags);
        for(auto f:o.position) appendFloat(b,f); for(auto f:o.rotation) appendFloat(b,f); append32(b,o.typeId);
    }
    append32(b,static_cast<uint32_t>(l.slots.size())); for(const auto& slot:l.slots) for(auto i:slot) append32(b,i);
    append32(b,static_cast<uint32_t>(l.nodes.size()));
    for(const auto& node:l.nodes) {for(auto f:node.box) appendFloat(b,f); append32(b,node.first);append32(b,node.count);}
    append32(b,static_cast<uint32_t>(l.items.size())); for(auto i:l.items) append32(b,i);
    return b;
}
}
