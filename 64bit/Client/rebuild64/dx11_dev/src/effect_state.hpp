#pragma once
#include "effect_data.hpp"
namespace df64::render {
enum class EffectCompare {Never,Less,Equal,LessEqual,Greater,NotEqual,GreaterEqual,Always};
enum class EffectCull {None,Clockwise,CounterClockwise};
enum class EffectBlend {Zero,One,SourceColor,InverseSourceColor,SourceAlpha,InverseSourceAlpha,DestinationAlpha,InverseDestinationAlpha,DestinationColor,InverseDestinationColor,SourceAlphaSaturate};
// D3D9 D3DSTENCILOP order minus one. Increment/Decrement wrap; the *Saturate forms clamp.
enum class EffectStencilOp {Keep,Zero,Replace,IncrementSaturate,DecrementSaturate,Invert,Increment,Decrement};
struct EffectStencilFace {
 EffectCompare compare=EffectCompare::Always;
 EffectStencilOp fail=EffectStencilOp::Keep,depthFail=EffectStencilOp::Keep,pass=EffectStencilOp::Keep;
};
struct EffectState {
 // Fresh D3D9 programmable-device defaults. Caller supplies captured inherited state
 // when resolving a pass; absent assignments MUST NOT reset the previous state.
 bool depth=true,depthWrite=true,blend=false,alphaTest=false,fog=false,wireframe=false;
 EffectCompare depthCompare=EffectCompare::LessEqual,alphaCompare=EffectCompare::Always;
 EffectCull cull=EffectCull::CounterClockwise;
 EffectBlend sourceBlend=EffectBlend::One,destinationBlend=EffectBlend::Zero;
 uint32_t alphaReference=0,colorWriteMask=15;
 // Stencil (fresh D3D9 defaults). `stencil` holds StencilFunc/Fail/ZFail/Pass: every face when
 // one-sided, clockwise faces when TwoSidedStencilMode. `counterClockwiseStencil` holds the
 // Ccw_* states and only applies when twoSidedStencil. References above 255 are rejected:
 // the backend stencil is the 8-bit D24S8 plane, so only the low mask byte addresses storage.
 bool stencil=false,twoSidedStencil=false;
 uint32_t stencilReference=0,stencilReadMask=0xFFFFFFFF,stencilWriteMask=0xFFFFFFFF;
 EffectStencilFace stencilFaces,counterClockwiseStencil;
};
EffectState resolveEffectState(const EffectAssignments& assignments,const EffectState& inherited);
// Pass resolution including indexed (stage/register) states. Every indexed state without a
// recorded handler throws: this resolver executes none of them, and only a documented narrow
// lowering in the generated pack (handler text) may claim one. Never dropped silently.
EffectState resolveEffectState(const EffectAssignments& assignments,const EffectIndexedAssignments& indexed,const EffectState& inherited);
EffectState resolveEffectPassState(const EffectPass& pass,const EffectState& inherited);
}
