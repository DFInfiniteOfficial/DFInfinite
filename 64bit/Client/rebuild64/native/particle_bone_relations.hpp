#pragma once
// Original 0130a870 lifecycle and 013b3bf0 -> 012f4780 bone position/direction law.
// No graphics API dependency. Bone frames include the actor's original inches-to-metres transform.
#include "proxy_structs.gen.hpp"
#include <array>
#include <cmath>
#include <functional>
#include <map>
#include <optional>
#include <string>
namespace df64 {
class ParticleBoneRelations {
public:
    using V3=std::array<float,3>;using Matrix=std::array<float,16>;
    using Frame=std::function<std::optional<Matrix>(uint64_t,const std::string&)>;
    using IsEmitter=std::function<bool(uint64_t)>;
    using Allocate=std::function<uint64_t(uint64_t)>;
    using Publish=std::function<void(uint64_t,const V3&,const std::optional<V3>&)>;
private:
    struct Link {uint64_t parent=0,emitter=0;std::string bone;V3 offset{},direction{};bool modifyDirection=false;};
    std::map<uint64_t,Link> links_;
    static bool valid(const V3& v,bool bounded){for(float f:v)if(!std::isfinite(f)||(bounded&&(f<-32768||f>32768)))return false;return true;}
public:
    int32_t request(const mw::px::P505_lkx& q,const Frame& frame,const IsEmitter& emitter,const Allocate& allocate,uint64_t& assigned){
        assigned=q.RelationGUID;auto found=links_.find(q.RelationGUID);
        const auto direction=q.lmY.value_or(mw::Vec3{}),offset=q.lj.value_or(mw::Vec3{});
        const V3 d{direction.x,direction.y,direction.z},p{offset.x,offset.y,offset.z};
        if(q.lmX&1){
            const auto parent=q.amv.value_or(0),target=q.amw.value_or(0);
            if(!parent||!target||parent==target||!q.li||!frame||!emitter||!emitter(target)||!frame(parent,*q.li))return -1;
            if(!valid(d,false)||!valid(p,true))return -1;
            if(q.V){if(!allocate)return -1;assigned=allocate(q.RelationGUID);}
            if(!assigned||links_.count(assigned))return -1;
            links_.emplace(assigned,Link{parent,target,*q.li,p,d,q.ModifyDirection});return 0;
        }
        if(found==links_.end())return -1;
        if(q.lmX&2){links_.erase(found);return 0;}
        if(q.lmX&4){if(!valid(d,false)||!valid(p,true))return -1;found->second.offset=p;found->second.direction=d;}
        return 0;
    }
    void tick(const Frame& frame,const Publish& publish)const{
        for(const auto& entry:links_){const auto& link=entry.second;const auto resolved=frame(link.parent,link.bone);if(!resolved)continue;
            auto matrix=*resolved;bool validFrame=true;
            for(size_t row=0;row<3;++row){const size_t k=row*4;const float length=std::sqrt(matrix[k]*matrix[k]+matrix[k+1]*matrix[k+1]+matrix[k+2]*matrix[k+2]);
                if(!(length>1e-8f)||!std::isfinite(length)){validFrame=false;break;}for(size_t i=0;i<3;++i)matrix[k+i]/=length;}
            if(!validFrame)continue;
            const auto rotate=[&](const V3& v){return V3{v[0]*matrix[0]+v[1]*matrix[4]+v[2]*matrix[8],v[0]*matrix[1]+v[1]*matrix[5]+v[2]*matrix[9],v[0]*matrix[2]+v[1]*matrix[6]+v[2]*matrix[10]};};
            auto position=rotate(link.offset);for(size_t i=0;i<3;++i)position[i]+=matrix[12+i];
            if(!valid(position,true))continue;
            const auto direction=link.modifyDirection?std::optional<V3>(rotate(link.direction)):std::nullopt;
            publish(link.emitter,position,direction);
        }
    }
    void forget(uint64_t object){for(auto it=links_.begin();it!=links_.end();)if(it->second.parent==object||it->second.emitter==object)it=links_.erase(it);else ++it;}
    size_t size()const{return links_.size();}
};
}
