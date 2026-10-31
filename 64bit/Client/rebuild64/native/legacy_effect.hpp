#pragma once
#include "graphics.hpp"
#include "shader_sources.hpp"
#include "scene_environment.hpp"
#include <d3dx9.h>
#include <map>
#include <string>
#include <utility>
#include <vector>
namespace df64 {
enum class LegacyCompiler { OriginalFlags, ExperimentalD3DX31 };
// DX9-only adapter. The source package and material metadata remain API independent.
class LegacyEffect {
    struct Module;
    std::shared_ptr<Module> module_;
    ComPtr<ID3DXEffect> effect_;
public:
    struct Parameter {D3DXHANDLE handle=nullptr;D3DXPARAMETER_DESC description{};mutable std::array<float,16> values{};mutable UINT valueCount=0;};
private:
    mutable std::map<std::string,Parameter,std::less<>> parameterCache_;
    std::map<uint32_t,D3DXHANDLE> techniques_;
    D3DXHANDLE selectedTechnique_=nullptr;
public:
    const Parameter& parameterInfo(const char* semantic)const;
    bool sameFloats(const char* semantic,const float* values,UINT count)const;
    void rememberFloats(const char* semantic,const float* values,UINT count);
public:
    LegacyEffect(IDirect3DDevice9* device,const render::ShaderSources& sources,const std::string& file,LegacyCompiler compiler=LegacyCompiler::OriginalFlags);
    ID3DXEffect* get() const {return effect_.Get();}
    bool declares(const char* semantic) const {return parameterInfo(semantic).handle!=nullptr;}
    void texture(const char* semantic,IDirect3DBaseTexture9* texture);
    void matrix(const char* semantic,const std::array<float,16>& matrix);
    void vector(const char* semantic,const std::array<float,4>& vector);
    void vector3(const char* semantic,const std::array<float,3>& vector);
    void technique(uint32_t index);
    void skinPalette(const std::vector<std::array<float,16>>& matrices);
    void environmentLighting(const render::EnvironmentLighting& lighting);
};
render::ShaderSources loadOriginalShaderSources();
// Process-wide effect compile macros: the original shader manager's macro list (mgr+0x198, appended by 01227a50 and
// passed as pDefines to every D3DXCreateEffect in 01224970; 01227f10 recompiles all loaded effects after a change).
// Empty by default (pDefines = NULL, the pre-existing behaviour). GameWorld sets it once, before any effect is
// created, when the post-process side targets are enabled (013cbcc0: SSAO_ENABLE=1, SHADER_MB_ENABLE=1).
// POST_PROCESS_IMPL.md. Not thread-safe; set before creating effects.
void setLegacyEffectMacros(std::vector<std::pair<std::string,std::string>> macros);
// Modern texture filtering (INTEGRATION_SLICE2_3.md, <TextureAnisotropy>/DF64_ANISO). 1 (default) = unchanged: effects
// apply their sampler_state blocks straight to the device. >1: every LegacyEffect created afterwards gets a D3DX state
// manager that forwards all states unchanged except MINFILTER=LINEAR, which becomes ANISOTROPIC with MAXANISOTROPY =
// level (clamped to D3DCAPS9::MaxAnisotropy; no-op without D3DPTFILTERCAPS_MINFANISOTROPIC). POINT filters stay POINT.
// Set once, before effects are created. Not thread-safe.
void setLegacyAnisotropy(uint32_t level);
uint32_t legacyAnisotropy();
const std::vector<std::pair<std::string,std::string>>& legacyEffectMacros();
}
