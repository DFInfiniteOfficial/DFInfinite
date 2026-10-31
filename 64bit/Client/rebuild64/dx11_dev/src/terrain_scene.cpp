#include "original_geometry.hpp"
#include "original_program.hpp"
#include "legacy_clip.hpp"
#include "effect_data.hpp"
#include "pass_state.hpp"
#include "asset_io.hpp"
#include "world_bindings.hpp"
#include "terrain_materials.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "world_transform.hpp"
#include "environment_types.hpp"
#include <iostream>
#include <memory>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
void checked(HRESULT value){if(FAILED(value))throw std::runtime_error("DX11 terrain scene state");}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";
 dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);constexpr UINT width=512;gpu.resize(width,width);
 const std::filesystem::path root=df64path::data(),port=df64path::port();
 WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions definitions(readAsset(port/L"out/assets/shader_definitions.bin"));TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 struct Tile {LevelObject placement;const ObjectRenderBinding* binding;Terrain terrain;};std::vector<Tile> tiles;
 std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};
 for(const auto& object:readLevel(readAsset(root/L"level/s18.lvl")).objects){const auto* binding=bindings.find(object.typeId);if(!binding||std::filesystem::path(binding->mesh).extension()!=".ter")continue;
  if(object.space||object.flags!=1||std::any_of(object.rotation.begin(),object.rotation.end(),[](float value){return value!=0;}))throw std::runtime_error("DX11 terrain unsupported placement");
  tiles.push_back({object,binding,readTerrain(readAsset(root/L"mesh"/binding->mesh))});
  for(const auto& vertex:tiles.back().terrain.vertices)for(size_t a=0;a<3;++a){float value=vertex.position[a]+object.position[a];low[a]=std::min(low[a],value);high[a]=std::max(high[a],value);}
 }
 if(tiles.empty())throw std::runtime_error("DX11 S18 has no terrain");const float extent=std::max(high[0]-low[0],high[2]-low[2]);if(extent<=0||high[1]<=low[1])throw std::runtime_error("DX11 terrain bounds invalid");
 std::array<float,16> view{};view[0]=view[9]=1.9f/extent;view[6]=-0.8f/(high[1]-low[1]);view[12]=-(low[0]+high[0])*.5f*view[0];view[13]=-(low[2]+high[2])*.5f*view[9];view[14]=.1f-high[1]*view[6];view[15]=1;
 // Match the original D3D9 integer-centered sampling grid in this orthographic parity fixture.
 view=render::legacySampleGrid(view,width,width);
 D3D11_TEXTURE2D_DESC depthDesc{};depthDesc.Width=depthDesc.Height=width;depthDesc.MipLevels=depthDesc.ArraySize=1;depthDesc.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;depthDesc.SampleDesc.Count=1;depthDesc.BindFlags=D3D11_BIND_DEPTH_STENCIL;
 dx11::ComPtr<ID3D11Texture2D> depthTexture;checked(gpu.device()->CreateTexture2D(&depthDesc,nullptr,&depthTexture));dx11::ComPtr<ID3D11DepthStencilView> depth;checked(gpu.device()->CreateDepthStencilView(depthTexture.Get(),nullptr,&depth));
 D3D11_DEPTH_STENCIL_DESC depthState{};depthState.DepthEnable=TRUE;depthState.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;depthState.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;dx11::ComPtr<ID3D11DepthStencilState> depthTest;checked(gpu.device()->CreateDepthStencilState(&depthState,&depthTest));
 D3D11_RASTERIZER_DESC raster{};raster.FillMode=D3D11_FILL_SOLID;raster.CullMode=D3D11_CULL_BACK;raster.DepthClipEnable=TRUE;dx11::ComPtr<ID3D11RasterizerState> rasterizer;checked(gpu.device()->CreateRasterizerState(&raster,&rasterizer));
 D3D11_SAMPLER_DESC sampler{};sampler.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sampler.AddressU=sampler.AddressV=sampler.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sampler.MaxLOD=D3D11_FLOAT32_MAX;dx11::ComPtr<ID3D11SamplerState> sampling;checked(gpu.device()->CreateSamplerState(&sampler,&sampling));
 gpu.clear({16.f/255,32.f/255,48.f/255,1});auto* context=gpu.context();ID3D11RenderTargetView* target=gpu.target();context->OMSetRenderTargets(1,&target,depth.Get());context->ClearDepthStencilView(depth.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);context->OMSetDepthStencilState(depthTest.Get(),0);context->RSSetState(rasterizer.Get());D3D11_VIEWPORT viewport{0,0,float(width),float(width),0,1};context->RSSetViewports(1,&viewport);
 struct Effect{Bytes vertex;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};std::map<size_t,Effect> effects;std::map<uint32_t,dx11::ComPtr<ID3D11ShaderResourceView>> textures;render::EnvironmentLighting lighting;const auto lightDirection=render::planetaryLightDir1(lighting);size_t draws=0,triangles=0;
 for(const auto& tile:tiles){auto meshData=prepareTerrain(tile.terrain);std::unique_ptr<dx11::OriginalMesh> mesh;
  for(size_t subset=0;subset<tile.terrain.materials.size();++subset){const auto& chunk=tile.terrain.materials[subset];if(chunk.ranges.size()!=1)throw std::runtime_error("DX11 terrain range selection missing");const auto* authored=authoredSubsetShader(*tile.binding,static_cast<uint32_t>(subset),definitions);
   const auto effectName="terrain_new_"+std::to_string(chunk.palette.size())+"mat";
   if(!authored||authored->defaultTechnique()!=0||ResourceCatalog::normalizeName(authored->effect())!=effectName+".teq")throw std::runtime_error("DX11 authored terrain effect mismatch");
   auto& effect=effects[chunk.palette.size()];if(!effect.program){const auto directory=port/L"dx11_dev/out/fixed_function"/effectName;const auto data=render::readEffectData(readAsset(directory/L"effect.dfe"));const auto& pass=data.pass(authored->defaultTechnique(),0);if(data.techniques[0].passes.size()!=1)throw std::runtime_error("DX11 terrain multipass not recovered");effect.vertex=data.programs[pass.vertex].bytecode;std::vector<dx11::SemanticName> semantics;for(const auto& value:data.uniforms)semantics.push_back({value.first,value.second});effect.program=std::make_unique<dx11::OriginalProgram>(gpu,effect.vertex,data.programs[pass.pixel].bytecode,semantics);effect.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectPassState(pass,render::EffectState{}));}
   auto& program=*effect.program;program.matrix("REPWorldMatrix",placementMatrix(tile.placement));program.matrix("REPViewProjectionMatrix",view);program.floats("REEnvPlanetaryLightDir1",lightDirection.data(),3);program.floats("REEnvPlanetaryLightColor1",lighting.planetaryColor.data(),4);program.floats("REEnvAtmosphereAmbient",lighting.ambient.data(),4);program.floats("REEnvStandardFogParams",lighting.fogParams.data(),4);
   if(!mesh)mesh=std::make_unique<dx11::OriginalMesh>(dx11::uploadOriginalMesh(gpu,meshData,effect.vertex));
   for(size_t slot=0;slot<chunk.palette.size();++slot){const auto id=chunk.palette[slot];auto& texture=textures[id];if(!texture){const auto* material=materials.find(id);if(!material)throw std::runtime_error("DX11 terrain palette material absent");const auto* resource=resolveDdsTexture(catalog,material->layers[0].name+".dds");if(!resource)throw std::runtime_error("DX11 terrain authored texture absent");texture=dx11::uploadOriginalTexture(gpu,prepareTexture(readTexture(readAsset(root/resource->name))));}
    const auto samplerName="NearSampler"+std::to_string(slot);program.texture(samplerName,texture.Get());program.sampler(samplerName,sampling.Get());}
   const auto packed=lighting.packedFogColor;const std::array<float,4> fogColor={((packed>>16)&255)/255.f,((packed>>8)&255)/255.f,(packed&255)/255.f,0};effect.state->bind(context,&program,fogColor);program.bind(context);const auto& range=chunk.ranges[0];mesh->draw(context,range.firstFace*3,range.faceCount*3);++draws;triangles+=range.faceCount;
  }
 }
 const auto pixels=gpu.readbackBgra();size_t covered=0;for(size_t i=0;i<pixels.size();i+=4)if(pixels[i]!=48||pixels[i+1]!=32||pixels[i+2]!=16)++covered;
 if(covered<width*width/4)throw std::runtime_error("DX11 terrain scene coverage unexpectedly low");
 const auto file=port/L"dx11_dev/reports"/(warp?L"terrain_warp.bgra":L"terrain_hardware.bgra");std::ofstream output(file,std::ios::binary);output.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size()));if(!output)throw std::runtime_error("DX11 terrain capture failed");
 std::cout<<"PASS DX11 S18 authored terrain: "<<tiles.size()<<" tiles, "<<draws<<" draws, "<<triangles<<" triangles, "<<textures.size()<<" textures, "<<covered<<" covered pixels; "<<gpu.adapterName()<<"; terrain-only diagnostic, original D3D9 visual parity pending\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11 terrain scene: "<<error.what()<<'\n';return 1;}}
