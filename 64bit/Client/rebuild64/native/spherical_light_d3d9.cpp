#include <cmath>
#include "spherical_light_d3d9.hpp"
#include "legacy_effect.hpp"
#include "material_resolution.hpp"
#include "asset_io.hpp"
#include "environment_registry.hpp"
#include <algorithm>
#include "df64_paths.hpp"
namespace df64::lights {
struct SphereRenderer::Impl {
 ComPtr<IDirect3DDevice9> device;const ResourceCatalog& catalog;render::ShaderSources sources=loadOriginalShaderSources();
 HMODULE shapeModule=nullptr;~Impl(){volume.Reset();volumeShader.reset();quad.Reset();shader.reset();if(shapeModule)FreeLibrary(shapeModule);}
 std::unique_ptr<LegacyEffect> volumeShader;ComPtr<ID3DXMesh> volume;
 std::unique_ptr<LegacyEffect> shader;ComPtr<ID3DXMesh> quad;std::map<std::string,GpuTexture> textures;
 explicit Impl(IDirect3DDevice9* d,const ResourceCatalog& c):device(d),catalog(c){if(!d)throw std::invalid_argument("sphere light device");}
 void geometry(){
  if(quad)return;
  // Same generator and FVF as013adf20, not guessed billboard dimensions.
  if(!shapeModule)shapeModule=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);HMODULE module=shapeModule;if(!module)throw std::runtime_error("D3DX polygon runtime missing");
  // Keep the D3DX module loaded for the lifetime of the mesh COM vtable.
  auto address=GetProcAddress(module,"D3DXCreatePolygon");decltype(&D3DXCreatePolygon) create=nullptr;static_assert(sizeof(create)==sizeof(address));std::memcpy(&create,&address,sizeof(create));if(!create)throw std::runtime_error("D3DX polygon export missing");
  ComPtr<ID3DXMesh> polygon;graphicsCheck(create(device.Get(),1,4,&polygon,nullptr),"original sphere light polygon");
  ComPtr<ID3DXMesh> prepared;graphicsCheck(polygon->CloneMeshFVF(D3DXMESH_MANAGED,D3DFVF_XYZ|D3DFVF_TEX1,device.Get(),&prepared),"sphere light FVF");
  struct Vertex {float x,y,z,u,v;};static_assert(sizeof(Vertex)==20);Vertex* vertices=nullptr;
  graphicsCheck(prepared->LockVertexBuffer(0,reinterpret_cast<void**>(&vertices)),"sphere light vertices");
  for(DWORD i=0;i<prepared->GetNumVertices();++i){auto& v=vertices[i];if(std::abs(v.x)>=.01f){v.u=v.x>0?1.0f:0.0f;v.v=v.x>0?0.0f:1.0f;}else if(v.y<0){v.u=1;v.v=1;}else if(v.y>0){v.u=0;v.v=0;}else {v.u=.5f;v.v=.5f;}}
  graphicsCheck(prepared->UnlockVertexBuffer(),"sphere light unlock");quad=std::move(prepared);
 }
 IDirect3DBaseTexture9* texture(const std::string& name){
  auto* resource=resolveDdsTexture(catalog,name);if(!resource)resource=catalog.byName(name);if(!resource)throw std::runtime_error("sphere light texture absent: "+name);
  const auto normalized=ResourceCatalog::normalizeName(resource->name);if(normalized.empty()||normalized[0]=='/'||normalized.find(':')!=std::string::npos||normalized.find("..")!=std::string::npos)throw std::runtime_error("unsafe sphere light texture");
  auto found=textures.find(normalized);if(found==textures.end()){
   auto gpu=uploadTexture(device.Get(),readTexture(readAsset(std::filesystem::path(df64path::data())/normalized)));
   if(textures.size()>=64){if(shader&&shader->declares("REPTextureDirect"))shader->texture("REPTextureDirect",nullptr);textures.clear();}
   found=textures.emplace(normalized,std::move(gpu)).first;
  }return found->second.base();
 }
 void volumeGeometry(){
  if(volume)return;geometry();auto address=GetProcAddress(shapeModule,"D3DXCreateSphere");decltype(&D3DXCreateSphere) create=nullptr;static_assert(sizeof(create)==sizeof(address));std::memcpy(&create,&address,sizeof(create));if(!create)throw std::runtime_error("D3DX sphere export missing");
  ComPtr<ID3DXMesh> generated;graphicsCheck(create(device.Get(),.1f,10,10,&generated,nullptr),"original outer sphere");graphicsCheck(generated->CloneMeshFVF(D3DXMESH_MANAGED,D3DFVF_XYZ,device.Get(),&volume),"outer sphere FVF");
 }
 void outer(const std::vector<const Sphere*>& group,const std::array<float,16>& vp,const std::array<float,4>& color){
  volumeGeometry();if(!volumeShader)volumeShader=std::make_unique<LegacyEffect>(device.Get(),sources,"sphericallight.teq",LegacyCompiler::ExperimentalD3DX31);
  auto& effect=*volumeShader;effect.technique(0);effect.matrix("REPViewProjectionMatrix",vp);
  graphicsCheck(device->SetRenderState(D3DRS_TWOSIDEDSTENCILMODE,FALSE),"outer one-sided stencil passes");
  graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_STENCIL,0,1,0),"outer light stencil initialization");
  for(const auto* light:group){
   effect.vector3("LightPosition",light->position);graphicsCheck(effect.get()->SetFloat(effect.parameterInfo("LightRadius").handle,light->outerRadius),"outer light radius");
   UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"outer light begin");
   try{for(UINT i=0;i<passes;++i){graphicsCheck(effect.get()->BeginPass(i),"outer stencil pass");const auto hr=volume->DrawSubset(0);effect.get()->EndPass();graphicsCheck(hr,"outer sphere draw");}}catch(...){effect.get()->End();throw;}
   graphicsCheck(effect.get()->End(),"outer light end");
  }
  //013aea30: palette RGBA -> packed diffuse, srcColor/invSrcColor blend,
  // stencil(ref1 <= count), zero stencil on passing full-screen pixels.
  DWORD packed=0;for(size_t i=0;i<4;++i){const float c=color[i];if(!std::isfinite(c))throw std::runtime_error("nonfinite light palette");const auto n=static_cast<DWORD>(std::lrint(std::clamp(c,0.0f,1.0f)*255.0f+.5f));packed|=n<<(i==0?16:i==1?8:i==2?0:24);}
  struct Screen {float x,y,z,rhw;DWORD color;};static_assert(sizeof(Screen)==20);D3DVIEWPORT9 viewport{};graphicsCheck(device->GetViewport(&viewport),"light viewport");
  const float left=static_cast<float>(viewport.X),top=static_cast<float>(viewport.Y),right=left+static_cast<float>(viewport.Width),bottom=top+static_cast<float>(viewport.Height);
  const Screen vertices[]={{left,bottom,0,1,packed},{left,top,0,1,packed},{right,bottom,0,1,packed},{right,top,0,1,packed}};
  const auto state=[&](D3DRENDERSTATETYPE key,DWORD value){graphicsCheck(device->SetRenderState(key,value),"light composite state");};
  graphicsCheck(device->SetVertexShader(nullptr),"light composite VS");graphicsCheck(device->SetPixelShader(nullptr),"light composite PS");graphicsCheck(device->SetFVF(D3DFVF_XYZRHW|D3DFVF_DIFFUSE),"light composite FVF");graphicsCheck(device->SetTexture(0,nullptr),"light composite texture");
  state(D3DRS_COLORWRITEENABLE,15);state(D3DRS_CULLMODE,D3DCULL_NONE);state(D3DRS_ZENABLE,FALSE);state(D3DRS_ZWRITEENABLE,FALSE);state(D3DRS_LIGHTING,FALSE);state(D3DRS_FOGENABLE,FALSE);state(D3DRS_ALPHATESTENABLE,FALSE);state(D3DRS_ALPHABLENDENABLE,TRUE);state(D3DRS_SRCBLEND,D3DBLEND_SRCCOLOR);state(D3DRS_DESTBLEND,D3DBLEND_INVSRCCOLOR);state(D3DRS_STENCILMASK,0xffffffff);state(D3DRS_STENCILWRITEMASK,0xffffffff);state(D3DRS_TWOSIDEDSTENCILMODE,FALSE);state(D3DRS_STENCILENABLE,TRUE);state(D3DRS_STENCILREF,1);state(D3DRS_STENCILFUNC,D3DCMP_LESSEQUAL);state(D3DRS_STENCILPASS,D3DSTENCILOP_ZERO);state(D3DRS_STENCILFAIL,D3DSTENCILOP_KEEP);state(D3DRS_STENCILZFAIL,D3DSTENCILOP_KEEP);
  graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1),"light diffuse source");graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLORARG1,D3DTA_DIFFUSE),"light diffuse");graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAOP,D3DTOP_SELECTARG1),"light alpha source");graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAARG1,D3DTA_DIFFUSE),"light alpha");graphicsCheck(device->SetTextureStageState(1,D3DTSS_COLOROP,D3DTOP_DISABLE),"light unused stage");
  graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,vertices,sizeof(Screen)),"outer light palette composite");
 }
 void inner(const Sphere& s,const std::array<float,16>& view,const std::array<float,16>& vp){
  geometry();if(!shader)shader=std::make_unique<LegacyEffect>(device.Get(),sources,"spherelight.teq",LegacyCompiler::ExperimentalD3DX31);
  auto& effect=*shader;effect.technique(0);effect.matrix("REPViewProjectionMatrix",vp);effect.matrix("REPViewMatrix",view);effect.texture("REPTextureDirect",texture(s.texture));
  const auto scalar=[&](const char* key,float value){graphicsCheck(effect.get()->SetFloat(effect.parameterInfo(key).handle,value),key);};
  effect.vector3("LightPosition",s.position);effect.vector("LightColor",s.innerColor);scalar("LightRadius",s.innerRadius);scalar("LightIntensity",s.innerIntensity);
  UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"sphere light begin");
  try{for(UINT i=0;i<passes;++i){graphicsCheck(effect.get()->BeginPass(i),"sphere light pass");const auto result=quad->DrawSubset(0);effect.get()->EndPass();graphicsCheck(result,"sphere light original polygon draw");}}catch(...){effect.get()->End();throw;}
  graphicsCheck(effect.get()->End(),"sphere light end");effect.texture("REPTextureDirect",nullptr);
 }
};
SphereRenderer::SphereRenderer(IDirect3DDevice9* d,const ResourceCatalog& c):impl_(std::make_unique<Impl>(d,c)){}SphereRenderer::~SphereRenderer()=default;
SphereRenderer::Stats SphereRenderer::draw(const Spheres& spheres,const std::array<float,16>& view,const std::array<float,16>& vp,const render::LightPalette* palette,double totalTime){
 Stats stats;
 std::array<std::vector<const Sphere*>,8> groups;
 for(const auto& pair:spheres.all()){const auto& light=pair.second;if(!light.on||!light.outerOn)continue;if(!palette||light.outerColor<0||light.outerColor>7){++stats.outerPending;continue;}groups[static_cast<size_t>(light.outerColor)].push_back(&light);}
 if(palette){
  std::array<float,4> lerp{};const float t=static_cast<float>(std::abs(std::sin(totalTime*double(palette->lerpFrequency))));for(size_t k=0;k<4;++k)lerp[k]=palette->lerpColorStart[k]+(palette->lerpColorEnd[k]-palette->lerpColorStart[k])*t;
  const std::array<std::array<float,4>,8> colors{palette->color0,palette->color1,palette->color2,lerp,palette->color4,palette->color5,palette->color6,palette->color7};
  for(size_t i=0;i<groups.size();++i){if(groups[i].empty())continue;ComPtr<IDirect3DStateBlock9> restore;try{graphicsCheck(impl_->device->CreateStateBlock(D3DSBT_ALL,&restore),"outer light save state");impl_->outer(groups[i],vp,colors[i]);stats.outerDrawn+=groups[i].size();}catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}if(restore)restore->Apply();}
 }
 for(const auto& pair:spheres.all()){const auto& light=pair.second;if(!light.on||!light.innerOn)continue;
  ComPtr<IDirect3DStateBlock9> restore;try{graphicsCheck(impl_->device->CreateStateBlock(D3DSBT_ALL,&restore),"sphere light state");impl_->inner(light,view,vp);++stats.innerDrawn;}catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}if(restore)restore->Apply();
 }return stats;
}

void SphereRenderer::lost(){impl_->volume.Reset();impl_->volumeShader.reset();impl_->quad.Reset();impl_->shader.reset();impl_->textures.clear();}
}
