#include "legacy_tracer_requests.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::tracers {
namespace {
V3 vec(const std::optional<mw::Vec3>& v){if(!v)throw mw::ProxyError("tracer vector missing");return {v->x,v->y,v->z};}
std::array<float,4> colour(const std::optional<mw::ColorRGBA>& v){if(!v)throw mw::ProxyError("tracer colour missing");return {v->r,v->g,v->b,v->a};}
void endpoints(Model& model,const mw::px::P295_coi& q,const Anchor& anchor){
    if(q.TracerCreationType!=0&&!anchor.boundsPresent)throw mw::ProxyError("tracer anchor has no render bounds");
    const auto& b=anchor.bounds;V3 a{},z{};
    switch(q.TracerCreationType){
    case 0:a=vec(q.FirstPoint);z=vec(q.SecondPoint);break;
    case 1:a[0]=b[0];z[0]=b[3];break;
    case 2:a[1]=b[1];z[1]=b[4];break;
    case 3:a[2]=b[2];z[2]=b[5];break;
    case 4:case 5:case 6:{a=z=vec(q.Offset);const size_t axis=static_cast<size_t>(q.TracerCreationType-4);a[axis]+=b[axis];z[axis]+=b[axis+3];break;}
    default:throw mw::ProxyError("invalid tracer creation type");
    }
    for(size_t k=0;k<3;++k){model.first[k]=q.Scale*a[k];model.second[k]=q.Scale*z[k];}
}
void validate(const Model& m){
    for(const auto& values:{m.first,m.second})for(float v:values)if(!std::isfinite(v))throw mw::ProxyError("nonfinite tracer endpoint");
    for(const auto& values:{m.start,m.end})for(float v:values)if(!std::isfinite(v))throw mw::ProxyError("nonfinite tracer colour");
    for(float v:{m.upperStart,m.upperEnd,m.lowerStart,m.lowerEnd,m.minDistance,m.lifetime})if(!std::isfinite(v))throw mw::ProxyError("nonfinite tracer parameter");
}
}
int32_t System::request(const mw::Record& record,uint64_t& assigned){
    if(record.id!=mw::px::P295_coi::kId)return -1;
    const auto q=mw::px::P295_coi::from(record);const auto mask=static_cast<uint32_t>(q.dRw);assigned=q.RelationGUID;
    const bool create=(mask&1)!=0;auto found=entries_.find(assigned);std::optional<Anchor> anchor;
    if(create){if(!q.amv||!host_.anchor||(anchor=host_.anchor(*q.amv))==std::nullopt)return -5;}
    else{
        if(found==entries_.end())return -5;
        if(mask&2){entries_.erase(found);return 0;}
        if(host_.anchor)anchor=host_.anchor(found->second.anchor);
    }
    try{
        auto candidate=create?Entry{}:found->second;auto& m=candidate.model;
        if(create){if(entries_.size()>=1024)throw mw::ProxyError("tracer relation budget");candidate.anchor=*q.amv;m.initial(anchor->pose,anchor->retired);}
        if(create||(mask&4))m.enabled=q.Enabled;
        if(create||(mask&8))m.start=colour(q.TracerColorStart);
        if(create||(mask&0x10))m.end=colour(q.TracerColorEnd);
        if(create||(mask&0x20))m.fallOff=q.FallOff;
        if(create||(mask&0x80))m.resize(q.MaxNumberOfTracePoints);
        if(create||(mask&0x100))m.upperStart=q.UpperTransparencyStart;
        if(create||(mask&0x200))m.upperEnd=q.UpperTransparencyEnd;
        if(create||(mask&0x400))m.lowerStart=q.LowerTransparencyStart;
        if(create||(mask&0x800))m.lowerEnd=q.LowerTransparencyEnd;
        if(create||(mask&0x1000))m.relationType=q.dRx;
        if(create||(mask&0x2000))m.faceCamera=q.FaceCamera;
        if(create||(mask&0x4000))m.minDistance=q.MinDistanceBetweenTracePoints;
        if(create||(mask&0x8000))m.lifetime=q.MaxTracerPointLifeTime;
        if(create||(mask&0x40)){if(!anchor)return -1;endpoints(m,q,*anchor);}
        validate(m);
        if(create){if(q.V){if(!host_.allocate)throw mw::ProxyError("tracer GUID service missing");assigned=host_.allocate(assigned);}
            if(!assigned||assigned==~uint64_t(0)||entries_.count(assigned))return -1;candidate.order=++nextOrder_;entries_.emplace(assigned,std::move(candidate));}
        else found->second=std::move(candidate);
        return 0;
    }catch(const mw::ProxyError&){return -1;}
}
}
