#include "mod_sky.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <stdexcept>
namespace df64::mod {
namespace {
void check(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod_sky: ")+what);}
V3 norm(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return l>0?V3{v[0]/l,v[1]/l,v[2]/l}:V3{0,1,0};}
// Shared constants (kept identical in the HLSL below).
constexpr float betaR[3]={5.8f,13.5f,33.1f};   // Rayleigh, scaled
constexpr float betaM=4.0f,hR=.01f,hM=.005f,exposure=1.25f;
}
SkyLights collectSkyLights(const render::EnvironmentRegistry& registry){
 SkyLights out;float bestMoon=-1;
 for(const auto& o:registry.order()){if(o->type!=render::EnvObjectType::Planet)continue;const auto* p=static_cast<const render::PlanetObject*>(o.get());
  const auto m=misc::multiply(misc::multiply(misc::rotationMatrix(p->localRotation),misc::translation(p->distance[0],p->distance[1],p->distance[2])),misc::rotationMatrix(p->planetRotation));
  const V3 d=norm({m[12],m[13],m[14]});std::string name=p->xmlName;for(auto& c:name)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  if(name.find("sun")!=std::string::npos){out.sun=d;out.hasSun=true;out.sunIntensity=std::max(.2f,p->intensity);
   out.starRotation=std::atan2(d[1],std::sqrt(d[0]*d[0]+d[2]*d[2])*(d[0]>=0?1.f:-1.f));}
  else if(p->visible&&d[1]>-.05f&&p->intensity>bestMoon){bestMoon=p->intensity;out.moon=d;out.moonIntensity=p->intensity;out.moonColor={std::max(.3f,p->lightColor[0]),std::max(.3f,p->lightColor[1]),std::max(.3f,p->lightColor[2])};}
 }
 return out;}
env::EnvironmentFrame cloudsAndPlanetsOnly(const env::EnvironmentFrame& frame){
 env::EnvironmentFrame f=frame;std::vector<env::SkyDraw> kept;for(const auto& d:frame.sky)if(d.kind==env::SkyDrawKind::Planet)kept.push_back(d);
 f.sky=std::move(kept);f.skyBefore=0;f.skyAfter=0;f.planetDraws=f.sky.size();return f;}
namespace {
float airMass(float mu){mu=std::max(mu,0.f);const float deg=std::acos(std::min(mu,1.f))*57.29578f;return 1.f/(mu+.15f*std::pow(std::max(93.885f-deg,.01f),-1.253f));}
V3 radiance(const V3& d,const V3& s,float intensity,const V3& colour){
 const float mu=std::max(d[1],0.f),cosT=d[0]*s[0]+d[1]*s[1]+d[2]*s[2];
 const float pR=.0596831f*(1+cosT*cosT),g=.76f,pM=.1193662f*(1-g*g)*(1+cosT*cosT)/((2+g*g)*std::pow(1+g*g-2*g*cosT,1.5f));
 const float mv=airMass(mu),ms=airMass(s[1]);const float sunUp=std::clamp((s[1]+.1f)*6.f,0.f,1.f);V3 out{};
 for(int c=0;c<3;++c){const float ext=betaR[c]*hR+betaM*hM;const float tSun=std::exp(-ext*ms);const float inscat=(betaR[c]*hR*pR+betaM*hM*pM)/ext*(1-std::exp(-ext*mv));out[c]=intensity*colour[c]*sunUp*tSun*inscat*20.f;}
 return out;}
}
V3 skyColourCpu(const V3& dir,const SkyLights& l){
 const V3 d=norm(dir);V3 a=radiance(d,l.sun,l.sunIntensity,{1,1,1});const V3 b=radiance(d,l.moon,l.moonIntensity*.04f,l.moonColor);
 const float lum=std::max(1e-3f,(l.tint[0]+l.tint[1]+l.tint[2])/3);V3 out;for(int c=0;c<3;++c){const float base=(c==0?.004f:c==1?.006f:.012f);const float tint=std::min(l.tint[c]/lum,2.f);out[c]=std::pow(1-std::exp(-(a[c]+b[c]+base)*tint*exposure),1/2.2f);}return out;}
V3 fogColourFor(const SkyLights& l,const V3& server){
 V3 sum{0,0,0};for(int k=0;k<8;++k){const float a=k*.785398f;const auto c=skyColourCpu({std::cos(a),.03f,std::sin(a)},l);for(int i=0;i<3;++i)sum[i]+=c[i]/8;}
 return {sum[0]*.3f+server[0]*.7f,sum[1]*.3f+server[1]*.7f,sum[2]*.3f+server[2]*.7f};}

namespace {
const char* skyHlsl=R"HLSL(
cbuffer Sky : register(b0) { row_major float4x4 InvViewProj; float4 Eye; float4 Sun; float4 Moon; float4 MoonColor; float4 Fog; float4 Params; /* time, starRot, cube face, 0 */ float4 Tint; };
Texture2D Stars:register(t0); Texture2D Nebula:register(t1); SamplerState sWrap:register(s0);
static const float3 BetaR=float3(5.8,13.5,33.1); static const float BetaM=4.0, HR=0.01, HM=0.005, Exposure=1.25;
float airMass(float mu){ mu=max(mu,0); float deg=acos(min(mu,1))*57.29578; return 1.0/(mu+0.15*pow(max(93.885-deg,0.01),-1.253)); }
float3 radiance(float3 d,float3 s,float I,float3 col){
 float mu=max(d.y,0), c=dot(d,s); float pR=0.0596831*(1+c*c); float g=0.76; float pM=0.1193662*(1-g*g)*(1+c*c)/((2+g*g)*pow(1+g*g-2*g*c,1.5));
 float3 ext=BetaR*HR+BetaM*HM; float3 tS=exp(-ext*airMass(s.y)); float up=saturate((s.y+0.1)*6);
 return I*col*up*tS*(BetaR*HR*pR+BetaM*HM*pM)/ext*(1-exp(-ext*airMass(mu)))*20;
}
float3 skyLinear(float3 d){ float lum=max(1e-3,dot(Tint.rgb,1.0/3)); float3 t=min(Tint.rgb/lum,2); return (radiance(d,Sun.xyz,Sun.w,1)+radiance(d,Moon.xyz,Moon.w*0.04,MoonColor.rgb)+float3(0.004,0.006,0.012))*t; }
float3 finish(float3 d,float3 L){
 float3 c=pow(1-exp(-L*Exposure),1/2.2);
 float h=exp(-max(d.y,0)*9.0); return lerp(c,Fog.rgb,h*0.85);
}
struct VOut{ float4 pos:SV_Position; float2 ndc:TEXCOORD0; };
VOut VS(uint id:SV_VertexID){ VOut o; float2 p=float2((id<<1)&2,id&2); o.ndc=p*float2(2,-2)+float2(-1,1); o.pos=float4(o.ndc,1,1); return o; }
float3 stars(float3 d){
 float a=Params.y; float ca=cos(a), sa=sin(a); float3 r=float3(d.x, d.y*ca-d.z*sa, d.y*sa+d.z*ca);   // rotate about X with the sun's orbit
 float2 uv=r.xz/(1.0+abs(r.y))*0.5+0.5; uv*= r.y<0 ? 1.3 : 1.0;
 float3 s=Stars.Sample(sWrap,uv*3.0).rgb; float2 cell=floor(uv*3.0*512); float h=frac(sin(dot(cell,float2(12.9898,78.233)))*43758.5453);
 float st=pow(max(s.r,max(s.g*0.8,s.b*0.6)),4)*1.2*(0.8+0.2*sin(Params.x*3.1+h*6.283));
 float3 n=Nebula.Sample(sWrap,uv*0.9+0.1).rgb; float3 neb=n.r*float3(0.25,0.18,0.45)+n.g*float3(0.10,0.22,0.35)+n.b*float3(0.35,0.12,0.20);
 return st*float3(0.95,0.97,1.0)*1.2+neb*0.18;
}
float4 PS(VOut i):SV_Target{
 float4 w=mul(float4(i.ndc,1,1),InvViewProj); float3 d=normalize(w.xyz/w.w-Eye.xyz);
 float3 L=skyLinear(d);
 float night=saturate(1-dot(L,float3(0.3,0.5,0.2))*6)*saturate(d.y*4);
 L+= stars(d)*night*0.35;
 return float4(finish(d,L),1);
}
// cube faces: Params.z = face index
float4 CubePS(VOut i):SV_Target{
 int f=(int)Params.z; float2 n=i.ndc; float3 d;
 if(f==0) d=float3(1,n.y,-n.x); else if(f==1) d=float3(-1,n.y,n.x); else if(f==2) d=float3(n.x,1,-n.y); else if(f==3) d=float3(n.x,-1,n.y); else if(f==4) d=float3(n.x,n.y,1); else d=float3(-n.x,n.y,-1);
 d=normalize(d); float3 c=finish(d,skyLinear(float3(d.x,max(d.y,0.01),d.z)));
 return float4(c,1);   // gamma-encoded like the scene; the water shader linearizes reflections
}
)HLSL";
ComPtr<ID3DBlob> compile(const char* entry,const char* target){ComPtr<ID3DBlob> code,errors;if(FAILED(D3DCompile(skyHlsl,std::strlen(skyHlsl),"mod_sky.hlsl",nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))throw std::runtime_error(std::string("mod_sky shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"?"));return code;}
struct SkyCB {Mat invViewProj;V4 eye,sun,moon,moonColor,fog,params,tint;};
}
struct EnhancedSky11::Impl {
 dx11::Device& device;ComPtr<ID3D11VertexShader> vs;ComPtr<ID3D11PixelShader> ps,cubePs;ComPtr<ID3D11Buffer> cb;ComPtr<ID3D11SamplerState> wrap;
 ComPtr<ID3D11DepthStencilState> noDepth;ComPtr<ID3D11BlendState> opaque;ComPtr<ID3D11RasterizerState> raster;DdsTexture stars,nebula;
 ComPtr<ID3D11Texture2D> cube;ComPtr<ID3D11ShaderResourceView> cubeSrv;std::array<ComPtr<ID3D11RenderTargetView>,6> faces;
 Impl(dx11::Device& d,const EnhancedAssets& a):device(d){auto* dev=d.device();
  auto v=compile("VS","vs_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&vs),"vs");
  auto p=compile("PS","ps_5_0");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps),"ps");
  auto c=compile("CubePS","ps_5_0");check(dev->CreatePixelShader(c->GetBufferPointer(),c->GetBufferSize(),nullptr,&cubePs),"cube ps");
  D3D11_BUFFER_DESC bd{};bd.ByteWidth=(sizeof(SkyCB)+15)/16*16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&cb),"cb");
  D3D11_SAMPLER_DESC s{};s.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;s.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&s,&wrap),"sampler");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;ds.DepthFunc=D3D11_COMPARISON_ALWAYS;check(dev->CreateDepthStencilState(&ds,&noDepth),"depth");
  D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;check(dev->CreateBlendState(&b,&opaque),"blend");
  D3D11_RASTERIZER_DESC r{};r.FillMode=D3D11_FILL_SOLID;r.CullMode=D3D11_CULL_NONE;r.DepthClipEnable=TRUE;check(dev->CreateRasterizerState(&r,&raster),"raster");
  stars=loadDds(d,a.root/L"sky/stars.dds");nebula=loadDds(d,a.root/L"sky/nebula.dds");
  D3D11_TEXTURE2D_DESC t{};t.Width=t.Height=64;t.MipLevels=0;t.ArraySize=6;t.Format=DXGI_FORMAT_R16G16B16A16_FLOAT;t.SampleDesc.Count=1;t.BindFlags=D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE;t.MiscFlags=D3D11_RESOURCE_MISC_TEXTURECUBE|D3D11_RESOURCE_MISC_GENERATE_MIPS;
  check(dev->CreateTexture2D(&t,nullptr,&cube),"cube");check(dev->CreateShaderResourceView(cube.Get(),nullptr,&cubeSrv),"cube srv");
  for(UINT f=0;f<6;++f){D3D11_RENDER_TARGET_VIEW_DESC rv{};rv.Format=t.Format;rv.ViewDimension=D3D11_RTV_DIMENSION_TEXTURE2DARRAY;rv.Texture2DArray.FirstArraySlice=f;rv.Texture2DArray.ArraySize=1;check(dev->CreateRenderTargetView(cube.Get(),&rv,&faces[f]),"face rtv");}}
 void set(ID3D11DeviceContext* c,const SkyCB& v){D3D11_MAPPED_SUBRESOURCE m{};check(c->Map(cb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&m),"map");std::memcpy(m.pData,&v,sizeof v);c->Unmap(cb.Get(),0);}
 void pipeline(ID3D11DeviceContext* c,ID3D11PixelShader* p){const float f[4]{};c->OMSetBlendState(opaque.Get(),f,0xffffffff);c->OMSetDepthStencilState(noDepth.Get(),0);c->RSSetState(raster.Get());c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
  c->VSSetShader(vs.Get(),nullptr,0);c->PSSetShader(p,nullptr,0);ID3D11Buffer* b=cb.Get();c->PSSetConstantBuffers(0,1,&b);ID3D11SamplerState* s=wrap.Get();c->PSSetSamplers(0,1,&s);ID3D11ShaderResourceView* v[2]={stars.view.Get(),nebula.view.Get()};c->PSSetShaderResources(0,2,v);}
 static SkyCB values(const SkyLights& l,const V3& fog,float time){SkyCB v{};v.sun={l.sun[0],l.sun[1],l.sun[2],l.hasSun?l.sunIntensity:0};v.moon={l.moon[0],l.moon[1],l.moon[2],l.moonIntensity};v.moonColor={l.moonColor[0],l.moonColor[1],l.moonColor[2],0};v.fog={fog[0],fog[1],fog[2],0};v.params={time,l.starRotation,0,0};v.tint={l.tint[0],l.tint[1],l.tint[2],0};return v;}
};
EnhancedSky11::EnhancedSky11(dx11::Device& device,EnhancedAssets assets):impl_(std::make_unique<Impl>(device,assets)){}
EnhancedSky11::~EnhancedSky11()=default;
void EnhancedSky11::draw(ID3D11DeviceContext* c,const Mat& viewProjection,const V3& eye,const SkyLights& l,const V3& fog,float time,uint32_t w,uint32_t h){
 auto& m=*impl_;auto v=Impl::values(l,fog,time);v.invViewProj=inverse(viewProjection);v.eye={eye[0],eye[1],eye[2],1};m.set(c,v);
 D3D11_VIEWPORT vp{0,0,float(w),float(h),0,1};c->RSSetViewports(1,&vp);m.pipeline(c,m.ps.Get());c->Draw(3,0);
 ID3D11ShaderResourceView* none[2]{};c->PSSetShaderResources(0,2,none);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);}
ID3D11ShaderResourceView* EnhancedSky11::updateCube(ID3D11DeviceContext* c,const SkyLights& l,const V3& fog,float time){
 auto& m=*impl_;D3D11_VIEWPORT vp{0,0,64,64,0,1};c->RSSetViewports(1,&vp);
 for(UINT f=0;f<6;++f){auto v=Impl::values(l,fog,time);v.params[2]=float(f);m.set(c,v);ID3D11RenderTargetView* rt=m.faces[f].Get();c->OMSetRenderTargets(1,&rt,nullptr);m.pipeline(c,m.cubePs.Get());c->Draw(3,0);}
 c->OMSetRenderTargets(0,nullptr,nullptr);c->GenerateMips(m.cubeSrv.Get());ID3D11ShaderResourceView* none[2]{};c->PSSetShaderResources(0,2,none);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);return m.cubeSrv.Get();}
}
