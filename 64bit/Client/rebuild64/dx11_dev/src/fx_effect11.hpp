#pragma once
// One original dynamic-geometry effect pass (compile_fx_effects.py pack: original SM1 source,
// SM5 compile, verified vertex-FOG wrapper) with its typed pass state and input layout.
#include "original_program.hpp"
#include "pass_state.hpp"
#include "fx_dynamic_buffer.hpp"
#include <filesystem>
namespace df64::dx11 {
struct FxFrame {
    std::array<float,16> viewProjection{};   // original row-major VP (as given to D3D9)
    uint32_t width=0,height=0;              // target size for the legacy pixel-grid law
    std::array<float,4> fogParams{};        // REEnvStandardFogParams
    std::array<float,4> packedFogColor{};   // D3DRS_FOGCOLOR bytes /255 (RGB)
    ID3D11RenderTargetView* target=nullptr;ID3D11DepthStencilView* depth=nullptr;
};
class FxEffect {
public:
    // technique: authored technique index (single pass). integerUniforms: see OriginalProgram (particle NumTextures).
    FxEffect(Device&,const std::filesystem::path& pack,const std::vector<D3D11_INPUT_ELEMENT_DESC>& layout,uint32_t technique=0,bool integerUniforms=false);
    OriginalProgram& program(){return *program_;}
    const render::EffectState& state()const{return pass_->values();}
    // Binds frame semantics, pass state (fog wrapper), program and input layout.
    void bind(ID3D11DeviceContext*,const FxFrame&);
private:
    std::unique_ptr<OriginalProgram> program_;std::unique_ptr<PassState> pass_;ComPtr<ID3D11InputLayout> layout_;
};
}
