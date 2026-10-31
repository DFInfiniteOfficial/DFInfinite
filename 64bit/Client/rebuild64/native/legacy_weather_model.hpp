#pragma once
// Recovered render-box ray field, not the old generic preview.
// Original 013ddaf0 (strips), 013dd930 (CRT samples), 013dd830 (retention),
// 013dd350 (refill). No graphics or request dependencies.
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <functional>
#include <optional>
#include <stdexcept>
#include <vector>
namespace df64::legacy_weather {
using Vec3=std::array<float,3>;
struct Bounds {Vec3 lo{},hi{};};
struct Rect {float x0=0,z0=0,x1=0,z1=0;};
struct Strips {Rect first,second;Bounds scratch;};
inline bool contains(const Bounds& outer,const Bounds& inner){
    for(size_t i=0;i<3;++i)if(inner.lo[i]<outer.lo[i]||inner.hi[i]>outer.hi[i])return false;
    return true;
}
inline bool intersects(const Bounds& a,const Bounds& b){
    for(size_t i=0;i<3;++i)if(a.lo[i]>b.hi[i]||b.lo[i]>a.hi[i])return false;
    return true;
}
inline Rect footprint(const Bounds& b){return {b.lo[0],b.lo[2],b.hi[0],b.hi[2]};}
inline Strips exposedStrips(const std::optional<Bounds>& previous,const Bounds& next){
    Strips out{footprint(next),footprint(next),next};
    if(!previous||contains(*previous,next)||contains(next,*previous)||!intersects(*previous,next))return out;
    const auto& old=*previous;
    if(std::abs(next.hi[0]-old.hi[0])<=.000001f){
        if(next.lo[2]<=old.lo[2]){out.first.z0=next.lo[2];out.first.z1=old.lo[2];}
        else{out.first.z0=old.hi[2];out.first.z1=next.hi[2];}
        out.second=out.first;
    }else if(std::abs(next.hi[2]-old.hi[2])<=.000001f){
        if(next.lo[0]<=old.lo[0]){out.first.x0=next.lo[0];out.first.x1=old.lo[0];}
        else{out.first.x0=old.hi[0];out.first.x1=next.hi[0];}
        out.second=out.first;
    }else{
        if(next.lo[2]<=old.lo[2]){out.first.z0=next.lo[2];out.first.z1=old.lo[2];}
        else{out.first.z0=old.hi[2];out.first.z1=next.hi[2];}
        if(next.lo[0]<=old.lo[0]){out.second.x0=next.lo[0];out.second.x1=old.lo[0];}
        else{out.second.x0=old.hi[0];out.second.x1=next.hi[0];}
        // Original diagonal path stores overlap in +214 but samples the two
        // independent strips equally, including their common corner.
        for(size_t i=0;i<3;++i){out.scratch.lo[i]=std::max(old.lo[i],next.lo[i]);out.scratch.hi[i]=std::min(old.hi[i],next.hi[i]);}
    }
    return out;
}
struct Ray {Vec3 start{};std::optional<Vec3> hit;};
struct Parameters {Vec3 position{},extent{},direction{0,-1,0};uint32_t rays=0;bool collision=false,updateAll=false;};
using Random15=std::function<uint32_t()>;
// Return nearest original mesh-physics ray parameter, not normalized fraction.
using Collision=std::function<std::optional<float>(const Vec3&,const Vec3&,float)>;
inline void validate(const Parameters& p){
    for(const auto& v:{p.position,p.extent,p.direction})for(float x:v)if(!std::isfinite(x))throw std::invalid_argument("nonfinite weather ray parameter");
    for(float x:p.extent)if(x<0||!std::isfinite(2*x))throw std::invalid_argument("invalid weather extent");
    if(p.rays>16383)throw std::invalid_argument("weather ray budget");
    for(size_t i=0;i<3;++i)if(!std::isfinite(p.position[i]-p.extent[i])||!std::isfinite(p.position[i]+p.extent[i]))throw std::invalid_argument("weather bounds overflow");
}
class RayField {
    std::optional<Bounds> previous_;
    std::vector<Ray> lines_;
public:
    const std::vector<Ray>& lines()const{return lines_;}
    const std::optional<Bounds>& previous()const{return previous_;}
    void clear(){previous_.reset();lines_.clear();}
    // Caller invokes on the original pose/update trigger, not every draw.
    void refill(const Parameters& p,const Random15& random,const Collision& collision={}){
        validate(p);
        if(!random)throw std::invalid_argument("weather CRT source missing");
        if(p.collision&&!collision)throw std::invalid_argument("weather scene collision missing");
        Bounds next;for(size_t i=0;i<3;++i){next.lo[i]=p.position[i]-p.extent[i];next.hi[i]=p.position[i]+p.extent[i];}
        const auto strips=exposedStrips(previous_,next);
        if(p.updateAll)lines_.clear();
        else lines_.erase(std::remove_if(lines_.begin(),lines_.end(),[&](const Ray& r){
            if(!r.hit)return true;
            for(size_t i=0;i<3;++i)if((*r.hit)[i]<next.lo[i]||(*r.hit)[i]>=next.hi[i])return true;
            return false;
        }),lines_.end());
        lines_.reserve(p.rays);
        auto sample=[&](){const auto n=random();if(n>32767)throw std::invalid_argument("weather CRT value outside 15 bits");return n;};
        const auto interpolate=[](uint32_t n,float lo,float hi){return static_cast<float>(static_cast<double>(n)*static_cast<double>(1.0f/32767.0f)*(hi-lo)+lo);};
        size_t count=lines_.size();
        while(count<p.rays){
            // Native consumes two preliminary XZ draws before overwriting XZ.
            (void)sample();(void)sample();
            const auto& strip=sample()<16384?strips.second:strips.first;
            Ray ray;ray.start[0]=interpolate(sample(),strip.x0,strip.x1);
            ray.start[2]=interpolate(sample(),strip.z0,strip.z1);
            ray.start[1]=static_cast<float>(static_cast<double>(p.position[1])+p.extent[1]-static_cast<double>(p.extent[1])*.1f);
            if(p.collision){
                if(const auto t=collision(ray.start,p.direction,p.extent[1]*2)){
                    if(!std::isfinite(*t)||*t<0||*t>p.extent[1]*2)throw std::runtime_error("weather collision returned invalid ray parameter");
                    Vec3 hit;for(size_t i=0;i<3;++i)hit[i]=ray.start[i]+p.direction[i]*(*t);ray.hit=hit;
                }
                ++count;
            }else count+=2; // 013dd6ac: deliberately preserve the original +2.
            lines_.push_back(ray);
        }
        previous_=next;
    }
};
} // namespace df64::legacy_weather
