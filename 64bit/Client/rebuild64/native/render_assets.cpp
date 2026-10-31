#include "render_assets.hpp"
#include <set>
namespace df64::render {
void validate(const MeshData& m) {
    const uint32_t indexBytes=m.indexFormat==IndexFormat::UInt16?2:4;
    if(m.indexFormat!=IndexFormat::UInt16 && m.indexFormat!=IndexFormat::UInt32) throw std::runtime_error("unknown index format");
    if(!m.vertexCount || !m.indexCount || !m.stride || m.attributes.empty() ||
       m.vertices.size()!=uint64_t(m.vertexCount)*m.stride || m.indices.size()!=uint64_t(m.indexCount)*indexBytes)
        throw std::runtime_error("invalid mesh upload sizes");
    constexpr uint32_t sizes[]={4,8,12,16,4,4,4,8,4,4,8,4,8,4,4,4,8};
    std::set<unsigned> semantics;
    for(const auto& a:m.attributes) {
        const auto f=static_cast<unsigned>(a.format),s=static_cast<unsigned>(a.semantic);
        if(f>=17 || s>=14 || uint64_t(a.offset)+sizes[f]>m.stride ||
           !semantics.insert(s*256+a.semanticIndex).second) throw std::runtime_error("invalid vertex attribute");
    }
    for(size_t p=0;p<m.indices.size();p+=indexBytes) {
        uint32_t index=0;for(uint32_t j=0;j<indexBytes;++j) index|=uint32_t(m.indices[p+j])<<(8*j);
        if(index>=m.vertexCount) throw std::runtime_error("upload index exceeds vertices");
    }
}
void validate(const TextureData& t) {
    if(!t.width || !t.height || !t.mips || (t.cube && t.width!=t.height) ||
       t.surfaces.size()!=uint64_t(t.mips)*(t.cube?6:1)) throw std::runtime_error("invalid texture upload shape");
    uint32_t maxMips=1;for(auto n=t.width>t.height?t.width:t.height;n>1;n>>=1) ++maxMips;
    if(t.mips>maxMips || static_cast<unsigned>(t.format)>3 || static_cast<unsigned>(t.alpha)>1 || static_cast<unsigned>(t.color)>2)
        throw std::runtime_error("invalid texture upload format");
    std::set<uint64_t> seen;
    for(const auto& s:t.surfaces) {
        if(s.face>=(t.cube?6u:1u) || s.mip>=t.mips || !seen.insert(uint64_t(s.face)*t.mips+s.mip).second)
            throw std::runtime_error("duplicate or invalid texture subresource");
        const auto w=(t.width>>s.mip)?t.width>>s.mip:1,h=(t.height>>s.mip)?t.height>>s.mip:1;
        const uint64_t row=t.format==PixelFormat::Bgra8Unorm?uint64_t(w)*4:((uint64_t(w)+3)/4)*(t.format==PixelFormat::BC1?8:16);
        const uint64_t rows=t.format==PixelFormat::Bgra8Unorm?h:(uint64_t(h)+3)/4;
        if(s.width!=w || s.height!=h || s.rowBytes!=row || s.rows!=rows || s.bytes.size()!=row*rows)
            throw std::runtime_error("invalid texture upload payload");
    }
}
}
namespace df64 {
render::MeshData prepareTerrain(const Terrain& terrain) {
    if(terrain.vertices.size()>UINT32_MAX || terrain.indices.size()>UINT32_MAX)throw std::runtime_error("terrain upload count overflow");
    render::MeshData out;out.vertexCount=static_cast<uint32_t>(terrain.vertices.size());out.indexCount=static_cast<uint32_t>(terrain.indices.size());out.stride=32;out.indexFormat=render::IndexFormat::UInt32;
    // Original middleware 01354FF2-01355076: type 4 (D3DCOLOR), TEXCOORD0/1.
    // The second packed word's historical reader name 'blendIndices' does not imply integer GPU indices.
    out.attributes={{0,render::VertexFormat::Float3,render::Semantic::Position,0},
        {12,render::VertexFormat::Float3,render::Semantic::Normal,0},
        {24,render::VertexFormat::Bgra8Unorm,render::Semantic::TexCoord,0},
        {28,render::VertexFormat::Bgra8Unorm,render::Semantic::TexCoord,1}};
    for(const auto& v:terrain.vertices){for(auto f:v.position)appendFloat(out.vertices,f);for(auto f:v.normal)appendFloat(out.vertices,f);append32(out.vertices,v.blendWeights);append32(out.vertices,v.blendIndices);}
    for(auto i:terrain.indices)append32(out.indices,i);
    render::validate(out);return out;
}
render::MeshData prepareMesh(const StaticMesh& m) {
    render::MeshData out;out.vertexCount=m.vertexCount;out.indexCount=m.indexCount;out.stride=m.stride;out.vertices=m.vertexBytes;
    if(m.indexBits!=16 && m.indexBits!=32) throw std::runtime_error("unsupported asset index width");
    out.indexFormat=m.indexBits==16?render::IndexFormat::UInt16:render::IndexFormat::UInt32;
    bool end=false;
    for(const auto& e:m.declaration) {
        if(end) throw std::runtime_error("vertex declaration after terminator");
        if(e.stream==255 && e.type==17) {end=true;continue;}
        if(e.stream!=0 || e.method!=0 || e.type>16 || e.usage>13) throw std::runtime_error("unsupported legacy vertex declaration");
        out.attributes.push_back({e.offset,static_cast<render::VertexFormat>(e.type),static_cast<render::Semantic>(e.usage),e.usageIndex});
    }
    if(!end || m.indices.size()!=m.indexCount) throw std::runtime_error("invalid asset mesh declaration/count");
    for(auto i:m.indices) {
        if(m.indexBits==16 && i>65535) throw std::runtime_error("16-bit index overflow");
        for(unsigned k=0;k<m.indexBits/8;++k) out.indices.push_back(static_cast<uint8_t>(i>>(8*k)));
    }
    render::validate(out);return out;
}
render::TextureData prepareTexture(const Texture& t) {
    render::TextureData out;out.width=t.width;out.height=t.height;out.mips=t.mips;out.cube=t.cube;
    switch(t.format) {
        case 21:out.format=render::PixelFormat::Bgra8Unorm;break;
        case 0x31545844:out.format=render::PixelFormat::BC1;break;
        case 0x32545844:out.alpha=render::AlphaEncoding::Premultiplied;[[fallthrough]];
        case 0x33545844:out.format=render::PixelFormat::BC2;break;
        case 0x34545844:out.alpha=render::AlphaEncoding::Premultiplied;[[fallthrough]];
        case 0x35545844:out.format=render::PixelFormat::BC3;break;
        default:throw std::runtime_error("unsupported asset texture format");
    }
    for(const auto& s:t.surfaces) out.surfaces.push_back({s.face,s.mip,s.width,s.height,s.rowBytes,s.rows,s.data});
    render::validate(out);return out;
}
}
