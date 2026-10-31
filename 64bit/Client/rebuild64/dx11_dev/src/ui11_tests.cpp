// dfui11_tests: paired fixtures for the 2D UI, D3D9 + D3DX (the live renderer: rebuild64/ui_dev/src/ui2d_d3d9.cpp,
// compiled read-only) against the DX11 backend (ui11_backend.cpp) on hardware and WARP. Both renderers are driven by
// the SAME request/scene layer (ui_dev ui2d_system.cpp + ui2d_scene.cpp, read-only) through real proxy records, so
// the replies Java would receive (0xdb ny receipts, 0x62e imi texture info) are compared byte-for-byte from
// encodePacketRecord. Hidden window only; nothing is shown or focused.
//   usage: dfui11_tests [--no-warp]      outputs: dx11_dev/reports/ui11/*.png, ui11_results.json
#include "ui11_backend.hpp"
#include "ui11_text.hpp"
#include "device.hpp"
#include "ui_integration.hpp"
#include "ui2d_d3d9.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <d3dx9.h>
#include <wincodec.h>
#include <wrl/client.h>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <map>
#include <regex>
#include <set>
#include <sstream>
#include <string>
#include <tuple>
#include <array>
#include <vector>
#include "../../native/df64_paths.hpp"
namespace fs=std::filesystem;
namespace mw=df64::mw;
namespace ui2d=df64::ui2d;
namespace ui11=df64::ui11;
using Microsoft::WRL::ComPtr;
namespace {
constexpr uint32_t W=1280,H=720;
const fs::path kOut=df64path::port()/L"dx11_dev\\reports\\ui11";
fs::path textureRoot(){return mw::dataRoot()/L"texture";}
void check(HRESULT hr,const char* what){if(FAILED(hr)){char b[200];snprintf(b,sizeof b,"%s failed 0x%08lx",what,static_cast<unsigned long>(hr));throw std::runtime_error(b);}}
std::string esc(const std::string& s){std::string o;for(char c:s){if(c=='"'||c=='\\'){o+='\\';o+=c;}else if(static_cast<unsigned char>(c)<0x20){char b[8];snprintf(b,sizeof b,"\\u%04x",c);o+=b;}else o+=c;}return o;}
std::string utf8(const std::wstring& w){if(w.empty())return {};const int n=WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),nullptr,0,nullptr,nullptr);std::string o(static_cast<size_t>(n),' ');WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),o.data(),n,nullptr,nullptr);return o;}
std::wstring wide(const std::string& s){if(s.empty())return {};const int n=MultiByteToWideChar(CP_UTF8,0,s.data(),static_cast<int>(s.size()),nullptr,0);std::wstring o(static_cast<size_t>(n),L' ');MultiByteToWideChar(CP_UTF8,0,s.data(),static_cast<int>(s.size()),o.data(),n);return o;}

// ---------------- PNG (WIC) ----------------
void writePng(const fs::path& file,const std::vector<uint8_t>& bgra,uint32_t w,uint32_t h){
    ComPtr<IWICImagingFactory> f;check(CoCreateInstance(CLSID_WICImagingFactory,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&f)),"WIC factory");
    ComPtr<IWICStream> s;check(f->CreateStream(&s),"WIC stream");check(s->InitializeFromFilename(file.c_str(),GENERIC_WRITE),"WIC file");
    ComPtr<IWICBitmapEncoder> e;check(f->CreateEncoder(GUID_ContainerFormatPng,nullptr,&e),"PNG encoder");check(e->Initialize(s.Get(),WICBitmapEncoderNoCache),"PNG init");
    ComPtr<IWICBitmapFrameEncode> fr;check(e->CreateNewFrame(&fr,nullptr),"PNG frame");check(fr->Initialize(nullptr),"frame init");
    check(fr->SetSize(w,h),"size");WICPixelFormatGUID fmt=GUID_WICPixelFormat32bppBGRA;check(fr->SetPixelFormat(&fmt),"fmt");
    // opaque copy for viewing (alpha kept in the comparison, not in the picture)
    std::vector<uint8_t> o(bgra);for(size_t i=3;i<o.size();i+=4)o[i]=255;
    check(fr->WritePixels(h,w*4,static_cast<UINT>(o.size()),o.data()),"pixels");check(fr->Commit(),"commit");check(e->Commit(),"commit e");
}
struct Diff {uint64_t channels=0,over1=0,coverageXor=0,alphaDiff=0;uint32_t maxDiff=0;double mean=0;};
Diff compare(const std::vector<uint8_t>& a,const std::vector<uint8_t>& b,std::vector<uint8_t>* image){
    Diff d;uint64_t sum=0;if(image)image->assign(a.size(),0);
    for(size_t p=0;p<a.size();p+=4){
        uint32_t m=0;
        for(int c=0;c<4;++c){const uint32_t v=static_cast<uint32_t>(std::abs(int(a[p+c])-int(b[p+c])));sum+=v;if(v){++d.channels;if(c==3)++d.alphaDiff;}if(v>1)++d.over1;m=std::max(m,v);}
        d.maxDiff=std::max(d.maxDiff,m);
        const bool ca=(a[p]|a[p+1]|a[p+2]|a[p+3])!=0,cb=(b[p]|b[p+1]|b[p+2]|b[p+3])!=0;if(ca!=cb)++d.coverageXor;
        if(image){const uint8_t g=static_cast<uint8_t>((a[p]+a[p+1]+a[p+2])/12);(*image)[p]=g;(*image)[p+1]=g;(*image)[p+2]=m?static_cast<uint8_t>(std::min<uint32_t>(255,96+m*40)):g;(*image)[p+3]=255;}
    }
    d.mean=static_cast<double>(sum)/static_cast<double>(a.size());return d;
}
std::string json(const Diff& d){char b[256];snprintf(b,sizeof b,"{\"mean\":%.8f,\"max\":%u,\"channels_differing\":%llu,\"channels_over1\":%llu,\"alpha_channels_differing\":%llu,\"coverage_xor\":%llu}",
    d.mean,d.maxDiff,static_cast<unsigned long long>(d.channels),static_cast<unsigned long long>(d.over1),static_cast<unsigned long long>(d.alphaDiff),static_cast<unsigned long long>(d.coverageXor));return b;}

// ---------------- D3DX runtime for evidence (same load order head as ui2d_d3d9.cpp) ----------------
struct D3DX {
    HMODULE m=nullptr;decltype(&D3DXCreateSprite) sprite=nullptr;decltype(&D3DXCreateFontA) font=nullptr;decltype(&D3DXCreateTextureFromFileInMemoryEx) texture=nullptr;
    D3DX(){m=LoadLibraryExW(L"d3dx9_39.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);if(!m)throw std::runtime_error("d3dx9_39 missing");
        sprite=reinterpret_cast<decltype(sprite)>(GetProcAddress(m,"D3DXCreateSprite"));font=reinterpret_cast<decltype(font)>(GetProcAddress(m,"D3DXCreateFontA"));
        texture=reinterpret_cast<decltype(texture)>(GetProcAddress(m,"D3DXCreateTextureFromFileInMemoryEx"));if(!sprite||!font||!texture)throw std::runtime_error("d3dx exports");}
};
// Records every ID3DXSprite::Draw an ID3DXFont makes (forwarded to a real sprite): the D3DX layout trace.
struct LogSprite final : ID3DXSprite {
    ComPtr<ID3DXSprite> real;ULONG refs=1;struct Q {long x,y,w,h;};std::vector<Q> draws;
    STDMETHOD(QueryInterface)(REFIID iid,LPVOID* ppv)override{if(iid==IID_IUnknown){*ppv=this;AddRef();return S_OK;}*ppv=nullptr;return E_NOINTERFACE;}
    STDMETHOD_(ULONG,AddRef)()override{return ++refs;}
    STDMETHOD_(ULONG,Release)()override{return --refs;}
    STDMETHOD(GetDevice)(LPDIRECT3DDEVICE9* d)override{return real->GetDevice(d);}
    STDMETHOD(GetTransform)(D3DXMATRIX* m)override{return real->GetTransform(m);}
    STDMETHOD(SetTransform)(CONST D3DXMATRIX* m)override{return real->SetTransform(m);}
    STDMETHOD(SetWorldViewRH)(CONST D3DXMATRIX* a,CONST D3DXMATRIX* b)override{return real->SetWorldViewRH(a,b);}
    STDMETHOD(SetWorldViewLH)(CONST D3DXMATRIX* a,CONST D3DXMATRIX* b)override{return real->SetWorldViewLH(a,b);}
    STDMETHOD(Begin)(DWORD f)override{return real->Begin(f);}
    STDMETHOD(Draw)(LPDIRECT3DTEXTURE9 t,CONST RECT* r,CONST D3DXVECTOR3* c,CONST D3DXVECTOR3* p,D3DCOLOR col)override{
        const float px=p?p->x:0,py=p?p->y:0,cx=c?c->x:0,cy=c?c->y:0;
        draws.push_back({std::lround(px-cx),std::lround(py-cy),r?r->right-r->left:0,r?r->bottom-r->top:0});
        return real->Draw(t,r,c,p,col);}
    STDMETHOD(Flush)()override{return real->Flush();}
    STDMETHOD(End)()override{return real->End();}
    STDMETHOD(OnLostDevice)()override{return real->OnLostDevice();}
    STDMETHOD(OnResetDevice)()override{return real->OnResetDevice();}
};

// ---------------- D3D9 reference device (hidden) ----------------
struct Ref9 {
    HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,staging;std::string adapter;
    Ref9(){
        window=CreateWindowExW(0,L"STATIC",L"DF64 hidden UI reference",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
        if(!window)throw std::runtime_error("reference window");
        api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("Direct3DCreate9");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;
        check(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"D3D9 device");
        check(device->CreateRenderTarget(W,H,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"D3D9 target");
        check(device->CreateOffscreenPlainSurface(W,H,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&staging,nullptr),"D3D9 staging");
        D3DADAPTER_IDENTIFIER9 id{};api->GetAdapterIdentifier(0,0,&id);adapter=id.Description;
    }
    ~Ref9(){staging.Reset();target.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
    template<class F> std::vector<uint8_t> frame(F&& draw){
        check(device->SetRenderTarget(0,target.Get()),"SetRenderTarget");device->SetDepthStencilSurface(nullptr);
        D3DVIEWPORT9 vp{0,0,W,H,0,1};device->SetViewport(&vp);
        check(device->Clear(0,nullptr,D3DCLEAR_TARGET,0x00000000,1,0),"Clear");   // overlayFrame: black clear, then the UI
        check(device->BeginScene(),"BeginScene");draw();check(device->EndScene(),"EndScene");
        check(device->GetRenderTargetData(target.Get(),staging.Get()),"GetRenderTargetData");
        D3DLOCKED_RECT lr{};check(staging->LockRect(&lr,nullptr,D3DLOCK_READONLY),"lock");
        std::vector<uint8_t> px(static_cast<size_t>(W)*H*4);
        for(uint32_t y=0;y<H;++y)std::memcpy(px.data()+static_cast<size_t>(y)*W*4,static_cast<const uint8_t*>(lr.pBits)+static_cast<size_t>(y)*lr.Pitch,W*4);
        staging->UnlockRect();return px;
    }
};
std::vector<uint8_t> frame11(df64::dx11::Device& d,ui2d::Ui2DSystem& sys){
    d.clear({0,0,0,0});
    D3D11_VIEWPORT vp{0,0,static_cast<float>(W),static_cast<float>(H),0,1};d.context()->RSSetViewports(1,&vp);
    sys.render();
    return d.readbackBgra();
}

// ---------------- recording decorator around the D3D9 backend (texts drawn, for layout traces) ----------------
struct TextRec {ui2d::FontDesc font;std::wstring text;ui2d::RectI rect;uint32_t format=0;};
class Recording final : public ui2d::Backend {
public:
    Recording(std::unique_ptr<ui2d::Backend> b,std::vector<TextRec>& out):b_(std::move(b)),out_(out){}
    bool ready()override{return b_->ready();}
    int32_t logPixelsY()override{return b_->logPixelsY();}
    ui2d::FontId acquireFont(const ui2d::FontDesc& d)override{const auto id=b_->acquireFont(d);if(id)fonts_[id]=d;return id;}
    void releaseFont(ui2d::FontId f)override{b_->releaseFont(f);}
    ui2d::TextureId acquireTexture(const std::string& n,ui2d::TextureSize& s,bool c)override{return b_->acquireTexture(n,s,c);}
    void releaseTexture(ui2d::TextureId t)override{b_->releaseTexture(t);}
    ui2d::AlphaResult readAlpha(const std::string& n,ui2d::AlphaImage& o,std::string& e)override{return b_->readAlpha(n,o,e);}
    ui2d::TextureId createSurfaceTexture(int32_t w,int32_t h,bool& e)override{return b_->createSurfaceTexture(w,h,e);}
    void gdiCursor(bool a)override{b_->gdiCursor(a);}
    void updateCursor(const ui2d::CursorUpdate& u)override{b_->updateCursor(u);}
    void removeCursor()override{b_->removeCursor();}
    void begin()override{b_->begin();}
    void draw(const ui2d::SpriteDraw& s)override{b_->draw(s);}
    void draw(const ui2d::TextDraw& t)override{if(t.text&&fonts_.count(t.font))out_.push_back({fonts_[t.font],*t.text,t.rect,t.format});b_->draw(t);}
    void end()override{b_->end();}
    void polyLine(const ui2d::PolyLineDraw& l)override{b_->polyLine(l);}
    void finish()override{b_->finish();}
    void lostDevice()override{b_->lostDevice();}
    void resetDevice()override{b_->resetDevice();}
private:
    std::unique_ptr<ui2d::Backend> b_;std::vector<TextRec>& out_;std::map<ui2d::FontId,ui2d::FontDesc> fonts_;
};

// ---------------- request builders (real proxy records) ----------------
constexpr uint64_t kSender=0x51234;
uint64_t gRequest=1000;
float cf(uint32_t b){return b==0?0.0f:(b>=255?1.0f:(static_cast<float>(b)-0.25f)/255.0f);}   // colorByte(cf(b)) == b
mw::ColorRGBA color(uint32_t argb){mw::ColorRGBA c;c.a=cf(argb>>24);c.r=cf((argb>>16)&255);c.g=cf((argb>>8)&255);c.b=cf(argb&255);return c;}
mw::RecordPtr fontReq(uint64_t guid,const std::string& face,int pt,int weight,bool italic){
    mw::px::P147_ieg p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.iMN=1;p.dJz=pt;p.dJy=weight;p.erd=italic;p.iMO=face;p.bT=guid;p.Visible=true;return p.to();}
struct SpriteSpec {uint64_t guid=0;std::string tex;float x=0,y=0;uint32_t argb=0xffffffff;float z=0;bool clip=false;ui2d::RectI clipRect{};bool scale=false;float sx=1,sy=1;bool rot=false;float angle=0;std::array<float,3> centre{};};
mw::RecordPtr spriteReq(const SpriteSpec& s){
    mw::px::P152_gsw p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.hEY=1;p.bT=s.guid;p.Visible=true;p.dIP=s.z;p.UseScaling=s.scale;p.UseRotation=s.rot;
    p.Scaling=mw::Vec2{s.sx,s.sy};p.RotationCenter=mw::Vec3{s.centre[0],s.centre[1],s.centre[2]};p.bsI=mw::Vec2{s.x,s.y};p.Rotation=s.angle;p.hEZ=s.clip;
    p.hFa=s.clipRect.left;p.hFc=s.clipRect.top;p.hFb=s.clipRect.right;p.hFd=s.clipRect.bottom;p.Color=color(s.argb);p.TextureName=s.tex;return p.to();}
struct TextSpec {uint64_t guid=0,font=0;std::string text;float x=0,y=0,sx=0,sy=0;uint32_t argb=0xffffffff;int dm=0;float z=0;bool post=false;ui2d::RectI postRect{};};
mw::RecordPtr textReq(const TextSpec& t){
    mw::px::P153_eep p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.bsG=1;p.bT=t.guid;p.fgO=t.postRect.left;p.fgQ=t.postRect.top;p.fgP=t.postRect.right;p.fgR=t.postRect.bottom;p.fgN=t.post;
    p.Visible=true;p.dIP=t.z;p.Color=color(t.argb);p.bsH=t.dm;p.FontGUID=t.font;p.bsI=mw::Vec2{t.x,t.y};p.bsJ=mw::Vec2{t.sx,t.sy};p.bsK=t.text;return p.to();}
mw::RecordPtr lineReq(uint64_t guid,const std::vector<mw::Vec2>& pts,uint32_t argb,float z){
    mw::px::P1121_dmu p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.ewu=1;p.bT=guid;p.Visible=true;p.dIP=z;p.Color=color(argb);p.ewv=pts;p.bsI=mw::Vec2{0,0};p.auR=mw::Vec2{1,1};return p.to();}
mw::RecordPtr lifeReq(uint64_t guid,int mask){mw::px::P148_aba p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.acP=mask;p.bT=guid;return p.to();}
mw::RecordPtr fontDeleteReq(uint64_t guid){mw::px::P147_ieg p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.iMN=2;p.bT=guid;return p.to();}
mw::RecordPtr spriteModifyReq(uint64_t guid,uint32_t argb){mw::px::P152_gsw p;p.ada=kSender;p.awP=true;p.GUID=gRequest++;p.hEY=0x1000;p.bT=guid;p.Color=color(argb);return p.to();}
mw::RecordPtr infoReq(const std::string& tex,int mask,float cutoff){mw::px::P1581_jog p;p.ada=kSender;p.GUID=gRequest++;p.jMS=mask;p.jMT=cutoff;p.TextureName=tex;return p.to();}

struct Fixture {std::string name,what;bool newInput=false;std::vector<mw::RecordPtr> requests;};
uint64_t gGuid=0x7000000000ull;
uint64_t g(){return ++gGuid;}

// ----- (b) replay of a real test-phase-3 scene dump (ui2d_system.cpp dump format) -----
Fixture replay(const std::string& name,const fs::path& dump,bool newInput){
    Fixture f;f.name=name;f.newInput=newInput;f.what="replay of "+dump.filename().string()+(newInput?" with the UseNewGUI scissor clip model":"");
    std::ifstream in(dump);if(!in)throw std::runtime_error("dump missing: "+dump.string());
    std::map<std::string,uint64_t> fonts;std::string line;
    const std::regex rs(R"(z=([-\d.]+) guid=\d+ SPRITE (.*) base=([-\d.]+),([-\d.]+) draw=\S+ color=([0-9a-f]+) clip=(\d)\((-?\d+),(-?\d+),(-?\d+),(-?\d+)\) src=\S+ scale=(\d)\(([-\d.]+),([-\d.]+)\) rot=(\d)\(([-\d.]+)\))");
    const std::regex rt(R"rt(z=([-\d.]+) guid=\d+ TEXT rect=(-?\d+),(-?\d+),(-?\d+),(-?\d+) color=([0-9a-f]+) dm=0x([0-9a-f]+) dt=0x[0-9a-f]+ font=\[(.*) (\d+)pt h-?\d+ w(\d+)( italic)?\] postclip=(\d)\((-?\d+),(-?\d+),(-?\d+),(-?\d+)\) "(.*)"$)rt");
    std::smatch m;
    while(std::getline(in,line)){
        if(std::regex_search(line,m,rs)){
            SpriteSpec s;s.guid=g();s.z=std::stof(m[1]);s.tex=m[2];s.x=std::stof(m[3]);s.y=std::stof(m[4]);s.argb=static_cast<uint32_t>(std::stoul(m[5],nullptr,16));
            s.clip=m[6]=="1";s.clipRect={std::stoi(m[7]),std::stoi(m[8]),std::stoi(m[9]),std::stoi(m[10])};s.scale=m[11]=="1";s.sx=std::stof(m[12]);s.sy=std::stof(m[13]);
            s.rot=m[14]=="1";s.angle=std::stof(m[15]);if(s.rot)s.centre={8,16,0};   // centre not in the dump: the arrow's middle (fixture choice)
            f.requests.push_back(spriteReq(s));
        }else if(std::regex_search(line,m,rt)){
            const std::string key=m[8].str()+"|"+m[9].str()+"|"+m[10].str()+"|"+(m[11].matched?"i":"");
            if(!fonts.count(key)){fonts[key]=g();f.requests.push_back(fontReq(fonts[key],m[8],std::stoi(m[9]),std::stoi(m[10]),m[11].matched));}
            TextSpec t;t.guid=g();t.font=fonts[key];t.z=std::stof(m[1]);t.x=std::stof(m[2]);t.y=std::stof(m[3]);t.sx=std::stof(m[4]);t.sy=std::stof(m[5]);
            t.argb=static_cast<uint32_t>(std::stoul(m[6],nullptr,16));t.dm=static_cast<int>(std::stoul(m[7],nullptr,16));t.post=m[12]=="1";
            t.postRect={std::stoi(m[13]),std::stoi(m[14]),std::stoi(m[15]),std::stoi(m[16])};t.text=m[17];
            f.requests.push_back(textReq(t));
        }
    }
    return f;
}
// Java DisplayMethod bits (ui2d_system.cpp drawTextFormat): 1 NOCLIP, 2 BOTTOM, 8 RIGHT, 0x10 SINGLELINE, 0x20 CENTER, 0x80 WORDBREAK, 0x100 VCENTER
enum Dm {NOCLIP=1,BOTTOM=2,RIGHT=8,SINGLE=0x10,CENTER=0x20,WRAP=0x80,VCENTER=0x100};

Fixture loadScreen(){
    Fixture f;f.name="a_load_screen";f.what="no-camera load frame (overlayFrame: black clear + UI only), New UI loading assets";
    const std::string L="gui/dfui/loading/";
    auto add=[&](SpriteSpec s){s.guid=g();f.requests.push_back(spriteReq(s));};
    SpriteSpec art;art.tex=L+"art_00.dds";art.y=40;art.scale=true;art.sx=art.sy=0.625f;add(art);              // 2048x1024 -> 1280x640: mip + anisotropic minification
    SpriteSpec shade;shade.tex=L+"shade.dds";shade.scale=true;shade.sx=2.5f;shade.sy=1.40625f;shade.z=0.01f;shade.argb=0xb0ffffff;add(shade);
    SpriteSpec brand;brand.tex=L+"brand.dds";brand.x=256;brand.y=430;brand.scale=true;brand.sx=brand.sy=0.75f;brand.z=0.02f;add(brand);
    SpriteSpec tip;tip.tex=L+"tip_00.dds";tip.x=128;tip.y=560;tip.z=0.03f;tip.argb=0xe0ffffff;add(tip);
    SpriteSpec bar;bar.tex=L+"stage_1.dds";bar.x=384;bar.y=650;bar.z=0.04f;bar.clip=true;bar.clipRect={0,0,301,32};add(bar);   // old-GUI source-rect clip
    SpriteSpec glow;glow.tex=L+"glow.dds";glow.x=685.5f;glow.y=666;glow.z=0.05f;glow.rot=true;glow.angle=0.35f;glow.centre={128,8,0};glow.scale=true;glow.sx=0.5f;glow.sy=1.5f;glow.argb=0xc0ffd080;add(glow);
    const uint64_t big=g(),tipFont=g(),times=g();
    f.requests.push_back(fontReq(big,"Segoe UI",15,700,false));f.requests.push_back(fontReq(tipFont,"Segoe UI",10,700,false));f.requests.push_back(fontReq(times,"Times",14,800,false));
    auto text=[&](TextSpec t){t.guid=g();f.requests.push_back(textReq(t));};
    TextSpec t1;t1.font=big;t1.text="Loading...";t1.x=0;t1.y=600;t1.sx=1280;t1.sy=640;t1.dm=CENTER|VCENTER|SINGLE;t1.argb=0xffe0d8c0;t1.z=0.1f;text(t1);
    TextSpec t2;t2.font=tipFont;t2.text=u8"Tip: hold the right mouse button to switch between GUI mode and game mode. Clan cities can be sieged \u2014 protect your bindstone!";
    t2.x=200;t2.y=682;t2.sx=1080;t2.sy=718;t2.dm=CENTER|WRAP;t2.argb=0xffa9afb7;t2.z=0.1f;text(t2);
    TextSpec sh;sh.font=times;sh.text="Darkfall Infinite";sh.x=22;sh.y=12;sh.sx=400;sh.sy=40;sh.argb=0xcf000000;sh.z=0.1f;text(sh);
    TextSpec tt=sh;tt.x=20;tt.y=10;tt.argb=0xffd8c070;tt.z=0.11f;text(tt);
    return f;
}
Fixture sprites(bool newInput){
    Fixture f;f.name=newInput?"b_sprites_scissor":"b_sprites_srcclip";f.newInput=newInput;
    f.what="overlapping equal-Z tinted sprites, rotation/scale/fractional positions, clipping on/off, WRAP source rect, error receipts, texture info";
    auto add=[&](SpriteSpec s){if(!s.guid)s.guid=g();f.requests.push_back(spriteReq(s));};
    const std::string tile="gui/hotbar_tile.dds",school="gui_spells_school_lessermagic_main.dds",bg="gui/background/background.dds",arrow="gui/minimap_arrow.dds";
    SpriteSpec back;back.tex=bg;back.x=20;back.y=20;back.scale=true;back.sx=1.75f;back.sy=1.1f;add(back);
    const uint32_t tints[3]={0x99ff3030,0x9930ff30,0x993030ff};
    for(int i=0;i<3;++i){SpriteSpec s;s.tex=school;s.x=420.0f+static_cast<float>(i)*48.0f;s.y=60.0f+static_cast<float>(i)*30.0f;s.z=0.5f;s.argb=tints[i];add(s);}   // equal Z: insertion order
    SpriteSpec r1;r1.tex=school;r1.x=300.25f;r1.y=420.5f;r1.z=0.6f;r1.rot=true;r1.angle=0.3f;r1.centre={32,32,0};add(r1);
    SpriteSpec r2=r1;r2.guid=0;r2.x=520.5f;r2.y=430.75f;r2.scale=true;r2.sx=1.5f;r2.sy=0.75f;r2.angle=-1.1f;add(r2);
    SpriteSpec s1;s1.tex=school;s1.x=700.5f;s1.y=80.25f;s1.scale=true;s1.sx=1.5f;s1.sy=1.5f;s1.z=0.6f;add(s1);
    SpriteSpec s2=s1;s2.guid=0;s2.x=860;s2.y=80;s2.sx=0.75f;s2.sy=0.73f;add(s2);
    SpriteSpec c1;c1.tex=school;c1.x=700;c1.y=300;c1.z=0.7f;c1.clip=true;c1.clipRect={8,12,50,40};add(c1);                     // clip, no scale
    SpriteSpec c2=c1;c2.guid=0;c2.x=800;c2.scale=true;c2.sx=1.5f;c2.sy=1.25f;add(c2);                                                // clip + scale
    SpriteSpec c3=c1;c3.guid=0;c3.x=900;c3.clipRect={-10,-10,80,90};add(c3);                                                          // clip larger than texture
    SpriteSpec wrap;wrap.tex=tile;wrap.x=1000;wrap.y=300;wrap.z=0.7f;wrap.clip=true;wrap.clipRect={0,0,100,70};add(wrap);             // source beyond the texture: WRAP
    SpriteSpec a1;a1.tex=arrow;a1.x=1100.5f;a1.y=100;a1.z=0.8f;a1.rot=true;a1.angle=3.142f;a1.centre={8,16,0};a1.argb=0xb0cdcdcd;add(a1);
    SpriteSpec a2=a1;a2.guid=0;a2.x=1150;a2.angle=0.785f;add(a2);
    SpriteSpec half;half.tex=tile;half.x=100;half.y=600;half.z=0.9f;half.argb=0x01ffffff;add(half);                                  // alpha 1/255: alpha test boundary
    SpriteSpec zero=half;zero.guid=0;zero.x=200;zero.argb=0x00ffffff;add(zero);                                                         // alpha 0: never drawn
    // receipts with non-zero results and the texture-info replies
    SpriteSpec missing;missing.tex="gui/does_not_exist.dds";add(missing);                                                              // -1
    const uint64_t victim=g();SpriteSpec v;v.guid=victim;v.tex=tile;v.x=300;v.y=600;add(v);
    f.requests.push_back(spriteModifyReq(0x7fffffffull,0xffffffff));                                                                  // -5
    f.requests.push_back(spriteModifyReq(victim,0x80ff8080));
    f.requests.push_back(fontDeleteReq(victim));                                                                                        // -1 not a font
    f.requests.push_back(lifeReq(0x7ffffffeull,1));                                                                                     // -5
    f.requests.push_back(lifeReq(victim,2));                                                                                            // exists: 0
    for(const auto& [tex,mask,cut]:std::vector<std::tuple<std::string,int,float>>{{arrow,3,0.5f},{arrow,3,0.0f},{arrow,3,1.0f},{"gui/32x32_blank.dds",3,0.5f},{tile,1,0.5f},
        {tile,2,0.25f},{school,3,0.75f},{"gui/does_not_exist.dds",3,0.5f},{"gui/viewport_no_mans_land.dds",3,0.5f},{"gui/cursor/normal.dds",3,0.5f}})
        f.requests.push_back(infoReq(tex,mask,cut));
    return f;
}
Fixture texts(){
    Fixture f;f.name="c_text";f.what="game fonts/sizes/colours, long strings, clipping, multi-line, word break, alignment, special characters, post-clip scissor";
    struct FD{const char* face;int pt,w;bool it;};
    const FD fds[]={{"Arial",9,800,false},{"Tahoma",8,800,false},{"Times",14,800,false},{"Segoe UI",9,700,false},{"Segoe UI",10,700,false},{"Segoe UI",15,700,false},
        {"Helvetica",12,400,false},{"Arial",24,400,true},{"Arial",8,800,false},{"Tahoma",12,400,false}};
    std::vector<uint64_t> fg;for(const auto& d:fds){fg.push_back(g());f.requests.push_back(fontReq(fg.back(),d.face,d.pt,d.w,d.it));}
    const std::vector<std::string> strs={"AV To fi WA Ty LT","Damage: 100 / 100","A&B && C","  leading and trailing  ","gypj Qq @#$%^*_+=|\\~`",
        u8"\u00c4\u00f6\u00fc\u00df \u00e9\u00e8\u00ea \u00f1 \u00a9\u00ae\u2122 \u2022 \u00ab\u00bb \u2014 \u2013 \u2026 \u20ac\u00a3\u00a5 \u00b0\u00b1\u00d7\u00f7 \u00bf\u00a1",
        "[Clan] the owner: hello, world! (2/3) {x} <tag>","6' 28'' E   23' 50'' S","System - FPS:   4 - Ping:   0",u8"tab\there and \u00bdmile end",u8"\u0395\u03bb\u03bb\u03b7\u03bd\u03b9\u03ba\u03ac \u041a\u0438\u0440\u0438\u043b\u043b\u0438\u0446\u0430"};
    const uint32_t cols[]={0xffffffff,0xffbdcd88,0xffa9afb7,0xcf000000,0x80ff4040,0xff40c0ff};
    auto text=[&](TextSpec t){t.guid=g();if(!t.z)t.z=0.2f;f.requests.push_back(textReq(t));};
    // grid: every font x a rotating subset of strings, left/top, clipped to a 300x(line) cell
    int k=0;
    for(size_t fi=0;fi<fg.size();++fi){
        const float y0=6.0f+static_cast<float>(fi)*38.0f;
        for(int c=0;c<4;++c){
            TextSpec t;t.font=fg[fi];t.text=strs[static_cast<size_t>(k++)%strs.size()];t.x=4.0f+static_cast<float>(c)*318.0f;t.y=y0;t.sx=t.x+312;t.sy=y0+36;t.argb=cols[static_cast<size_t>(k)%6];t.dm=0;text(t);
        }
    }
    // alignment / format matrix with Segoe UI 10 and Arial 9
    const int dms[]={CENTER|VCENTER|SINGLE,RIGHT|SINGLE,BOTTOM|SINGLE,CENTER|VCENTER,RIGHT|BOTTOM|SINGLE,NOCLIP,CENTER|WRAP,WRAP,RIGHT|WRAP,VCENTER|SINGLE};
    for(int i=0;i<10;++i){
        TextSpec t;t.font=fg[i%2?0:4];t.text=i>=6&&i<9?"one two three four five six seven eight nine ten eleven":(i==3?"two\nlines":"Centre me 123");
        t.x=4.0f+static_cast<float>(i%5)*254.0f;t.y=390.0f+static_cast<float>(i/5)*70.0f;t.sx=t.x+(i==7?60.0f:240.0f);t.sy=t.y+62;t.dm=dms[i];t.argb=0xffe0e0e0;text(t);
    }
    // clipping: tight rect (no NOCLIP) vs NOCLIP overflow; post-clip scissor partially covering
    TextSpec c1;c1.font=fg[5];c1.text="Clipped text overflows";c1.x=10;c1.y=540;c1.sx=150;c1.sy=556;c1.argb=0xffffd070;text(c1);
    TextSpec c2=c1;c2.y=570;c2.sy=586;c2.dm=NOCLIP;text(c2);
    TextSpec c3=c1;c3.x=400;c3.y=540;c3.sx=900;c3.sy=600;c3.post=true;c3.postRect={30,4,200,20};c3.dm=SINGLE;text(c3);                    // post clip relative to the text position
    TextSpec c4=c3;c4.y=600;c4.sy=660;c4.postRect={-5,-5,2000,2000};text(c4);                                                                 // clamped to the viewport
    // long string, single line, clipped by the screen edge; multi-line block
    std::string longs;for(int i=0;i<12;++i)longs+="Inventory item added: Sunbow, Wood Axe, Leather Cuirass. ";
    TextSpec l1;l1.font=fg[0];l1.text=longs;l1.x=-30;l1.y=640;l1.sx=1400;l1.sy=660;l1.dm=SINGLE;l1.argb=0xffbdcd88;text(l1);
    TextSpec l2;l2.font=fg[3];l2.text="First line\nSecond line is a bit longer\r\nThird\n\nFifth after an empty one";l2.x=960;l2.y=520;l2.sx=1270;l2.sy=640;l2.argb=0xffffffff;text(l2);
    TextSpec l3;l3.font=fg[7];l3.text="Italic overhang fff///";l3.x=10;l3.y=666;l3.sx=600;l3.sy=715;l3.argb=0xffc0c0ff;text(l3);
    // narrow centring (negative room, odd and even), single-line text with a line feed, soft hyphen / zero-width space
    const std::pair<const char*,int> narrow[]={{"Wide centred",CENTER|SINGLE},{"Wide centred!",CENTER|SINGLE},{"Wide",CENTER|VCENTER|SINGLE},{"1\n1",SINGLE},{u8"zero\u200bwidth space",0},{"Wide centred multi",CENTER}};
    for(size_t i=0;i<6;++i){TextSpec n;n.font=fg[i%2?3:0];n.text=narrow[i].first;n.x=640.0f+static_cast<float>(i)*105.0f;n.y=540;n.sx=n.x+(i<3?31.0f:100.0f);n.sy=n.y+(i==2?7.0f:30.0f);n.dm=narrow[i].second|NOCLIP;n.argb=0xffffffff;text(n);}
    TextSpec l4;l4.font=fg[2];l4.text="Times 14 bold: Attention! You are in a lawful area!";l4.x=620;l4.y=672;l4.sx=1276;l4.sy=700;l4.argb=0xffff6060;text(l4);
    return f;
}
Fixture fallback(){
    Fixture f;f.name="c_text_missing_glyphs";f.what="characters missing from the font (emoji surrogate pair, CJK), soft hyphen, tab: what D3DX draws for them (probe: a second glyph texture page), now gated";
    const uint64_t a=g(),b=g(),c=g();
    f.requests.push_back(fontReq(a,"Times",14,800,false));f.requests.push_back(fontReq(b,"Segoe UI",15,700,false));f.requests.push_back(fontReq(c,"Arial",24,400,true));
    const uint64_t fs3[3]={a,b,c};
    for(int i=0;i<3;++i)for(int k=0;k<2;++k){if(i==2&&k==1)continue;TextSpec t;t.guid=g();t.font=fs3[i];t.text=k?u8"CJK \u4e2d\u6587 end":u8"smile \U0001f600 end";t.x=20.0f+static_cast<float>(k)*400.0f;t.y=20.0f+static_cast<float>(i)*60.0f;t.sx=t.x+380;t.sy=t.y+50;t.z=0.2f;f.requests.push_back(textReq(t));}
    // the first-run strings that mismatched inside the 312x36 c_text grid cells (top-left, clipped)
    {TextSpec t;t.guid=g();t.font=a;t.text=u8"soft\u00adhyphen";t.x=20;t.y=420;t.sx=400;t.sy=460;t.z=0.2f;f.requests.push_back(textReq(t));}   // U+00AD
    const char* first[]={u8"tab\there and smile \U0001f600 end",u8"\u0395\u03bb\u03bb\u03b7\u03bd\u03b9\u03ba\u03ac \u041a\u0438\u0440\u0438\u043b\u043b\u0438\u0446\u0430 \u4e2d\u6587"};
    for(int i=0;i<3;++i)for(int k=0;k<2;++k){if(i==2&&k==1)continue;TextSpec t;t.guid=g();t.font=fs3[i];t.text=first[k];t.x=20.0f+static_cast<float>(k)*400.0f;t.y=220.0f+static_cast<float>(i)*60.0f;t.sx=t.x+312;t.sy=t.y+36;t.z=0.2f;f.requests.push_back(textReq(t));}
    return f;
}
Fixture italicCjk(){
    Fixture f;f.name="c_text_gap_italic_cjk";f.what="KNOWN GAP (report-only): CJK from the linked font under synthetic italic; D3DX crops the glyph and adds a 7x6 piece";
    const uint64_t c=g();f.requests.push_back(fontReq(c,"Arial",24,400,true));
    TextSpec t;t.guid=g();t.font=c;t.text=u8"CJK 中文 end";t.x=20;t.y=20;t.sx=400;t.sy=70;t.z=0.2f;f.requests.push_back(textReq(t));
    return f;
}
Fixture lines(){
    Fixture f;f.name="d_polylines";f.what="clip-space line strips drawn after the sprite batch (on top of a higher-Z sprite and text)";
    SpriteSpec s;s.guid=g();s.tex="gui_spells_school_lessermagic_main.dds";s.x=560;s.y=280;s.z=10;s.scale=true;s.sx=2;s.sy=2;f.requests.push_back(spriteReq(s));
    const uint64_t fo=g();f.requests.push_back(fontReq(fo,"Arial",24,400,true));
    TextSpec t;t.guid=g();t.font=fo;t.text="Lines are drawn last";t.x=500;t.y=330;t.sx=900;t.sy=380;t.z=11;t.argb=0xffffffff;f.requests.push_back(textReq(t));
    f.requests.push_back(lineReq(g(),{{-0.9f,-0.9f},{0.9f,-0.9f},{0.9f,0.9f},{-0.9f,0.9f},{-0.9f,-0.9f}},0xffff0000,0));
    f.requests.push_back(lineReq(g(),{{-1.0f,-1.0f},{1.0f,1.0f}},0xff00ff00,0));
    f.requests.push_back(lineReq(g(),{{-1.0f,1.0f},{1.0f,-1.0f}},0x8000ffff,0));
    f.requests.push_back(lineReq(g(),{{-0.8f,0.5f},{0.8f,0.5013f}},0xffffff00,0));                    // nearly horizontal
    f.requests.push_back(lineReq(g(),{{0.25f,-0.8f},{0.2504f,0.8f}},0xffff80ff,0));                  // nearly vertical
    std::vector<mw::Vec2> wave;for(int i=0;i<=200;++i){const float x=-0.95f+1.9f*static_cast<float>(i)/200.0f;wave.push_back({x,-0.5f+0.3f*std::sin(x*9.0f)});}
    f.requests.push_back(lineReq(g(),wave,0xff80c0ff,0));
    std::vector<mw::Vec2> fan;for(int i=0;i<16;++i){const float a=static_cast<float>(i)*0.3927f;fan.push_back({0,0});fan.push_back({0.6f*std::cos(a),0.6f*std::sin(a)});}
    f.requests.push_back(lineReq(g(),fan,0xffffffff,0));
    f.requests.push_back(lineReq(g(),{{0.1f,0.1f}},0xffffffff,0));                                    // one point: not drawn
    return f;
}

// ---------------- running one fixture on all renderers ----------------
struct System {
    std::vector<std::vector<uint8_t>> replies;std::unique_ptr<ui2d::Ui2DSystem> sys;
    System(){ui2d::Ui2DSystem::Host h;h.post=[this](const mw::Record& r){replies.push_back(mw::encodePacketRecord(r));};sys=std::make_unique<ui2d::Ui2DSystem>(h);}
};
struct Device11 {std::string name;std::unique_ptr<df64::dx11::Device> d;};
}
int main(int argc,char** argv){
    try{
        bool warp=true;for(int i=1;i<argc;++i)if(std::string(argv[i])=="--no-warp")warp=false;
        check(CoInitializeEx(nullptr,COINIT_MULTITHREADED),"COM");
        fs::create_directories(kOut);
        mw::Log::get().open(fs::path(df64path::port()/L"dx11_dev\\out_ui\\ui11_tests.log"));
        Ref9 ref;D3DX d3dx;
        std::vector<Device11> devs;
        devs.push_back({"hw",std::make_unique<df64::dx11::Device>(df64::dx11::Driver::Hardware)});
        if(warp)devs.push_back({"warp",std::make_unique<df64::dx11::Device>(df64::dx11::Driver::Warp)});
        for(auto& d:devs)d.d->resize(W,H);
        std::ostringstream js;js<<"{\"d3d9_adapter\":\""<<esc(ref.adapter)<<"\",\"dx11_adapter\":\""<<esc(devs[0].d->adapterName())<<"\",\"size\":["<<W<<","<<H<<"],\"fixtures\":[";
        const fs::path dumps=df64path::port()/L"reports\\test_phase3";
        std::vector<Fixture> fixtures;
        fixtures.push_back(loadScreen());
        fixtures.push_back(replay("b_hud_original_ui",dumps/"ui4_ui2d_dump.txt",false));
        fixtures.push_back(replay("b_hud_original_ui_scissor",dumps/"ui4_ui2d_dump.txt",true));
        fixtures.push_back(replay("b_hud_new_ui",dumps/"nui3_ui2d_dump.txt",false));
        fixtures.push_back(sprites(false));fixtures.push_back(sprites(true));
        fixtures.push_back(texts());fixtures.push_back(fallback());fixtures.push_back(italicCjk());fixtures.push_back(lines());
        std::vector<TextRec> drawnTexts;bool allPass=true;uint64_t replyTotal=0,replyMismatch=0;
        for(size_t fi=0;fi<fixtures.size();++fi){
            const Fixture& f=fixtures[fi];
            ui2d::setNewInputMethod(f.newInput);
            System s9;s9.sys->backend(std::make_unique<Recording>(ui2d::createD3D9Backend(ref.device.Get(),textureRoot()),drawnTexts));
            std::vector<System> s11(devs.size());
            for(size_t i=0;i<devs.size();++i)s11[i].sys->backend(ui11::createDX11Backend(devs[i].d->device(),devs[i].d->context(),textureRoot()));
            for(const auto& r:f.requests){s9.sys->dispatch(*r);for(auto& s:s11)s.sys->dispatch(*r);}
            const auto img9=ref.frame([&]{s9.sys->render();});
            writePng(kOut/(f.name+"_d3d9.png"),img9,W,H);
            js<<(fi?",":"")<<"\n{\"name\":\""<<f.name<<"\",\"what\":\""<<esc(f.what)<<"\",\"requests\":"<<f.requests.size()<<",\"new_input_method\":"<<(f.newInput?"true":"false")
              <<",\"stats_d3d9\":{\"sprites\":"<<s9.sys->stats().sprites<<",\"texts\":"<<s9.sys->stats().texts<<",\"polylines\":"<<s9.sys->stats().polyLines<<",\"missing_fonts\":"<<s9.sys->stats().missingFonts<<"}";
            for(size_t i=0;i<devs.size();++i){
                const auto img=frame11(*devs[i].d,*s11[i].sys);
                std::vector<uint8_t> diffImg;const Diff d=compare(img9,img,&diffImg);
                writePng(kOut/(f.name+"_dx11_"+devs[i].name+".png"),img,W,H);writePng(kOut/(f.name+"_diff_"+devs[i].name+".png"),diffImg,W,H);
                // replies: identical count and bytes, in order
                size_t mism=0;const size_t n=std::max(s9.replies.size(),s11[i].replies.size());
                for(size_t k=0;k<n;++k)if(k>=s9.replies.size()||k>=s11[i].replies.size()||s9.replies[k]!=s11[i].replies[k])++mism;
                replyTotal+=n;replyMismatch+=mism;
                // Hardware gate: exact. Tolerance only where measured and explained (report "gate rules"):
                //   b_hud_original_ui: max 1, no channel > 1, no coverage change (anisotropic minification of one sprite;
                //   D3DX vertices/UVs proven bit-identical by dfui11_probe vb_transition). Font fallback: known gap.
                std::string gate;
                if(devs[i].name!="hw")gate="report-only";
                else if(f.name=="c_text_gap_italic_cjk")gate="known-gap report-only";
                else if(d.maxDiff==0)gate="PASS exact";
                else if(f.name=="b_hud_original_ui"&&d.maxDiff<=1&&d.over1==0&&d.coverageXor==0)gate="PASS tolerance max1";
                else gate="FAIL";
                if(gate=="FAIL"||mism)allPass=false;
                js<<",\""<<devs[i].name<<"\":{\"pixels\":"<<json(d)<<",\"replies\":"<<n<<",\"reply_mismatches\":"<<mism<<",\"gate\":\""<<gate<<"\"}";
                printf("%-28s %-4s %-22s mean %.6f max %3u ch>0 %7llu ch>1 %7llu covXor %6llu | replies %zu mismatch %zu\n",f.name.c_str(),devs[i].name.c_str(),gate.c_str(),d.mean,d.maxDiff,
                    static_cast<unsigned long long>(d.channels),static_cast<unsigned long long>(d.over1),static_cast<unsigned long long>(d.coverageXor),n,mism);
            }
            // reply census (results carried by the receipts) from the D3D9 side
            std::map<int,int> results;int imi=0;
            for(const auto& b:s9.replies){const uint8_t* p=b.data();auto rec=mw::decodePacketRecord(p,b.data()+b.size());if(rec->id==219)results[mw::px::P219_ny::from(*rec).cW]++;else if(rec->id==1582)++imi;}
            js<<",\"receipt_results\":{";bool first=true;for(const auto& [k,v]:results){js<<(first?"":",")<<"\""<<k<<"\":"<<v;first=false;}js<<"},\"imi_replies\":"<<imi<<"}";
        }
        ui2d::setNewInputMethod(false);
        js<<"],\n\"replies_total\":"<<replyTotal<<",\"reply_mismatches\":"<<replyMismatch;

        // ---------- text: D3DX layout trace and glyph images vs ui11 for every text the D3D9 path drew ----------
        {
            std::map<std::string,ComPtr<ID3DXFont>> dx;std::map<std::string,std::unique_ptr<ui11::GdiFont>> gdi;
            LogSprite ls;check(d3dx.sprite(ref.device.Get(),&ls.real),"trace sprite");
            std::set<std::string> seen;uint64_t italicCjkGap=0,fallbackGlyphs=0,fallbackTraces=0,traces=0,traceMatch=0,quadsTotal=0,quadsMatch=0,glyphs=0,glyphExact=0,calc=0,calcMatch=0,sfMatchD3dx=0;std::string mism,glyphMism,sfList;
            std::set<std::pair<std::string,uint32_t>> glyphSeen;
            check(ref.device->BeginScene(),"trace BeginScene");
            for(const auto& t:drawnTexts){
                const auto& fd=t.font;
                const std::string fk=fd.face+"|"+std::to_string(fd.height)+"|"+std::to_string(fd.weight)+"|"+(fd.italic?"i":"");
                const std::string key=fk+"|"+utf8(t.text)+"|"+std::to_string(t.rect.left)+","+std::to_string(t.rect.top)+","+std::to_string(t.rect.right)+","+std::to_string(t.rect.bottom)+"|"+std::to_string(t.format);
                if(!seen.insert(key).second)continue;
                if(!dx.count(fk)){ComPtr<ID3DXFont> font;check(d3dx.font(ref.device.Get(),fd.height,static_cast<UINT>(fd.width),static_cast<UINT>(fd.weight),static_cast<UINT>(fd.mipLevels),fd.italic,fd.charSet,fd.outputPrecision,fd.quality,fd.pitchAndFamily,fd.face.c_str(),&font),"trace font");dx[fk]=font;gdi[fk]=std::make_unique<ui11::GdiFont>(fd);}
                ls.draws.clear();ls.Begin(D3DXSPRITE_ALPHABLEND);
                RECT rc{t.rect.left,t.rect.top,t.rect.right,t.rect.bottom};dx[fk]->DrawTextW(&ls,t.text.c_str(),-1,&rc,t.format,0xffffffffu);ls.End();
                std::vector<ui11::GlyphQuad> q;gdi[fk]->layout(t.text,t.rect,t.format,q);
                ++traces;size_t same=0;
                const bool fallbackText=std::any_of(t.text.begin(),t.text.end(),[](wchar_t ch){return (ch>=0xd800&&ch<=0xdfff)||(ch>=0x4e00&&ch<=0x9fff)||ch==0x00ad;});
                if(fallbackText)++fallbackTraces;
                if(fallbackText&&fd.italic&&std::any_of(t.text.begin(),t.text.end(),[](wchar_t ch){return ch>=0x4e00&&ch<=0x9fff;}))++italicCjkGap;
                for(size_t i=0;i<std::min(q.size(),ls.draws.size());++i){const auto& a=ls.draws[i];const auto& b=q[i];if(a.x==b.x&&a.y==b.y&&a.w==b.src.right-b.src.left&&a.h==b.src.bottom-b.src.top)++same;}
                quadsTotal+=std::max(q.size(),ls.draws.size());quadsMatch+=same;
                if(same==q.size()&&q.size()==ls.draws.size())++traceMatch;
                else if(mism.size()<6000){
                    mism+="{\"font\":\""+esc(fk)+"\",\"text\":\""+esc(utf8(t.text).substr(0,80))+"\",\"format\":"+std::to_string(t.format)+",\"d3dx\":\"";
                    for(size_t i=0;i<std::min<size_t>(ls.draws.size(),12);++i)mism+=std::to_string(ls.draws[i].x)+","+std::to_string(ls.draws[i].y)+" "+std::to_string(ls.draws[i].w)+"x"+std::to_string(ls.draws[i].h)+"; ";
                    mism+="\",\"ui11\":\"";
                    for(size_t i=0;i<std::min<size_t>(q.size(),12);++i)mism+=std::to_string(q[i].x)+","+std::to_string(q[i].y)+" "+std::to_string(q[i].src.right-q[i].src.left)+"x"+std::to_string(q[i].src.bottom-q[i].src.top)+"; ";
                    mism+="\",\"counts\":["+std::to_string(ls.draws.size())+","+std::to_string(q.size())+"]},\n";
                }
                // glyph images
                for(const auto& gq:q){
                    if((gq.glyph&ui11::kFallbackBit)||!glyphSeen.insert({fk,gq.glyph}).second)continue;   // linked-font clusters: layout + pixels only
                    ++glyphs;ComPtr<IDirect3DTexture9> tex;RECT bb{};POINT ci{};
                    const auto& im=gdi[fk]->glyph(gq.glyph);bool ok=false;
                    if(SUCCEEDED(dx[fk]->GetGlyphData(gq.glyph,&tex,&bb,&ci))&&tex&&bb.right-bb.left==im.width&&bb.bottom-bb.top==im.height&&ci.x==im.cellX&&ci.y==im.cellY){
                        D3DLOCKED_RECT lr{};
                        if(SUCCEEDED(tex->LockRect(0,&lr,nullptr,D3DLOCK_READONLY))){ok=true;
                            for(int y=0;y<im.height&&ok;++y)for(int x=0;x<im.width&&ok;++x){const uint32_t p=reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+x];
                                if((p>>24)!=im.alpha[static_cast<size_t>(y)*im.width+x]||(p&0xffffff)!=0xffffff)ok=false;}
                            tex->UnlockRect(0);}
                    }
                    if(!ok&&fallbackText)++fallbackGlyphs;
                    if(ok)++glyphExact;else if(glyphMism.size()<2000)glyphMism+=fk+" glyph "+std::to_string(gq.glyph)+" d3dx bb "+std::to_string(bb.right-bb.left)+"x"+std::to_string(bb.bottom-bb.top)+" ci "+std::to_string(ci.x)+","+std::to_string(ci.y)+" ui11 "+std::to_string(im.width)+"x"+std::to_string(im.height)+" cell "+std::to_string(im.cellX)+","+std::to_string(im.cellY)+"; ";
                }
                // metrics: D3DX DT_CALCRECT (single line) vs ui11 layout extent, and the Java SFSize (GDI, backend-independent)
                if(seen.size()<=4000){
                    RECT cr{0,0,0,0};const INT ch=dx[fk]->DrawTextW(nullptr,t.text.c_str(),-1,&cr,DT_CALCRECT|DT_SINGLELINE,0xffffffffu);
                    std::vector<ui11::GlyphQuad> q2;int32_t lw=0;const int32_t lh=gdi[fk]->layout(t.text,{0,0,0,0},DT_SINGLELINE|DT_NOCLIP,q2,&lw);
                    ++calc;const bool eq=(cr.right-cr.left)==lw&&ch==lh;if(eq)++calcMatch;
                    // SFJNIUtils measure() mirrored (native/sfjniutils64.cpp, read-only): CreateFontW(..., ANTIALIASED_QUALITY, DEFAULT_PITCH) + DrawTextExW
                    HDC mdc=CreateCompatibleDC(nullptr);const std::wstring face=wide(fd.face);
                    HFONT hf=CreateFontW(fd.height,0,0,0,fd.weight,fd.italic,0,0,DEFAULT_CHARSET,OUT_DEFAULT_PRECIS,CLIP_DEFAULT_PRECIS,ANTIALIASED_QUALITY,DEFAULT_PITCH,face.c_str());
                    HGDIOBJ old=SelectObject(mdc,hf);RECT sr{0,0,0,0};const int sh=DrawTextExW(mdc,const_cast<wchar_t*>(t.text.c_str()),static_cast<int>(t.text.size()),&sr,DT_CALCRECT|DT_NOPREFIX|DT_SINGLELINE,nullptr);
                    SelectObject(mdc,old);DeleteObject(hf);DeleteDC(mdc);
                    const bool sfEq=(sr.right-sr.left)==(cr.right-cr.left)&&sh==ch;if(sfEq)++sfMatchD3dx;
                    if(!sfEq&&sfList.size()<3000)sfList+=esc(fk+" \""+utf8(t.text).substr(0,40)+"\" SFSize "+std::to_string(sr.right-sr.left)+"x"+std::to_string(sh)+" d3dx "+std::to_string(cr.right-cr.left)+"x"+std::to_string(ch)+" ui11 "+std::to_string(lw)+"x"+std::to_string(lh))+"; ";
                }
            }
            ref.device->EndScene();
            js<<",\n\"text\":{\"layouts\":"<<traces<<",\"layouts_identical\":"<<traceMatch<<",\"quads\":"<<quadsTotal<<",\"quads_identical\":"<<quadsMatch<<",\"glyph_images\":"<<glyphs<<",\"glyph_images_identical\":"<<glyphExact
              <<",\"calcrect_compared\":"<<calc<<",\"calcrect_identical_ui11_vs_d3dx\":"<<calcMatch<<",\"sfsize_equal_to_d3dx_calcrect\":"<<sfMatchD3dx<<",\"sfsize_vs_d3dx_differences\":\""<<sfList<<"\",\"glyph_mismatches\":\""<<esc(glyphMism)<<"\",\"layout_mismatches\":[\n"<<(mism.empty()?"":mism.substr(0,mism.size()-2))<<"]}";
            printf("text: layouts %llu identical %llu | quads %llu identical %llu | glyph images %llu identical %llu | calcrect %llu identical %llu | SFSize==D3DX %llu\n",
                static_cast<unsigned long long>(traces),static_cast<unsigned long long>(traceMatch),static_cast<unsigned long long>(quadsTotal),static_cast<unsigned long long>(quadsMatch),
                static_cast<unsigned long long>(glyphs),static_cast<unsigned long long>(glyphExact),static_cast<unsigned long long>(calc),static_cast<unsigned long long>(calcMatch),static_cast<unsigned long long>(sfMatchD3dx));
            if(traceMatch+italicCjkGap<traces||glyphExact!=glyphs||calcMatch!=calc)allPass=false;
        }
        // ---------- texture alpha (0x62e source data) for every UI texture; full A8R8G8B8 for cursors + a sample ----------
        {
            auto b9=ui2d::createD3D9Backend(ref.device.Get(),textureRoot());auto b11=ui11::createDX11Backend(devs[0].d->device(),devs[0].d->context(),textureRoot());
            uint64_t files=0,same=0,argbFiles=0,argbSame=0;uint32_t rgbMax=0;std::string bad;
            for(const auto& e:fs::recursive_directory_iterator(textureRoot()/L"dds"/L"gui")){
                if(!e.is_regular_file())continue;std::string ext=e.path().extension().string();for(auto& c:ext)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));if(ext!=".dds")continue;
                const std::string name="dds/"+fs::relative(e.path(),textureRoot()/L"dds").generic_string();
                ui2d::AlphaImage a,b;std::string ea,eb;const auto ra=b9->readAlpha(name,a,ea),rb=b11->readAlpha(name,b,eb);
                ++files;if(ra==rb&&a.width==b.width&&a.height==b.height&&a.alpha==b.alpha)++same;else if(bad.size()<1500)bad+=name+"; ";
                const bool cursor=name.find("/cursor/")!=std::string::npos;
                if(cursor||files%40==0){
                    std::vector<uint8_t> bytes;{std::ifstream in(e.path(),std::ios::binary);bytes.assign(std::istreambuf_iterator<char>(in),std::istreambuf_iterator<char>());}
                    ComPtr<IDirect3DTexture9> t;D3DXIMAGE_INFO info{};
                    if(SUCCEEDED(d3dx.texture(ref.device.Get(),bytes.data(),static_cast<UINT>(bytes.size()),D3DX_DEFAULT_NONPOW2,D3DX_DEFAULT_NONPOW2,1,0,D3DFMT_A8R8G8B8,D3DPOOL_SCRATCH,D3DX_FILTER_POINT,D3DX_FILTER_NONE,0,&info,nullptr,&t))){
                        uint32_t w=0,h=0;std::vector<uint8_t> px;D3DLOCKED_RECT lr{};
                        if(ui11::decodeLevel0(bytes,w,h,px)&&SUCCEEDED(t->LockRect(0,&lr,nullptr,D3DLOCK_READONLY))){
                            ++argbFiles;bool eq=true;
                            for(uint32_t y=0;y<h;++y)for(uint32_t x=0;x<w*4;++x){const int v=std::abs(int(static_cast<const uint8_t*>(lr.pBits)[y*lr.Pitch+x])-int(px[(static_cast<size_t>(y)*w)*4+x]));if(v){eq=false;rgbMax=std::max<uint32_t>(rgbMax,static_cast<uint32_t>(v));}}
                            t->UnlockRect(0);if(eq)++argbSame;
                        }
                    }
                }
            }
            js<<",\n\"texture_alpha\":{\"files\":"<<files<<",\"identical\":"<<same<<",\"mismatches\":\""<<esc(bad)<<"\",\"argb_files\":"<<argbFiles<<",\"argb_identical\":"<<argbSame<<",\"argb_max_channel_diff\":"<<rgbMax<<"}";
            printf("texture alpha: %llu files, %llu identical | full ARGB (cursors + 1/40 sample): %llu files, %llu identical, max channel diff %u\n",static_cast<unsigned long long>(files),static_cast<unsigned long long>(same),
                static_cast<unsigned long long>(argbFiles),static_cast<unsigned long long>(argbSame),rgbMax);
            if(same!=files)allPass=false;
        }
        js<<",\n\"result\":\""<<(allPass?"PASS":"FAIL")<<"\"}\n";
        std::ofstream(kOut/"ui11_results.json")<<js.str();
        printf("RESULT %s (details %s)\n",allPass?"PASS":"FAIL",(kOut/"ui11_results.json").string().c_str());
        CoUninitialize();
        return allPass?0:2;
    }catch(const std::exception& e){fprintf(stderr,"dfui11_tests failed: %s\n",e.what());return 1;}
}
