#include "mod_ocean.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <sstream>
#include <stdexcept>
namespace df64::mod {
namespace {
void check(HRESULT status,const char* what){if(FAILED(status)){std::ostringstream s;s<<"mod_ocean: "<<what<<" (hr 0x"<<std::hex<<static_cast<uint32_t>(status)<<")";throw std::runtime_error(s.str());}}
// ROUND 2 (2026-10-28): a RADIAL grid (kAngular spokes x kRings geometric rings, 0.5 m .. 8 km) centred on the eye: every ring
// shares its vertices with the next, so there are no T-junctions (the concentric square levels of round 1 left hairline cracks that
// showed as dark streaks toward the horizon). The grid follows the eye continuously (the displacement is evaluated at world
// positions, so only the sampling pattern moves, never the surface).
constexpr int kAngular=256,kRings=192;constexpr float kRadiusMin=0.5f,kRadiusMax=8000.f;
const char* oceanHlsl=R"HLSL(
cbuffer Frame : register(b0) {
 row_major float4x4 ViewProj; row_major float4x4 InvViewProj;
 float4 EyeTime; float4 SunDir; float4 SunColor; float4 Ambient; float4 FogColor; float4 FogParams;
 float4 SkyZenith; float4 SkyHorizon; float4 Screen; float4 Wind; float4 Grid; float4 Look;
};
// Grid: x = sea level, y/z = grid origin xz (world), w = eye under the surface (1) ; Look: x = storm, y = amplitude sum, z = underwater eye depth, w = light level
cbuffer Waves : register(b1) { float4 WK[16]; float4 WP[16]; }   // WK: k*dx, k*dz, amp, chop ; WP: phase0, dx, dz, k
Texture2D SceneColor:register(t0); Texture2D<float> SceneDepth:register(t1); TextureCube SkyCube:register(t2);
Texture2D WaveL1:register(t3); Texture2D WaveM1:register(t4); Texture2D FoamOcean:register(t5); Texture2D ShoreFoam:register(t6); Texture2D RampOcean:register(t7);
SamplerState sWrap:register(s0); SamplerState sClamp:register(s1); SamplerState sPoint:register(s2);
// ---- DF Ocean Wave Set v1 (ocean_wave.hpp): the same sum as the CPU, phases precomputed per frame on the CPU ----
float3 Displace(float2 p){
 float3 d=0;
 [unroll] for(int i=0;i<16;++i){ float th=WK[i].x*p.x+WK[i].y*p.y+WP[i].x; float s,c; sincos(th,s,c); d.y+=WK[i].z*c; d.x-=WK[i].w*WP[i].y*s; d.z-=WK[i].w*WP[i].z*s; }
 return d;
}
// derivatives of the displaced surface at the undisplaced grid point: normal + Jacobian (fold = whitecaps)
void Derivs(float2 p,out float3 N,out float J){
 float dXdx=1,dXdz=0,dZdx=0,dZdz=1,dYdx=0,dYdz=0;
 [unroll] for(int i=0;i<16;++i){ float th=WK[i].x*p.x+WK[i].y*p.y+WP[i].x; float s,c; sincos(th,s,c);
  float a=WK[i].z, ch=WK[i].w, kdx=WK[i].x, kdz=WK[i].y, dx=WP[i].y, dz=WP[i].z;
  dYdx-=a*kdx*s; dYdz-=a*kdz*s;
  dXdx-=ch*dx*kdx*c; dXdz-=ch*dx*kdz*c; dZdx-=ch*dz*kdx*c; dZdz-=ch*dz*kdz*c; }
 float3 T=float3(dXdx,dYdx,dZdx), B=float3(dXdz,dYdz,dZdz);
 N=normalize(cross(B,T)); J=dXdx*dZdz-dXdz*dZdx;
}
struct VSIn { float3 pos:POSITION; };
struct PSIn { float4 pos:SV_Position; float3 wpos:TEXCOORD0; float2 gpos:TEXCOORD1; float clipZ:TEXCOORD2; };
PSIn VS(VSIn i){
 PSIn o; float2 g=float2(Grid.y+i.pos.x,Grid.z+i.pos.z);
 float3 d=Displace(g); float3 wp=float3(g.x+d.x,Grid.x+d.y,g.y+d.z);
 o.pos=mul(float4(wp,1),ViewProj); o.wpos=wp; o.gpos=g; o.clipZ=o.pos.z; return o;
}
float3 toLin(float3 c){ return pow(max(c,0),2.2); }
float3 toGam(float3 c){ return pow(saturate(c),1.0/2.2); }
float3 worldAt(float2 uv,float d){ float4 p=mul(float4(uv.x*2-1,1-uv.y*2,d,1),InvViewProj); return p.xyz/p.w; }
float fogFactor(float clipZ){ return saturate(1.0-((clipZ-FogParams.x)/FogParams.w)*FogParams.z); }
float3 applyFog(float3 gammaColour,float clipZ){ return FogColor.w>0.5 ? lerp(FogColor.rgb,gammaColour,fogFactor(clipZ)) : gammaColour; }
float3 skyReflect(float3 r,float rough){
 r.y=abs(r.y)+0.02; r=normalize(r);
 if(SkyZenith.w>0.5) return SkyCube.SampleLevel(sClamp,r,rough*5).rgb;
 float3 hor=SkyHorizon.rgb; if(dot(FogColor.rgb,1)>0.003) hor=lerp(hor,FogColor.rgb,0.6);
 return lerp(hor,SkyZenith.rgb,pow(saturate(r.y),0.5));
}
float3 lightAmount(){ return Ambient.rgb + SunColor.rgb*SunDir.w*saturate(SunDir.y*1.5+0.1)*0.85; }
float luma(float3 c){ return dot(c,float3(0.3,0.59,0.11)); }
float2 rg2(Texture2D t,float2 uv){ return t.Sample(sWrap,uv).rg*2-1; }
float4 PS(PSIn i,bool front:SV_IsFrontFace):SV_Target{
 float t=EyeTime.w; float3 eye=EyeTime.xyz; float3 V=normalize(eye-i.wpos); float dist=distance(eye,i.wpos);
 float3 N; float J; Derivs(i.gpos,N,J);
 // detail ripples (wind-scrolled normal maps), fading with distance
 float detail=saturate(1-dist/220.0); float2 w=Wind.xy*(0.3+0.2*Wind.z);
 float2 r1=rg2(WaveL1,i.wpos.xz*0.045+float2(0.013,0.009)*t+w*t*0.003), r2=rg2(WaveM1,i.wpos.xz*0.21+float2(-0.027,0.019)*t);
 float3 Nd=normalize(float3(r1.x*0.55+r2.x*0.35,1,r1.y*0.55+r2.y*0.35)*float3(1,1,1));
 float dk=0.85*detail*(0.6+0.4*Look.x); N=normalize(float3(N.x+Nd.x*dk,N.y,N.z+Nd.z*dk));
 bool below=Grid.w>0.5; if(below) N=-N;
 float nv=dot(N,V); if(nv<0.04){ N=normalize(N+V*(0.04-nv)); }   // never let the detail normal face away from the eye at grazing angles
 float2 suv=i.pos.xy*Screen.zw; float dScene=SceneDepth.Load(int3(i.pos.xy,0)); bool sky=dScene>=0.99999;
 float3 bed=worldAt(suv,dScene);
 float viewThick= sky ? 80 : max(0,distance(eye,bed)-dist);
 float vertDepth= sky ? 80 : max(0,i.wpos.y-bed.y); vertDepth=min(vertDepth,viewThick);
 float lightK=saturate(luma(lightAmount())/0.85);
 // refraction (scene colour behind the surface, offset by the normal, depth-checked)
 float2 off=N.xz*0.05*saturate(vertDepth*0.6)/max(1,dist*0.08);
 float2 ruv=suv+off; float dR=SceneDepth.SampleLevel(sPoint,ruv,0); if(dR<i.pos.z || any(ruv<0)||any(ruv>1)) ruv=suv;
 float3 refr=toLin(SceneColor.SampleLevel(sClamp,ruv,0).rgb);
 float3 ramp=toLin(RampOcean.SampleLevel(sClamp,float2(0.3+0.7*saturate(vertDepth/9.0),0.5),0).rgb);
 ramp=lerp(luma(ramp).xxx,ramp,lerp(0.45,1,lightK));
 float3 absorb=float3(0.65,0.21,0.14); float3 T=exp(-absorb*viewThick);
 float3 body=ramp*lightAmount()*lerp(0.38,1,lightK);
 refr*=lerp(1,lerp(0.55,0.8,lightK),saturate(vertDepth*0.7));
 float3 under=refr*T+body*(1-T);
 // reflection
 float3 R=reflect(-V,N); float rough=0.05+0.25*Look.x;
 float3 refl=toLin(skyReflect(R,rough))*lerp(0.25,1,lightK);
 float F=min(0.02+0.98*pow(1-saturate(dot(N,V)),5),0.75)*lerp(0.5,1,lightK);
 float3 H=normalize(V+SunDir.xyz); float specPow=lerp(260,90,Look.x); float spec=pow(saturate(dot(N,H)),specPow)*(specPow+8)/25.13*saturate(SunDir.y*4)*1.6;
 float3 c=lerp(under,refl,F)+SunColor.rgb*SunDir.w*spec*0.9;
 // whitecaps: the displacement folds (J < threshold) ; shore foam from the depth difference
 float fold=saturate((0.92-J)/0.35)*(0.6+0.4*Look.x);
 float4 fo=FoamOcean.Sample(sWrap,i.wpos.xz*0.08+w*t*0.004);
 float foam=saturate(fold*fo.r*1.6);
 float zone=1-saturate(vertDepth/0.35);
 if(!sky && zone>0){ float4 sf=ShoreFoam.Sample(sWrap,i.wpos.xz*0.19+Wind.xy*t*0.01); float lines=saturate(sin(vertDepth*18.0-t*1.3)*0.5+0.4); foam=max(foam,saturate(zone*zone*zone*dot(sf.rgb,0.333)*sf.a*0.9*lines)); }
 c=lerp(c,lightAmount()*0.95,foam*(1-0.5*F));
 if(below){ // seen from underneath: the surface is a dim mirror of the water body with a little light from above
  float3 bodyLit=toLin(RampOcean.SampleLevel(sClamp,float2(0.7,0.5),0).rgb)*lightAmount()*0.5;
  c=lerp(bodyLit,refr*0.6,0.35)+SunColor.rgb*SunDir.w*spec*0.3; }
 return float4(applyFog(toGam(c),i.clipZ),1);
}
// ---- underwater fog (full-screen triangle; the scene depth now includes the surface) ----
struct FSIn { float4 pos:SV_Position; float2 uv:TEXCOORD0; };
FSIn FullVS(uint id:SV_VertexID){ FSIn o; float2 p=float2((id<<1)&2,id&2); o.uv=float2(p.x,1-p.y)*0.5; o.pos=float4(p*2-1,0,1); o.pos.y=-o.pos.y; o.uv=float2(p.x*0.5, p.y*0.5); return o; }
float4 UnderPS(FSIn i):SV_Target{
 float d=SceneDepth.Load(int3(i.pos.xy,0)); float3 p=worldAt(i.pos.xy*Screen.zw,d); float dist=d>=0.99999?400:distance(EyeTime.xyz,p);
 float depthK=saturate(Look.z/12.0);
 float3 deep=toLin(RampOcean.SampleLevel(sClamp,float2(0.95,0.5),0).rgb)*lightAmount()*lerp(0.9,0.25,depthK);
 float density=lerp(0.045,0.11,depthK);
 float f=1-exp(-dist*density);
 return float4(toGam(deep),f);
}
)HLSL";
ComPtr<ID3DBlob> compile(const std::string& source,const char* entry,const char* target){
 ComPtr<ID3DBlob> code,errors;const HRESULT hr=D3DCompile(source.data(),source.size(),"mod_ocean.hlsl",nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors);
 if(FAILED(hr))throw std::runtime_error(std::string("mod_ocean shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"compile failed"));return code;}
struct FrameCB {Mat viewProj,invViewProj;V4 eyeTime,sunDir,sunColor,ambient,fogColor,fogParams,skyZenith,skyHorizon,screen,wind,grid,look;};
struct WavesCB {V4 wk[16],wp[16];};
}
struct OceanRenderer11::Impl {
 dx11::Device& device;EnhancedAssets assets;
 ComPtr<ID3D11VertexShader> vs,fullVs;ComPtr<ID3D11PixelShader> ps,underPs;ComPtr<ID3D11InputLayout> layout;
 ComPtr<ID3D11Buffer> frameCb,wavesCb,vb,ib;uint32_t indexCount=0,vertexCount=0;
 ComPtr<ID3D11SamplerState> wrap,clamp,point;ComPtr<ID3D11BlendState> opaque,blend;ComPtr<ID3D11DepthStencilState> depthWrite,depthOff;ComPtr<ID3D11RasterizerState> raster;
 std::map<std::string,DdsTexture> textures;Stats stats;
 Impl(dx11::Device& d,EnhancedAssets a):device(d),assets(std::move(a)){
  auto* dev=device.device();const std::string src=oceanHlsl;
  const auto v=compile(src,"VS","vs_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&vs),"ocean vs");
  const auto p=compile(src,"PS","ps_5_0");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps),"ocean ps");
  const auto fv=compile(src,"FullVS","vs_5_0");check(dev->CreateVertexShader(fv->GetBufferPointer(),fv->GetBufferSize(),nullptr,&fullVs),"ocean full vs");
  const auto up=compile(src,"UnderPS","ps_5_0");check(dev->CreatePixelShader(up->GetBufferPointer(),up->GetBufferSize(),nullptr,&underPs),"ocean under ps");
  const D3D11_INPUT_ELEMENT_DESC el{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0};
  check(dev->CreateInputLayout(&el,1,v->GetBufferPointer(),v->GetBufferSize(),&layout),"ocean layout");
  const auto cb=[&](UINT size,ComPtr<ID3D11Buffer>& out){D3D11_BUFFER_DESC bd{};bd.ByteWidth=(size+15)/16*16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&out),"ocean cb");};
  cb(sizeof(FrameCB),frameCb);cb(sizeof(WavesCB),wavesCb);
  // radial grid (local metres around the eye; the VS adds the eye xz): centre vertex + kRings rings of kAngular vertices
  std::vector<float> verts;std::vector<uint32_t> idx;
  verts.insert(verts.end(),{0.f,0.f,0.f});
  const float ratio=std::pow(kRadiusMax/kRadiusMin,1.f/static_cast<float>(kRings-1));
  for(int r=0;r<kRings;++r){const float rad=kRadiusMin*std::pow(ratio,static_cast<float>(r));
   for(int sp=0;sp<kAngular;++sp){const float ang=static_cast<float>(sp)*6.2831853f/static_cast<float>(kAngular);verts.insert(verts.end(),{rad*std::cos(ang),0.f,rad*std::sin(ang)});}}
  const auto vid=[&](int ring,int spoke){return static_cast<uint32_t>(1+ring*kAngular+((spoke%kAngular)+kAngular)%kAngular);};
  for(int sp=0;sp<kAngular;++sp)idx.insert(idx.end(),{0u,vid(0,sp),vid(0,sp+1)});
  for(int r=0;r+1<kRings;++r)for(int sp=0;sp<kAngular;++sp){const uint32_t i0=vid(r,sp),i1=vid(r,sp+1),i2=vid(r+1,sp),i3=vid(r+1,sp+1);idx.insert(idx.end(),{i0,i2,i1,i1,i2,i3});}
  vertexCount=static_cast<uint32_t>(verts.size()/3);indexCount=static_cast<uint32_t>(idx.size());
  {D3D11_BUFFER_DESC bd{};bd.ByteWidth=static_cast<UINT>(verts.size()*4);bd.Usage=D3D11_USAGE_IMMUTABLE;bd.BindFlags=D3D11_BIND_VERTEX_BUFFER;D3D11_SUBRESOURCE_DATA sd{verts.data(),0,0};check(dev->CreateBuffer(&bd,&sd,&vb),"ocean vb");}
  {D3D11_BUFFER_DESC bd{};bd.ByteWidth=static_cast<UINT>(idx.size()*4);bd.Usage=D3D11_USAGE_IMMUTABLE;bd.BindFlags=D3D11_BIND_INDEX_BUFFER;D3D11_SUBRESOURCE_DATA sd{idx.data(),0,0};check(dev->CreateBuffer(&bd,&sd,&ib),"ocean ib");}
  D3D11_SAMPLER_DESC s{};s.Filter=D3D11_FILTER_ANISOTROPIC;s.MaxAnisotropy=8;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;s.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&s,&wrap),"wrap");
  s.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;s.MaxAnisotropy=1;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;check(dev->CreateSamplerState(&s,&clamp),"clamp");
  s.Filter=D3D11_FILTER_MIN_MAG_MIP_POINT;check(dev->CreateSamplerState(&s,&point),"point");
  D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_RED|D3D11_COLOR_WRITE_ENABLE_GREEN|D3D11_COLOR_WRITE_ENABLE_BLUE;check(dev->CreateBlendState(&b,&opaque),"opaque");
  auto& r=b.RenderTarget[0];r.BlendEnable=TRUE;r.SrcBlend=D3D11_BLEND_SRC_ALPHA;r.DestBlend=D3D11_BLEND_INV_SRC_ALPHA;r.BlendOp=D3D11_BLEND_OP_ADD;r.SrcBlendAlpha=D3D11_BLEND_ONE;r.DestBlendAlpha=D3D11_BLEND_ZERO;r.BlendOpAlpha=D3D11_BLEND_OP_ADD;check(dev->CreateBlendState(&b,&blend),"blend");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=TRUE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;ds.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;check(dev->CreateDepthStencilState(&ds,&depthWrite),"depth write");
  ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;check(dev->CreateDepthStencilState(&ds,&depthOff),"depth off");
  D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;check(dev->CreateRasterizerState(&rs,&raster),"raster");
  for(const char* n:{"wave_large_01_n","wave_med_01_n","foam_ocean","shore_foam","ramp_ocean"})textures[n]=loadDds(device,assets.root/L"water"/(std::string(n)+".dds"));
 }
 template<class T> void upload(ID3D11DeviceContext* c,ID3D11Buffer* b,const T& v){D3D11_MAPPED_SUBRESOURCE m{};check(c->Map(b,0,D3D11_MAP_WRITE_DISCARD,0,&m),"map cb");std::memcpy(m.pData,&v,sizeof v);c->Unmap(b,0);}
 void frameConstants(ID3D11DeviceContext* c,const OceanFrame& fr,bool under,float eyeDepth){
  const auto& frame=fr.water;FrameCB f{};f.viewProj=frame.viewProjection;f.invViewProj=inverse(frame.viewProjection);const auto& e=frame.eye;f.eyeTime={e[0],e[1],e[2],frame.time};
  const auto& s=frame.sunDirection;const float l=std::sqrt(s[0]*s[0]+s[1]*s[1]+s[2]*s[2]);f.sunDir={l>0?s[0]/l:0,l>0?s[1]/l:1,l>0?s[2]/l:0,frame.sunIntensity};
  f.sunColor={frame.sunColor[0],frame.sunColor[1],frame.sunColor[2],0};f.ambient={frame.ambient[0],frame.ambient[1],frame.ambient[2],0};
  f.fogColor={frame.fogColor[0],frame.fogColor[1],frame.fogColor[2],frame.fog?1.f:0.f};f.fogParams=frame.fogParams;if(f.fogParams[3]==0)f.fogParams[3]=1;
  f.skyZenith={frame.skyZenith[0],frame.skyZenith[1],frame.skyZenith[2],frame.skyCube?1.f:0.f};f.skyHorizon={frame.skyHorizon[0],frame.skyHorizon[1],frame.skyHorizon[2],0};
  f.screen={float(frame.scene->width()),float(frame.scene->height()),1.f/frame.scene->width(),1.f/frame.scene->height()};
  f.wind={frame.windDirection[0],frame.windDirection[2],frame.windSpeed,0};
  f.grid={fr.seaLevel,e[0],e[2],under?1.f:0.f};   // radial grid: centred on the eye every frame
  f.look={std::clamp(fr.storm,0.f,1.f),fr.waves?fr.waves->amplitudeSum():0.f,eyeDepth,0};
  upload(c,frameCb.Get(),f);
  WavesCB w{};if(fr.waves){const auto ph=ocean::phasesAt(*fr.waves,fr.waveTime);for(int i=0;i<16;++i){const auto& k=fr.waves->c[size_t(i)];w.wk[i]={k.kdx,k.kdz,k.amp,k.chop};w.wp[i]={ph.p[size_t(i)],k.dx,k.dz,k.k};}}
  upload(c,wavesCb.Get(),w);
  ID3D11Buffer* cbs[]={frameCb.Get(),wavesCb.Get()};c->VSSetConstantBuffers(0,2,cbs);c->PSSetConstantBuffers(0,2,cbs);
  ID3D11SamplerState* ss[]={wrap.Get(),clamp.Get(),point.Get()};c->PSSetSamplers(0,3,ss);c->VSSetSamplers(0,3,ss);
  ID3D11ShaderResourceView* v[8]={frame.scene->colour(),frame.scene->depth(),frame.skyCube,textures["wave_large_01_n"].view.Get(),textures["wave_med_01_n"].view.Get(),textures["foam_ocean"].view.Get(),textures["shore_foam"].view.Get(),textures["ramp_ocean"].view.Get()};
  c->PSSetShaderResources(0,8,v);c->RSSetState(raster.Get());c->GSSetShader(nullptr,nullptr,0);c->HSSetShader(nullptr,nullptr,0);c->DSSetShader(nullptr,nullptr,0);
 }
 void unbind(ID3D11DeviceContext* c){ID3D11ShaderResourceView* none[8]{};c->PSSetShaderResources(0,8,none);const float factor[4]{};c->OMSetBlendState(nullptr,factor,0xffffffff);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);}
};
OceanRenderer11::OceanRenderer11(dx11::Device& device,EnhancedAssets assets):impl_(std::make_unique<Impl>(device,std::move(assets))){}
OceanRenderer11::~OceanRenderer11()=default;
const OceanRenderer11::Stats& OceanRenderer11::stats()const{return impl_->stats;}
bool OceanRenderer11::eyeUnder(const OceanFrame& frame,float flatSeaUnderEye,float& depth){
 depth=0;if(!frame.waves||!ocean::isSeaSurface(flatSeaUnderEye))return false;
 const float surf=flatSeaUnderEye+ocean::heightAt(*frame.waves,frame.waveTime,frame.water.eye[0],frame.water.eye[2]);
 depth=surf-frame.water.eye[1];return depth>0;
}
void OceanRenderer11::draw(ID3D11DeviceContext* c,const OceanFrame& frame){
 if(!frame.water.scene)throw std::runtime_error("mod_ocean: needs the scene colour/depth snapshot (SceneTargets11)");
 if(!frame.waves)return;auto& m=*impl_;
 float depth=0;const bool under=eyeUnder(frame,frame.seaLevel,depth);
 m.frameConstants(c,frame,under,depth);
 const float factor[4]{};c->OMSetBlendState(m.opaque.Get(),factor,0xffffffff);c->OMSetDepthStencilState(m.depthWrite.Get(),0);
 c->IASetInputLayout(m.layout.Get());c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
 ID3D11Buffer* vbs[]={m.vb.Get()};const UINT stride=12,offset=0;c->IASetVertexBuffers(0,1,vbs,&stride,&offset);c->IASetIndexBuffer(m.ib.Get(),DXGI_FORMAT_R32_UINT,0);
 c->VSSetShader(m.vs.Get(),nullptr,0);c->PSSetShader(m.ps.Get(),nullptr,0);c->DrawIndexed(m.indexCount,0,0);
 ++m.stats.draws;m.stats.vertices=m.vertexCount;m.unbind(c);
}
void OceanRenderer11::drawUnderwater(ID3D11DeviceContext* c,const OceanFrame& frame,float eyeDepth){
 if(!frame.water.scene||!frame.waves)return;auto& m=*impl_;
 m.frameConstants(c,frame,true,eyeDepth);
 const float factor[4]{};c->OMSetBlendState(m.blend.Get(),factor,0xffffffff);c->OMSetDepthStencilState(m.depthOff.Get(),0);
 c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->VSSetShader(m.fullVs.Get(),nullptr,0);c->PSSetShader(m.underPs.Get(),nullptr,0);c->Draw(3,0);
 ++m.stats.underwater;m.unbind(c);
}
}
