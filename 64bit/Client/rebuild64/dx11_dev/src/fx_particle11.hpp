#pragma once
// DX11 rendering of the original forward particles (MAIN particle_forward.cpp draw(Quad) / draw(Explosion)):
//  * Quad emitters: quadparticle.teq (T0 colour, T1 = HDR flag -> alpha write), the shared 16383-quad launch mesh
//    (LaunchVertex 40 bytes: FLOAT4 POSITION, FLOAT3 NORMAL, FLOAT2 TEXCOORD0, FLOAT1 TEXCOORD1) and particle quad
//    indices {0,1,2,0,2,3}; one DrawIndexed of count*6 indices (= DrawIndexedPrimitiveUP count*4 / count*2).
//  * Explosions: eparticle.teq T0/T1, one 4-vertex sprite (SpriteVertex 20 bytes: FLOAT3 POSITION, FLOAT2 TEXCOORD0).
// Packs: compile_fx_effects.py (vs_1_1 COLOR saturation + ps_1_1 FOG / alpha-test wrappers). Constants come from the
// shared particle_forward_core (API-neutral) through program(); the caller binds textures/samplers/environment.
// No state is restored: the caller rebinds after the call.
#include "fx_effect11.hpp"
namespace df64::dx11 {
class Particles11 {
public:
    enum class Kind {Quad,Explosion};
    Particles11(Device&,const std::filesystem::path& packRoot);
    OriginalProgram& program(Kind kind,bool alphaWrite){return effect(kind,alphaWrite).program();}
    bool hasLaunchMesh()const{return launchCount_!=0;}
    // Static launch mesh (vertices: count*4 LaunchVertex, indices: count*6 uint16).
    void launchMesh(const void* vertices,UINT stride,UINT quadCount,const std::vector<uint16_t>& indices);
    void drawQuads(ID3D11DeviceContext*,bool alphaWrite,UINT quadCount,const FxFrame&);
    void drawExplosion(ID3D11DeviceContext*,bool alphaWrite,TransientRing& vertices,TransientRing& indices,const void* sprite,UINT stride,const std::vector<uint16_t>& quadIndices,const FxFrame&);
private:
    FxEffect& effect(Kind kind,bool alphaWrite){return kind==Kind::Quad?(alphaWrite?quad1_:quad0_):(alphaWrite?sprite1_:sprite0_);}
    Device& device_;FxEffect quad0_,quad1_,sprite0_,sprite1_;
    ComPtr<ID3D11Buffer> launches_,launchIndices_;UINT launchCount_=0,launchStride_=0;
};
}
