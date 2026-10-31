#include "ui11_backend.hpp"
#include "ui11_text.hpp"
#include "legacy_clip.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "asset_io.hpp"
#include <windows.h>
#include <d3dcompiler.h>
#include <wrl/client.h>
#include <xmmintrin.h>
#include <algorithm>
#include <array>
#include <cstdio>
#include <cctype>
#include <cmath>
#include <cstring>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>
namespace df64::ui11 {
namespace {
using Microsoft::WRL::ComPtr;
void check(HRESULT hr,const char* what){if(FAILED(hr)){char b[160];snprintf(b,sizeof b,"%s failed 0x%08lx",what,static_cast<unsigned long>(hr));throw std::runtime_error(b);}}
std::string normalise(const std::string& name){   // same key rule as ui2d_d3d9.cpp (01253010 [I])
    std::string k=name;
    for(auto& ch:k){ch=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));if(ch=='\\')ch='/';}
    return k;
}
// ---------- DXT / A8R8G8B8 level-0 decode (D3DX scratch-conversion equivalent; verified by dfui11_tests) ----------
// D3DX converts the 5:6:5 end points and the interpolants in float (x/31, x/63, (2a+b)/3) and stores x*255+0.5
// truncated; bit replication differs by 1 for some values (dfui11_tests full-ARGB check).
uint32_t toByte(float f){return static_cast<uint32_t>(f*255.0f+0.5f);}
void colorBlock(const uint8_t* b,bool threeColorMode,uint8_t out[16][4]){
    const uint32_t c0=b[0]|(b[1]<<8),c1=b[2]|(b[3]<<8);
    float f[4][3];
    const auto rgb=[](uint32_t c,float* p){p[2]=static_cast<float>((c>>11)&31)*(1.0f/31.0f);p[1]=static_cast<float>((c>>5)&63)*(1.0f/63.0f);p[0]=static_cast<float>(c&31)*(1.0f/31.0f);};
    rgb(c0,f[0]);rgb(c1,f[1]);
    const bool four=!threeColorMode || c0>c1;
    for(int ch=0;ch<3;++ch){
        if(four){f[2][ch]=(2.0f*f[0][ch]+f[1][ch])*(1.0f/3.0f);f[3][ch]=(f[0][ch]+2.0f*f[1][ch])*(1.0f/3.0f);}
        else{f[2][ch]=(f[0][ch]+f[1][ch])*0.5f;f[3][ch]=0.0f;}
    }
    uint32_t pal[4][4];
    for(int k=0;k<4;++k)for(int ch=0;ch<3;++ch)pal[k][ch]=toByte(f[k][ch]);
    pal[0][3]=pal[1][3]=pal[2][3]=255;pal[3][3]=four?255:0;
    const uint32_t bits=b[4]|(b[5]<<8)|(b[6]<<16)|(static_cast<uint32_t>(b[7])<<24);
    for(int i=0;i<16;++i){const uint32_t k=(bits>>(2*i))&3;for(int ch=0;ch<4;++ch)out[i][ch]=static_cast<uint8_t>(pal[k][ch]);}
}
}
bool decodeLevel0(const std::vector<uint8_t>& dds,uint32_t& width,uint32_t& height,std::vector<uint8_t>& bgra){
    Texture t;
    try{t=readTexture(Bytes(dds.begin(),dds.end()));}catch(const std::exception&){return false;}
    if(t.cube||t.surfaces.empty())return false;
    const auto& s=t.surfaces.front();
    width=t.width;height=t.height;bgra.assign(static_cast<size_t>(width)*height*4,0);
    if(t.format==21){for(uint32_t y=0;y<height;++y)std::memcpy(bgra.data()+static_cast<size_t>(y)*width*4,s.data.data()+static_cast<size_t>(y)*s.rowBytes,static_cast<size_t>(width)*4);return true;}
    const bool bc1=t.format==0x31545844,bc2=t.format==0x32545844||t.format==0x33545844;
    const size_t blockBytes=bc1?8:16;
    for(uint32_t by=0;by<s.rows;++by)for(uint32_t bx=0;bx<s.rowBytes/blockBytes;++bx){
        const uint8_t* b=s.data.data()+static_cast<size_t>(by)*s.rowBytes+bx*blockBytes;
        uint8_t px[16][4];
        colorBlock(bc1?b:b+8,bc1,px);
        if(bc2){for(int i=0;i<16;++i){const uint32_t a=(b[i/2]>>((i&1)*4))&15;px[i][3]=static_cast<uint8_t>(a*17);}}
        else if(!bc1){
            const uint32_t a0=b[0],a1=b[1];uint32_t pal[8]={a0,a1,0,0,0,0,0,0};
            // interpolated alpha rounded to nearest (k/7 and k/5 never land on .5)
            if(a0>a1)for(int i=1;i<7;++i)pal[i+1]=(2*((7-i)*a0+i*a1)+7)/14;
            else{for(int i=1;i<5;++i)pal[i+1]=(2*((5-i)*a0+i*a1)+5)/10;pal[6]=0;pal[7]=255;}
            uint64_t bits=0;for(int i=0;i<6;++i)bits|=static_cast<uint64_t>(b[2+i])<<(8*i);
            for(int i=0;i<16;++i)px[i][3]=static_cast<uint8_t>(pal[(bits>>(3*i))&7]);
        }
        for(int i=0;i<16;++i){const uint32_t x=bx*4+(i&3),y=by*4+(i>>2);if(x<width&&y<height)std::memcpy(bgra.data()+(static_cast<size_t>(y)*width+x)*4,px[i],4);}
    }
    return true;
}
namespace {
const char* kShader=R"(
cbuffer Frame : register(b0) { row_major float4x4 proj; float4 lineColor; };
Texture2D t0 : register(t0); SamplerState s0 : register(s0);
struct VSIn { float2 pos:POSITION; float2 uv:TEXCOORD0; float4 color:COLOR0; };
struct VSOut { float4 pos:SV_Position; float2 uv:TEXCOORD0; nointerpolation float4 color:COLOR0; };
VSOut vsSprite(VSIn i){ VSOut o; o.pos=mul(float4(i.pos,0,1),proj); o.uv=i.uv; o.color=i.color; return o; }
float4 psSprite(VSOut i):SV_Target{
  float4 r=t0.Sample(s0,i.uv)*i.color;              // D3DTOP_MODULATE(texture, diffuse) for colour and alpha
  if(round(saturate(r.a)*255.0)<=0.0) discard;      // D3DRS_ALPHATESTENABLE, D3DCMP_GREATER, ALPHAREF 0 on the 8-bit alpha
  return r;
}
float4 vsLine(float3 p:POSITION):SV_Position{ return mul(float4(p,1),proj); }
float4 psLine():SV_Target{ return lineColor; }
)";
struct Vertex {float x,y,u,v;uint32_t color;};
struct FrameConstants {float proj[16];float lineColor[4];};
constexpr UINT kMaxQuads=4096;
ComPtr<ID3DBlob> compile(const char* entry,const char* target){
    ComPtr<ID3DBlob> code,errors;
    const HRESULT hr=D3DCompile(kShader,std::strlen(kShader),"ui11",nullptr,nullptr,entry,target,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors);
    if(FAILED(hr))throw std::runtime_error(std::string("ui11 shader: ")+(errors?static_cast<const char*>(errors->GetBufferPointer()):entry));
    return code;
}
// D3DX transform path: v' = (x*m00 + y*m10 + m30, ...) * rcp(w'), rcp = rcpss + one Newton step (probe: 50 -> 49.9999962).
float rcpNewton(float w){const float r=_mm_cvtss_f32(_mm_rcp_ss(_mm_set_ss(w)));return r*(2.0f-w*r);}
using Mat=std::array<float,16>;
Mat mul(const Mat& a,const Mat& b){Mat r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){float s=0;for(int k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
Mat identity(){return Mat{1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};}
Mat scaling(float x,float y){Mat m=identity();m[0]=x;m[5]=y;return m;}
Mat translation(float x,float y,float z){Mat m=identity();m[12]=x;m[13]=y;m[14]=z;return m;}
Mat rotationZ(float a){const float c=std::cos(a),s=std::sin(a);Mat m=identity();m[0]=c;m[1]=s;m[4]=-s;m[5]=c;return m;}

class DX11Backend final : public ui2d::Backend {
public:
    DX11Backend(ID3D11Device* device,ID3D11DeviceContext* context,std::filesystem::path root,bool premultipliedTarget=false):device_(device),context_(context),root_(std::move(root)){
        if(!device_||!context_)throw std::runtime_error("2D layer: no DX11 device");
        const auto vs=compile("vsSprite","vs_5_0"),ps=compile("psSprite","ps_5_0"),lvs=compile("vsLine","vs_5_0"),lps=compile("psLine","ps_5_0");
        check(device_->CreateVertexShader(vs->GetBufferPointer(),vs->GetBufferSize(),nullptr,&spriteVS_),"sprite VS");
        check(device_->CreatePixelShader(ps->GetBufferPointer(),ps->GetBufferSize(),nullptr,&spritePS_),"sprite PS");
        check(device_->CreateVertexShader(lvs->GetBufferPointer(),lvs->GetBufferSize(),nullptr,&lineVS_),"line VS");
        check(device_->CreatePixelShader(lps->GetBufferPointer(),lps->GetBufferSize(),nullptr,&linePS_),"line PS");
        const D3D11_INPUT_ELEMENT_DESC layout[]={{"POSITION",0,DXGI_FORMAT_R32G32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,8,D3D11_INPUT_PER_VERTEX_DATA,0},
            {"COLOR",0,DXGI_FORMAT_B8G8R8A8_UNORM,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};   // D3DCOLOR bytes B,G,R,A
        check(device_->CreateInputLayout(layout,3,vs->GetBufferPointer(),vs->GetBufferSize(),&spriteLayout_),"sprite layout");
        const D3D11_INPUT_ELEMENT_DESC lineLayout[]={{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0}};
        check(device_->CreateInputLayout(lineLayout,1,lvs->GetBufferPointer(),lvs->GetBufferSize(),&lineLayout_),"line layout");
        D3D11_BUFFER_DESC vb{};vb.ByteWidth=kMaxQuads*4*sizeof(Vertex);vb.Usage=D3D11_USAGE_DYNAMIC;vb.BindFlags=D3D11_BIND_VERTEX_BUFFER;vb.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;
        check(device_->CreateBuffer(&vb,nullptr,&vertices_),"sprite VB");
        std::vector<uint16_t> idx(kMaxQuads*6);
        for(UINT q=0;q<kMaxQuads;++q){const uint16_t b=static_cast<uint16_t>(q*4);const uint16_t t[6]={b,static_cast<uint16_t>(b+1),static_cast<uint16_t>(b+2),static_cast<uint16_t>(b+2),static_cast<uint16_t>(b+1),static_cast<uint16_t>(b+3)};std::copy(t,t+6,idx.begin()+q*6);}
        D3D11_BUFFER_DESC ib{};ib.ByteWidth=static_cast<UINT>(idx.size()*2);ib.Usage=D3D11_USAGE_IMMUTABLE;ib.BindFlags=D3D11_BIND_INDEX_BUFFER;D3D11_SUBRESOURCE_DATA ibd{idx.data(),0,0};
        check(device_->CreateBuffer(&ib,&ibd,&indices_),"sprite IB");
        D3D11_BUFFER_DESC cb{};cb.ByteWidth=sizeof(FrameConstants);cb.Usage=D3D11_USAGE_DYNAMIC;cb.BindFlags=D3D11_BIND_CONSTANT_BUFFER;cb.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;
        check(device_->CreateBuffer(&cb,nullptr,&constants_),"UI constants");
        D3D11_BUFFER_DESC lb{};lb.ByteWidth=1024*12;lb.Usage=D3D11_USAGE_DYNAMIC;lb.BindFlags=D3D11_BIND_VERTEX_BUFFER;lb.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;
        check(device_->CreateBuffer(&lb,nullptr,&lineVertices_),"line VB");
        D3D11_BLEND_DESC bd{};bd.RenderTarget[0].BlendEnable=TRUE;bd.RenderTarget[0].SrcBlend=D3D11_BLEND_SRC_ALPHA;bd.RenderTarget[0].DestBlend=D3D11_BLEND_INV_SRC_ALPHA;bd.RenderTarget[0].BlendOp=D3D11_BLEND_OP_ADD;
        bd.RenderTarget[0].SrcBlendAlpha=D3D11_BLEND_SRC_ALPHA;bd.RenderTarget[0].DestBlendAlpha=D3D11_BLEND_INV_SRC_ALPHA;bd.RenderTarget[0].BlendOpAlpha=D3D11_BLEND_OP_ADD;   // no SEPARATEALPHABLENDENABLE
        // Unity mirror-only (premultipliedTarget): the target alpha accumulates coverage (ONE / INV_SRC_ALPHA), so a target cleared to
        // transparent ends up premultiplied: rgb = the same blended colour as on screen over black, a = 1 - prod(1 - a_i).
        if(premultipliedTarget)bd.RenderTarget[0].SrcBlendAlpha=D3D11_BLEND_ONE;
        bd.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;
        check(device_->CreateBlendState(&bd,&alphaBlend_),"blend");
        D3D11_BLEND_DESC od{};od.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;check(device_->CreateBlendState(&od,&opaque_),"opaque");
        D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=FALSE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;ds.DepthFunc=D3D11_COMPARISON_ALWAYS;ds.StencilEnable=FALSE;
        check(device_->CreateDepthStencilState(&ds,&noDepth_),"depth");
        D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;
        check(device_->CreateRasterizerState(&rs,&raster_),"raster");rs.ScissorEnable=TRUE;check(device_->CreateRasterizerState(&rs,&rasterScissor_),"raster scissor");
        D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_ANISOTROPIC;sd.MaxAnisotropy=16;sd.AddressU=sd.AddressV=D3D11_TEXTURE_ADDRESS_WRAP;sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;
        sd.ComparisonFunc=D3D11_COMPARISON_NEVER;sd.MinLOD=0;sd.MaxLOD=D3D11_FLOAT32_MAX;sd.MipLODBias=0;
        check(device_->CreateSamplerState(&sd,&sampler_),"sampler");
    }
    ~DX11Backend()override{for(auto& [id,c]:textures_)if(c.cursor)DestroyCursor(c.cursor);if(cursor_)DestroyCursor(cursor_);}
    bool ready()override{return device_->GetDeviceRemovedReason()==S_OK;}
    int32_t logPixelsY()override{
        HDC dc=GetDC(nullptr);const int v=dc?GetDeviceCaps(dc,LOGPIXELSY):96;if(dc)ReleaseDC(nullptr,dc);
        return v>0?v:96;
    }
    ui2d::FontId acquireFont(const ui2d::FontDesc& d)override{
        for(auto& [id,f]:fonts_)if(f.desc==d){++f.refs;return id;}
        try{
            FontEntry e;e.desc=d;e.gdi=std::make_unique<GdiFont>(d);e.refs=1;
            const ui2d::FontId id=nextFont_++;fonts_.emplace(id,std::move(e));return id;
        }catch(const std::exception&){return 0;}
    }
    void releaseFont(ui2d::FontId id)override{auto it=fonts_.find(id);if(it!=fonts_.end() && --it->second.refs==0)fonts_.erase(it);}
    ui2d::TextureId acquireTexture(const std::string& name,ui2d::TextureSize& size,bool cursorFormat)override{
        const std::string key=normalise(name)+(cursorFormat?"|argb":"");
        if(auto it=byKey_.find(key);it!=byKey_.end()){auto& t=textures_[it->second];++t.refs;size={t.width,t.height};return it->second;}
        std::vector<uint8_t> bytes;if(!read(name,bytes))return 0;
        TexEntry t;t.key=key;
        try{
            if(cursorFormat){
                if(!decodeLevel0(bytes,t.width,t.height,t.pixels))return 0;   // D3D9: one A8R8G8B8 SYSTEMMEM level
            }else{
                const auto tex=readTexture(Bytes(bytes.begin(),bytes.end()));
                if(tex.cube)return 0;   // D3D9 hands cube maps to D3DX; no UI cube textures exist (scan of texture\dds)
                upload(prepareTexture(tex),t,bytes);t.width=tex.width;t.height=tex.height;
            }
        }catch(const std::exception&){return 0;}
        const ui2d::TextureId id=nextTexture_++;size={t.width,t.height};t.refs=1;
        byKey_[key]=id;textures_.emplace(id,std::move(t));
        return id;
    }
    void releaseTexture(ui2d::TextureId id)override{
        auto it=textures_.find(id);if(it==textures_.end())return;
        if(--it->second.refs==0){if(!it->second.key.empty())byKey_.erase(it->second.key);if(it->second.cursor)DestroyCursor(it->second.cursor);textures_.erase(it);}
    }
    ui2d::AlphaResult readAlpha(const std::string& name,ui2d::AlphaImage& out,std::string& error)override{
        std::vector<uint8_t> bytes;if(!read(name,bytes)){error="texture missing";return ui2d::AlphaResult::missing;}
        uint32_t w=0,h=0;std::vector<uint8_t> px;
        if(!decodeLevel0(bytes,w,h,px)){error="Could not create scratch texture";return ui2d::AlphaResult::failed;}
        out.width=w;out.height=h;out.alpha.resize(static_cast<size_t>(w)*h);
        for(size_t i=0;i<out.alpha.size();++i)out.alpha[i]=px[i*4+3];
        return ui2d::AlphaResult::ok;
    }
    ui2d::TextureId createSurfaceTexture(int32_t width,int32_t height,bool& exactSize)override{
        if(width<=0||height<=0)return 0;
        TexEntry t;t.width=static_cast<uint32_t>(width);t.height=static_cast<uint32_t>(height);
        std::vector<uint8_t> zero(static_cast<size_t>(width)*height*4,0);
        D3D11_TEXTURE2D_DESC d{};d.Width=t.width;d.Height=t.height;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_DEFAULT;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
        D3D11_SUBRESOURCE_DATA init{zero.data(),t.width*4,0};
        ComPtr<ID3D11Texture2D> tex;if(FAILED(device_->CreateTexture2D(&d,&init,&tex))||FAILED(device_->CreateShaderResourceView(tex.Get(),nullptr,&t.view)))return 0;
        exactSize=true;t.refs=1;
        const ui2d::TextureId id=nextTexture_++;textures_.emplace(id,std::move(t));
        return id;
    }
    // [2026-10-28] browser pixels into the surface texture (D3D9 path: LockRect + row copy)
    void updateSurfaceTexture(ui2d::TextureId id,const uint8_t* src,uint32_t srcStride,const ui2d::RectI& r)override{
        const auto it=textures_.find(id);if(it==textures_.end()||!it->second.view||!src)return;
        const int32_t l=std::max(0,r.left),t=std::max(0,r.top);
        const int32_t rr=std::min(r.right,static_cast<int32_t>(it->second.width)),bb=std::min(r.bottom,static_cast<int32_t>(it->second.height));
        if(rr<=l||bb<=t)return;
        ComPtr<ID3D11Resource> res;it->second.view->GetResource(&res);if(!res)return;
        const D3D11_BOX box{static_cast<UINT>(l),static_cast<UINT>(t),0,static_cast<UINT>(rr),static_cast<UINT>(bb),1};
        // X8R8G8B8 like the original surface (00dc0550): the helper's alpha byte is ignored -> forced to 0xff
        const size_t w=static_cast<size_t>(rr-l);surfaceRows_.resize(w*static_cast<size_t>(bb-t));
        for(int32_t y=t;y<bb;++y){
            uint32_t* d=surfaceRows_.data()+static_cast<size_t>(y-t)*w;
            std::memcpy(d,src+static_cast<size_t>(y)*srcStride+static_cast<size_t>(l)*4,w*4);
            for(size_t i=0;i<w;++i)d[i]|=0xff000000u;
        }
        context_->UpdateSubresource(res.Get(),0,&box,surfaceRows_.data(),static_cast<UINT>(w*4),0);
    }
    void gdiCursor(bool arrow)override{SetCursor(arrow?LoadCursorW(nullptr,IDC_ARROW):nullptr);}
    void updateCursor(const ui2d::CursorUpdate& u)override{
        if(!u.properties)return;   // D3D9 SetCursorPosition only moves the (hidden) device cursor; nothing to mirror
        const auto it=textures_.find(u.texture);if(it==textures_.end()||it->second.pixels.empty())return;
        if(cursor_)DestroyCursor(cursor_);
        cursor_=makeCursor(it->second,u.hotX,u.hotY);   // kept hidden like the D3D9 device cursor (no ShowCursor(TRUE) there)
    }
    void removeCursor()override{if(cursor_){DestroyCursor(cursor_);cursor_=nullptr;}}
    void begin()override{
        save();
        UINT n=1;D3D11_VIEWPORT vp{};context_->RSGetViewports(&n,&vp);
        if(!n||vp.Width<=0||vp.Height<=0){batch_=false;return;}
        viewport_={static_cast<LONG>(vp.TopLeftX),static_cast<LONG>(vp.TopLeftY),static_cast<LONG>(vp.TopLeftX+vp.Width),static_cast<LONG>(vp.TopLeftY+vp.Height)};
        width_=static_cast<uint32_t>(vp.Width);height_=static_cast<uint32_t>(vp.Height);
        // D3DX sprite projection (probe): ortho over the viewport shifted by -0.5 pixel, then legacySampleGrid ONCE.
        std::array<float,16> d3dx{2.0f/vp.Width,0,0,0, 0,-2.0f/vp.Height,0,0, 0,0,1,0, -1.0f-(2.0f*vp.TopLeftX+1.0f)/vp.Width,1.0f+(2.0f*vp.TopLeftY+1.0f)/vp.Height,0,1};
        spriteProj_=render::legacySampleGrid(d3dx,width_,height_);
        lineProj_=render::legacySampleGrid(identity(),width_,height_);   // polylines: identity WORLD/VIEW/PROJECTION
        setConstants(spriteProj_,{0,0,0,0});
        context_->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);context_->IASetInputLayout(spriteLayout_.Get());
        const UINT stride=sizeof(Vertex),offset=0;ID3D11Buffer* vb=vertices_.Get();context_->IASetVertexBuffers(0,1,&vb,&stride,&offset);
        context_->IASetIndexBuffer(indices_.Get(),DXGI_FORMAT_R16_UINT,0);
        context_->VSSetShader(spriteVS_.Get(),nullptr,0);context_->PSSetShader(spritePS_.Get(),nullptr,0);
        ID3D11Buffer* cb=constants_.Get();context_->VSSetConstantBuffers(0,1,&cb);context_->PSSetConstantBuffers(0,1,&cb);
        ID3D11SamplerState* s=sampler_.Get();context_->PSSetSamplers(0,1,&s);
        const float factor[4]={0,0,0,0};context_->OMSetBlendState(alphaBlend_.Get(),factor,0xffffffff);
        context_->OMSetDepthStencilState(noDepth_.Get(),0);context_->RSSetState(raster_.Get());
        batch_=true;queued_=0;queuedView_=nullptr;
    }
    void draw(const ui2d::SpriteDraw& d)override{
        if(!batch_)return;
        const auto it=textures_.find(d.texture);
        if(it==textures_.end()||!it->second.view)return;   // same as D3D9: unloaded texture ids are not drawn
        const TexEntry& t=it->second;
        if(d.scissor && !scissorOn(d.scissorRect))return;
        const ui2d::RectI src=d.useSource?d.source:ui2d::RectI{0,0,static_cast<int32_t>(t.width),static_cast<int32_t>(t.height)};
        const float w=static_cast<float>(src.right-src.left),h=static_cast<float>(src.bottom-src.top);
        const float u0=static_cast<float>(src.left)/static_cast<float>(t.width),u1=static_cast<float>(src.right)/static_cast<float>(t.width);
        const float v0=static_cast<float>(src.top)/static_cast<float>(t.height),v1=static_cast<float>(src.bottom)/static_cast<float>(t.height);
        float px[4]={0,0,w,w},py[4]={0,h,0,h};
        if(d.transform==ui2d::SpriteDraw::Transform::none){for(int i=0;i<4;++i){px[i]+=d.x;py[i]+=d.y;}}
        else{
            Mat m;
            if(d.transform==ui2d::SpriteDraw::Transform::scale)m=mul(scaling(d.scaleX,d.scaleY),translation(d.x,d.y,0));
            else{
                m=mul(translation(-d.centre[0],-d.centre[1],-d.centre[2]),rotationZ(d.rotation));
                if(d.rotateScales)m=mul(m,scaling(d.scaleX,d.scaleY));
                m=mul(m,translation(d.x,d.y,0));
            }
            for(int i=0;i<4;++i){
                const float x=px[i],y=py[i];
                const float tx=x*m[0]+y*m[4]+m[12],ty=x*m[1]+y*m[5]+m[13],tw=x*m[3]+y*m[7]+m[15];
                const float r=rcpNewton(tw);px[i]=tx*r;py[i]=ty*r;
            }
        }
        const float us[4]={u0,u0,u1,u1},vs[4]={v0,v1,v0,v1};
        Vertex q[4];for(int i=0;i<4;++i)q[i]={px[i],py[i],us[i],vs[i],d.color};
        queue(t.view.Get(),q);
        if(d.scissor)scissorOff();
    }
    void draw(const ui2d::TextDraw& d)override{
        if(!batch_||!d.text)return;
        const auto it=fonts_.find(d.font);if(it==fonts_.end())return;
        if(d.scissor && !scissorOn(d.scissorRect))return;
        FontEntry& f=it->second;
        std::vector<GlyphQuad> quads;f.gdi->layout(*d.text,d.rect,d.format,quads);
        for(const GlyphQuad& g:quads){
            const AtlasSlot& slot=atlas(f,g.glyph);
            const float x0=static_cast<float>(g.x),y0=static_cast<float>(g.y),x1=x0+static_cast<float>(g.src.right-g.src.left),y1=y0+static_cast<float>(g.src.bottom-g.src.top);
            const float inv=1.0f/static_cast<float>(kPage);
            const float u0=static_cast<float>(slot.x+g.src.left)*inv,u1=static_cast<float>(slot.x+g.src.right)*inv,v0=static_cast<float>(slot.y+g.src.top)*inv,v1=static_cast<float>(slot.y+g.src.bottom)*inv;
            const Vertex q[4]={{x0,y0,u0,v0,d.color},{x0,y1,u0,v1,d.color},{x1,y0,u1,v0,d.color},{x1,y1,u1,v1,d.color}};
            queue(f.pages[slot.page].view.Get(),q);
        }
        if(d.scissor)scissorOff();
    }
    void end()override{if(batch_)flush();batch_=false;}
    void polyLine(const ui2d::PolyLineDraw& l)override{
        if(!l.points||l.points->size()<2||!width_)return;
        // D3D9 01211d90 state after the restored sprite batch: no blending, lighting with ambient = colour.
        const uint32_t c=l.color;
        setConstants(lineProj_,polyLineColor(c));
        context_->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_LINESTRIP);context_->IASetInputLayout(lineLayout_.Get());
        context_->VSSetShader(lineVS_.Get(),nullptr,0);context_->PSSetShader(linePS_.Get(),nullptr,0);
        const float factor[4]={0,0,0,0};context_->OMSetBlendState(opaque_.Get(),factor,0xffffffff);
        context_->RSSetState(raster_.Get());
        size_t done=0;const auto& pts=*l.points;
        while(done+1<pts.size()){
            const size_t n=std::min<size_t>(1024,pts.size()-done);
            D3D11_MAPPED_SUBRESOURCE m{};check(context_->Map(lineVertices_.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&m),"map line VB");
            std::memcpy(m.pData,pts.data()+done,n*12);context_->Unmap(lineVertices_.Get(),0);
            const UINT stride=12,offset=0;ID3D11Buffer* vb=lineVertices_.Get();context_->IASetVertexBuffers(0,1,&vb,&stride,&offset);
            context_->Draw(static_cast<UINT>(n),0);
            done+=n-1;
        }
    }
    void finish()override{restore();}
    void lostDevice()override{}    // DX11 has no lost state; device removal needs a new backend (scene replay not modelled)
    void resetDevice()override{}
    // D3D9 fixed function for 01211d90: diffuse = emissive(0) + ambient(colour) * material ambient (1) -> colour RGB;
    // alpha = material diffuse alpha (0); stage 0 MODULATE with no texture bound. Value set from the paired fixture.
    static std::array<float,4> polyLineColor(uint32_t c){
        return {static_cast<float>((c>>16)&255)/255.0f,static_cast<float>((c>>8)&255)/255.0f,static_cast<float>(c&255)/255.0f,kLineAlpha};
    }
    static constexpr float kLineAlpha=0.0f;
private:
    static constexpr int32_t kPage=256;   // D3DX glyph textures are 256x256 (probe); power of two keeps UVs exact
    struct FontPage {ComPtr<ID3D11Texture2D> texture;ComPtr<ID3D11ShaderResourceView> view;int32_t x=0,y=0,rowHeight=0;};
    struct AtlasSlot {size_t page=0;int32_t x=0,y=0;};
    struct FontEntry {ui2d::FontDesc desc;std::unique_ptr<GdiFont> gdi;uint32_t refs=0;std::vector<FontPage> pages;std::map<uint32_t,AtlasSlot> slots;};
    std::vector<uint32_t> surfaceRows_;   // [2026-10-28] browser upload scratch
    struct TexEntry {std::string key;ComPtr<ID3D11ShaderResourceView> view;uint32_t width=0,height=0,refs=0;std::vector<uint8_t> pixels;HCURSOR cursor=nullptr;};
    const AtlasSlot& atlas(FontEntry& f,uint32_t glyph){
        if(auto it=f.slots.find(glyph);it!=f.slots.end())return it->second;
        const GlyphImage& im=f.gdi->glyph(glyph);
        if(im.width>kPage||im.height>kPage)throw std::runtime_error("glyph larger than a 256x256 page");
        if(f.pages.empty()||f.pages.back().x+im.width>kPage){
            if(!f.pages.empty()){FontPage& p=f.pages.back();p.x=0;p.y+=p.rowHeight;p.rowHeight=0;}
        }
        if(f.pages.empty()||f.pages.back().y+im.height>kPage){
            FontPage p;D3D11_TEXTURE2D_DESC d{};d.Width=d.Height=kPage;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_DEFAULT;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
            std::vector<uint32_t> clear(static_cast<size_t>(kPage)*kPage,0x00ffffffu);D3D11_SUBRESOURCE_DATA init{clear.data(),kPage*4,0};
            check(device_->CreateTexture2D(&d,&init,&p.texture),"glyph page");check(device_->CreateShaderResourceView(p.texture.Get(),nullptr,&p.view),"glyph page view");
            f.pages.push_back(std::move(p));
        }
        FontPage& p=f.pages.back();
        AtlasSlot s{f.pages.size()-1,p.x,p.y};
        std::vector<uint32_t> px(static_cast<size_t>(im.width)*im.height);
        for(size_t i=0;i<px.size();++i)px[i]=0x00ffffffu|(static_cast<uint32_t>(im.alpha[i])<<24);   // A8R8G8B8, RGB white (probe)
        const D3D11_BOX box{static_cast<UINT>(p.x),static_cast<UINT>(p.y),0,static_cast<UINT>(p.x+im.width),static_cast<UINT>(p.y+im.height),1};
        // Pending quads only reference texels already uploaded; UpdateSubresource is ordered before the next draw.
        if(im.width>0&&im.height>0){context_->UpdateSubresource(p.texture.Get(),0,&box,px.data(),static_cast<UINT>(im.width)*4,0);}
        p.x+=im.width+1;p.rowHeight=std::max(p.rowHeight,im.height+1);
        return f.slots.emplace(glyph,s).first->second;
    }
    void upload(const render::TextureData& td,TexEntry& t,const std::vector<uint8_t>& file){
        D3D11_TEXTURE2D_DESC d{};d.Width=td.width;d.Height=td.height;d.MipLevels=td.mips;d.ArraySize=1;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
        switch(td.format){
        case render::PixelFormat::Bgra8Unorm:d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;break;   // D3DFMT_A8R8G8B8 bytes B,G,R,A
        case render::PixelFormat::BC1:d.Format=DXGI_FORMAT_BC1_UNORM;break;
        case render::PixelFormat::BC2:d.Format=DXGI_FORMAT_BC2_UNORM;break;                // DXT2 decodes like DXT3 (D3D9 does not un-premultiply)
        case render::PixelFormat::BC3:d.Format=DXGI_FORMAT_BC3_UNORM;break;
        }
        std::vector<D3D11_SUBRESOURCE_DATA> init;
        for(const auto& s:td.surfaces)init.push_back({s.bytes.data(),s.rowBytes,0});
        ComPtr<ID3D11Texture2D> tex;
        HRESULT hr=device_->CreateTexture2D(&d,init.data(),&tex);
        if(FAILED(hr) && td.format!=render::PixelFormat::Bgra8Unorm){
            // DX11 refuses a BC top level that is not a multiple of 4 (one 2x2 UI texture, gui/viewport_no_mans_land.dds):
            // CPU decode of level 0 to B8G8R8A8 (decoder verified against D3DX alpha; GPU colour rounding may differ).
            uint32_t w=0,h=0;std::vector<uint8_t> px;
            if(!decodeLevel0(file,w,h,px))throw std::runtime_error("texture decode failed");
            d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.MipLevels=1;D3D11_SUBRESOURCE_DATA one{px.data(),w*4,0};
            hr=device_->CreateTexture2D(&d,&one,&tex);
        }
        check(hr,"UI texture");check(device_->CreateShaderResourceView(tex.Get(),nullptr,&t.view),"UI texture view");
    }
    static HCURSOR makeCursor(const TexEntry& t,int32_t hotX,int32_t hotY){
        BITMAPV5HEADER h{};h.bV5Size=sizeof h;h.bV5Width=static_cast<LONG>(t.width);h.bV5Height=-static_cast<LONG>(t.height);h.bV5Planes=1;h.bV5BitCount=32;h.bV5Compression=BI_BITFIELDS;
        h.bV5RedMask=0x00ff0000;h.bV5GreenMask=0x0000ff00;h.bV5BlueMask=0x000000ff;h.bV5AlphaMask=0xff000000;
        void* bits=nullptr;HDC dc=GetDC(nullptr);HBITMAP color=CreateDIBSection(dc,reinterpret_cast<BITMAPINFO*>(&h),DIB_RGB_COLORS,&bits,nullptr,0);ReleaseDC(nullptr,dc);
        if(!color||!bits)return nullptr;
        std::memcpy(bits,t.pixels.data(),t.pixels.size());
        HBITMAP mask=CreateBitmap(static_cast<int>(t.width),static_cast<int>(t.height),1,1,nullptr);
        ICONINFO ii{};ii.fIcon=FALSE;ii.xHotspot=static_cast<DWORD>(hotX);ii.yHotspot=static_cast<DWORD>(hotY);ii.hbmMask=mask;ii.hbmColor=color;
        HCURSOR c=CreateIconIndirect(&ii);DeleteObject(color);DeleteObject(mask);return c;
    }
    bool read(const std::string& name,std::vector<uint8_t>& out){
        try{
            const auto path=root_/std::filesystem::u8path(name);
            if(!std::filesystem::is_regular_file(path))return false;
            const Bytes b=readAsset(path);out.assign(b.begin(),b.end());return true;
        }catch(const std::exception&){return false;}
    }
    void setConstants(const std::array<float,16>& proj,const std::array<float,4>& line){
        D3D11_MAPPED_SUBRESOURCE m{};check(context_->Map(constants_.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&m),"map UI constants");
        FrameConstants c{};std::memcpy(c.proj,proj.data(),sizeof c.proj);std::memcpy(c.lineColor,line.data(),sizeof c.lineColor);
        std::memcpy(m.pData,&c,sizeof c);context_->Unmap(constants_.Get(),0);
    }
    void queue(ID3D11ShaderResourceView* view,const Vertex* q){
        if(view!=queuedView_ || queued_==kMaxQuads)flush();
        queuedView_=view;pending_.insert(pending_.end(),q,q+4);++queued_;
    }
    void flush(){
        if(!queued_){return;}
        D3D11_MAPPED_SUBRESOURCE m{};check(context_->Map(vertices_.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&m),"map sprite VB");
        std::memcpy(m.pData,pending_.data(),pending_.size()*sizeof(Vertex));context_->Unmap(vertices_.Get(),0);
        context_->PSSetShaderResources(0,1,&queuedView_);
        context_->DrawIndexed(queued_*6,0,0);
        pending_.clear();queued_=0;
    }
    // ID3DXSprite::Flush + D3DRS_SCISSORTESTENABLE + SetScissorRect, clamped to the viewport like ui2d_d3d9.cpp.
    bool scissorOn(const ui2d::RectI& r){
        D3D11_RECT s{std::max(r.left,static_cast<int32_t>(viewport_.left)),std::max(r.top,static_cast<int32_t>(viewport_.top)),
                     std::min(r.right,static_cast<int32_t>(viewport_.right)),std::min(r.bottom,static_cast<int32_t>(viewport_.bottom))};
        if(s.right<=s.left||s.bottom<=s.top)return false;
        flush();context_->RSSetState(rasterScissor_.Get());context_->RSSetScissorRects(1,&s);
        return true;
    }
    void scissorOff(){flush();context_->RSSetState(raster_.Get());}
    // Host pipeline state around the 2D pass (D3D9 path: ID3DXSprite state block + saved Z states).
    struct Saved {
        ComPtr<ID3D11InputLayout> layout;D3D11_PRIMITIVE_TOPOLOGY topology{};ComPtr<ID3D11Buffer> vb,ib,vscb,pscb;UINT stride=0,offset=0,ibOffset=0;DXGI_FORMAT ibFormat{};
        ComPtr<ID3D11VertexShader> vs;ComPtr<ID3D11PixelShader> ps;ComPtr<ID3D11ShaderResourceView> srv;ComPtr<ID3D11SamplerState> sampler;
        ComPtr<ID3D11RasterizerState> rs;D3D11_RECT scissor{};UINT scissors=1;ComPtr<ID3D11BlendState> blend;float factor[4]{};UINT mask=0;ComPtr<ID3D11DepthStencilState> ds;UINT ref=0;
    } saved_;
    void save(){
        Saved& s=saved_;s=Saved{};
        context_->IAGetInputLayout(&s.layout);context_->IAGetPrimitiveTopology(&s.topology);context_->IAGetVertexBuffers(0,1,&s.vb,&s.stride,&s.offset);context_->IAGetIndexBuffer(&s.ib,&s.ibFormat,&s.ibOffset);
        context_->VSGetShader(&s.vs,nullptr,nullptr);context_->PSGetShader(&s.ps,nullptr,nullptr);context_->VSGetConstantBuffers(0,1,&s.vscb);context_->PSGetConstantBuffers(0,1,&s.pscb);
        context_->PSGetShaderResources(0,1,&s.srv);context_->PSGetSamplers(0,1,&s.sampler);
        context_->RSGetState(&s.rs);s.scissors=1;context_->RSGetScissorRects(&s.scissors,&s.scissor);
        context_->OMGetBlendState(&s.blend,s.factor,&s.mask);context_->OMGetDepthStencilState(&s.ds,&s.ref);
    }
    void restore(){
        Saved& s=saved_;
        context_->IASetInputLayout(s.layout.Get());context_->IASetPrimitiveTopology(s.topology);ID3D11Buffer* vb=s.vb.Get();context_->IASetVertexBuffers(0,1,&vb,&s.stride,&s.offset);context_->IASetIndexBuffer(s.ib.Get(),s.ibFormat,s.ibOffset);
        context_->VSSetShader(s.vs.Get(),nullptr,0);context_->PSSetShader(s.ps.Get(),nullptr,0);ID3D11Buffer* cb=s.vscb.Get();context_->VSSetConstantBuffers(0,1,&cb);cb=s.pscb.Get();context_->PSSetConstantBuffers(0,1,&cb);
        ID3D11ShaderResourceView* srv=s.srv.Get();context_->PSSetShaderResources(0,1,&srv);ID3D11SamplerState* smp=s.sampler.Get();context_->PSSetSamplers(0,1,&smp);
        context_->RSSetState(s.rs.Get());if(s.scissors)context_->RSSetScissorRects(1,&s.scissor);
        context_->OMSetBlendState(s.blend.Get(),s.factor,s.mask);context_->OMSetDepthStencilState(s.ds.Get(),s.ref);
        saved_=Saved{};
    }
    ComPtr<ID3D11Device> device_;ComPtr<ID3D11DeviceContext> context_;std::filesystem::path root_;
    ComPtr<ID3D11VertexShader> spriteVS_,lineVS_;ComPtr<ID3D11PixelShader> spritePS_,linePS_;ComPtr<ID3D11InputLayout> spriteLayout_,lineLayout_;
    ComPtr<ID3D11Buffer> vertices_,indices_,constants_,lineVertices_;ComPtr<ID3D11BlendState> alphaBlend_,opaque_;ComPtr<ID3D11DepthStencilState> noDepth_;
    ComPtr<ID3D11RasterizerState> raster_,rasterScissor_;ComPtr<ID3D11SamplerState> sampler_;
    std::map<ui2d::FontId,FontEntry> fonts_;std::map<ui2d::TextureId,TexEntry> textures_;std::map<std::string,ui2d::TextureId> byKey_;
    ui2d::FontId nextFont_=1;ui2d::TextureId nextTexture_=1;bool batch_=false;RECT viewport_{};uint32_t width_=0,height_=0;
    std::array<float,16> spriteProj_{},lineProj_{};std::vector<Vertex> pending_;UINT queued_=0;ID3D11ShaderResourceView* queuedView_=nullptr;HCURSOR cursor_=nullptr;
};
}
std::unique_ptr<ui2d::Backend> createDX11Backend(ID3D11Device* device,ID3D11DeviceContext* context,const std::filesystem::path& textureRoot){
    return std::make_unique<DX11Backend>(device,context,textureRoot);
}
std::unique_ptr<ui2d::Backend> createDX11Backend(ID3D11Device* device,ID3D11DeviceContext* context,const std::filesystem::path& textureRoot,bool premultipliedTarget){
    return std::make_unique<DX11Backend>(device,context,textureRoot,premultipliedTarget);
}
}
