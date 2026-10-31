// Hidden fixture of the original post graph alone (POST_PROCESS_IMPL.md): the production D3D9PostProcess driven by the
// ORIGINAL quality-selected pp_*.teq effects on controlled input textures, at three back-buffer sizes (one odd).
// Gates: target sizes/formats, quality/effect selection, border never written (sentinel), and every stage output against
// a CPU evaluation of the recovered math (used only as a cross-check; the original shader output is the reference).
// Output: reports/post/ (log, metrics JSON, stage PNGs). No window is shown; no client/server.
#include "post_process_d3d9.hpp"
#include "shader_definitions.hpp"
#include "asset_io.hpp"
#include "environment_types.hpp"
#include <algorithm>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iostream>
#include <sstream>
#include "df64_paths.hpp"
using namespace df64;
namespace {
const std::filesystem::path reportDir=df64path::port()/L"reports\\post";
int failures=0;std::ostringstream json;bool firstMetric=true;
void check(bool ok,const std::string& what){std::cout<<(ok?"PASS ":"FAIL ")<<what<<"\n";if(!ok)++failures;}
void metric(const std::string& key,double value){json<<(firstMetric?"":",\n")<<"  \""<<key<<"\": "<<value;firstMetric=false;}
struct Image {uint32_t w=0,h=0;std::vector<uint32_t> px;uint32_t at(int x,int y)const{return px[size_t(y)*w+x];}};
uint8_t ch(uint32_t c,int i){return static_cast<uint8_t>((c>>(i*8))&0xff);}   // 0=b 1=g 2=r 3=a
// ---- minimal PNG (stored deflate) for visual inspection
uint32_t crc(const std::string& s){uint32_t c=0xffffffffu;for(unsigned char b:s){c^=b;for(int k=0;k<8;++k)c=(c>>1)^(0xedb88320u&(0u-(c&1u)));}return ~c;}
void be(std::string& o,uint32_t v){for(int i=3;i>=0;--i)o.push_back(char((v>>(i*8))&0xff));}
void png(const std::filesystem::path& file,const Image& im,bool alpha){
    std::string raw;for(uint32_t y=0;y<im.h;++y){raw.push_back(0);for(uint32_t x=0;x<im.w;++x){auto c=im.at(int(x),int(y));raw.push_back(char(ch(c,2)));raw.push_back(char(ch(c,1)));raw.push_back(char(ch(c,0)));raw.push_back(char(alpha?ch(c,3):255));}}
    std::string z="\x78\x01";uint32_t a=1,b=0;for(unsigned char c:raw){a=(a+c)%65521;b=(b+a)%65521;}
    for(size_t i=0;i<raw.size();i+=65535){const size_t n=std::min<size_t>(65535,raw.size()-i);z.push_back(i+n==raw.size()?1:0);z.push_back(char(n&0xff));z.push_back(char(n>>8));z.push_back(char(~n&0xff));z.push_back(char((~n>>8)&0xff));z.append(raw,i,n);}
    be(z,(b<<16)|a);std::string out="\x89PNG\r\n\x1a\n";auto chunk=[&](const char* t,const std::string& d){be(out,uint32_t(d.size()));std::string c=std::string(t)+d;out+=c;be(out,crc(c));};
    std::string ihdr;be(ihdr,im.w);be(ihdr,im.h);ihdr+=std::string("\x08\x06\x00\x00\x00",5);chunk("IHDR",ihdr);chunk("IDAT",z);chunk("IEND","");
    std::ofstream(file,std::ios::binary)<<out;
}
// ---- device
struct Device {
    HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> dev;uint32_t w,h;
    Device(uint32_t W,uint32_t H):w(W),h(H){
        window=CreateWindowExW(0,L"STATIC",L"DF64 hidden post fixture",WS_POPUP,0,0,int(W),int(H),nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
        api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api||!window)throw std::runtime_error("D3D9 fixture");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=W;pp.BackBufferHeight=H;
        pp.BackBufferFormat=D3DFMT_X8R8G8B8;pp.EnableAutoDepthStencil=TRUE;pp.AutoDepthStencilFormat=D3DFMT_D24S8;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
        graphicsCheck(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&dev),"fixture device");
    }
    ~Device(){dev.Reset();api.Reset();if(window)DestroyWindow(window);}
    void portSamplers(D3DTEXTUREFILTERTYPE f){   // world_renderer_d3d9 beginWorldFrame law (original 012c6200 sets ANISOTROPIC)
        dev->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE);
        for(DWORD s=0;s<7;++s){dev->SetSamplerState(s,D3DSAMP_MINFILTER,f);dev->SetSamplerState(s,D3DSAMP_MAGFILTER,f);dev->SetSamplerState(s,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR);
            dev->SetSamplerState(s,D3DSAMP_SRGBTEXTURE,FALSE);dev->SetSamplerState(s,D3DSAMP_MAXANISOTROPY,16);}
    }
    template<class T> void upload(IDirect3DTexture9* t,D3DFORMAT f,const std::vector<T>& data){
        D3DSURFACE_DESC d{};t->GetLevelDesc(0,&d);ComPtr<IDirect3DSurface9> sys,dst;
        graphicsCheck(dev->CreateOffscreenPlainSurface(d.Width,d.Height,f,D3DPOOL_SYSTEMMEM,&sys,nullptr),"fixture upload surface");
        D3DLOCKED_RECT l{};graphicsCheck(sys->LockRect(&l,nullptr,0),"fixture lock");
        for(uint32_t y=0;y<d.Height;++y)std::memcpy(static_cast<uint8_t*>(l.pBits)+size_t(y)*l.Pitch,data.data()+size_t(y)*d.Width,d.Width*sizeof(T));
        sys->UnlockRect();t->GetSurfaceLevel(0,&dst);graphicsCheck(dev->UpdateSurface(sys.Get(),nullptr,dst.Get(),nullptr),"fixture update surface");
    }
    Image read(IDirect3DSurface9* s){D3DSURFACE_DESC d{};s->GetDesc(&d);ComPtr<IDirect3DSurface9> sys;
        graphicsCheck(dev->CreateOffscreenPlainSurface(d.Width,d.Height,d.Format,D3DPOOL_SYSTEMMEM,&sys,nullptr),"fixture readback");
        graphicsCheck(dev->GetRenderTargetData(s,sys.Get()),"fixture rt data");D3DLOCKED_RECT l{};sys->LockRect(&l,nullptr,D3DLOCK_READONLY);
        Image im;im.w=d.Width;im.h=d.Height;im.px.resize(size_t(im.w)*im.h);
        for(uint32_t y=0;y<im.h;++y)std::memcpy(im.px.data()+size_t(y)*im.w,static_cast<const uint8_t*>(l.pBits)+size_t(y)*l.Pitch,im.w*4);sys->UnlockRect();return im;}
    Image read(IDirect3DTexture9* t){ComPtr<IDirect3DSurface9> s;t->GetSurfaceLevel(0,&s);return read(s.Get());}
    Image back(){ComPtr<IDirect3DSurface9> b;dev->GetBackBuffer(0,0,D3DBACKBUFFER_TYPE_MONO,&b);return read(b.Get());}
};
// ---- CPU evaluation of the recovered math (bilinear, clamp; D3D9 pixel i <-> uv u0+(i+.5)/W*(u1-u0))
struct F4 {float c[4];};   // r,g,b,a in [0,1]
F4 texel(const Image& im,int x,int y){x=std::clamp(x,0,int(im.w)-1);y=std::clamp(y,0,int(im.h)-1);auto p=im.at(x,y);return {{ch(p,2)/255.f,ch(p,1)/255.f,ch(p,0)/255.f,ch(p,3)/255.f}};}
F4 bilinear(const Image& im,float u,float v){
    const float x=u*float(im.w)-0.5f,y=v*float(im.h)-0.5f;const int x0=int(std::floor(x)),y0=int(std::floor(y));const float fx=x-float(x0),fy=y-float(y0);
    F4 a=texel(im,x0,y0),b=texel(im,x0+1,y0),c=texel(im,x0,y0+1),d=texel(im,x0+1,y0+1),o{};
    for(int i=0;i<4;++i)o.c[i]=(a.c[i]*(1-fx)+b.c[i]*fx)*(1-fy)+(c.c[i]*(1-fx)+d.c[i]*fx)*fy;return o;}
uint32_t pack(const F4& f){auto q=[](float v){return uint32_t(std::lround(std::clamp(v,0.f,1.f)*255.f));};return (q(f.c[3])<<24)|(q(f.c[0])<<16)|(q(f.c[1])<<8)|q(f.c[2]);}
float uvAt(float a0,float a1,int i,uint32_t n){return a0+(float(i)+0.5f)/float(n)*(a1-a0);}
struct Diff {int max=0;size_t over1=0,count=0;double sum=0;};
Diff compare(const Image& got,const std::function<uint32_t(int,int)>& want,int x0,int y0,int x1,int y1,bool alpha){
    Diff d;for(int y=y0;y<y1;++y)for(int x=x0;x<x1;++x){const auto g=got.at(x,y),w=want(x,y);for(int i=0;i<(alpha?4:3);++i){const int e=std::abs(int(ch(g,i))-int(ch(w,i)));d.max=std::max(d.max,e);d.sum+=e;d.over1+=e>1;++d.count;}}return d;}
bool borderIs(const Image& im,uint32_t v){for(uint32_t x=0;x<im.w;++x)if(im.at(int(x),0)!=v||im.at(int(x),int(im.h)-1)!=v)return false;for(uint32_t y=0;y<im.h;++y)if(im.at(0,int(y))!=v||im.at(int(im.w)-1,int(y))!=v)return false;return true;}
uint16_t half(float f){uint32_t b;std::memcpy(&b,&f,4);const uint32_t s=(b>>16)&0x8000u;int e=int((b>>23)&0xff)-127+15;uint32_t m=b&0x7fffffu;if(e<=0)return uint16_t(s);if(e>=31)return uint16_t(s|0x7c00u);return uint16_t(s|(uint32_t(e)<<10)|(m>>13));}

float unhalf(uint16_t h){const uint32_t s=uint32_t(h&0x8000u)<<16,e=(h>>10)&0x1fu,m=h&0x3ffu;uint32_t b=0;if(e==0)b=s;else b=s|((e-15+127)<<23)|(m<<13);float f;std::memcpy(&f,&b,4);return f;}
struct Case {std::string name;std::function<uint32_t(int,int)> scene;std::function<std::pair<float,float>(int,int)> velocity;std::function<float(int,int)> depth;};
constexpr uint32_t sentinel=0x5a3c7e21u;

struct Run {Image scene,down,square,bloom,final;};
Run execute(Device& d,post::D3D9PostProcess& p,const Case& c,D3DTEXTUREFILTERTYPE filter,uint32_t border=sentinel){
    auto* dev=d.dev.Get();d.portSamplers(D3DTEXF_LINEAR);if(filter!=D3DTEXF_NONE)p.forceSamplerFilter(filter);const auto& s=p.sizes();
    dev->ColorFill([&]{ComPtr<IDirect3DSurface9> x;p.square()->GetSurfaceLevel(0,&x);return x;}().Get(),nullptr,border);
    dev->ColorFill([&]{ComPtr<IDirect3DSurface9> x;p.bloom()->GetSurfaceLevel(0,&x);return x;}().Get(),nullptr,border);
    p.enter(0xff406080u);
    std::vector<uint32_t> scene(size_t(s.sceneW)*s.sceneH);for(uint32_t y=0;y<s.sceneH;++y)for(uint32_t x=0;x<s.sceneW;++x)scene[size_t(y)*s.sceneW+x]=c.scene(int(x),int(y));
    d.upload(p.scene(),D3DFMT_A8R8G8B8,scene);
    p.beginSideTargets();
    if(p.sideTargets()){
        std::vector<uint32_t> vel(scene.size());std::vector<float> z(scene.size());
        for(uint32_t y=0;y<s.sceneH;++y)for(uint32_t x=0;x<s.sceneW;++x){const auto v=c.velocity(int(x),int(y));vel[size_t(y)*s.sceneW+x]=uint32_t(half(v.first))|(uint32_t(half(v.second))<<16);z[size_t(y)*s.sceneW+x]=c.depth(int(x),int(y));}
        d.upload(p.velocity(),D3DFMT_G16R16F,vel);d.upload(p.depth(),D3DFMT_R32F,z);
    }
    graphicsCheck(dev->BeginScene(),"fixture scene");
    p.endSideTargets();
    static render::EnvironmentLighting lighting=[]{render::EnvironmentLighting l{};l.fogParams={10.0f,1000.0f,0.0f,990.0f};return l;}();   // fixture fog (FOG_END for SSAO)
    post::Frame f;f.nearPlane=0.1f;f.farPlane=1000.0f;f.totalTime=1.0;f.frameTime=1.0/60;f.lighting=&lighting;   // fixture camera values (not measured)
    p.run(f);
    graphicsCheck(dev->EndScene(),"fixture end scene");
    Run r;r.scene=d.read(p.scene());r.down=d.read(p.down());r.square=d.read(p.square());r.bloom=d.read(p.bloom());r.final=d.back();return r;
}
// Expected stage images from the recovered math (TexelCoordsFilter stays 0 -> one tap per stage).
Image expectDown(const Run& r,const post::Sizes& s){Image o;o.w=s.downW;o.h=s.downH;o.px.resize(size_t(o.w)*o.h);
    post::Rect src{int32_t(s.cropX),int32_t(s.cropY),int32_t(s.cropX+s.cropW),int32_t(s.cropY+s.cropH)};const auto uv=post::textureCoords(s.sceneW,s.sceneH,&src,o.w,o.h,nullptr);
    for(uint32_t y=0;y<o.h;++y)for(uint32_t x=0;x<o.w;++x)o.px[size_t(y)*o.w+x]=pack(bilinear(r.scene,uvAt(uv.u0,uv.u1,int(x),o.w),uvAt(uv.v0,uv.v1,int(y),o.h)));return o;}
Image expectSquare(const Run& r,const post::Sizes& s){Image o;o.w=o.h=s.square;o.px.assign(size_t(o.w)*o.h,sentinel);
    post::Rect src{1,1,int32_t(s.downW)-1,int32_t(s.downH)-1},dst{1,1,int32_t(s.square)-1,int32_t(s.square)-1};const auto uv=post::textureCoords(s.downW,s.downH,&src,o.w,o.h,&dst);
    for(uint32_t y=1;y+1<o.h;++y)for(uint32_t x=1;x+1<o.w;++x){auto c=bilinear(r.down,uvAt(uv.u0,uv.u1,int(x),o.w),uvAt(uv.v0,uv.v1,int(y),o.h));F4 out{{c.c[0]*c.c[3]*2,c.c[1]*c.c[3]*2,c.c[2]*c.c[3]*2,c.c[3]}};o.px[size_t(y)*o.w+x]=pack(out);}return o;}
Image expectBloom(const Run& r,const post::Sizes& s,bool fiveTap){Image o;o.w=s.bloomW;o.h=s.bloomH;o.px.assign(size_t(o.w)*o.h,sentinel);
    post::Rect src{1,1,int32_t(s.square)-1,int32_t(s.square)-1},dst{1,1,int32_t(o.w)-1,int32_t(o.h)-1};const auto uv=post::textureCoords(s.square,s.square,&src,o.w,o.h,&dst);
    const float off=1.5f/float(s.square);
    for(uint32_t y=1;y+1<o.h;++y)for(uint32_t x=1;x+1<o.w;++x){const float u=uvAt(uv.u0,uv.u1,int(x),o.w),v=uvAt(uv.v0,uv.v1,int(y),o.h);
        F4 c=bilinear(r.square,u,v);
        if(fiveTap){F4 t{};const float du[4]={-off,off,off,-off},dv[4]={-off,-off,off,off};for(int k=0;k<4;++k){auto q=bilinear(r.square,u+du[k],v+dv[k]);for(int i=0;i<4;++i)t.c[i]+=q.c[i]*0.125f;}for(int i=0;i<4;++i)t.c[i]+=c.c[i]*0.5f;c=t;}
        o.px[size_t(y)*o.w+x]=pack(c);}return o;}
Image expectFinal(const Run& r,const post::Sizes& s,const Case& cs,bool motionBlur){Image o;o.w=s.sceneW;o.h=s.sceneH;o.px.resize(size_t(o.w)*o.h);
    for(uint32_t y=0;y<o.h;++y)for(uint32_t x=0;x<o.w;++x){const float u=(float(x)+0.5f)/float(o.w),v=(float(y)+0.5f)/float(o.h);
        F4 c{};if(motionBlur){auto vel=cs.velocity(int(x),int(y));vel={unhalf(half(vel.first)),unhalf(half(vel.second))};for(int k=0;k<4;++k){auto q=bilinear(r.scene,vel.first*(float(k)/4.f)+u,vel.second*(float(k)/4.f)+v);for(int i=0;i<3;++i)c.c[i]+=q.c[i]/4.f;}}
        else c=bilinear(r.scene,u,v);
        const auto b=bilinear(r.bloom,u,v);for(int i=0;i<3;++i)c.c[i]+=b.c[i];c.c[3]=1;o.px[size_t(y)*o.w+x]=pack(c)&0xffffffu;}return o;}
}
// Every .teq of the copied shader directory compiled with and without SSAO_ENABLE=1/SHADER_MB_ENABLE=1 on both compiler
// laws the port uses (OriginalFlags: terrain/post; ExperimentalD3DX31: props/actors/sky/particles/lights/tracers).
int macroSweep(){
    Device d(64,64);const auto sources=loadOriginalShaderSources();std::ofstream out(reportDir/"macro_sweep.tsv");
    out<<"effect,compiler,plain,macros"<<std::endl;size_t total=0,regressions=0,fixedByMacros=0;
    for(const auto& entry:std::filesystem::directory_iterator(df64path::data()/L"xml-files/shaders")){
        if(entry.path().extension()!=L".teq")continue;const auto file=entry.path().filename().string();
        for(auto compiler:{LegacyCompiler::OriginalFlags,LegacyCompiler::ExperimentalD3DX31}){
            auto ok=[&](bool macros){setLegacyEffectMacros(macros?std::vector<std::pair<std::string,std::string>>{{"SSAO_ENABLE","1"},{"SHADER_MB_ENABLE","1"}}:std::vector<std::pair<std::string,std::string>>{});
                try{LegacyEffect e(d.dev.Get(),sources,file,compiler);return true;}catch(...){return false;}};
            const bool plain=ok(false),macro=ok(true);++total;regressions+=plain&&!macro;fixedByMacros+=!plain&&macro;
            const char* law=compiler==LegacyCompiler::OriginalFlags?"original":"d3dx31";
            out<<file<<","<<law<<","<<plain<<","<<macro<<std::endl;
            if(plain&&!macro)std::cout<<"REGRESSION "<<file<<" ("<<law<<") fails only with the macros"<<std::endl;
        }
    }
    setLegacyEffectMacros({});
    std::cout<<"macro sweep: "<<total<<" effect/compiler pairs, "<<regressions<<" compile only without macros, "<<fixedByMacros<<" only with"<<std::endl;
    return regressions?1:0;
}
int main(int argc,char** argv){
    if(argc>1&&std::string(argv[1])=="--macro-sweep"){try{std::filesystem::create_directories(reportDir);return macroSweep();}catch(const std::exception& e){std::cout<<"FAIL "<<e.what()<<std::endl;return 2;}}
    try{
        std::filesystem::create_directories(reportDir);
        const auto sources=loadOriginalShaderSources();
        ShaderDefinitions defs(readAsset(df64path::port()/L"out\\assets\\shader_definitions.bin"));
        // pure laws
        check(post::qualityFromShaderTarget(post::shaderTargetFromPixelShaderVersion(0xffff0300u))==3,"ps_3_0 -> target 6 -> quality 3 (012240a0/01224120)");
        check(post::qualityFromShaderTarget(post::shaderTargetFromPixelShaderVersion(0xffff0200u))==2,"ps_2_0 -> target 5 -> quality 2");
        check(post::qualityFromShaderTarget(post::shaderTargetFromPixelShaderVersion(0xffff0104u))==1,"ps_1_4 -> target 4 -> quality 1");
        check(post::qualityShaderName(defs,"shaderppfinalhdrl.xml",3)=="shaderppfinalhdrl3.xml","quality 3 name shaderppfinalhdrl3.xml");
        check(post::qualityShaderName(defs,"shaderppfinalhdrl.xml",1)=="shaderppfinalhdrl.xml","quality 1 = base name");
        check(post::qualityShaderName(defs,"shaderppbloomhorizontal.xml",3)=="shaderppbloomhorizontal.xml","missing digit variants fall back to the base name");
        {const auto t=post::sphereTexels(1);bool alphaFF=true;for(auto v:t)alphaFF&=(v>>24)==0xff;check(alphaFF,"sphere texels alpha 0xff (013cb420)");}
        const std::pair<uint32_t,uint32_t> sizes[]={{1280,720},{1366,768},{1023,575}};
        const Case cases[]={
            {"alpha0_ramp",[](int x,int y){return 0x00000000u|(uint32_t(x*255/1365)<<16)|(uint32_t(y*255/767)<<8)|uint32_t((x+y)&0xff);},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"alpha1_ramp",[](int x,int y){return 0xff000000u|(uint32_t(x*255/1365)<<16)|(uint32_t(y*255/767)<<8)|uint32_t((x*3+y)&0xff);},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"mask_checker",[](int x,int y){const uint32_t a=((x/8+y/8)%3==0)?0u:((x/8+y/8)%3==1?128u:255u);uint32_t c=(a<<24)|0x00c08040u;if(x==683&&y==384)c=0xffffffffu;return c;},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"velocity",[](int x,int y){return 0xff000000u|(((x/16)&1)?0x00ffffffu:0x00202020u)|uint32_t(y&0);},[](int x,int){return std::pair<float,float>{x>400?8.0f/1280.0f:0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"depth_ramp",[](int,int){return 0x00808080u;},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int x,int y){return 0.6f+float(x%97)*2.5f+float((y/32)%2)*40.0f;}},
        };
        json<<"{\n";
        for(const auto& [W,H]:sizes){
            Device d(W,H);const std::string tag=std::to_string(W)+"x"+std::to_string(H);
            d.portSamplers(D3DTEXF_LINEAR);
            post::D3D9PostProcess p(d.dev.Get(),sources,defs,W,H,post::Settings{});
            std::cout<<"["<<tag<<"] "<<p.status()<<"\n";
            check(p.active()&&p.sideTargets(),tag+" post + side targets active");
            check(p.quality()==3,tag+" quality 3 on this ps_3_0 device");
            const auto files=p.effectFiles();std::string list;for(auto& f:files)list+=f+" ";
            std::string lower=list;std::transform(lower.begin(),lower.end(),lower.begin(),[](unsigned char c){return char(std::tolower(c));});
            check(lower=="pp_down4.teq pp_down2.teq pp_bloom4.teq pp_finalhdrl_3.teq pp_aftercombiner.teq ",tag+" effects "+list);
            const auto& s=p.sizes();
            auto descOf=[](IDirect3DTexture9* t){D3DSURFACE_DESC x{};t->GetLevelDesc(0,&x);return x;};
            const auto ds=descOf(p.scene()),dd=descOf(p.down()),dq=descOf(p.square()),db=descOf(p.bloom()),dv=descOf(p.velocity()),dz=descOf(p.depth()),dh=descOf(p.depthScaled()),dp=descOf(p.sphere());
            check(ds.Width==W&&ds.Height==H&&ds.Format==D3DFMT_A8R8G8B8,tag+" T_scene BBW x BBH A8R8G8B8");
            check(dd.Width==(W-(W&7))/4&&dd.Height==(H-(H&7))/4&&dd.Format==D3DFMT_A8R8G8B8,tag+" T_down "+std::to_string(dd.Width)+"x"+std::to_string(dd.Height)+" = W8/4 x H8/4");
            check(dq.Width==(W-(W&7))/4+2&&dq.Height==dq.Width,tag+" T_sq square "+std::to_string(dq.Width)+" = W8/4+2");
            check(db.Width==dd.Width&&db.Height==dd.Height,tag+" T_bloom = W8/4 x H8/4");
            check(dv.Format==D3DFMT_G16R16F&&dv.Width==W&&dz.Format==D3DFMT_R32F&&dz.Height==H&&dh.Width==W/2&&dh.Height==H/2&&dh.Format==D3DFMT_R32F&&dp.Width==4,tag+" side targets G16R16F / R32F / R32F half / 4x4 sphere");
            metric(tag+".down_w",dd.Width);metric(tag+".down_h",dd.Height);metric(tag+".square",dq.Width);
            for(const auto& cs:cases){
                const auto r=execute(d,p,cs,D3DTEXF_LINEAR);const std::string k=tag+"."+cs.name;
                const auto down=expectDown(r,s),sq=expectSquare(r,s),bl=expectBloom(r,s,false),bl5=expectBloom(r,s,true),fin=expectFinal(r,s,cs,true);
                const auto e1=compare(r.down,[&](int x,int y){return down.at(x,y);},0,0,int(s.downW),int(s.downH),true);
                const auto e2=compare(r.square,[&](int x,int y){return sq.at(x,y);},1,1,int(s.square)-1,int(s.square)-1,true);
                const auto e3=compare(r.bloom,[&](int x,int y){return bl.at(x,y);},1,1,int(s.bloomW)-1,int(s.bloomH)-1,true);
                const auto e3five=compare(r.bloom,[&](int x,int y){return bl5.at(x,y);},1,1,int(s.bloomW)-1,int(s.bloomH)-1,true);
                const auto e4=compare(r.final,[&](int x,int y){return fin.at(x,y);},0,0,int(W),int(H),false);
                metric(k+".S1_max",e1.max);metric(k+".S2_max",e2.max);metric(k+".S3_max",e3.max);metric(k+".S3_vs_5tap_max",e3five.max);metric(k+".S4_max",e4.max);
                metric(k+".S4_over1",double(e4.over1));
                check(borderIs(r.square,sentinel)&&borderIs(r.bloom,sentinel),k+" 1-px border of T_sq and T_bloom never written (scissor)");
                check(e1.max<=1,k+" S1 down = one bilinear tap of the centred crop (max "+std::to_string(e1.max)+")");
                check(e2.max<=3,k+" S2 rgb*a*2, a (max "+std::to_string(e2.max)+")");
                check(e3.max<=2&&e3five.max>e3.max+8,k+" S3 bloom = ONE centre tap (TexelCoordsFilter stays 0) (max "+std::to_string(e3.max)+", 5-tap model max "+std::to_string(e3five.max)+")");
                if(cs.name=="alpha0_ramp"){
                    const auto r0=execute(d,p,cs,D3DTEXF_LINEAR,0);   // creation state: ColorFill 0 (013aaac1/013aab7f)
                    const auto exact=compare(r0.final,[&](int x,int y){return r0.scene.at(x,y)&0xffffffu;},0,0,int(W),int(H),false);
                    metric(k+".final_vs_scene_max",exact.max);check(exact.max==0,k+" alpha 0 -> final == scene exactly");
                    bool zero=true;for(uint32_t y=1;y+1<s.square;++y)for(uint32_t x=1;x+1<s.square;++x)zero&=r.square.at(int(x),int(y))==0;check(zero,k+" alpha 0 -> bright pass interior 0");
                }
                if(cs.name=="depth_ramp"){
                    // SSAO: the original shader is the reference; recovered-math bound only (0 <= darkening <= SSAO_Factor).
                    int maxDark=0;size_t dark=0;for(uint32_t y=0;y<H;++y)for(uint32_t x=0;x<W;++x){const int e=int(ch(fin.at(int(x),int(y)),2))-int(ch(r.final.at(int(x),int(y)),2));maxDark=std::max(maxDark,e);dark+=e>1;}
                    metric(k+".ssao_max_darkening",maxDark);metric(k+".ssao_darkened_pixels",double(dark));
                    check(maxDark<=int(std::ceil(0.15*255))+1,k+" SSAO darkening bounded by SSAO_Factor 0.15 (max "+std::to_string(maxDark)+", "+std::to_string(dark)+" px)");
                }else check(e4.max<=2,k+" S4 composite = scene (4-tap velocity blur) + bloom (max "+std::to_string(e4.max)+", over1 "+std::to_string(e4.over1)+")");
                if(cs.name=="velocity"){const auto still=compare(r.final,[&](int x,int y){return r.scene.at(x,y)&0xffffffu;},500,100,int(W),200,false);metric(k+".blur_changed_max",still.max);check(still.max>0,k+" nonzero velocity blurs the scene");}
                if(W==1366){png(reportDir/(k+"_scene.png"),r.scene,false);png(reportDir/(k+"_down.png"),r.down,false);png(reportDir/(k+"_square.png"),r.square,false);png(reportDir/(k+"_bloom.png"),r.bloom,false);png(reportDir/(k+"_final.png"),r.final,false);}
            }
            {   // sampler probe: original 012c6200 sets ANISOTROPIC min/mag, the port's frame setup LINEAR.
                const auto lin=execute(d,p,cases[2],D3DTEXF_LINEAR);
                post::D3D9PostProcess orig(d.dev.Get(),sources,defs,W,H,post::Settings{});const auto an=execute(d,orig,cases[2],D3DTEXF_NONE);
                const auto e=compare(an.down,[&](int x,int y){return lin.down.at(x,y);},0,0,int(s.downW),int(s.downH),true);
                const auto q=compare(an.square,[&](int x,int y){return lin.square.at(x,y);},1,1,int(s.square)-1,int(s.square)-1,true);
                const auto b=compare(an.bloom,[&](int x,int y){return lin.bloom.at(x,y);},1,1,int(s.bloomW)-1,int(s.bloomH)-1,true);
                const auto f=compare(an.final,[&](int x,int y){return lin.final.at(x,y);},0,0,int(W),int(H),false);
                metric(tag+".origlaw_vs_linear_down_max",e.max);metric(tag+".origlaw_vs_linear_square_max",q.max);metric(tag+".origlaw_vs_linear_bloom_max",b.max);metric(tag+".origlaw_vs_linear_final_max",f.max);
                std::cout<<"INFO "<<tag<<" original sampler law vs linear: down "<<e.max<<" square "<<q.max<<" bloom "<<b.max<<" final "<<f.max<<"\n";
                if(W==1366){png(reportDir/(tag+"_origlaw_final.png"),an.final,false);png(reportDir/(tag+"_origlaw_bloom.png"),an.bloom,false);png(reportDir/(tag+"_linear_bloom.png"),lin.bloom,false);}
            }
        }
        {   // switches
            Device d(640,480);post::D3D9PostProcess off(d.dev.Get(),sources,defs,640,480,post::Settings{false,true,true});
            check(!off.active()&&legacyEffectMacros().empty(),"post off: inactive, no effect macros");
            post::D3D9PostProcess noSide(d.dev.Get(),sources,defs,640,480,post::Settings{true,false,false});
            check(noSide.active()&&!noSide.sideTargets()&&legacyEffectMacros().empty(),"motion blur + SSAO off: post only, no macros");
            {post::D3D9PostProcess onlyMb(d.dev.Get(),sources,defs,640,480,post::Settings{true,true,false});
             check(onlyMb.sideTargets()&&legacyEffectMacros().size()==1&&legacyEffectMacros()[0].first=="SHADER_MB_ENABLE","SSAO off: only SHADER_MB_ENABLE");}
            check(legacyEffectMacros().empty(),"macros cleared when the post stage is destroyed");
        }
        json<<"\n}\n";std::ofstream(reportDir/"post_process_metrics.json")<<json.str();
    }catch(const std::exception& e){std::cout<<"FAIL exception: "<<e.what()<<"\n";return 2;}
    std::cout<<(failures?"RESULT FAIL ":"RESULT PASS ")<<failures<<" failures\n";return failures?1:0;
}
