#include "fx_tracer11.hpp"
#include <stdexcept>
namespace df64::dx11 {
Tracer11::Tracer11(Device& device,const std::filesystem::path& root):effect_(device,root/L"tracershader",
    {{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"COLOR",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,12,D3D11_INPUT_PER_VERTEX_DATA,0}}){}
bool Tracer11::draw(ID3D11DeviceContext* context,TransientRing& ring,const std::vector<tracers::Vertex>& vertices,const FxFrame& frame){
    if(vertices.empty())return false;
    if(vertices.size()<3)throw std::runtime_error("tracer strip below one triangle");
    effect_.bind(context,frame);
    const auto v=ring.vertices(vertices.data(),static_cast<UINT>(vertices.size()),sizeof(tracers::Vertex),{12u});
    if(!ring.valid(v))throw std::runtime_error("tracer transient allocation expired before draw");
    ID3D11Buffer* buffer=v.buffer;const UINT stride=sizeof(tracers::Vertex),offset=v.offset;
    context->IASetVertexBuffers(0,1,&buffer,&stride,&offset);context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    context->Draw(static_cast<UINT>(vertices.size()),0);
    return true;
}
}
