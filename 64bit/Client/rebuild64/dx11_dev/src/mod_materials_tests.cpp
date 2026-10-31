// Hidden fixture for the last rejected actor/equipment materials (mod_materials.*) and the BMP loader (bmp_texture.*).
//  --bmp    : every *.bmp under the data root decoded by bmp::decode and by the original D3DX loader
//             (d3dx9_32 D3DXCreateTextureFromFileInMemoryEx -> A8R8G8B8, no scaling/filter) and compared byte for byte;
//             header types counted; synthetic encodings (4-bit, 16-bit, top-down, core header) and malformed input.
//             -> reports/mod_materials/bmp_scan.json, bmp_nrand.png, bmp_fresnel_water_linear.png
//  --probe  : D3D9 only. Original hairshader / lavashadersoft through legacy D3DX31: assembly dump, and a measured ps_1_1
//             probe of the hair pixel shader (known texels + DiffMaterial, blending/fog off, raw RGBA read back) fitted
//             against "literals as written" vs "ps_1_1 literals clamped to 1".
//             -> out_mod_materials/asm/<effect>.asm, out_mod_materials/probe/hair_ps11_probe.json
//  (default): hum_f_hair01 (3 views) and waw_signature_dwarf_01 lava subset (3 times). D3D9 = original source via legacy
//             D3DX; DX11 = previous actor pack (out_actor/skin_effects, read-only), exact pack, modern game pack.
//             -> reports/mod_materials/*.png + mod_materials_render.json
// Offscreen DX11 target; the D3D9 device owns a never-shown popup window. No game launch.
#include "mod_materials.hpp"
#include "bmp_texture.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "bitmap.hpp"
#include "static_mesh.hpp"
#include "material_resolution.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <optional>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
using modmaterials::Mat;
namespace {
constexpr UINT width=512;
const std::filesystem::path dev=df64path::port()/L"dx11_dev",root=df64path::data(),port=df64path::port();
const std::filesystem::path reports=dev/L"reports/mod_materials",outDir=dev/L"out_mod_materials";
void checked(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod materials fixture: ")+what);}
void require(bool ok,const std::string& what){if(!ok)throw std::runtime_error("mod materials check failed: "+what);}
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
std::string json(const std::string& s){std::string o="\"";for(const char c:s){if(c=='"'||c=='\\'){o+='\\';o+=c;}else if(static_cast<unsigned char>(c)<32)o+=' ';else o+=c;}return o+"\"";}
std::string lower(std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;}
void writePng(const std::filesystem::path& path,uint32_t w,uint32_t h,const std::vector<uint8_t>& rgb){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xedb88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::vector<uint8_t>& bytes){uint32_t c=0xffffffffu;for(const auto b:bytes)c=table[(c^b)&255]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::vector<uint8_t>& v,uint32_t x){for(int s=24;s>=0;s-=8)v.push_back(static_cast<uint8_t>(x>>s));};
 std::vector<uint8_t> raw;raw.reserve(size_t(h)*(w*3+1));for(size_t y=0;y<h;++y){raw.push_back(0);raw.insert(raw.end(),rgb.begin()+y*w*3,rgb.begin()+(y+1)*w*3);}
 std::vector<uint8_t> z{0x78,0x01};for(size_t pos=0;pos<raw.size();){const size_t n=std::min<size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();z.push_back(last?1:0);z.push_back(n&255);z.push_back((n>>8)&255);z.push_back(~n&255);z.push_back((~n>>8)&255);z.insert(z.end(),raw.begin()+pos,raw.begin()+pos+n);pos+=n;}
 uint32_t a=1,b=0;for(const auto x:raw){a=(a+x)%65521;b=(b+a)%65521;}be(z,(b<<16)|a);
 std::vector<uint8_t> file{0x89,'P','N','G',0x0d,0x0a,0x1a,0x0a};
 const auto chunk=[&](const char* type,const std::vector<uint8_t>& data){be(file,static_cast<uint32_t>(data.size()));std::vector<uint8_t> body(type,type+4);body.insert(body.end(),data.begin(),data.end());file.insert(file.end(),body.begin(),body.end());be(file,crc(body));};
 std::vector<uint8_t> header;be(header,w);be(header,h);header.insert(header.end(),{8,2,0,0,0});chunk("IHDR",header);chunk("IDAT",z);chunk("IEND",{});
 std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(file.data()),static_cast<std::streamsize>(file.size()));if(!out)throw std::runtime_error("mod materials png");}
void writeStrip(const std::filesystem::path& path,const std::vector<const Bytes*>& frames){const uint32_t w=width*static_cast<uint32_t>(frames.size());std::vector<uint8_t> rgb(size_t(w)*width*3);
 for(size_t f=0;f<frames.size();++f)for(size_t y=0;y<width;++y)for(size_t x=0;x<width;++x){const auto* s=&(*frames[f])[(y*width+x)*4];auto* d=&rgb[(y*w+f*width+x)*3];d[0]=s[2];d[1]=s[1];d[2]=s[0];}writePng(path,w,width,rgb);}
struct Metrics {size_t painted9=0,painted11=0,coverageXor=0,aboveOne=0;unsigned maximum=0;double mean=0;};
Metrics compare(const Bytes& e,const Bytes& a,uint32_t clear){Metrics m;uint64_t total=0;const uint8_t c[4]={uint8_t(clear),uint8_t(clear>>8),uint8_t(clear>>16),uint8_t(clear>>24)};
 for(size_t p=0;p<size_t(width)*width;++p){const bool p9=std::memcmp(&e[p*4],c,3)!=0,p11=std::memcmp(&a[p*4],c,3)!=0;m.painted9+=p9;m.painted11+=p11;m.coverageXor+=p9!=p11;
  for(size_t k=0;k<3;++k){const unsigned d=static_cast<unsigned>(std::abs(int(e[p*4+k])-int(a[p*4+k])));total+=d;m.aboveOne+=d>1;m.maximum=std::max(m.maximum,d);}}
 m.mean=double(total)/(double(width)*width*3);return m;}
std::string metricsJson(const Metrics& m){std::ostringstream s;s<<"{\"mean\":"<<m.mean<<",\"max\":"<<m.maximum<<",\"channels_above1\":"<<m.aboveOne<<",\"coverage_xor\":"<<m.coverageXor<<",\"painted_d3d9\":"<<m.painted9<<",\"painted_dx11\":"<<m.painted11<<"}";return s.str();}
const uint32_t clearColor=0xff4a5a6e;
// ---------------- original D3DX runtime (x64 system d3dx9_32.dll), resolved by name: no d3dx9.lib ----------------
struct D3DXRuntime {
 HMODULE module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
 using CreateFn=HRESULT(WINAPI*)(IDirect3DDevice9*,const void*,UINT,UINT,UINT,UINT,DWORD,D3DFORMAT,D3DPOOL,DWORD,DWORD,D3DCOLOR,D3DXIMAGE_INFO*,PALETTEENTRY*,IDirect3DTexture9**);
 CreateFn create=nullptr;
 D3DXRuntime(){if(!module)throw std::runtime_error("x64 d3dx9_32.dll unavailable");auto a=GetProcAddress(module,"D3DXCreateTextureFromFileInMemoryEx");if(!a)throw std::runtime_error("D3DXCreateTextureFromFileInMemoryEx missing");std::memcpy(&create,&a,sizeof create);}
 ~D3DXRuntime(){if(module)FreeLibrary(module);}
};
// ---------------- D3D9 reference (original source, legacy D3DX) ----------------
struct D3D9 {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,staging;render::ShaderSources sources;
 std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
 D3D9():sources(loadOriginalShaderSources()){
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden mod materials reference",WS_POPUP,0,0,width,width,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("reference API");D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=width;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"reference device");
  checked(device->CreateRenderTarget(width,width,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"reference target");checked(device->CreateDepthStencilSurface(width,width,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"reference depth");
  checked(device->CreateOffscreenPlainSurface(width,width,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"reference staging");checked(device->SetRenderTarget(0,target.Get()),"bind");checked(device->SetDepthStencilSurface(depth.Get()),"depth bind");}
 ~D3D9(){effects.clear();staging.Reset();depth.Reset();target.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 LegacyEffect& effect(const std::string& file){auto& e=effects[file];if(!e){e=std::make_unique<LegacyEffect>(device.Get(),sources,file,LegacyCompiler::ExperimentalD3DX31);e->technique(0);}return *e;}
 Bytes readback(){auto* d=device.Get();checked(d->GetRenderTargetData(target.Get(),staging.Get()),"readback");D3DLOCKED_RECT lock{};checked(staging->LockRect(&lock,nullptr,D3DLOCK_READONLY),"map");
  Bytes out(size_t(width)*width*4);for(size_t y=0;y<width;++y)std::memcpy(out.data()+y*width*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,width*4);checked(staging->UnlockRect(),"unmap");return out;}
};
std::string disassemble(IDirect3DDevice9* d){std::string text;ComPtr<IDirect3DVertexShader9> vs;ComPtr<IDirect3DPixelShader9> ps;checked(d->GetVertexShader(&vs),"bound vs");checked(d->GetPixelShader(&ps),"bound ps");
 for(int stage=0;stage<2;++stage){UINT bytes=0;if(stage?!ps:!vs)continue;if(stage)checked(ps->GetFunction(nullptr,&bytes),"ps size");else checked(vs->GetFunction(nullptr,&bytes),"vs size");std::vector<uint8_t> code(bytes);if(stage)checked(ps->GetFunction(code.data(),&bytes),"ps fn");else checked(vs->GetFunction(code.data(),&bytes),"vs fn");
  dx11::ComPtr<ID3DBlob> asmText;if(SUCCEEDED(D3DDisassemble(code.data(),code.size(),0,nullptr,&asmText)))text.append(static_cast<const char*>(asmText->GetBufferPointer()),asmText->GetBufferSize()-1);else text+="<disassembly failed>\n";}
 return text;}
// ---------------- BMP ----------------
Bytes syntheticBmp(uint32_t w,int32_t h,uint16_t bpp,uint32_t compression,const std::vector<uint8_t>& palette,const std::vector<uint8_t>& pixels,uint32_t headerSize=40){
 Bytes b;const auto put16=[&](uint32_t v){b.push_back(uint8_t(v));b.push_back(uint8_t(v>>8));};const auto put32=[&](uint32_t v){for(int s=0;s<32;s+=8)b.push_back(uint8_t(v>>s));};
 const uint32_t offset=14+headerSize+static_cast<uint32_t>(palette.size()),size=offset+static_cast<uint32_t>(pixels.size());
 b.push_back('B');b.push_back('M');put32(size);put32(0);put32(offset);put32(headerSize);
 if(headerSize==12){put16(w);put16(uint32_t(h));put16(1);put16(bpp);}
 else{put32(w);put32(uint32_t(h));put16(1);put16(bpp);put32(compression);put32(static_cast<uint32_t>(pixels.size()));put32(2835);put32(2835);put32(bpp<=8?static_cast<uint32_t>(palette.size()/4):0);put32(0);}
 b.insert(b.end(),palette.begin(),palette.end());b.insert(b.end(),pixels.begin(),pixels.end());return b;}
int bmpScan(){
 std::filesystem::create_directories(reports);D3D9 ref;D3DXRuntime d3dx;auto* d=ref.device.Get();
 struct Group {size_t files=0,decoded=0,exact=0,legacyEqual=0;std::map<uint32_t,size_t> sourceFormats;std::vector<std::string> examples,failures;};
 std::map<std::string,Group> groups;size_t total=0,exact=0;
 // D3DX reference decode: A8R8G8B8, native size, 1 level, no filtering; returns BGRA rows top-down.
 const auto reference=[&](const Bytes& bytes,D3DXIMAGE_INFO& info,Bytes& out)->bool{ComPtr<IDirect3DTexture9> t;
  if(FAILED(d3dx.create(d,bytes.data(),static_cast<UINT>(bytes.size()),static_cast<UINT>(-2),static_cast<UINT>(-2),1,0,D3DFMT_A8R8G8B8,D3DPOOL_SCRATCH,1,1,0,&info,nullptr,&t)))return false;
  D3DSURFACE_DESC desc{};checked(t->GetLevelDesc(0,&desc),"level desc");D3DLOCKED_RECT lock{};checked(t->LockRect(0,&lock,nullptr,D3DLOCK_READONLY),"lock");out.resize(size_t(desc.Width)*desc.Height*4);
  for(UINT y=0;y<desc.Height;++y)std::memcpy(out.data()+size_t(y)*desc.Width*4,static_cast<const char*>(lock.pBits)+y*lock.Pitch,desc.Width*4);t->UnlockRect(0);return true;};
 for(const auto& entry:std::filesystem::recursive_directory_iterator(root)){
  if(!entry.is_regular_file()||lower(entry.path().extension().string())!=".bmp")continue;++total;const auto bytes=readAsset(entry.path());const auto rel=std::filesystem::relative(entry.path(),root).string();
  std::string key;try{key=bmp::inspect(bytes).encoding();}catch(const std::exception& e){key=std::string("rejected: ")+e.what();}
  auto& g=groups[key];++g.files;if(g.examples.size()<4)g.examples.push_back(rel);
  render::TextureData ours;try{ours=bmp::decode(bytes);++g.decoded;}catch(const std::exception& e){if(g.failures.size()<4)g.failures.push_back(rel+": "+e.what());continue;}
  D3DXIMAGE_INFO info{};Bytes expected;if(!reference(bytes,info,expected)){if(g.failures.size()<4)g.failures.push_back(rel+": D3DX refused");continue;}
  ++g.sourceFormats[info.Format];
  if(info.Width==ours.width&&info.Height==ours.height&&expected==ours.surfaces[0].bytes){++g.exact;++exact;}
  else if(g.failures.size()<4){size_t at=0;while(at<expected.size()&&at<ours.surfaces[0].bytes.size()&&expected[at]==ours.surfaces[0].bytes[at])++at;g.failures.push_back(rel+": differs from D3DX at byte "+std::to_string(at));}
  if(bmp::inspect(bytes).bitCount==24){const auto legacy=readBmp24(bytes);g.legacyEqual+=legacy.surfaces[0].data==bmp::decodeLegacy(bytes).surfaces[0].data;}}
 // Synthetic encodings not present in the data, against the same D3DX reference.
 std::ostringstream synth;synth<<"[";bool firstSynth=true;
 const auto synthetic=[&](const std::string& name,const Bytes& bytes){render::TextureData ours;std::string error;try{ours=bmp::decode(bytes);}catch(const std::exception& e){error=e.what();}
  D3DXIMAGE_INFO info{};Bytes expected;const bool refOk=reference(bytes,info,expected);const bool same=error.empty()&&refOk&&expected==ours.surfaces[0].bytes;
  synth<<(firstSynth?"":",")<<"{\"case\":"<<json(name)<<",\"ours\":"<<json(error.empty()?"decoded":error)<<",\"d3dx\":"<<(refOk?"\"decoded\"":"\"refused\"")<<",\"identical\":"<<(same?"true":"false")<<"}";firstSynth=false;
  std::cout<<"synthetic "<<name<<": "<<(error.empty()?"decoded":error)<<" / d3dx "<<(refOk?"ok":"refused")<<(same?" identical":"")<<"\n";return same;};
 std::vector<uint8_t> pal4;for(int i=0;i<16;++i){pal4.insert(pal4.end(),{uint8_t(i*16),uint8_t(255-i*16),uint8_t(i*7),0});}
 require(synthetic("4-bit palettized 3x2",syntheticBmp(3,2,4,0,pal4,{0x01,0x20,0,0,0xfe,0xd0,0,0})),"4-bit");
 require(synthetic("24-bit top-down 2x2",syntheticBmp(2,-2,24,0,{},{1,2,3,4,5,6,0,0,7,8,9,10,11,12,0,0})),"top-down");
 require(synthetic("16-bit 5:5:5 2x2",syntheticBmp(2,2,16,0,{},{0x1f,0x00,0xe0,0x03,0x00,0x7c,0xff,0x7f})),"16-bit");
 require(synthetic("1-bit core header 2x1",syntheticBmp(2,1,1,0,{10,20,30,40,50,60},{0x40,0,0,0},12)),"core header");
 synthetic("RLE8 (rejected by design)",syntheticBmp(2,1,8,1,{0,0,0,0,255,255,255,0},{2,1,0,1}));
 // Every truncated prefix of a real file is rejected, never read out of bounds.
 {const auto real=readAsset(root/L"texture/fresnel_water_linear.bmp");size_t rejected=0;for(size_t n=0;n<real.size();n+=7){Bytes prefix(real.begin(),real.begin()+n);try{bmp::decode(prefix);}catch(const std::runtime_error&){++rejected;}}
  require(rejected==(real.size()+6)/7,"truncated prefixes rejected");}
 synth<<"]";
 // Images: nrand.bmp (32-bit noise used by lavashadersoft's Texture1) and the fresnel LUT that broke world streaming.
 {const auto t=bmp::decode(readAsset(root/L"texture/nrand.bmp"));std::vector<uint8_t> rgb(size_t(t.width)*t.height*3);for(size_t p=0;p<size_t(t.width)*t.height;++p){rgb[p*3]=t.surfaces[0].bytes[p*4+2];rgb[p*3+1]=t.surfaces[0].bytes[p*4+1];rgb[p*3+2]=t.surfaces[0].bytes[p*4];}writePng(reports/L"bmp_nrand.png",t.width,t.height,rgb);
  const auto m=bmp::decode(readAsset(root/L"texture/nrand.bmp"),{true});require(m.mips==9&&m.surfaces.back().width==1,"nrand mip chain");}
 {std::vector<uint8_t> rgb;uint32_t rows=0;for(const char* n:{"fresnel_water_linear","fresnel_water_linear2","fresnel_water_linear3","fresnel_water_linear4"}){const auto t=bmp::decode(readAsset(root/(std::string("texture/")+n+".bmp")));
   for(int r=0;r<24;++r,++rows)for(uint32_t x=0;x<t.width;++x){const auto* s=&t.surfaces[0].bytes[x*4];rgb.insert(rgb.end(),{s[2],s[1],s[0]});}}writePng(reports/L"bmp_fresnel_water_linear.png",256,rows,rgb);}
 std::ofstream report(reports/L"bmp_scan.json");report<<"{\"root\":"<<json(root.string())<<",\"files\":"<<total<<",\"identical_to_d3dx\":"<<exact<<",\"encodings\":[";bool first=true;
 for(const auto& [k,g]:groups){report<<(first?"":",")<<"{\"encoding\":"<<json(k)<<",\"files\":"<<g.files<<",\"decoded\":"<<g.decoded<<",\"identical_to_d3dx_a8r8g8b8\":"<<g.exact<<",\"readBmp24_identical\":"<<g.legacyEqual<<",\"d3dx_source_formats\":{";
  bool f2=true;for(const auto& [fmt,n]:g.sourceFormats){report<<(f2?"":",")<<"\""<<fmt<<"\":"<<n;f2=false;}report<<"},\"examples\":[";f2=true;for(const auto& e:g.examples){report<<(f2?"":",")<<json(e);f2=false;}
  report<<"],\"failures\":[";f2=true;for(const auto& e:g.failures){report<<(f2?"":",")<<json(e);f2=false;}report<<"]}";first=false;
  std::cout<<g.files<<" x "<<k<<": decoded "<<g.decoded<<", identical to D3DX "<<g.exact<<"\n";}
 report<<"],\"synthetic\":"<<synth.str()<<"}\n";
 std::cout<<"BMP files "<<total<<", identical to D3DX "<<exact<<"\n";return exact==total?0:1;}
// ---------------- ps_1_1 probe + assembly ----------------
int probe(){
 std::filesystem::create_directories(outDir/L"asm");std::filesystem::create_directories(outDir/L"probe");D3D9 ref;auto* d=ref.device.Get();
 render::TextureData t;t.width=256;t.height=4;t.mips=1;render::Surface s;s.width=256;s.height=4;s.rowBytes=1024;s.rows=4;s.bytes.resize(4096);
 for(uint32_t y=0;y<4;++y)for(uint32_t x=0;x<256;++x){auto* p=&s.bytes[(y*256+x)*4];p[2]=uint8_t(x*7+y*61);p[1]=uint8_t(x*13+y*29+40);p[0]=uint8_t(255-x+y*17);p[3]=uint8_t(x);}t.surfaces.push_back(s);
 const auto texture=uploadTexture(d,t);const std::array<float,4> diffuse{.6f,.35f,.85f,1};
 for(const char* effect:{"hairshader","lavashadersoft"}){auto& e=ref.effect(std::string(effect)+".teq");e.texture("REPTextureDirect",texture.base());if(e.declares("REPTexture1"))e.texture("REPTexture1",texture.base());
  UINT passes=0;checked(e.get()->Begin(&passes,0),"begin");checked(e.get()->BeginPass(0),"pass");std::ofstream(outDir/L"asm"/(std::string(effect)+".asm"))<<disassemble(d);checked(e.get()->EndPass(),"end pass");checked(e.get()->End(),"end");}
 auto& e=ref.effect("hairshader.teq");e.vector("REPMaterialDiffuse",diffuse);e.texture("REPTextureDirect",texture.base());
 checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0,1,0),"clear");checked(d->BeginScene(),"scene");UINT passes=0;checked(e.get()->Begin(&passes,0),"begin");checked(e.get()->BeginPass(0),"pass");
 // The original pixel shader stays bound; only the vertex stage, blending, write mask, fog, depth and filtering are neutralised.
 checked(d->SetVertexShader(nullptr),"vs off");checked(d->SetFVF(D3DFVF_XYZRHW|D3DFVF_TEX1),"fvf");
 for(const auto& [state,value]:std::vector<std::pair<D3DRENDERSTATETYPE,DWORD>>{{D3DRS_ALPHABLENDENABLE,FALSE},{D3DRS_COLORWRITEENABLE,15},{D3DRS_FOGENABLE,FALSE},{D3DRS_ZENABLE,FALSE},{D3DRS_CULLMODE,D3DCULL_NONE},{D3DRS_ALPHATESTENABLE,FALSE}})checked(d->SetRenderState(state,value),"state");
 checked(d->SetSamplerState(0,D3DSAMP_MINFILTER,D3DTEXF_POINT),"min");checked(d->SetSamplerState(0,D3DSAMP_MAGFILTER,D3DTEXF_POINT),"mag");checked(d->SetSamplerState(0,D3DSAMP_MIPFILTER,D3DTEXF_NONE),"mip");
 struct V {float x,y,z,w,u,v;};const V quad[4]{{-.5f,-.5f,0,1,0,0},{255.5f,-.5f,0,1,1,0},{-.5f,3.5f,0,1,0,1},{255.5f,3.5f,0,1,1,1}};
 checked(d->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,quad,sizeof(V)),"draw");checked(e.get()->EndPass(),"end pass");checked(e.get()->End(),"end");checked(d->EndScene(),"end scene");
 const auto out=ref.readback();
 // Candidates (float math, round to 8 bit): A = literals as written, B = ps_1_1 literals clamped to 1.
 struct Fit {unsigned rgb=0,alpha=0;};Fit as,clamped;
 const auto q=[](float v){return int(std::lround(std::clamp(v,0.f,1.f)*255.f));};
 for(uint32_t y=0;y<4;++y)for(uint32_t x=0;x<256;++x){const auto* tex=&s.bytes[(y*256+x)*4];const auto* got=&out[(size_t(y)*width+x)*4];const float a=tex[3]/255.f;
  for(int c=0;c<2;++c){const float alpha=c?a:std::min(1.f,a*1.25f),lerp=c?std::clamp(a-.8f,0.f,1.f):std::clamp(std::clamp(a-.8f,0.f,1.f)*5,0.f,1.f);auto& fit=c?clamped:as;
   for(int k=0;k<3;++k){const float tx=tex[k]/255.f,dm=diffuse[2-k];const float v=tx*dm*(1-lerp)+tx*lerp;fit.rgb=std::max(fit.rgb,unsigned(std::abs(q(v)-int(got[k]))));}
   fit.alpha=std::max(fit.alpha,unsigned(std::abs(q(alpha)-int(got[3]))));}}
 const bool verdict=clamped.rgb<=2&&clamped.alpha<=1&&(as.rgb>8||as.alpha>8);
 std::ofstream report(outDir/L"probe/hair_ps11_probe.json");
 report<<"{\"effect\":\"hairshader.teq\",\"compiler\":\"legacy D3DX31 (LegacyEffect ExperimentalD3DX31)\",\"adapter_device\":\"D3D9 HAL\",\"texels\":1024,\"diffuse\":["<<diffuse[0]<<","<<diffuse[1]<<","<<diffuse[2]<<","<<diffuse[3]<<"],"
  <<"\"as_written\":{\"max_rgb\":"<<as.rgb<<",\"max_alpha\":"<<as.alpha<<"},\"clamped_to_1\":{\"max_rgb\":"<<clamped.rgb<<",\"max_alpha\":"<<clamped.alpha<<"},"
  <<"\"samples\":[";for(uint32_t x:{0u,128u,204u,216u,230u,242u,255u}){const auto* g=&out[size_t(x)*4];report<<(x?",":"")<<"{\"tex_alpha\":"<<x<<",\"out_bgra\":["<<int(g[0])<<","<<int(g[1])<<","<<int(g[2])<<","<<int(g[3])<<"]}";}
 report<<"],\"verdict\":"<<json(verdict?"ps11_literals_clamped_to_1":"not_established")<<"}\n";
 std::cout<<"hair ps_1_1 probe: as written max rgb "<<as.rgb<<" alpha "<<as.alpha<<"; clamped max rgb "<<clamped.rgb<<" alpha "<<clamped.alpha<<" -> "<<(verdict?"clamped":"not established")<<"\n";
 return verdict?0:1;}
// ---------------- fixtures ----------------
struct Item {render::MeshData mesh;MeshSubsetRange range;modmaterials::DrawInputs inputs;std::string effect;render::TextureData tex0;std::optional<render::TextureData> tex1;std::array<float,3> frameMin{},frameMax{};};
float number(const Bytes& b,size_t at){float v;std::memcpy(&v,b.data()+at,4);return v;}
Item loadItem(const ResourceCatalog& catalog,const std::string& meshFile,uint32_t attribute,const std::string& effect,const std::string& texture0,const std::string& texture1){
 const auto mesh=readStaticMesh(readAsset(root/L"mesh"/meshFile));Item it;it.mesh=prepareMesh(mesh);it.effect=effect;bool found=false;
 for(size_t m=0;m<mesh.materials.size();++m){const auto r=meshSubsetRange(mesh,m);if(r.attribute!=attribute)continue;it.range=r;found=true;for(size_t k=0;k<4;++k)it.inputs.diffuse[k]=number(mesh.materials[m].properties,20+k*4);}
 require(found,"subset "+std::to_string(attribute)+" of "+meshFile);
 it.inputs.boxMin={1e30f,1e30f,1e30f};it.inputs.boxMax={-1e30f,-1e30f,-1e30f};for(const auto& p:mesh.positions)for(size_t i=0;i<3;++i){it.inputs.boxMin[i]=std::min(it.inputs.boxMin[i],p[i]);it.inputs.boxMax[i]=std::max(it.inputs.boxMax[i],p[i]);}
 it.frameMin={1e30f,1e30f,1e30f};it.frameMax={-1e30f,-1e30f,-1e30f};for(uint32_t v=it.range.firstVertex;v<it.range.firstVertex+it.range.vertexCount;++v)for(size_t i=0;i<3;++i){it.frameMin[i]=std::min(it.frameMin[i],mesh.positions[v][i]);it.frameMax[i]=std::max(it.frameMax[i],mesh.positions[v][i]);}
 it.tex0=modmaterials::loadTextureFile(modmaterials::resolveTexture(catalog,root,texture0));if(!texture1.empty())it.tex1=modmaterials::loadTextureFile(root/L"texture"/texture1);
 std::cout<<meshFile<<": "<<mesh.positions.size()<<" vertices, animated "<<mesh.animated<<", box ["<<it.inputs.boxMin[0]<<","<<it.inputs.boxMin[1]<<","<<it.inputs.boxMin[2]<<"]..["<<it.inputs.boxMax[0]<<","<<it.inputs.boxMax[1]<<","<<it.inputs.boxMax[2]<<"]\n";
 return it;}
Mat yawPitch(float yaw,float pitch){const float cy=std::cos(yaw),sy=std::sin(yaw),cp=std::cos(pitch),sp=std::sin(pitch);
 // R = Ry(yaw) * Rx(pitch), row vectors
 return {cy,0,-sy,0, sy*sp,cp,cy*sp,0, sy*cp,-sp,cy*cp,0, 0,0,0,1};}
std::array<float,3> transform(const Mat& m,const std::array<float,3>& p){return {p[0]*m[0]+p[1]*m[4]+p[2]*m[8]+m[12],p[0]*m[1]+p[1]*m[5]+p[2]*m[9]+m[13],p[0]*m[2]+p[1]*m[6]+p[2]*m[10]+m[14]};}
modmaterials::Frame frameFor(const Item& it,const Mat& world,float time){
 const auto c=transform(world,{(it.frameMin[0]+it.frameMax[0])*.5f,(it.frameMin[1]+it.frameMax[1])*.5f,(it.frameMin[2]+it.frameMax[2])*.5f});
 float r=0;for(size_t i=0;i<3;++i)r+=(it.frameMax[i]-it.frameMin[i])*(it.frameMax[i]-it.frameMin[i]);r=.5f*std::sqrt(r);
 const float fov=.7f,dist=r/std::sin(fov*.5f)*1.02f;auto f=modmaterials::perspective({c[0],c[1]+dist*.12f,c[2]-dist},c,fov,dist*.05f,dist*4);f.time=time;f.delta=1/60.f;
 auto& l=f.lighting;l.present|=render::env_present::planets|render::env_present::wind;l.planetCount=1;const float n=std::sqrt(.36f*.36f+.8f*.8f+.48f*.48f);
 l.planetaryLightDir[0]={-.36f/n,-.8f/n,.48f/n};l.planetaryColor={1,.94f,.84f,1};l.ambient={.34f,.36f,.42f,1};l.windParams={.26f,.4f,.2f,.29f};l.windDirection={-.7071068f,0,-.7071068f};return f;}
Bytes renderD3D9(D3D9& ref,const Item& it,const Mat& world,const modmaterials::Frame& f){
 auto* d=ref.device.Get();D3DVIEWPORT9 viewport{0,0,width,width,0,1};checked(d->SetViewport(&viewport),"viewport");checked(d->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"srgb");
 for(DWORD s=0;s<8;++s){checked(d->SetSamplerState(s,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d->SetSamplerState(s,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d->SetSamplerState(s,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");}
 checked(d->SetRenderState(D3DRS_FOGCOLOR,f.lighting.packedFogColor),"fog color");checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clearColor,1,0),"clear");checked(d->BeginScene(),"begin");
 auto& e=ref.effect(it.effect);const auto mesh=uploadMesh(d,it.mesh);const auto t0=uploadTexture(d,it.tex0);GpuTexture t1;if(it.tex1)t1=uploadTexture(d,*it.tex1);
 e.matrix("REPWorldMatrix",world);e.matrix("REPViewProjectionMatrix",f.viewProjection);e.environmentLighting(f.lighting);e.texture("REPTextureDirect",t0.base());if(it.tex1&&e.declares("REPTexture1"))e.texture("REPTexture1",t1.base());
 if(e.declares("REEnvPlanetaryLightDir1"))e.vector3("REEnvPlanetaryLightDir1",render::planetaryLightDir1(f.lighting));if(e.declares("REPTimeParams"))e.vector("REPTimeParams",f.timeParams());
 if(e.declares("REPMaterialDiffuse"))e.vector("REPMaterialDiffuse",it.inputs.diffuse);if(e.declares("REBBoundingBoxMin"))e.vector3("REBBoundingBoxMin",it.inputs.boxMin);if(e.declares("REBBoundingBoxMax"))e.vector3("REBBoundingBoxMax",it.inputs.boxMax);
 if(e.declares("REPLerpPositionDirection"))e.vector3("REPLerpPositionDirection",it.inputs.lerpPosition);if(e.declares("REEnvWindParams"))e.vector("REEnvWindParams",render::windParams(f.lighting));if(e.declares("REEnvWindDirection"))e.vector3("REEnvWindDirection",render::windDirection(f.lighting));
 checked(d->SetVertexDeclaration(mesh.declaration.Get()),"declaration");checked(d->SetStreamSource(0,mesh.vertices.Get(),0,mesh.stride),"vertices");checked(d->SetIndices(mesh.indices.Get()),"indices");
 UINT passes=0;checked(e.get()->Begin(&passes,0),"effect begin");for(UINT p=0;p<passes;++p){checked(e.get()->BeginPass(p),"pass");checked(d->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,it.range.firstVertex,it.range.vertexCount,it.range.firstFace*3,it.range.faceCount),"draw");checked(e.get()->EndPass(),"end pass");}checked(e.get()->End(),"effect end");
 checked(d->EndScene(),"end scene");return ref.readback();}
struct DX11 {
 dx11::Device gpu;dx11::ComPtr<ID3D11DepthStencilView> depth;dx11::ComPtr<ID3D11SamplerState> sampling;
 DX11():gpu(dx11::Driver::Hardware){gpu.resize(width,width);
  D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=width;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&texture),"dx11 depth");checked(gpu.device()->CreateDepthStencilView(texture.Get(),nullptr,&depth),"dx11 depth view");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"dx11 sampler");}
 Bytes render(const std::filesystem::path& pack,const Item& it,const Mat& world,const modmaterials::Frame& f){
  const auto data=render::readEffectData(readAsset(pack/L"effect.dfe"));require(data.techniques.size()==1&&data.techniques[0].passes.size()==1,"single pass "+pack.string());const auto& pass=data.pass(0,0);
  std::vector<dx11::SemanticName> semantics;for(const auto& v:data.uniforms)semantics.push_back({v.first,v.second});
  dx11::OriginalProgram p(gpu,data.programs[pass.vertex].bytecode,data.programs[pass.pixel].bytecode,semantics);dx11::PassState state(gpu,render::resolveEffectState(pass.states,pass.indexed,render::EffectState{}));
  const auto mesh=dx11::uploadOriginalMeshBuffers(gpu,it.mesh);const auto layout=dx11::originalInputLayout(gpu,it.mesh,data.programs[pass.vertex].bytecode);
  const auto t0=dx11::uploadOriginalTexture(gpu,it.tex0);dx11::ComPtr<ID3D11ShaderResourceView> t1;if(it.tex1)t1=dx11::uploadOriginalTexture(gpu,*it.tex1);
  auto* c=gpu.context();gpu.clear(unpack(clearColor));ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,depth.Get());c->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);D3D11_VIEWPORT vp{0,0,float(width),float(width),0,1};c->RSSetViewports(1,&vp);
  auto inputs=it.inputs;inputs.world=world;modmaterials::bindDx11(p,inputs,f,render::legacySampleGrid(f.viewProjection,width,width));
  p.texture("LinearSampler_2",t0.Get());p.sampler("LinearSampler_2",sampling.Get());if(t1){p.texture("NormalSampler",t1.Get());p.sampler("NormalSampler",sampling.Get());}
  state.bind(c,&p,unpack(f.lighting.packedFogColor&0xffffffu));p.bind(c);mesh.draw(c,it.range.firstFace*3,it.range.faceCount*3,layout.Get());return gpu.readbackBgra();}
};
int renderFixtures(){
 std::filesystem::create_directories(reports);ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));D3D9 ref;DX11 gpu;
 const auto old=dev/L"out_actor/skin_effects",packs=modmaterials::packRoot;std::ostringstream report;report<<"{\"adapter\":"<<json(gpu.gpu.adapterName())<<",\"panels\":\"D3D9 original | DX11 previous actor pack (rejected) | DX11 exact pack | DX11 modern game pack\",\"hair\":[";
 auto hair=loadItem(catalog,"hum_f_hair01.sfm",0,"hairshader.teq","a1_hum_f_hair.tga","");hair.inputs.diffuse={.42f,.27f,.15f,1};bool first=true;int status=0;
 for(const auto& [name,yaw,pitch]:std::vector<std::tuple<std::string,float,float>>{{"front",3.14159f,-.15f},{"side",1.5708f,-.1f},{"back",0.f,-.25f}}){
  const auto world=yawPitch(yaw,pitch);hair.inputs.world=world;const auto f=frameFor(hair,world,3.0f);
  const auto d9=renderD3D9(ref,hair,world,f),before=gpu.render(old/L"hairshader",hair,world,f),exact=gpu.render(packs/L"hairshader",hair,world,f),modern=gpu.render(packs/L"hairshader_mod",hair,world,f);
  writeStrip(reports/("hair_hum_f_"+name+".png"),{&d9,&before,&exact,&modern});const auto mb=compare(d9,before,clearColor),me=compare(d9,exact,clearColor),mm=compare(d9,modern,clearColor);
  report<<(first?"":",")<<"{\"view\":"<<json(name)<<",\"previous_vs_d3d9\":"<<metricsJson(mb)<<",\"exact_vs_d3d9\":"<<metricsJson(me)<<",\"modern_vs_d3d9\":"<<metricsJson(mm)<<"}";first=false;
  std::cout<<"hair "<<name<<": previous max "<<mb.maximum<<" xor "<<mb.coverageXor<<" | exact max "<<me.maximum<<" mean "<<me.mean<<" xor "<<me.coverageXor<<" | modern mean "<<mm.mean<<"\n";
  if(me.maximum>2||me.coverageXor>4)status=1;}
 report<<"],\"lava\":[";first=true;
 auto lava=loadItem(catalog,"waw_signature_dwarf_01.sfm",1,"lavashadersoft.teq","lava.tga","nrand.bmp");
 for(const float time:{0.0f,1.7f,5.3f}){const auto world=yawPitch(.6f,-.35f);lava.inputs.world=world;const auto f=frameFor(lava,world,time);
  const auto d9=renderD3D9(ref,lava,world,f),before=gpu.render(old/L"lavashadersoft",lava,world,f),exact=gpu.render(packs/L"lavashadersoft",lava,world,f),modern=gpu.render(packs/L"lavashadersoft_mod",lava,world,f);
  std::ostringstream tag;tag<<"t"<<int(time*10);writeStrip(reports/("lava_signature_dwarf_"+tag.str()+".png"),{&d9,&before,&exact,&modern});const auto mb=compare(d9,before,clearColor),me=compare(d9,exact,clearColor),mm=compare(d9,modern,clearColor);
  report<<(first?"":",")<<"{\"time\":"<<time<<",\"previous_vs_d3d9\":"<<metricsJson(mb)<<",\"exact_vs_d3d9\":"<<metricsJson(me)<<",\"modern_vs_d3d9\":"<<metricsJson(mm)<<"}";first=false;
  std::cout<<"lava t="<<time<<": exact max "<<me.maximum<<" mean "<<me.mean<<" xor "<<me.coverageXor<<" | modern mean "<<mm.mean<<"\n";
  if(me.maximum>2||me.coverageXor>4)status=1;}
 report<<"]}\n";std::ofstream(reports/L"mod_materials_render.json")<<report.str();return status;}
}
int main(int argc,char** argv){
 try{const std::string mode=argc>1?argv[1]:"";
  if(mode=="--bmp")return bmpScan();if(mode=="--probe")return probe();return renderFixtures();}
 catch(const std::exception& e){std::cerr<<"mod materials fixture failed: "<<e.what()<<"\n";return 2;}
}
