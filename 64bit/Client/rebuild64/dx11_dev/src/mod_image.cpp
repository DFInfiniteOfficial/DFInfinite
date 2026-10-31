// Darkfall Infinite enhanced image pipeline (mod_image.hpp has the design). Third-party: SMAA (MIT, iryoku/smaa,
// mod_image_third_party/smaa), ACES fitted curve after Stephen Hill (MIT, BakingLab), AgX constants as published for
// Troy Sobotka's AgX (minimal polynomial form). THIRD_PARTY.md records versions and licences.
#include "mod_image.hpp"
#include "original_program.hpp"
#include "effect_data.hpp"
#include "asset_io.hpp"
#include "environment_types.hpp"
#include <d3dcompiler.h>
#include <d3d11shader.h>
#include <algorithm>
#include <cctype>
#include <cfloat>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
#pragma warning(push)
#pragma warning(disable:4505)
#include "../mod_image_third_party/smaa/AreaTex.h"
#include "../mod_image_third_party/smaa/SearchTex.h"
#pragma warning(pop)

// =====================================================================================================================
// API-neutral layer
// =====================================================================================================================
namespace df64::modimage {
namespace {
std::string lower(std::string s){std::transform(s.begin(),s.end(),s.begin(),[](unsigned char c){return char(std::tolower(c));});return s;}
std::string trim(const std::string& s){const auto a=s.find_first_not_of(" \t\r\n"),b=s.find_last_not_of(" \t\r\n");return a==std::string::npos?std::string():s.substr(a,b-a+1);}
bool toFloat(const std::string& v,float& out){char* end=nullptr;const float f=std::strtof(v.c_str(),&end);if(end==v.c_str()||*end||!std::isfinite(f))return false;out=f;return true;}
bool toBool(const std::string& v,bool& out){const auto s=lower(v);if(s=="1"||s=="true"||s=="on"||s=="yes"){out=true;return true;}if(s=="0"||s=="false"||s=="off"||s=="no"){out=false;return true;}return false;}
float lumaOf(const std::array<float,3>& c){return .2126f*c[0]+.7152f*c[1]+.0722f*c[2];}
std::array<float,3> mul3(const float m[9],const std::array<float,3>& v){   // row-vector law (v * M), as the HLSL mul(v,M)
    return {v[0]*m[0]+v[1]*m[3]+v[2]*m[6],v[0]*m[1]+v[1]*m[4]+v[2]*m[7],v[0]*m[2]+v[1]*m[5]+v[2]*m[8]};}
// ACES fitted, Stephen Hill (BakingLab, MIT): sRGB -> AP1-ish, RRT+ODT fit, back. Column-vector matrices as published,
// stored transposed here for the row-vector mul.
const float acesIn[9]={0.59719f,0.07600f,0.02840f, 0.35458f,0.90834f,0.13383f, 0.04823f,0.01566f,0.83777f};
const float acesOut[9]={1.60475f,-0.10208f,-0.00327f, -0.53108f,1.10813f,-0.07276f, -0.07367f,-0.00605f,1.07602f};
// AgX (Sobotka) minimal form: inset/outset matrices (GLSL column-major constructor order = our row-vector order).
const float agxIn[9]={0.842479062253094f,0.0423282422610123f,0.0423756549057051f,0.0784335999999992f,0.878468636469772f,0.0784336f,0.0792237451477643f,0.0791661274605434f,0.879142973793104f};
const float agxOut[9]={1.19687900512017f,-0.0528968517574562f,-0.0529716355144438f,-0.0980208811401368f,1.15190312990417f,-0.0980434501171241f,-0.0990297440797205f,-0.0989611768448433f,1.15107367264116f};
float agxContrast(float x){const float x2=x*x,x4=x2*x2;return 15.5f*x4*x2-40.14f*x4*x+31.96f*x4-6.868f*x2*x+.4298f*x2+.1191f*x-.00232f;}
}
float neutralCurve(float x,float w){x=std::max(x,0.0f);return x*(1.0f+x/(w*w))/(1.0f+x);}
float inverseNeutral(float y,float w){
    y=std::max(y,0.0f);const float iw2=1.0f/(w*w),b=1.0f-y,d=std::sqrt(b*b+4.0f*y*iw2);
    return b>=0.0f?2.0f*y/(b+d):(d-b)/(2.0f*iw2);   // rationalised root for y<1 (no cancellation near black)
}
std::array<float,3> sceneToHdr(const std::array<float,3>& s,const HdrMapping& m){
    std::array<float,3> l;for(int i=0;i<3;++i)l[i]=std::pow(std::max(s[i],0.0f),m.decodeGamma);
    const float mx=std::max({l[0],l[1],l[2]});if(mx<=1e-7f)return {0,0,0};const float k=inverseNeutral(mx,m.white)/mx;return {l[0]*k,l[1]*k,l[2]*k};
}
std::array<float,3> tonemap(Tonemap t,const std::array<float,3>& c,float white){
    std::array<float,3> o{};
    switch(t){
    case Tonemap::Neutral:{const float mx=std::max({c[0],c[1],c[2]});if(mx<=1e-7f)return {0,0,0};const float k=neutralCurve(mx,white)/mx;o={c[0]*k,c[1]*k,c[2]*k};break;}
    case Tonemap::AcesFitted:{auto v=mul3(acesIn,c);for(auto& x:v){const float a=x*(x+0.0245786f)-0.000090537f,b=x*(0.983729f*x+0.4329510f)+0.238081f;x=a/b;}o=mul3(acesOut,v);break;}
    case Tonemap::AgX:case Tonemap::AgXPunchy:{auto v=mul3(agxIn,c);
        for(auto& x:v){x=std::log2(std::max(x,1e-10f));x=std::clamp((x+12.47393f)/(12.47393f+4.026069f),0.0f,1.0f);x=agxContrast(x);}
        if(t==Tonemap::AgXPunchy){for(auto& x:v)x=std::pow(std::max(x,0.0f),1.35f);const float l=lumaOf(v);for(auto& x:v)x=l+1.4f*(x-l);}
        v=mul3(agxOut,v);for(auto& x:v)x=std::pow(std::max(x,0.0f),2.2f);o=v;break;}
    }
    for(auto& x:o)x=std::clamp(x,0.0f,1.0f);return o;
}
float midGreyCalibration(Tonemap t,const HdrMapping& m,float grey){const auto h=sceneToHdr({grey,grey,grey},m);float lo=-8,hi=8;
    for(int i=0;i<60;++i){const float mid=.5f*(lo+hi),k=std::exp2(mid);const auto d=tonemap(t,{h[0]*k,h[1]*k,h[2]*k},m.white);
        const float g=std::pow(lumaOf(d),1.0f/m.decodeGamma);(g<grey?lo:hi)=mid;}
    return std::exp2(.5f*(lo+hi));
}
std::array<float,3> displayLaw(const Settings& s,float k,const std::array<float,3>& in){
    auto h=sceneToHdr(in,s.hdr);for(auto& x:h)x*=k;const auto f=tonemap(s.tonemap,h,s.hdr.white);std::array<float,3> hn;for(int i=0;i<3;++i)hn[i]=h[i]/k;const auto n=tonemap(Tonemap::Neutral,hn,s.hdr.white);
    const float yn=std::pow(lumaOf(n),1.0f/s.hdr.decodeGamma),t=std::clamp((yn-s.preserveFrom)/std::max(s.preserveTo-s.preserveFrom,1e-4f),0.0f,1.0f),w=1.0f-s.shadowPreserve*(1.0f-t*t*(3-2*t));
    std::array<float,3> o;for(int i=0;i<3;++i)o[i]=std::pow(n[i]+(f[i]-n[i])*w,1.0f/s.hdr.decodeGamma);return o;}
float adaptExposure(float current,float target,float dt,const ExposureSettings& e){
    if(!std::isfinite(current))return target;const float rate=target>current?e.speedUp:e.speedDown;return current+(target-current)*(1.0f-std::exp(-std::max(dt,0.0f)*rate));}
std::array<float,2> taaJitter(uint32_t frame,uint32_t phases){
    const auto halton=[](uint32_t i,uint32_t b){float f=1,r=0;while(i){f/=float(b);r+=f*float(i%b);i/=b;}return r;};
    const uint32_t i=(phases?frame%phases:frame)+1;return {halton(i,2)-.5f,halton(i,3)-.5f};}
std::array<float,16> jitterProjection(std::array<float,16> m,std::array<float,2> px,uint32_t w,uint32_t h){
    for(size_t r=0;r<4;++r){m[r*4]+=m[r*4+3]*2.0f*px[0]/float(w);m[r*4+1]-=m[r*4+3]*2.0f*px[1]/float(h);}return m;}
bool parseSettings(const std::string& text,Settings& s,std::string& error){
    std::string t=text;std::replace(t.begin(),t.end(),'\n',';');std::stringstream in(t);std::string item;
    while(std::getline(in,item,';')){item=trim(item);if(item.empty()||item[0]=='#')continue;const auto eq=item.find('=');
        if(eq==std::string::npos){error="mod_image: expected key=value: "+item;return false;}
        const auto k=lower(trim(item.substr(0,eq)));const auto v=trim(item.substr(eq+1));const auto lv=lower(v);bool ok=true;
        if(k=="mode"){if(lv=="classic")s.mode=Mode::Classic;else if(lv=="enhanced")s.mode=Mode::Enhanced;else ok=false;}
        else if(k=="tonemap"){if(lv=="aces")s.tonemap=Tonemap::AcesFitted;else if(lv=="agx")s.tonemap=Tonemap::AgX;else if(lv=="agx_punchy")s.tonemap=Tonemap::AgXPunchy;else if(lv=="neutral")s.tonemap=Tonemap::Neutral;else ok=false;}
        else if(k=="exposure_ev")ok=toFloat(v,s.exposure.ev);else if(k=="auto_exposure")ok=toBool(v,s.exposure.autoExposure);
        else if(k=="auto_min_ev")ok=toFloat(v,s.exposure.minEv);else if(k=="auto_max_ev")ok=toFloat(v,s.exposure.maxEv);else if(k=="auto_key")ok=toFloat(v,s.exposure.keyLuminance);
        else if(k=="bloom")ok=toBool(v,s.bloom.enabled);
        else if(k=="bloom_mode"){if(lv=="threshold")s.bloom.mode=BloomMode::Threshold;else if(lv=="energy")s.bloom.mode=BloomMode::EnergyConserving;else ok=false;}
        else if(k=="bloom_intensity")ok=toFloat(v,s.bloom.intensity);else if(k=="bloom_threshold")ok=toFloat(v,s.bloom.threshold);else if(k=="bloom_knee")ok=toFloat(v,s.bloom.knee);
        else if(k=="glow_boost")ok=toFloat(v,s.bloom.glowBoost);else if(k=="actor_glow")ok=toFloat(v,s.bloom.actorGlow);else if(k=="bloom_levels"){float f=0;ok=toFloat(v,f)&&f>=1&&f<=8;if(ok)s.bloom.levels=uint32_t(f);}
        else if(k=="saturation")ok=toFloat(v,s.grade.saturation);else if(k=="contrast")ok=toFloat(v,s.grade.contrast);
        else if(k=="lut")s.grade.lut=v;else if(k=="lut_strength")ok=toFloat(v,s.grade.lutStrength);
        else if(k=="aa"){if(lv=="none"||lv=="off")s.aa.mode=AntiAlias::None;else if(lv=="smaa")s.aa.mode=AntiAlias::Smaa1x;else ok=false;}
        else if(k=="hdr_white"||k=="highlight_expand")ok=toFloat(v,s.hdr.white);else if(k=="taa")ok=toBool(v,s.taa.enabled);
        else{error="mod_image: unknown key "+k;return false;}
        if(!ok){error="mod_image: bad value for "+k+": "+v;return false;}}
    return validate(s,error);
}
bool applyEnvironment(Settings& s,std::string& error){
    char* v=nullptr;size_t n=0;
    if(_dupenv_s(&v,&n,"DF64_IMAGE")==0&&v){const std::string m=lower(v);free(v);v=nullptr;if(m=="classic")s.mode=Mode::Classic;else if(m=="enhanced")s.mode=Mode::Enhanced;else{error="DF64_IMAGE must be classic|enhanced";return false;}}
    if(_dupenv_s(&v,&n,"DF64_IMAGE_SETTINGS")==0&&v){const std::string t=v;free(v);return parseSettings(t,s,error);}
    return validate(s,error);
}
bool validate(const Settings& s,std::string& e){
    if(s.taa.enabled){e="mod_image: TAA is a design hook only (not implemented)";return false;}
    if(!(s.hdr.white>1.0f&&s.hdr.white<=64.0f)){e="mod_image: hdr_white must be in (1,64]";return false;}
    if(!(s.hdr.decodeGamma>=1.0f&&s.hdr.decodeGamma<=3.0f)){e="mod_image: decode gamma out of range";return false;}
    if(s.exposure.minEv>s.exposure.maxEv||s.exposure.minEv<-4||s.exposure.maxEv>2){e="mod_image: auto EV range must satisfy -4 <= min <= max <= 2";return false;}
    if(std::fabs(s.exposure.ev)>4){e="mod_image: exposure_ev limited to +-4";return false;}
    if(s.bloom.levels<1||s.bloom.levels>8||s.bloom.intensity<0||s.bloom.intensity>1||s.bloom.knee<0||s.bloom.threshold<0||s.bloom.glowBoost<0||s.bloom.glowBoost>16||!(s.bloom.actorGlow>=0&&s.bloom.actorGlow<=1)){e="mod_image: bloom settings out of range";return false;}
    if(s.grade.saturation<0||s.grade.saturation>2||s.grade.contrast<.5f||s.grade.contrast>2||s.grade.lutStrength<0||s.grade.lutStrength>1){e="mod_image: grade settings out of range";return false;}
    return true;
}
std::string describe(const Settings& s){
    static const char* tm[]={"aces","agx","agx_punchy","neutral"};std::ostringstream o;
    o<<"image: "<<(s.mode==Mode::Enhanced?"enhanced":"classic");if(s.mode==Mode::Classic)return o.str();
    o<<" tonemap "<<tm[int(s.tonemap)]<<" ev "<<s.exposure.ev<<" auto "<<(s.exposure.autoExposure?"on":"off")<<" ["<<s.exposure.minEv<<','<<s.exposure.maxEv<<"] bloom "
     <<(s.bloom.enabled?(s.bloom.mode==BloomMode::Threshold?"threshold":"energy"):"off")<<' '<<s.bloom.intensity<<" glow x"<<s.bloom.glowBoost<<" actor glow x"<<s.bloom.actorGlow<<" aa "<<(s.aa.mode==AntiAlias::Smaa1x?"smaa1x":"none")
     <<" lut "<<(s.grade.lut.empty()?std::string("neutral"):s.grade.lut.string());return o.str();
}
}

// =====================================================================================================================
// DX11 implementation
// =====================================================================================================================
namespace df64::dx11::modimage {
namespace mi=df64::modimage;
namespace {
void check(HRESULT hr,const char* what){if(FAILED(hr))throw std::runtime_error(std::string("mod_image: ")+what);}
const char* imageSource=R"(
cbuffer Globals:register(b0){
 float4 Bloom;   // threshold, knee, glowBoost, intensity
 float4 Map;     // decodeGamma, 1/W^2, calibration k, 1/decodeGamma
 float4 Tone;    // tonemap id, lutStrength, saturation, contrast
 float4 Auto;    // minEv, maxEv, log2(key), autoOn
 float4 Auto2;   // dt, speedUp, speedDown, snap
 float4 Misc;    // manualEv, bloomOn, energyMode, 1/levels
 float4 Misc2;   // centreWeight, upsample radius, lutSize, white W
 float4 Preserve;// shadowPreserve, from, to-from, k
};
cbuffer PassCb:register(b1){float4 Texel;float4 PassArg;};   // source texel (1/w,1/h,w,h); arg.x = use t1 alpha / lum mip
Texture2D<float4> Src:register(t0);Texture2D<float4> Src2:register(t1);Texture3D<float4> Lut:register(t2);Texture2D<float> Ev:register(t3);
SamplerState Lin:register(s0);SamplerState Pt:register(s1);
static const float3 LumaW=float3(.2126,.7152,.0722);
struct V{float4 pos:SV_Position;float2 uv:TEXCOORD0;};
V vsFull(uint id:SV_VertexID){V o;float2 t=float2((id<<1)&2,id&2);o.uv=t;o.pos=float4(t*float2(2,-2)+float2(-1,1),0,1);return o;}
float maxc(float3 c){return max(c.r,max(c.g,c.b));}
float neutralCurve(float x){float w2=Misc2.w*Misc2.w;x=max(x,0);return x*(1+x/w2)/(1+x);}
float inverseNeutral(float y){float iw2=Map.y;y=max(y,0);float b=1-y,d=sqrt(b*b+4*y*iw2);return b>=0?2*y/(b+d):(d-b)/(2*iw2);}
float4 sanitize(float4 v){return (any(isnan(v))||any(isinf(v)))?0:clamp(v,0,64);}
float4 psPrepare(V i):SV_Target{
 int3 p=int3(i.pos.xy,0);float4 s=sanitize(Src.Load(p));float a=PassArg.x>.5?saturate(Src2.Load(p).a):saturate(s.a);
 float3 l=pow(max(s.rgb,0),Map.x);float m=maxc(l);float3 h=m>1e-7?l*(inverseNeutral(m)/m):0;return float4(h,a);}
float exposureScale(){return Map.z*exp2(Misc.x+Ev.Load(int3(0,0,0)));}
float2 psLogLum(V i):SV_Target{
 float3 c=Src.SampleLevel(Lin,i.uv,0).rgb*Map.z;float l=max(dot(c,LumaW),1e-5);float2 d=i.uv-.5;float w=lerp(1,Misc2.x,saturate(1-length(d)*2));
 return float2(log2(l)*w,w);}
float psAdapt(V i):SV_Target{
 float2 m=Src.SampleLevel(Pt,float2(.5,.5),PassArg.y).rg;float avg=m.x/max(m.y,1e-6);float target=clamp(Auto.z-avg,Auto.x,Auto.y);
 float prev=Ev.Load(int3(0,0,0));if(Auto2.w>.5||!isfinite(prev))return target;float rate=target>prev?Auto2.y:Auto2.z;return prev+(target-prev)*(1-exp(-Auto2.x*rate));}
float3 bloomSource(float4 h,float scale){
 float3 c=h.rgb*scale;float br=maxc(c);float knee=Bloom.y;float soft=clamp(br-Bloom.x+knee,0,2*knee);soft=soft*soft/(4*knee+1e-4);
 float contrib=max(soft,br-Bloom.x)/max(br,1e-4);float3 o=Misc.z>.5?c:c*contrib;return o+c*h.a*Bloom.z;}
// 13-tap downsample (Jimenez 2014, "Next Generation Post Processing in Call of Duty: Advanced Warfare").
float3 tap(float2 uv,float2 o,float scale,bool pre){float4 h=Src.SampleLevel(Lin,uv+o*Texel.xy,0);return pre?bloomSource(h,scale):h.rgb;}
float karis(float3 c){return 1/(1+dot(c,LumaW));}
float3 down13(float2 uv,bool pre){
 float s=pre?exposureScale():1;
 float3 a=tap(uv,float2(-2,-2),s,pre),b=tap(uv,float2(0,-2),s,pre),c=tap(uv,float2(2,-2),s,pre);
 float3 d=tap(uv,float2(-1,-1),s,pre),e=tap(uv,float2(1,-1),s,pre);
 float3 f=tap(uv,float2(-2,0),s,pre),g=tap(uv,float2(0,0),s,pre),h=tap(uv,float2(2,0),s,pre);
 float3 i=tap(uv,float2(-1,1),s,pre),j=tap(uv,float2(1,1),s,pre);
 float3 k=tap(uv,float2(-2,2),s,pre),l=tap(uv,float2(0,2),s,pre),m=tap(uv,float2(2,2),s,pre);
 float3 g0=(d+e+i+j)*.25,g1=(a+b+f+g)*.25,g2=(b+c+g+h)*.25,g3=(f+g+k+l)*.25,g4=(g+h+l+m)*.25;
 if(pre){float w0=karis(g0)*.5,w1=karis(g1)*.125,w2=karis(g2)*.125,w3=karis(g3)*.125,w4=karis(g4)*.125;return (g0*w0+g1*w1+g2*w2+g3*w3+g4*w4)/(w0+w1+w2+w3+w4);}
 return g0*.5+(g1+g2+g3+g4)*.125;}
float4 psPrefilter(V i):SV_Target{return float4(down13(i.uv,true),1);}
float4 psDown(V i):SV_Target{return float4(down13(i.uv,false),1);}
float4 psUp(V i):SV_Target{   // 3x3 tent of the LOWER level, added (blend ONE,ONE) onto the current level
 float2 r=Texel.xy*Misc2.y;float3 s=Src.SampleLevel(Lin,i.uv,0).rgb*4;
 s+=(Src.SampleLevel(Lin,i.uv+float2(-r.x,0),0).rgb+Src.SampleLevel(Lin,i.uv+float2(r.x,0),0).rgb+Src.SampleLevel(Lin,i.uv+float2(0,-r.y),0).rgb+Src.SampleLevel(Lin,i.uv+float2(0,r.y),0).rgb)*2;
 s+=Src.SampleLevel(Lin,i.uv+float2(-r.x,-r.y),0).rgb+Src.SampleLevel(Lin,i.uv+float2(r.x,-r.y),0).rgb+Src.SampleLevel(Lin,i.uv+float2(-r.x,r.y),0).rgb+Src.SampleLevel(Lin,i.uv+float2(r.x,r.y),0).rgb;
 return float4(s/16,1);}
static const float3x3 AcesIn={0.59719,0.07600,0.02840, 0.35458,0.90834,0.13383, 0.04823,0.01566,0.83777};
static const float3x3 AcesOut={1.60475,-0.10208,-0.00327, -0.53108,1.10813,-0.07276, -0.07367,-0.00605,1.07602};
static const float3x3 AgxIn={0.842479062253094,0.0423282422610123,0.0423756549057051,0.0784335999999992,0.878468636469772,0.0784336,0.0792237451477643,0.0791661274605434,0.879142973793104};
static const float3x3 AgxOut={1.19687900512017,-0.0528968517574562,-0.0529716355144438,-0.0980208811401368,1.15190312990417,-0.0980434501171241,-0.0990297440797205,-0.0989611768448433,1.15107367264116};
float3 agxContrast(float3 x){float3 x2=x*x,x4=x2*x2;return 15.5*x4*x2-40.14*x4*x+31.96*x4-6.868*x2*x+.4298*x2+.1191*x-.00232;}
float3 tonemap(float3 c){
 int id=int(Tone.x+.5);float3 o;
 if(id==3){float m=maxc(c);o=m>1e-7?c*(neutralCurve(m)/m):0;}
 else if(id==0){float3 v=mul(c,AcesIn);v=(v*(v+0.0245786)-0.000090537)/(v*(0.983729*v+0.4329510)+0.238081);o=mul(v,AcesOut);}
 else{float3 v=mul(c,AgxIn);v=clamp((log2(max(v,1e-10))+12.47393)/(12.47393+4.026069),0,1);v=agxContrast(v);
  if(id==2){v=pow(max(v,0),1.35);float l=dot(v,LumaW);v=l+1.4*(v-l);}
  v=mul(v,AgxOut);o=pow(max(v,0),2.2);}
 return saturate(o);}
float4 psTonemap(V i):SV_Target{
 int3 p=int3(i.pos.xy,0);float3 c=Src.Load(p).rgb*exposureScale();
 if(Misc.y>.5){float3 b=Src2.SampleLevel(Lin,i.uv,0).rgb*Misc.w;c=Misc.z>.5?lerp(c,b,Bloom.w):c+b*Bloom.w;}
 float l=max(dot(c,LumaW),1e-7);if(abs(Tone.w-1)>1e-4)c*=pow(l/.18,Tone.w-1);
 l=dot(c,LumaW);c=max(lerp(l.xxx,c,Tone.z),0);
 float3 f=tonemap(c);
 if(Preserve.x>0){float3 hn=c/Preserve.w;float m=maxc(hn);float3 n=m>1e-7?hn*(neutralCurve(m)/m):0;n=saturate(n);
  float t=saturate((pow(dot(n,LumaW),Map.w)-Preserve.y)/Preserve.z);float w=1-Preserve.x*(1-t*t*(3-2*t));f=lerp(n,f,w);}
 float3 g=pow(f,Map.w);
 if(Tone.y>0){float n=Misc2.z;g=lerp(g,Lut.SampleLevel(Lin,g*((n-1)/n)+.5/n,0).rgb,Tone.y);}
 return float4(g,1);}
// StretchRect(R32F, LINEAR) lowering for the classic SSAO half depth (same law as post11_graph.cpp).
float4 psDepthDown(V i):SV_Target{
 const float2 p=(floor(i.pos.xy)+0.5)*PassArg.zw-0.5;const float2 b=floor(p);const float2 f=floor((p-b)*256.0)/256.0;
 const int2 m=int2(Texel.zw)-1;const int2 c0=clamp(int2(b),0,m),c1=clamp(int2(b)+1,0,m);
 const float a=Src.Load(int3(c0.x,c0.y,0)).r,bb=Src.Load(int3(c1.x,c0.y,0)).r,c=Src.Load(int3(c0.x,c1.y,0)).r,d=Src.Load(int3(c1.x,c1.y,0)).r;
 return lerp(lerp(a,bb,f.x),lerp(c,d,f.x),f.y);}
)";
// Original-program quad (post11_graph.cpp law: VertexShader NULL / bypassed vs_3_0 -> uv quad, input order by PS signature).
const char* quadSource=R"(
struct VI{float4 pos:POSITION;float2 uv:TEXCOORD0;};
struct VOA{float4 tex:TEXCOORD0;float4 pos:SV_Position;};
struct VOB{float4 pos:SV_Position;float4 tex:TEXCOORD0;};
VOA vsA(VI i){VOA o;o.tex=float4(i.uv,0,1);o.pos=i.pos;return o;}
VOB vsB(VI i){VOB o;o.pos=i.pos;o.tex=float4(i.uv,0,1);return o;}
)";
const char* smaaWrapper=R"(
Texture2D smaaColor:register(t0);Texture2D smaaEdges:register(t1);Texture2D smaaBlend:register(t2);Texture2D smaaArea:register(t3);Texture2D smaaSearch:register(t4);
struct SV{float4 pos:SV_Position;float2 uv:TEXCOORD0;float2 pix:TEXCOORD1;float4 o0:TEXCOORD2;float4 o1:TEXCOORD3;float4 o2:TEXCOORD4;};
SV fs(uint id){SV o=(SV)0;o.uv=float2((id<<1)&2,id&2);o.pos=float4(o.uv*float2(2,-2)+float2(-1,1),0,1);return o;}
SV vsSmaaEdge(uint id:SV_VertexID){SV o=fs(id);float4 off[3];SMAAEdgeDetectionVS(o.uv,off);o.o0=off[0];o.o1=off[1];o.o2=off[2];return o;}
float4 psSmaaEdge(SV i):SV_Target{float4 off[3]={i.o0,i.o1,i.o2};return float4(SMAALumaEdgeDetectionPS(i.uv,off,smaaColor),0,0);}
SV vsSmaaWeight(uint id:SV_VertexID){SV o=fs(id);float4 off[3];SMAABlendingWeightCalculationVS(o.uv,o.pix,off);o.o0=off[0];o.o1=off[1];o.o2=off[2];return o;}
float4 psSmaaWeight(SV i):SV_Target{float4 off[3]={i.o0,i.o1,i.o2};return SMAABlendingWeightCalculationPS(i.uv,i.pix,off,smaaEdges,smaaArea,smaaSearch,0);}
SV vsSmaaBlend(uint id:SV_VertexID){SV o=fs(id);SMAANeighborhoodBlendingVS(o.uv,o.o0);return o;}
float4 psSmaaBlend(SV i):SV_Target{return SMAANeighborhoodBlendingPS(i.uv,i.o0,smaaColor,smaaBlend);}
)";
std::vector<uint8_t> compile(const std::string& source,const char* name,const char* entry,const char* profile){
    ComPtr<ID3DBlob> code,errors;
    if(FAILED(D3DCompile(source.data(),source.size(),name,nullptr,nullptr,entry,profile,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))
        throw std::runtime_error(std::string("mod_image shader ")+entry+": "+(errors?static_cast<const char*>(errors->GetBufferPointer()):"?"));
    const auto* p=static_cast<const uint8_t*>(code->GetBufferPointer());return {p,p+code->GetBufferSize()};
}
UINT bindPoint(const std::vector<uint8_t>& code,const char* name){
    ComPtr<ID3D11ShaderReflection> r;check(D3DReflect(code.data(),code.size(),__uuidof(ID3D11ShaderReflection),&r),"reflect");
    D3D11_SHADER_INPUT_BIND_DESC d{};return SUCCEEDED(r->GetResourceBindingDescByName(name,&d))?d.BindPoint:UINT(-1);
}
struct Target {
    ComPtr<ID3D11Texture2D> texture;ComPtr<ID3D11RenderTargetView> rtv;ComPtr<ID3D11ShaderResourceView> srv;uint32_t w=0,h=0,mips=1;
    void create(ID3D11Device* d,uint32_t width,uint32_t height,DXGI_FORMAT f,bool mipChain=false,const void* initial=nullptr,UINT pitch=0){
        w=std::max(1u,width);h=std::max(1u,height);mips=1;if(mipChain){uint32_t m=std::max(w,h);mips=1;while(m>1){m>>=1;++mips;}}
        D3D11_TEXTURE2D_DESC t{};t.Width=w;t.Height=h;t.MipLevels=mips;t.ArraySize=1;t.Format=f;t.SampleDesc.Count=1;
        t.Usage=initial?D3D11_USAGE_IMMUTABLE:D3D11_USAGE_DEFAULT;t.BindFlags=D3D11_BIND_SHADER_RESOURCE|(initial?0u:unsigned(D3D11_BIND_RENDER_TARGET));t.MiscFlags=mipChain?D3D11_RESOURCE_MISC_GENERATE_MIPS:0;
        D3D11_SUBRESOURCE_DATA s{initial,pitch,0};check(d->CreateTexture2D(&t,initial?&s:nullptr,&texture),"texture");
        if(!initial){D3D11_RENDER_TARGET_VIEW_DESC rv{};rv.Format=f;rv.ViewDimension=D3D11_RTV_DIMENSION_TEXTURE2D;check(d->CreateRenderTargetView(texture.Get(),&rv,&rtv),"RTV");}
        check(d->CreateShaderResourceView(texture.Get(),nullptr,&srv),"SRV");
    }
};
float calibrate(const mi::Settings& s){return mi::midGreyCalibration(s.tonemap,s.hdr,s.shadowPreserve>0?0.5f*(s.preserveFrom+s.preserveTo)+0.5f*s.shadowPreserve*(s.preserveTo-0.5f*(s.preserveFrom+s.preserveTo)):0.46f);}
struct Globals {float bloom[4],map[4],tone[4],autoe[4],auto2[4],misc[4],misc2[4];float preserve[4];};
struct PassCb {float texel[4],arg[4];};
struct Vertex {float x,y,z,w,u,v;};
std::vector<uint16_t> neutralLut(uint32_t n){std::vector<uint16_t> v(size_t(n)*n*n*4);size_t i=0;
    for(uint32_t b=0;b<n;++b)for(uint32_t g=0;g<n;++g)for(uint32_t r=0;r<n;++r){v[i++]=uint16_t(std::lround(65535.0*r/(n-1)));v[i++]=uint16_t(std::lround(65535.0*g/(n-1)));v[i++]=uint16_t(std::lround(65535.0*b/(n-1)));v[i++]=65535;}return v;}
std::vector<uint16_t> loadCube(const std::filesystem::path& path,uint32_t& n){
    std::ifstream in(path);if(!in)throw std::runtime_error("mod_image: cannot open LUT "+path.string());std::string line;n=0;std::vector<uint16_t> v;size_t count=0;
    while(std::getline(in,line)){line=line.substr(0,line.find('#'));std::istringstream s(line);std::string first;if(!(s>>first))continue;
        if(first=="LUT_3D_SIZE"){s>>n;if(n<2||n>128)throw std::runtime_error("mod_image: LUT size");v.resize(size_t(n)*n*n*4);continue;}
        if(std::isalpha(static_cast<unsigned char>(first[0])))continue;   // TITLE / DOMAIN_MIN / DOMAIN_MAX (0..1 assumed)
        if(!n)throw std::runtime_error("mod_image: LUT data before LUT_3D_SIZE");float r=std::stof(first),g=0,b=0;s>>g>>b;if(count>=size_t(n)*n*n)throw std::runtime_error("mod_image: LUT too long");
        const float c[3]={r,g,b};for(int k=0;k<3;++k)v[count*4+k]=uint16_t(std::lround(std::clamp(c[k],0.0f,1.0f)*65535.0f));v[count*4+3]=65535;++count;}
    if(!n||count!=size_t(n)*n*n)throw std::runtime_error("mod_image: LUT incomplete "+path.string());return v;}
}

struct ImagePipeline11::Impl {
    Device& device;Options options;uint32_t width=0,height=0;post::Sizes sizes;bool side=false,classicPass=false;
    Target scene,classicOut,hdr,lum,ev[2],toneMapped,edges,blend,velocity,depth,depthScaled,sphere,black,area,search;
    std::vector<Target> bloomLevels;int evCurrent=0;bool firstRun=true;
    ComPtr<ID3D11Texture3D> lutTexture;ComPtr<ID3D11ShaderResourceView> lut;uint32_t lutSize=0;
    ComPtr<ID3D11VertexShader> vsFull;ComPtr<ID3D11PixelShader> psPrepare,psLogLum,psAdapt,psPrefilter,psDown,psUp,psTonemap,psDepthDown;
    ComPtr<ID3D11VertexShader> vsEdge,vsWeight,vsBlend;ComPtr<ID3D11PixelShader> psEdge,psWeight,psBlend;UINT smaaLinear[3]={},smaaPoint[3]={};
    ComPtr<ID3D11Buffer> globals,passCb,quad;ComPtr<ID3D11InputLayout> layout;std::vector<uint8_t> vsA,vsB;
    ComPtr<ID3D11SamplerState> linearClamp,pointClamp,clampLaw,wrapLaw;ComPtr<ID3D11RasterizerState> raster;ComPtr<ID3D11DepthStencilState> noDepth;ComPtr<ID3D11BlendState> opaque,additive;
    std::unique_ptr<OriginalProgram> s4;render::EffectData s4Data;ID3D11DepthStencilView* sceneDepth=nullptr;float calibration=1;
    // timings
    ComPtr<ID3D11Query> disjoint;std::vector<ComPtr<ID3D11Query>> stamps;std::vector<std::string> stampNames;size_t stampCount=0;bool timed=false;
    explicit Impl(Device& d):device(d){}
    void stamp(ID3D11DeviceContext* c,const char* name){if(!timed)return;if(stampCount>=stamps.size()){D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP,0};ComPtr<ID3D11Query> s;check(device.device()->CreateQuery(&q,&s),"timestamp");stamps.push_back(s);stampNames.emplace_back();}
        c->End(stamps[stampCount].Get());stampNames[stampCount]=name;++stampCount;}
    void pass(ID3D11DeviceContext* c,ID3D11PixelShader* ps,ID3D11RenderTargetView* rt,uint32_t w,uint32_t h,std::initializer_list<ID3D11ShaderResourceView*> srvs,const float texel[4],const float arg[4],bool add=false){
        PassCb p{};std::memcpy(p.texel,texel,16);if(arg)std::memcpy(p.arg,arg,16);c->UpdateSubresource(passCb.Get(),0,nullptr,&p,0,0);
        ID3D11ShaderResourceView* none[8]={};c->PSSetShaderResources(0,8,none);
        c->OMSetRenderTargets(1,&rt,nullptr);D3D11_VIEWPORT vp{0,0,float(w),float(h),0,1};c->RSSetViewports(1,&vp);
        c->OMSetBlendState(add?additive.Get():opaque.Get(),nullptr,0xffffffffu);
        std::vector<ID3D11ShaderResourceView*> v(srvs);v.resize(4,nullptr);v[2]=v[2]?v[2]:lut.Get();v[3]=v[3]?v[3]:ev[evCurrent].srv.Get();
        c->PSSetShaderResources(0,4,v.data());c->VSSetShader(vsFull.Get(),nullptr,0);c->PSSetShader(ps,nullptr,0);c->Draw(3,0);
    }
    void common(ID3D11DeviceContext* c){
        c->IASetInputLayout(nullptr);c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->RSSetState(raster.Get());c->OMSetDepthStencilState(noDepth.Get(),0);
        ID3D11SamplerState* s[2]={linearClamp.Get(),pointClamp.Get()};c->PSSetSamplers(0,2,s);ID3D11Buffer* b[2]={globals.Get(),passCb.Get()};c->PSSetConstantBuffers(0,2,b);
        c->GSSetShader(nullptr,nullptr,0);c->HSSetShader(nullptr,nullptr,0);c->DSSetShader(nullptr,nullptr,0);
    }
    void loadS4(const std::string& variant){
        s4Data=render::readEffectData(readAsset(options.postPacks/variant/L"pp_finalhdrl_3"/L"effect.dfe"));
        if(s4Data.techniques.empty()||s4Data.techniques[0].passes.empty())throw std::runtime_error("mod_image: pp_finalhdrl_3 technique missing");
        const auto& pass=s4Data.techniques[0].passes[0];if(pass.pixel>=s4Data.programs.size()||!s4Data.programs[pass.pixel].failure.empty())throw std::runtime_error("mod_image: pp_finalhdrl_3 pixel program missing");
        const auto& ps=s4Data.programs[pass.pixel].bytecode;ComPtr<ID3D11ShaderReflection> r;check(D3DReflect(ps.data(),ps.size(),__uuidof(ID3D11ShaderReflection),&r),"S4 reflect");
        D3D11_SIGNATURE_PARAMETER_DESC d{};check(r->GetInputParameterDesc(0,&d),"S4 input");const bool positionFirst=d.SystemValueType==D3D_NAME_POSITION;
        std::vector<SemanticName> semantics;for(const auto& u:s4Data.uniforms)semantics.push_back({u.first,u.second});s4=std::make_unique<OriginalProgram>(device,positionFirst?vsB:vsA,ps,semantics);
    }
    std::string address(const std::string& sampler)const{for(const auto& s:s4Data.samplers)if(s.name==sampler)for(const auto& [k,v]:s.states){std::string a=k,b=v;
        std::transform(a.begin(),a.end(),a.begin(),[](unsigned char ch){return char(std::tolower(ch));});std::transform(b.begin(),b.end(),b.begin(),[](unsigned char ch){return char(std::tolower(ch));});if(a=="addressu")return b;}return "clamp";}
    void updateGlobals(ID3D11DeviceContext* c,float dt,bool snap){
        const auto& s=options.settings;Globals g{};const float w=s.hdr.white;
        const float bl[4]={s.bloom.threshold,std::max(s.bloom.knee,1e-4f),s.bloom.glowBoost,s.bloom.intensity};std::memcpy(g.bloom,bl,16);
        const float mp[4]={s.hdr.decodeGamma,1.0f/(w*w),calibration,1.0f/s.hdr.decodeGamma};std::memcpy(g.map,mp,16);
        const float tn[4]={float(int(s.tonemap)),lut?s.grade.lutStrength:0.0f,s.grade.saturation,s.grade.contrast};std::memcpy(g.tone,tn,16);
        const float au[4]={s.exposure.minEv,s.exposure.maxEv,std::log2(std::max(s.exposure.keyLuminance,1e-4f)),s.exposure.autoExposure?1.0f:0.0f};std::memcpy(g.autoe,au,16);
        const float a2[4]={dt,s.exposure.speedUp,s.exposure.speedDown,snap?1.0f:0.0f};std::memcpy(g.auto2,a2,16);
        const float ms[4]={s.exposure.ev,s.bloom.enabled?1.0f:0.0f,s.bloom.mode==mi::BloomMode::EnergyConserving?1.0f:0.0f,1.0f/float(bloomLevels.size()?bloomLevels.size():1)};std::memcpy(g.misc,ms,16);
        const float m2[4]={s.exposure.centreWeight,s.bloom.radius,float(lutSize),w};std::memcpy(g.misc2,m2,16);
        const float pr[4]={s.shadowPreserve,s.preserveFrom,std::max(s.preserveTo-s.preserveFrom,1e-4f),calibration};std::memcpy(g.preserve,pr,16);
        c->UpdateSubresource(globals.Get(),0,nullptr,&g,0,0);
    }
    void configure(){
        std::string error;if(!mi::validate(options.settings,error))throw std::runtime_error(error);
        calibration=calibrate(options.settings);
        auto* d=device.device();const auto& g=options.settings.grade;std::vector<uint16_t> data;uint32_t n=32;
        if(g.lut.empty())data=neutralLut(n);else data=loadCube(g.lut,n);
        D3D11_TEXTURE3D_DESC t{};t.Width=t.Height=t.Depth=n;t.MipLevels=1;t.Format=DXGI_FORMAT_R16G16B16A16_UNORM;t.Usage=D3D11_USAGE_IMMUTABLE;t.BindFlags=D3D11_BIND_SHADER_RESOURCE;
        D3D11_SUBRESOURCE_DATA s{data.data(),n*8,n*n*8};lutTexture.Reset();lut.Reset();check(d->CreateTexture3D(&t,&s,&lutTexture),"LUT");check(d->CreateShaderResourceView(lutTexture.Get(),nullptr,&lut),"LUT SRV");lutSize=n;
        if(g.lut.empty()&&g.lutStrength>0)lutSize=n;   // neutral LUT still sampled (identity, measured by the tests)
    }
};

ImagePipeline11::ImagePipeline11(Device& device,uint32_t w,uint32_t h,const Options& o):impl_(std::make_unique<Impl>(device)){
    auto& m=*impl_;m.options=o;m.width=w;m.height=h;m.sizes=post::sizesFor(w,h);auto* d=device.device();auto* c=device.context();
    m.configure();
    const std::string src(imageSource);
    {const auto v=compile(src,"mod_image","vsFull","vs_5_0");check(d->CreateVertexShader(v.data(),v.size(),nullptr,&m.vsFull),"VS");}
    const auto ps=[&](const char* e,ComPtr<ID3D11PixelShader>& out){const auto p=compile(src,"mod_image",e,"ps_5_0");check(d->CreatePixelShader(p.data(),p.size(),nullptr,&out),e);};
    ps("psPrepare",m.psPrepare);ps("psLogLum",m.psLogLum);ps("psAdapt",m.psAdapt);ps("psPrefilter",m.psPrefilter);ps("psDown",m.psDown);ps("psUp",m.psUp);ps("psTonemap",m.psTonemap);ps("psDepthDown",m.psDepthDown);
    {D3D11_BUFFER_DESC b{};b.ByteWidth=sizeof(Globals);b.Usage=D3D11_USAGE_DEFAULT;b.BindFlags=D3D11_BIND_CONSTANT_BUFFER;check(d->CreateBuffer(&b,nullptr,&m.globals),"globals");
     b.ByteWidth=sizeof(PassCb);check(d->CreateBuffer(&b,nullptr,&m.passCb),"pass cb");}
    const auto sampler=[&](D3D11_FILTER f,D3D11_TEXTURE_ADDRESS_MODE a,UINT aniso,ComPtr<ID3D11SamplerState>& out){D3D11_SAMPLER_DESC s{};s.Filter=f;s.AddressU=s.AddressV=s.AddressW=a;s.MaxAnisotropy=aniso;s.MaxLOD=FLT_MAX;s.ComparisonFunc=D3D11_COMPARISON_NEVER;check(d->CreateSamplerState(&s,&out),"sampler");};
    sampler(D3D11_FILTER_MIN_MAG_MIP_LINEAR,D3D11_TEXTURE_ADDRESS_CLAMP,1,m.linearClamp);sampler(D3D11_FILTER_MIN_MAG_MIP_POINT,D3D11_TEXTURE_ADDRESS_CLAMP,1,m.pointClamp);
    sampler(D3D11_FILTER_ANISOTROPIC,D3D11_TEXTURE_ADDRESS_CLAMP,8,m.clampLaw);sampler(D3D11_FILTER_ANISOTROPIC,D3D11_TEXTURE_ADDRESS_WRAP,8,m.wrapLaw);   // original S4 law
    {D3D11_RASTERIZER_DESC r{};r.FillMode=D3D11_FILL_SOLID;r.CullMode=D3D11_CULL_NONE;r.DepthClipEnable=TRUE;check(d->CreateRasterizerState(&r,&m.raster),"raster");
     D3D11_DEPTH_STENCIL_DESC z{};z.DepthEnable=FALSE;z.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;z.DepthFunc=D3D11_COMPARISON_ALWAYS;check(d->CreateDepthStencilState(&z,&m.noDepth),"depth state");
     D3D11_BLEND_DESC b{};auto& t=b.RenderTarget[0];t.RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;t.SrcBlend=t.SrcBlendAlpha=D3D11_BLEND_ONE;t.DestBlend=t.DestBlendAlpha=D3D11_BLEND_ZERO;t.BlendOp=t.BlendOpAlpha=D3D11_BLEND_OP_ADD;check(d->CreateBlendState(&b,&m.opaque),"blend");
     t.BlendEnable=TRUE;t.DestBlend=t.DestBlendAlpha=D3D11_BLEND_ONE;check(d->CreateBlendState(&b,&m.additive),"additive");}
    // Targets.
    m.scene.create(d,w,h,DXGI_FORMAT_R16G16B16A16_FLOAT);m.hdr.create(d,w,h,DXGI_FORMAT_R16G16B16A16_FLOAT);
    m.toneMapped.create(d,w,h,DXGI_FORMAT_R8G8B8A8_UNORM);
    {uint32_t bw=w,bh=h;for(uint32_t i=0;i<o.settings.bloom.levels;++i){bw=std::max(1u,bw/2);bh=std::max(1u,bh/2);Target t;t.create(d,bw,bh,DXGI_FORMAT_R11G11B10_FLOAT);m.bloomLevels.push_back(std::move(t));if(bw==1&&bh==1)break;}}
    m.lum.create(d,256,256,DXGI_FORMAT_R16G16_FLOAT,true);
    const float zero[4]={0,0,0,0};for(auto& e:m.ev){e.create(d,1,1,DXGI_FORMAT_R32_FLOAT);c->ClearRenderTargetView(e.rtv.Get(),zero);}
    // SMAA (MIT): luma edges, preset HIGH, metrics from a constant buffer (one compile for every size).
    if(o.settings.aa.mode==mi::AntiAlias::Smaa1x){
        std::ifstream in(o.smaaSource,std::ios::binary);if(!in)throw std::runtime_error("mod_image: SMAA source missing: "+o.smaaSource.string());
        std::stringstream ss;ss<<in.rdbuf();
        const std::string s="#define SMAA_HLSL_4_1 1\n#define SMAA_PRESET_HIGH 1\ncbuffer SmaaConstants:register(b0){float4 SmaaMetrics;};\n#define SMAA_RT_METRICS SmaaMetrics\n"+ss.str()+smaaWrapper;
        const auto vs=[&](const char* e,ComPtr<ID3D11VertexShader>& out){const auto v=compile(s,"SMAA.hlsl",e,"vs_5_0");check(d->CreateVertexShader(v.data(),v.size(),nullptr,&out),e);};
        const auto psS=[&](const char* e,ComPtr<ID3D11PixelShader>& out,int i){const auto p=compile(s,"SMAA.hlsl",e,"ps_5_0");check(d->CreatePixelShader(p.data(),p.size(),nullptr,&out),e);m.smaaLinear[i]=bindPoint(p,"LinearSampler");m.smaaPoint[i]=bindPoint(p,"PointSampler");};
        vs("vsSmaaEdge",m.vsEdge);vs("vsSmaaWeight",m.vsWeight);vs("vsSmaaBlend",m.vsBlend);psS("psSmaaEdge",m.psEdge,0);psS("psSmaaWeight",m.psWeight,1);psS("psSmaaBlend",m.psBlend,2);
        m.edges.create(d,w,h,DXGI_FORMAT_R8G8_UNORM);m.blend.create(d,w,h,DXGI_FORMAT_R8G8B8A8_UNORM);
        m.area.create(d,AREATEX_WIDTH,AREATEX_HEIGHT,DXGI_FORMAT_R8G8_UNORM,false,areaTexBytes,AREATEX_PITCH);
        m.search.create(d,SEARCHTEX_WIDTH,SEARCHTEX_HEIGHT,DXGI_FORMAT_R8_UNORM,false,searchTexBytes,SEARCHTEX_PITCH);
    }
    // Classic SSAO / motion blur, unchanged: side targets + the original S4 program (bloom input black).
    m.side=o.classicEffects.enabled&&(o.classicEffects.motionBlur||o.classicEffects.ssao);
    if(m.side){
        m.vsA=compile(quadSource,"mod_image_quad","vsA","vs_5_0");m.vsB=compile(quadSource,"mod_image_quad","vsB","vs_5_0");
        const D3D11_INPUT_ELEMENT_DESC layout[]={{"POSITION",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};
        check(d->CreateInputLayout(layout,2,m.vsA.data(),m.vsA.size(),&m.layout),"quad layout");
        D3D11_BUFFER_DESC bd{};bd.ByteWidth=4*sizeof(Vertex);bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_VERTEX_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(d->CreateBuffer(&bd,nullptr,&m.quad),"quad");
        m.velocity.create(d,w,h,DXGI_FORMAT_R16G16_FLOAT);m.depth.create(d,w,h,DXGI_FORMAT_R32_FLOAT);m.depthScaled.create(d,m.sizes.depthW,m.sizes.depthH,DXGI_FORMAT_R32_FLOAT);
        const auto texels=post::sphereTexels();m.sphere.create(d,4,4,DXGI_FORMAT_B8G8R8A8_UNORM,false,texels.data(),16);
        const uint32_t blackTexel=0;m.black.create(d,1,1,DXGI_FORMAT_B8G8R8A8_UNORM,false,&blackTexel,4);
        m.classicOut.create(d,w,h,DXGI_FORMAT_R16G16B16A16_FLOAT);
        m.loadS4(o.classicEffects.motionBlur&&o.classicEffects.ssao?"mb_ssao":o.classicEffects.motionBlur?"mb":"ssao");m.classicPass=true;
    }
    if(o.settings.timings){D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};check(d->CreateQuery(&q,&m.disjoint),"disjoint query");}
}
ImagePipeline11::~ImagePipeline11()=default;
const mi::Settings& ImagePipeline11::settings()const{return impl_->options.settings;}
void ImagePipeline11::setSettings(const mi::Settings& s){
    auto& m=*impl_;if(s.aa.mode!=m.options.settings.aa.mode||s.bloom.levels!=m.options.settings.bloom.levels||s.timings!=m.options.settings.timings)throw std::runtime_error("mod_image: AA mode / bloom levels / timings need a rebuild");
    const auto lutChanged=s.grade.lut!=m.options.settings.grade.lut;m.options.settings=s;if(lutChanged)m.configure();else{std::string e;if(!mi::validate(s,e))throw std::runtime_error(e);m.calibration=calibrate(s);}
}
void ImagePipeline11::begin(ID3D11DeviceContext* c,uint32_t color,ID3D11DepthStencilView* depth){
    auto& m=*impl_;m.sceneDepth=depth;
    const float rgb0[4]={float((color>>16)&0xff)/255.0f,float((color>>8)&0xff)/255.0f,float(color&0xff)/255.0f,0.0f};c->ClearRenderTargetView(m.scene.rtv.Get(),rgb0);
    if(m.side){const float zero[4]={0,0,0,0};c->ClearRenderTargetView(m.velocity.rtv.Get(),zero);c->ClearRenderTargetView(m.depth.rtv.Get(),zero);
        ID3D11RenderTargetView* t[3]={m.scene.rtv.Get(),m.velocity.rtv.Get(),m.depth.rtv.Get()};c->OMSetRenderTargets(3,t,depth);}
    else{ID3D11RenderTargetView* t=m.scene.rtv.Get();c->OMSetRenderTargets(1,&t,depth);}
}
void ImagePipeline11::endSideTargets(ID3D11DeviceContext* c){
    auto& m=*impl_;if(!m.side)return;m.common(c);
    const float texel[4]={1.0f/m.depth.w,1.0f/m.depth.h,float(m.depth.w),float(m.depth.h)},arg[4]={0,0,float(m.depth.w)/float(m.depthScaled.w),float(m.depth.h)/float(m.depthScaled.h)};
    m.pass(c,m.psDepthDown.Get(),m.depthScaled.rtv.Get(),m.depthScaled.w,m.depthScaled.h,{m.depth.srv.Get()},texel,arg);
    ID3D11ShaderResourceView* none[8]={};c->PSSetShaderResources(0,8,none);ID3D11RenderTargetView* scene=m.scene.rtv.Get();c->OMSetRenderTargets(1,&scene,m.sceneDepth);
}
void ImagePipeline11::run(ID3D11DeviceContext* c,const post::Frame& f,ID3D11RenderTargetView* back,float dt,bool reset){
    auto& m=*impl_;const auto& s=m.options.settings;m.timed=s.timings;m.stampCount=0;
    if(m.timed)c->Begin(m.disjoint.Get());m.stamp(c,"start");
    ID3D11ShaderResourceView* none[8]={};c->PSSetShaderResources(0,8,none);
    ID3D11ShaderResourceView* sceneColour=m.scene.srv.Get();
    if(m.classicPass){   // original S4 (velocity blur + SSAO), bloom = black, into float: classic effects kept as they are
        auto& p=*m.s4;const float range=f.farPlane-f.nearPlane;const float cam[4]={f.nearPlane,f.farPlane,1.0f/range,range},bb[2]={float(m.width),float(m.height)};
        const auto& k=post::Constants{};p.floats("REPCameraParameters",cam,4);p.floats("REPBackBufferParameters",bb,2);
        p.floats("REPSSAO_Parameters",k.ssao.data(),4);p.floats("REPSSAO_Parameters_2",k.ssao2.data(),4);p.floats("REPSSAO_Factor",&k.ssaoFactor,1);
        const float t=float(f.totalTime),time[4]={t,float(f.frameTime),t,std::sin(t)};p.floats("REPTimeParams",time,4);
        if(f.lighting){p.floats("REEnvStandardFogParams",f.lighting->fogParams.data(),4);p.floats("REEnvStandardFogColor",f.lighting->fogColor.data(),4);}
        ID3D11ShaderResourceView* v[]={m.black.srv.Get(),m.scene.srv.Get(),m.velocity.srv.Get(),m.depth.srv.Get(),m.depthScaled.srv.Get(),m.sphere.srv.Get()};
        const char* n[]={"BloomSampler","SceneSampler","VelocitySampler","ZBufferSampler","ZBufferScaledSampler","Sphere4x4_16_Sampler"};
        for(size_t i=0;i<6;++i){p.texture(n[i],v[i]);p.sampler(n[i],m.address(n[i])=="wrap"?m.wrapLaw.Get():m.clampLaw.Get());}
        const auto q=post::quad(m.width,m.height,post::UvRect{});Vertex vx[4];
        for(int i=0;i<4;++i)vx[i]={(q[i].x+0.5f)/float(m.width)*2.0f-1.0f,1.0f-(q[i].y+0.5f)/float(m.height)*2.0f,q[i].z,1.0f,q[i].uv[0],q[i].uv[1]};
        D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.quad.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"quad map");std::memcpy(map.pData,vx,sizeof vx);c->Unmap(m.quad.Get(),0);
        ID3D11RenderTargetView* rt=m.classicOut.rtv.Get();c->OMSetRenderTargets(1,&rt,nullptr);D3D11_VIEWPORT vp{0,0,float(m.width),float(m.height),0,1};c->RSSetViewports(1,&vp);
        c->RSSetState(m.raster.Get());c->OMSetDepthStencilState(m.noDepth.Get(),0);c->OMSetBlendState(m.opaque.Get(),nullptr,0xffffffffu);
        const UINT stride=sizeof(Vertex),offset=0;ID3D11Buffer* b=m.quad.Get();c->IASetVertexBuffers(0,1,&b,&stride,&offset);c->IASetInputLayout(m.layout.Get());c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
        p.bind(c);c->Draw(4,0);c->PSSetShaderResources(0,8,none);sceneColour=m.classicOut.srv.Get();m.stamp(c,"classic_ssao_mb");
    }
    m.common(c);const bool snap=reset||m.firstRun;m.firstRun=false;
    // Exposure state: EV texture holds the adapted AUTO EV (manual EV is added in the shaders).
    if(!s.exposure.autoExposure){const float zero[4]={0,0,0,0};c->ClearRenderTargetView(m.ev[m.evCurrent].rtv.Get(),zero);}
    m.updateGlobals(c,dt,snap);
    const float fullTexel[4]={1.0f/m.width,1.0f/m.height,float(m.width),float(m.height)};
    {const float arg[4]={m.classicPass?1.0f:0.0f,0,0,0};m.pass(c,m.psPrepare.Get(),m.hdr.rtv.Get(),m.width,m.height,{sceneColour,m.scene.srv.Get()},fullTexel,arg);m.stamp(c,"prepare_hdr");}
    if(s.exposure.autoExposure){
        const float lt[4]={1.0f/256,1.0f/256,256,256};m.pass(c,m.psLogLum.Get(),m.lum.rtv.Get(),256,256,{m.hdr.srv.Get()},lt,nullptr);
        c->OMSetRenderTargets(0,nullptr,nullptr);c->GenerateMips(m.lum.srv.Get());
        const int prev=m.evCurrent;m.evCurrent^=1;const float arg[4]={0,float(m.lum.mips-1),0,0};
        ID3D11ShaderResourceView* prevEv=m.ev[prev].srv.Get();
        PassCb p{};std::memcpy(p.texel,lt,16);std::memcpy(p.arg,arg,16);c->UpdateSubresource(m.passCb.Get(),0,nullptr,&p,0,0);
        c->PSSetShaderResources(0,8,none);ID3D11RenderTargetView* rt=m.ev[m.evCurrent].rtv.Get();c->OMSetRenderTargets(1,&rt,nullptr);D3D11_VIEWPORT vp{0,0,1,1,0,1};c->RSSetViewports(1,&vp);
        c->OMSetBlendState(m.opaque.Get(),nullptr,0xffffffffu);ID3D11ShaderResourceView* v[4]={m.lum.srv.Get(),nullptr,m.lut.Get(),prevEv};c->PSSetShaderResources(0,4,v);
        c->VSSetShader(m.vsFull.Get(),nullptr,0);c->PSSetShader(m.psAdapt.Get(),nullptr,0);c->Draw(3,0);c->PSSetShaderResources(0,8,none);m.stamp(c,"auto_exposure");
    }
    if(s.bloom.enabled&&!m.bloomLevels.empty()){
        auto& L=m.bloomLevels;m.pass(c,m.psPrefilter.Get(),L[0].rtv.Get(),L[0].w,L[0].h,{m.hdr.srv.Get()},fullTexel,nullptr);
        for(size_t i=1;i<L.size();++i){const float t[4]={1.0f/L[i-1].w,1.0f/L[i-1].h,float(L[i-1].w),float(L[i-1].h)};m.pass(c,m.psDown.Get(),L[i].rtv.Get(),L[i].w,L[i].h,{L[i-1].srv.Get()},t,nullptr);}
        m.stamp(c,"bloom_down");
        for(size_t i=L.size()-1;i>0;--i){const float t[4]={1.0f/L[i].w,1.0f/L[i].h,float(L[i].w),float(L[i].h)};m.pass(c,m.psUp.Get(),L[i-1].rtv.Get(),L[i-1].w,L[i-1].h,{L[i].srv.Get()},t,nullptr,true);}
        m.stamp(c,"bloom_up");
    }
    const bool smaa=s.aa.mode==mi::AntiAlias::Smaa1x&&m.psEdge;
    m.pass(c,m.psTonemap.Get(),smaa?m.toneMapped.rtv.Get():back,m.width,m.height,{m.hdr.srv.Get(),m.bloomLevels.empty()?nullptr:m.bloomLevels[0].srv.Get()},fullTexel,nullptr);
    m.stamp(c,"tonemap_grade");
    if(smaa){
        const float metrics[4]={1.0f/m.width,1.0f/m.height,float(m.width),float(m.height)};PassCb p{};std::memcpy(p.texel,metrics,16);
        c->UpdateSubresource(m.passCb.Get(),0,nullptr,&p,0,0);ID3D11Buffer* cb=m.passCb.Get();c->VSSetConstantBuffers(0,1,&cb);c->PSSetConstantBuffers(0,1,&cb);   // float4 SmaaMetrics at b0
        const auto smaaPass=[&](ID3D11VertexShader* vs,ID3D11PixelShader* ps,int idx,ID3D11RenderTargetView* rt,std::initializer_list<ID3D11ShaderResourceView*> srvs){
            c->PSSetShaderResources(0,8,none);c->OMSetRenderTargets(1,&rt,nullptr);D3D11_VIEWPORT vp{0,0,float(m.width),float(m.height),0,1};c->RSSetViewports(1,&vp);
            std::vector<ID3D11ShaderResourceView*> v(srvs);c->PSSetShaderResources(0,UINT(v.size()),v.data());
            if(m.smaaLinear[idx]!=UINT(-1)){ID3D11SamplerState* l=m.linearClamp.Get();c->PSSetSamplers(m.smaaLinear[idx],1,&l);}
            if(m.smaaPoint[idx]!=UINT(-1)){ID3D11SamplerState* pp=m.pointClamp.Get();c->PSSetSamplers(m.smaaPoint[idx],1,&pp);}
            c->VSSetShader(vs,nullptr,0);c->PSSetShader(ps,nullptr,0);c->Draw(3,0);};
        const float zero[4]={0,0,0,0};c->ClearRenderTargetView(m.edges.rtv.Get(),zero);c->ClearRenderTargetView(m.blend.rtv.Get(),zero);
        smaaPass(m.vsEdge.Get(),m.psEdge.Get(),0,m.edges.rtv.Get(),{m.toneMapped.srv.Get()});m.stamp(c,"smaa_edges");
        smaaPass(m.vsWeight.Get(),m.psWeight.Get(),1,m.blend.rtv.Get(),{nullptr,m.edges.srv.Get(),nullptr,m.area.srv.Get(),m.search.srv.Get()});m.stamp(c,"smaa_weights");
        smaaPass(m.vsBlend.Get(),m.psBlend.Get(),2,back,{m.toneMapped.srv.Get(),nullptr,m.blend.srv.Get()});m.stamp(c,"smaa_blend");
        ID3D11Buffer* b[2]={m.globals.Get(),m.passCb.Get()};c->PSSetConstantBuffers(0,2,b);
    }
    c->PSSetShaderResources(0,8,none);
    if(m.timed)c->End(m.disjoint.Get());
}
std::vector<PassTime> ImagePipeline11::resolveTimings(ID3D11DeviceContext* c){
    auto& m=*impl_;std::vector<PassTime> out;if(!m.disjoint||m.stampCount<2)return out;D3D11_QUERY_DATA_TIMESTAMP_DISJOINT dj{};
    while(c->GetData(m.disjoint.Get(),&dj,sizeof dj,0)==S_FALSE){}
    if(dj.Disjoint||!dj.Frequency)return out;std::vector<UINT64> t(m.stampCount);
    for(size_t i=0;i<m.stampCount;++i)while(c->GetData(m.stamps[i].Get(),&t[i],sizeof(UINT64),0)==S_FALSE){}
    for(size_t i=1;i<m.stampCount;++i)out.push_back({m.stampNames[i],double(t[i]-t[i-1])*1000.0/double(dj.Frequency)});
    out.push_back({"total",double(t[m.stampCount-1]-t[0])*1000.0/double(dj.Frequency)});return out;
}
float ImagePipeline11::readExposureEv(ID3D11DeviceContext* c){
    auto& m=*impl_;D3D11_TEXTURE2D_DESC d{};m.ev[m.evCurrent].texture->GetDesc(&d);d.Usage=D3D11_USAGE_STAGING;d.BindFlags=0;d.CPUAccessFlags=D3D11_CPU_ACCESS_READ;d.MiscFlags=0;
    ComPtr<ID3D11Texture2D> st;check(m.device.device()->CreateTexture2D(&d,nullptr,&st),"EV staging");c->CopyResource(st.Get(),m.ev[m.evCurrent].texture.Get());
    D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(st.Get(),0,D3D11_MAP_READ,0,&map),"EV map");float v=0;std::memcpy(&v,map.pData,4);c->Unmap(st.Get(),0);return v+m.options.settings.exposure.ev;
}
ID3D11Texture2D* ImagePipeline11::scene()const{return impl_->scene.texture.Get();}
ID3D11Texture2D* ImagePipeline11::hdr()const{return impl_->hdr.texture.Get();}
ID3D11Texture2D* ImagePipeline11::bloom()const{return impl_->bloomLevels.empty()?nullptr:impl_->bloomLevels[0].texture.Get();}
ID3D11Texture2D* ImagePipeline11::toneMapped()const{return impl_->toneMapped.texture.Get();}
ID3D11RenderTargetView* ImagePipeline11::sceneTarget()const{return impl_->scene.rtv.Get();}
}
