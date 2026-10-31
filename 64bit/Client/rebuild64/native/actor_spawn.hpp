#pragma once
#include "actor_dispatch.hpp"
#include "actor_definitions.hpp"
#include "asset_io.hpp"
namespace df64 {
// Internal resource-to-actor integration, NOT a decoded original wire request.
// Callers must supply authored set indices and clip identity explicitly.
// meshSet == allMeshSets publishes every mesh set as one multi-part actor (0127e870 loads every mesh set;
// SF3DEngine SFAnimationContainer draws them on one skeleton).
struct ActorSpawnSelection {uint64_t handle=0;std::string definition,clip;size_t meshSet=0,animationSet=0;};
class ActorSpawner {
    ActorDispatch& actors_;const ActorDefinitions& definitions_;
    std::filesystem::path root_;
    std::map<std::string,std::weak_ptr<const StaticMesh>> meshes_;
    std::map<std::string,std::weak_ptr<const AnimationSet>> animations_;
    static void resource(const std::string& path,const char* extension){
        if(path.rfind("mesh/",0)!=0 || std::filesystem::path(path).extension()!=extension)throw std::runtime_error("unresolved or unsupported actor resource");
    }
    std::shared_ptr<const AnimationSet> animationSet(const std::string& path){
        resource(path,".sfas");
        auto animation=animations_[path].lock();
        if(!animation){auto value=readAnimation(readAsset(root_/path));if(value.version!=2)throw std::runtime_error("uncompressed actor playback not integrated");animation=std::make_shared<const AnimationSet>(std::move(value));animations_[path]=animation;}
        return animation;
    }
    std::shared_ptr<const StaticMesh> meshSet(const std::string& path){
        resource(path,".sfam");
        auto mesh=meshes_[path].lock();if(!mesh){mesh=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(root_/path)));meshes_[path]=mesh;}
        return mesh;
    }
public:
    static constexpr size_t allMeshSets=static_cast<size_t>(-1);
    // Resource path ("mesh/sfa/x.sfam") of a mesh this spawner loaded, or "" (read-only; Unity scene mirror).
    std::string meshPath(const StaticMesh* mesh)const{for(const auto& [path,weak]:meshes_){const auto alive=weak.lock();if(alive&&alive.get()==mesh)return path;}return {};}
    ActorSpawner(ActorDispatch& actors,const ActorDefinitions& definitions,const std::filesystem::path& root):actors_(actors),definitions_(definitions),root_(root){}
    // Original fill (01345f00) loads every authored animation set; a state's SetName is a clip name.
    // Finds the clip across all sets. The engine set lookup (102ed4b0 -> 102fa000) returns the first clip with the
    // name in container order; set order then clip order is assumed to be that order. Multi-mesh definitions
    // select every mesh set (multi-part actor).
    ActorSpawnSelection locateClip(uint64_t handle,const std::string& definitionKey,const std::string& clip){
        const auto* definition=definitions_.find(definitionKey);
        if(!definition)throw std::runtime_error("actor definition absent");
        if(definition->meshes.empty())throw std::runtime_error("actor definition without mesh sets");
        for(size_t i=0;i<definition->animations.size();++i){
            const auto animation=animationSet(definition->animations[i].resolved);
            for(const auto& c:animation->clips)if(animationName(c.header)==clip)
                return ActorSpawnSelection{handle,definitionKey,clip,definition->meshes.size()==1?0:allMeshSets,i};
        }
        throw std::runtime_error("authored actor clip absent");
    }
    // First clip of the first animation set (used only when no animation template names the definition) [I].
    ActorSpawnSelection firstClip(uint64_t handle,const std::string& definitionKey){
        const auto* definition=definitions_.find(definitionKey);
        if(!definition || definition->meshes.empty() || definition->animations.empty())throw std::runtime_error("actor definition absent or without sets");
        const auto animation=animationSet(definition->animations[0].resolved);
        if(animation->clips.empty())throw std::runtime_error("actor animation set without clips");
        return ActorSpawnSelection{handle,definitionKey,animationName(animation->clips.front().header),definition->meshes.size()==1?0:allMeshSets,0};
    }
    // Every clip of every animation set in set order, for the track mixer's set-name lookup.
    ActorClipLibrary clipLibrary(const std::string& definitionKey){
        const auto* definition=definitions_.find(definitionKey);if(!definition)throw std::runtime_error("actor definition absent");
        ActorClipLibrary library;
        for(const auto& set:definition->animations){const auto animation=animationSet(set.resolved);
            for(const auto& c:animation->clips)library.add(std::shared_ptr<const AnimationClip>(animation,&c));}
        return library;
    }
    void spawn(const ActorSpawnSelection& request){
        if(!request.handle || actors_.contains(request.handle))throw std::runtime_error("invalid actor spawn handle");
        const auto* definition=definitions_.find(request.definition);
        if(!definition || (request.meshSet!=allMeshSets && request.meshSet>=definition->meshes.size()) || request.animationSet>=definition->animations.size() || definition->meshes.empty())throw std::runtime_error("actor spawn set absent");
        std::vector<std::shared_ptr<const StaticMesh>> parts;
        if(request.meshSet==allMeshSets)for(const auto& m:definition->meshes)parts.push_back(meshSet(m.resolved));
        else parts.push_back(meshSet(definition->meshes[request.meshSet].resolved));
        const auto animation=animationSet(definition->animations[request.animationSet].resolved);
        const AnimationClip* selected=nullptr;
        for(const auto& clip:animation->clips)if(animationName(clip.header)==request.clip){selected=&clip;break;}  // first match (102fa000)
        if(!selected)throw std::runtime_error("authored actor clip absent");
        // Aliasing owner retains the entire original animation resource. The
        // dispatcher validates the skeleton/full-body contract before publishing.
        std::shared_ptr<const AnimationClip> clip(animation,selected);
        actors_.create(request.handle,std::move(parts),std::move(clip));
        for(auto i=meshes_.begin();i!=meshes_.end();)if(i->second.expired())i=meshes_.erase(i);else ++i;
        for(auto i=animations_.begin();i!=animations_.end();)if(i->second.expired())i=animations_.erase(i);else ++i;
    }
};
}
