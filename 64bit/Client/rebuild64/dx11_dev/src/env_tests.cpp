// Paired hidden fixtures: the real environment (native EnvironmentClientDriver over the original human_test.xml timeline
// -> EnvironmentState registry/feed) and the sky (stardome, sun two passes, moons, cloud layer with history) rendered on
//  (a) the main D3D9 runtime path: mw_world.cpp GameWorld::frame setup + drawSky/drawSkyMesh (transcribed verbatim,
//      LegacyEffect ExperimentalD3DX31) + the REAL misc_dev CloudLayer (cloud_layer.cpp compiled read-only), and
//  (b) DX11: env::EnvironmentFrameBuilder + env::SkyRenderer11 (env_frame/env_sky) on hardware or WARP.
// Each API has its own EnvironmentState fed the same driver request stream. Fog cases add one S18 terrain tile and
// nearby props (prop_scene_data loader; region_objects/world_scene binding) with planet lights on.
// Hidden windows only; outputs: dx11_dev/reports/env/.
#include "env_sky.hpp"
#include "prop_scene_data.hpp"
#include "legacy_effect.hpp"
#include "legacy_clip.hpp"
#include "environment_driver.hpp"
#include "misc_integration.hpp"
#include "d3dx_runtime.hpp"
#include "mw_core.hpp"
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
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <regex>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT W=384,H=384;constexpr size_t N=size_t(W)*H;
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dataRoot=df64path::data(),portRoot=df64path::port(),
 reports=df64path::port()/L"dx11_dev\\reports\\env",propPacks=df64path::port()/L"dx11_dev\\out\\fixed_function";
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("env tests: ")+what);}
Mat multiply(const Mat& a,const Mat& b){return misc::multiply(a,b);}
Mat perspective(float fov,float aspect,float zn,float zf){const float h=1.0f/std::tan(fov*.5f),w=h/aspect;Mat m{};m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;}
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);if(!(l>0))throw std::runtime_error("degenerate axis");return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
Mat lookAt(const V3& eye,const V3& target){const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 return {x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
// ---- minimal stored-deflate PNG (RGB8) ----
void writePng(const std::filesystem::path& path,const std::vector<uint8_t>& rgb){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;for(size_t y=0;y<H;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*W*3,rgb.begin()+(y+1)*W*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,W);be(header,H);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("env png");}
std::vector<uint8_t> rgbOf(const Bytes& bgra){std::vector<uint8_t> rgb(N*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){rgb[j]=bgra[i+2];rgb[j+1]=bgra[i+1];rgb[j+2]=bgra[i];}return rgb;}

// ---- one S18 fixture: first terrain tile + nearby props (prop_scene_data loader, region_objects/world_scene binding) ----
struct TerrainDraw {size_t mesh=0;std::string effect;uint32_t technique=0;TerrainRange range;Mat world{};std::vector<size_t> textures;};
struct Objects {
 std::vector<render::MeshData> terrainMeshes;std::vector<render::TextureData> terrainTextures;std::vector<TerrainDraw> terrain;
 render::PropSceneData props;std::vector<size_t> propDraws;V3 eye{},target{};
};
Objects loadObjects(){
 Objects out;WorldBindings bindings(readAsset(portRoot/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(portRoot/L"out/assets/shader_definitions.bin"));
 TerrainMaterials materials(readAsset(portRoot/L"out/assets/terrain_materials.bin"));ResourceCatalog catalog(readAsset(portRoot/L"out/assets/archive_index.raw"));
 std::map<uint32_t,size_t> textureIndex;bool tile=false;
 for(const auto& object:readLevel(readAsset(dataRoot/L"level/s18.lvl")).objects){const auto* binding=bindings.find(object.typeId);if(tile||!binding||std::filesystem::path(binding->mesh).extension()!=".ter")continue;tile=true;
  const auto terrain=readTerrain(readAsset(dataRoot/L"mesh"/binding->mesh));out.terrainMeshes.push_back(prepareTerrain(terrain));const auto world=placementMatrix(object);
  V3 low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};for(const auto& v:terrain.vertices)for(size_t a=0;a<3;++a){low[a]=std::min(low[a],v.position[a]+object.position[a]);high[a]=std::max(high[a],v.position[a]+object.position[a]);}
  const float cx=(low[0]+high[0])*.5f,cz=(low[2]+high[2])*.5f;float best=1e30f,ground=0;
  for(const auto& v:terrain.vertices){const float dx=v.position[0]+object.position[0]-cx,dz=v.position[2]+object.position[2]-cz,d=dx*dx+dz*dz;if(d<best){best=d;ground=v.position[1]+object.position[1];}}
  out.eye={cx,ground+6,cz};out.target={cx+100,ground+16,cz+40};
  for(size_t subset=0;subset<terrain.materials.size();++subset){const auto& chunk=terrain.materials[subset];if(chunk.ranges.size()!=1)continue;
   const auto* authored=authoredSubsetShader(*binding,static_cast<uint32_t>(subset),shaders);if(!authored)continue;
   TerrainDraw d;d.effect=ResourceCatalog::normalizeName(authored->effect());d.technique=authored->defaultTechnique();d.range=chunk.ranges[0];d.world=world;
   for(const auto id:chunk.palette){auto texture=textureIndex.find(id);if(texture==textureIndex.end()){const auto* material=materials.find(id);const auto* resource=material?resolveDdsTexture(catalog,material->layers[0].name+".dds"):nullptr;if(!resource)throw std::runtime_error("terrain palette texture absent");out.terrainTextures.push_back(prepareTexture(readTexture(readAsset(dataRoot/resource->name))));texture=textureIndex.emplace(id,out.terrainTextures.size()-1).first;}d.textures.push_back(texture->second);}
   out.terrain.push_back(std::move(d));}
 }
 if(!tile||out.terrain.empty())throw std::runtime_error("S18 terrain tile absent");
 out.props=render::loadS18PropScene(true,false,false);
 const std::set<std::string> routed{"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq","treepineshader.teq","treepineshadervp.teq"};
 const V3 forward=normal({out.target[0]-out.eye[0],0,out.target[2]-out.eye[2]});
 for(size_t i=0;i<out.props.draws.size()&&out.propDraws.size()<600;++i){const auto& d=out.props.draws[i];if(!routed.count(d.effect))continue;
  const V3 to{d.world[12]-out.eye[0],0,d.world[14]-out.eye[2]};const float distance=std::sqrt(to[0]*to[0]+to[2]*to[2]);if(distance>260||dot(to,forward)<0)continue;out.propDraws.push_back(i);}
 return out;
}

// ---- (a) the main D3D9 runtime path ----
struct Ref9 {
 struct WindowOwner {HWND handle=nullptr;~WindowOwner(){if(handle)DestroyWindow(handle);}} owner;
 ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;
 render::ShaderSources sources;ShaderDefinitions shaders;ResourceCatalog catalog;
 struct SkyAsset {bool ok=false;std::string why;GpuMesh gpu;std::vector<MeshSubsetRange> ranges;const ShaderDefinition* shader=nullptr;std::string textureName;GpuTexture texture;bool textureOk=false;};
 std::map<std::string,SkyAsset> skyAssets;std::map<std::string,std::unique_ptr<LegacyEffect>> effects;std::unique_ptr<misc::CloudLayer> clouds;
 std::map<std::pair<std::string,uint32_t>,std::unique_ptr<LegacyEffect>> terrainEffects,propEffects;std::map<size_t,GpuMesh> terrainMeshes,propMeshes;std::map<size_t,GpuTexture> terrainTextures,propTextures;
 size_t skyDrawn=0;
 Ref9():sources(loadOriginalShaderSources()),shaders(readAsset(portRoot/L"out/assets/shader_definitions.bin")),catalog(readAsset(portRoot/L"out/assets/archive_index.raw")){
  owner.handle=CreateWindowExW(0,L"STATIC",L"DF64 hidden environment reference",WS_POPUP,0,0,W,H,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!owner.handle)throw std::runtime_error("reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=owner.handle;pp.BackBufferWidth=W;pp.BackBufferHeight=H;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,owner.handle,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"D3D9 HAL device");
  checked(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"target");checked(device->CreateDepthStencilSurface(W,H,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"depth");
  checked(device->CreateOffscreenPlainSurface(W,H,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"staging");checked(device->SetRenderTarget(0,target.Get()),"bind");checked(device->SetDepthStencilSurface(depth.Get()),"bind depth");
  // The game device has EnableAutoDepthStencil (mw_world.cpp): its default ZENABLE is TRUE; this hidden device attaches depth by hand.
  checked(device->SetRenderState(D3DRS_ZENABLE,D3DZB_TRUE),"auto-depth default");}
 // Same D3DX export/flags as CloudLayer::load (0127fd40): the DX11 seam receives these decoded buffers.
 std::pair<render::MeshData,std::vector<env::DomeSubset>> dome(std::ostringstream& info){
  const auto bytes=readAsset(dataRoot/L"mesh/skydome4.x");ID3DXBuffer* materials=nullptr;DWORD materialCount=0;ID3DXMesh* raw=nullptr;
  checked(misc::D3DXRuntime::get().loadMeshFromXInMemory(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,device.Get(),nullptr,&materials,nullptr,&materialCount,&raw),"skydome4.x");
  if(materials)materials->Release();ComPtr<ID3DXMesh> mesh;mesh.Attach(raw);
  D3DVERTEXELEMENT9 decl[MAX_FVF_DECL_SIZE]{};checked(mesh->GetDeclaration(decl),"dome declaration");
  render::MeshData out;out.stride=mesh->GetNumBytesPerVertex();out.vertexCount=mesh->GetNumVertices();out.indexCount=mesh->GetNumFaces()*3;out.indexFormat=(mesh->GetOptions()&D3DXMESH_32BIT)?render::IndexFormat::UInt32:render::IndexFormat::UInt16;
  for(const auto* e=decl;e->Stream!=0xff;++e){render::Attribute a;a.offset=e->Offset;a.semanticIndex=e->UsageIndex;
   switch(e->Type){case D3DDECLTYPE_FLOAT1:a.format=render::VertexFormat::Float1;break;case D3DDECLTYPE_FLOAT2:a.format=render::VertexFormat::Float2;break;case D3DDECLTYPE_FLOAT3:a.format=render::VertexFormat::Float3;break;case D3DDECLTYPE_FLOAT4:a.format=render::VertexFormat::Float4;break;case D3DDECLTYPE_D3DCOLOR:a.format=render::VertexFormat::Bgra8Unorm;break;default:throw std::runtime_error("dome vertex type not mapped");}
   switch(e->Usage){case D3DDECLUSAGE_POSITION:a.semantic=render::Semantic::Position;break;case D3DDECLUSAGE_NORMAL:a.semantic=render::Semantic::Normal;break;case D3DDECLUSAGE_TEXCOORD:a.semantic=render::Semantic::TexCoord;break;case D3DDECLUSAGE_COLOR:a.semantic=render::Semantic::Color;break;default:throw std::runtime_error("dome vertex usage not mapped");}
   out.attributes.push_back(a);}
  void* p=nullptr;checked(mesh->LockVertexBuffer(D3DLOCK_READONLY,&p),"dome vb");out.vertices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+size_t(out.stride)*out.vertexCount);mesh->UnlockVertexBuffer();
  const size_t indexBytes=out.indexFormat==render::IndexFormat::UInt32?4:2;checked(mesh->LockIndexBuffer(D3DLOCK_READONLY,&p),"dome ib");out.indices.assign(static_cast<uint8_t*>(p),static_cast<uint8_t*>(p)+indexBytes*out.indexCount);mesh->UnlockIndexBuffer();
  DWORD attributes=0;checked(mesh->GetAttributeTable(nullptr,&attributes),"dome attributes");std::vector<D3DXATTRIBUTERANGE> table(attributes);if(attributes)checked(mesh->GetAttributeTable(table.data(),&attributes),"dome attribute table");
  DWORD subsets=materialCount>attributes?materialCount:attributes;if(!subsets)subsets=1;std::vector<env::DomeSubset> list;
  for(DWORD s=0;s<subsets;++s){env::DomeSubset d;for(const auto& r:table)if(r.AttribId==s){d.firstFace=r.FaceStart;d.faceCount=r.FaceCount;}list.push_back(d);}
  if(!attributes)throw std::runtime_error("dome has no attribute table (DrawSubset scan path not reproduced)");
  float radius=0,lowY=1e30f,highY=-1e30f;for(uint32_t v=0;v<out.vertexCount;++v){float q[3];std::memcpy(q,out.vertices.data()+size_t(v)*out.stride,12);radius=std::max(radius,std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]));lowY=std::min(lowY,q[1]);highY=std::max(highY,q[1]);}
  info<<"\"dome\":{\"fvf\":"<<mesh->GetFVF()<<",\"stride\":"<<out.stride<<",\"vertices\":"<<out.vertexCount<<",\"faces\":"<<mesh->GetNumFaces()<<",\"subsets\":"<<subsets<<",\"materials\":"<<materialCount<<",\"radius\":"<<radius<<",\"y\":["<<lowY<<','<<highY<<"]}";
  return {std::move(out),std::move(list)};
 }
 // Legacy D3DX31 bytecode of the sky effects (same compiler as drawSkyMesh / CloudLayer), disassembled: evidence for
 // the vs_1_x / ps_1_1 instruction semantics the DX11 packs must reproduce.
 void dumpAsm(const std::filesystem::path& folder){
  HMODULE module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);if(!module)throw std::runtime_error("d3dx9_32 missing");
  auto address=GetProcAddress(module,"D3DXDisassembleShader");decltype(&D3DXDisassembleShader) disassemble=nullptr;if(!address)throw std::runtime_error("D3DXDisassembleShader missing");std::memcpy(&disassemble,&address,sizeof disassemble);
  for(const char* file:{"stardome.teq","planetsunshader.teq","moonshader.teq","skyshaderwind.teq"}){LegacyEffect e(device.Get(),sources,file,LegacyCompiler::ExperimentalD3DX31);D3DXEFFECT_DESC desc{};checked(e.get()->GetDesc(&desc),"effect desc");
   const auto technique=e.get()->GetTechnique(0);D3DXTECHNIQUE_DESC t{};checked(e.get()->GetTechniqueDesc(technique,&t),"technique desc");
   checked(e.get()->SetTechnique(technique),"technique");UINT passes=0;checked(e.get()->Begin(&passes,0),"asm begin");
   for(UINT pass=0;pass<passes;++pass){checked(e.get()->BeginPass(pass),"asm pass");ComPtr<IDirect3DVertexShader9> vs;ComPtr<IDirect3DPixelShader9> ps;checked(device->GetVertexShader(&vs),"get vs");checked(device->GetPixelShader(&ps),"get ps");
    for(const char* stage:{"vs","ps"}){UINT size=0;const bool vertex=stage[0]=='v';if(vertex?!vs:!ps)continue;checked(vertex?vs->GetFunction(nullptr,&size):ps->GetFunction(nullptr,&size),"function size");std::vector<DWORD> code(size/4+1);checked(vertex?vs->GetFunction(code.data(),&size):ps->GetFunction(code.data(),&size),"function");
     ID3DXBuffer* text=nullptr;checked(disassemble(code.data(),FALSE,nullptr,&text),"disassemble");
     std::ofstream out(folder/(std::filesystem::path(file).stem().string()+"_p"+std::to_string(pass)+"_"+stage+".asm"));out.write(static_cast<const char*>(text->GetBufferPointer()),static_cast<std::streamsize>(text->GetBufferSize()-1));text->Release();}
    checked(e.get()->EndPass(),"asm end pass");}
   checked(e.get()->End(),"asm end");}
  FreeLibrary(module);}
 static std::string firstStringAfter(const std::string& t,size_t at){
  if(at==std::string::npos)return {};
  static const std::regex value(R"rx(<SFString Value="([^"]*)")rx");std::smatch m;const std::string rest=t.substr(at);
  return std::regex_search(rest,m,value)?m[1].str():std::string();}
 // ---- transcription of mw_world.cpp GameWorld::Impl::skyAsset / drawSkyMesh / drawSky ----
 SkyAsset& skyAsset(const std::string& xmlName){
  auto it=skyAssets.find(xmlName);if(it!=skyAssets.end())return it->second;SkyAsset a;
  try{
   std::string rel=xmlName;for(auto& c:rel){if(c=='\\')c='/';c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
   const auto bytes=readAsset(dataRoot/L"xml"/std::filesystem::u8path(rel));const std::string t(bytes.begin(),bytes.end());
   const auto fileAt=t.find("<FileName>");const auto normalAt=fileAt==std::string::npos?std::string::npos:t.find("<Normal>",fileAt);
   const auto meshName=firstStringAfter(t,normalAt);if(meshName.empty())throw std::runtime_error("no FileName/Normal mesh");
   std::filesystem::path mesh(meshName);if(ResourceCatalog::normalizeName(mesh.extension().string())==".x")mesh.replace_extension(".sfm");
   const auto shaderName=firstStringAfter(t,t.find("<GlobalShader>"));a.shader=shaders.find(shaderName);if(!a.shader)throw std::runtime_error("shader definition absent: "+shaderName);
   a.textureName=firstStringAfter(t,t.find("<Texture0>"));
   const auto source=readStaticMesh(readAsset(dataRoot/L"mesh"/mesh));a.gpu=uploadMesh(device.Get(),prepareMesh(source));for(size_t i=0;i<source.materials.size();++i)a.ranges.push_back(meshSubsetRange(source,i));
   if(!a.textureName.empty()){const auto* r=resolveDdsTexture(catalog,a.textureName);if(!r)r=catalog.byName("texture/"+ResourceCatalog::normalizeName(a.textureName));
    if(r){const auto tb=readAsset(dataRoot/r->name);const auto ext=ResourceCatalog::normalizeName(std::filesystem::path(r->name).extension().string());a.texture=uploadTexture(device.Get(),tb.size()>=2&&tb[0]=='B'&&tb[1]=='M'?readBmp24(tb):ext==".tga"?readTga(tb):readTexture(tb));a.textureOk=true;}}
   a.ok=true;
  }catch(const std::exception& e){a.why=e.what();}
  return skyAssets.emplace(xmlName,std::move(a)).first->second;}
 void drawSkyMesh(SkyAsset& a,const Mat& w,const env::EnvCamera& camera,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
  auto& owned=effects[a.shader->name()];if(!owned){owned=std::make_unique<LegacyEffect>(device.Get(),sources,a.shader->effect(),LegacyCompiler::ExperimentalD3DX31);owned->technique(a.shader->defaultTechnique());}
  auto& e=*owned;e.environmentLighting(lighting);
  if(e.declares("REPWorldMatrix"))e.matrix("REPWorldMatrix",w);
  if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",viewProj);
  if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",view);
  if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",projection);
  if(e.declares("REPEyePos"))e.vector3("REPEyePos",camera.eye);
  if(e.declares("REPWorldEyePos"))e.vector3("REPWorldEyePos",camera.eye);
  if(e.declares("REPCamDirection"))e.vector3("REPCamDirection",{view[2],view[6],view[10]});
  if(e.declares("REPTimeParams"))e.vector("REPTimeParams",{static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))});
  if(e.declares("REPObjectWorldPosition"))e.vector3("REPObjectWorldPosition",{w[12],w[13],w[14]});
  if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",a.textureOk?a.texture.base():nullptr);
  checked(device->SetVertexDeclaration(a.gpu.declaration.Get()),"sky declaration");checked(device->SetStreamSource(0,a.gpu.vertices.Get(),0,a.gpu.stride),"sky vertices");checked(device->SetIndices(a.gpu.indices.Get()),"sky indices");
  for(const auto& r:a.ranges){UINT passes=0;checked(e.get()->Begin(&passes,0),"sky effect");
   for(UINT pass=0;pass<passes;++pass){checked(e.get()->BeginPass(pass),"sky pass");checked(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"sky draw");checked(e.get()->EndPass(),"sky end pass");}
   checked(e.get()->End(),"sky end effect");}
  if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",nullptr);}
 size_t drawSky(render::EnvironmentState& environment,const env::EnvCamera& camera,const Mat& view,const Mat& projection,const Mat& viewProj,const render::EnvironmentLighting& lighting,double totalTime,double frameTime){
  const auto& order=environment.requests().registry().order();
  std::vector<const render::SkyObjectObject*> before,after;std::multimap<float,const render::PlanetObject*> planets;
  for(const auto& o:order){
   if(o->type==render::EnvObjectType::SkyObject){const auto* s=static_cast<const render::SkyObjectObject*>(o.get());auto& list=s->renderAfterPlanets?after:before;auto at=list.begin();while(at!=list.end()&&(*at)->logicalDistance>=s->logicalDistance)++at;list.insert(at,s);}
   else if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());planets.emplace(p->intensity,p);}
  }
  size_t drawn=0;const auto& eye=camera.eye;
  const auto sky=[&](const render::SkyObjectObject* s){auto& a=skyAsset(s->xmlName);if(!a.ok)return;
   const Mat Wm=multiply(multiply(misc::Mat{s->scale[0],0,0,0,0,s->scale[1],0,0,0,0,s->scale[2],0,0,0,0,1},misc::rotationMatrix(s->rotation)),misc::translation(eye[0]+s->position[0],eye[1]+s->position[1],eye[2]+s->position[2]));
   drawSkyMesh(a,Wm,camera,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;};
  for(const auto* s:before)sky(s);
  for(const auto& [intensity,p]:planets){(void)intensity;if(!p->visible)continue;auto& a=skyAsset(p->xmlName);if(!a.ok)continue;
   const Mat Wm=multiply(multiply(multiply(misc::rotationMatrix(p->localRotation),misc::translation(p->distance[0],p->distance[1],p->distance[2])),misc::rotationMatrix(p->planetRotation)),misc::translation(eye[0],eye[1],eye[2]));
   drawSkyMesh(a,Wm,camera,view,projection,viewProj,lighting,totalTime,frameTime);++drawn;}
  for(const auto* s:after)sky(s);
  if(!clouds)clouds=std::make_unique<misc::CloudLayer>(misc::CloudAssets{device.Get(),dataRoot,&sources,&shaders,&catalog});
  drawn+=clouds->draw(environment.requests().registry(),lighting,camera.eye,view,projection,totalTime,frameTime);
  return drawn;}
 static void applyFogRenderState(IDirect3DDevice9* d,const render::FogRenderState& fog){   // mw_world.cpp (013cc190 copy)
  auto floatState=[&](D3DRENDERSTATETYPE state,float value,const char* what){DWORD bits;std::memcpy(&bits,&value,sizeof(bits));checked(d->SetRenderState(state,bits),what);};
  checked(d->SetRenderState(fog.vertexFog?D3DRS_FOGVERTEXMODE:D3DRS_FOGTABLEMODE,fog.mode),"fog mode");
  D3DCAPS9 caps{};checked(d->GetDeviceCaps(&caps),"fog caps");
  checked(d->SetRenderState(D3DRS_RANGEFOGENABLE,fog.rangeEnable((caps.RasterCaps&D3DPRASTERCAPS_FOGRANGE)!=0)?TRUE:FALSE),"range fog");
  floatState(D3DRS_FOGSTART,fog.start,"fog start");floatState(D3DRS_FOGEND,fog.end,"fog end");if(fog.method!=1)floatState(D3DRS_FOGDENSITY,fog.density,"fog density");
  checked(d->SetRenderState(D3DRS_FOGCOLOR,fog.packedColor),"fog color");checked(d->SetRenderState(D3DRS_FOGENABLE,fog.enable?TRUE:FALSE),"fog enable");}
 IDirect3DBaseTexture9* propTexture(const Objects& o,size_t index){auto found=propTextures.find(index);if(found==propTextures.end())found=propTextures.emplace(index,uploadTexture(device.Get(),o.props.textures[index])).first;return found->second.base();}
 void drawObjects(const Objects& o,const Mat& viewProj,const env::EnvCamera& camera,const render::EnvironmentLighting& lighting,const std::array<float,4>& timeParams){   // mw_world drawTerrain + RegionRenderer (world_scene D3D9World)
  auto* d=device.Get();
  for(const auto& t:o.terrain){auto mesh=terrainMeshes.find(t.mesh);if(mesh==terrainMeshes.end())mesh=terrainMeshes.emplace(t.mesh,uploadMesh(d,o.terrainMeshes[t.mesh])).first;
   checked(d->SetVertexDeclaration(mesh->second.declaration.Get()),"terrain decl");checked(d->SetStreamSource(0,mesh->second.vertices.Get(),0,mesh->second.stride),"terrain vb");checked(d->SetIndices(mesh->second.indices.Get()),"terrain ib");
   auto& owned=terrainEffects[{t.effect,t.technique}];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,t.effect);owned->technique(t.technique);}auto& effect=*owned;
   effect.matrix("REPWorldMatrix",t.world);effect.matrix("REPViewProjectionMatrix",viewProj);effect.environmentLighting(lighting);
   for(size_t slot=0;slot<t.textures.size();++slot){auto tex=terrainTextures.find(t.textures[slot]);if(tex==terrainTextures.end())tex=terrainTextures.emplace(t.textures[slot],uploadTexture(d,o.terrainTextures[t.textures[slot]])).first;effect.texture(("REPNearTexture"+std::to_string(slot)).c_str(),tex->second.base());}
   UINT passes=0;checked(effect.get()->Begin(&passes,0),"terrain begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"terrain pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,t.range.firstVertex,t.range.vertexCount,t.range.firstFace*3,t.range.faceCount),"terrain draw");checked(effect.get()->EndPass(),"terrain end pass");}checked(effect.get()->End(),"terrain end");}
  for(const auto index:o.propDraws){const auto& draw=o.props.draws[index];
   auto mesh=propMeshes.find(draw.mesh);if(mesh==propMeshes.end())mesh=propMeshes.emplace(draw.mesh,uploadMesh(d,o.props.meshes[draw.mesh])).first;
   checked(d->SetVertexDeclaration(mesh->second.declaration.Get()),"prop decl");checked(d->SetStreamSource(0,mesh->second.vertices.Get(),0,mesh->second.stride),"prop vb");checked(d->SetIndices(mesh->second.indices.Get()),"prop ib");
   auto& owned=propEffects[{draw.effect,draw.technique}];if(!owned){owned=std::make_unique<LegacyEffect>(d,sources,draw.effect,LegacyCompiler::ExperimentalD3DX31);owned->technique(draw.technique);}auto& effect=*owned;
   effect.texture("REPTextureDirect",propTexture(o,draw.texture));effect.matrix("REPWorldMatrix",draw.world);effect.matrix("REPViewProjectionMatrix",viewProj);effect.environmentLighting(lighting);
   if(draw.vegetation){const auto& b=draw.bounds;effect.vector3("REBBoundingBoxMin",{b[0],b[1],b[2]});effect.vector3("REBBoundingBoxMax",{b[3],b[4],b[5]});effect.vector("REEnvWindParams",render::windParams(lighting));effect.vector3("REEnvWindDirection",render::windDirection(lighting));effect.vector3("REEnvWindDirectionObjectSpace",render::windDirectionObjectSpace(lighting,draw.world));effect.vector3("REPEyePos",camera.eye);effect.vector("REPTimeParams",timeParams);}
   UINT passes=0;checked(effect.get()->Begin(&passes,0),"prop begin");for(UINT pass=0;pass<passes;++pass){checked(effect.get()->BeginPass(pass),"prop pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,draw.range.firstVertex,draw.range.vertexCount,draw.range.firstFace*3,draw.range.faceCount),"prop draw");checked(effect.get()->EndPass(),"prop end pass");}checked(effect.get()->End(),"prop end");}
 }
 // GameWorld::frame: beginFrame, viewport/sRGB/samplers, frame fog colour, fog render state with a fog object,
 // clear(packed fog colour | 0), BeginScene, sky pass, terrain, props, EndScene.
 Bytes frame(render::EnvironmentState& environment,double totalTime,double frameTime,const env::EnvCamera& camera,const Objects* objects){
  auto* d=device.Get();const auto& lighting=environment.beginFrame(totalTime);const auto viewProj=multiply(camera.view,camera.projection);
  D3DVIEWPORT9 viewport{0,0,W,H,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
  for(DWORD slot=0;slot<7;++slot){checked(d->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"tex srgb");}
  checked(d->SetRenderState(D3DRS_FOGCOLOR,lighting.packedFogColor),"frame fog color");
  if(lighting.present&render::env_present::fog)applyFogRenderState(d,lighting.fogRender);
  const D3DCOLOR clear=(lighting.present&render::env_present::fog)?static_cast<D3DCOLOR>(lighting.packedFogColor):0;
  checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clear,1,0),"clear");checked(d->BeginScene(),"begin scene");
  skyDrawn=drawSky(environment,camera,camera.view,camera.projection,viewProj,lighting,totalTime,frameTime);
  if(objects)drawObjects(*objects,viewProj,camera,lighting,{static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))});
  checked(d->EndScene(),"end scene");checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"readback map");
  Bytes result(N*4);for(size_t y=0;y<H;++y)std::memcpy(result.data()+y*W*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,W*4);checked(staging->UnlockRect(),"readback unmap");return result;}
};

// ---- (b) DX11 ----
struct Path11 {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;env::SkyRenderer11 sky;std::unique_ptr<env::EnvironmentFrameBuilder> builder;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::map<bool,std::unique_ptr<dx11::PassState>> states;};
 std::map<std::pair<std::string,uint32_t>,Material> materials;std::map<std::pair<size_t,std::string>,dx11::OriginalMesh> terrainMeshes,propMeshes;std::map<size_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTextures,propTextures;
 env::SkyRenderer11::Stats stats;env::EnvironmentFrame last;std::set<std::string> objectEnvironment;
 explicit Path11(bool warp):gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware),sky(gpu){gpu.resize(W,H);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=W;dd.Height=H;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&texture),"dx11 depth");checked(gpu.device()->CreateDepthStencilView(texture.Get(),nullptr,&depth),"dx11 dsv");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"dx11 sampler");resetHistory();}
 void resetHistory(){builder=std::make_unique<env::EnvironmentFrameBuilder>([this](const std::string& n){return sky.cloudTextureLoads(n);});}
 Material& material(const std::string& effect,uint32_t technique){auto& m=materials[{effect,technique}];if(m.program)return m;
  m.data=render::readEffectData(readAsset(propPacks/std::filesystem::path(effect).stem()/L"effect.dfe"));if(technique>=m.data.techniques.size()||m.data.techniques[technique].passes.size()!=1)throw std::runtime_error("multipass object effect not routed: "+effect);
  const auto& pass=m.data.pass(technique,0);std::vector<dx11::SemanticName> semantics;for(const auto& v:m.data.uniforms)semantics.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,semantics);return m;}
 dx11::PassState& state(Material& m,uint32_t technique,const render::EffectState& inherited){auto& s=m.states[inherited.fog];if(!s){const auto& pass=m.data.pass(technique,0);s=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(pass.states,pass.indexed,inherited));}return *s;}
 void drawObjects(const Objects& o,const env::EnvironmentFrame& f){
  auto* context=gpu.context();const auto viewProjection=render::legacySampleGrid(f.viewProjection,W,H);const auto fogColor=unpack(f.lighting.packedFogColor&0xffffffu);const auto inherited=env::SkyRenderer11::inherited(f);const auto& lighting=f.lighting;
  for(const auto& t:o.terrain){auto& m=material(t.effect,t.technique);auto& program=*m.program;
   auto mesh=terrainMeshes.find({t.mesh,t.effect});if(mesh==terrainMeshes.end())mesh=terrainMeshes.emplace(std::make_pair(t.mesh,t.effect),dx11::uploadOriginalMesh(gpu,o.terrainMeshes[t.mesh],m.data.programs[m.data.pass(t.technique,0).vertex].bytecode)).first;
   program.matrix("REPWorldMatrix",t.world);program.matrix("REPViewProjectionMatrix",viewProjection);for(const auto& s:env::SkyRenderer11::bindEnvironment(program,lighting))objectEnvironment.insert(t.effect+":"+s);
   for(size_t slot=0;slot<t.textures.size();++slot){auto tex=terrainTextures.find(t.textures[slot]);if(tex==terrainTextures.end())tex=terrainTextures.emplace(t.textures[slot],dx11::uploadOriginalTexture(gpu,o.terrainTextures[t.textures[slot]])).first;const auto name="NearSampler"+std::to_string(slot);program.texture(name,tex->second.Get());program.sampler(name,sampling.Get());}
   state(m,t.technique,inherited).bind(context,&program,fogColor);program.bind(context);mesh->second.draw(context,t.range.firstFace*3,t.range.faceCount*3);}
  for(const auto index:o.propDraws){const auto& draw=o.props.draws[index];auto& m=material(draw.effect,draw.technique);auto& program=*m.program;
   auto mesh=propMeshes.find({draw.mesh,draw.effect});if(mesh==propMeshes.end())mesh=propMeshes.emplace(std::make_pair(draw.mesh,draw.effect),dx11::uploadOriginalMesh(gpu,o.props.meshes[draw.mesh],m.data.programs[m.data.pass(draw.technique,0).vertex].bytecode)).first;
   program.matrix("REPWorldMatrix",draw.world);program.matrix("REPViewProjectionMatrix",viewProjection);for(const auto& s:env::SkyRenderer11::bindEnvironment(program,lighting))objectEnvironment.insert(draw.effect+":"+s);
   if(draw.vegetation){const auto& b=draw.bounds;const float low[]={b[0],b[1],b[2]},high[]={b[3],b[4],b[5]};const auto wind=render::windParams(lighting);const auto direction=render::windDirection(lighting);const auto objectWind=render::windDirectionObjectSpace(lighting,draw.world);
    program.floats("REBBoundingBoxMin",low,3);program.floats("REBBoundingBoxMax",high,3);program.floats("REEnvWindParams",wind.data(),4);program.floats("REEnvWindDirection",direction.data(),3);program.floats("REEnvWindDirectionObjectSpace",objectWind.data(),3);program.floats("REPEyePos",f.camera.eye.data(),3);program.floats("REPTimeParams",f.timeParams.data(),4);}
   auto tex=propTextures.find(draw.texture);if(tex==propTextures.end())tex=propTextures.emplace(draw.texture,dx11::uploadOriginalTexture(gpu,o.props.textures[draw.texture])).first;program.texture("LinearSampler_2",tex->second.Get());program.sampler("LinearSampler_2",sampling.Get());
   state(m,draw.technique,inherited).bind(context,&program,fogColor);program.bind(context);mesh->second.draw(context,draw.range.firstFace*3,draw.range.faceCount*3);}
 }
 Bytes frame(render::EnvironmentState& environment,double totalTime,double frameTime,const env::EnvCamera& camera,const Objects* objects){
  last=builder->build(environment,totalTime,frameTime,camera);auto* context=gpu.context();
  gpu.clear(env::SkyRenderer11::clearColor(last));ID3D11RenderTargetView* target=gpu.target();context->OMSetRenderTargets(1,&target,depth.Get());context->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
  D3D11_VIEWPORT viewport{0,0,float(W),float(H),0,1};context->RSSetViewports(1,&viewport);
  stats=sky.draw(context,last);if(objects)drawObjects(*objects,last);return gpu.readbackBgra();}
};

// ---- driver session: one request stream, two independent EnvironmentState instances ----
struct Session {
 render::EnvironmentClientDriver driver;render::EnvironmentState ref,dx;double now=-1;size_t requests=0,failedReceipts=0;
 Session(const render::EnvironmentData& data,float zn,float zf):driver(data){ref.requests().camera(driver.cameraGuid(),zn,zf);dx.requests().camera(driver.cameraGuid(),zn,zf);driver.cameraReady(true);}
 void dispatch(const std::vector<render::EnvRequest>& r){if(r.empty())return;requests+=r.size();for(const auto& x:ref.dispatch(r).receipts)failedReceipts+=x.result!=0;dx.dispatch(r);}
 void advance(double t){if(now<0)for(double s:{0.0,0.1,0.2}){dispatch(driver.tick(s));now=s;}while(now+1.0<t){now+=1.0;dispatch(driver.tick(now));}if(t>now){now=t;dispatch(driver.tick(t));}}
 // Original LinearFog update (mask 0x20 FogOn) for the Java fog object (GUID space 13 id 210), as JavaFog::sendUpdate sends it.
 void fog(bool on){render::LinearFogRequest q;q.fogOn=on;q.camera=driver.cameraGuid();q.useCamera=true;dispatch({render::envRequest(render::envHeader(render::makeEnvGuid(0,13,210),0x20,false),q)});}
};
struct Metrics {size_t painted9=0,painted11=0,coverageXor=0,aboveOne=0;unsigned maximum=0;double mean=0;std::array<unsigned,4> channelMax{};};
Metrics compare(const Bytes& e,const Bytes& a,uint32_t clear,std::vector<uint8_t>& diff){
 Metrics m;uint64_t total=0;const uint8_t c[4]={uint8_t(clear),uint8_t(clear>>8),uint8_t(clear>>16),uint8_t(clear>>24)};diff.assign(N*3,0);
 for(size_t p=0;p<N;++p){const auto* x=&e[p*4];const auto* y=&a[p*4];const bool p9=std::memcmp(x,c,3)!=0,p11=std::memcmp(y,c,3)!=0;m.painted9+=p9;m.painted11+=p11;m.coverageXor+=p9!=p11;unsigned px=0;
  for(size_t k=0;k<4;++k){const unsigned d=static_cast<unsigned>(std::abs(int(x[k])-int(y[k])));total+=d;m.aboveOne+=d>1;m.channelMax[k]=std::max(m.channelMax[k],d);px=std::max(px,d);}
  m.maximum=std::max(m.maximum,px);auto* o=&diff[p*3];if(p9!=p11){o[0]=255;o[1]=255;o[2]=0;}else if(px>1){o[0]=255;o[1]=o[2]=static_cast<uint8_t>(px>=32?0:128-px*4);}else if(px==1){o[2]=150;}else{const uint8_t g=static_cast<uint8_t>((x[0]*29+x[1]*150+x[2]*77)/(256*3));o[0]=o[1]=o[2]=g;}}
 m.mean=double(total)/e.size();return m;}
std::string hex(uint32_t v){std::ostringstream s;s<<std::hex<<std::setw(8)<<std::setfill('0')<<v;return s.str();}
std::string vec(const float* v,size_t n){std::ostringstream s;s<<'[';for(size_t i=0;i<n;++i)s<<(i?",":"")<<v[i];s<<']';return s.str();}
struct Gate {double mean=0;size_t aboveOne=0,coverageXor=0;};
std::map<std::string,Gate> readGates(const std::filesystem::path& file){std::map<std::string,Gate> out;std::ifstream in(file);std::string line;
 static const std::regex row(R"rx("([^"]+)":\{"mean":([0-9.eE+-]+),"above_one":([0-9]+),"coverage_xor":([0-9]+)\})rx");
 while(std::getline(in,line)){std::smatch m;if(std::regex_search(line,m,row))out[m[1]]={std::stod(m[2]),std::stoul(m[3]),std::stoul(m[4])};}return out;}
}
int main(int argc,char** argv){try{
 bool warp=false,record=false;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--warp")warp=true;else if(a=="--hardware")warp=false;else if(a=="--record-gates")record=true;else throw std::runtime_error("unknown argument: "+a);}
 std::filesystem::create_directories(reports);mw::Log::get().open(portRoot/L"dx11_dev/reports/env/env_tests_mw.log");
 const auto data=render::readEnvironmentData(readAsset(portRoot/L"out/assets/environment_data.bin"));
 Ref9 ref;Path11 dx(warp);const std::string device=warp?"warp":"hardware";
 std::ostringstream json;json<<"{\"device\":\""<<device<<"\",\"adapter\":"<<jsonString(dx.gpu.adapterName())<<",\"size\":"<<W<<",";
 {auto dome=ref.dome(json);dx.sky.cloudDome(dome.first,dome.second);}
 ref.dumpAsm(reports);
 json<<",\"cases\":[";
 const auto gateFile=reports/"env_gates_hardware.json";const auto gates=readGates(gateFile);std::ostringstream recorded;recorded<<"{\n";
 bool firstCase=true,failed=false,firstGate=true;size_t historyMismatch=0;
 const float zn=.1f,zf=2000.f;
 struct Preset {const char* name;double time;};
 // ejd.D: time of day = (50400 + T*8) mod 86400 -> T=225 14:30 (day), T=1800 18:00 (dusk, env_test01_c), T=5400 02:00 (night, stardome shown)
 const Preset presets[]={{"day",225},{"dusk",1800},{"night",5400}};
 const auto runCase=[&](const std::string& name,Session& s,double t,double dt,const env::EnvCamera& camera,const Objects* objects){
  const auto expected=ref.frame(s.ref,t,dt,camera,objects);const auto actual=dx.frame(s.dx,t,dt,camera,objects);const auto& f=dx.last;
  // Cloud history parity: D3D9 CloudLayer REEnvCloudParams (013a4f50 lag) vs the DX11 builder.
  const auto& refParams=ref.clouds->stats().cloudParams;const bool historyEqual=std::memcmp(refParams.data(),f.clouds.params.data(),16)==0;historyMismatch+=!historyEqual;
  std::vector<uint8_t> diff;const auto m=compare(expected,actual,f.clearColor,diff);
  writePng(reports/(name+"_d3d9.png"),rgbOf(expected));writePng(reports/(name+"_"+device+".png"),rgbOf(actual));writePng(reports/(name+"_"+device+"_diff.png"),diff);
  std::string verdict="report-only";
  if(!warp){if(record){recorded<<(firstGate?"":",\n")<<"\""<<name<<"\":{\"mean\":"<<std::setprecision(9)<<m.mean*1.5+.002<<",\"above_one\":"<<size_t(m.aboveOne*1.5+50)<<",\"coverage_xor\":"<<m.coverageXor*2+10<<"}";firstGate=false;verdict="recorded";}
   else{const auto g=gates.find(name);if(g==gates.end())verdict="no-gate";else{const bool pass=m.mean<=g->second.mean&&m.aboveOne<=g->second.aboveOne&&m.coverageXor<=g->second.coverageXor;verdict=pass?"PASS":"FAIL";failed|=!pass;}}}
  if(ref.skyDrawn!=dx.stats.skyObjects+dx.stats.planets+dx.stats.clouds)throw std::runtime_error(name+": D3D9/DX11 sky draw counts differ");
  if(!dx.stats.gaps.empty())for(const auto& g:dx.stats.gaps)std::cerr<<"gap "<<name<<": "<<g<<"\n";
  const auto& l=f.lighting;
  json<<(firstCase?"":",")<<"{\"name\":\""<<name<<"\",\"time\":"<<std::setprecision(9)<<t<<",\"dt\":"<<dt<<",\"time_of_day\":"<<s.driver.timeOfDay(t)<<",\"present\":"<<l.present<<",\"clear\":\""<<hex(f.clearColor)<<"\",\"fog_render_enable\":"<<(f.fogObject&&l.fogRender.enable)
   <<",\"fog_params\":"<<vec(l.fogParams.data(),4)<<",\"fog_color\":"<<vec(l.fogColor.data(),4)<<",\"ambient\":"<<vec(l.ambient.data(),4)<<",\"sky_color\":"<<vec(l.skyColor.data(),4)<<",\"cloud_cover\":"<<l.cloudCover<<",\"cloud_thickness\":"<<l.cloudThickness
   <<",\"wind\":"<<vec(l.windParams.data(),4)<<",\"wind_dir\":"<<vec(l.windDirection.data(),3)<<",\"planet_count\":"<<l.planetCount<<",\"planet_colors_w\":["<<l.planetaryLightColor[0][3]<<','<<l.planetaryLightColor[1][3]<<','<<l.planetaryLightColor[2][3]<<','<<l.planetaryLightColor[3][3]<<"],\"planet_dir1\":"<<vec(l.planetaryLightDir[0].data(),3)<<",\"averaged\":"<<vec(l.planetaryLightColorAveraged.data(),4)
   <<",\"sky_before\":"<<f.skyBefore<<",\"planet_draws\":"<<f.planetDraws<<",\"sky_after\":"<<f.skyAfter<<",\"cloud\":{\"params\":"<<vec(f.clouds.params.data(),4)<<",\"d3d9_params\":"<<vec(refParams.data(),4)<<",\"history_equal\":"<<(historyEqual?"true":"false")<<",\"relative\":"<<f.clouds.relative<<",\"slots\":["<<f.clouds.slot0<<','<<f.clouds.slot1<<','<<f.clouds.current<<"],\"loaded_textures\":"<<f.clouds.textures.size()<<",\"selected\":"<<(f.clouds.selected?"true":"false")<<"}"
   <<",\"draws\":[";
  for(size_t i=0;i<dx.stats.draws.size();++i){const auto& r=dx.stats.draws[i];json<<(i?",":"")<<"{\"what\":"<<jsonString(r.what)<<",\"effect\":"<<jsonString(r.effect)<<",\"passes\":"<<r.passes<<",\"env\":[";size_t k=0;for(const auto& e:r.environment)json<<(k++?",":"")<<jsonString(e);json<<"]}";}
  json<<"],\"painted_d3d9\":"<<m.painted9<<",\"painted_dx11\":"<<m.painted11<<",\"coverage_xor\":"<<m.coverageXor<<",\"mean\":"<<m.mean<<",\"max\":"<<m.maximum<<",\"channels_above_one\":"<<m.aboveOne<<",\"channel_max_bgra\":["<<m.channelMax[0]<<','<<m.channelMax[1]<<','<<m.channelMax[2]<<','<<m.channelMax[3]<<"],\"gate\":\""<<verdict<<"\"}";firstCase=false;
  std::cout<<std::left<<std::setw(16)<<name<<" tod "<<s.driver.timeOfDay(t)<<" sky "<<f.skyBefore<<'/'<<f.planetDraws<<'/'<<f.skyAfter<<"+"<<dx.stats.clouds<<" painted "<<m.painted9<<'/'<<m.painted11<<" xor "<<m.coverageXor<<" mean "<<m.mean<<" max "<<m.maximum<<" ch>1 "<<m.aboveOne<<" history "<<(historyEqual?"eq":"DIFF")<<" gate "<<verdict<<"\n";};
 // Sky presets: camera at (0,2,0), 70 degree FOV, looking at the brightest visible planet (raised to >= 20 degrees above the horizon).
 for(const auto& p:presets){
  Session s(data,zn,zf);s.advance(p.time);ref.clouds.reset();dx.resetHistory();
  const render::PlanetObject* brightest=nullptr;for(const auto& o:s.ref.requests().registry().order())if(o->type==render::EnvObjectType::Planet){const auto* q=static_cast<const render::PlanetObject*>(o.get());if(q->visible&&(!brightest||q->intensity>brightest->intensity))brightest=q;}
  V3 direction{1,.4f,0};if(brightest){const auto m=multiply(multiply(misc::rotationMatrix(brightest->localRotation),misc::translation(brightest->distance[0],brightest->distance[1],brightest->distance[2])),misc::rotationMatrix(brightest->planetRotation));direction=normal({m[12],m[13],m[14]});}
  if(direction[1]<.34f){const float h=std::sqrt(direction[0]*direction[0]+direction[2]*direction[2]);direction=h>1e-4f?V3{direction[0]/h*.94f,.34f,direction[2]/h*.94f}:V3{.94f,.34f,0};}
  env::EnvCamera camera;camera.eye={0,2,0};camera.view=lookAt(camera.eye,{direction[0]*100,2+direction[1]*100,direction[2]*100});camera.projection=perspective(1.2217305f,1.0f,zn,zf);
  const double frames[]={p.time,p.time+1.0/60,p.time+30};const char* tags[]={"_t0_first","_t1","_t2_30s"};
  for(size_t k=0;k<3;++k){s.advance(frames[k]);runCase(std::string("sky_")+p.name+tags[k],s,frames[k],k==0?1.0/60:frames[k]-frames[k-1],camera,nullptr);}
 }
 // Fogged S18 terrain tile + props with planet lights on (day and dusk), fog object FogOn false/true.
 const auto objects=loadObjects();json<<"],\"objects\":{\"terrain_draws\":"<<objects.terrain.size()<<",\"prop_draws\":"<<objects.propDraws.size()<<",\"eye\":"<<vec(objects.eye.data(),3)<<"},\"object_cases\":[";firstCase=true;
 struct FogCase {const char* name;double time;bool fog;};
 for(const auto& c:{FogCase{"fog_day_off",225,false},FogCase{"fog_day_on",225,true},FogCase{"fog_dusk_on",1800,true}}){
  Session s(data,zn,zf);s.advance(c.time);s.fog(c.fog);ref.clouds.reset();dx.resetHistory();
  env::EnvCamera camera;camera.eye=objects.eye;camera.view=lookAt(objects.eye,objects.target);camera.projection=perspective(1.2217305f,1.0f,zn,zf);
  runCase(std::string(c.name)+"_warm",s,c.time,1.0/60,camera,&objects);s.advance(c.time+1.0/60);runCase(c.name,s,c.time+1.0/60,1.0/60,camera,&objects);
 }
 json<<"],\"object_environment\":[";{size_t k=0;for(const auto& e:dx.objectEnvironment)json<<(k++?",":"")<<jsonString(e);}
 json<<"],\"cloud_history_mismatches\":"<<historyMismatch<<",\"mw_unimplemented\":"<<mw::Unimplemented::get().total()<<"}\n";
 {std::ofstream out(reports/("env_tests_"+device+".json"));out<<json.str();if(!out)throw std::runtime_error("env report");}
 if(record&&!warp){recorded<<"\n}\n";std::ofstream out(gateFile);out<<recorded.str();if(!out)throw std::runtime_error("gate file");std::cout<<"recorded hardware gates: "<<gateFile.string()<<"\n";}
 if(historyMismatch){std::cerr<<"FAIL env tests: cloud history differs from the D3D9 CloudLayer in "<<historyMismatch<<" frames\n";return 3;}
 if(mw::Unimplemented::get().total()){std::cerr<<"FAIL env tests: D3D9 reference reported "<<mw::Unimplemented::get().total()<<" unimplemented/asset failures (see log)\n";mw::Unimplemented::get().dump(portRoot/L"dx11_dev/reports/env/env_tests_unimplemented.json");return 4;}
 if(failed){std::cerr<<"FAIL env tests: hardware gate exceeded\n";return 2;}
 std::cout<<"DONE env tests ("<<device<<")\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL env tests: "<<error.what()<<'\n';return 1;}}
