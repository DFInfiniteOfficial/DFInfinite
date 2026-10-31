#pragma once
#include "scene_visibility.hpp"
#include <numeric>
namespace df64 {
// Conservative render broad phase. Output bits retain source order; unknown or
// deforming entries bypass the tree. Fine per-object culling remains authoritative.
class PropSpatialIndex {
public:
    struct Entry {std::array<float,6> box{};bool bounded=false;};
private:
    struct Node {std::array<float,6> box;size_t begin,end,left=0,right=0;};
    std::vector<Entry> entries_;std::vector<size_t> order_;std::vector<Node> nodes_;
    size_t build(size_t begin,size_t end){
        auto box=entries_[order_[begin]].box;
        for(size_t i=begin+1;i<end;++i)for(size_t a=0;a<3;++a){box[a]=std::min(box[a],entries_[order_[i]].box[a]);box[a+3]=std::max(box[a+3],entries_[order_[i]].box[a+3]);}
        const size_t node=nodes_.size();nodes_.push_back({box,begin,end});
        if(end-begin>16){size_t axis=0;for(size_t a=1;a<3;++a)if(box[a+3]-box[a]>box[axis+3]-box[axis])axis=a;
            const auto middle=begin+(end-begin)/2;
            std::nth_element(order_.begin()+begin,order_.begin()+middle,order_.begin()+end,[&](size_t a,size_t b){return double(entries_[a].box[axis])+entries_[a].box[axis+3]<double(entries_[b].box[axis])+entries_[b].box[axis+3];});
            const auto left=build(begin,middle),right=build(middle,end);nodes_[node].left=left;nodes_[node].right=right;
        }
        return node;
    }
    void visit(size_t node,const std::array<float,16>& view,std::vector<bool>& visible)const{
        static constexpr std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
        const auto& n=nodes_[node];if(!boxVisible(n.box,identity,view))return;
        if(n.right){visit(n.left,view,visible);visit(n.right,view,visible);}
        else for(size_t i=n.begin;i<n.end;++i)visible[order_[i]]=true;
    }
public:
    explicit PropSpatialIndex(std::vector<Entry> entries):entries_(std::move(entries)){
        for(size_t i=0;i<entries_.size();++i){auto& e=entries_[i];for(auto v:e.box)if(!std::isfinite(v))e.bounded=false;for(size_t a=0;a<3;++a)if(e.box[a]>e.box[a+3])e.bounded=false;if(e.bounded)order_.push_back(i);}
        if(!order_.empty())build(0,order_.size());
    }
    std::vector<bool> visible(const std::array<float,16>& view)const{
        std::vector<bool> result;result.reserve(entries_.size());for(const auto& e:entries_)result.push_back(!e.bounded);
        if(!nodes_.empty())visit(0,view,result);return result;
    }
    static Entry placed(const std::array<float,6>& box,const std::array<float,16>& world){
        for(auto value:box)if(!std::isfinite(value))return {};
        for(auto value:world)if(!std::isfinite(value))return {};
        for(size_t a=0;a<3;++a)if(box[a]>box[a+3])return {};
        if(world[3]!=0 || world[7]!=0 || world[11]!=0 || world[15]!=1)return {};
        Entry result;result.box={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};result.bounded=true;
        for(unsigned corner=0;corner<8;++corner){
            for(size_t a=0;a<3;++a){double value=world[12+a];for(size_t b=0;b<3;++b)value+=double(box[b+((corner&(1u<<b))?3:0)])*world[b*4+a];
                const float converted=static_cast<float>(value);if(!std::isfinite(converted))return {};
                result.box[a]=std::min(result.box[a],converted);result.box[a+3]=std::max(result.box[a+3],converted);
            }
        }
        // Extra broad-phase padding avoids loss at float/clip-plane boundaries.
        for(size_t a=0;a<3;++a){const float margin=1e-4f*std::max({1.f,std::abs(result.box[a]),std::abs(result.box[a+3])});result.box[a]-=margin;result.box[a+3]+=margin;}
        return result;
    }
};
}
