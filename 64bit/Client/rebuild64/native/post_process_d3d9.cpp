// Original post-process graph, D3D9 path. Every step cites the recovered sfmiddleware address (POST_PROCESS_IMPL.md).
#include "post_process_d3d9.hpp"
#include "shader_definitions.hpp"
#include <cmath>
#include <cstring>
#include <stdexcept>
namespace df64::post {
bool sideTargetCaps(const D3DCAPS9& c){   // 013caa90
    return c.PixelShaderVersion>=0xffff0300u && c.NumSimultaneousRTs>=2 && (c.PrimitiveMiscCaps&0x80000u) && (c.PrimitiveMiscCaps&0x40000u)
        && (c.DevCaps2&D3DDEVCAPS2_CAN_STRETCHRECT_FROM_TEXTURES);
}

SamplerLaw originalSamplerLaw(const D3DCAPS9& c){
    SamplerLaw l;l.stages=c.MaxTextureBlendStages;                                                 // device+0xbc
    if((c.TextureFilterCaps&D3DPTFILTERCAPS_MINFANISOTROPIC)&&c.PixelShaderVersion>=0xffff0200u){  // 012c5ff9..012c6008
        l.maxAnisotropy=c.MaxAnisotropy;const DWORD cap=c.PixelShaderVersion>=0xffff0300u?8u:4u;if(l.maxAnisotropy>cap)l.maxAnisotropy=cap;
        l.min=D3DTEXF_ANISOTROPIC;if(c.TextureFilterCaps&D3DPTFILTERCAPS_MAGFANISOTROPIC)l.mag=D3DTEXF_ANISOTROPIC;   // 012c6039..012c604f
    }
    return l;
}
// ---------------------------------------------------------------- D3D9 implementation
namespace {
ComPtr<IDirect3DSurface9> level0(IDirect3DTexture9* t){ComPtr<IDirect3DSurface9> s;graphicsCheck(t->GetSurfaceLevel(0,&s),"post surface level");return s;}
D3DSURFACE_DESC desc(IDirect3DTexture9* t){D3DSURFACE_DESC d{};graphicsCheck(t->GetLevelDesc(0,&d),"post level desc");return d;}
Rect inflated(IDirect3DTexture9* t){const auto d=desc(t);return Rect{1,1,static_cast<int32_t>(d.Width)-1,static_cast<int32_t>(d.Height)-1};}   // InflateRect(-1,-1) (0x158b334)
// PixelCoordsFilter/TexelCoordsFilter as recovered in 013aad10/013aaba0: the buffer is read from TexelCoordsFilter
// (uninitialised in every shipped pp_*.teq, i.e. zeros) and the scaled copy is written to PixelCoordsFilter, which no
// shader reads. So TexelCoordsFilter stays zero and every filter tap samples the centre (bloom = 1 tap). Kept as is.
struct Offsets {
    D3DXHANDLE pixel=nullptr;std::vector<float> values;UINT bytes=0;
    void load(ID3DXEffect* e){
        const auto texel=e->GetParameterByName(nullptr,"TexelCoordsFilter");if(!texel)return;
        const auto pix=e->GetParameterByName(nullptr,"PixelCoordsFilter");if(!pix)return;
        D3DXPARAMETER_DESC d{};graphicsCheck(e->GetParameterDesc(pix,&d),"post filter desc");
        bytes=(d.Bytes>>3)*8;values.assign(bytes/4,0.0f);
        if(bytes)graphicsCheck(e->GetValue(texel,values.data(),bytes),"post filter value");
        pixel=pix;
    }
    void apply(ID3DXEffect* e,uint32_t w,uint32_t h)const{   // 013ab210 + SetValue (vtable 0x50)
        if(!pixel)return;const float iw=1.0f/static_cast<float>(w),ih=1.0f/static_cast<float>(h);std::vector<float> out(values.size());
        for(size_t i=0;i+1<values.size();i+=2){out[i]=values[i]*iw;out[i+1]=values[i+1]*ih;}
        e->SetValue(pixel,out.data(),bytes);
    }
};
struct Effect {
    std::string xml,file;std::unique_ptr<LegacyEffect> fx;uint32_t technique=0;Offsets offsets;
    void load(IDirect3DDevice9* device,const render::ShaderSources& sources,const ShaderDefinitions& defs,const std::string& base,int quality){
        xml=qualityShaderName(defs,base,quality);const auto* d=defs.find(xml);if(!d)throw std::runtime_error("post shader definition absent: "+xml);
        file=d->effect();technique=d->defaultTechnique();
        fx=std::make_unique<LegacyEffect>(device,sources,file,LegacyCompiler::OriginalFlags);fx->technique(technique);offsets.load(fx->get());
    }
    void texture(const char* semantic,IDirect3DBaseTexture9* t){if(fx->declares(semantic))fx->texture(semantic,t);}
    void vec(const char* semantic,const std::array<float,4>& v){const auto& p=fx->parameterInfo(semantic);if(p.handle)fx->get()->SetVector(p.handle,reinterpret_cast<const D3DXVECTOR4*>(v.data()));}
    void flt(const char* semantic,float v){const auto& p=fx->parameterInfo(semantic);if(p.handle)fx->get()->SetFloat(p.handle,v);}
};
}
struct D3D9PostProcess::Impl {
    IDirect3DDevice9* device;Settings settings;Sizes sizes;int quality=1;bool active=false,side=false;std::string status;Constants constants;
    ComPtr<IDirect3DTexture9> scene,down,square,bloom;                 // post +0x10, +0x220, +0x1d4, +0x2a4
    ComPtr<IDirect3DTexture9> effect,zbuffer,zscaled,sphere;           // ERTM +0xc, +0x14, +0x20, +0x28
    Effect s1,s2,s3,s4,after;                                          // +0x224, +0x228, +0x2ac, +0x304, +0x1d0
    ComPtr<IDirect3DSurface9> saved;bool entered=false;                // post+0x20
    SamplerLaw samplers;bool forced=false;
    void applySamplers(){for(DWORD i=0;i<samplers.stages;++i){device->SetSamplerState(i,D3DSAMP_MINFILTER,samplers.min);device->SetSamplerState(i,D3DSAMP_MAGFILTER,samplers.mag);
        device->SetSamplerState(i,D3DSAMP_MIPFILTER,samplers.mip);device->SetSamplerState(i,D3DSAMP_MAXANISOTROPY,samplers.maxAnisotropy);}}
    void create(IDirect3DTexture9** out,uint32_t w,uint32_t h,D3DFORMAT f,const char* what){graphicsCheck(device->CreateTexture(w,h,1,D3DUSAGE_RENDERTARGET,f,D3DPOOL_DEFAULT,out,nullptr),what);}
    void fill(IDirect3DTexture9* t,D3DCOLOR c){graphicsCheck(device->ColorFill(level0(t).Get(),nullptr,c),"post colour fill");}   // 012c8de0
    void unbindTextures(){for(DWORD i=0;i<8;++i)device->SetTexture(i,nullptr);}                                                 // vtable 0x104 x8
    void unbindExtraTargets(){for(DWORD i=1;i<4;++i)device->SetRenderTarget(i,nullptr);}                                           // vtable 0x94, 1..3
    void draw(Effect& e,const UvRect& uv){
        // 01256790: SetTechnique + Begin(D3DXFX_DONOTSAVESTATE); 013abfd0 per pass.
        auto* fx=e.fx->get();UINT passes=0;
        if(FAILED(fx->Begin(&passes,D3DXFX_DONOTSAVESTATE)))return;   // "Could NOT Begin!" (logged by the original, ignored)
        ComPtr<IDirect3DSurface9> target;graphicsCheck(device->GetRenderTarget(0,&target),"post quad target");D3DSURFACE_DESC d{};graphicsCheck(target->GetDesc(&d),"post quad size");
        const auto vertices=quad(d.Width,d.Height,uv);
        for(UINT p=0;p<passes;++p){
            fx->BeginPass(p);
            if(device->TestCooperativeLevel()==D3D_OK){   // 013ac38c "Device not ready!" skips the draw
                graphicsCheck(device->SetFVF(D3DFVF_XYZRHW|D3DFVF_TEX4),"post quad FVF");   // 0x404
                graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,vertices.data(),sizeof(QuadVertex)),"post quad draw");   // stride 0x30
            }
            fx->EndPass();
        }
        fx->End();
    }
    void scissored(const Rect& q,bool on){const RECT r{q.left,q.top,q.right,q.bottom};if(on)graphicsCheck(device->SetScissorRect(&r),"post scissor");device->SetRenderState(D3DRS_SCISSORTESTENABLE,on?TRUE:FALSE);}   // 0x12c / 0xae
    void stage1(){   // 013ab390
        const Rect src{static_cast<int32_t>(sizes.cropX),static_cast<int32_t>(sizes.cropY),static_cast<int32_t>(sizes.cropX+sizes.cropW),static_cast<int32_t>(sizes.cropY+sizes.cropH)};
        const auto dd=desc(down.Get());const auto uv=textureCoords(sizes.sceneW,sizes.sceneH,&src,dd.Width,dd.Height,nullptr);
        s1.offsets.apply(s1.fx->get(),sizes.sceneW,sizes.sceneH);
        graphicsCheck(device->SetRenderTarget(0,level0(down.Get()).Get()),"post S1 target");
        s1.texture("REPTextureSourceColor",scene.Get());draw(s1,uv);
    }
    void stage2(){   // 013ab550
        const auto dd=desc(down.Get()),sd=desc(square.Get());const Rect src=inflated(down.Get()),dst=inflated(square.Get());
        const auto uv=textureCoords(dd.Width,dd.Height,&src,sd.Width,sd.Height,&dst);
        s2.offsets.apply(s2.fx->get(),dd.Width,dd.Height);
        graphicsCheck(device->SetRenderTarget(0,level0(square.Get()).Get()),"post S2 target");
        s2.texture("REPTextureSourceColor",down.Get());
        if(auto h=s2.fx->get()->GetParameterByName(nullptr,"DirtRemove"))s2.fx->get()->SetFloat(h,constants.dirtRemove);
        if(auto h=s2.fx->get()->GetParameterByName(nullptr,"InvDirtRemove"))s2.fx->get()->SetFloat(h,1.0f/(1.0f-constants.dirtRemove));
        scissored(dst,true);draw(s2,uv);scissored(dst,false);
    }
    void stage3(){   // 013ab810
        const auto qd=desc(square.Get()),bd=desc(bloom.Get());const Rect src=inflated(square.Get()),dst=inflated(bloom.Get());
        const auto uv=textureCoords(qd.Width,qd.Height,&src,bd.Width,bd.Height,&dst);
        s3.offsets.apply(s3.fx->get(),qd.Width,qd.Height);
        graphicsCheck(device->SetRenderTarget(0,level0(bloom.Get()).Get()),"post S3 target");
        s3.texture("REPTextureSourceColor",square.Get());scissored(dst,true);draw(s3,uv);scissored(dst,false);
    }
    void stage4(const Frame& f){   // 013aba80
        auto& e=s4;
        e.texture("REPTexturePrevBlendTex",bloom.Get());e.texture("REPTextureSceneColor",scene.Get());
        // 01253160 slots 0xf..0x12 <- ctx+0x5c8..+0x5d4, written by ERTM start 013cb825..013cb857 (NULL when side targets are off).
        e.texture("REPEffectTexture",side?effect.Get():nullptr);e.texture("REPZBufferTexture",side?zbuffer.Get():nullptr);
        e.texture("REPZBufferScaledTexture",side?zscaled.Get():nullptr);e.texture("REPSphereTexture",side?sphere.Get():nullptr);
        const float range=f.farPlane-f.nearPlane;   // 013abc40..013abc87: (near, far, 1/(far-near), far-near)
        e.vec("REPCameraParameters",{f.nearPlane,f.farPlane,1.0f/range,range});
        e.vec("REPBackBufferParameters",{static_cast<float>(sizes.sceneW),static_cast<float>(sizes.sceneH),0,0});
        e.vec("REPSSAO_Parameters",constants.ssao);e.vec("REPSSAO_Parameters_2",constants.ssao2);e.flt("REPSSAO_Factor",constants.ssaoFactor);
        const float t=static_cast<float>(f.totalTime);e.vec("REPTimeParams",{t,static_cast<float>(f.frameTime),t,std::sin(t)});
        if(f.lighting)e.fx->environmentLighting(*f.lighting);   // REEnvStandardFogParams/Color (fog object ctx+0x480 +0x50/+0x2c)
        e.vec("REEnvFinalPassColor",constants.finalPassColor);
        graphicsCheck(device->SetRenderTarget(0,saved.Get()),"post S4 target");saved.Reset();entered=false;   // 013abf00..013abf48
        draw(e,UvRect{});
    }
};
D3D9PostProcess::D3D9PostProcess(IDirect3DDevice9* device,const render::ShaderSources& sources,const ShaderDefinitions& defs,uint32_t w,uint32_t h,const Settings& settings):impl_(std::make_unique<Impl>()){
    auto& m=*impl_;m.device=device;m.settings=settings;m.sizes=sizesFor(w,h);
    if(!settings.enabled){m.status="off (private switch)";return;}
    D3DCAPS9 caps{};graphicsCheck(device->GetDeviceCaps(&caps),"post caps");
    m.samplers=originalSamplerLaw(caps);
    m.quality=qualityFromShaderTarget(shaderTargetFromPixelShaderVersion(caps.PixelShaderVersion));
    // 013cbcc0(1): side targets + macros, only when the caps pass and their creation succeeds.
    if(settings.motionBlur||settings.ssao){
        if(!sideTargetCaps(caps))m.status="side targets refused by caps (013caa90); ";
        else try{
            m.create(&m.effect,w,h,D3DFMT_G16R16F,"Effect G16R16F");m.create(&m.zbuffer,w,h,D3DFMT_R32F,"ZBuffer R32F");
            m.create(&m.zscaled,w>>1,h>>1,D3DFMT_R32F,"ZBufferScaled R32F");
            graphicsCheck(device->CreateTexture(4,4,1,0,D3DFMT_A8R8G8B8,D3DPOOL_MANAGED,&m.sphere,nullptr),"Sphere4x4_16 texture");
            D3DLOCKED_RECT lock{};graphicsCheck(m.sphere->LockRect(0,&lock,nullptr,0),"Sphere4x4_16 lock");
            if(lock.Pitch!=16){m.sphere->UnlockRect(0);throw std::runtime_error("Sphere4x4_16 pitch");}
            const auto texels=sphereTexels();std::memcpy(lock.pBits,texels.data(),sizeof(texels));m.sphere->UnlockRect(0);
            std::vector<std::pair<std::string,std::string>> macros;
            if(settings.ssao)macros.emplace_back("SSAO_ENABLE","1");            // 013cbda3 (value 0x15d0eb4 = "1")
            if(settings.motionBlur)macros.emplace_back("SHADER_MB_ENABLE","1"); // 013cbdfc
            setLegacyEffectMacros(std::move(macros));m.side=true;
        }catch(const std::exception& e){m.effect.Reset();m.zbuffer.Reset();m.zscaled.Reset();m.sphere.Reset();m.status=std::string("side targets failed: ")+e.what()+"; ";}
    }
    try{   // 013ac440 order: scene target, down + S1/S2, bloom + S3, square + aftercombiner, final
        m.create(&m.scene,w,h,D3DFMT_A8R8G8B8,"post scene target");
        m.create(&m.down,m.sizes.downW,m.sizes.downH,D3DFMT_A8R8G8B8,"post down target");
        m.s1.load(device,sources,defs,"shaderppdown.xml",m.quality);m.s2.load(device,sources,defs,"shaderppdown2x.xml",m.quality);
        m.create(&m.bloom,m.sizes.bloomW,m.sizes.bloomH,D3DFMT_A8R8G8B8,"post bloom target");m.fill(m.bloom.Get(),0);
        m.s3.load(device,sources,defs,"shaderppbloom.xml",m.quality);
        m.create(&m.square,m.sizes.square,m.sizes.square,D3DFMT_A8R8G8B8,"post square target");m.fill(m.square.Get(),0);
        m.after.load(device,sources,defs,"shaderppaftercombiner.xml",m.quality);   // loaded, never drawn (as original)
        m.s4.load(device,sources,defs,"shaderppfinalhdrl.xml",m.quality);
        m.active=true;
    }catch(const std::exception& e){
        m.scene.Reset();m.down.Reset();m.bloom.Reset();m.square.Reset();m.status+=std::string("post failed: ")+e.what();
        if(m.side){setLegacyEffectMacros({});m.side=false;m.effect.Reset();m.zbuffer.Reset();m.zscaled.Reset();m.sphere.Reset();}
        return;
    }
    m.status+="on quality "+std::to_string(m.quality)+" ("+m.s4.xml+" -> "+m.s4.file+")";
    m.status+=std::string(" samplers ")+(m.samplers.min==D3DTEXF_ANISOTROPIC?"anisotropic x"+std::to_string(m.samplers.maxAnisotropy):"linear");
    if(m.side){m.status+=" side targets on";for(const auto& [n,v]:legacyEffectMacros())m.status+=" "+n+"="+v;}
}
D3D9PostProcess::~D3D9PostProcess(){if(impl_&&impl_->side)setLegacyEffectMacros({});}
bool D3D9PostProcess::active()const{return impl_->active;}
bool D3D9PostProcess::sideTargets()const{return impl_->side;}
int D3D9PostProcess::quality()const{return impl_->quality;}
const Sizes& D3D9PostProcess::sizes()const{return impl_->sizes;}
const std::string& D3D9PostProcess::status()const{return impl_->status;}
std::vector<std::string> D3D9PostProcess::effectFiles()const{auto& m=*impl_;if(!m.active)return {};return {m.s1.file,m.s2.file,m.s3.file,m.s4.file,m.after.file};}
void D3D9PostProcess::enter(D3DCOLOR clearColor){
    auto& m=*impl_;if(!m.active)return;
    m.saved.Reset();graphicsCheck(m.device->GetRenderTarget(0,&m.saved),"post save target");                     // 013aa8e0
    graphicsCheck(m.device->SetRenderTarget(0,level0(m.scene.Get()).Get()),"post scene redirect");m.entered=true;  // 013aa919
    graphicsCheck(m.device->SetRenderState(D3DRS_COLORWRITEENABLE,0xf),"post colour writes");                     // 013aa950
    graphicsCheck(m.device->Clear(0,nullptr,D3DCLEAR_TARGET,clearColor&0xffffffu,1.0f,0),"post scene clear");    // 013aa8e6/013aa973
}
void D3D9PostProcess::beginSideTargets(){
    auto& m=*impl_;if(!m.side||!m.entered)return;
    m.fill(m.effect.Get(),0);m.fill(m.zbuffer.Get(),0);                                                             // 013cb885/013cb8c1
    graphicsCheck(m.device->SetRenderTarget(1,level0(m.effect.Get()).Get()),"ERTM effect target");                  // 013cb90c
    graphicsCheck(m.device->SetRenderTarget(2,level0(m.zbuffer.Get()).Get()),"ERTM depth target");                  // 013cb95d
    m.device->SetRenderTarget(3,nullptr);                                                                           // 013cb9a2
}
void D3D9PostProcess::endSideTargets(){
    auto& m=*impl_;if(!m.side||!m.entered)return;
    m.unbindTextures();m.unbindExtraTargets();                                                                       // 013cba30..013cba6d
    if(FAILED(m.device->StretchRect(level0(m.zbuffer.Get()).Get(),nullptr,level0(m.zscaled.Get()).Get(),nullptr,D3DTEXF_LINEAR))){   // 013cbbe4
        // "Could not stretch rect!" -> 013cbcc0(0): side targets off. The port cannot recompile every loaded effect, so the
        // macros stay; the composite then samples NULL velocity/depth (0) = no blur, no occlusion (see POST_PROCESS_IMPL.md).
        m.side=false;m.status+=" [StretchRect failed: side targets off]";
    }
    m.unbindExtraTargets();                                                                                          // 013cbc90
}
void D3D9PostProcess::run(const Frame& f){
    auto& m=*impl_;if(!m.active||!m.entered)return;
    ComPtr<IDirect3DStateBlock9> before;graphicsCheck(m.device->CreateStateBlock(D3DSBT_ALL,&before),"post state save");
    m.device->SetRenderState(D3DRS_FOGENABLE,FALSE);                                                                   // 013ac4d5
    m.applySamplers();   // original global sampler law (the port's world frame sets LINEAR; restored by the state block)
    DWORD msaa=TRUE;m.device->GetRenderState(D3DRS_MULTISAMPLEANTIALIAS,&msaa);m.device->SetRenderState(D3DRS_MULTISAMPLEANTIALIAS,FALSE);   // 013ac4ec/013ac507
    try{
        m.stage1();m.unbindTextures();m.stage2();m.unbindTextures();m.stage3();m.unbindTextures();m.stage4(f);m.unbindTextures();
    }catch(...){if(m.entered){m.device->SetRenderTarget(0,m.saved.Get());m.saved.Reset();m.entered=false;}m.unbindExtraTargets();before->Apply();throw;}
    m.unbindExtraTargets();m.device->SetRenderState(D3DRS_MULTISAMPLEANTIALIAS,msaa);                                  // 013ac5cd..013ac60b
    before->Apply();
}
void D3D9PostProcess::forceSamplerFilter(D3DTEXTUREFILTERTYPE f){auto& m=*impl_;m.samplers.min=m.samplers.mag=f;m.samplers.maxAnisotropy=16;m.samplers.stages=8;m.forced=true;}
void D3D9PostProcess::abandon(){
    auto& m=*impl_;if(!m.entered)return;
    m.device->SetRenderTarget(0,m.saved.Get());m.saved.Reset();m.entered=false;m.unbindExtraTargets();
}
IDirect3DTexture9* D3D9PostProcess::scene()const{return impl_->scene.Get();}
IDirect3DTexture9* D3D9PostProcess::down()const{return impl_->down.Get();}
IDirect3DTexture9* D3D9PostProcess::square()const{return impl_->square.Get();}
IDirect3DTexture9* D3D9PostProcess::bloom()const{return impl_->bloom.Get();}
IDirect3DTexture9* D3D9PostProcess::velocity()const{return impl_->effect.Get();}
IDirect3DTexture9* D3D9PostProcess::depth()const{return impl_->zbuffer.Get();}
IDirect3DTexture9* D3D9PostProcess::depthScaled()const{return impl_->zscaled.Get();}
IDirect3DTexture9* D3D9PostProcess::sphere()const{return impl_->sphere.Get();}
Constants& D3D9PostProcess::constants(){return impl_->constants;}
}
