#include "legacy_standard_requests.hpp"
#include "proxy_structs.gen.hpp"
namespace df64::legacy_particles {
namespace {
using namespace mw;
Vec3 vector(const std::optional<mw::Vec3>& v){if(!v)throw ProxyError("standard particle vector missing");return {v->x,v->y,v->z};}
Color color(const std::optional<ColorRGBA>& v){if(!v)throw ProxyError("standard particle color missing");return {v->r,v->g,v->b,v->a};}
std::string textureName(const std::optional<std::string>& value){
    if(!value || value->empty())throw ProxyError("standard particle texture missing");
    std::string name=*value;for(auto& c:name)if(c=='\\')c='/';
    if(name[0]=='/'||name.find(':')!=name.npos||name.find("..")!=name.npos||name.find('\0')!=name.npos)throw ProxyError("unsafe standard particle texture");
    return name;
}
StandardParams updated(StandardParams p,const px::P132_ces& q,uint32_t mask){
    const bool all=(mask&1)!=0;
    if(all||(mask&0x10))p.gravity=vector(q.cww);
    if(all||(mask&0x20))p.maxInAction=q.cwH;
    if(all||(mask&0x80))p.startVelocity=vector(q.cwx);
    if(all||(mask&0x100))p.emitColor=color(q.cwy);
    if(all||(mask&0x200))p.fadeColor=color(q.cwz);
    if(all||(mask&0x400))p.constantSize=q.ConstantSize;
    if(all||(mask&0x800))p.pointSize=q.cwA;
    if(all||(mask&0x1000))p.maxSize=q.cwB;
    if(all||(mask&0x2000))p.minSize=q.cwC;
    if(all||(mask&0x4000))p.scale[0]=q.cwD;
    if(all||(mask&0x8000))p.scale[1]=q.cwE;
    if(all||(mask&0x10000))p.scale[2]=q.cwF;
    if(all||(mask&0x20000))p.fadeTime=q.aAE;
    if(all||(mask&0x40000))p.emitPerFrame=q.cwG;
    if(all||(mask&0x80000))p.alphaOnlyBlend=q.cwI;
    if(all||(mask&0x100000))p.angle1=q.cwJ;
    if(all||(mask&0x200000))p.angle2=q.cwK;
    // 4/0x40 and Position are not read by 0131c600. Object movement is a
    // separate engine request; do not invent a position/enable handler here.
    validate(p);return p;
}
}
int32_t StandardRequests::request(const mw::Record& record){
    using namespace mw;
    if(record.id!=px::P132_ces::kId)return -1;
    const auto q=px::P132_ces::from(record);
    if((q.awP||q.jse)&&!host_.post)throw ProxyError("standard particle reply host missing before mutation");
    int32_t result=0;uint64_t assigned=~uint64_t(0),guid=q.aYz;
    try{
        const auto mask=static_cast<uint32_t>(q.dBv);const bool create=(mask&1)!=0;auto found=states_.find(guid);
        if(create){
            if(states_.size()>=1024)throw ProxyError("standard particle emitter budget exceeded");
            auto parameters=updated(StandardParams{},q,mask);const auto name=textureName(q.TextureName);
            if(!host_.texture||!host_.random||!host_.insertAtOrigin)throw ProxyError("standard particle create host incomplete");
            // 0134a610 creates an empty texture resource if resolution fails;
            // that fallback does not make the whole create request fail.
            const bool loaded=host_.texture(name);auto emitter=std::make_unique<StandardEmitter>(parameters,host_.random);
            if(q.V){if(!host_.allocate)throw ProxyError("standard particle GUID host missing");guid=host_.allocate(guid);}
            if(!guid||guid==~uint64_t(0)||states_.count(guid))throw ProxyError("invalid/duplicate standard particle GUID");
            if(!host_.insertAtOrigin(guid))throw ProxyError("standard particle engine insertion failed");
            states_.emplace(guid,State{std::move(emitter),name,loaded,true});assigned=guid;
        }else if(found==states_.end())result=-5;
        else if(mask&2){
            if(!host_.retire)throw ProxyError("standard particle retirement host missing");
            // 0134aaa0 removes the active simulation before 0126a640 retires the
            // engine object. A failed engine retirement must not keep emitting.
            found->second.emitter->clear();found->second.active=false;
            result=host_.retire(guid);if(result>=0)states_.erase(found);
        }else{
            auto candidate=updated(found->second.emitter->parameters(),q,mask);
            if(mask&8){
                const auto name=textureName(q.TextureName);if(!host_.texture)throw ProxyError("standard texture host missing");
                if(!host_.texture(name))result=-5; // Unlike create, texture reassignment failure is returned.
                else{found->second.texture=name;found->second.textureLoaded=true;}
            }
            // Original handler continues scalar/vector updates even when the
            // texture reassignment returned -5; do not silently roll those back.
            found->second.emitter->configure(std::move(candidate));
        }
    }catch(const std::exception&){result=-1;}
    if(q.awP||(q.jse&&result!=0)){px::P217_cx reply;reply.ada=q.ada;reply.ckF=assigned;reply.pt=q.GUID.value_or(0);reply.cW=result;host_.post(*reply.to());}
    return result;
}
void StandardRequests::step(double total,double delta){for(auto& pair:states_)if(pair.second.active)pair.second.emitter->step(total,delta);}
}
