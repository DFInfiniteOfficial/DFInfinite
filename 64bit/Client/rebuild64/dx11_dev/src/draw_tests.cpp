#include "draw.hpp"
#include <cstring>
#include <iostream>
#include <stdexcept>
using namespace df64;
int main(int argc,char** argv){try{
 const bool warp=argc>1&&std::string(argv[1])=="--warp";dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);gpu.resize(32,32);gpu.clear({0,0,0,1});auto backend=dx11::createDrawDevice(gpu);size_t checks=0;
 const auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
 struct Vertex{float x,y,z,u,v;};const Vertex vertices[]={{-1,1,0,0,0},{1,1,0,1,0},{-1,-1,0,0,1},{1,-1,0,1,1}};const uint16_t indices[]={0,1,2,2,1,3};
 render::MeshData mesh;mesh.vertexCount=4;mesh.indexCount=6;mesh.stride=sizeof(Vertex);mesh.attributes={{0,render::VertexFormat::Float3,render::Semantic::Position,0},{12,render::VertexFormat::Float2,render::Semantic::TexCoord,0}};mesh.vertices.resize(sizeof vertices);std::memcpy(mesh.vertices.data(),vertices,sizeof vertices);mesh.indices.resize(sizeof indices);std::memcpy(mesh.indices.data(),indices,sizeof indices);
 render::TextureData texture;texture.width=texture.height=2;texture.mips=1;texture.surfaces={{0,0,2,2,8,2,{0,0,255,255,0,255,0,255,255,0,0,255,255,255,255,255}}};
 auto geometry=std::shared_ptr<const render::MeshResource>(backend->createMesh(mesh));auto tex=std::shared_ptr<const render::TextureResource>(backend->createTexture(texture));auto shader=std::shared_ptr<const render::ShaderResource>(backend->createShader({}));render::MaterialDesc description;description.shader=shader;description.texture=tex;auto material=std::shared_ptr<const render::MaterialResource>(backend->createMaterial(description));
 render::RenderPass pass;pass.width=pass.height=32;pass.draws={{geometry,material,0,6}};backend->submit(pass);const auto pixels=gpu.readbackBgra();
 for(size_t y=0;y<32;++y)for(size_t x=0;x<32;++x){const auto& bytes=texture.surfaces[0].bytes;const size_t source=((y/16)*2+x/16)*4,destination=(y*32+x)*4;for(size_t c=0;c<4;++c)check(pixels[destination+c]==bytes[source+c],"DX11 exact portable textured pixel");}
 const auto before=gpu.readbackBgra();pass.draws[0].indexCount=9;bool rejected=false;try{backend->submit(pass);}catch(const std::runtime_error&){rejected=true;}check(rejected&&before==gpu.readbackBgra(),"invalid DX11 packet rejected before clear");pass.draws[0].indexCount=6;
 auto foreign=dx11::createDrawDevice(gpu);pass.draws[0].mesh=std::shared_ptr<const render::MeshResource>(foreign->createMesh(mesh));rejected=false;try{backend->submit(pass);}catch(const std::runtime_error&){rejected=true;}check(rejected&&before==gpu.readbackBgra(),"foreign resource rejected atomically");pass.draws[0].mesh=geometry;
 ID3D11RenderTargetView* saved=nullptr;gpu.context()->OMGetRenderTargets(1,&saved,nullptr);dx11::ComPtr<ID3D11RenderTargetView> previous;previous.Attach(saved);backend->submit(pass);ID3D11RenderTargetView* restored=nullptr;gpu.context()->OMGetRenderTargets(1,&restored,nullptr);check(restored==saved,"DX11 immediate target state restored");if(restored)restored->Release();
 auto world=std::shared_ptr<const render::ShaderResource>(backend->createShader({render::ShaderProgram::WorldTextured}));description.shader=world;pass.draws[0].material=std::shared_ptr<const render::MaterialResource>(backend->createMaterial(description));pass.draws[0].worldViewProjection[12]=1;backend->submit(pass);const auto moved=gpu.readbackBgra();for(size_t y=0;y<32;++y)for(size_t x=0;x<16;++x)for(size_t c=0;c<4;++c)check(moved[(y*32+x)*4+c]==0,"DX11 row-vector world translation");
 std::cout<<"PASS "<<checks<<" DX11 shared draw-contract GPU checks, "<<gpu.adapterName()<<"; utility pipeline only, not original world materials\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11 draws: "<<error.what()<<"\n";return 1;}}
