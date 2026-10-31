#include "render_commands.hpp"
#include <cstring>
#ifdef _WINDOWS_
#error Scene submission must not depend on Windows headers
#endif
namespace df64 {
render::RenderPass makePortableTestPass(render::DrawDevice& device,render::ShaderProgram program,std::array<float,4> tint,render::Blend blend) {
    render::MeshData mesh;mesh.vertexCount=4;mesh.indexCount=6;mesh.stride=20;
    mesh.attributes={{0,render::VertexFormat::Float3,render::Semantic::Position,0},
                     {12,render::VertexFormat::Float2,render::Semantic::TexCoord,0}};
    const float vertices[]={-1,1,0,0,0, 1,1,0,1,0, -1,-1,0,0,1, 1,-1,0,1,1};
    mesh.vertices.resize(sizeof(vertices));std::memcpy(mesh.vertices.data(),vertices,sizeof(vertices));
    mesh.indices={0,0,1,0,2,0,2,0,1,0,3,0};
    render::TextureData texture;texture.width=2;texture.height=2;texture.mips=1;
    texture.surfaces={{0,0,2,2,8,2,{0,0,255,255, 0,255,0,255, 255,0,0,255, 255,255,255,255}}};
    render::MaterialDesc material;material.shader=device.createShader({program});material.texture=device.createTexture(texture);material.tint=tint;
    material.blend=blend;
    render::RenderPass pass;pass.width=32;pass.height=32;
    // Deliberately split the quad into two indexed draws sharing resources.
    std::shared_ptr<const render::MeshResource> geometry=device.createMesh(mesh);
    std::shared_ptr<const render::MaterialResource> surface=device.createMaterial(material);
    pass.draws={{geometry,surface,0,3},{geometry,surface,3,3}};
    return pass; // packets/descriptors are gone; command references own the resources
}
}
