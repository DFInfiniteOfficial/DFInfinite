#pragma once
#include "legacy_weather_model.hpp"
namespace df64::legacy_weather {
using Vec2=std::array<float,2>;using Color=std::array<float,4>;
// Original013c3010 FVF 0x102/0x142, not the preview's diffuse main vertex.
struct MainVertex {Vec3 position;Vec2 uv;};
struct ImpactVertex {Vec3 position;uint32_t color;Vec2 uv;};
struct Geometry {std::vector<MainVertex> main;std::vector<ImpactVertex> impact;};
struct DrawParameters {
    Vec3 extent{},direction{0,-1,0};Vec2 scale{1,1},repeat{1,1},scroll{};
    Vec2 impactStartScale{1,1},impactEndScale{1,1};
    Color impactStart{1,1,1,1},impactEnd{1,1,1,0};
    float impactLife=1,swingRadius=0,swingFrequency=0;
    uint32_t perLine=1,usage=0;bool impact=false;
};
struct View {Vec3 right{1,0,0},up{0,1,0},eye{};bool relative=false;double time=0;};
inline Vec3 add(const Vec3& a,const Vec3& b){return {a[0]+b[0],a[1]+b[1],a[2]+b[2]};}
inline Vec3 mul(const Vec3& a,float x){return {a[0]*x,a[1]*x,a[2]*x};}
inline Vec3 sub(const Vec3& a,const Vec3& b){return {a[0]-b[0],a[1]-b[1],a[2]-b[2]};}
inline float fraction(float x){return static_cast<float>(static_cast<double>(x)-std::floor(static_cast<double>(x)));}
// Original stores numerator to float before subtracting floor of the unrounded
// double/x87 intermediate. Keep this observable rounding rather than fmod(time).
inline float clockFraction(double x){return static_cast<float>(static_cast<double>(static_cast<float>(x))-std::floor(x));}
inline uint32_t packedColor(const Color& c){
    auto byte=[](float f){return f>=1?255u:f<=0?0u:static_cast<uint32_t>(static_cast<double>(f)*255+.5);};
    return (byte(c[3])<<24)|(byte(c[0])<<16)|(byte(c[1])<<8)|byte(c[2]);
}
inline Vec3 corner(const View& v,float x,float y){return add(mul(v.right,x),mul(v.up,y));}
inline Vec3 swing(const DrawParameters& p,const View& v,float seed,float yawPhase){
    const float a=p.swingRadius*seed,s=static_cast<float>(std::sin(v.time*static_cast<double>(p.swingFrequency)*seed));
    const float yaw=yawPhase*3.1415927f;
    return {a*std::cos(yaw)*s,0,-a*std::sin(yaw)*s};
}
inline Geometry geometry(const std::vector<Ray>& rays,const DrawParameters& p,const View& v){
    if(rays.size()>16383||p.perLine>1024||p.usage>1||!std::isfinite(v.time))throw std::invalid_argument("weather geometry parameters");
    for(const auto& values:{p.extent,p.direction,v.right,v.up,v.eye})for(float x:values)if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather geometry vector");
    for(const auto& values:{p.scale,p.repeat,p.scroll,p.impactStartScale,p.impactEndScale})for(float x:values)if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather geometry scale");
    for(const auto& values:{p.impactStart,p.impactEnd})for(float x:values)if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather geometry color");
    for(float x:{p.impactLife,p.swingRadius,p.swingFrequency})if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather geometry scalar");
    Geometry out;const size_t perLine=p.usage==1?p.perLine:1;
    if(rays.size()*perLine>65536)throw std::invalid_argument("weather geometry allocation budget");
    out.main.reserve(rays.size()*perLine*4);if(p.impact&&p.usage==0)out.impact.reserve(rays.size()*4);
    const std::array<Vec3,4> corners{corner(v,-p.scale[0]*.5f,p.scale[1]),corner(v,p.scale[0]*.5f,p.scale[1]),corner(v,-p.scale[0]*.5f,0),corner(v,p.scale[0]*.5f,0)};
    const std::array<Vec2,4> uv{{{0,0},{p.repeat[0],0},{0,p.repeat[1]},{p.repeat[0],p.repeat[1]}}};
    for(const auto& ray:rays){
        const Vec3 origin=v.relative?sub(ray.start,v.eye):ray.start;
        const auto endpoint=ray.hit?(v.relative?sub(*ray.hit,v.eye):*ray.hit):add(origin,{p.direction[0]*p.extent[0],p.direction[1]*p.extent[1],p.direction[2]*p.extent[2]});
        const float worldSeed=ray.start[0]+ray.start[2];
        if(p.usage==0){
            const float seed=fraction(origin[0]+origin[2]),phase=clockFraction(v.time+worldSeed);
            const auto offset=swing(p,v,seed,phase);
            for(size_t i=0;i<4;++i){const Vec3 base=i<2?origin:endpoint;out.main.push_back({add(add(base,corners[i]),offset),{p.scroll[0]*phase+uv[i][0],p.scroll[1]*phase+uv[i][1]}});}
            if(p.impact&&ray.hit){
                // Original013c3c98 MULTIPLIES ImpactLifeTime, not division.
                const float life=fraction(static_cast<float>((static_cast<double>(endpoint[1])+worldSeed)*p.impactLife));
                Vec2 size{};Color color{};for(size_t i=0;i<2;++i)size[i]=(p.impactEndScale[i]-p.impactStartScale[i])*life+p.impactStartScale[i];
                for(size_t i=0;i<4;++i)color[i]=(p.impactEnd[i]-p.impactStart[i])*life+p.impactStart[i];
                const Vec3 base{endpoint[0],endpoint[1]-p.impactStartScale[1]+size[1]*.5f,endpoint[2]};
                const std::array<Vec3,4> unit{corner(v,-.5f,1),corner(v,.5f,1),corner(v,-.5f,0),corner(v,.5f,0)};
                // Original scales world X by width and Y/Z by height AFTER
                // the camera transform; don't replace with a rotated ellipse.
                for(size_t i=0;i<4;++i){const auto& c=unit[i];out.impact.push_back({add(base,{c[0]*size[0],c[1]*size[1],c[2]*size[1]}),packedColor(color),{i%2?1.f:0.f,i/2?1.f:0.f}});}
            }
        }else{
            const auto difference=sub(endpoint,origin);const float distance=std::sqrt(difference[0]*difference[0]+difference[2]*difference[2]+difference[1]*difference[1]);
            for(size_t particle=0;particle<perLine;++particle){
                const float source=static_cast<float>(static_cast<double>(particle+1)*worldSeed),seed=fraction(source);
                const float phase=clockFraction(v.time*static_cast<double>(p.swingFrequency)+source);
                const float t=(p.scale[1]+distance)*phase;
                const auto center=add(add(origin,mul(p.direction,t)),swing(p,v,seed,phase));
                for(size_t i=0;i<4;++i)out.main.push_back({add(center,corners[i]),uv[i]});
            }
        }
    }
    for(const auto& vertex:out.main)for(float x:vertex.position)if(!std::isfinite(x))throw std::runtime_error("weather vertex overflow");
    for(const auto& vertex:out.main)for(float x:vertex.uv)if(!std::isfinite(x))throw std::runtime_error("weather UV overflow");
    for(const auto& vertex:out.impact)for(float x:vertex.position)if(!std::isfinite(x))throw std::runtime_error("weather impact overflow");
    return out;
}
static_assert(sizeof(MainVertex)==20&&sizeof(ImpactVertex)==24,"original weather FVF strides");
}
