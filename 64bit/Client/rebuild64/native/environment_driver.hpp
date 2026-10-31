#pragma once
// Native port of the original Java client environment driver, emitting the same native environment
// requests the JAR sends through JNI. Java sources (CFR, obfuscated): inf (SFEnvironment client manager),
// ejd.D (time of day), fvx (timeline), apy (property lerp), fio (record), izm/kbh/dpe/drw/gbc/kgy/ayd
// (environment objects), SFSpecialEffectGlobalSkyObjectAtom, aqk/lxz (celestial driver), jei (quaternion),
// ebn (SFEnvironmentManagerServer, area weather) and the messages ktc 1802, kod 1805, kcz 1804, hak 1801,
// les 1806 / jgh. Data comes from out/assets/environment_data.bin (tools/compile_environment_data.py).
// Message structs mirror the Java message fields; no wire serialization is defined here.
#include "environment_registry.hpp"
#include "binary_reader.hpp"
#include <optional>
#include <set>
#include <utility>
namespace df64::render {
// SFEnvironmentObjectTypes ordinals.
namespace env_type { enum : uint8_t { Invalid,MoonBlue,MoonRed,Sun,Wind,Atmosphere,Hemisphere,Fog,MoonGhost,Stardome,MeteorBelt,Rain,Snow,LightManager,AudioAmbience,AudioEnvironmental }; }
// SFEnvironment$AllowedEffects ordinals.
namespace env_effect { constexpr int32_t none=0,rain=1,snow=2,ash=3; }

// Java property value (SFColorRGBA, Float, SFVector3, Boolean, Integer). None models Java null.
struct EnvValue {
    enum class Kind : uint8_t { None,Color,Float,Vector,Bool,Integer };
    Kind kind=Kind::None;EnvVec4 v{0,0,0,0};bool b=false;int32_t i=0;
    static EnvValue color(const EnvVec4& c){EnvValue x;x.kind=Kind::Color;x.v=c;return x;}
    static EnvValue real(float f){EnvValue x;x.kind=Kind::Float;x.v[0]=f;return x;}
    static EnvValue vector(const EnvVec3& c){EnvValue x;x.kind=Kind::Vector;x.v={c[0],c[1],c[2],0};return x;}
    static EnvValue boolean(bool value){EnvValue x;x.kind=Kind::Bool;x.b=value;return x;}
    static EnvValue integer(int32_t value){EnvValue x;x.kind=Kind::Integer;x.i=value;return x;}
    EnvVec3 vec3()const{return {v[0],v[1],v[2]};}
    // Java equals: SFColorRGBA uses koz.E (5e-6), Float / SFVector3 compare bits.
    bool javaEquals(const EnvValue& o)const{
        if(kind!=o.kind)return false;
        auto bits=[](float f){uint32_t u;std::memcpy(&u,&f,4);return u;};
        switch(kind){
        case Kind::Color:for(size_t k=0;k<4;++k)if(!(v[k]<=o.v[k]+5.0e-6f && v[k]>=o.v[k]-5.0e-6f))return false;return true;
        case Kind::Float:return bits(v[0])==bits(o.v[0]);
        case Kind::Vector:return bits(v[0])==bits(o.v[0]) && bits(v[1])==bits(o.v[1]) && bits(v[2])==bits(o.v[2]);
        case Kind::Bool:return b==o.b;
        case Kind::Integer:return i==o.i;
        case Kind::None:return true;
        }
        return false;
    }
};
// fio: SFEnvironmentRecord.
struct EnvRecord {
    uint8_t objectType=0;int32_t property=0,startTime=0,interpolationTime=0;bool enabled=true;EnvValue value;
    int32_t key()const{return int32_t(objectType)<<16|property;}
};
// fio.compareTo: StartTime, then PropertyID, then type ordinal; equal triples are one TreeSet element.
struct EnvRecordOrder {
    static int32_t adjusted(int32_t t){return t>86400?t-86400:t;}
    bool operator()(const EnvRecord& a,const EnvRecord& b)const{
        const auto sa=adjusted(a.startTime),sb=adjusted(b.startTime);
        if(sa!=sb)return sa<sb;
        if(a.property!=b.property)return a.property<b.property;
        return a.objectType<b.objectType;
    }
};
using EnvRecordSet=std::set<EnvRecord,EnvRecordOrder>;
// apy: active property lerp.
struct EnvLerp {
    uint8_t objectType=0;int32_t property=0,startTime=0,endTime=0;bool enabled=true;
    EnvValue from,to,current;   // aOv start value, aOw target, aOx last value
    int32_t key()const{return int32_t(objectType)<<16|property;}
};
// java.util.HashMap<Integer,V> iteration order (bucket (h ^ h>>>16) & (cap-1), insertion order within a bucket;
// capacity 16 doubling past 0.75 load). Used where the Java code iterates HashMap values.
template<class V> class JavaIntHashMap {
    std::vector<std::pair<int32_t,V>> entries_;
public:
    void put(int32_t key,V value){for(auto& e:entries_)if(e.first==key){e.second=std::move(value);return;}entries_.emplace_back(key,std::move(value));}
    const V* find(int32_t key)const{for(const auto& e:entries_)if(e.first==key)return &e.second;return nullptr;}
    V* find(int32_t key){for(auto& e:entries_)if(e.first==key)return &e.second;return nullptr;}
    size_t size()const{return entries_.size();}
    std::vector<std::pair<int32_t,V>> ordered()const{
        size_t capacity=16;while(entries_.size()>capacity*3/4)capacity*=2;
        auto bucket=[&](int32_t key){const auto h=static_cast<uint32_t>(key);return (h^(h>>16))&static_cast<uint32_t>(capacity-1);};
        auto out=entries_;std::stable_sort(out.begin(),out.end(),[&](const auto& a,const auto& b){return bucket(a.first)<bucket(b.first);});
        return out;
    }
};

// jei: Java quaternion helpers, copied literally (float arithmetic, Math.cos/sin on float arguments).
namespace jei {
inline EnvQuat normalize(EnvQuat q){
    const float length=static_cast<float>(std::sqrt(static_cast<double>(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3])));
    if(0.0==double(length))return {0,0,0,1};
    const float inverse=1.0f/length;return {q[0]*inverse,q[1]*inverse,q[2]*inverse,q[3]*inverse};
}
// jei.v(x,y,z) (jei.java:126).
inline EnvQuat fromEuler(float x,float y,float z){
    const float f5=y,f6=x,f7=z;
    const float f8=static_cast<float>(std::cos(double(0.5f*f5))),f9=static_cast<float>(std::cos(double(0.5f*f6))),f10=static_cast<float>(std::cos(double(0.5f*f7)));
    const float f11=static_cast<float>(std::sin(double(0.5f*f5))),f12=static_cast<float>(std::sin(double(0.5f*f6))),f13=static_cast<float>(std::sin(double(0.5f*f7)));
    const float f14=f9*f10-f12*0.0f-0.0f-0.0f*f13;
    const float f15=f9*0.0f+f12*f10+0.0f*f13-0.0f;
    const float f16=f9*0.0f+0.0f*f10+0.0f-f12*f13;
    const float f17=f9*f13+0.0f*f10+f12*0.0f-0.0f;
    const float f18=f8*f14-0.0f*f15-f11*f16-0.0f*f17;
    const float f19=f8*f15+0.0f*f14+f11*f17-0.0f*f16;
    const float f20=f8*f16+f11*f14+0.0f*f15-0.0f*f17;
    const float f21=f8*f17+0.0f*f14+0.0f*f16-f11*f15;
    return normalize({f19,f20,f21,f18});
}
inline EnvQuat fromEuler(const EnvVec3& v){return fromEuler(v[0],v[1],v[2]);}
// jei.P(o): this = o * this (Hamilton).
inline EnvQuat premultiply(const EnvQuat& self,const EnvQuat& o){
    const float w=o[3]*self[3]-o[0]*self[0]-o[1]*self[1]-o[2]*self[2];
    const float x=o[3]*self[0]+o[0]*self[3]+o[1]*self[2]-o[2]*self[1];
    const float y=o[3]*self[1]+o[1]*self[3]+o[2]*self[0]-o[0]*self[2];
    const float z=o[3]*self[2]+o[2]*self[3]+o[0]*self[1]-o[1]*self[0];
    return {x,y,z,w};
}
// jei.bPb(): quaternion -> Euler.
inline EnvVec3 toEuler(const EnvQuat& q){
    const float w2=q[3]*q[3],x2=q[0]*q[0],y2=q[1]*q[1],z2=q[2]*q[2];
    EnvVec3 out{};
    out[2]=static_cast<float>(std::atan2(double(2.0f*(q[3]*q[2]+q[1]*q[0])),double(w2-x2+y2-z2)));
    out[1]=static_cast<float>(std::atan2(double(2.0f*(q[2]*q[0]+q[3]*q[1])),double(w2-x2-y2+z2)));
    const float s=-2.0f*(q[1]*q[2]-q[3]*q[0]);
    out[0]=s<-1.0f?-1.5707964f:s>1.0f?1.5707964f:static_cast<float>(std::asin(double(s)));
    return out;
}
inline EnvVec3 scaled(const EnvVec3& v,float f){return {v[0]*f,v[1]*f,v[2]*f};}   // SFVector3.multiply(float)
}

// ---------------------------------------------------------------- compiled data
struct EnvironmentAreaSetting { std::string name;int32_t randomEffect=0;std::vector<std::vector<EnvRecord>> variants; };
struct EnvironmentData {
    bool configFound=false,useEnvironmentSystem=true;double realSecondsInGametimeSeconds=8;   // hip.ier / hip.ikP
    std::string defaultConfig;bool defaultCharacterCreator=false;std::vector<EnvRecord> defaultRecords;   // hip.ikO via btu.a
    std::vector<EnvironmentAreaSetting> settings;std::map<int32_t,uint32_t> areas;                     // gyv.bmh area -> setting
};
inline EnvironmentData readEnvironmentData(const Bytes& bytes){
    BinaryReader r(bytes);
    if(r.u32()!=0x56454644 || r.u32()!=1)throw std::runtime_error("invalid environment data");
    auto text=[&]{const auto n=r.count(1);if(n>4096)throw std::runtime_error("environment data string limit");const auto b=r.take(n);return std::string(b.begin(),b.end());};
    auto records=[&]{
        const auto n=r.count(32);std::vector<EnvRecord> out;out.reserve(n);
        for(uint32_t k=0;k<n;++k){
            EnvRecord record;record.objectType=r.u8();const auto kind=r.u8();record.enabled=r.u8()!=0;r.u8();
            record.property=static_cast<int32_t>(r.u32());record.startTime=static_cast<int32_t>(r.u32());record.interpolationTime=static_cast<int32_t>(r.u32());
            EnvVec4 v{};for(auto& f:v)f=r.f32();
            switch(kind){
            case 1:record.value=EnvValue::color(v);break;
            case 2:record.value=EnvValue::real(v[0]);break;
            case 3:record.value=EnvValue::vector({v[0],v[1],v[2]});break;
            case 4:record.value=EnvValue::boolean(v[0]!=0);break;
            default:throw std::runtime_error("invalid environment record kind");
            }
            if(record.objectType>env_type::AudioEnvironmental || record.startTime<0 || record.startTime>86400 || record.interpolationTime<0)throw std::runtime_error("invalid environment record");
            out.push_back(record);
        }
        return out;
    };
    EnvironmentData data;
    data.useEnvironmentSystem=r.u8()!=0;data.realSecondsInGametimeSeconds=r.f64();data.configFound=r.u8()!=0;data.defaultConfig=text();
    data.defaultCharacterCreator=r.u8()!=0;data.defaultRecords=records();
    const auto settings=r.count(8);
    for(uint32_t s=0;s<settings;++s){EnvironmentAreaSetting setting;setting.name=text();setting.randomEffect=static_cast<int32_t>(r.u32());
        const auto variants=r.count(4);for(uint32_t v=0;v<variants;++v)setting.variants.push_back(records());data.settings.push_back(std::move(setting));}
    const auto areas=r.count(8);
    for(uint32_t a=0;a<areas;++a){const auto id=static_cast<int32_t>(r.u32());const auto index=r.u32();if(index>=data.settings.size())throw std::runtime_error("invalid environment area setting");data.areas[id]=index;}
    r.end();
    return data;
}

// ---------------------------------------------------------------- messages (Java field mirrors)
struct ClientEnvironmentUpdate { int32_t areaId=0;double periodStart=0,periodEnd=0;int32_t allowedEffects=0;std::vector<EnvRecord> records; };   // ktc 1802
struct EnvironmentConfigLoad { std::vector<EnvRecord> records;int32_t allowedEffects=0;bool characterCreator=false;float fadeSeconds=2.0f; };      // kod 1805 (kFk fvx, kFl)
struct EnvironmentEnable { bool enabled=true;bool celestial=true; };                                                                              // kcz 1804 (ioR, kkj)
struct WeatherConfig { int32_t activeWeatherIndex=0;std::vector<EnvRecord> customRecords;float fogMultiplier=0.0f; };                            // jgh
struct WeatherSet { std::vector<int32_t> areaIds;std::vector<WeatherConfig> configs; };                                                          // les 1806
struct AreaMembership { int32_t mode=0,areaId=0,clientNodeId=0;EnvGuid client=0; };                                                               // hak 1801 (0 add, 1 remove, 2/3 move)

// ---------------------------------------------------------------- Java environment objects (dt)
class EnvRequestSink {
public:
    virtual ~EnvRequestSink()=default;
    virtual void send(EnvRequest request)=0;    // MessageDelegator.a(request)
    virtual EnvGuid newGuid()=0;                // MessageDelegator.DT()
    virtual bool cameraReady()const=0;          // bvd.cyr != null && hip.idj
    virtual EnvGuid cameraGuid()const=0;        // bvd.cyr
    virtual uint32_t nodeId()const=0;
};
inline EnvRequestHeader envHeader(EnvGuid self,uint32_t mask,bool receipt){EnvRequestHeader h;h.requesting=self;h.environmentGuid=self;h.mask=mask;h.receipt=receipt;return h;}
template<class T> EnvRequest envRequest(EnvRequestHeader header,T body){EnvRequest r;r.header=header;r.body=std::move(body);return r;}

class JavaEnvObject {
    uint8_t type_;
public:
    EnvGuid guid=0;uint32_t dirty=0;   // ge
    explicit JavaEnvObject(uint8_t type):type_(type){}
    JavaEnvObject(const JavaEnvObject&)=delete;JavaEnvObject& operator=(const JavaEnvObject&)=delete;
    virtual ~JavaEnvObject()=default;
    uint8_t environmentType()const{return type_;}
    virtual std::optional<EnvValue> property(int32_t)const{return std::nullopt;}   // dt.C
    virtual bool setProperty(int32_t,const EnvValue&){return false;}                // dt.a
    virtual void initialize(EnvRequestSink&){}
    virtual void tick(EnvRequestSink&,double){}
};
inline float javaClamp(float f,float lo,float hi){return f<lo?lo:f>hi?hi:f;}   // izc.r

class JavaFog final:public JavaEnvObject {   // izm, ObjectType 33, GUID 210
public:
    EnvVec4 color{.454f,.415f,.678f,1.0f};float start=.03f,end=.98f,density=1.0f;bool rangeBased=true,vertexFog=true,fogOn=false;int32_t method=1;bool created=false;
    JavaFog():JavaEnvObject(env_type::Fog){}
    void clamp(){   // bML
        start=javaClamp(start,0,1);end=javaClamp(end,0,1);
        if(start<end)return;
        const float d=start-end;start-=d;start-=0.05f;end+=0.05f;
        start=javaClamp(start,0.01f,1);end=javaClamp(end,0.01f,1);
    }
    void setColor(const EnvVec4& c){color=c;dirty|=2;}
    void setStart(float f){start=f;dirty|=4;clamp();}
    void setEnd(float f){end=f;dirty|=8;clamp();}
    void setDensity(float f){density=f;dirty|=0x10;}
    void setRangeBased(bool v){rangeBased=v;dirty|=0x20;}
    void setVertexFog(bool v){vertexFog=v;dirty|=0x40;}
    void setMethod(int32_t m){method=m;dirty|=0x80;}
    void setFogOn(bool v){fogOn=v;dirty|=0x100;}
    std::optional<EnvValue> property(int32_t id)const override{
        switch(id){case 1:return EnvValue::color(color);case 2:return EnvValue::real(start);case 3:return EnvValue::real(end);case 4:return EnvValue::real(density);
        case 5:return EnvValue::boolean(rangeBased);case 6:return EnvValue::boolean(vertexFog);case 7:return EnvValue::integer(method);case 8:return EnvValue::boolean(fogOn);}
        return std::nullopt;
    }
    bool setProperty(int32_t id,const EnvValue& v)override{
        switch(id){case 1:setColor(v.v);return true;case 2:setStart(v.v[0]);return true;case 3:setEnd(v.v[0]);return true;case 4:setDensity(v.v[0]);return true;
        case 5:setRangeBased(v.b);return true;case 6:setVertexFog(v.b);return true;case 7:setMethod(v.i);return true;case 8:setFogOn(v.b);return true;}
        return false;
    }
    void sendCreate(EnvRequestSink& out){   // bMJ
        if(created)return;
        LinearFogRequest q;q.color=color;q.start=start;q.end=end;q.density=density;q.rangeBased=rangeBased;q.vertexFog=vertexFog;q.method=method;q.fogOn=fogOn;
        if(rangeBased){q.camera=out.cameraGuid();q.useCamera=true;}
        dirty=0;out.send(envRequest(envHeader(guid,1,true),q));created=true;
    }
    void sendUpdate(EnvRequestSink& out){   // bMK
        if(!created){dirty=0;return;}
        LinearFogRequest q;uint32_t mask=0;
        if(dirty&2){mask|=4;q.color=color;}
        if(dirty&4){mask|=8;q.start=start;}
        if(dirty&8){mask|=0x10;q.end=end;}
        if(dirty&0x10){mask|=0x40;q.density=density;}
        if(dirty&0x20){mask|=0x80;q.rangeBased=rangeBased;}
        if(dirty&0x40){mask|=0x100;q.vertexFog=vertexFog;}
        if(dirty&0x80){mask|=0x200;q.method=method;}
        if(dirty&0x100){mask|=0x20;q.fogOn=fogOn;}
        if(rangeBased){q.camera=out.cameraGuid();q.useCamera=true;}
        out.send(envRequest(envHeader(guid,mask,false),q));dirty=0;
    }
    void initialize(EnvRequestSink& out)override{if(out.cameraReady())sendCreate(out);}
    void tick(EnvRequestSink& out,double)override{if(!created){if(out.cameraReady())sendCreate(out);return;}if(dirty)sendUpdate(out);}
};
class JavaAtmosphere final:public JavaEnvObject {   // kbh, ObjectType 50, GUID 209
public:
    float cloudCover=.62f,cloudThickness=.9f;EnvVec4 cloudColor{.52156866f,.64705884f,.9372549f,1.0f},atmosphericLight{.1f,.1f,.1f,1.0f};   // 3-arg SFColorRGBA => alpha 1
    JavaAtmosphere():JavaEnvObject(env_type::Atmosphere){}
    std::optional<EnvValue> property(int32_t id)const override{
        switch(id){case 1:return EnvValue::real(cloudCover);case 2:return EnvValue::real(cloudThickness);case 3:return EnvValue::color(cloudColor);case 4:return EnvValue::color(atmosphericLight);}
        return std::nullopt;
    }
    bool setProperty(int32_t id,const EnvValue& v)override{
        switch(id){case 1:cloudCover=v.v[0];dirty|=2;return true;case 2:cloudThickness=v.v[0];dirty|=4;return true;
        case 3:cloudColor=v.v;dirty|=8;return true;case 4:atmosphericLight=v.v;dirty|=0x10;return true;}
        return false;
    }
    void send(EnvRequestSink& out,bool create){   // nv
        AtmosphereRequest q;q.cloudColor=cloudColor;q.cloudThickness=cloudThickness;q.cloudCover=cloudCover;q.atmosphericLight=atmosphericLight;
        uint32_t mask=create?1u:0u;
        if(!create){if(dirty&2)mask|=4;if(dirty&4)mask|=0x10;if(dirty&8)mask|=8;if(dirty&0x10)mask|=0x20;}
        out.send(envRequest(envHeader(guid,mask,create),q));dirty=0;
    }
    void initialize(EnvRequestSink& out)override{send(out,true);}
    void tick(EnvRequestSink& out,double)override{if(dirty)send(out,false);}
};
class JavaWind final:public JavaEnvObject {   // dpe, ObjectType 59, GUID 207 (no timeline properties)
public:
    float turbidity=.33f,strength=.26f,gustSpeed=.2f,speed=.15f;EnvVec3 direction{.2f,0,-.2f};
    JavaWind():JavaEnvObject(env_type::Wind){}
    void send(EnvRequestSink& out,bool create){   // fv
        WindRequest q;uint32_t mask=0;
        if(create){mask=1;q.turbidity=turbidity;q.strength=strength;q.gustSpeed=gustSpeed;q.speed=speed;q.direction=direction;}
        else{
            if(dirty&2){mask|=2;q.turbidity=turbidity;}
            if(dirty&4){mask|=4;q.strength=strength;}
            if(dirty&8){mask|=0x10;q.gustSpeed=gustSpeed;}
            if(dirty&0x10){mask|=0x20;q.speed=speed;}
            if(dirty&0x20){mask|=8;q.direction=direction;}
        }
        out.send(envRequest(envHeader(guid,mask,create),q));dirty=0;
    }
    void initialize(EnvRequestSink& out)override{send(out,true);}
    void tick(EnvRequestSink& out,double)override{if(dirty)send(out,false);}
};
class JavaHemisphere final:public JavaEnvObject {   // drw, ObjectType 51, GUID 208 (no timeline properties)
public:
    EnvVec3 translation{0,1000.0f,0},rotation{0,0,0};float scale=1.0f;
    std::vector<std::string> textures{"clouds_gray_01.bmp","clouds_gray_02.bmp","clouds_gray_03.bmp","clouds_gray_04.bmp","clouds_gray_05.dds","clouds_gray_06.dds","clouds_gray_07.dds","clouds_gray_08.dds"};
    JavaHemisphere():JavaEnvObject(env_type::Hemisphere){}
    void send(EnvRequestSink& out,bool create){   // fC
        HemisphereRequest q;uint32_t mask=0;
        if(create){mask=1;q.translation=translation;q.rotation=rotation;q.scale=scale;q.textures=textures;}
        else{
            if(dirty&2){mask|=4;q.translation=translation;}
            if(dirty&4){mask|=8;q.rotation=rotation;}
            if(dirty&8){mask|=0x10;q.scale=scale;}
            if(dirty&0x10)q.textures=textures;
        }
        out.send(envRequest(envHeader(guid,mask,create),q));dirty=0;
    }
    void initialize(EnvRequestSink& out)override{send(out,true);}
    void tick(EnvRequestSink& out,double)override{if(dirty)send(out,false);}
};
class JavaPlanet final:public JavaEnvObject {   // gbc, ObjectType 58
public:
    std::string xmlName;EnvVec3 distance{},selfLightDir{},scale{1,1,1},rotationRate{},localRotationRate{};
    EnvQuat rotation{0,0,0,1},localRotation{0,0,0,1},groundRotation{0,0,0,1};
    EnvVec4 lightColor{},planetColor{1,1,1,1};float intensity=0,logicalDistance=0,glare=0,planetAlpha=1.0f;bool visible=false,active=false;
    explicit JavaPlanet(uint8_t type):JavaEnvObject(type){}
    void setDistance(const EnvVec3& v){distance=v;dirty|=4;}                         // F
    void setLogicalDistance(float f){logicalDistance=f;dirty|=8;}                    // bz
    void setRotation(const EnvQuat& q){rotation=q;dirty|=0x10;}                      // i(jei) / G(vec)
    void setLocalRotation(const EnvQuat& q){localRotation=q;dirty|=0x20;}            // j(jei) / H(vec)
    void setLightColor(const EnvVec4& c){lightColor=c;dirty|=0x40;}                  // g
    void setIntensity(float f){if(intensity==f)return;intensity=f;dirty|=0x80;}       // bA
    void setVisible(bool v){if(visible==v)return;visible=v;dirty|=0x100;}
    void setActive(bool v){if(active==v)return;dirty|=0x200;active=v;}             // jY
    void setSelfLightDir(const EnvVec3& v){selfLightDir=v;dirty|=0x400;}             // I
    void setXmlName(const std::string& n){xmlName=n;dirty|=0x800;}
    void setPlanetColor(const EnvVec4& c){dirty|=0x1000;planetColor={c[0],c[1],c[2],planetAlpha};}   // i(SFColorRGBA)
    void setGlare(float f){dirty|=0x2000;glare=f;}                                   // bD
    void setGroundRotation(const EnvQuat& q){dirty|=0x4000;groundRotation=q;}        // k
    void setScale(const EnvVec3& v){dirty|=0x8000;scale=v;}
    void setLocalRotationRate(const EnvVec3& v){dirty|=0x8000;localRotationRate=v;}  // K (also sets 0x8000 in the JAR)
    std::optional<EnvValue> property(int32_t id)const override{
        switch(id){case 2:return EnvValue::vector(distance);case 3:return EnvValue::real(logicalDistance);case 4:return EnvValue::vector(jei::toEuler(rotation));
        case 5:return EnvValue::vector(jei::toEuler(localRotation));case 6:return EnvValue::color(lightColor);case 7:return EnvValue::real(intensity);case 16:return EnvValue::real(planetAlpha);}
        return std::nullopt;
    }
    bool setProperty(int32_t id,const EnvValue& v)override{
        switch(id){case 2:setDistance(v.vec3());return true;case 3:setLogicalDistance(v.v[0]);return true;case 4:setRotation(jei::fromEuler(v.vec3()));return true;
        case 5:setLocalRotation(jei::fromEuler(v.vec3()));return true;case 6:setLightColor(v.v);return true;case 7:setIntensity(v.v[0]);return true;
        case 16:planetAlpha=v.v[0];setPlanetColor(planetColor);return true;}
        return false;
    }
    void send(EnvRequestSink& out,bool create){   // jX
        PlanetRequest q;uint32_t mask=0;
        if(create){
            mask=1;q.distance=distance;q.logicalDistance=logicalDistance;q.planetRotation=rotation;q.localRotation=localRotation;q.lightColor=lightColor;q.intensity=intensity;
            q.visible=visible;q.active=active;q.groundLightRotation=groundRotation;q.selfLightDir=selfLightDir;q.planetColor=planetColor;q.scale=scale;q.xmlName=xmlName;   // glare is not copied on create
        }else{
            if(dirty&4){mask|=4;q.distance=distance;}
            if(dirty&8){mask|=8;q.logicalDistance=logicalDistance;}
            if(dirty&0x10){mask|=0x10;q.planetRotation=rotation;}
            if(dirty&0x20){mask|=0x20;q.localRotation=localRotation;}
            if(dirty&0x40){mask|=0x40;q.lightColor=lightColor;}
            if(dirty&0x80){mask|=0x80;q.intensity=intensity;}
            if(dirty&0x100){mask|=0x100;q.visible=visible;}
            if(dirty&0x200){mask|=0x200;q.active=active;}
            if(dirty&0x400){mask|=0x400;q.selfLightDir=selfLightDir;}
            if(dirty&0x800)q.xmlName=xmlName;
            if(dirty&0x2000){mask|=0x1000;q.glareIntensity=glare;}
            if(dirty&0x1000){mask|=0x800;q.planetColor=planetColor;}
            if(dirty&0x4000){mask|=0x2000;q.groundLightRotation=groundRotation;}
            if(dirty&0x8000){mask|=0x4000;q.scale=scale;}
        }
        out.send(envRequest(envHeader(guid,mask,create),q));dirty=0;
    }
    void initialize(EnvRequestSink& out)override{groundRotation={0,0,0,1};scale={1,1,1};setGlare(0);send(out,true);}
    void tick(EnvRequestSink& out,double)override{if(dirty){send(out,false);dirty=0;}}
};
class JavaParticleWeather final:public JavaEnvObject {   // iua rain (87) / ead snow (88): values only, particle requests not recovered
public:
    bool enabled=false;float amount=0;
    explicit JavaParticleWeather(uint8_t type):JavaEnvObject(type){}
    std::optional<EnvValue> property(int32_t id)const override{if(id==1)return EnvValue::boolean(enabled);if(id==2)return EnvValue::real(amount);return std::nullopt;}
    bool setProperty(int32_t id,const EnvValue& v)override{if(id==1){enabled=v.b;return true;}if(id==2){amount=v.v[0];return true;}return false;}
};
class JavaSkyAtom {   // SFSpecialEffectGlobalSkyObjectAtom (fci request reused for every send)
public:
    SkyObjectRequest request;EnvGuid guid=0;uint32_t changeFlags=0;
    void setLogicalDistance(float f){request.logicalDistance=f;changeFlags|=4;}
    void setColor(const EnvVec4& c){request.color=c;changeFlags|=8;}
    void setScale(const EnvVec3& s){request.scale=s;changeFlags|=0x10;}
    void setRotation(const EnvQuat& q){request.rotation=q;changeFlags|=0x20;}
    void setPosition(const EnvVec3& p){request.position=p;changeFlags|=0x40;}
    void setRenderAfterPlanets(bool v){request.renderAfterPlanets=v;changeFlags|=0x80;}
    void create(EnvRequestSink& out){out.send(envRequest(envHeader(guid,1,false),request));}
    void tick(EnvRequestSink& out){if(!changeFlags)return;out.send(envRequest(envHeader(guid,changeFlags,false),request));changeFlags=0;}
    void remove(EnvRequestSink& out){out.send(envRequest(envHeader(guid,2,false),request));changeFlags=0;}
};
class JavaStardome final:public JavaEnvObject {   // ayd, ObjectType 90, GUID 213
public:
    bool shown=false;float alpha=1.0f;std::unique_ptr<JavaSkyAtom> atom;
    JavaStardome():JavaEnvObject(env_type::Stardome){}
    void show(bool v){dirty|=2;shown=v;}   // bT
    void refresh(EnvRequestSink& out){     // ci
        if(!dirty)return;
        if(dirty&2){
            if(shown){
                if(atom)return;
                atom=std::make_unique<JavaSkyAtom>();
                atom->setLogicalDistance(150.0f);atom->setPosition({0,0,0});atom->setRotation({0,0,0,1});atom->setScale({1,1,1});atom->setColor({1,1,1,1});
                atom->request.xmlName="planets/stardome2.xml";atom->setRenderAfterPlanets(false);atom->guid=out.newGuid();atom->create(out);
            }else{
                if(!atom)return;
                atom->remove(out);atom.reset();
            }
        }
        dirty=0;
    }
    std::optional<EnvValue> property(int32_t id)const override{if(id==1)return EnvValue::boolean(shown);return std::nullopt;}
    bool setProperty(int32_t id,const EnvValue& v)override{if(id==1){show(v.b);return true;}return false;}
    void initialize(EnvRequestSink& out)override{show(true);refresh(out);}
    void tick(EnvRequestSink& out,double)override{refresh(out);if(atom){atom->setColor({1,1,1,alpha});atom->tick(out);}}
};
class JavaEnvironmentMap final:public JavaEnvObject {   // kgy, ObjectType 81
public:
    JavaEnvironmentMap():JavaEnvObject(env_type::Invalid){}
    void initialize(EnvRequestSink& out)override{   // caG: requesting bvd.cVS, environment GUID from the delegator
        EnvironmentMapRequest q;q.fileName="env_map.dds";
        auto h=envHeader(makeEnvGuid(out.nodeId(),24,1),1,false);h.environmentGuid=out.newGuid();
        out.send(envRequest(h,q));
    }
};

// ---------------------------------------------------------------- fvx timeline
class EnvironmentTimeline {
    EnvRecordSet all_,pending_;   // gVH, gVI
    std::vector<EnvLerp> lerps_;  // gVL
    std::map<uint8_t,JavaEnvObject*> objects_;   // gVK
    bool firstTick_=true,bound_=false,applyEnabled_=false,dayChanged_=false,characterCreator_=false;
    int32_t areaId_=0,allowedEffects_=0;
    size_t nullApplications_=0,unknownProperties_=0;
    std::function<std::vector<JavaEnvObject*>()> objectSource_;

    std::optional<EnvValue> currentValue(uint8_t type,int32_t property)const{   // a(type, prop)
        auto it=objects_.find(type);if(it==objects_.end())return std::nullopt;
        return it->second->property(property&0xff);
    }
    void bind(){   // aWN
        if(bound_)return;
        if(objectSource_)for(auto* object:objectSource_())if(object)objects_[object->environmentType()]=object;
        bound_=true;
    }
    std::vector<EnvRecord> popDue(int32_t tod){   // uA
        if(pending_.empty()){
            if(!dayChanged_)return {};
            pending_=all_;dayChanged_=false;
        }
        JavaIntHashMap<EnvRecord> due;
        for(auto it=pending_.begin();it!=pending_.end() && tod>=it->startTime;){due.put(it->key(),*it);it=pending_.erase(it);}
        std::vector<EnvRecord> out;for(auto& e:due.ordered())out.push_back(e.second);return out;
    }
    std::vector<EnvRecord> active(int32_t tod){   // uB
        JavaIntHashMap<EnvRecord> latest;
        for(const auto& record:all_)latest.put(record.key(),record);
        pending_=all_;
        for(const auto& record:popDue(tod))latest.put(record.key(),record);
        std::vector<EnvRecord> out;for(auto& e:latest.ordered())out.push_back(e.second);return out;
    }
    void schedule(int32_t tod){   // uz
        for(const auto& record:popDue(tod)){
            auto current=currentValue(record.objectType,record.property);if(!current)continue;
            int32_t first=record.startTime,last=first;
            if(record.interpolationTime>0)last+=record.interpolationTime;
            if(first>86400 && (first-=86400)>86400)return;
            if(last>86400 && (last-=86400)>86400)return;
            EnvLerp lerp;lerp.objectType=record.objectType;lerp.property=record.property;lerp.startTime=first;lerp.endTime=last;
            lerp.from=*current;lerp.to=record.value;lerp.enabled=record.enabled;lerps_.push_back(lerp);
        }
    }
    void advance(int32_t tod){   // uy
        for(auto it=lerps_.begin();it!=lerps_.end();){
            auto& l=*it;
            auto snap=[&]{l.current=l.to;apply(l);};
            if(!l.enabled || tod>l.endTime || l.from.javaEquals(l.to)){auto copy=l;it=lerps_.erase(it);copy.current=copy.to;apply(copy);continue;}
            if(l.from.kind==EnvValue::Kind::Bool || l.from.kind==EnvValue::Kind::Integer){snap();it=lerps_.erase(it);continue;}   // Integer snaps instead of the JAR's null cast [deviation]
            float total=static_cast<float>(l.endTime-l.startTime),elapsed=static_cast<float>(tod-l.startTime);
            if(total<0.0f)total+=86400.0f;
            if(elapsed<0.0f)elapsed=static_cast<float>(86400-tod);
            if(total==0.0f){snap();it=lerps_.erase(it);continue;}   // the JAR would lerp with 0/0 [deviation]
            const float f=elapsed/total;
            if(f<0.0f || f>1.0f){it=lerps_.erase(it);continue;}
            l.current=interpolate(l.from,l.to,f).value_or(EnvValue{});apply(l);++it;
        }
    }
public:
    void objectSource(std::function<std::vector<JavaEnvObject*>()> source){objectSource_=std::move(source);}
    void add(const EnvRecord& record){all_.insert(record);}   // a(fio): TreeSet ignores equal records
    size_t recordCount()const{return all_.size();}
    const std::vector<EnvLerp>& lerps()const{return lerps_;}
    void applyEnabled(bool v){applyEnabled_=v;}   // jg
    bool applyEnabled()const{return applyEnabled_;}
    void dayChanged(bool v){dayChanged_=v;}       // jh
    void characterCreator(bool v){characterCreator_=v;}   // ji (aWW)
    bool characterCreator()const{return characterCreator_;}
    void areaId(int32_t id){areaId_=id;}
    int32_t areaId()const{return areaId_;}
    void allowedEffects(int32_t index){allowedEffects_=index<0||index>env_effect::ash?env_effect::none:index;}   // uD
    int32_t allowedEffects()const{return allowedEffects_;}
    void clearPending(){pending_.clear();}       // aWQ
    void clearLerps(){lerps_.clear();}           // aWR
    size_t nullApplications()const{return nullApplications_;}
    size_t unknownProperties()const{return unknownProperties_;}
    static std::optional<EnvValue> interpolate(const EnvValue& a,const EnvValue& b,float f){   // c()
        if(a.kind==EnvValue::Kind::Color && b.kind==EnvValue::Kind::Color){EnvVec4 c{};for(size_t k=0;k<4;++k)c[k]=a.v[k]+(b.v[k]-a.v[k])*f;return EnvValue::color(c);}
        if(a.kind==EnvValue::Kind::Float && b.kind==EnvValue::Kind::Float)return EnvValue::real(a.v[0]+(b.v[0]-a.v[0])*f);
        if(a.kind==EnvValue::Kind::Vector && b.kind==EnvValue::Kind::Vector){EnvVec3 v{};for(size_t k=0;k<3;++k)v[k]=a.v[k]*(1.0f-f)+b.v[k]*f;return EnvValue::vector(v);}
        return std::nullopt;
    }
    // a(apy): apply the lerp's current value when this timeline may apply.
    void apply(const EnvLerp& l){
        if(!applyEnabled_)return;
        auto it=objects_.find(l.objectType);if(it==objects_.end())return;
        if((l.objectType==env_type::Rain || l.objectType==env_type::Snow) && l.property==1 && l.to.kind==EnvValue::Kind::Bool && l.to.b){
            auto atmosphere=objects_.find(env_type::Atmosphere);if(atmosphere==objects_.end())return;
            const auto cover=atmosphere->second->property(1),thickness=atmosphere->second->property(2);
            if(!cover || !thickness)return;
            if(double(cover->v[0])<0.5 || double(thickness->v[0])<(l.objectType==env_type::Rain?0.7:0.4))return;
        }
        if(l.current.kind==EnvValue::Kind::None){++nullApplications_;return;}   // the JAR would throw
        if(!it->second->setProperty(l.property,l.current))++unknownProperties_;
    }
    void tick(int32_t tod){if(firstTick_){if(!bound_)start(tod);firstTick_=false;}schedule(tod);advance(tod);}   // uv
    void start(int32_t tod){   // uw
        bind();
        for(const auto& record:active(tod)){
            auto current=currentValue(record.objectType,record.property);if(!current)continue;
            int32_t last=0;
            if(record.interpolationTime>0)last+=record.interpolationTime;
            if(last>86400 && (last-=86400)>86400)return;
            EnvLerp lerp;lerp.objectType=record.objectType;lerp.property=record.property;lerp.startTime=0;lerp.endTime=last;
            lerp.from=*current;lerp.current=record.value;lerp.to=record.value;lerps_.push_back(lerp);
        }
    }
    void restart(int32_t tod){pending_.clear();lerps_.clear();start(tod);}   // ux
    // aWV: key -> lerp, iterated in HashMap order.
    std::vector<std::pair<int32_t,EnvLerp*>> lerpsByKey(){
        JavaIntHashMap<EnvLerp*> map;for(auto& l:lerps_)map.put(l.key(),&l);return map.ordered();
    }
};

// ---------------------------------------------------------------- inf client manager + aqk
struct EnvironmentDriverStats { size_t requests=0,ticks=0,timelineSwaps=0,queuedTimelines=0,nullApplications=0; };
class EnvironmentClientDriver final:public EnvRequestSink {
    struct Celestial { JavaPlanet* planet=nullptr;EnvQuat baseRotation{0,0,0,1};EnvVec3 rotationAxis{},localAxis{},distance{}; };   // lxz
    EnvironmentData data_;
    uint32_t node_=0;bool cameraReady_=false;
    std::vector<EnvRequest> out_;
    uint32_t nextGuid_=1000,nextRequest_=1;
    bool useEnvironment_=true;double gameSecondsPerReal_=8;   // hip.ier / hip.ikP
    // inf state
    bool firstTick_=true,bound_=false,crossFading_=false,celestial_=true,restartPending_=false,dayChanged_=false;
    int32_t lastDay_=-1;double fadeStart_=0,fadeSeconds_=20.0,now_=0;
    std::unique_ptr<EnvironmentTimeline> current_,next_,queued_;
    std::optional<ClientEnvironmentUpdate> pendingUpdate_;
    int32_t clientArea_=0;   // ltp.ca
    // objects in creation order
    std::vector<std::unique_ptr<JavaEnvObject>> objects_;
    JavaFog* fog_=nullptr;JavaWind* wind_=nullptr;JavaAtmosphere* atmosphere_=nullptr;JavaHemisphere* hemisphere_=nullptr;
    JavaParticleWeather* rain_=nullptr;JavaParticleWeather* snow_=nullptr;JavaStardome* stardome_=nullptr;
    std::array<Celestial,4> celestials_{};   // sun, blue moon, red moon, ghost moon
    // aqk state
    double intensityPhaseScale_=2.5;bool fading_=false;double fadeBegin_=0,fadeEnd_=0;
    EnvironmentDriverStats stats_;

    template<class T,class... A> T* create(EnvGuid guid,A&&... args){
        auto object=std::make_unique<T>(std::forward<A>(args)...);object->guid=guid;auto* raw=object.get();objects_.push_back(std::move(object));return raw;
    }
    EnvGuid fixed(uint32_t id)const{return makeEnvGuid(node_,13,id);}   // bvd cYM.. (space 13)
    std::vector<JavaEnvObject*> timelineObjects()const{   // fvx.aWN binding order
        std::vector<JavaEnvObject*> out{atmosphere_,hemisphere_};
        for(const auto& c:celestials_)out.push_back(c.planet);
        out.insert(out.end(),{fog_,wind_,rain_,snow_});
        return out;
    }
    std::unique_ptr<EnvironmentTimeline> timeline(const std::vector<EnvRecord>& records,int32_t allowedEffects,bool characterCreator){
        auto t=std::make_unique<EnvironmentTimeline>();
        t->objectSource([this]{return timelineObjects();});
        for(const auto& r:records)t->add(r);t->allowedEffects(allowedEffects);t->characterCreator(characterCreator);
        return t;
    }
    // aqk.BE / BF..BI (the planets then initialize: glare 0, identity ground rotation, unit scale, create).
    JavaPlanet* planet(uint8_t type,uint32_t id,const EnvVec4& color,float intensity,const EnvVec3& distance,const EnvVec3& local,const EnvVec3& localRate,
                       float logical,const EnvVec3& rotation,const EnvVec3& rate,const EnvVec3& selfLight,const char* xml){
        auto* p=create<JavaPlanet>(fixed(id),type);
        p->setVisible(true);p->setGlare(1.0f);p->setIntensity(intensity);p->setLightColor(color);p->setActive(true);p->setPlanetColor(color);
        p->setDistance(distance);p->setGroundRotation({0,0,0,1});p->setLocalRotation(jei::fromEuler(local));p->setLocalRotationRate(localRate);
        p->setLogicalDistance(logical);p->setRotation(jei::fromEuler(rotation));p->rotationRate=rate;p->setSelfLightDir(selfLight);p->setXmlName(xml);
        p->initialize(*this);return p;
    }
    void createObjects(){   // inf.aWN
        fog_=create<JavaFog>(fixed(210));fog_->initialize(*this);
        wind_=create<JavaWind>(fixed(207));wind_->initialize(*this);
        atmosphere_=create<JavaAtmosphere>(fixed(209));atmosphere_->initialize(*this);
        hemisphere_=create<JavaHemisphere>(fixed(208));hemisphere_->initialize(*this);
        rain_=create<JavaParticleWeather>(fixed(211),static_cast<uint8_t>(env_type::Rain));
        snow_=create<JavaParticleWeather>(fixed(212),static_cast<uint8_t>(env_type::Snow));
        constexpr float twoPi=3.14159265f*2.0f;   // (float)Math.PI * 2
        const double pi=3.141592653589793;
        celestials_[0]={planet(env_type::Sun,203,{1,.8f,.5f,1},1.0f,{0,350,0},{0,0,0},{0,0,0},1500,{2.1f,0,3.21f},{0,0,0},{0,0,0},"planets\\sun.xml"),
                        jei::fromEuler(0,0.1f,static_cast<float>(pi/2)),{0,0,static_cast<float>(pi*2)},{0,0,0},{0,350,0}};
        celestials_[1]={planet(env_type::MoonBlue,204,{0,0,1,1},.19f,{0,150,0},{0,0,0},{.04f,0,0},200,{.73f,0,0},{0,0,.021f},{0,0,static_cast<float>(pi)},"planets/blue_moon.xml"),
                        jei::fromEuler(0,-0.1f,static_cast<float>(pi/2)),{0,0,static_cast<float>(pi*-2)},jei::scaled({3,0,1},twoPi),{0,150,0}};
        celestials_[2]={planet(env_type::MoonRed,205,{1,0,0,1},.25f,{0,300,0},{1.05f,1.74f,3.2f},{-.03f,0,0},300,{-.65f,0,0},{0,0,.0066f},{0,0,0},"planets/red_moon.xml"),
                        jei::fromEuler(0,static_cast<float>(4.084070449666731),1.0f),{0,0,static_cast<float>(pi*-4)},jei::scaled({0,5,.3f},twoPi),{0,300,0}};
        celestials_[3]={planet(env_type::MoonGhost,206,{1,1,1,1},.19f,{0,300,0},{3,0,1},{.04f,0,0},300,{0,0,1.8f},{0,0,.024f},{0,0,0},"planets/ghost_moon.xml"),
                        jei::fromEuler(0,static_cast<float>(pi/2),0),{0,0,static_cast<float>(pi*6)},jei::scaled({2,0,1},twoPi),{0,300,0}};
        stardome_=create<JavaStardome>(fixed(213));stardome_->initialize(*this);
        current_=timeline(data_.defaultRecords,env_effect::none,data_.defaultCharacterCreator);   // bGT
        current_->applyEnabled(true);
    }
    void createEnvironmentMap(){create<JavaEnvironmentMap>(newGuid())->initialize(*this);}   // bGR (always)
    bool objectsExist()const{return fog_ && wind_ && atmosphere_ && hemisphere_ && rain_ && snow_ && celestials_[3].planet;}   // bGS
    void applyIntensities(bool day){   // aqk.bt
        if(!celestials_[0].planet)return;
        celestials_[0].planet->setIntensity(day?1.0f:0.9f);
        if(!celestials_[1].planet)return;
        celestials_[1].planet->setIntensity(day?0.9f:1.0f);
    }
    static void orient(Celestial& c,double phase){   // aqk.a(lxz, d)
        auto rotation=jei::fromEuler(jei::scaled(c.rotationAxis,static_cast<float>(phase)));
        c.planet->setRotation(jei::premultiply(rotation,c.baseRotation));
        c.planet->setLocalRotation(jei::fromEuler(jei::scaled(c.localAxis,static_cast<float>(phase))));
    }
    void celestialTick(double totalTime){   // aqk.l
        const double d2=50400.0+totalTime*gameSecondsPerReal_,d3=std::fmod(d2,86400.0),d4=d3/86400.0;
        if(d4>=0.0 && d4<0.2){
            intensityPhaseScale_=2.5;applyIntensities(false);
            if(d4>0.16){
                if(stardome_->shown && !fading_){fading_=true;fadeBegin_=totalTime;fadeEnd_=fadeBegin_+1800.0/gameSecondsPerReal_;stardome_->alpha=1.0f;}
                if(fading_){
                    if(totalTime>fadeEnd_){stardome_->alpha=0.0f;fading_=false;stardome_->show(false);}
                    else stardome_->alpha=static_cast<float>((fadeEnd_-totalTime)/(fadeEnd_-fadeBegin_));
                }
            }else if(d4>0.015){
                if(!stardome_->shown){fading_=true;fadeBegin_=totalTime;fadeEnd_=fadeBegin_+1800.0/gameSecondsPerReal_;stardome_->alpha=0.0f;stardome_->show(true);}
                if(fading_){
                    if(totalTime>fadeEnd_){stardome_->alpha=1.0f;fading_=false;}
                    else stardome_->alpha=static_cast<float>((totalTime-fadeBegin_)/(fadeEnd_-fadeBegin_));
                }
            }
        }else{
            if(stardome_->shown)stardome_->show(false);
            intensityPhaseScale_=0.625;applyIntensities(true);
        }
        for(auto& c:celestials_){
            double phase=d4;
            if(c.planet->environmentType()==env_type::Sun || c.planet->environmentType()==env_type::MoonBlue)
                phase=d4>=0.0 && d4<0.2?d4*intensityPhaseScale_:0.5+(d4-0.2)*intensityPhaseScale_;
            orient(c,phase);
        }
    }
    void celestialStop(){applyIntensities(true);for(auto& c:celestials_)if(c.planet)orient(c,static_cast<double>(0.6f));}   // aqk.BD
    void startTimeline(std::unique_ptr<EnvironmentTimeline> timeline,float fade){   // inf.a(fvx, float)
        if(!timeline)return;
        if(crossFading_){queued_=std::move(timeline);++stats_.queuedTimelines;return;}
        next_=std::move(timeline);fadeSeconds_=fade;crossFading_=true;fadeStart_=now_;
        if(!celestial_){if(current_)current_->restart(0);next_->restart(0);}
        else next_->start(timeOfDay(now_));
        if(next_->allowedEffects()!=env_effect::rain && rain_)rain_->enabled=false;   // iua.mt(false)
        if(next_->allowedEffects()!=env_effect::snow && snow_)snow_->enabled=false;   // ead.gy(false)
    }
    void crossFade(double totalTime){   // inf.aa
        if(!crossFading_)return;
        if(totalTime>fadeStart_+fadeSeconds_){
            crossFading_=false;std::swap(current_,next_);
            current_->applyEnabled(true);if(next_)next_->applyEnabled(false);current_->clearLerps();
            if(next_){stats_.nullApplications+=next_->nullApplications();next_.reset();}
            ++stats_.timelineSwaps;return;
        }
        float f=static_cast<float>((totalTime-fadeStart_)/fadeSeconds_);f=javaClamp(f,0.0f,1.0f);
        if(!current_)return;   // the JAR would dereference null here
        auto oldLerps=current_->lerpsByKey();current_->applyEnabled(true);
        auto newLerps=next_->lerpsByKey();
        const int32_t tod=timeOfDay(totalTime);
        auto findIn=[](std::vector<std::pair<int32_t,EnvLerp*>>& v,int32_t key)->EnvLerp*{for(auto& e:v)if(e.first==key)return e.second;return nullptr;};
        for(auto& [key,a3]:oldLerps){
            auto* a2=findIn(newLerps,key);
            if(!a2){
                if(tod>a3->endTime){a3->current=a3->to;current_->apply(*a3);continue;}
                auto value=EnvironmentTimeline::interpolate(a3->from,a3->to,f);if(!value)continue;
                a3->current=*value;current_->apply(*a3);continue;
            }
            auto value=EnvironmentTimeline::interpolate(a3->current,a2->current,f);
            a3->current=value.value_or(EnvValue{});if(!value)continue;
            current_->apply(*a3);
        }
        for(auto& [key,a2]:newLerps){
            if(findIn(oldLerps,key))continue;
            auto value=EnvironmentTimeline::interpolate(a2->from,a2->to,f);
            a2->current=value.value_or(EnvValue{});if(!value)continue;
            current_->apply(*a2);
        }
        current_->applyEnabled(false);
    }
    void handleClientUpdate(const ClientEnvironmentUpdate& m){   // inf.a(ktc)
        auto t=timeline(m.records,m.allowedEffects,false);t->areaId(m.areaId);
        startTimeline(std::move(t),static_cast<float>(fadeSeconds_));
    }
public:
    explicit EnvironmentClientDriver(EnvironmentData data,uint32_t nodeId=0):data_(std::move(data)),node_(nodeId){
        useEnvironment_=data_.useEnvironmentSystem;gameSecondsPerReal_=data_.realSecondsInGametimeSeconds;
        if(!std::isfinite(gameSecondsPerReal_))throw std::runtime_error("invalid environment time scale");
    }
    // EnvRequestSink
    void send(EnvRequest request)override{request.header.requestGuid=makeEnvGuid(node_,0,nextRequest_++&0xfffffu);out_.push_back(std::move(request));++stats_.requests;}   // request GUIDs [I]
    EnvGuid newGuid()override{return makeEnvGuid(node_,13,nextGuid_++&0xfffffu);}   // delegator GUIDs [I]
    bool cameraReady()const override{return cameraReady_;}
    EnvGuid cameraGuid()const override{return makeEnvGuid(node_,50,54);}   // bvd.cyr
    uint32_t nodeId()const override{return node_;}

    void cameraReady(bool ready){cameraReady_=ready;}
    void clientArea(int32_t areaId){clientArea_=areaId;}   // ltp.ca from the player position (dll.a)
    const EnvironmentData& data()const{return data_;}
    const EnvironmentDriverStats& stats()const{return stats_;}
    bool environmentEnabled()const{return useEnvironment_;}
    const EnvironmentTimeline* currentTimeline()const{return current_.get();}
    bool crossFading()const{return crossFading_;}
    // ejd.D: (int)((50400 + TotalTime*ikP) mod 86400); a day change marks the timeline for replay.
    int32_t timeOfDay(double totalTime){
        const double d4=50400.0+totalTime*gameSecondsPerReal_;
        const double d6=std::fmod(d4,86400.0);
        const auto day=static_cast<int32_t>(std::floor(d4/86400.0));
        if(day!=lastDay_){dayChanged_=true;lastDay_=day;}
        return static_cast<int32_t>(d6);
    }
    // Messages (receiveMessage).
    void receive(const ClientEnvironmentUpdate& m){if(!bound_){pendingUpdate_=m;return;}handleClientUpdate(m);}            // 1802
    void receive(const EnvironmentConfigLoad& m){startTimeline(timeline(m.records,m.allowedEffects,m.characterCreator),m.fadeSeconds);}   // 1805
    void receive(const EnvironmentEnable& m){   // 1804
        if(celestial_!=m.celestial){celestial_=m.celestial;if(!celestial_ && celestials_[0].planet)celestialStop();}
        if(m.enabled==useEnvironment_)return;
        useEnvironment_=m.enabled;if(!current_)return;
        if(!m.enabled)current_->clearPending();else restartPending_=true;
    }
    // inf.doTick followed by the environment objects' doTick (creation order). Returns the requests to dispatch.
    std::vector<EnvRequest> tick(double totalTime){
        if(!std::isfinite(totalTime))throw std::runtime_error("non-finite environment driver time");
        now_=totalTime;++stats_.ticks;
        const int32_t tod=timeOfDay(totalTime);
        if(firstTick_){
            if(useEnvironment_)createObjects();
            createEnvironmentMap();firstTick_=false;
        }else if(!bound_){
            if(objectsExist()){bound_=true;if(pendingUpdate_){auto m=std::move(*pendingUpdate_);pendingUpdate_.reset();handleClientUpdate(m);}}
        }else if(useEnvironment_){
            if(celestial_)celestialTick(totalTime);
            if(restartPending_ && current_){current_->restart(tod);restartPending_=false;}
            if(current_){
                if(dayChanged_){current_->dayChanged(true);dayChanged_=false;}
                if(crossFading_)current_->applyEnabled(false);
                if(celestial_)current_->tick(tod);
            }
            if(crossFading_){next_->applyEnabled(false);crossFade(totalTime);}
            if(queued_ && !crossFading_ && queued_->areaId()==clientArea_){auto q=std::move(queued_);startTimeline(std::move(q),static_cast<float>(fadeSeconds_));}
        }
        for(auto& object:objects_)object->tick(*this,totalTime);
        return std::exchange(out_,{});
    }
};

// ---------------------------------------------------------------- ebn server-side area weather
// SFEnvironmentManagerServer: area records -> 1802 per client. Used by a local/offline server path.
class EnvironmentAreaServer {
    struct Variant { EnvRecordSet records;std::optional<std::vector<EnvRecord>> sent; };   // fvx gVH / gVJ
    struct Client { EnvGuid client=0;int32_t nodeId=0,areaId=0; };
    std::map<int32_t,std::shared_ptr<std::vector<Variant>>> areas_;   // fdu (tiles of one Area share the list)
    std::map<int32_t,WeatherConfig> weather_;                         // fdv
    std::map<EnvGuid,Client> clients_;                                // fds
    std::map<int32_t,std::vector<EnvGuid>> byArea_;                   // fdt
    double periodStart_=0,periodEnd_=0;
    std::optional<ClientEnvironmentUpdate> update(Client& c,bool fromWeatherSet){   // a(hjs, boolean)
        auto it=areas_.find(c.areaId);if(it==areas_.end() || !it->second)return std::nullopt;   // "Environment is null for area ID"
        auto config=weather_.find(c.areaId);const int32_t index=config==weather_.end()?0:config->second.activeWeatherIndex;
        if(index<0 || size_t(index)>=it->second->size())return std::nullopt;
        auto& variant=(*it->second)[size_t(index)];
        if((fromWeatherSet && config!=weather_.end()) || !variant.sent){
            auto records=variant.records;
            if(config!=weather_.end()){   // addCustomWeatherSettings: custom records, then fog start (prop 2) * multiplier
                for(const auto& r:config->second.customRecords)records.insert(r);
                std::vector<EnvRecord> scaled;
                for(auto r=records.begin();r!=records.end();){
                    if(r->objectType==env_type::Fog && r->property==2 && r->value.kind==EnvValue::Kind::Float){auto copy=*r;copy.value.v[0]=r->value.v[0]*config->second.fogMultiplier;scaled.push_back(copy);r=records.erase(r);}
                    else ++r;
                }
                for(const auto& r:scaled)records.insert(r);
            }
            variant.sent=std::vector<EnvRecord>(records.begin(),records.end());
        }
        ClientEnvironmentUpdate m;m.areaId=c.areaId;m.periodStart=periodStart_;m.periodEnd=periodEnd_;m.records=*variant.sent;   // AllowedEffects is never set by ebn
        return m;
    }
public:
    EnvironmentAreaServer(const EnvironmentData& data,double initTotalTime):periodStart_(initTotalTime),periodEnd_(initTotalTime+3600.0){
        std::vector<std::shared_ptr<std::vector<Variant>>> shared;
        for(const auto& s:data.settings){auto list=std::make_shared<std::vector<Variant>>();
            for(const auto& records:s.variants){Variant v;for(const auto& r:records)v.records.insert(r);list->push_back(std::move(v));}
            shared.push_back(list);}
        for(const auto& [area,index]:data.areas)areas_[area]=shared.at(index);
    }
    // 1801 (hak): returns the 1802 for that client, if any.
    std::optional<ClientEnvironmentUpdate> membership(const AreaMembership& m){
        switch(m.mode){
        case 0:{auto& c=clients_[m.client];c={m.client,m.clientNodeId,m.areaId};byArea_[m.areaId].push_back(m.client);return update(c,false);}
        case 1:{auto it=clients_.find(m.client);if(it==clients_.end())return std::nullopt;auto& list=byArea_[it->second.areaId];
                list.erase(std::remove(list.begin(),list.end(),m.client),list.end());clients_.erase(it);return std::nullopt;}   // the JAR keeps the PSO entry when the list removal fails
        case 2:case 3:{auto it=clients_.find(m.client);if(it==clients_.end())return std::nullopt;
                auto& list=byArea_[it->second.areaId];const auto size=list.size();list.erase(std::remove(list.begin(),list.end(),m.client),list.end());
                if(list.size()==size)return std::nullopt;
                it->second.areaId=m.areaId;byArea_[m.areaId].push_back(m.client);return update(it->second,false);}
        default:return std::nullopt;
        }
    }
    // 1806 (les): weather configs per area, then a re-send to every client in those areas.
    std::vector<std::pair<EnvGuid,ClientEnvironmentUpdate>> weatherSet(const WeatherSet& m){
        std::vector<std::pair<EnvGuid,ClientEnvironmentUpdate>> out;
        if(m.areaIds.size()!=m.configs.size())return out;
        for(size_t k=0;k<m.areaIds.size();++k)weather_[m.areaIds[k]]=m.configs[k];
        for(const auto area:m.areaIds){auto list=byArea_.find(area);if(list==byArea_.end())continue;
            for(const auto guid:list->second){auto c=clients_.find(guid);if(c==clients_.end())continue;if(auto u=update(c->second,true))out.emplace_back(guid,std::move(*u));}}
        return out;
    }
};
}
