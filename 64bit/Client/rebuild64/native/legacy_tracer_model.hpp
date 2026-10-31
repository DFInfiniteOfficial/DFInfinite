#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <deque>
#include <limits>
#include <vector>
namespace df64::tracers {
using V3=std::array<float,3>;using Q4=std::array<float,4>;
inline V3 add(const V3& a,const V3& b){return {a[0]+b[0],a[1]+b[1],a[2]+b[2]};}
inline float distance(const V3& a,const V3& b){const float x=a[0]-b[0],y=a[1]-b[1],z=a[2]-b[2];return std::sqrt(x*x+z*z+y*y);}
inline V3 rotate(const Q4& q,const V3& v){
    const float x=q[0],y=q[1],z=q[2],w=q[3],tx=2*(y*v[2]-z*v[1]),ty=2*(z*v[0]-x*v[2]),tz=2*(x*v[1]-y*v[0]);
    return {v[0]+w*tx+y*tz-z*ty,v[1]+w*ty+z*tx-x*tz,v[2]+w*tz+x*ty-y*tx};
}
struct Pose{V3 position{};Q4 rotation{0,0,0,1};};
struct Pair{V3 upper{},lower{};float born=0;};
struct Vertex{V3 position{};uint32_t colour=0;};
static_assert(sizeof(Vertex)==16);
// Original tracer relation state and simulation: 012f4ee0 records pose writes,
// 012f50d0 gates by render frame, 012f51f0/012f5600 construct point pairs.
class Model {
    std::deque<Pose> history_;std::deque<Pair> points_;Pose current_;V3 accepted_{};
    uint64_t lastFrame_=std::numeric_limits<uint64_t>::max();
    Pair pair(const Pose& pose,const Q4& camera,float now)const{
        const auto transform=[&](const V3& local){return add(pose.position,faceCamera?rotate(camera,local):relationType==0?rotate(pose.rotation,local):local);};
        return {transform(first),transform(second),now};
    }
public:
    V3 first{},second{};std::array<float,4> start{},end{};
    float upperStart=0,upperEnd=0,lowerStart=0,lowerEnd=0,minDistance=0,lifetime=0;
    int32_t maxPoints=0,relationType=0;bool enabled=false,faceCamera=false,fallOff=true,direct=false;
    void initial(Pose pose,bool retiredAnchor){current_=pose;direct=retiredAnchor;}
    void resize(int32_t count){
        if(count<maxPoints){size_t remove=static_cast<size_t>(int64_t(maxPoints)-count);while(remove--&&!points_.empty())points_.pop_front();}
        maxPoints=count;
    }
    // Called from actual engine pose write-back, independently of visibility.
    void capture(const Pose& pose){
        direct=false;current_=pose;if(maxPoints<2||maxPoints>1000)return;
        const bool accept=!(minDistance>0)||history_.empty()||distance(pose.position,history_.back().position)>minDistance;
        if(accept)history_.push_back(pose);
        // 012f4ee0: the capture ring holds strictly fewer than maxPoints-1.
        while(history_.size()>=static_cast<size_t>(maxPoints-1))history_.pop_front();
    }
    void forgetHistory(){history_.clear();points_.clear();}
    void update(uint64_t frame,double total,const Q4& camera){
        if(!enabled||maxPoints<2||maxPoints>1000||frame==lastFrame_)return;
        lastFrame_=frame;const float now=static_cast<float>(total);if(!std::isfinite(now))return;
        // Raw 012f5133/36: remove FRESH front pairs, stop at an expired pair.
        // This is counterintuitive but binary-proven; do not silently invert it.
        if(lifetime>0)while(!points_.empty()&&points_.front().born+lifetime>now)points_.pop_front();
        if(direct){
            if(minDistance>0&&distance(current_.position,accepted_)<minDistance)return;
            points_.push_back(pair(current_,camera,now));accepted_=current_.position;
            if(points_.size()>=static_cast<size_t>(maxPoints))points_.pop_front();
            return;
        }
        const int64_t excess=int64_t(points_.size())-maxPoints+1+int64_t(history_.size());
        for(int64_t i=0;i<excess&&!points_.empty();++i)points_.pop_front();
        for(const auto& pose:history_)if(!(minDistance>0)||distance(pose.position,accepted_)>=minDistance)points_.push_back(pair(pose,camera,now));
        if(history_.size()>1)accepted_=history_.back().position;
        const auto last=pair(current_,camera,now);
        if(!(minDistance>0)||distance(current_.position,accepted_)>=minDistance){points_.push_back(last);accepted_=current_.position;}
        else if(!points_.empty())points_.back()=last;
        else points_.push_back(last);
        history_.clear();
    }
    const std::deque<Pair>& points()const{return points_;}
    size_t historyCount()const{return history_.size();}
    std::vector<Vertex> vertices()const{
        std::vector<Vertex> result;if(!enabled||points_.size()<2||maxPoints<2||maxPoints>1000)return result;
        const auto byte=[](float x){return x>=1?255u:x>0?static_cast<uint32_t>(x*255+.5f):0u;};
        const auto packed=[&](float t,bool upper){std::array<float,3> rgb{};for(size_t k=0;k<3;++k)rgb[k]=fallOff?(end[k]-start[k])*t+start[k]:start[k];
            const float a=upper?(fallOff?(upperEnd-upperStart)*t+upperStart:upperStart):(fallOff?(lowerEnd-lowerStart)*t+lowerStart:lowerStart);
            return (byte(a)<<24)|(byte(rgb[0])<<16)|(byte(rgb[1])<<8)|byte(rgb[2]);};
        result.reserve(points_.size()*2);size_t index=0;
        for(const auto& p:points_){const float t=1-static_cast<float>(index++)/static_cast<float>(points_.size());result.push_back({p.upper,packed(t,true)});result.push_back({p.lower,packed(t,false)});}
        return result;
    }
};
}
