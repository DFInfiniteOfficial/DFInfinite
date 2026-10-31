// Paired original-source D3D9 vs DX11 skinned-actor diagnostic (hidden, offscreen).
// Reuses the isolated goblin_scout fixture contract of native/actor_scene.cpp (same definition,
// clip, frame advance, palette construction, texture, subsets and draw ranges) without editing it.
// The D3D9 reference uses LegacyEffect + LegacyCompiler::ExperimentalD3DX31 and skinPalette;
// DX11 uses the original SM5 pack (skin_effects, COLOR/fog wrappers only) + OriginalProgram::matrixArray.
#include "original_program.hpp"
#include "original_geometry.hpp"
#include "pass_state.hpp"
#include "effect_data.hpp"
#include "legacy_clip.hpp"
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
#include <algorithm>
#include <fstream>
#include <iostream>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
void checked(HRESULT status,const char* reason){if(FAILED(status))throw std::runtime_error(reason);}
constexpr UINT size=512;constexpr uint32_t clear9=0xff102030;
struct Oracle {
 HWND window=nullptr;ComPtr<IDirect3D9> api;ComPtr<IDirect3DDevice9> device;ComPtr<IDirect3DSurface9> target,depth,readback;
 Oracle(){
  // WS_POPUP without ShowWindow: never visible, never takes focus.
  window=CreateWindowExW(0,L"STATIC",L"DF64 hidden actor reference",WS_POPUP,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);if(!window)throw std::runtime_error("actor reference window");
  api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api)throw std::runtime_error("actor reference API");
  D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window;pp.BackBufferWidth=pp.BackBufferHeight=32;pp.BackBufferFormat=D3DFMT_UNKNOWN;
  checked(api->CreateDevice(0,D3DDEVTYPE_HAL,window,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"actor reference device");
  checked(device->CreateRenderTarget(size,size,D3DFMT_A8R8G8B8,D3DMULTISAMPLE_NONE,0,FALSE,&target,nullptr),"actor target");
  checked(device->CreateDepthStencilSurface(size,size,D3DFMT_D24S8,D3DMULTISAMPLE_NONE,0,FALSE,&depth,nullptr),"actor depth");
  checked(device->CreateOffscreenPlainSurface(size,size,D3DFMT_A8R8G8B8,D3DPOOL_SYSTEMMEM,&readback,nullptr),"actor readback");
 }
 ~Oracle(){target.Reset();depth.Reset();readback.Reset();device.Reset();api.Reset();if(window)DestroyWindow(window);}
 Bytes pixels(){checked(device->GetRenderTargetData(target.Get(),readback.Get()),"actor pixels");D3DLOCKED_RECT lock{};checked(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"lock actor pixels");Bytes out(size*size*4);for(size_t y=0;y<size;++y)std::memcpy(out.data()+y*size*4,static_cast<const uint8_t*>(lock.pBits)+y*lock.Pitch,size*4);checked(readback->UnlockRect(),"unlock actor pixels");return out;}
};
void write(const std::filesystem::path& path,const Bytes& bytes){std::ofstream out(path,std::ios::binary);out.write(reinterpret_cast<const char*>(bytes.data()),static_cast<std::streamsize>(bytes.size()));if(!out)throw std::runtime_error("actor report write");}
}
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";const std::string tag=warp?"warp":"hardware";
 const std::filesystem::path root=df64path::data(),port=df64path::port(),reports=port/L"dx11_dev/reports",pack=port/L"dx11_dev/out_actor/skin_effects/animationalphametal";
 size_t checks=0;const auto check=[&](bool value,const char* reason){++checks;if(!value)throw std::runtime_error(reason);};
 // ---- the actor_scene.cpp fixture contract ----
 const ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));
 const auto* definition=definitions.find("xml/animations/goblin_scout.xml");
 check(definition&&definition->meshes.size()==1&&definition->animations.size()==1&&definition->globalEnabled&&!definition->meshes[0].resolved.empty()&&!definition->animations[0].resolved.empty(),"fixture actor definition unsupported");
 const ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));const auto* shader=shaders.find(definition->globalShader);check(shader!=nullptr,"authored actor shader absent");
 check(shader->effect()=="animationalphametal.teq"&&shader->defaultTechnique()==0,"goblin global shader is not the packed animationalphametal technique 0");
 ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);spawner.spawn({1,"xml/animations/goblin_scout.xml","neutral_run_forward",0,0});
 const auto meshOwner=actors.mesh(1);const auto& mesh=*meshOwner;const auto selected=actors.clip(1);(void)selected;
 check(mesh.materials.size()==1&&mesh.skinInfo[0]==2&&mesh.stride==48,"goblin fixture contract changed");
 const auto reference=buildActorReferencePose(mesh.bones);const auto meshData=prepareMesh(mesh);
 ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));check(mesh.materials[0].textureNames.size()==1,"goblin texture selection ambiguous");
 const auto* textureRecord=resolveDdsTexture(catalog,animationName(mesh.materials[0].textureNames[0]));check(textureRecord!=nullptr,"authored goblin texture absent");
 const auto skinTexture=readTexture(readAsset(root/textureRecord->name)),cubeTexture=readTexture(readAsset(root/L"texture/env_map.dds"));
 const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
 constexpr size_t frameCount=3;constexpr float step=.175f;std::vector<std::vector<std::vector<ActorMatrix>>> frames;
 std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};
 for(size_t frame=0;frame<frameCount;++frame){
  if(frame)actors.advance(1,step);const auto& pose=actors.pose(1);std::vector<std::vector<ActorMatrix>> palettes;
  for(const auto& subset:mesh.skinMaterials){std::vector<ActorMatrix> palette(26,identity);std::array<bool,26> occupied{};
   for(const auto& mapping:subset.boneMapping){check(mapping[0]<26&&mapping[1]<pose.size()&&!occupied[mapping[0]],"invalid goblin skin mapping");occupied[mapping[0]]=true;palette[mapping[0]]=actorMultiply(reference.inverse[mapping[1]],pose[mapping[1]]);}
   for(uint32_t v=subset.fields[4];v<subset.fields[4]+subset.fields[5];++v){const auto* data=mesh.vertexBytes.data()+size_t(v)*mesh.stride;float weight;std::memcpy(&weight,data+12,4);const auto a=data[24],b=data[25];
    if(a>=26||b>=26||!occupied[a]||!occupied[b]||weight<0||weight>1)throw std::runtime_error("invalid goblin vertex influences");
    const auto first=transformPosition(palette[a],mesh.positions[v]),second=transformPosition(palette[b],mesh.positions[v]);
    for(size_t axis=0;axis<3;++axis){const float value=first[axis]*weight+second[axis]*(1-weight);low[axis]=std::min(low[axis],value);high[axis]=std::max(high[axis],value);}}
   palettes.push_back(std::move(palette));}
  frames.push_back(std::move(palettes));}
 const float extent=std::max(high[0]-low[0],high[1]-low[1]);check(extent>0&&high[2]>low[2],"degenerate actor bounds");
 ActorMatrix view{};view[0]=view[5]=1.7f/extent;view[10]=.8f/(high[2]-low[2]);view[12]=-(low[0]+high[0])*.5f*view[0];view[13]=-(low[1]+high[1])*.5f*view[5];view[14]=.1f-low[2]*view[10];view[15]=1;
 // Lighting deliberately non-trivial (fixture uses zero planet color) so skinned NORMALS matter. Same values both APIs.
 render::EnvironmentLighting lighting;lighting.ambient={.35f,.3f,.25f,1};lighting.planetaryColor={.7f,.6f,.5f,1};const std::array<float,3> light{.36f,-.8f,.48f};
 // ---- D3D9 original-source reference ----
 Oracle oracle;auto* d9=oracle.device.Get();auto gpu9=uploadMesh(d9,meshData);auto skin9=uploadTexture(d9,skinTexture);auto cube9=uploadTexture(d9,cubeTexture);
 LegacyEffect effect(d9,loadOriginalShaderSources(),shader->effect(),LegacyCompiler::ExperimentalD3DX31);effect.technique(0);
 effect.texture("REPTextureDirect",skin9.base());effect.texture("REEnvGlobalEnvironmentMap",cube9.base());effect.environmentLighting(lighting);effect.vector3("REEnvPlanetaryLightDir1",light);effect.matrix("REPViewMatrix",identity);effect.matrix("REPViewProjectionMatrix",view);
 checked(d9->SetRenderTarget(0,oracle.target.Get()),"actor target binding");checked(d9->SetDepthStencilSurface(oracle.depth.Get()),"actor depth binding");D3DVIEWPORT9 viewport9{0,0,size,size,0,1};checked(d9->SetViewport(&viewport9),"actor viewport");
 checked(d9->SetRenderState(D3DRS_SRGBWRITEENABLE,FALSE),"actor encoding");checked(d9->SetRenderState(D3DRS_FOGCOLOR,0),"actor fog");
 for(DWORD slot=0;slot<8;++slot){checked(d9->SetSamplerState(slot,D3DSAMP_MINFILTER,D3DTEXF_LINEAR),"min");checked(d9->SetSamplerState(slot,D3DSAMP_MAGFILTER,D3DTEXF_LINEAR),"mag");checked(d9->SetSamplerState(slot,D3DSAMP_MIPFILTER,D3DTEXF_LINEAR),"mip");checked(d9->SetSamplerState(slot,D3DSAMP_SRGBTEXTURE,FALSE),"srgb");}
 checked(d9->SetVertexDeclaration(gpu9.declaration.Get()),"actor declaration");checked(d9->SetStreamSource(0,gpu9.vertices.Get(),0,gpu9.stride),"actor vertices");checked(d9->SetIndices(gpu9.indices.Get()),"actor indices");
 // ---- DX11 ----
 dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);gpu.resize(size,size);
 const auto data=render::readEffectData(readAsset(pack/L"effect.dfe"));const auto& pass=data.pass(0,0);std::vector<dx11::SemanticName> semantics;for(const auto& value:data.uniforms)semantics.push_back({value.first,value.second});
 dx11::OriginalProgram program(gpu,data.programs[pass.vertex].bytecode,data.programs[pass.pixel].bytecode,semantics);
 auto mesh11=dx11::uploadOriginalMesh(gpu,meshData,data.programs[pass.vertex].bytecode);
 auto skin11=dx11::uploadOriginalTexture(gpu,prepareTexture(skinTexture)),cube11=dx11::uploadOriginalTexture(gpu,prepareTexture(cubeTexture));
 D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;dx11::ComPtr<ID3D11SamplerState> sampling;checked(gpu.device()->CreateSamplerState(&sd,&sampling),"actor sampler");
 D3D11_TEXTURE2D_DESC dd{};dd.Width=dd.Height=size;dd.MipLevels=dd.ArraySize=1;dd.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;dd.SampleDesc.Count=1;dd.BindFlags=D3D11_BIND_DEPTH_STENCIL;dx11::ComPtr<ID3D11Texture2D> depthTexture;checked(gpu.device()->CreateTexture2D(&dd,nullptr,&depthTexture),"actor depth11");dx11::ComPtr<ID3D11DepthStencilView> depth11;checked(gpu.device()->CreateDepthStencilView(depthTexture.Get(),nullptr,&depth11),"actor dsv");
 program.texture("LinearSampler_2",skin11.Get());program.sampler("LinearSampler_2",sampling.Get());program.texture("Environment_Sampler",cube11.Get());program.sampler("Environment_Sampler",sampling.Get());
 const auto modern=render::legacySampleGrid(view,size,size);  // once, at the render boundary
 check(program.matrix("REPViewMatrix",identity),"view semantic");check(program.matrix("REPViewProjectionMatrix",modern),"view-projection semantic");
 check(program.floats("REEnvAtmosphereAmbient",lighting.ambient.data(),4),"ambient semantic");check(program.floats("REEnvPlanetaryLightColor1",lighting.planetaryColor.data(),4),"planet color semantic");
 check(program.floats("REEnvStandardFogParams",lighting.fogParams.data(),4),"fog semantic");check(program.floats("REEnvPlanetaryLightDir1",light.data(),3),"light semantic");
 // ---- matrix-array contract checks (no mutation on rejection is covered by validate-before-write) ----
 const auto rejects=[&](auto&& call){try{call();}catch(const std::runtime_error&){return true;}return false;};
 const std::vector<ActorMatrix> palette26(26,identity),palette25(25,identity);
 check(rejects([&]{program.matrixArray("REAnimWorldMatrixArray",palette25);}),"palette count mismatch rejected");
 check(rejects([&]{program.matrix("REAnimWorldMatrixArray",identity);}),"single-matrix setter rejects palette array");
 check(rejects([&]{const float f[4]{};program.floats("REAnimWorldMatrixArray",f,4);}),"float setter rejects palette array");
 check(rejects([&]{program.matrixArray("REPViewMatrix",palette26);}),"array setter rejects non-array matrix");
 check(!program.matrixArray("DF64NoSuchPalette",palette26),"absent palette semantic reports not found");
 {auto bad=palette26;bad[3][13]=std::numeric_limits<float>::quiet_NaN();check(rejects([&]{program.matrixArray("REAnimWorldMatrixArray",bad);}),"nonfinite palette rejected");}
 auto state=render::resolveEffectPassState(pass,render::EffectState{});check(state.fog&&state.depth,"original actor pass fog/depth state");dx11::PassState mapped(gpu,state);
 std::ostringstream json;json<<"{\"device\":\""<<tag<<"\",\"adapter\":\""<<gpu.adapterName()<<"\",\"actor\":\"goblin_scout\",\"effect\":\"animationalphametal.teq\",\"clip\":\"neutral_run_forward\",\"bones\":"<<mesh.bones.size()<<",\"subsets\":"<<mesh.skinMaterials.size()<<",\"palette\":26,\"frames\":[";
 const auto bgra=[](uint32_t c){return std::array<uint8_t,4>{uint8_t(c),uint8_t(c>>8),uint8_t(c>>16),uint8_t(c>>24)};}(clear9);
 bool anyFail=false;
 for(size_t frame=0;frame<frameCount;++frame){
  const float time=static_cast<float>(frame)*step;const std::array<float,4> timeParams{time,frame?step:0,time,std::sin(time)};
  effect.vector("REPTimeParams",timeParams);check(program.floats("REPTimeParams",timeParams.data(),4),"time semantic");
  checked(d9->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,clear9,1,0),"actor clear");checked(d9->BeginScene(),"begin actor frame");
  for(size_t i=0;i<mesh.skinMaterials.size();++i){effect.skinPalette(frames[frame][i]);UINT passes=0;checked(effect.get()->Begin(&passes,0),"actor effect");check(passes==1,"single original pass");
   checked(effect.get()->BeginPass(0),"actor pass");const auto& f=mesh.skinMaterials[i].fields;checked(d9->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,f[4],f[5],f[2]*3,f[3]),"original actor subset draw");checked(effect.get()->EndPass(),"end pass");checked(effect.get()->End(),"effect end");}
  checked(d9->EndScene(),"end actor frame");const auto expected=oracle.pixels();
  gpu.clear({0x10/255.f,0x20/255.f,0x30/255.f,1});auto* context=gpu.context();context->ClearDepthStencilView(depth11.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);
  ID3D11RenderTargetView* rtv=gpu.target();context->OMSetRenderTargets(1,&rtv,depth11.Get());D3D11_VIEWPORT viewport{0,0,float(size),float(size),0,1};context->RSSetViewports(1,&viewport);
  for(size_t i=0;i<mesh.skinMaterials.size();++i){check(program.matrixArray("REAnimWorldMatrixArray",frames[frame][i]),"palette semantic resolved");mapped.bind(context,&program,{0,0,0,0});program.bind(context);const auto& f=mesh.skinMaterials[i].fields;mesh11.draw(context,f[2]*3,f[3]*3);}
  const auto pixels=gpu.readbackBgra();check(pixels.size()==expected.size(),"readback sizes");
  size_t covered9=0,covered11=0,onlyOne=0,overOne=0;unsigned maximum=0;uint64_t total=0;
  for(size_t p=0;p<size_t(size)*size;++p){bool c9=false,c11=false;for(size_t k=0;k<4;++k){c9|=expected[p*4+k]!=bgra[k];c11|=pixels[p*4+k]!=bgra[k];const unsigned d=static_cast<unsigned>(std::abs(int(expected[p*4+k])-int(pixels[p*4+k])));total+=d;maximum=std::max(maximum,d);overOne+=d>1;}covered9+=c9;covered11+=c11;onlyOne+=c9!=c11;}
  if(covered9<1000||covered11<1000)anyFail=true;
  // Hardware gate from the measured RTX3090 baseline (xor 0, max 7, above1 <=91 per frame): coverage must be
  // identical, max channel delta <=8, channels above1 <=200. WARP is report-only (measured max 11, above1 <=1877).
  if(!warp&&(onlyOne!=0||maximum>8||overOne>200)){std::cerr<<"GATE frame "<<frame<<" exceeded hardware bound"<<std::endl;anyFail=true;}
  const auto prefix="skin_goblin_f"+std::to_string(frame);write(reports/(prefix+"_d3d9_"+tag+".bgra"),expected);write(reports/(prefix+"_dx11_"+tag+".bgra"),pixels);
  const double mean=double(total)/double(pixels.size());
  std::cout<<"frame "<<frame<<" t="<<time<<": covered d3d9 "<<covered9<<" dx11 "<<covered11<<" coverage-xor "<<onlyOne<<", mean channel delta "<<mean<<", max "<<maximum<<", above1 "<<overOne<<"\n";
  json<<(frame?",":"")<<"{\"frame\":"<<frame<<",\"time\":"<<time<<",\"covered_d3d9\":"<<covered9<<",\"covered_dx11\":"<<covered11<<",\"coverage_xor\":"<<onlyOne<<",\"mean_difference\":"<<mean<<",\"maximum_difference\":"<<maximum<<",\"above_one\":"<<overOne<<",\"channels\":"<<pixels.size()<<"}";
 }
 json<<"],\"checks\":"<<checks<<"}\n";{std::ofstream out(reports/("skin_goblin_"+tag+".json"));out<<json.str();}
 checked(d9->SetStreamSource(0,nullptr,0,0),"release");checked(d9->SetIndices(nullptr),"release");
 if(anyFail)throw std::runtime_error("paired frame failed coverage or hardware gate");
 std::cout<<"DONE "<<checks<<" checks, "<<gpu.adapterName()<<" ("<<tag<<"); metrics are measurements, not a parity claim\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL actor skin diagnostic: "<<error.what()<<'\n';return 1;}}
