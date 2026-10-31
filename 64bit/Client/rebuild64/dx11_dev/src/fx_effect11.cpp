#include "fx_effect11.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include <stdexcept>
namespace df64::dx11 {
FxEffect::FxEffect(Device& device,const std::filesystem::path& pack,const std::vector<D3D11_INPUT_ELEMENT_DESC>& layout,uint32_t technique,bool integerUniforms){
    const auto data=render::readEffectData(readAsset(pack/L"effect.dfe"));
    if(technique>=data.techniques.size())throw std::runtime_error("fx effect technique absent");
    const auto& pass=data.pass(technique,0);
    if(pass.vertex>=data.programs.size()||pass.pixel>=data.programs.size())throw std::runtime_error("fx effect stage missing");
    std::vector<SemanticName> semantics;for(const auto& u:data.uniforms)semantics.push_back({u.first,u.second});
    const auto& vs=data.programs[pass.vertex].bytecode;
    program_=std::make_unique<OriginalProgram>(device,vs,data.programs[pass.pixel].bytecode,semantics,integerUniforms);
    pass_=std::make_unique<PassState>(device,render::resolveEffectPassState(pass,render::EffectState{}));
    if(FAILED(device.device()->CreateInputLayout(layout.data(),static_cast<UINT>(layout.size()),vs.data(),vs.size(),&layout_)))throw std::runtime_error("fx input layout");
}
void FxEffect::bind(ID3D11DeviceContext* context,const FxFrame& frame){
    if(!frame.target)throw std::runtime_error("fx target missing");
    program_->matrix("REPViewProjectionMatrix",render::legacySampleGrid(frame.viewProjection,frame.width,frame.height));
    program_->floats("REEnvStandardFogParams",frame.fogParams.data(),4);
    ID3D11RenderTargetView* target=frame.target;context->OMSetRenderTargets(1,&target,frame.depth);
    D3D11_VIEWPORT viewport{0,0,float(frame.width),float(frame.height),0,1};context->RSSetViewports(1,&viewport);
    pass_->bind(context,program_.get(),frame.packedFogColor);
    program_->bind(context);
    context->IASetInputLayout(layout_.Get());
}
}
