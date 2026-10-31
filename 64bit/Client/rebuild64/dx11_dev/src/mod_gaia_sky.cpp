#include "mod_gaia_sky.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <stdexcept>
namespace df64::mod::gaia {
namespace {
constexpr float pi=3.14159265358979f;
void check(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod_gaia_sky: ")+what);}
float smooth(float a,float b,float x){const float t=std::clamp((x-a)/(b-a),0.f,1.f);return t*t*(3-2*t);}
V3 scale(const V3& v,float s){return {v[0]*s,v[1]*s,v[2]*s};}
V3 add(const V3& a,const V3& b){return {a[0]+b[0],a[1]+b[1],a[2]+b[2]};}
V3 lerp3(const V3& a,const V3& b,float t){return {a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t,a[2]+(b[2]-a[2])*t};}
V3 toLinear(const V3& c){return {std::pow(std::max(c[0],0.f),2.2f),std::pow(std::max(c[1],0.f),2.2f),std::pow(std::max(c[2],0.f),2.2f)};}
V3 chroma(const V3& c){const float l=luminance(c);return l>1e-6f?scale(c,1/l):V3{1,1,1};}
// Classic reference luminances (S18 fixture, the original environment at noon: REEnvPlanetaryLightColor1 (0.973,0.561,0.349),
// REEnvAtmosphereAmbient (0.42,0.275,0.208), REEnvStandardFogColor (0.639,0.635,0.82)). The Gaia Day state maps to
// 1.25 x (sun) / 1.0 x (ambient) these: more sun-to-shade contrast like Unity daylight; other states follow Gaia's curve.
constexpr float classicDaySun=0.6342f,classicDayAmbient=0.3009f,classicDayFog=0.6494f,sunDayLift=1.25f,ambientDayLift=1.0f;
V3 ambientOf(const GaiaProfile& p){return scale(add(add(scale(p.skyAmbient,.6f),scale(p.equatorAmbient,.35f)),scale(p.groundAmbient,.05f)),p.ambientIntensity);}
V3 sunOf(const GaiaProfile& p){return scale(p.sunColor,p.sunIntensity);}
// Gaia chroma at a luminance that follows Gaia's curve (k-scaled) but stays inside [lo,hi] x classic.
V3 mapColour(const V3& classic,const V3& gaia,float k,float hi,float strength,float chromaStrength){
 const float cl=luminance(classic);if(cl<=1e-6f)return classic;
 const float target=std::clamp(luminance(gaia)*k,cl*GaiaLimits::floor,cl*hi);
 const float l=cl+(target-cl)*strength;const V3 c=lerp3(chroma(classic),chroma(gaia),strength*chromaStrength);
 V3 out=scale(c,l);for(auto& x:out)x=std::clamp(x,0.f,1.f);
 // channel clamp can lower luminance: restore the floor by scaling (never above 1)
 const float ol=luminance(out);if(ol<cl*GaiaLimits::floor&&ol>0){const float f=cl*GaiaLimits::floor/ol;for(auto& x:out)x=std::min(1.f,x*f);}
 return out;}
float wrapAngle(float a){while(a>pi)a-=2*pi;while(a<-pi)a+=2*pi;return a;}
// SH9 basis (same order/constants as mod_gaia_sky_tool.py)
std::array<float,9> basis(const V3& d){const float x=d[0],y=d[1],z=d[2];
 return {0.282095f,0.488603f*y,0.488603f*z,0.488603f*x,1.092548f*x*y,1.092548f*y*z,0.315392f*(3*z*z-1),1.092548f*x*z,0.546274f*(x*x-y*y)};}
V3 rotY(const V3& d,float c,float s){return {d[0]*c+d[2]*s,d[1],-d[0]*s+d[2]*c};}
// Coefficients of f'(d) = f(rotY(d,phi)) (numerical 9x9 rotation over a Fibonacci sphere; exact enough for SH9).
std::array<V3,9> rotateSH(const std::array<V3,9>& sh,float phi){
 static std::vector<V3> dirs;if(dirs.empty()){constexpr int n=1024;for(int i=0;i<n;++i){const float y=1-2*(i+.5f)/n,r=std::sqrt(1-y*y),a=i*2.39996323f;dirs.push_back({r*std::cos(a),y,r*std::sin(a)});}}
 const float c=std::cos(phi),s=std::sin(phi);std::array<V3,9> out{};
 for(const auto& d:dirs){const auto bi=basis(d),bj=basis(rotY(d,c,s));V3 f{0,0,0};for(int j=0;j<9;++j)for(int k=0;k<3;++k)f[k]+=sh[j][k]*bj[j];
  for(int i=0;i<9;++i)for(int k=0;k<3;++k)out[i][k]+=f[k]*bi[i]*(4*pi/dirs.size());}
 return out;}
float azimuthOf(float degrees){return degrees*pi/180;}
}
float luminance(const V3& c){return c[0]*.2126f+c[1]*.7152f+c[2]*.0722f;}

bool gaiaSkyEnabled(const char* environmentValue,const std::string& xmlValue){
 const auto truthy=[](std::string v,bool& out){for(auto& ch:v)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  v.erase(0,v.find_first_not_of(" \t\r\n"));if(const auto e=v.find_last_not_of(" \t\r\n");e!=std::string::npos)v.erase(e+1);else v.clear();
  if(v=="1"||v=="on"||v=="true"||v=="yes"||v=="gaia"){out=true;return true;}if(v=="0"||v=="off"||v=="false"||v=="no"||v=="classic"){out=false;return true;}return false;};
 bool value=false;if(environmentValue&&truthy(environmentValue,value))return value;if(truthy(xmlValue,value))return value;return false;}
bool gaiaSkyEnabledFromProcess(const std::string& xmlValue){
 char* value=nullptr;size_t size=0;std::string env;if(_dupenv_s(&value,&size,"DF64_GAIA_SKY")==0&&value){env=value;std::free(value);return gaiaSkyEnabled(env.c_str(),xmlValue);}
 return gaiaSkyEnabled(nullptr,xmlValue);}

TimeOfDayWeights timeOfDayWeights(const V3& sun,bool hasSun,float lightLuminance){
 TimeOfDayWeights t;const float len=std::sqrt(sun[0]*sun[0]+sun[1]*sun[1]+sun[2]*sun[2]);
 const float y=len>0?sun[1]/len:-1;t.sunElevationDeg=hasSun?std::asin(std::clamp(y,-1.f,1.f))*180/pi:-90;t.rising=hasSun&&sun[0]>0;
 const float e=t.sunElevationDeg;float night=1-smooth(-10,-1,e),day=smooth(6,24,e);
 if(lightLuminance>=0){night=std::max(night,1-smooth(.22f,.40f,lightLuminance));day=std::min(day,smooth(.45f,.58f,lightLuminance));}
 day=std::min(day,1-night);const float twilight=std::max(0.f,1-night-day);
 t.w[int(TimeOfDay::Night)]=night;t.w[int(TimeOfDay::Day)]=day;t.w[int(t.rising?TimeOfDay::Morning:TimeOfDay::Evening)]=twilight;return t;}

GaiaFrame evaluate(const env::EnvironmentFrame& frame,const SkyLights& lights,const GaiaSettings& settings){
 GaiaFrame g;{const auto& pc=frame.lighting.planetaryColor;g.tod=timeOfDayWeights(lights.sun,lights.hasSun,luminance({pc[0],pc[1],pc[2]}));}const auto& P=gaiaProfiles();const auto& images=gaiaSkyImages();
 for(int s=0;s<4;++s){const float w=g.tod.w[s];if(w<=0)continue;const auto& p=P[s];
  g.gaiaSun=add(g.gaiaSun,scale(sunOf(p),w));g.gaiaAmbient=add(g.gaiaAmbient,scale(ambientOf(p),w));g.gaiaFog=add(g.gaiaFog,scale(p.fogColor,w));
  g.skyAmbient=add(g.skyAmbient,scale(p.skyAmbient,w*p.ambientIntensity));g.equatorAmbient=add(g.equatorAmbient,scale(p.equatorAmbient,w*p.ambientIntensity));g.groundAmbient=add(g.groundAmbient,scale(p.groundAmbient,w*p.ambientIntensity));
  g.fogDensity+=p.fogDensity*w;g.skyboxFogGradient+=p.skyboxFogGradient*w;g.sunSize+=p.sunSize*w;g.sunConvergence+=p.sunConvergence*w;g.postExposure+=(p.postProcessExposure-1)*w;
  auto& G=g.grading;const auto& q=p.grading;G.temperature+=q.temperature*w;G.tint+=q.tint*w;G.saturation+=q.saturation*w;G.contrast+=q.contrast*w;G.postExposure+=q.postExposure*w;
  for(int k=0;k<4;++k){G.lift[k]+=q.lift[k]*w;G.gamma[k]+=q.gamma[k]*w;G.gain[k]+=q.gain[k]*w;}G.bloomIntensity+=q.bloomIntensity*w;G.bloomThreshold+=q.bloomThreshold*w;G.vignette+=q.vignette*w;
  if(w>=.5f)G.tonemapper=q.tonemapper;}
 // ---- lighting values the original shaders bind
 const auto& day=P[int(TimeOfDay::Day)];
 const float kSun=classicDaySun*sunDayLift/luminance(sunOf(day)),kAmb=classicDayAmbient*ambientDayLift/luminance(ambientOf(day)),kFog=classicDayFog/luminance(day.fogColor);
 const float s=std::clamp(settings.strength,0.f,1.f);
 g.lighting=frame.lighting;auto& L=g.lighting;
 g.classicSun={L.planetaryColor[0],L.planetaryColor[1],L.planetaryColor[2]};g.classicAmbient={L.ambient[0],L.ambient[1],L.ambient[2]};g.classicFog={L.fogColor[0],L.fogColor[1],L.fogColor[2]};
 // chroma: Gaia sun fully; ambient 70% (Gaia's near-neutral trilight greys the LDR textures without Unity's grading);
 // fog 100% by day falling to 40% at night (Gaia's night fog is neutral grey; Darkfall's moonlit blue reads better).
 const float night=g.tod.w[int(TimeOfDay::Night)];
 g.sun=mapColour(g.classicSun,g.gaiaSun,kSun,GaiaLimits::sunLiftMax,s,1.f);g.ambient=mapColour(g.classicAmbient,g.gaiaAmbient,kAmb,GaiaLimits::ambientLiftMax,s,.7f);const float twilight=g.tod.w[int(TimeOfDay::Morning)]+g.tod.w[int(TimeOfDay::Evening)];
 g.fog=mapColour(g.classicFog,g.gaiaFog,kFog,GaiaLimits::fogLumMax,s,(1-.6f*night)*(1-.3f*twilight));   // twilight: Gaia's orange fog 70%
 const float sunRatio=luminance(g.classicSun)>1e-6f?luminance(g.sun)/luminance(g.classicSun):1.f;
 const auto relight=[&](auto& c){const V3 v{c[0],c[1],c[2]};const float l=luminance(v);if(l<=1e-6f)return;const V3 o=scale(lerp3(chroma(v),chroma(g.gaiaSun),s),l*sunRatio);for(int k=0;k<3;++k)c[k]=std::clamp(o[k],0.f,1.f);};
 L.planetaryColor={g.sun[0],g.sun[1],g.sun[2],L.planetaryColor[3]};
 if(L.planetCount>0)relight(L.planetaryLightColor[0]);
 relight(L.planetaryLightColorAveraged);
 L.ambient={g.ambient[0],g.ambient[1],g.ambient[2],L.ambient[3]};
 L.fogColor={g.fog[0],g.fog[1],g.fog[2],L.fogColor[3]};L.packedFogColor=render::packFogColorRgb({g.fog[0],g.fog[1],g.fog[2]});L.fogRender.packedColor=L.packedFogColor;   // colour only
 g.clearColor=frame.clearColor?L.packedFogColor:0;
 {const float a=luminance(g.gaiaAmbient)>1e-6f?luminance(g.ambient)/luminance(g.gaiaAmbient):0.f;g.trilightSky=scale(g.skyAmbient,a);g.trilightEquator=scale(g.equatorAmbient,a);g.trilightGround=scale(g.groundAmbient,a);}
 g.fogShaping=std::clamp(std::pow(std::max(g.fogDensity,1e-5f)/0.002f,0.1f),GaiaLimits::fogShapeMin,GaiaLimits::fogShapeMax);
 // ---- sky layers: the two strongest states (adjacent by construction), each rotated so its baked light anchor faces
 // the side of the orbit it belongs to (+X rising / -X setting); constant per state, so blending never pops.
 g.sunDirection=lights.sun;g.sunVisible=lights.hasSun?smooth(-3.f,.5f,g.tod.sunElevationDeg):0.f;
 std::array<int,4> order{0,1,2,3};std::sort(order.begin(),order.end(),[&](int a,int b){return g.tod.w[a]>g.tod.w[b];});
 const V3 fogLin=toLinear(g.fog);
 for(int i=0;i<2;++i){const int st=order[i];const float w=g.tod.w[st];if(w<=0)continue;auto& layer=g.layers[i];
  const int image=int(settings.skyFor[st]);const auto& im=images[image];const auto& p=P[st];
  const float target=st==int(TimeOfDay::Morning)?azimuthOf(90):st==int(TimeOfDay::Evening)?azimuthOf(-90):st==int(TimeOfDay::Day)?azimuthOf(-90):azimuthOf(180);
  layer.image=image;layer.weight=w;layer.rotation=wrapAngle(azimuthOf(im.anchorAzimuthDeg)-target);
  layer.exposure=luminance(fogLin)/std::max(luminance(im.horizon),1e-5f)*p.skyboxExposure;
  layer.tint=st==int(TimeOfDay::Night)?lerp3(V3{1,1,1},chroma(g.fog),.6f):st==int(TimeOfDay::Day)?lerp3(V3{1,1,1},chroma(p.skyboxTint),.3f):V3{1,1,1};   // the sunset HDRI carries its own colour
  const auto r=rotateSH(im.sh9,layer.rotation);for(int k=0;k<9;++k)for(int c=0;c<3;++c)g.sh9[k][c]+=r[k][c]*w*layer.exposure*layer.tint[c];}
 return g;}

env::EnvironmentFrame litFrame(const env::EnvironmentFrame& frame,const GaiaFrame& g){env::EnvironmentFrame f=frame;f.lighting=g.lighting;f.clearColor=g.clearColor;return f;}
env::EnvironmentFrame skyFrame(const env::EnvironmentFrame& frame,const GaiaFrame& g,const GaiaSettings& settings){
 env::EnvironmentFrame f=litFrame(frame,g);std::vector<env::SkyDraw> kept;f.skyBefore=f.planetDraws=f.skyAfter=0;
 for(const auto& d:frame.sky){
  if(d.kind==env::SkyDrawKind::SkyObject){if(!settings.keepStardome)continue;kept.push_back(d);(d.afterPlanets?f.skyAfter:f.skyBefore)++;continue;}
  std::string n=d.xml;for(auto& ch:n)ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  const bool sun=n.find("sun")!=std::string::npos;
  if(sun&&!settings.keepDarkfallSun)continue;
  if(!sun&&!settings.moonsInDaylight&&g.tod.w[int(TimeOfDay::Night)]<.5f)continue;   // the original moon meshes are dark discs against a bright Gaia sky
  kept.push_back(d);++f.planetDraws;}
 // keep runtime order: before, planets, after (the source order already is)
 f.sky=std::move(kept);if(!settings.keepDarkfallClouds)f.clouds.draw=false;return f;}

V3 irradianceSH(const std::array<V3,9>& sh,const V3& n){
 const auto b=basis(n);constexpr float a[9]={1,2.f/3,2.f/3,2.f/3,.25f,.25f,.25f,.25f,.25f};V3 e{0,0,0};
 for(int i=0;i<9;++i)for(int c=0;c<3;++c)e[c]+=sh[i][c]*b[i]*a[i];for(auto& x:e)x=std::max(x,0.f);return e;}

// ------------------------------------------------------------------------------------------------ GPU
namespace {
const char* hlsl=R"HLSL(
cbuffer Sky : register(b0) { row_major float4x4 InvViewProj; float4 Eye; float4 SunDir; float4 SunColour; float4 SunParams; float4 Fog; float4 L0; float4 T0; float4 L1; float4 T1; float4 Params; };
TextureCube Sky0:register(t0); TextureCube Sky1:register(t1); SamplerState sLinear:register(s0);
float3 rotY(float3 d,float c,float s){ return float3(d.x*c+d.z*s, d.y, -d.x*s+d.z*c); }
struct VOut{ float4 pos:SV_Position; float2 ndc:TEXCOORD0; };
VOut VS(uint id:SV_VertexID){ VOut o; float2 p=float2((id<<1)&2,id&2); o.ndc=p*float2(2,-2)+float2(-1,1); o.pos=float4(o.ndc,1,1); return o; }
float3 shoulder(float3 x){ return x<0.8 ? x : 0.8+0.2*(1-exp(-(x-0.8)/0.2)); }
float4 PS(VOut i):SV_Target{
 float4 w=mul(float4(i.ndc,1,1),InvViewProj); float3 d=normalize(w.xyz/w.w-Eye.xyz);
 float3 L=0;
 if(L0.x>0) L+=L0.x*L0.w*T0.rgb*Sky0.SampleLevel(sLinear,rotY(d,L0.y,L0.z),0).rgb;
 if(L1.x>0) L+=L1.x*L1.w*T1.rgb*Sky1.SampleLevel(sLinear,rotY(d,L1.y,L1.z),0).rgb;
 // sun disk + halo (Darkfall's sun direction, Gaia sun size / convergence / colour)
 float c=dot(d,SunDir.xyz); float ang=acos(clamp(c,-1,1));
 float disk=1-smoothstep(SunColour.w*0.55,SunColour.w*1.05,ang);
 float halo=SunParams.x*pow(saturate(c),SunParams.y)+SunParams.z*pow(saturate(c),8.0);
 float above=smoothstep(-0.03,0.02,d.y);
 L+=SunDir.w*SunColour.rgb*(disk*SunParams.w+halo)*above;
 // horizon -> fog colour (Gaia skybox fog gradient) so the server fog meets the sky; everything below is fog
 float f=1-smoothstep(-0.02,Fog.w,d.y);
 L=lerp(L,Fog.rgb,f);
 if(Params.x>0) return float4(L,1);
 return float4(pow(shoulder(L),1/2.2),1);
}
)HLSL";
ComPtr<ID3DBlob> compile(const char* entry,const char* target){ComPtr<ID3DBlob> code,errors;
 if(FAILED(D3DCompile(hlsl,std::strlen(hlsl),"mod_gaia_sky.hlsl",nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))
  throw std::runtime_error(std::string("mod_gaia_sky shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"?"));return code;}
struct CB {Mat invViewProj;V4 eye,sunDir,sunColour,sunParams,fog,l0,t0,l1,t1,params;};
struct Cube {ComPtr<ID3D11ShaderResourceView> view;std::array<V3,9> sh{};uint32_t face=0,mips=0;};
V3 decode999e5(uint32_t p){const float s=std::ldexp(1.f,int(p>>27)-24);return {float(p&511)*s,float((p>>9)&511)*s,float((p>>18)&511)*s};}
V3 faceDir(int f,float s,float t){V3 d;switch(f){case 0:d={1,-t,-s};break;case 1:d={-1,-t,s};break;case 2:d={s,1,t};break;case 3:d={s,-1,-t};break;case 4:d={s,-t,1};break;default:d={-s,-t,-1};}
 const float l=std::sqrt(d[0]*d[0]+d[1]*d[1]+d[2]*d[2]);return scale(d,1/l);}
Cube loadCube(dx11::Device& device,const std::filesystem::path& file){
 std::ifstream in(file,std::ios::binary);if(!in)throw std::runtime_error("mod_gaia_sky: missing "+file.string());
 std::vector<uint8_t> b((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
 if(b.size()<148||std::memcmp(b.data(),"DDS ",4)!=0||std::memcmp(b.data()+84,"DX10",4)!=0)throw std::runtime_error("mod_gaia_sky: not a DX10 DDS "+file.string());
 uint32_t h=0,w=0,mips=0,fmt=0,misc=0;std::memcpy(&h,b.data()+12,4);std::memcpy(&w,b.data()+16,4);std::memcpy(&mips,b.data()+28,4);std::memcpy(&fmt,b.data()+128,4);std::memcpy(&misc,b.data()+136,4);
 if(fmt!=DXGI_FORMAT_R9G9B9E5_SHAREDEXP||!(misc&4)||w!=h||!mips)throw std::runtime_error("mod_gaia_sky: expected an R9G9B9E5 cubemap "+file.string());
 std::vector<D3D11_SUBRESOURCE_DATA> init;size_t offset=148;Cube cube;cube.face=w;cube.mips=mips;
 uint32_t shMip=0;while((w>>shMip)>32&&shMip+1<mips)++shMip;
 double total=0;std::array<std::array<double,3>,9> acc{};
 for(int f=0;f<6;++f)for(uint32_t m=0;m<mips;++m){const uint32_t n=std::max(1u,w>>m);const size_t bytes=size_t(n)*n*4;if(offset+bytes>b.size())throw std::runtime_error("mod_gaia_sky: truncated "+file.string());
  init.push_back({b.data()+offset,n*4,0});
  if(m==shMip)for(uint32_t y=0;y<n;++y)for(uint32_t x=0;x<n;++x){uint32_t p;std::memcpy(&p,b.data()+offset+(size_t(y)*n+x)*4,4);const float s=(x+.5f)/n*2-1,t=(y+.5f)/n*2-1;
   const double dw=std::pow(2.0/n,2)/std::pow(1+s*s+t*t,1.5);const auto c=decode999e5(p);const auto bs=basis(faceDir(f,s,t));total+=dw;for(int k=0;k<9;++k)for(int ch=0;ch<3;++ch)acc[k][ch]+=bs[k]*c[ch]*dw;}
  offset+=bytes;}
 for(int k=0;k<9;++k)for(int ch=0;ch<3;++ch)cube.sh[k][ch]=float(acc[k][ch]*4*3.14159265358979/total);
 D3D11_TEXTURE2D_DESC d{};d.Width=d.Height=w;d.MipLevels=mips;d.ArraySize=6;d.Format=DXGI_FORMAT_R9G9B9E5_SHAREDEXP;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;d.MiscFlags=D3D11_RESOURCE_MISC_TEXTURECUBE;
 ComPtr<ID3D11Texture2D> tex;check(device.device()->CreateTexture2D(&d,init.data(),&tex),"cube texture");check(device.device()->CreateShaderResourceView(tex.Get(),nullptr,&cube.view),"cube srv");return cube;}
}
struct GaiaSky11::Impl {
 ComPtr<ID3D11VertexShader> vs;ComPtr<ID3D11PixelShader> ps;ComPtr<ID3D11Buffer> cb;ComPtr<ID3D11SamplerState> sampler;
 ComPtr<ID3D11DepthStencilState> noDepth;ComPtr<ID3D11BlendState> opaque;ComPtr<ID3D11RasterizerState> raster;std::array<Cube,4> cubes;
};
GaiaSky11::GaiaSky11(dx11::Device& device,GaiaAssets assets):impl_(std::make_unique<Impl>()){
 auto& m=*impl_;auto* dev=device.device();
 auto v=compile("VS","vs_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&m.vs),"vs");
 auto p=compile("PS","ps_5_0");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&m.ps),"ps");
 D3D11_BUFFER_DESC bd{};bd.ByteWidth=(sizeof(CB)+15)/16*16;bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&m.cb),"cb");
 D3D11_SAMPLER_DESC s{};s.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;s.AddressU=s.AddressV=s.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;s.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&s,&m.sampler),"sampler");
 D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;ds.DepthFunc=D3D11_COMPARISON_ALWAYS;check(dev->CreateDepthStencilState(&ds,&m.noDepth),"depth");
 D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;check(dev->CreateBlendState(&b,&m.opaque),"blend");
 D3D11_RASTERIZER_DESC r{};r.FillMode=D3D11_FILL_SOLID;r.CullMode=D3D11_CULL_NONE;r.DepthClipEnable=TRUE;check(dev->CreateRasterizerState(&r,&m.raster),"raster");
 const auto& images=gaiaSkyImages();for(size_t i=0;i<images.size();++i)m.cubes[i]=loadCube(device,assets.root/images[i].dds);}
GaiaSky11::~GaiaSky11()=default;
ID3D11ShaderResourceView* GaiaSky11::cube(SkyImage image)const{return impl_->cubes[size_t(image)].view.Get();}
const std::array<V3,9>& GaiaSky11::computedSh(SkyImage image)const{return impl_->cubes[size_t(image)].sh;}
void GaiaSky11::draw(ID3D11DeviceContext* c,const Mat& viewProjection,const V3& eye,const GaiaFrame& g,uint32_t width,uint32_t height,bool hdrOutput){
 auto& m=*impl_;CB v{};v.invViewProj=inverse(viewProjection);v.eye={eye[0],eye[1],eye[2],1};
 const float peak=std::max({g.gaiaSun[0],g.gaiaSun[1],g.gaiaSun[2],1e-4f});const V3 sunLin=toLinear(scale(g.gaiaSun,1/peak));
 const float radius=std::max(.004f,g.sunSize*.45f);   // Gaia sun size 0.04 -> ~1.0 degree disk radius
 v.sunDir={g.sunDirection[0],g.sunDirection[1],g.sunDirection[2],g.sunVisible};v.sunColour={sunLin[0],sunLin[1],sunLin[2],radius};
 const float low=1-smooth(5,30,g.tod.sunElevationDeg);   // larger, warmer halo for a low sun
 v.sunParams={.35f+.4f*low,std::max(60.f,g.sunConvergence*60.f*(1-.5f*low)),.05f+.10f*low,12.f};
 const V3 fogLin=toLinear(g.fog);v.fog={fogLin[0],fogLin[1],fogLin[2],std::max(.04f,g.skyboxFogGradient*.16f)};
 V4* L[2]={&v.l0,&v.l1};V4* T[2]={&v.t0,&v.t1};ID3D11ShaderResourceView* views[2]{};
 for(int i=0;i<2;++i){const auto& l=g.layers[i];if(l.image<0||l.weight<=0){*L[i]={0,1,0,0};*T[i]={1,1,1,0};continue;}
  *L[i]={l.weight,std::cos(l.rotation),std::sin(l.rotation),l.exposure};*T[i]={l.tint[0],l.tint[1],l.tint[2],0};views[i]=m.cubes[size_t(l.image)].view.Get();}
 if(!views[0])views[0]=m.cubes[0].view.Get();if(!views[1])views[1]=views[0];
 v.params={hdrOutput?1.f:0.f,0,0,0};
 D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.cb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"map");std::memcpy(map.pData,&v,sizeof v);c->Unmap(m.cb.Get(),0);
 D3D11_VIEWPORT vp{0,0,float(width),float(height),0,1};c->RSSetViewports(1,&vp);
 const float f[4]{};c->OMSetBlendState(m.opaque.Get(),f,0xffffffff);c->OMSetDepthStencilState(m.noDepth.Get(),0);c->RSSetState(m.raster.Get());c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
 c->VSSetShader(m.vs.Get(),nullptr,0);c->PSSetShader(m.ps.Get(),nullptr,0);ID3D11Buffer* b=m.cb.Get();c->PSSetConstantBuffers(0,1,&b);ID3D11SamplerState* s=m.sampler.Get();c->PSSetSamplers(0,1,&s);c->PSSetShaderResources(0,2,views);
 c->Draw(3,0);
 ID3D11ShaderResourceView* none[2]{};c->PSSetShaderResources(0,2,none);c->OMSetDepthStencilState(nullptr,0);c->RSSetState(nullptr);}
}
