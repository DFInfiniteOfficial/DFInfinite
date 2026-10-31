// Paired D3D9 HAL vs DX11 fixtures for the original stencil light volumes:
// (a) projected blood (splatterlight.teq T0, squirt_ball_05.x then _04.x, receiver-depth planes
//     from native/projected_light_tests.cpp) and (b) one sphere outer-light palette group
//     (sphericallight.teq T0, two overlapping lights, palette slot 3 lerp).
// RGB and 8-bit stencil are read back on both APIs after every volume pass and the composite.
// Hidden windows only. Output: dx11_dev/out_stencil/volume/.
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
#include "legacy_effect.hpp"
#include "shadow_geometry.hpp"
#include "asset_io.hpp"
#include <d3dcompiler.h>
#include <d3dx9.h>
#include <algorithm>
#include <cmath>
#include <functional>
#include <iomanip>
#include <fstream>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
constexpr UINT W=64,H=64;constexpr size_t N=size_t(W)*H;
void checked(HRESULT status,const char* why){if(FAILED(status))throw std::runtime_error(why);}
using Mat=std::array<float,16>;
const Mat identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};

// ---------------------------------------------------------------------------------------------
// Code-set states outside the effects, API-neutral. Both API paths execute THIS description.
// Original sources: 014125a0 (projected/blood composite), 013aea30 (sphere outer composite);
// dispatchers 01413220 / 013af710. Render states the originals do not set are inherited: the
// D3DX Begin(0)/End pair restores the pre-effect state, which in this fixture is the fresh D3D9
// default set (EffectState{}); the D3D9 path asserts that before every composite.
struct CodeSetComposite {
 const char* source;
 render::EffectState state;           // COLORWRITE, CULL, ZENABLE, STENCILENABLE, FOGENABLE, ALPHABLEND, SRC/DEST, STENCILREF/FUNC/PASS
 bool alphaArg2Diffuse=true;           // stage0 ALPHAARG2: D3DTA_DIFFUSE (013aea30) or D3DTA_CURRENT (014125a0); equal at stage 0
 // Stage 0 (both originals): VS=PS=NULL, texture0=NULL, COLORARG1=TEXTURE, COLORARG2=CURRENT,
 // ALPHAARG1=TEXTURE, ALPHAOP=MODULATE, COLOROP inherited (D3D9 default MODULATE). The value a
 // NULL texture contributes is not documented; nullTexture is the value the D3D9 HAL measurement
 // must confirm (original sequence == explicit diffuse-select sequence), not an assumption.
 std::array<float,4> nullTexture{1,1,1,1};
 // Geometry: XYZRHW|DIFFUSE (FVF 0x44, stride 20) two-triangle strip over the viewport.
};
CodeSetComposite bloodComposite(){CodeSetComposite c{"014125a0"};auto& s=c.state;
 s.colorWriteMask=7;s.cull=render::EffectCull::CounterClockwise;s.depth=false;s.stencil=true;s.fog=false;s.blend=true;
 s.sourceBlend=render::EffectBlend::SourceAlpha;s.destinationBlend=render::EffectBlend::InverseSourceAlpha;
 s.stencilReference=1;s.stencilFaces.compare=render::EffectCompare::LessEqual;s.stencilFaces.pass=render::EffectStencilOp::Zero;c.alphaArg2Diffuse=false;return c;}
CodeSetComposite sphereComposite(){CodeSetComposite c{"013aea30"};auto& s=c.state;
 s.colorWriteMask=15;s.cull=render::EffectCull::CounterClockwise;s.depth=false;s.stencil=true;s.fog=false;s.blend=true;
 s.sourceBlend=render::EffectBlend::SourceColor;s.destinationBlend=render::EffectBlend::InverseSourceColor;
 s.stencilReference=1;s.stencilFaces.compare=render::EffectCompare::LessEqual;s.stencilFaces.pass=render::EffectStencilOp::Zero;c.alphaArg2Diffuse=true;return c;}
// Per-group stencil-only clear (0) before the volumes: port behaviour (projected_light_d3d9.cpp,
// spherical_light_d3d9.cpp); not located in the original dispatchers (see report).
constexpr uint8_t groupStencilClear=0;
// Volume passes run on inherited one-sided stencil (port sets TWOSIDEDSTENCILMODE=FALSE; T0 never sets it).
render::EffectState volumeInherited(){render::EffectState s;s.twoSidedStencil=false;return s;}
// Packed diffuse: original ROUND(c*255+.5) per channel (x87 FISTP, round-to-nearest; D3D9
// default 24-bit precision assumed) with c>=1 -> 255, c<=0 -> 0. The port truncates instead.
DWORD originalPacked(const std::array<float,4>& c){DWORD out=0;for(size_t i=0;i<4;++i){DWORD n=0;if(!(c[i]<1.0f))n=255;else if(c[i]>0.0f){volatile float v=c[i]*255.0f;volatile float w=v+0.5f;n=static_cast<DWORD>(std::nearbyint(w));}out|=n<<(i==0?16:i==1?8:i==2?0:24);}return out;}
DWORD portPacked(const std::array<float,4>& c){DWORD out=0;for(size_t i=0;i<4;++i){const auto n=static_cast<DWORD>(std::clamp(c[i],0.0f,1.0f)*255.0f+.5f);out|=n<<(i==0?16:i==1?8:i==2?0:24);}return out;}

// ---------------------------------------------------------------------------------------------
struct D3DX {HMODULE module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
 D3DX(){if(!module)throw std::runtime_error("d3dx9_32 runtime missing");}~D3DX(){FreeLibrary(module);}
 template<class F> F get(const char* name){auto a=GetProcAddress(module,name);if(!a)throw std::runtime_error(name);F f=nullptr;static_assert(sizeof(f)==sizeof(a));std::memcpy(&f,&a,sizeof f);return f;}};
struct Oracle {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,probe,depth,readback;ComPtr<IDirect3DStateBlock9> fresh;
 Oracle(){window=CreateWindowExW(0,L"STATIC",L"DF64 hidden stencil reference",WS_POPUP,0,0,W,H,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("reference window");api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 API");
  D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=W;pp.BackBufferHeight=H;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"D3D9 HAL device");
  checked(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"target");checked(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&probe,nullptr),"probe");
  checked(device->CreateDepthStencilSurface(W,H,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"D24S8");checked(device->CreateOffscreenPlainSurface(W,H,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"readback");
  checked(device->SetRenderTarget(0,target.Get()),"bind target");checked(device->SetDepthStencilSurface(depth.Get()),"bind depth");D3DVIEWPORT9 v{0,0,W,H,0,1};checked(device->SetViewport(&v),"viewport");checked(device->CreateStateBlock(D3DSBT_ALL,&fresh),"fresh D3D9 defaults");}
 ~Oracle(){fresh.Reset();readback.Reset();depth.Reset();probe.Reset();target.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 Bytes pixels(IDirect3DSurface9* s){checked(device->GetRenderTargetData(s,readback.Get()),"rt data");D3DLOCKED_RECT l{};checked(readback->LockRect(&l,nullptr,D3DLOCK_READONLY),"lock");Bytes b(N*4);for(size_t y=0;y<H;++y)std::memcpy(b.data()+y*W*4,static_cast<const uint8_t*>(l.pBits)+y*l.Pitch,W*4);readback->UnlockRect();return b;}
 // D24S8 is not lockable: decode stencil by 256 EQUAL-tests into a side target (stencil KEEP,
 // write mask 0), inside a D3DSBT_ALL state block so effect passes resume unchanged.
 std::vector<uint8_t> stencil(){
  ComPtr<IDirect3DStateBlock9> saved;checked(device->CreateStateBlock(D3DSBT_ALL,&saved),"probe save");auto* d=device.Get();
  checked(d->SetRenderTarget(0,probe.Get()),"probe bind");checked(d->Clear(0,nullptr,D3DCLEAR_TARGET,0,1,0),"probe clear");
  const auto rs=[&](D3DRENDERSTATETYPE k,DWORD v){checked(d->SetRenderState(k,v),"probe state");};
  checked(d->SetVertexShader(nullptr),"probe vs");checked(d->SetPixelShader(nullptr),"probe ps");checked(d->SetTexture(0,nullptr),"probe tex");checked(d->SetFVF(D3DFVF_XYZRHW|D3DFVF_DIFFUSE),"probe fvf");
  rs(D3DRS_ZENABLE,FALSE);rs(D3DRS_ZWRITEENABLE,FALSE);rs(D3DRS_CULLMODE,D3DCULL_NONE);rs(D3DRS_ALPHABLENDENABLE,FALSE);rs(D3DRS_ALPHATESTENABLE,FALSE);rs(D3DRS_FOGENABLE,FALSE);rs(D3DRS_LIGHTING,FALSE);rs(D3DRS_COLORWRITEENABLE,15);
  rs(D3DRS_STENCILENABLE,TRUE);rs(D3DRS_TWOSIDEDSTENCILMODE,FALSE);rs(D3DRS_STENCILFUNC,D3DCMP_EQUAL);rs(D3DRS_STENCILMASK,0xff);rs(D3DRS_STENCILWRITEMASK,0);rs(D3DRS_STENCILFAIL,D3DSTENCILOP_KEEP);rs(D3DRS_STENCILZFAIL,D3DSTENCILOP_KEEP);rs(D3DRS_STENCILPASS,D3DSTENCILOP_KEEP);
  checked(d->SetTextureStageState(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1),"probe c");checked(d->SetTextureStageState(0,D3DTSS_COLORARG1,D3DTA_DIFFUSE),"probe c1");checked(d->SetTextureStageState(0,D3DTSS_ALPHAOP,D3DTOP_SELECTARG1),"probe a");checked(d->SetTextureStageState(0,D3DTSS_ALPHAARG1,D3DTA_DIFFUSE),"probe a1");checked(d->SetTextureStageState(1,D3DTSS_COLOROP,D3DTOP_DISABLE),"probe s1");
  struct V {float x,y,z,rhw;DWORD c;};
  for(DWORD v=0;v<256;++v){rs(D3DRS_STENCILREF,v);const DWORD c=0xAA000000u|(v<<16);const V q[]={{0,float(H),0,1,c},{0,0,0,1,c},{float(W),float(H),0,1,c},{float(W),0,0,1,c}};checked(d->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,q,sizeof(V)),"probe draw");}
  checked(d->SetRenderTarget(0,target.Get()),"probe unbind");checked(saved->Apply(),"probe restore");
  checked(d->EndScene(),"probe end");const auto b=pixels(probe.Get());checked(d->BeginScene(),"probe begin");
  std::vector<uint8_t> out(N);for(size_t i=0;i<N;++i){if(b[i*4+3]!=0xAA)throw std::runtime_error("D3D9 stencil probe left a pixel undecoded");out[i]=b[i*4+2];}return out;
 }
 Bytes color(){checked(device->EndScene(),"end");auto b=pixels(target.Get());checked(device->BeginScene(),"begin");return b;}
};
struct Target11 {
 ComPtr<ID3D11Texture2D> texture,staging;ComPtr<ID3D11DepthStencilView> view;
 explicit Target11(dx11::Device& gpu){D3D11_TEXTURE2D_DESC d{};d.Width=W;d.Height=H;d.MipLevels=d.ArraySize=1;d.Format=DXGI_FORMAT_R24G8_TYPELESS;d.SampleDesc.Count=1;d.BindFlags=D3D11_BIND_DEPTH_STENCIL;checked(gpu.device()->CreateTexture2D(&d,nullptr,&texture),"DX11 D24S8");
  D3D11_DEPTH_STENCIL_VIEW_DESC v{};v.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;v.ViewDimension=D3D11_DSV_DIMENSION_TEXTURE2D;checked(gpu.device()->CreateDepthStencilView(texture.Get(),&v,&view),"DX11 DSV");
  d.BindFlags=0;d.Usage=D3D11_USAGE_STAGING;d.CPUAccessFlags=D3D11_CPU_ACCESS_READ;checked(gpu.device()->CreateTexture2D(&d,nullptr,&staging),"DX11 stencil staging");}
 std::vector<uint8_t> stencil(ID3D11DeviceContext* c){c->CopyResource(staging.Get(),texture.Get());D3D11_MAPPED_SUBRESOURCE m{};checked(c->Map(staging.Get(),0,D3D11_MAP_READ,0,&m),"stencil map");std::vector<uint8_t> out(N);for(size_t y=0;y<H;++y)for(size_t x=0;x<W;++x){uint32_t v=0;std::memcpy(&v,static_cast<const uint8_t*>(m.pData)+y*m.RowPitch+x*4,4);out[y*W+x]=static_cast<uint8_t>(v>>24);}c->Unmap(staging.Get(),0);return out;}
};
// ---------------------------------------------------------------------------------------------
struct Volume {ComPtr<ID3DXMesh> mesh9;render::MeshData data;};
render::MeshData meshData(const void* v,size_t vertexCount,UINT stride,const void* ix,size_t indexCount,bool wide,bool normals){render::MeshData m;m.vertexCount=static_cast<uint32_t>(vertexCount);m.indexCount=static_cast<uint32_t>(indexCount);m.stride=stride;m.indexFormat=wide?render::IndexFormat::UInt32:render::IndexFormat::UInt16;
 m.attributes.push_back({0,render::VertexFormat::Float3,render::Semantic::Position,0});if(normals)m.attributes.push_back({12,render::VertexFormat::Float3,render::Semantic::Normal,0});
 m.vertices.assign(static_cast<const uint8_t*>(v),static_cast<const uint8_t*>(v)+vertexCount*stride);m.indices.assign(static_cast<const uint8_t*>(ix),static_cast<const uint8_t*>(ix)+indexCount*(wide?4:2));return m;}
// Same steps as ProjectedRenderer::Impl::geometry (port of 01414050 repair), on the original .x.
Volume bloodVolume(IDirect3DDevice9* d,D3DX& x,const std::string& name){
 const auto bytes=readAsset(std::filesystem::path(df64path::data()/L"mesh")/name);ComPtr<ID3DXMesh> source,prepared;
 checked(x.get<decltype(&D3DXLoadMeshFromXInMemory)>("D3DXLoadMeshFromXInMemory")(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,d,nullptr,nullptr,nullptr,nullptr,&source),"blood .x");
 checked(source->CloneMeshFVF(D3DXMESH_MANAGED|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,d,&prepared),"blood decl");
 std::vector<DWORD> adjacency(size_t(prepared->GetNumFaces())*3),reps(prepared->GetNumVertices());checked(prepared->GenerateAdjacency(.0001f,adjacency.data()),"adjacency");checked(prepared->ConvertAdjacencyToPointReps(adjacency.data(),reps.data()),"point reps");
 lights::ShadowVertex* vs=nullptr;checked(prepared->LockVertexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&vs)),"vb");std::vector<lights::ShadowV3> pos;for(DWORD i=0;i<prepared->GetNumVertices();++i)pos.push_back(vs[i].position);prepared->UnlockVertexBuffer();
 DWORD* is=nullptr;checked(prepared->LockIndexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&is)),"ib");const std::vector<uint32_t> ix(is,is+size_t(prepared->GetNumFaces())*3);prepared->UnlockIndexBuffer();
 const auto g=lights::shadowGeometry(pos,ix,std::vector<uint32_t>(reps.begin(),reps.end()));Volume out;
 checked(x.get<decltype(&D3DXCreateMeshFVF)>("D3DXCreateMeshFVF")(static_cast<DWORD>(g.indices.size()/3),static_cast<DWORD>(g.vertices.size()),D3DXMESH_MANAGED|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,d,&out.mesh9),"volume mesh");
 void* p=nullptr;checked(out.mesh9->LockVertexBuffer(0,&p),"v");std::memcpy(p,g.vertices.data(),g.vertices.size()*sizeof(lights::ShadowVertex));out.mesh9->UnlockVertexBuffer();checked(out.mesh9->LockIndexBuffer(0,&p),"i");std::memcpy(p,g.indices.data(),g.indices.size()*4);out.mesh9->UnlockIndexBuffer();
 DWORD* a=nullptr;checked(out.mesh9->LockAttributeBuffer(0,&a),"attr");std::fill(a,a+g.indices.size()/3,0);out.mesh9->UnlockAttributeBuffer();
 out.data=meshData(g.vertices.data(),g.vertices.size(),24,g.indices.data(),g.indices.size(),true,true);return out;}
// Same generator as SphereRenderer::Impl::volumeGeometry: D3DXCreateSphere(.1,10,10), FVF XYZ.
Volume sphereVolume(IDirect3DDevice9* d,D3DX& x){ComPtr<ID3DXMesh> g;Volume out;checked(x.get<decltype(&D3DXCreateSphere)>("D3DXCreateSphere")(d,.1f,10,10,&g,nullptr),"sphere");checked(g->CloneMeshFVF(D3DXMESH_MANAGED,D3DFVF_XYZ,d,&out.mesh9),"sphere fvf");
 if(out.mesh9->GetOptions()&D3DXMESH_32BIT)throw std::runtime_error("sphere index width");void* v=nullptr;void* i=nullptr;checked(out.mesh9->LockVertexBuffer(D3DLOCK_READONLY,&v),"sv");checked(out.mesh9->LockIndexBuffer(D3DLOCK_READONLY,&i),"si");
 out.data=meshData(v,out.mesh9->GetNumVertices(),12,i,size_t(out.mesh9->GetNumFaces())*3,false,false);out.mesh9->UnlockIndexBuffer();out.mesh9->UnlockVertexBuffer();return out;}
Mat lightWorld(const std::array<float,3>& p,const std::array<float,3>& s){return {s[0],0,0,0,0,s[1],0,0,0,0,s[2],0,p[0],p[1],p[2],1};} // S*R*T, R=identity quaternion
// ---------------------------------------------------------------------------------------------
DWORD d9(render::EffectCull c){return c==render::EffectCull::None?D3DCULL_NONE:c==render::EffectCull::Clockwise?D3DCULL_CW:D3DCULL_CCW;}
void composite9(Oracle& o,const CodeSetComposite& c,DWORD packed,bool portSequence){
 auto* d=o.device.Get();const auto rs=[&](D3DRENDERSTATETYPE k,DWORD v){checked(d->SetRenderState(k,v),"composite state");};const auto ts=[&](DWORD s,D3DTEXTURESTAGESTATETYPE k,DWORD v){checked(d->SetTextureStageState(s,k,v),"composite stage");};
 const auto& s=c.state;
 if(!portSequence){ // inherited assumption check: everything the original does not set
  const auto get=[&](D3DRENDERSTATETYPE k){DWORD v=0;checked(d->GetRenderState(k,&v),"inherited");return v;};DWORD op0=0,op1=0;checked(d->GetTextureStageState(0,D3DTSS_COLOROP,&op0),"op0");checked(d->GetTextureStageState(1,D3DTSS_COLOROP,&op1),"op1");
  if(get(D3DRS_STENCILFAIL)!=DWORD(s.stencilFaces.fail)+1||get(D3DRS_STENCILZFAIL)!=DWORD(s.stencilFaces.depthFail)+1||get(D3DRS_STENCILMASK)!=s.stencilReadMask||get(D3DRS_STENCILWRITEMASK)!=s.stencilWriteMask||get(D3DRS_TWOSIDEDSTENCILMODE)!=DWORD(s.twoSidedStencil)||get(D3DRS_BLENDOP)!=D3DBLENDOP_ADD||get(D3DRS_ALPHATESTENABLE)!=DWORD(s.alphaTest)||op0!=D3DTOP_MODULATE||op1!=D3DTOP_DISABLE)
   throw std::runtime_error(std::string("inherited D3D9 state differs from the API-neutral composite description: ")+c.source);}
 checked(d->SetVertexShader(nullptr),"vs");checked(d->SetPixelShader(nullptr),"ps");checked(d->SetTexture(0,nullptr),"tex");
 if(!portSequence){ // exact original order (014125a0 / 013aea30)
  rs(D3DRS_COLORWRITEENABLE,s.colorWriteMask);rs(D3DRS_CULLMODE,d9(s.cull));rs(D3DRS_ZENABLE,s.depth);rs(D3DRS_STENCILENABLE,s.stencil);rs(D3DRS_FOGENABLE,s.fog);rs(D3DRS_ALPHABLENDENABLE,s.blend);rs(D3DRS_SRCBLEND,DWORD(s.sourceBlend)+1);rs(D3DRS_DESTBLEND,DWORD(s.destinationBlend)+1);
  ts(0,D3DTSS_COLORARG1,D3DTA_TEXTURE);ts(0,D3DTSS_COLORARG2,D3DTA_CURRENT);ts(0,D3DTSS_ALPHAARG1,D3DTA_TEXTURE);ts(0,D3DTSS_ALPHAARG2,c.alphaArg2Diffuse?D3DTA_DIFFUSE:D3DTA_CURRENT);ts(0,D3DTSS_ALPHAOP,D3DTOP_MODULATE);
  rs(D3DRS_STENCILREF,s.stencilReference);rs(D3DRS_STENCILFUNC,DWORD(s.stencilFaces.compare)+1);rs(D3DRS_STENCILPASS,DWORD(s.stencilFaces.pass)+1);
 }else{ // rebuild64/native port sequence (cull NONE, explicit KEEP/masks, SELECTARG1 diffuse)
  rs(D3DRS_COLORWRITEENABLE,s.colorWriteMask);rs(D3DRS_CULLMODE,D3DCULL_NONE);rs(D3DRS_ZENABLE,FALSE);rs(D3DRS_ZWRITEENABLE,FALSE);rs(D3DRS_LIGHTING,FALSE);rs(D3DRS_FOGENABLE,FALSE);rs(D3DRS_ALPHATESTENABLE,FALSE);rs(D3DRS_ALPHABLENDENABLE,TRUE);rs(D3DRS_SRCBLEND,DWORD(s.sourceBlend)+1);rs(D3DRS_DESTBLEND,DWORD(s.destinationBlend)+1);rs(D3DRS_BLENDOP,D3DBLENDOP_ADD);
  rs(D3DRS_STENCILMASK,~DWORD(0));rs(D3DRS_STENCILWRITEMASK,~DWORD(0));rs(D3DRS_TWOSIDEDSTENCILMODE,FALSE);rs(D3DRS_STENCILENABLE,TRUE);rs(D3DRS_STENCILREF,1);rs(D3DRS_STENCILFUNC,D3DCMP_LESSEQUAL);rs(D3DRS_STENCILPASS,D3DSTENCILOP_ZERO);rs(D3DRS_STENCILFAIL,D3DSTENCILOP_KEEP);rs(D3DRS_STENCILZFAIL,D3DSTENCILOP_KEEP);
  ts(0,D3DTSS_COLOROP,D3DTOP_SELECTARG1);ts(0,D3DTSS_COLORARG1,D3DTA_DIFFUSE);ts(0,D3DTSS_ALPHAOP,D3DTOP_SELECTARG1);ts(0,D3DTSS_ALPHAARG1,D3DTA_DIFFUSE);ts(1,D3DTSS_COLOROP,D3DTOP_DISABLE);
 }
 checked(d->SetFVF(D3DFVF_XYZRHW|D3DFVF_DIFFUSE),"fvf");D3DVIEWPORT9 v{};checked(d->GetViewport(&v),"vp");const float l=float(v.X),t=float(v.Y),r=l+float(v.Width),b=t+float(v.Height);
 struct S {float x,y,z,rhw;DWORD c;};static_assert(sizeof(S)==20);const S q[]={{l,b,0,1,packed},{l,t,0,1,packed},{r,b,0,1,packed},{r,t,0,1,packed}};checked(d->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,q,sizeof(S)),"composite draw");
}
// DX11 lowering of the same description: pre-transformed strip with D3D9 integer pixel centres,
// stage-0 MODULATE(nullTexture, diffuse) in a minimal PS; all OM state from PassState(c.state).
const char* compositeHlsl=R"(cbuffer C:register(b0){float4 viewport;float4 nullTexture;};
struct I{float4 p:POSITIONT;float4 c:COLOR;};struct O{float4 p:SV_Position;float4 c:COLOR;};
O vs(I i){O o;float w=1/i.p.w;o.p=float4(((i.p.x+.5-viewport.x)/viewport.z*2-1)*w,(1-(i.p.y+.5-viewport.y)/viewport.w*2)*w,i.p.z*w,w);o.c=i.c.bgra;return o;}
float4 ps(O i):SV_Target{return nullTexture*i.c;}
float4 nullps():SV_Target{return 0;})";
dx11::ComPtr<ID3DBlob> compile(const char* entry,const char* profile){dx11::ComPtr<ID3DBlob> code,err;if(FAILED(D3DCompile(compositeHlsl,std::strlen(compositeHlsl),"volume_composite",nullptr,nullptr,entry,profile,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&err)))throw std::runtime_error(err?static_cast<const char*>(err->GetBufferPointer()):"composite compile");return code;}
struct Composite11 {
 dx11::ComPtr<ID3D11VertexShader> vs;dx11::ComPtr<ID3D11PixelShader> ps;dx11::ComPtr<ID3D11InputLayout> layout;dx11::ComPtr<ID3D11Buffer> vb,cb;
 explicit Composite11(dx11::Device& g){auto v=compile("vs","vs_5_0"),p=compile("ps","ps_5_0");checked(g.device()->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&vs),"cvs");checked(g.device()->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps),"cps");
  const D3D11_INPUT_ELEMENT_DESC e[]={{"POSITIONT",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"COLOR",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};checked(g.device()->CreateInputLayout(e,2,v->GetBufferPointer(),v->GetBufferSize(),&layout),"cil");
  D3D11_BUFFER_DESC b{};b.ByteWidth=80;b.Usage=D3D11_USAGE_DEFAULT;b.BindFlags=D3D11_BIND_VERTEX_BUFFER;checked(g.device()->CreateBuffer(&b,nullptr,&vb),"cvb");b.ByteWidth=32;b.BindFlags=D3D11_BIND_CONSTANT_BUFFER;checked(g.device()->CreateBuffer(&b,nullptr,&cb),"ccb");}
 void draw(dx11::Device& g,const CodeSetComposite& c,DWORD packed,const D3D11_VIEWPORT& v){auto* x=g.context();dx11::PassState state(g,c.state);state.bind(x,nullptr);
  struct S {float px,py,z,rhw;DWORD c;};const float l=v.TopLeftX,t=v.TopLeftY,r=l+v.Width,b=t+v.Height;const S q[]={{l,b,0,1,packed},{l,t,0,1,packed},{r,b,0,1,packed},{r,t,0,1,packed}};x->UpdateSubresource(vb.Get(),0,nullptr,q,0,0);
  const float k[8]={v.TopLeftX,v.TopLeftY,v.Width,v.Height,c.nullTexture[0],c.nullTexture[1],c.nullTexture[2],c.nullTexture[3]};x->UpdateSubresource(cb.Get(),0,nullptr,k,0,0);
  const UINT stride=20,offset=0;ID3D11Buffer* vbp=vb.Get();ID3D11Buffer* cbp=cb.Get();x->IASetInputLayout(layout.Get());x->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);x->IASetVertexBuffers(0,1,&vbp,&stride,&offset);x->VSSetShader(vs.Get(),nullptr,0);x->VSSetConstantBuffers(0,1,&cbp);x->PSSetShader(ps.Get(),nullptr,0);x->PSSetConstantBuffers(0,1,&cbp);x->Draw(4,0);}
};
// ---------------------------------------------------------------------------------------------
struct Capture {std::string label;Bytes rgb9,rgb11;std::vector<uint8_t> st9,st11;};
struct Totals {size_t captures=0,stencilMismatch=0,colorAbove1=0,colorAbove0=0;unsigned colorMax=0;size_t stencilNonzero=0,stencilWrapped=0;};
void png(const std::filesystem::path& file,UINT w,UINT h,const std::vector<uint8_t>& rgba){
 static uint32_t table[256];static bool ready=false;if(!ready){for(uint32_t n=0;n<256;++n){uint32_t c=n;for(int k=0;k<8;++k)c=c&1?0xEDB88320u^(c>>1):c>>1;table[n]=c;}ready=true;}
 const auto crc=[&](const std::string& b){uint32_t c=0xffffffffu;for(unsigned char x:b)c=table[(c^x)&0xff]^(c>>8);return c^0xffffffffu;};
 const auto be=[](std::string& s,uint32_t v){for(int i=3;i>=0;--i)s.push_back(static_cast<char>((v>>(i*8))&0xff));};
 std::string raw;for(UINT y=0;y<h;++y){raw.push_back(0);raw.append(reinterpret_cast<const char*>(rgba.data())+size_t(y)*w*4,size_t(w)*4);}
 std::string z="\x78\x01";uint32_t a=1,b=0;for(unsigned char x:raw){a=(a+x)%65521;b=(b+a)%65521;}
 for(size_t i=0;i<raw.size();i+=65535){const auto n=static_cast<uint16_t>(std::min<size_t>(65535,raw.size()-i));z.push_back(static_cast<char>(i+n>=raw.size()?1:0));z.push_back(char(n&0xff));z.push_back(char(n>>8));z.push_back(char(~n&0xff));z.push_back(char((~n>>8)&0xff));z.append(raw,i,n);}
 be(z,(b<<16)|a);std::string out="\x89PNG\r\n\x1a\n";const auto chunk=[&](const char* t,const std::string& d){be(out,static_cast<uint32_t>(d.size()));std::string c=std::string(t)+d;out+=c;be(out,crc(c));};
 std::string ih;be(ih,w);be(ih,h);ih+=std::string("\x08\x06\x00\x00\x00",5);chunk("IHDR",ih);chunk("IDAT",z);chunk("IEND","");std::ofstream(file,std::ios::binary).write(out.data(),static_cast<std::streamsize>(out.size()));}
std::array<uint8_t,3> stencilColor(uint8_t v){if(v==0)return {0,0,0};if(v==1)return {0,200,0};if(v==2)return {230,230,0};if(v==255)return {230,0,0};if(v==254)return {200,0,200};return {uint8_t(v),uint8_t(v),255};}
// Rows = captures; panels: D3D9 RGB | DX11 RGB | |diff|*32 | D3D9 stencil | DX11 stencil | stencil mismatch.
void sheet(const std::filesystem::path& file,const std::vector<Capture>& rows){constexpr UINT S=3,P=W*S,G=4,C=6;const UINT w=C*(P+G),h=static_cast<UINT>(rows.size())*(P+G);std::vector<uint8_t> img(size_t(w)*h*4,40);for(size_t i=3;i<img.size();i+=4)img[i]=255;
 for(size_t r=0;r<rows.size();++r)for(UINT p=0;p<C;++p)for(UINT y=0;y<P;++y)for(UINT x=0;x<P;++x){const size_t s=size_t(y/S)*W+x/S;std::array<uint8_t,3> c{};const auto& k=rows[r];
  if(p<2){const auto& b=p?k.rgb11:k.rgb9;c={b[s*4+2],b[s*4+1],b[s*4]};}else if(p==2){for(int ch=0;ch<3;++ch)c[size_t(ch)]=static_cast<uint8_t>(std::min(255,32*std::abs(int(k.rgb9[s*4+2-size_t(ch)])-int(k.rgb11[s*4+2-size_t(ch)]))));}
  else if(p<5)c=stencilColor(p==3?k.st9[s]:k.st11[s]);else c=k.st9[s]!=k.st11[s]?std::array<uint8_t,3>{255,255,255}:std::array<uint8_t,3>{0,0,0};
  const size_t o=(size_t(r*(P+G)+y)*w+p*(P+G)+x)*4;img[o]=c[0];img[o+1]=c[1];img[o+2]=c[2];}
 png(file,w,h,img);}
std::string hex(DWORD v){std::ostringstream s;s<<"0x"<<std::hex<<std::setw(8)<<std::setfill('0')<<v;return s.str();}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string device=warp?"warp":"hardware";
 const std::filesystem::path out=df64path::port()/L"dx11_dev\\out_stencil\\volume",effects=df64path::port()/L"dx11_dev\\out\\original_effects";std::filesystem::create_directories(out);
 std::ofstream log(out/("metrics_"+device+".txt"));const auto say=[&](const std::string& s){std::cout<<s<<'\n';log<<s<<'\n';};
 dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);gpu.resize(W,H);Target11 ds(gpu);Composite11 composite11(gpu);
 Oracle o;D3DX x;const auto sources=loadOriginalShaderSources();auto* d=o.device.Get();auto* c=gpu.context();
 size_t checks=0;const auto check=[&](bool ok,const std::string& why){++checks;if(!ok)throw std::runtime_error(why);};
 const auto vp9=identity;const auto vp11=render::legacySampleGrid(identity,W,H);const D3D11_VIEWPORT viewport{0,0,float(W),float(H),0,1};
 const auto dummy=compile("nullps","ps_5_0");const std::vector<uint8_t> dummyPs(static_cast<const uint8_t*>(dummy->GetBufferPointer()),static_cast<const uint8_t*>(dummy->GetBufferPointer())+dummy->GetBufferSize());
 // Typed authored states for T0 P0 then P1 (P1 inherits P0), API-neutral. EffectData::pass() refuses
 // null-PS passes by design, so the authored passes are indexed directly and PixelShader=NULL checked.
 struct Effect {render::EffectData data;render::EffectState p0,p1;std::vector<dx11::SemanticName> semantics;};
 const auto loadEffect=[&](const char* name){Effect e{render::readEffectData(readAsset(effects/name/L"effect.dfe"))};const auto& a=e.data.techniques.at(0).passes.at(0);const auto& b=e.data.techniques.at(0).passes.at(1);
  check(a.pixel==UINT32_MAX&&b.pixel==UINT32_MAX&&a.vertex==b.vertex&&a.vertex<e.data.programs.size(),std::string(name)+": T0 passes are null-PS with one VS");
  e.p0=render::resolveEffectPassState(a,volumeInherited());e.p1=render::resolveEffectPassState(b,e.p0);for(const auto& u:e.data.uniforms)e.semantics.push_back({u.first,u.second});
  using render::EffectStencilOp;using render::EffectCompare;
  check(e.p0.stencil&&!e.p0.twoSidedStencil&&e.p0.stencilReference==1&&e.p0.stencilReadMask==0xFFFFFFFF&&e.p0.stencilWriteMask==0xFFFFFFFF&&e.p0.stencilFaces.compare==EffectCompare::Always&&e.p0.stencilFaces.depthFail==EffectStencilOp::Decrement&&e.p0.stencilFaces.pass==EffectStencilOp::Keep&&e.p0.stencilFaces.fail==EffectStencilOp::Keep&&e.p0.colorWriteMask==0&&e.p0.depth&&!e.p0.depthWrite&&e.p0.depthCompare==EffectCompare::Less&&e.p0.cull==render::EffectCull::CounterClockwise,std::string(name)+" P0 typed stencil");
  check(e.p1.stencil&&e.p1.stencilFaces.depthFail==EffectStencilOp::Increment&&e.p1.cull==render::EffectCull::Clockwise&&e.p1.colorWriteMask==0&&!e.p1.depthWrite,std::string(name)+" P1 inherits P0 and overrides ZFail/Cull");
  // T1 (two-sided) must also resolve: Ccw_* -> counter-clockwise face.
  const auto t1=render::resolveEffectPassState(e.data.techniques.at(1).passes.at(0),volumeInherited());check(t1.twoSidedStencil&&t1.counterClockwiseStencil.depthFail==EffectStencilOp::Increment&&t1.stencilFaces.depthFail==EffectStencilOp::Decrement&&t1.cull==render::EffectCull::None,std::string(name)+" T1 two-sided");dx11::PassState t1state(gpu,t1);
  return e;};
 auto splat=loadEffect("splatterlight"),sphere=loadEffect("sphericallight");
 // Rejections stay explicit.
 const auto rejects=[&](const render::EffectAssignments& a){try{render::resolveEffectState(a,render::EffectState{});return false;}catch(const std::runtime_error&){return true;}};
 check(rejects({{"StencilRef","256"}})&&rejects({{"StencilPass","Wrap"}})&&rejects({{"StencilFunc","Sometimes"}})&&rejects({{"Ccw_StencilZFail","Bogus"}})&&rejects({{"StencilEnable","maybe"}}),"unrecovered stencil assignments rejected");
 render::EffectState bad;bad.stencil=true;bad.stencilReference=300;try{dx11::PassState p(gpu,bad);check(false,"PassState accepted stencil ref 300");}catch(const std::runtime_error&){++checks;}
 // DX11 mapping: read back the created depth-stencil description.
 {dx11::PassState p0(gpu,splat.p0);p0.bind(c,nullptr);dx11::ComPtr<ID3D11DepthStencilState> s;UINT ref=0;c->OMGetDepthStencilState(&s,&ref);D3D11_DEPTH_STENCIL_DESC desc{};s->GetDesc(&desc);
  check(ref==1&&desc.StencilEnable&&desc.StencilReadMask==0xFF&&desc.StencilWriteMask==0xFF&&desc.FrontFace.StencilDepthFailOp==D3D11_STENCIL_OP_DECR&&desc.BackFace.StencilDepthFailOp==D3D11_STENCIL_OP_DECR&&desc.FrontFace.StencilFunc==D3D11_COMPARISON_ALWAYS&&desc.FrontFace.StencilPassOp==D3D11_STENCIL_OP_KEEP&&desc.DepthFunc==D3D11_COMPARISON_LESS&&desc.DepthWriteMask==D3D11_DEPTH_WRITE_MASK_ZERO,"P0 -> D3D11 depth-stencil desc");
  const auto t1=render::resolveEffectPassState(splat.data.techniques.at(1).passes.at(0),volumeInherited());dx11::PassState pt(gpu,t1);pt.bind(c,nullptr);s.Reset();c->OMGetDepthStencilState(&s,&ref);s->GetDesc(&desc);check(desc.FrontFace.StencilDepthFailOp==D3D11_STENCIL_OP_DECR&&desc.BackFace.StencilDepthFailOp==D3D11_STENCIL_OP_INCR,"two-sided: Ccw_* -> BackFace");
  dx11::PassState plain(gpu,render::EffectState{});plain.bind(c,nullptr);s.Reset();c->OMGetDepthStencilState(&s,&ref);s->GetDesc(&desc);check(ref==0&&!desc.StencilEnable,"stencil-off: disabled, reference 0 (runtime canonicalizes the unused zeroed fields)");}
 const auto program=[&](Effect& e){auto p=std::make_unique<dx11::OriginalProgram>(gpu,e.data.programs[e.data.techniques.at(0).passes.at(0).vertex].bytecode,dummyPs,e.semantics);return p;};
 auto splat11=program(splat);auto sphere11=program(sphere);
 LegacyEffect splat9(d,sources,"splatterlight.teq",LegacyCompiler::ExperimentalD3DX31),sphere9(d,sources,"sphericallight.teq",LegacyCompiler::ExperimentalD3DX31);
 const dx11::PassState splatP0(gpu,splat.p0),splatP1(gpu,splat.p1),sphereP0(gpu,sphere.p0),sphereP1(gpu,sphere.p1);
 const auto bind11=[&]{ID3D11RenderTargetView* rt=gpu.target();c->OMSetRenderTargets(1,&rt,ds.view.Get());c->RSSetViewports(1,&viewport);};
 const auto clearBoth=[&](float depth){checked(o.fresh->Apply(),"fresh state per case");checked(d->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER|D3DCLEAR_STENCIL,0xff102030,depth,0),"clear9");const float rgba[4]={16.f/255,32.f/255,48.f/255,1};c->ClearRenderTargetView(gpu.target(),rgba);c->ClearDepthStencilView(ds.view.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,depth,0);
  checked(d->Clear(0,nullptr,D3DCLEAR_STENCIL,0,1,groupStencilClear),"group stencil9");c->ClearDepthStencilView(ds.view.Get(),D3D11_CLEAR_STENCIL,1,groupStencilClear);checked(d->SetRenderState(D3DRS_TWOSIDEDSTENCILMODE,FALSE),"one-sided");};
 Totals total;
 const auto capture=[&](std::vector<Capture>& rows,const std::string& label){Capture k{label,o.color(),gpu.readbackBgra(),o.stencil(),ds.stencil(c)};
  size_t sm=0,a0=0,a1=0,nz=0,wr=0;unsigned mx=0;for(size_t i=0;i<N;++i){sm+=k.st9[i]!=k.st11[i];nz+=k.st9[i]!=0;wr+=k.st9[i]>=128;}for(size_t i=0;i<N*4;++i){const auto df=unsigned(std::abs(int(k.rgb9[i])-int(k.rgb11[i])));mx=std::max(mx,df);a0+=df>0;a1+=df>1;}
  ++total.captures;total.stencilMismatch+=sm;total.colorAbove0+=a0;total.colorAbove1+=a1;total.colorMax=std::max(total.colorMax,mx);total.stencilNonzero+=nz;total.stencilWrapped+=wr;
  std::ostringstream s;s<<"  "<<label<<": stencil mismatch "<<sm<<" (nonzero9 "<<nz<<", wrapped>=128 "<<wr<<"), colour max "<<mx<<" channels>0 "<<a0<<" >1 "<<a1<<" sha9 "<<sha256(k.rgb9).substr(0,12)<<" sha11 "<<sha256(k.rgb11).substr(0,12);say(s.str());rows.push_back(std::move(k));};
 const auto unchanged=[&](const Bytes& b){size_t n=0;for(size_t i=0;i<N;++i){uint32_t p=0;std::memcpy(&p,b.data()+i*4,4);n+=(p&0xffffff)!=0x102030;}return n;};
 // D3D9 effect passes with a hook after each pass.
 const auto passes9=[&](LegacyEffect& e,ID3DXMesh* mesh,const std::function<void(UINT)>& after){UINT n=0;checked(e.get()->Begin(&n,0),"begin");check(n==2,"T0 has two passes");for(UINT i=0;i<n;++i){checked(e.get()->BeginPass(i),"pass");const auto hr=mesh->DrawSubset(0);checked(e.get()->EndPass(),"endpass");checked(hr,"draw");if(after)after(i);}checked(e.get()->End(),"end");};
 const auto draw11=[&](dx11::OriginalProgram& p,const dx11::PassState& s,const dx11::OriginalMesh& m){bind11();s.bind(c,nullptr);p.bind(c);c->PSSetShader(nullptr,nullptr,0);m.draw(c,0,m.indexCount);};

 // ===== (a) projected blood =====
 std::vector<Volume> blood;blood.push_back(bloodVolume(d,x,"squirt_ball_05.x"));blood.push_back(bloodVolume(d,x,"squirt_ball_04.x"));std::vector<dx11::OriginalMesh> blood11;for(auto& v:blood)blood11.push_back(dx11::uploadOriginalMesh(gpu,v.data,splat.data.programs[splat.data.techniques.at(0).passes.at(0).vertex].bytecode));
 const std::array<float,3> bloodPos{0,0,.5f},bloodScale{.75f,.75f,.75f};const auto bloodWorld=lightWorld(bloodPos,bloodScale);const auto bc=bloodComposite();
 const std::array<float,4> bloodColor{.6f,.05f,.05f,.6f}; // ProjectedLights default palette slot 0
 check(splat11->matrix("REPViewMatrix",identity)&&splat11->matrix("REPViewProjectionMatrix",vp11)&&splat11->matrix("LightMatrix",bloodWorld)&&splat11->floats("LightPosition",bloodPos.data(),3),"DX11 splatter uniforms");
 splat9.technique(0);splat9.matrix("REPViewMatrix",identity);splat9.matrix("REPViewProjectionMatrix",vp9);splat9.matrix("LightMatrix",bloodWorld);splat9.vector3("LightPosition",bloodPos);
 say("PAIRED stencil volumes, "+device+" ("+gpu.adapterName()+") vs D3D9 HAL; D24S8, 64x64; blood colour "+hex(originalPacked(bloodColor))+" (port packing "+hex(portPacked(bloodColor))+")");
 size_t bloodAffected=0;const float depths[]={.2f,.35f,.5f,.65f,.99f};
 for(size_t step=0;step<5;++step){const float depth=depths[step];std::vector<Capture> rows;say("blood receiver depth "+std::to_string(depth));clearBoth(depth);checked(d->BeginScene(),"scene");
  for(size_t l=0;l<blood.size();++l){const std::string name=l?"04":"05";
   passes9(splat9,blood[l].mesh9.Get(),[&](UINT i){draw11(*splat11,i?splatP1:splatP0,blood11[l]);capture(rows,"squirt_ball_"+name+" P"+std::to_string(i));check(unchanged(rows.back().rgb9)==0&&unchanged(rows.back().rgb11)==0,"null-PS volume pass left colour untouched");});}
  composite9(o,bc,originalPacked(bloodColor),false);bind11();composite11.draw(gpu,bc,originalPacked(bloodColor),viewport);capture(rows,"composite");checked(d->EndScene(),"scene end");
  const auto changed=unchanged(rows.back().rgb9);bloodAffected+=changed;if(step==4)check(changed==0,"blood does not reach a receiver behind the volume");
  check(std::all_of(rows.back().st9.begin(),rows.back().st9.end(),[](uint8_t v){return v==0||v>=128;}),"composite zeroes every counted (1..127) stencil pixel");
  sheet(out/("blood_"+device+"_"+std::to_string(step)+".png"),rows);}
 check(bloodAffected>10,"blood volumes affect receiver pixels");
 // Harness vs native port renderer (reports/overnight/projected_N.bgra: 05 only, palette {1,0,0,.5}).
 {size_t same=0,orig=0;for(size_t step=0;step<5;++step){const float depth=depths[step];Bytes r[2];for(int seq=0;seq<2;++seq){clearBoth(depth);checked(d->BeginScene(),"x");passes9(splat9,blood[0].mesh9.Get(),nullptr);composite9(o,bc,portPacked({1,0,0,.5f}),seq==1);checked(d->EndScene(),"x");r[seq]=o.pixels(o.target.Get());}
   orig+=r[0]==r[1];const auto file=readAsset(std::filesystem::path(df64path::port()/L"reports/overnight")/("projected_"+std::to_string(step)+".bgra"));same+=file==r[1];}
  say("cross-check blood: port sequence == native ProjectedRenderer output "+std::to_string(same)+"/5; original sequence == port sequence "+std::to_string(orig)+"/5");check(orig==5,"original composite (TEXTURE*CURRENT, NULL texture) == diffuse select on D3D9 HAL");}

 // ===== (b) sphere outer palette group =====
 auto ball=sphereVolume(d,x);auto ball11=dx11::uploadOriginalMesh(gpu,ball.data,sphere.data.programs[sphere.data.techniques.at(0).passes.at(0).vertex].bytecode);const auto sc=sphereComposite();
 const std::array<float,4> lerpStart{.25f,.5f,1,1},lerpEnd{1,.5f,.25f,1};const float frequency=.7f,radius=.3f;const std::array<std::array<float,3>,2> centres{{{-.12f,0,.5f},{.12f,0,.5f}}};
 const auto slot3=[&](double time){std::array<float,4> r{};const float t=static_cast<float>(std::abs(std::sin(time*double(frequency))));for(size_t k=0;k<4;++k)r[k]=lerpStart[k]+(lerpEnd[k]-lerpStart[k])*t;return r;};
 sphere9.technique(0);sphere9.matrix("REPViewProjectionMatrix",vp9);check(sphere11->matrix("REPViewProjectionMatrix",vp11),"DX11 sphere VP");
 const auto light=[&](const std::array<float,3>& p,float r){sphere9.vector3("LightPosition",p);checked(sphere9.get()->SetFloat(sphere9.parameterInfo("LightRadius").handle,r),"radius");check(sphere11->floats("LightPosition",p.data(),3)&&sphere11->floats("LightRadius",&r,1),"DX11 sphere uniforms");};
 struct Case {float depth;double time;};const Case cases[]={{.5f,0},{.5f,1.37},{.35f,0},{.95f,0}};
 for(size_t k=0;k<4;++k){std::vector<Capture> rows;const auto colour=slot3(cases[k].time);std::ostringstream h;h<<"sphere receiver depth "<<cases[k].depth<<" time "<<cases[k].time<<" slot3 "<<hex(originalPacked(colour))<<" (port "<<hex(portPacked(colour))<<")";say(h.str());clearBoth(cases[k].depth);checked(d->BeginScene(),"scene");
  for(size_t l=0;l<2;++l){light(centres[l],radius);passes9(sphere9,ball.mesh9.Get(),[&](UINT i){draw11(*sphere11,i?sphereP1:sphereP0,ball11);capture(rows,std::string("light ")+char('A'+l)+" P"+std::to_string(i));check(unchanged(rows.back().rgb9)==0&&unchanged(rows.back().rgb11)==0,"null-PS sphere pass left colour untouched");});}
  composite9(o,sc,originalPacked(colour),false);bind11();composite11.draw(gpu,sc,originalPacked(colour),viewport);capture(rows,"composite");checked(d->EndScene(),"scene end");
  const auto changed=unchanged(rows.back().rgb9);if(k==3)check(changed==0,"sphere does not reach a receiver behind it");else check(changed>20&&changed<N,"sphere composite limited to the union of volumes");
  sheet(out/("sphere_"+device+"_"+std::to_string(k)+".png"),rows);}
 // Harness vs native port renderer (reports/overnight/sphere_outer_0/1.bgra: one light (0,0,.5) r.3, colour0 {.8,.2,.1,1}).
 {size_t same=0,orig=0;for(int step=0;step<2;++step){Bytes r[2];for(int seq=0;seq<2;++seq){clearBoth(step?.95f:.5f);checked(d->BeginScene(),"x");light({0,0,.5f},.3f);passes9(sphere9,ball.mesh9.Get(),nullptr);composite9(o,sc,portPacked({.8f,.2f,.1f,1}),seq==1);checked(d->EndScene(),"x");r[seq]=o.pixels(o.target.Get());}
   orig+=r[0]==r[1];same+=readAsset(std::filesystem::path(df64path::port()/L"reports/overnight")/("sphere_outer_"+std::to_string(step)+".bgra"))==r[1];}
  say("cross-check sphere: port sequence == native SphereRenderer output "+std::to_string(same)+"/2; original sequence == port sequence "+std::to_string(orig)+"/2");check(orig==2,"sphere original composite == diffuse select on D3D9 HAL");}

 std::ostringstream s;s<<"TOTAL "<<total.captures<<" paired captures: stencil mismatching pixels "<<total.stencilMismatch<<" (D3D9 nonzero stencil pixels "<<total.stencilNonzero<<", wrapped "<<total.stencilWrapped<<"), colour max "<<total.colorMax<<", channels>0 "<<total.colorAbove0<<", >1 "<<total.colorAbove1;say(s.str());
 if(!warp){check(total.stencilMismatch==0,"hardware gate: stencil must match exactly");check(total.colorMax==0,"hardware gate: colour exact (measured baseline max 0 on RTX 3090)");}
 say(std::string(warp?"REPORT ":"PASS ")+std::to_string(checks)+" stencil-volume checks ("+device+(warp?", report-only)":", gates: stencil exact, colour exact)"));return 0;
}catch(const std::exception& e){std::cerr<<"FAIL stencil volumes: "<<e.what()<<'\n';return 1;}}
