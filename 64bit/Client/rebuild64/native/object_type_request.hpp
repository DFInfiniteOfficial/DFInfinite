#pragma once
#include "actor_object_requests.hpp"
#include "physics_sim.hpp"
#include "proxy_structs.gen.hpp"
namespace df64 {
//01304830: bit1 updates engine object+dc in active OR retired map. Unknown=-1;
// absent bit1 returns0 without lookup. Java bdf sends its ResourceType here.
inline int32_t objectTypeRequest(const mw::Record& record,ActorObjectRequests& objects,phys::StaticScene& scene){
    const auto q=mw::px::P370_bft::from(record);if(!(q.cpd&1))return 0;
    auto* collision=scene.findEngine(q.bT);
    if(!objects.resourceType(q.bT,q.ObjectType)&&!collision)return -1;
    if(collision)collision->resourceType=q.ObjectType;
    return 0;
}
inline void restoreObjectResourceTypes(const ActorObjectRequests& objects,phys::StaticScene& scene){
    // An assembled-mesh sync may rebuild its collision record. Preserve the
    // explicit runtime type including zero/negative signed values after that sync.
    objects.resourceTypes([&](uint64_t id,int32_t type){if(auto* object=scene.findEngine(id))object->resourceType=type;});
}
}
