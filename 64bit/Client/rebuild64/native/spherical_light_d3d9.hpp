#pragma once
#include "spherical_light.hpp"
#include "graphics.hpp"
#include "resource_catalog.hpp"
namespace df64::render {struct LightPalette;}
namespace df64::lights {
class SphereRenderer {
 struct Impl;std::unique_ptr<Impl> impl_;
public:
 struct Stats {size_t innerDrawn=0,outerDrawn=0,outerPending=0,failed=0;std::map<std::string,size_t> reasons;};
 SphereRenderer(IDirect3DDevice9*,const ResourceCatalog&);~SphereRenderer();
 Stats draw(const Spheres&,const std::array<float,16>& view,const std::array<float,16>& viewProjection,const render::LightPalette* palette=nullptr,double totalTime=0);
 void lost();
};
}
