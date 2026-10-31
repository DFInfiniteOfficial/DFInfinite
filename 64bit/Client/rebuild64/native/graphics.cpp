#include "graphics.hpp"
#include <limits>
#include <sstream>
namespace df64 {
void graphicsCheck(HRESULT result,const char* operation) {
    if(FAILED(result)) {std::ostringstream s;s<<operation<<" HRESULT=0x"<<std::hex<<static_cast<uint32_t>(result);throw std::runtime_error(s.str());}
}
GpuMesh uploadMesh(IDirect3DDevice9* device,const StaticMesh& m) {return uploadMesh(device,prepareMesh(m));}
GpuTexture uploadTexture(IDirect3DDevice9* device,const Texture& t) {return uploadTexture(device,prepareTexture(t));}
GpuMesh uploadMesh(IDirect3DDevice9* device,const render::MeshData& m) {
    render::validate(m);
    if(!device) throw std::runtime_error("null D3D9 device");
    GpuMesh gpu;gpu.stride=m.stride;gpu.vertexCount=m.vertexCount;gpu.indexCount=m.indexCount;gpu.indexBits=m.indexFormat==render::IndexFormat::UInt16?16:32;
    if(m.vertices.size()>std::numeric_limits<UINT>::max() || m.indices.size()>std::numeric_limits<UINT>::max())
        throw std::runtime_error("mesh exceeds D3D9 buffer size");
    graphicsCheck(device->CreateVertexBuffer(static_cast<UINT>(m.vertices.size()),0,0,D3DPOOL_MANAGED,&gpu.vertices,nullptr),"CreateVertexBuffer");
    void* data=nullptr;graphicsCheck(gpu.vertices->Lock(0,0,&data,0),"Lock vertices");
    std::memcpy(data,m.vertices.data(),m.vertices.size());graphicsCheck(gpu.vertices->Unlock(),"Unlock vertices");
    graphicsCheck(device->CreateIndexBuffer(static_cast<UINT>(m.indices.size()),0,gpu.indexBits==16?D3DFMT_INDEX16:D3DFMT_INDEX32,D3DPOOL_MANAGED,&gpu.indices,nullptr),"CreateIndexBuffer");
    graphicsCheck(gpu.indices->Lock(0,0,&data,0),"Lock indices");
    std::memcpy(data,m.indices.data(),m.indices.size());
    graphicsCheck(gpu.indices->Unlock(),"Unlock indices");
    std::vector<D3DVERTEXELEMENT9> declaration;
    for(const auto& e:m.attributes) {
        if(e.offset>65535) throw std::runtime_error("vertex offset exceeds D3D9 range");
        declaration.push_back({0,static_cast<WORD>(e.offset),static_cast<BYTE>(e.format),D3DDECLMETHOD_DEFAULT,static_cast<BYTE>(e.semantic),e.semanticIndex});
    }
    const D3DVERTEXELEMENT9 end=D3DDECL_END();declaration.push_back(end);
    graphicsCheck(device->CreateVertexDeclaration(declaration.data(),&gpu.declaration),"CreateVertexDeclaration");return gpu;
}
GpuTexture uploadTexture(IDirect3DDevice9* device,const render::TextureData& t) {
    render::validate(t);
    if(!device) throw std::runtime_error("null D3D9 device");
    if(t.color!=render::ColorEncoding::Unspecified) throw std::runtime_error("explicit color encoding needs D3D9 sampler integration");
    D3DFORMAT format=D3DFMT_UNKNOWN;
    switch(t.format) {
        case render::PixelFormat::Bgra8Unorm:format=D3DFMT_A8R8G8B8;break;
        case render::PixelFormat::BC1:format=D3DFMT_DXT1;break;
        case render::PixelFormat::BC2:format=t.alpha==render::AlphaEncoding::Premultiplied?D3DFMT_DXT2:D3DFMT_DXT3;break;
        case render::PixelFormat::BC3:format=t.alpha==render::AlphaEncoding::Premultiplied?D3DFMT_DXT4:D3DFMT_DXT5;break;
    }
    GpuTexture gpu;
    if(t.cube) {
        if(t.surfaces.size()!=size_t(t.mips)*6) throw std::runtime_error("GPU cubemap requires six original faces");
        graphicsCheck(device->CreateCubeTexture(t.width,t.mips,0,format,D3DPOOL_MANAGED,&gpu.cube,nullptr),"CreateCubeTexture");
    } else graphicsCheck(device->CreateTexture(t.width,t.height,t.mips,0,format,D3DPOOL_MANAGED,&gpu.texture,nullptr),"CreateTexture");
    for(const auto& s:t.surfaces) {
        D3DLOCKED_RECT lock{};
        graphicsCheck(t.cube?gpu.cube->LockRect(static_cast<D3DCUBEMAP_FACES>(s.face),s.mip,&lock,nullptr,0):gpu.texture->LockRect(s.mip,&lock,nullptr,0),"Lock texture");
        if(lock.Pitch<0 || static_cast<uint32_t>(lock.Pitch)<s.rowBytes) {
            if(t.cube) gpu.cube->UnlockRect(static_cast<D3DCUBEMAP_FACES>(s.face),s.mip);else gpu.texture->UnlockRect(s.mip);
            throw std::runtime_error("invalid D3D texture pitch");
        }
        for(uint32_t row=0;row<s.rows;++row) std::memcpy(static_cast<uint8_t*>(lock.pBits)+size_t(row)*lock.Pitch,s.bytes.data()+size_t(row)*s.rowBytes,s.rowBytes);
        graphicsCheck(t.cube?gpu.cube->UnlockRect(static_cast<D3DCUBEMAP_FACES>(s.face),s.mip):gpu.texture->UnlockRect(s.mip),"Unlock texture");
    }
    return gpu;
}
void verifyMeshUpload(const GpuMesh& gpu,const StaticMesh& m) {
    void* data=nullptr;graphicsCheck(gpu.vertices->Lock(0,0,&data,D3DLOCK_READONLY),"Read uploaded vertices");
    const bool same=std::memcmp(data,m.vertexBytes.data(),m.vertexBytes.size())==0;
    graphicsCheck(gpu.vertices->Unlock(),"Unlock read vertices");if(!same) throw std::runtime_error("uploaded vertex bytes differ");
    graphicsCheck(gpu.indices->Lock(0,0,&data,D3DLOCK_READONLY),"Read uploaded indices");
    bool equal=true;
    for(size_t i=0;i<m.indices.size();++i) if((m.indexBits==16?static_cast<uint16_t*>(data)[i]:static_cast<uint32_t*>(data)[i])!=m.indices[i]) equal=false;
    graphicsCheck(gpu.indices->Unlock(),"Unlock read indices");if(!equal) throw std::runtime_error("uploaded index values differ");
}
void verifyTextureUpload(const GpuTexture& gpu,const Texture& t) {
    for(const auto& s:t.surfaces) {
        D3DLOCKED_RECT lock{};
        graphicsCheck(t.cube?gpu.cube->LockRect(static_cast<D3DCUBEMAP_FACES>(s.face),s.mip,&lock,nullptr,D3DLOCK_READONLY):gpu.texture->LockRect(s.mip,&lock,nullptr,D3DLOCK_READONLY),"Read uploaded texture");
        bool equal=true;
        for(uint32_t row=0;row<s.rows;++row) if(std::memcmp(static_cast<const uint8_t*>(lock.pBits)+size_t(row)*lock.Pitch,s.data.data()+size_t(row)*s.rowBytes,s.rowBytes)!=0) equal=false;
        graphicsCheck(t.cube?gpu.cube->UnlockRect(static_cast<D3DCUBEMAP_FACES>(s.face),s.mip):gpu.texture->UnlockRect(s.mip),"Unlock read texture");
        if(!equal) throw std::runtime_error("uploaded texture bytes differ");
    }
}
}
