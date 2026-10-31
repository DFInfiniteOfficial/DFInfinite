#pragma once
// Original012fe790 lifecycle; graphics-independent parameters. Inner drawing and
// outer receiver lighting are separate consumers, not interchangeable effects.
#include "proxy_structs.gen.hpp"
#include <array>
#include <cmath>
#include <functional>
#include <map>
namespace df64::lights {
struct Sphere {uint64_t guid=0;bool on=false,innerOn=false,outerOn=false;std::array<float,3> position{};std::array<float,4> innerColor{};float innerIntensity=0,innerRadius=0,outerRadius=0;int32_t outerColor=0;std::string texture;};
class Spheres {
 std::map<uint64_t,Sphere> lights_;
 template<size_t N> static bool finite(const std::array<float,N>& v){for(float x:v)if(!std::isfinite(x))return false;return true;}
public:
 const std::map<uint64_t,Sphere>& all()const{return lights_;}
 static uint64_t receiptGuid(uint32_t mask,int32_t result,uint64_t assigned){return (mask&1)&&result==0?assigned:~uint64_t(0);}
 int32_t request(const mw::px::P94_iny& q,const std::function<uint64_t(uint64_t)>& allocate,uint64_t& assigned){
  assigned=q.LightGUID;const auto mask=static_cast<uint32_t>(q.iZS);auto found=lights_.find(assigned);Sphere s;
  if(mask&1){if(q.V){if(!allocate)return -1;assigned=allocate(assigned);}if(!assigned||lights_.count(assigned))return -1;s.guid=assigned;}
  else {if(found==lights_.end())return -1;if(mask&2){lights_.erase(found);return 0;}s=found->second;}
  const bool create=(mask&1)!=0;
  if(create||(mask&4))s.on=q.Sk;
  if(create||(mask&8)){if(!q.Position)return -1;s.position={q.Position->x,q.Position->y,q.Position->z};if(!finite(s.position))return -1;}
  if(create||(mask&0x10)){if(!std::isfinite(q.InnerRadius))return -1;s.innerRadius=q.InnerRadius;}
  // Original modify ignores a nonfinite outer radius instead of poisoning culling.
  if(create||(mask&0x20)){if(std::isfinite(q.OuterRadius))s.outerRadius=q.OuterRadius;else if(create)return -1;}
  if(create||(mask&0x40)){if(!std::isfinite(q.InnerIntensity))return -1;s.innerIntensity=q.InnerIntensity;}
  if(create||(mask&0x80)){if(!q.InnerColor)return -1;const auto& c=*q.InnerColor;s.innerColor={c.r,c.g,c.b,c.a};if(!finite(s.innerColor))return -1;}
  if(create||(mask&0x100)){if(!q.TextureName)return -1;s.texture=*q.TextureName;}
  if(create||(mask&0x200))s.outerColor=q.OuterColorNumber;
  if(create||(mask&0x400))s.outerOn=q.OuterOn;
  if(create||(mask&0x800))s.innerOn=q.InnerOn;
  lights_[assigned]=std::move(s);return 0;
 }
};
}
