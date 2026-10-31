#include "collision.hpp"
namespace df64 {
CollisionMesh readCollision(const Bytes& bytes,bool navigation) {
    BinaryReader r(bytes); CollisionMesh m; m.navigation=navigation;
    if(navigation && r.u32()!=1) throw std::runtime_error("unsupported navmesh version");
    if(r.u8()!=0xc5) throw std::runtime_error("not an AABB collision scheme");
    m.flags=r.u8(); m.reserved=r.u8();
    if((m.flags!=0x0c && m.flags!=0x2c) || m.reserved!=0) throw std::runtime_error("unsupported AABB flags");
    auto n=r.count(32); m.nodes.reserve(n);
    for(uint32_t i=0;i<n;++i) {
        AabbNode node{};
        for(auto& f:node.box) f=r.f32();
        for(size_t k=0;k<3;++k) if(node.box[k]>node.box[k+3]) throw std::runtime_error("inverted AABB");
        node.first=r.u32(); node.count=r.u32(); m.nodes.push_back(node);
    }
    auto items=r.count(4); m.items.reserve(items);
    for(uint32_t i=0;i<items;++i) {
        auto v=r.u32(); if(v%3) throw std::runtime_error("unaligned AABB triangle offset"); m.items.push_back(v);
    }
    for(size_t i=0;i<m.nodes.size();++i) {
        const auto& node=m.nodes[i];
        if(node.count==0 ? (node.first<=i || uint64_t(node.first)+1>=m.nodes.size()) :
                          (uint64_t(node.first)+node.count>m.items.size()))
            throw std::runtime_error("invalid AABB node span");
    }
    m.ownsGeometry=navigation || m.flags==0x2c;
    if(m.ownsGeometry) {
        auto ni=r.count(4); if(ni%3) throw std::runtime_error("non-triangular collision indices");
        m.indices.reserve(ni); for(uint32_t i=0;i<ni;++i) m.indices.push_back(r.u32());
        auto nv=r.count(12); m.vertices.reserve(nv);
        for(uint32_t i=0;i<nv;++i) m.vertices.push_back({r.f32(),r.f32(),r.f32()});
        auto na=r.count(4); if(na!=ni) throw std::runtime_error("collision adjacency size mismatch");
        m.adjacency.reserve(na);
        for(uint32_t i=0;i<na;++i) {
            auto v=r.u32(); if(v!=0xffffffff && (v%3 || v>=ni)) throw std::runtime_error("invalid adjacency offset");
            m.adjacency.push_back(v);
        }
        for(auto ix:m.indices) if(ix>=nv) throw std::runtime_error("collision vertex index out of range");
        for(auto ix:m.items) if(ix>=ni) throw std::runtime_error("AABB item outside geometry");
    }
    r.end(); return m;
}
Bytes encodeCollision(const CollisionMesh& m) {
    Bytes b; if(m.navigation) append32(b,1);
    b.insert(b.end(),{0xc5,m.flags,m.reserved}); append32(b,static_cast<uint32_t>(m.nodes.size()));
    for(const auto& node:m.nodes) {
        for(auto f:node.box) appendFloat(b,f);
        append32(b,node.first); append32(b,node.count);
    }
    append32(b,static_cast<uint32_t>(m.items.size())); for(auto x:m.items) append32(b,x);
    if(m.ownsGeometry) {
        append32(b,static_cast<uint32_t>(m.indices.size())); for(auto x:m.indices) append32(b,x);
        append32(b,static_cast<uint32_t>(m.vertices.size())); for(const auto& v:m.vertices) for(auto f:v) appendFloat(b,f);
        append32(b,static_cast<uint32_t>(m.adjacency.size())); for(auto x:m.adjacency) append32(b,x);
    }
    return b;
}
}
