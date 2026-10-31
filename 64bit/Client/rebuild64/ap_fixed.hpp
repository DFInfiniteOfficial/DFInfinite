#pragma once
#include "physics_sim.hpp"
#include "actor_world.hpp"
#include <map>
namespace df64::visual {
// Optional cross-cast interface, implemented by the proposed middleware copy.
// Keeps original controller objects, never rebuilds them from replayed requests.
struct AttachmentPhysics {
    virtual ~AttachmentPhysics()=default;
    virtual bool visualAttach(uint64_t guid,bool attach,bool collision)=0;
    virtual void visualFollow(uint64_t guid,const ActorPlacement& placement)=0;
};
class AttachmentPhysicsState {
    struct Saved {std::shared_ptr<phys::WalkController> controller;std::vector<uint64_t> other;bool collision=true;};
    std::map<uint64_t,Saved> saved_;
public:
    template<class Walk,class Other> bool change(phys::Simulation& sim,Walk& walk,Other& other,uint64_t guid,bool attach,bool collision){
        auto* body=sim.body(guid);
        if(attach){
            if(saved_.count(guid))return false;
            Saved s;if(body){s.controller=body->controller;s.collision=body->collisionEnabled;}
            for(auto& item:other)if(item.second.object==guid&&item.second.attached)s.other.push_back(item.first);
            saved_.emplace(guid,s);
            if(body){if(body->controller)body->controller->attached=false;body->controller.reset();if(!collision)body->collisionEnabled=false;}
            for(auto g:s.other)other.at(g).attached=false;
            return true;
        }
        const auto it=saved_.find(guid);if(it==saved_.end())return true;
        // [2026-10-28 helm release] a detached body is simulated again: never leave it with collision off because the flag was
        // off when it was attached (a 0x88 collision toggle may have come in either order around the relation) - it stepped
        // nowhere (no gravity, no walking) after leaving a ship's helm; Java re-sends 0x88 fWp if it wants it off.
        if(body){body->collisionEnabled=true;body->streamControlled=false;body->vel={};body->nextVel={};body->force={};
            const auto controller=it->second.controller;
            if(controller){const auto found=walk.find(controller->guid);if(found!=walk.end()&&found->second==controller){
                if(body->controller&&body->controller!=controller)body->controller->attached=false;
                body->controller=controller;controller->attached=true;controller->objectGuid=guid;controller->active=true;controller->airSteps=42;}}
            phys::Simulation::wake(*body);
        }
        for(auto g:it->second.other){const auto found=other.find(g);if(found!=other.end()&&found->second.object==guid)found->second.attached=true;}
        saved_.erase(it);return true;
    }
    void follow(phys::Simulation& sim,uint64_t guid,const ActorPlacement& p){
        if(!saved_.count(guid))return;
        if(auto* body=sim.body(guid)){body->cur=body->next=body->engine=phys::fixOf(p.position);body->engineValid=true;body->rotation=p.rotation;}
    }
    void erase(uint64_t guid){saved_.erase(guid);}
};
}
