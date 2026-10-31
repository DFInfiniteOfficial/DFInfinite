#include "legacy_effect.hpp"
#include "shader_definitions.hpp"
#include "asset_io.hpp"
#include <iostream>
#include "df64_paths.hpp"
namespace df64 {
void testOriginalEffects(IDirect3DDevice9* device) {
    const auto sources=loadOriginalShaderSources();
    ShaderDefinitions definitions(readAsset(df64path::port()/L"out\\assets\\shader_definitions.bin"));
    const auto* authored=definitions.find("ShaderPPDownSimple.xml");
    if(!authored || authored->textures.size()!=1 || authored->textures[0].name!="SF_DEFAULT" || authored->textures[0].type!="SF2DTEXTURE")throw std::runtime_error("original postprocess material metadata mismatch");
    LegacyEffect effect(device,sources,authored->effect());effect.technique(authored->defaultTechnique());
    auto handle=effect.get()->GetTechnique(0);D3DXTECHNIQUE_DESC technique{};
    graphicsCheck(effect.get()->GetTechniqueDesc(handle,&technique),"Read authored technique");
    if(std::string(technique.Name)!="DownSample" || technique.Passes!=1)throw std::runtime_error("unexpected original technique");
    float scale=0;graphicsCheck(effect.get()->GetFloat(effect.get()->GetAnnotationByName(handle,"ScaleX"),&scale),"Read target scale annotation");
    if(scale!=0.25f)throw std::runtime_error("original scale annotation changed");
    render::TextureData texture;texture.width=32;texture.height=32;texture.mips=1;
    render::Surface surface;surface.width=32;surface.height=32;surface.rowBytes=128;surface.rows=32;
    const uint32_t colors[]={0xffff0000,0xff00ff00,0xff0000ff,0xffffffff};
    for(unsigned y=0;y<32;++y)for(unsigned x=0;x<32;++x)append32(surface.bytes,colors[(y/16)*2+x/16]);
    texture.surfaces.push_back(std::move(surface));auto gpu=uploadTexture(device,texture);
    effect.texture("REPTextureSourceColor",gpu.base());
    ComPtr<IDirect3DSurface9> target,readback;
    graphicsCheck(device->CreateRenderTarget(8,8,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"Create original effect target");
    graphicsCheck(device->CreateOffscreenPlainSurface(8,8,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"Create effect readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"Bind effect target");
    D3DVIEWPORT9 viewport{0,0,8,8,0,1};graphicsCheck(device->SetViewport(&viewport),"Set authored-scale viewport");
    graphicsCheck(device->SetRenderState(D3DRS_CULLMODE,D3DCULL_NONE),"Set quad winding");
    graphicsCheck(device->SetRenderState(D3DRS_FOGENABLE,FALSE),"Set postprocess fog baseline");
    graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"Set postprocess color baseline");
    for(auto key:{D3DSAMP_MINFILTER,D3DSAMP_MAGFILTER})graphicsCheck(device->SetSamplerState(0,key,D3DTEXF_POINT),"Set baseline filtering");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_MIPFILTER,D3DTEXF_NONE),"Set baseline mip filtering");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_SRGBTEXTURE,FALSE),"Set baseline texture encoding");
    struct Vertex{float x,y,z,w,u,v;};const Vertex quad[]={{-.5f,-.5f,0,1,0,0},{7.5f,-.5f,0,1,1,0},{-.5f,7.5f,0,1,0,1},{7.5f,7.5f,0,1,1,1}};
    graphicsCheck(device->SetFVF(D3DFVF_XYZRHW|D3DFVF_TEX1),"Set original pass input");
    graphicsCheck(device->BeginScene(),"Begin original effect scene");
    UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"Begin authored effect");
    for(UINT p=0;p<passes;++p){
        graphicsCheck(effect.get()->BeginPass(p),"Begin authored pass");
        graphicsCheck(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP,2,quad,sizeof(Vertex)),"Draw authored effect");
        graphicsCheck(effect.get()->EndPass(),"End authored pass");
    }
    graphicsCheck(effect.get()->End(),"End authored effect");graphicsCheck(device->EndScene(),"End original effect scene");
    graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"Read original effect output");
    D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"Lock original effect output");
    size_t mismatches=0;
    for(unsigned y=0;y<8;++y)for(unsigned x=0;x<8;++x){uint32_t pixel;std::memcpy(&pixel,static_cast<uint8_t*>(lock.pBits)+size_t(y)*lock.Pitch+x*4,4);if(pixel!=colors[(y/4)*2+x/4])++mismatches;}
    graphicsCheck(readback->UnlockRect(),"Unlock original effect output");if(mismatches)throw std::runtime_error("authored effect pixel mismatch");
    LegacyEffect matrices(device,sources,"tracershader2.teq");
    const std::array<float,16> values{1,0,0,0,0,2,0,0,0,0,3,0,4,5,6,1};
    matrices.matrix("REPViewProjectionMatrix",values);D3DXMATRIX returned;
    graphicsCheck(matrices.get()->GetMatrix(matrices.get()->GetParameterBySemantic(nullptr,"REPViewProjectionMatrix"),&returned),"Read semantic matrix");
    if(std::memcmp(&returned,values.data(),sizeof(returned)))throw std::runtime_error("semantic matrix packing changed");
    bool rejected=false;try{matrices.vector("REPViewProjectionMatrix",{1,1,1,1});}catch(const std::runtime_error&){rejected=true;}
    if(!rejected)throw std::runtime_error("semantic type mismatch accepted");
    std::cout<<"PASS original effects: unchanged pp_down4simple, authored technique/scale, 64 exact pixels; original matrix semantic and type rejection\n";
}
}
