// Derived from read-only particles_dev adapter; runtime forward fallback selects original T0/T1.
// ShaderEParticle.xml selects EParticle.teq regardless of DepthModifier; no scene-depth sampler.
// No HDR bloom or motion-blur postprocess is claimed. Weather simulation lives
// in API-independent legacy_weather_* headers; authored shader sources are unchanged.
// The emitter loop, weather state and effect constants are shared with DX11 (particle_forward_core.cpp).
#include "particle_forward.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "material_resolution.hpp"
#include "shader_definitions.hpp"
#include <cstring>
#include <cmath>
#include <type_traits>
#include "df64_paths.hpp"
namespace df64::particles {
namespace {
struct Restore {ComPtr<IDirect3DStateBlock9> state;explicit Restore(IDirect3DDevice9* d){graphicsCheck(d->CreateStateBlock(D3DSBT_ALL,&state),"particle capture state");}~Restore(){if(state)state->Apply();}};
D3DXHANDLE named(ID3DXEffect* e,const char* n){return e->GetParameterByName(nullptr,n);}
// ID3DXEffect parameter setters (by name, only when declared) in the shared constant order.
struct EffectSink final:forward::ConstantSink {
 ID3DXEffect* e;explicit EffectSink(ID3DXEffect* x):e(x){}
 void scalar(const char* n,float v)override{if(auto h=named(e,n))graphicsCheck(e->SetFloat(h,v),n);}
 void vector(const char* n,const float* v,size_t count)override{if(auto h=named(e,n))graphicsCheck(e->SetFloatArray(h,v,static_cast<UINT>(count)),n);}
 void integer(const char* n,int v)override{if(auto h=named(e,n))graphicsCheck(e->SetInt(h,v),"particle atlas");}
};
}
struct ForwardRenderer::Impl {
 ComPtr<IDirect3DDevice9> device;const ResourceCatalog& catalog;Host host;render::ShaderSources sources=loadOriginalShaderSources();
 static_assert(sizeof(LaunchVertex)==40 && sizeof(SpriteVertex)==20 && sizeof(BoxVertex)==24,"particle vertex layout");
 struct TextureEntry {GpuTexture gpu;uint64_t used=0;};
 std::map<std::string,TextureEntry> textures;uint64_t textureClock=0;CacheStats cache;std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
 forward::Weather weather;
 std::unique_ptr<ShaderDefinitions> weatherDefinitions;
 ComPtr<IDirect3DVertexDeclaration9> launchDecl,spriteDecl;std::vector<LaunchVertex> launches;std::vector<uint16_t> quadIndices;
 Impl(IDirect3DDevice9* d,const ResourceCatalog& c,Host h):device(d),catalog(c),host(std::move(h)){if(!d)throw std::invalid_argument("particle D3D9 device missing");if(!host.textureLimit||host.textureLimit>4096)throw std::invalid_argument("particle texture residency limit");}
 IDirect3DBaseTexture9* texture(const std::string& name){
  auto* r=catalog.byName(name);if(!r)r=resolveDdsTexture(catalog,name);if(!r)r=catalog.byName("texture/"+name);
  if(!r)throw std::runtime_error("particle texture not in original resource catalog: "+name);
  const auto n=ResourceCatalog::normalizeName(r->name);if(n.empty()||n[0]=='/'||n.find(':')!=std::string::npos||n.find("..")!=std::string::npos)throw std::runtime_error("unsafe particle resource path");
  auto found=textures.find(n);
  if(found!=textures.end()){++cache.hits;found->second.used=++textureClock;return found->second.gpu.base();}
  // Load before eviction, so corrupt/missing assets do not discard a valid resident.
  auto gpu=uploadTexture(device.Get(),readTexture(readAsset(std::filesystem::path(df64path::data())/n)));
  if(textures.size()>=host.textureLimit){
   // ID3DXEffect holds COM references independently of the residency map.
   for(auto& item:effects)if(item.second&&item.second->declares("REPTextureDirect"))item.second->texture("REPTextureDirect",nullptr);
   const auto oldest=std::min_element(textures.begin(),textures.end(),[](const auto& a,const auto& b){return a.second.used<b.second.used;});textures.erase(oldest);++cache.evictions;
  }
  found=textures.emplace(n,TextureEntry{std::move(gpu),++textureClock}).first;++cache.loads;
  return found->second.gpu.base();
 }
 LegacyEffect& effect(const std::string& file){auto& e=effects[file];if(!e)e=std::make_unique<LegacyEffect>(device.Get(),sources,file,LegacyCompiler::ExperimentalD3DX31);return *e;}
 void declarations(){if(launchDecl)return;const D3DVERTEXELEMENT9 launch[]={{0,0,D3DDECLTYPE_FLOAT4,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_POSITION,0},{0,16,D3DDECLTYPE_FLOAT3,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_NORMAL,0},{0,28,D3DDECLTYPE_FLOAT2,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_TEXCOORD,0},{0,36,D3DDECLTYPE_FLOAT1,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_TEXCOORD,1},D3DDECL_END()};const D3DVERTEXELEMENT9 sprite[]={{0,0,D3DDECLTYPE_FLOAT3,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_POSITION,0},{0,12,D3DDECLTYPE_FLOAT2,D3DDECLMETHOD_DEFAULT,D3DDECLUSAGE_TEXCOORD,0},D3DDECL_END()};graphicsCheck(device->CreateVertexDeclaration(launch,&launchDecl),"particle launch declaration");graphicsCheck(device->CreateVertexDeclaration(sprite,&spriteDecl),"explosion declaration");}
 void globals(LegacyEffect& e,const Frame& f,bool alphaWrite){e.technique(alphaWrite?1u:0u);e.environmentLighting(f.lighting);if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",f.viewProjection);const Mat transpose=forward::transpose(f.view);if(e.declares("REPViewMatrixTranspose"))e.matrix("REPViewMatrixTranspose",transpose);if(e.declares("REPTimeParams"))e.vector("REPTimeParams",forward::timeParams(f.totalTime,f.delta,f.accurateTime));}
 void submit(LegacyEffect& e,const void* vertices,UINT stride,UINT count,const std::vector<uint16_t>& ix){if(!count)return;UINT passes=0;graphicsCheck(e.get()->Begin(&passes,0),"particle effect begin");try{for(UINT i=0;i<passes;++i){graphicsCheck(e.get()->BeginPass(i),"particle pass begin");try{graphicsCheck(device->DrawIndexedPrimitiveUP(D3DPT_TRIANGLELIST,0,count*4,count*2,ix.data(),D3DFMT_INDEX16,vertices,stride),"particle draw");}catch(...){e.get()->EndPass();throw;}graphicsCheck(e.get()->EndPass(),"particle pass end");}}catch(...){e.get()->End();throw;}graphicsCheck(e.get()->End(),"particle effect end");}
 void draw(const Quad& p,const Frame& f){if(!p.count)return;forward::validatePass(host,p.hdr,p.motionBlur);declarations();if(launches.empty()){launches=launchMesh(forward::maxQuads,host.random);quadIndices=forward::indices(forward::maxQuads);}auto& e=effect("quadparticle.teq");globals(e,f,p.hdr);EffectSink sink(e.get());forward::quadConstants(sink,p);if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",texture(p.texture));else throw std::runtime_error("quad texture semantic missing");graphicsCheck(device->SetVertexDeclaration(launchDecl.Get()),"quad declaration");submit(e,launches.data(),sizeof(LaunchVertex),static_cast<UINT>(p.count),quadIndices);}
 void draw(const Explosion& p,const Frame& f){forward::validatePass(host,p.hdr,p.motionBlur);declarations();auto& e=effect("eparticle.teq");globals(e,f,p.hdr);EffectSink sink(e.get());forward::explosionConstants(sink,p);e.texture("REPTextureDirect",texture(p.texture));const auto mesh=explosionMesh();const auto ix=forward::indices(1);graphicsCheck(device->SetVertexDeclaration(spriteDecl.Get()),"explosion declaration");submit(e,mesh.data(),sizeof(SpriteVertex),1,ix);}
 LegacyEffect& weatherEffect(bool impact,const Frame& f,const std::string& tex,const V4& color){
  if(!weatherDefinitions)weatherDefinitions=std::make_unique<ShaderDefinitions>(readAsset(df64path::port()/L"out/assets/shader_definitions.bin"));
  const auto* definition=weatherDefinitions->find(impact?"ShaderBoxLinesImpact.xml":"ShaderBoxLines.xml");
  if(!definition)throw std::runtime_error("original render-box shader definition missing");
  auto& e=effect(definition->effect());e.technique(definition->defaultTechnique());e.environmentLighting(f.lighting);
  if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",f.viewProjection);
  if(e.declares("REEnvStandardFogParams"))e.vector("REEnvStandardFogParams",f.lighting.fogParams);
  if(e.declares("REEnvStandardFogColor"))e.vector("REEnvStandardFogColor",f.lighting.fogColor);
  if(e.declares("REPGlobalMaterialDiffuse"))e.vector("REPGlobalMaterialDiffuse",color);
  e.texture("REPTextureDirect",texture(tex));return e;
 }
 template<class Vertex> void weatherBatch(const std::vector<Vertex>& vertices,LegacyEffect& e,DWORD fvf){
  graphicsCheck(device->SetFVF(fvf),"original weather FVF");
  const size_t count=vertices.size()/4;
  for(size_t first=0;first<count;first+=forward::maxQuads){const auto batch=std::min<size_t>(forward::maxQuads,count-first);const auto ix=forward::indices(batch,true);submit(e,vertices.data()+first*4,sizeof(Vertex),static_cast<UINT>(batch),ix);}
 }
 void drawBox(uint64_t guid,BoxState& box,const Frame& f,double accurateTime){
  const auto& p=box.parameters;
  const auto geometry=weather.geometry(guid,box,f.view,accurateTime);
  if(!geometry.main.empty()){auto& e=weatherEffect(false,f,p.texture,p.color);weatherBatch(geometry.main,e,D3DFVF_XYZ|D3DFVF_TEX1);weather.counted(geometry.main.size()/4,0);}
  if(!geometry.impact.empty()){auto& e=weatherEffect(true,f,p.impactTexture,p.color);weatherBatch(geometry.impact,e,D3DFVF_XYZ|D3DFVF_DIFFUSE|D3DFVF_TEX1);weather.counted(0,geometry.impact.size()/4);}
 }

};
ForwardRenderer::ForwardRenderer(IDirect3DDevice9* d,const ResourceCatalog& c,Host h):impl_(std::make_unique<Impl>(d,c,std::move(h))){}ForwardRenderer::~ForwardRenderer()=default;
DrawStats ForwardRenderer::draw(ParticleSystem& system,const Frame& frame,double accurateTime){
 if(accurateTime<0)accurateTime=frame.accurateTime;
 const auto loop=forward::run(system,impl_->weather,impl_->host,frame.lighting,[&](uint64_t guid,Emitter& emitter){
  Restore restore(impl_->device.Get());std::visit([&](auto& data){using T=std::decay_t<decltype(data)>;if constexpr(std::is_same_v<T,BoxState>)impl_->drawBox(guid,data,frame,accurateTime);else impl_->draw(data,frame);},emitter.data);});
 DrawStats out;out.drawn=loop.drawn;out.unsupported=loop.unsupported;out.reasons=loop.reasons;return out;
}
ForwardRenderer::CacheStats ForwardRenderer::cacheStats()const{auto result=impl_->cache;result.residentTextures=impl_->textures.size();result.weatherEmitters=impl_->weather.emitters();result.weatherRays=impl_->weather.rays();const auto& c=impl_->weather.counters();result.weatherUpdates=c.updates;result.weatherMainQuads=c.mainQuads;result.weatherImpactQuads=c.impactQuads;return result;}
void ForwardRenderer::boxStartingDirection(uint64_t guid,const V3& direction){impl_->weather.startingDirection(guid,direction);}
void ForwardRenderer::lost(){impl_->effects.clear();impl_->textures.clear();impl_->launchDecl.Reset();impl_->spriteDecl.Reset();}
}
