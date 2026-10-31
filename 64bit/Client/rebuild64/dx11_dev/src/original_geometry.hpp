#pragma once
#include "device.hpp"
#include "render_data.hpp"
namespace df64::dx11 {
struct OriginalMesh {
 ComPtr<ID3D11Buffer> vertices,indices;
 ComPtr<ID3D11InputLayout> layout;
 UINT stride=0,indexCount=0;
 DXGI_FORMAT indexFormat{};
 void draw(ID3D11DeviceContext* context,UINT firstIndex,UINT count)const;
 // Same buffers with an explicit layout (one shared mesh drawn by several vertex-shader signatures).
 void draw(ID3D11DeviceContext* context,UINT firstIndex,UINT count,ID3D11InputLayout* explicitLayout)const;
};
OriginalMesh uploadOriginalMesh(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& vertexShader);
// Buffers only (layout empty). Pair with originalInputLayout per vertex-shader input signature.
OriginalMesh uploadOriginalMeshBuffers(Device& device,const render::MeshData& mesh);
ComPtr<ID3D11InputLayout> originalInputLayout(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& vertexShader);
// PERF P5: the same per-vertex elements (slot 0) + `registers` float4 per-instance elements DF64INSTANCE0..n-1 in slot 1
// (dx11_dev/compile_instanced_effects.py DF64InstancedVertex).
ComPtr<ID3D11InputLayout> originalInstancedInputLayout(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& vertexShader,UINT registers);
ComPtr<ID3D11ShaderResourceView> uploadOriginalTexture(Device& device,const render::TextureData& texture);
}
