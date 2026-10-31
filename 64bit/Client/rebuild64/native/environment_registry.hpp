#pragma once
// Native environment object system: SFEnvironmentRequestManager (middleware 013183f0), the object
// registry (scene+0x1c8 map / scene+0x1d4 creation-order vector), receipts 0xc1 (013182f0) and the
// per-frame render feed (013c5550, 013e5120, 013a54f0, 0136d1d0, 013cc190). Layouts are logical, not
// byte-identical. Evidence and deviations: rebuild64/ENVIRONMENT_DESIGN.md and ENVIRONMENT_IMPL.md.
#include "environment_types.hpp"
#include <algorithm>
#include <functional>
#include <limits>
#include <map>
#include <memory>
#include <string>
#include <type_traits>
#include <variant>
#include <vector>
namespace df64::render {
using EnvGuid=uint64_t;
constexpr EnvGuid kInvalidEnvGuid=~EnvGuid{0};
// Java spenefett/util/SFGUID: ((node<<28 | objectSpace)<<20) | id.
inline EnvGuid makeEnvGuid(uint32_t node,uint32_t space,uint32_t id){return ((EnvGuid(node&0xffffu)<<28|EnvGuid(space&0xfffffffu))<<20)|EnvGuid(id&0xfffffu);}

namespace env_request {
constexpr uint16_t atmosphere=0x4c,environmentMap=0x4d,haze=0x4f,hemisphere=0x50,planet=0x51,wind=0x52,linearFog=0x56,physics=0x57,renderObject=0x58,sky=0x234;
constexpr uint16_t receipt=0xc1;
}
// vtbl[1] type ids of the created objects.
enum class EnvObjectType : uint32_t { LinearFog=0x2c,Physics=0x2f,RenderObject=0x30,Atmosphere=0x37,Hemisphere=0x38,
                                      Wind=0x3b,Planet=0x3c,EnvironmentMap=0x3d,Haze=0x3e,SkyObject=0x46 };

// Common header (+0x08 requesting, +0x10 conditional receipt, +0x18 request GUID, +0x20 receipt,
// +0x30 AssignGUID, +0x38 / +0x28 for 0x234 EnvironmentGUID) and the type's mask field.
struct EnvRequestHeader {
    EnvGuid requesting=0,requestGuid=0,environmentGuid=0;
    bool assignGuid=false,receipt=false,conditionalReceipt=false;
    uint32_t mask=0;
};
struct LinearFogRequest { EnvGuid camera=0;EnvVec4 color{};float density=0,end=0,start=0;bool fogOn=false;int32_t method=0;bool rangeBased=false,useCamera=false,vertexFog=false; };
struct WindRequest { EnvVec3 direction{};float gustSpeed=0,speed=0,strength=0,turbidity=0; };
struct AtmosphereRequest { EnvVec4 atmosphericLight{},cloudColor{};float cloudCover=0,cloudThickness=0; };   // +0x40/+0x50 order [I]
struct HemisphereRequest { EnvVec3 rotation{};float scale=0;std::vector<std::string> textures;EnvVec3 translation{}; }; // rotation x=pitch y=yaw z=roll
struct PlanetRequest {
    bool active=false;float glareIntensity=0,intensity=0,logicalDistance=0;bool visible=false;
    EnvVec4 lightColor{},planetColor{};EnvVec3 distance{};
    EnvQuat groundLightRotation{0,0,0,1},localRotation{0,0,0,1},planetRotation{0,0,0,1};
    EnvVec3 scale{},selfLightDir{};std::string xmlName;
};
struct SkyObjectRequest { float logicalDistance=0;EnvVec3 position{};bool renderAfterPlanets=false;EnvQuat rotation{0,0,0,1};EnvVec3 scale{};EnvVec4 color{};std::string xmlName; };
struct EnvironmentMapRequest { std::string fileName; };
// Haze is only sent by the editor class bkm; the field names are request offsets because their order is [I].
struct HazeRequest { EnvVec4 color44{},color70{};float float80=0,float84=0,float88=0;std::string hazeMap; };
struct PhysicsRequest { float friction=0;EnvVec3 gravity{}; };
// Render object: create assembles a mesh and sets YawPitchRoll(+0x58,+0x54,+0x5c); rotation x=pitch y=yaw z=roll.
// Mask 8 (0125c760) is not recovered and is reported, not applied.
struct RenderObjectRequest { EnvVec3 rotation{};float value50=0;std::string xmlName; };
struct UnknownEnvRequest { uint16_t type=0; };
struct EnvRequest {
    EnvRequestHeader header;
    std::variant<UnknownEnvRequest,AtmosphereRequest,EnvironmentMapRequest,HazeRequest,HemisphereRequest,PlanetRequest,
                 WindRequest,LinearFogRequest,PhysicsRequest,RenderObjectRequest,SkyObjectRequest> body;
    uint16_t type()const{
        static constexpr uint16_t ids[]={0,env_request::atmosphere,env_request::environmentMap,env_request::haze,env_request::hemisphere,env_request::planet,
                                         env_request::wind,env_request::linearFog,env_request::physics,env_request::renderObject,env_request::sky};
        if(const auto* unknown=std::get_if<UnknownEnvRequest>(&body))return unknown->type;
        return ids[body.index()];
    }
};
// Response 0xc1 (Java aig: ada, ckF, pt, cW).
struct EnvReceipt { EnvGuid requesting=0,object=kInvalidEnvGuid,requestGuid=0;int32_t result=0;uint16_t type=env_request::receipt;bool unrecovered=false; };
struct EnvDispatchResult { std::vector<EnvReceipt> receipts;std::vector<std::string> log; };
// 013182f0: Receipt always answers; ConditionalReceipt answers only a non-zero result.
inline bool envReceiptRequired(const EnvRequestHeader& header,int32_t result){return header.receipt || (header.conditionalReceipt && result!=0);}

struct EnvObject {
    const EnvObjectType type;
    EnvGuid requesting=0,guid=0;
    bool dirty=true;
    explicit EnvObject(EnvObjectType t):type(t){}
    EnvObject(const EnvObject&)=delete;EnvObject& operator=(const EnvObject&)=delete;
    virtual ~EnvObject()=default;
};
struct LinearFogObject final:EnvObject {   // 0x60 B
    LinearFogObject():EnvObject(EnvObjectType::LinearFog){}
    bool rangeBased=false,vertexFog=false,fogOn=false;
    float start=0,end=0,density=0;
    uint32_t packed=0;EnvVec4 rgba{};int32_t method=0;
    uint32_t renderDirty=0;
    EnvVec4 shader{};   // +0x50 {start,end,density,end-start}
};
struct WindObject final:EnvObject {        // 0xe0 B
    WindObject():EnvObject(EnvObjectType::Wind){}
    EnvVec3 direction{},previousDirection{},rotation{};
    EnvVec4 params{0,0,0,.5f};   // +0x44 {Strength,Turbidity,GustSpeed,Speed}; constructor Speed 0.5 is overwritten on create
    std::array<float,16> matrix{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    float sway=0;
};
struct AtmosphereObject final:EnvObject {  // 0x68 B
    AtmosphereObject():EnvObject(EnvObjectType::Atmosphere){}
    float cloudCover=0,cloudThickness=0;EnvVec4 cloudColor{},atmosphericLight{};
};
struct HemisphereObject final:EnvObject {  // 0x90 B
    HemisphereObject():EnvObject(EnvObjectType::Hemisphere){}
    EnvVec3 translation{};EnvQuat rotation{0,0,0,1};float scale=0;
    std::vector<std::string> textures;bool filled=false;
    float cachedCover=-1;          // +0x84, constructor 0136d120 stores -1.0f
    float relativeCloudCover=0;    // +0x88
    int32_t layer0=-1,layer1=-1;   // +0x60 current texture index / stage 1 index
};
struct PlanetObject final:EnvObject {      // 0x378 B
    PlanetObject():EnvObject(EnvObjectType::Planet){}
    std::string xmlName;bool meshResolved=false;
    EnvVec4 lightColor{},planetColor{};
    EnvQuat groundLightRotation{0,0,0,1},planetRotation{0,0,0,1},localRotation{0,0,0,1};
    EnvVec3 distance{},selfLightDir{},scale{},lightDirection{};
    float logicalDistance=0,glare=0,intensity=0;bool visible=false,active=false;
};
struct EnvironmentMapObject final:EnvObject { EnvironmentMapObject():EnvObject(EnvObjectType::EnvironmentMap){} std::string texture; };
struct HazeObject final:EnvObject { HazeObject():EnvObject(EnvObjectType::Haze){} HazeRequest values; };
struct PhysicsObject final:EnvObject { PhysicsObject():EnvObject(EnvObjectType::Physics){} EnvVec3 gravity{};float friction=0; };
struct RenderObjectObject final:EnvObject { RenderObjectObject():EnvObject(EnvObjectType::RenderObject){} EnvQuat rotation{0,0,0,1};float value20=0;std::string xmlName; };
struct SkyObjectObject final:EnvObject {
    SkyObjectObject():EnvObject(EnvObjectType::SkyObject){}
    bool renderAfterPlanets=false;float logicalDistance=0;EnvVec4 color{};EnvVec3 scale{},position{};EnvQuat rotation{0,0,0,1};std::string xmlName;
};

// Registry: objects owned in creation order; the GUID map points at the latest object
// registered for a GUID (0126bbd0 uses map operator[], so a duplicate create replaces the map entry
// while the older object stays in the vector, as in the original).
class EnvironmentRegistry {
    std::vector<std::unique_ptr<EnvObject>> order_;
    std::map<EnvGuid,EnvObject*> byGuid_;
    size_t duplicates_=0;
public:
    EnvObject* find(EnvGuid guid)const{auto it=byGuid_.find(guid);return it==byGuid_.end()?nullptr:it->second;}
    template<class T> T* find(EnvGuid guid,EnvObjectType type)const{auto* object=find(guid);return object && object->type==type?static_cast<T*>(object):nullptr;}
    EnvObject& add(std::unique_ptr<EnvObject> object){
        auto& stored=*object;if(byGuid_.count(stored.guid))++duplicates_;
        order_.push_back(std::move(object));byGuid_[stored.guid]=&stored;return stored;
    }
    // 0126bcd0 / 0126bc40 followed by vtbl[0](1): -5 when the GUID is missing.
    int32_t erase(EnvGuid guid){
        auto it=byGuid_.find(guid);if(it==byGuid_.end())return -5;
        auto* object=it->second;byGuid_.erase(it);
        auto owned=std::find_if(order_.begin(),order_.end(),[&](const auto& p){return p.get()==object;});
        if(owned!=order_.end())order_.erase(owned);
        return 0;
    }
    const std::vector<std::unique_ptr<EnvObject>>& order()const{return order_;}
    size_t size()const{return order_.size();}
    size_t duplicateCreates()const{return duplicates_;}
    bool empty()const{return order_.empty();}
};

// GUIDGen (0120b1c0) vtbl[1] assign / vtbl[2] release. The real generator is not recovered; the local
// one keeps the hint's node/space and numbers ids from 0x80000 upwards. [I]
class EnvGuidGenerator {
public:
    virtual ~EnvGuidGenerator()=default;
    virtual EnvGuid assign(EnvGuid hint)=0;
    virtual void release(EnvGuid guid)=0;
};
class LocalEnvGuidGenerator final:public EnvGuidGenerator {
    uint32_t next_=0x80000;std::vector<EnvGuid> released_;
public:
    EnvGuid assign(EnvGuid hint)override{
        const auto node=static_cast<uint32_t>(hint>>48)&0xffffu,space=static_cast<uint32_t>(hint>>20)&0xfffffffu;
        if(next_>0xfffffu)throw std::runtime_error("environment GUID space exhausted");
        return makeEnvGuid(node,space,next_++);
    }
    void release(EnvGuid guid)override{released_.push_back(guid);}
    const std::vector<EnvGuid>& released()const{return released_;}
};
// Optional asset hooks for the handlers that assemble meshes (01282f40), load textures (0124f110,
// 0124ed80) or fill the hemisphere (0129c460). Unset hooks accept the request and count the asset as
// unresolved, so the request flow stays testable without a renderer.
struct EnvironmentResources {
    std::function<bool(const std::string&)> assembleMesh;
    std::function<bool(const std::string&)> loadTexture;
    std::function<bool(const std::vector<std::string>&)> fillHemisphere;
};
struct EnvironmentStats { size_t unknownRequests=0,rejectedRequests=0,unresolvedAssets=0,unrecoveredFields=0; };

namespace env_detail {
inline bool finite(float v){return std::isfinite(v);}
template<size_t N> bool finite(const std::array<float,N>& v){for(auto f:v)if(!std::isfinite(f))return false;return true;}
template<class... T> bool allFinite(const T&... v){return (finite(v) && ...);}
inline EnvQuat hamilton(const EnvQuat& a,const EnvQuat& b){
    return {a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],
            a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],
            a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],
            a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]};
}
// 0125e0b0: two D3DXQuaternionMultiply calls = q * (v,0) * conj(q) (Hamilton).
inline EnvVec3 rotate(const EnvQuat& q,const EnvVec3& v){
    const EnvQuat conj{-q[0],-q[1],-q[2],q[3]};
    const auto r=hamilton(q,hamilton({v[0],v[1],v[2],0},conj));
    return {r[0],r[1],r[2]};
}
// D3DXQuaternionRotationYawPitchRoll.
inline EnvQuat yawPitchRoll(float yaw,float pitch,float roll){
    const double sy=std::sin(yaw*.5),cy=std::cos(yaw*.5),sp=std::sin(pitch*.5),cp=std::cos(pitch*.5),sr=std::sin(roll*.5),cr=std::cos(roll*.5);
    return {static_cast<float>(sy*cp*sr+cy*sp*cr),static_cast<float>(sy*cp*cr-cy*sp*sr),static_cast<float>(cy*cp*sr-sy*sp*cr),static_cast<float>(cy*cp*cr+sy*sp*sr)};
}
inline EnvQuat normalized(const EnvQuat& q){
    const double l=std::sqrt(double(q[0])*q[0]+double(q[1])*q[1]+double(q[2])*q[2]+double(q[3])*q[3]);
    if(!(l>0))return q;
    return {static_cast<float>(q[0]/l),static_cast<float>(q[1]/l),static_cast<float>(q[2]/l),static_cast<float>(q[3]/l)};
}
inline EnvVec3 normalized(const EnvVec3& v){   // D3DXVec3Normalize: zero stays zero
    const double l=std::sqrt(double(v[0])*v[0]+double(v[1])*v[1]+double(v[2])*v[2]);
    if(!(l>0))return {0,0,0};
    return {static_cast<float>(v[0]/l),static_cast<float>(v[1]/l),static_cast<float>(v[2]/l)};
}
// 0125e430 (disassembly): rotation from normalize(from) to normalize(to); identity within 1e-6 of
// dot 1, a pi turn about 0125d9d0's perpendicular ((1,0,0) for the only reachable case from=-Z).
inline EnvQuat quaternionFromTo(const EnvVec3& fromVector,const EnvVec3& toVector){
    const auto a=normalized(fromVector),b=normalized(toVector);
    const float dot=static_cast<float>(double(a[0])*b[0]+double(b[1])*a[1]+double(a[2])*b[2]);
    const EnvVec3 cross{a[1]*b[2]-b[1]*a[2],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};
    constexpr float epsilon=9.999999974752427e-07f;
    if(std::fabs(dot-1.0f)<=epsilon)return {0,0,0,1};
    if(std::fabs(dot+1.0f)<=epsilon){const float half=3.1415927410125732f*.5f;return {std::sin(half),0,0,std::cos(half)};}
    const float s=std::sqrt((dot+1.0f)*2.0f),inverse=1.0f/s;
    return {cross[0]*inverse,inverse*cross[1],inverse*cross[2],s*.5f};
}
// 0125e300 (= Java jei.bPb): quaternion -> Euler vec3.
inline EnvVec3 quaternionToEuler(const EnvQuat& q){
    const double x=q[0],y=q[1],z=q[2],w=q[3];
    EnvVec3 out{};
    out[2]=static_cast<float>(std::atan2((z*w+y*x)*2.0,(w*w-x*x)+y*y-z*z));
    out[1]=static_cast<float>(std::atan2((z*x+y*w)*2.0,z*z+(w*w-x*x)-y*y));
    const float s=static_cast<float>((z*y-x*w)*-2.0);
    out[0]=s<-1.0f?-1.5707964f:s>1.0f?1.5707964f:static_cast<float>(std::asin(s));
    return out;
}
inline EnvVec4 fogShader(const LinearFogObject& f){return {f.start,f.end,f.density,f.end-f.start};}
}

struct EnvCameraRange { float nearPlane=0,farPlane=1; };   // camera +0x350 / +0x354

class EnvironmentRequestManager {
    EnvironmentRegistry registry_;
    std::map<EnvGuid,EnvCameraRange> cameras_;
    LocalEnvGuidGenerator localGuids_;
    EnvGuidGenerator* guids_=&localGuids_;
    EnvironmentResources resources_;
    EnvironmentStats stats_;
    EnvGuid lastObject_=kInvalidEnvGuid;    // mgr+0x28/+0x2c
    size_t dispatched_=0;

    bool resource(const std::function<bool(const std::string&)>& hook,const std::string& name){if(!hook){++stats_.unresolvedAssets;return true;}return hook(name);}
    EnvGuid objectGuid(const EnvRequestHeader& h,EnvGuid requestGuid){return h.assignGuid?guids_->assign(requestGuid):requestGuid;}
    template<class T> T& registerNew(std::unique_ptr<T> object){auto& stored=*object;registry_.add(std::move(object));return stored;}
    int32_t reject(std::vector<std::string>& log,const char* what){++stats_.rejectedRequests;log.emplace_back(what);return -1;}
    const EnvCameraRange* camera(EnvGuid guid)const{auto it=cameras_.find(guid);return it==cameras_.end()?nullptr:&it->second;}

    static void fogColor(LinearFogObject& f,const EnvVec4& c){f.rgba={c[0],c[1],c[2],0};f.packed=packFogColorRgb({c[0],c[1],c[2]});f.renderDirty|=4;f.dirty=true;}
    static void fogMethod(LinearFogObject& f,int32_t method){f.method=method==5?1:method;f.renderDirty|=0x10;f.dirty=true;}   // 013cc170

    int32_t fog(const EnvRequest& r,const LinearFogRequest& q,std::vector<std::string>& log){   // 01318690
        const auto& h=r.header;
        if(!env_detail::allFinite(q.color,q.density,q.end,q.start))return reject(log,"Non-finite Global Linear Fog request");
        if(h.mask&1){
            float nearPlane=0,span=1;bool mapped=false;
            if(q.useCamera){const auto* c=camera(q.camera);
                if(!c)return reject(log,"Could not find camera: ");   // the original leaks the new object and returns -1
                nearPlane=c->nearPlane;span=c->farPlane-c->nearPlane;mapped=true;}
            auto object=std::make_unique<LinearFogObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;
            fogColor(*object,q.color);
            object->density=q.density;object->renderDirty|=8;
            object->start=mapped?q.start*span+nearPlane:q.start;object->end=mapped?q.end*span+nearPlane:q.end;object->renderDirty|=3;
            object->rangeBased=q.rangeBased;object->renderDirty|=0x20;
            object->vertexFog=q.vertexFog;object->renderDirty|=0x40;
            fogMethod(*object,q.method);
            object->fogOn=q.fogOn;object->dirty=true;object->shader=env_detail::fogShader(*object);
            registerNew(std::move(object));return 0;
        }
        if(h.mask&2){const auto result=registry_.erase(h.environmentGuid);
            if(result<0){log.emplace_back("Could not find the fog object: ");return result;}
            guids_->release(h.environmentGuid);return result;}
        auto* f=registry_.find<LinearFogObject>(h.environmentGuid,EnvObjectType::LinearFog);
        if(!f){log.emplace_back("Could not retrieve Global Linear Fog Object: ");return -5;}
        if((h.mask&(8|0x10)) && q.useCamera && !camera(q.camera))   // deliberate deviation: the original dereferences null
            return reject(log,"Could not find camera: (update rejected)");
        if(h.mask&4)fogColor(*f,q.color);
        if(h.mask&0x40){f->density=q.density;f->renderDirty|=8;f->dirty=true;}
        if(h.mask&(8|0x10)){
            float nearPlane=0,span=1;const bool mapped=q.useCamera;
            if(mapped){const auto* c=camera(q.camera);nearPlane=c->nearPlane;span=c->farPlane-c->nearPlane;}
            if(h.mask&8){f->start=mapped?span*q.start+nearPlane:q.start;f->renderDirty|=1;f->dirty=true;}
            if(h.mask&0x10){f->end=mapped?span*q.end+nearPlane:q.end;f->renderDirty|=2;f->dirty=true;}
        }
        if(h.mask&0x200)fogMethod(*f,q.method);
        if(h.mask&0x20){f->fogOn=q.fogOn;f->dirty=true;}
        if(h.mask&0x80){f->rangeBased=q.rangeBased;f->renderDirty|=0x20;f->dirty=true;}
        if(h.mask&0x100){f->vertexFog=q.vertexFog;f->renderDirty|=0x40;f->dirty=true;}
        f->shader=env_detail::fogShader(*f);
        return 0;
    }
    // 013e51d0: direction, previous direction, WindRotation = euler(quat(normalize(dir) -> +Z)).
    static void setWindDirection(WindObject& w,const EnvVec3& d){
        const bool hadDirection=std::fabs(w.direction[0])>0 || std::fabs(w.direction[1])>0 || std::fabs(w.direction[2])>0;
        w.previousDirection=hadDirection?w.direction:d;w.direction=d;w.dirty=true;
        w.rotation=env_detail::quaternionToEuler(env_detail::quaternionFromTo(d,{0,0,1}));
    }
    int32_t wind(const EnvRequest& r,const WindRequest& q,std::vector<std::string>& log){   // 01319580
        const auto& h=r.header;
        if(!env_detail::allFinite(q.direction,q.gustSpeed,q.speed,q.strength,q.turbidity))return reject(log,"Non-finite wind request");
        if(h.mask&1){
            auto object=std::make_unique<WindObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;
            object->params={q.strength,q.turbidity,q.gustSpeed,q.speed};object->dirty=true;
            setWindDirection(*object,q.direction);
            registerNew(std::move(object));return 0;
        }
        auto* w=registry_.find<WindObject>(h.environmentGuid,EnvObjectType::Wind);
        if(!w){log.emplace_back("Could not get Wind: ");return -1;}
        if(h.mask&0x10){w->params[2]=q.gustSpeed;w->dirty=true;}
        if(h.mask&8)setWindDirection(*w,q.direction);
        if(h.mask&0x20){w->params[3]=q.speed;w->dirty=true;}
        if(h.mask&4){w->params[0]=q.strength;w->dirty=true;}
        if(h.mask&2){w->params[1]=q.turbidity;w->dirty=true;}
        return 0;
    }
    int32_t atmosphere(const EnvRequest& r,const AtmosphereRequest& q,std::vector<std::string>& log){   // 013190e0
        const auto& h=r.header;
        if(!env_detail::allFinite(q.atmosphericLight,q.cloudColor,q.cloudCover,q.cloudThickness))return reject(log,"Non-finite atmosphere request");
        if(h.mask&1){
            auto object=std::make_unique<AtmosphereObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=object->guid;lastObject_=object->guid;   // +0x08 copies the object GUID
            object->cloudColor=q.cloudColor;object->cloudCover=q.cloudCover;object->cloudThickness=q.cloudThickness;object->atmosphericLight=q.atmosphericLight;
            registerNew(std::move(object));return 0;
        }
        auto* found=registry_.find(h.environmentGuid);
        if(!found){log.emplace_back("Could not find EO GUID: ");return -1;}
        if(found->type!=EnvObjectType::Atmosphere){log.emplace_back("Not a GlobalAtmosphere object!");return -1;}
        auto& a=static_cast<AtmosphereObject&>(*found);
        if(h.mask&8){a.cloudColor=q.cloudColor;a.dirty=true;}
        if(h.mask&4){a.cloudCover=q.cloudCover;a.dirty=true;}
        if(h.mask&0x10){a.cloudThickness=q.cloudThickness;a.dirty=true;}
        if(h.mask&0x20){a.atmosphericLight=q.atmosphericLight;a.dirty=true;}
        return 0;
    }
    int32_t hemisphere(const EnvRequest& r,const HemisphereRequest& q,std::vector<std::string>& log){   // 013193a0
        const auto& h=r.header;
        if(!env_detail::allFinite(q.rotation,q.scale,q.translation))return reject(log,"Non-finite hemisphere request");
        if(h.mask&1){
            auto object=std::make_unique<HemisphereObject>();
            object->scale=q.scale;object->rotation=env_detail::yawPitchRoll(q.rotation[1],q.rotation[0],q.rotation[2]);object->translation=q.translation;
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;
            object->textures=q.textures;
            if(resources_.fillHemisphere){if(!resources_.fillHemisphere(q.textures)){log.emplace_back("Could not fill hemisphere!");return -1;}}
            else ++stats_.unresolvedAssets;
            object->filled=true;registerNew(std::move(object));return 0;
        }
        auto* s=registry_.find<HemisphereObject>(h.environmentGuid,EnvObjectType::Hemisphere);
        if(!s)return -1;
        if(h.mask&8)s->rotation=env_detail::yawPitchRoll(q.rotation[1],q.rotation[0],q.rotation[2]);   // 0136d1a0
        if(h.mask&0x10)s->scale=q.scale;
        if(h.mask&4)s->translation=q.translation;
        return 0;
    }
    int32_t planet(const EnvRequest& r,const PlanetRequest& q,std::vector<std::string>& log){   // 01319820
        const auto& h=r.header;
        if(!env_detail::allFinite(q.glareIntensity,q.intensity,q.logicalDistance,q.lightColor,q.planetColor,q.distance,q.groundLightRotation,q.localRotation,q.planetRotation,q.scale,q.selfLightDir))
            return reject(log,"Non-finite planet request");
        if(h.mask&1){
            auto object=std::make_unique<PlanetObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;
            object->active=q.active;object->intensity=q.intensity;object->lightColor=q.lightColor;object->distance=q.distance;
            object->localRotation=q.localRotation;object->planetRotation=q.planetRotation;object->visible=q.visible;object->logicalDistance=q.logicalDistance;
            object->selfLightDir=q.selfLightDir;object->planetColor=q.planetColor;object->groundLightRotation=q.groundLightRotation;object->scale=q.scale;
            object->glare=q.glareIntensity;object->xmlName=q.xmlName;
            if(!resource(resources_.assembleMesh,q.xmlName)){log.emplace_back("Could not assemble planet: "+q.xmlName);return -1;}
            object->meshResolved=static_cast<bool>(resources_.assembleMesh);
            registerNew(std::move(object));return 0;
        }
        auto* p=registry_.find<PlanetObject>(h.environmentGuid,EnvObjectType::Planet);
        if(!p){log.emplace_back("Could not find planet: ");return -1;}
        if(h.mask&2){registry_.erase(h.environmentGuid);guids_->release(h.environmentGuid);return 0;}   // the original then keeps reading the freed object
        if(h.mask&0x200)p->active=q.active;
        if(h.mask&4){p->distance=q.distance;p->dirty=true;}
        if(h.mask&0x80){p->intensity=q.intensity;p->dirty=true;}
        if(h.mask&0x40){p->lightColor=q.lightColor;p->dirty=true;}
        if(h.mask&0x20){p->localRotation=q.localRotation;p->dirty=true;}   // 012f0ba0 (mesh orientation not recovered)
        if(h.mask&8){p->logicalDistance=q.logicalDistance;p->dirty=true;}
        if(h.mask&0x10){p->planetRotation=q.planetRotation;p->dirty=true;}
        if(h.mask&0x100)p->visible=q.visible;
        if(h.mask&0x400){p->selfLightDir=q.selfLightDir;p->dirty=true;}
        return 0;
    }
    int32_t sky(const EnvRequest& r,const SkyObjectRequest& q,std::vector<std::string>& log){   // 0131a260
        const auto& h=r.header;
        if(!env_detail::allFinite(q.logicalDistance,q.position,q.rotation,q.scale,q.color))return reject(log,"Non-finite sky object request");
        if(h.mask&1){
            auto object=std::make_unique<SkyObjectObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;
            if(!resource(resources_.assembleMesh,q.xmlName)){log.emplace_back("Could not assemble sky object: "+q.xmlName);return -1;}
            object->xmlName=q.xmlName;object->logicalDistance=q.logicalDistance;object->position=q.position;object->rotation=q.rotation;
            object->scale=q.scale;object->color=q.color;object->renderAfterPlanets=q.renderAfterPlanets;
            registerNew(std::move(object));return 0;
        }
        auto* found=registry_.find(h.environmentGuid);
        if(!found){log.emplace_back("Could not find sky object: ");return -1;}
        if(found->type!=EnvObjectType::SkyObject)return -1;
        if(h.mask&2){registry_.erase(h.environmentGuid);return 0;}   // no GUID release in the original
        auto& s=static_cast<SkyObjectObject&>(*found);
        if(h.mask&4)s.logicalDistance=q.logicalDistance;
        if(h.mask&8)s.color=q.color;
        if(h.mask&0x10)s.scale=q.scale;
        if(h.mask&0x20)s.rotation=q.rotation;
        if(h.mask&0x40)s.position=q.position;
        if(h.mask&0x80)s.renderAfterPlanets=q.renderAfterPlanets;
        return 0;
    }
    int32_t environmentMap(const EnvRequest& r,const EnvironmentMapRequest& q,std::vector<std::string>& log){   // 01319da0
        const auto& h=r.header;
        if(h.mask&1){
            if(!resource(resources_.loadTexture,q.fileName)){log.emplace_back("Could not load environment map: "+q.fileName);return -1;}
            auto object=std::make_unique<EnvironmentMapObject>();
            object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;object->texture=q.fileName;
            registerNew(std::move(object));return 0;
        }
        if(h.mask&2){
            auto* e=registry_.find(h.environmentGuid);
            if(!e || !resource(resources_.loadTexture,q.fileName))return -1;
            if(e->type==EnvObjectType::EnvironmentMap){static_cast<EnvironmentMapObject&>(*e).texture=q.fileName;e->dirty=true;}
            return 0;
        }
        return 0;
    }
    int32_t haze(const EnvRequest& r,const HazeRequest& q,std::vector<std::string>& log){   // 0131a090
        const auto& h=r.header;
        if(!(h.mask&1))return 0;
        if(!env_detail::allFinite(q.color44,q.color70,q.float80,q.float84,q.float88))return reject(log,"Non-finite haze request");
        if(!resource(resources_.loadTexture,q.hazeMap)){log.emplace_back("Could not load haze map: "+q.hazeMap);return -1;}
        auto object=std::make_unique<HazeObject>();
        object->guid=objectGuid(h,h.environmentGuid);object->requesting=h.requesting;lastObject_=object->guid;object->values=q;
        registerNew(std::move(object));return 0;
    }
    int32_t physics(const EnvRequest& r,const PhysicsRequest& q,std::vector<std::string>& log){   // 01318ce0
        const auto& h=r.header;
        if(!env_detail::allFinite(q.friction,q.gravity))return reject(log,"Non-finite physics request");
        if(h.mask&1){
            auto object=std::make_unique<PhysicsObject>();
            object->guid=objectGuid(h,h.environmentGuid);lastObject_=object->guid;object->requesting=h.requesting;
            object->gravity=q.gravity;object->friction=q.friction;
            registerNew(std::move(object));return 0;
        }
        if(h.mask&2){const auto result=registry_.erase(h.environmentGuid);
            if(result<0){log.emplace_back("Could not find the fog object");return result;}
            guids_->release(h.environmentGuid);return result;}
        auto* p=registry_.find<PhysicsObject>(h.environmentGuid,EnvObjectType::Physics);
        if(!p){log.emplace_back("Could not retrieve Global Physics Environment Object!");return -5;}
        if(h.mask&4)p->gravity=q.gravity;
        if(h.mask&8)p->friction=q.friction;
        return 0;
    }
    int32_t renderObject(const EnvRequest& r,const RenderObjectRequest& q,std::vector<std::string>& log){   // 01318eb0
        const auto& h=r.header;
        if(!env_detail::allFinite(q.rotation,q.value50))return reject(log,"Non-finite render object request");
        if(h.mask&1){
            if(!resource(resources_.assembleMesh,q.xmlName)){log.emplace_back("Could not load the GlobalRenderObject!");return -5;}
            auto object=std::make_unique<RenderObjectObject>();
            object->rotation=env_detail::normalized(env_detail::yawPitchRoll(q.rotation[1],q.rotation[0],q.rotation[2]));
            object->guid=h.environmentGuid;object->requesting=h.requesting;object->value20=q.value50;object->xmlName=q.xmlName;   // no AssignGUID and no mgr+0x28 here
            registerNew(std::move(object));return 0;
        }
        auto* o=registry_.find<RenderObjectObject>(h.environmentGuid,EnvObjectType::RenderObject);
        if(!o){log.emplace_back("Could not find global render object!");return -5;}
        if(h.mask&2){registry_.erase(h.environmentGuid);return 0;}
        if(h.mask&4)o->rotation=env_detail::normalized(env_detail::yawPitchRoll(q.rotation[1],q.rotation[0],q.rotation[2]));   // 0125cb80
        if(h.mask&8){++stats_.unrecoveredFields;log.emplace_back("GlobalRenderObject mask 8 (0125c760) unrecovered; not applied");}
        if(h.mask&0x10)o->value20=q.value50;
        return 0;
    }
public:
    EnvironmentRequestManager()=default;
    EnvironmentRequestManager(const EnvironmentRequestManager&)=delete;EnvironmentRequestManager& operator=(const EnvironmentRequestManager&)=delete;
    void guidGenerator(EnvGuidGenerator* generator){guids_=generator?generator:&localGuids_;}
    void resources(EnvironmentResources hooks){resources_=std::move(hooks);}
    void camera(EnvGuid guid,float nearPlane,float farPlane){
        if(!std::isfinite(nearPlane)||!std::isfinite(farPlane))throw std::runtime_error("non-finite environment camera range");
        cameras_[guid]={nearPlane,farPlane};
    }
    void removeCamera(EnvGuid guid){cameras_.erase(guid);}
    EnvironmentRegistry& registry(){return registry_;}
    const EnvironmentRegistry& registry()const{return registry_;}
    const EnvironmentStats& stats()const{return stats_;}
    size_t dispatchedRequests()const{return dispatched_;}
    // 013183f0: for each request reset mgr+0x28, run the handler, then 013182f0. Unknown types are
    // logged and get no receipt.
    EnvDispatchResult dispatch(const std::vector<EnvRequest>& requests){
        EnvDispatchResult out;
        for(const auto& request:requests){
            lastObject_=kInvalidEnvGuid;++dispatched_;
            int32_t result=0;bool known=true;
            std::visit([&](const auto& body){
                using T=std::decay_t<decltype(body)>;(void)body;
                if constexpr(std::is_same_v<T,UnknownEnvRequest>){known=false;}
                else if constexpr(std::is_same_v<T,AtmosphereRequest>)result=atmosphere(request,body,out.log);
                else if constexpr(std::is_same_v<T,EnvironmentMapRequest>)result=environmentMap(request,body,out.log);
                else if constexpr(std::is_same_v<T,HazeRequest>)result=haze(request,body,out.log);
                else if constexpr(std::is_same_v<T,HemisphereRequest>)result=hemisphere(request,body,out.log);
                else if constexpr(std::is_same_v<T,PlanetRequest>)result=planet(request,body,out.log);
                else if constexpr(std::is_same_v<T,WindRequest>)result=wind(request,body,out.log);
                else if constexpr(std::is_same_v<T,LinearFogRequest>)result=fog(request,body,out.log);
                else if constexpr(std::is_same_v<T,PhysicsRequest>)result=physics(request,body,out.log);
                else if constexpr(std::is_same_v<T,RenderObjectRequest>)result=renderObject(request,body,out.log);
                else if constexpr(std::is_same_v<T,SkyObjectRequest>)result=sky(request,body,out.log);
            },request.body);
            if(!known){++stats_.unknownRequests;out.log.emplace_back("Unknown Environment Request: "+std::to_string(request.type()));continue;}
            if(envReceiptRequired(request.header,result))out.receipts.push_back({request.header.requesting,lastObject_,request.header.requestGuid,result});
        }
        return out;
    }
};

// SFLightRequestManager (012fe0c0). Only LightManagerSetup 0x5d (012fec30) is recovered: it writes
// the global palette. The other ids are dispatched with explicit "unrecovered" reports.
namespace light_request { constexpr uint16_t create=0x5a,modify=0x5c,managerSetup=0x5d,spherical=0x5e,splatter=0x169,volumetric=0x2ae; }
struct LightManagerSetupRequest {   // Color0..7 / LerpColorStart / End mapping [I] (alphabetical order inference)
    EnvVec4 color0{},color1{},color2{},color4{},color5{},color6{},color7{},lerpColorStart{},lerpColorEnd{};float lerpFrequency=0;
};
struct LightRequest { EnvRequestHeader header;uint16_t type=0;LightManagerSetupRequest setup; };
struct LightPalette {   // globals 016a9934.. / 019a45e0 / 0169bf88
    EnvVec4 color0{},color1{},color2{},color4{},color5{},color6{},color7{},lerpColorStart{},lerpColorEnd{};float lerpFrequency=0;bool written=false;
};
class LightRequestManager {
    LightPalette palette_;std::map<uint16_t,size_t> unrecovered_;size_t unknown_=0;
public:
    const LightPalette& palette()const{return palette_;}
    const std::map<uint16_t,size_t>& unrecovered()const{return unrecovered_;}
    size_t unknownRequests()const{return unknown_;}
    EnvDispatchResult dispatch(const std::vector<LightRequest>& requests){
        EnvDispatchResult out;
        for(const auto& r:requests){
            int32_t result=0;bool unrecovered=false;
            switch(r.type){
            case light_request::managerSetup:{
                const auto m=r.header.mask;const auto& s=r.setup;
                if(m&1)palette_.color0=s.color0;
                if(m&2)palette_.color1=s.color1;
                if(m&4)palette_.color2=s.color2;
                if(m&8)palette_.lerpColorStart=s.lerpColorStart;
                if(m&0x10)palette_.lerpColorEnd=s.lerpColorEnd;
                if(m&0x20)palette_.lerpFrequency=s.lerpFrequency;
                if(m&0x40)palette_.color4=s.color4;
                if(m&0x80)palette_.color5=s.color5;
                if(m&0x100)palette_.color6=s.color6;
                if(m&0x200)palette_.color7=s.color7;
                palette_.written=palette_.written || m!=0;
                break;}
            case light_request::create:case light_request::modify:case light_request::spherical:case light_request::splatter:case light_request::volumetric:
                ++unrecovered_[r.type];unrecovered=true;result=-1;
                out.log.emplace_back("Unrecovered light request "+std::to_string(r.type)+" (layout/render path not recovered; not applied)");
                break;
            default:
                ++unknown_;out.log.emplace_back("Unknown Light Request: "+std::to_string(r.type));continue;
            }
            if(envReceiptRequired(r.header,result)){EnvReceipt receipt{r.header.requesting,kInvalidEnvGuid,r.header.requestGuid,result};receipt.unrecovered=unrecovered;out.receipts.push_back(receipt);}
        }
        return out;
    }
};

// 0136d1d0 hemisphere layer selection from the atmosphere CloudCover (xmm2 = atmosphere+0x20,
// disassembly 013c57c7). 014fa100 = floor, 014f83f0 = ceil (x87 control words 0x173f / 0x1b3f).
// Returns false where the original would index out of range.
inline bool selectHemisphereLayers(size_t count,float cover,int32_t& layer0,int32_t& layer1,float& relative){
    if(!count || !std::isfinite(cover) || count>0x7fffffff)return false;
    const float n=static_cast<float>(count-1);
    float v=n*cover;if(n<n*cover)v=n;
    float a=std::floor(v),b=std::ceil(v);float rel;
    if(a==b){
        if(static_cast<int32_t>(a)==static_cast<int32_t>(count)-1 || static_cast<int32_t>(a)!=0){rel=envFloatBits(0x3f7ff972);a-=1.0f;}
        else {b+=1.0f;rel=envFloatBits(0x38d1b717);}
    }else{
        rel=v-a;if(double(rel)<0.0001)rel=envFloatBits(0x38d1b717);
        if(double(rel)>0.999)rel=envFloatBits(0x3f7fbe77);
    }
    if((static_cast<int32_t>(a)&1)==0){rel=1.0f-rel;std::swap(a,b);}   // local_4c (a) even: swap
    const long first=std::lround(b),second=std::lround(a);
    if(first<0 || second<0 || size_t(first)>=count || size_t(second)>=count)return false;
    layer0=static_cast<int32_t>(first);layer1=static_cast<int32_t>(second);relative=rel;return true;
}
// 013e5120 (disassembly): per-frame wind sway from frame TotalTime T and Speed/Strength.
inline void advanceWindSway(WindObject& w,double totalTime){
    const double product=totalTime*double(w.params[3]);        // fld qword T; fmul dword Speed
    const float x=static_cast<float>(product);                  // fst dword
    const double whole=std::floor(product);                     // floor(double)
    const float angle=static_cast<float>((double(x)-whole)*double(6.2831854820251465f));
    const float s=static_cast<float>(std::sin(double(angle))),c=static_cast<float>(std::cos(double(angle)));
    float roll=c*c;roll*=w.params[0];roll*=s;roll*=1.5707963705062866f;
    w.sway=roll;
    const float cr=static_cast<float>(std::cos(double(roll))),sr=static_cast<float>(std::sin(double(roll)));
    w.matrix={cr,sr,0,0,-sr,cr,0,0,0,0,1,0,0,0,0,1};            // D3DXMatrixRotationYawPitchRoll(0,0,roll)
}

// Per-frame collection and render feed. Original013a4f50 clears ctx+0x4a8/+0x508
// before013a54f0 fills slots in descending intensity order; inactive slots stay zero.
class EnvironmentRenderFeed {
    std::array<EnvVec3,8> lightDir_{};std::array<EnvVec4,4> lightColor_{};
    size_t unresolvedHemisphere_=0;
public:
    size_t unresolvedHemisphereSelections()const{return unresolvedHemisphere_;}
    EnvironmentLighting build(EnvironmentRegistry& registry,double totalTime,const EnvironmentLighting& baseline){
        EnvironmentLighting out=baseline;
        // 013a4f50 clears all planet slots before each collection, including inactive entries.
        lightDir_={};lightColor_={};
        LinearFogObject* fog=nullptr;AtmosphereObject* atmosphere=nullptr;HemisphereObject* hemisphere=nullptr;WindObject* wind=nullptr;EnvironmentMapObject* map=nullptr;
        std::multimap<float,PlanetObject*> planets;   // 013a5460 -> 0127d6f0: keyed by Intensity, equal keys after existing ones
        std::vector<SkyObjectObject*> before,after;
        uint32_t fogDirty=0;
        for(const auto& owned:registry.order()){
            auto* object=owned.get();
            switch(object->type){
            case EnvObjectType::LinearFog:{auto* f=static_cast<LinearFogObject*>(object);
                if(f->dirty){fogDirty|=f->renderDirty;f->renderDirty=0;f->dirty=false;}   // 013cc190 clears after applying
                fog=f;out.present|=env_present::fog;break;}
            case EnvObjectType::Atmosphere:atmosphere=static_cast<AtmosphereObject*>(object);object->dirty=false;out.present|=env_present::atmosphere;break;
            case EnvObjectType::Hemisphere:hemisphere=static_cast<HemisphereObject*>(object);out.present|=env_present::hemisphere;break;
            case EnvObjectType::Wind:wind=static_cast<WindObject*>(object);advanceWindSway(*wind,totalTime);wind->dirty=false;out.present|=env_present::wind;break;
            case EnvObjectType::Planet:{auto* p=static_cast<PlanetObject*>(object);p->dirty=false;planets.emplace(p->intensity,p);out.present|=env_present::planets;break;}
            case EnvObjectType::EnvironmentMap:map=static_cast<EnvironmentMapObject*>(object);out.present|=env_present::environmentMap;break;
            case EnvObjectType::SkyObject:{auto* s=static_cast<SkyObjectObject*>(object);auto& list=s->renderAfterPlanets?after:before;
                auto at=std::find_if(list.begin(),list.end(),[&](const SkyObjectObject* e){return e->logicalDistance<=s->logicalDistance && s->logicalDistance!=e->logicalDistance;});
                list.insert(at,s);out.present|=env_present::sky;break;}
            case EnvObjectType::Haze:out.present|=env_present::haze;break;
            case EnvObjectType::Physics:out.present|=env_present::physics;break;
            case EnvObjectType::RenderObject:out.present|=env_present::renderObject;break;
            }
        }
        if(hemisphere && atmosphere && hemisphere->filled && hemisphere->cachedCover!=atmosphere->cloudCover && !hemisphere->textures.empty()){
            hemisphere->cachedCover=atmosphere->cloudCover;
            if(!selectHemisphereLayers(hemisphere->textures.size(),atmosphere->cloudCover,hemisphere->layer0,hemisphere->layer1,hemisphere->relativeCloudCover))++unresolvedHemisphere_;
        }
        if(fog){
            out.fogParams=fog->shader;out.fogColor=fog->rgba;out.packedFogColor=fog->packed;
            auto& s=out.fogRender;s.enable=fog->fogOn;s.vertexFog=fog->vertexFog;s.rangeBased=fog->rangeBased;s.method=fog->method;
            s.mode=fog->method==1?3u:fog->method==2?1u:fog->method==3?2u:0u;s.start=fog->start;s.end=fog->end;s.density=fog->density;s.packedColor=fog->packed;s.dirty=fogDirty;
        }
        if(atmosphere){out.ambient=atmosphere->atmosphericLight;out.skyColor=atmosphere->cloudColor;out.cloudCover=atmosphere->cloudCover;out.cloudThickness=atmosphere->cloudThickness;}
        if(hemisphere){out.relativeCloudCover=hemisphere->relativeCloudCover;out.hemisphereLayer0=hemisphere->layer0;out.hemisphereLayer1=hemisphere->layer1;}
        if(wind){out.windParams=wind->params;out.windDirection=wind->direction;out.windRotation=wind->rotation;out.windMatrix=wind->matrix;out.windSway=wind->sway;}
        if(map)out.environmentMap=map->texture;
        out.skyBeforePlanets=static_cast<uint32_t>(before.size());out.skyAfterPlanets=static_cast<uint32_t>(after.size());
        if(!planets.empty()){   // 013a54f0
            float sum=0;size_t slot=0;
            // 013a54f0 uses decrement iterator 0136f000: strongest first, reverse creation order for ties.
            for(auto it=planets.rbegin();it!=planets.rend();++it){auto* p=it->second;
                if(p->active){
                    p->lightDirection=env_detail::rotate(p->planetRotation,{0,-1,0});
                    if(slot<lightDir_.size())lightDir_[slot]=p->lightDirection;
                    if(slot<lightColor_.size())lightColor_[slot]={p->lightColor[0],p->lightColor[1],p->lightColor[2],p->intensity};
                    sum+=p->intensity;
                }
                ++slot;
            }
            EnvVec4 averaged{0,0,0,0};
            const float reciprocal=sum!=0?1.0f/sum:0;   // divss in 013a566e; finite safeguard for empty/zero sum
            if(sum!=0)for(const auto& entry:planets){const auto* p=entry.second;   // a zero sum would divide by zero in the original
                if(!p->active)continue;
                const float weight=p->intensity*reciprocal;   // average walks forward (013a5680), unlike slot fill
                averaged[0]=weight*p->lightColor[0]+averaged[0];averaged[1]=p->lightColor[1]*weight+averaged[1];averaged[2]=p->lightColor[2]*weight+averaged[2];
            }
            averaged[3]=1.0f<sum?1.0f:sum;
            out.planetCount=static_cast<uint32_t>(planets.size());out.planetaryLightDir=lightDir_;out.planetaryLightColor=lightColor_;out.planetaryLightColorAveraged=averaged;
            out.planetaryColor=lightColor_[0];
        }
        return out;
    }
};
}
