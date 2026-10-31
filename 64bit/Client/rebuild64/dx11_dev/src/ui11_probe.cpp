// dfui11_probe: evidence about what D3DX9 (the runtime the live 2D UI loads, System32 d3dx9_39 first) does
// internally, so the DX11 UI path can reproduce it instead of guessing. Hidden window only, never shown.
//   1. ID3DXSprite::Begin(D3DXSPRITE_ALPHABLEND) + Draw + Flush: every render / texture-stage / sampler state,
//      transforms, FVF, shaders and (if lockable) the vertex data D3DX actually submitted.
//   2. ID3DXFont: the HFONT D3DX created (LOGFONTW from its own DC), text metrics, glyph texture format, and a
//      per-glyph comparison of the D3DX glyph texture against GetGlyphOutlineW(GGO_GRAY8_BITMAP) with several
//      level->alpha conversions.
// Output: JSON on stdout.
#include <windows.h>
#include <d3d9.h>
#include <d3dx9.h>
#include <wrl/client.h>
#include <algorithm>
#include <cmath>
#include <xmmintrin.h>
#include <cstdio>
#include <cstring>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>
using Microsoft::WRL::ComPtr;
namespace {
void check(HRESULT hr,const char* what){if(FAILED(hr)){char b[256];snprintf(b,sizeof b,"%s failed 0x%08lx",what,static_cast<unsigned long>(hr));throw std::runtime_error(b);}}
struct D3DX {
    HMODULE m=nullptr;decltype(&D3DXCreateSprite) sprite=nullptr;decltype(&D3DXCreateFontA) font=nullptr;
    D3DX(){m=LoadLibraryExW(L"d3dx9_39.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);if(!m)throw std::runtime_error("d3dx9_39 missing");
        sprite=reinterpret_cast<decltype(sprite)>(GetProcAddress(m,"D3DXCreateSprite"));font=reinterpret_cast<decltype(font)>(GetProcAddress(m,"D3DXCreateFontA"));
        if(!sprite||!font)throw std::runtime_error("d3dx exports");}
};
struct Ref {
    HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target;
    Ref(){
        window=CreateWindowExW(0,L"STATIC",L"DF64 hidden UI probe",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
        if(!window)throw std::runtime_error("window");
        api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("d3d9");
        D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;
        check(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"CreateDevice");
        check(device->CreateRenderTarget(256,256,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"rt");
        check(device->SetRenderTarget(0,target.Get()),"setrt");D3DVIEWPORT9 vp{0,0,256,256,0,1};device->SetViewport(&vp);
    }
    ~Ref(){device.Reset();api.Reset();if(window)DestroyWindow(window);}
};
void spriteProbe(Ref& r,D3DX& x){
    ComPtr<ID3DXSprite> s;check(x.sprite(r.device.Get(),&s),"sprite");
    ComPtr<IDirect3DTexture9> tex;check(r.device->CreateTexture(4,4,1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&tex,nullptr),"tex");
    D3DLOCKED_RECT lr{};tex->LockRect(0,&lr,nullptr,0);for(int y=0;y<4;++y)for(int i=0;i<4;++i)reinterpret_cast<uint32_t*>(static_cast<uint8_t*>(lr.pBits)+y*lr.Pitch)[i]=0x80000000u|(y*64u<<16)|(i*64u);tex->UnlockRect(0);
    // default-state snapshot first (what the UI pass inherits in this harness)
    std::map<int,DWORD> before;for(int i=0;i<=209;++i){DWORD v=0;if(SUCCEEDED(r.device->GetRenderState(static_cast<D3DRENDERSTATETYPE>(i),&v)))before[i]=v;}
    check(r.device->BeginScene(),"begin");
    check(s->Begin(D3DXSPRITE_ALPHABLEND),"sprite begin");
    const D3DXVECTOR3 pos(10.0f,20.0f,0.0f);RECT src{1,1,3,4};
    check(s->Draw(tex.Get(),&src,nullptr,&pos,0xff804020u),"draw");
    check(s->Flush(),"flush");
    printf("\"sprite_states\":{\"render\":{");
    bool first=true;
    for(int i=0;i<=209;++i){DWORD v=0;if(FAILED(r.device->GetRenderState(static_cast<D3DRENDERSTATETYPE>(i),&v)))continue;if(before.count(i)&&before[i]==v)continue;printf("%s\"%d\":%lu",first?"":",",i,static_cast<unsigned long>(v));first=false;}
    printf("},\"tss\":[");
    for(int st=0;st<2;++st){printf("%s{",st?",":"");first=true;for(int i=1;i<=32;++i){DWORD v=0;if(FAILED(r.device->GetTextureStageState(st,static_cast<D3DTEXTURESTAGESTATETYPE>(i),&v)))continue;printf("%s\"%d\":%lu",first?"":",",i,static_cast<unsigned long>(v));first=false;}printf("}");}
    printf("],\"sampler0\":{");first=true;
    for(int i=1;i<=13;++i){DWORD v=0;if(FAILED(r.device->GetSamplerState(0,static_cast<D3DSAMPLERSTATETYPE>(i),&v)))continue;printf("%s\"%d\":%lu",first?"":",",i,static_cast<unsigned long>(v));first=false;}
    printf("},\"transforms\":{");
    const std::pair<const char*,D3DTRANSFORMSTATETYPE> ts[]={{"world",D3DTS_WORLD},{"view",D3DTS_VIEW},{"projection",D3DTS_PROJECTION}};
    for(size_t k=0;k<3;++k){D3DMATRIX m{};r.device->GetTransform(ts[k].second,&m);printf("%s\"%s\":[",k?",":"",ts[k].first);for(int i=0;i<16;++i)printf("%s%.9g",i?",":"",reinterpret_cast<float*>(&m)[i]);printf("]");}
    DWORD fvf=0;r.device->GetFVF(&fvf);ComPtr<IDirect3DVertexShader9> vs;r.device->GetVertexShader(&vs);ComPtr<IDirect3DPixelShader9> ps;r.device->GetPixelShader(&ps);
    ComPtr<IDirect3DVertexDeclaration9> decl;r.device->GetVertexDeclaration(&decl);
    printf("},\"fvf\":%lu,\"vs\":%d,\"ps\":%d,\"decl\":[",static_cast<unsigned long>(fvf),vs?1:0,ps?1:0);
    if(decl){D3DVERTEXELEMENT9 e[MAXD3DDECLLENGTH+1];UINT n=0;decl->GetDeclaration(e,&n);for(UINT i=0;i<n;++i){if(e[i].Stream==0xff)break;printf("%s[%u,%u,%u,%u,%u]",i?",":"",e[i].Stream,e[i].Offset,e[i].Type,e[i].Usage,e[i].UsageIndex);}}
    ComPtr<IDirect3DVertexBuffer9> vb;UINT off=0,stride=0;r.device->GetStreamSource(0,&vb,&off,&stride);
    printf("],\"stream\":{\"vb\":%d,\"offset\":%u,\"stride\":%u,\"data\":[",vb?1:0,off,stride);
    if(vb && stride){D3DVERTEXBUFFER_DESC d{};vb->GetDesc(&d);void* p=nullptr;
        if(SUCCEEDED(vb->Lock(0,0,&p,D3DLOCK_READONLY))&&p){const float* f=reinterpret_cast<const float*>(static_cast<const uint8_t*>(p)+off);const UINT n=std::min<UINT>(4*stride/4,static_cast<UINT>((d.Size-off)/4));for(UINT i=0;i<n;++i)printf("%s%.9g",i?",":"",f[i]);vb->Unlock();}}
    ComPtr<IDirect3DIndexBuffer9> ib;r.device->GetIndices(&ib);
    printf("],\"ib\":%d}},\n",ib?1:0);
    s->End();r.device->EndScene();
}
void fontProbe(Ref& r,D3DX& x,const char* face,int height,int weight,bool italic){
    ComPtr<ID3DXFont> f;check(x.font(r.device.Get(),height,0,static_cast<UINT>(weight),0,italic,0,0,0,0,face,&f),"font");
    HDC dc=f->GetDC();HFONT hf=static_cast<HFONT>(GetCurrentObject(dc,OBJ_FONT));LOGFONTW lf{};GetObjectW(hf,sizeof lf,&lf);
    TEXTMETRICW tm{};GetTextMetricsW(dc,&tm);D3DXFONT_DESCA fd{};f->GetDescA(&fd);
    char faceOut[64]{};WideCharToMultiByte(CP_UTF8,0,lf.lfFaceName,-1,faceOut,64,nullptr,nullptr);
    wchar_t realFace[64]{};GetTextFaceW(dc,64,realFace);char realOut[64]{};WideCharToMultiByte(CP_UTF8,0,realFace,-1,realOut,64,nullptr,nullptr);
    int mapMode=GetMapMode(dc),gm=GetGraphicsMode(dc);
    printf("{\"face\":\"%s\",\"h\":%d,\"w\":%d,\"italic\":%d,\"logfont\":{\"h\":%ld,\"w\":%ld,\"esc\":%ld,\"weight\":%ld,\"italic\":%u,\"charset\":%u,\"outprec\":%u,\"clipprec\":%u,\"quality\":%u,\"pitch\":%u,\"face\":\"%s\"},\"realface\":\"%s\",\"mapmode\":%d,\"gmode\":%d,"
        "\"tm\":{\"height\":%ld,\"ascent\":%ld,\"descent\":%ld,\"internal\":%ld,\"external\":%ld,\"avew\":%ld,\"overhang\":%ld},\"desc\":{\"height\":%d,\"mips\":%u,\"quality\":%u},",
        face,height,weight,italic?1:0,lf.lfHeight,lf.lfWidth,lf.lfEscapement,lf.lfWeight,lf.lfItalic,lf.lfCharSet,lf.lfOutPrecision,lf.lfClipPrecision,lf.lfQuality,lf.lfPitchAndFamily,faceOut,realOut,mapMode,gm,
        tm.tmHeight,tm.tmAscent,tm.tmDescent,tm.tmInternalLeading,tm.tmExternalLeading,tm.tmAveCharWidth,tm.tmOverhang,fd.Height,fd.MipLevels,fd.Quality);
    // glyphs of printable ASCII + a few specials
    std::wstring chars;for(wchar_t c=0x20;c<0x7f;++c)chars+=c;chars+=L"äöüßé©•«»—";
    std::vector<WORD> idx(chars.size());GetGlyphIndicesW(dc,chars.c_str(),static_cast<int>(chars.size()),idx.data(),GGI_MARK_NONEXISTING_GLYPHS);
    const char* conv[]={"v*255/64","(v*255+32)/64","min(255,v*4)","(v*255+63)/64","v*4-(v>>4)"};
    std::vector<long> matches(5,0);std::map<std::string,long> offsets,eto;long etoMatches=0;long glyphs=0,bboxMatch=0,cellMatch=0,rgbWhite=0,texels=0,maxdiff0=0;
    D3DFORMAT fmt=D3DFMT_UNKNOWN;UINT texW=0,texH=0;std::string firstMismatch;
    for(size_t k=0;k<chars.size();++k){
        if(idx[k]==0xffff)continue;
        ComPtr<IDirect3DTexture9> t;RECT bb{};POINT ci{};
        if(FAILED(f->GetGlyphData(idx[k],&t,&bb,&ci))||!t)continue;
        D3DSURFACE_DESC sd{};t->GetLevelDesc(0,&sd);fmt=sd.Format;texW=sd.Width;texH=sd.Height;
        GLYPHMETRICS gmx{};const MAT2 mat{{0,1},{0,0},{0,0},{0,1}};
        const DWORD need=GetGlyphOutlineW(dc,idx[k],GGO_GRAY8_BITMAP|GGO_GLYPH_INDEX,&gmx,0,nullptr,&mat);
        std::vector<uint8_t> g(need==GDI_ERROR?0:need);if(need && need!=GDI_ERROR)GetGlyphOutlineW(dc,idx[k],GGO_GRAY8_BITMAP|GGO_GLYPH_INDEX,&gmx,need,g.data(),&mat);
        ++glyphs;
        const long bw=bb.right-bb.left,bh=bb.bottom-bb.top;
        if(bw==static_cast<long>(gmx.gmBlackBoxX)&&bh==static_cast<long>(gmx.gmBlackBoxY))++bboxMatch;
        if(k<3||chars[k]==L'A'||chars[k]==L'g')printf("\"g%u\":{\"bb\":[%ld,%ld,%ld,%ld],\"ci\":[%ld,%ld],\"gm\":[%u,%u,%ld,%ld,%d,%d],\"tex\":[%u,%u]},",
            static_cast<unsigned>(chars[k]),bb.left,bb.top,bb.right,bb.bottom,ci.x,ci.y,gmx.gmBlackBoxX,gmx.gmBlackBoxY,gmx.gmptGlyphOrigin.x,gmx.gmptGlyphOrigin.y,gmx.gmCellIncX,gmx.gmCellIncY,sd.Width,sd.Height);
        if(ci.x==gmx.gmptGlyphOrigin.x && ci.y==tm.tmAscent-gmx.gmptGlyphOrigin.y)++cellMatch;
        D3DLOCKED_RECT lr{};if(FAILED(t->LockRect(0,&lr,nullptr,D3DLOCK_READONLY)))continue;
        std::vector<uint32_t> A(static_cast<size_t>(bw*bh));
        for(long y=0;y<bh;++y)for(long xx=0;xx<bw;++xx){const uint32_t p=reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+xx];A[y*bw+xx]=p>>24;if((p&0xffffff)==0xffffff)++rgbWhite;++texels;}
        t->UnlockRect(0);
        const UINT pitch=(gmx.gmBlackBoxX+3)&~3u;
        // candidate 1: GGO_GRAY8 bitmap at offset (ox,oy) inside the black box, level conversion q
        bool found=false;
        for(int q=0;q<5 && !found;++q)for(int oy=-3;oy<=3 && !found;++oy)for(int ox=-3;ox<=3 && !found;++ox){
            bool ok=true;
            for(long y=0;y<bh && ok;++y)for(long xx=0;xx<bw && ok;++xx){
                const long gx=xx-ox,gy=y-oy;uint32_t v=0;
                if(!g.empty() && gx>=0 && gy>=0 && gx<static_cast<long>(gmx.gmBlackBoxX) && gy<static_cast<long>(gmx.gmBlackBoxY))v=g[gy*pitch+gx];
                const uint32_t c[5]={v*255/64,(v*255+32)/64,std::min(255u,v*4),(v*255+63)/64,v*4-(v>>4)};
                if(c[q]!=A[y*bw+xx])ok=false;
            }
            if(ok){found=true;++matches[q];offsets[std::to_string(ox)+","+std::to_string(oy)]++;}
        }
        if(!found && firstMismatch.empty()){firstMismatch="char "+std::to_string(static_cast<unsigned>(chars[k]))+" d3dx:";for(long i=0;i<bw*bh && i<64;++i)firstMismatch+=std::to_string(A[i])+(i%bw==bw-1?"|":" ");
            firstMismatch+=" gray8("+std::to_string(gmx.gmBlackBoxX)+"x"+std::to_string(gmx.gmBlackBoxY)+"):";for(UINT y=0;y<gmx.gmBlackBoxY && y<6;++y){for(UINT xx=0;xx<gmx.gmBlackBoxX;++xx)firstMismatch+=std::to_string(g.empty()?0:g[y*pitch+xx])+" ";firstMismatch+="|";}}
        // candidate 2: ExtTextOutW(ETO_GLYPH_INDEX) white on black into a 32bpp DIB, channel G, any alignment
        {
            BITMAPINFO bi{};bi.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);bi.bmiHeader.biWidth=96;bi.bmiHeader.biHeight=-96;bi.bmiHeader.biPlanes=1;bi.bmiHeader.biBitCount=32;
            void* bits=nullptr;HDC mdc=CreateCompatibleDC(nullptr);HBITMAP bmp=CreateDIBSection(mdc,&bi,DIB_RGB_COLORS,&bits,nullptr,0);HGDIOBJ ob=SelectObject(mdc,bmp);HGDIOBJ of=SelectObject(mdc,hf);
            std::memset(bits,0,96*96*4);SetTextColor(mdc,RGB(255,255,255));SetBkMode(mdc,TRANSPARENT);SetTextAlign(mdc,TA_TOP|TA_LEFT);
            const WORD gi=idx[k];ExtTextOutW(mdc,32,32,ETO_GLYPH_INDEX,nullptr,reinterpret_cast<LPCWSTR>(&gi),1,nullptr);GdiFlush();
            const auto* px=static_cast<const uint32_t*>(bits);bool ok2=false;
            for(int oy=0;oy+bh<=96 && !ok2;++oy)for(int ox=0;ox+bw<=96 && !ok2;++ox){
                bool ok=true;for(long y=0;y<bh && ok;++y)for(long xx=0;xx<bw && ok;++xx)if(((px[(oy+y)*96+ox+xx]>>8)&0xff)!=A[y*bw+xx])ok=false;
                if(ok){ok2=true;eto[std::to_string(ox-32)+","+std::to_string(oy-32)]++;}
            }
            if(ok2)++etoMatches;
            SelectObject(mdc,of);SelectObject(mdc,ob);DeleteObject(bmp);DeleteDC(mdc);
        }
    }
    printf("\"format\":%u,\"tex\":[%u,%u],\"glyphs\":%ld,\"bbox_match\":%ld,\"cellinc_is_origin\":%ld,\"texels\":%ld,\"rgb_white\":%ld,\"maxdiff_conv0\":%ld,\"first_mismatch\":\"%s\",\"conv\":{",
        static_cast<unsigned>(fmt),texW,texH,glyphs,bboxMatch,cellMatch,texels,rgbWhite,maxdiff0,firstMismatch.c_str());
    for(int q=0;q<5;++q)printf("%s\"%s\":%ld",q?",":"",conv[q],matches[q]);
    printf("},\"gray8_offsets\":{");bool f1=true;for(const auto& [k2,v2]:offsets){printf("%s\"%s\":%ld",f1?"":",",k2.c_str(),v2);f1=false;}
    printf("},\"exttextout_matches\":%ld,\"exttextout_offsets\":{",etoMatches);f1=true;for(const auto& [k2,v2]:eto){printf("%s\"%s\":%ld",f1?"":",",k2.c_str(),v2);f1=false;}
    printf("}}");
}
// Records every Draw D3DX's font makes through the sprite it is given (forwarded to the real sprite).
struct LogSprite final : ID3DXSprite {
    ComPtr<ID3DXSprite> real;ULONG refs=1;std::string log;std::map<IDirect3DTexture9*,int> ids;int calls=0;
    STDMETHOD(QueryInterface)(REFIID iid,LPVOID* ppv)override{if(iid==IID_IUnknown){*ppv=this;AddRef();return S_OK;}*ppv=nullptr;return E_NOINTERFACE;}
    STDMETHOD_(ULONG,AddRef)()override{return ++refs;}
    STDMETHOD_(ULONG,Release)()override{return --refs;}
    STDMETHOD(GetDevice)(LPDIRECT3DDEVICE9* d)override{log+="[GetDevice]";return real->GetDevice(d);}
    STDMETHOD(GetTransform)(D3DXMATRIX* m)override{log+="[GetTransform]";return real->GetTransform(m);}
    STDMETHOD(SetTransform)(CONST D3DXMATRIX* m)override{log+="[SetTransform]";return real->SetTransform(m);}
    STDMETHOD(SetWorldViewRH)(CONST D3DXMATRIX* a,CONST D3DXMATRIX* b)override{return real->SetWorldViewRH(a,b);}
    STDMETHOD(SetWorldViewLH)(CONST D3DXMATRIX* a,CONST D3DXMATRIX* b)override{return real->SetWorldViewLH(a,b);}
    STDMETHOD(Begin)(DWORD f)override{log+="[Begin "+std::to_string(f)+"]";return real->Begin(f);}
    STDMETHOD(Draw)(LPDIRECT3DTEXTURE9 t,CONST RECT* r,CONST D3DXVECTOR3* c,CONST D3DXVECTOR3* p,D3DCOLOR col)override{
        char b[200];const int id=ids.emplace(t,static_cast<int>(ids.size())).first->second;++calls;
        snprintf(b,sizeof b,"(t%d src=%ld,%ld,%ld,%ld c=%s p=%s col=%08lx)",id,r?r->left:-1,r?r->top:-1,r?r->right:-1,r?r->bottom:-1,
            c?(std::to_string(c->x)+","+std::to_string(c->y)).c_str():"null",p?(std::to_string(p->x)+","+std::to_string(p->y)+","+std::to_string(p->z)).c_str():"null",static_cast<unsigned long>(col));
        log+=b;return real->Draw(t,r,c,p,col);}
    STDMETHOD(Flush)()override{log+="[Flush]";return real->Flush();}
    STDMETHOD(End)()override{log+="[End]";return real->End();}
    STDMETHOD(OnLostDevice)()override{return real->OnLostDevice();}
    STDMETHOD(OnResetDevice)()override{return real->OnResetDevice();}
};
// Exact recipe checks: (1) glyph texels == ExtTextOutW at pen (64,64) shifted by the D3DX cell offset; (2) D3DX pen
// positions (DT_NOCLIP, top-left of each drawn glyph minus its cell offset) vs GetCharacterPlacementW with / without
// GCP_USEKERNING and Uniscribe-free sum of GetCharABCWidthsI advances.
void recipeProbe(Ref& r,D3DX& x,const char* face,int height,int weight,bool italic,bool firstFont){
    ComPtr<ID3DXFont> f;check(x.font(r.device.Get(),height,0,static_cast<UINT>(weight),0,italic,0,0,0,0,face,&f),"font");
    HDC dc=f->GetDC();HFONT hf=static_cast<HFONT>(GetCurrentObject(dc,OBJ_FONT));TEXTMETRICW tm{};GetTextMetricsW(dc,&tm);
    std::wstring chars;for(wchar_t c=0x21;c<0x7f;++c)chars+=c;chars+=L"\u00e4\u00f6\u00fc\u00df\u00e9\u00a9\u2022\u00ab\u00bb\u2014\u00c4\u00d6";
    std::vector<WORD> idx(chars.size());GetGlyphIndicesW(dc,chars.c_str(),static_cast<int>(chars.size()),idx.data(),GGI_MARK_NONEXISTING_GLYPHS);
    BITMAPINFO bi{};bi.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);bi.bmiHeader.biWidth=160;bi.bmiHeader.biHeight=-160;bi.bmiHeader.biPlanes=1;bi.bmiHeader.biBitCount=32;
    void* bits=nullptr;HDC mdc=CreateCompatibleDC(nullptr);HBITMAP bmp=CreateDIBSection(mdc,&bi,DIB_RGB_COLORS,&bits,nullptr,0);HGDIOBJ ob=SelectObject(mdc,bmp);HGDIOBJ of=SelectObject(mdc,hf);
    SetTextColor(mdc,RGB(255,255,255));SetBkMode(mdc,TRANSPARENT);SetTextAlign(mdc,TA_TOP|TA_LEFT|TA_NOUPDATECP);
    long exact=0,cropped=0,other=0;std::string rows;
    for(size_t k=0;k<chars.size();++k){
        if(idx[k]==0xffff)continue;
        ComPtr<IDirect3DTexture9> t;RECT bb{};POINT ci{};if(FAILED(f->GetGlyphData(idx[k],&t,&bb,&ci))||!t)continue;
        GLYPHMETRICS gm{};const MAT2 mat{{0,1},{0,0},{0,0},{0,1}};GetGlyphOutlineW(dc,idx[k],GGO_METRICS|GGO_GLYPH_INDEX,&gm,0,nullptr,&mat);
        ABC abc{};GetCharABCWidthsI(dc,idx[k],1,nullptr,&abc);
        std::memset(bits,0,160*160*4);const WORD gi=idx[k];ExtTextOutW(mdc,64,64,ETO_GLYPH_INDEX,nullptr,reinterpret_cast<LPCWSTR>(&gi),1,nullptr);GdiFlush();
        const auto* px=static_cast<const uint32_t*>(bits);
        D3DLOCKED_RECT lr{};t->LockRect(0,&lr,nullptr,D3DLOCK_READONLY);
        bool ok=true;long inkInside=0,inkTotal=0;
        for(long y=0;y<bb.bottom-bb.top;++y)for(long xx=0;xx<bb.right-bb.left;++xx){
            const uint32_t a=reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+xx]>>24;
            const uint32_t e=(px[(64+ci.y+y)*160+64+ci.x+xx]>>8)&0xff;if(e)++inkInside;if(a!=e)ok=false;}
        std::string best;long diffs=0;
        if(!ok){
            for(long y=0;y<bb.bottom-bb.top;++y)for(long xx=0;xx<bb.right-bb.left;++xx){const uint32_t a=reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+xx]>>24;if(a!=((px[(64+ci.y+y)*160+64+ci.x+xx]>>8)&0xff))++diffs;}
            for(int oy=-3;oy<=3;++oy)for(int ox=-3;ox<=3;++ox){bool m=true;
                for(long y=0;y<bb.bottom-bb.top && m;++y)for(long xx=0;xx<bb.right-bb.left && m;++xx){const uint32_t a=reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+xx]>>24;if(a!=((px[(64+ci.y+y+oy)*160+64+ci.x+xx+ox]>>8)&0xff))m=false;}
                if(m)best+=std::to_string(ox)+"/"+std::to_string(oy)+" ";}
            if(rows.size()<6000){rows+="{d3dx ";for(long y=0;y<bb.bottom-bb.top;++y){for(long xx=0;xx<bb.right-bb.left;++xx)rows+=std::to_string(reinterpret_cast<const uint32_t*>(static_cast<const uint8_t*>(lr.pBits)+(bb.top+y)*lr.Pitch)[bb.left+xx]>>24)+" ";rows+="|";}
                rows+=" eto ";for(long y=-1;y<=bb.bottom-bb.top;++y){for(long xx=-2;xx<=bb.right-bb.left+1;++xx)rows+=std::to_string((px[(64+ci.y+y)*160+64+ci.x+xx]>>8)&0xff)+" ";rows+="|";}rows+="}";}
        }
        t->UnlockRect(0);
        for(int i=0;i<160*160;++i)if((px[i]>>8)&0xff)++inkTotal;
        if(ok&&inkInside==inkTotal)++exact;else if(ok)++cropped;else ++other;
        if(firstFont||!ok||inkInside!=inkTotal){char b[512];snprintf(b,sizeof b,"%u:bb%ldx%ld ci%ld,%ld gm%ux%u o%ld,%ld inc%d abc%d,%u,%d ok%d ink%ld/%ld diffs%ld best[%s];",static_cast<unsigned>(chars[k]),bb.right-bb.left,bb.bottom-bb.top,ci.x,ci.y,
            gm.gmBlackBoxX,gm.gmBlackBoxY,gm.gmptGlyphOrigin.x,gm.gmptGlyphOrigin.y,gm.gmCellIncX,abc.abcA,abc.abcB,abc.abcC,ok?1:0,inkInside,inkTotal,diffs,best.c_str());rows+=b;}
    }
    SelectObject(mdc,of);SelectObject(mdc,ob);DeleteObject(bmp);DeleteDC(mdc);
    // pens
    LogSprite ls;check(x.sprite(r.device.Get(),&ls.real),"sprite");
    const wchar_t* strings[]={L"AV To fi",L"Damage: 100 / 100",L"WAVE yo Ty LT",L"\u00c4rger \u00fcber F\u00fc\u00dfe",L"[Guild] the owner: hello, world!"};
    long penMatch[3]={0,0,0},penTotal=0;std::string penLog;
    for(const wchar_t* str:strings){
        ls.log.clear();ls.Begin(D3DXSPRITE_ALPHABLEND);ls.log.clear();ls.calls=0;
        RECT rc{0,0,1000,100};f->DrawTextW(&ls,str,-1,&rc,DT_NOCLIP,0xffffffffu);ls.End();
        // parse TLs
        std::vector<long> tl;size_t pos=0;
        while((pos=ls.log.find(" c=",pos))!=std::string::npos){float cx=0,cy=0,px2=0,py=0;sscanf_s(ls.log.c_str()+pos," c=%f,%f p=%f,%f",&cx,&cy,&px2,&py);tl.push_back(std::lround(px2-cx));pos+=2;}
        const int n=static_cast<int>(wcslen(str));std::vector<WORD> gi(n);GetGlyphIndicesW(dc,str,n,gi.data(),0);
        // candidates
        std::vector<std::vector<long>> pens(3,std::vector<long>(n,0));
        for(int m=0;m<2;++m){std::vector<int> dx(n);std::vector<wchar_t> glyphs(n);GCP_RESULTSW res{};res.lStructSize=sizeof res;res.lpDx=dx.data();res.lpGlyphs=glyphs.data();res.nGlyphs=n;
            GetCharacterPlacementW(dc,str,n,0,&res,m==0?GCP_USEKERNING:0);long a=0;for(int i=0;i<n;++i){pens[m][i]=a;a+=dx[i];}}
        {long a=0;for(int i=0;i<n;++i){ABC abc{};GetCharABCWidthsI(dc,gi[i],1,nullptr,&abc);pens[2][i]=a;a+=abc.abcA+static_cast<long>(abc.abcB)+abc.abcC;}}
        // predicted TL of drawn glyphs (non-empty)
        std::vector<std::vector<long>> pred(3);
        for(int i=0;i<n;++i){ComPtr<IDirect3DTexture9> t;RECT bb{};POINT ci{};f->GetGlyphData(gi[i],&t,&bb,&ci);if(bb.right<=bb.left||bb.bottom<=bb.top||str[i]==L' ')continue;for(int m=0;m<3;++m)pred[m].push_back(pens[m][i]+ci.x);}
        penTotal+=static_cast<long>(tl.size());
        for(int m=0;m<3;++m){if(pred[m].size()!=tl.size())continue;for(size_t i=0;i<tl.size();++i)if(pred[m][i]==tl[i])++penMatch[m];}
        penLog+="[";for(long v:tl)penLog+=std::to_string(v)+" ";penLog+="| kern:";for(long v:pred[0])penLog+=std::to_string(v)+" ";penLog+="| nokern:";for(long v:pred[1])penLog+=std::to_string(v)+" ";penLog+="]";
    }
    printf("{\"face\":\"%s\",\"h\":%d,\"italic\":%d,\"eto_exact\":%ld,\"eto_cropped\":%ld,\"eto_other\":%ld,\"pen_total\":%ld,\"pen_kern\":%ld,\"pen_nokern\":%ld,\"pen_abc\":%ld,\"pens\":\"%s\",\"rows\":\"%s\"}",
        face,height,italic?1:0,exact,cropped,other,penTotal,penMatch[0],penMatch[1],penMatch[2],penLog.c_str(),rows.c_str());
}
// Sweeps for the D3DX layout rules that the first paired run left open (vertical centring with negative room,
// word-break fit rule, characters missing from the font).
void sweepProbe(Ref& r,D3DX& x){
    ComPtr<ID3DXFont> f;check(x.font(r.device.Get(),-12,0,700,0,FALSE,0,0,0,0,"Segoe UI",&f),"font");
    LogSprite ls;check(x.sprite(r.device.Get(),&ls.real),"sprite");
    auto firstY=[&](const wchar_t* s,RECT rc,DWORD fmt,int& ret)->std::string{ls.log.clear();ls.Begin(D3DXSPRITE_ALPHABLEND);ls.log.clear();ret=f->DrawTextW(&ls,s,-1,&rc,fmt,0xffffffffu);ls.End();
        std::string o;size_t pos=0;while((pos=ls.log.find(" c=",pos))!=std::string::npos){float cx=0,cy=0,px=0,py=0;sscanf_s(ls.log.c_str()+pos," c=%f,%f p=%f,%f",&cx,&cy,&px,&py);o+=std::to_string(std::lround(px-cx))+","+std::to_string(std::lround(py-cy))+" ";pos+=3;}return o;};
    r.device->BeginScene();
    printf("\"vcenter\":[");bool first=true;
    const DWORD fmts[]={DT_VCENTER,DT_VCENTER|DT_SINGLELINE,DT_BOTTOM,DT_BOTTOM|DT_SINGLELINE,DT_VCENTER|DT_NOCLIP,DT_VCENTER|DT_SINGLELINE|DT_NOCLIP};
    for(DWORD fm:fmts)for(const wchar_t* s:{L"1",L"1\n1"})for(int h=4;h<=40;h+=1){int ret=0;const std::string t=firstY(s,RECT{0,100,40,100+h},fm|DT_NOCLIP,ret);printf("%s\"f%lu %s h%d ret%d: %s\"",first?"":",",static_cast<unsigned long>(fm),s[1]?"2l":"1l",h,ret,t.c_str());first=false;}
    printf("],\n\"wrap\":[");first=true;
    for(int w=20;w<=140;w+=1){int ret=0;const std::string t=firstY(L"one two three four",RECT{0,0,w,200},DT_WORDBREAK|DT_NOCLIP,ret);printf("%s\"w%d ret%d: %s\"",first?"":",",w,ret,t.c_str());first=false;}
    for(int w=2;w<=60;w+=2){int ret=0;const std::string t=firstY(L"abcdefghijkl mn",RECT{0,0,w,200},DT_WORDBREAK|DT_NOCLIP,ret);printf(",\"long w%d ret%d: %s\"",w,ret,t.c_str());}
    {int ret=0;const std::string t=firstY(L"a  b   c    d",RECT{0,0,20,200},DT_WORDBREAK|DT_NOCLIP,ret);printf(",\"spaces ret%d: %s\"",ret,t.c_str());}
    printf("],\n\"missing\":[");
    ComPtr<ID3DXFont> times;check(x.font(r.device.Get(),-19,0,800,0,FALSE,0,0,0,0,"Times",&times),"times");
    first=true;for(const wchar_t* s:{L"a\U0001F600b",L"a\u4e2db",L"a\tb",L"a\u00adb",L"a\u200bb"}){for(int k=0;k<2;++k){ID3DXFont* ff=k?times.Get():f.Get();ls.log.clear();ls.Begin(D3DXSPRITE_ALPHABLEND);ls.log.clear();RECT rc{0,0,400,40};ff->DrawTextW(&ls,s,-1,&rc,DT_NOCLIP,0xffffffffu);ls.End();
        printf("%s\"%s %s\"",first?"":",",k?"times":"segoe",ls.log.c_str());first=false;}}
    printf("],\n");
    r.device->EndScene();
}
// The HUD sprite that differs by 1 (gui/background/transition.dds, src 0,0,514,519, scale 0.359/0.129 at 1005,580):
// D3DX's submitted vertices vs the ui11 CPU transform.
void vbProbe(Ref& r,D3DX& x){
    ComPtr<ID3DXSprite> s;check(x.sprite(r.device.Get(),&s),"sprite");
    ComPtr<IDirect3DTexture9> tex;check(r.device->CreateTexture(512,512,1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&tex,nullptr),"tex");
    r.device->BeginScene();s->Begin(D3DXSPRITE_ALPHABLEND);
    const float sx=0.359f,sy=0.129f;D3DXMATRIX m(sx,0,0,0, 0,sy,0,0, 0,0,1,0, 1005,580,0,1);
    s->SetTransform(&m);RECT src{0,0,514,519};s->Draw(tex.Get(),&src,nullptr,nullptr,0xffffffffu);s->Flush();
    ComPtr<IDirect3DVertexBuffer9> vb;UINT off=0,stride=0;r.device->GetStreamSource(0,&vb,&off,&stride);
    printf("\"vb_transition\":{\"d3dx\":[");
    if(vb){void* p=nullptr;if(SUCCEEDED(vb->Lock(0,0,&p,D3DLOCK_READONLY))&&p){const float* f=reinterpret_cast<const float*>(static_cast<const uint8_t*>(p)+off);for(UINT i=0;i<24;++i)if(i%6!=3&&i%6!=2)printf("%s%.9g",i?",":"",f[i]);vb->Unlock();}}
    printf("],\"ui11\":[");
    const float cx[4]={0,0,514,514},cy[4]={0,519,0,519};
    for(int i=0;i<4;++i){const float tx=cx[i]*sx+cy[i]*0.0f+1005.0f,ty=cx[i]*0.0f+cy[i]*sy+580.0f,tw=cx[i]*0.0f+cy[i]*0.0f+1.0f;
        const float rr=_mm_cvtss_f32(_mm_rcp_ss(_mm_set_ss(tw)));const float rn=rr*(2.0f-tw*rr);printf("%s%.9g,%.9g,%.9g,%.9g",i?",":"",tx*rn,ty*rn,cx[i]/512.0f,cy[i]/512.0f);}
    printf("]},\n");
    s->End();r.device->EndScene();
}
void layoutProbe(Ref& r,D3DX& x){
    ComPtr<ID3DXFont> f;check(x.font(r.device.Get(),-12,0,800,0,FALSE,0,0,0,0,"Arial",&f),"font");
    LogSprite ls;check(x.sprite(r.device.Get(),&ls.real),"sprite");
    struct T{const wchar_t* s;RECT rc;DWORD fmt;} tests[]={{L"AV To",{10,10,200,40},0},{L"Hi!",{10,10,20,14},0},{L"Hi!",{10,10,20,14},DT_NOCLIP},{L"one two three four",{0,0,50,100},DT_WORDBREAK},
        {L"A&B",{0,0,100,20},0},{L"ab\ncd",{0,0,100,40},0},{L"x",{0,0,40,40},DT_CENTER|DT_VCENTER|DT_SINGLELINE},{L"\u00e9\u2022",{0,0,100,20},0},{L"a\tb",{0,0,100,20},0}};
    r.device->BeginScene();
    printf("\"layout\":[");
    for(size_t i=0;i<sizeof(tests)/sizeof(tests[0]);++i){
        ls.log.clear();ls.calls=0;ls.Begin(D3DXSPRITE_ALPHABLEND);ls.log.clear();
        RECT rc=tests[i].rc;const INT h=f->DrawTextW(&ls,tests[i].s,-1,&rc,tests[i].fmt,0xffffffffu);
        RECT calc=tests[i].rc;const INT hc=f->DrawTextW(nullptr,tests[i].s,-1,&calc,tests[i].fmt|DT_CALCRECT,0xffffffffu);
        ls.End();
        printf("%s{\"i\":%zu,\"ret\":%d,\"calc\":[%ld,%ld,%ld,%ld,%d],\"log\":\"%s\"}",i?",\n":"",i,h,calc.left,calc.top,calc.right,calc.bottom,hc,ls.log.c_str());
    }
    printf("],\n");
    // sprite transform: CPU-transformed vertices or world matrix? + does sampler WRAP set after Begin survive Flush?
    ComPtr<ID3DXSprite> s;check(x.sprite(r.device.Get(),&s),"sprite2");
    ComPtr<IDirect3DTexture9> tex;check(r.device->CreateTexture(4,4,1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&tex,nullptr),"tex");
    s->Begin(D3DXSPRITE_ALPHABLEND);
    r.device->SetSamplerState(0,D3DSAMP_ADDRESSU,D3DTADDRESS_WRAP);r.device->SetSamplerState(0,D3DSAMP_ADDRESSV,D3DTADDRESS_WRAP);
    D3DXMATRIX m;const float c=std::cos(0.3f),sn=std::sin(0.3f);
    m=D3DXMATRIX(c,sn,0,0, -sn,c,0,0, 0,0,1,0, 50,60,0,1);
    s->SetTransform(&m);s->Draw(tex.Get(),nullptr,nullptr,nullptr,0xffffffffu);s->Flush();
    DWORD au=0,av=0;r.device->GetSamplerState(0,D3DSAMP_ADDRESSU,&au);r.device->GetSamplerState(0,D3DSAMP_ADDRESSV,&av);
    D3DMATRIX w{};r.device->GetTransform(D3DTS_WORLD,&w);
    ComPtr<IDirect3DVertexBuffer9> vb;UINT off=0,stride=0;r.device->GetStreamSource(0,&vb,&off,&stride);
    printf("\"rotate\":{\"addressU_after_flush\":%lu,\"addressV_after_flush\":%lu,\"world\":[",static_cast<unsigned long>(au),static_cast<unsigned long>(av));
    for(int i=0;i<16;++i)printf("%s%.9g",i?",":"",reinterpret_cast<float*>(&w)[i]);
    printf("],\"data\":[");
    if(vb){void* p=nullptr;if(SUCCEEDED(vb->Lock(0,0,&p,D3DLOCK_READONLY))&&p){const float* fl=reinterpret_cast<const float*>(static_cast<const uint8_t*>(p)+off);for(UINT i=0;i<24;++i)if(i%6!=3)printf("%s%.9g",i?",":"",fl[i]);vb->Unlock();}}
    printf("],\"expected_cpu\":[");
    const float cx[4]={0,0,4,4},cy[4]={0,4,0,4};
    for(int i=0;i<4;++i)printf("%s%.9g,%.9g",i?",":"",cx[i]*c+cy[i]*(-sn)+50,cx[i]*sn+cy[i]*c+60);
    printf("]},\n");
    s->End();
    r.device->EndScene();
}
}
int main(){
    try{
        D3DX x;Ref r;
        D3DADAPTER_IDENTIFIER9 id{};r.api->GetAdapterIdentifier(0,0,&id);
        printf("{\"adapter\":\"%s\",",id.Description);
        spriteProbe(r,x);
        layoutProbe(r,x);
        sweepProbe(r,x);
        vbProbe(r,x);
        printf("\"fonts\":[");
        struct F{const char* face;int h,w;bool it;} fonts[]={{"Arial",-12,800,false},{"Tahoma",-11,800,false},{"Times",-19,800,false},{"Segoe UI",-13,700,false},{"Segoe UI",-20,700,false},{"Helvetica",-16,400,false},{"Arial",-32,400,true}};
        bool first=true;for(const auto& f:fonts){printf("%s",first?"":",\n");first=false;fontProbe(r,x,f.face,f.h,f.w,f.it);}
        printf("],\n\"recipe\":[");first=true;
        for(const auto& f:fonts){printf("%s",first?"":",\n");recipeProbe(r,x,f.face,f.h,f.w,f.it,first);first=false;}
        printf("]}\n");
        return 0;
    }catch(const std::exception& e){fprintf(stderr,"probe failed: %s\n",e.what());return 1;}
}
