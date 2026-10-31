#pragma once
// DX11 rendering of the recovered 0x233 render-box weather (rain / snow / acid rain).
// Consumes legacy_weather::Geometry from the SHARED native simulation (read-only headers);
// mirrors MAIN particle_forward.cpp drawBox/weatherBatch: main quads (ShaderBoxLines.xml ->
// boxlines.teq, XYZ|TEX1 20 bytes) then impact quads (ShaderBoxLinesImpact.xml ->
// boxlinesimpact.teq, XYZ|DIFFUSE|TEX1 24 bytes), at most 16383 quads per 16-bit batch,
// quad indices 0,1,2,2,1,3. No state is restored: the caller rebinds after the call.
#include "fx_effect11.hpp"
#include "legacy_weather_geometry.hpp"
namespace df64::dx11 {
class Weather11 {
public:
    struct Inputs {
        std::array<float,4> diffuse{1,1,1,1};   // REPGlobalMaterialDiffuse = authored MainColor
        ID3D11ShaderResourceView* mainTexture=nullptr,*impactTexture=nullptr;
        ID3D11SamplerState* sampler=nullptr;
    };
    struct Stats {size_t mainQuads=0,impactQuads=0,draws=0;};
    Weather11(Device&,const std::filesystem::path& packRoot);
    Stats draw(ID3D11DeviceContext*,TransientRing& vertices,TransientRing& indices,const legacy_weather::Geometry&,const FxFrame&,const Inputs&);
private:
    FxEffect main_,impact_;
};
}
