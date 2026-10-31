#pragma once
#include <windows.h>
#include <d3d9.h>
#include <wrl/client.h>
#include "static_mesh.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "render_device.hpp"
#include "render_commands.hpp"
namespace df64 {
template<class T> using ComPtr=Microsoft::WRL::ComPtr<T>;
void graphicsCheck(HRESULT result,const char* operation);
struct GpuMesh {
    ComPtr<IDirect3DVertexBuffer9> vertices;
    ComPtr<IDirect3DIndexBuffer9> indices;
    ComPtr<IDirect3DVertexDeclaration9> declaration;
    uint32_t stride=0,vertexCount=0,indexCount=0,indexBits=0;
};
struct GpuTexture {
    ComPtr<IDirect3DTexture9> texture;
    ComPtr<IDirect3DCubeTexture9> cube;
    IDirect3DBaseTexture9* base() const {return texture?static_cast<IDirect3DBaseTexture9*>(texture.Get()):static_cast<IDirect3DBaseTexture9*>(cube.Get());}
};
GpuMesh uploadMesh(IDirect3DDevice9* device,const StaticMesh& mesh);
GpuTexture uploadTexture(IDirect3DDevice9* device,const Texture& texture);
GpuMesh uploadMesh(IDirect3DDevice9* device,const render::MeshData& mesh);
GpuTexture uploadTexture(IDirect3DDevice9* device,const render::TextureData& texture);
void verifyMeshUpload(const GpuMesh& gpu,const StaticMesh& mesh);
void verifyTextureUpload(const GpuTexture& gpu,const Texture& texture);
std::unique_ptr<render::ResourceUploader> createD3D9Uploader(IDirect3DDevice9* device);
std::unique_ptr<render::DrawDevice> createD3D9DrawDevice(IDirect3DDevice9* device);
}
