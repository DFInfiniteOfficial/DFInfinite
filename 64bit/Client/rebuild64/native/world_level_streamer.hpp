#pragma once
// World level residency around the camera: the original SFLevelDatabase selection/amortizer
// (world_level_database.hpp) fed by asynchronous, byte-budgeted SFLV page I/O (a port addition: the
// original registers every level with its object table already in memory). See WORLD_STREAMING.md.
#include "world_level_database.hpp"
#include "level.hpp"
#include "asset_io.hpp"
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <fstream>
#include <memory>
#include <mutex>
#include <thread>
namespace df64 {
struct LevelPageHeader {LevelSphere sphere;uint32_t objects=0;uint64_t fileBytes=0;};
// Registration reads only the SFLV header: magic, version 1, LevelBoundingSphere (centre, radius), object count.
inline LevelPageHeader readLevelPageHeader(const std::filesystem::path& file){
    const auto p=isolatedPath(file);LevelPageHeader h;h.fileBytes=std::filesystem::file_size(p);
    std::ifstream f(p,std::ios::binary);uint8_t raw[28]{};
    if(!f || !f.read(reinterpret_cast<char*>(raw),sizeof(raw)))throw std::runtime_error("cannot read level header");
    const Bytes header(raw,raw+sizeof(raw));BinaryReader r(header);   // BinaryReader keeps a reference: the bytes must outlive it
    if(r.u32()!=0x564c4653 || r.u32()!=1)throw std::runtime_error("unsupported SFLV header/version");
    for(auto& v:h.sphere.center)v=r.f32();h.sphere.radius=r.f32();h.objects=r.u32();
    if(uint64_t(h.objects)*37+28>h.fileBytes)throw std::runtime_error("level object count exceeds file");
    return h;
}
// Measured CPU bytes of a parsed page (container capacities, not file size).
inline size_t levelPageBytes(const Level& l){
    return sizeof(Level)+l.objects.capacity()*sizeof(LevelObject)+l.slots.capacity()*sizeof(l.slots[0])+l.nodes.capacity()*sizeof(AabbNode)+l.items.capacity()*sizeof(uint32_t);
}
class AsyncLevelPageLoader {
public:
    using Page=std::shared_ptr<const Level>;
private:
    struct Result {Page page;size_t bytes=0;std::string error;bool transient=false;};   // transient: the file read failed, not the parse
    struct Retry {unsigned attempts=0;std::chrono::steady_clock::time_point notBefore{};};
    static constexpr unsigned kMaxReadRetries=4;   // backoff 250, 500, 1000, 2000 ms, then the page counts as failed
    struct Resident {Page page;size_t bytes=0;uint64_t used=0;};
    const std::filesystem::path root_;
    std::mutex mutex_;std::condition_variable wake_,finished_;
    std::deque<std::string> queue_;std::set<std::string> inFlight_;std::map<std::string,Result> done_;bool stop_=false;
    // Main-thread state.
    std::map<std::string,Resident> resident_;std::map<std::string,std::string> failed_;std::map<std::string,Retry> retries_;size_t residentBytes_=0,peakBytes_=0;
    size_t loads_=0,evictions_=0;uint64_t clock_=0;
    std::thread worker_;
    void work(){
        for(;;){std::string name;
            {std::unique_lock<std::mutex> lock(mutex_);wake_.wait(lock,[&]{return stop_||!queue_.empty();});if(stop_)return;name=queue_.front();queue_.pop_front();}
            Result result;
            // A failed read (file briefly locked by a patcher/scanner, sharing violation) is retried with a bounded backoff;
            // a page whose bytes do not parse is a permanent failure as before.
            Bytes bytes;bool read=false;
            try{bytes=readAsset(root_/name);read=true;}
            catch(const std::exception& e){result.error=e.what();result.transient=true;}
            catch(...){result.error="unknown level page read failure";result.transient=true;}
            if(read)try{auto level=std::make_shared<Level>(readLevel(bytes));result.bytes=levelPageBytes(*level);result.page=std::move(level);}
            catch(const std::exception& e){result.error=e.what();}
            catch(...){result.error="unknown level page failure";}
            {std::lock_guard<std::mutex> lock(mutex_);inFlight_.erase(name);done_[name]=std::move(result);}
            finished_.notify_all();
        }
    }
public:
    explicit AsyncLevelPageLoader(std::filesystem::path root):root_(std::move(root)){worker_=std::thread([this]{work();});}
    ~AsyncLevelPageLoader(){{std::lock_guard<std::mutex> lock(mutex_);stop_=true;queue_.clear();}wake_.notify_all();if(worker_.joinable())worker_.join();}
    AsyncLevelPageLoader(const AsyncLevelPageLoader&)=delete;AsyncLevelPageLoader& operator=(const AsyncLevelPageLoader&)=delete;
    // Non-blocking. Resident, failed and in-flight pages are not requested again; a page waiting out a read-retry
    // backoff is requested again once the backoff has passed.
    void request(const std::string& name){
        if(resident_.count(name)||failed_.count(name))return;
        if(const auto r=retries_.find(name);r!=retries_.end() && std::chrono::steady_clock::now()<r->second.notBefore)return;
        {std::lock_guard<std::mutex> lock(mutex_);if(inFlight_.count(name)||done_.count(name))return;inFlight_.insert(name);queue_.push_back(name);}
        wake_.notify_one();
    }
    // Commit finished jobs on the caller's thread. Returns newly failed page names with their errors.
    std::vector<std::pair<std::string,std::string>> collect(){
        std::map<std::string,Result> finished;{std::lock_guard<std::mutex> lock(mutex_);finished.swap(done_);}
        std::vector<std::pair<std::string,std::string>> errors;
        for(auto& [name,result]:finished){
            if(!result.page){
                if(result.transient){auto& r=retries_[name];
                    if(r.attempts<kMaxReadRetries){const auto delay=std::chrono::milliseconds(250ll<<r.attempts);++r.attempts;r.notBefore=std::chrono::steady_clock::now()+delay;
                        errors.emplace_back(name,result.error+" (read retry "+std::to_string(r.attempts)+" of "+std::to_string(kMaxReadRetries)+" in "+std::to_string(delay.count())+" ms)");continue;}
                    result.error+=" (after "+std::to_string(kMaxReadRetries)+" read retries)";}
                retries_.erase(name);failed_[name]=result.error;errors.emplace_back(name,result.error);continue;}
            retries_.erase(name);
            resident_[name]={std::move(result.page),result.bytes,clock_};residentBytes_+=result.bytes;++loads_;
        }
        peakBytes_=std::max(peakBytes_,residentBytes_);return errors;
    }
    // Blocks until the named page has finished loading (diagnostic settle mode only).
    void wait(const std::string& name){
        request(name);std::unique_lock<std::mutex> lock(mutex_);finished_.wait(lock,[&]{return done_.count(name)||(!inFlight_.count(name));});
    }
    Page get(const std::string& name){auto it=resident_.find(name);if(it==resident_.end())return nullptr;it->second.used=clock_;return it->second.page;}
    // Residency query without touching the LRU clock.
    Page peek(const std::string& name)const{auto it=resident_.find(name);return it==resident_.end()?nullptr:it->second.page;}
    bool failed(const std::string& name)const{return failed_.count(name)!=0;}
    // LRU eviction of unpinned pages until the measured bytes fit. Frames keep their shared owners alive.
    size_t evict(const std::set<std::string>& pinned,size_t budget){
        ++clock_;size_t count=0;if(residentBytes_<=budget)return 0;
        std::vector<std::pair<uint64_t,std::string>> order;for(const auto& [name,r]:resident_)if(!pinned.count(name))order.emplace_back(r.used,name);
        std::sort(order.begin(),order.end());
        for(const auto& [used,name]:order){if(residentBytes_<=budget)break;auto it=resident_.find(name);residentBytes_-=it->second.bytes;resident_.erase(it);++count;++evictions_;}
        return count;
    }
    size_t residentBytes()const{return residentBytes_;}
    size_t peakBytes()const{return peakBytes_;}
    size_t residentPages()const{return resident_.size();}
    size_t loads()const{return loads_;}
    size_t evictions()const{return evictions_;}
    size_t failures()const{return failed_.size();}
    size_t inFlight(){std::lock_guard<std::mutex> lock(mutex_);return inFlight_.size()+done_.size();}
};
struct StreamedLevelPage {std::string name;std::shared_ptr<const Level> page;const std::vector<uint8_t>* present=nullptr;size_t presentCount=0;};
class WorldLevelStreamer {
public:
    struct Options {
        LevelDatabaseSettings settings;CameraLoadSpheres camera=CameraLoadSpheres::javaDefaults();
        size_t pageByteBudget=64ull<<20;      // port: CPU page cache budget (the original keeps all levels resident)
        float prefetchMultiply=1.5f;          // port: request pages early within LoadSphere*multiply*prefetch
        bool conservativeSpheres=false;       // diagnostic: enlarge stored spheres to enclose placement origins
        std::filesystem::path eventLog;       // jsonl: registration gaps, page failures, sphere outliers
    };
    struct Stats {size_t registered=0,skippedFiles=0,current=0,adding=0,removing=0,presentObjects=0,duplicateInserts=0,absentRemovals=0,
        pageLoads=0,pageEvictions=0,pageFailures=0,residentPages=0,residentBytes=0,peakBytes=0,inFlight=0,sphereOutliers=0,enlargedSpheres=0;
        bool recentred=false;};
private:
    Options options_;std::filesystem::path root_;AsyncLevelPageLoader loader_;
    std::vector<std::string> names_;std::vector<std::vector<uint8_t>> present_;std::vector<size_t> presentCount_;std::vector<bool> checkedSphere_;
    std::unique_ptr<WorldLevelDatabase> db_;CameraLoadSpheres camera_;Stats stats_;std::ofstream events_;
    void event(const std::string& json){if(events_){events_<<json<<"\n";events_.flush();}}
    bool ready(size_t l){return loader_.peek(names_[l])!=nullptr;}
    void pageArrived(size_t l,const Level& page){
        if(present_[l].size()!=page.objects.size()){present_[l].assign(page.objects.size(),0);presentCount_[l]=0;}
        if(checkedSphere_[l])return;checkedSphere_[l]=true;const auto& s=db_->sphere(l);float farthest=0;
        for(const auto& o:page.objects){const float dx=o.position[0]-s.center[0],dy=o.position[1]-s.center[1],dz=o.position[2]-s.center[2];farthest=std::max(farthest,std::sqrt(dx*dx+dy*dy+dz*dz));}
        if(farthest>s.radius){++stats_.sphereOutliers;event("{\"level\":"+jsonString(names_[l])+",\"reason\":\"placement origin outside stored LevelBoundingSphere\",\"radius\":"+std::to_string(s.radius)+",\"farthest\":"+std::to_string(farthest)+"}");}
        if(page.objects.size()!=db_->objectCount(l))event("{\"level\":"+jsonString(names_[l])+",\"reason\":\"object count differs from header\"}");
    }
public:
    WorldLevelStreamer(std::filesystem::path levelRoot,Options options):options_(std::move(options)),root_(levelRoot),loader_(levelRoot),camera_(options_.camera){
        if(!options_.eventLog.empty()){events_.open(options_.eventLog,std::ios::trunc);if(!events_)throw std::runtime_error("cannot open level stream log");}
        db_=std::make_unique<WorldLevelDatabase>(options_.settings,WorldLevelDatabase::Sink{
            [this](size_t l,size_t i){auto& p=present_[l];if(i>=p.size())throw std::runtime_error("level object index out of range");if(p[i]){++stats_.duplicateInserts;return;}p[i]=1;++presentCount_[l];},
            [this](size_t l,size_t i){auto& p=present_[l];if(i>=p.size()||!p[i]){++stats_.absentRemovals;return;}p[i]=0;--presentCount_[l];},
            [this](size_t l){return ready(l);},
            [this](size_t l){return loader_.failed(names_[l]);}});
        std::vector<std::filesystem::path> files;
        for(const auto& f:std::filesystem::directory_iterator(root_))if(f.is_regular_file()&&f.path().extension()==L".lvl")files.push_back(f.path());
        std::sort(files.begin(),files.end());
        for(const auto& file:files){const auto name=file.filename().string();
            try{auto h=readLevelPageHeader(file);
                if(options_.conservativeSpheres){const auto level=readLevel(readAsset(file));float farthest=h.sphere.radius;
                    for(const auto& o:level.objects){const float dx=o.position[0]-h.sphere.center[0],dy=o.position[1]-h.sphere.center[1],dz=o.position[2]-h.sphere.center[2];farthest=std::max(farthest,std::sqrt(dx*dx+dy*dy+dz*dz));}
                    if(farthest>h.sphere.radius){++stats_.enlargedSpheres;h.sphere.radius=farthest;}}
                db_->registerLevel(name,h.sphere,h.objects);names_.push_back(name);
            }catch(const std::exception& e){++stats_.skippedFiles;event("{\"level\":"+jsonString(name)+",\"reason\":\"not registered\",\"error\":"+jsonString(e.what())+"}");}
        }
        present_.resize(names_.size());presentCount_.assign(names_.size(),0);checkedSphere_.assign(names_.size(),false);stats_.registered=names_.size();
        if(names_.empty())throw std::runtime_error("no world levels registered");
    }
    // One scene run: camera recalibration (0126fa80), page I/O, LevelDatabase run (012649d0), page eviction.
    void tick(const std::array<float,3>& eye,const LevelFrameClock& clock,bool waitForPages=false){
        for(float v:eye)if(!std::isfinite(v))throw std::runtime_error("non-finite stream camera");
        for(const auto& [name,error]:loader_.collect())event("{\"level\":"+jsonString(name)+",\"reason\":\"page load failed\",\"error\":"+jsonString(error)+"}");
        stats_.recentred=camera_.monitor(eye);
        // Port: prefetch pages before the database selects them, so selection never waits on disk when possible.
        const float reach=camera_.loadRadius*options_.settings.loadSphereMultiply*options_.prefetchMultiply;
        const auto& c=camera_.loadCenter;
        for(size_t l=0;l<names_.size();++l){const auto& s=db_->sphere(l);const float dx=s.center[0]-c[0],dy=s.center[1]-c[1],dz=s.center[2]-c[2],r=s.radius+reach;
            if(dx*dx+dy*dy+dz*dz<=r*r)loader_.request(names_[l]);}
        for(size_t l:db_->current())loader_.request(names_[l]);
        if(waitForPages){for(size_t l:db_->current())loader_.wait(names_[l]);for(const auto& [name,error]:loader_.collect())event("{\"level\":"+jsonString(name)+",\"reason\":\"page load failed\",\"error\":"+jsonString(error)+"}");}
        for(size_t l=0;l<names_.size();++l)if(auto page=loader_.peek(names_[l]))pageArrived(l,*page);
        db_->update(camera_,clock);
        for(size_t l:db_->current())loader_.request(names_[l]);
        if(waitForPages){for(size_t l:db_->current())loader_.wait(names_[l]);loader_.collect();for(size_t l:db_->current())if(auto page=loader_.peek(names_[l]))pageArrived(l,*page);}
        db_->amortize(clock);
        std::set<std::string> pinned;for(size_t l=0;l<names_.size();++l)if(db_->current().count(l)||db_->pending(l)||presentCount_[l]){pinned.insert(names_[l]);loader_.get(names_[l]);}
        loader_.evict(pinned,options_.pageByteBudget);
        for(size_t l=0;l<names_.size();++l)if(!presentCount_[l] && !db_->current().count(l) && !loader_.peek(names_[l]) && !present_[l].empty()){present_[l].clear();}
        stats_.current=db_->current().size();stats_.adding=db_->adding();stats_.removing=db_->removing();
        stats_.presentObjects=0;for(size_t n:presentCount_)stats_.presentObjects+=n;
        stats_.pageLoads=loader_.loads();stats_.pageEvictions=loader_.evictions();stats_.pageFailures=loader_.failures();
        stats_.residentPages=loader_.residentPages();stats_.residentBytes=loader_.residentBytes();stats_.peakBytes=loader_.peakBytes();stats_.inFlight=loader_.inFlight();
    }
    // Diagnostic: run until the database has no pending adds/removals (bounded), waiting for pages.
    size_t settle(const std::array<float,3>& eye,LevelFrameClock& clock,double step,size_t limit=200000){
        size_t ticks=0;do{clock.previousDelta=clock.delta;clock.delta=step;clock.totalTime+=step;tick(eye,clock,true);++ticks;}while(db_->busy()&&ticks<limit);
        if(db_->busy())throw std::runtime_error("level streaming did not settle");return ticks;
    }
    // Levels with inserted objects, in registration order. Shared owners keep pages alive for the frame.
    std::vector<StreamedLevelPage> frame(){
        std::vector<StreamedLevelPage> pages;
        for(size_t l=0;l<names_.size();++l)if(presentCount_[l]){auto page=loader_.get(names_[l]);if(!page)throw std::runtime_error("inserted level page not resident");pages.push_back({names_[l],std::move(page),&present_[l],presentCount_[l]});}
        return pages;
    }
    // Area-load sensor counts [I]: objects of the currently selected levels (total) and how many are inserted (loaded).
    std::pair<size_t,size_t> currentLoadCounts()const{
        size_t total=0,loaded=0;for(size_t l:db_->current()){total+=db_->objectCount(l);loaded+=presentCount_[l];}
        return {loaded,total};
    }
    const Stats& stats()const{return stats_;}
    const WorldLevelDatabase& database()const{return *db_;}
    void fastLoading(bool enabled){options_.settings.fastLoad=enabled;db_->fastLoading(enabled); }
    const CameraLoadSpheres& camera()const{return camera_;}
    // Camera create/modify (013126d0 / 01313440): new SOI/LoadSphere/recalibration radii; the LoadSphere centre is kept.
    void cameraSpheres(float farPlane,float interestPercent,float loadPercent,float recalibrationPercentLoad){
        const auto center=camera_.loadCenter;camera_.create(farPlane,interestPercent,loadPercent,recalibrationPercentLoad);camera_.loadCenter=center;
    }
};
}
