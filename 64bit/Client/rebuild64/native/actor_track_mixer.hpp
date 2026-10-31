#pragma once
#include "actor_animation.hpp"
#include "actor_track.hpp"
#include <cctype>
#include <memory>
#include <optional>
namespace df64 {
// SF3DEngine SFAnimationController model (evidence: ACTOR_INTEGRATION_2.md section 3):
//   ctor 102f66b0: MaxTracks 4 (+0x68), time +0x38 = 0, priority blend +0x48 = 1.0, threshold +0xb0 = 0.01
//   track (102fd380): +0 anim set, +4 speed, +8 weight, +0x10 position (double), +0x18 enabled,
//                     +0x1c playback, +0x20 direction, +0x24 priority (SF_LOW 0 / SF_HIGH 1, 102f6f30)
//   SFAnimationTrackRequest handler 10177330 (mask order 0x20,0x400,1,2,4,8,0x10,0x40,0x80,0x100,0x800|0x200)
//   TrackEventRequest handler 101787c0 (0x80 = GlobalPriorityBlend keyed event, 102ed6e0)
//   transition interpolation 102f8120 (0 linear, 1 3t^2-2t^3), per-bone mixer 102fa950.
// Clip lookup by set name: 102ed4b0 -> 102fa000 returns the first container clip with that name.
class ActorClipLibrary {
    std::vector<std::shared_ptr<const AnimationClip>> clips_;
public:
    static std::string lower(std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}
    void add(std::shared_ptr<const AnimationClip> clip){if(!clip)throw std::runtime_error("null library clip");clips_.push_back(std::move(clip));}
    // Java sends lower-case set names (igg.b(fyc,int) toLowerCase); the engine compares with std::string ==.
    // Matching lower-case container names is assumed (load-time lower-casing not traced).
    std::shared_ptr<const AnimationClip> find(const std::string& name)const{
        const auto wanted=lower(name);
        for(const auto& c:clips_)if(lower(animationName(c->header))==wanted)return c;
        return nullptr;
    }
    size_t size()const{return clips_.size();}
};
namespace track_mask {
constexpr uint32_t priority=1,speed=2,weight=4,position=8,enable=0x10,setIndex=0x20,globalBlend=0x40,relativeSpeed=0x80,
    relativePosition=0x100,playback=0x200,setName=0x400,relativeNormalized=0x800;
}
// Java fn (message 3076) fields as marshalled; priority uses the Java values (1 low, 2 high).
struct ActorTrackRequest {uint32_t mask=0;int32_t priority=0,playback=0;float multiplier=1;std::string setName;bool enabled=false;uint32_t track=0,relativeTrack=0;double position=0;float speed=0,weight=0;};
// Java emv (message 3078) with request type 0x80 (fsC).
struct ActorPriorityBlendEvent {double startTime=0,duration=0;float weight=1;int32_t transition=1;};
// 102f8120.
inline double actorTransition(double from,double to,double start,double duration,double now,int32_t type){
    const double t=(now-start)/duration;
    if(type==0)return (to-from)*t+from;
    if(type==1)return (to-from)*3.0*(t*t)+(t*t)*t*((from-to)+(from-to))+from;
    throw std::runtime_error("unknown animation transition type");
}
// D3DXQuaternionSlerp (x,y,z,w); shortest-arc sign handling is assumed.
inline std::array<float,4> actorQuaternionSlerp(const std::array<float,4>& a,std::array<float,4> b,float t){
    float c=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3];
    if(c<0){for(auto& v:b)v=-v;c=-c;}
    float s0=1-t,s1=t;
    if(c<0.9999f){const float angle=std::acos(c),inv=1/std::sin(angle);s0=std::sin((1-t)*angle)*inv;s1=std::sin(t*angle)*inv;}
    return {s0*a[0]+s1*b[0],s0*a[1]+s1*b[1],s0*a[2]+s1*b[2],s0*a[3]+s1*b[3]};
}
class ActorTrackMixer {
public:
    static constexpr size_t maxTracks=4;
    static constexpr int32_t low=0,high=1;
    struct Track {std::shared_ptr<const AnimationClip> clip;std::vector<int32_t> boneTrack;float speed=1,weight=1;double position=0;bool enabled=false,forward=true;int32_t playback=0,priority=low;};
private:
    std::shared_ptr<const StaticMesh> skeleton_;ActorClipLibrary library_;
    std::array<Track,maxTracks> tracks_;
    double time_=0,blend_=1.0;float threshold_=0.01f;
    struct Event {ActorPriorityBlendEvent e;bool started=false;double from=0;};
    std::vector<Event> events_;std::vector<std::string> gaps_;
    std::vector<int32_t> mapBones(const AnimationClip& clip)const{
        std::vector<int32_t> map(skeleton_->bones.size(),-1);
        for(size_t i=0;i<clip.tracks.size();++i){const auto& t=clip.tracks[i];
            if(t.boneId>=skeleton_->bones.size() || map[t.boneId]>=0 || animationName(t.header)!=animationName(skeleton_->bones[t.boneId].nameBytes,64))throw std::runtime_error("actor clip bone mapping mismatch");
            map[t.boneId]=static_cast<int32_t>(i);}
        return map;
    }
    // 102f6d90: seeking exactly to the duration is kept, beyond it resets to zero.
    static double seekRule(double position,const Track& t){if(t.clip && position>t.clip->duration)return 0;return position;}
public:
    ActorTrackMixer(std::shared_ptr<const StaticMesh> skeleton,ActorClipLibrary library):skeleton_(std::move(skeleton)),library_(std::move(library)){
        if(!skeleton_ || !skeleton_->animated || skeleton_->bones.empty())throw std::runtime_error("track mixer needs an animated skeleton");
    }
    const Track& track(size_t i)const{return tracks_.at(i);}
    double priorityBlend()const{return blend_;}
    double time()const{return time_;}
    const std::vector<std::string>& gaps()const{return gaps_;}
    // 10177330. Returns 0, or -1 for an invalid track (the original logs and asserts).
    int32_t apply(const ActorTrackRequest& r){
        if(r.track>=maxTracks)return -1;
        auto& t=tracks_[r.track];
        if(r.mask&track_mask::setIndex)gaps_.push_back("track request 0x20 (set by index) not modelled");
        if(r.mask&track_mask::setName){
            auto clip=library_.find(r.setName);
            // "Could not find this animset": logged, the track keeps its previous set, result 0.
            if(clip){t.boneTrack=mapBones(*clip);t.clip=std::move(clip);}
        }
        if(r.mask&track_mask::priority)t.priority=r.priority==1?low:high;
        if(r.mask&track_mask::speed)t.speed=r.speed;
        if(r.mask&track_mask::weight)t.weight=r.weight;
        if(r.mask&track_mask::position)t.position=seekRule(r.position,t);
        if(r.mask&track_mask::enable)t.enabled=r.enabled;
        if(r.mask&track_mask::globalBlend)gaps_.push_back("track request 0x40 (direct priority blend) not modelled");
        if(r.relativeTrack<maxTracks){
            const auto& source=tracks_[r.relativeTrack];
            if(r.mask&track_mask::relativeSpeed)t.speed=r.multiplier*source.speed;  // 102ed020
            if(r.mask&track_mask::relativePosition)t.position=seekRule(static_cast<double>(r.multiplier*static_cast<float>(source.position)),t);  // 102ed140
        }
        if(r.mask&track_mask::relativeNormalized)gaps_.push_back("track request 0x800 not modelled");
        // audit3 L3-02: validate before storing, so a bad value is refused once instead of poisoning every later advance.
        if(r.mask&track_mask::playback){if(r.playback<0||r.playback>2)throw std::runtime_error("unknown track playback");t.playback=r.playback;}
        return 0;
    }
    void apply(const ActorPriorityBlendEvent& e){
        if(!std::isfinite(e.startTime)||!std::isfinite(e.duration)||!std::isfinite(e.weight))throw std::runtime_error("invalid priority blend event");
        if(e.transition!=0 && e.transition!=1)throw std::runtime_error("unknown animation transition type");
        events_.push_back({e,false,0});
    }
    // Controller clock: tracks advance by fmod(elapsed,duration)*speed (102f9300); only enabled tracks with a
    // set are advanced (assumed). Keyed priority-blend events interpolate from the value at their start.
    void advanceTo(double now){
        if(!std::isfinite(now))throw std::runtime_error("invalid controller time");
        const double elapsed=now-time_;
        if(elapsed<0)throw std::runtime_error("controller time moved backwards");
        if(elapsed>0)for(auto& t:tracks_){
            if(!t.clip || !t.enabled)continue;
            if(!(t.clip->duration>0))continue;   // audit3 L3-02: a zero-length clip is a static pose (its first key), no clock
            const auto next=advanceActorTrack({t.position,t.forward},actorScaledDisplacement(elapsed,t.clip->duration,t.speed),t.clip->duration,static_cast<ActorPlayback>(t.playback));
            t.position=next.position;t.forward=next.forward;
        }
        time_=now;
        for(auto it=events_.begin();it!=events_.end();){
            if(time_<it->e.startTime){++it;continue;}
            if(!it->started){it->started=true;it->from=blend_;}
            if(!(it->e.duration>0) || time_>=it->e.startTime+it->e.duration){blend_=it->e.weight;it=events_.erase(it);continue;}
            blend_=actorTransition(it->from,it->e.weight,it->e.startTime,it->e.duration,time_,it->e.transition);++it;
        }
    }
    // TrackEventRequest 0x20/0x40 (013ce3e0): all keyed events are cleared.
    void clearEvents(){events_.clear();}
    void setTime(double now){if(!std::isfinite(now))throw std::runtime_error("invalid controller time");time_=now;}
    // 102fa950: per bone, the enabled tracks with a set are grouped by priority (track index order). A group
    // of one uses that track if it animates the bone; a group of two lerps/slerps list[0] -> list[1] by
    // list[0]'s weight (a track with weight <= threshold is dropped). High and low results are combined with
    // the priority blend w (w <= threshold: high ignored, w >= 1-threshold: low ignored); low -> high by w.
    // Bones no track animates keep their reference local transform (assumed; the original logs
    // "NO Active Trackbones to output").
    std::vector<ActorMatrix> pose()const{
        const auto& bones=skeleton_->bones;std::vector<ActorMatrix> local(bones.size()),world(bones.size());
        std::array<std::vector<size_t>,2> groups;
        for(size_t i=0;i<maxTracks;++i)if(tracks_[i].enabled && tracks_[i].clip)groups[tracks_[i].priority==high?1:0].push_back(i);
        const float w=static_cast<float>(blend_);
        const bool useHigh=!(w<=threshold_),useLow=!(1.0f-threshold_<=w);
        for(size_t b=0;b<bones.size();++b){
            struct Sample {std::array<float,3> p{};std::array<float,4> q{};bool ok=false;};
            const auto sample=[&](size_t ti){Sample s;const auto& t=tracks_[ti];const auto k=t.boneTrack[b];if(k<0)return s;
                const auto v=sampleActorClipBone(t.clip->tracks[static_cast<size_t>(k)],t.clip->duration,t.position);
                s.p={v[0],v[1],v[2]};s.q={v[3],v[4],v[5],v[6]};s.ok=true;return s;};
            const auto group=[&](const std::vector<size_t>& g){
                if(g.size()==1)return sample(g[0]);
                Sample none;if(g.size()!=2)return none;
                auto a=sample(g[0]),c=sample(g[1]);
                if(a.ok && c.ok){if(tracks_[g[0]].weight<=threshold_)a.ok=false;if(tracks_[g[1]].weight<=threshold_)c.ok=false;}
                if(a.ok && c.ok){const float s=tracks_[g[0]].weight;Sample out;out.ok=true;
                    for(size_t k=0;k<3;++k)out.p[k]=a.p[k]+(c.p[k]-a.p[k])*s;out.q=actorQuaternionSlerp(a.q,c.q,s);return out;}
                return a.ok?a:c;
            };
            Sample hi=useHigh?group(groups[1]):Sample{},lo=useLow?group(groups[0]):Sample{};
            Sample result;
            if(hi.ok && lo.ok){result.ok=true;for(size_t k=0;k<3;++k)result.p[k]=lo.p[k]+(hi.p[k]-lo.p[k])*w;result.q=actorQuaternionSlerp(lo.q,hi.q,w);}
            else result=hi.ok?hi:lo;
            if(result.ok){auto bone=bones[b];bone.position=result.p;bone.rotation=result.q;local[b]=actorReferenceLocal(bone,b==0);}   // root bone inverted in the animated pose too (013ce300 / 102f94f0)
            else local[b]=actorReferenceLocal(bones[b],b==0);
        }
        std::vector<bool> done(bones.size());
        for(size_t remaining=bones.size();remaining;){size_t advanced=0;
            for(size_t i=0;i<bones.size();++i){const auto parent=bones[i].parent;
                if(parent>=bones.size())throw std::runtime_error("actor parent out of range");
                if(done[i] || (i && !done[parent]))continue;
                world[i]=i?actorMultiply(local[i],world[parent]):local[i];done[i]=true;++advanced;}
            if(!advanced)throw std::runtime_error("actor hierarchy cycle");remaining-=advanced;
        }
        return world;
    }
};
}
