#include "original_program.hpp"
#include "pass_state.hpp"
#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include "../../native/df64_paths.hpp"
using namespace df64::dx11;
namespace render=df64::render;
namespace {
std::vector<uint8_t> read(const std::filesystem::path& path){std::ifstream input(path,std::ios::binary);if(!input)throw std::runtime_error("original compiled shader missing; run compile_original_effects.py first");return {std::istreambuf_iterator<char>(input),std::istreambuf_iterator<char>()};}
void checked(HRESULT hr){if(FAILED(hr))throw std::runtime_error("original GPU fixture setup");}
}
int main(int argc,char** argv){try{
 Device gpu(argc>1&&std::string(argv[1])=="--warp"?Driver::Warp:Driver::Hardware);gpu.resize(32,32);size_t checks=0;
 const auto check=[&](bool pass,const char* reason){++checks;if(!pass)throw std::runtime_error(reason);};
 const std::filesystem::path root=df64path::port()/L"dx11_dev\\out\\original_effects\\terrain_new_1mat";
 const auto vs=read(root/L"0_vs.cso"),ps=read(root/L"1_ps.cso");
 OriginalProgram program(gpu,vs,ps,{{"WorldMatrix","REPWorldMatrix"},{"ViewProjMatrix","REPViewProjectionMatrix"},{"PlanetLightDir1","REEnvPlanetaryLightDir1"},{"PlanetLightColor1","REEnvPlanetaryLightColor1"},{"ATMOSPHERE_AMBIENT","REEnvAtmosphereAmbient"},{"FogParams","REEnvStandardFogParams"}});
 const std::array<float,16> identity={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
 check(program.matrix("REPWorldMatrix",identity),"original world semantic resolved");check(program.matrix("REPViewProjectionMatrix",identity),"original projection semantic resolved");
 const float light[]={0,-1,0},white[]={1,1,1,1},black[]={0,0,0,0},fog[]={0,100,1,100};
 check(program.floats("REEnvPlanetaryLightDir1",light,3),"original light direction semantic");check(program.floats("REEnvPlanetaryLightColor1",white,4),"original light color semantic");check(program.floats("REEnvAtmosphereAmbient",black,4),"original ambient semantic");check(program.floats("REEnvStandardFogParams",fog,4),"original fog calculation semantic");
 bool rejected=false;try{program.floats("REPWorldMatrix",white,4);}catch(const std::runtime_error&){rejected=true;}check(rejected,"matrix cannot accept vector");
 struct Vertex{float position[4],normal[3],weight0[4],weight1[4];};
 const Vertex vertices[]={{{-1,1,0,1},{0,1,0},{1,0,0,0},{0,0,0,0}},{{1,1,0,1},{0,1,0},{1,0,0,0},{0,0,0,0}},{{-1,-1,0,1},{0,1,0},{1,0,0,0},{0,0,0,0}},{{1,-1,0,1},{0,1,0},{1,0,0,0},{0,0,0,0}}};
 const uint16_t indices[]={0,1,2,2,1,3};ComPtr<ID3D11Buffer> vertexBuffer,indexBuffer;
 const auto buffer=[&](const void* data,UINT size,UINT binding,ComPtr<ID3D11Buffer>& out){D3D11_BUFFER_DESC desc{};desc.ByteWidth=size;desc.Usage=D3D11_USAGE_IMMUTABLE;desc.BindFlags=binding;D3D11_SUBRESOURCE_DATA initial{data,0,0};checked(gpu.device()->CreateBuffer(&desc,&initial,&out));};
 buffer(vertices,sizeof vertices,D3D11_BIND_VERTEX_BUFFER,vertexBuffer);buffer(indices,sizeof indices,D3D11_BIND_INDEX_BUFFER,indexBuffer);
 const D3D11_INPUT_ELEMENT_DESC elements[]={{"POSITION",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"NORMAL",0,DXGI_FORMAT_R32G32B32_FLOAT,0,16,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,28,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",1,DXGI_FORMAT_R32G32B32A32_FLOAT,0,44,D3D11_INPUT_PER_VERTEX_DATA,0}};
 ComPtr<ID3D11InputLayout> layout;checked(gpu.device()->CreateInputLayout(elements,4,vs.data(),vs.size(),&layout));
 const uint8_t color[]={64,128,192,255};D3D11_TEXTURE2D_DESC td{};td.Width=td.Height=td.MipLevels=td.ArraySize=1;td.Format=DXGI_FORMAT_B8G8R8A8_UNORM;td.SampleDesc.Count=1;td.Usage=D3D11_USAGE_IMMUTABLE;td.BindFlags=D3D11_BIND_SHADER_RESOURCE;D3D11_SUBRESOURCE_DATA initial{color,4,0};ComPtr<ID3D11Texture2D> texture;checked(gpu.device()->CreateTexture2D(&td,&initial,&texture));ComPtr<ID3D11ShaderResourceView> view;checked(gpu.device()->CreateShaderResourceView(texture.Get(),nullptr,&view));
 D3D11_SAMPLER_DESC sampler{};sampler.Filter=D3D11_FILTER_MIN_MAG_MIP_POINT;sampler.AddressU=sampler.AddressV=sampler.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sampler.MaxLOD=D3D11_FLOAT32_MAX;ComPtr<ID3D11SamplerState> sampling;checked(gpu.device()->CreateSamplerState(&sampler,&sampling));
 rejected=false;try{program.bind(gpu.context());}catch(const std::runtime_error&){rejected=true;}check(rejected,"missing original sampler/texture fails explicitly");
 program.texture("NearSampler0",view.Get());program.sampler("NearSampler0",sampling.Get());
 D3D11_RASTERIZER_DESC raster{};raster.FillMode=D3D11_FILL_SOLID;raster.CullMode=D3D11_CULL_NONE;raster.DepthClipEnable=TRUE;ComPtr<ID3D11RasterizerState> rasterizer;checked(gpu.device()->CreateRasterizerState(&raster,&rasterizer));
 std::array<float,4> clearColor{};std::unique_ptr<PassState> passState;
 const auto draw=[&](){gpu.clear(clearColor);auto* context=gpu.context();ID3D11RenderTargetView* target=gpu.target();context->OMSetRenderTargets(1,&target,nullptr);D3D11_VIEWPORT viewport{0,0,32,32,0,1};context->RSSetViewports(1,&viewport);context->RSSetState(rasterizer.Get());context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);context->IASetInputLayout(layout.Get());ID3D11Buffer* verticesGpu=vertexBuffer.Get();UINT stride=sizeof(Vertex),offset=0;context->IASetVertexBuffers(0,1,&verticesGpu,&stride,&offset);context->IASetIndexBuffer(indexBuffer.Get(),DXGI_FORMAT_R16_UINT,0);if(passState)passState->bind(context);program.bind(context);context->DrawIndexed(6,0,0);return gpu.readbackBgra();};
 auto pixels=draw();for(size_t i=0;i<1024;++i)for(size_t c=0;c<4;++c)check(pixels[i*4+c]==(c==3?0:color[c]),"authored terrain shader lit/triplanar pixel");
 auto translated=identity;translated[12]=1;check(program.matrix("REPWorldMatrix",translated),"original matrix updated");pixels=draw();for(size_t y=0;y<32;++y)for(size_t x=0;x<32;++x)for(size_t c=0;c<4;++c)check(pixels[(y*32+x)*4+c]==(x<16||c==3?0:color[c]),"original column-major cbuffer receives row-vector translation");
 check(program.matrix("REPWorldMatrix",identity),"reset original matrix");
 auto state=render::resolveEffectState({{"ZEnable","false"},{"CullMode","NONE"},{"ColorWriteEnable","RED"}},render::EffectState{});passState=std::make_unique<PassState>(gpu,state);pixels=draw();for(size_t i=0;i<1024;++i)for(size_t c=0;c<4;++c)check(pixels[i*4+c]==(c==2?192:0),"authored color write state preserves masked channels");
 state=render::resolveEffectState({{"AlphaBlendEnable","true"},{"SRCBlend","ONE"},{"DestBlend","ONE"},{"ColorWriteEnable","RED|GREEN|BLUE|ALPHA"}},state);passState=std::make_unique<PassState>(gpu,state);clearColor={64.f/255,64.f/255,64.f/255,64.f/255};pixels=draw();const uint8_t additive[]={128,192,255,64};for(size_t i=0;i<1024;++i)for(size_t c=0;c<4;++c)check(pixels[i*4+c]==additive[c],"authored additive blend including separate alpha mapping");
 state.fog=true;PassState incomplete(gpu,state);ID3D11BlendState* before=nullptr;gpu.context()->OMGetBlendState(&before,nullptr,nullptr);rejected=false;try{incomplete.bind(gpu.context());}catch(const std::runtime_error&){rejected=true;}ID3D11BlendState* after=nullptr;gpu.context()->OMGetBlendState(&after,nullptr,nullptr);check(rejected&&before==after,"unsupported fog fails before pipeline mutation");if(before)before->Release();if(after)after->Release();
 std::cout<<"PASS "<<checks<<" original terrain SM5 GPU checks, "<<gpu.adapterName()<<"; authored shader/matrices, color mask and additive blend; fixed-function fog/alpha emulation pending\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL original DX11 programs: "<<error.what()<<'\n';return 1;}}
