#pragma once
#include "device.hpp"
#include "effect_state.hpp"
namespace df64::dx11 {
class OriginalProgram;
class PassState {
 ComPtr<ID3D11RasterizerState> raster_;
 ComPtr<ID3D11DepthStencilState> depth_;
 ComPtr<ID3D11BlendState> blend_;
 mutable ComPtr<ID3D11BlendState> scaledAlpha_;   // enhanced actor glow (bindScaledAlpha), created on first use
 render::EffectState values_;
 UINT stencilReference_=0;
public:
 PassState(Device& device,const render::EffectState& values);
 void bind(ID3D11DeviceContext* context,OriginalProgram* program=nullptr,const std::array<float,4>& packedFogColor={})const;
 // Same pass state, but the ALPHA written to the target is multiplied by alphaScale (blend factor): colour, depth, stencil
 // and the shader-side alpha test are unchanged. Used for the mod_image bloom glow mask of actors (enhanced only).
 void bindScaledAlpha(ID3D11DeviceContext* context,OriginalProgram* program,const std::array<float,4>& packedFogColor,float alphaScale)const;
 const render::EffectState& values()const{return values_;}
};
}
