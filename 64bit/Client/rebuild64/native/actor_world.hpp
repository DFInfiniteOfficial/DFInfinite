#pragma once
#include "graphics.hpp"
#include "scene_environment.hpp"
#include "actor_dispatch.hpp"
#include "actor_definitions.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "actor_reference_pose.hpp"
#include <memory>
#include <limits>
#include <map>
#include <string>
namespace df64 {
// Placement from the 0x229 spawn reply / 0xb7 response: position + quaternion (x,y,z,w).
struct ActorPlacement {std::array<float,3> position{};std::array<float,4> rotation{0,0,0,1};};
// Engine object position: the middleware stores 16.16 fixed point (0125c760: cvttss2si(v*65536.0f)) and
// SF3DEngine reads it back as int/65536 (10021170: fild, fdiv 65536.0, fstp float).
inline float actorEngineCoordinate(float v){
    const float scaled=v*65536.0f;
    const int32_t fixed=(scaled>-2147483648.0f && scaled<2147483648.0f)?static_cast<int32_t>(scaled):std::numeric_limits<int32_t>::min();
    return static_cast<float>(static_cast<double>(fixed)/65536.0);
}
// SF3DEngine scene node: setRotation 103c8c00 stores the quaternion and D3DXQuaternionNormalize's it; the
// world matrix 103c88e0 is D3DXMatrixAffineTransformation(scale +0x2c (1.0 from 103c8ce0), centre +0x20
// (assumed zero), normalized quaternion +4, translation = fixed position/65536 + centre). With centre 0 and
// scale 1 this is RotationQuaternion(normalized q) * Translation(p), row-vector convention.
inline ActorMatrix actorPlacementMatrix(const ActorPlacement& p){
    for(auto f:p.position)if(!std::isfinite(f))throw std::runtime_error("non-finite actor placement");
    for(auto f:p.rotation)if(!std::isfinite(f))throw std::runtime_error("non-finite actor rotation");
    float x=p.rotation[0],y=p.rotation[1],z=p.rotation[2],w=p.rotation[3];
    const float norm2=x*x+y*y+z*z+w*w;
    if(norm2<1e-12f)throw std::runtime_error("degenerate actor rotation");
    const float n=std::sqrt(norm2);x/=n;y/=n;z/=n;w/=n;
    return {1-2*(y*y+z*z),2*(x*y+z*w),2*(x*z-y*w),0,
        2*(x*y-z*w),1-2*(x*x+z*z),2*(y*z+x*w),0,
        2*(x*z+y*w),2*(y*z-x*w),1-2*(x*x+y*y),0,
        actorEngineCoordinate(p.position[0]),actorEngineCoordinate(p.position[1]),actorEngineCoordinate(p.position[2]),1};
}
// SF3DEngine 102ead20: D3DXMatrixScaling(0x3cd013a9 = 0.0254f) - authored actor meshes are in inches.
inline ActorMatrix actorContainerScale(){const float s=0.0254f;return {s,0,0,0,0,s,0,0,0,0,s,0,0,0,0,1};}
// Runtime texture overrides of one actor (ModifyShaderTextureRequest 0xa4): (part = SubsetID, texture slot) ->
// texture path relative to the texture root (e.g. "dds\a1_ork_m_head.dds"). Slot = index of the material texture
// in material order (each drawable material has exactly one texture) [I].
using ActorTextureOverrides=std::map<std::pair<uint32_t,uint32_t>,std::string>;
struct WorldActor {uint64_t handle=0;std::string definition;ActorPlacement placement;const ActorTextureOverrides* textures=nullptr;};
struct ActorWorldStats {size_t actors=0,drawn=0,subsets=0,unsupported=0,meshUploads=0,textureUploads=0;std::map<std::string,size_t> reasons;};
// Draws dispatcher actors inside an already begun scene with the original skinning effect
// (REAnimWorldMatrixArray = inverse reference * animated pose * placement).
class ActorWorldRenderer {
    struct Impl;std::unique_ptr<Impl> impl_;
public:
    ActorWorldRenderer(IDirect3DDevice9* device,const ActorDefinitions& definitions,const ShaderDefinitions& shaders,const ResourceCatalog& catalog);
    ~ActorWorldRenderer();
    ActorWorldStats draw(ActorDispatch& actors,const std::vector<WorldActor>& placed,const std::array<float,16>& viewProjection,float time,float delta,const render::EnvironmentLighting& lighting);
};
}
