#include "graphics.hpp"
#include "d3d9_shaders.hpp"
namespace df64 {
namespace {
using Owner=std::shared_ptr<const int>;
struct Mesh final:render::MeshResource {Owner owner;GpuMesh gpu;bool clipLayout=false;};
struct TextureResource final:render::TextureResource {Owner owner;GpuTexture gpu;};
struct Shader final:render::ShaderResource {Owner owner;D3D9ShaderPair gpu;};
struct Material final:render::MaterialResource {Owner owner;render::MaterialDesc description;};
template<class T,class Base> const T& owned(const Base* resource,const Owner& owner) {
    const auto* typed=dynamic_cast<const T*>(resource);
    if(!typed || typed->owner!=owner) throw std::runtime_error("foreign renderer resource");
    return *typed;
}
struct StateScope {
    ComPtr<IDirect3DStateBlock9> block;IDirect3DDevice9* device;bool scene=false,restored=false;
    explicit StateScope(IDirect3DDevice9* d):device(d) {
        graphicsCheck(d->CreateStateBlock(D3DSBT_ALL,&block),"Capture renderer state");
        graphicsCheck(block->Capture(),"Capture state values");
    }
    ~StateScope(){if(scene) device->EndScene();if(!restored) block->Apply();}
};
class Uploader final:public render::DrawDevice {
    ComPtr<IDirect3DDevice9> device_;
    Owner owner_=std::make_shared<const int>(0);
    std::array<D3D9ShaderPair,2> shaderCache_;
public:
    explicit Uploader(IDirect3DDevice9* device):device_(device) {
        if(!device) throw std::runtime_error("null D3D9 uploader device");
    }
    std::unique_ptr<render::MeshResource> createMesh(const render::MeshData& data) override {
        auto r=std::make_unique<Mesh>();r->owner=owner_;r->gpu=uploadMesh(device_.Get(),data);
        bool position=false,uv=false;
        for(const auto& a:data.attributes) {
            if(a.semantic==render::Semantic::Position && !a.semanticIndex && a.format==render::VertexFormat::Float3) position=true;
            if(a.semantic==render::Semantic::TexCoord && !a.semanticIndex && a.format==render::VertexFormat::Float2) uv=true;
        }
        r->clipLayout=position && uv;return r;
    }
    std::unique_ptr<render::TextureResource> createTexture(const render::TextureData& data) override {
        auto r=std::make_unique<TextureResource>();r->owner=owner_;r->gpu=uploadTexture(device_.Get(),data);return r;
    }
    std::unique_ptr<render::ShaderResource> createShader(const render::ShaderDesc& desc) override {
        const auto index=static_cast<unsigned>(desc.program);
        if(index>=shaderCache_.size()) throw std::runtime_error("unsupported shader program");
        if(!shaderCache_[index].vertex) shaderCache_[index]=compileTexturedProgram(device_.Get(),desc.program);
        auto r=std::make_unique<Shader>();r->owner=owner_;r->gpu=shaderCache_[index];return r;
    }
    std::unique_ptr<render::MaterialResource> createMaterial(const render::MaterialDesc& desc) override {
        render::validate(desc);owned<Shader>(desc.shader.get(),owner_);
        if(!owned<TextureResource>(desc.texture.get(),owner_).gpu.texture) throw std::runtime_error("shader requires 2D texture");
        auto r=std::make_unique<Material>();r->owner=owner_;r->description=desc;return r;
    }
    void submit(const render::RenderPass& pass) override {
        render::validate(pass);
        for(const auto& draw:pass.draws) {
            const auto& mesh=owned<Mesh>(draw.mesh.get(),owner_);owned<Material>(draw.material.get(),owner_);
            if(!mesh.clipLayout || uint64_t(draw.firstIndex)+draw.indexCount>mesh.gpu.indexCount)
                throw std::runtime_error("draw layout or index range mismatch");
        }
        ComPtr<IDirect3DSurface9> target;graphicsCheck(device_->GetRenderTarget(0,&target),"Get target");
        D3DSURFACE_DESC desc{};graphicsCheck(target->GetDesc(&desc),"Get target size");
        if(pass.width>desc.Width || pass.height>desc.Height) throw std::runtime_error("viewport exceeds target");
        D3DCAPS9 caps{};graphicsCheck(device_->GetDeviceCaps(&caps),"Get target limits");
        for(DWORD slot=1;slot<caps.NumSimultaneousRTs;++slot) {
            ComPtr<IDirect3DSurface9> extra;
            const auto status=device_->GetRenderTarget(slot,&extra);
            if(SUCCEEDED(status) && extra) throw std::runtime_error("single-target pass cannot run with additional render targets bound");
            if(FAILED(status) && status!=D3DERR_NOTFOUND) graphicsCheck(status,"Inspect additional targets");
        }
        StateScope state(device_.Get());
        D3DVIEWPORT9 viewport{0,0,pass.width,pass.height,0,1};graphicsCheck(device_->SetViewport(&viewport),"Set viewport");
        auto rs=[&](D3DRENDERSTATETYPE key,DWORD value){graphicsCheck(device_->SetRenderState(key,value),"Set material state");};
        rs(D3DRS_ZENABLE,FALSE);rs(D3DRS_ZWRITEENABLE,FALSE);rs(D3DRS_STENCILENABLE,FALSE);
        rs(D3DRS_CULLMODE,D3DCULL_NONE);rs(D3DRS_ALPHATESTENABLE,FALSE);rs(D3DRS_SCISSORTESTENABLE,FALSE);
        rs(D3DRS_FOGENABLE,FALSE);rs(D3DRS_SRGBWRITEENABLE,FALSE);rs(D3DRS_COLORWRITEENABLE,15);
        rs(D3DRS_FILLMODE,D3DFILL_SOLID);rs(D3DRS_CLIPPLANEENABLE,0);rs(D3DRS_CLIPPING,TRUE);
        rs(D3DRS_SEPARATEALPHABLENDENABLE,FALSE);rs(D3DRS_BLENDOP,D3DBLENDOP_ADD);
        if(pass.clear) {
            const auto& c=pass.clearColor;const auto byte=[](float x){return static_cast<DWORD>(x*255+0.5f);};
            graphicsCheck(device_->Clear(0,nullptr,D3DCLEAR_TARGET,(byte(c[3])<<24)|(byte(c[0])<<16)|(byte(c[1])<<8)|byte(c[2]),1,0),"Clear pass");
        }
        graphicsCheck(device_->BeginScene(),"Begin pass");state.scene=true;
        for(const auto& draw:pass.draws) {
            const auto& mesh=owned<Mesh>(draw.mesh.get(),owner_);
            const auto& m=owned<Material>(draw.material.get(),owner_).description;
            const auto& shader=owned<Shader>(m.shader.get(),owner_).gpu;
            graphicsCheck(device_->SetVertexShader(shader.vertex.Get()),"Bind vertex shader");
            graphicsCheck(device_->SetPixelShader(shader.pixel.Get()),"Bind pixel shader");
            const float offset[]={-1.0f/pass.width,1.0f/pass.height,0,0};
            graphicsCheck(device_->SetVertexShaderConstantF(0,offset,1),"Bind viewport constants");
            graphicsCheck(device_->SetVertexShaderConstantF(1,draw.worldViewProjection.data(),4),"Bind draw transform");
            graphicsCheck(device_->SetPixelShaderConstantF(0,m.tint.data(),1),"Bind material constants");
            graphicsCheck(device_->SetTexture(0,owned<TextureResource>(m.texture.get(),owner_).gpu.base()),"Bind texture");
            auto ss=[&](D3DSAMPLERSTATETYPE key,DWORD value){graphicsCheck(device_->SetSamplerState(0,key,value),"Set sampler");};
            const auto filter=m.filter==render::Filter::Nearest?D3DTEXF_POINT:D3DTEXF_LINEAR;
            ss(D3DSAMP_MINFILTER,filter);ss(D3DSAMP_MAGFILTER,filter);ss(D3DSAMP_MIPFILTER,D3DTEXF_NONE);ss(D3DSAMP_SRGBTEXTURE,FALSE);
            ss(D3DSAMP_ADDRESSU,m.address==render::Address::Clamp?D3DTADDRESS_CLAMP:D3DTADDRESS_WRAP);
            ss(D3DSAMP_ADDRESSV,m.address==render::Address::Clamp?D3DTADDRESS_CLAMP:D3DTADDRESS_WRAP);
            rs(D3DRS_ALPHABLENDENABLE,m.blend!=render::Blend::Opaque);
            rs(D3DRS_SRCBLEND,m.blend==render::Blend::StraightAlpha?D3DBLEND_SRCALPHA:D3DBLEND_ONE);
            rs(D3DRS_DESTBLEND,m.blend==render::Blend::Additive?D3DBLEND_ONE:D3DBLEND_INVSRCALPHA);
            graphicsCheck(device_->SetVertexDeclaration(mesh.gpu.declaration.Get()),"Bind layout");
            graphicsCheck(device_->SetStreamSource(0,mesh.gpu.vertices.Get(),0,mesh.gpu.stride),"Bind vertices");
            graphicsCheck(device_->SetStreamSourceFreq(0,1),"Reset instance frequency");
            graphicsCheck(device_->SetIndices(mesh.gpu.indices.Get()),"Bind indices");
            graphicsCheck(device_->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,0,mesh.gpu.vertexCount,draw.firstIndex,draw.indexCount/3),"Draw indexed triangles");
        }
        graphicsCheck(device_->EndScene(),"End pass");state.scene=false;
        graphicsCheck(state.block->Apply(),"Restore state");state.restored=true;
    }
};
}
std::unique_ptr<render::ResourceUploader> createD3D9Uploader(IDirect3DDevice9* device) {
    return createD3D9DrawDevice(device);
}
std::unique_ptr<render::DrawDevice> createD3D9DrawDevice(IDirect3DDevice9* device) {return std::make_unique<Uploader>(device);}
}
