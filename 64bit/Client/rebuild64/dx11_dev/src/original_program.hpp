#pragma once
#include "device.hpp"
#include <map>
#include <memory>
#include <string_view>
#include "effect_state.hpp"
namespace df64::dx11 {
// Private backend implementation. Authored semantic names are retained across APIs.
// No D3DX effect or legacy COM resource appears in this interface.
struct SemanticName {std::string variable,semantic;};
class OriginalProgram {
 struct Impl;
 std::unique_ptr<Impl> impl_;
public:
 // integerUniforms: accept used int scalars (written with ints()); default refuses them as before.
 OriginalProgram(Device& device,const std::vector<uint8_t>& vertex,const std::vector<uint8_t>& pixel,
                 const std::vector<SemanticName>& semantics,bool integerUniforms=false);
 ~OriginalProgram();
 OriginalProgram(const OriginalProgram&)=delete;
 OriginalProgram& operator=(const OriginalProgram&)=delete;
 // PERF P4: semantics resolve through a per-program index (no string temporaries, no linear scans); a cbuffer is
 // uploaded in bind() only when a write changed its bytes.
 bool floats(std::string_view semantic,const float* values,size_t count);
 bool matrix(std::string_view semantic,const std::array<float,16>& rowMajor);
 bool ints(std::string_view semantic,int32_t value);   // only with integerUniforms
 // Original matrix-array uniforms (e.g. REAnimWorldMatrixArray float4x3[26] skin palettes).
 // Inputs follow D3DX SetMatrixArray: one row-major 4x4 per element, the reflected
 // Rows x Columns sub-block is stored with the reflected row/column-major register packing.
 // Count must equal the reflected element count; the reflected byte size is verified.
 bool matrixArray(std::string_view semantic,const std::vector<std::array<float,16>>& rowMajor);
 // Reflected shape of a USED uniform (env_sky.cpp: D3DX SetFloatArray truncation / SetMatrix choice). Additive query.
 struct UniformShape {bool found=false,matrix=false;uint32_t rows=0,columns=0,elements=0;};
 UniformShape shape(std::string_view semantic)const;
 // Bind reflected resource names explicitly: effects' sampler-state blocks are data,
 // not D3D11 state. Missing required textures/samplers fail before binding.
 void texture(std::string_view reflectedName,ID3D11ShaderResourceView* view);
 void sampler(std::string_view reflectedName,ID3D11SamplerState* state);
 // PERF P5: texture() + set the view directly at its reflected slot(s) (no full rebind; per-batch texture changes after
 // bind()). Unreflected names only update the stored binding.
 void bindTexture(ID3D11DeviceContext* context,std::string_view reflectedName,ID3D11ShaderResourceView* view);
 void fixedState(const render::EffectState& values,const std::array<float,4>& packedFogColor);
 void bind(ID3D11DeviceContext* context);
 // PERF P5: process-wide upload counters (diagnostics only: DF64_PROFILE). bind() counts each dirty cbuffer upload.
 struct Counters {uint64_t binds=0,uploads=0,uploadBytes=0;};
 static Counters& counters();
};
}
