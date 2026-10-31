#include "draw.hpp"
#include <d3dcompiler.h>
#include <cfloat>
#include <cstring>
#include <stdexcept>
namespace df64::dx11 {
namespace {
using Owner=std::shared_ptr<const int>;
void check(HRESULT hr,const char* why){if(FAILED(hr))throw std::runtime_error(why);}
struct Mesh final:render::MeshResource{Owner owner;ComPtr<ID3D11Buffer> vertices,indices;ComPtr<ID3D11InputLayout> layout;UINT stride=0,count=0;DXGI_FORMAT format{};};
struct Texture final:render::TextureResource{Owner owner;ComPtr<ID3D11ShaderResourceView> view;bool cube=false;};
struct Shader final:render::ShaderResource{Owner owner;ComPtr<ID3D11VertexShader> vertex;ComPtr<ID3D11PixelShader> pixel;ComPtr<ID3DBlob> bytecode;};
struct Material final:render::MaterialResource{Owner owner;render::MaterialDesc desc;ComPtr<ID3D11SamplerState> sampler;ComPtr<ID3D11BlendState> blend;};
template<class T,class Base>const T& owned(const Base* base,const Owner& owner){const auto* value=dynamic_cast<const T*>(base);if(!value||value->owner!=owner)throw std::runtime_error("foreign DX11 resource");return *value;}
constexpr char program[]=R"(
cbuffer DrawConstants:register(b0){row_major float4x4 worldViewProjection;float4 tint;};
struct Input{float3 position:POSITION0;float2 uv:TEXCOORD0;};
struct Output{float4 position:SV_Position;float2 uv:TEXCOORD0;};
Output clipMain(Input i){Output o;o.position=float4(i.position,1);o.uv=i.uv;return o;}
Output worldMain(Input i){Output o;o.position=mul(float4(i.position,1),worldViewProjection);o.uv=i.uv;return o;}
Texture2D colorTexture:register(t0);SamplerState colorSampler:register(s0);
float4 pixelMain(Output i):SV_Target{return colorTexture.Sample(colorSampler,i.uv)*tint;}
)";
ComPtr<ID3DBlob> compile(const char* entry,const char* profile){ComPtr<ID3DBlob> code,errors;
 const auto hr=D3DCompile(program,sizeof(program)-1,"DF64 DX11 portable utility",nullptr,nullptr,entry,profile,D3DCOMPILE_ENABLE_STRICTNESS,0,&code,&errors);
 if(FAILED(hr))throw std::runtime_error(errors?std::string(static_cast<const char*>(errors->GetBufferPointer()),errors->GetBufferSize()):"DX11 utility compilation failed");return code;}
struct alignas(16) Constants{std::array<float,16> matrix;std::array<float,4> tint;};
class DrawAdapter final:public render::DrawDevice{
 Device& host_;Owner owner_=std::make_shared<const int>(0);
 ComPtr<ID3D11DeviceContext> deferred_;ComPtr<ID3D11Buffer> constants_;
 ComPtr<ID3D11RasterizerState> raster_;ComPtr<ID3D11DepthStencilState> depth_;
 std::array<Shader,2> shaders_;
 const Shader& shader(render::ShaderProgram programId){const auto n=static_cast<unsigned>(programId);if(n>=shaders_.size())throw std::runtime_error("unknown DX11 utility program");
  auto& out=shaders_[n];if(!out.vertex){out.owner=owner_;out.bytecode=compile(n?"worldMain":"clipMain","vs_5_0");auto pixel=compile("pixelMain","ps_5_0");
   check(host_.device()->CreateVertexShader(out.bytecode->GetBufferPointer(),out.bytecode->GetBufferSize(),nullptr,&out.vertex),"DX11 vertex shader");
   check(host_.device()->CreatePixelShader(pixel->GetBufferPointer(),pixel->GetBufferSize(),nullptr,&out.pixel),"DX11 pixel shader");}return out;}
public:
 explicit DrawAdapter(Device& host):host_(host){
  check(host.device()->CreateDeferredContext(0,&deferred_),"DX11 deferred context");
  D3D11_BUFFER_DESC buffer{};buffer.ByteWidth=sizeof(Constants);buffer.Usage=D3D11_USAGE_DEFAULT;buffer.BindFlags=D3D11_BIND_CONSTANT_BUFFER;
  check(host.device()->CreateBuffer(&buffer,nullptr,&constants_),"DX11 constants");
  D3D11_RASTERIZER_DESC raster{};raster.FillMode=D3D11_FILL_SOLID;raster.CullMode=D3D11_CULL_NONE;raster.DepthClipEnable=TRUE;
  check(host.device()->CreateRasterizerState(&raster,&raster_),"DX11 rasterizer");
  D3D11_DEPTH_STENCIL_DESC depth{};depth.DepthEnable=FALSE;depth.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;depth.DepthFunc=D3D11_COMPARISON_ALWAYS;
  check(host.device()->CreateDepthStencilState(&depth,&depth_),"DX11 depth state");
 }
 std::unique_ptr<render::MeshResource> createMesh(const render::MeshData& data)override{
  render::validate(data);auto out=std::make_unique<Mesh>();out->owner=owner_;out->stride=data.stride;out->count=data.indexCount;out->format=data.indexFormat==render::IndexFormat::UInt16?DXGI_FORMAT_R16_UINT:DXGI_FORMAT_R32_UINT;
  const auto buffer=[&](const render::Buffer& bytes,UINT bind,ComPtr<ID3D11Buffer>& result){if(bytes.size()>UINT_MAX)throw std::runtime_error("DX11 buffer exceeds UINT");D3D11_BUFFER_DESC desc{};desc.ByteWidth=static_cast<UINT>(bytes.size());desc.Usage=D3D11_USAGE_IMMUTABLE;desc.BindFlags=bind;D3D11_SUBRESOURCE_DATA initial{bytes.data(),0,0};check(host_.device()->CreateBuffer(&desc,&initial,&result),"DX11 mesh buffer");};
  buffer(data.vertices,D3D11_BIND_VERTEX_BUFFER,out->vertices);buffer(data.indices,D3D11_BIND_INDEX_BUFFER,out->indices);
  std::vector<D3D11_INPUT_ELEMENT_DESC> elements;
  for(const auto& a:data.attributes){if(a.semanticIndex)continue;
   if(a.semantic==render::Semantic::Position&&a.format==render::VertexFormat::Float3)elements.push_back({"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,a.offset,D3D11_INPUT_PER_VERTEX_DATA,0});
   if(a.semantic==render::Semantic::TexCoord&&a.format==render::VertexFormat::Float2)elements.push_back({"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,a.offset,D3D11_INPUT_PER_VERTEX_DATA,0});}
  if(elements.size()==2){const auto& code=shader(render::ShaderProgram::ClipSpaceTextured).bytecode;check(host_.device()->CreateInputLayout(elements.data(),2,code->GetBufferPointer(),code->GetBufferSize(),&out->layout),"DX11 utility layout");}
  return out;
 }
 std::unique_ptr<render::TextureResource> createTexture(const render::TextureData& data)override{
  render::validate(data);if(data.color==render::ColorEncoding::Srgb)throw std::runtime_error("explicit sRGB utility path not recovered");
  auto out=std::make_unique<Texture>();out->owner=owner_;out->cube=data.cube;
  D3D11_TEXTURE2D_DESC desc{};desc.Width=data.width;desc.Height=data.height;desc.MipLevels=data.mips;desc.ArraySize=data.cube?6u:1u;desc.SampleDesc.Count=1;desc.Usage=D3D11_USAGE_IMMUTABLE;desc.BindFlags=D3D11_BIND_SHADER_RESOURCE;desc.MiscFlags=data.cube?D3D11_RESOURCE_MISC_TEXTURECUBE:0;
  switch(data.format){case render::PixelFormat::Bgra8Unorm:desc.Format=DXGI_FORMAT_B8G8R8A8_UNORM;break;case render::PixelFormat::BC1:desc.Format=DXGI_FORMAT_BC1_UNORM;break;case render::PixelFormat::BC2:desc.Format=DXGI_FORMAT_BC2_UNORM;break;case render::PixelFormat::BC3:desc.Format=DXGI_FORMAT_BC3_UNORM;break;default:throw std::runtime_error("unknown DX11 texture format");}
  std::vector<D3D11_SUBRESOURCE_DATA> levels(static_cast<size_t>(desc.MipLevels)*desc.ArraySize);
  for(const auto& surface:data.surfaces)levels[static_cast<size_t>(surface.face)*data.mips+surface.mip]={surface.bytes.data(),surface.rowBytes,0};
  ComPtr<ID3D11Texture2D> texture;check(host_.device()->CreateTexture2D(&desc,levels.data(),&texture),"DX11 authored texture upload");
  check(host_.device()->CreateShaderResourceView(texture.Get(),nullptr,&out->view),"DX11 texture view");return out;
 }
 std::unique_ptr<render::ShaderResource> createShader(const render::ShaderDesc& data)override{return std::make_unique<Shader>(shader(data.program));}
 std::unique_ptr<render::MaterialResource> createMaterial(const render::MaterialDesc& data)override{
  render::validate(data);owned<Shader>(data.shader.get(),owner_);if(owned<Texture>(data.texture.get(),owner_).cube)throw std::runtime_error("DX11 utility shader requires 2D texture");
  auto out=std::make_unique<Material>();out->owner=owner_;out->desc=data;
  D3D11_SAMPLER_DESC sampler{};sampler.Filter=data.filter==render::Filter::Nearest?D3D11_FILTER_MIN_MAG_MIP_POINT:D3D11_FILTER_MIN_MAG_LINEAR_MIP_POINT;
  sampler.AddressU=sampler.AddressV=sampler.AddressW=data.address==render::Address::Clamp?D3D11_TEXTURE_ADDRESS_CLAMP:D3D11_TEXTURE_ADDRESS_WRAP;sampler.ComparisonFunc=D3D11_COMPARISON_NEVER;sampler.MaxLOD=0;sampler.MaxAnisotropy=1;
  check(host_.device()->CreateSamplerState(&sampler,&out->sampler),"DX11 utility sampler");
  D3D11_BLEND_DESC blend{};auto& state=blend.RenderTarget[0];state.RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;state.BlendEnable=data.blend!=render::Blend::Opaque;
  state.SrcBlend=state.SrcBlendAlpha=data.blend==render::Blend::StraightAlpha?D3D11_BLEND_SRC_ALPHA:D3D11_BLEND_ONE;
  state.DestBlend=state.DestBlendAlpha=data.blend==render::Blend::Additive?D3D11_BLEND_ONE:D3D11_BLEND_INV_SRC_ALPHA;state.BlendOp=state.BlendOpAlpha=D3D11_BLEND_OP_ADD;
  check(host_.device()->CreateBlendState(&blend,&out->blend),"DX11 utility blend state");return out;
 }
 void submit(const render::RenderPass& pass)override{
  render::validate(pass);if(!host_.target()||pass.width>host_.width()||pass.height>host_.height())throw std::runtime_error("DX11 viewport exceeds target");
  for(const auto& draw:pass.draws){const auto& mesh=owned<Mesh>(draw.mesh.get(),owner_);owned<Material>(draw.material.get(),owner_);if(!mesh.layout||uint64_t(draw.firstIndex)+draw.indexCount>mesh.count)throw std::runtime_error("DX11 draw layout/range mismatch");}
  deferred_->ClearState();ID3D11RenderTargetView* target=host_.target();deferred_->OMSetRenderTargets(1,&target,nullptr);
  D3D11_VIEWPORT viewport{0,0,static_cast<float>(pass.width),static_cast<float>(pass.height),0,1};deferred_->RSSetViewports(1,&viewport);deferred_->RSSetState(raster_.Get());deferred_->OMSetDepthStencilState(depth_.Get(),0);deferred_->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
  if(pass.clear)deferred_->ClearRenderTargetView(target,pass.clearColor.data());
  for(const auto& draw:pass.draws){const auto& mesh=owned<Mesh>(draw.mesh.get(),owner_);const auto& material=owned<Material>(draw.material.get(),owner_);const auto& programState=owned<Shader>(material.desc.shader.get(),owner_);const auto& texture=owned<Texture>(material.desc.texture.get(),owner_);
   Constants constants{draw.worldViewProjection,material.desc.tint};deferred_->UpdateSubresource(constants_.Get(),0,nullptr,&constants,0,0);
   ID3D11Buffer* buffer=constants_.Get();deferred_->VSSetConstantBuffers(0,1,&buffer);deferred_->PSSetConstantBuffers(0,1,&buffer);
   deferred_->VSSetShader(programState.vertex.Get(),nullptr,0);deferred_->PSSetShader(programState.pixel.Get(),nullptr,0);ID3D11ShaderResourceView* view=texture.view.Get();deferred_->PSSetShaderResources(0,1,&view);ID3D11SamplerState* sampler=material.sampler.Get();deferred_->PSSetSamplers(0,1,&sampler);deferred_->OMSetBlendState(material.blend.Get(),nullptr,0xffffffff);
   deferred_->IASetInputLayout(mesh.layout.Get());ID3D11Buffer* vertices=mesh.vertices.Get();const UINT offset=0;deferred_->IASetVertexBuffers(0,1,&vertices,&mesh.stride,&offset);deferred_->IASetIndexBuffer(mesh.indices.Get(),mesh.format,0);deferred_->DrawIndexed(draw.indexCount,draw.firstIndex,0);
  }
  ComPtr<ID3D11CommandList> commands;check(deferred_->FinishCommandList(FALSE,&commands),"DX11 finalize draw commands");host_.context()->ExecuteCommandList(commands.Get(),TRUE);
 }
};
}
std::unique_ptr<render::DrawDevice> createDrawDevice(Device& device){return std::make_unique<DrawAdapter>(device);}
}
