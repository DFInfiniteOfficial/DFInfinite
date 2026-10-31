// Coordinated forward renderer. Original fallback evidence: 013c0220/013c1af0/013c1c80.
// The API-neutral half (emitter loop, weather simulation, effect constants) is particle_forward_core.hpp.
#pragma once
#include "particle_d3d9.hpp"
#include "particle_forward_core.hpp"
#include "graphics.hpp"
#include "resource_catalog.hpp"
#include "scene_environment.hpp"
namespace df64::particles {
class ForwardRenderer {
public:
 using Host=ForwardHost;
 ForwardRenderer(IDirect3DDevice9*,const ResourceCatalog&,Host);
 ~ForwardRenderer();ForwardRenderer(const ForwardRenderer&)=delete;ForwardRenderer& operator=(const ForwardRenderer&)=delete;
 struct CacheStats {size_t residentTextures=0;uint64_t loads=0,hits=0,evictions=0;size_t weatherEmitters=0,weatherRays=0;uint64_t weatherUpdates=0,weatherMainQuads=0,weatherImpactQuads=0;};
 CacheStats cacheStats()const;
 DrawStats draw(ParticleSystem&,const Frame&,double accurateTime=-1);void lost();
 void boxStartingDirection(uint64_t,const V3&);
private:struct Impl;std::unique_ptr<Impl> impl_;
};
}
