#include "original_geometry.hpp"
#include <stdexcept>
namespace df64::dx11 {
namespace {
void check(HRESULT status,const char* reason){if(FAILED(status))throw std::runtime_error(reason);}
const char* semantic(render::Semantic s){switch(s){
 case render::Semantic::Position:return "POSITION";case render::Semantic::Normal:return "NORMAL";case render::Semantic::TexCoord:return "TEXCOORD";case render::Semantic::Color:return "COLOR";
 case render::Semantic::BlendWeight:return "BLENDWEIGHT";case render::Semantic::BlendIndices:return "BLENDINDICES";case render::Semantic::Tangent:return "TANGENT";case render::Semantic::Binormal:return "BINORMAL";
 default:throw std::runtime_error("original mesh semantic not implemented");}}
DXGI_FORMAT format(render::VertexFormat f){switch(f){
 case render::VertexFormat::Float1:return DXGI_FORMAT_R32_FLOAT;case render::VertexFormat::Float2:return DXGI_FORMAT_R32G32_FLOAT;case render::VertexFormat::Float3:return DXGI_FORMAT_R32G32B32_FLOAT;case render::VertexFormat::Float4:return DXGI_FORMAT_R32G32B32A32_FLOAT;
 case render::VertexFormat::Bgra8Unorm:case render::VertexFormat::UByte4Unorm:return DXGI_FORMAT_R8G8B8A8_UNORM;
 case render::VertexFormat::Short2Snorm:return DXGI_FORMAT_R16G16_SNORM;case render::VertexFormat::Short4Snorm:return DXGI_FORMAT_R16G16B16A16_SNORM;
 case render::VertexFormat::UShort2Unorm:return DXGI_FORMAT_R16G16_UNORM;case render::VertexFormat::UShort4Unorm:return DXGI_FORMAT_R16G16B16A16_UNORM;
 case render::VertexFormat::Half2:return DXGI_FORMAT_R16G16_FLOAT;case render::VertexFormat::Half4:return DXGI_FORMAT_R16G16B16A16_FLOAT;
 default:throw std::runtime_error("original packed vertex conversion not implemented");}}
std::vector<D3D11_INPUT_ELEMENT_DESC> elementsOf(const render::MeshData& mesh){
 std::vector<D3D11_INPUT_ELEMENT_DESC> elements;for(const auto& a:mesh.attributes)elements.push_back({semantic(a.semantic),a.semanticIndex,format(a.format),0,a.offset,D3D11_INPUT_PER_VERTEX_DATA,0});return elements;
}
}
ComPtr<ID3D11InputLayout> originalInputLayout(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& shader){
 render::validate(mesh);const auto elements=elementsOf(mesh);ComPtr<ID3D11InputLayout> out;
 check(device.device()->CreateInputLayout(elements.data(),static_cast<UINT>(elements.size()),shader.data(),shader.size(),&out),"original DX11 vertex declaration");return out;
}
ComPtr<ID3D11InputLayout> originalInstancedInputLayout(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& shader,UINT registers){
 render::validate(mesh);auto elements=elementsOf(mesh);
 for(UINT i=0;i<registers;++i)elements.push_back({"DF64INSTANCE",i,DXGI_FORMAT_R32G32B32A32_FLOAT,1,i*16u,D3D11_INPUT_PER_INSTANCE_DATA,1});
 ComPtr<ID3D11InputLayout> out;check(device.device()->CreateInputLayout(elements.data(),static_cast<UINT>(elements.size()),shader.data(),shader.size(),&out),"instanced DX11 vertex declaration");return out;
}
OriginalMesh uploadOriginalMeshBuffers(Device& device,const render::MeshData& mesh){
 render::validate(mesh);OriginalMesh out;out.stride=mesh.stride;out.indexCount=mesh.indexCount;out.indexFormat=mesh.indexFormat==render::IndexFormat::UInt16?DXGI_FORMAT_R16_UINT:DXGI_FORMAT_R32_UINT;
 auto bytes=mesh.vertices;elementsOf(mesh);  // rejects unsupported formats/semantics before upload
 for(const auto& a:mesh.attributes){
  // D3DCOLOR fetch swizzles BGRA to RGBA. IA does not support BGRA8 on all DX11 devices.
  // Swizzle only the uploaded copy; original packed bytes and CPU consumers remain unchanged.
  if(a.format==render::VertexFormat::Bgra8Unorm)for(UINT i=0;i<mesh.vertexCount;++i)std::swap(bytes[static_cast<size_t>(i)*mesh.stride+a.offset],bytes[static_cast<size_t>(i)*mesh.stride+a.offset+2]);
 }
 const auto buffer=[&](const render::Buffer& data,UINT binding,ComPtr<ID3D11Buffer>& result){if(data.size()>UINT_MAX)throw std::runtime_error("original mesh exceeds DX11 buffer limit");D3D11_BUFFER_DESC desc{};desc.ByteWidth=static_cast<UINT>(data.size());desc.Usage=D3D11_USAGE_IMMUTABLE;desc.BindFlags=binding;D3D11_SUBRESOURCE_DATA initial{data.data(),0,0};check(device.device()->CreateBuffer(&desc,&initial,&result),"original DX11 mesh upload");};
 buffer(bytes,D3D11_BIND_VERTEX_BUFFER,out.vertices);buffer(mesh.indices,D3D11_BIND_INDEX_BUFFER,out.indices);return out;
}
OriginalMesh uploadOriginalMesh(Device& device,const render::MeshData& mesh,const std::vector<uint8_t>& shader){
 auto layout=originalInputLayout(device,mesh,shader);auto out=uploadOriginalMeshBuffers(device,mesh);out.layout=std::move(layout);return out;
}
void OriginalMesh::draw(ID3D11DeviceContext* context,UINT first,UINT count)const{draw(context,first,count,layout.Get());}
void OriginalMesh::draw(ID3D11DeviceContext* context,UINT first,UINT count,ID3D11InputLayout* explicitLayout)const{
 if(!context||!explicitLayout||uint64_t(first)+count>indexCount||!count||count%3)throw std::runtime_error("original DX11 draw bounds");
 context->IASetInputLayout(explicitLayout);context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);ID3D11Buffer* vertex=vertices.Get();const UINT offset=0;context->IASetVertexBuffers(0,1,&vertex,&stride,&offset);context->IASetIndexBuffer(indices.Get(),indexFormat,0);context->DrawIndexed(count,first,0);
}
ComPtr<ID3D11ShaderResourceView> uploadOriginalTexture(Device& device,const render::TextureData& data){
 render::validate(data);if(data.color==render::ColorEncoding::Srgb)throw std::runtime_error("original DX11 sRGB path not recovered");D3D11_TEXTURE2D_DESC desc{};desc.Width=data.width;desc.Height=data.height;desc.MipLevels=data.mips;desc.ArraySize=data.cube?6u:1u;desc.SampleDesc.Count=1;desc.Usage=D3D11_USAGE_IMMUTABLE;desc.BindFlags=D3D11_BIND_SHADER_RESOURCE;desc.MiscFlags=data.cube?D3D11_RESOURCE_MISC_TEXTURECUBE:0;
 switch(data.format){case render::PixelFormat::Bgra8Unorm:desc.Format=DXGI_FORMAT_B8G8R8A8_UNORM;break;case render::PixelFormat::BC1:desc.Format=DXGI_FORMAT_BC1_UNORM;break;case render::PixelFormat::BC2:desc.Format=DXGI_FORMAT_BC2_UNORM;break;case render::PixelFormat::BC3:desc.Format=DXGI_FORMAT_BC3_UNORM;break;default:throw std::runtime_error("original DX11 texture format");}
 std::vector<D3D11_SUBRESOURCE_DATA> levels(static_cast<size_t>(data.mips)*desc.ArraySize);for(const auto& surface:data.surfaces)levels[static_cast<size_t>(surface.face)*data.mips+surface.mip]={surface.bytes.data(),surface.rowBytes,0};
 ComPtr<ID3D11Texture2D> texture;check(device.device()->CreateTexture2D(&desc,levels.data(),&texture),"original DX11 texture upload");ComPtr<ID3D11ShaderResourceView> out;check(device.device()->CreateShaderResourceView(texture.Get(),nullptr,&out),"original DX11 texture view");return out;
}
}
