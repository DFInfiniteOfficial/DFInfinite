#pragma once
#include "static_mesh.hpp"
#include "prop_spatial_index.hpp"
#include "environment_types.hpp"
#include <optional>
#include <string_view>
namespace df64 {
// Position equations in the unchanged original .teq/windswing.frag files.
// Unknown position programs always remain visible. These are bounds, not a
// replacement simulation: time, vertex colors and all shader execution stay GPU-side.
enum PropPosition : unsigned { propRigid=1,propWind=2,propLeaves=4,propRotateY=8 };
inline unsigned propPositionProgram(std::string_view effect){
    if(effect=="defaultshader.teq" || effect=="defaultshader_a.teq" ||
       effect=="water_coast.teq" || effect=="water_mud.teq" ||
       effect=="armoursharp.teq" || effect=="prop_alphametal.teq" || effect=="alphaglow.teq")return propRigid;
    if(effect=="treepineshader.teq")return propWind;
    if(effect=="treepineshadervp.teq")return propLeaves;
    if(effect=="defaultshader_a_cw.teq")return propRotateY;
    return 0;
}
inline std::optional<std::array<float,3>> propNormalExtent(const StaticMesh& mesh){
    const VertexElement* normal=nullptr;
    for(const auto& e:mesh.declaration)if(e.usage==3 && e.usageIndex==0 && e.stream!=255){
        if(normal || e.stream || e.type!=2 || e.method || size_t(e.offset)+12>mesh.stride)return {};
        normal=&e;
    }
    if(!normal || mesh.vertexBytes.size()!=uint64_t(mesh.vertexCount)*mesh.stride)return {};
    std::array<float,3> extent{};
    for(size_t i=0;i<mesh.vertexCount;++i){std::array<float,3> n{};std::memcpy(n.data(),mesh.vertexBytes.data()+i*mesh.stride+normal->offset,12);
        for(size_t a=0;a<3;++a){if(!std::isfinite(n[a]))return {};extent[a]=std::max(extent[a],std::abs(n[a]));}}
    return extent;
}
inline std::optional<std::array<float,6>> propShaderWorldBounds(
    const std::array<float,6>& source,unsigned programs,const std::optional<std::array<float,3>>& normals,
    const std::array<float,6>* authored,const std::array<float,16>& world,const render::EnvironmentLighting& lighting){
    if(!programs)return {};
    for(auto f:source)if(!std::isfinite(f))return {};
    for(size_t a=0;a<3;++a)if(source[a]>source[a+3])return {};
    auto box=source;std::array<float,3> worldWind{};
    if(programs&propRotateY){
        const double x=std::max(std::abs(double(source[0])),std::abs(double(source[3])));
        const double z=std::max(std::abs(double(source[2])),std::abs(double(source[5])));
        const float radius=static_cast<float>(std::hypot(x,z));box[0]=box[2]=-radius;box[3]=box[5]=radius;
    }
    if(programs&(propWind|propLeaves)){
        for(auto f:render::windDirection(lighting))if(!std::isfinite(f))return {};
        if(!authored)return {};
        for(auto f:*authored)if(!std::isfinite(f))return {};
        const double height=double((*authored)[4])-(*authored)[1];if(!(height>0))return {};
        // Preserve the original precedence: InPos.y - BBMin.y / MaxY.
        const double bias=double((*authored)[1])/height;
        const double amplitude=.051*std::max(std::abs(double(source[1])-bias),std::abs(double(source[4])-bias));
        if(programs&propWind){const auto wind=render::windDirectionObjectSpace(lighting,world);
            for(size_t a=0;a<3;++a){const float extra=static_cast<float>(std::abs(wind[a])*amplitude);box[a]-=extra;box[a+3]+=extra;}}
        if(programs&propLeaves){
            if(!normals)return {};
            const auto wind=render::windDirection(lighting);
            for(size_t a=0;a<3;++a){if(!std::isfinite((*normals)[a]) || (*normals)[a]<0 || !std::isfinite(wind[a]))return {};
                // Leaf extrusion uses raw normals (not normalized), sin * .5 * saturate(1-Diffuse.y).
                const float extra=.5f*(*normals)[a];box[a]-=extra;box[a+3]+=extra;
                worldWind[a]=static_cast<float>(std::abs(wind[a])*amplitude);}
        }
    }
    auto placed=PropSpatialIndex::placed(box,world);if(!placed.bounded)return {};
    for(size_t a=0;a<3;++a){placed.box[a]-=worldWind[a];placed.box[a+3]+=worldWind[a];
        const float margin=1e-4f*std::max({1.f,std::abs(placed.box[a]),std::abs(placed.box[a+3])});
        placed.box[a]-=margin;placed.box[a+3]+=margin;
        if(!std::isfinite(placed.box[a]) || !std::isfinite(placed.box[a+3]))return {};}
    return placed.box;
}
// PERF P5: static CONSERVATIVE world box of a shader-deformed placement (vegetation / rotate-Y), a superset of every
// propShaderWorldBounds result for wind direction components |w| <= windCap: the wind terms use the largest possible
// amplitude, the margins are doubled. Lets the page tree cull vegetation hierarchically; the exact per-frame test still
// runs for every candidate, so the drawn set is unchanged. Unbounded (always a candidate) whenever the exact law is.
inline PropSpatialIndex::Entry propShaderConservativeEntry(const std::array<float,6>& source,unsigned programs,const std::optional<std::array<float,3>>& normals,const std::array<float,6>* authored,const std::array<float,16>& world,float windCap){
 if(!programs)return {};for(auto f:source)if(!std::isfinite(f))return {};for(size_t k=0;k<3;++k)if(source[k]>source[k+3])return {};
 auto box=source;double worldWind=0;
 if(programs&propRotateY){const double x=std::max(std::abs(double(source[0])),std::abs(double(source[3]))),z=std::max(std::abs(double(source[2])),std::abs(double(source[5])));const float r=static_cast<float>(std::hypot(x,z));box[0]=box[2]=-r;box[3]=box[5]=r;}
 if(programs&(propWind|propLeaves)){if(!authored)return {};for(auto f:*authored)if(!std::isfinite(f))return {};const double height=double((*authored)[4])-(*authored)[1];if(!(height>0))return {};
  const double bias=double((*authored)[1])/height;const double amplitude=.051*std::max(std::abs(double(source[1])-bias),std::abs(double(source[4])-bias));
  if(programs&propWind)for(size_t k=0;k<3;++k){const float extra=static_cast<float>(amplitude*1.001+1e-4);box[k]-=extra;box[k+3]+=extra;}   // |object-space wind| <= 1 (normalized)
  if(programs&propLeaves){if(!normals)return {};for(size_t k=0;k<3;++k){if(!std::isfinite((*normals)[k])||(*normals)[k]<0)return {};const float extra=.5f*(*normals)[k]*1.001f+1e-4f;box[k]-=extra;box[k+3]+=extra;}worldWind=amplitude*windCap*1.001+1e-4;}}
 auto placed=PropSpatialIndex::placed(box,world);if(!placed.bounded)return {};
 for(size_t k=0;k<3;++k){placed.box[k]-=static_cast<float>(worldWind);placed.box[k+3]+=static_cast<float>(worldWind);const float margin=4e-4f*std::max({1.f,std::abs(placed.box[k]),std::abs(placed.box[k+3])})+1e-3f;placed.box[k]-=margin;placed.box[k+3]+=margin;
  if(!std::isfinite(placed.box[k])||!std::isfinite(placed.box[k+3]))return {};}
 return placed;}
// Largest |wind direction| component (>= 1) the conservative entries must cover this frame; -1 when it is not finite.
inline float propWindCap(const render::EnvironmentLighting& l){const auto w=render::windDirection(l);float m=1.f;for(auto f:w){if(!std::isfinite(f))return -1.f;m=std::max(m,std::abs(f));}return m;}
}
