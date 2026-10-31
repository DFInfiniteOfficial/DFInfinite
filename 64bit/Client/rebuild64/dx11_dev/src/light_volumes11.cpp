#include "light_volumes11.hpp"
#include "asset_io.hpp"
#include "shadow_geometry.hpp"
#include <d3d9.h>
#include <d3dx9.h>
#include <d3dcompiler.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <stdexcept>
namespace df64::dx11::lightvol {
namespace {
void checked(HRESULT status,const char* why){if(FAILED(status))throw std::runtime_error(std::string("light volumes: ")+why);}
render::MeshData meshData(const void* v,size_t vertexCount,UINT stride,const void* ix,size_t indexCount,bool wide,const std::vector<render::Attribute>& attributes){
    render::MeshData m;m.vertexCount=static_cast<uint32_t>(vertexCount);m.indexCount=static_cast<uint32_t>(indexCount);m.stride=stride;m.indexFormat=wide?render::IndexFormat::UInt32:render::IndexFormat::UInt16;m.attributes=attributes;
    m.vertices.assign(static_cast<const uint8_t*>(v),static_cast<const uint8_t*>(v)+vertexCount*stride);m.indices.assign(static_cast<const uint8_t*>(ix),static_cast<const uint8_t*>(ix)+indexCount*(wide?4:2));return m;}
render::Attribute attribute(uint32_t offset,render::VertexFormat format,render::Semantic semantic){render::Attribute a;a.offset=offset;a.format=format;a.semantic=semantic;a.semanticIndex=0;return a;}
// Pre-transformed full-viewport strip (D3D9 integer pixel centres), stage-0 MODULATE(NULL texture = 1, diffuse).
const char* compositeHlsl=R"(cbuffer C:register(b0){float4 viewport;float4 nullTexture;};
struct I{float4 p:POSITIONT;float4 c:COLOR;};struct O{float4 p:SV_Position;float4 c:COLOR;};
O vs(I i){O o;float w=1/i.p.w;o.p=float4(((i.p.x+.5-viewport.x)/viewport.z*2-1)*w,(1-(i.p.y+.5-viewport.y)/viewport.w*2)*w,i.p.z*w,w);o.c=i.c.bgra;return o;}
float4 ps(O i):SV_Target{return nullTexture*i.c;}
float4 nullps():SV_Target{return 0;})";
std::vector<uint8_t> compile(const char* entry,const char* profile){ComPtr<ID3DBlob> code,err;
    if(FAILED(D3DCompile(compositeHlsl,std::strlen(compositeHlsl),"light_volume_composite",nullptr,nullptr,entry,profile,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&err)))throw std::runtime_error(err?static_cast<const char*>(err->GetBufferPointer()):"light composite compile");
    return {static_cast<const uint8_t*>(code->GetBufferPointer()),static_cast<const uint8_t*>(code->GetBufferPointer())+code->GetBufferSize()};}
std::vector<SemanticName> semantics(const render::EffectData& d){std::vector<SemanticName> out;for(const auto& u:d.uniforms)out.push_back({u.first,u.second});return out;}
// Volume passes run on inherited one-sided stencil (the port sets TWOSIDEDSTENCILMODE=FALSE; T0 never sets it).
render::EffectState volumeInherited(){render::EffectState s;s.twoSidedStencil=false;return s;}
}
uint32_t packPalette(const std::array<float,4>& color){
    uint32_t packed=0;for(size_t i=0;i<4;++i){const float c=color[i];if(!std::isfinite(c))throw std::runtime_error("nonfinite light palette");
        const auto n=static_cast<uint32_t>(std::lrint(std::clamp(c,0.0f,1.0f)*255.0f+.5f));packed|=n<<(i==0?16:i==1?8:i==2?0:24);}
    return packed;}
render::EffectState bloodComposite(){render::EffectState s;
    s.colorWriteMask=7;s.cull=render::EffectCull::CounterClockwise;s.depth=false;s.stencil=true;s.fog=false;s.blend=true;
    s.sourceBlend=render::EffectBlend::SourceAlpha;s.destinationBlend=render::EffectBlend::InverseSourceAlpha;
    s.stencilReference=1;s.stencilFaces.compare=render::EffectCompare::LessEqual;s.stencilFaces.pass=render::EffectStencilOp::Zero;return s;}
render::EffectState sphereComposite(){render::EffectState s;
    s.colorWriteMask=15;s.cull=render::EffectCull::CounterClockwise;s.depth=false;s.stencil=true;s.fog=false;s.blend=true;
    s.sourceBlend=render::EffectBlend::SourceColor;s.destinationBlend=render::EffectBlend::InverseSourceColor;
    s.stencilReference=1;s.stencilFaces.compare=render::EffectCompare::LessEqual;s.stencilFaces.pass=render::EffectStencilOp::Zero;return s;}

// ---- original D3DX geometry ----
struct VolumeGeometry::Impl {
    HMODULE module=nullptr;HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;
    template<class F> F get(const char* name){auto a=GetProcAddress(module,name);if(!a)throw std::runtime_error(std::string("d3dx9_32 export missing: ")+name);F f=nullptr;static_assert(sizeof(f)==sizeof(a));std::memcpy(&f,&a,sizeof f);return f;}
    Impl(){
        module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);if(!module)throw std::runtime_error("original D3DX9_32 runtime missing");
        try{window=CreateWindowExW(0,L"STATIC",L"DF64 dx11 light volume loader",WS_POPUP,0,0,8,8,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("light volume loader window");
            api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("D3D9 runtime (light volume loader)");
            D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=8;pp.BackBufferFormat=D3DFMT_UNKNOWN;
            checked(api->CreateDevice(D3DADAPTER_DEFAULT,D3DDEVTYPE_NULLREF,window,D3DCREATE_SOFTWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"NULLREF loader device");}
        catch(...){release();throw;}
    }
    void release(){device.Reset();api.Reset();if(window)DestroyWindow(window);window=nullptr;if(module)FreeLibrary(module);module=nullptr;}
    ~Impl(){release();}
    static render::MeshData copy(ID3DXMesh* mesh,const std::vector<render::Attribute>& attributes){
        const bool wide=(mesh->GetOptions()&D3DXMESH_32BIT)!=0;void* v=nullptr;void* i=nullptr;
        checked(mesh->LockVertexBuffer(D3DLOCK_READONLY,&v),"vertex lock");
        if(FAILED(mesh->LockIndexBuffer(D3DLOCK_READONLY,&i))){mesh->UnlockVertexBuffer();throw std::runtime_error("light volumes: index lock");}
        auto out=meshData(v,mesh->GetNumVertices(),mesh->GetNumBytesPerVertex(),i,size_t(mesh->GetNumFaces())*3,wide,attributes);
        mesh->UnlockIndexBuffer();mesh->UnlockVertexBuffer();return out;}
};
VolumeGeometry::VolumeGeometry():impl_(std::make_unique<Impl>()){}
VolumeGeometry::~VolumeGeometry()=default;
render::MeshData VolumeGeometry::splat(const std::vector<uint8_t>& bytes){
    auto& m=*impl_;ComPtr<ID3DXMesh> source,prepared;
    checked(m.get<decltype(&D3DXLoadMeshFromXInMemory)>("D3DXLoadMeshFromXInMemory")(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_SYSTEMMEM,m.device.Get(),nullptr,nullptr,nullptr,nullptr,&source),"projected original X mesh");
    checked(source->CloneMeshFVF(D3DXMESH_SYSTEMMEM|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,m.device.Get(),&prepared),"projected source declaration");
    if(prepared->GetNumFaces()>100000)throw std::runtime_error("projected source face budget");
    std::vector<DWORD> adjacency(size_t(prepared->GetNumFaces())*3),reps(prepared->GetNumVertices());
    checked(prepared->GenerateAdjacency(.0001f,adjacency.data()),"projected adjacency");checked(prepared->ConvertAdjacencyToPointReps(adjacency.data(),reps.data()),"projected point representatives");
    lights::ShadowVertex* vs=nullptr;checked(prepared->LockVertexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&vs)),"projected source vertex lock");
    std::vector<lights::ShadowV3> positions;positions.reserve(prepared->GetNumVertices());for(DWORD i=0;i<prepared->GetNumVertices();++i)positions.push_back(vs[i].position);prepared->UnlockVertexBuffer();
    DWORD* is=nullptr;checked(prepared->LockIndexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&is)),"projected source index lock");const std::vector<uint32_t> ix(is,is+size_t(prepared->GetNumFaces())*3);prepared->UnlockIndexBuffer();
    const auto g=lights::shadowGeometry(positions,ix,std::vector<uint32_t>(reps.begin(),reps.end()));
    static_assert(sizeof(lights::ShadowVertex)==24);
    return meshData(g.vertices.data(),g.vertices.size(),24,g.indices.data(),g.indices.size(),true,{attribute(0,render::VertexFormat::Float3,render::Semantic::Position),attribute(12,render::VertexFormat::Float3,render::Semantic::Normal)});
}
render::MeshData VolumeGeometry::sphere(){
    auto& m=*impl_;ComPtr<ID3DXMesh> generated,volume;
    checked(m.get<decltype(&D3DXCreateSphere)>("D3DXCreateSphere")(m.device.Get(),.1f,10,10,&generated,nullptr),"original outer sphere");
    checked(generated->CloneMeshFVF(D3DXMESH_SYSTEMMEM,D3DFVF_XYZ,m.device.Get(),&volume),"outer sphere FVF");
    return Impl::copy(volume.Get(),{attribute(0,render::VertexFormat::Float3,render::Semantic::Position)});
}
render::MeshData VolumeGeometry::polygon(){
    auto& m=*impl_;ComPtr<ID3DXMesh> generated,prepared;
    checked(m.get<decltype(&D3DXCreatePolygon)>("D3DXCreatePolygon")(m.device.Get(),1,4,&generated,nullptr),"original sphere light polygon");
    checked(generated->CloneMeshFVF(D3DXMESH_SYSTEMMEM,D3DFVF_XYZ|D3DFVF_TEX1,m.device.Get(),&prepared),"sphere light FVF");
    struct Vertex {float x,y,z,u,v;};static_assert(sizeof(Vertex)==20);Vertex* vertices=nullptr;
    checked(prepared->LockVertexBuffer(0,reinterpret_cast<void**>(&vertices)),"sphere light vertices");
    // Same corner UVs as SphereRenderer::Impl::geometry.
    for(DWORD i=0;i<prepared->GetNumVertices();++i){auto& v=vertices[i];if(std::abs(v.x)>=.01f){v.u=v.x>0?1.0f:0.0f;v.v=v.x>0?0.0f:1.0f;}else if(v.y<0){v.u=1;v.v=1;}else if(v.y>0){v.u=0;v.v=0;}else {v.u=.5f;v.v=.5f;}}
    prepared->UnlockVertexBuffer();
    return Impl::copy(prepared.Get(),{attribute(0,render::VertexFormat::Float3,render::Semantic::Position),attribute(12,render::VertexFormat::Float2,render::Semantic::TexCoord)});
}

// ---- stencil volumes + composite ----
struct StencilVolumes11::Impl {
    struct Volume {render::EffectData data;std::vector<uint8_t> vs;std::unique_ptr<OriginalProgram> program;std::unique_ptr<PassState> p0,p1;};
    Device& gpu;Volume splat,sphere;std::unique_ptr<PassState> bloodState,sphereState;
    ComPtr<ID3D11VertexShader> cvs;ComPtr<ID3D11PixelShader> cps;ComPtr<ID3D11InputLayout> layout;ComPtr<ID3D11Buffer> vb,cb;
    Impl(Device& g,const std::filesystem::path& effects):gpu(g){
        const auto nullPs=compile("nullps","ps_5_0");
        const auto load=[&](Volume& v,const wchar_t* name){
            v.data=render::readEffectData(readAsset(effects/name/L"effect.dfe"));const auto& t=v.data.techniques.at(0);
            if(t.passes.size()!=2)throw std::runtime_error("light volume T0 is not two passes");const auto& a=t.passes[0];const auto& b=t.passes[1];
            if(a.pixel!=UINT32_MAX||b.pixel!=UINT32_MAX||a.vertex!=b.vertex||a.vertex>=v.data.programs.size())throw std::runtime_error("light volume T0 passes are not null-PS with one VS");
            v.vs=v.data.programs[a.vertex].bytecode;v.program=std::make_unique<OriginalProgram>(gpu,v.vs,nullPs,semantics(v.data));
            const auto s0=render::resolveEffectPassState(a,volumeInherited());const auto s1=render::resolveEffectPassState(b,s0);
            v.p0=std::make_unique<PassState>(gpu,s0);v.p1=std::make_unique<PassState>(gpu,s1);};
        load(splat,L"splatterlight");load(sphere,L"sphericallight");
        bloodState=std::make_unique<PassState>(gpu,bloodComposite());sphereState=std::make_unique<PassState>(gpu,sphereComposite());
        const auto v=compile("vs","vs_5_0"),p=compile("ps","ps_5_0");
        checked(gpu.device()->CreateVertexShader(v.data(),v.size(),nullptr,&cvs),"composite VS");checked(gpu.device()->CreatePixelShader(p.data(),p.size(),nullptr,&cps),"composite PS");
        const D3D11_INPUT_ELEMENT_DESC e[]={{"POSITIONT",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"COLOR",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};
        checked(gpu.device()->CreateInputLayout(e,2,v.data(),v.size(),&layout),"composite layout");
        D3D11_BUFFER_DESC d{};d.ByteWidth=80;d.Usage=D3D11_USAGE_DEFAULT;d.BindFlags=D3D11_BIND_VERTEX_BUFFER;checked(gpu.device()->CreateBuffer(&d,nullptr,&vb),"composite VB");
        d.ByteWidth=32;d.BindFlags=D3D11_BIND_CONSTANT_BUFFER;checked(gpu.device()->CreateBuffer(&d,nullptr,&cb),"composite CB");
    }
    void passes(ID3D11DeviceContext* c,Volume& v,const OriginalMesh& mesh){
        for(const PassState* s:{v.p0.get(),v.p1.get()}){s->bind(c,nullptr);v.program->bind(c);c->PSSetShader(nullptr,nullptr,0);mesh.draw(c,0,mesh.indexCount);}}
};
StencilVolumes11::StencilVolumes11(Device& g,const std::filesystem::path& effects):impl_(std::make_unique<Impl>(g,effects)){}
StencilVolumes11::~StencilVolumes11()=default;
const std::vector<uint8_t>& StencilVolumes11::vertexShader(Kind k)const{return k==Kind::Splat?impl_->splat.vs:impl_->sphere.vs;}
void StencilVolumes11::clearStencil(ID3D11DeviceContext* c,ID3D11DepthStencilView* ds){if(!ds)throw std::runtime_error("light volumes: no depth-stencil target");c->ClearDepthStencilView(ds,D3D11_CLEAR_STENCIL,1,0);}
void StencilVolumes11::splat(ID3D11DeviceContext* c,const OriginalMesh& mesh,const Mat& view,const Mat& vp,const Mat& world,const std::array<float,3>& position){
    auto& p=*impl_->splat.program;p.matrix("REPViewMatrix",view);p.matrix("REPViewProjectionMatrix",vp);p.matrix("LightMatrix",world);p.floats("LightPosition",position.data(),3);
    impl_->passes(c,impl_->splat,mesh);}
void StencilVolumes11::sphere(ID3D11DeviceContext* c,const OriginalMesh& mesh,const Mat& vp,const std::array<float,3>& position,float radius){
    auto& p=*impl_->sphere.program;p.matrix("REPViewProjectionMatrix",vp);p.floats("LightPosition",position.data(),3);p.floats("LightRadius",&radius,1);
    impl_->passes(c,impl_->sphere,mesh);}
void StencilVolumes11::composite(ID3D11DeviceContext* x,Kind kind,uint32_t packed){
    auto& m=*impl_;(kind==Kind::Splat?m.bloodState:m.sphereState)->bind(x,nullptr);
    D3D11_VIEWPORT v{};UINT count=1;x->RSGetViewports(&count,&v);if(!count)throw std::runtime_error("light volumes: no viewport");
    struct S {float px,py,z,rhw;uint32_t c;};static_assert(sizeof(S)==20);const float l=v.TopLeftX,t=v.TopLeftY,r=l+v.Width,b=t+v.Height;
    const S q[]={{l,b,0,1,packed},{l,t,0,1,packed},{r,b,0,1,packed},{r,t,0,1,packed}};x->UpdateSubresource(m.vb.Get(),0,nullptr,q,0,0);
    const float k[8]={v.TopLeftX,v.TopLeftY,v.Width,v.Height,1,1,1,1};x->UpdateSubresource(m.cb.Get(),0,nullptr,k,0,0);
    const UINT stride=20,offset=0;ID3D11Buffer* vbp=m.vb.Get();ID3D11Buffer* cbp=m.cb.Get();
    x->IASetInputLayout(m.layout.Get());x->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);x->IASetVertexBuffers(0,1,&vbp,&stride,&offset);
    x->VSSetShader(m.cvs.Get(),nullptr,0);x->VSSetConstantBuffers(0,1,&cbp);x->PSSetShader(m.cps.Get(),nullptr,0);x->PSSetConstantBuffers(0,1,&cbp);x->Draw(4,0);}

// ---- inner glow ----
struct SphereGlow11::Impl {
    render::EffectData data;std::vector<uint8_t> vs;std::unique_ptr<OriginalProgram> p0,p1;std::unique_ptr<PassState> s0,s1;
};
SphereGlow11::SphereGlow11(Device& g,const std::filesystem::path& effects):impl_(std::make_unique<Impl>()){
    auto& m=*impl_;m.data=render::readEffectData(readAsset(effects/L"spherelight/effect.dfe"));const auto& t=m.data.techniques.at(0);
    if(t.passes.size()!=2)throw std::runtime_error("spherelight T0 is not two passes");
    const auto& a=m.data.pass(0,0);const auto& b=m.data.pass(0,1);if(a.vertex!=b.vertex)throw std::runtime_error("spherelight passes differ in VS");
    m.vs=m.data.programs[a.vertex].bytecode;const auto names=semantics(m.data);
    m.p0=std::make_unique<OriginalProgram>(g,m.vs,m.data.programs[a.pixel].bytecode,names);m.p1=std::make_unique<OriginalProgram>(g,m.vs,m.data.programs[b.pixel].bytecode,names);
    // P0 inherits FogEnable; the unwrapped VS writes no fog, so it resolves against the fresh (fog off) state.
    const auto r0=render::resolveEffectPassState(a,render::EffectState{});const auto r1=render::resolveEffectPassState(b,r0);
    m.s0=std::make_unique<PassState>(g,r0);m.s1=std::make_unique<PassState>(g,r1);
}
SphereGlow11::~SphereGlow11()=default;
const std::vector<uint8_t>& SphereGlow11::vertexShader()const{return impl_->vs;}
void SphereGlow11::draw(ID3D11DeviceContext* c,const OriginalMesh& polygon,const Mat& view,const Mat& vp,ID3D11ShaderResourceView* texture,ID3D11SamplerState* sampler,
                        const std::array<float,3>& position,const std::array<float,4>& color,float radius,float intensity){
    if(!texture||!sampler)throw std::runtime_error("sphere glow texture missing");
    auto& m=*impl_;
    for(auto* p:{m.p0.get(),m.p1.get()}){p->matrix("REPViewProjectionMatrix",vp);p->matrix("REPViewMatrix",view);p->floats("LightPosition",position.data(),3);p->floats("LightColor",color.data(),4);
        p->floats("LightRadius",&radius,1);
        // spherelight.teq declares "float Intensity : LightIntensity": the pack records only RE* semantics, so the
        // reflected variable name is the binding name (D3D9 resolves the semantic through the effect).
        if(!p->floats("LightIntensity",&intensity,1))p->floats("Intensity",&intensity,1);p->texture("LinearSampler_2",texture);p->sampler("LinearSampler_2",sampler);}
    m.s0->bind(c,m.p0.get());m.p0->bind(c);polygon.draw(c,0,polygon.indexCount);
    m.s1->bind(c,m.p1.get());m.p1->bind(c);polygon.draw(c,0,polygon.indexCount);
}
}
