#include "df64_paths.hpp"
#include <cmath>
#include "projected_light_d3d9.hpp"
#include "shadow_geometry.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "resource_catalog.hpp"
#include <d3dx9.h>
#include <cstring>
namespace df64::lights {
namespace {
using Mat=std::array<float,16>;
Mat world(const ProjectedLight& p){const auto& q=p.rotation;const float x=q[0],y=q[1],z=q[2],w=q[3];return {
 p.scale[0]*(1-2*(y*y+z*z)),p.scale[0]*2*(x*y+z*w),p.scale[0]*2*(x*z-y*w),0,
 p.scale[1]*2*(x*y-z*w),p.scale[1]*(1-2*(x*x+z*z)),p.scale[1]*2*(y*z+x*w),0,
 p.scale[2]*2*(x*z+y*w),p.scale[2]*2*(y*z-x*w),p.scale[2]*(1-2*(x*x+y*y)),0,p.position[0],p.position[1],p.position[2],1};}
}
struct ProjectedRenderer::Impl {
 ComPtr<IDirect3DDevice9> device;const ResourceCatalog& catalog;render::ShaderSources sources=loadOriginalShaderSources();HMODULE module=nullptr;
 std::unique_ptr<LegacyEffect> shader;std::map<std::string,ComPtr<ID3DXMesh>> meshes;std::map<std::string,uint64_t> meshUse;uint64_t meshClock=0;
 Impl(IDirect3DDevice9* d,const ResourceCatalog& c):device(d),catalog(c){if(!d)throw std::invalid_argument("projected light device");}
 ~Impl(){meshes.clear();shader.reset();if(module)FreeLibrary(module);}
 template<class F> F function(const char* name){if(!module)module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);if(!module)throw std::runtime_error("original D3DX shadow runtime missing");auto address=GetProcAddress(module,name);if(!address)throw std::runtime_error(std::string("original D3DX export missing: ")+name);F f=nullptr;static_assert(sizeof(f)==sizeof(address));std::memcpy(&f,&address,sizeof(f));return f;}
 ID3DXMesh* geometry(const std::string& name){
  const auto normalized=ResourceCatalog::normalizeName(name);if(normalized.empty()||normalized[0]=='/'||normalized.find(':')!=std::string::npos||normalized.find("..")!=std::string::npos)throw std::runtime_error("unsafe projected mesh resource");
  const auto* resource=catalog.byName("mesh/"+normalized);if(!resource)resource=catalog.byName(normalized);if(!resource)throw std::runtime_error("projected mesh absent: "+name);
  const auto key=ResourceCatalog::normalizeName(resource->name);const auto found=meshes.find(key);if(found!=meshes.end()){meshUse[key]=++meshClock;return found->second.Get();}
  if(std::filesystem::path(key).extension()!=L".x")throw std::runtime_error("projected non-X static/progressive import pending: "+name);
  const auto bytes=readAsset(std::filesystem::path(df64path::data())/key);ComPtr<ID3DXMesh> source,prepared;
  auto load=function<decltype(&D3DXLoadMeshFromXInMemory)>("D3DXLoadMeshFromXInMemory");graphicsCheck(load(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,device.Get(),nullptr,nullptr,nullptr,nullptr,&source),"projected original X mesh");
  graphicsCheck(source->CloneMeshFVF(D3DXMESH_MANAGED|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,device.Get(),&prepared),"projected source declaration");
  if(prepared->GetNumFaces()>100000)throw std::runtime_error("projected source face budget");
  std::vector<DWORD> adjacency(size_t(prepared->GetNumFaces())*3),representatives(prepared->GetNumVertices());graphicsCheck(prepared->GenerateAdjacency(.0001f,adjacency.data()),"projected adjacency");graphicsCheck(prepared->ConvertAdjacencyToPointReps(adjacency.data(),representatives.data()),"projected point representatives");
  ShadowVertex* vertices=nullptr;graphicsCheck(prepared->LockVertexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&vertices)),"projected source vertex lock");std::vector<ShadowV3> positions;positions.reserve(prepared->GetNumVertices());for(DWORD i=0;i<prepared->GetNumVertices();++i)positions.push_back(vertices[i].position);prepared->UnlockVertexBuffer();
  DWORD* indices=nullptr;graphicsCheck(prepared->LockIndexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&indices)),"projected source index lock");const std::vector<uint32_t> ix(indices,indices+size_t(prepared->GetNumFaces())*3);prepared->UnlockIndexBuffer();
  const auto geometry=shadowGeometry(positions,ix,std::vector<uint32_t>(representatives.begin(),representatives.end()));ComPtr<ID3DXMesh> volume;
  auto create=function<decltype(&D3DXCreateMeshFVF)>("D3DXCreateMeshFVF");graphicsCheck(create(static_cast<DWORD>(geometry.indices.size()/3),static_cast<DWORD>(geometry.vertices.size()),D3DXMESH_MANAGED|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,device.Get(),&volume),"projected repaired mesh");
  static_assert(sizeof(ShadowVertex)==24);void* data=nullptr;graphicsCheck(volume->LockVertexBuffer(0,&data),"projected volume vertices");std::memcpy(data,geometry.vertices.data(),geometry.vertices.size()*sizeof(ShadowVertex));volume->UnlockVertexBuffer();graphicsCheck(volume->LockIndexBuffer(0,&data),"projected volume indices");std::memcpy(data,geometry.indices.data(),geometry.indices.size()*sizeof(uint32_t));volume->UnlockIndexBuffer();DWORD* attributes=nullptr;graphicsCheck(volume->LockAttributeBuffer(0,&attributes),"projected volume subsets");std::fill(attributes,attributes+geometry.indices.size()/3,0);volume->UnlockAttributeBuffer();
  // Port cache cap: at 64 entries the least recently used mesh is released (was: the whole cache, which reloaded
  // every .x each frame once more than 64 were in view). D3DX COM module remains loaded until all meshes are released.
  if(meshes.size()>=64){auto oldest=meshUse.begin();for(auto it=meshUse.begin();it!=meshUse.end();++it)if(it->second<oldest->second)oldest=it;
   if(oldest!=meshUse.end()){meshes.erase(oldest->first);meshUse.erase(oldest);}else meshes.clear();}
  meshUse[key]=++meshClock;return meshes.emplace(key,std::move(volume)).first->second.Get();
 }
 void composite(const std::array<float,4>& color){
  DWORD packed=0;for(size_t i=0;i<4;++i){const auto n=static_cast<DWORD>(std::lrint(std::clamp(color[i],0.0f,1.0f)*255.0f+.5f));packed|=n<<(i==0?16:i==1?8:i==2?0:24);}
  struct Screen {float x,y,z,rhw;DWORD color;};D3DVIEWPORT9 vp{};graphicsCheck(device->GetViewport(&vp),"projected viewport");const float l=float(vp.X),t=float(vp.Y),r=l+float(vp.Width),b=t+float(vp.Height);const Screen vertices[]={{l,b,0,1,packed},{l,t,0,1,packed},{r,b,0,1,packed},{r,t,0,1,packed}};
  graphicsCheck(device->SetVertexShader(nullptr),"projected composite VS");graphicsCheck(device->SetPixelShader(nullptr),"projected composite PS");graphicsCheck(device->SetFVF(D3DFVF_XYZRHW|D3DFVF_DIFFUSE),"projected composite FVF");
  const auto state=[&](D3DRENDERSTATETYPE name,DWORD value){graphicsCheck(device->SetRenderState(name,value),"projected composite state");};
  state(D3DRS_CULLMODE,D3DCULL_NONE);state(D3DRS_ZENABLE,FALSE);state(D3DRS_ZWRITEENABLE,FALSE);state(D3DRS_LIGHTING,FALSE);state(D3DRS_FOGENABLE,FALSE);state(D3DRS_ALPHATESTENABLE,FALSE);state(D3DRS_ALPHABLENDENABLE,TRUE);state(D3DRS_SRCBLEND,D3DBLEND_SRCALPHA);state(D3DRS_DESTBLEND,D3DBLEND_INVSRCALPHA);state(D3DRS_BLENDOP,D3DBLENDOP_ADD);state(D3DRS_COLORWRITEENABLE,7);state(D3DRS_STENCILENABLE,TRUE);state(D3DRS_STENCILREF,1);state(D3DRS_STENCILMASK,~DWORD(0));state(D3DRS_STENCILWRITEMASK,~DWORD(0));state(D3DRS_STENCILFUNC,D3DCMP_LESSEQUAL);state(D3DRS_STENCILFAIL,D3DSTENCILOP_KEEP);state(D3DRS_STENCILZFAIL,D3DSTENCILOP_KEEP);state(D3DRS_STENCILPASS,D3DSTENCILOP_ZERO);
  graphicsCheck(device->SetTexture(0,nullptr),"projected composite texture");graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1),"projected composite color");graphicsCheck(device->SetTextureStageState(0,D3DTSS_COLORARG1,D3DTA_DIFFUSE),"projected composite diffuse");graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAOP,D3DTOP_SELECTARG1),"projected composite alpha");graphicsCheck(device->SetTextureStageState(0,D3DTSS_ALPHAARG1,D3DTA_DIFFUSE),"projected composite alpha value");graphicsCheck(device->SetTextureStageState(1,D3DTSS_COLOROP,D3DTOP_DISABLE),"projected composite second stage");graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,vertices,sizeof(Screen)),"projected palette composite");
 }
};
ProjectedRenderer::ProjectedRenderer(IDirect3DDevice9* d,const ResourceCatalog& c):impl_(std::make_unique<Impl>(d,c)){}ProjectedRenderer::~ProjectedRenderer()=default;
ProjectedRenderer::Stats ProjectedRenderer::draw(const ProjectedLights& lights,const Mat& view,const Mat& vp,bool staticOnly){
 Stats stats;auto& m=*impl_;std::array<std::vector<const ProjectedLight*>,3> groups;
 for(auto id:lights.order()){const auto& p=lights.all().at(id);if(!p.on||p.staticOnly!=staticOnly)continue;if(p.color<0||p.color>2){++stats.invalidPalette;continue;}groups[size_t(p.color)].push_back(&p);}
 if(std::all_of(groups.begin(),groups.end(),[](const auto& g){return g.empty();}))return stats;
 ComPtr<IDirect3DStateBlock9> saved;graphicsCheck(m.device->CreateStateBlock(D3DSBT_ALL,&saved),"projected saved state");struct Restore {IDirect3DStateBlock9* state;~Restore(){state->Apply();}} restore{saved.Get()};
 if(!m.shader)m.shader=std::make_unique<LegacyEffect>(m.device.Get(),m.sources,"splatterlight.teq",LegacyCompiler::ExperimentalD3DX31);
 auto& effect=*m.shader;effect.technique(0);effect.matrix("REPViewMatrix",view);effect.matrix("REPViewProjectionMatrix",vp);
 for(size_t group=0;group<groups.size();++group){if(groups[group].empty())continue;graphicsCheck(m.device->Clear(0,nullptr,D3DCLEAR_STENCIL,0,1,0),"projected stencil initialization");graphicsCheck(m.device->SetRenderState(D3DRS_TWOSIDEDSTENCILMODE,FALSE),"projected one-sided passes");
  for(const auto* light:groups[group])try{auto* mesh=m.geometry(light->mesh);effect.vector3("LightPosition",light->position);effect.matrix("LightMatrix",world(*light));UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"projected begin");try{for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect.get()->BeginPass(pass),"projected pass");const auto hr=mesh->DrawSubset(0);effect.get()->EndPass();graphicsCheck(hr,"projected volume draw");}}catch(...){effect.get()->End();throw;}graphicsCheck(effect.get()->End(),"projected end");++stats.drawn;}catch(const std::exception& e){++stats.failed;++stats.reasons[e.what()];}
  m.composite(lights.palette()[group]);
 }
 return stats;
}
void ProjectedRenderer::lost(){impl_->meshes.clear();impl_->meshUse.clear();impl_->shader.reset();}
}
