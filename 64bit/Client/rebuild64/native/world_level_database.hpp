#pragma once
// Port of the original world level streaming (release SFLevelDatabase inside sfmiddleware, cross-checked
// against the debug SF3DEngine.dll build). Evidence and addresses: rebuild64/WORLD_STREAMING.md.
//   01264580 ctor defaults, 01265200 update (LoadSphere vs LevelSphere), 01267570/01268600/01264150 fixed-point
//   sphere-tree diff query, 01265a80 + 01265dc0 amortizer budget, 012654f0/012655d0 queue adder,
//   01265560/01265720 queue remover, 01264ee0 immediate add, 01264d70 immediate removal, 012649d0 run order.
//   Camera: 0122bbb0 ctor (SOI 1000, Load 2000, recalibration 1500, centre FLT_MAX), 013126d0 create,
//   0126fa80 resource-monitor recalibration (recentre LoadSphere when |eye-centre| >= recalibration).
// CPU only: no device, no I/O. Object insertion/removal goes through a sink so the caller owns residency.
#include <algorithm>
#include <array>
#include <cfloat>
#include <cmath>
#include <cstdint>
#include <functional>
#include <map>
#include <set>
#include <stdexcept>
#include <string>
#include <vector>
namespace df64 {
struct LevelSphere {std::array<float,3> center{};float radius=0;};
// SFGameTime as the middleware timer sees it: +8 TotalTime, +0x10 frame delta, +0x20 previous delta.
struct LevelFrameClock {double totalTime=0,delta=0,previousDelta=0;};
// Release defaults (01264580). Java ChatProxyLevels (cbh) admin commands may override them at run time.
struct LevelDatabaseSettings {
    float loadSphereMultiply=1.1f;    // +0x64 (debug engine default 1.2; release 1.1 = Java levels_loadsphere_multiply)
    bool amortizeAdds=true;           // +0x55 UseAmortizer
    bool amortizeRemovals=false;      // +0x56 (removals are immediate by default)
    bool useObjectsPerFrame=false;    // +0x57 UseObjectsPerFrame
    uint32_t objectsPerFrame=10;      // +0x58 NumObjectsPerFrame
    uint32_t objectsPerSecond=250;    // +0x5c NumObjectsPerSecond
    uint32_t maxObjectsPerLevel=16;   // +0x60 per-level per-run cap (per-second mode only)
    bool fastLoad=false;              // DAT_0198dda4: budget x10
};
// SFCamera spheres. Java camera create (gqz.biu -> request 2051): near 1, far 500, FOV pi/4,
// InterestPercentFOV 1.3, LoadPercentFOV 1.15, RecalibrationPercentLoad 0.025.
struct CameraLoadSpheres {
    float soiRadius=1000,loadRadius=2000,recalibration=1500;      // +0x46c, +0x47c, +0x480 (0122bbb0)
    std::array<float,3> loadCenter{FLT_MAX,FLT_MAX,FLT_MAX};       // +0x470
    // 013126d0: SOI=interest*far, Load=load*far, recalibration=Load*clamp(pct) limited to SOI/2 and Load.
    void create(float farPlane,float interestPercent,float loadPercent,float recalibrationPercentLoad){
        soiRadius=interestPercent*farPlane;const float load=loadPercent*farPlane;loadRadius=load;
        float pct=recalibrationPercentLoad;if(pct<=1.0f){if(pct<=0.0f)pct=0.01f;}else pct=1.0f;
        float recal=load*pct;if(soiRadius<=recal)recal=soiRadius*0.5f;if(load<recal)recal=load;recalibration=recal;
    }
    static CameraLoadSpheres javaDefaults(){CameraLoadSpheres c;c.create(500.f,1.3f,1.15f,0.025f);return c;}
    // 0126fa80: recentre on the camera when recalibration <= sqrt(distance^2) (float; FLT_MAX start forces it).
    bool monitor(const std::array<float,3>& eye){
        const float dx=eye[0]-loadCenter[0],dy=eye[1]-loadCenter[1],dz=eye[2]-loadCenter[2];
        const float distance=std::sqrt(dx*dx+dy*dy+dz*dz);
        if(!(recalibration<=distance))return false;
        loadCenter=eye;return true;
    }
};
class WorldLevelDatabase {
public:
    // The caller's scene: insert/remove one level object (01264380 / 012641b0). ready() reports whether the
    // level's object table is resident; a port addition for asynchronous page I/O (the original registers
    // levels with their object tables already in memory).
    struct Sink {
        std::function<void(size_t level,size_t object)> insert,remove;
        std::function<bool(size_t level)> ready;
        std::function<bool(size_t level)> failed;   // optional: page can never become ready (dropped from queues)
    };
    struct Stats {size_t updates=0,invalidQueries=0,added=0,removed=0,objectsInserted=0,objectsRemoved=0,
        deferredForPage=0,droppedFailedPages=0,interruptedAdds=0,interruptedRemovals=0,leftoverWarnings=0,notLoadedRemovals=0;};
private:
    struct Level {
        std::string name;LevelSphere sphere;std::array<int32_t,3> fixedCenter{};uint32_t objectCount=0;
        bool alwaysLoaded=false;   // +0x1d: kept/skipped by the update; source flag unrecovered (false for world tiles)
        bool loaded=false;         // +0x1c
        bool adding=false,removing=false;   // +0x68 / +0x69
        uint32_t cursor=0,end=0;  // +0x60 / +0x64
        float lastTime=0;         // +0x5c
        bool immediatePending=false;   // port: immediate add waiting for the page
        bool queryable=true;           // centre inside the +-32768 16.16 range of the sphere tree
    };
    LevelDatabaseSettings settings_;Sink sink_;
    std::vector<Level> levels_;
    std::set<size_t> current_,adders_,removers_;   // +0x78, +0xa4, +0xb0 (ordered by registration index) [I]
    std::array<float,3> lastCenter_{FLT_MAX,FLT_MAX,FLT_MAX};   // +0x6c
    float loadRadius_=0;Stats stats_;
    static int32_t fixed(float v){return static_cast<int32_t>(v*65536.0f);}   // cvttss2si(v * 65536.0)
    // 01264150: (dx^2+dy^2+dz^2) <= ((rA+rB)*65536)^2 on 16.16 integer centres (x87 extended in the original).
    // Note: MSVC long double == double (53-bit), on x64 and in the SSE2 /fp:precise x86 oracle (tests/stream_x86) alike, so this is not x87 80-bit; sums of squares above 2^53 (beyond ~1.4 km) round, which can only flip an exact-boundary comparison, and passing the x86 oracle does not prove x87 parity.
    static bool fixedIntersects(const std::array<int32_t,3>& a,float ra,const std::array<int32_t,3>& b,float rb){
        const long double dx=double(int64_t(a[0])-b[0]),dy=double(int64_t(a[1])-b[1]),dz=double(int64_t(a[2])-b[2]);
        const long double r=(static_cast<long double>(ra)+rb)*65536.0L;
        return dz*dz+dy*dy+dx*dx<=r*r;
    }
    void insertRange(size_t l,uint32_t from,uint32_t to){for(uint32_t i=from;i<to;++i){sink_.insert(l,i);++stats_.objectsInserted;}}
    void removeRange(size_t l,uint32_t from,uint32_t to){for(uint32_t i=from;i<to;++i){sink_.remove(l,i);++stats_.objectsRemoved;}}
    // 01264ee0
    void immediateAdd(size_t l){auto& v=levels_[l];if(!sink_.ready(l)){v.immediatePending=v.adding=true;v.cursor=0;v.end=v.objectCount;adders_.insert(l);++stats_.deferredForPage;return;}insertRange(l,0,v.objectCount);}
    // 01264d70 (01266b30 assumed to drop the level from the adder set)
    void immediateRemove(size_t l){auto& v=levels_[l];
        if(!v.loaded){++stats_.notLoadedRemovals;return;}   // "This level is NOT loaded: %s"
        if(v.immediatePending){v.immediatePending=v.adding=false;adders_.erase(l);return;}
        if(!v.adding)removeRange(l,0,v.objectCount);
        else{removeRange(l,0,v.cursor);v.adding=false;++stats_.interruptedAdds;}
        adders_.erase(l);
    }
    // 012654f0 -> 012655d0
    void queueAdd(size_t l,const LevelFrameClock& clock){auto& v=levels_[l];
        if(!v.removing){v.cursor=0;v.end=v.objectCount;}
        else{const uint32_t c=v.cursor,e=v.end;++stats_.interruptedRemovals;
            if(e!=v.objectCount){++stats_.leftoverWarnings;removeRange(l,e,v.objectCount);}   // "Still objects left from the previous one!"
            v.cursor=0;v.end=c;v.removing=false;removers_.erase(l);}
        adders_.insert(l);const double d=clock.delta-clock.previousDelta;v.lastTime=d>=0?static_cast<float>(d):0.f;v.adding=true;
    }
    // 01265560 -> 01265720
    void queueRemove(size_t l,const LevelFrameClock& clock){auto& v=levels_[l];
        if(!v.adding){v.cursor=0;v.end=v.objectCount;}
        else{const uint32_t c=v.cursor,e=v.end;++stats_.interruptedAdds;
            if(e!=v.objectCount){++stats_.leftoverWarnings;insertRange(l,e,v.objectCount);}
            v.cursor=0;v.end=c;v.adding=false;adders_.erase(l);}
        removers_.insert(l);const double d=clock.delta-clock.previousDelta;v.lastTime=d>=0?static_cast<float>(d):0.f;v.removing=true;
    }
    // 01265dc0: per-level object budget for this run.
    uint32_t budget(const LevelFrameClock& clock,float lastTime,size_t pending)const{
        if(!pending)return 0;uint32_t n;
        if(settings_.useObjectsPerFrame)n=settings_.objectsPerFrame/static_cast<uint32_t>(pending);
        else{double dt=clock.totalTime-static_cast<double>(lastTime);if(0.0>dt)dt=0.0;
            double product=static_cast<double>(settings_.objectsPerSecond)*dt;if(0.0>product)product=0.0;
            const uint32_t total=static_cast<uint32_t>(static_cast<uint64_t>(static_cast<int64_t>(product)));   // fistp chop, low dword
            n=std::min(total/static_cast<uint32_t>(pending),settings_.maxObjectsPerLevel);}
        if(settings_.fastLoad)n*=10;
        return n;
    }
    template<class Step> void amortize(std::set<size_t>& queue,const LevelFrameClock& clock,bool adding,Step step){
        for(auto it=queue.begin();it!=queue.end();){const size_t l=*it;auto& v=levels_[l];
            if(!sink_.ready(l)){
                // Port: page not resident yet. A removal has nothing inserted without a page; a failed page never arrives.
                if(!adding || (sink_.failed && sink_.failed(l))){if(adding)++stats_.droppedFailedPages;v.immediatePending=false;(adding?v.adding:v.removing)=false;v.end=v.objectCount;it=queue.erase(it);continue;}
                ++stats_.deferredForPage;++it;continue;}
            if(v.immediatePending){v.immediatePending=false;insertRange(l,0,v.objectCount);it=queue.erase(it);v.adding=false;continue;}
            const uint32_t n=budget(clock,v.lastTime,queue.size());
            const uint32_t stop=static_cast<uint32_t>(std::min<uint64_t>(uint64_t(v.cursor)+n,v.end));
            if(v.cursor<stop)step(l,v.cursor,stop);
            if(n)v.lastTime=static_cast<float>(clock.totalTime);
            if(uint64_t(v.cursor)+n<v.end){v.cursor+=n;++it;}
            else{v.end=v.objectCount;(adding?v.adding:v.removing)=false;it=queue.erase(it);}
        }
    }
public:
    WorldLevelDatabase(LevelDatabaseSettings settings,Sink sink):settings_(settings),sink_(std::move(sink)){
        if(!sink_.insert||!sink_.remove||!sink_.ready)throw std::runtime_error("level database sink incomplete");
        if(!std::isfinite(settings_.loadSphereMultiply)||settings_.loadSphereMultiply<=0)throw std::runtime_error("invalid LoadSphereMultiply");
    }
    size_t registerLevel(const std::string& name,const LevelSphere& sphere,uint32_t objectCount,bool alwaysLoaded=false){
        for(float v:sphere.center)if(!std::isfinite(v))throw std::runtime_error("non-finite level sphere: "+name);
        if(!std::isfinite(sphere.radius)||sphere.radius<0)throw std::runtime_error("invalid level radius: "+name);
        Level level;level.name=name;level.sphere=sphere;level.objectCount=objectCount;level.alwaysLoaded=alwaysLoaded;
        for(size_t a=0;a<3;++a){if(std::fabs(sphere.center[a])<=32768.f)level.fixedCenter[a]=fixed(sphere.center[a]);else level.queryable=false;}
        levels_.push_back(std::move(level));return levels_.size()-1;
    }
    // 012649d0: update then amortize, once per scene run.
    void run(const CameraLoadSpheres& camera,const LevelFrameClock& clock){update(camera,clock);amortize(clock);}
    // 01265200
    void update(const CameraLoadSpheres& camera,const LevelFrameClock& clock){
        const auto& c=camera.loadCenter;
        if(c[0]==lastCenter_[0] && c[1]==lastCenter_[1] && c[2]==lastCenter_[2])return;
        ++stats_.updates;lastCenter_=c;loadRadius_=camera.loadRadius*settings_.loadSphereMultiply;
        std::vector<size_t> removed,added;
        for(auto it=current_.begin();it!=current_.end();){const auto& v=levels_[*it];
            const float dx=v.sphere.center[0]-c[0],dy=v.sphere.center[1]-c[1],dz=v.sphere.center[2]-c[2],r=v.sphere.radius+loadRadius_;
            if(dx*dx+dz*dz+dy*dy<=r*r || v.alwaysLoaded)++it;else{removed.push_back(*it);it=current_.erase(it);}
        }
        // 01267570: invalid query centre logs "INVALID WP in SphereTree_IntersectingObjectsDiff_Sphere3!!".
        if(std::fabs(c[0])>32768.f || std::fabs(c[1])>32768.f || std::fabs(c[2])>32768.f)++stats_.invalidQueries;
        else{const std::array<int32_t,3> q{fixed(c[0]),fixed(c[1]),fixed(c[2])};
            // Brute force over leaves == tree query when parent spheres enclose their children (debug asserts).
            for(size_t l=0;l<levels_.size();++l)if(levels_[l].queryable && !current_.count(l) && fixedIntersects(levels_[l].fixedCenter,levels_[l].sphere.radius,q,loadRadius_))added.push_back(l);
        }
        for(size_t l:removed){if(settings_.amortizeRemovals)queueRemove(l,clock);else immediateRemove(l);levels_[l].loaded=false;++stats_.removed;}
        for(size_t l:added){if(levels_[l].alwaysLoaded)continue;current_.insert(l);
            if(settings_.amortizeAdds)queueAdd(l,clock);else immediateAdd(l);levels_[l].loaded=true;++stats_.added;}
    }
    // 01265a80
    void amortize(const LevelFrameClock& clock){
        amortize(adders_,clock,true,[&](size_t l,uint32_t a,uint32_t b){insertRange(l,a,b);});
        amortize(removers_,clock,false,[&](size_t l,uint32_t a,uint32_t b){removeRange(l,a,b);});
    }
    bool busy()const{return !adders_.empty()||!removers_.empty();}
    const std::set<size_t>& current()const{return current_;}
    bool pending(size_t l)const{return adders_.count(l)||removers_.count(l);}
    size_t adding()const{return adders_.size();}
    size_t removing()const{return removers_.size();}
    size_t size()const{return levels_.size();}
    const std::string& name(size_t l)const{return levels_.at(l).name;}
    const LevelSphere& sphere(size_t l)const{return levels_.at(l).sphere;}
    uint32_t objectCount(size_t l)const{return levels_.at(l).objectCount;}
    float loadRadius()const{return loadRadius_;}
    const Stats& stats()const{return stats_;}
    const LevelDatabaseSettings& settings()const{return settings_;}
    void fastLoading(bool enabled){settings_.fastLoad=enabled;}   //0198dda4, original JNI first-load policy
};
}
