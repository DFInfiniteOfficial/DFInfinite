#pragma once
#include "render_device.hpp"
#include <array>
namespace df64::render {
// Logical programs are mapped to backend shaders, never exposed as DX bytecode.
// This first program accepts clip-space POSITION float3 and TEXCOORD0 float2.
enum class ShaderProgram { ClipSpaceTextured,WorldTextured };
struct ShaderDesc { ShaderProgram program=ShaderProgram::ClipSpaceTextured; };
class ShaderResource { public:virtual ~ShaderResource()=default; };
class MaterialResource { public:virtual ~MaterialResource()=default; };
enum class Filter { Nearest,Linear };
enum class Address { Clamp,Repeat };
enum class Blend { Opaque,StraightAlpha,PremultipliedAlpha,Additive };
struct MaterialDesc {
    std::shared_ptr<const ShaderResource> shader;
    std::shared_ptr<const TextureResource> texture;
    std::array<float,4> tint{1,1,1,1};
    Filter filter=Filter::Nearest;
    Address address=Address::Clamp;
    Blend blend=Blend::Opaque;
};
struct DrawCommand {
    std::shared_ptr<const MeshResource> mesh;
    std::shared_ptr<const MaterialResource> material;
    uint32_t firstIndex=0,indexCount=0; // triangle list, no implicit primitive expansion
    // Row-major matrix, row-vector convention: clip = position * worldViewProjection.
    std::array<float,16> worldViewProjection{1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
};
struct RenderPass {
    uint32_t width=0,height=0;
    bool clear=true;
    std::array<float,4> clearColor{0,0,0,0}; // linear RGBA values
    std::vector<DrawCommand> draws; // owning resource references, original submission order
};
void validate(const MaterialDesc& material);
void validate(const RenderPass& pass);
class DrawDevice:public ResourceUploader {
public:
    virtual std::unique_ptr<ShaderResource> createShader(const ShaderDesc& description)=0;
    virtual std::unique_ptr<MaterialResource> createMaterial(const MaterialDesc& description)=0;
    // Synchronous execution to the backend's selected target. No presentation.
    // Later asynchronous backends must retain resource references until completion.
    virtual void submit(const RenderPass& pass)=0;
};
}
