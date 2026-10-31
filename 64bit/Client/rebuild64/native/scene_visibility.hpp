#pragma once
#include "world_transform.hpp"
#include <algorithm>
#include <limits>
namespace df64 {
// Conservative homogeneous D3D clip test. A box crossing a plane stays visible.
// Only use for geometry whose vertex shader does not deform its positions.
inline bool boxVisible(const std::array<float,6>& box,const std::array<float,16>& world,const std::array<float,16>& view){
    for(auto f:box)if(!std::isfinite(f))return true;
    for(auto f:world)if(!std::isfinite(f))return true;
    for(auto f:view)if(!std::isfinite(f))return true;
    for(size_t a=0;a<3;++a)if(box[a]>box[a+3])return true;
    std::array<bool,6> outside{true,true,true,true,true,true};
    for(unsigned corner=0;corner<8;++corner){
        std::array<double,4> p{box[(corner&1)?3:0],box[(corner&2)?4:1],box[(corner&4)?5:2],1},w{},c{};
        for(size_t a=0;a<4;++a)for(size_t b=0;b<4;++b)w[a]+=p[b]*world[b*4+a];
        for(size_t a=0;a<4;++a)for(size_t b=0;b<4;++b)c[a]+=w[b]*view[b*4+a];
        const double margin=1e-4*std::max({1.0,std::abs(c[0]),std::abs(c[1]),std::abs(c[2]),std::abs(c[3])});
        const std::array<double,6> distance{c[3]+c[0],c[3]-c[0],c[3]+c[1],c[3]-c[1],c[2],c[3]-c[2]};
        for(size_t plane=0;plane<6;++plane)outside[plane]=outside[plane] && distance[plane]<-margin;
    }
    return std::none_of(outside.begin(),outside.end(),[](bool value){return value;});
}
}
