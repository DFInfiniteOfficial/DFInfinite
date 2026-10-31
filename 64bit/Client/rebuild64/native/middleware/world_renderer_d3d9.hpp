#pragma once
// D3D9 side of the render-backend seam (INTEGRATION_SLICE1.md). Only code that still draws on its own D3D9 path in
// slice 1 (sky, clouds, actors, effects, lights, first-person, FrameProbe, UI) includes this header.
#include "world_renderer.hpp"
#include "../graphics.hpp"
#include "../legacy_effect.hpp"
#include <map>
#include <string>
namespace df64::mw {
// Compiled effects keyed by shader-definition name. One cache per device, shared by the sky and terrain passes
// exactly as GameWorld's former effects map (the first creator's compiler choice wins for a shared name).
using LegacyEffectCache=std::map<std::string,std::unique_ptr<LegacyEffect>>;
struct D3D9Legacy {IDirect3DDevice9* device=nullptr;LegacyEffectCache* effects=nullptr;};
}
