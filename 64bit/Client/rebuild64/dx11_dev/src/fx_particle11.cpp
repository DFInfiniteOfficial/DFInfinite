#include "fx_particle11.hpp"
#include <stdexcept>
namespace df64::dx11 {
namespace {
std::vector<D3D11_INPUT_ELEMENT_DESC> launchLayout(){return {{"POSITION",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"NORMAL",0,DXGI_FORMAT_R32G32B32_FLOAT,0,16,D3D11_INPUT_PER_VERTEX_DATA,0},
    {"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,28,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",1,DXGI_FORMAT_R32_FLOAT,0,36,D3D11_INPUT_PER_VERTEX_DATA,0}};}
std::vector<D3D11_INPUT_ELEMENT_DESC> spriteLayout(){return {{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,12,D3D11_INPUT_PER_VERTEX_DATA,0}};}
}
Particles11::Particles11(Device& device,const std::filesystem::path& root)
    :device_(device),quad0_(device,root/L"quadparticle",launchLayout(),0,true),quad1_(device,root/L"quadparticle",launchLayout(),1,true),
     sprite0_(device,root/L"eparticle",spriteLayout(),0,true),sprite1_(device,root/L"eparticle",spriteLayout(),1,true){}
void Particles11::launchMesh(const void* vertices,UINT stride,UINT quads,const std::vector<uint16_t>& indices){
    if(!vertices||!quads||stride!=40||indices.size()!=size_t(quads)*6)throw std::runtime_error("particle launch mesh shape");
    D3D11_BUFFER_DESC d{};d.ByteWidth=quads*4*stride;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_VERTEX_BUFFER;D3D11_SUBRESOURCE_DATA s{vertices,0,0};
    ComPtr<ID3D11Buffer> v,i;if(FAILED(device_.device()->CreateBuffer(&d,&s,&v)))throw std::runtime_error("particle launch vertices");
    d.ByteWidth=static_cast<UINT>(indices.size()*sizeof(uint16_t));d.BindFlags=D3D11_BIND_INDEX_BUFFER;s.pSysMem=indices.data();if(FAILED(device_.device()->CreateBuffer(&d,&s,&i)))throw std::runtime_error("particle launch indices");
    launches_=v;launchIndices_=i;launchCount_=quads;launchStride_=stride;
}
void Particles11::drawQuads(ID3D11DeviceContext* context,bool alphaWrite,UINT quads,const FxFrame& frame){
    if(!quads)return;if(!launchCount_)throw std::runtime_error("particle launch mesh missing");if(quads>launchCount_)throw std::runtime_error("particle count above the launch mesh");
    effect(Kind::Quad,alphaWrite).bind(context,frame);
    ID3D11Buffer* buffer=launches_.Get();const UINT stride=launchStride_,offset=0;
    context->IASetVertexBuffers(0,1,&buffer,&stride,&offset);context->IASetIndexBuffer(launchIndices_.Get(),DXGI_FORMAT_R16_UINT,0);context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    context->DrawIndexed(quads*6,0,0);
}
void Particles11::drawExplosion(ID3D11DeviceContext* context,bool alphaWrite,TransientRing& vertices,TransientRing& indices,const void* sprite,UINT stride,const std::vector<uint16_t>& ix,const FxFrame& frame){
    if(stride!=20||ix.size()!=6)throw std::runtime_error("explosion sprite shape");
    effect(Kind::Explosion,alphaWrite).bind(context,frame);
    const auto v=vertices.vertices(sprite,4,stride);const auto i=indices.write(ix.data(),static_cast<UINT>(ix.size()*sizeof(uint16_t)),4);
    if(!vertices.valid(v)||!indices.valid(i))throw std::runtime_error("explosion transient allocation expired before draw");
    ID3D11Buffer* buffer=v.buffer;const UINT offset=v.offset;
    context->IASetVertexBuffers(0,1,&buffer,&stride,&offset);context->IASetIndexBuffer(i.buffer,DXGI_FORMAT_R16_UINT,i.offset);context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    context->DrawIndexed(6,0,0);
}
}
