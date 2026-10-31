#pragma once
#include "animation.hpp"
#include "actor_reference_pose.hpp"
#include <string>
namespace df64 {
inline std::string animationName(const Bytes& bytes,size_t limit=128){
    const auto end=std::find(bytes.begin(),bytes.begin()+std::min(limit,bytes.size()),uint8_t(0));
    return std::string(bytes.begin(),end);
}
// Original compressed clip sampler: 103107a0 -> 103126e0 -> 10313da0.
// This accepts clip-local time, not a gameplay clock; time >= duration resets to zero.
inline std::array<float,7> sampleCompressedBone(const BoneTrack& track,double duration,double time){
    if(!std::isfinite(time)||time<0||!std::isfinite(duration)||duration<=0 || !std::isfinite(track.keyInterval)||track.keyInterval<=0||!track.keyCount)
        throw std::runtime_error("invalid compressed clip clock");
    if(time>=duration)time=0;
    const double coordinate=time/track.keyInterval;double whole=std::floor(coordinate),fraction=coordinate-whole;
    // Every shipped clip has duration == keyCount*keyInterval, so a time a few ulps below duration can divide to
    // keyCount. Clamp to the clip end (last interval, fraction 1) instead of throwing; this only touches times that used
    // to throw, so every sample that succeeded before (on-key frames included) is unchanged. A clip whose duration really
    // exceeds its keys is still rejected.
    if(whole>=track.keyCount){
        if(whole!=double(track.keyCount) || duration>double(track.keyCount)*track.keyInterval*(1.0+1e-9))throw std::runtime_error("compressed clip interval exceeds keys");
        whole=double(track.keyCount-1);fraction=1.0;}
    std::array<float,7> result{};
    for(size_t c=0;c<7;++c)result[c]=sampleAnimationChannel(track.channels[c],track.keyCount,static_cast<uint32_t>(whole),static_cast<float>(time),static_cast<float>(fraction));
    for(auto value:result)if(!std::isfinite(value))throw std::runtime_error("non-finite sampled bone");
    const float norm=std::sqrt(result[3]*result[3]+result[4]*result[4]+result[5]*result[5]+result[6]*result[6]);
    if(!std::isfinite(norm)||norm<=0)throw std::runtime_error("degenerate sampled quaternion");
    for(size_t c=3;c<7;++c)result[c]/=norm;
    return result;
}
// audit3 L3-02: a zero-length clip (duration 0, accepted by readAnimation) is a static pose: its first key. Every other
// clip goes through sampleCompressedBone unchanged (which still rejects duration 0 for direct callers).
inline std::array<float,7> sampleActorClipBone(const BoneTrack& track,double duration,double time){
    if(duration!=0)return sampleCompressedBone(track,duration,time);
    if(!track.keyCount)throw std::runtime_error("invalid compressed clip clock");
    std::array<float,7> result{};
    for(size_t c=0;c<7;++c)result[c]=sampleAnimationChannel(track.channels[c],track.keyCount,0,0.0f,0.0f);
    for(auto value:result)if(!std::isfinite(value))throw std::runtime_error("non-finite sampled bone");
    const float norm=std::sqrt(result[3]*result[3]+result[4]*result[4]+result[5]*result[5]+result[6]*result[6]);
    if(!std::isfinite(norm)||norm<=0)throw std::runtime_error("degenerate sampled quaternion");
    for(size_t c=3;c<7;++c)result[c]/=norm;
    return result;
}
inline std::vector<ActorMatrix> sampleFullActorPose(const StaticMesh& mesh,const AnimationClip& clip,double time){
    if(!mesh.animated || mesh.bones.empty() || mesh.bones[0].parent!=0)throw std::runtime_error("actor skeleton root absent");
    if(clip.tracks.size()!=mesh.bones.size())throw std::runtime_error("partial actor clips require recovered blend controller");
    std::vector<ActorMatrix> local(mesh.bones.size()),world(mesh.bones.size());std::vector<bool> found(mesh.bones.size()),done(mesh.bones.size());
    for(const auto& track:clip.tracks){
        if(track.boneId>=mesh.bones.size()||found[track.boneId]||animationName(track.header)!=animationName(mesh.bones[track.boneId].nameBytes,64))throw std::runtime_error("actor clip bone mapping mismatch");
        found[track.boneId]=true;const auto values=sampleCompressedBone(track,clip.duration,time);
        auto bone=mesh.bones[track.boneId];std::copy_n(values.begin(),3,bone.position.begin());std::copy_n(values.begin()+3,4,bone.rotation.begin());
        // Animated local transform: the same reference-local law as the bind pose, root bone (0) inverted as well
        // (middleware 013ce300, engine 102f94f0; reports/anim_movement/MOVEMENT_ANIM_REPORT.md 2.1).
        local[track.boneId]=actorReferenceLocal(bone,track.boneId==0);
    }
    for(size_t remaining=mesh.bones.size();remaining;){size_t advanced=0;
        for(size_t i=0;i<mesh.bones.size();++i){const auto parent=mesh.bones[i].parent;
            if(parent>=mesh.bones.size())throw std::runtime_error("actor parent out of range");
            if(done[i] || (i && !done[parent]))continue;
            world[i]=i?actorMultiply(local[i],world[parent]):local[i];done[i]=true;++advanced;
        }
        if(!advanced)throw std::runtime_error("actor hierarchy cycle");remaining-=advanced;
    }
    return world;
}
}
