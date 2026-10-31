#include "legacy_effect.hpp"
#include "actor_animation.hpp"
#include "actor_dispatch.hpp"
#include "actor_spawn.hpp"
#include "actor_definitions.hpp"
#include "shader_definitions.hpp"
#include "world_transform.hpp"
#include "asset_io.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include <iostream>
#include "df64_paths.hpp"
namespace df64 {
// Explicit offline authored-goblin fixture. No spawning, network or gameplay clocks.
void renderActorFixture(IDirect3DDevice9* device){
    const std::filesystem::path root=df64path::data(),port=df64path::port();
    const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));
    const auto* definition=definitions.find("xml/animations/goblin_scout.xml");
    if(!definition || definition->meshes.size()!=1 || definition->animations.size()!=1 || !definition->globalEnabled || definition->meshes[0].resolved.empty() || definition->animations[0].resolved.empty())throw std::runtime_error("fixture actor definition unsupported");
    const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
    const auto* shader=shaders.find(definition->globalShader);if(!shader)throw std::runtime_error("authored actor shader absent");
    ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);
    spawner.spawn({1,"xml/animations/goblin_scout.xml","neutral_run_forward",0,0});
    const auto meshOwner=actors.mesh(1);const auto& mesh=*meshOwner;const auto selected=actors.clip(1);
    if(mesh.materials.size()!=1 || mesh.skinInfo[0]!=2 || mesh.stride!=48)throw std::runtime_error("goblin fixture contract changed");
    const auto reference=buildActorReferencePose(mesh.bones);auto gpu=uploadMesh(device,prepareMesh(mesh));
    ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
    if(mesh.materials[0].textureNames.size()!=1)throw std::runtime_error("goblin texture selection ambiguous");
    const auto* texture=resolveDdsTexture(catalog,animationName(mesh.materials[0].textureNames[0]));
    if(!texture)throw std::runtime_error("authored goblin texture absent");
    auto skin=uploadTexture(device,readTexture(readAsset(root/texture->name)));
    auto cube=uploadTexture(device,readTexture(readAsset(root/L"texture/env_map.dds")));
    LegacyEffect effect(device,loadOriginalShaderSources(),shader->effect(),LegacyCompiler::ExperimentalD3DX31);effect.technique(shader->defaultTechnique());
    effect.texture("REPTextureDirect",skin.base());effect.texture("REEnvGlobalEnvironmentMap",cube.base());effect.environmentLighting({});effect.vector3("REEnvPlanetaryLightDir1",{0,-1,0});
    const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    effect.matrix("REPViewMatrix",identity);
    std::vector<std::vector<std::vector<ActorMatrix>>> frames;
    std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};
    wchar_t timerMode[2]{};const bool timerTest=GetEnvironmentVariableW(L"DF64_TEST_ACTOR_TIMER",timerMode,2)!=0;

    for(size_t frame=0;frame<3;++frame){
        if(frame){if(timerTest && timerMode[0]!=L'2')actors.advanceTime(1,selected->duration+.125,1);else actors.advance(1,timerTest?.125:.175);}
        const auto& pose=actors.pose(1);std::vector<std::vector<ActorMatrix>> palettes;
        for(const auto& subset:mesh.skinMaterials){std::vector<ActorMatrix> palette(26,identity);std::array<bool,26> occupied{};
            for(const auto& mapping:subset.boneMapping){if(mapping[0]>=26 || mapping[1]>=pose.size() || occupied[mapping[0]])throw std::runtime_error("invalid goblin skin mapping");occupied[mapping[0]]=true;palette[mapping[0]]=actorMultiply(reference.inverse[mapping[1]],pose[mapping[1]]);}
            for(uint32_t v=subset.fields[4];v<subset.fields[4]+subset.fields[5];++v){
                const auto* data=mesh.vertexBytes.data()+size_t(v)*mesh.stride;float weight;std::memcpy(&weight,data+12,4);
                const auto a=data[24],b=data[25];if(a>=26||b>=26||!occupied[a]||!occupied[b]||weight<0||weight>1)throw std::runtime_error("invalid goblin vertex influences");
                const auto first=transformPosition(palette[a],mesh.positions[v]),second=transformPosition(palette[b],mesh.positions[v]);
                for(size_t axis=0;axis<3;++axis){const float value=first[axis]*weight+second[axis]*(1-weight);if(!std::isfinite(value))throw std::runtime_error("non-finite animated vertex");low[axis]=std::min(low[axis],value);high[axis]=std::max(high[axis],value);}
            }
            palettes.push_back(std::move(palette));
        }
        frames.push_back(std::move(palettes));
    }
    const float extent=std::max(high[0]-low[0],high[1]-low[1]);if(extent<=0 || high[2]<=low[2])throw std::runtime_error("degenerate actor bounds");
    ActorMatrix view{};view[0]=view[5]=1.7f/extent;view[10]=.8f/(high[2]-low[2]);view[12]=-(low[0]+high[0])*.5f*view[0];view[13]=-(low[1]+high[1])*.5f*view[5];view[14]=.1f-low[2]*view[10];view[15]=1;
    effect.matrix("REPViewProjectionMatrix",view);
    constexpr UINT size=512;ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"actor target");
    graphicsCheck(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"actor depth");
    graphicsCheck(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"actor readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"actor target binding");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"actor depth binding");
    D3DVIEWPORT9 viewport{0,0,size,size,0,1};graphicsCheck(device->SetViewport(&viewport),"actor viewport");
    graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"actor encoding");graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,0),"actor fog");
    for(DWORD slot=0;slot<8;++slot){graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"actor min filter");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"actor mag filter");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"actor mip filter");graphicsCheck(device->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"actor sampler encoding");}
    graphicsCheck(device->SetVertexDeclaration(gpu.declaration.Get()),"actor declaration");graphicsCheck(device->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"actor vertices");graphicsCheck(device->SetIndices(gpu.indices.Get()),"actor indices");
    for(size_t frame=0;frame<frames.size();++frame){
        const float time=static_cast<float>(frame)*(timerTest?.125f:.175f);effect.vector("REPTimeParams",{time,frame?(timerTest?.125f:.175f):0,time,std::sin(time)});
        graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"actor clear");graphicsCheck(device->BeginScene(),"begin actor frame");
        for(size_t i=0;i<mesh.skinMaterials.size();++i){effect.skinPalette(frames[frame][i]);UINT passes=0;graphicsCheck(effect.get()->Begin(&passes,0),"actor effect");
            for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect.get()->BeginPass(pass),"actor pass");const auto& fields=mesh.skinMaterials[i].fields;
                graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,fields[4],fields[5],fields[2]*3,fields[3]),"original actor subset draw");graphicsCheck(effect.get()->EndPass(),"actor end pass");}
            graphicsCheck(effect.get()->End(),"actor effect end");
        }
        graphicsCheck(device->EndScene(),"end actor frame");graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"actor pixels");D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock actor pixels");
        Bytes pixels(size*size*4);size_t covered=0;for(size_t y=0;y<size;++y){const auto* row=static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch;std::memcpy(pixels.data()+y*size*4,row,size*4);for(size_t x=0;x<size;++x){uint32_t pixel;std::memcpy(&pixel,row+x*4,4);if(pixel!=0xff102030)++covered;}}
        graphicsCheck(readback->UnlockRect(),"unlock actor pixels");if(covered<1000)throw std::runtime_error("insufficient actor image coverage");
        const auto prefix="actor_goblin_frame"+std::to_string(frame)+(sizeof(void*)==8?"_x64":"_x86");
        std::ofstream output(port/("reports/"+prefix+".bgra"),std::ios::binary);output.write(reinterpret_cast<const char*>(pixels.data()),pixels.size());
        std::ofstream report(port/("reports/"+prefix+".json"));report<<"{\"frame\":"<<frame<<",\"time\":"<<time<<",\"bones\":"<<mesh.bones.size()<<",\"subsets\":"<<mesh.skinMaterials.size()<<",\"covered_pixels\":"<<covered<<",\"sha256\":"<<jsonString(sha256(pixels))<<"}";
        std::cout<<"Actor fixture frame "<<frame<<": "<<covered<<" pixels\n";
    }
    graphicsCheck(device->SetStreamSource(0,nullptr,0,0),"release actor vertices");graphicsCheck(device->SetIndices(nullptr),"release actor indices");graphicsCheck(device->SetDepthStencilSurface(nullptr),"release actor depth");
}
}
