#pragma once
#include "graphics.hpp"
namespace df64 {
struct D3D9ShaderPair {ComPtr<IDirect3DVertexShader9> vertex;ComPtr<IDirect3DPixelShader9> pixel;};
D3D9ShaderPair compileTexturedProgram(IDirect3DDevice9* device,render::ShaderProgram program);
}
