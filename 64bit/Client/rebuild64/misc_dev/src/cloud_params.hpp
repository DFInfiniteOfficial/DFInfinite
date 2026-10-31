#pragma once
// API-independent part of the cloud layer (SFGlobalHemisphere), recovered from the unpatched middleware
// (sfmiddleware_backup_pre_borderless.dll). Evidence: misc_dev/evidence/*.txt, MISC_IMPL.md.
//
//   013a4f50 [D]  per-frame render-context reset, run BEFORE the environment collection 013c5550 (caller 012c6340):
//                 REEnvCloudParams (ctx+0x568) = { atmosphere+0x20 CloudCover, hemisphere+0x88 RelativeCloudCover,
//                 atmosphere+0x24 CloudThickness, ctx+0x574 never written }. The atmosphere/hemisphere pointers are
//                 the ones the PREVIOUS collection stored (ctx+0x478/+0x47c), so .y is one frame old and nothing is
//                 written before the first collection. It also zeroes the planet light slots ctx+0x4a8../0x508.. .
//   0136d1d0 [D]  hemisphere texture-layer selection (cache +0x84, relative +0x88, current texture +0x60,
//                 shader texture map slot 0 = textures[floor-side], slot 1 = textures[ceil-side] after the parity swap).
//   013a54f0 [D]  planet light slots: map ctx+0x4a0 walked with the DECREMENT iterator 0136f000 from the header,
//                 i.e. highest Intensity first; inactive planets leave their (zeroed) slot.
//   013c5820 [D]  planet+0xc0 REEnvPlanetPosition = (0,LogicalDistance,0) * Rot(LocalRotation)... see planetPosition().
//   013a6b70 [D]  upload: slot 21 REEnvCloudParams = ctx+0x568; slots 16..19 planet_i+0xc0 (same decrement walk,
//                 only while count > i); slots 7..15 light dirs/colours from the context arrays.
#include "environment_registry.hpp"
#include <array>
#include <cmath>
#include <cstring>
#include <cstdint>
#include <map>
#include <vector>
namespace df64::misc {
using render::EnvVec3;using render::EnvVec4;using render::EnvQuat;

// D3DXMatrixRotationQuaternion (row-vector convention; no normalisation, as D3DX).
inline std::array<float,16> rotationMatrix(const EnvQuat& q){
    const float x=q[0],y=q[1],z=q[2],w=q[3];
    return {1-2*(y*y+z*z),2*(x*y+z*w),2*(x*z-y*w),0, 2*(x*y-z*w),1-2*(x*x+z*z),2*(y*z+x*w),0, 2*(x*z+y*w),2*(y*z-x*w),1-2*(x*x+y*y),0, 0,0,0,1};
}
inline std::array<float,16> multiply(const std::array<float,16>& a,const std::array<float,16>& b){   // D3DXMatrixMultiply(a*b)
    std::array<float,16> r{};
    for(int i=0;i<4;++i)for(int j=0;j<4;++j){float s=0;for(int k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}
    return r;
}
inline std::array<float,16> translation(float x,float y,float z){return {1,0,0,0,0,1,0,0,0,0,1,0,x,y,z,1};}
inline std::array<float,16> scaling(float s){return {s,0,0,0,0,s,0,0,0,0,s,0,0,0,0,1};}
inline EnvVec3 transformCoord(const EnvVec3& v,const std::array<float,16>& m){   // D3DXVec3TransformCoord
    float o[4];for(int j=0;j<4;++j)o[j]=v[0]*m[j]+v[1]*m[4+j]+v[2]*m[8+j]+m[12+j];
    const float w=o[3];if(w==0)return {o[0],o[1],o[2]};
    return {o[0]/w,o[1]/w,o[2]/w};
}

// 013c5ec0 [D] hemisphere world matrix: Scaling(s,s,s) * RotationQuaternion(+0x34) * Translation(t),
// t = Translation(+0x28) + camera position unless the render-context byte ctx+0 is set (012c6340 copies a
// manager flag into it each frame; [I] it is clear in the game client: the client is not a world-builder view).
inline std::array<float,16> hemisphereWorld(const render::HemisphereObject& h,const EnvVec3& eye,bool contextFlag=false){
    float t[3]={h.translation[0],h.translation[1],h.translation[2]};
    if(!contextFlag){t[0]=eye[0]+t[0];t[1]=eye[1]+t[1];t[2]=eye[2]+t[2];}
    return multiply(multiply(scaling(h.scale),rotationMatrix(h.rotation)),translation(t[0],t[1],t[2]));
}
// 013c5820 [D]: V = TransformCoord(0, Rot(LocalRotation +0x84) * T(0, LogicalDistance +0x94, 0) * Rot(PlanetRotation +0x74)
// * T(camera)), stored at planet+0xc0. Computed for every planet in the draw loop (no Visible/Active test before it).
inline EnvVec3 planetPosition(const render::PlanetObject& p,const EnvVec3& eye){
    const auto m=multiply(multiply(multiply(rotationMatrix(p.localRotation),translation(0,p.logicalDistance,0)),rotationMatrix(p.planetRotation)),translation(eye[0],eye[1],eye[2]));
    return transformCoord({0,0,0},m);
}

// Planet slots as uploaded to an effect (013a54f0 + 013c5820 + 013a6b70), highest Intensity first.
struct PlanetSlots {
    uint32_t count=0;                       // ctx+0x4a4: planets in the map (active or not)
    std::array<EnvVec3,8> lightDir{};       // ctx+0x4a8 + 12 i (zeroed each frame by 013a4f50)
    std::array<EnvVec4,4> lightColor{};     // ctx+0x508 + 16 i {LightColor.rgb, Intensity}
    EnvVec4 averaged{0,0,0,0};              // ctx+0x548
    std::array<EnvVec3,4> position{};       // planet_i+0xc0, i < 4
};
inline PlanetSlots planetSlots(const render::EnvironmentRegistry& registry,const EnvVec3& eye){
    // 013a5460 -> 0127d6f0 insert keyed by Intensity (+0xcc), equal keys after the existing ones.
    std::multimap<float,const render::PlanetObject*> map;
    for(const auto& o:registry.order())if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());map.emplace(p->intensity,p);}
    PlanetSlots s;s.count=static_cast<uint32_t>(map.size());
    if(map.empty())return s;
    float sum=0;size_t slot=0;
    for(auto it=map.rbegin();it!=map.rend();++it,++slot){   // 0136f000 decrement walk from the header
        const auto* p=it->second;
        if(slot<s.position.size())s.position[slot]=planetPosition(*p,eye);
        if(!p->active)continue;
        const auto dir=render::env_detail::rotate(p->planetRotation,{0,-1,0});   // 0125e0b0, constant 016243d0 = -1
        if(slot<s.lightDir.size())s.lightDir[slot]=dir;
        if(slot<s.lightColor.size())s.lightColor[slot]={p->lightColor[0],p->lightColor[1],p->lightColor[2],p->intensity};
        sum+=p->intensity;
    }
    if(sum!=0){   // the original divides unconditionally (a zero sum gives non-finite values; not reproduced)
        for(auto it=map.rbegin();it!=map.rend();++it){const auto* p=it->second;if(!p->active)continue;
            const float weight=static_cast<float>(p->intensity*(1.0/double(sum)));
            s.averaged[0]=weight*p->lightColor[0]+s.averaged[0];s.averaged[1]=p->lightColor[1]*weight+s.averaged[1];s.averaged[2]=p->lightColor[2]*weight+s.averaged[2];}
    }
    s.averaged[3]=1.0f<sum?1.0f:sum;
    return s;
}

// 0136d1d0 [D], applied to the textures the fill actually loaded (+0x78 vector; 0129c460 skips a texture it cannot get).
// slot0/slot1 are shader texture-map slots 0/1 (REPTexture0/1); current = +0x60 (REPCurrentCloudTexture, slot 8).
struct HemisphereLayers {
    float cachedCover=-1.0f;   // +0x84 (constructor 0136d120)
    float relative=0;          // +0x88
    int32_t slot0=-1,slot1=-1,current=-1;
    // Returns false when nothing was selected (same cover, no textures) or the original would index out of range.
    bool select(size_t count,float cover){
        if(cover==cachedCover || count==0)return false;   // ucomiss: an unordered (NaN) compare does not return
        cachedCover=cover;
        const int32_t last=static_cast<int32_t>(count)-1;
        const float n=static_cast<float>(last);
        float v=n*cover;if(n<v)v=n;
        float a=std::floor(v),b=std::ceil(v);             // 014fa100 / 014f83f0 (x87 control words 0x173f / 0x1b3f)
        if(a==b){
            if(static_cast<int32_t>(a)==last || static_cast<int32_t>(a)!=0){relative=bits(0x3f7ff972);a-=1.0f;}
            else{b+=1.0f;relative=bits(0x38d1b717);}
        }else{
            relative=v-a;if(bits(0x38d1b717)>relative)relative=bits(0x38d1b717);   // constants 01624378 / 016246c4
            if(relative>bits(0x3f7fbe77))relative=bits(0x3f7fbe77);
        }
        if((static_cast<int32_t>(a)&1)==0){relative=1.0f-relative;const float t=a;a=b;b=t;}   // floor side even: swap
        const long long first=static_cast<long long>(b),second=static_cast<long long>(a);   // fistp under control word |0xc00 (chop)
        if(first<0 || second<0 || size_t(first)>=count || size_t(second)>=count)return false;
        current=static_cast<int32_t>(first);slot1=current;slot0=static_cast<int32_t>(second);
        return true;
    }
    static float bits(uint32_t u){float f;static_assert(sizeof f==sizeof u);std::memcpy(&f,&u,sizeof f);return f;}
};

// 013a4f50 / 013a6b70 slot 21 with the one-frame pointer lag of the render context.
class CloudParamsState {
    bool atmosphereSeen_=false,hemisphereSeen_=false;render::EnvGuid atmosphere_=0,hemisphere_=0;
    EnvVec4 params_{0,0,0,0};   // [I] ctx+0x568..0x574 are not set by the constructor 013a4b10 (operator new, no clear): 0 here
public:
    // Call once per frame before using this frame's collection. hemisphereRelative = the hemisphere +0x88 value that
    // the previous collection left (the caller keeps it, because the rebuild runs its selection inside the draw).
    const EnvVec4& beginFrame(const render::EnvironmentRegistry& registry,float hemisphereRelative){
        if(atmosphereSeen_){if(const auto* a=registry.find<render::AtmosphereObject>(atmosphere_,render::EnvObjectType::Atmosphere)){params_[0]=a->cloudCover;params_[2]=a->cloudThickness;}}
        if(hemisphereSeen_)params_[1]=hemisphereRelative;
        return params_;
    }
    // The collection 013c5550 stores the last object of each type in creation order (ctx+0x478 / ctx+0x47c).
    void collected(const render::AtmosphereObject* a,const render::HemisphereObject* h){
        if(a){atmosphereSeen_=true;atmosphere_=a->guid;}
        if(h){hemisphereSeen_=true;hemisphere_=h->guid;}
    }
    const EnvVec4& params()const{return params_;}
};
}
