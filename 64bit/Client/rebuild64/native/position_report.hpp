#pragma once
#include "physics_sim.hpp"
namespace df64 {
// 012f15e0/012f1630: WindowSize is an outstanding-response limit, not averaging.
// 012f2600/012f26c0: mode 1 exact changes, 2 every evaluation, 4 length thresholds.
struct PositionReport {
 uint32_t counter=0,window=0;int checks=0,mode=1;float interval=0,lastTime=0,positionDelta=0,rotationDelta=0;
 phys::V3 position{};phys::Q4 rotation{0,0,0,1};
 bool due(double now)const{return counter<window&&(interval==0||static_cast<double>(lastTime+interval)<=now);}
 bool changed(const phys::V3& p,const phys::Q4& q)const{
  if(mode==2)return true;bool pos=false,rot=false;
  if(checks&1){if(mode==1)pos=p!=position;else if(mode==4)pos=positionDelta==0||phys::length(phys::sub(p,position))>positionDelta;}
  if(checks&2){if(mode==1)rot=q!=rotation;else if(mode==4){float sum=0;for(size_t i=0;i<4;++i){const float d=q[i]-rotation[i];sum+=d*d;}rot=rotationDelta==0||std::sqrt(sum)>rotationDelta;}}
  return pos||rot;
 }
 bool sample(double now,const phys::V3& p,const phys::Q4& q){if(!due(now)||!changed(p,q))return false;++counter;lastTime=static_cast<float>(now);position=p;rotation=q;return true;}
 void modify(uint32_t mask){if(mask&8)++counter;if((mask&4)&&counter)--counter;if(mask&0x10)counter=0;}
};
}
