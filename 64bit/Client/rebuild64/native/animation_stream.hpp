#pragma once
// Original stream buffer 013d2710/013d3060/013d3520 and render sampling 012d5450.
// 16.16 samples remain separate from interpolated render poses.
#include "physics_sim.hpp"
#include <deque>
namespace df64::phys {
inline Q4 streamSlerp(Q4 a,Q4 b,float t){float d=0;for(size_t i=0;i<4;++i)d+=a[i]*b[i];if(d<0){d=-d;for(auto& x:b)x=-x;}float x=1-t,y=t;if(d<0.9995f){const float angle=std::acos(std::clamp(d,-1.0f,1.0f)),s=std::sin(angle);x=std::sin((1-t)*angle)/s;y=std::sin(t*angle)/s;}Q4 q{};float n=0;for(size_t i=0;i<4;++i){q[i]=a[i]*x+b[i]*y;n+=q[i]*q[i];}if(n>0){n=1/std::sqrt(n);for(auto& v:q)v*=n;}return q;}
struct StreamKey {int32_t step=0;Fix3 position{};Q4 rotation{0,0,0,1};bool stopped=false,predicted=false;};
class AnimationStream {
 std::deque<StreamKey> keys_;
 StreamKey predict()const{
  auto next=keys_.back();++next.step;next.predicted=true;
  if(keys_.size()<2||next.stopped)return next;
  size_t real=keys_.size()-1;while(real&&keys_[real].predicted)--real;
  float distance=0;for(size_t i=real+1;i<keys_.size();++i)distance+=fixLength(fsub(keys_[i].position,keys_[i-1].position));
  if(distance>=maxPredictionDistance){next.stopped=true;return next;}
  const auto& last=keys_.back();const auto& prev=keys_[keys_.size()-2];
  if(positionPrediction!=0&&velocityPrediction!=0){
   V3 delta=fvec(fsub(last.position,prev.position));
   if(positionPrediction==1&&velocityPrediction==1){const float n=length(delta);if(n>1)delta=mul(delta,1/n);}
   else if(keys_.size()>2){const auto old=fvec(keys_[keys_.size()-3].position);const auto a=fvec(prev.position),b=fvec(last.position);for(size_t i=0;i<3;++i)delta[i]=b[i]*1.5f-a[i]*2+old[i]*0.5f;}
   next.position=fadd(last.position,fixOf(delta));
  }
  if(rotationPrediction&&keys_.size()>2){Q4 inv{-prev.rotation[0],-prev.rotation[1],-prev.rotation[2],prev.rotation[3]};next.rotation=qmul(qmul(last.rotation,inv),last.rotation);}
  return next;
 }
 void trim(){const size_t limit=static_cast<size_t>(std::clamp(maxFrames,3,4096));while(keys_.size()>limit)keys_.pop_front();}
public:
 int maxFrames=100,positionPrediction=1,velocityPrediction=1,rotationPrediction=0;
 float maxPredictionDistance=10;
 void clear(){keys_.clear();}
 void seed(int32_t step,const Fix3& p,const Q4& q){keys_.clear();keys_.push_back({step,p,q,false,false});}
 bool empty()const{return keys_.empty();}
 // 013d2bd0: render may not consume a future-only buffer. Unlike at(),
 // this rejects steps before the oldest key instead of clamping to it.
 bool renderReady(int32_t step){if(keys_.empty()||step<keys_.front().step)return false;(void)at(step);return true;}
 void insert(StreamKey key){
  key.predicted=false;
  if(keys_.empty()){keys_.push_back(key);return;}
  if(key.step<keys_.front().step)return;
  if(static_cast<int64_t>(key.step)-keys_.back().step>4096){seed(key.step,key.position,key.rotation);keys_.back().stopped=key.stopped;return;}
  while(keys_.back().step<key.step){keys_.push_back(predict());trim();}
  const auto index=static_cast<size_t>(key.step-keys_.front().step);if(index>=keys_.size())return;
  keys_[index]=key;
  // Late real sample repairs preceding missing frames, then predicts the following gap again.
  size_t first=index;while(first&&keys_[first-1].predicted)--first;
  if(first&&first<index){const auto start=keys_[first-1];const float width=static_cast<float>(index-first+1);for(size_t i=first;i<index;++i){const float t=static_cast<float>(i-first+1)/width;for(size_t a=0;a<3;++a)keys_[i].position[a]=wrapAdd(start.position[a],truncF(static_cast<float>(wrapSub(key.position[a],start.position[a]))*t));}}
  auto tail=keys_;while(keys_.size()>index+1)keys_.pop_back();for(size_t i=index+1;i<tail.size();++i){if(!tail[i].predicted){keys_.push_back(tail[i]);continue;}keys_.push_back(predict());}trim();
 }
 StreamKey at(int32_t step){if(keys_.empty())return {};if(step<=keys_.front().step)return keys_.front();if(static_cast<int64_t>(step)-keys_.back().step>4096){auto key=keys_.back();key.step=step;key.stopped=true;seed(step,key.position,key.rotation);keys_.back().stopped=true;return keys_.back();}while(keys_.back().step<step){keys_.push_back(predict());trim();}return keys_.at(static_cast<size_t>(step-keys_.front().step));}
 StreamKey render(int32_t step,float alpha){const auto a=at(step-1),b=at(step);StreamKey out=b;for(size_t i=0;i<3;++i)out.position[i]=wrapAdd(a.position[i],truncF(static_cast<float>(wrapSub(b.position[i],a.position[i]))*alpha));out.rotation=streamSlerp(a.rotation,b.rotation,alpha);return out;}
};
}
