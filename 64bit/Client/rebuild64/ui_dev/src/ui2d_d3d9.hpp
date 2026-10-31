#pragma once
// D3D9 + D3DX9 x64 implementation of the 2D backend (original: SF2DSceneManager 01210be0 with ID3DXSprite, ID3DXFont
// through SFRenderFont 01250df0, texture manager 0124e4d0). D3DX is loaded at run time like legacy_effect.cpp does,
// in this order: System32 d3dx9_39.dll (the version the original sfmiddleware.dll imports), D3DX9_43.dll next to
// SFMiddleWare.dll (private copy from rebuild64\toolchain\d3dx-9.29.952.8\build\native\release\bin\x64),
// System32 d3dx9_43.dll.
#include "ui2d_backend.hpp"
#include <windows.h>
#include <d3d9.h>
#include <filesystem>
#include <memory>
namespace df64::ui2d {
// textureRoot = <dfdata>\texture (sprite names arrive as "dds/<TextureName>"). Throws std::runtime_error when no
// D3DX9 runtime can be loaded or the sprite cannot be created.
std::unique_ptr<Backend> createD3D9Backend(IDirect3DDevice9* device,const std::filesystem::path& textureRoot);
}
