#include "mod_water.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
namespace df64::mod {
namespace {
void check(HRESULT status,const char* what){if(FAILED(status)){std::ostringstream s;s<<"mod_water: "<<what<<" (hr 0x"<<std::hex<<static_cast<uint32_t>(status)<<")";throw std::runtime_error(s.str());}}
std::string lower(std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}
constexpr float pi=3.14159265358979f;
}

VisualMode visualModeFromConfig(const std::string& value){const auto v=lower(value);return v=="enhanced"||v=="1"||v=="on"||v=="true"||v=="modern"?VisualMode::Enhanced:VisualMode::Classic;}
const char* visualModeName(VisualMode mode){return mode==VisualMode::Enhanced?"enhanced":"classic";}

WaterKind waterKindForEffect(const std::string& effectFile){
 auto e=lower(std::filesystem::path(effectFile).filename().string());
 if(e.size()>4&&e.substr(e.size()-4)==".teq")e.resize(e.size()-4);
 // quality variants (water_coast2/3, waterfall2/3 ...) map to their base effect
 while(!e.empty()&&(e.back()=='2'||e.back()=='3'))e.pop_back();
 if(!e.empty()&&e.back()=='_')e.pop_back();
 if(e=="water_coast")return WaterKind::Coast;if(e=="water_mud")return WaterKind::Mud;if(e=="water_river")return WaterKind::River;
 if(e=="waterfall"||e=="waterfall_old")return WaterKind::Waterfall;if(e=="waterlake")return WaterKind::Lake;if(e=="waterplain")return WaterKind::Plain;
 if(e=="waterwaves_static"||e=="waterwaves_static_instancing")return WaterKind::WavesStatic;if(e=="waverwaves"||e=="waverwaves_instancing")return WaterKind::Surf;
 if(e=="water_moat")return WaterKind::Moat;if(e=="water_swamp")return WaterKind::Swamp;
 return WaterKind::None;
}
const char* waterKindName(WaterKind k){switch(k){case WaterKind::Coast:return "coast";case WaterKind::Mud:return "mud";case WaterKind::River:return "river";case WaterKind::Waterfall:return "waterfall";
 case WaterKind::Lake:return "lake";case WaterKind::Plain:return "plain";case WaterKind::WavesStatic:return "waves_static";case WaterKind::Surf:return "surf";case WaterKind::Moat:return "moat";case WaterKind::Swamp:return "swamp";default:return "none";}}

// ---- visual Gerstner waves (shared by the vertex shader through generated #defines) ----
const std::vector<GerstnerWave>& gerstnerWaves(){
 static const std::vector<GerstnerWave> waves{{.030f,9.0f,.55f,30.f,1.f},{.020f,4.3f,.55f,-50.f,1.f},{.010f,1.9f,.60f,105.f,1.f}};
 return waves;}
float gerstnerVerticalBound(){float s=0;for(const auto& w:gerstnerWaves())s+=w.amplitude;return s;}
float gerstnerHorizontalBound(){float s=0;for(const auto& w:gerstnerWaves())s+=w.amplitude*w.steepness;return s;}
V3 gerstnerDisplacement(float x,float z,float t){
 V3 d{0,0,0};
 for(const auto& w:gerstnerWaves()){const float k=2*pi/w.wavelength,omega=std::sqrt(9.81f*k)*w.speedScale,a=w.directionDegrees*pi/180.f,dx=std::cos(a),dz=std::sin(a);
  const float phase=k*(dx*x+dz*z)-omega*t,c=std::cos(phase),s=std::sin(phase);d[0]+=w.steepness*w.amplitude*dx*c;d[2]+=w.steepness*w.amplitude*dz*c;d[1]+=w.amplitude*s;}
 return d;}

Mat multiply(const Mat& a,const Mat& b){Mat r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){float s=0;for(int k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
Mat inverse(const Mat& m){
 double a[4][8];for(int i=0;i<4;++i){for(int j=0;j<4;++j){a[i][j]=m[i*4+j];a[i][j+4]=i==j;}}
 for(int c=0;c<4;++c){int p=c;for(int r=c+1;r<4;++r)if(std::fabs(a[r][c])>std::fabs(a[p][c]))p=r;if(std::fabs(a[p][c])<1e-12)throw std::runtime_error("mod_water: singular matrix");
  if(p!=c)for(int j=0;j<8;++j)std::swap(a[p][j],a[c][j]);const double d=a[c][c];for(int j=0;j<8;++j)a[c][j]/=d;
  for(int r=0;r<4;++r)if(r!=c){const double f=a[r][c];for(int j=0;j<8;++j)a[r][j]-=f*a[c][j];}}
 Mat r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j)r[i*4+j]=static_cast<float>(a[i][j+4]);return r;}

// ---- DDS (DX10 header) ----
DdsTexture loadDds(dx11::Device& device,const std::filesystem::path& file){
 std::ifstream in(file,std::ios::binary);if(!in)throw std::runtime_error("mod_water: missing enhanced asset "+file.string());
 std::vector<uint8_t> b((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
 const auto u32=[&](size_t o){if(o+4>b.size())throw std::runtime_error("mod_water: truncated DDS "+file.string());uint32_t v;std::memcpy(&v,b.data()+o,4);return v;};
 if(b.size()<148||std::memcmp(b.data(),"DDS ",4)||u32(4)!=124||std::memcmp(b.data()+84,"DX10",4))throw std::runtime_error("mod_water: not a DX10 DDS "+file.string());
 DdsTexture t;t.height=u32(12);t.width=u32(16);t.mips=std::max(1u,u32(28));t.format=static_cast<DXGI_FORMAT>(u32(128));t.arraySize=std::max(1u,u32(140));
 if(u32(132)!=3)throw std::runtime_error("mod_water: DDS is not 2D "+file.string());
 const bool bc=t.format==DXGI_FORMAT_BC1_UNORM||t.format==DXGI_FORMAT_BC1_UNORM_SRGB||t.format==DXGI_FORMAT_BC3_UNORM||t.format==DXGI_FORMAT_BC3_UNORM_SRGB||t.format==DXGI_FORMAT_BC4_UNORM||t.format==DXGI_FORMAT_BC5_UNORM;
 const bool rgba=t.format==DXGI_FORMAT_R8G8B8A8_UNORM_SRGB||t.format==DXGI_FORMAT_R8G8B8A8_UNORM;
 if(!bc&&!rgba)throw std::runtime_error("mod_water: unsupported DDS format "+file.string());
 const uint32_t blockBytes=(t.format==DXGI_FORMAT_BC1_UNORM||t.format==DXGI_FORMAT_BC1_UNORM_SRGB||t.format==DXGI_FORMAT_BC4_UNORM)?8:16;
 std::vector<D3D11_SUBRESOURCE_DATA> init;size_t offset=148;
 for(uint32_t a=0;a<t.arraySize;++a)for(uint32_t m=0;m<t.mips;++m){const uint32_t w=std::max(1u,t.width>>m),h=std::max(1u,t.height>>m);
  const uint32_t pitch=bc?std::max(1u,(w+3)/4)*blockBytes:w*4,rows=bc?std::max(1u,(h+3)/4):h;const size_t size=size_t(pitch)*rows;
  if(offset+size>b.size())throw std::runtime_error("mod_water: DDS payload short "+file.string());init.push_back({b.data()+offset,pitch,0});offset+=size;}
 D3D11_TEXTURE2D_DESC d{};d.Width=t.width;d.Height=t.height;d.MipLevels=t.mips;d.ArraySize=t.arraySize;d.Format=t.format;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
 ComPtr<ID3D11Texture2D> tex;check(device.device()->CreateTexture2D(&d,init.data(),&tex),"DDS texture");
 D3D11_SHADER_RESOURCE_VIEW_DESC v{};v.Format=t.format;
 if(t.arraySize>1){v.ViewDimension=D3D11_SRV_DIMENSION_TEXTURE2DARRAY;v.Texture2DArray.MipLevels=t.mips;v.Texture2DArray.ArraySize=t.arraySize;}else{v.ViewDimension=D3D11_SRV_DIMENSION_TEXTURE2D;v.Texture2D.MipLevels=t.mips;}
 check(device.device()->CreateShaderResourceView(tex.Get(),&v,&t.view),"DDS view");return t;}

std::vector<float> decodePalettizedBmpRow(const std::vector<uint8_t>& b){
 const auto u32=[&](size_t o){if(o+4>b.size())throw std::runtime_error("bmp truncated");uint32_t v;std::memcpy(&v,b.data()+o,4);return v;};
 const auto u16=[&](size_t o){if(o+2>b.size())throw std::runtime_error("bmp truncated");uint16_t v;std::memcpy(&v,b.data()+o,2);return v;};
 if(b.size()<54||b[0]!='B'||b[1]!='M'||u32(14)<40||u16(28)!=8||u32(30)!=0)throw std::runtime_error("not an uncompressed 8-bit palettized BMP");
 const uint32_t pixels=u32(10),width=u32(18),colours=u32(46)?u32(46):256;const size_t palette=14+u32(14);std::vector<float> out;
 for(uint32_t x=0;x<width;++x){const uint8_t i=b.at(pixels+x);if(i>=colours)throw std::runtime_error("bmp index outside palette");out.push_back(b.at(palette+size_t(i)*4+2)/255.f);}   // bottom row, red channel
 return out;}

// ---- scene targets ----
SceneTargets11::SceneTargets11(dx11::Device& device,uint32_t width,uint32_t height):width_(width),height_(height){
 auto* dev=device.device();D3D11_TEXTURE2D_DESC d{};d.Width=width;d.Height=height;d.MipLevels=d.ArraySize=1;d.Format=DXGI_FORMAT_R24G8_TYPELESS;d.SampleDesc.Count=1;d.BindFlags=D3D11_BIND_DEPTH_STENCIL;
 check(dev->CreateTexture2D(&d,nullptr,&depth_),"scene depth");D3D11_DEPTH_STENCIL_VIEW_DESC dv{};dv.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dv.ViewDimension=D3D11_DSV_DIMENSION_TEXTURE2D;check(dev->CreateDepthStencilView(depth_.Get(),&dv,&dsv_),"scene dsv");
 d.BindFlags=D3D11_BIND_SHADER_RESOURCE;check(dev->CreateTexture2D(&d,nullptr,&depthCopy_),"scene depth copy");
 D3D11_SHADER_RESOURCE_VIEW_DESC sv{};sv.Format=DXGI_FORMAT_R24_UNORM_X8_TYPELESS;sv.ViewDimension=D3D11_SRV_DIMENSION_TEXTURE2D;sv.Texture2D.MipLevels=1;check(dev->CreateShaderResourceView(depthCopy_.Get(),&sv,&depthSrv_),"scene depth srv");
 d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;check(dev->CreateTexture2D(&d,nullptr,&colourCopy_),"scene colour copy");check(dev->CreateShaderResourceView(colourCopy_.Get(),nullptr,&colourSrv_),"scene colour srv");}
void SceneTargets11::resolve(ID3D11DeviceContext* context,ID3D11RenderTargetView* colour){
 ComPtr<ID3D11Resource> source;colour->GetResource(&source);ComPtr<ID3D11Texture2D> texture;check(source.As(&texture),"colour target is not a 2D texture");
 D3D11_TEXTURE2D_DESC d{};texture->GetDesc(&d);if(d.Width!=width_||d.Height!=height_||d.Format!=DXGI_FORMAT_B8G8R8A8_UNORM||d.SampleDesc.Count!=1)throw std::runtime_error("mod_water: scene colour target must be single-sample B8G8R8A8 of the same size");
 context->CopyResource(colourCopy_.Get(),texture.Get());context->CopyResource(depthCopy_.Get(),depth_.Get());}
void SceneTargets11::resolveFrom(ID3D11DeviceContext* context,ID3D11RenderTargetView* colour,ID3D11DepthStencilView* depth){
 if(!colour||!depth)throw std::runtime_error("mod_water: resolveFrom needs the bound colour and depth targets");
 ComPtr<ID3D11Resource> source;colour->GetResource(&source);ComPtr<ID3D11Texture2D> texture;check(source.As(&texture),"colour target is not a 2D texture");
 D3D11_TEXTURE2D_DESC d{};texture->GetDesc(&d);if(d.Width!=width_||d.Height!=height_||d.SampleDesc.Count!=1)throw std::runtime_error("mod_water: scene colour target must be single-sample of the snapshot size");
 if(d.Format!=colourFormat_){ComPtr<ID3D11Device> dev;context->GetDevice(&dev);D3D11_TEXTURE2D_DESC c{};c.Width=width_;c.Height=height_;c.MipLevels=c.ArraySize=1;c.Format=d.Format;c.SampleDesc.Count=1;c.BindFlags=D3D11_BIND_SHADER_RESOURCE;
  colourCopy_.Reset();colourSrv_.Reset();check(dev->CreateTexture2D(&c,nullptr,&colourCopy_),"scene colour copy");check(dev->CreateShaderResourceView(colourCopy_.Get(),nullptr,&colourSrv_),"scene colour srv");colourFormat_=d.Format;}
 ComPtr<ID3D11Resource> depthSource;depth->GetResource(&depthSource);
 context->CopyResource(colourCopy_.Get(),texture.Get());context->CopyResource(depthCopy_.Get(),depthSource.Get());}

// ---- shaders ----
namespace {
const char* waterHlsl=R"HLSL(
cbuffer Frame : register(b0) {
 row_major float4x4 ViewProj; row_major float4x4 InvViewProj;
 float4 EyeTime; float4 SunDir; float4 SunColor; float4 Ambient; float4 FogColor; float4 FogParams;
 float4 SkyZenith; float4 SkyHorizon; float4 Screen; float4 Wind; float4 CamRight; float4 CamUp;
};
cbuffer Object : register(b1) {
 row_major float4x4 World;
 float4 KindA;   // kind id, normal strength, tiling (1/m), flow speed
 float4 Absorb;  // per-metre absorption rgb, ramp index
 float4 KindB;   // ramp depth, foam depth, foam strength, refraction
 float4 KindC;   // reflectivity, spec power, displace, has original layer
 float4 MistA;   // centre xyz, radius
 float4 MistB;   // height, quads, seed, 0
 float4 Body;    // per-kind body colour (linear rgb, replaces the depth ramp by .w): mud/moat/swamp keep their murk
 float4 KindD;   // reflection roughness bias, foam tint by body, unused, minimum optical depth (m)
};
Texture2D SceneColor:register(t0); Texture2D<float> SceneDepth:register(t1); TextureCube SkyCube:register(t2);
Texture2D WaveL1:register(t3); Texture2D WaveL3:register(t4); Texture2D WaveM1:register(t5); Texture2D WaveM5:register(t6);
Texture2D ShoreFoam:register(t7); Texture2D Bubbles:register(t8); Texture2D FoamOcean:register(t9); Texture2DArray Caustics:register(t10);
Texture2D RampOcean:register(t11); Texture2D RampLake:register(t12); Texture2D RampMurky:register(t13); Texture2D Variation:register(t14);
Texture2D RiverN:register(t15); Texture2D RiverFoamD:register(t16); Texture2D RiverFoamM:register(t17); Texture2D RiverFoamN:register(t18); Texture2D OriginalLayer:register(t19);
SamplerState sWrap:register(s0); SamplerState sClamp:register(s1); SamplerState sPoint:register(s2);
#define K_COAST 1
#define K_MUD 2
#define K_RIVER 3
#define K_WATERFALL 4
#define K_LAKE 5
#define K_PLAIN 6
#define K_STATIC 7
#define K_SURF 8
#define K_MOAT 9
#define K_SWAMP 10
static const float4 GWaves[3] = { GW0, GW1, GW2 };   // amplitude, wavelength, steepness, direction (rad)
float3 Gerstner(float2 xz, float t){
 float3 d = 0;
 [unroll] for(int i=0;i<3;++i){ float4 w=GWaves[i]; float k=6.2831853/w.y; float om=sqrt(9.81*k); float2 D=float2(cos(w.w),sin(w.w));
  float ph=k*dot(D,xz)-om*t; float c=cos(ph), s=sin(ph); d.xz += w.z*w.x*D*c; d.y += w.x*s; }
 return d;
}
struct VSIn { float3 pos:POSITION;
#if HAS_NORMAL
 float3 nrm:NORMAL;
#endif
 float2 uv:TEXCOORD0;
#if HAS_COLOR
 float4 col:COLOR0;
#endif
};
struct PSIn { float4 pos:SV_Position; float3 wpos:TEXCOORD0; float3 wnrm:TEXCOORD1; float2 uv:TEXCOORD2; float4 col:TEXCOORD3; float clipZ:TEXCOORD4; };
PSIn VS(VSIn i){
 PSIn o; float3 wp=mul(float4(i.pos,1),World).xyz;
#if HAS_NORMAL
 float3 n=mul(i.nrm,(float3x3)World); n = dot(n,n)>1e-12 ? normalize(n) : float3(0,1,0);
#else
 float3 n=float3(0,1,0);
#endif
 if(KindC.z>0.5 && abs(n.y)>0.7) wp += Gerstner(wp.xz, EyeTime.w);
 o.pos=mul(float4(wp,1),ViewProj); o.wpos=wp; o.wnrm=n; o.uv=i.uv;
#if HAS_COLOR
 o.col=i.col;
#else
 o.col=1;
#endif
 o.clipZ=o.pos.z; return o;
}
float3 toLin(float3 c){ return pow(max(c,0),2.2); }
float3 toGam(float3 c){ return pow(saturate(c),1.0/2.2); }
float3 worldAt(float2 uv,float d){ float4 p=mul(float4(uv.x*2-1,1-uv.y*2,d,1),InvViewProj); return p.xyz/p.w; }
float2 rg2(Texture2D t,float2 uv){ return t.Sample(sWrap,uv).rg*2-1; }
float3 planarNormal(float2 xz,float t,float strength,float tiling,float dist){
 float2 w=Wind.xy*(0.35+Wind.z);
 float2 a=rg2(WaveL1, xz*tiling*0.45 + float2(0.011,0.007)*t + w*t*0.004);
 float2 b=rg2(WaveL3, xz*tiling*0.62 + float2(-0.009,0.012)*t);
 float2 c=rg2(WaveM1, xz*tiling*1.9 + float2(0.021,-0.017)*t);
 float2 e=rg2(WaveM5, xz*tiling*3.7 + float2(-0.031,-0.024)*t);
 float detail=saturate(1-dist/150.0);
 float2 s=(a*0.9+b*0.7+(c*0.45+e*0.3)*detail)*strength*(0.55+0.45*detail);
 return normalize(float3(s.x,1,s.y));
}
float3x3 cotangent(float3 n,float3 p,float2 uv){
 float3 dp1=ddx(p),dp2=ddy(p); float2 du1=ddx(uv),du2=ddy(uv);
 float3 d2p=cross(dp2,n),d1p=cross(n,dp1); float3 T=d2p*du1.x+d1p*du2.x; float3 B=d2p*du1.y+d1p*du2.y;
 float m=max(dot(T,T),dot(B,B)); float inv= m>1e-20 ? rsqrt(m) : 0; return float3x3(T*inv,B*inv,n);
}
float fogFactor(float clipZ){ return saturate(1.0-((clipZ-FogParams.x)/FogParams.w)*FogParams.z); }
float3 applyFog(float3 gammaColour,float clipZ){ return FogColor.w>0.5 ? lerp(FogColor.rgb,gammaColour,fogFactor(clipZ)) : gammaColour; }
float3 skyReflect(float3 r,float rough){
 r.y=abs(r.y)+0.02; r=normalize(r);
 if(SkyZenith.w>0.5) return SkyCube.SampleLevel(sClamp,r,rough*5).rgb;
 float3 hor=SkyHorizon.rgb; if(dot(FogColor.rgb,1)>0.003) hor=lerp(hor,FogColor.rgb,0.6);   // classic sky = fog-coloured dome
 return lerp(hor,SkyZenith.rgb,pow(saturate(r.y),0.5));
}
float3 lightAmount(){ return Ambient.rgb + SunColor.rgb*SunDir.w*saturate(SunDir.y*1.5+0.1)*0.85; }
float luma(float3 c){ return dot(c,float3(0.3,0.59,0.11)); }
// Warm (dusk/dawn) grade from the fog colour the frame carries (server fog hue, also what mod_sky grades with):
// 0 for the neutral/blue day and night fogs, 1 for a saturated orange fog. The server keeps the sun high at "dusk";
// only the colours say it is evening, so this is the only reliable signal.
float warmth(){ float3 f=FogColor.rgb; float l=max(dot(f,1.0/3),1e-3); return saturate(((f.r-f.b)/l-0.15)*1.4); }
// Scene light level 0..1 relative to a clear noon (light amount luminance, damped for the warm evening grade):
// drives the scatter (body colour) and sky-reflection strength so dusk and night water is not brighter than its banks.
float sceneLight(){ return saturate(luma(lightAmount())/0.85)*(1-0.6*warmth()); }
float3 rampColour(float u){
 float2 uv=float2(0.3+0.7*saturate(u),0.5);
 if(Absorb.w<0.5) return RampOcean.SampleLevel(sClamp,uv,0).rgb;
 if(Absorb.w<1.5) return RampLake.SampleLevel(sClamp,uv,0).rgb;
 return RampMurky.SampleLevel(sClamp,uv,0).rgb;
}
float causticsAt(float2 xz,float t){
 float f=t*14.0; float f0=floor(f); float a=frac(f);
 float c1=lerp(Caustics.Sample(sWrap,float3(xz*0.17,fmod(f0,16))).r,Caustics.Sample(sWrap,float3(xz*0.17,fmod(f0+1,16))).r,a);
 float c2=lerp(Caustics.Sample(sWrap,float3(xz*0.11+0.37,fmod(f0+7,16))).r,Caustics.Sample(sWrap,float3(xz*0.11+0.37,fmod(f0+8,16))).r,a);
 return saturate((min(c1,c2)-0.48)*2.6);
}
// screen-space reflection against the opaque snapshot. Returns a CONFIDENCE (0..1) instead of a hit/miss switch:
// screen-edge fade, ray-length fade, roughness fade and a fade for rays heading back toward the camera,
// so a tiny camera move can only slide the blend, never flip a pixel between the scene and the fallback.
bool ssr(float3 p,float3 r,float rough,out float2 hit,out float conf){
 hit=0; conf=0; float t=0.6; float3 e=EyeTime.xyz;
 float roughF=1-saturate(rough*2.5); if(roughF<=0) return false;
 [loop] for(int i=0;i<20;++i){
  float3 q=p+r*t; float4 c=mul(float4(q,1),ViewProj); if(c.w<=0.05) break;
  float2 uv=float2(c.x/c.w*0.5+0.5,0.5-c.y/c.w*0.5); if(any(uv<0)||any(uv>1)) break;
  float d=SceneDepth.SampleLevel(sPoint,uv,0); if(d<0.99999){
   float3 s=worldAt(uv,d); float ds=distance(e,s), dq=distance(e,q); float th=0.6+t*0.25;
   if(dq>ds && dq-ds<th){
    hit=uv;
    float2 edge=smoothstep(0,0.15,uv)*smoothstep(0,0.15,1-uv);
    float lenF=1-smoothstep(0.45,1.0,i/20.0);
    float away=saturate(dot(r,normalize(q-e))*2.0+0.6);
    conf=edge.x*edge.y*lenF*away*roughF; return conf>0; } }
  t*=1.32;
 }
 return false;
}
)HLSL" R"HLSL(
struct Surface { float3 colour; float alpha; };
Surface shadeSurface(PSIn i,bool front){
 int kind=(int)KindA.x; float t=EyeTime.w; float3 eye=EyeTime.xyz; float3 V=normalize(eye-i.wpos);
 float2 suv=i.pos.xy*Screen.zw; float dScene=SceneDepth.Load(int3(i.pos.xy,0)); bool sky=dScene>=0.99999;
 float3 bed=worldAt(suv,dScene);
 float viewThick= sky ? 60 : max(0,distance(eye,bed)-distance(eye,i.wpos));
 float vertDepth= sky ? 60 : max(0,i.wpos.y-bed.y);
 vertDepth=min(vertDepth,viewThick);
 float3 N;
 float3 nUp = i.wnrm.y<0 ? -i.wnrm : i.wnrm;
 if(kind==K_RIVER){
  float3x3 tbn=cotangent(nUp,i.wpos,i.uv);
  float2 f1=i.uv*KindA.z - float2(0,t*KindA.w), f2=i.uv*KindA.z*1.7 - float2(0.31,t*KindA.w*1.47);
  float2 r1=rg2(RiverN,f1), r2=rg2(RiverN,f2);
  float2 s=(r1*0.6+r2*0.4)*KindA.y;
  float3 nT=normalize(float3(s.x,s.y,1));
  N=mul(nT,tbn); N= dot(N,N)>1e-8 ? normalize(N) : nUp; if(!(dot(N,nUp)>0.2)) N=nUp;
  float3 ripple=planarNormal(i.wpos.xz,t,0.35,0.5,distance(eye,i.wpos)); N=normalize(N+float3(ripple.x,0,ripple.z));
 } else {
  N=planarNormal(i.wpos.xz,t,KindA.y,KindA.z,distance(eye,i.wpos));
  if(nUp.y<0.9){ float3x3 tbn=cotangent(nUp,i.wpos,i.wpos.xz); N=normalize(mul(float3(N.x,N.z,N.y),tbn)); }
 }
 // refraction with depth check
 float2 off=N.xz*KindB.w*saturate(vertDepth*0.6)/max(1,distance(eye,i.wpos)*0.08);
 float2 ruv=suv+off; float dR=SceneDepth.SampleLevel(sPoint,ruv,0); if(dR<i.pos.z || any(ruv<0)||any(ruv>1)) ruv=suv;
 float3 refr=toLin(SceneColor.SampleLevel(sClamp,ruv,0).rgb);
 float3 bedR=worldAt(ruv,SceneDepth.SampleLevel(sPoint,ruv,0));
 float L=SunDir.w*saturate(SunDir.y*1.4);
 if(!sky && vertDepth<10){ float c=causticsAt(bedR.xz+N.xz*0.3,t); refr*=1+c*L*0.8*exp(-vertDepth*0.35)*saturate(vertDepth*2.5); }
 float lightK=sceneLight(), warm=warmth();
 float3 ramp=toLin(rampColour(vertDepth/max(KindB.x,0.01)));
 ramp=lerp(luma(ramp).xxx,ramp,lerp(0.45,1,lightK));                 // scatter loses its colour as the light drops
 float3 tint=lerp(ramp,Body.rgb,Body.w);                                // murky kinds: own body colour
 // KindD.w: minimum optical depth (shallow pools/mud stay coloured)
 float3 T=exp(-Absorb.rgb*max(viewThick,KindD.w));
 float3 body=tint*lightAmount()*lerp(0.38,1,lightK);
 float3 fogHue=toLin(FogColor.rgb)/max(luma(toLin(FogColor.rgb)),1e-3);
 body=lerp(body,luma(body)*fogHue,warm*0.35*(1-Body.w*0.6));          // evening: water body takes the warm air colour
 refr*=lerp(1,lerp(0.55,0.8,lightK),saturate(vertDepth*0.7));
 float3 under=refr*T+body*(1-T);
 // reflection: stable environment (sky cube, or the frame's sky/fog colours) with SSR blended on top by confidence;
 // the SSR ray follows the unperturbed surface (camera-stable, ripple-stable); ripples only distort the hit lookup
 float3 R=reflect(-V,N); float rough=saturate(1.0/sqrt(max(KindC.y,1))+KindD.x);
 float3 refl=toLin(skyReflect(R,rough))*lerp(0.25,1,lightK);
 float2 huv; float conf; float3 Rs=reflect(-V,nUp.y>0.9?float3(0,1,0):nUp);
 if(ssr(i.wpos,normalize(float3(Rs.x,abs(Rs.y)+0.02,Rs.z)),rough,huv,conf)){
  float2 wob=(N.xz-nUp.xz)*float2(0.06,-0.06)/max(1,distance(eye,i.wpos)*0.05);   // ripples distort the stable hit, they do not move it
  refl=lerp(refl,toLin(SceneColor.SampleLevel(sClamp,saturate(huv+wob),0).rgb),conf*0.85); }
 // grazing reflectance capped (wind-roughened surface) and damped with the scene light: dusk/night water stays darker than its sky
 float F=min(0.02+0.98*pow(1-saturate(dot(N,V)),5),0.7)*KindC.x*lerp(0.5,1,lightK);
 float3 H=normalize(V+SunDir.xyz); float spec=pow(saturate(dot(N,H)),KindC.y)*(KindC.y+8)/25.13*saturate(SunDir.y*4);
 float3 c=lerp(under,refl,F)+SunColor.rgb*SunDir.w*spec*0.9*(1-KindD.x);
 // shore foam from depth difference
 float zone=1-saturate(vertDepth/max(KindB.y,0.01));
 if(KindB.z>0 && zone>0){
  float2 fuv=i.wpos.xz*0.19+Wind.xy*t*0.01; float4 sf=ShoreFoam.Sample(sWrap,fuv); float4 bb=Bubbles.Sample(sWrap,i.wpos.xz*0.37-float2(0.013,0.02)*t);
  float var=Variation.Sample(sWrap,i.wpos.xz*0.013).r;
  float lines=saturate(sin(vertDepth/max(KindB.y,0.01)*9.0-t*1.3+var*6)*0.5+0.55);
  float foam=saturate(zone*zone*(dot(sf.rgb,0.333)*sf.a*1.5*lines+bb.r*0.5)*KindB.z*(0.6+var*0.8));
  float3 la=lightAmount(); float3 fc=lerp(la,dot(la,0.3333),0.7)*0.95*lerp(0.55,1,lightK);
  fc=lerp(fc,Body.rgb*la*3.0,KindD.y);                                   // mud scum, not white surf
  c=lerp(c,fc,foam);
 }
 if(kind==K_RIVER){
  float2 f1=i.uv*KindA.z*0.8-float2(0,t*KindA.w*1.1); float4 fd=RiverFoamD.Sample(sWrap,f1); float4 fm=RiverFoamM.Sample(sWrap,f1*0.7);
  float rf=saturate(fd.a*fm.g*0.3*zone);
  float3 la=lightAmount(); c=lerp(c,lerp(la,dot(la,0.3333),0.7)*0.9,rf);
 }
 Surface s; s.colour=c; s.alpha= sky ? 1 : saturate(vertDepth/0.07);
 return s;
}
float4 PS(PSIn i, bool front:SV_IsFrontFace):SV_Target{
 int kind=(int)KindA.x; float t=EyeTime.w;
 float3 colour; float alpha=1;
 if(kind==K_WATERFALL){
  float3 nUp=normalize(i.wnrm); float3 V=normalize(EyeTime.xyz-i.wpos); if(dot(nUp,V)<0) nUp=-nUp;
  float2 u1=i.uv*float2(1.6,1.0)-float2(0,t*1.0), u2=i.uv*float2(2.3,1.4)-float2(0.37,t*1.47);
  float4 a=RiverFoamD.Sample(sWrap,u1), b=RiverFoamD.Sample(sWrap,u2);
  float streak=saturate(a.a*0.6+b.a*0.6);
  float3x3 tbn=cotangent(nUp,i.wpos,i.uv); float2 nn=rg2(RiverFoamN,u1)*0.8+rg2(RiverFoamN,u2)*0.5; float3 N=normalize(mul(normalize(float3(nn,1)),tbn));
  float3 base=lerp(toLin(float3(0.36,0.46,0.48)),toLin(a.rgb*0.5+b.rgb*0.5),streak);
  if(KindC.w>0.5) base*=lerp(1,toLin(OriginalLayer.Sample(sWrap,u1).rgb)*1.6,0.35);
  float diff=saturate(abs(dot(N,SunDir.xyz)))*0.5+0.5;
  float3 H=normalize(V+SunDir.xyz); float spec=pow(saturate(dot(N,H)),60)*saturate(SunDir.y*4)*0.6;
  colour=base*(Ambient.rgb+SunColor.rgb*SunDir.w*diff*0.8)+SunColor.rgb*SunDir.w*spec;
  float d=SceneDepth.Load(int3(i.pos.xy,0)); float soft= d>=0.99999 ? 1 : saturate((distance(EyeTime.xyz,worldAt(i.pos.xy*Screen.zw,d))-distance(EyeTime.xyz,i.wpos))/0.25);
  alpha=saturate(0.5+streak*0.45)*saturate(i.col.r*1.5)*soft;
 } else if(kind==K_SURF){
  float2 u1=i.uv+float2(0,frac(t*0.12)), u2=i.uv*float2(1.7,1.0)+float2(0.21,frac(t*0.19));
  float4 f1=FoamOcean.Sample(sWrap,u1*float2(2,1)); float4 f2=ShoreFoam.Sample(sWrap,u2);
  float foam=saturate(dot(f1.rgb,0.333)*f1.a*0.9+dot(f2.rgb,0.333)*f2.a*0.8);
  colour=lightAmount()*lerp(0.75,1.0,foam)*lerp(0.6,1,sceneLight());
  float d=SceneDepth.Load(int3(i.pos.xy,0)); float soft= d>=0.99999 ? 1 : saturate((distance(EyeTime.xyz,worldAt(i.pos.xy*Screen.zw,d))-distance(EyeTime.xyz,i.wpos))/0.3);
  alpha=saturate(i.col.g*1.2)*saturate(foam*1.4)*soft*0.9;
 } else {
  Surface s=shadeSurface(i,front);
  float3 behind=toLin(SceneColor.Load(int3(i.pos.xy,0)).rgb);
  colour=lerp(behind,s.colour,s.alpha);
 }
 return float4(applyFog(toGam(colour),i.clipZ),alpha);
}
// ---- waterfall mist: camera-facing soft billboards generated from SV_VertexID ----
struct MistOut { float4 pos:SV_Position; float2 uv:TEXCOORD0; float3 wpos:TEXCOORD1; float fade:TEXCOORD2; float clipZ:TEXCOORD3; };
float hash(float n){ return frac(sin(n*12.9898+MistB.z)*43758.5453); }
MistOut MistVS(uint id:SV_VertexID){
 uint q=id/6, k=id%6; static const float2 corner[6]={float2(-1,-1),float2(-1,1),float2(1,1),float2(-1,-1),float2(1,1),float2(1,-1)};
 float phase=frac(EyeTime.w*0.11+hash(q));
 float ang=hash(q+17.0)*6.2831853; float rad=MistA.w*(0.25+0.75*hash(q+31.0));
 float3 c=MistA.xyz+float3(cos(ang)*rad,phase*MistB.x,sin(ang)*rad);
 float size=MistA.w*(0.55+phase*0.9);
 float2 cr=corner[k];
 float3 p=c+(CamRight.xyz*cr.x+CamUp.xyz*cr.y)*size;
 MistOut o; o.pos=mul(float4(p,1),ViewProj); o.uv=cr*0.5+0.5; o.wpos=p; o.fade=sin(phase*3.14159); o.clipZ=o.pos.z; return o;
}
float4 MistPS(MistOut i):SV_Target{
 float2 d=i.uv*2-1; float r=saturate(1-dot(d,d));
 float n=Variation.Sample(sWrap,i.uv*0.6+float2(EyeTime.w*0.02,MistB.z)).r;
 float n2=FoamOcean.Sample(sWrap,i.uv*0.8-float2(0,EyeTime.w*0.05)).r;
 float dz=SceneDepth.Load(int3(i.pos.xy,0)); float soft= dz>=0.99999 ? 1 : saturate((distance(EyeTime.xyz,worldAt(i.pos.xy*Screen.zw,dz))-distance(EyeTime.xyz,i.wpos))/1.2);
 float a=r*r*(0.45+n*0.55)*(0.6+n2*0.4)*i.fade*soft*0.42;
 float3 c=toGam(lightAmount()*1.05);
 return float4(applyFog(c,i.clipZ),a);
}
)HLSL";

ComPtr<ID3DBlob> compile(const std::string& source,const char* entry,const char* target,const std::vector<D3D_SHADER_MACRO>& macros){
 ComPtr<ID3DBlob> code,errors;const HRESULT hr=D3DCompile(source.data(),source.size(),"mod_water.hlsl",macros.data(),nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors);
 if(FAILED(hr))throw std::runtime_error(std::string("mod_water shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"compile failed"));return code;}
struct FrameCB {Mat viewProj,invViewProj;V4 eyeTime,sunDir,sunColor,ambient,fogColor,fogParams,skyZenith,skyHorizon,screen,wind,camRight,camUp;};
struct ObjectCB {Mat world;V4 kindA,absorb,kindB,kindC,mistA,mistB,body,kindD;};
struct KindParams {float id,normal,tiling,flow;V3 absorb;float ramp;float rampDepth,foamDepth,foamStrength,refraction;float reflectivity,specPower,displace;};
KindParams paramsFor(WaterKind k){
 switch(k){
 case WaterKind::Coast:      return {1,.55f,.06f,0,{.65f,.21f,.14f},0,9.f,.45f,.65f,.045f,1.f,700.f,1};
 case WaterKind::Mud:        return {2,.22f,.07f,0,{5.5f,6.f,5.5f},2,2.5f,.5f,.3f,.012f,.1f,300.f,1};
 case WaterKind::River:      return {3,.6f,1.f,.12f,{.65f,.22f,.16f},1,4.f,.35f,.5f,.04f,.9f,500.f,0};
 case WaterKind::Waterfall:  return {4,1,1,1,{0,0,0},1,1,0,0,0,1,60.f,0};
 case WaterKind::Lake:       return {5,.45f,.07f,0,{.5f,.15f,.1f},1,6.f,1.f,.8f,.04f,1.f,700.f,1};
 case WaterKind::Plain:      return {6,.4f,.08f,0,{.5f,.15f,.1f},1,6.f,1.f,.7f,.04f,1.f,700.f,1};
 case WaterKind::WavesStatic:return {7,.6f,.12f,0,{1.7f,.5f,.62f},1,3.f,.12f,0.f,.04f,.3f,500.f,0};
 case WaterKind::Surf:       return {8,1,1,0,{0,0,0},0,1,0,1,0,1,60.f,0};
 case WaterKind::Moat:       return {9,.35f,.07f,0,{1.1f,.9f,.75f},2,3.f,.6f,.4f,.025f,.5f,450.f,1};
 case WaterKind::Swamp:      return {10,.2f,.06f,0,{4.f,3.5f,4.5f},2,2.f,.5f,.3f,.012f,.12f,200.f,1};
 default:throw std::runtime_error("mod_water: draw of a non-water kind");}}
// Per-kind look on top of KindParams: body colour (linear, weight replaces the depth ramp), reflection roughness bias,
// foam tinted by the body (scum), (unused), minimum optical depth.
// Mud: the original water_mud is an opaque purple-brown sheet; keep that murk (body ~ classic mud at day light).
struct KindLook {V4 body;V4 kindD;};
KindLook lookFor(WaterKind k){
 switch(k){
 case WaterKind::Mud:   return {{.020f,.0125f,.0165f,1.f},{.35f,.85f,1.f,.8f}};
 case WaterKind::Swamp: return {{.016f,.019f,.009f,1.f},{.35f,.85f,1.f,.8f}};
 case WaterKind::WavesStatic: return {{.010f,.045f,.036f,1.f},{0,0,1.f,1.2f}};   // fountains/pools: classic teal-green, not milky
 case WaterKind::Moat:  return {{.020f,.026f,.018f,.75f},{.2f,.5f,1.f,0}};
 default:               return {{0,0,0,0},{0,0,1.f,0}};}}
}

struct WaterRenderer11::Impl {
 dx11::Device& device;EnhancedAssets assets;
 struct Variant {ComPtr<ID3D11VertexShader> vs;ComPtr<ID3DBlob> code;};
 std::map<int,Variant> variants;ComPtr<ID3D11PixelShader> ps,mistPs;ComPtr<ID3D11VertexShader> mistVs;
 ComPtr<ID3D11Buffer> frameCb,objectCb;ComPtr<ID3D11SamplerState> wrap,clamp,point;
 ComPtr<ID3D11BlendState> opaque,blend;ComPtr<ID3D11DepthStencilState> depthWrite,depthRead;ComPtr<ID3D11RasterizerState> raster;
 std::map<std::string,DdsTexture> textures;
 std::map<std::pair<const render::MeshData*,int>,ComPtr<ID3D11InputLayout>> layouts;
 std::map<std::pair<const render::MeshData*,uint32_t>,std::pair<V4,float>> mistBounds;
 std::vector<Item> deferred,mist;WaterFrame frame;Stats stats;std::string source;bool begun=false;
 Impl(dx11::Device& d,EnhancedAssets a):device(d),assets(std::move(a)){
  std::ostringstream pre;pre.precision(9);const auto& w=gerstnerWaves();if(w.size()!=3)throw std::runtime_error("mod_water: wave table size");
  for(size_t i=0;i<3;++i)pre<<"#define GW"<<i<<" float4("<<w[i].amplitude<<","<<w[i].wavelength<<","<<w[i].steepness<<","<<w[i].directionDegrees*pi/180.f<<")\n";
  source=pre.str()+waterHlsl;
  auto* dev=device.device();
  const auto p=compile(source,"PS","ps_5_0",{{nullptr,nullptr}});check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps),"water ps");
  const auto mv=compile(source,"MistVS","vs_5_0",{{"HAS_NORMAL","1"},{"HAS_COLOR","0"},{nullptr,nullptr}});check(dev->CreateVertexShader(mv->GetBufferPointer(),mv->GetBufferSize(),nullptr,&mistVs),"mist vs");
  const auto mp=compile(source,"MistPS","ps_5_0",{{nullptr,nullptr}});check(dev->CreatePixelShader(mp->GetBufferPointer(),mp->GetBufferSize(),nullptr,&mistPs),"mist ps");
  const auto cb=[&](UINT size,ComPtr<ID3D11Buffer>& out){D3D11_BUFFER_DESC d{};d.ByteWidth=(size+15)/16*16;d.Usage=D3D11_USAGE_DYNAMIC;d.BindFlags=D3D11_BIND_CONSTANT_BUFFER;d.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&d,nullptr,&out),"water cb");};
  cb(sizeof(FrameCB),frameCb);cb(sizeof(ObjectCB),objectCb);
  D3D11_SAMPLER_DESC s{};s.Filter=D3D11_FILTER_ANISOTROPIC;s.MaxAnisotropy=8;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;s.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&s,&wrap),"wrap");
  s.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;s.MaxAnisotropy=1;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;check(dev->CreateSamplerState(&s,&clamp),"clamp");
  s.Filter=D3D11_FILTER_MIN_MAG_MIP_POINT;check(dev->CreateSamplerState(&s,&point),"point");
  D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_RED|D3D11_COLOR_WRITE_ENABLE_GREEN|D3D11_COLOR_WRITE_ENABLE_BLUE;check(dev->CreateBlendState(&b,&opaque),"opaque");
  auto& r=b.RenderTarget[0];r.BlendEnable=TRUE;r.SrcBlend=D3D11_BLEND_SRC_ALPHA;r.DestBlend=D3D11_BLEND_INV_SRC_ALPHA;r.BlendOp=D3D11_BLEND_OP_ADD;r.SrcBlendAlpha=D3D11_BLEND_ONE;r.DestBlendAlpha=D3D11_BLEND_ZERO;r.BlendOpAlpha=D3D11_BLEND_OP_ADD;check(dev->CreateBlendState(&b,&blend),"blend");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=TRUE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;ds.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;check(dev->CreateDepthStencilState(&ds,&depthWrite),"depth write");
  ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;check(dev->CreateDepthStencilState(&ds,&depthRead),"depth read");
  D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;check(dev->CreateRasterizerState(&rs,&raster),"raster");
  for(const char* n:{"wave_large_01_n","wave_large_03_n","wave_med_01_n","wave_med_05_n","shore_foam","shore_bubbles","foam_ocean","caustics","ramp_ocean","ramp_lake","ramp_murky","variation","river_n","river_foam_d","river_foam_m","river_foam_n"})
   textures[n]=loadDds(device,assets.root/L"water"/(std::string(n)+".dds"));
  if(textures["caustics"].arraySize!=16)throw std::runtime_error("mod_water: caustics must be a 16-slice array");
 }
 Variant& variant(bool normal,bool colour){auto& v=variants[(normal?1:0)|(colour?2:0)];if(!v.vs){v.code=compile(source,"VS","vs_5_0",{{"HAS_NORMAL",normal?"1":"0"},{"HAS_COLOR",colour?"1":"0"},{nullptr,nullptr}});check(device.device()->CreateVertexShader(v.code->GetBufferPointer(),v.code->GetBufferSize(),nullptr,&v.vs),"water vs");}return v;}
 template<class T> void upload(ID3D11DeviceContext* c,ID3D11Buffer* b,const T& v){D3D11_MAPPED_SUBRESOURCE m{};check(c->Map(b,0,D3D11_MAP_WRITE_DISCARD,0,&m),"map cb");std::memcpy(m.pData,&v,sizeof v);c->Unmap(b,0);}
 void bindCommon(ID3D11DeviceContext* c){
  ID3D11Buffer* cbs[]={frameCb.Get(),objectCb.Get()};c->VSSetConstantBuffers(0,2,cbs);c->PSSetConstantBuffers(0,2,cbs);
  ID3D11SamplerState* ss[]={wrap.Get(),clamp.Get(),point.Get()};c->PSSetSamplers(0,3,ss);c->VSSetSamplers(0,3,ss);
  ID3D11ShaderResourceView* v[19]={frame.scene->colour(),frame.scene->depth(),frame.skyCube,textures["wave_large_01_n"].view.Get(),textures["wave_large_03_n"].view.Get(),textures["wave_med_01_n"].view.Get(),textures["wave_med_05_n"].view.Get(),
   textures["shore_foam"].view.Get(),textures["shore_bubbles"].view.Get(),textures["foam_ocean"].view.Get(),textures["caustics"].view.Get(),textures["ramp_ocean"].view.Get(),textures["ramp_lake"].view.Get(),textures["ramp_murky"].view.Get(),textures["variation"].view.Get(),
   textures["river_n"].view.Get(),textures["river_foam_d"].view.Get(),textures["river_foam_m"].view.Get(),textures["river_foam_n"].view.Get()};
  c->PSSetShaderResources(0,19,v);c->VSSetShaderResources(0,19,v);c->RSSetState(raster.Get());c->GSSetShader(nullptr,nullptr,0);c->HSSetShader(nullptr,nullptr,0);c->DSSetShader(nullptr,nullptr,0);}
 void drawNow(ID3D11DeviceContext* c,const Item& item){
  const auto p=paramsFor(item.kind);const auto* mesh=item.mesh;bool normal=false,colour=false,uv=false;
  for(const auto& a:mesh->attributes){normal|=a.semantic==render::Semantic::Normal&&a.semanticIndex==0;colour|=a.semantic==render::Semantic::Color&&a.semanticIndex==0;uv|=a.semantic==render::Semantic::TexCoord&&a.semanticIndex==0;}
  if(!uv)throw std::runtime_error("mod_water: water mesh without TEXCOORD0");
  auto& v=variant(normal,colour);const int key=(normal?1:0)|(colour?2:0);auto& layout=layouts[{mesh,key}];
  if(!layout){std::vector<uint8_t> code(static_cast<const uint8_t*>(v.code->GetBufferPointer()),static_cast<const uint8_t*>(v.code->GetBufferPointer())+v.code->GetBufferSize());layout=dx11::originalInputLayout(device,*mesh,code);}
  ObjectCB o{};o.world=item.world;o.kindA={p.id,p.normal,p.tiling,p.flow};o.absorb={p.absorb[0],p.absorb[1],p.absorb[2],p.ramp};o.kindB={p.rampDepth,p.foamDepth,p.foamStrength,p.refraction};o.kindC={p.reflectivity,p.specPower,p.displace,item.originalLayer?1.f:0.f};const auto look=lookFor(item.kind);o.body=look.body;o.kindD=look.kindD;
  upload(c,objectCb.Get(),o);ID3D11ShaderResourceView* layer=item.originalLayer;c->PSSetShaderResources(19,1,&layer);
  const bool blended=item.kind==WaterKind::Waterfall||item.kind==WaterKind::Surf;const float factor[4]{};
  c->OMSetBlendState(blended?blend.Get():opaque.Get(),factor,0xffffffff);c->OMSetDepthStencilState(blended?depthRead.Get():depthWrite.Get(),0);
  c->VSSetShader(v.vs.Get(),nullptr,0);c->PSSetShader(ps.Get(),nullptr,0);item.buffers->draw(c,item.firstIndex,item.indexCount,layout.Get());
  ++stats.draws;++stats.byKind[waterKindName(item.kind)];}
 std::pair<V4,float> bounds(const Item& item){
  auto& cached=mistBounds[{item.mesh,item.firstIndex}];if(cached.first[3]>0)return cached;const auto* m=item.mesh;size_t posOffset=SIZE_MAX;
  for(const auto& a:m->attributes)if(a.semantic==render::Semantic::Position&&a.semanticIndex==0&&a.format==render::VertexFormat::Float3)posOffset=a.offset;if(posOffset==SIZE_MAX)throw std::runtime_error("mod_water: mist needs float3 positions");
  const bool wide=m->indexFormat==render::IndexFormat::UInt32;std::vector<V3> pts;
  for(uint32_t k=0;k<item.indexCount;++k){uint32_t idx=0;if(wide)std::memcpy(&idx,m->indices.data()+size_t(item.firstIndex+k)*4,4);else{uint16_t s;std::memcpy(&s,m->indices.data()+size_t(item.firstIndex+k)*2,2);idx=s;}
   float q[3];std::memcpy(q,m->vertices.data()+size_t(idx)*m->stride+posOffset,12);const auto& w=item.world;pts.push_back({q[0]*w[0]+q[1]*w[4]+q[2]*w[8]+w[12],q[0]*w[1]+q[1]*w[5]+q[2]*w[9]+w[13],q[0]*w[2]+q[1]*w[6]+q[2]*w[10]+w[14]});}
  float lo=1e30f,hi=-1e30f;for(const auto& p:pts){lo=std::min(lo,p[1]);hi=std::max(hi,p[1]);}
  V3 c{0,0,0};float n=0,minx=1e30f,maxx=-1e30f,minz=1e30f,maxz=-1e30f;for(const auto& p:pts)if(p[1]<=lo+(hi-lo)*.15f+.01f){c[0]+=p[0];c[2]+=p[2];++n;minx=std::min(minx,p[0]);maxx=std::max(maxx,p[0]);minz=std::min(minz,p[2]);maxz=std::max(maxz,p[2]);}
  if(n<1)return cached;c[0]/=n;c[2]/=n;const float radius=std::clamp(std::max(maxx-minx,maxz-minz)*.45f,.35f,6.f);
  cached={V4{c[0],lo,c[2],radius},std::clamp((hi-lo)*.35f,.5f,5.f)};return cached;}
 void drawMistNow(ID3D11DeviceContext* c,const Item& item){
  const auto b=bounds(item);if(!(b.first[3]>0))return;ObjectCB o{};o.world=item.world;o.mistA=b.first;o.mistB={b.second,12,static_cast<float>((reinterpret_cast<uintptr_t>(item.mesh)>>4)%97+item.firstIndex%13),0};
  upload(c,objectCb.Get(),o);const float factor[4]{};c->OMSetBlendState(blend.Get(),factor,0xffffffff);c->OMSetDepthStencilState(depthRead.Get(),0);
  c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->VSSetShader(mistVs.Get(),nullptr,0);c->PSSetShader(mistPs.Get(),nullptr,0);c->Draw(12*6,0);++stats.mist;}
};
WaterRenderer11::WaterRenderer11(dx11::Device& device,EnhancedAssets assets):impl_(std::make_unique<Impl>(device,std::move(assets))){}
WaterRenderer11::~WaterRenderer11()=default;
const WaterRenderer11::Stats& WaterRenderer11::stats()const{return impl_->stats;}
void WaterRenderer11::resetStats(){impl_->stats={};}
void WaterRenderer11::begin(ID3D11DeviceContext* context,const WaterFrame& frame){
 if(!frame.scene)throw std::runtime_error("mod_water: enhanced water needs the scene colour/depth snapshot (SceneTargets11)");
 auto& m=*impl_;m.frame=frame;m.deferred.clear();m.mist.clear();m.begun=true;
 FrameCB f{};f.viewProj=frame.viewProjection;f.invViewProj=inverse(frame.viewProjection);const auto& e=frame.eye;f.eyeTime={e[0],e[1],e[2],frame.time};
 const auto& s=frame.sunDirection;const float l=std::sqrt(s[0]*s[0]+s[1]*s[1]+s[2]*s[2]);f.sunDir={l>0?s[0]/l:0,l>0?s[1]/l:1,l>0?s[2]/l:0,frame.sunIntensity};
 f.sunColor={frame.sunColor[0],frame.sunColor[1],frame.sunColor[2],0};f.ambient={frame.ambient[0],frame.ambient[1],frame.ambient[2],0};
 f.fogColor={frame.fogColor[0],frame.fogColor[1],frame.fogColor[2],frame.fog?1.f:0.f};f.fogParams=frame.fogParams;if(f.fogParams[3]==0)f.fogParams[3]=1;
 f.skyZenith={frame.skyZenith[0],frame.skyZenith[1],frame.skyZenith[2],frame.skyCube?1.f:0.f};f.skyHorizon={frame.skyHorizon[0],frame.skyHorizon[1],frame.skyHorizon[2],0};
 f.screen={float(frame.scene->width()),float(frame.scene->height()),1.f/frame.scene->width(),1.f/frame.scene->height()};
 f.wind={frame.windDirection[0],frame.windDirection[2],frame.windSpeed,0};const auto& v=frame.view;f.camRight={v[0],v[4],v[8],0};f.camUp={v[1],v[5],v[9],0};
 m.upload(context,m.frameCb.Get(),f);m.bindCommon(context);}
void WaterRenderer11::draw(ID3D11DeviceContext* context,const Item& item){
 auto& m=*impl_;if(!m.begun)throw std::runtime_error("mod_water: draw outside begin/end");if(!item.mesh||!item.buffers||!item.indexCount)throw std::runtime_error("mod_water: incomplete water item");
 if(item.kind==WaterKind::Waterfall||item.kind==WaterKind::Surf){m.deferred.push_back(item);if(item.kind==WaterKind::Waterfall)m.mist.push_back(item);return;}
 m.drawNow(context,item);}
void WaterRenderer11::drawMist(ID3D11DeviceContext*,const Item& waterfall){impl_->mist.push_back(waterfall);}
void WaterRenderer11::end(ID3D11DeviceContext* context){
 auto& m=*impl_;if(!m.begun)return;
 // blended items back to front (centre distance), then mist
 const auto centre=[&](const Item& i){return V3{i.world[12],i.world[13],i.world[14]};};const auto& e=m.frame.eye;
 std::stable_sort(m.deferred.begin(),m.deferred.end(),[&](const Item& a,const Item& b){const auto ca=centre(a),cb=centre(b);const float da=(ca[0]-e[0])*(ca[0]-e[0])+(ca[1]-e[1])*(ca[1]-e[1])+(ca[2]-e[2])*(ca[2]-e[2]),db=(cb[0]-e[0])*(cb[0]-e[0])+(cb[1]-e[1])*(cb[1]-e[1])+(cb[2]-e[2])*(cb[2]-e[2]);return da>db;});
 for(const auto& i:m.deferred)m.drawNow(context,i);for(const auto& i:m.mist)m.drawMistNow(context,i);
 ID3D11ShaderResourceView* none[20]{};context->PSSetShaderResources(0,20,none);context->VSSetShaderResources(0,20,none);
 const float factor[4]{};context->OMSetBlendState(nullptr,factor,0xffffffff);context->OMSetDepthStencilState(nullptr,0);context->RSSetState(nullptr);m.begun=false;}
}
