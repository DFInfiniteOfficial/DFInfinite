#pragma once
#include "actor_animation.hpp"
#include "actor_track.hpp"
#include "actor_track_mixer.hpp"
#include <map>
#include <memory>
namespace df64 {
// Internal render-side actor dispatch. IDs are local handles, not wire GUIDs.
// Resource ownership survives producer lifetimes; no gameplay/AI decisions occur here.
// An actor has one or more mesh parts drawn on one skeleton (SF3DEngine SFAnimationContainer 102ebad0: the
// reference bones come from the first mesh; every other mesh must have the same bone count and equal bones,
// 102ec2d0/102ec470: name, ID, parent, exact position and rotation). Poses are either a single full-body clip
// (select/seek/advance) or the track mixer driven by original track requests (ActorTrackMixer).
class ActorDispatch {
    struct Actor {
        std::vector<std::shared_ptr<const StaticMesh>> parts;
        std::shared_ptr<const AnimationClip> clip;
        ActorTrackPosition track;
        ActorPlayback playback=ActorPlayback::Forward;
        std::vector<ActorMatrix> pose;
        std::unique_ptr<ActorTrackMixer> mixer;
    };
    std::map<uint64_t,Actor> actors_;
    Actor& find(uint64_t id){auto it=actors_.find(id);if(it==actors_.end())throw std::runtime_error("unknown actor handle");return it->second;}
    static bool sameBone(const ReferenceBone& a,const ReferenceBone& b){
        return animationName(a.nameBytes,64)==animationName(b.nameBytes,64) && a.id==b.id && a.parent==b.parent && a.position==b.position && a.rotation==b.rotation;
    }
    static void checkParts(const std::vector<std::shared_ptr<const StaticMesh>>& parts){
        if(parts.empty())throw std::runtime_error("actor without mesh parts");
        for(const auto& part:parts){
            if(!part || !part->animated || part->bones.empty())throw std::runtime_error("actor part is not an animated mesh");
            if(part->bones.size()!=parts[0]->bones.size())throw std::runtime_error("actor parts differ in reference bone count");
            for(size_t i=0;i<part->bones.size();++i)if(!sameBone(part->bones[i],parts[0]->bones[i]))throw std::runtime_error("actor parts have unequal reference bones");
        }
    }
public:
    void create(uint64_t id,std::shared_ptr<const StaticMesh> mesh,std::shared_ptr<const AnimationClip> clip){
        create(id,std::vector<std::shared_ptr<const StaticMesh>>{std::move(mesh)},std::move(clip));
    }
    void create(uint64_t id,std::vector<std::shared_ptr<const StaticMesh>> parts,std::shared_ptr<const AnimationClip> clip){
        if(!id||actors_.count(id)||!clip)throw std::runtime_error("invalid actor create");
        checkParts(parts);
        auto pose=sampleFullActorPose(*parts[0],*clip,0);
        Actor actor;actor.parts=std::move(parts);actor.clip=std::move(clip);actor.pose=std::move(pose);
        actors_.emplace(id,std::move(actor));
    }
    void remove(uint64_t id){if(!actors_.erase(id))throw std::runtime_error("unknown actor removal");}
    void select(uint64_t id,std::shared_ptr<const AnimationClip> clip){
        auto& actor=find(id);if(!clip)throw std::runtime_error("null actor clip");
        if(actor.mixer)throw std::runtime_error("actor is driven by the track mixer");
        // Explicit selection resets this render-side binding. Crossfades are not inferred.
        auto pose=sampleFullActorPose(*actor.parts[0],*clip,0);
        actor.clip=std::move(clip);actor.track={};actor.pose=std::move(pose);
    }
    void seek(uint64_t id,double position){
        auto& actor=find(id);if(!std::isfinite(position)||position<0)throw std::runtime_error("invalid actor seek");
        if(actor.mixer)throw std::runtime_error("actor is driven by the track mixer");
        // 102f6d90 accepts exactly duration, but resets positions greater than it.
        if(position>actor.clip->duration)position=0;
        auto pose=sampleFullActorPose(*actor.parts[0],*actor.clip,position);
        actor.track.position=position;actor.pose=std::move(pose);
    }
    void playback(uint64_t id,ActorPlayback mode){
        if(mode!=ActorPlayback::Forward && mode!=ActorPlayback::Backward && mode!=ActorPlayback::PingPong)throw std::runtime_error("unknown actor playback");
        find(id).playback=mode;
    }
    void advance(uint64_t id,double scaledDisplacement){
        auto& actor=find(id);if(actor.mixer)throw std::runtime_error("actor is driven by the track mixer");
        const auto next=advanceActorTrack(actor.track,scaledDisplacement,actor.clip->duration,actor.playback);
        auto pose=sampleFullActorPose(*actor.parts[0],*actor.clip,next.position);
        actor.track=next;actor.pose=std::move(pose);
    }
    void advanceTime(uint64_t id,double elapsed,float speed){
        const auto& actor=find(id);advance(id,actorScaledDisplacement(elapsed,actor.clip->duration,speed));
    }
    // Track-mixer mode: the pose follows original SFAnimationTrackRequest / TrackEventRequest input.
    ActorTrackMixer& enableTracks(uint64_t id,ActorClipLibrary library,double now){
        auto& actor=find(id);if(actor.mixer)throw std::runtime_error("actor track mixer already enabled");
        actor.mixer=std::make_unique<ActorTrackMixer>(actor.parts[0],std::move(library));actor.mixer->setTime(now);
        return *actor.mixer;
    }
    ActorTrackMixer* mixer(uint64_t id){auto& actor=find(id);return actor.mixer.get();}
    void advanceTracksTo(uint64_t id,double now){
        auto& actor=find(id);if(!actor.mixer)throw std::runtime_error("actor track mixer not enabled");
        actor.mixer->advanceTo(now);actor.pose=actor.mixer->pose();
    }
    const std::vector<ActorMatrix>& pose(uint64_t id)const{auto it=actors_.find(id);if(it==actors_.end())throw std::runtime_error("unknown actor pose");return it->second.pose;}
    double position(uint64_t id){return find(id).track.position;}
    bool contains(uint64_t id)const{return actors_.count(id)!=0;}
    std::shared_ptr<const StaticMesh> mesh(uint64_t id){return find(id).parts[0];}
    const std::vector<std::shared_ptr<const StaticMesh>>& parts(uint64_t id){return find(id).parts;}
    std::shared_ptr<const AnimationClip> clip(uint64_t id){return find(id).clip;}
    size_t size()const{return actors_.size();}
};
}
