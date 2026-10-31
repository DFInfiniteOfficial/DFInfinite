#pragma once
#include "graphics.hpp"
namespace df64 {
// Compile the copied originals with the x64 build of the same D3DX revision
// imported by SF3DEngine.dll. This does not bind game parameters or render a scene.
void validateOriginalShaders(IDirect3DDevice9* device,bool legacyCompiler=false);
}
