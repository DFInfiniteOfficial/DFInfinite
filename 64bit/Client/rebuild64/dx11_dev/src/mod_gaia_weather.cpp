#include "mod_gaia_weather.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <stdexcept>
namespace df64::mod::gaia_weather {
namespace {
constexpr float pi=3.14159265358979f;
void check(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod_gaia_weather: ")+what);}
float clamp01(float x){return std::clamp(x,0.f,1.f);}
float smooth(float a,float b,float x){const float t=clamp01((x-a)/(b-a));return t*t*(3-2*t);}
float lerp(float a,float b,float t){return a+(b-a)*t;}
V3 scale(const V3& v,float s){return {v[0]*s,v[1]*s,v[2]*s};}
V3 lerp3(const V3& a,const V3& b,float t){return {lerp(a[0],b[0],t),lerp(a[1],b[1],t),lerp(a[2],b[2],t)};}
float lum(const V3& c){return gaia::luminance(c);}
V3 chroma(const V3& c){const float l=lum(c);return l>1e-6f?scale(c,1/l):V3{1,1,1};}
std::string lower(std::string s){for(auto& ch:s)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));return s;}
uint64_t mix(uint64_t x){x+=0x9e3779b97f4a7c15ull;x=(x^(x>>30))*0xbf58476d1ce4e5b9ull;x=(x^(x>>27))*0x94d049bb133111ebull;return x^(x>>31);}
float hashF(uint64_t h,int k){return float(mix(h+uint64_t(k)*0x632be59bd9b4e019ull)>>40)/float(1ull<<24);}
GaiaWeatherPresetRow blendRows(const GaiaWeatherPreset& p,const gaia::TimeOfDayWeights& tod){
 GaiaWeatherPresetRow r{};float sum=0;for(float w:tod.w)sum+=w;if(sum<=0)return p.rows[1];
 const auto add3=[](V3& a,const V3& b,float w){for(int k=0;k<3;++k)a[k]+=b[k]*w;};
 for(int s=0;s<4;++s){const float w=tod.w[s]/sum;if(w<=0)continue;const auto& q=p.rows[s];
  r.sunMul+=q.sunMul*w;r.ambientMul+=q.ambientMul*w;r.fogMul+=q.fogMul*w;r.exposureMul+=q.exposureMul*w;add3(r.sunColor,q.sunColor,w);add3(r.ambientColor,q.ambientColor,w);add3(r.fogColor,q.fogColor,w);
  r.cloudDensity+=q.cloudDensity*w;r.cloudThickness+=q.cloudThickness*w;r.domeMul+=q.domeMul*w;r.particleAlpha+=q.particleAlpha*w;r.bloom+=q.bloom*w;}
 return r;}
GaiaWeatherPresetRow mixRows(const GaiaWeatherPresetRow& a,const GaiaWeatherPresetRow& b,float t){
 GaiaWeatherPresetRow r=a;r.sunMul=lerp(a.sunMul,b.sunMul,t);r.ambientMul=lerp(a.ambientMul,b.ambientMul,t);r.fogMul=lerp(a.fogMul,b.fogMul,t);r.exposureMul=lerp(a.exposureMul,b.exposureMul,t);
 r.sunColor=lerp3(a.sunColor,b.sunColor,t);r.ambientColor=lerp3(a.ambientColor,b.ambientColor,t);r.fogColor=lerp3(a.fogColor,b.fogColor,t);r.cloudDensity=lerp(a.cloudDensity,b.cloudDensity,t);
 r.cloudThickness=lerp(a.cloudThickness,b.cloudThickness,t);r.domeMul=lerp(a.domeMul,b.domeMul,t);r.particleAlpha=lerp(a.particleAlpha,b.particleAlpha,t);r.bloom=lerp(a.bloom,b.bloom,t);return r;}
}

bool gaiaWeatherEnabled(const char* environmentValue,const std::string& xmlValue){return gaia::gaiaSkyEnabled(environmentValue,xmlValue);}   // same 0|1/on/off parser
bool gaiaWeatherEnabledFromProcess(const std::string& xmlValue){
 char* value=nullptr;size_t size=0;if(_dupenv_s(&value,&size,"DF64_GAIA_WEATHER")==0&&value){const std::string env=value;std::free(value);return gaiaWeatherEnabled(env.c_str(),xmlValue);}
 return gaiaWeatherEnabled(nullptr,xmlValue);}

// ------------------------------------------------------------------------------------------------ inputs
BoxKind classifyBox(const std::string& texture){
 const auto n=lower(texture);
 if(n.find("sfx_rain_drip_03")!=std::string::npos)return BoxKind::AcidRain;   // se_wat_acid_rain (spell SFX)
 if(n.find("sfx_rain_drip_04")!=std::string::npos)return BoxKind::Rain;       // iua
 if(n.find("sfx_snow_flake_01")!=std::string::npos)return BoxKind::Snow;      // ead
 return BoxKind::Other;}
float boxAmount(const BoxObservation& b){
 switch(classifyBox(b.texture)){
 case BoxKind::Rain:return clamp01((float(b.rays)-100.f)/400.f);
 case BoxKind::Snow:return clamp01((float(b.perLine)-2.f)/18.f);
 default:return 0;}}
WeatherInputs gatherInputs(const render::EnvironmentLighting& l,double totalTime,const std::vector<BoxObservation>& boxes){
 WeatherInputs in;in.totalTime=totalTime;in.atmosphere=(l.present&render::env_present::atmosphere)!=0;
 if(in.atmosphere){in.cloudCover=l.cloudCover;in.cloudThickness=l.cloudThickness;}
 if(l.present&render::env_present::hemisphere)in.relativeCloudCover=l.relativeCloudCover;
 const auto d=render::windDirection(l);const float len=std::sqrt(d[0]*d[0]+d[2]*d[2]);if(len>1e-5f)in.windDirection={d[0]/len,0,d[2]/len};
 in.windSpeed=std::max(0.f,render::windParams(l)[3]);
 for(const auto& b:boxes){const auto k=classifyBox(b.texture);
  if(k==BoxKind::Rain){in.rainBox=true;in.rain=std::max(in.rain,boxAmount(b));}
  else if(k==BoxKind::Snow){in.snowBox=true;in.snow=std::max(in.snow,boxAmount(b));}}
 return in;}

// ------------------------------------------------------------------------------------------------ state
WeatherState targetState(const WeatherInputs& in){
 WeatherState s;s.totalTime=in.totalTime;
 s.rain=in.rainBox?0.2f+0.8f*in.rain:0.f;s.snow=in.snowBox?0.2f+0.8f*in.snow:0.f;   // a live box is visible even at amount 0
 // The server's area records (ilt) never set CloudCover/CloudThickness: they stay at the JAR default 0.62 / 0.9 unless a
 // GM / 1805 config raises them. Only cover ABOVE that default counts, so ordinary areas get no extra overcast.
 const float cover=in.atmosphere?smooth(.65f,.95f,in.cloudCover)*(.4f+.6f*smooth(.3f,.9f,in.cloudThickness)):0.f;
 s.overcast=clamp01(std::max({cover*.7f,in.rainBox?.55f+.45f*in.rain:0.f,in.snowBox?.45f+.4f*in.snow:0.f}));
 s.storm=in.rainBox?smooth(.6f,.85f,in.rain):0.f;   // rain itself is gated by the JAR on CloudCover >= .5 / thickness >= .7
 s.wetness=in.rainBox?.35f+.65f*in.rain:in.snowBox?.15f*in.snow:0.f;
 s.precipitationFade=(in.rainBox||in.snowBox)?1.f:0.f;return s;}
const WeatherState& WeatherTracker::update(const WeatherInputs& in,double dt){
 const auto target=targetState(in);
 if(first_||!std::isfinite(dt)){state_=stage_=target;first_=false;rainBox_=in.rainBox;snowBox_=in.snowBox;return state_;}
 dt=std::clamp(dt,0.0,10.0);const auto step=[&](float& x,float to,float tau){x+=(to-x)*float(1-std::exp(-dt/std::max(tau,1e-3f)));};
 if((in.rainBox&&!rainBox_)||(in.snowBox&&!snowBox_))state_.precipitationFade=0;   // a new box: its alpha ramps in
 rainBox_=in.rainBox;snowBox_=in.snowBox;
 // two cascaded exponentials (tau/2 each): zero slope at the onset, so a server change eases in instead of jumping
 const auto ease=[&](float& stage,float& out,float to,float tau){step(stage,to,tau*.5f);step(out,stage,tau*.5f);};
 ease(stage_.rain,state_.rain,target.rain,timing_.precipitationSeconds);ease(stage_.snow,state_.snow,target.snow,timing_.precipitationSeconds);
 ease(stage_.overcast,state_.overcast,target.overcast,timing_.overcastSeconds);ease(stage_.storm,state_.storm,target.storm,timing_.stormSeconds);
 step(state_.wetness,target.wetness,target.wetness>state_.wetness?timing_.wetSeconds:timing_.drySeconds);
 step(state_.precipitationFade,target.precipitationFade,timing_.particleFadeSeconds);
 state_.totalTime=in.totalTime;return state_;}

// ------------------------------------------------------------------------------------------------ frame
Lightning lightningAt(double t,float storm){
 Lightning out;if(storm<=1e-3f||!std::isfinite(t))return out;
 const double slot=gaiaThunderPreset.waitSeconds*0.5;const auto k=int64_t(std::floor(t/slot));
 for(int64_t s=k;s>=k-1;--s){const uint64_t h=mix(uint64_t(s)^0x5eedf00dull);
  if(hashF(h,0)>=gaiaThunderPreset.chance*storm)continue;
  const double strike=double(s)*slot+hashF(h,1)*(slot-1.0);const float dt=float(t-strike);if(dt<0||dt>0.9f)continue;
  const float e1=dt<.03f?dt/.03f:std::exp(-(dt-.03f)/.10f),e2=dt>=.22f?.75f*std::exp(-(dt-.22f)/.16f):0.f;
  const float e=std::max(e1,e2);out.flash=e*(.6f+.4f*storm);out.strikeTime=strike;
  const float az=hashF(h,2)*2*pi;out.direction={std::cos(az),0,std::sin(az)};out.column=int(mix(h)%4);
  out.boltSize=(20.f+15.f*hashF(h,3))*pi/180;out.bolt=dt<.55f;out.boltAlpha=out.bolt?e:0.f;return out;}
 return out;}
float moonAlpha(const gaia::TimeOfDayWeights& tod){return smooth(.2f,.75f,tod.w[int(gaia::TimeOfDay::Night)]);}
WeatherFrame evaluate(const WeatherState& s,const gaia::TimeOfDayWeights& tod,const WeatherInputs& in){
 WeatherFrame w;w.state=s;w.tod=tod;const auto& P=gaiaWeatherPresets();
 const float precip=std::max(s.rain,s.snow),snowShare=s.rain+s.snow>1e-4f?s.snow/(s.rain+s.snow):0.f;
 const float weight=clamp01(std::max(precip,.6f*s.overcast));
 w.rainWeight=weight*(1-snowShare);w.snowWeight=weight*snowShare;
 const auto row=mixRows(blendRows(P[0],tod),blendRows(P[1],tod),snowShare);
 w.sunMul=lerp(1,row.sunMul,weight)*(1-.15f*s.storm);w.ambientMul=lerp(1,row.ambientMul,weight);w.fogMul=lerp(1,row.fogMul,weight);
 w.sunChroma=chroma(row.sunColor);w.ambientChroma=chroma(row.ambientColor);w.fogChroma=chroma(row.fogColor);w.chromaAmount=.5f*weight;
 w.veil=std::clamp(.65f*s.overcast+.2f*s.storm,0.f,.85f);
 w.cover=s.overcast>.02f?std::clamp(.25f*s.overcast+.4f*precip+.2f*s.storm,0.f,.88f):0.f;
 w.cloudOpacity=lerp(.55f,std::max(.55f,row.cloudThickness),weight)*smooth(0,.1f,w.cover);
 w.cloudDarkness=clamp01(.35f*s.overcast+.45f*s.storm+.15f*s.rain);
 const float speed=.004f+.0015f*std::min(in.windSpeed,10.f);w.cloudWind={in.windDirection[0]*speed,0,in.windDirection[2]*speed};
 w.moonAlpha=moonAlpha(tod);w.skyExposure=lerp(1,std::max(row.exposureMul,.45f),weight);
 w.precipitationAlpha=s.precipitationFade*(.75f+.25f*clamp01(row.particleAlpha/.6f));
 w.lightning=lightningAt(s.totalTime,s.storm);
 return w;}

render::EnvironmentLighting weatherLighting(const render::EnvironmentLighting& lit,const render::EnvironmentLighting& classic,const WeatherFrame& w){
 using L=gaia::GaiaLimits;auto out=lit;
 const auto patch=[&](const std::array<float,4>& src,const std::array<float,4>& ref,float mul,const V3& target,float cap,float add)->V3{
  const V3 c{src[0],src[1],src[2]},r{ref[0],ref[1],ref[2]};const float cl=lum(c),rl=lum(r);if(cl<=1e-6f||rl<=1e-6f)return c;
  const float l=std::clamp(cl*mul+add*rl,rl*L::floor,rl*cap);V3 o=scale(lerp3(chroma(c),target,w.chromaAmount),l);for(auto& x:o)x=clamp01(x);
  // channel clamp can lower luminance: restore the floor (scale, then fill the unsaturated channels)
  for(int it=0;it<4;++it){const float ol=lum(o);if(ol>=rl*L::floor||ol<=0)break;const float f=rl*L::floor/ol;for(auto& x:o)x=std::min(1.f,x*f);
   const float d=rl*L::floor-lum(o);if(d<=0)break;float wsum=0;const float wts[3]{.2126f,.7152f,.0722f};for(int k=0;k<3;++k)if(o[k]<1)wsum+=wts[k];if(wsum<=0)break;for(int k=0;k<3;++k)if(o[k]<1)o[k]=std::min(1.f,o[k]+d/wsum);}
  return o;};
 const float flash=w.lightning.flash*gaiaThunderPreset.intensity*.5f;
 const V3 sun=patch(lit.planetaryColor,classic.planetaryColor,w.sunMul,w.sunChroma,L::sunLiftMax,0);
 const V3 amb=patch(lit.ambient,classic.ambient,w.ambientMul,lerp3(w.ambientChroma,V3{.8f,.9f,1.1f},clamp01(flash)),L::ambientLiftMax,flash);
 const V3 fog=patch(lit.fogColor,classic.fogColor,w.fogMul,w.fogChroma,L::fogLumMax,0);
 const float lsun=lum({lit.planetaryColor[0],lit.planetaryColor[1],lit.planetaryColor[2]}),ratio=lsun>1e-6f?lum(sun)/lsun:1.f;
 const auto relight=[&](auto& c){for(int k=0;k<3;++k)c[k]=clamp01(c[k]*ratio);};
 out.planetaryColor={sun[0],sun[1],sun[2],lit.planetaryColor[3]};if(out.planetCount>0)relight(out.planetaryLightColor[0]);relight(out.planetaryLightColorAveraged);
 out.ambient={amb[0],amb[1],amb[2],lit.ambient[3]};
 out.fogColor={fog[0],fog[1],fog[2],lit.fogColor[3]};out.packedFogColor=render::packFogColorRgb(fog);out.fogRender.packedColor=out.packedFogColor;   // colour only
 return out;}
uint32_t clearColor(const render::EnvironmentLighting& l,uint32_t frameClear){return frameClear?l.packedFogColor:0;}
WetSurface wetSurface(const WeatherFrame& w,SurfaceClass c){
 const float x=clamp01(w.state.wetness);WetSurface o;
 switch(c){
 case SurfaceClass::Terrain:o={1-.18f*x,.6f*x,.35f*x,.5f*x,0};break;
 case SurfaceClass::Rock:o={1-.12f*x,.5f*x,.25f*x,.45f*x,0};break;
 default:o={1-.10f*x,.35f*x,.15f*x,.3f*x,0};}
 o.albedoScale=std::max(o.albedoScale,.82f);o.rippleStrength=x*clamp01(w.state.rain);return o;}
render::EnvironmentLighting wetClassicLighting(const render::EnvironmentLighting& l,const WetSurface& wet){
 auto out=l;const float a=std::clamp(wet.albedoScale,.82f,1.f);const auto s=[&](auto& c){for(int k=0;k<3;++k)c[k]*=a;};
 s(out.planetaryColor);for(auto& c:out.planetaryLightColor)s(c);s(out.planetaryLightColorAveraged);s(out.ambient);return out;}

gaia::GaiaFrame weatherGaiaFrame(const gaia::GaiaFrame& g,const WeatherFrame& w,const render::EnvironmentLighting& l){
 auto o=g;o.fog={l.fogColor[0],l.fogColor[1],l.fogColor[2]};for(auto& layer:o.layers)layer.exposure*=w.skyExposure;o.sunVisible*=1-smooth(0.f,.35f,w.veil);return o;}
namespace {bool isMoon(const env::SkyDraw& d){return d.kind==env::SkyDrawKind::Planet&&lower(d.xml).find("sun")==std::string::npos;}}
env::EnvironmentFrame withoutMoons(const env::EnvironmentFrame& full){
 env::EnvironmentFrame f=full;f.sky.clear();for(const auto& d:full.sky)if(!isMoon(d))f.sky.push_back(d);
 f.planetDraws=0;for(const auto& d:f.sky)if(d.kind==env::SkyDrawKind::Planet)++f.planetDraws;return f;}
size_t moonDraws(const env::EnvironmentFrame& f){return size_t(std::count_if(f.sky.begin(),f.sky.end(),isMoon));}

// ------------------------------------------------------------------------------------------------ GPU
namespace {
const char* skyHlsl=R"HLSL(
cbuffer W : register(b0) { row_major float4x4 InvViewProj; float4 Eye; float4 A; float4 B; float4 Lit; float4 Shade; float4 Fog; float4 FlashC; float4 Bolt; float4 BoltB; };
Texture2D Clouds:register(t0); Texture2D Light:register(t1); SamplerState sWrap:register(s0); SamplerState sClamp:register(s1);
struct VOut{ float4 pos:SV_Position; float2 ndc:TEXCOORD0; };
VOut VS(uint id:SV_VertexID){ VOut o; float2 p=float2((id<<1)&2,id&2); o.ndc=p*float2(2,-2)+float2(-1,1); o.pos=float4(o.ndc,1,1); return o; }
float4 PS(VOut i):SV_Target{
 float4 w=mul(float4(i.ndc,1,1),InvViewProj); float3 d=normalize(w.xyz/w.w-Eye.xyz);
 float horizon=smoothstep(-0.005,0.10,d.y);
 // A: cover, opacity, darkness, time   B: windU, windV, veil, hdr
 float2 uv=d.xz/(max(d.y,0)+0.12)*0.5 + B.xy*A.w;
 float n0=Clouds.Sample(sWrap,uv*0.35).r, n1=Clouds.Sample(sWrap,uv*0.9+float2(0.37,0.11)).g, n2=Clouds.Sample(sWrap,uv*2.3+float2(0.71,0.53)).b;
 float n=saturate((0.5*n0+0.32*n1+0.18*n2-0.45)*1.9+0.5);
 float th=1-A.x; float dens=smoothstep(th-0.12,th+0.22,n)*step(0.001,A.x);
 float thick=saturate((n-th)*2.5);
 float3 cloud=lerp(Lit.rgb,Shade.rgb,saturate(thick*0.8+A.z*0.5));
 float ca=dens*A.y*horizon, va=B.z*horizon;
 float g=dot(Fog.rgb,float3(0.2126,0.7152,0.0722));
 float3 veilC=lerp(Fog.rgb,g.xxx*float3(0.96,0.99,1.05),0.35+0.45*A.z)*lerp(1.0,0.55,saturate(d.y*1.6)*A.z);   // grey, darker toward the zenith
 float a=va+ca*(1-va); float3 c=a>1e-4 ? (veilC*va*(1-ca)+cloud*ca)/a : Fog.rgb;
 // lightning: flash lights the cloud deck (stronger where clouds are thick), bolt sprite from the Gaia atlas
 float f=FlashC.w*horizon; c=c*(1+1.2*f*dens)+FlashC.rgb*f*(0.06+0.22*dens); a=max(a,0.3*f);
 float b=0;
 if(Bolt.w>0){
  float3 bd=float3(Bolt.x,0,Bolt.y), rt=float3(-Bolt.y,0,Bolt.x);
  float fw=dot(d,bd); float az=atan2(dot(d,rt),fw); float el=asin(clamp(d.y,-1,1));
  float u=az/BoltB.y*0.5+0.5, v=1-el/Bolt.z;
  if(fw>0 && u>0 && u<1 && v>0 && v<1) b=Light.Sample(sClamp,float2((BoltB.x+u)*0.25,v)).r*Bolt.w*smoothstep(0,0.15,v)*(1-0.6*dens);
 }
 if(B.w>0){ c=pow(max(c,0),2.2); }
 float3 bc=B.w>0 ? float3(4,4.4,5)*b : float3(0.9,0.95,1)*b;
 return float4(c*a+bc*(1-a*0.3), saturate(a+b*0.5));
}
)HLSL";
const char* fadeHlsl=R"HLSL(
cbuffer F : register(b0) { float4 P; };
Texture2D Saved:register(t0);
float4 VS(uint id:SV_VertexID):SV_Position{ float2 p=float2((id<<1)&2,id&2); return float4(p*float2(2,-2)+float2(-1,1),0,1); }
float4 PS(float4 pos:SV_Position):SV_Target{ return float4(Saved.Load(int3(pos.xy,0)).rgb,P.x); }
)HLSL";
ComPtr<ID3DBlob> compile(const char* src,const char* name,const char* entry,const char* target){ComPtr<ID3DBlob> code,errors;
 if(FAILED(D3DCompile(src,std::strlen(src),name,nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))
  throw std::runtime_error(std::string("mod_gaia_weather shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"?"));return code;}
struct SkyCB {Mat invViewProj;V4 eye,a,b,lit,shade,fog,flash,bolt,boltB;};
ComPtr<ID3D11ShaderResourceView> loadDds(dx11::Device& device,const std::filesystem::path& file){
 std::ifstream in(file,std::ios::binary);if(!in)throw std::runtime_error("mod_gaia_weather: missing "+file.string());
 std::vector<uint8_t> b((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
 if(b.size()<148||std::memcmp(b.data(),"DDS ",4)!=0||std::memcmp(b.data()+84,"DX10",4)!=0)throw std::runtime_error("mod_gaia_weather: not a DX10 DDS "+file.string());
 uint32_t h=0,w=0,mips=0,fmt=0;std::memcpy(&h,b.data()+12,4);std::memcpy(&w,b.data()+16,4);std::memcpy(&mips,b.data()+28,4);std::memcpy(&fmt,b.data()+128,4);
 const uint32_t bpp=fmt==DXGI_FORMAT_R8G8B8A8_UNORM?4:fmt==DXGI_FORMAT_R8_UNORM?1:0;if(!bpp||!mips||!w||!h)throw std::runtime_error("mod_gaia_weather: unsupported DDS "+file.string());
 std::vector<D3D11_SUBRESOURCE_DATA> init;size_t offset=148;
 for(uint32_t m=0;m<mips;++m){const uint32_t mw=std::max(1u,w>>m),mh=std::max(1u,h>>m);const size_t bytes=size_t(mw)*mh*bpp;if(offset+bytes>b.size())throw std::runtime_error("mod_gaia_weather: truncated "+file.string());
  init.push_back({b.data()+offset,mw*bpp,0});offset+=bytes;}
 D3D11_TEXTURE2D_DESC d{};d.Width=w;d.Height=h;d.MipLevels=mips;d.ArraySize=1;d.Format=DXGI_FORMAT(fmt);d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
 ComPtr<ID3D11Texture2D> tex;check(device.device()->CreateTexture2D(&d,init.data(),&tex),"texture");ComPtr<ID3D11ShaderResourceView> v;check(device.device()->CreateShaderResourceView(tex.Get(),nullptr,&v),"srv");return v;}
void fullscreenStates(ID3D11DeviceContext* c,ID3D11BlendState* blend,ID3D11DepthStencilState* depth,ID3D11RasterizerState* raster,uint32_t width,uint32_t height){
 D3D11_VIEWPORT vp{0,0,float(width),float(height),0,1};c->RSSetViewports(1,&vp);const float f[4]{};c->OMSetBlendState(blend,f,0xffffffff);c->OMSetDepthStencilState(depth,0);c->RSSetState(raster);
 c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);}
struct Common {ComPtr<ID3D11DepthStencilState> noDepth;ComPtr<ID3D11RasterizerState> raster;
 explicit Common(dx11::Device& device){D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;ds.DepthFunc=D3D11_COMPARISON_ALWAYS;check(device.device()->CreateDepthStencilState(&ds,&noDepth),"depth");
  D3D11_RASTERIZER_DESC r{};r.FillMode=D3D11_FILL_SOLID;r.CullMode=D3D11_CULL_NONE;r.DepthClipEnable=TRUE;check(device.device()->CreateRasterizerState(&r,&raster),"raster");}};
ComPtr<ID3D11BlendState> blendState(dx11::Device& device,D3D11_BLEND src){D3D11_BLEND_DESC b{};auto& t=b.RenderTarget[0];t.BlendEnable=TRUE;t.SrcBlend=src;t.DestBlend=D3D11_BLEND_INV_SRC_ALPHA;t.BlendOp=D3D11_BLEND_OP_ADD;
 t.SrcBlendAlpha=D3D11_BLEND_ZERO;t.DestBlendAlpha=D3D11_BLEND_ONE;t.BlendOpAlpha=D3D11_BLEND_OP_ADD;t.RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_RED|D3D11_COLOR_WRITE_ENABLE_GREEN|D3D11_COLOR_WRITE_ENABLE_BLUE;
 ComPtr<ID3D11BlendState> s;check(device.device()->CreateBlendState(&b,&s),"blend");return s;}
}
struct GaiaWeather11::Impl {
 Common common;ComPtr<ID3D11VertexShader> vs;ComPtr<ID3D11PixelShader> ps;ComPtr<ID3D11Buffer> cb;ComPtr<ID3D11SamplerState> wrap,clampS;ComPtr<ID3D11BlendState> premul;
 ComPtr<ID3D11ShaderResourceView> rain,snow,lightning,clouds,rainMap;
 explicit Impl(dx11::Device& d):common(d){}
};
GaiaWeather11::GaiaWeather11(dx11::Device& device,WeatherAssets assets):impl_(std::make_unique<Impl>(device)){
 auto& m=*impl_;auto* dev=device.device();
 auto v=compile(skyHlsl,"mod_gaia_weather_sky.hlsl","VS","vs_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&m.vs),"vs");
 auto p=compile(skyHlsl,"mod_gaia_weather_sky.hlsl","PS","ps_5_0");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&m.ps),"ps");
 D3D11_BUFFER_DESC bd{};bd.ByteWidth=(sizeof(SkyCB)+15)/16*16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&m.cb),"cb");
 D3D11_SAMPLER_DESC s{};s.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;s.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&s,&m.wrap),"sampler");
 s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;check(dev->CreateSamplerState(&s,&m.clampS),"sampler");
 m.premul=blendState(device,D3D11_BLEND_ONE);
 m.rain=loadDds(device,assets.root/L"rain_streak.dds");m.snow=loadDds(device,assets.root/L"snow_flake.dds");m.lightning=loadDds(device,assets.root/L"lightning.dds");
 m.clouds=loadDds(device,assets.root/L"storm_clouds.dds");m.rainMap=loadDds(device,assets.root/L"rain_map.dds");}
GaiaWeather11::~GaiaWeather11()=default;
ID3D11ShaderResourceView* GaiaWeather11::rainTexture()const{return impl_->rain.Get();}
ID3D11ShaderResourceView* GaiaWeather11::snowTexture()const{return impl_->snow.Get();}
ID3D11ShaderResourceView* GaiaWeather11::lightningTexture()const{return impl_->lightning.Get();}
ID3D11ShaderResourceView* GaiaWeather11::cloudTexture()const{return impl_->clouds.Get();}
ID3D11ShaderResourceView* GaiaWeather11::rainMapTexture()const{return impl_->rainMap.Get();}
PrecipitationOverride GaiaWeather11::precipitation(const std::string& texture,const std::array<float,4>& authored,const WeatherFrame& w)const{
 PrecipitationOverride o;o.diffuse=authored;const auto k=classifyBox(texture);
 if(k==BoxKind::Rain){o.mainTexture=impl_->rain.Get();o.overridden=true;
  for(int i=0;i<3;++i)o.diffuse[i]=std::min(1.f,authored[i]*1.15f);o.diffuse[3]=authored[3]*.55f*w.precipitationAlpha;}   // Gaia streak alpha is normalised to 1 (tool): .55 = Gaia's authored peak
 else if(k==BoxKind::Snow){o.mainTexture=impl_->snow.Get();o.overridden=true;o.diffuse[3]=authored[3]*w.precipitationAlpha;}
 return o;}
void GaiaWeather11::drawSky(ID3D11DeviceContext* c,const Mat& viewProjection,const V3& eye,const WeatherFrame& w,const render::EnvironmentLighting& l,uint32_t width,uint32_t height,bool hdr){
 if(w.veil<=1e-3f&&w.cover<=1e-3f&&w.lightning.flash<=1e-3f)return;
 auto& m=*impl_;SkyCB v{};v.invViewProj=inverse(viewProjection);v.eye={eye[0],eye[1],eye[2],1};
 const V3 fog{l.fogColor[0],l.fogColor[1],l.fogColor[2]};
 const V3 grey=scale(V3{.96f,.99f,1.05f},lum(fog));
 const V3 lit=scale(lerp3(fog,grey,.5f),.92f+.1f*(1-w.state.storm)),shade=scale(lerp3(fog,grey,.8f),.85f-.6f*w.cloudDarkness);
 v.a={w.cover,w.cloudOpacity,w.cloudDarkness,float(std::fmod(w.state.totalTime,8192.0))};v.b={w.cloudWind[0],w.cloudWind[2],w.veil,hdr?1.f:0.f};
 v.lit={lit[0],lit[1],lit[2],0};v.shade={shade[0],shade[1],shade[2],0};v.fog={fog[0],fog[1],fog[2],0};
 const V3 fc=lerp3(V3{1,1,1},gaiaThunderPreset.color,.25f);v.flash={fc[0],fc[1],fc[2],w.lightning.flash*.6f};
 v.bolt={w.lightning.direction[0],w.lightning.direction[2],w.lightning.boltSize,w.lightning.bolt?w.lightning.boltAlpha:0.f};v.boltB={float(w.lightning.column),w.lightning.boltSize*.22f,0,0};
 D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.cb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"map");std::memcpy(map.pData,&v,sizeof v);c->Unmap(m.cb.Get(),0);
 fullscreenStates(c,m.premul.Get(),m.common.noDepth.Get(),m.common.raster.Get(),width,height);
 c->VSSetShader(m.vs.Get(),nullptr,0);c->PSSetShader(m.ps.Get(),nullptr,0);ID3D11Buffer* b=m.cb.Get();c->PSSetConstantBuffers(0,1,&b);
 ID3D11SamplerState* s[2]{m.wrap.Get(),m.clampS.Get()};c->PSSetSamplers(0,2,s);ID3D11ShaderResourceView* t[2]{m.clouds.Get(),m.lightning.Get()};c->PSSetShaderResources(0,2,t);
 c->Draw(3,0);
 ID3D11ShaderResourceView* none[2]{};c->PSSetShaderResources(0,2,none);c->OMSetBlendState(nullptr,nullptr,0xffffffff);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);}

struct MoonFade11::Impl {
 dx11::Device& device;Common common;ComPtr<ID3D11VertexShader> vs;ComPtr<ID3D11PixelShader> ps;ComPtr<ID3D11Buffer> cb;ComPtr<ID3D11BlendState> alpha;
 ComPtr<ID3D11Texture2D> copy;ComPtr<ID3D11ShaderResourceView> view;D3D11_TEXTURE2D_DESC desc{};
 explicit Impl(dx11::Device& d):device(d),common(d){}
};
MoonFade11::MoonFade11(dx11::Device& device):impl_(std::make_unique<Impl>(device)){
 auto& m=*impl_;auto* dev=device.device();
 auto v=compile(fadeHlsl,"mod_gaia_weather_moonfade.hlsl","VS","vs_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&m.vs),"fade vs");
 auto p=compile(fadeHlsl,"mod_gaia_weather_moonfade.hlsl","PS","ps_5_0");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&m.ps),"fade ps");
 D3D11_BUFFER_DESC bd{};bd.ByteWidth=16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&m.cb),"fade cb");
 m.alpha=blendState(device,D3D11_BLEND_SRC_ALPHA);}
MoonFade11::~MoonFade11()=default;
bool MoonFade11::capture(ID3D11DeviceContext* c,ID3D11RenderTargetView* target){
 auto& m=*impl_;if(!target)return false;ComPtr<ID3D11Resource> res;target->GetResource(&res);ComPtr<ID3D11Texture2D> tex;if(FAILED(res.As(&tex)))return false;
 D3D11_TEXTURE2D_DESC d{};tex->GetDesc(&d);if(d.SampleDesc.Count>1||d.ArraySize!=1)return false;
 if(!m.copy||m.desc.Width!=d.Width||m.desc.Height!=d.Height||m.desc.Format!=d.Format){
  D3D11_TEXTURE2D_DESC cd=d;cd.MipLevels=1;cd.Usage=D3D11_USAGE_DEFAULT;cd.BindFlags=D3D11_BIND_SHADER_RESOURCE;cd.CPUAccessFlags=0;cd.MiscFlags=0;
  m.copy.Reset();m.view.Reset();if(FAILED(m.device.device()->CreateTexture2D(&cd,nullptr,&m.copy))||FAILED(m.device.device()->CreateShaderResourceView(m.copy.Get(),nullptr,&m.view))){m.copy.Reset();m.view.Reset();return false;}
  m.desc=d;}
 c->CopySubresourceRegion(m.copy.Get(),0,0,0,0,tex.Get(),0,nullptr);return true;}
void MoonFade11::composite(ID3D11DeviceContext* c,ID3D11RenderTargetView*,float moonAlpha,uint32_t width,uint32_t height){
 auto& m=*impl_;if(!m.view)return;const float p[4]{1-std::clamp(moonAlpha,0.f,1.f),0,0,0};
 D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.cb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"fade map");std::memcpy(map.pData,p,16);c->Unmap(m.cb.Get(),0);
 fullscreenStates(c,m.alpha.Get(),m.common.noDepth.Get(),m.common.raster.Get(),width,height);
 c->VSSetShader(m.vs.Get(),nullptr,0);c->PSSetShader(m.ps.Get(),nullptr,0);ID3D11Buffer* b=m.cb.Get();c->PSSetConstantBuffers(0,1,&b);ID3D11ShaderResourceView* t=m.view.Get();c->PSSetShaderResources(0,1,&t);
 c->Draw(3,0);ID3D11ShaderResourceView* none=nullptr;c->PSSetShaderResources(0,1,&none);c->OMSetBlendState(nullptr,nullptr,0xffffffff);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);}
}
