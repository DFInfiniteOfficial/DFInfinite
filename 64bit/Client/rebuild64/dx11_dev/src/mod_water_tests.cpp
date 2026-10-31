// Enhanced water/sky fixtures (hidden, offscreen DX11; one never-shown D3D9 popup only to decode skydome4.x with D3DX
// exactly as env_tests does). Real data: the S18 unified world scene (terrain + all routed props, coast and mud water)
// from the world_scene cameras, plus a U18 river/waterfall fixture (u18.lvl objects read-only through the existing
// level/binding/mesh loaders; these water effects are unrouted in classic, i.e. invisible as in the x64 client).
// Each view at day/dusk/night through the real environment driver: classic (original effects, original sky with cloud
// history) vs enhanced (mod_sky + original clouds/planets, mod_water). Reports GPU ms, black/NaN pixel counts and a
// temporal-stability metric over an 8-frame sequence. Outputs: dx11_dev/reports/mod_water/.
#include "mod_water.hpp"
#include "mod_sky.hpp"
#include "env_sky.hpp"
#include "world_scene_data.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "environment_driver.hpp"
#include "misc_integration.hpp"
#include "d3dx_runtime.hpp"
#include "asset_io.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "bitmap.hpp"
#include "terrain.hpp"
#include "terrain_materials.hpp"
#include "world_bindings.hpp"
#include "world_transform.hpp"
#include "level.hpp"
#include <d3d9.h>
#include <d3dx9.h>
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
using dx11::ComPtr;
namespace {
constexpr UINT W=512,H=512;constexpr size_t N=size_t(W)*H;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dataRoot=df64path::data(),portRoot=df64path::port(),reports=df64path::port()/L"dx11_dev\\reports\\mod_water",
 packs=df64path::port()/L"dx11_dev\\out\\fixed_function";
void checked(HRESULT s,const char* what){if(FAILED(s))throw std::runtime_error(std::string("mod water tests: ")+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb,uint32_t w,uint32_t h){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("png");}
std::vector<uint8_t> rgbOf(const Bytes& bgra){std::vector<uint8_t> rgb(bgra.size()/4*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){rgb[j]=bgra[i+2];rgb[j+1]=bgra[i+1];rgb[j+2]=bgra[i];}return rgb;}

// skydome4.x through D3DX (same export/flags as CloudLayer::load and env_tests Ref9::dome).
std::pair<render::MeshData,std::vector<env::DomeSubset>> loadDome(){
 HWND window=CreateWindowExW(0,L"STATIC",L"DF64 hidden dome loader",WS_POPUP,0,0,8,8,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("dome window");
 struct Cleanup {HWND w;~Cleanup(){DestroyWindow(w);}} cleanup{window};
 ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=8;pp.BackBufferHeight=8;
 ComPtr<IDirect3DDevice9> device;checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"D3D9 device");
 const auto bytes=readAsset(dataRoot/L"mesh/skydome4.x");ID3DXBuffer* materials=nullptr;DWORD materialCount=0;ID3DXMesh* raw=nullptr;
 checked(misc::D3DXRuntime::get().loadMeshFromXInMemory(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,device.Get(),nullptr,&materials,nullptr,&materialCount,&raw),"skydome4.x");
 if(materials)materials->Release();ComPtr<ID3DXMesh> mesh;mesh.Attach(raw);D3DVERTEXELEMENT9 decl[MAX_FVF_DECL_SIZE]{};checked(mesh->GetDeclaration(decl),"dome decl");
 render::MeshData out;out.stride=mesh->GetNumBytesPerVertex();out.vertexCount=mesh->GetNumVertices();out.indexCount=mesh->GetNumFaces()*3;out.indexFormat=(mesh->GetOptions()&D3DXMESH_32BIT)?render::IndexFormat::UInt32:render::IndexFormat::UInt16;
 for(const auto* e=decl;e->Stream!=0xff;++e){render::Attribute a;a.offset=e->Offset;a.semanticIndex=e->UsageIndex;
  switch(e->Type){case D3DDECLTYPE_FLOAT2:a.format=render::VertexFormat::Float2;break;case D3DDECLTYPE_FLOAT3:a.format=render::VertexFormat::Float3;break;case D3DDECLTYPE_FLOAT4:a.format=render::VertexFormat::Float4;break;case D3DDECLTYPE_D3DCOLOR:a.format=render::VertexFormat::Bgra8Unorm;break;default:throw std::runtime_error("dome type");}
  switch(e->Usage){case D3DDECLUSAGE_POSITION:a.semantic=render::Semantic::Position;break;case D3DDECLUSAGE_NORMAL:a.semantic=render::Semantic::Normal;break;case D3DDECLUSAGE_TEXCOORD:a.semantic=render::Semantic::TexCoord;break;case D3DDECLUSAGE_COLOR:a.semantic=render::Semantic::Color;break;default:throw std::runtime_error("dome usage");}
  out.attributes.push_back(a);}
 void* p=nullptr;checked(mesh->LockVertexBuffer(D3DLOCK_READONLY,&p),"vb");out.vertices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+size_t(out.stride)*out.vertexCount);mesh->UnlockVertexBuffer();
 const size_t ib=out.indexFormat==render::IndexFormat::UInt32?4:2;checked(mesh->LockIndexBuffer(D3DLOCK_READONLY,&p),"ib");out.indices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+ib*out.indexCount);mesh->UnlockIndexBuffer();
 DWORD attributes=0;checked(mesh->GetAttributeTable(nullptr,&attributes),"attr");std::vector<D3DXATTRIBUTERANGE> table(attributes);if(attributes)checked(mesh->GetAttributeTable(table.data(),&attributes),"attr table");
 DWORD subsets=std::max<DWORD>(std::max(materialCount,attributes),1);std::vector<env::DomeSubset> list;for(DWORD s=0;s<subsets;++s){env::DomeSubset d;for(const auto& r:table)if(r.AttribId==s){d.firstFace=r.FaceStart;d.faceCount=r.FaceCount;}list.push_back(d);}
 return {std::move(out),std::move(list)};}

// ---- U18 river/waterfall fixture: terrain tiles + water subsets near the river object (read-only loaders) ----
struct LevelWater {render::WorldSceneData scene;std::vector<std::pair<size_t,std::string>> water;   // prop draw index, effect
 std::vector<render::WorldCamera> cameras;};
render::WorldCamera makeCamera(const std::string& name,const V3& eye,const V3& target,float zf=500){
 render::WorldCamera c;c.name=name;c.eye=eye;c.target=target;c.fov=.785398f;c.nearPlane=1;c.farPlane=zf;
 const auto nz=[](V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return V3{v[0]/l,v[1]/l,v[2]/l};};
 const auto cr=[](const V3& a,const V3& b){return V3{a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};};const auto dt=[](const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];};
 const auto z=nz({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=nz(cr({0,1,0},z)),y=cr(z,x);
 c.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dt(x,eye),-dt(y,eye),-dt(z,eye),1};
 const float h=1/std::tan(c.fov*.5f);c.projection={h,0,0,0,0,h,0,0,0,0,zf/(zf-1),1,0,0,-zf/(zf-1),0};c.viewProjection=mod::multiply(c.view,c.projection);return c;}
LevelWater loadU18(){
 LevelWater out;auto& s=out.scene;WorldBindings bindings(readAsset(portRoot/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(portRoot/L"out/assets/shader_definitions.bin"));
 TerrainMaterials materials(readAsset(portRoot/L"out/assets/terrain_materials.bin"));ResourceCatalog catalog(readAsset(portRoot/L"out/assets/archive_index.raw"));
 const auto level=readLevel(readAsset(dataRoot/L"level/u18.lvl"));
 // focus: the river (guid 696256307, Water_river) and the white order fountain (696256847, waterwaves_static + waterfall)
 std::map<uint32_t,V3> focus;std::map<std::string,size_t> meshIndex;std::map<uint32_t,size_t> texIndex;
 for(const auto& o:level.objects)if(o.guid==696256307u||o.guid==696256847u)focus[o.guid]={o.position[0],o.position[1],o.position[2]};
 if(focus.size()!=2)throw std::runtime_error("u18 river/fountain objects absent");
 // surf view: the tile's terrain_*_surf strip (waverwaves); focus on the strip vertex nearest the strip centroid
 uint32_t surfGuid=0;
 for(const auto& o:level.objects){const auto* b=bindings.find(o.typeId);if(!b)continue;const auto name=std::filesystem::path(b->mesh).filename().string();
  if(name.rfind("terrain_",0)!=0||name.find("_surf.sfm")==std::string::npos)continue;const auto m=readStaticMesh(readAsset(dataRoot/L"mesh"/b->mesh));if(m.positions.empty())continue;const auto w=placementMatrix(o);
  std::vector<V3> pts;V3 c{0,0,0};for(const auto& q:m.positions){pts.push_back({q[0]*w[0]+q[1]*w[4]+q[2]*w[8]+w[12],q[0]*w[1]+q[1]*w[5]+q[2]*w[9]+w[13],q[0]*w[2]+q[1]*w[6]+q[2]*w[10]+w[14]});for(int k=0;k<3;++k)c[k]+=pts.back()[k]/m.positions.size();}
  V3 best=pts[0];float bd=1e30f;for(const auto& q:pts){const float d=(q[0]-c[0])*(q[0]-c[0])+(q[2]-c[2])*(q[2]-c[2]);if(d<bd){bd=d;best=q;}}
  focus[o.guid]=best;surfGuid=o.guid;std::cout<<"u18 surf strip "<<name<<" guid "<<o.guid<<" at "<<best[0]<<","<<best[1]<<","<<best[2]<<"\n";break;}
 const auto isNear=[&](const std::array<float,3>& p,float r){for(const auto& [g,f]:focus){(void)g;const float dx=p[0]-f[0],dz=p[2]-f[2];if(dx*dx+dz*dz<r*r)return true;}return false;};
 for(const auto& o:level.objects){const auto* b=bindings.find(o.typeId);if(!b)continue;
  if(std::filesystem::path(b->mesh).extension()==".ter"){const auto terrain=readTerrain(readAsset(dataRoot/L"mesh"/b->mesh));
   bool close=false;for(const auto& v:terrain.vertices){if(isNear({v.position[0]+o.position[0],0,v.position[2]+o.position[2]},90)){close=true;break;}}if(!close)continue;
   const size_t mesh=s.terrainMeshes.size();s.terrainMeshes.push_back(prepareTerrain(terrain));const auto world=placementMatrix(o);
   for(size_t sub=0;sub<terrain.materials.size();++sub){const auto& chunk=terrain.materials[sub];if(chunk.ranges.size()!=1)continue;const auto* authored=authoredSubsetShader(*b,static_cast<uint32_t>(sub),shaders);if(!authored)continue;
    render::WorldTerrainDraw d;d.mesh=mesh;d.effect=ResourceCatalog::normalizeName(authored->effect());d.technique=authored->defaultTechnique();d.range=chunk.ranges[0];d.world=world;bool ok=true;
    for(const auto id:chunk.palette){auto t=texIndex.find(id);if(t==texIndex.end()){const auto* m=materials.find(id);const auto* r=m?resolveDdsTexture(catalog,m->layers[0].name+".dds"):nullptr;if(!r){ok=false;break;}s.terrainTextures.push_back(prepareTexture(readTexture(readAsset(dataRoot/r->name))));t=texIndex.emplace(id,s.terrainTextures.size()-1).first;}d.textures.push_back(t->second);}
    if(ok){s.order.push_back({render::WorldDrawKind::Terrain,s.terrain.size()});s.terrain.push_back(std::move(d));}}
   continue;}
  if(o.space||o.flags)continue;
  // tile-anchored meshes (terrain_*_surf/_water strips) sit at the tile origin: keep them when any vertex is near a focus
  const bool tileMesh=std::filesystem::path(b->mesh).filename().string().rfind("terrain_",0)==0;
  if(!isNear(o.position,40)&&!tileMesh)continue;
  auto mi=meshIndex.find(b->mesh);StaticMesh source;
  try{source=readStaticMesh(readAsset(dataRoot/L"mesh"/b->mesh));}catch(const std::exception&){continue;}if(source.animated)continue;
  if(!isNear(o.position,40)){bool close=false;for(const auto& q:source.positions)if(isNear({q[0]+o.position[0],0,q[2]+o.position[2]},60)){close=true;break;}if(!close)continue;}
  if(mi==meshIndex.end()){s.props.meshes.push_back(prepareMesh(source));mi=meshIndex.emplace(b->mesh,s.props.meshes.size()-1).first;}
  for(size_t sub=0;sub<source.materials.size();++sub){const auto range=meshSubsetRange(source,sub);const auto* shader=authoredSubsetShader(*b,range.attribute,shaders);if(!shader)continue;
   const auto effect=ResourceCatalog::normalizeName(shader->effect());render::PropSceneDraw d;d.mesh=mi->second;d.effect=effect;d.technique=shader->defaultTechnique();d.object=o.guid;d.range=range;d.world=placementMatrix(o);
   const bool water=mod::waterKindForEffect(effect)!=mod::WaterKind::None;
   if(!water&&effect!="defaultshader.teq"&&effect!="defaultshader_a.teq"&&effect!="defaultshader_a_cw.teq")continue;
   const auto* ov=authoredTextureOverride(*b,range.attribute,0);const auto* res=ov&&!ov->authoredName.empty()?resolveDdsTexture(catalog,ov->authoredName):nullptr;
   if(!res&&water)for(const auto& layer:shader->textures)if(layer.name!="SF_DEFAULT"){res=resolveDdsTexture(catalog,layer.name);if(!res)res=catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));if(res)break;}
   if(!res&&!water)continue;
   if(res){auto t=texIndex.find(res->id+0x80000000u);if(t==texIndex.end()){try{const auto bytes=readAsset(dataRoot/res->name);s.props.textures.push_back(prepareTexture(bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?readBmp24(bytes):std::filesystem::path(res->name).extension()==".tga"?readTga(bytes):readTexture(bytes)));t=texIndex.emplace(res->id+0x80000000u,s.props.textures.size()-1).first;}catch(const std::exception&){if(!water)continue;}}
    if(t!=texIndex.end())d.texture=t->second;else d.texture=SIZE_MAX;}else d.texture=SIZE_MAX;
   d.water=water;if(water)out.water.push_back({s.props.draws.size(),effect});else s.order.push_back({render::WorldDrawKind::Prop,s.props.draws.size()});s.props.draws.push_back(std::move(d));}
 }
 // cameras: look at each focus object from a few metres above the ground
 const auto fountain=focus[696256847u];
 const auto riverAt=focus[696256307u];V3 best{};float bestD=1e30f;
 for(const auto& [i,e]:out.water){(void)e;const auto& d=s.props.draws[i];if(d.object!=696256307u)continue;const auto& m=s.props.meshes[d.mesh];
  for(uint32_t v=d.range.firstVertex;v<d.range.firstVertex+d.range.vertexCount;++v){float p[3];std::memcpy(p,m.vertices.data()+size_t(v)*m.stride,12);const auto& w=d.world;
   const V3 q{p[0]*w[0]+p[1]*w[4]+p[2]*w[8]+w[12],p[0]*w[1]+p[1]*w[5]+p[2]*w[9]+w[13],p[0]*w[2]+p[1]*w[6]+p[2]*w[10]+w[14]};const float dd=(q[0]-riverAt[0])*(q[0]-riverAt[0])+(q[2]-riverAt[2])*(q[2]-riverAt[2]);if(dd<bestD){bestD=dd;best=q;}}}
 if(bestD>1e29f)throw std::runtime_error("river mesh empty");
 out.cameras.push_back(makeCamera("u18_river",{best[0]-16,best[1]+9,best[2]-16},{best[0]+6,best[1],best[2]+6}));
 if(surfGuid){const auto sp=focus[surfGuid];out.cameras.push_back(makeCamera("u18_surf",{sp[0]-14,sp[1]+7,sp[2]-14},{sp[0]+4,sp[1],sp[2]+4},800));}
 out.cameras.push_back(makeCamera("u18_fountain",{fountain[0]-9,fountain[1]+4.5f,fountain[2]-9},{fountain[0],fountain[1]+1.5f,fountain[2]}));
 std::cout<<"u18 fixture: "<<s.terrain.size()<<" terrain draws, "<<s.order.size()-s.terrain.size()<<" prop draws, "<<out.water.size()<<" water subsets:";for(const auto& w:out.water)std::cout<<' '<<w.second;std::cout<<"\n";
 return out;}

struct Session {
 render::EnvironmentClientDriver driver;render::EnvironmentState state;double now=-1;
 Session(const render::EnvironmentData& data,float zn,float zf):driver(data){state.requests().camera(driver.cameraGuid(),zn,zf);driver.cameraReady(true);}
 void dispatch(const std::vector<render::EnvRequest>& r){if(!r.empty())state.dispatch(r);}
 void advance(double t){if(now<0)for(double s:{0.0,0.1,0.2}){dispatch(driver.tick(s));now=s;}while(now+1.0<t){now+=1.0;dispatch(driver.tick(now));}if(t>now){now=t;dispatch(driver.tick(t));}}
};

struct Renderer {
 dx11::Device gpu;mod::SceneTargets11 targets;dx11::ComPtr<ID3D11SamplerState> sampling;env::SkyRenderer11 sky;std::unique_ptr<env::EnvironmentFrameBuilder> builder;
 mod::WaterRenderer11 water;mod::EnhancedSky11 enhancedSky;bool modSky=false;   // default: enhanced water under the CLASSIC sky (--mod-sky for mod_sky)
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::map<bool,std::unique_ptr<dx11::PassState>> states;};
 std::map<std::pair<std::string,uint32_t>,Material> materials;
 std::map<std::pair<const void*,std::string>,dx11::OriginalMesh> meshes;std::map<const void*,dx11::OriginalMesh> buffers;std::map<const void*,dx11::ComPtr<ID3D11ShaderResourceView>> textures;
 dx11::ComPtr<ID3D11Query> disjoint,t0,t1,t2,t3;double skyMs=0,opaqueMs=0,waterMs=0;env::EnvironmentFrame last;
 Renderer():gpu(dx11::Driver::Hardware),targets((gpu.resize(W,H),gpu),W,H),sky(gpu),water(gpu),enhancedSky(gpu){
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
  D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};checked(gpu.device()->CreateQuery(&q,&disjoint),"query");q.Query=D3D11_QUERY_TIMESTAMP;for(auto* p:{t0.GetAddressOf(),t1.GetAddressOf(),t2.GetAddressOf(),t3.GetAddressOf()})checked(gpu.device()->CreateQuery(&q,p),"ts");resetHistory();}
 void resetHistory(){builder=std::make_unique<env::EnvironmentFrameBuilder>([this](const std::string& n){return sky.cloudTextureLoads(n);});}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[{effect,technique}];if(m.program)return m;
  m.data=render::readEffectData(readAsset(packs/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass effect: "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);return m;}
 dx11::PassState& state(Material& m,uint32_t technique,const render::EffectState& inherited){auto& s=m.states[inherited.fog];if(!s){const auto& pass=m.data.pass(technique,0);auto states=pass.states;states.erase("DitherEnable");s=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,inherited));}return *s;}
 ID3D11ShaderResourceView* texture(const render::TextureData& t){auto& v=textures[&t];if(!v)v=dx11::uploadOriginalTexture(gpu,t);return v.Get();}
 const dx11::OriginalMesh& mesh(const render::MeshData& data,const std::string& effect,const std::vector<uint8_t>& vs){auto it=meshes.find({&data,effect});if(it==meshes.end())it=meshes.emplace(std::make_pair(static_cast<const void*>(&data),effect),dx11::uploadOriginalMesh(gpu,data,vs)).first;return it->second;}
 // Original terrain + props (env-bound, as env_tests Path11). Water props: classic -> original programs; enhanced -> collected.
 struct WaterRef {const render::PropSceneDraw* draw;std::string effect;};
 void drawOriginal(const render::WorldSceneData& s,const env::EnvironmentFrame& f,const Mat& viewProjection,bool enhanced,std::vector<WaterRef>& waterOut){
  auto* c=gpu.context();const auto fogColor=unpack(f.lighting.packedFogColor&0xffffffu);const auto inherited=env::SkyRenderer11::inherited(f);const auto& l=f.lighting;
  for(const auto& ref:s.order){
   if(ref.kind==render::WorldDrawKind::Terrain){const auto& t=s.terrain[ref.index];auto& m=material(t.effect,t.technique);auto& p=*m.program;const auto& mm=mesh(s.terrainMeshes[t.mesh],t.effect,m.data.programs[m.data.pass(t.technique,0).vertex].bytecode);
    p.matrix("REPWorldMatrix",t.world);p.matrix("REPViewProjectionMatrix",viewProjection);env::SkyRenderer11::bindEnvironment(p,l);
    for(size_t k=0;k<t.textures.size();++k){const auto n="NearSampler"+std::to_string(k);p.texture(n,texture(s.terrainTextures[t.textures[k]]));p.sampler(n,sampling.Get());}
    state(m,t.technique,inherited).bind(c,&p,fogColor);p.bind(c);mm.draw(c,t.range.firstFace*3,t.range.faceCount*3);continue;}
   const auto& d=s.props.draws[ref.index];
   if(mod::waterKindForEffect(d.effect)!=mod::WaterKind::None&&(enhanced||d.effect!="water_coast.teq"&&d.effect!="water_mud.teq")){waterOut.push_back({&d,d.effect});continue;}
   if(d.metal||d.textureAnimation)continue;   // not needed for the water views (env_tests binding subset)
   auto& m=material(d.effect,d.technique);auto& p=*m.program;const auto& mm=mesh(s.props.meshes[d.mesh],d.effect,m.data.programs[m.data.pass(d.technique,0).vertex].bytecode);
   p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",viewProjection);env::SkyRenderer11::bindEnvironment(p,l);
   const std::array<float,4> tp=f.timeParams;
   if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto wind=render::windParams(l);const auto dir=render::windDirection(l);const auto ow=render::windDirectionObjectSpace(l,d.world);
    p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);p.floats("REPEyePos",f.camera.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);}
   if(d.water){const auto wind=render::windParams(l);p.floats("REPTimeParams",tp.data(),4);p.floats("REEnvWindParams",wind.data(),4);for(const auto& layer:d.layers){const auto n="DF64_REPTexture"+std::to_string(layer.first);p.texture(n,texture(s.props.textures[layer.second]));p.sampler(n,sampling.Get());}}
   p.texture("LinearSampler_2",texture(s.props.textures[d.texture]));p.sampler("LinearSampler_2",sampling.Get());
   state(m,d.technique,inherited).bind(c,&p,fogColor);p.bind(c);mm.draw(c,d.range.firstFace*3,d.range.faceCount*3);}
 }
 struct Result {Bytes image;size_t waterDraws=0;mod::V3 fog{};mod::SkyLights lights;mod::V3 planetColour{},ambient{};};
 Result frame(const render::WorldSceneData& s,Session& session,double t,double dt,const render::WorldCamera& cam,bool enhanced,bool drawWater=true){
  Result r;env::EnvCamera ec;ec.eye=cam.eye;ec.view=cam.view;ec.projection=cam.projection;last=builder->build(session.state,t,dt,ec);auto f=last;auto* c=gpu.context();
  const auto viewProjection=render::legacySampleGrid(cam.viewProjection,W,H);
  r.lights=mod::collectSkyLights(session.state.requests().registry());
  r.planetColour={f.lighting.planetaryColor[0],f.lighting.planetaryColor[1],f.lighting.planetaryColor[2]};r.ambient={f.lighting.ambient[0],f.lighting.ambient[1],f.lighting.ambient[2]};
  const mod::V3 serverFog{f.lighting.fogColor[0],f.lighting.fogColor[1],f.lighting.fogColor[2]};r.lights.tint=serverFog;r.fog=enhanced&&modSky?mod::fogColourFor(r.lights,serverFog):serverFog;
  ID3D11ShaderResourceView* cube=nullptr;
  if(enhanced&&modSky){cube=enhancedSky.updateCube(c,r.lights,r.fog,float(t));   // derived fog colour (visibility unchanged)
   f.lighting.fogColor={r.fog[0],r.fog[1],r.fog[2],0};f.lighting.packedFogColor=render::packFogColorRgb(r.fog);if(f.clearColor)f.clearColor=f.lighting.packedFogColor;}
  c->Begin(disjoint.Get());c->End(t0.Get());
  gpu.clear(env::SkyRenderer11::clearColor(f));ID3D11RenderTargetView* target=gpu.target();c->OMSetRenderTargets(1,&target,targets.depthView());c->ClearDepthStencilView(targets.depthView(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
  D3D11_VIEWPORT vp{0,0,float(W),float(H),0,1};c->RSSetViewports(1,&vp);
  if(enhanced&&modSky){enhancedSky.draw(c,viewProjection,cam.eye,r.lights,r.fog,float(t),W,H);sky.draw(c,mod::cloudsAndPlanetsOnly(f));}else sky.draw(c,f);
  c->RSSetViewports(1,&vp);c->End(t1.Get());
  std::vector<WaterRef> waterRefs;drawOriginal(s,f,viewProjection,enhanced,waterRefs);c->End(t2.Get());
  if(enhanced&&drawWater&&!waterRefs.empty()){
   targets.resolve(c,gpu.target());
   mod::WaterFrame wf;wf.view=cam.view;wf.viewProjection=viewProjection;wf.eye=cam.eye;wf.time=float(t);
   const bool day=r.lights.hasSun&&r.lights.sun[1]>-.05f;wf.sunDirection=day?r.lights.sun:r.lights.moon;
   const auto& l=f.lighting;wf.sunColor={l.planetaryColor[0],l.planetaryColor[1],l.planetaryColor[2]};wf.sunIntensity=day?1.f:.35f;wf.ambient={l.ambient[0],l.ambient[1],l.ambient[2]};
   wf.fogColor=r.fog;wf.fogParams=l.fogParams;wf.fog=f.fogObject&&l.fogRender.enable;wf.skyCube=cube;wf.scene=&targets;
   if(!cube){wf.skyHorizon=serverFog;wf.skyZenith={serverFog[0]*.82f,serverFog[1]*.86f,serverFog[2]*.95f};}   // classic sky: flat fog-coloured dome
   const auto wd=render::windDirection(l);wf.windDirection={wd[0],wd[1],wd[2]};wf.windSpeed=render::windParams(l)[3];
   water.begin(c,wf);
   for(const auto& w:waterRefs){const auto& d=*w.draw;auto& b=buffers[&s.props.meshes[d.mesh]];if(!b.vertices)b=dx11::uploadOriginalMeshBuffers(gpu,s.props.meshes[d.mesh]);
    mod::WaterRenderer11::Item item;item.kind=mod::waterKindForEffect(w.effect);item.mesh=&s.props.meshes[d.mesh];item.buffers=&b;item.firstIndex=d.range.firstFace*3;item.indexCount=d.range.faceCount*3;item.world=d.world;
    item.originalLayer=d.texture<s.props.textures.size()&&item.kind==mod::WaterKind::Waterfall?texture(s.props.textures[d.texture]):nullptr;water.draw(c,item);++r.waterDraws;}
   water.end(c);ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,targets.depthView());}
  c->End(t3.Get());c->End(disjoint.Get());
  D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(c->GetData(disjoint.Get(),&dj,sizeof dj,0)==S_FALSE){}
  UINT64 a=0,b=0,cc=0,d=0;while(c->GetData(t0.Get(),&a,8,0)==S_FALSE){}while(c->GetData(t1.Get(),&b,8,0)==S_FALSE){}while(c->GetData(t2.Get(),&cc,8,0)==S_FALSE){}while(c->GetData(t3.Get(),&d,8,0)==S_FALSE){}
  if(!dj.Disjoint&&dj.Frequency){skyMs=double(b-a)*1000/dj.Frequency;opaqueMs=double(cc-b)*1000/dj.Frequency;waterMs=double(d-cc)*1000/dj.Frequency;}
  r.image=gpu.readbackBgra();return r;}
};
double median(std::vector<double> v){std::sort(v.begin(),v.end());return v.empty()?0:v[v.size()/2];}
}
int main(int argc,char** argv){try{
 bool quick=false,scan=false,modSkyArg=false;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--quick")quick=true;else if(a=="--scan")scan=true;else if(a=="--mod-sky")modSkyArg=true;else throw std::runtime_error("unknown argument "+a);}
 if(scan){   // list placed objects that use the rarer water effects (surf/lake/plain/moat/swamp) across all levels
  WorldBindings bindings(readAsset(portRoot/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(portRoot/L"out/assets/shader_definitions.bin"));std::map<uint32_t,std::string> types;
  for(const auto& [id,b]:bindings.entries())for(const auto& sb:b.subsets){const auto* sh=authoredSubsetShader(b,sb.slot,shaders);if(!sh)continue;const auto k=mod::waterKindForEffect(ResourceCatalog::normalizeName(sh->effect()));
   if(k==mod::WaterKind::Surf||k==mod::WaterKind::Lake||k==mod::WaterKind::Plain||k==mod::WaterKind::Moat||k==mod::WaterKind::Swamp)types[id]+=std::string(mod::waterKindName(k))+"/"+b.mesh+" ";}
  std::cout<<"types "<<types.size()<<"\n";for(const auto& [id,t]:types)std::cout<<"type "<<id<<" "<<t<<"\n";
  std::map<std::string,size_t> perKind;
  for(const auto& f:std::filesystem::directory_iterator(dataRoot/L"level")){if(f.path().extension()!=".lvl")continue;Level level;try{level=readLevel(readAsset(f.path()));}catch(const std::exception&){continue;}
   for(const auto& o:level.objects){auto it=types.find(o.typeId);if(it==types.end())continue;if(++perKind[it->second]>6)continue;
    std::cout<<f.path().filename().string()<<" guid "<<o.guid<<" type "<<o.typeId<<" space "<<o.space<<" flags "<<int(o.flags)<<" pos "<<o.position[0]<<","<<o.position[1]<<","<<o.position[2]<<" "<<it->second<<"\n";}}
  for(const auto& [k,n]:perKind)std::cout<<"count "<<n<<" "<<k<<"\n";return 0;}
 std::filesystem::create_directories(reports);
 // ---- CPU contract checks ----
 size_t failures=0;std::ostringstream json;json<<std::setprecision(6)<<"{";
 const float vb=mod::gerstnerVerticalBound(),hb=mod::gerstnerHorizontalBound();float worst=0;for(int k=0;k<20000;++k){const auto d=mod::gerstnerDisplacement(k*.731f,k*1.37f,k*.05f);worst=std::max(worst,std::abs(d[1]));}
 if(vb>mod::WaterAmplitude::verticalMax+1e-6f||hb>mod::WaterAmplitude::horizontalMax+1e-6f||worst>vb+1e-5f){++failures;std::cerr<<"FAIL wave amplitude contract\n";}
 json<<"\"wave_amplitude\":{\"vertical_bound_m\":"<<vb<<",\"horizontal_bound_m\":"<<hb<<",\"vertical_max_sampled_m\":"<<worst<<",\"limit_vertical_m\":"<<mod::WaterAmplitude::verticalMax<<",\"limit_horizontal_m\":"<<mod::WaterAmplitude::horizontalMax<<"},";
 {const auto lut=mod::decodePalettizedBmpRow(readAsset(dataRoot/L"texture/fresnel_water_linear.bmp"));json<<"\"fresnel_water_linear_bmp\":{\"width\":"<<lut.size()<<",\"first\":"<<lut.front()<<",\"mid\":"<<lut[lut.size()/2]<<",\"last\":"<<lut.back()<<"},";}
 for(const auto& [e,k]:std::vector<std::pair<std::string,mod::WaterKind>>{{"Water_river.teq",mod::WaterKind::River},{"waterfall2.teq",mod::WaterKind::Waterfall},{"waverwaves.teq",mod::WaterKind::Surf},{"waterwaves_static.teq",mod::WaterKind::WavesStatic},{"waterlake.teq",mod::WaterKind::Lake},{"waterplain.teq",mod::WaterKind::Plain},{"water_coast3.teq",mod::WaterKind::Coast},{"water_mud.teq",mod::WaterKind::Mud},{"defaultshader.teq",mod::WaterKind::None}})
  if(mod::waterKindForEffect(e)!=k){++failures;std::cerr<<"FAIL kind mapping "<<e<<"\n";}
 // ---- GPU fixtures ----
 Renderer r;r.modSky=modSkyArg;{auto dome=loadDome();r.sky.cloudDome(dome.first,dome.second);}
 const auto data=render::readEnvironmentData(readAsset(portRoot/L"out/assets/environment_data.bin"));
 const auto s18=render::loadS18WorldScene();auto u18=loadU18();
 struct View {const render::WorldSceneData* scene;render::WorldCamera camera;};std::vector<View> views;
 for(const auto& c:s18.cameras)if(c.name=="ground_water_coast"||c.name=="ground_water_mud")views.push_back({&s18,c});
 for(const auto& c:u18.cameras){views.push_back({&u18.scene,c});}
 // u18 water draws are not in scene.order (classic: unrouted -> invisible); append them for the enhanced pass only.
 for(const auto& [i,e]:u18.water){(void)e;u18.scene.order.push_back({render::WorldDrawKind::Prop,i});}
 struct Preset {const char* name;double time;};const Preset presets[]={{"day",225},{"dusk",1800},{"night",5400}};
 json<<"\"adapter\":"<<jsonString(r.gpu.adapterName())<<",\"size\":"<<W<<",\"views\":[";bool first=true;
 for(const auto& v:views)for(const auto& p:presets){
  if(quick&&std::string(p.name)!="day")continue;
  Session s(data,v.camera.nearPlane,v.camera.farPlane);s.advance(p.time);r.resetHistory();
  const auto classic=r.frame(*v.scene,s,p.time,1.0/60,v.camera,false);const double classicSky=r.skyMs,classicOpaque=r.opaqueMs,classicWater=r.waterMs;
  r.resetHistory();auto enhanced=r.frame(*v.scene,s,p.time,1.0/60,v.camera,true);
  std::vector<double> skyMs,waterMs;for(int k=0;k<5;++k){r.frame(*v.scene,s,p.time,1.0/60,v.camera,true);skyMs.push_back(r.skyMs);waterMs.push_back(r.waterMs);}
  // temporal: 8 frames at 60 Hz; flicker = mean |I(n+1)-2I(n)+I(n-1)| (alternation), drift = mean |I(n+1)-I(n)|
  std::vector<Bytes> seq;for(int k=0;k<8;++k){const double t=p.time+k/60.0;s.advance(t);seq.push_back(r.frame(*v.scene,s,t,1.0/60,v.camera,true).image);}
  double flicker=0,drift=0;size_t over24=0;for(size_t k=1;k+1<seq.size();++k)for(size_t i=0;i<seq[k].size();i+=4)for(int ch=0;ch<3;++ch){const int a=seq[k-1][i+ch],b=seq[k][i+ch],c=seq[k+1][i+ch];const int sec=std::abs(c-2*b+a);flicker+=sec;drift+=std::abs(c-b);over24+=sec>24;}
  {std::vector<uint8_t> heat(N*3,0);for(size_t k=1;k+1<seq.size();++k)for(size_t i=0;i<N;++i){int m=0;for(int ch=0;ch<3;++ch)m=std::max(m,std::abs(int(seq[k+1][i*4+ch])-2*int(seq[k][i*4+ch])+int(seq[k-1][i*4+ch])));heat[i*3]=static_cast<uint8_t>(std::max<int>(heat[i*3],std::min(255,m*4)));heat[i*3+1]=seq[k][i*4+1]/4;}
   writePng(reports/(v.camera.name+"_"+p.name+"_flicker.png"),heat,W,H);}
  flicker/=double(N*3*(seq.size()-2));drift/=double(N*3*(seq.size()-2));
  size_t changed=0,black=0,classicBlack=0;for(size_t i=0;i<N;++i){classicBlack+=classic.image[i*4]==0&&classic.image[i*4+1]==0&&classic.image[i*4+2]==0;int d=0;for(int ch=0;ch<3;++ch)d=std::max(d,std::abs(int(classic.image[i*4+ch])-int(enhanced.image[i*4+ch])));changed+=d>8;black+=enhanced.image[i*4]==0&&enhanced.image[i*4+1]==0&&enhanced.image[i*4+2]==0;}
  const std::string stem=v.camera.name+"_"+p.name;writePng(reports/(stem+"_classic.png"),rgbOf(classic.image),W,H);writePng(reports/(stem+"_enhanced.png"),rgbOf(enhanced.image),W,H);
  {std::vector<uint8_t> both;both.reserve(N*6);const auto a=rgbOf(classic.image),b=rgbOf(enhanced.image);for(size_t y=0;y<H;++y){both.insert(both.end(),a.begin()+y*W*3,a.begin()+(y+1)*W*3);both.insert(both.end(),b.begin()+y*W*3,b.begin()+(y+1)*W*3);}writePng(reports/(stem+"_side_by_side.png"),both,W*2,H);}
  if(black>classicBlack+N/200){++failures;std::cerr<<"FAIL "<<stem<<": "<<black<<" black (NaN-suspect) pixels\n";}
  size_t classicOver24=0;{std::vector<Bytes> cs;for(int k=0;k<8;++k){const double t=p.time+k/60.0;cs.push_back(r.frame(*v.scene,s,t,1.0/60,v.camera,false).image);}
   for(size_t k=1;k+1<cs.size();++k)for(size_t i=0;i<cs[k].size();i+=4)for(int ch=0;ch<3;++ch)classicOver24+=std::abs(int(cs[k+1][i+ch])-2*int(cs[k][i+ch])+int(cs[k-1][i+ch]))>24;}
  if(flicker>1.5||over24>classicOver24+N/50){++failures;std::cerr<<"FAIL "<<stem<<": temporal flicker "<<flicker<<" / "<<over24<<"\n";}
  json<<(first?"":",")<<"{\"view\":\""<<v.camera.name<<"\",\"time\":\""<<p.name<<"\",\"water_draws\":"<<enhanced.waterDraws<<",\"sun\":["<<enhanced.lights.sun[0]<<','<<enhanced.lights.sun[1]<<','<<enhanced.lights.sun[2]<<"],\"moon_intensity\":"<<enhanced.lights.moonIntensity<<",\"planet_colour\":["<<enhanced.planetColour[0]<<','<<enhanced.planetColour[1]<<','<<enhanced.planetColour[2]<<"],\"ambient\":["<<enhanced.ambient[0]<<','<<enhanced.ambient[1]<<','<<enhanced.ambient[2]<<"]"
   <<",\"fog_derived\":["<<enhanced.fog[0]<<','<<enhanced.fog[1]<<','<<enhanced.fog[2]<<"],\"fog_server\":["<<classic.fog[0]<<','<<classic.fog[1]<<','<<classic.fog[2]<<"],\"classic_ms\":{\"sky\":"<<classicSky<<",\"opaque\":"<<classicOpaque<<",\"water\":"<<classicWater
   <<"},\"enhanced_ms\":{\"sky_plus_clouds\":"<<median(skyMs)<<",\"water\":"<<median(waterMs)<<"},\"changed_pixels\":"<<changed<<",\"black_pixels\":"<<black<<",\"flicker\":"<<flicker<<",\"flicker_px_over24\":"<<over24<<",\"classic_flicker_px_over24\":"<<classicOver24<<",\"drift\":"<<drift<<"}";first=false;
  std::cout<<std::left<<std::setw(20)<<stem<<" water "<<enhanced.waterDraws<<" sky "<<std::setprecision(3)<<median(skyMs)<<" ms water "<<median(waterMs)<<" ms (classic sky "<<classicSky<<") changed "<<changed<<" black "<<black<<" flicker "<<flicker<<" drift "<<drift<<"\n";
 }

 // ---- camera sweep: small yaw then pitch-down steps (the sky leaves the frame); the mean brightness of the water
 // pixels must change smoothly (bounded step-to-step delta). Water mask = pixels that change when water is drawn.
 json<<"],\"sweeps\":[";first=true;
 for(const auto& v:views){
  if(v.camera.name!="ground_water_coast"&&v.camera.name!="ground_water_mud"&&v.camera.name!="u18_river")continue;
  for(const auto& p:presets){
   if(std::string(p.name)=="dusk")continue;if(quick&&std::string(p.name)!="day")continue;
   Session s(data,v.camera.nearPlane,v.camera.farPlane);s.advance(p.time);
   const auto& e=v.camera.eye;const auto& g=v.camera.target;float fx=g[0]-e[0],fy=g[1]-e[1],fz=g[2]-e[2];const float fl=std::sqrt(fx*fx+fy*fy+fz*fz);fx/=fl;fy/=fl;fz/=fl;
   const float yaw0=std::atan2(fx,fz),pitch0=std::asin(std::clamp(fy,-1.f,1.f));constexpr float deg=3.14159265f/180;
   std::vector<std::pair<float,float>> steps;for(int k=0;k<=24;++k)steps.push_back({yaw0+(-6+.5f*k)*deg,pitch0});for(int k=1;k<=40;++k)steps.push_back({yaw0+6*deg,pitch0-1.f*k*deg});
   std::vector<double> means;std::vector<size_t> masks;std::vector<uint8_t> strip;const UINT thumbs=13,tw=128;strip.assign(size_t(tw)*thumbs*tw*3,0);size_t thumb=0;
   for(size_t k=0;k<steps.size();++k){
    const float y=steps[k].first,pt=steps[k].second;const V3 f{std::cos(pt)*std::sin(y),std::sin(pt),std::cos(pt)*std::cos(y)};
    const auto cam=makeCamera(v.camera.name+"_sweep",e,{e[0]+f[0]*10,e[1]+f[1]*10,e[2]+f[2]*10},v.camera.farPlane);
    r.resetHistory();const auto dry=r.frame(*v.scene,s,p.time,1.0/60,cam,true,false).image;
    r.resetHistory();const auto wet=r.frame(*v.scene,s,p.time,1.0/60,cam,true,true).image;
    double sum=0;size_t n=0;
    for(size_t i=0;i<N;++i){int d=0;for(int ch=0;ch<3;++ch)d=std::max(d,std::abs(int(dry[i*4+ch])-int(wet[i*4+ch])));if(d>6){sum+=.0722*wet[i*4]+.7152*wet[i*4+1]+.2126*wet[i*4+2];++n;}}
    means.push_back(n?sum/n:-1);masks.push_back(n);
    if(k%5==0&&thumb<thumbs){const auto rgb=rgbOf(wet);for(UINT ty=0;ty<tw;++ty)for(UINT tx=0;tx<tw;++tx)for(int ch=0;ch<3;++ch){int a=0;for(int dy=0;dy<4;++dy)for(int dx=0;dx<4;++dx)a+=rgb[((size_t(ty)*4+dy)*W+tx*4+dx)*3+ch];strip[(size_t(ty)*tw*thumbs+thumb*tw+tx)*3+ch]=static_cast<uint8_t>(a/16);}++thumb;}
   }
   double jump=0;size_t worstAt=0;for(size_t k=1;k<means.size();++k){if(masks[k]<N/50||masks[k-1]<N/50)continue;const double d=std::abs(means[k]-means[k-1])/std::max(6.0,.06*std::max(means[k],means[k-1]));if(d>jump){jump=d;worstAt=k;}}
   const std::string stem=v.camera.name+"_"+p.name+"_sweep";writePng(reports/(stem+".png"),strip,tw*thumbs,tw);
   if(jump>1){++failures;std::cerr<<"FAIL "<<stem<<": water brightness jumps "<<jump<<" at step "<<worstAt<<"\n";}
   json<<(first?"":",")<<"{\"sweep\":\""<<stem<<"\",\"max_step_delta\":"<<jump<<",\"at\":"<<worstAt<<",\"means\":[";for(size_t k=0;k<means.size();++k)json<<(k?",":"")<<std::setprecision(4)<<means[k];json<<"]}";first=false;
   std::cout<<std::left<<std::setw(28)<<stem<<" max step delta "<<std::setprecision(3)<<jump<<" (step "<<worstAt<<", water px "<<masks.front()<<".."<<masks.back()<<")\n";
  }
 }
 json<<"],\"failures\":"<<failures<<"}\n";{std::ofstream o(reports/"mod_water_tests.json");o<<json.str();}
 if(failures){std::cerr<<"FAIL mod water tests: "<<failures<<"\n";return 2;}
 std::cout<<"DONE mod water tests\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL mod water tests: "<<e.what()<<"\n";return 1;}}
