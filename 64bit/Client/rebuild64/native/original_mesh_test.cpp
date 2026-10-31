#include "legacy_effect.hpp"
#include "shader_definitions.hpp"
#include "world_bindings.hpp"
#include "material_resolution.hpp"
#include "asset_io.hpp"
#include "terrain_materials.hpp"
#include <iostream>
#include <algorithm>
#include "df64_paths.hpp"
namespace df64 {
// Diagnostic camera/lighting only: unchanged mesh/effect/textures, not a game-scene parity claim.
void testOriginalMesh(IDirect3DDevice9* device,bool terrainFixture) {
    const std::filesystem::path root=df64path::data(),port=df64path::port();
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));
    ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
    ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
    const ObjectRenderBinding* object=nullptr;
    const std::string fixture=terrainFixture?"terrain_s18.ter":"human_keep_new_stair_01.sfm";
    for(const auto& entry:bindings.entries())if(entry.second.mesh==fixture){object=&entry.second;break;}
    if(!object)throw std::runtime_error("original fixture binding absent");
    std::vector<MeshSubsetRange> ranges;std::vector<std::vector<GpuTexture>> textures;
    std::vector<std::array<float,3>> positions;render::MeshData packet;
    auto loadTexture=[&](const std::string& name){const auto* resource=resolveDdsTexture(catalog,name);if(!resource)throw std::runtime_error("fixture DDS missing: "+name);return uploadTexture(device,readTexture(readAsset(root/resource->name)));};
    if(terrainFixture){
        const auto terrain=readTerrain(readAsset(root/L"mesh"/fixture));packet=prepareTerrain(terrain);
        TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));
        for(const auto& v:terrain.vertices)positions.push_back(v.position);
        for(size_t i=0;i<terrain.materials.size();++i){const auto& chunk=terrain.materials[i];
            if(chunk.ranges.size()!=1)throw std::runtime_error("fixture terrain range selection not implemented");
            const auto& r=chunk.ranges[0];ranges.push_back({static_cast<uint32_t>(i),r.firstFace,r.faceCount,r.firstVertex,r.vertexCount});
            std::vector<GpuTexture> layers;
            for(auto id:chunk.palette){const auto* material=materials.find(id);if(!material)throw std::runtime_error("terrain palette ID absent");
                // Original SFTerrainTextureManager 01348514-0134853D appends .dds to Near.
                layers.push_back(loadTexture(material->layers[0].name+".dds"));}
            textures.push_back(std::move(layers));
        }
    }else{
        const auto mesh=readStaticMesh(readAsset(root/L"mesh"/fixture));packet=prepareMesh(mesh);positions=mesh.positions;
        for(size_t i=0;i<mesh.materials.size();++i){const auto range=meshSubsetRange(mesh,i);ranges.push_back(range);
            const auto* texture=authoredTextureOverride(*object,range.attribute,0);
            if(!texture || texture->authoredName.empty())throw std::runtime_error("fixture explicit texture missing");
            textures.push_back({loadTexture(texture->authoredName)});}
    }
    auto gpu=uploadMesh(device,packet);const auto sources=loadOriginalShaderSources();
    std::vector<std::unique_ptr<LegacyEffect>> effects;
    for(const auto& range:ranges){const auto* shader=authoredSubsetShader(*object,range.attribute,shaders);if(!shader)throw std::runtime_error("fixture shader absent");
        effects.push_back(std::make_unique<LegacyEffect>(device,sources,shader->effect(),terrainFixture?LegacyCompiler::OriginalFlags:LegacyCompiler::ExperimentalD3DX31));
        effects.back()->technique(shader->defaultTechnique());}
    const std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    const float basis[3][3]={{0.70710678f,0,-0.70710678f},{0.40824829f,0.81649658f,0.40824829f},{0.57735027f,-0.57735027f,0.57735027f}};
    float low[3]={1e30f,1e30f,1e30f},high[3]={-1e30f,-1e30f,-1e30f};
    for(const auto& p:positions)for(unsigned axis=0;axis<3;++axis){const float v=p[0]*basis[axis][0]+p[1]*basis[axis][1]+p[2]*basis[axis][2];low[axis]=std::min(low[axis],v);high[axis]=std::max(high[axis],v);}
    std::array<float,16> view{};view[15]=1;
    for(unsigned axis=0;axis<3;++axis){const float width=high[axis]-low[axis];if(width<=0)throw std::runtime_error("degenerate fixture bounds");
        const float scale=(axis==2?0.8f:1.7f)/width;
        for(unsigned component=0;component<3;++component)view[component*4+axis]=basis[axis][component]*scale;
        view[12+axis]=axis==2?0.1f-low[axis]*scale:-(high[axis]+low[axis])*0.5f*scale;
    }
    for(auto& owned:effects){auto& effect=*owned;effect.matrix("REPWorldMatrix",identity);effect.matrix("REPViewProjectionMatrix",view);
    effect.vector("REEnvAtmosphereAmbient",{1,1,1,1});effect.vector("REEnvPlanetaryLightColor1",{0,0,0,0});
    effect.vector("REEnvStandardFogParams",{0,1,0,1});}
    ComPtr<IDirect3DSurface9> target,depth,readback;
    graphicsCheck(device->CreateRenderTarget(256,256,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"Create mesh test target");
    graphicsCheck(device->CreateDepthStencilSurface(256,256,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"Create mesh test depth");
    graphicsCheck(device->CreateOffscreenPlainSurface(256,256,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"Create mesh readback");
    graphicsCheck(device->SetRenderTarget(0,target.Get()),"Bind mesh target");graphicsCheck(device->SetDepthStencilSurface(depth.Get()),"Bind mesh depth");
    D3DVIEWPORT9 viewport{0,0,256,256,0,1};graphicsCheck(device->SetViewport(&viewport),"Set mesh viewport");
    graphicsCheck(device->SetVertexDeclaration(gpu.declaration.Get()),"Set original vertex declaration");
    graphicsCheck(device->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"Bind original vertices");graphicsCheck(device->SetIndices(gpu.indices.Get()),"Bind original indices");
    graphicsCheck(device->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"Set diagnostic target encoding");
    graphicsCheck(device->SetSamplerState(0,D3DSAMP_SRGBTEXTURE,FALSE),"Set diagnostic texture encoding");
    graphicsCheck(device->SetRenderState(D3DRS_FOGCOLOR,0),"Set diagnostic fog color");
    if(terrainFixture)for(DWORD slot=0;slot<7;++slot){
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"Set terrain test minification");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"Set terrain test magnification");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"Set terrain test mip filtering");
        graphicsCheck(device->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"Set terrain test encoding");}
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff102030,1,0),"Clear mesh scene");
    graphicsCheck(device->BeginScene(),"Begin mesh scene");
    for(size_t i=0;i<ranges.size();++i){auto& effect=*effects[i];
        for(size_t slot=0;slot<textures[i].size();++slot){const auto semantic=terrainFixture?"REPNearTexture"+std::to_string(slot):"REPTextureDirect";effect.texture(semantic.c_str(),textures[i][slot].base());}UINT passes=0;
        graphicsCheck(effect.get()->Begin(&passes,0),"Begin original mesh material");
        for(UINT p=0;p<passes;++p){graphicsCheck(effect.get()->BeginPass(p),"Begin mesh pass");const auto& r=ranges[i];
            graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,r.firstVertex,r.vertexCount,r.firstFace*3,r.faceCount),"Draw authored material subset");
            graphicsCheck(effect.get()->EndPass(),"End mesh pass");}
        graphicsCheck(effect.get()->End(),"End mesh material");
    }
    graphicsCheck(device->EndScene(),"End mesh scene");graphicsCheck(device->GetRenderTargetData(target.Get(),readback.Get()),"Read original mesh pixels");
    D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"Lock mesh pixels");Bytes pixels(256*256*4);size_t covered=0;
    for(size_t y=0;y<256;++y){const auto* row=static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch;std::memcpy(pixels.data()+y*256*4,row,256*4);
        for(size_t x=0;x<256;++x){uint32_t pixel;std::memcpy(&pixel,row+x*4,4);if(pixel!=0xff102030)++covered;}}
    graphicsCheck(readback->UnlockRect(),"Unlock mesh pixels");if(covered<(terrainFixture?5000u:1000u))throw std::runtime_error("original fixture produced insufficient coverage");
    const std::string suffix=sizeof(void*)==8?"x64":"x86";
    const std::string prefix=terrainFixture?"original_terrain_":"original_mesh_";
    std::ofstream report(port/("reports/"+prefix+suffix+".json"));report<<"{\"mesh\":"<<jsonString(fixture)<<",\"compiler\":"<<jsonString(terrainFixture?"original_flags":"experimental_d3dx31")<<",\"subsets\":"<<ranges.size()<<",\"covered_pixels\":"<<covered<<",\"sha256\":"<<jsonString(sha256(pixels))<<"}";
    std::ofstream output(port/("reports/"+prefix+suffix+".bgra"),std::ios::binary);output.write(reinterpret_cast<const char*>(pixels.data()),pixels.size());
    graphicsCheck(device->SetDepthStencilSurface(nullptr),"Release mesh depth");
    std::cout<<"PASS original "<<(terrainFixture?"terrain":"mesh")<<": "<<ranges.size()<<" authored subsets and resolved DDS textures, "<<covered<<" pixels; diagnostic environment\n";
}
}
