#pragma once
#include <cstdint>
#include <vector>
// This public rendering contract intentionally includes no Windows/DirectX headers.
namespace df64::render {
using Buffer=std::vector<uint8_t>;
enum class VertexFormat { Float1,Float2,Float3,Float4,Bgra8Unorm,UByte4,Short2,Short4,
    UByte4Unorm,Short2Snorm,Short4Snorm,UShort2Unorm,UShort4Unorm,UDec3,Dec3Snorm,Half2,Half4 };
enum class Semantic { Position,BlendWeight,BlendIndices,Normal,PointSize,TexCoord,Tangent,
    Binormal,TessFactor,PositionTransformed,Color,Fog,Depth,Sample };
enum class IndexFormat { UInt16,UInt32 };
struct Attribute { uint32_t offset=0; VertexFormat format{}; Semantic semantic{}; uint8_t semanticIndex=0; };
struct MeshData {
    uint32_t vertexCount=0,indexCount=0,stride=0;
    IndexFormat indexFormat=IndexFormat::UInt16;
    std::vector<Attribute> attributes;
    Buffer vertices,indices;
};
enum class PixelFormat { Bgra8Unorm,BC1,BC2,BC3 };
enum class AlphaEncoding { Straight,Premultiplied };
// Authored legacy bytes have no explicit sRGB metadata. Do not silently reinterpret them.
enum class ColorEncoding { Unspecified,Linear,Srgb };
struct Surface { uint32_t face=0,mip=0,width=0,height=0,rowBytes=0,rows=0; Buffer bytes; };
struct TextureData {
    uint32_t width=0,height=0,mips=0;
    bool cube=false;
    PixelFormat format=PixelFormat::Bgra8Unorm;
    AlphaEncoding alpha=AlphaEncoding::Straight;
    ColorEncoding color=ColorEncoding::Unspecified;
    std::vector<Surface> surfaces;
};
void validate(const MeshData& mesh);
void validate(const TextureData& texture);
}
