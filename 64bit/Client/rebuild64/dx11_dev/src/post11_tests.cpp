// Paired D3D9 vs DX11 fixture of the original post-process graph (POST_PROCESS_IMPL.md). The D3D9 side is the
// production native/post_process_d3d9 path (original pp_*.teq via D3DX, quality 3, SSAO/MB macros, HAL device); the DX11
// side is post11_graph (the same effects compiled to SM5 by compile_post_effects.py). Identical inputs: scene BGRA bytes,
// G16R16F velocity halves, R32F depth floats. Compared: T_down, T_sq / T_bloom interiors AND borders, the half-size depth
// (StretchRect lowering probe) and the final image, under the original sampler law and a forced-linear law.
// Usage: dfdx11_post_tests [--warp]. Hardware gates are the measured baselines below; WARP is report-only.
// Output: dx11_dev/reports/post11_<device>.json/.log, dx11_dev/out_post/captures/<device>/*.png. Hidden windows only.
#include "post11_graph.hpp"
#include "post_process_d3d9.hpp"
#include "shader_definitions.hpp"
#include "environment_types.hpp"
#include "asset_io.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
void checked(HRESULT hr,const char* what){if(FAILED(hr))throw std::runtime_error(what);}
struct Image {uint32_t w=0,h=0;std::vector<uint32_t> px;uint32_t at(uint32_t x,uint32_t y)const{return px[size_t(y)*w+x];}};
int ch(uint32_t c,int i){return int((c>>(i*8))&0xff);}
uint16_t half(float f){uint32_t b;std::memcpy(&b,&f,4);const uint32_t s=(b>>16)&0x8000u;int e=int((b>>23)&0xff)-127+15;const uint32_t m=b&0x7fffffu;if(e<=0)return uint16_t(s);if(e>=31)return uint16_t(s|0x7c00u);return uint16_t(s|(uint32_t(e)<<10)|(m>>13));}
uint32_t crc(const std::string& s){uint32_t c=0xffffffffu;for(unsigned char b:s){c^=b;for(int k=0;k<8;++k)c=(c>>1)^(0xedb88320u&(0u-(c&1u)));}return ~c;}
void be(std::string& o,uint32_t v){for(int i=3;i>=0;--i)o.push_back(char((v>>(i*8))&0xff));}
void png(const std::filesystem::path& file,uint32_t w,uint32_t h,const std::function<uint32_t(uint32_t,uint32_t)>& rgb){
    std::string raw;for(uint32_t y=0;y<h;++y){raw.push_back(0);for(uint32_t x=0;x<w;++x){const auto c=rgb(x,y);raw.push_back(char(ch(c,2)));raw.push_back(char(ch(c,1)));raw.push_back(char(ch(c,0)));}}
    std::string z="\x78\x01";uint32_t a=1,b=0;for(unsigned char c:raw){a=(a+c)%65521;b=(b+a)%65521;}
    for(size_t i=0;i<raw.size();i+=65535){const size_t n=std::min<size_t>(65535,raw.size()-i);z.push_back(i+n==raw.size()?1:0);z.push_back(char(n&0xff));z.push_back(char(n>>8));z.push_back(char(~n&0xff));z.push_back(char((~n>>8)&0xff));z.append(raw,i,n);}
    be(z,(b<<16)|a);std::string out="\x89PNG\r\n\x1a\n";auto chunk=[&](const char* t,const std::string& d){be(out,uint32_t(d.size()));std::string c=std::string(t)+d;out+=c;be(out,crc(c));};
    std::string ihdr;be(ihdr,w);be(ihdr,h);ihdr+=std::string("\x08\x02\x00\x00\x00",5);chunk("IHDR",ihdr);chunk("IDAT",z);chunk("IEND","");std::ofstream(file,std::ios::binary)<<out;
}
// ---------------- D3D9 oracle
struct D3D9 {
    HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> dev;uint32_t w,h;
    D3D9(uint32_t W,uint32_t H):w(W),h(H){
        window=CreateWindowExW(0,L"STATIC",L"DF64 hidden post reference",WS_POPUP,0,0,int(W),int(H),nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
        api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api||!window)throw std::runtime_error("D3D9 reference");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=W;pp.BackBufferHeight=H;
        pp.BackBufferFormat=D3DFMT_X8R8G8B8;pp.EnableAutoDepthStencil=TRUE;pp.AutoDepthStencilFormat=D3DFMT_D24S8;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
        checked(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&dev),"D3D9 HAL device");
        dev->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE);for(DWORD s=0;s<8;++s)dev->SetSamplerState(s,D3DSAMP_SRGBTEXTURE,FALSE);
    }
    ~D3D9(){dev.Reset();api.Reset();if(window)DestroyWindow(window);}
    template<class T> void upload(IDirect3DTexture9* t,D3DFORMAT f,const std::vector<T>& data){
        D3DSURFACE_DESC d{};t->GetLevelDesc(0,&d);ComPtr<IDirect3DSurface9> sys,dst;checked(dev->CreateOffscreenPlainSurface(d.Width,d.Height,f,D3DPOOL_SYSTEMMEM,&sys,nullptr),"d3d9 upload");
        D3DLOCKED_RECT l{};checked(sys->LockRect(&l,nullptr,0),"d3d9 lock");for(uint32_t y=0;y<d.Height;++y)std::memcpy(static_cast<uint8_t*>(l.pBits)+size_t(y)*l.Pitch,data.data()+size_t(y)*d.Width,d.Width*sizeof(T));
        sys->UnlockRect();t->GetSurfaceLevel(0,&dst);checked(dev->UpdateSurface(sys.Get(),nullptr,dst.Get(),nullptr),"d3d9 update");}
    template<class T> std::vector<T> read(IDirect3DSurface9* s){D3DSURFACE_DESC d{};s->GetDesc(&d);ComPtr<IDirect3DSurface9> sys;checked(dev->CreateOffscreenPlainSurface(d.Width,d.Height,d.Format,D3DPOOL_SYSTEMMEM,&sys,nullptr),"d3d9 readback");
        checked(dev->GetRenderTargetData(s,sys.Get()),"d3d9 rt data");D3DLOCKED_RECT l{};sys->LockRect(&l,nullptr,D3DLOCK_READONLY);std::vector<T> out(size_t(d.Width)*d.Height);
        for(uint32_t y=0;y<d.Height;++y)std::memcpy(out.data()+size_t(y)*d.Width,static_cast<const uint8_t*>(l.pBits)+size_t(y)*l.Pitch,d.Width*sizeof(T));sys->UnlockRect();return out;}
    Image image(IDirect3DTexture9* t){ComPtr<IDirect3DSurface9> s;t->GetSurfaceLevel(0,&s);D3DSURFACE_DESC d{};s->GetDesc(&d);return {d.Width,d.Height,read<uint32_t>(s.Get())};}
    Image back(){ComPtr<IDirect3DSurface9> b;dev->GetBackBuffer(0,0,D3DBACKBUFFER_TYPE_MONO,&b);return {w,h,read<uint32_t>(b.Get())};}
};
// ---------------- DX11 helpers
template<class T> std::vector<T> read11(dx11::Device& g,ID3D11Texture2D* t,uint32_t& w,uint32_t& h){
    D3D11_TEXTURE2D_DESC d{};t->GetDesc(&d);w=d.Width;h=d.Height;d.Usage=D3D11_USAGE_STAGING;d.BindFlags=0;d.CPUAccessFlags=D3D11_CPU_ACCESS_READ;d.MiscFlags=0;
    dx11::ComPtr<ID3D11Texture2D> s;checked(g.device()->CreateTexture2D(&d,nullptr,&s),"dx11 staging");g.context()->CopyResource(s.Get(),t);
    D3D11_MAPPED_SUBRESOURCE m{};checked(g.context()->Map(s.Get(),0,D3D11_MAP_READ,0,&m),"dx11 map");std::vector<T> out(size_t(w)*h);
    for(uint32_t y=0;y<h;++y)std::memcpy(out.data()+size_t(y)*w,static_cast<const uint8_t*>(m.pData)+size_t(y)*m.RowPitch,w*sizeof(T));g.context()->Unmap(s.Get(),0);return out;}
Image image11(dx11::Device& g,ID3D11Texture2D* t){Image i;i.px=read11<uint32_t>(g,t,i.w,i.h);return i;}

struct Case {std::string name;std::function<uint32_t(int,int)> scene;std::function<std::pair<float,float>(int,int)> velocity;std::function<float(int,int)> depth;};
struct Diff {int max=0;size_t over0=0,over1=0;};
Diff diff(const Image& a,const Image& b,uint32_t x0,uint32_t y0,uint32_t x1,uint32_t y1,int channels){Diff d;for(uint32_t y=y0;y<y1;++y)for(uint32_t x=x0;x<x1;++x)for(int i=0;i<channels;++i){const int e=std::abs(ch(a.at(x,y),i)-ch(b.at(x,y),i));d.max=std::max(d.max,e);d.over0+=e>0;d.over1+=e>1;}return d;}
bool sameBorder(const Image& a,const Image& b){for(uint32_t x=0;x<a.w;++x)if(a.at(x,0)!=b.at(x,0)||a.at(x,a.h-1)!=b.at(x,a.h-1))return false;for(uint32_t y=0;y<a.h;++y)if(a.at(0,y)!=b.at(0,y)||a.at(a.w-1,y)!=b.at(a.w-1,y))return false;return true;}
}
int main(int argc,char** argv){
    const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string device=warp?"warp":"hardware";
    const std::filesystem::path reports=df64path::port()/L"dx11_dev/reports",captures=std::filesystem::path(df64path::port()/L"dx11_dev/out_post/captures")/device;
    std::filesystem::create_directories(reports);std::filesystem::create_directories(captures);
    std::ostringstream json;json<<"{\n \"device\": \""<<device<<"\",\n \"metrics\": {";bool first=true;
    auto metric=[&](const std::string& k,double v){json<<(first?"\n":",\n")<<"  \""<<k<<"\": "<<v;first=false;};
    int failures=0;size_t checks=0;
    // Hardware gates = measured RTX3090 baselines (POST_PROCESS_IMPL.md). WARP: report only.
    auto gate=[&](bool ok,const std::string& what){++checks;std::cout<<(ok?"PASS ":(warp?"INFO ":"FAIL "))<<what<<"\n";if(!ok&&!warp)++failures;};
    try{
        const auto sources=loadOriginalShaderSources();ShaderDefinitions defs(readAsset(df64path::port()/L"out/assets/shader_definitions.bin"));
        dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);std::cout<<"DX11 adapter: "<<gpu.adapterName()<<"\n";
        static render::EnvironmentLighting lighting=[]{render::EnvironmentLighting l{};l.fogParams={10.0f,1000.0f,0.0f,990.0f};return l;}();
        post::Frame frame;frame.nearPlane=0.1f;frame.farPlane=1000.0f;frame.totalTime=1.0;frame.frameTime=1.0/60;frame.lighting=&lighting;
        const Case cases[]={
            {"alpha0_ramp",[](int x,int y){return (uint32_t(x*255/1365)<<16)|(uint32_t(y*255/767)<<8)|uint32_t((x+y)&0xff);},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"alpha1_ramp",[](int x,int y){return 0xff000000u|(uint32_t(x*255/1365)<<16)|(uint32_t(y*255/767)<<8)|uint32_t((x*3+y)&0xff);},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"mask_checker",[](int x,int y){const uint32_t a=((x/8+y/8)%3==0)?0u:((x/8+y/8)%3==1?128u:255u);uint32_t c=(a<<24)|0x00c08040u;if(x==683&&y==384)c=0xffffffffu;return c;},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int,int){return 0.0f;}},
            {"velocity",[](int x,int){return 0xff000000u|(((x/16)&1)?0x00ffffffu:0x00202020u);},[](int x,int y){return std::pair<float,float>{x>400?8.0f/1280.0f:0.0f,y>500?-3.0f/720.0f:0.0f};},[](int,int){return 0.0f;}},
            {"depth_ramp",[](int x,int y){return 0x80000000u|(uint32_t((x/5)&0xff)<<8)|0x00600060u|uint32_t(y&0);},[](int,int){return std::pair<float,float>{0.0f,0.0f};},[](int x,int y){return 0.6f+float(x%97)*2.5f+float((y/32)%2)*40.0f;}},
        };
        const std::pair<uint32_t,uint32_t> sizes[]={{1280,720},{1366,768},{1023,575}};
        for(const auto& [W,H]:sizes)for(const bool linear:{false,true}){
            const std::string law=linear?"linear":"original";const std::string tag=std::to_string(W)+"x"+std::to_string(H)+"."+law;
            D3D9 d9(W,H);post::D3D9PostProcess p9(d9.dev.Get(),sources,defs,W,H,post::Settings{});if(linear)p9.forceSamplerFilter(D3DTEXF_LINEAR);
            dx11::post11::Options o;o.linearFilter=linear;dx11::post11::PostGraph11 p11(gpu,W,H,o);
            gate(p9.active()&&p11.active()&&p9.sideTargets()&&p11.sideTargets(),tag+" both graphs active with side targets ("+p9.status()+")");
            const auto& s=p11.sizes();
            D3D11_TEXTURE2D_DESC bd{};bd.Width=W;bd.Height=H;bd.MipLevels=1;bd.ArraySize=1;bd.Format=DXGI_FORMAT_B8G8R8A8_UNORM;bd.SampleDesc.Count=1;bd.BindFlags=D3D11_BIND_RENDER_TARGET;
            dx11::ComPtr<ID3D11Texture2D> back;dx11::ComPtr<ID3D11RenderTargetView> backRtv;checked(gpu.device()->CreateTexture2D(&bd,nullptr,&back),"dx11 back");checked(gpu.device()->CreateRenderTargetView(back.Get(),nullptr,&backRtv),"dx11 back rtv");
            for(const auto& cs:cases){
                std::vector<uint32_t> scene(size_t(W)*H),vel(scene.size());std::vector<float> z(scene.size());
                for(uint32_t y=0;y<H;++y)for(uint32_t x=0;x<W;++x){const size_t i=size_t(y)*W+x;scene[i]=cs.scene(int(x),int(y));const auto v=cs.velocity(int(x),int(y));vel[i]=uint32_t(half(v.first))|(uint32_t(half(v.second))<<16);z[i]=cs.depth(int(x),int(y));}
                // D3D9 (production path)
                p9.enter(0xff406080u);d9.upload(p9.scene(),D3DFMT_A8R8G8B8,scene);p9.beginSideTargets();d9.upload(p9.velocity(),D3DFMT_G16R16F,vel);d9.upload(p9.depth(),D3DFMT_R32F,z);
                checked(d9.dev->BeginScene(),"d3d9 scene");p9.endSideTargets();p9.run(frame);checked(d9.dev->EndScene(),"d3d9 end");
                const Image a1=d9.image(p9.down()),a2=d9.image(p9.square()),a3=d9.image(p9.bloom()),a4=d9.back();
                ComPtr<IDirect3DSurface9> zs;p9.depthScaled()->GetSurfaceLevel(0,&zs);const auto az=d9.read<float>(zs.Get());
                // DX11
                auto* c=gpu.context();p11.begin(c,0xff406080u,nullptr);
                c->UpdateSubresource(p11.scene(),0,nullptr,scene.data(),W*4,0);c->UpdateSubresource(p11.velocity(),0,nullptr,vel.data(),W*4,0);c->UpdateSubresource(p11.depth(),0,nullptr,z.data(),W*4,0);
                p11.endSideTargets(c);p11.run(c,frame,backRtv.Get());
                const Image b1=image11(gpu,p11.down()),b2=image11(gpu,p11.square()),b3=image11(gpu,p11.bloom()),b4=image11(gpu,back.Get());
                uint32_t zw=0,zh=0;const auto bz=read11<float>(gpu,p11.depthScaled(),zw,zh);
                const std::string k=tag+"."+cs.name;
                const auto e1=diff(a1,b1,0,0,s.downW,s.downH,4),e2=diff(a2,b2,1,1,s.square-1,s.square-1,4),e3=diff(a3,b3,1,1,s.bloomW-1,s.bloomH-1,4),e4=diff(a4,b4,0,0,W,H,3);
                if(cs.name=="depth_ramp"&&!linear){std::ofstream dump(reports/("post11_stretchrect_d3d9_"+std::to_string(W)+".f32"),std::ios::binary);dump.write(reinterpret_cast<const char*>(az.data()),std::streamsize(az.size()*4));}
                double zmax=0;size_t zdiff=0;for(size_t i=0;i<az.size()&&i<bz.size();++i){const double e=std::abs(double(az[i])-double(bz[i]));zmax=std::max(zmax,e);zdiff+=e>0;}
                metric(k+".S1_max",e1.max);metric(k+".S2_max",e2.max);metric(k+".S3_max",e3.max);metric(k+".final_max",e4.max);metric(k+".final_channels_diff",double(e4.over0));metric(k+".final_channels_over1",double(e4.over1));
                metric(k+".depth_scaled_max",zmax);metric(k+".depth_scaled_texels_diff",double(zdiff));
                gate(a1.w==b1.w&&a1.h==b1.h&&a2.w==b2.w&&a2.w==s.square&&a3.w==b3.w&&a3.h==b3.h&&zw==s.depthW&&zh==s.depthH,k+" identical target sizes (down "+std::to_string(b1.w)+"x"+std::to_string(b1.h)+", square "+std::to_string(b2.w)+")");
                gate(sameBorder(a2,b2)&&sameBorder(a3,b3),k+" never-written 1-px borders identical (0)");
                gate(e1.max==0&&e2.max==0,k+" S1/S2 exact (S1 "+std::to_string(e1.max)+", S2 "+std::to_string(e2.max)+")");
                gate(linear?e3.max==0:e3.max<=1,k+" S3 bloom (max "+std::to_string(e3.max)+(linear?", gate exact)":", anisotropic gate <=1)"));
                gate(zmax<=(W%2?0.0098:2.0e-6)&&double(zdiff)<=0.01*double(az.size()),k+" half depth (StretchRect LINEAR lowering; measured gate: 1 ulp even / one 1/256 step odd, <1% texels) ("+std::to_string(zdiff)+" texels differ, max "+std::to_string(zmax)+")");
                gate(e4.max<=1,k+" final composite (max "+std::to_string(e4.max)+", channels >0: "+std::to_string(e4.over0)+", >1: "+std::to_string(e4.over1)+")");
                if(W==1366&&!linear){
                    png(captures/(k+"_d3d9.png"),W,H,[&](uint32_t x,uint32_t y){return a4.at(x,y);});png(captures/(k+"_dx11.png"),W,H,[&](uint32_t x,uint32_t y){return b4.at(x,y);});
                    png(captures/(k+"_diff_x32.png"),W,H,[&](uint32_t x,uint32_t y){uint32_t o=0;for(int i=0;i<3;++i){const int e=std::min(255,32*std::abs(ch(a4.at(x,y),i)-ch(b4.at(x,y),i)));o|=uint32_t(e)<<(i*8);}return o;});
                }
            }
        }
    }catch(const std::exception& e){std::cout<<"FAIL exception: "<<e.what()<<"\n";return 2;}
    json<<"\n },\n \"checks\": "<<checks<<",\n \"failures\": "<<failures<<"\n}\n";std::ofstream(reports/("post11_"+device+".json"))<<json.str();
    std::cout<<(failures?"RESULT FAIL ":"RESULT PASS ")<<checks<<" checks, "<<failures<<" failures ("<<device<<(warp?", report-only":"")<<")\n";return failures?1:0;
}
