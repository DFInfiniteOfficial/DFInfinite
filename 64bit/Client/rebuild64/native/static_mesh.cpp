#include "static_mesh.hpp"
#include <limits>

namespace df64 {
StaticMesh readStaticMesh(const Bytes& bytes) {
    // SF3DEngine FUN_1032cee0: 32-byte description, 76-byte materials + length-prefixed
    // texture names, D3DVERTEXELEMENT9 declarations, vertices, then 16/32-bit indices.
    BinaryReader r(bytes);
    const auto magic=r.u32();
    if ((magic!=0x454d4653 && magic!=0x4d414653) || r.u32()!=1) throw std::runtime_error("unsupported SFME/SFAM header/version");
    StaticMesh m;
    m.animated=magic==0x4d414653;
    m.vertexCount=r.u32(); m.indexCount=r.u32(); const auto elements=r.u32();
    m.fvf=r.u32(); m.stride=r.u32(); m.indexBits=r.u32(); m.kind=r.u32();
    const auto materials=r.u32();
    if (!m.vertexCount || !m.indexCount || m.indexCount%3 || m.stride<12 || m.stride>2048 ||
        (m.indexBits!=16 && m.indexBits!=32) || m.kind!=(m.animated?1u:0u) || !elements || elements>65)
        throw std::runtime_error("unsupported SFME layout");
    r.need(uint64_t(materials)*76+uint64_t(elements)*8+uint64_t(m.vertexCount)*m.stride+
           uint64_t(m.indexCount)*(m.indexBits/8));
    for (uint32_t i=0;i<materials;++i) {
        MeshMaterial mat; mat.properties=r.take(76); BinaryReader props(mat.properties);
        const auto textures=props.u32(); r.need(uint64_t(textures)*4);
        for (uint32_t j=0;j<textures;++j) {
            auto n=r.count(1); mat.textureNames.push_back(r.take(n));
        }
        m.materials.push_back(std::move(mat));
    }
    size_t positionOffset=std::numeric_limits<size_t>::max();
    const uint8_t widths[]={4,8,12,16,4,4,4,8,4,4,8,4,8,4,4,4,8};
    for (uint32_t i=0;i<elements;++i) {
        VertexElement e{r.u16(),r.u16(),r.u8(),r.u8(),r.u8(),r.u8()};
        if (i+1==elements) {
            if (e.stream!=0xff || e.type!=17) throw std::runtime_error("missing D3D declaration terminator");
        } else {
            if (e.stream!=0 || e.type>=17 || uint32_t(e.offset)+widths[e.type]>m.stride)
                throw std::runtime_error("invalid SFME vertex element");
            if (e.usage==0 && e.usageIndex==0) {
                if (e.type!=2 || e.method!=0 || positionOffset!=std::numeric_limits<size_t>::max())
                    throw std::runtime_error("unsupported SFME position declaration");
                positionOffset=e.offset;
            }
        }
        m.declaration.push_back(e);
    }
    if (positionOffset==std::numeric_limits<size_t>::max()) throw std::runtime_error("missing mesh position");
    const auto vertexSize=uint64_t(m.vertexCount)*m.stride;
    r.need(vertexSize+uint64_t(m.indexCount)*(m.indexBits/8));
    m.vertexBytes=r.take(static_cast<size_t>(vertexSize));
    m.positions.reserve(m.vertexCount);
    for (uint32_t i=0;i<m.vertexCount;++i) {
        const auto p=size_t(i)*m.stride+positionOffset;
        std::array<float,3> v{};
        std::memcpy(v.data(),m.vertexBytes.data()+p,12);
        for (auto f:v) if (!std::isfinite(f)) throw std::runtime_error("non-finite mesh position");
        m.positions.push_back(v);
    }
    m.indices.reserve(m.indexCount);
    for (uint32_t i=0;i<m.indexCount;++i) {
        auto index=m.indexBits==16 ? r.u16() : r.u32();
        if (index>=m.vertexCount) throw std::runtime_error("SFME index out of range");
        m.indices.push_back(index);
    }
    if(m.animated) {
        // Original FUN_10332e50: skin info (24), materials (28 + mappings), reference bones (100).
        for(auto& v:m.skinInfo) v=r.u32();
        r.need(uint64_t(m.skinInfo[4])*28+uint64_t(m.skinInfo[5])*100);
        for(uint32_t i=0;i<m.skinInfo[4];++i) {
            SkinMaterial sm; for(auto& v:sm.fields) v=r.u32();
            r.need(uint64_t(sm.fields[6])*8);
            for(uint32_t j=0;j<sm.fields[6];++j) sm.boneMapping.push_back({r.u32(),r.u32()});
            if(uint64_t(sm.fields[2])+sm.fields[3]>m.indexCount/3 ||
               uint64_t(sm.fields[4])+sm.fields[5]>m.vertexCount)
                throw std::runtime_error("skin material range exceeds mesh");
            m.skinMaterials.push_back(std::move(sm));
        }
        r.need(uint64_t(m.skinInfo[5])*100);
        for(uint32_t i=0;i<m.skinInfo[5];++i) {
            ReferenceBone bone; bone.nameBytes=r.take(64); bone.id=r.u32(); bone.parent=r.u32();
            if(bone.id!=i || bone.parent>=m.skinInfo[5]) throw std::runtime_error("invalid reference bone ID/parent");
            for(auto& f:bone.position) f=r.f32(); for(auto& f:bone.rotation) f=r.f32();
            m.bones.push_back(std::move(bone));
        }
        if(m.bones.empty() || m.bones.front().parent!=0) throw std::runtime_error("missing skeleton root");
        std::vector<uint8_t> visited(m.bones.size());
        for(size_t i=0;i<m.bones.size();++i) {
            size_t j=i;
            while(!visited[j]) {
                visited[j]=1;
                if(m.bones[j].parent==j) break;
                j=m.bones[j].parent;
            }
            if(visited[j]==1 && m.bones[j].parent!=j) throw std::runtime_error("cyclic skeleton hierarchy");
            j=i;
            while(visited[j]==1) {visited[j]=2; j=m.bones[j].parent;}
        }
    }
    r.end(); return m;
}
Bytes encodeStaticMesh(const StaticMesh& m) {
    Bytes out;
    for (auto x:{m.animated?0x4d414653u:0x454d4653u,1u,m.vertexCount,m.indexCount,static_cast<uint32_t>(m.declaration.size()),
                m.fvf,m.stride,m.indexBits,m.kind,static_cast<uint32_t>(m.materials.size())}) append32(out,x);
    for (const auto& mat:m.materials) {
        out.insert(out.end(),mat.properties.begin(),mat.properties.end());
        for (const auto& name:mat.textureNames) { append32(out,static_cast<uint32_t>(name.size())); out.insert(out.end(),name.begin(),name.end()); }
    }
    for (const auto& e:m.declaration) {
        append32(out,uint32_t(e.stream)|(uint32_t(e.offset)<<16));
        out.insert(out.end(),{e.type,e.method,e.usage,e.usageIndex});
    }
    out.insert(out.end(),m.vertexBytes.begin(),m.vertexBytes.end());
    for (auto x:m.indices) {
        if(m.indexBits==32) append32(out,x);
        else { out.push_back(static_cast<uint8_t>(x)); out.push_back(static_cast<uint8_t>(x>>8)); }
    }
    if(m.animated) {
        for(auto x:m.skinInfo) append32(out,x);
        for(const auto& sm:m.skinMaterials) {
            for(auto x:sm.fields) append32(out,x);
            for(const auto& pair:sm.boneMapping) {append32(out,pair[0]); append32(out,pair[1]);}
        }
        for(const auto& bone:m.bones) {
            out.insert(out.end(),bone.nameBytes.begin(),bone.nameBytes.end());
            append32(out,bone.id); append32(out,bone.parent);
            for(auto f:bone.position) appendFloat(out,f); for(auto f:bone.rotation) appendFloat(out,f);
        }
    }
    return out;
}
}
