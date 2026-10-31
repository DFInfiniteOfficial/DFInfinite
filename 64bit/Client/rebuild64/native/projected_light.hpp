#pragma once
#include "proxy_structs.gen.hpp"
#include <array>
#include <cmath>
#include <functional>
#include <map>
#include <vector>
#include <algorithm>
namespace df64::lights {
struct ProjectedLight {uint64_t guid=0;bool on=false,staticOnly=false;int32_t color=0;float radius=0;std::array<float,3> position{},scale{};std::array<float,4> rotation{0,0,0,1};std::string mesh;};
class ProjectedLights {
 std::map<uint64_t,ProjectedLight> lights_;std::vector<uint64_t> order_;
 std::array<std::array<float,4>,3> palette_{{{.6f,.05f,.05f,.6f},{1,0,0,.5f},{1,0,0,.5f}}};
 template<size_t N> static bool finite(const std::array<float,N>& v){for(float x:v)if(!std::isfinite(x))return false;return true;}
public:
 const auto& all()const{return lights_;}const auto& order()const{return order_;}const auto& palette()const{return palette_;}
 static uint64_t receiptGuid(uint32_t mask,int32_t result,uint64_t assigned){return (mask&1)&&result==0?assigned:~uint64_t(0);}
 int32_t request(const mw::px::P361_iob& q,const std::function<uint64_t(uint64_t)>& allocate,uint64_t& assigned){
  const auto mask=static_cast<uint32_t>(q.jaa);assigned=q.LightGUID;const bool create=(mask&1)!=0;auto found=lights_.find(assigned);ProjectedLight light;
  if(create){if(q.V){if(!allocate)return -1;assigned=allocate(assigned);}if(!assigned||lights_.count(assigned)||lights_.size()>=4096)return -1;light.guid=assigned;}
  else if(mask&2){if(found==lights_.end())return -1;lights_.erase(found);order_.erase(std::remove(order_.begin(),order_.end(),assigned),order_.end());return 0;}
  else if(mask&0x200){if(q.jab<0||q.jab>2||!q.jac)return -1;const auto c=*q.jac;const std::array<float,4> color{c.r,c.g,c.b,c.a};if(!finite(color))return -1;palette_[size_t(q.jab)]=color;return 0;}
  else {if(found==lights_.end())return -1;light=found->second;}
  if(create){if(!q.afr)return -1;light.mesh=*q.afr;}
  if(create||(mask&4))light.on=q.Sk;
  if(create||(mask&8)){if(!q.Position)return -1;light.position={q.Position->x,q.Position->y,q.Position->z};if(!finite(light.position))return -1;}
  if(create||(mask&0x10)){if(!q.Rotation)return -1;light.rotation={q.Rotation->x,q.Rotation->y,q.Rotation->z,q.Rotation->w};if(!finite(light.rotation))return -1;}
  if(create||(mask&0x20))light.color=q.jab;  // original validates range only for the global palette writer
  if(create||(mask&0x40)){if(std::isfinite(q.Radius))light.radius=q.Radius;else if(create)return -1;}
  if(create||(mask&0x80)){if(!q.bhH)return -1;light.scale={q.bhH->x,q.bhH->y,q.bhH->z};if(!finite(light.scale))return -1;}
  if(create||(mask&0x100))light.staticOnly=q.ivg;
  lights_[assigned]=std::move(light);if(create)order_.push_back(assigned);return 0;
 }
};
}
