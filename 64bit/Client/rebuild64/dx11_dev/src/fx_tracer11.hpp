#pragma once
// DX11 rendering of original tracer ribbons (shadertracer.xml -> tracershader.teq).
// Consumes legacy_tracer_model.hpp vertices (SHARED native simulation, read-only): XYZ|DIFFUSE
// 16-byte triangle strips, as MAIN legacy_tracer_d3d9.cpp DrawPrimitiveUP(TRIANGLESTRIP,n-2).
// Strips never go through OriginalMesh triangle-list DrawIndexed. Caller rebinds state after.
#include "fx_effect11.hpp"
#include "legacy_tracer_model.hpp"
namespace df64::dx11 {
class Tracer11 {
public:
    explicit Tracer11(Device&,const std::filesystem::path& packRoot);
    // One ribbon (one original relation entry). Returns false when nothing is drawable.
    bool draw(ID3D11DeviceContext*,TransientRing& vertices,const std::vector<tracers::Vertex>&,const FxFrame&);
private:
    FxEffect effect_;
};
}
