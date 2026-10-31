#pragma once
#include "graphics.hpp"
namespace df64 {
// 012c6340 calls IDirect3DDevice9 vtable+0xac (Clear), flags=2, before
// the first-person list. Preserve target colour and stencil and all render states.
inline void beginCameraLayer(IDirect3DDevice9* device){
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_ZBUFFER,0,1,0),"first-person depth clear");
}
}
