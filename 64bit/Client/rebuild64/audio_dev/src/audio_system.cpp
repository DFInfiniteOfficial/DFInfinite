#include "audio_integration.hpp"
#include "audio_resource_name.hpp"
#include "audio_backend.hpp"
#include "audio_relation_math.hpp"
#include "audio_weather.hpp"
#include "mw_core.hpp"
#include "asset_io.hpp"
#include "proxy_structs.gen.hpp"
#include <algorithm>
#include <optional>
#include <chrono>
#include <cmath>
#include <limits>
#include <map>
#include <stdexcept>
namespace df64::audio {
namespace {
using mw::Vec3;
Vec3 sub(Vec3 a,Vec3 b){return {a.x-b.x,a.y-b.y,a.z-b.z};}
float dot(Vec3 a,Vec3 b){return a.x*b.x+a.y*b.y+a.z*b.z;}
Vec3 cross(Vec3 a,Vec3 b){return {a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x};}
float length(Vec3 a){return std::sqrt(dot(a,a));}
Vec3 normal(Vec3 a,Vec3 fallback){const auto n=length(a);return n>1e-8f?Vec3{a.x/n,a.y/n,a.z/n}:fallback;}
bool finite(Vec3 v){return std::isfinite(v.x)&&std::isfinite(v.y)&&std::isfinite(v.z);}
float unit(float v){return std::isfinite(v)?std::clamp(v,0.0f,1.0f):0.0f;}
void valid(float v){if(!std::isfinite(v))throw std::runtime_error("nonfinite audio parameter");}
Vec3 vector(const std::optional<Vec3>& v){const auto a=v.value_or(Vec3{});if(!finite(a))throw std::runtime_error("nonfinite audio vector");return a;}
std::string key(std::string s){for(auto& c:s){if(c=='\\')c='/';else if(c>='A'&&c<='Z')c=static_cast<char>(c-'A'+'a');}return s;}
std::string safeName(const std::string& text){
    auto value=key(text);if(value.empty()||value.front()=='/'||value.find(':')!=std::string::npos||value.find('\0')!=std::string::npos)throw std::runtime_error("unsafe audio asset name");
    std::filesystem::path path(value);for(const auto& component:path)if(component==".."||component==".")throw std::runtime_error("audio asset path traversal");return value;
}
std::filesystem::path under(const std::filesystem::path& root,const std::filesystem::path& input){
    const auto base=std::filesystem::canonical(root),path=std::filesystem::canonical(input);const auto relative=path.lexically_relative(base);
    if(relative.empty()||*relative.begin()==L"..")throw std::runtime_error("asset leaves audio/xml root");return isolatedPath(path);
}
const mw::XmlNode* information(const mw::XmlNode& n){if(key(n.name)=="soundinformation")return &n;for(const auto& c:n.children)if(const auto* found=information(*c))return found;return nullptr;}
int field(const mw::Record& r,const char* name){const int i=r.fieldIndex(name);if(i<0)throw mw::ProxyError(std::string("audio field missing: ")+name);return i;}
bool flag(const mw::Record& r,const char* name){return mw::getInt(r,static_cast<size_t>(field(r,name)))!=0;}
uint64_t guid(const mw::Record& r,const char* name){return mw::getGuid(r,static_cast<size_t>(field(r,name))).value_or(0);}
}
struct AudioSystem::Impl {
    struct Object {
        Group group=Group::Sample2D;uint64_t id=0,revision=0;
        std::filesystem::path file;std::shared_ptr<const Sample> sample;
        bool loop=false,appliedLoop=false,play=false,stop=false,restart=false,playing=false;
        bool streamStart=false,fadePending=false,streamStop=false,failed=false;
        double requested=0,started=0,fadeStarted=0;float fadeTime=0,fadeFrom=0,fadeTarget=0,volume=0;
        int weather=-1;   // [underwater audio] -1 not classified yet, 0 no, 1 rain / wind ambience
        Vec3 position{},velocity{},cone{0,0,1},appliedCone{0,0,1};float minimum=1,maximum=10000,appliedMin=1,appliedMax=1.0e9f,audibleRadius=10000;
        int appliedInside=360,appliedOutside=360,appliedOutsideVolume=100;
        int inside=0,outside=360,outsideVolume=100,rolloff=0,appliedRolloff=0;uint32_t dirty3D=0;
        bool enableFrequency=false,enablePan=false,enableVolume=false;int32_t frequency=0,pan=0,volumeDecibel=0;
    };
    struct Microphone {
        Vec3 position{},searchPosition{},front{0,0,1},top{0,1,0},velocity{};
        float radius=150,volume=1,distance=1,rolloff=1,doppler=0,minDelta=1;
        int maxSounds=128;bool muted=false,volumeDirty=false;
    };
    Host host;std::filesystem::path root;std::unique_ptr<Backend> backend;
    std::map<uint64_t,Object> objects;std::map<uint64_t,Microphone> microphones;
    struct Relation {
        uint64_t id=0,from=0,to=0;uint32_t type=0,flags=0;int mode=0;
        bool enabled=true,constantVelocity=false;Vec3 delta{};mw::Quat rotation{};
    };
    std::map<uint64_t,Relation> relations;
    std::optional<uint64_t> active;uint64_t revision=0;
    bool cacheEnabled=true,indexed=false,relationPose=false,closed=false;
    float groupVolume=1;
    // [2026-11-01] Options > Sound: the last sound volume (0x6b mask 0x400) / max 3D sounds (mask 0x80) asked for. Java (laj)
    // sends them only on a change, possibly before the microphone exists (createMic 0x126) or before a relog creates a new one,
    // so they are kept here and applied to every microphone created later.
    std::optional<float> optionVolume;std::optional<int32_t> optionMaxSounds;
    // [2026-11-01 underwater audio] the camera is under water; duck = the weather ambience gain, eased towards its target
    bool underwater=false;float duck=1.0f;double duckAt=-1;
    std::map<std::string,std::filesystem::path> files;
    std::map<std::string,std::weak_ptr<const Sample>> samples;
    Impl(Host h,std::filesystem::path p):host(std::move(h)),root(std::move(p)){
        if(!host.newGuid)host.newGuid=AudioSystem::originalGuid;
        if(!host.releaseGuid)host.releaseGuid=AudioSystem::originalReleaseGuid;
    }
    static void microphonePosition(Microphone& mic,Vec3 p){
        mic.position=p;
        if(length(sub(p,mic.searchPosition))>mic.minDelta)mic.searchPosition=p;
    }
    void removeRelations(uint64_t id){
        for(auto i=relations.begin();i!=relations.end();){
            if(i->first==id||i->second.from==id||i->second.to==id){const auto released=i->first;i=relations.erase(i);host.releaseGuid(released);}else ++i;
        }
    }
    void relationReceipt(const mw::Record& r,int32_t result,uint64_t relationId){
        if(!flag(r,"awP")&&!(flag(r,"jse")&&result!=0))return;
        mw::px::P221_gbx response;response.ada=r.header[1];response.ckF=relationId;response.pt=guid(r,"GUID");response.cW=result;post(response.to());
    }
    void applyRelations(){
        for(auto i=relations.begin();i!=relations.end();){
            auto& link=i->second;Pose anchor;bool validAnchor=false;
            if(link.type==0xb)validAnchor=host.cameraPose&&host.cameraPose(link.from,anchor);
            else validAnchor=host.objectPose&&host.objectPose(link.from,anchor);
            const auto mic=microphones.find(link.to);auto* emitter=object(link.to);
            if(!validAnchor||(link.type==0xb?mic==microphones.end():!emitter)){
                const auto released=i->first;i=relations.erase(i);host.releaseGuid(released);continue;
            }
            if(link.type==0xb){
                if(link.enabled&&link.mode){
                    auto pose=anchor;
                    if(link.mode==2){ // 013cc360: unrotated translation, D3DX quaternion product
                        pose.position={anchor.position.x+link.delta.x,anchor.position.y+link.delta.y,anchor.position.z+link.delta.z};
                        pose.rotation=relation::deltaThenAnchor(anchor.rotation,link.rotation);
                    }
                    auto& m=mic->second;microphonePosition(m,pose.position);m.front=relation::rotate({0,0,1},pose.rotation);m.top=relation::rotate({0,1,0},pose.rotation);
                    if(active&&*active==link.to)relationPose=true;
                }
            }else{
                // 012f6b00 applies these in sequence, with later bits overriding
                // earlier position results. Rotation output is local/discarded.
                auto p=relation::fixed(anchor.position);
                if(link.flags&0x10)p=relation::addFixed(anchor.position,relation::rotate(link.delta,anchor.rotation));
                if(link.flags&4)p=relation::addFixed(anchor.position,link.delta);
                if(link.flags&1)p=relation::fixed(anchor.position);
                emitter->position=p;emitter->dirty3D|=4;
                // ConstantVelocity is stored by the original; no mixer velocity call.
            }
            ++i;
        }
    }
    int32_t relationRequest(const mw::Record& r,uint64_t& receiptGuid){
        const bool microphone=r.id==0x128;
        Relation requested;requested.type=microphone?0xb:0xc;bool assign=false;uint32_t bits=0;
        if(microphone){const auto p=mw::px::P296_kyl::from(r);requested.id=p.RelationGUID;requested.from=p.amv.value_or(0);requested.to=p.amw.value_or(0);assign=p.V;
            bits=static_cast<uint32_t>(p.kPC);requested.enabled=p.Enabled;requested.delta=vector(p.kPD);requested.rotation=p.kPE.value_or(mw::Quat{});
        }else{const auto p=mw::px::P311_ixf::from(r);requested.id=p.RelationGUID;requested.from=p.amv.value_or(0);requested.to=p.amw.value_or(0);assign=p.V;
            bits=static_cast<uint32_t>(p.jla);requested.constantVelocity=p.jlb;requested.delta=vector(p.DeltaPos);requested.rotation=p.DeltaRot.value_or(mw::Quat{});
        }
        if(bits&1){
            Pose p;const bool source=microphone?(host.cameraPose&&host.cameraPose(requested.from,p)):(host.objectPose&&host.objectPose(requested.from,p));
            if(!source)return -5;
            if(microphone){if(!microphones.count(requested.to))return -5;}
            else{const auto* a=object(requested.to);if(!a)return -5;if(a->group!=Group::Sample3D)return -1;}
            if(assign)requested.id=host.newGuid(requested.id);
            if(relations.count(requested.id))return -1;
            if(microphone){if(bits&4)requested.mode=1;if(bits&8)requested.mode=2;}
            else requested.flags=((bits&8)?1u:0u)|((bits&0x10)?2u:0u)|((bits&0x20)?4u:0u)|((bits&0x40)?8u:0u)|((bits&0x80)?0x10u:0u);
            relations.emplace(requested.id,requested);receiptGuid=requested.id;applyRelations();return 0;
        }
        const auto found=relations.find(requested.id);if(found==relations.end())return -5;auto& current=found->second;if(current.type!=requested.type)return -1;
        if(microphone){
            if(bits&0x10){current.delta=requested.delta;current.rotation=requested.rotation;}
            if(bits&0x20){if(bits&4)current.mode=1;if(bits&8){current.delta=requested.delta;current.rotation=requested.rotation;current.mode=2;}}
        }
        if(bits&2){host.releaseGuid(current.id);relations.erase(found);return 0;}
        if(!microphone){
            if(bits&4){current.flags=((bits&8)?1u:0u)|((bits&0x10)?2u:0u)|((bits&0x20)?4u:0u)|((bits&0x40)?8u:0u)|((bits&0x80)?0x10u:0u);
                if(bits&0xa0)current.delta=requested.delta;if(bits&0x40)current.rotation=requested.rotation;}
            if(bits&0x100)current.delta=requested.delta;if(bits&0x200)current.rotation=requested.rotation;
        }
        return 0;
    }
    void report(uint32_t id,const std::string& reason){mw::Unimplemented::get().report("audio",id,"FMOD substitute",reason);}
    void post(const mw::RecordPtr& r){if(host.post)host.post(*r);}
    void receipt(const mw::Record& r,int32_t result){
        if(!flag(r,"awP")&&!(flag(r,"jse")&&result!=0))return;
        mw::px::P220_eht out;out.ada=r.header[1];out.ckF=0;out.pt=guid(r,"GUID");out.cW=result;post(out.to());
    }
    std::filesystem::path audioPath(const std::string& name){
        auto resource=audioResourceName(name);
        const auto base=root/L"audio";const auto direct=base/resource;
        if(std::filesystem::is_regular_file(direct))return under(base,direct);
        // Original descriptors frequently use only a basename; reproduce unique
        // resource-name resolution without inventing a choice for duplicates.
        if(!indexed){
            std::map<std::string,unsigned> duplicates;
            for(const auto& entry:std::filesystem::recursive_directory_iterator(base))if(entry.is_regular_file()){
                const auto full=key(entry.path().lexically_relative(base).generic_string());files[full]=entry.path();
                const auto leaf=key(entry.path().filename().string());++duplicates[leaf];if(duplicates[leaf]==1)files[leaf]=entry.path();
            }
            for(const auto& item:duplicates)if(item.second>1)files.erase(item.first);indexed=true;
        }
        const auto found=files.find(resource);if(found==files.end())throw std::runtime_error("missing or ambiguous audio asset: "+name);return under(base,found->second);
    }
    std::shared_ptr<const Sample> load(const std::filesystem::path& p){
        const auto name=key(p.generic_string());if(cacheEnabled){const auto found=samples.find(name);if(found!=samples.end())if(auto value=found->second.lock())return value;}
        auto value=decodeSample(p);if(cacheEnabled)samples[name]=value;
        for(auto i=samples.begin();i!=samples.end();)if(i->second.expired())i=samples.erase(i);else ++i;
        return value;
    }
    Object* object(uint64_t id){const auto found=objects.find(id);return found==objects.end()?nullptr:&found->second;}
    size_t playingCount()const{size_t n=0;for(const auto& pair:objects)if(pair.second.playing)++n;return n;}
    bool start(Object& obj,double now,double offset){
        if(!obj.playing&&playingCount()>=1000){report(0x69,"1000 virtual channel limit reached");return false;}
        obj.playing=true;obj.failed=false;obj.appliedLoop=obj.group==Group::Stream?true:obj.loop;obj.started=now-offset;obj.revision=++revision;return true;
    }
    double position(const Object& obj,double now)const{
        const double elapsed=std::max(0.0,now-obj.started);if(obj.sample&&obj.appliedLoop){const double duration=static_cast<double>(obj.sample->frames())/obj.sample->rate;return duration>0?std::fmod(elapsed,duration):0;}
        return elapsed;
    }
    void assemble(const mw::Record& r,double now){
        const auto req=mw::px::P312_byn::from(r);if(req.dpw!=1&&req.dpw!=2&&req.dpw!=4){report(r.id,"unknown assemble action; no response by original contract");return;}
        mw::px::P313_ll out;out.ada=req.ada;out.bT=req.bT.value_or(0);out.cW=-5;out.rY=0;out.rX=std::string();
        try{
            const auto name=safeName(req.aeI.value_or(""));const auto xmlPath=under(root/L"xml",root/L"xml"/name);const auto bytes=readAsset(xmlPath);
            const auto xml=mw::parseXml(std::string(bytes.begin(),bytes.end()));const auto* info=information(*xml);
            if(!info||!info->attr("ObjectType")||!info->attr("FileName"))throw std::runtime_error("SoundInformation ObjectType/FileName missing");
            const auto type=key(*info->attr("ObjectType"));if(type!="2daudio"&&type!="3daudio")throw std::runtime_error("not an audio descriptor");
            Object obj;obj.id=out.bT;obj.group=type=="3daudio"?Group::Sample3D:Group::Sample2D;
            // Keep path resolution/preload failure distinct from XML failure (-1).
            out.cW=-1;obj.file=req.ajt?audioPath(*info->attr("FileName")):root/L"audio"/audioResourceName(*info->attr("FileName"));
            obj.loop=req.amM;obj.play=req.dpx;obj.requested=static_cast<float>(now);obj.position=vector(req.Position);obj.velocity=vector(req.Vt);obj.cone=vector(req.ConeOrientation);
            valid(req.MinDistance);valid(req.MaxDistance);obj.minimum=req.MinDistance;obj.maximum=req.MaxDistance;obj.inside=req.InsideConeAngle;obj.outside=req.OutsideConeAngle;
            obj.outsideVolume=static_cast<int>(std::clamp<int64_t>(req.ConeOutsideVolume,0,100));obj.rolloff=req.ctA;obj.dirty3D=0xff;
            obj.enableFrequency=req.EnableModifyFrequency;obj.enablePan=req.EnableModifyPan;obj.enableVolume=req.EnableModifyVolume;
            if(req.ajt){obj.sample=load(obj.file);out.rY=obj.sample->lengthMs();obj.frequency=static_cast<int32_t>(obj.sample->rate);}
            obj.audibleRadius=obj.maximum; // 012eb380 inserts node with initial MaxDistance
            if(req.dpw==4){if(!host.newGuid)throw std::runtime_error("GUID allocator not connected");obj.id=host.newGuid(obj.id);out.bT=obj.id;}
            if(req.dpw!=1){if(objects.count(obj.id)||microphones.count(obj.id))throw std::runtime_error("audio GUID already exists");objects.emplace(obj.id,std::move(obj));}
            out.cW=0;
        }catch(const std::exception& e){out.rX=std::string(e.what());out.rY=0;report(r.id,e.what());}
        post(out.to());
    }
    int32_t modify3D(const mw::px::P104_dcl& r){
        auto* obj=object(r.fVT);if(!obj||obj->group!=Group::Sample3D)return -5;auto& a=*obj;const auto m=r.eop;
        if(m&1){valid(r.MaxDistance);a.maximum=r.MaxDistance;} // stored-only: do NOT dirty min/max
        if(m&2){valid(r.MinDistance);a.minimum=r.MinDistance;a.dirty3D|=2;}
        if(m&4){a.position=vector(r.Position);a.dirty3D|=4;}
        if(m&8){a.inside=std::clamp(r.InsideConeAngle,0,360);a.outside=std::clamp(r.OutsideConeAngle,0,360);a.dirty3D|=8;}
        if(m&0x10){a.cone=vector(r.ConeOrientation);a.dirty3D|=0x10;}
        if(m&0x20){a.outsideVolume=static_cast<int>(std::clamp<int64_t>(r.ConeOutsideVolume,0,100));a.dirty3D|=0x20;}
        if(m&0x40){a.velocity=vector(r.Vt);a.dirty3D|=0x40;}
        if(m&0x100){a.rolloff=r.ctA;a.dirty3D|=0x80;}return 0;
    }
    int32_t command(const mw::px::P105_aec& r,double now){
        auto* obj=object(r.fVT);if(!obj)return -5;auto& a=*obj;
        if(r.amL&1){a.requested=static_cast<float>(now);a.play=true;a.stop=false;}
        if(r.amL&2){a.play=false;a.stop=true;}
        if(r.amL&4)a.restart=true;
        if(r.amL&8)a.loop=r.amM; // channel loop mode is applied on the hearable render, not while outside the query
        return 0;
    }
    int32_t createMic(const mw::px::P294_kge& r){
        if(!(r.kqJ&1))return 0;
        Microphone m;m.position=vector(r.Position);m.searchPosition=m.position;m.front=vector(r.fTm);m.top=vector(r.fTl);m.velocity=vector(r.Vt);
        valid(r.fTo);m.radius=r.fTo;m.distance=r.fTk;m.rolloff=r.fTj;m.doppler=r.fTi;m.maxSounds=r.fTn;m.minDelta=r.fTp;
        if(optionVolume&&m.volume!=*optionVolume){m.volume=*optionVolume;m.volumeDirty=true;}if(optionMaxSounds)m.maxSounds=*optionMaxSounds;
        microphones[r.fVT]=m;if(r.Active)active=r.fVT;return 0;
    }
    int32_t modifyMic(const mw::px::P107_ixq& r){
        if(r.jlH&0x400){valid(r.jlI);optionVolume=r.jlI;}if(r.jlH&0x80)optionMaxSounds=r.fTn;   // kept even without a microphone (createMic applies them)
        const auto found=microphones.find(r.fVT);if(found==microphones.end())return -5;auto& m=found->second;const auto bits=r.jlH;
        if(bits&0x400){valid(r.jlI);if(m.volume!=r.jlI){m.volume=r.jlI;m.volumeDirty=true;}}
        if(bits&1)m.doppler=r.fTi;if(bits&2)m.rolloff=r.fTj;if(bits&4)m.distance=r.fTk;
        if(bits&8){const auto e=vector(r.Rotation);const float c=std::cos(e.y),s=std::sin(e.y);const auto f=m.front;m.front={f.x*c+f.z*s,f.y,-f.x*s+f.z*c};}
        if(bits&0x80)m.maxSounds=r.fTn;if(bits&0x100){valid(r.fTp);m.minDelta=r.fTp;}if(bits&0x200){valid(r.fTo);m.radius=r.fTo;}
        if(bits&0x10)microphonePosition(m,vector(r.Position));if(bits&0x20)m.velocity=vector(r.Vt);return 0;
    }
    int32_t ogg(const mw::px::P108_ifu& r,double now){
        if(r.iOs&1){if(objects.count(r.fVT)||microphones.count(r.fVT))return -2;Object a;a.id=r.fVT;a.group=Group::Stream;
            // Creating a stream must not open the asset yet.
            a.file=root/L"audio"/audioResourceName(r.ResourceName.value_or(""));objects.emplace(a.id,std::move(a));}
        auto* obj=object(r.fVT);if(!obj)return -5;if(obj->group!=Group::Stream)return -2;if((r.iOs&6)==6)return -2;auto& a=*obj;
        if(r.iOs&0xe){valid(r.aAE);valid(r.iOt);a.fadeTime=std::max(0.0f,r.aAE);a.fadePending=true;}
        if(r.iOs&2){a.streamStart=true;a.requested=now;a.fadeTarget=unit(r.iOt);}
        if(r.iOs&8)a.fadeTarget=unit(r.iOt);
        if(r.iOs&4){a.streamStop=true;a.fadeTarget=0;}return 0;
    }
    int32_t life(const mw::px::P309_awh& r){
        if(!(r.bmG&1))return 0;const auto obj=objects.find(r.fVT);const auto mic=microphones.find(r.fVT);if(obj==objects.end()&&mic==microphones.end())return -1;
        if(obj!=objects.end())objects.erase(obj);if(mic!=microphones.end()){microphones.erase(mic);if(active&&*active==r.fVT)active.reset();}
        // backend reconciled immediately by dispatch(), even when no active mic
        removeRelations(r.fVT);if(host.removeRelations)host.removeRelations(r.fVT);host.releaseGuid(r.fVT);return 0;
    }
    int32_t modify2D(const mw::px::P310_hsw& r){
        auto* obj=object(r.fVT);if(!obj)return -5;if(obj->group!=Group::Sample2D)return -1;auto& a=*obj;const auto mask=r.iyK;
        const auto frequency=a.sample?static_cast<int32_t>(a.sample->rate):0;
        if(mask&1){if(!a.enableFrequency)return -3;a.frequency=r.Frequency;}
        if(mask&2){if(!a.enableFrequency)return -3;a.frequency=static_cast<int32_t>(static_cast<uint32_t>(frequency)+static_cast<uint32_t>(r.Frequency));}
        if(mask&4){if(!a.enablePan)return -3;a.pan=static_cast<int32_t>(r.iyL);}
        if(mask&8){if(!a.enableVolume)return -3;a.volumeDecibel=static_cast<int32_t>(r.iyM);}
        // Reset setters are gated silently (0131b850), unlike the four writes.
        if((mask&0x10)&&a.enableFrequency)a.frequency=0;if((mask&0x20)&&a.enableVolume)a.volumeDecibel=0;if((mask&0x40)&&a.enablePan)a.pan=0;return 0; // intentionally never applied to mixer
    }
    float spatial(const Object& a,const Microphone& m,float& pan)const{
        const auto delta=sub(a.position,m.position);const float d=length(delta),minimum=a.appliedMin,maximum=a.appliedMax;
        const float at=std::max(minimum,std::min(d,maximum));
        float gain=a.appliedRolloff==1?(maximum>minimum?(maximum-at)/(maximum-minimum):1.0f):minimum/std::max(at,1e-6f);
        // 0144740f..01447486 normalizes displacement ONLY, not the stored cone
        // axis. Zero/nonunit cone vectors must not be silently normalized here.
        const auto direction=normal(sub(m.position,a.position),{});
        constexpr float degrees=57.295776f;const float angle=d>0?std::acos(std::clamp(dot(a.appliedCone,direction),-1.0f,1.0f))*degrees*2.0f:0;
        const float inside=static_cast<float>(a.appliedInside),outside=static_cast<float>(a.appliedOutside);
        const float outer=static_cast<float>(a.appliedOutsideVolume)*0.01f;
        if((outside<360||inside!=360)&&angle>=inside){const float t=angle>=outside?1.0f:unit((angle-inside)/(outside-inside));gain*=1.0f+(outer-1.0f)*t;}
        const auto right=normal(cross(normal(m.top,{0,1,0}),normal(m.front,{0,0,1})),{1,0,0});pan=d>1e-8f?std::clamp(dot(delta,right)/d,-1.0f,1.0f):0;
        return unit(gain);
    }
    std::vector<VoiceFrame> lastFrames;
    // audit3 L3-12: the backend re-creates its own engine on device loss; if it still throws (or never started), the whole
    // backend is re-made here with back-off 1 s, 2 s ... 30 s instead of staying silent for the session.
    bool outputWanted=false,outputRetryReported=false;std::chrono::steady_clock::time_point outputRetryAt{};std::chrono::milliseconds outputBackoff{1000};
    void outputFailed(const std::string& why){
        if(!outputRetryReported){outputRetryReported=true;report(0,why+" (retrying)");}
        outputRetryAt=std::chrono::steady_clock::now()+outputBackoff;outputBackoff=std::min(outputBackoff*2,std::chrono::milliseconds(30000));
    }
    void retryOutput(){
        if(backend||!outputWanted||closed||std::chrono::steady_clock::now()<outputRetryAt)return;
        try{backend=makeXAudio2();report(0,"audio device re-created");outputRetryReported=false;outputBackoff=std::chrono::milliseconds(1000);}
        catch(const std::exception& e){outputFailed(std::string("NOSOUND: ")+e.what());}
    }
    void sync(){
        retryOutput();
        if(!backend)return;
        // Remove destroyed objects even if render is gated by absent microphone.
        lastFrames.erase(std::remove_if(lastFrames.begin(),lastFrames.end(),[this](const VoiceFrame& f){return objects.count(f.id)==0;}),lastFrames.end());
        try{backend->update(lastFrames,unit(groupVolume),unit(groupVolume));for(const auto& e:backend->errors())report(0,e);}
        catch(const std::exception& e){backend.reset();outputFailed(std::string("audio device disabled: ")+e.what());}
    }
    void tick(double now){
        applyRelations();
        if(!active)return;const auto found=microphones.find(*active);if(found==microphones.end()||found->second.muted)return;auto& m=found->second;
        if(m.volumeDirty){groupVolume=m.volume;m.volumeDirty=false;}
        {const float target=underwater?AudioSystem::kUnderwaterAmbienceGain:1.0f;const double dt=duckAt<0?0.0:std::clamp(now-duckAt,0.0,0.5);duckAt=now;
         // exponential ease, ~95 % of the way in 0.25 s (time constant 0.083 s)
         duck=target+(duck-target)*static_cast<float>(std::exp(-dt/0.083));if(std::fabs(duck-target)<0.002f)duck=target;}
        std::vector<VoiceFrame> frames;
        for(auto& item:objects){auto& a=item.second;
            if(a.group==Group::Stream){
                // 012cb6e2 checks common Stop first, then Play. Restart/Loop have
                // no stream render use. Common Stop fades using the stored time.
                if(a.stop){a.streamStop=true;a.fadeTarget=0;a.fadePending=true;a.streamStart=false;}
                else if(a.play){a.streamStart=true;a.fadePending=true;}
                if(a.streamStart){a.volume=0;if(start(a,now,0)){a.loop=true;}a.streamStart=false;}
                const bool dirty=a.fadePending;
                if(dirty){a.fadeStarted=static_cast<float>(now);a.fadeFrom=a.volume;a.fadePending=false;}
                // 012cb580 dirty branch only captures fade state. The following
                // clean frame evaluates this float formula (even for T==0).
                if(a.playing&&!dirty){const float current=static_cast<float>(now),end=static_cast<float>(a.fadeStarted)+a.fadeTime;
                    if(current<end){const float f=std::clamp((end-current)/a.fadeTime,0.0f,1.0f);a.volume=unit((a.fadeFrom-a.fadeTarget)*f+a.fadeTarget);}else a.volume=a.fadeTarget;}
                a.play=false;a.stop=false;a.restart=false;a.streamStop=false;
            }else{
                const bool hearable=a.group==Group::Sample2D||length(sub(relation::fixed(a.position),relation::fixed(m.searchPosition)))<=std::max(0.0f,m.radius)+std::max(0.0f,a.audibleRadius);
                if(hearable){
                    if(a.play){
                        // Original non-preloaded sample load path is not recovered. Fail explicitly, not silently lazy-load.
                        if(!a.sample){report(0x69,"sample not preloaded; no recovered lazy-load path");a.play=false;}
                        else{double offset=0;if(a.group==Group::Sample3D&&!a.loop){const auto ms=std::trunc(std::max(0.0,now-a.requested)*1000.0);if(ms>=200)offset=ms/1000.0;}
                            if(a.loop||offset*1000<a.sample->lengthMs())(void)start(a,now,offset);a.play=false;a.dirty3D|=0xc7;}
                    }
                    if(a.stop){a.playing=false;a.stop=false;}
                    if(a.restart){if(a.playing)(void)start(a,now,0);a.restart=false;}
                    if(a.playing&&a.appliedLoop!=a.loop){const double at=position(a,now);a.started=now-at;a.appliedLoop=a.loop;a.revision=++revision;}
                    if(a.dirty3D&0x80){if(a.rolloff==0||a.rolloff==1)a.appliedRolloff=a.rolloff;a.dirty3D|=1;}
                    if(a.dirty3D&3){const float maximum=a.rolloff==1?(a.maximum==a.minimum?a.minimum+1:a.maximum):10000;
                        // 01449d70 rejects invalid ranges and leaves prior state.
                        if(a.minimum>=0&&maximum>=a.minimum){a.appliedMin=a.minimum;a.appliedMax=maximum;}}
                    if(a.dirty3D&0x38){if(a.outside>=a.inside){a.appliedInside=a.inside;a.appliedOutside=a.outside;a.appliedOutsideVolume=a.outsideVolume;}a.appliedCone=a.cone;}
                    a.dirty3D=0;
                }
                if(a.playing&&!a.appliedLoop&&a.sample&&position(a,now)>=static_cast<double>(a.sample->frames())/a.sample->rate)a.playing=false;
            }
            if(!a.playing||a.failed)continue;
            VoiceFrame f;f.id=a.id;f.revision=a.revision;f.group=a.group;f.sample=a.sample;f.stream=a.file;f.offsetSeconds=position(a,now);f.loop=a.appliedLoop;
            f.gain=a.group==Group::Stream?a.volume:a.group==Group::Sample3D?spatial(a,m,f.pan):1.0f;
            if(duck<1.0f){if(a.weather<0)a.weather=AudioSystem::weatherAmbience(a.file)?1:0;if(a.weather==1)f.gain*=duck;}
            if(f.group==Group::Stream||f.gain*unit(groupVolume)>0)frames.push_back(std::move(f));
        }
        // Stable deterministic top 64; virtual sample clocks continue in Object.
        std::stable_sort(frames.begin(),frames.end(),[this](const VoiceFrame& a,const VoiceFrame& b){
            if((a.group==Group::Stream)!=(b.group==Group::Stream))return a.group==Group::Stream;
            return a.gain*unit(groupVolume)>b.gain*unit(groupVolume);
        });
        // [2026-11-01] Options > Sound max 3D sounds (Java laj -> 0x6b mask 0x80 fTn, 8..512, default 45): the loudest N 3D
        // samples are mixed; streams and 2D samples are not counted. Then the 64-voice output cap as before.
        {const size_t max3D=static_cast<size_t>(std::clamp(m.maxSounds,8,512));size_t n3D=0;
         frames.erase(std::remove_if(frames.begin(),frames.end(),[&](const VoiceFrame& f){return f.group==Group::Sample3D&&++n3D>max3D;}),frames.end());}
        if(frames.size()>64)frames.resize(64);lastFrames=std::move(frames);sync();
    }
};
AudioSystem::AudioSystem(Host host,const std::filesystem::path& root):impl_(std::make_unique<Impl>(std::move(host),root)){}
AudioSystem::~AudioSystem()=default;
bool AudioSystem::handles(uint16_t id){switch(id){case 0x68:case 0x69:case 0x6a:case 0x6b:case 0x6c:case 0x126:case 0x128:case 0x137:case 0x135:case 0x136:case 0x14f:case 0xb2:case 0x138:return true;default:return false;}}
bool AudioSystem::initializeOutput(){auto& m=*impl_;if(m.closed)return false;m.outputWanted=true;try{m.backend=makeXAudio2();return true;}catch(const std::exception& e){m.report(0,std::string("NOSOUND fallback: ")+e.what());m.outputRetryReported=true;m.outputFailed("");return false;}}
void AudioSystem::dispatch(const mw::Record& r,double now){
    auto& m=*impl_;if(m.closed)return;if(!std::isfinite(now))throw std::runtime_error("invalid audio clock");
    if(r.id==0xb2||r.id==0x6a){m.report(r.id,"unknown original request; no receipt");return;}
    if(r.id==0x138){m.assemble(r,now);return;}int32_t result=0;
    if(r.id==0x128||r.id==0x137){uint64_t relationGuid=~uint64_t(0);
        try{result=m.relationRequest(r,relationGuid);}catch(const std::exception& e){result=-1;m.report(r.id,e.what());}
        m.relationReceipt(r,result,relationGuid);return;
    }
    try{switch(r.id){
        case 0x68:result=m.modify3D(mw::px::P104_dcl::from(r));break;
        case 0x69:result=m.command(mw::px::P105_aec::from(r),now);break;
        case 0x6b:result=m.modifyMic(mw::px::P107_ixq::from(r));break;
        case 0x6c:result=m.ogg(mw::px::P108_ifu::from(r),now);break;
        case 0x126:result=m.createMic(mw::px::P294_kge::from(r));break;
        case 0x135:result=m.life(mw::px::P309_awh::from(r));m.sync();break;
        case 0x136:result=m.modify2D(mw::px::P310_hsw::from(r));break;
        case 0x14f:mw::logWarn("Audio","SFAnimationAudioControllerRequest is DEPRECATED!");break;
        default:m.report(r.id,"unknown audio request; no receipt");return;
    }}catch(const std::exception& e){result=-1;m.report(r.id,e.what());}
    m.receipt(r,result);
}
void AudioSystem::tick(double now){if(!std::isfinite(now))throw std::runtime_error("invalid audio clock");if(!impl_->closed)impl_->tick(now);impl_->relationPose=false;}
bool AudioSystem::listenerPose(uint64_t id,Vec3 p,Vec3 f,Vec3 u){auto& m=*impl_;const auto i=m.microphones.find(id);if(i==m.microphones.end()||!finite(p)||!finite(f)||!finite(u))return false;Impl::microphonePosition(i->second,p);i->second.front=f;i->second.top=u;if(m.active&&*m.active==id)m.relationPose=true;return true;}
bool AudioSystem::emitterPose(uint64_t id,Vec3 p){auto* a=impl_->object(id);if(!a||a->group!=Group::Sample3D||!finite(p))return false;a->position=p;return true;}
bool AudioSystem::playAt(uint64_t id,Vec3 p,double now){auto* a=impl_->object(id);if(impl_->closed||!a||a->group!=Group::Sample3D||!finite(p)||!std::isfinite(now))return false;
    a->position=p;a->dirty3D|=4;a->requested=static_cast<float>(now);a->play=true;a->stop=false;return true;}
bool AudioSystem::stopSound(uint64_t id){auto* a=impl_->object(id);if(impl_->closed||!a)return false;a->play=false;a->stop=true;return true;}
void AudioSystem::cameraFallback(Vec3 p,Vec3 f,Vec3 u){auto& m=*impl_;if(m.active&&!m.relationPose)(void)listenerPose(*m.active,p,f,u);}
void AudioSystem::cameraFallback(const std::array<float,3>& p,const std::array<float,4>& q){
    for(float v:q)if(!std::isfinite(v))return;
    const float n=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);if(n<1e-8f)return;
    const Vec3 v{q[0]/n,q[1]/n,q[2]/n};const float w=q[3]/n;
    const auto rotate=[v,w](Vec3 a){const auto t=cross(v,a),u=cross(v,t);return Vec3{a.x+2*(w*t.x+u.x),a.y+2*(w*t.y+u.y),a.z+2*(w*t.z+u.z)};};
    cameraFallback({p[0],p[1],p[2]},rotate({0,0,1}),rotate({0,1,0}));
}
void AudioSystem::setListenerUnderwater(bool underwater){impl_->underwater=underwater;}
bool AudioSystem::weatherAmbience(const std::filesystem::path& file){return weatherAmbienceFile(file.generic_string());}
void AudioSystem::useAudioCache(bool enabled){impl_->cacheEnabled=enabled;if(!enabled)impl_->samples.clear();}
bool AudioSystem::tryDispatch(const mw::Record& r,double now){
    if(handles(r.id)){dispatch(r,now);return true;}
    if(r.id==0x125){const auto p=mw::px::P293_acp::from(r);
        // 01287cd0 has NO 0x10000 branch. Java's UseAudioCache toggle is
        // deliberately a no-op in this client; do not invent a cache writer.
        if((static_cast<uint32_t>(p.afq)&0x10000u)!=0)return (static_cast<uint32_t>(p.afq)&~0x10000u)==0;
    }
    return false;
}
void AudioSystem::removeRelations(uint64_t id){impl_->removeRelations(id);}
void AudioSystem::shutdown(){auto& m=*impl_;m.closed=true;m.backend.reset();m.lastFrames.clear();m.relations.clear();m.objects.clear();m.microphones.clear();m.samples.clear();m.active.reset();}
}
