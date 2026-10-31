#pragma once
// Audit 3 L3-11 (W3-C): terrain tile residency for the client renderers (D3D9 world_renderer_d3d9.cpp, DX11
// world_stream11.cpp TerrainWorld). Visual only; gameplay/collision terrain is separate (world_collision.hpp).
//
// Previous law (kept as the default, "legacy"): a tile mesh is evicted when frameIndex - lastVisibleFrame > 3 and
// re-read + parsed + uploaded synchronously on the render thread when it is visible again. At 400 fps 4 frames are 10 ms,
// so a fast camera turn dropped every tile behind the camera and re-read each returning tile (1.97 MB average, 3.94 MB
// max .ter) inside one frame.
//
// Client law ("time", terrainResidencyFromEnvironment): a tile is kept while it was visible within `unseenSeconds`
// (and the legacy frame rule also allows the eviction), or while it lies within `prefetchRadius` of the eye; over the
// byte budget the longest-unseen tiles go first (the visible set of the frame is never evicted). Tiles within the
// prefetch radius are read and prepared on one worker thread (nearest first) and adopted at most `adoptPerFrame` per
// frame (GPU upload stays on the render thread). A visible tile that is not resident yet is loaded synchronously when
// it is inside the prefetch radius (never a hole near the player: the frame waits, as before) and otherwise requested
// from the worker and skipped for the frames until it is ready (a far tile appears a few frames late, inside the fog).
//
// Environment (clients only): DF64_TERRAIN_RESIDENCY=legacy|time (default time), DF64_TERRAIN_UNSEEN_S (2),
// DF64_TERRAIN_BUDGET_MB (512, 0 = no budget), DF64_TERRAIN_ASYNC=0|1 (1), DF64_TERRAIN_PREFETCH_M (640: the level
// page LoadSphere 575 m x 1.1, world_level_streamer.hpp).
#include "terrain.hpp"
#include "render_assets.hpp"
#include "asset_io.hpp"
#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdlib>
#include <deque>
#include <filesystem>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <set>
#include <string>
#include <thread>
#include <vector>
namespace df64 {
struct TerrainResidencyOptions {
    bool timeBased=false;          // false = the legacy frame rule only
    uint64_t unseenFrames=3;       // legacy: evict when frame - lastVisible > unseenFrames
    double unseenSeconds=2.0;
    uint64_t budgetBytes=0;        // 0 = no budget
    bool asyncLoad=false;
    float prefetchRadius=0;        // metres (XZ distance eye -> tile box); 0 = no prefetch, every load synchronous
    size_t adoptPerFrame=2;
};
inline TerrainResidencyOptions terrainResidencyFromEnvironment(){
    const auto get=[](const char* name)->std::optional<std::string>{char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,name)||!v)return std::nullopt;std::string s(v);std::free(v);return s;};
    const auto number=[&](const char* name,double fallback,double lo,double hi){const auto v=get(name);if(!v)return fallback;
        size_t used=0;double d=0;try{d=std::stod(*v,&used);}catch(const std::exception&){used=0;}
        if(used!=v->size()||!(d>=lo&&d<=hi))throw std::runtime_error(std::string("invalid ")+name+" '"+*v+"'");return d;};
    TerrainResidencyOptions o;
    const auto mode=get("DF64_TERRAIN_RESIDENCY");
    if(mode&&*mode!="time"&&*mode!="legacy")throw std::runtime_error("invalid DF64_TERRAIN_RESIDENCY '"+*mode+"' (legacy|time)");
    if(mode&&*mode=="legacy")return o;
    o.timeBased=true;
    o.unseenSeconds=number("DF64_TERRAIN_UNSEEN_S",2.0,0,600);
    o.budgetBytes=static_cast<uint64_t>(number("DF64_TERRAIN_BUDGET_MB",512,0,65536))*1024ull*1024ull;
    o.asyncLoad=number("DF64_TERRAIN_ASYNC",1,0,1)!=0;
    o.prefetchRadius=static_cast<float>(number("DF64_TERRAIN_PREFETCH_M",640,0,20000));
    return o;
}
// Eye position from a row-vector D3D view*projection (perspective): (0,0,1,0) * inverse(VP) = (eye,1) / c.
inline std::optional<std::array<float,3>> eyeFromViewProjection(const std::array<float,16>& vp){
    double m[16];for(int i=0;i<16;++i)m[i]=vp[i];
    double inv[16];
    inv[0]=m[5]*m[10]*m[15]-m[5]*m[11]*m[14]-m[9]*m[6]*m[15]+m[9]*m[7]*m[14]+m[13]*m[6]*m[11]-m[13]*m[7]*m[10];
    inv[4]=-m[4]*m[10]*m[15]+m[4]*m[11]*m[14]+m[8]*m[6]*m[15]-m[8]*m[7]*m[14]-m[12]*m[6]*m[11]+m[12]*m[7]*m[10];
    inv[8]=m[4]*m[9]*m[15]-m[4]*m[11]*m[13]-m[8]*m[5]*m[15]+m[8]*m[7]*m[13]+m[12]*m[5]*m[11]-m[12]*m[7]*m[9];
    inv[12]=-m[4]*m[9]*m[14]+m[4]*m[10]*m[13]+m[8]*m[5]*m[14]-m[8]*m[6]*m[13]-m[12]*m[5]*m[10]+m[12]*m[6]*m[9];
    const double det=m[0]*inv[0]+m[1]*inv[4]+m[2]*inv[8]+m[3]*inv[12];
    if(!(std::fabs(det)>1e-30))return std::nullopt;
    // Row 2 of the inverse (MESA gluInvertMatrix inv[8..11]); the 1/det factor cancels in the w divide.
    const double r0=m[4]*m[9]*m[15]-m[4]*m[11]*m[13]-m[8]*m[5]*m[15]+m[8]*m[7]*m[13]+m[12]*m[5]*m[11]-m[12]*m[7]*m[9];
    const double r1=-m[0]*m[9]*m[15]+m[0]*m[11]*m[13]+m[8]*m[1]*m[15]-m[8]*m[3]*m[13]-m[12]*m[1]*m[11]+m[12]*m[3]*m[9];
    const double r2=m[0]*m[5]*m[15]-m[0]*m[7]*m[13]-m[4]*m[1]*m[15]+m[4]*m[3]*m[13]+m[12]*m[1]*m[7]-m[12]*m[3]*m[5];
    const double r3=-m[0]*m[5]*m[11]+m[0]*m[7]*m[9]+m[4]*m[1]*m[11]-m[4]*m[3]*m[9]-m[8]*m[1]*m[7]+m[8]*m[3]*m[5];
    if(!(std::fabs(r3)>1e-30))return std::nullopt;   // orthographic: no finite eye
    const std::array<float,3> eye{static_cast<float>(r0/r3),static_cast<float>(r1/r3),static_cast<float>(r2/r3)};
    for(float v:eye)if(!std::isfinite(v))return std::nullopt;
    return eye;
}
// XZ distance from a point to a world-space box {minx,miny,minz,maxx,maxy,maxz}.
inline float boxDistanceXZ(const std::array<float,3>& p,const std::array<float,6>& box){
    const float dx=std::max({box[0]-p[0],0.0f,p[0]-box[3]}),dz=std::max({box[2]-p[2],0.0f,p[2]-box[5]});return std::sqrt(dx*dx+dz*dz);}
struct TerrainLoad {std::string mesh;Terrain source;render::MeshData data;uint64_t bytes=0;std::string error;};
inline std::shared_ptr<TerrainLoad> loadTerrainTile(const std::filesystem::path& meshRoot,const std::string& mesh){
    auto l=std::make_shared<TerrainLoad>();l->mesh=mesh;
    try{l->source=readTerrain(readAsset(meshRoot/mesh));l->data=prepareTerrain(l->source);
        l->bytes=l->data.vertices.size()+l->data.indices.size()+l->source.vertices.size()*sizeof(TerrainVertex)+l->source.indices.size()*sizeof(uint32_t);}
    catch(const std::exception& e){l->error=e.what();if(l->error.empty())l->error="terrain load failed";}
    return l;
}
// One worker thread: reads + parses + prepares requested tiles (FIFO; callers request nearest first).
class TerrainLoader {
    std::filesystem::path root_;std::mutex m_;std::condition_variable cv_,done_;std::deque<std::string> queue_;std::set<std::string> queued_;
    std::string busy_;std::map<std::string,std::shared_ptr<TerrainLoad>> ready_;bool stop_=false;std::thread worker_;
    void run(){std::unique_lock<std::mutex> lock(m_);
        for(;;){cv_.wait(lock,[this]{return stop_||!queue_.empty();});if(stop_)return;
            busy_=queue_.front();queue_.pop_front();queued_.erase(busy_);const auto name=busy_;
            lock.unlock();auto l=loadTerrainTile(root_,name);lock.lock();
            ready_[name]=std::move(l);busy_.clear();done_.notify_all();}}
public:
    explicit TerrainLoader(std::filesystem::path meshRoot):root_(std::move(meshRoot)),worker_([this]{run();}){}
    ~TerrainLoader(){{std::lock_guard<std::mutex> g(m_);stop_=true;queue_.clear();}cv_.notify_all();if(worker_.joinable())worker_.join();}
    TerrainLoader(const TerrainLoader&)=delete;TerrainLoader& operator=(const TerrainLoader&)=delete;
    bool request(const std::string& mesh){std::lock_guard<std::mutex> g(m_);if(queued_.count(mesh)||busy_==mesh||ready_.count(mesh))return false;
        queue_.push_back(mesh);queued_.insert(mesh);cv_.notify_one();return true;}
    bool pending(const std::string& mesh){std::lock_guard<std::mutex> g(m_);return queued_.count(mesh)||busy_==mesh||ready_.count(mesh);}
    std::shared_ptr<TerrainLoad> take(const std::string& mesh){std::lock_guard<std::mutex> g(m_);auto it=ready_.find(mesh);if(it==ready_.end())return nullptr;auto l=std::move(it->second);ready_.erase(it);return l;}
    // Ready -> take; on the worker -> wait for it; queued or unknown -> load on the calling thread.
    std::shared_ptr<TerrainLoad> wait(const std::string& mesh){
        {std::unique_lock<std::mutex> lock(m_);
            if(queued_.erase(mesh))queue_.erase(std::remove(queue_.begin(),queue_.end(),mesh),queue_.end());
            done_.wait(lock,[&]{return busy_!=mesh;});
            auto it=ready_.find(mesh);if(it!=ready_.end()){auto l=std::move(it->second);ready_.erase(it);return l;}}
        return loadTerrainTile(root_,mesh);}
    std::vector<std::string> readyNames(){std::lock_guard<std::mutex> g(m_);std::vector<std::string> out;for(const auto& [n,l]:ready_){(void)l;out.push_back(n);}return out;}
    void drop(const std::string& mesh){std::lock_guard<std::mutex> g(m_);ready_.erase(mesh);}
};
struct TerrainResidencyStats {uint64_t syncLoads=0,asyncLoads=0,deferredDraws=0,evictions=0,prefetchRequests=0,failures=0;uint64_t bytes=0,peakBytes=0;size_t resident=0;};
struct TerrainTileRef {const std::string* mesh=nullptr;std::array<float,6> worldBox{};};
// Name-level residency. Callers keep their own data (CPU Terrain / GPU mesh) under the same names:
//   beginFrame -> prefetch (optional) -> visible() for each visible tile -> endFrame() evictions.
class TerrainResidency {
public:
    struct Visible {bool draw=false;std::shared_ptr<TerrainLoad> adopt;};   // adopt: make it resident now (upload), then draw
private:
    struct Entry {uint64_t frame=0;double seen=0;uint64_t bytes=0;};
    std::filesystem::path root_;TerrainResidencyOptions o_;std::unique_ptr<TerrainLoader> loader_;
    std::map<std::string,Entry> entries_;std::set<std::string> failed_;
    uint64_t frame_=0;double now_=0;std::optional<std::array<float,3>> eye_;TerrainResidencyStats stats_;
    static double clock(){return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();}
    void add(const std::shared_ptr<TerrainLoad>& l){auto& e=entries_[l->mesh];stats_.bytes-=e.bytes;e.bytes=l->bytes;e.frame=frame_;e.seen=now_;stats_.bytes+=e.bytes;stats_.peakBytes=std::max(stats_.peakBytes,stats_.bytes);}
    std::shared_ptr<TerrainLoad> checked(std::shared_ptr<TerrainLoad> l){if(l&&!l->error.empty()){++stats_.failures;throw std::runtime_error(l->error);}return l;}
public:
    TerrainResidency(std::filesystem::path meshRoot,TerrainResidencyOptions options={}):root_(std::move(meshRoot)){configure(options);}
    void configure(const TerrainResidencyOptions& o){o_=o;if(o_.asyncLoad&&o_.timeBased){if(!loader_)loader_=std::make_unique<TerrainLoader>(root_);}else loader_.reset();}
    const TerrainResidencyOptions& options()const{return o_;}
    const TerrainResidencyStats& stats()const{return stats_;}
    bool resident(const std::string& mesh)const{return entries_.count(mesh)!=0;}
    void beginFrame(const std::array<float,16>& viewProjection,uint64_t frame){frame_=frame;now_=clock();eye_=o_.timeBased?eyeFromViewProjection(viewProjection):std::nullopt;}
    // Prefetch ring: keeps resident tiles near the eye alive, requests the missing ones (nearest first) and returns the
    // worker results to adopt this frame (at most adoptPerFrame).
    std::vector<std::shared_ptr<TerrainLoad>> prefetch(const std::vector<TerrainTileRef>& tiles){
        std::vector<std::shared_ptr<TerrainLoad>> adopt;if(!o_.timeBased||!eye_||!(o_.prefetchRadius>0))return adopt;
        std::vector<std::pair<float,const std::string*>> wanted;
        for(const auto& t:tiles){const float d=boxDistanceXZ(*eye_,t.worldBox);if(d>o_.prefetchRadius)continue;
            const auto it=entries_.find(*t.mesh);if(it!=entries_.end()){it->second.seen=now_;continue;}
            if(loader_&&!failed_.count(*t.mesh))wanted.push_back({d,t.mesh});}
        if(!loader_)return adopt;
        std::sort(wanted.begin(),wanted.end(),[](const auto& a,const auto& b){return a.first<b.first||(a.first==b.first&&*a.second<*b.second);});
        for(const auto& [d,mesh]:wanted){(void)d;if(loader_->request(*mesh))++stats_.prefetchRequests;}
        for(const auto& [d,mesh]:wanted){(void)d;if(adopt.size()>=o_.adoptPerFrame)break;if(entries_.count(*mesh))continue;auto l=loader_->take(*mesh);if(!l)continue;
            if(!l->error.empty()){failed_.insert(*mesh);++stats_.failures;continue;}   // the visible path retries synchronously (and reports)
            add(l);++stats_.asyncLoads;adopt.push_back(std::move(l));}
        return adopt;
    }
    Visible visible(const std::string& mesh,const std::array<float,6>& worldBox){
        Visible v;auto it=entries_.find(mesh);
        if(it!=entries_.end()){it->second.frame=frame_;it->second.seen=now_;v.draw=true;return v;}
        if(!loader_){v.adopt=checked(loadTerrainTile(root_,mesh));++stats_.syncLoads;}
        else if(auto ready=loader_->take(mesh)){if(!ready->error.empty())ready=loadTerrainTile(root_,mesh);v.adopt=checked(std::move(ready));++stats_.asyncLoads;}
        else if(!eye_||boxDistanceXZ(*eye_,worldBox)<=o_.prefetchRadius||failed_.count(mesh)){v.adopt=checked(loader_->wait(mesh));++stats_.syncLoads;}
        else{if(loader_->request(mesh))++stats_.prefetchRequests;++stats_.deferredDraws;return v;}
        failed_.erase(mesh);add(v.adopt);v.draw=true;return v;
    }
    // The caller could not make an adopted load resident (upload failure): forget it so the next frame retries.
    void forget(const std::string& mesh){const auto it=entries_.find(mesh);if(it==entries_.end())return;stats_.bytes-=it->second.bytes;entries_.erase(it);}
    // Evictions after the draws (names); the visible set of this frame is never evicted.
    std::vector<std::string> endFrame(){
        std::vector<std::string> out;
        const auto drop=[&](std::map<std::string,Entry>::iterator it){out.push_back(it->first);stats_.bytes-=it->second.bytes;++stats_.evictions;return entries_.erase(it);};
        for(auto it=entries_.begin();it!=entries_.end();){const auto& e=it->second;const bool frames=frame_-e.frame>o_.unseenFrames;
            if(o_.timeBased?(frames&&now_-e.seen>o_.unseenSeconds):frames)it=drop(it);else ++it;}
        if(o_.timeBased&&o_.budgetBytes&&stats_.bytes>o_.budgetBytes){
            std::vector<std::pair<double,std::string>> order;for(const auto& [n,e]:entries_)if(e.frame!=frame_)order.push_back({e.seen,n});
            std::sort(order.begin(),order.end());
            for(const auto& [seen,n]:order){(void)seen;if(stats_.bytes<=o_.budgetBytes)break;drop(entries_.find(n));}
        }
        stats_.resident=entries_.size();return out;
    }
    // Test hook: drive the time law without the wall clock.
    void beginFrameAt(const std::array<float,16>& viewProjection,uint64_t frame,double seconds){beginFrame(viewProjection,frame);now_=seconds;}
};
}
