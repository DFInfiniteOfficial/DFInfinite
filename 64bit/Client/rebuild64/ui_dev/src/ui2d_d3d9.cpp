#include "ui2d_d3d9.hpp"
#include "graphics.hpp"      // existing D3D9 backend: uploadTexture(device, Texture)
#include "texture.hpp"
#include "asset_io.hpp"
#include "mw_core.hpp"
#include <d3dx9.h>
#include <wrl/client.h>
#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstring>
#include <map>
#include <set>
namespace df64::ui2d {
namespace {
using Microsoft::WRL::ComPtr;
std::filesystem::path ownDirectory(){
    HMODULE self=nullptr;
    if(!GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS|GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,reinterpret_cast<LPCWSTR>(&ownDirectory),&self))return {};
    std::wstring buffer(MAX_PATH,L'\0');
    const DWORD n=GetModuleFileNameW(self,buffer.data(),static_cast<DWORD>(buffer.size()));
    if(!n || n>=buffer.size())return {};
    buffer.resize(n);return std::filesystem::path(buffer).parent_path();
}
struct D3DXRuntime {
    HMODULE module=nullptr;std::wstring name;
    decltype(&D3DXCreateSprite) createSprite=nullptr;
    decltype(&D3DXCreateFontA) createFont=nullptr;
    decltype(&D3DXCreateTextureFromFileInMemoryEx) createTextureFromMemory=nullptr;
    D3DXRuntime(){
        struct Candidate {std::wstring path;DWORD flags;};
        std::vector<Candidate> candidates{{L"d3dx9_39.dll",LOAD_LIBRARY_SEARCH_SYSTEM32}};
        if(const auto dir=ownDirectory();!dir.empty())candidates.push_back({(dir/L"D3DX9_43.dll").wstring(),LOAD_WITH_ALTERED_SEARCH_PATH});
        candidates.push_back({L"d3dx9_43.dll",LOAD_LIBRARY_SEARCH_SYSTEM32});
        for(const auto& c:candidates){
            if(c.flags==LOAD_WITH_ALTERED_SEARCH_PATH && !std::filesystem::exists(c.path))continue;
            HMODULE h=LoadLibraryExW(c.path.c_str(),nullptr,c.flags);
            if(!h)continue;
            createSprite=reinterpret_cast<decltype(createSprite)>(GetProcAddress(h,"D3DXCreateSprite"));
            createFont=reinterpret_cast<decltype(createFont)>(GetProcAddress(h,"D3DXCreateFontA"));
            createTextureFromMemory=reinterpret_cast<decltype(createTextureFromMemory)>(GetProcAddress(h,"D3DXCreateTextureFromFileInMemoryEx"));
            if(createSprite && createFont && createTextureFromMemory){module=h;name=c.path;return;}
            FreeLibrary(h);createSprite=nullptr;createFont=nullptr;createTextureFromMemory=nullptr;
        }
        throw std::runtime_error("no D3DX9 runtime (d3dx9_39 / D3DX9_43) for the 2D layer");
    }
    ~D3DXRuntime(){if(module)FreeLibrary(module);}
    D3DXRuntime(const D3DXRuntime&)=delete;D3DXRuntime& operator=(const D3DXRuntime&)=delete;
};
std::string normalise(const std::string& name){   // 01253010 name normalisation [I: case-insensitive, either slash]
    std::string k=name;
    for(auto& ch:k){ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));if(ch=='\\')ch='/';}
    return k;
}
using Mat=std::array<float,16>;   // row-major, row vectors (D3DX convention)
Mat mul(const Mat& a,const Mat& b){Mat r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){float s=0;for(int k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
Mat identity(){return Mat{1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};}
Mat scaling(float x,float y){Mat m=identity();m[0]=x;m[5]=y;return m;}
Mat translation(float x,float y,float z){Mat m=identity();m[12]=x;m[13]=y;m[14]=z;return m;}
Mat rotationZ(float a){const float c=std::cos(a),s=std::sin(a);Mat m=identity();m[0]=c;m[1]=s;m[4]=-s;m[5]=c;return m;}   // D3DXMatrixRotationZ
D3DXMATRIX toD3DX(const Mat& m){D3DXMATRIX d;for(int i=0;i<4;++i)for(int j=0;j<4;++j)d.m[i][j]=m[i*4+j];return d;}
RECT win(const RectI& r){return RECT{r.left,r.top,r.right,r.bottom};}

class D3D9Backend final : public Backend {
public:
    D3D9Backend(IDirect3DDevice9* device,std::filesystem::path root):device_(device),root_(std::move(root)){
        if(!device_)throw std::runtime_error("2D layer: no D3D9 device");
        if(FAILED(d3dx_.createSprite(device_.Get(),&sprite_)))throw std::runtime_error("2D layer: D3DXCreateSprite failed");
        mw::logInfo("SF2DSceneManager","D3DX runtime "+mw::narrow(d3dx_.name));
    }
    ~D3D9Backend()override{fonts_.clear();textures_.clear();sprite_.Reset();}
    bool ready()override{return device_->TestCooperativeLevel()==D3D_OK;}
    int32_t logPixelsY()override{
        HDC dc=GetDC(nullptr);const int v=dc?GetDeviceCaps(dc,LOGPIXELSY):96;if(dc)ReleaseDC(nullptr,dc);
        return v>0?v:96;
    }
    FontId acquireFont(const FontDesc& d)override{
        for(auto& [id,f]:fonts_)if(f.desc==d){++f.refs;return id;}   // 01250f00 cache match
        ComPtr<ID3DXFont> font;
        const HRESULT hr=d3dx_.createFont(device_.Get(),d.height,static_cast<UINT>(d.width),static_cast<UINT>(d.weight),static_cast<UINT>(d.mipLevels),d.italic?TRUE:FALSE,
            d.charSet,d.outputPrecision,d.quality,d.pitchAndFamily,d.face.c_str(),&font);
        if(FAILED(hr)||!font){once("font:"+d.face,"D3DXCreateFontA failed for "+d.face);return 0;}
        const FontId id=nextFont_++;fonts_[id]=FontEntry{d,font,1};
        return id;
    }
    void releaseFont(FontId id)override{   // 01250d70(font,1)
        auto it=fonts_.find(id);if(it==fonts_.end())return;
        if(--it->second.refs==0)fonts_.erase(it);
    }
    TextureId acquireTexture(const std::string& name,TextureSize& size,bool cursorFormat)override{
        const std::string key=normalise(name)+(cursorFormat?"|argb":"");
        if(auto it=byKey_.find(key);it!=byKey_.end()){auto& t=textures_[it->second];++t.refs;size={t.width,t.height};return it->second;}
        Bytes bytes;if(!read(name,bytes))return 0;
        TexEntry t;t.key=key;
        if(!cursorFormat){
            // Existing DDS reader + D3D9 uploader keep the original pixels and mips; other formats fall back to D3DX.
            try{const auto tex=readTexture(bytes);
                if(!tex.cube){auto gpu=uploadTexture(device_.Get(),tex);t.texture=gpu.texture;t.width=tex.width;t.height=tex.height;}}
            catch(const std::exception&){t.texture.Reset();}
        }
        if(!t.texture){
            D3DXIMAGE_INFO info{};
            const HRESULT hr=d3dx_.createTextureFromMemory(device_.Get(),bytes.data(),static_cast<UINT>(bytes.size()),D3DX_DEFAULT_NONPOW2,D3DX_DEFAULT_NONPOW2,
                cursorFormat?1:D3DX_FROM_FILE,0,cursorFormat?D3DFMT_A8R8G8B8:D3DFMT_FROM_FILE,cursorFormat?D3DPOOL_SYSTEMMEM:D3DPOOL_MANAGED,
                D3DX_FILTER_NONE,D3DX_FILTER_NONE,0,&info,nullptr,&t.texture);
            if(FAILED(hr)||!t.texture){once("tex:"+key,"texture load failed: "+name);return 0;}
            t.width=info.Width;t.height=info.Height;
        }
        const TextureId id=nextTexture_++;size={t.width,t.height};t.refs=1;
        byKey_[key]=id;textures_[id]=std::move(t);
        return id;
    }
    void releaseTexture(TextureId id)override{   // 0124ed30
        auto it=textures_.find(id);if(it==textures_.end())return;
        if(--it->second.refs==0){if(!it->second.key.empty())byKey_.erase(it->second.key);textures_.erase(it);}
    }
    AlphaResult readAlpha(const std::string& name,AlphaImage& out,std::string& error)override{
        Bytes bytes;if(!read(name,bytes)){error="texture missing";return AlphaResult::missing;}
        // 01317a20: scratch A8R8G8B8 copy of level 0 with point filtering, then LockRect.
        ComPtr<IDirect3DTexture9> scratch;D3DXIMAGE_INFO info{};
        if(FAILED(d3dx_.createTextureFromMemory(device_.Get(),bytes.data(),static_cast<UINT>(bytes.size()),D3DX_DEFAULT_NONPOW2,D3DX_DEFAULT_NONPOW2,1,0,
            D3DFMT_A8R8G8B8,D3DPOOL_SCRATCH,D3DX_FILTER_POINT,D3DX_FILTER_NONE,0,&info,nullptr,&scratch))||!scratch){error="Could not create scratch texture";return AlphaResult::failed;}
        D3DSURFACE_DESC desc{};if(FAILED(scratch->GetLevelDesc(0,&desc))){error="Could not lock rect";return AlphaResult::failed;}
        D3DLOCKED_RECT lr{};if(FAILED(scratch->LockRect(0,&lr,nullptr,D3DLOCK_READONLY))){error="Could not lock rect";return AlphaResult::failed;}
        out.width=desc.Width;out.height=desc.Height;out.alpha.resize(static_cast<size_t>(desc.Width)*desc.Height);
        for(UINT y=0;y<desc.Height;++y){
            const auto* row=static_cast<const uint8_t*>(lr.pBits)+static_cast<size_t>(y)*static_cast<size_t>(lr.Pitch);
            for(UINT x=0;x<desc.Width;++x)out.alpha[static_cast<size_t>(y)*desc.Width+x]=row[x*4+3];
        }
        scratch->UnlockRect(0);
        return AlphaResult::ok;
    }
    TextureId createSurfaceTexture(int32_t width,int32_t height,bool& exactSize)override{
        TexEntry t;
        if(FAILED(device_->CreateTexture(static_cast<UINT>(width),static_cast<UINT>(height),1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&t.texture,nullptr))||!t.texture)return 0;
        D3DSURFACE_DESC desc{};t.texture->GetLevelDesc(0,&desc);
        exactSize=desc.Width==static_cast<UINT>(width) && desc.Height==static_cast<UINT>(height);
        D3DLOCKED_RECT lr{};
        if(SUCCEEDED(t.texture->LockRect(0,&lr,nullptr,0))){
            for(UINT y=0;y<desc.Height;++y)std::memset(static_cast<uint8_t*>(lr.pBits)+static_cast<size_t>(y)*static_cast<size_t>(lr.Pitch),0,static_cast<size_t>(desc.Width)*4);
            t.texture->UnlockRect(0);
        }
        t.width=desc.Width;t.height=desc.Height;t.refs=1;   // not name-keyed (CallID registry texmgr+0x19c not modelled)
        const TextureId id=nextTexture_++;textures_[id]=std::move(t);
        return id;
    }
    // [2026-10-28] browser pixels (00d13400: LockRect of the dirty rect, 4-byte row copy)
    void updateSurfaceTexture(TextureId id,const uint8_t* src,uint32_t srcStride,const RectI& r)override{
        const auto it=textures_.find(id);if(it==textures_.end()||!it->second.texture||!src)return;
        const LONG l=std::max<LONG>(0,r.left),t=std::max<LONG>(0,r.top);
        const LONG rr=std::min<LONG>(r.right,static_cast<LONG>(it->second.width)),bb=std::min<LONG>(r.bottom,static_cast<LONG>(it->second.height));
        if(rr<=l||bb<=t)return;
        RECT rc{l,t,rr,bb};D3DLOCKED_RECT lr{};
        if(FAILED(it->second.texture->LockRect(0,&lr,&rc,0)))return;
        const size_t bytes=static_cast<size_t>(rr-l)*4;
        // the original surface is D3DFMT_X8R8G8B8 (00dc0550 D3DXCreateTexture(..,0x200 DYNAMIC,0x16)): the helper's alpha byte
        // (0 under GDI text) is ignored, so it is forced to 0xff here (the blank surface before the first copy stays transparent)
        for(LONG y=t;y<bb;++y){
            auto* d=reinterpret_cast<uint32_t*>(static_cast<uint8_t*>(lr.pBits)+static_cast<size_t>(y-t)*static_cast<size_t>(lr.Pitch));
            std::memcpy(d,src+static_cast<size_t>(y)*srcStride+static_cast<size_t>(l)*4,bytes);
            for(LONG x=0;x<rr-l;++x)d[x]|=0xff000000u;
        }
        it->second.texture->UnlockRect(0);
    }
    void gdiCursor(bool arrow)override{SetCursor(arrow?LoadCursorW(nullptr,IDC_ARROW):nullptr);}
    void updateCursor(const CursorUpdate& u)override{
        if(u.properties){
            const auto it=textures_.find(u.texture);
            ComPtr<IDirect3DSurface9> surface;
            if(it!=textures_.end() && SUCCEEDED(it->second.texture->GetSurfaceLevel(0,&surface)))
                if(FAILED(device_->SetCursorProperties(static_cast<UINT>(u.hotX),static_cast<UINT>(u.hotY),surface.Get())))once("cursor","SetCursorProperties failed");
        }
        if(u.position)device_->SetCursorPosition(u.x,u.y,D3DCURSOR_IMMEDIATE_UPDATE);
    }
    void removeCursor()override{device_->ShowCursor(FALSE);(void)device_->SetCursorProperties(0,0,nullptr);}
    void begin()override{
        device_->GetRenderState(D3DRS_ZENABLE,&savedZ_);device_->GetRenderState(D3DRS_ZWRITEENABLE,&savedZWrite_);
        device_->SetRenderState(D3DRS_ZENABLE,D3DZB_FALSE);device_->SetRenderState(D3DRS_ZWRITEENABLE,FALSE);
        D3DVIEWPORT9 vp{};device_->GetViewport(&vp);viewport_={static_cast<LONG>(vp.X),static_cast<LONG>(vp.Y),static_cast<LONG>(vp.X+vp.Width),static_cast<LONG>(vp.Y+vp.Height)};
        batch_=SUCCEEDED(sprite_->Begin(D3DXSPRITE_ALPHABLEND));
        device_->SetSamplerState(0,D3DSAMP_ADDRESSU,D3DTADDRESS_WRAP);device_->SetSamplerState(0,D3DSAMP_ADDRESSV,D3DTADDRESS_WRAP);
    }
    void draw(const SpriteDraw& d)override{
        if(!batch_)return;
        const auto it=textures_.find(d.texture);
        if(it==textures_.end()||!it->second.texture)return;   // original draws the placeholder DAT_019a0d70 for unloaded textures
        if(d.scissor && !scissorOn(d.scissorRect))return;
        const RECT src=win(d.source);
        const RECT* srcPtr=d.useSource?&src:nullptr;
        const D3DCOLOR color=d.color;
        if(d.transform==SpriteDraw::Transform::none){
            const D3DXVECTOR3 pos(d.x,d.y,0.0f);
            sprite_->Draw(it->second.texture.Get(),srcPtr,nullptr,&pos,color);
        }else{
            Mat m;
            if(d.transform==SpriteDraw::Transform::scale)m=mul(scaling(d.scaleX,d.scaleY),translation(d.x,d.y,0));
            else{
                m=mul(translation(-d.centre[0],-d.centre[1],-d.centre[2]),rotationZ(d.rotation));
                if(d.rotateScales)m=mul(m,scaling(d.scaleX,d.scaleY));
                m=mul(m,translation(d.x,d.y,0));
            }
            const D3DXMATRIX t=toD3DX(m),id=toD3DX(identity());
            sprite_->SetTransform(&t);
            sprite_->Draw(it->second.texture.Get(),srcPtr,nullptr,nullptr,color);
            sprite_->SetTransform(&id);   // restore identity (manager+0x68)
        }
        if(d.scissor)scissorOff();
    }
    void draw(const TextDraw& d)override{
        if(!batch_ || !d.text)return;
        const auto it=fonts_.find(d.font);if(it==fonts_.end())return;
        if(d.scissor && !scissorOn(d.scissorRect))return;
        RECT rc=win(d.rect);
        it->second.font->DrawTextW(sprite_.Get(),d.text->c_str(),-1,&rc,d.format,d.color);
        if(d.scissor)scissorOff();
    }
    void end()override{if(batch_)sprite_->End();batch_=false;}
    void polyLine(const PolyLineDraw& l)override{   // 01211d90
        if(!l.points || l.points->size()<2)return;
        D3DMATRIX world{},view{},proj{};
        device_->GetTransform(D3DTS_WORLD,&world);device_->GetTransform(D3DTS_VIEW,&view);device_->GetTransform(D3DTS_PROJECTION,&proj);
        DWORD lighting=0,ambient=0,fvf=0;device_->GetRenderState(D3DRS_LIGHTING,&lighting);device_->GetRenderState(D3DRS_AMBIENT,&ambient);device_->GetFVF(&fvf);
        ComPtr<IDirect3DVertexDeclaration9> decl;device_->GetVertexDeclaration(&decl);
        ComPtr<IDirect3DVertexShader9> vs;device_->GetVertexShader(&vs);ComPtr<IDirect3DPixelShader9> ps;device_->GetPixelShader(&ps);
        D3DMATERIAL9 material{};device_->GetMaterial(&material);
        const D3DXMATRIX id=toD3DX(identity());
        device_->SetTransform(D3DTS_WORLD,&id);device_->SetTransform(D3DTS_VIEW,&id);device_->SetTransform(D3DTS_PROJECTION,&id);
        device_->SetFVF(D3DFVF_XYZ);device_->SetRenderState(D3DRS_LIGHTING,TRUE);
        device_->SetTexture(0,nullptr);device_->SetVertexShader(nullptr);device_->SetPixelShader(nullptr);
        D3DMATERIAL9 white{};white.Ambient={1,1,1,1};device_->SetMaterial(&white);
        device_->SetRenderState(D3DRS_AMBIENT,l.color);
        device_->DrawPrimitiveUP(D3DPT_LINESTRIP,static_cast<UINT>(l.points->size()-1),l.points->data(),12);
        // The original restores lighting and the three transforms; the rest is restored for the port's 3D pass.
        device_->SetRenderState(D3DRS_LIGHTING,lighting);device_->SetRenderState(D3DRS_AMBIENT,ambient);device_->SetMaterial(&material);
        device_->SetTransform(D3DTS_WORLD,&world);device_->SetTransform(D3DTS_VIEW,&view);device_->SetTransform(D3DTS_PROJECTION,&proj);
        device_->SetVertexShader(vs.Get());device_->SetPixelShader(ps.Get());
        if(decl)device_->SetVertexDeclaration(decl.Get());else device_->SetFVF(fvf);
    }
    void finish()override{device_->SetRenderState(D3DRS_ZENABLE,savedZ_);device_->SetRenderState(D3DRS_ZWRITEENABLE,savedZWrite_);}
    void lostDevice()override{sprite_->OnLostDevice();for(auto& [id,f]:fonts_)f.font->OnLostDevice();}
    void resetDevice()override{sprite_->OnResetDevice();for(auto& [id,f]:fonts_)f.font->OnResetDevice();}
private:
    struct FontEntry {FontDesc desc;ComPtr<ID3DXFont> font;uint32_t refs=0;};
    struct TexEntry {std::string key;ComPtr<IDirect3DTexture9> texture;uint32_t width=0,height=0,refs=0;};
    bool read(const std::string& name,Bytes& out){
        try{
            const auto path=root_/std::filesystem::u8path(name);
            if(!std::filesystem::is_regular_file(path))return false;
            out=readAsset(path);return true;
        }catch(const std::exception&){return false;}
    }
    // Flush, D3DRS_SCISSORTESTENABLE=1, SetScissorRect. The rectangle is clamped to the viewport and an empty one
    // skips the draw (port: D3D9 rejects inverted rectangles; the original passes them unchanged) [I].
    bool scissorOn(const RectI& r){
        RECT s{std::max(r.left,static_cast<int32_t>(viewport_.left)),std::max(r.top,static_cast<int32_t>(viewport_.top)),
               std::min(r.right,static_cast<int32_t>(viewport_.right)),std::min(r.bottom,static_cast<int32_t>(viewport_.bottom))};
        if(s.right<=s.left || s.bottom<=s.top)return false;
        sprite_->Flush();device_->SetRenderState(D3DRS_SCISSORTESTENABLE,TRUE);device_->SetScissorRect(&s);
        return true;
    }
    void scissorOff(){sprite_->Flush();device_->SetRenderState(D3DRS_SCISSORTESTENABLE,FALSE);}
    void once(const std::string& key,const std::string& text){if(logged_.insert(key).second)mw::logWarn("SF2DSceneManager",text);}
    ComPtr<IDirect3DDevice9> device_;std::filesystem::path root_;D3DXRuntime d3dx_;ComPtr<ID3DXSprite> sprite_;
    std::map<FontId,FontEntry> fonts_;std::map<TextureId,TexEntry> textures_;std::map<std::string,TextureId> byKey_;
    FontId nextFont_=1;TextureId nextTexture_=1;bool batch_=false;DWORD savedZ_=D3DZB_TRUE,savedZWrite_=TRUE;RECT viewport_{};
    std::set<std::string> logged_;
};
}
std::unique_ptr<Backend> createD3D9Backend(IDirect3DDevice9* device,const std::filesystem::path& textureRoot){
    return std::make_unique<D3D9Backend>(device,textureRoot);
}
}
