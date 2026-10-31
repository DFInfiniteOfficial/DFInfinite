#pragma once
// DX11 implementation of the 2D UI backend contract (rebuild64/ui_dev/src/ui2d_backend.hpp, read-only). The
// request/scene layer (ui_dev ui2d_system.cpp / ui2d_scene.cpp) is reused unchanged; only the renderer differs from
// ui_dev/src/ui2d_d3d9.cpp (the live D3D9 + D3DX path). Behaviour reproduced from D3DX9 measurements
// (dfui11_probe, reports/ui11/d3dx_probe.json):
//   sprite batch = D3DXSPRITE_ALPHABLEND state: blend SRCALPHA/INVSRCALPHA (colour and alpha), alpha test
//   GREATER 0 on the 8-bit alpha, cull none, lighting off, stage 0 MODULATE(texture, diffuse) for colour and
//   alpha, sampler 0 MAG linear / MIN anisotropic x16 / MIP linear (address WRAP set by the UI after Begin; the
//   probe shows it survives Flush); vertices XYZ + D3DCOLOR + UV in pixels with UV = source / texture size, D3DX
//   projection = orthographic with a -0.5 pixel shift. That projection gets legacySampleGrid exactly once (the
//   two half-pixel conventions cancel: a sprite at integer x covers DX11 pixels x.. with texel centres on pixel
//   centres). Transformed sprites: vertices transformed on the CPU like D3DX (x' / w' with an rcpss+Newton
//   reciprocal: probe VB 49.9999962 for 50); untransformed sprites are not transformed (probe VB exact).
//   text = ui11_text.hpp (GDI glyph images, D3DX layout) drawn as glyph quads through the same sprite pipeline.
//   polylines = clip-space line strips after the sprite batch, legacySampleGrid(identity) once.
// The D3D9 hardware cursor has no DX11 equivalent: a Win32 HCURSOR is built from the same A8R8G8B8 pixels but,
// like the D3D9 path (no ShowCursor(TRUE)), it is not shown.
#include "ui2d_backend.hpp"
#include <d3d11.h>
#include <filesystem>
#include <memory>
namespace df64::ui11 {
// textureRoot = <dfdata>\texture. The render target and viewport bound on the context at begin() are used.
std::unique_ptr<ui2d::Backend> createDX11Backend(ID3D11Device* device,ID3D11DeviceContext* context,const std::filesystem::path& textureRoot);
// Unity mirror-only overload: premultipliedTarget = alpha channel blends ONE / INV_SRC_ALPHA (colour unchanged), so a target
// cleared to transparent holds a premultiplied-alpha UI image. false = the overload above.
std::unique_ptr<ui2d::Backend> createDX11Backend(ID3D11Device* device,ID3D11DeviceContext* context,const std::filesystem::path& textureRoot,bool premultipliedTarget);
// CPU decode of level 0 to A8R8G8B8 bytes (B,G,R,A) as the D3DX scratch conversion does (readAlpha, cursor).
bool decodeLevel0(const std::vector<uint8_t>& dds,uint32_t& width,uint32_t& height,std::vector<uint8_t>& bgra);
}
