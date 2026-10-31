#include "legacy_tracer_d3d9.hpp"
namespace df64::tracers {
Renderer::Stats Renderer::draw(System& system,uint64_t frame,double total,const Q4& camera,const std::array<float,16>& viewProjection,
        const render::EnvironmentLighting& lighting,const std::function<bool(uint64_t)>& visible){
    Stats stats;if(system.entries().empty())return stats;
    struct Restore{ComPtr<IDirect3DStateBlock9> state;~Restore(){if(state)(void)state->Apply();}} restore;
    graphicsCheck(device_->CreateStateBlock(D3DSBT_ALL,&restore.state),"tracer save state");
    graphicsCheck(restore.state->Capture(),"tracer capture state");
    if(!effect_){effect_=std::make_unique<LegacyEffect>(device_.Get(),sources_,shader_.effect(),LegacyCompiler::ExperimentalD3DX31);effect_->technique(shader_.defaultTechnique());}
    if(effect_->declares("REPViewProjectionMatrix"))effect_->matrix("REPViewProjectionMatrix",viewProjection);
    effect_->environmentLighting(lighting);
    graphicsCheck(device_->SetFVF(D3DFVF_XYZ|D3DFVF_DIFFUSE),"original tracer vertex layout");
    std::vector<System::Entry*> ordered;for(auto& item:system.entries())ordered.push_back(&item.second);
    std::sort(ordered.begin(),ordered.end(),[](const auto* a,const auto* b){return a->order<b->order;});
    for(auto* entry:ordered){
        if(visible&&!visible(entry->anchor))continue;
        entry->model.update(frame,total,camera);const auto vertices=entry->model.vertices();if(vertices.empty())continue;
        UINT passes=0;auto* fx=effect_->get();graphicsCheck(fx->Begin(&passes,0),"tracer begin");bool passOpen=false;
        try{
            for(UINT pass=0;pass<passes;++pass){graphicsCheck(fx->BeginPass(pass),"tracer pass");passOpen=true;
                graphicsCheck(device_->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,static_cast<UINT>(vertices.size()-2),vertices.data(),sizeof(Vertex)),"original tracer strip");
                const auto hr=fx->EndPass();passOpen=false;graphicsCheck(hr,"tracer end pass");}
        }catch(...){if(passOpen)(void)fx->EndPass();(void)fx->End();throw;}
        graphicsCheck(fx->End(),"tracer end");++stats.drawn;stats.vertices+=vertices.size();
    }
    return stats;
}
}
