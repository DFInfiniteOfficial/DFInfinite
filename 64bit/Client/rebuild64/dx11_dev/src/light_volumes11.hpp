#pragma once
// DX11 stencil light volumes, extracted from the paired fixture volume_tests.cpp (hardware stencil 0 mismatches,
// colour max 0 against the D3D9 port renderers) for the runtime renderer:
//  * projected blood (splatterlight.teq T0: two null-PS volume passes, ZFail DECR (CCW cull) then INCR (CW cull),
//    then the 014125a0 code-set composite: SRCALPHA/INVSRCALPHA, colour write RGB, stencil ref1 LESSEQUAL -> ZERO);
//  * sphere outer lights (sphericallight.teq T0, same volume law, 013aea30 composite: SRCCOLOR/INVSRCCOLOR, RGBA);
//  * sphere inner glow (spherelight.teq T0, P0 colour + P1 alpha, camera-facing D3DXCreatePolygon(1,4) quad).
// Per palette group the stencil plane is cleared to 0 first (port behaviour, projected_light_d3d9.cpp /
// spherical_light_d3d9.cpp; not located in the original dispatchers). The composite reads the CURRENT viewport and
// targets; the caller binds the scene targets (D24S8 depth-stencil). No state is restored: the caller rebinds.
// Geometry comes from the original D3DX generators on a NULLREF D3D9 device (system memory, never rendered).
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include <filesystem>
#include <memory>
namespace df64::dx11::lightvol {
using Mat=std::array<float,16>;
// Original palette packing ROUND(c*255+.5) per channel (std::lrint, as the D3D9 port), D3DCOLOR A8R8G8B8.
uint32_t packPalette(const std::array<float,4>& rgba);
// Code-set composite states (API-neutral descriptions shared with the fixture).
render::EffectState bloodComposite();    // 014125a0
render::EffectState sphereComposite();   // 013aea30
// Original D3DX generators (d3dx9_32.dll) on a hidden NULLREF device.
class VolumeGeometry {
public:
    VolumeGeometry();~VolumeGeometry();
    VolumeGeometry(const VolumeGeometry&)=delete;VolumeGeometry& operator=(const VolumeGeometry&)=delete;
    // ProjectedRenderer::Impl::geometry: .x -> XYZ|NORMAL 32-bit, adjacency .0001, point reps, shadowGeometry repair.
    render::MeshData splat(const std::vector<uint8_t>& xFile);
    // SphereRenderer volumeGeometry: D3DXCreateSphere(.1,10,10) -> XYZ.
    render::MeshData sphere();
    // SphereRenderer geometry: D3DXCreatePolygon(1,4) -> XYZ|TEX1 with the port's corner UVs.
    render::MeshData polygon();
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
class StencilVolumes11 {
public:
    enum class Kind {Splat,Sphere};
    // effects: the unwrapped original packs (dx11_dev/out/original_effects).
    StencilVolumes11(Device&,const std::filesystem::path& effects);
    ~StencilVolumes11();
    const std::vector<uint8_t>& vertexShader(Kind)const;   // input signature for uploadOriginalMesh
    void clearStencil(ID3D11DeviceContext*,ID3D11DepthStencilView*);
    // vp = render::legacySampleGrid(viewProjection) of the current target.
    void splat(ID3D11DeviceContext*,const OriginalMesh&,const Mat& view,const Mat& vp,const Mat& world,const std::array<float,3>& position);
    void sphere(ID3D11DeviceContext*,const OriginalMesh&,const Mat& vp,const std::array<float,3>& position,float radius);
    // Full-viewport composite of the counted stencil with the packed palette colour.
    void composite(ID3D11DeviceContext*,Kind,uint32_t packed);
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
// Inner sphere glow (spherelight.teq T0, both passes). The caller binds the scene targets.
class SphereGlow11 {
public:
    SphereGlow11(Device&,const std::filesystem::path& effects);
    ~SphereGlow11();
    const std::vector<uint8_t>& vertexShader()const;
    void draw(ID3D11DeviceContext*,const OriginalMesh& polygon,const Mat& view,const Mat& vp,ID3D11ShaderResourceView* texture,ID3D11SamplerState* sampler,
              const std::array<float,3>& position,const std::array<float,4>& color,float radius,float intensity);
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
