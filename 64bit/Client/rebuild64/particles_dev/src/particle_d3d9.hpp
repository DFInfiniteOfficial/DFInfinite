#pragma once
#include "particle_system.hpp"
#include "graphics.hpp"
#include "resource_catalog.hpp"
#include "scene_environment.hpp"
namespace df64::particles {
struct Frame {Mat view{},viewProjection{};float totalTime=0,accurateTime=0,delta=0;render::EnvironmentLighting lighting;IDirect3DBaseTexture9* sceneDepth=nullptr;};
struct DrawStats {size_t drawn=0,unsupported=0;std::map<std::string,size_t> reasons;};
class D3D9Renderer {
public:
 struct Host {
  RandomRange random;
  Collision collision;
  // True only after original render pass/target (HDR + motion blur) is selected by the host.
  std::function<bool(bool,float)> selectPass;
  std::function<bool(uint64_t)> visible;
  bool allowApproximateBoxPreview=false;
 };
 D3D9Renderer(IDirect3DDevice9*,const ResourceCatalog&,Host);
 ~D3D9Renderer();D3D9Renderer(const D3D9Renderer&)=delete;D3D9Renderer& operator=(const D3D9Renderer&)=delete;
 DrawStats draw(ParticleSystem&,const Frame&);void lost();
private:struct Impl;std::unique_ptr<Impl> impl_;
};
}
