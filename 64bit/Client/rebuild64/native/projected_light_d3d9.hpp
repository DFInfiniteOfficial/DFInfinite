#pragma once
#include "graphics.hpp"
#include "projected_light.hpp"
#include <memory>
#include <map>
namespace df64 {class ResourceCatalog;}
namespace df64::lights {
class ProjectedRenderer {
public:
 struct Stats {size_t drawn=0,failed=0,invalidPalette=0;std::map<std::string,size_t> reasons;};
 ProjectedRenderer(IDirect3DDevice9*,const ResourceCatalog&);~ProjectedRenderer();
 Stats draw(const ProjectedLights&,const std::array<float,16>& view,const std::array<float,16>& viewProjection,bool staticOnly);
 void lost();
private:struct Impl;std::unique_ptr<Impl> impl_;
};
}
