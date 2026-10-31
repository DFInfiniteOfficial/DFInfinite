#pragma once
#include "legacy_tracer_requests.hpp"
#include "legacy_effect.hpp"
#include "shader_definitions.hpp"
namespace df64::tracers {
class Renderer {
    ComPtr<IDirect3DDevice9> device_;const render::ShaderSources& sources_;const ShaderDefinition& shader_;
    std::unique_ptr<LegacyEffect> effect_;
public:
    struct Stats{size_t drawn=0,vertices=0;};
    Renderer(IDirect3DDevice9* device,const render::ShaderSources& sources,const ShaderDefinition& shader):device_(device),sources_(sources),shader_(shader){}
    Stats draw(System&,uint64_t frame,double total,const Q4& camera,const std::array<float,16>& viewProjection,
        const render::EnvironmentLighting&,const std::function<bool(uint64_t)>& visible={});
    void lost(){effect_.reset();}
};
}
