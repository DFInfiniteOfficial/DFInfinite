// DX11 original post-process graph. Each step names the original address it ports (POST_PROCESS_IMPL.md).
#include "post11_graph.hpp"
#include "original_program.hpp"
#include "effect_data.hpp"
#include "asset_io.hpp"
#include "environment_types.hpp"
#include <d3dcompiler.h>
#include <d3d11shader.h>
#include <algorithm>
#include <cfloat>
#include <cmath>
#include <cstring>
#include <stdexcept>
namespace df64::dx11::post11 {
namespace {
void check(HRESULT hr,const char* what){if(FAILED(hr))throw std::runtime_error(what);}
// Quad vertex shaders (the original S1..S3 passes have VertexShader = NULL and S4's vs_3_0 is bypassed by the XYZRHW
// FVF, measured by the D3D9 fixture). Output order follows the original pixel program's input signature.
const char* quadSource=R"(
struct VI{float4 pos:POSITION;float2 uv:TEXCOORD0;};
struct VOA{float4 tex:TEXCOORD0;float4 pos:SV_Position;};
struct VOB{float4 pos:SV_Position;float4 tex:TEXCOORD0;};
VOA vsA(VI i){VOA o;o.tex=float4(i.uv,0,1);o.pos=i.pos;return o;}
VOB vsB(VI i){VOB o;o.pos=i.pos;o.tex=float4(i.uv,0,1);return o;}
Texture2D<float> Source:register(t0);cbuffer Scale:register(b0){float4 SourceSize;float4 Ratio;};
// D3D9 StretchRect(R32F, LINEAR) as measured on the D3D9 HAL (post11_tests half-depth probe): bilinear at the destination
// pixel centre mapped over the full source, with the sub-texel position TRUNCATED to 1/256 (the D3D11 sampler rounds).
float4 depthDownscale(VOB i):SV_Target{
 const float2 p=(floor(i.pos.xy)+0.5)*Ratio.xy-0.5;const float2 b=floor(p);const float2 f=floor((p-b)*256.0)/256.0;
 const int2 m=int2(SourceSize.xy)-1;const int2 c0=clamp(int2(b),0,m),c1=clamp(int2(b)+1,0,m);
 const float a=Source.Load(int3(c0.x,c0.y,0)),bb=Source.Load(int3(c1.x,c0.y,0)),c=Source.Load(int3(c0.x,c1.y,0)),d=Source.Load(int3(c1.x,c1.y,0));
 return lerp(lerp(a,bb,f.x),lerp(c,d,f.x),f.y);}
)";
std::vector<uint8_t> compile(const char* entry,const char* profile){
    ComPtr<ID3DBlob> code,errors;
    if(FAILED(D3DCompile(quadSource,std::strlen(quadSource),"post11_quad",nullptr,nullptr,entry,profile,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors)))
        throw std::runtime_error(std::string("post11 quad shader: ")+(errors?static_cast<const char*>(errors->GetBufferPointer()):entry));
    const auto* p=static_cast<const uint8_t*>(code->GetBufferPointer());return {p,p+code->GetBufferSize()};
}
bool firstInputIsPosition(const std::vector<uint8_t>& ps){
    ComPtr<ID3D11ShaderReflection> r;check(D3DReflect(ps.data(),ps.size(),__uuidof(ID3D11ShaderReflection),&r),"post11 PS reflection");
    D3D11_SIGNATURE_PARAMETER_DESC d{};check(r->GetInputParameterDesc(0,&d),"post11 PS input");return d.SystemValueType==D3D_NAME_POSITION;
}
struct Vertex {float x,y,z,w,u,v;};
struct Target {
    ComPtr<ID3D11Texture2D> texture;ComPtr<ID3D11RenderTargetView> rtv;ComPtr<ID3D11ShaderResourceView> srv;uint32_t w=0,h=0;
    void create(ID3D11Device* d,uint32_t width,uint32_t height,DXGI_FORMAT f,const void* initial=nullptr,UINT pitch=0){
        w=width;h=height;D3D11_TEXTURE2D_DESC t{};t.Width=w;t.Height=h;t.MipLevels=1;t.ArraySize=1;t.Format=f;t.SampleDesc.Count=1;
        t.Usage=initial?D3D11_USAGE_IMMUTABLE:D3D11_USAGE_DEFAULT;t.BindFlags=D3D11_BIND_SHADER_RESOURCE|(initial?0u:unsigned(D3D11_BIND_RENDER_TARGET));
        D3D11_SUBRESOURCE_DATA s{initial,pitch,0};check(d->CreateTexture2D(&t,initial?&s:nullptr,&texture),"post11 texture");
        if(!initial)check(d->CreateRenderTargetView(texture.Get(),nullptr,&rtv),"post11 RTV");
        check(d->CreateShaderResourceView(texture.Get(),nullptr,&srv),"post11 SRV");
    }
};
struct Stage {
    std::unique_ptr<OriginalProgram> program;bool positionFirst=false;render::EffectData data;
    std::string address(const std::string& sampler)const{for(const auto& s:data.samplers)if(s.name==sampler)for(const auto& [k,v]:s.states){std::string a=k,b=v;
        std::transform(a.begin(),a.end(),a.begin(),[](unsigned char c){return char(std::tolower(c));});std::transform(b.begin(),b.end(),b.begin(),[](unsigned char c){return char(std::tolower(c));});
        if(a=="addressu")return b;}return "clamp";}
};
}
struct PostGraph11::Impl {
    Device& device;Options options;post::Sizes sizes;post::Constants constants;bool active=false,side=false;
    Target scene,down,square,bloom,velocity,depth,depthScaled,sphere;
    Stage s1,s2,s3,s4;std::vector<uint8_t> vsA,vsB;ComPtr<ID3D11VertexShader> copyVs;ComPtr<ID3D11PixelShader> copyPs;
    ComPtr<ID3D11InputLayout> layout;ComPtr<ID3D11Buffer> quad,scaleConstants;
    ComPtr<ID3D11SamplerState> clampLaw,wrapLaw,linearClamp;ComPtr<ID3D11RasterizerState> plain,scissor;
    ComPtr<ID3D11DepthStencilState> noDepth;ComPtr<ID3D11BlendState> opaque;ID3D11DepthStencilView* sceneDepth=nullptr;
    explicit Impl(Device& d):device(d){}
    void load(Stage& s,const std::string& variant,const char* effect){
        s.data=render::readEffectData(readAsset(options.packs/variant/effect/L"effect.dfe"));if(s.data.techniques.empty()||s.data.techniques[0].passes.empty())throw std::runtime_error(std::string("post11 technique missing: ")+effect);
        const auto& pass=s.data.techniques[0].passes[0];   // VertexShader = NULL (S1..S3) / bypassed vs_3_0 (S4): quad VS below
        if(pass.pixel>=s.data.programs.size()||!s.data.programs[pass.pixel].failure.empty()||s.data.programs[pass.pixel].vertex)throw std::runtime_error(std::string("post11 pixel program missing: ")+effect);
        const auto& ps=s.data.programs[pass.pixel].bytecode;s.positionFirst=firstInputIsPosition(ps);
        std::vector<SemanticName> semantics;for(const auto& u:s.data.uniforms)semantics.push_back({u.first,u.second});
        s.program=std::make_unique<OriginalProgram>(device,s.positionFirst?vsB:vsA,ps,semantics);
    }
    void bindSamplers(Stage& s,ID3D11ShaderResourceView* const* views,const char* const* names,size_t n){
        for(size_t i=0;i<n;++i){s.program->texture(names[i],views[i]);s.program->sampler(names[i],s.address(names[i])=="wrap"?wrapLaw.Get():clampLaw.Get());}
    }
    void draw(ID3D11DeviceContext* c,Stage& s,ID3D11RenderTargetView* target,uint32_t w,uint32_t h,const post::UvRect& uv,const post::Rect* scissorRect){
        // 013abfd0 quad at -0.5 in D3D9 pixels -> DX11 pixel-centre grid (+0.5) -> NDC.
        const auto q=post::quad(w,h,uv);Vertex v[4];
        for(int i=0;i<4;++i)v[i]={(q[i].x+0.5f)/float(w)*2.0f-1.0f,1.0f-(q[i].y+0.5f)/float(h)*2.0f,q[i].z,1.0f,q[i].uv[0],q[i].uv[1]};
        D3D11_MAPPED_SUBRESOURCE m{};check(c->Map(quad.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&m),"post11 quad map");std::memcpy(m.pData,v,sizeof v);c->Unmap(quad.Get(),0);
        c->OMSetRenderTargets(1,&target,nullptr);D3D11_VIEWPORT vp{0,0,float(w),float(h),0,1};c->RSSetViewports(1,&vp);
        if(scissorRect){const D3D11_RECT r{scissorRect->left,scissorRect->top,scissorRect->right,scissorRect->bottom};c->RSSetScissorRects(1,&r);c->RSSetState(scissor.Get());}else c->RSSetState(plain.Get());
        c->OMSetDepthStencilState(noDepth.Get(),0);c->OMSetBlendState(opaque.Get(),nullptr,0xffffffffu);
        const UINT stride=sizeof(Vertex),offset=0;ID3D11Buffer* b=quad.Get();c->IASetVertexBuffers(0,1,&b,&stride,&offset);c->IASetInputLayout(layout.Get());
        c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);s.program->bind(c);c->Draw(4,0);
        ID3D11ShaderResourceView* none[8]={};c->PSSetShaderResources(0,8,none);   // SetTexture(0..7, NULL) after each stage
    }
};
PostGraph11::PostGraph11(Device& device,uint32_t w,uint32_t h,const Options& o):impl_(std::make_unique<Impl>(device)){
    auto& m=*impl_;m.options=o;m.sizes=post::sizesFor(w,h);if(!o.settings.enabled)return;auto* d=device.device();
    m.side=o.settings.motionBlur||o.settings.ssao;
    const std::string variant=o.settings.motionBlur&&o.settings.ssao?"mb_ssao":o.settings.motionBlur?"mb":o.settings.ssao?"ssao":"plain";
    m.vsA=compile("vsA","vs_5_0");m.vsB=compile("vsB","vs_5_0");
    {const auto c=compile("vsB","vs_5_0");check(d->CreateVertexShader(c.data(),c.size(),nullptr,&m.copyVs),"post11 copy VS");
     const auto p=compile("depthDownscale","ps_5_0");check(d->CreatePixelShader(p.data(),p.size(),nullptr,&m.copyPs),"post11 copy PS");}
    const D3D11_INPUT_ELEMENT_DESC layout[]={{"POSITION",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};
    check(d->CreateInputLayout(layout,2,m.vsA.data(),m.vsA.size(),&m.layout),"post11 layout");
    {D3D11_BUFFER_DESC cb{};cb.ByteWidth=32;cb.Usage=D3D11_USAGE_DEFAULT;cb.BindFlags=D3D11_BIND_CONSTANT_BUFFER;check(d->CreateBuffer(&cb,nullptr,&m.scaleConstants),"post11 depth scale constants");}
    D3D11_BUFFER_DESC bd{};bd.ByteWidth=4*sizeof(Vertex);bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_VERTEX_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(d->CreateBuffer(&bd,nullptr,&m.quad),"post11 quad");
    auto sampler=[&](D3D11_FILTER f,D3D11_TEXTURE_ADDRESS_MODE a,UINT aniso,ComPtr<ID3D11SamplerState>& out){D3D11_SAMPLER_DESC s{};s.Filter=f;s.AddressU=s.AddressV=s.AddressW=a;s.MaxAnisotropy=aniso;s.MaxLOD=FLT_MAX;s.ComparisonFunc=D3D11_COMPARISON_NEVER;check(d->CreateSamplerState(&s,&out),"post11 sampler");};
    const auto law=o.linearFilter?D3D11_FILTER_MIN_MAG_MIP_LINEAR:D3D11_FILTER_ANISOTROPIC;const UINT aniso=o.linearFilter?1:std::max(1u,o.maxAnisotropy);
    sampler(law,D3D11_TEXTURE_ADDRESS_CLAMP,aniso,m.clampLaw);sampler(law,D3D11_TEXTURE_ADDRESS_WRAP,aniso,m.wrapLaw);sampler(D3D11_FILTER_MIN_MAG_MIP_LINEAR,D3D11_TEXTURE_ADDRESS_CLAMP,1,m.linearClamp);
    D3D11_RASTERIZER_DESC r{};r.FillMode=D3D11_FILL_SOLID;r.CullMode=D3D11_CULL_NONE;r.DepthClipEnable=TRUE;check(d->CreateRasterizerState(&r,&m.plain),"post11 raster");
    r.ScissorEnable=TRUE;check(d->CreateRasterizerState(&r,&m.scissor),"post11 scissor raster");
    D3D11_DEPTH_STENCIL_DESC z{};z.DepthEnable=FALSE;z.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ZERO;z.DepthFunc=D3D11_COMPARISON_ALWAYS;check(d->CreateDepthStencilState(&z,&m.noDepth),"post11 depth state");
    D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;b.RenderTarget[0].SrcBlend=b.RenderTarget[0].SrcBlendAlpha=D3D11_BLEND_ONE;
    b.RenderTarget[0].DestBlend=b.RenderTarget[0].DestBlendAlpha=D3D11_BLEND_ZERO;b.RenderTarget[0].BlendOp=b.RenderTarget[0].BlendOpAlpha=D3D11_BLEND_OP_ADD;check(d->CreateBlendState(&b,&m.opaque),"post11 blend");
    if(m.side){   // 013caae0 + 013cb180
        m.velocity.create(d,w,h,DXGI_FORMAT_R16G16_FLOAT);m.depth.create(d,w,h,DXGI_FORMAT_R32_FLOAT);m.depthScaled.create(d,m.sizes.depthW,m.sizes.depthH,DXGI_FORMAT_R32_FLOAT);
        const auto texels=post::sphereTexels();m.sphere.create(d,4,4,DXGI_FORMAT_B8G8R8A8_UNORM,texels.data(),16);
    }
    const auto& s=m.sizes;const float zero[4]={0,0,0,0};auto* c=device.context();   // 013ac440 order
    m.scene.create(d,w,h,DXGI_FORMAT_B8G8R8A8_UNORM);m.down.create(d,s.downW,s.downH,DXGI_FORMAT_B8G8R8A8_UNORM);
    m.bloom.create(d,s.bloomW,s.bloomH,DXGI_FORMAT_B8G8R8A8_UNORM);c->ClearRenderTargetView(m.bloom.rtv.Get(),zero);     // ColorFill 0 (013aab7f)
    m.square.create(d,s.square,s.square,DXGI_FORMAT_B8G8R8A8_UNORM);c->ClearRenderTargetView(m.square.rtv.Get(),zero);  // ColorFill 0 (013aaac1)
    m.load(m.s1,variant,"pp_down4");m.load(m.s2,variant,"pp_down2");m.load(m.s3,variant,"pp_bloom4");m.load(m.s4,variant,"pp_finalhdrl_3");
    m.active=true;
}
PostGraph11::~PostGraph11()=default;
bool PostGraph11::active()const{return impl_->active;}
bool PostGraph11::sideTargets()const{return impl_->side;}
const post::Sizes& PostGraph11::sizes()const{return impl_->sizes;}
post::Constants& PostGraph11::constants(){return impl_->constants;}
void PostGraph11::begin(ID3D11DeviceContext* c,uint32_t color,ID3D11DepthStencilView* depth){
    auto& m=*impl_;if(!m.active)return;m.sceneDepth=depth;
    const float rgb0[4]={float((color>>16)&0xff)/255.0f,float((color>>8)&0xff)/255.0f,float(color&0xff)/255.0f,0.0f};   // colour & 0xFFFFFF
    c->ClearRenderTargetView(m.scene.rtv.Get(),rgb0);
    if(m.side){const float zero[4]={0,0,0,0};c->ClearRenderTargetView(m.velocity.rtv.Get(),zero);c->ClearRenderTargetView(m.depth.rtv.Get(),zero);
        ID3D11RenderTargetView* t[3]={m.scene.rtv.Get(),m.velocity.rtv.Get(),m.depth.rtv.Get()};c->OMSetRenderTargets(3,t,depth);}
    else{ID3D11RenderTargetView* t=m.scene.rtv.Get();c->OMSetRenderTargets(1,&t,depth);}
}
void PostGraph11::endSideTargets(ID3D11DeviceContext* c){
    auto& m=*impl_;if(!m.active||!m.side)return;
    ID3D11ShaderResourceView* none[8]={};c->PSSetShaderResources(0,8,none);
    // StretchRect(ZBuffer -> ZBufferScaled, LINEAR) lowering: explicit bilinear (depthDownscale) reproducing the measured
    // D3D9 HAL law; 2:1 sizes are exact either way, odd back-buffer sizes need the 1/256 truncation (post11_tests probe).
    ID3D11RenderTargetView* t=m.depthScaled.rtv.Get();c->OMSetRenderTargets(1,&t,nullptr);D3D11_VIEWPORT vp{0,0,float(m.depthScaled.w),float(m.depthScaled.h),0,1};c->RSSetViewports(1,&vp);
    const auto q=post::quad(m.depthScaled.w,m.depthScaled.h,post::UvRect{});Vertex v[4];
    for(int i=0;i<4;++i)v[i]={(q[i].x+0.5f)/float(m.depthScaled.w)*2.0f-1.0f,1.0f-(q[i].y+0.5f)/float(m.depthScaled.h)*2.0f,0.5f,1.0f,q[i].uv[0],q[i].uv[1]};
    D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.quad.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"post11 quad map");std::memcpy(map.pData,v,sizeof v);c->Unmap(m.quad.Get(),0);
    const UINT stride=sizeof(Vertex),offset=0;ID3D11Buffer* b=m.quad.Get();c->IASetVertexBuffers(0,1,&b,&stride,&offset);c->IASetInputLayout(m.layout.Get());c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    c->RSSetState(m.plain.Get());c->OMSetDepthStencilState(m.noDepth.Get(),0);c->OMSetBlendState(m.opaque.Get(),nullptr,0xffffffffu);
    c->VSSetShader(m.copyVs.Get(),nullptr,0);c->PSSetShader(m.copyPs.Get(),nullptr,0);ID3D11ShaderResourceView* src=m.depth.srv.Get();c->PSSetShaderResources(0,1,&src);
    const float k[8]={float(m.depth.w),float(m.depth.h),0,0,float(m.depth.w)/float(m.depthScaled.w),float(m.depth.h)/float(m.depthScaled.h),0,0};
    c->UpdateSubresource(m.scaleConstants.Get(),0,nullptr,k,0,0);ID3D11Buffer* cb=m.scaleConstants.Get();c->PSSetConstantBuffers(0,1,&cb);c->Draw(4,0);c->PSSetShaderResources(0,8,none);
    ID3D11RenderTargetView* scene=m.scene.rtv.Get();c->OMSetRenderTargets(1,&scene,m.sceneDepth);   // RT1..3 = NULL, RT0 stays the scene
}
void PostGraph11::run(ID3D11DeviceContext* c,const post::Frame& f,ID3D11RenderTargetView* back){
    auto& m=*impl_;if(!m.active)return;const auto& s=m.sizes;
    {   // S1 013ab390: centred W8 x H8 crop -> W8/4 x H8/4, one tap (DownFilterSimple)
        const post::Rect src{int32_t(s.cropX),int32_t(s.cropY),int32_t(s.cropX+s.cropW),int32_t(s.cropY+s.cropH)};
        ID3D11ShaderResourceView* v[]={m.scene.srv.Get()};const char* n[]={"SrcColorSampler"};m.bindSamplers(m.s1,v,n,1);
        m.draw(c,m.s1,m.down.rtv.Get(),s.downW,s.downH,post::textureCoords(s.sceneW,s.sceneH,&src,s.downW,s.downH,nullptr),nullptr);
    }
    {   // S2 013ab550: T_down shrunk 1 -> square shrunk 1, scissor; DownFilterAlpha1x (DirtRemove/InvDirtRemove unread)
        const post::Rect src{1,1,int32_t(s.downW)-1,int32_t(s.downH)-1},dst{1,1,int32_t(s.square)-1,int32_t(s.square)-1};
        ID3D11ShaderResourceView* v[]={m.down.srv.Get()};const char* n[]={"SrcColorSampler"};m.bindSamplers(m.s2,v,n,1);
        m.draw(c,m.s2,m.square.rtv.Get(),s.square,s.square,post::textureCoords(s.downW,s.downH,&src,s.square,s.square,&dst),&dst);
    }
    {   // S3 013ab810: square shrunk 1 -> bloom shrunk 1, scissor; BloomFilter with TexelCoordsFilter = 0 (default) = one tap
        const post::Rect src{1,1,int32_t(s.square)-1,int32_t(s.square)-1},dst{1,1,int32_t(s.bloomW)-1,int32_t(s.bloomH)-1};
        ID3D11ShaderResourceView* v[]={m.square.srv.Get()};const char* n[]={"SrcColorSampler"};m.bindSamplers(m.s3,v,n,1);
        m.draw(c,m.s3,m.bloom.rtv.Get(),s.bloomW,s.bloomH,post::textureCoords(s.square,s.square,&src,s.bloomW,s.bloomH,&dst),&dst);
    }
    {   // S4 013aba80 into the back buffer
        auto& p=*m.s4.program;const float range=f.farPlane-f.nearPlane;
        const float cam[4]={f.nearPlane,f.farPlane,1.0f/range,range},bb[2]={float(s.sceneW),float(s.sceneH)};
        p.floats("REPCameraParameters",cam,4);p.floats("REPBackBufferParameters",bb,2);
        p.floats("REPSSAO_Parameters",m.constants.ssao.data(),4);p.floats("REPSSAO_Parameters_2",m.constants.ssao2.data(),4);p.floats("REPSSAO_Factor",&m.constants.ssaoFactor,1);
        const float t=float(f.totalTime),time[4]={t,float(f.frameTime),t,std::sin(t)};p.floats("REPTimeParams",time,4);
        if(f.lighting){p.floats("REEnvStandardFogParams",f.lighting->fogParams.data(),4);p.floats("REEnvStandardFogColor",f.lighting->fogColor.data(),4);}
        ID3D11ShaderResourceView* v[]={m.bloom.srv.Get(),m.scene.srv.Get(),m.velocity.srv.Get(),m.depth.srv.Get(),m.depthScaled.srv.Get(),m.sphere.srv.Get()};
        const char* n[]={"BloomSampler","SceneSampler","VelocitySampler","ZBufferSampler","ZBufferScaledSampler","Sphere4x4_16_Sampler"};
        m.bindSamplers(m.s4,v,n,m.side?6:2);
        m.draw(c,m.s4,back,s.sceneW,s.sceneH,post::UvRect{},nullptr);
    }
}
ID3D11Texture2D* PostGraph11::scene()const{return impl_->scene.texture.Get();}
ID3D11Texture2D* PostGraph11::down()const{return impl_->down.texture.Get();}
ID3D11Texture2D* PostGraph11::square()const{return impl_->square.texture.Get();}
ID3D11Texture2D* PostGraph11::bloom()const{return impl_->bloom.texture.Get();}
ID3D11Texture2D* PostGraph11::velocity()const{return impl_->velocity.texture.Get();}
ID3D11Texture2D* PostGraph11::depth()const{return impl_->depth.texture.Get();}
ID3D11Texture2D* PostGraph11::depthScaled()const{return impl_->depthScaled.texture.Get();}
}
