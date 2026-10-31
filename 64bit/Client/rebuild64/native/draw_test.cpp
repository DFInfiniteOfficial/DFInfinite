#include "graphics.hpp"
#include <iostream>
namespace df64 {
render::RenderPass makePortableTestPass(render::DrawDevice& device,render::ShaderProgram program=render::ShaderProgram::ClipSpaceTextured,std::array<float,4> tint={1,1,1,1},render::Blend blend=render::Blend::Opaque);
void testDrawCommands(IDirect3DDevice9* device) {
    auto backend=createD3D9DrawDevice(device);auto pass=makePortableTestPass(*backend);
    ComPtr<IDirect3DSurface9> target,readback;
    graphicsCheck(device->CreateRenderTarget(32,32,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"Create command target");
    graphicsCheck(device->CreateOffscreenPlainSurface(32,32,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"Create command readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"Select command target");
    graphicsCheck(device->SetRenderState(D3DRS_CULLMODE,D3DCULL_CW),"Seed cull state");
    graphicsCheck(device->SetRenderState(D3DRS_ALPHABLENDENABLE,TRUE),"Seed blend state");
    graphicsCheck(device->SetPixelShader(nullptr),"Seed shader state");
    auto pixels=[&] {
        graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"Read command pixels");
        D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"Lock command pixels");
        std::vector<uint32_t> result(1024);
        for(size_t y=0;y<32;++y) std::memcpy(result.data()+y*32,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,128);
        graphicsCheck(readback->UnlockRect(),"Unlock command pixels");return result;
    };
    backend->submit(pass);const auto actual=pixels();
    const uint32_t expected[]={0xffff0000,0xff00ff00,0xff0000ff,0xffffffff};
    for(size_t y=0;y<32;++y) for(size_t x=0;x<32;++x)
        if(actual[y*32+x]!=expected[(y/16)*2+x/16]) throw std::runtime_error("programmable command pixel mismatch");
    DWORD cull=0,blend=0;ComPtr<IDirect3DPixelShader9> shader;
    graphicsCheck(device->GetRenderState(D3DRS_CULLMODE,&cull),"Inspect restored cull");
    graphicsCheck(device->GetRenderState(D3DRS_ALPHABLENDENABLE,&blend),"Inspect restored blend");
    graphicsCheck(device->GetPixelShader(&shader),"Inspect restored shader");
    if(cull!=D3DCULL_CW || blend!=TRUE || shader) throw std::runtime_error("command pass leaked render state");
    auto rejected=[&](const render::RenderPass& invalid) {
        bool failed=false;try{backend->submit(invalid);}catch(const std::runtime_error&){failed=true;}
        if(!failed || pixels()!=actual) throw std::runtime_error("invalid batch mutated target or was accepted");
    };
    auto invalid=pass;invalid.draws.back().firstIndex=UINT32_MAX;rejected(invalid);
    invalid=pass;invalid.draws.back().indexCount=2;rejected(invalid);
    invalid=pass;invalid.width=33;rejected(invalid);
    auto foreign=createD3D9DrawDevice(device);auto foreignPass=makePortableTestPass(*foreign);
    invalid=pass;invalid.draws.back().material=foreignPass.draws[0].material;rejected(invalid);
    auto transformed=makePortableTestPass(*backend,render::ShaderProgram::WorldTextured,{0,1,0,1});
    for(auto& draw:transformed.draws) {draw.worldViewProjection[0]=0.5f;draw.worldViewProjection[5]=0.5f;}
    backend->submit(transformed);const auto transformedPixels=pixels();
    for(size_t y=0;y<32;++y) for(size_t x=0;x<32;++x) {
        const bool inside=x>=8 && x<24 && y>=8 && y<24;
        const uint32_t want=!inside?0:x>=16?0xff00ff00:0xff000000;
        if(transformedPixels[y*32+x]!=want) throw std::runtime_error("world matrix/material tint pixel mismatch");
    }
    std::weak_ptr<const render::MaterialResource> lifetime=pass.draws[0].material;
    invalid={};pass={};if(!lifetime.expired()) throw std::runtime_error("draw material lifetime leaked");
    for(auto mode:{render::Blend::StraightAlpha,render::Blend::PremultipliedAlpha,render::Blend::Additive}) {
        const float rgb=mode==render::Blend::StraightAlpha?1.0f:128.0f/255;
        auto blended=makePortableTestPass(*backend,render::ShaderProgram::ClipSpaceTextured,{rgb,rgb,rgb,128.0f/255},mode);
        blended.clearColor={0,0,1,1};backend->submit(blended);const auto result=pixels();
        for(size_t y=0;y<32;++y) for(size_t x=0;x<32;++x) {
            auto original=expected[(y/16)*2+x/16];
            for(unsigned channel=0;channel<4;++channel) {
                const auto source=(original>>(channel*8))&255;
                const auto destination=(channel==0 || channel==3)?255u:0u;
                const auto src=channel==3?128u:source*128u/255u;
                const auto dst=mode==render::Blend::Additive?destination:destination*127u/255u;
                auto want=channel==3 && mode==render::Blend::StraightAlpha?64u+dst:src+dst;
                if(want>255)want=255;
                const auto got=(result[y*32+x]>>(channel*8))&255;
                if(got+1<want || want+1<got)throw std::runtime_error("blend equation mismatch");
            }
        }
    }
    std::cout<<"PASS portable draws: 2048 exact pixels, 3072 blend pixels (+/-1 per channel), world matrix/tint, state restoration, 4 atomic rejection cases, resource lifetime\n";
}
}
