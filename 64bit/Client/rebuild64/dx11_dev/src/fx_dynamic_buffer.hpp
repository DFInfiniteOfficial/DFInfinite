#pragma once
// Transient (per-draw) dynamic vertex/index upload for the original dynamic-geometry effects
// (0x233 render-box weather, tracer ribbons). API-specific; CPU geometry stays in the shared
// native legacy_weather_* / legacy_tracer_model headers and is never modified here.
//
// Original D3D9 lock law -> DX11 mapping:
//  * Weather original 013c3032/013c3074: CreateVertexBuffer(usage 0x208 = DYNAMIC|WRITEONLY,
//    FVF 0x102 / 0x142, count*80 / count*96 bytes) -> D3D11_USAGE_DYNAMIC + CPU_ACCESS_WRITE.
//  * Weather original 013c32b4/013c32e7: Lock(0,0,...,0x2000 = D3DLOCK_DISCARD) of the whole
//    buffer every rebuild -> Map(D3D11_MAP_WRITE_DISCARD). DISCARD renames: draws already
//    recorded keep the old contents; the CPU never sees them again.
//  * D3DLOCK_NOOVERWRITE: NOT established for any original weather/tracer path. Used here only
//    as the ring append into space untouched since the last DISCARD (the same contract the D3D9
//    runtime applies to its internal DrawPrimitiveUP/DrawIndexedPrimitiveUP stream, which is
//    what the current MAIN adapters call) -> Map(D3D11_MAP_WRITE_NO_OVERWRITE).
//  * Tracer original 013bde80/013be160 + MAIN: DrawPrimitiveUP(TRIANGLESTRIP) of XYZ|DIFFUSE.
//  * D3DCOLOR (A8R8G8B8 in memory B,G,R,A): the IA reads R8G8B8A8_UNORM; the R/B bytes are
//    swapped ONLY in the uploaded copy (same law as original_geometry.cpp). CPU bytes unchanged.
//
// Lifetime: an Allocation is valid for draws recorded until the next write that wraps the ring
// (epoch change). Callers draw immediately after writing; no allocation survives an epoch.
#include "device.hpp"
#include <functional>
#include <initializer_list>
namespace df64::dx11 {
class TransientRing {
public:
    struct Allocation {ID3D11Buffer* buffer=nullptr;UINT offset=0,bytes=0;uint64_t epoch=0;};
    struct Stats {uint64_t discards=0,noOverwrites=0,grows=0,bytes=0,writes=0;};
    // bind: D3D11_BIND_VERTEX_BUFFER or D3D11_BIND_INDEX_BUFFER. Capacity grows (power of two)
    // up to maxCapacity, never beyond; a larger single write throws.
    TransientRing(Device& device,UINT bind,UINT capacity,UINT maxCapacity);
    Allocation write(UINT bytes,UINT alignment,const std::function<void(uint8_t*)>& fill);
    Allocation write(const void* data,UINT bytes,UINT alignment);
    // Vertices with D3DCOLOR fields at the given byte offsets (BGRA -> RGBA in the copy only).
    Allocation vertices(const void* data,UINT count,UINT stride,std::initializer_list<UINT> d3dcolorOffsets={});
    bool valid(const Allocation& a)const{return a.buffer&&a.epoch==epoch_&&a.buffer==buffer_.Get();}
    const Stats& stats()const{return stats_;}
    UINT capacity()const{return capacity_;}
    ID3D11Buffer* buffer()const{return buffer_.Get();}
private:
    Device& device_;UINT bind_,capacity_=0,max_,cursor_=0;uint64_t epoch_=0;bool fresh_=true;
    ComPtr<ID3D11Buffer> buffer_;Stats stats_;
    void allocate(UINT capacity);
};
// Original weather quad pattern (013c3010; MAIN particle_forward indices(count,true)).
std::vector<uint16_t> weatherQuadIndices(size_t quads);
}
