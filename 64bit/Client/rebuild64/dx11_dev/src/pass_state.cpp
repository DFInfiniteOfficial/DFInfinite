#include "pass_state.hpp"
#include "original_program.hpp"
#include <stdexcept>
namespace df64::dx11 {
namespace {
void check(HRESULT status){if(FAILED(status))throw std::runtime_error("original DX11 pass state creation");}
D3D11_BLEND blend(render::EffectBlend value){const D3D11_BLEND table[]={D3D11_BLEND_ZERO,D3D11_BLEND_ONE,D3D11_BLEND_SRC_COLOR,D3D11_BLEND_INV_SRC_COLOR,D3D11_BLEND_SRC_ALPHA,D3D11_BLEND_INV_SRC_ALPHA,D3D11_BLEND_DEST_ALPHA,D3D11_BLEND_INV_DEST_ALPHA,D3D11_BLEND_DEST_COLOR,D3D11_BLEND_INV_DEST_COLOR,D3D11_BLEND_SRC_ALPHA_SAT};const auto index=static_cast<unsigned>(value);if(index>=std::size(table))throw std::runtime_error("invalid original blend enum");return table[index];}
D3D11_DEPTH_STENCILOP_DESC stencilFace(const render::EffectStencilFace& face){
 if(static_cast<unsigned>(face.compare)>7||static_cast<unsigned>(face.fail)>7||static_cast<unsigned>(face.depthFail)>7||static_cast<unsigned>(face.pass)>7)throw std::runtime_error("invalid original stencil enum");
 // EffectStencilOp/EffectCompare follow D3D9 order minus one; D3D11 uses the same numbering.
 D3D11_DEPTH_STENCILOP_DESC out{};out.StencilFunc=static_cast<D3D11_COMPARISON_FUNC>(static_cast<unsigned>(face.compare)+1);out.StencilFailOp=static_cast<D3D11_STENCIL_OP>(static_cast<unsigned>(face.fail)+1);out.StencilDepthFailOp=static_cast<D3D11_STENCIL_OP>(static_cast<unsigned>(face.depthFail)+1);out.StencilPassOp=static_cast<D3D11_STENCIL_OP>(static_cast<unsigned>(face.pass)+1);return out;}
D3D11_BLEND alphaBlend(render::EffectBlend value){switch(value){case render::EffectBlend::SourceColor:return D3D11_BLEND_SRC_ALPHA;case render::EffectBlend::InverseSourceColor:return D3D11_BLEND_INV_SRC_ALPHA;case render::EffectBlend::DestinationColor:return D3D11_BLEND_DEST_ALPHA;case render::EffectBlend::InverseDestinationColor:return D3D11_BLEND_INV_DEST_ALPHA;case render::EffectBlend::SourceAlphaSaturate:return D3D11_BLEND_ONE;default:return blend(value);}}
D3D11_BLEND_DESC blendDesc(const render::EffectState& values){
 D3D11_BLEND_DESC blendState{};auto& target=blendState.RenderTarget[0];target.BlendEnable=values.blend;target.SrcBlend=blend(values.sourceBlend);target.DestBlend=blend(values.destinationBlend);target.SrcBlendAlpha=alphaBlend(values.sourceBlend);target.DestBlendAlpha=alphaBlend(values.destinationBlend);target.BlendOp=target.BlendOpAlpha=D3D11_BLEND_OP_ADD;target.RenderTargetWriteMask=static_cast<UINT8>(values.colorWriteMask);return blendState;}
}
PassState::PassState(Device& device,const render::EffectState& values):values_(values){
 if(static_cast<unsigned>(values.depthCompare)>7||static_cast<unsigned>(values.alphaCompare)>7||static_cast<unsigned>(values.cull)>2||values.colorWriteMask>15||values.alphaReference>255)throw std::runtime_error("invalid original pass enum/mask");
 D3D11_RASTERIZER_DESC raster{};raster.FillMode=values.wireframe?D3D11_FILL_WIREFRAME:D3D11_FILL_SOLID;raster.CullMode=values.cull==render::EffectCull::None?D3D11_CULL_NONE:values.cull==render::EffectCull::Clockwise?D3D11_CULL_FRONT:D3D11_CULL_BACK;raster.DepthClipEnable=TRUE;check(device.device()->CreateRasterizerState(&raster,&raster_));
 D3D11_DEPTH_STENCIL_DESC depth{};depth.DepthEnable=values.depth;depth.DepthWriteMask=values.depthWrite?D3D11_DEPTH_WRITE_MASK_ALL:D3D11_DEPTH_WRITE_MASK_ZERO;depth.DepthFunc=static_cast<D3D11_COMPARISON_FUNC>(static_cast<unsigned>(values.depthCompare)+1);
 // Stencil-disabled passes keep the zeroed stencil fields and reference 0 (unchanged state objects).
 if(values.stencil){
  if(values.stencilReference>255)throw std::runtime_error("original stencil reference outside the 8-bit stencil plane");
  depth.StencilEnable=TRUE;depth.StencilReadMask=static_cast<UINT8>(values.stencilReadMask&0xFF);depth.StencilWriteMask=static_cast<UINT8>(values.stencilWriteMask&0xFF);
  // D3D9 one-sided ops apply to every face; two-sided: regular = clockwise (D3D11 front with
  // FrontCounterClockwise=FALSE), Ccw_* = counter-clockwise (D3D11 back).
  depth.FrontFace=stencilFace(values.stencilFaces);depth.BackFace=stencilFace(values.twoSidedStencil?values.counterClockwiseStencil:values.stencilFaces);stencilReference_=values.stencilReference;
 }
 check(device.device()->CreateDepthStencilState(&depth,&depth_));
 const auto blendState=blendDesc(values);check(device.device()->CreateBlendState(&blendState,&blend_));
}
void PassState::bind(ID3D11DeviceContext* context,OriginalProgram* program,const std::array<float,4>& fogColor)const{
 if(!context)throw std::runtime_error("missing original pass context");
 // Fail before any mutation until shader-side fixed-function emulation is verified.
 if((values_.alphaTest||values_.fog)&&!program)throw std::runtime_error("original fog/alpha shader emulation must be bound explicitly");
 if(program)program->fixedState(values_,fogColor);
 context->RSSetState(raster_.Get());context->OMSetDepthStencilState(depth_.Get(),stencilReference_);context->OMSetBlendState(blend_.Get(),nullptr,UINT32_MAX);
}
void PassState::bindScaledAlpha(ID3D11DeviceContext* context,OriginalProgram* program,const std::array<float,4>& fogColor,float alphaScale)const{
 bind(context,program,fogColor);if(!(alphaScale>=0.f&&alphaScale<1.f))return;   // 1 (or invalid) = the unscaled state just bound
 if(!scaledAlpha_){auto d=blendDesc(values_);auto& t=d.RenderTarget[0];
  // Opaque: colour passes through (ONE, ZERO); stored alpha = src alpha * factor. Blended: colour blend unchanged, the
  // source alpha term uses the factor (a ZERO source alpha term stays ZERO).
  if(!t.BlendEnable){t.BlendEnable=TRUE;t.SrcBlend=D3D11_BLEND_ONE;t.DestBlend=D3D11_BLEND_ZERO;t.SrcBlendAlpha=D3D11_BLEND_BLEND_FACTOR;t.DestBlendAlpha=D3D11_BLEND_ZERO;}
  else if(t.SrcBlendAlpha!=D3D11_BLEND_ZERO)t.SrcBlendAlpha=D3D11_BLEND_BLEND_FACTOR;
  ComPtr<ID3D11Device> device;context->GetDevice(&device);check(device->CreateBlendState(&d,&scaledAlpha_));}
 const float factor[4]={1.f,1.f,1.f,alphaScale};context->OMSetBlendState(scaledAlpha_.Get(),factor,UINT32_MAX);
}
}
