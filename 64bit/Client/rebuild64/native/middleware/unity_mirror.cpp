// Unity scene mirror writer / reader (unity_mirror.hpp, MIRROR_PROTOCOL.md v1 .. v1.5).
#include "unity_mirror.hpp"
#include <windows.h>
#include <cstdlib>
#include <cerrno>
#include <cwctype>
#include <iterator>
#include <mutex>
#include <fstream>
#include <vector>
#include <unordered_map>
namespace df64::unity_mirror {
namespace {
volatile LONG64* seqOf(uint8_t* base){return reinterpret_cast<volatile LONG64*>(base+offsetof(Header,seq));}
const volatile LONG64* seqOf(const uint8_t* base){return reinterpret_cast<const volatile LONG64*>(base+offsetof(Header,seq));}
// v1.5 control page (not under the seqlock).
volatile LONG64* slotSeqOf(uint8_t* base,uint32_t slot){return reinterpret_cast<volatile LONG64*>(base+kSlotSeqOffset+size_t(slot)*kSlotSeqStride);}
const volatile LONG64* slotSeqOf(const uint8_t* base,uint32_t slot){return reinterpret_cast<const volatile LONG64*>(base+kSlotSeqOffset+size_t(slot)*kSlotSeqStride);}
volatile LONG64* uiLiveOf(uint8_t* base){return reinterpret_cast<volatile LONG64*>(base+kUiFrameLiveOffset);}
// Everything of the header except seq (bytes 16..23), which only the seqlock touches.
void writeHeader(uint8_t* base,const Header& h){
    const auto* src=reinterpret_cast<const uint8_t*>(&h);
    std::memcpy(base,src,offsetof(Header,seq));
    std::memcpy(base+offsetof(Header,frameIndex),src+offsetof(Header,frameIndex),sizeof(Header)-offsetof(Header,frameIndex));
}
// v1.3: packs the effects block at out (= block + slot base + kEffectsOffset), tables back to back: header, batches, particles,
// lights, tracers, tracer vertices, decals. Whole batches / tracers that do not fit are dropped (the rest renumbered).
// Offsets in the effects header are absolute (absBase = slot base + kEffectsOffset). Returns bytesUsed.
// W3-F (L3-16): keepBatch / keepTracer are the caller's scratch, already sized (batches / tracers): nothing allocates here.
uint32_t writeEffects(uint8_t* out,const Frame::Effects& e,uint32_t absBase,std::vector<uint8_t>& keepBatch,std::vector<uint8_t>& keepTracer){
    EffectsHeader eh{};eh.magic=kEffectsMagic;eh.version=kEffectsVersion;eh.flags=e.flags;
    std::fill(keepBatch.begin(),keepBatch.end(),uint8_t(0));std::fill(keepTracer.begin(),keepTracer.end(),uint8_t(0));
    for(size_t i=0;i<e.batches.size();++i){const auto& b=e.batches[i];
        if(eh.batchCount>=kMaxEffectBatches||uint64_t(b.firstParticle)+b.particleCount>e.particles.size()||uint64_t(eh.particleCount)+b.particleCount>kMaxEffectParticles)continue;
        keepBatch[i]=1;++eh.batchCount;eh.particleCount+=b.particleCount;}
    for(size_t i=0;i<e.tracers.size();++i){const auto& t=e.tracers[i];
        if(eh.tracerCount>=kMaxEffectTracers||uint64_t(t.firstVertex)+t.vertexCount>e.tracerVertices.size()||uint64_t(eh.tracerVertexCount)+t.vertexCount>kMaxEffectTracerVertices)continue;
        keepTracer[i]=1;++eh.tracerCount;eh.tracerVertexCount+=t.vertexCount;}
    eh.lightCount=static_cast<uint32_t>(std::min<size_t>(e.lights.size(),kMaxEffectLights));eh.decalCount=static_cast<uint32_t>(std::min<size_t>(e.decals.size(),kMaxEffectDecals));
    uint32_t at=kEffectsHeaderBytes;
    const auto place=[&](uint32_t count,uint32_t bytes){const uint32_t o=at;at+=count*bytes;return o;};
    const uint32_t bo=place(eh.batchCount,kEffectBatchBytes),po=place(eh.particleCount,kEffectParticleBytes),lo=place(eh.lightCount,kEffectLightBytes);
    const uint32_t to=place(eh.tracerCount,kEffectTracerBytes),vo=place(eh.tracerVertexCount,kEffectTracerVertexBytes),dO=place(eh.decalCount,kEffectDecalBytes);
    eh.batchOffset=absBase+bo;eh.particleOffset=absBase+po;eh.lightOffset=absBase+lo;eh.tracerOffset=absBase+to;eh.tracerVertexOffset=absBase+vo;eh.decalOffset=absBase+dO;
    uint32_t nb=0,np=0;
    for(size_t i=0;i<e.batches.size();++i){if(!keepBatch[i])continue;EffectBatch o=e.batches[i];o.texture[sizeof o.texture-1]=0;
        if(o.particleCount)std::memcpy(out+po+size_t(np)*kEffectParticleBytes,e.particles.data()+o.firstParticle,size_t(kEffectParticleBytes)*o.particleCount);
        o.firstParticle=np;np+=o.particleCount;std::memcpy(out+bo+size_t(nb++)*kEffectBatchBytes,&o,sizeof o);}
    if(eh.lightCount)std::memcpy(out+lo,e.lights.data(),size_t(kEffectLightBytes)*eh.lightCount);
    uint32_t nt=0,nv=0;
    for(size_t i=0;i<e.tracers.size();++i){if(!keepTracer[i])continue;EffectTracer o=e.tracers[i];
        if(o.vertexCount)std::memcpy(out+vo+size_t(nv)*kEffectTracerVertexBytes,e.tracerVertices.data()+o.firstVertex,size_t(kEffectTracerVertexBytes)*o.vertexCount);
        o.firstVertex=nv;nv+=o.vertexCount;std::memcpy(out+to+size_t(nt++)*kEffectTracerBytes,&o,sizeof o);}
    for(uint32_t i=0;i<eh.decalCount;++i){EffectDecal o=e.decals[i];o.mesh[sizeof o.mesh-1]=0;std::memcpy(out+dO+size_t(i)*kEffectDecalBytes,&o,sizeof o);}
    eh.bytesUsed=at;std::memcpy(out,&eh,sizeof eh);return at;
}
// File name (lower case) of a process image; "" when it cannot be queried.
std::wstring imageFileName(HANDLE process){
    wchar_t path[MAX_PATH*2]{};DWORD n=static_cast<DWORD>(std::size(path));if(!QueryFullProcessImageNameW(process,0,path,&n))return {};
    std::wstring s(path,n);const auto slash=s.find_last_of(L"\\/");if(slash!=std::wstring::npos)s=s.substr(slash+1);
    for(auto& c:s)c=static_cast<wchar_t>(towlower(c));return s;}
// W3-F (L3-18): pid is a running process with this process's image name (a game client, not a recycled pid of something else).
bool writerAlive(uint32_t pid){
    HANDLE p=OpenProcess(SYNCHRONIZE|PROCESS_QUERY_LIMITED_INFORMATION,FALSE,pid);if(!p)return false;
    bool alive=WaitForSingleObject(p,0)==WAIT_TIMEOUT;
    if(alive){const auto other=imageFileName(p),self=imageFileName(GetCurrentProcess());alive=!other.empty()&&other==self;}
    CloseHandle(p);return alive;}
bool envFlag(const char* name){char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,name)!=0||!v)return false;const bool on=v[0]=='1'&&v[1]==0;free(v);return on;}
}
bool mirrorEnabledFromProcess(){
    static const bool yes=envFlag("DF64_UNITY_MIRROR");
    return yes;
}
bool mirrorOnlyFromProcess(){
    static const bool yes=mirrorEnabledFromProcess()&&envFlag("DF64_UNITY_MIRROR_ONLY");
    return yes;
}
bool mirrorUiCpuFromProcess(){
    static const bool yes=[]{char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,"DF64_UNITY_MIRROR_UI")!=0||!v)return false;const bool cpu=_stricmp(v,"cpu")==0;free(v);return cpu;}();
    return yes;
}
uint32_t mirrorMaxHzFromProcess(){
    static const uint32_t hz=[]{char* v=nullptr;size_t n=0;uint32_t out=240;
        if(_dupenv_s(&v,&n,"DF64_UNITY_MIRROR_MAX_HZ")==0&&v&&*v){char* end=nullptr;const long x=std::strtol(v,&end,10);if(end!=v&&x>=0)out=static_cast<uint32_t>(std::min<long>(x,100000));}
        free(v);return out;}();
    return hz;
}
std::wstring mirrorPerProcessName(){return std::wstring(kMappingName)+L"_"+std::to_wstring(GetCurrentProcessId());}
std::wstring mirrorUiBlockName(){return std::wstring(kUiBlockName)+L"_"+std::to_wstring(GetCurrentProcessId());}
std::wstring mirrorUiTextureName(uint32_t generation){
    std::wstring n=std::wstring(kUiTexturePrefix)+std::to_wstring(GetCurrentProcessId());if(generation)n+=L"_g"+std::to_wstring(generation);return n;}
std::wstring mirrorNameFromProcess(){
    wchar_t* v=nullptr;size_t n=0;std::wstring out=kMappingName;
    if(_wdupenv_s(&v,&n,L"DF64_UNITY_MIRROR_NAME")==0&&v&&*v){const std::wstring s=v;
        if(_wcsicmp(s.c_str(),L"pid")==0)out=mirrorPerProcessName();else if(s.rfind(L"Local\\",0)==0&&s.size()<64)out=s;}
    free(v);return out;
}
// ---- round 2: life-state reports, client scenes, player restart budget ----
namespace {std::mutex& lifeMutex(){static std::mutex m;return m;}std::unordered_map<uint64_t,uint32_t>& lifeMap(){static std::unordered_map<uint64_t,uint32_t> m;return m;}}
bool parseLifeText(const std::string& text,uint64_t& id,uint32_t& state){
    const char* p=text.c_str();char* end=nullptr;errno=0;
    const long long g=std::strtoll(p,&end,10);if(end==p||errno||*end!=' ')return false;   // engine GUIDs are signed Java longs
    const char* q=end+1;char* end2=nullptr;const long v=std::strtol(q,&end2,10);if(end2==q||*end2||v<0||v>255)return false;
    id=static_cast<uint64_t>(g);state=static_cast<uint32_t>(v);return id!=0;
}
void reportLifeState(uint64_t id,uint32_t state){std::lock_guard<std::mutex> l(lifeMutex());lifeMap()[id]=state;}
void reportLifeText(const std::string& text){uint64_t id=0;uint32_t state=0;if(parseLifeText(text,id,state))reportLifeState(id,state);}
void lifeStates(std::unordered_map<uint64_t,uint32_t>& out,size_t pruneAbove,const std::function<bool(uint64_t)>& keep){
    std::lock_guard<std::mutex> l(lifeMutex());auto& m=lifeMap();
    if(pruneAbove&&m.size()>pruneAbove&&keep)for(auto i=m.begin();i!=m.end();)if(!keep(i->first))i=m.erase(i);else ++i;
    out=m;
}
void clearLifeStates(){std::lock_guard<std::mutex> l(lifeMutex());lifeMap().clear();}
void forgetLifeState(uint64_t id){std::lock_guard<std::mutex> l(lifeMutex());lifeMap().erase(id);}
namespace {
std::string trimLower(std::string p){
    while(!p.empty()&&(p.front()==' '||p.front()==9))p.erase(p.begin());while(!p.empty()&&(p.back()==' '||p.back()==9||p.back()==13))p.pop_back();
    for(auto& c:p)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return p;}
}
std::string playerScenesFromFile(const std::wstring& playerExe){
    const auto slash=playerExe.find_last_of(L"\\/");
    const std::wstring path=(slash==std::wstring::npos?std::wstring():playerExe.substr(0,slash+1))+kPlayerScenesFile;
    std::ifstream in(path);if(!in)return {};
    std::string line,out;
    while(std::getline(in,line)){line=trimLower(line);if(line.empty()||line[0]=='#'||line=="none"||line=="0"||line.find(',')!=std::string::npos)continue;
        if(!out.empty())out+=',';out+=line;}
    return out;
}
std::string clientScenesWithout(const std::string& patterns,const std::string& drawn){
    auto split=[](const std::string& s){std::vector<std::string> v;size_t start=0;
        for(;;){const auto comma=s.find(',',start);auto p=trimLower(s.substr(start,comma==std::string::npos?std::string::npos:comma-start));if(!p.empty())v.push_back(p);
            if(comma==std::string::npos)return v;start=comma+1;}};
    const auto gone=split(drawn);std::string out;
    for(const auto& p:split(patterns)){bool drop=false;for(const auto& g:gone)if(g==p)drop=true;if(drop)continue;if(!out.empty())out+=',';out+=p;}
    return out.empty()?std::string("none"):out;
}
std::string clientScenePatternsFromProcess(){
    static const std::string patterns=[]{char* v=nullptr;size_t n=0;std::string out=kDefaultClientScenes;
        if(_dupenv_s(&v,&n,"DF64_UNITY_MIRROR_CLIENT_SCENES")==0&&v){out=v;free(v);return out;}   // explicit list: verbatim
        free(v);wchar_t* player=nullptr;size_t pn=0;
        if(_wdupenv_s(&player,&pn,L"DF64_UNITY_PLAYER")==0&&player&&*player){const auto drawn=playerScenesFromFile(player);if(!drawn.empty())out=clientScenesWithout(out,drawn);}
        free(player);return out;}();
    return patterns;
}
uint32_t playerRestartBudgetFromProcess(){
    static const uint32_t budget=[]{char* v=nullptr;size_t n=0;uint32_t out=3;
        if(_dupenv_s(&v,&n,"DF64_UNITY_PLAYER_RESTART")==0&&v&&*v){char* end=nullptr;const long x=std::strtol(v,&end,10);if(end!=v&&!*end&&x>=0)out=static_cast<uint32_t>(std::min<long>(x,1000));}
        free(v);return out;}();
    return budget;
}
float parseMirrorHour(const char* v){
    if(!v||!*v)return -1;char* end=nullptr;const double h=std::strtod(v,&end);
    if(end==v||!std::isfinite(h))return -1;while(*end==' '||*end=='\t')++end;if(*end)return -1;   // "off", "no", "12x" = unset
    return static_cast<float>(std::fmod(std::fabs(h),24.0));
}
MirrorWriter::~MirrorWriter(){stopPlayer();close();}
std::string MirrorWriter::open(const wchar_t* name){
    close();
    HANDLE h=CreateFileMappingW(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,0,kMappingBytes,name);
    if(!h)return "CreateFileMappingW failed ("+std::to_string(GetLastError())+")";
    const bool existed=GetLastError()==ERROR_ALREADY_EXISTS;
    void* view=MapViewOfFile(h,FILE_MAP_ALL_ACCESS,0,0,kMappingBytes);slots_=kSlots;
    if(!view&&existed){view=MapViewOfFile(h,FILE_MAP_ALL_ACCESS,0,0,kTotalBytes);slots_=1;}   // v1.5: an older 16 MiB mapping held by a reader: one slot
    if(!view){const auto e=GetLastError();CloseHandle(h);return "MapViewOfFile failed ("+std::to_string(e)+")";}
    mapping_=h;base_=static_cast<uint8_t*>(view);
    // Fresh header (seq kept even: an existing mapping keeps counting so a running reader sees a change).
    LONG64 s=InterlockedIncrement64(seqOf(base_));if(!(s&1))s=InterlockedIncrement64(seqOf(base_));
    for(uint32_t k=0;k<slots_;++k)if(*slotSeqOf(base_,k)&1)InterlockedIncrement64(slotSeqOf(base_,k));   // a crashed writer left a slot odd
    InterlockedExchange64(uiLiveOf(base_),0);
    Header hd{};hd.magic=kMagic;hd.version=kVersion;hd.headerBytes=kHeaderBytes;hd.totalBytes=kTotalBytes;
    hd.actorTableOffset=kActorTableOffset;hd.boneDataOffset=kBoneDataOffset;hd.eventTableOffset=0;
    hd.partTableOffset=kPartTableOffset;hd.partBytes=kPartBytes;hd.minorVersion=kMinorVersion;
    hd.slotIndex=0;hd.slotSeq=static_cast<uint64_t>(*slotSeqOf(base_,0));stampCommon(hd);
    writeHeader(base_,hd);last_=hd;MemoryBarrier();InterlockedIncrement64(seqOf(base_));
    if(slots_==1)return "existing smaller mapping reused with one slot";
    return existed?"existing mapping reused":"";
}
bool MirrorWriter::mappingBusy(const wchar_t* name){
    HANDLE h=OpenFileMappingW(FILE_MAP_READ,FALSE,name);if(!h)return false;
    const auto* view=static_cast<const uint8_t*>(MapViewOfFile(h,FILE_MAP_READ,0,0,0));bool busy=false;
    if(view){
        // W3-F (L3-18) writer heartbeat: the writing process is alive. A minimised client runs neither its world nor its overlay
        // frame (its seq does not move), so the seq sample alone reads it as idle and a second client would take its name.
        Header hd{};std::memcpy(&hd,view,sizeof hd);
        if(hd.magic==kMagic&&hd.version==kVersion&&hd.minorVersion>=5&&hd.writerProcessId&&hd.writerProcessId!=GetCurrentProcessId())busy=writerAlive(hd.writerProcessId);
        if(!busy){const LONG64 a=*seqOf(view);Sleep(60);const LONG64 b=*seqOf(view);busy=a!=b;}
        UnmapViewOfFile(view);}
    CloseHandle(h);return busy;
}
uint64_t MirrorWriter::seq()const{return base_?static_cast<uint64_t>(*seqOf(base_)):0;}
uint64_t MirrorWriter::slotSeqValue(uint32_t slot)const{return base_&&slot<slots_?static_cast<uint64_t>(*slotSeqOf(base_,slot)):0;}
void MirrorWriter::stampCommon(Header& h)const{
    h.slotCount=slots_;h.slotBytes=kSlotBytes;h.mappingBytes=slots_*kSlotBytes;h.publishHz=publishHz_;h.writerProcessId=GetCurrentProcessId();
    h.windowWidth=windowW_;h.windowHeight=windowH_;
}
void MirrorWriter::publish(const Frame& f){
    if(!base_)return;
    Header h{};h.magic=kMagic;h.version=kVersion;h.headerBytes=kHeaderBytes;h.totalBytes=kTotalBytes;
    h.frameIndex=std::max(f.frameIndex,last_.frameIndex+1);   // v1.5: strictly increasing (header-only frames take last + 1)
    h.gameTimeSeconds=f.gameTimeSeconds;h.hostHwnd=f.hostHwnd;h.viewportWidth=f.viewportWidth;h.viewportHeight=f.viewportHeight;h.flags=f.flags;
    for(int i=0;i<3;++i){h.cameraPosition[i]=f.cameraPosition[i];h.sunDirection[i]=f.sunDirection[i];h.sunColor[i]=f.sunColor[i];h.ambientColor[i]=f.ambientColor[i];h.fogColor[i]=f.fogColor[i];h.playerPosition[i]=f.playerPosition[i];}
    for(int i=0;i<4;++i)h.cameraRotation[i]=f.cameraRotation[i];
    h.verticalFovDegrees=f.verticalFovDegrees;h.nearPlane=f.nearPlane;h.farPlane=f.farPlane;h.timeOfDayHours=f.timeOfDayHours;
    h.fogStart=f.fogStart;h.fogEnd=f.fogEnd;h.rainIntensity=f.rainIntensity;h.snowIntensity=f.snowIntensity;h.stormIntensity=f.stormIntensity;h.cloudCover=f.cloudCover;
    // v1.5: the tables go into the slot the current header does not point at (one slot: slot 0, the whole frame under seq).
    const uint32_t slot=slots_>1?(last_.slotIndex+1)%slots_:0u;const uint32_t sb=slot*kSlotBytes;
    h.actorTableOffset=sb+kActorTableOffset;h.boneDataOffset=sb+kBoneDataOffset;h.eventCount=0;h.eventTableOffset=0;
    h.partTableOffset=sb+kPartTableOffset;h.partBytes=kPartBytes;h.minorVersion=kMinorVersion;
    // ---- capacity (v1.5): keep everything when it fits; otherwise whole actors by priority (camera layer, local
    // character / mount, then nearest), each with all its bones and parts. Kept actors keep the client's order.
    const size_t n=f.actors.size();
    partsOf_.assign(n,0);for(const auto& p:f.parts)if(p.actorIndex<n)++partsOf_[p.actorIndex];
    unskinned_.assign(n,0);uint64_t needBones=0,needParts=0;
    for(size_t i=0;i<n;++i){const auto& a=f.actors[i];needParts+=partsOf_[i];
        if(a.boneCount){const size_t first=i<f.boneFirst.size()?f.boneFirst[i]:f.bones.size();if(first+a.boneCount>f.bones.size())unskinned_[i]=1;else needBones+=a.boneCount;}}
    keep_.assign(n,1);uint32_t droppedActors=0,droppedParts=0;
    if(n>kMaxActors||needBones>kMaxBones||needParts>kMaxParts){
        std::fill(keep_.begin(),keep_.end(),uint8_t(0));order_.resize(n);for(size_t i=0;i<n;++i)order_[i]=static_cast<uint32_t>(i);
        const auto rank=[&](uint32_t i){const auto& a=f.actors[i];if(a.reserved&actor_reserved::firstPersonLayer)return 0;
            if(a.kind==actor_kind::localPlayer||(f.localCharacterId&&a.actorId==f.localCharacterId)||(f.localMountId&&a.actorId==f.localMountId))return 1;return 2;};
        const auto dist=[&](uint32_t i){double d=0;for(int k=0;k<3;++k){const double e=f.actors[i].position[k]-f.cameraPosition[k];d+=e*e;}return d;};
        std::stable_sort(order_.begin(),order_.end(),[&](uint32_t x,uint32_t y){const int rx=rank(x),ry=rank(y);if(rx!=ry)return rx<ry;return dist(x)<dist(y);});
        uint32_t ka=0;uint64_t kb=0,kp=0;
        for(const auto i:order_){const auto& a=f.actors[i];const uint64_t b=unskinned_[i]?0:a.boneCount;
            if(ka+1>kMaxActors||kb+b>kMaxBones||kp+partsOf_[i]>kMaxParts)continue;keep_[i]=1;++ka;kb+=b;kp+=partsOf_[i];}
        // A folded attachment whose owner was dropped goes with it (its parts are under the owner).
        owner_.assign(n,0xffffffffu);std::unordered_map<uint64_t,uint32_t> folded;
        for(size_t i=0;i<n;++i)if(f.actors[i].reserved&actor_reserved::partOfParent)folded.emplace(f.actors[i].actorId,static_cast<uint32_t>(i));
        if(!folded.empty())for(const auto& p:f.parts)if(p.actorIndex<n&&p.sourceObjectId)if(const auto it=folded.find(p.sourceObjectId);it!=folded.end())owner_[it->second]=p.actorIndex;
        for(size_t i=0;i<n;++i)if(keep_[i]&&owner_[i]!=0xffffffffu&&!keep_[owner_[i]])keep_[i]=0;
        for(size_t i=0;i<n;++i)if(!keep_[i]){++droppedActors;droppedParts+=partsOf_[i];}
    }
    // W3-F (L3-16): every allocation of the slot pass happens HERE, before the odd increments (a bad_alloc between the odd and
    // the even increment used to leave the slot odd and invert its parity for the rest of the session).
    remap_.assign(n,0xffffffffu);keepBatch_.resize(f.effects.batches.size());keepTracer_.resize(f.effects.tracers.size());
    carried_.clear();carried_.reserve(std::min<size_t>(f.parts.size(),kMaxParts));
    // ---- slot tables
    if(*slotSeqOf(base_,slot)&1)InterlockedIncrement64(slotSeqOf(base_,slot));   // left odd by an interrupted publish: even again first
    if(slots_==1)InterlockedIncrement64(seqOf(base_));   // one slot: the v1.4 law too (whole frame inside the seqlock) for v1.4 readers
    InterlockedIncrement64(slotSeqOf(base_,slot));         // slot odd: writing (full barrier)
    auto* table=reinterpret_cast<Actor*>(base_+sb+kActorTableOffset);auto* bones=reinterpret_cast<Bone*>(base_+sb+kBoneDataOffset);
    const bool actorExtras=f.actorExtras.size()==n;auto* ax=reinterpret_cast<ActorExtra*>(base_+sb+kActorExtraOffset);
    uint32_t count=0,usedBones=0;
    for(size_t i=0;i<n;++i){if(!keep_[i])continue;
        Actor a=f.actors[i];
        if(a.boneCount){
            const size_t first=i<f.boneFirst.size()?f.boneFirst[i]:f.bones.size();
            if(unskinned_[i]||usedBones+a.boneCount>kMaxBones){a.boneCount=0;a.boneOffset=0;a.flags&=~actor_flags::skinned;unskinned_[i]=1;}
            else{std::memcpy(bones+usedBones,f.bones.data()+first,sizeof(Bone)*a.boneCount);a.boneOffset=sb+kBoneDataOffset+usedBones*kBoneBytes;usedBones+=a.boneCount;}
        }else a.boneOffset=0;
        a.modelName[sizeof a.modelName-1]=0;if(a.reserved&actor_reserved::firstPersonLayer)++h.cameraLayerActors;
        if(actorExtras){ActorExtra x=f.actorExtras[i];x.actorId=a.actorId;ax[count]=x;}
        remap_[i]=count;table[count++]=a;
    }
    h.cameraLayerNear=f.cameraLayerNear;h.viewFlags=f.viewFlags;   // v1.4
    auto* parts=reinterpret_cast<Part*>(base_+sb+kPartTableOffset);uint32_t partCount=0;
    const bool partExtras=f.partExtras.size()==f.parts.size();auto* px=reinterpret_cast<PartExtra*>(base_+sb+kPartExtraOffset);
    // v1.7 material shader table: names (at most kMaxMaterialShaderNames; later indices become "none"), one row per written part.
    const bool shaderRows=!f.parts.empty()&&f.partMaterialShaders.size()==f.parts.size()*size_t(kMaterialShaderSlots);
    const uint32_t shaderNames=shaderRows?static_cast<uint32_t>(std::min<size_t>(f.materialShaderNames.size(),kMaxMaterialShaderNames)):0u;
    uint8_t* const shaderBase=base_+sb+kMaterialShaderOffset;auto* const shaderRowsOut=reinterpret_cast<uint16_t*>(shaderBase+kMaterialShaderRowsOffset);
    for(uint32_t i=0;i<shaderNames;++i){char* out=reinterpret_cast<char*>(shaderBase)+size_t(i)*kMaterialShaderNameBytes;const auto& name=f.materialShaderNames[i];
        std::memset(out,0,kMaterialShaderNameBytes);std::memcpy(out,name.data(),std::min<size_t>(name.size(),kMaterialShaderNameBytes-1));}
    for(size_t k=0;k<f.parts.size();++k){const auto& source=f.parts[k];if(source.actorIndex>=n||remap_[source.actorIndex]==0xffffffffu)continue;
        if(partCount>=kMaxParts){++droppedParts;continue;}
        Part p=source;p.actorIndex=remap_[source.actorIndex];p.actorId=table[p.actorIndex].actorId;p.textureCount=std::min(p.textureCount,kMaxPartTextures);p.meshName[sizeof p.meshName-1]=0;p.shaderName[sizeof p.shaderName-1]=0;
        if(unskinned_[source.actorIndex])p.flags&=~part_flags::skinned;   // owner's bones were not written: no skinned binding
        for(auto& t:p.textures)t.name[sizeof t.name-1]=0;
        if(partExtras){PartExtra x=f.partExtras[k];x.materialStateCount=std::min(x.materialStateCount,kMaxPartMaterialStates);for(auto& s:x.materialShaders)s[sizeof s-1]=0;px[partCount]=x;}
        if(shaderRows){uint16_t* row=shaderRowsOut+size_t(partCount)*kMaterialShaderSlots;const uint16_t* in=f.partMaterialShaders.data()+k*kMaterialShaderSlots;
            for(uint32_t m=0;m<kMaterialShaderSlots;++m)row[m]=in[m]<shaderNames?in[m]:kMaterialShaderNone;}
        parts[partCount++]=p;}
    // partOfParent only when a written part carries the object (else Unity would draw it nowhere): v1.5.
    // W3-F (L3-09): one sorted list of the written parts' source objects (was a scan of every part per folded actor).
    bool anyFolded=false;for(uint32_t i=0;i<count&&!anyFolded;++i)anyFolded=(table[i].reserved&actor_reserved::partOfParent)!=0;
    if(anyFolded){for(uint32_t k=0;k<partCount;++k)if(parts[k].sourceObjectId)carried_.push_back(parts[k].sourceObjectId);   // capacity reserved above
        std::sort(carried_.begin(),carried_.end());
        for(uint32_t i=0;i<count;++i)if((table[i].reserved&actor_reserved::partOfParent)&&!std::binary_search(carried_.begin(),carried_.end(),table[i].actorId))
            table[i].reserved&=~actor_reserved::partOfParent;}
    h.actorCount=count;h.boneDataBytesUsed=usedBones*kBoneBytes;h.partCount=partCount;
    if(!f.effects.empty()){const auto bytes=writeEffects(base_+sb+kEffectsOffset,f.effects,sb+kEffectsOffset,keepBatch_,keepTracer_);h.eventCount=bytes;h.eventTableOffset=sb+kEffectsOffset;}   // v1.3
    {const uint32_t np=static_cast<uint32_t>(std::min<size_t>(f.planets.size(),kMaxPlanets));   // round 2 sky planets (inside the slot window)
        if(np){std::memcpy(base_+sb+kPlanetTableOffset,f.planets.data(),size_t(np)*kPlanetBytes);h.planetCount=np;h.planetTableOffset=sb+kPlanetTableOffset;h.planetEntryBytes=kPlanetBytes;}}
    if(actorExtras&&count){h.actorExtraOffset=sb+kActorExtraOffset;h.actorExtraBytes=kActorExtraBytes;}
    if(partExtras&&partCount){h.partExtraOffset=sb+kPartExtraOffset;h.partExtraBytes=kPartExtraBytes;}
    if(shaderRows&&partCount){h.materialShaderOffset=sb+kMaterialShaderOffset;h.materialShaderNameCount=static_cast<uint16_t>(shaderNames);h.materialShaderSlots=static_cast<uint16_t>(kMaterialShaderSlots);}   // v1.7
    h.waterSurfaceY=f.waterSurfaceY;h.waterFlags=f.waterFlags;h.localCharacterId=f.localCharacterId;h.localMountId=f.localMountId;
    h.oceanMode=f.oceanMode;h.oceanSeed=f.oceanSeed;h.oceanScale=f.oceanScale;h.oceanFlags=f.oceanFlags;h.oceanWaveTime=f.oceanWaveTime;   // v1.6
    h.droppedActors=droppedActors;h.droppedParts=droppedParts;h.slotIndex=slot;
    stampCommon(h);stampUi(h);
    MemoryBarrier();h.slotSeq=static_cast<uint64_t>(InterlockedIncrement64(slotSeqOf(base_,slot)));   // slot even: complete
    if(slots_>1)InterlockedIncrement64(seqOf(base_));   // header-only seqlock window
    writeHeader(base_,h);last_=h;lastFlags_=h.flags;MemoryBarrier();InterlockedIncrement64(seqOf(base_));   // even: frame complete
}
void MirrorWriter::publishFlags(uint32_t flags){
    if(!base_)return;Header h=last_;h.flags=flags;h.frameIndex=last_.frameIndex+1;stampCommon(h);stampUi(h);
    InterlockedIncrement64(seqOf(base_));writeHeader(base_,h);last_=h;lastFlags_=flags;MemoryBarrier();InterlockedIncrement64(seqOf(base_));
}
// v1.2: UI fields + flags (nothing when no UI is shared, so a v1.1-style header keeps 256..359 zero).
void MirrorWriter::stampUi(Header& h)const{
    if(ui_.mode==ui_mode::none){h.uiTextureCount=0;return;}
    h.uiMode=ui_.mode;h.uiWidth=ui_.width;h.uiHeight=ui_.height;h.uiFormat=ui_.format;h.uiFrameIndex=uiFrame_;h.uiAlphaMode=ui_.alphaMode;h.uiFlags=ui_.flags;
    h.uiPitch=ui_.pitch;h.uiProcessId=GetCurrentProcessId();setFixedString(h.uiName,ui_.name);
    h.uiTextureCount=ui_.mode==ui_mode::sharedTexture?std::max(ui_.textureCount,1u):0u;h.uiGeneration=ui_.generation;   // v1.5
    h.flags|=header_flags::uiTexture;if(ui_.flags&ui_flags::mirrorOnly)h.flags|=header_flags::mirrorOnly;
}
void MirrorWriter::setUi(const UiInfo& ui){ui_=ui;if(ui_.mode==ui_mode::none){ui_=UiInfo{};Header h=last_;std::memset(reinterpret_cast<uint8_t*>(&h)+offsetof(Header,uiMode),0,offsetof(Header,cameraLayerNear)-offsetof(Header,uiMode));
        h.uiTextureCount=0;h.uiGeneration=0;h.flags&=~(header_flags::uiTexture|header_flags::mirrorOnly);last_=h;}}
std::string MirrorWriter::openUiBlock(uint32_t width,uint32_t height,const wchar_t* name){
    if(uiBase_){UnmapViewOfFile(uiBase_);uiBase_=nullptr;}if(uiMapping_){CloseHandle(static_cast<HANDLE>(uiMapping_));uiMapping_=nullptr;}
    if(!width||!height||width>16384||height>16384)return "bad UI size";
    const uint64_t slot=((uint64_t(width)*height*4+4095)/4096)*4096,total=kUiBlockHeader+slot*kUiSlots;
    HANDLE h=CreateFileMappingW(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,static_cast<DWORD>(total>>32),static_cast<DWORD>(total),name);
    if(!h)return "CreateFileMappingW (UI) failed ("+std::to_string(GetLastError())+")";
    // An existing block (a reader still holds it) is reused when it is large enough; MapViewOfFile fails otherwise.
    void* view=MapViewOfFile(h,FILE_MAP_ALL_ACCESS,0,0,static_cast<SIZE_T>(total));
    if(!view){const auto e=GetLastError();CloseHandle(h);return "MapViewOfFile (UI) failed ("+std::to_string(e)+"): an existing smaller block?";}
    uiMapping_=h;uiBase_=static_cast<uint8_t*>(view);
    auto* bh=reinterpret_cast<UiBlockHeader*>(uiBase_);
    bh->latestSlot=0xffffffffu;bh->width=width;bh->height=height;bh->pitch=width*4;bh->format=kUiFormatBgra8;bh->slotCount=kUiSlots;bh->slotBytes=static_cast<uint32_t>(slot);
    bh->alphaMode=kUiAlphaPremultiplied;bh->version=1;MemoryBarrier();bh->magic=kUiBlockMagic;
    return "";
}
void MirrorWriter::publishUi(const uint8_t* bgra){
    if(!base_||ui_.mode==ui_mode::none)return;
    ++uiFrame_;
    if(ui_.mode==ui_mode::cpu&&uiBase_&&bgra){
        auto* bh=reinterpret_cast<UiBlockHeader*>(uiBase_);
        const uint32_t slot=bh->latestSlot>=kUiSlots?0:(bh->latestSlot+1)%kUiSlots;
        auto* sh=reinterpret_cast<UiSlotHeader*>(uiBase_+kUiSlotHeader+slot*kUiSlotHeaderBytes);
        auto* seq=reinterpret_cast<volatile LONG64*>(&sh->seq);
        if(InterlockedIncrement64(seq)%2==0)InterlockedIncrement64(seq);   // odd: writing
        std::memcpy(uiBase_+kUiBlockHeader+size_t(slot)*bh->slotBytes,bgra,size_t(bh->pitch)*bh->height);sh->uiFrameIndex=uiFrame_;
        MemoryBarrier();InterlockedIncrement64(seq);   // even: complete
        InterlockedExchange(reinterpret_cast<volatile LONG*>(&bh->latestSlot),static_cast<LONG>(slot));
    }
    InterlockedExchange64(uiLiveOf(base_),static_cast<LONG64>(uiFrame_));   // v1.5: outside the world seqlock
}
bool readUiBlock(const uint8_t* block,UiBlockHeader& header,std::vector<uint8_t>& bgra,uint64_t& uiFrameIndex){
    if(!block)return false;std::memcpy(&header,block,sizeof header);MemoryBarrier();
    if(header.magic!=kUiBlockMagic||header.latestSlot>=kUiSlots||header.slotCount!=kUiSlots||uint64_t(header.pitch)*header.height>header.slotBytes)return false;
    const auto* sh=reinterpret_cast<const UiSlotHeader*>(block+kUiSlotHeader+header.latestSlot*kUiSlotHeaderBytes);
    const auto* seq=reinterpret_cast<const volatile LONG64*>(&sh->seq);
    const LONG64 before=*seq;MemoryBarrier();if(before&1)return false;
    bgra.resize(size_t(header.pitch)*header.height);std::memcpy(bgra.data(),block+kUiBlockHeader+size_t(header.latestSlot)*header.slotBytes,bgra.size());
    uiFrameIndex=sh->uiFrameIndex;MemoryBarrier();return *seq==before;
}
void MirrorWriter::syncChildWindows(uint64_t hwnd){
    HWND host=reinterpret_cast<HWND>(hwnd);RECT rc{};if(!host||!GetClientRect(host,&rc))return;
    const uint32_t w=static_cast<uint32_t>(std::max<LONG>(rc.right-rc.left,0)),h=static_cast<uint32_t>(std::max<LONG>(rc.bottom-rc.top,0));
    const bool changed=w!=windowW_||h!=windowH_;windowW_=w;windowH_=h;
    const uint64_t now=GetTickCount64();if(!changed&&now-childSyncAt_<250)return;childSyncAt_=now;
    if(!w||!h)return;   // minimised: leave the children alone
    struct Ctx {HWND host;LONG w,h;DWORD self;} ctx{host,static_cast<LONG>(w),static_cast<LONG>(h),GetCurrentProcessId()};
    EnumChildWindows(host,[](HWND child,LPARAM p)->BOOL{const auto& c=*reinterpret_cast<const Ctx*>(p);
        if(GetParent(child)!=c.host)return TRUE;DWORD pid=0;GetWindowThreadProcessId(child,&pid);if(pid==c.self)return TRUE;
        RECT r{};if(!GetWindowRect(child,&r))return TRUE;POINT tl{r.left,r.top};ScreenToClient(c.host,&tl);
        if(tl.x!=0||tl.y!=0||r.right-r.left!=c.w||r.bottom-r.top!=c.h)
            SetWindowPos(child,nullptr,0,0,c.w,c.h,SWP_NOACTIVATE|SWP_NOZORDER|SWP_NOOWNERZORDER|SWP_ASYNCWINDOWPOS);
        return TRUE;},reinterpret_cast<LPARAM>(&ctx));
}
void MirrorWriter::close(){
    if(uiBase_){UnmapViewOfFile(uiBase_);uiBase_=nullptr;}if(uiMapping_){CloseHandle(static_cast<HANDLE>(uiMapping_));uiMapping_=nullptr;}
    if(base_){UnmapViewOfFile(base_);base_=nullptr;}
    if(mapping_){CloseHandle(static_cast<HANDLE>(mapping_));mapping_=nullptr;}
}
std::string MirrorWriter::launchPlayer(const std::wstring& exe,uint64_t hwnd,uint32_t width,uint32_t height,const std::wstring& extraArgs){
    stopPlayer();
    // W3-F (L3-06): the request is kept even when this launch fails (playerWanted): the client then draws the world itself and
    // the watchdog retries with these arguments instead of leaving mirror-only on a black frame.
    if(&exe!=&playerExe_)playerExe_=exe;if(&extraArgs!=&playerArgs_)playerArgs_=extraArgs;playerHwnd_=hwnd;playerW_=width;playerH_=height;
    if(GetFileAttributesW(exe.c_str())==INVALID_FILE_ATTRIBUTES)return "Unity player not found";
    HANDLE job=CreateJobObjectW(nullptr,nullptr);
    if(job){JOBOBJECT_EXTENDED_LIMIT_INFORMATION info{};info.BasicLimitInformation.LimitFlags=JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        if(!SetInformationJobObject(job,JobObjectExtendedLimitInformation,&info,sizeof info)){CloseHandle(job);job=nullptr;}}
    std::wstring cmd=L"\""+exe+L"\" -parentHWND "+std::to_wstring(hwnd)+L" delayed -screen-width "+std::to_wstring(width)+L" -screen-height "+std::to_wstring(height);
    if(!extraArgs.empty())cmd+=L" "+extraArgs;
    std::wstring dir=exe;const auto slash=dir.find_last_of(L"\\/");dir=slash==std::wstring::npos?std::wstring():dir.substr(0,slash);
    STARTUPINFOW si{};si.cb=sizeof si;si.dwFlags=STARTF_USESHOWWINDOW;si.wShowWindow=SW_SHOWNOACTIVATE;
    PROCESS_INFORMATION pi{};std::vector<wchar_t> line(cmd.begin(),cmd.end());line.push_back(0);
    if(!CreateProcessW(exe.c_str(),line.data(),nullptr,nullptr,FALSE,CREATE_SUSPENDED,nullptr,dir.empty()?nullptr:dir.c_str(),&si,&pi)){
        const auto e=GetLastError();if(job)CloseHandle(job);return "CreateProcessW failed ("+std::to_string(e)+")";}
    if(job&&!AssignProcessToJobObject(job,pi.hProcess)){CloseHandle(job);job=nullptr;}
    ResumeThread(pi.hThread);CloseHandle(pi.hThread);
    process_=pi.hProcess;job_=job;
    return "";
}
uint32_t MirrorWriter::playerProcessId()const{return process_?GetProcessId(static_cast<HANDLE>(process_)):0u;}
uint32_t MirrorWriter::playerExitCode()const{DWORD code=STILL_ACTIVE;if(process_&&!GetExitCodeProcess(static_cast<HANDLE>(process_),&code))code=STILL_ACTIVE;return code;}
std::string MirrorWriter::relaunchPlayer(uint32_t width,uint32_t height){
    if(playerExe_.empty())return "no player was launched";
    const std::wstring exe=playerExe_,args=playerArgs_;
    return launchPlayer(exe,playerHwnd_,width?width:playerW_,height?height:playerH_,args);
}
namespace {
struct ForeignCtx {HWND host;DWORD self;bool show,touch;uint32_t count;};
BOOL CALLBACK foreignChild(HWND child,LPARAM p){auto& c=*reinterpret_cast<ForeignCtx*>(p);
    if(GetParent(child)!=c.host)return TRUE;DWORD pid=0;GetWindowThreadProcessId(child,&pid);if(!pid||pid==c.self)return TRUE;
    ++c.count;   // SetWindowPos, not ShowWindowAsync: the first ShowWindow of a started process may be replaced by its STARTUPINFO show mode
    if(c.touch)SetWindowPos(child,nullptr,0,0,0,0,SWP_NOMOVE|SWP_NOSIZE|SWP_NOZORDER|SWP_NOOWNERZORDER|SWP_NOACTIVATE|SWP_ASYNCWINDOWPOS|(c.show?SWP_SHOWWINDOW:SWP_HIDEWINDOW));return TRUE;}
}
uint32_t MirrorWriter::setForeignChildrenVisible(uint64_t hwnd,bool visible){
    HWND host=reinterpret_cast<HWND>(hwnd);if(!host||!IsWindow(host))return 0;
    ForeignCtx c{host,GetCurrentProcessId(),visible,true,0};EnumChildWindows(host,foreignChild,reinterpret_cast<LPARAM>(&c));return c.count;
}
bool MirrorWriter::hasForeignChild(uint64_t hwnd){
    HWND host=reinterpret_cast<HWND>(hwnd);if(!host||!IsWindow(host))return false;
    ForeignCtx c{host,GetCurrentProcessId(),false,false,0};EnumChildWindows(host,foreignChild,reinterpret_cast<LPARAM>(&c));return c.count>0;
}
bool MirrorWriter::playerRunning()const{return process_&&WaitForSingleObject(static_cast<HANDLE>(process_),0)==WAIT_TIMEOUT;}
void MirrorWriter::stopPlayer(uint32_t waitMs){
    if(process_){if(WaitForSingleObject(static_cast<HANDLE>(process_),waitMs)==WAIT_TIMEOUT)TerminateProcess(static_cast<HANDLE>(process_),0);CloseHandle(static_cast<HANDLE>(process_));process_=nullptr;}
    if(job_){CloseHandle(static_cast<HANDLE>(job_));job_=nullptr;}
}

bool readSnapshot(const uint8_t* block,Snapshot& out,size_t blockBytes,void (*midCopy)(void*),void* midCopyArg){
    if(!block)return false;
    const LONG64 before=*seqOf(block);MemoryBarrier();
    if(before&1)return false;
    Snapshot s;std::memcpy(&s.header,block,sizeof(Header));
    const auto& h=s.header;
    bool ok=h.magic==kMagic&&h.version==kVersion&&h.headerBytes==kHeaderBytes&&h.totalBytes==kTotalBytes;
    // v1.5: header-only seqlock + per-slot sequence; older blocks: the whole copy inside the seqlock.
    const bool slotted=ok&&h.minorVersion>=5&&h.slotCount>=1;
    uint64_t lo=0,hi=std::min<uint64_t>(kTotalBytes,blockBytes);
    if(slotted){MemoryBarrier();if(*seqOf(block)!=before)return false;   // header torn
        ok=h.slotBytes==kSlotBytes&&h.slotIndex<h.slotCount&&uint64_t(h.slotCount)*h.slotBytes<=h.mappingBytes;
        if(ok){lo=uint64_t(h.slotIndex)*h.slotBytes;hi=lo+h.slotBytes;ok=hi<=blockBytes;}   // a smaller view only sees the slots inside it
        if(ok){
            const LONG64 live=*slotSeqOf(block,h.slotIndex);MemoryBarrier();if(static_cast<uint64_t>(live)!=h.slotSeq||(live&1))return false;}}   // slot reused since this header
    const auto inside=[&](uint64_t offset,uint64_t bytes){return offset>=lo+kHeaderBytes&&offset+bytes<=hi;};
    if(ok&&h.actorCount){
        ok=h.actorCount<=kMaxActors&&inside(h.actorTableOffset,uint64_t(h.actorCount)*kActorBytes)&&uint64_t(h.actorTableOffset)+uint64_t(h.actorCount)*kActorBytes<=h.boneDataOffset;
        if(ok){s.actors.resize(h.actorCount);std::memcpy(s.actors.data(),block+h.actorTableOffset,sizeof(Actor)*h.actorCount);}
    }
    if(midCopy)midCopy(midCopyArg);
    if(ok&&h.boneDataBytesUsed){
        ok=h.boneDataBytesUsed%kBoneBytes==0&&inside(h.boneDataOffset,h.boneDataBytesUsed);
        if(ok){s.bones.resize(h.boneDataBytesUsed/kBoneBytes);std::memcpy(s.bones.data(),block+h.boneDataOffset,h.boneDataBytesUsed);}
    }
    if(ok&&h.partCount){   // v1.1 parts (a v1.0 block has partCount 0)
        ok=h.partBytes==kPartBytes&&inside(h.partTableOffset,uint64_t(h.partCount)*kPartBytes)
            &&(h.boneDataBytesUsed==0||uint64_t(h.boneDataOffset)+h.boneDataBytesUsed<=h.partTableOffset);
        if(ok){s.parts.resize(h.partCount);std::memcpy(s.parts.data(),block+h.partTableOffset,sizeof(Part)*h.partCount);}
    }
    if(ok&&slotted&&h.actorExtraOffset&&h.actorCount){   // v1.5 extras
        ok=h.actorExtraBytes==kActorExtraBytes&&inside(h.actorExtraOffset,uint64_t(h.actorCount)*kActorExtraBytes);
        if(ok){s.actorExtras.resize(h.actorCount);std::memcpy(s.actorExtras.data(),block+h.actorExtraOffset,sizeof(ActorExtra)*h.actorCount);}}
    if(ok&&slotted&&h.partExtraOffset&&h.partCount){
        ok=h.partExtraBytes==kPartExtraBytes&&inside(h.partExtraOffset,uint64_t(h.partCount)*kPartExtraBytes);
        if(ok){s.partExtras.resize(h.partCount);std::memcpy(s.partExtras.data(),block+h.partExtraOffset,sizeof(PartExtra)*h.partCount);}}
    if(ok&&slotted&&h.minorVersion>=7&&h.materialShaderOffset&&h.partCount){   // v1.7 material shader table
        ok=h.materialShaderSlots==kMaterialShaderSlots&&h.materialShaderNameCount<=kMaxMaterialShaderNames
            &&inside(h.materialShaderOffset,uint64_t(kMaterialShaderRowsOffset)+uint64_t(h.partCount)*kMaterialShaderRowBytes);
        if(ok){s.materialShaderNames.resize(h.materialShaderNameCount);
            for(uint32_t i=0;i<h.materialShaderNameCount;++i){const char* n=reinterpret_cast<const char*>(block+h.materialShaderOffset)+size_t(i)*kMaterialShaderNameBytes;
                s.materialShaderNames[i].assign(n,strnlen(n,kMaterialShaderNameBytes));}
            s.partMaterialShaders.resize(size_t(h.partCount)*kMaterialShaderSlots);
            std::memcpy(s.partMaterialShaders.data(),block+h.materialShaderOffset+kMaterialShaderRowsOffset,size_t(h.partCount)*kMaterialShaderRowBytes);}}
    if(ok&&slotted&&h.planetCount){   // round 2 sky planets
        ok=h.planetCount<=kMaxPlanets&&h.planetEntryBytes==kPlanetBytes&&inside(h.planetTableOffset,uint64_t(h.planetCount)*kPlanetBytes);
        if(ok){s.planets.resize(h.planetCount);std::memcpy(s.planets.data(),block+h.planetTableOffset,sizeof(Planet)*h.planetCount);}}
    if(ok&&h.eventCount&&h.eventTableOffset){   // v1.3 effects block
        ok=h.eventCount>=kEffectsHeaderBytes&&inside(h.eventTableOffset,h.eventCount);
        if(ok){std::memcpy(&s.effects,block+h.eventTableOffset,sizeof(EffectsHeader));const auto& e=s.effects;
            const uint64_t end=uint64_t(h.eventTableOffset)+h.eventCount;
            const auto table=[&](uint32_t offset,uint32_t count,uint32_t bytes,auto& v){if(!ok)return;if(!count){v.clear();return;}
                if(offset<h.eventTableOffset||uint64_t(offset)+uint64_t(count)*bytes>end){ok=false;return;}v.resize(count);std::memcpy(v.data(),block+offset,size_t(count)*bytes);};
            ok=e.magic==kEffectsMagic&&e.version==kEffectsVersion&&e.bytesUsed==h.eventCount;auto& r=s.effectRecords;r.flags=e.flags;
            table(e.batchOffset,e.batchCount,kEffectBatchBytes,r.batches);table(e.particleOffset,e.particleCount,kEffectParticleBytes,r.particles);
            table(e.lightOffset,e.lightCount,kEffectLightBytes,r.lights);table(e.tracerOffset,e.tracerCount,kEffectTracerBytes,r.tracers);
            table(e.tracerVertexOffset,e.tracerVertexCount,kEffectTracerVertexBytes,r.tracerVertices);table(e.decalOffset,e.decalCount,kEffectDecalBytes,r.decals);}
    }
    MemoryBarrier();
    if(!ok)return false;
    if(slotted){if(static_cast<uint64_t>(*slotSeqOf(block,h.slotIndex))!=h.slotSeq)return false;}   // slot rewritten during the copy
    else if(*seqOf(block)!=before)return false;
    s.header.seq=static_cast<uint64_t>(before);out=std::move(s);return true;
}
MirrorReader::~MirrorReader(){close();}
bool MirrorReader::open(const wchar_t* name){
    close();HANDLE h=OpenFileMappingW(FILE_MAP_READ,FALSE,name);if(!h)return false;
    const void* view=MapViewOfFile(h,FILE_MAP_READ,0,0,0);if(!view){CloseHandle(h);return false;}
    MEMORY_BASIC_INFORMATION info{};size_={};if(VirtualQuery(view,&info,sizeof info))size_=info.RegionSize;
    mapping_=h;base_=static_cast<const uint8_t*>(view);return true;
}
void MirrorReader::close(){
    if(base_){UnmapViewOfFile(base_);base_=nullptr;}
    if(mapping_){CloseHandle(static_cast<HANDLE>(mapping_));mapping_=nullptr;}
    size_=0;
}
}
