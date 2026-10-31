#include "fx_dynamic_buffer.hpp"
#include <cstring>
#include <stdexcept>
namespace df64::dx11 {
namespace {
void check(HRESULT status,const char* reason){if(FAILED(status))throw std::runtime_error(reason);}
}
TransientRing::TransientRing(Device& device,UINT bind,UINT capacity,UINT maxCapacity):device_(device),bind_(bind),max_(maxCapacity){
    if((bind!=D3D11_BIND_VERTEX_BUFFER&&bind!=D3D11_BIND_INDEX_BUFFER)||!capacity||capacity>maxCapacity)throw std::invalid_argument("transient ring configuration");
    allocate(capacity);
}
void TransientRing::allocate(UINT capacity){
    D3D11_BUFFER_DESC desc{};desc.ByteWidth=capacity;desc.Usage=D3D11_USAGE_DYNAMIC;desc.BindFlags=bind_;desc.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;
    ComPtr<ID3D11Buffer> next;check(device_.device()->CreateBuffer(&desc,nullptr,&next),"transient DX11 dynamic buffer");
    buffer_=std::move(next);capacity_=capacity;cursor_=0;fresh_=true;++epoch_;
}
TransientRing::Allocation TransientRing::write(UINT bytes,UINT alignment,const std::function<void(uint8_t*)>& fill){
    if(!bytes||!alignment||(alignment&(alignment-1))||!fill)throw std::invalid_argument("transient write");
    if(bytes>capacity_){
        if(bytes>max_)throw std::runtime_error("transient write exceeds ring budget");
        UINT next=capacity_;while(next<bytes)next=next>max_/2?max_:next*2;
        allocate(next);++stats_.grows;
    }
    const uint64_t aligned=(uint64_t(cursor_)+alignment-1)&~uint64_t(alignment-1);
    D3D11_MAP mode=D3D11_MAP_WRITE_NO_OVERWRITE;UINT offset=static_cast<UINT>(aligned);
    if(fresh_||aligned+bytes>capacity_){mode=D3D11_MAP_WRITE_DISCARD;offset=0;if(!fresh_)++epoch_;fresh_=false;++stats_.discards;}
    else ++stats_.noOverwrites;
    D3D11_MAPPED_SUBRESOURCE mapped{};check(device_.context()->Map(buffer_.Get(),0,mode,0,&mapped),"transient DX11 map");
    try{fill(static_cast<uint8_t*>(mapped.pData)+offset);}catch(...){device_.context()->Unmap(buffer_.Get(),0);throw;}
    device_.context()->Unmap(buffer_.Get(),0);
    cursor_=offset+bytes;stats_.bytes+=bytes;++stats_.writes;
    return {buffer_.Get(),offset,bytes,epoch_};
}
TransientRing::Allocation TransientRing::write(const void* data,UINT bytes,UINT alignment){
    if(!data)throw std::invalid_argument("transient source");
    return write(bytes,alignment,[&](uint8_t* out){std::memcpy(out,data,bytes);});
}
TransientRing::Allocation TransientRing::vertices(const void* data,UINT count,UINT stride,std::initializer_list<UINT> colors){
    if(!data||!count||!stride||uint64_t(count)*stride>UINT32_MAX)throw std::invalid_argument("transient vertices");
    for(UINT c:colors)if(c+4>stride)throw std::invalid_argument("D3DCOLOR offset outside vertex");
    const UINT bytes=count*stride;
    return write(bytes,16,[&](uint8_t* out){
        std::memcpy(out,data,bytes);
        for(UINT i=0;i<count;++i)for(UINT c:colors)std::swap(out[size_t(i)*stride+c],out[size_t(i)*stride+c+2]);
    });
}
std::vector<uint16_t> weatherQuadIndices(size_t quads){
    if(quads>16383)throw std::invalid_argument("weather 16-bit quad batch");
    std::vector<uint16_t> out;out.reserve(quads*6);
    for(size_t i=0;i<quads;++i){const auto b=static_cast<uint16_t>(i*4);for(int n:{0,1,2,2,1,3})out.push_back(static_cast<uint16_t>(b+n));}
    return out;
}
}
