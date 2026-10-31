#include "fx_weather11.hpp"
#include <stdexcept>
namespace df64::dx11 {
namespace {
std::vector<D3D11_INPUT_ELEMENT_DESC> mainLayout(){return {{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,12,D3D11_INPUT_PER_VERTEX_DATA,0}};}
std::vector<D3D11_INPUT_ELEMENT_DESC> impactLayout(){return {{"POSITION",0,DXGI_FORMAT_R32G32B32_FLOAT,0,0,D3D11_INPUT_PER_VERTEX_DATA,0},{"COLOR",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,12,D3D11_INPUT_PER_VERTEX_DATA,0},{"TEXCOORD",0,DXGI_FORMAT_R32G32_FLOAT,0,16,D3D11_INPUT_PER_VERTEX_DATA,0}};}
template<class Vertex> size_t batches(ID3D11DeviceContext* context,TransientRing& vertices,TransientRing& indices,const std::vector<Vertex>& source,std::initializer_list<UINT> colors){
    if(source.size()%4)throw std::runtime_error("weather vertices are not whole quads");
    const size_t quads=source.size()/4;size_t draws=0;
    context->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    for(size_t first=0;first<quads;first+=16383){
        const auto batch=std::min<size_t>(16383,quads-first);
        // Same per-call stream content as DrawIndexedPrimitiveUP: vertices then 16-bit indices.
        const auto v=vertices.vertices(source.data()+first*4,static_cast<UINT>(batch*4),sizeof(Vertex),colors);
        const auto ix=weatherQuadIndices(batch);
        const auto i=indices.write(ix.data(),static_cast<UINT>(ix.size()*sizeof(uint16_t)),4);
        if(!vertices.valid(v)||!indices.valid(i))throw std::runtime_error("weather transient allocation expired before draw");
        ID3D11Buffer* buffer=v.buffer;const UINT stride=sizeof(Vertex),offset=v.offset;
        context->IASetVertexBuffers(0,1,&buffer,&stride,&offset);context->IASetIndexBuffer(i.buffer,DXGI_FORMAT_R16_UINT,i.offset);
        context->DrawIndexed(static_cast<UINT>(ix.size()),0,0);++draws;
    }
    return draws;
}
}
Weather11::Weather11(Device& device,const std::filesystem::path& root):main_(device,root/L"boxlines",mainLayout()),impact_(device,root/L"boxlinesimpact",impactLayout()){}
Weather11::Stats Weather11::draw(ID3D11DeviceContext* context,TransientRing& vertices,TransientRing& indices,const legacy_weather::Geometry& g,const FxFrame& frame,const Inputs& in){
    Stats stats;
    if(!g.main.empty()){
        if(!in.mainTexture||!in.sampler)throw std::runtime_error("weather main texture missing");
        main_.program().floats("REPGlobalMaterialDiffuse",in.diffuse.data(),4);
        main_.program().texture("LinearSampler_2",in.mainTexture);main_.program().sampler("LinearSampler_2",in.sampler);
        main_.bind(context,frame);stats.draws+=batches(context,vertices,indices,g.main,{});stats.mainQuads=g.main.size()/4;
    }
    if(!g.impact.empty()){
        if(!in.impactTexture||!in.sampler)throw std::runtime_error("weather impact texture missing");
        impact_.program().texture("LinearSampler_2",in.impactTexture);impact_.program().sampler("LinearSampler_2",in.sampler);
        impact_.bind(context,frame);stats.draws+=batches(context,vertices,indices,g.impact,{12u});stats.impactQuads=g.impact.size()/4;
    }
    return stats;
}
}
