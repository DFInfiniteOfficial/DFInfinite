// mod_grass fixture (hidden, offscreen DX11): the real S18 world scene (loadS18WorldScene, read-only reuse) drawn with the
// original packs (out/fixed_function), grass off vs on from real ground views plus a grass-focused meadow view; contract
// checks (height cap, determinism, density subset, footprints, ground classification, off switch = byte-identical frame),
// a crouched-player visibility proxy (1.1 m box) and GPU timings at 512x512 and 1920x1080.
// Writes dx11_dev/reports/mod_grass/*.png + mod_grass.json.
#include "mod_grass.hpp"
#include "world_scene_data.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "terrain_materials.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "object_bounds.hpp"
#include "level.hpp"
#include "terrain.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <map>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace gr=mod::grass;
namespace {
using Mat=std::array<float,16>;using V3=std::array<float,3>;
const std::filesystem::path dev=df64path::port()/L"dx11_dev",dataRoot=df64path::data(),port=df64path::port();
void checked(HRESULT s,const char* w){if(FAILED(s))throw std::runtime_error(std::string("mod_grass test: ")+w);}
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
std::vector<uint8_t> rgb(const Bytes& bgra){std::vector<uint8_t> o(bgra.size()/4*3);for(size_t i=0,j=0;i<bgra.size();i+=4,j+=3){o[j]=bgra[i+2];o[j+1]=bgra[i+1];o[j+2]=bgra[i];}return o;}
std::vector<uint8_t> sideBySide(const Bytes& l,const Bytes& r,uint32_t w,uint32_t h){const auto a=rgb(l),b=rgb(r);std::vector<uint8_t> o(size_t(w)*2*h*3);for(size_t y=0;y<h;++y){std::memcpy(&o[y*w*6],&a[y*w*3],w*3);std::memcpy(&o[y*w*6+w*3],&b[y*w*3],w*3);}return o;}
Mat perspective(float fov,float aspect,float zn,float zf){const float h=1.0f/std::tan(fov*.5f),w=h/aspect;Mat m{};m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;}
render::WorldCamera makeCamera(const std::string& name,const V3& eye,const V3& target){
 render::WorldCamera c;c.name=name;c.eye=eye;c.target=target;c.fov=.785398f;c.nearPlane=1;c.farPlane=500;
 const auto nz=[](V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return V3{v[0]/l,v[1]/l,v[2]/l};};
 const auto cr=[](const V3& a,const V3& b){return V3{a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};};const auto dt=[](const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];};
 const auto z=nz({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=nz(cr({0,1,0},z)),y=cr(z,x);
 c.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dt(x,eye),-dt(y,eye),-dt(z,eye),1};c.projection=perspective(c.fov,1,1,500);c.viewProjection=render::multiply4(c.view,c.projection);return c;}

// ---- S18 terrain tiles as the client's TerrainWorld exposes them (mesh + translation + subset palettes/ranges) ----
struct Tiles {std::vector<render::MeshData> meshes;std::vector<gr::TileInput> inputs;gr::MaterialTable materials;std::vector<gr::Footprint> footprints;std::map<uint32_t,std::string> names;};
Tiles loadTiles(){
 Tiles t;WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));
 ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));ObjectBounds bounds(readAsset(port/L"out/assets/object_bounds.bin"));
 const auto level=readLevel(readAsset(dataRoot/L"level/s18.lvl"));std::vector<std::pair<const LevelObject*,Terrain>> src;
 for(const auto& o:level.objects){const auto* b=bindings.find(o.typeId);if(!b||std::filesystem::path(b->mesh).extension()!=".ter")continue;src.push_back({&o,readTerrain(readAsset(dataRoot/L"mesh"/b->mesh))});}
 t.meshes.reserve(src.size());
 for(const auto& [o,ter]:src){t.meshes.push_back(prepareTerrain(ter));gr::TileInput in;in.mesh=&t.meshes.back();in.origin={o->position[0],o->position[1],o->position[2]};
  for(const auto& ch:ter.materials){if(ch.ranges.size()!=1)throw std::runtime_error("terrain range selection");in.subsets.push_back({ch.palette,ch.ranges[0].firstFace,ch.ranges[0].faceCount});}t.inputs.push_back(in);}
 std::map<uint32_t,V3> colours;
 t.materials=gr::buildMaterialTable(materials,[&](uint32_t id){const auto* m=materials.find(id);const auto* r=m?resolveDdsTexture(catalog,m->layers[0].name+".dds"):nullptr;if(!r)return V3{.35f,.35f,.3f};return gr::averageColour(prepareTexture(readTexture(readAsset(dataRoot/r->name))));});
 for(const auto& [id,d]:materials.entries())t.names[id]=d.layers[0].name;
 t.footprints=gr::levelFootprints(level,bindings,shaders,bounds);return t;}

struct Proxy {bool on=false;V3 base{};float w=.5f,h=1.1f;};
struct Renderer {
 const render::WorldSceneData& scene;dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;uint32_t W=0,H=0;
 struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};
 std::map<std::string,Material> materials;std::map<const render::MeshData*,dx11::OriginalMesh> buffers;std::map<std::pair<const render::MeshData*,const void*>,dx11::ComPtr<ID3D11InputLayout>> layouts;
 std::map<size_t,dx11::ComPtr<ID3D11ShaderResourceView>> terrainTex,propTex;dx11::ComPtr<ID3D11ShaderResourceView> environment;
 render::EnvironmentLighting lighting;std::unique_ptr<gr::GrassRenderer11> grass;dx11::ComPtr<ID3D11Query> disjoint,t0,t1,t2;
 dx11::ComPtr<ID3D11VertexShader> proxyVs;dx11::ComPtr<ID3D11PixelShader> proxyPs;dx11::ComPtr<ID3D11Buffer> proxyCb;dx11::ComPtr<ID3D11DepthStencilState> proxyDepth;dx11::ComPtr<ID3D11RasterizerState> proxyRaster;dx11::ComPtr<ID3D11BlendState> proxyBlend;
 double grassMs=0,sceneMs=0;
 explicit Renderer(const render::WorldSceneData& s):scene(s),gpu(dx11::Driver::Hardware){setSize(512,512);
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");
  D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};checked(gpu.device()->CreateQuery(&q,&disjoint),"q");q.Query=D3D11_QUERY_TIMESTAMP;for(auto* p:{t0.GetAddressOf(),t1.GetAddressOf(),t2.GetAddressOf()})checked(gpu.device()->CreateQuery(&q,p),"ts");
  grass=std::make_unique<gr::GrassRenderer11>(gpu);
  const char* src="cbuffer C:register(b0){row_major float4x4 VP;float4 Base;float4 Size;};static const float3 K[8]={float3(-1,0,-1),float3(1,0,-1),float3(1,1,-1),float3(-1,1,-1),float3(-1,0,1),float3(1,0,1),float3(1,1,1),float3(-1,1,1)};"
   "static const uint I[36]={0,1,2,0,2,3,4,6,5,4,7,6,0,4,5,0,5,1,3,2,6,3,6,7,0,3,7,0,7,4,1,5,6,1,6,2};"
   "float4 VS(uint v:SV_VertexID):SV_Position{float3 k=K[I[v]];return mul(float4(Base.xyz+float3(k.x*Size.x*.5,Size.z+k.y*Size.y,k.z*Size.x*.5),1),VP);}float4 PS():SV_Target{return Size.w>.5?float4(0,1,1,1):float4(1,0,1,1);}";
  dx11::ComPtr<ID3DBlob> vs,ps,err;checked(D3DCompile(src,std::strlen(src),"proxy",nullptr,nullptr,"VS","vs_5_0",0,0,&vs,&err),"proxy vs");checked(D3DCompile(src,std::strlen(src),"proxy",nullptr,nullptr,"PS","ps_5_0",0,0,&ps,&err),"proxy ps");
  checked(gpu.device()->CreateVertexShader(vs->GetBufferPointer(),vs->GetBufferSize(),nullptr,&proxyVs),"pvs");checked(gpu.device()->CreatePixelShader(ps->GetBufferPointer(),ps->GetBufferSize(),nullptr,&proxyPs),"pps");
  D3D11_BUFFER_DESC bd{};bd.ByteWidth=96;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;checked(gpu.device()->CreateBuffer(&bd,nullptr,&proxyCb),"pcb");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=TRUE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;ds.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;checked(gpu.device()->CreateDepthStencilState(&ds,&proxyDepth),"pds");
  D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;checked(gpu.device()->CreateRasterizerState(&rs,&proxyRaster),"prs");
  D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;checked(gpu.device()->CreateBlendState(&b,&proxyBlend),"pbs");}
 void setSize(uint32_t w,uint32_t h){if(w==W&&h==H)return;W=w;H=h;gpu.resize(w,h);D3D11_TEXTURE2D_DESC dd{};dd.Width=w;dd.Height=h;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;
  dx11::ComPtr<ID3D11Texture2D> t;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&t),"depth");depth.Reset();checked(gpu.device()->CreateDepthStencilView(t.Get(),nullptr,&depth),"dsv");}
 Material& material(const std::string& effect,uint32_t technique,bool water){const auto key=effect+"|"+std::to_string(technique);auto& m=materials[key];if(m.program)return m;
  m.data=render::readEffectData(readAsset(dev/L"out/fixed_function"/std::filesystem::path(effect).stem()/L"effect.dfe"));const auto& pass=m.data.pass(technique,0);
  std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);
  auto states=pass.states;if(water)states.erase("DitherEnable");m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));return m;}
 ID3D11InputLayout* layout(const render::MeshData* mesh,Material& m,uint32_t technique){auto& l=layouts[{mesh,m.program.get()}];if(!l)l=dx11::originalInputLayout(gpu,*mesh,m.data.programs[m.data.pass(technique,0).vertex].bytecode);return l.Get();}
 const dx11::OriginalMesh& meshBuffers(const render::MeshData* mesh){auto f=buffers.find(mesh);if(f==buffers.end())f=buffers.emplace(mesh,dx11::uploadOriginalMeshBuffers(gpu,*mesh)).first;return f->second;}
 ID3D11ShaderResourceView* propTexture(size_t i){auto f=propTex.find(i);if(f==propTex.end())f=propTex.emplace(i,dx11::uploadOriginalTexture(gpu,scene.props.textures[i])).first;return f->second.Get();}
 void bindCommon(dx11::OriginalProgram& p,const Mat& vp){const auto& l=lighting;p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);p.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);p.matrix("REPViewProjectionMatrix",vp);}
 // grassMode: 0 no grass call, 1 grass with settings, timing of the grass pass in grassMs.
 Bytes render(const render::WorldCamera& cam,const Mat& viewProjection,int grassMode,const gr::Settings& gs,const std::vector<V3>& clearance,const Proxy& proxy,float time=3.f){
  auto* c=gpu.context();const auto grid=render::legacySampleGrid(viewProjection,W,H);const auto fog=unpack(lighting.packedFogColor&0xffffffu);const std::array<float,4> tp{0,0,0,0};
  gpu.clear(unpack(scene.clearColor));ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,depth.Get());c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vp{0,0,float(W),float(H),0,1};c->RSSetViewports(1,&vp);
  c->Begin(disjoint.Get());c->End(t0.Get());
  bool grassDone=false;
  const auto drawGrass=[&]{grassDone=true;c->End(t1.Get());if(grassMode){gr::Frame f;f.viewProjection=grid;f.eye=cam.eye;f.time=time;f.lightDir=render::planetaryLightDir1(lighting);f.lightColour=lighting.planetaryColor;f.ambient=lighting.ambient;
    f.fogParams=lighting.fogParams;f.fogColour={fog[0],fog[1],fog[2]};f.fog=true;f.windParams=render::windParams(lighting);const auto wd=render::windDirection(lighting);f.windDirection={wd[0],wd[1],wd[2]};f.clearance=clearance;f.width=W;f.height=H;
    grass->draw(c,f,gs);}c->End(t2.Get());};
  for(const auto& ref:scene.order){
   if(ref.kind==render::WorldDrawKind::Prop&&!grassDone)drawGrass();   // after terrain, before props (client order)
   if(ref.kind==render::WorldDrawKind::Terrain){const auto& t=scene.terrain[ref.index];auto& m=material(t.effect,t.technique,false);auto& p=*m.program;bindCommon(p,grid);p.matrix("REPWorldMatrix",t.world);
    for(size_t s=0;s<t.textures.size();++s){auto f=terrainTex.find(t.textures[s]);if(f==terrainTex.end())f=terrainTex.emplace(t.textures[s],dx11::uploadOriginalTexture(gpu,scene.terrainTextures[t.textures[s]])).first;const auto n="NearSampler"+std::to_string(s);p.texture(n,f->second.Get());p.sampler(n,sampling.Get());}
    m.state->bind(c,&p,fog);p.bind(c);const auto* mesh=&scene.terrainMeshes[t.mesh];meshBuffers(mesh).draw(c,t.range.firstFace*3,t.range.faceCount*3,layout(mesh,m,t.technique));continue;}
   const auto& d=scene.props.draws[ref.index];auto& m=material(d.effect,d.technique,d.water);auto& p=*m.program;bindCommon(p,grid);p.matrix("REPWorldMatrix",d.world);
   if(!environment&&scene.props.environment)environment=dx11::uploadOriginalTexture(gpu,*scene.props.environment);
   if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto w=render::windParams(lighting);const auto dir=render::windDirection(lighting);const auto ow=render::windDirectionObjectSpace(lighting,d.world);p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",ow.data(),3);p.floats("REPEyePos",cam.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);}
   if(d.metal){p.texture("Environment_Sampler",environment.Get());p.sampler("Environment_Sampler",sampling.Get());p.matrix("REPViewMatrix",cam.view);p.matrix("REPProjectionMatrix",render::legacySampleGrid(cam.projection,W,H));}
   if(d.textureAnimation||d.effect=="prop_alphametal.teq")p.floats("REPTimeParams",tp.data(),4);
   if(d.water){const auto w=render::windParams(lighting);p.floats("REPTimeParams",tp.data(),4);p.floats("REEnvWindParams",w.data(),4);for(const auto& layer:d.layers){const auto n="DF64_REPTexture"+std::to_string(layer.first);p.texture(n,propTexture(layer.second));p.sampler(n,sampling.Get());}}
   p.texture("LinearSampler_2",propTexture(d.texture));p.sampler("LinearSampler_2",sampling.Get());
   m.state->bind(c,&p,fog);p.bind(c);const auto* mesh=&scene.props.meshes[d.mesh];meshBuffers(mesh).draw(c,d.range.firstFace*3,d.range.faceCount*3,layout(mesh,m,d.technique));}
  if(!grassDone)drawGrass();
  // proxy: lower band 0..kMaxHeight magenta, upper band kMaxHeight..h cyan (two boxes, same footprint)
  for(int band=0;proxy.on&&band<2;++band){const float y0=band?gr::kMaxHeight:0.f,hh=band?proxy.h-gr::kMaxHeight:gr::kMaxHeight;
   struct {Mat vp;float base[4];float size[4];} cb{grid,{proxy.base[0],proxy.base[1],proxy.base[2],0},{proxy.w,hh,y0,float(band)}};D3D11_MAPPED_SUBRESOURCE map{};checked(c->Map(proxyCb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"map");std::memcpy(map.pData,&cb,sizeof cb);c->Unmap(proxyCb.Get(),0);
   c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->VSSetShader(proxyVs.Get(),nullptr,0);c->PSSetShader(proxyPs.Get(),nullptr,0);ID3D11Buffer* b=proxyCb.Get();c->VSSetConstantBuffers(0,1,&b);c->PSSetConstantBuffers(0,1,&b);
   const float f[4]{};c->OMSetBlendState(proxyBlend.Get(),f,0xffffffffu);c->OMSetDepthStencilState(proxyDepth.Get(),0);c->RSSetState(proxyRaster.Get());c->Draw(36,0);}
  c->End(disjoint.Get());D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};while(c->GetData(disjoint.Get(),&dj,sizeof dj,0)!=S_OK){}
  uint64_t a=0,b=0,d=0;while(c->GetData(t0.Get(),&a,8,0)!=S_OK){}while(c->GetData(t1.Get(),&b,8,0)!=S_OK){}while(c->GetData(t2.Get(),&d,8,0)!=S_OK){}
  if(!dj.Disjoint&&dj.Frequency){sceneMs=double(b-a)*1000/dj.Frequency;grassMs=double(d-b)*1000/dj.Frequency;}
  return gpu.readbackBgra();}
};
double median(std::vector<double> v){std::sort(v.begin(),v.end());return v.empty()?0:v[v.size()/2];}
std::string fmt(double v){std::ostringstream s;s<<std::fixed<<std::setprecision(3)<<v;return s.str();}
size_t magenta(const Bytes& b){size_t n=0;for(size_t i=0;i<b.size();i+=4)n+=b[i]==255&&b[i+1]==0&&b[i+2]==255;return n;}
size_t cyan(const Bytes& b){size_t n=0;for(size_t i=0;i<b.size();i+=4)n+=b[i]==255&&b[i+1]==255&&b[i+2]==0;return n;}
}
int main(int argc,char** argv){try{
 float densityArg=1,distanceArg=80;for(int i=1;i<argc;++i){const std::string a=argv[i];if(a=="--density"&&i+1<argc)densityArg=std::stof(argv[++i]);else if(a=="--distance"&&i+1<argc)distanceArg=std::stof(argv[++i]);else throw std::runtime_error("unknown argument "+a);}
 const auto reports=dev/L"reports/mod_grass";std::filesystem::create_directories(reports);size_t failures=0;std::ostringstream json;json<<std::setprecision(6)<<"{";
 const auto fail=[&](const std::string& what){++failures;std::cerr<<"FAIL "<<what<<"\n";};
 // ---- settings ----
 {const auto s=gr::settingsFrom("","","","");if(s.enabled)fail("grass on by default (classic must be default)");
  if(!gr::settingsFrom("1","","","").enabled||gr::settingsFrom("1","0","","").enabled||!gr::settingsFrom("","1","","").enabled||gr::settingsFrom("0","1","","").enabled)fail("switch precedence");
  const auto d=gr::settingsFrom("1","","2.5","150");if(d.density!=2.5f||d.distance!=150)fail("density/distance parse");if(gr::settingsFrom("1","","0","").enabled)fail("density 0 must be off");
  if(gr::settingsFrom("1","","9","5").density!=3||gr::settingsFrom("1","","9","5").distance!=20)fail("clamps");}
 // ---- tiles, classification ----
 auto t0=std::chrono::steady_clock::now();auto tiles=loadTiles();const double loadMs=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t0).count();
 json<<"\"materials\":[";{bool first=true;for(const auto& [id,m]:tiles.materials){const auto& n=tiles.names[id];json<<(first?"":",")<<"{\"id\":"<<id<<",\"layer\":"<<jsonString(n)<<",\"grass\":"<<m.grass<<",\"exclude\":"<<(m.exclude?"true":"false")<<",\"colour\":["<<m.colour[0]<<','<<m.colour[1]<<','<<m.colour[2]<<"]}";first=false;
   for(const char* bad:{"rock","sand","snow","dirt","stone_tiles","sea_bottom","lava","pebbles"})if(n.find(bad)!=std::string::npos&&(m.grass>0||!m.exclude))fail("grass allowed on "+n);}}
 json<<"],\"footprints\":"<<tiles.footprints.size()<<",";
 // ---- placement + contracts ----
 std::vector<std::shared_ptr<gr::TileSource>> sources;double sourceMs=0;
 for(const auto& in:tiles.inputs){t0=std::chrono::steady_clock::now();sources.push_back(std::make_shared<gr::TileSource>(in,tiles.materials,tiles.footprints));sourceMs+=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t0).count();}
 std::vector<gr::TilePlacement> placed;double placeMs=0;size_t instances=0,cand=0,rm=0,re=0,rs=0,rf=0,cells=0;float maxH=0;
 for(const auto& src:sources){t0=std::chrono::steady_clock::now();placed.push_back(src->placeAll(densityArg));placeMs+=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t0).count();cells+=src->cells().size();
  const auto& p=placed.back();instances+=p.instances.size();cand+=p.candidates;rm+=p.rejectedMask;re+=p.rejectedExclude;rs+=p.rejectedSlope;rf+=p.rejectedFootprint;for(const auto& i:p.instances)maxH=std::max(maxH,i.height);}
 if(maxH>gr::kMaxHeight)fail("instance height above kMaxHeight");
 for(const auto& p:placed)for(const auto& i:p.instances)for(const auto& f:tiles.footprints)if(f.kind==gr::Footprint::Solid&&i.x>=f.box[0]&&i.x<=f.box[3]&&i.z>=f.box[2]&&i.z<=f.box[5]&&f.box[1]<i.y+1&&f.box[4]>i.y-.2f){fail("instance under a solid footprint");goto doneFootprint;}
 doneFootprint:
 {std::set<std::pair<float,float>> seen;size_t dup=0;for(const auto& p:placed)for(const auto& i:p.instances)dup+=!seen.insert({i.x,i.z}).second;if(dup)fail("duplicate placement across tiles: "+std::to_string(dup));}
 // determinism: twice + reversed footprint order -> byte identical; density subset
 {auto rev=tiles.footprints;std::reverse(rev.begin(),rev.end());size_t biggest=0;for(size_t i=0;i<placed.size();++i)if(placed[i].instances.size()>placed[biggest].instances.size())biggest=i;
  const auto a=gr::TileSource(tiles.inputs[biggest],tiles.materials,rev).placeAll(densityArg);if(a.instances.size()!=placed[biggest].instances.size()||std::memcmp(a.instances.data(),placed[biggest].instances.data(),a.instances.size()*sizeof(gr::Instance)))fail("placement not deterministic");
  const auto half=sources[biggest]->placeAll(densityArg*.5f);
  // per-cell placement order independence: cells placed in reverse order give the same instances
  {const auto& keys=sources[biggest]->cells();std::vector<gr::Instance> rebuilt;std::vector<std::vector<gr::Instance>> parts(keys.size());
   for(size_t k=keys.size();k-->0;)parts[k]=sources[biggest]->placeCell(keys[k][0],keys[k][1],densityArg).instances;for(const auto& part:parts)rebuilt.insert(rebuilt.end(),part.begin(),part.end());
   if(rebuilt.size()!=a.instances.size()||std::memcmp(rebuilt.data(),a.instances.data(),rebuilt.size()*sizeof(gr::Instance)))fail("cell placement depends on order");}std::set<std::pair<float,float>> full;for(const auto& i:placed[biggest].instances)full.insert({i.x,i.z});
  size_t outside=0;for(const auto& i:half.instances)outside+=!full.count({i.x,i.z});if(outside)fail("half density is not a subset ("+std::to_string(outside)+")");
  json<<"\"determinism\":{\"tile\":"<<biggest<<",\"instances\":"<<a.instances.size()<<",\"half_density_instances\":"<<half.instances.size()<<",\"half_not_subset\":"<<outside<<"},";}
 std::cout<<"tiles "<<placed.size()<<" candidates "<<cand<<" instances "<<instances<<" (mask "<<rm<<" exclude "<<re<<" slope "<<rs<<" footprint "<<rf<<") cells "<<cells<<" source "<<fmt(sourceMs)<<" ms, place all "<<fmt(placeMs)<<" ms ("<<fmt(placeMs/std::max<size_t>(cells,1))<<" ms/cell), load "<<fmt(loadMs)<<" ms, max height "<<maxH<<"\n";
 json<<"\"placement\":{\"tiles\":"<<placed.size()<<",\"candidates\":"<<cand<<",\"instances\":"<<instances<<",\"rejected_mask\":"<<rm<<",\"rejected_exclude\":"<<re<<",\"rejected_slope\":"<<rs<<",\"rejected_footprint\":"<<rf<<",\"cells\":"<<cells<<",\"tile_source_ms\":"<<sourceMs<<",\"placement_ms_total\":"<<placeMs<<",\"placement_ms_per_cell\":"<<placeMs/std::max<size_t>(cells,1)<<",\"max_height_m\":"<<maxH<<",\"limit_m\":"<<gr::kMaxHeight<<",\"density\":"<<densityArg<<"},";
 // ---- GPU ----
 const auto scene=render::loadS18WorldScene();Renderer r(scene);
 for(size_t i=0;i<sources.size();++i)r.grass->addTile(i,sources[i]);
 // Meadow view: the cell with the most instances; ground-level camera 14 m away (eye 1.8 m), looking across it.
 const auto groundAt=[&](float x,float z){float best=-1e30f;for(const auto& in:tiles.inputs){const auto& m=*in.mesh;for(size_t k=0;k+2<m.indexCount;k+=3){uint32_t id[3];std::memcpy(id,m.indices.data()+k*4,12);V3 p[3];for(int j=0;j<3;++j){std::memcpy(p[j].data(),m.vertices.data()+size_t(id[j])*m.stride,12);for(int q=0;q<3;++q)p[j][q]+=in.origin[q];}
   const float d=(p[1][2]-p[2][2])*(p[0][0]-p[2][0])+(p[2][0]-p[1][0])*(p[0][2]-p[2][2]);if(std::abs(d)<1e-9f)continue;const float u=((p[1][2]-p[2][2])*(x-p[2][0])+(p[2][0]-p[1][0])*(z-p[2][2]))/d,v=((p[2][2]-p[0][2])*(x-p[2][0])+(p[0][0]-p[2][0])*(z-p[2][2]))/d;if(u<-1e-4f||v<-1e-4f||1-u-v<-1e-4f)continue;best=std::max(best,u*p[0][1]+v*p[1][1]+(1-u-v)*p[2][1]);}}return best;};
 V3 meadow{};{size_t best=0;for(const auto& p:placed)for(const auto& c:p.cells)if(c.count>best){best=c.count;double sx=0,sz=0;for(uint32_t k=c.first;k<c.first+c.count;++k){sx+=p.instances[k].x;sz+=p.instances[k].z;}meadow={float(sx/c.count),0,float(sz/c.count)};}meadow[1]=groundAt(meadow[0],meadow[2]);std::cout<<"meadow cell "<<best<<" instances at "<<meadow[0]<<','<<meadow[1]<<','<<meadow[2]<<"\n";}
 std::vector<render::WorldCamera> views;for(const auto& c:scene.cameras)if(c.name=="ground_forest"||c.name=="ground_tent"||c.name=="ground_wide")views.push_back(c);
 {const float ex=meadow[0]-10,ez=meadow[2]-10;views.push_back(makeCamera("meadow",{ex,groundAt(ex,ez)+1.8f,ez},{meadow[0]+6,meadow[1]+.3f,meadow[2]+6}));
  const float cx=meadow[0]+9,cz=meadow[2]-9;views.push_back(makeCamera("meadow_close",{cx,groundAt(cx,cz)+1.6f,cz},{meadow[0],meadow[1]+.2f,meadow[2]}));}
 const auto setSun=[&](float elevation,float azimuth){auto& l=r.lighting;l=scene.lighting;const float e=elevation*3.14159265f/180,a=azimuth*3.14159265f/180;
  l.ambient={.42f,.43f,.47f,1};l.planetaryColor={.80f,.74f,.62f,1};l.planetaryLightDir[0]={-std::cos(e)*std::sin(a),-std::sin(e),-std::cos(e)*std::cos(a)};l.present|=render::env_present::planets;l.planetCount=std::max(l.planetCount,1u);};
 setSun(38,140);
 gr::Settings on;on.enabled=true;on.density=densityArg;on.distance=distanceArg;gr::Settings off=on;off.enabled=false;const Proxy none;
 json<<"\"adapter\":"<<jsonString(r.gpu.adapterName())<<",\"views\":[";bool first=true;
 for(const auto& cam:views){r.setSize(512,512);
  r.grass->clear();for(size_t i=0;i<sources.size();++i)r.grass->addTile(i,sources[i]);
  // streaming simulation: lazy nearest-first builds (cellsPerFrame) until converged, then the measured frames
  size_t lazyFrames=0;double worstBuildMs=0;for(;lazyFrames<400;++lazyFrames){r.render(cam,cam.viewProjection,1,on,{},none);worstBuildMs=std::max(worstBuildMs,r.grass->stats().buildMs);if(!r.grass->stats().cellsBuilt)break;}
  const auto plain=r.render(cam,cam.viewProjection,0,off,{},none);const auto offImg=r.render(cam,cam.viewProjection,1,off,{},none);
  if(plain!=offImg)fail(cam.name+": grass off is not byte-identical to no grass");
  Bytes onImg;std::vector<double> ms;for(int k=0;k<8;++k){onImg=r.render(cam,cam.viewProjection,1,on,{},none);if(k)ms.push_back(r.grassMs);}const auto st=r.grass->stats();
  size_t changed=0;for(size_t i=0;i<plain.size();i+=4){int d=0;for(int ch=0;ch<3;++ch)d=std::max(d,std::abs(int(plain[i+ch])-int(onImg[i+ch])));changed+=d>8;}
  // 1080p timing with the same camera at 16:9
  r.setSize(1920,1080);auto wide=cam;wide.projection=perspective(cam.fov,1920.f/1080.f,1,500);wide.viewProjection=render::multiply4(cam.view,wide.projection);std::vector<double> ms1080,scene1080;
  for(int k=0;k<8;++k){r.render(wide,wide.viewProjection,1,on,{},none);if(k){ms1080.push_back(r.grassMs);scene1080.push_back(r.sceneMs);}}
  const auto big=r.render(wide,wide.viewProjection,1,on,{},none);
  writePng(reports/(cam.name+"_off.png"),rgb(plain),512,512);writePng(reports/(cam.name+"_on.png"),rgb(onImg),512,512);writePng(reports/(cam.name+"_off_on.png"),sideBySide(plain,onImg,512,512),1024,512);writePng(reports/(cam.name+"_on_1080p.png"),rgb(big),1920,1080);
  std::cout<<std::left<<std::setw(14)<<cam.name<<" grass "<<fmt(median(ms))<<" ms @512, "<<fmt(median(ms1080))<<" ms @1080p (scene "<<fmt(median(scene1080))<<"), cells "<<st.visibleCells<<"/"<<st.cells<<" drawn "<<st.drawnInstances<<"/"<<st.instances<<" changed px "<<changed<<" | lazy fill "<<lazyFrames<<" frames, worst "<<fmt(worstBuildMs)<<" ms CPU/frame, resident "<<st.cells<<" cells "<<fmt(st.gpuBytes/1048576.0)<<" MB\n";
  if(median(ms1080)>1.0)std::cerr<<"WARN "<<cam.name<<": grass pass over 1 ms at 1080p\n";
  json<<(first?"":",")<<"{\"view\":\""<<cam.name<<"\",\"grass_ms_512\":"<<median(ms)<<",\"grass_ms_1080p\":"<<median(ms1080)<<",\"scene_ms_1080p\":"<<median(scene1080)<<",\"visible_cells\":"<<st.visibleCells<<",\"cells\":"<<st.cells<<",\"drawn_instances\":"<<st.drawnInstances<<",\"draw_calls\":"<<st.drawCalls<<",\"changed_pixels\":"<<changed<<",\"lazy_fill_frames\":"<<lazyFrames<<",\"worst_build_ms_per_frame\":"<<worstBuildMs<<",\"resident_cells\":"<<st.cells<<",\"gpu_bytes\":"<<st.gpuBytes<<"}";first=false;}
 json<<"],";
 // ---- crouched-player proxy (1.1 m box) in the densest meadow, seen from a crouched eye (1.1 m) 12 m away ----
 {r.setSize(512,512);Proxy p;p.on=true;p.base=meadow;
  // Crouched eye (1.1 m) 9 m away, first of 16 headings whose terrain does not hide the proxy base (pure grass occlusion test).
  V3 eye{};bool clear=false;for(int k=0;k<16&&!clear;++k){const float ang=k*.3926991f,ex=meadow[0]+9*std::cos(ang),ez=meadow[2]+9*std::sin(ang);eye={ex,groundAt(ex,ez)+1.1f,ez};clear=true;
   for(int q=1;q<20;++q){const float t=q/20.f,x=eye[0]+(meadow[0]-eye[0])*t,z=eye[2]+(meadow[2]-eye[2])*t,lineY=eye[1]+(meadow[1]+.02f-eye[1])*t;if(groundAt(x,z)>lineY-.05f){clear=false;break;}}}
  if(!clear)fail("no clear crouch heading");
  const auto cam=makeCamera("crouch_proxy",eye,{meadow[0],meadow[1]+.55f,meadow[2]});
  r.grass->prewarm(cam.eye,on);
  const auto a=r.render(cam,cam.viewProjection,1,off,{},p),b=r.render(cam,cam.viewProjection,1,on,{},p),c=r.render(cam,cam.viewProjection,1,on,{meadow},p);
  const size_t na=magenta(a),nb=magenta(b),nc=magenta(c),ua=cyan(a),ub=cyan(b),uc=cyan(c);const double hidNo=na?1-double(nb)/na:0,hidClear=na?1-double(nc)/na:0,upNo=ua?1-double(ub)/ua:0,upClear=ua?1-double(uc)/ua:0;
  writePng(reports/"crouch_proxy_off_on.png",sideBySide(a,b,512,512),1024,512);writePng(reports/"crouch_proxy_clearance.png",rgb(c),512,512);
  std::cout<<"crouch proxy band 0-0.45 m px: off "<<na<<", on "<<nb<<" (hidden "<<fmt(hidNo*100)<<"%), on+clearance "<<nc<<" (hidden "<<fmt(hidClear*100)<<"%); band 0.45-1.1 m px: off "<<ua<<", on "<<ub<<", on+clearance "<<uc<<"\n";
  if(!na||!ua)fail("crouch proxy not visible");if(upNo>.002||upClear>.002)fail("grass covers the crouched player above the 0.45 m cap");if(hidClear>hidNo+1e-9)fail("clearance made the proxy less visible");
  json<<"\"crouch_proxy\":{\"height_m\":1.1,\"visible_off\":"<<na<<",\"visible_on\":"<<nb<<",\"visible_on_clearance\":"<<nc<<",\"upper_band_off\":"<<ua<<",\"upper_band_on\":"<<ub<<",\"upper_band_on_clearance\":"<<uc<<",\"upper_hidden_fraction\":"<<upNo<<",\"hidden_fraction_no_clearance\":"<<hidNo<<",\"hidden_fraction_clearance\":"<<hidClear<<"},";}
 json<<"\"failures\":"<<failures<<"}\n";{std::ofstream o(reports/"mod_grass.json");o<<json.str();}
 if(failures){std::cerr<<"FAIL mod grass tests: "<<failures<<"\n";return 2;}
 std::cout<<"DONE mod grass tests\n";return 0;
}catch(const std::exception& e){std::cerr<<"FAIL mod grass tests: "<<e.what()<<"\n";return 1;}}
