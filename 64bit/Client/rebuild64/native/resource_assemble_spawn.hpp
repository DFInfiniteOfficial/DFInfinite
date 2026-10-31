#pragma once
#include "actor_spawn.hpp"
#include "animation_templates.hpp"
#include <array>
#include <cctype>
#include <functional>
#include <optional>
namespace df64 {
// Original ResourceAssembleSpawnRequest flow, recovered from the UNPATCHED sfmiddleware.dll
// (evidence: OBJECT_REQUESTS_T18_SHADERS.md, ACTOR_ASSEMBLE_PATH.md, reports/assemble_spawn_evidence.json):
//   Java gws (request type 10) -> marshal 01063050 -> native request 0xae (ctor 0105bd20, 0x128 bytes)
//   -> RenderResourceRequest dispatcher 01234590 -> handler 01234a10 (SFResourceManager.cpp)
//   -> nested SFObjectSpawnRequest 0x1d6 -> 013de9d0 placement -> reply 0x229
//   -> 01236290 builds ResourceAssembleSpawnResponse 0xb7 (Java eyu, response type 4).
// This models the in-process request/response contract. It is NOT a network wire decoder. The 0x229
// reply of 013de9d0 is computed by SpawnPlacementService (spawn_placement.hpp, terrain-only collision world)
// or supplied by the caller.
namespace assemble_ids {
constexpr uint16_t request=0xae,response=0xb7,objectSpawnRequest=0x1d6,objectSpawnReply=0x229;
// Native +0x44 (Java gws.hLs, constants ajn/ajo). 0x10: spawn under the supplied ObjectGUID (Java: known
// engine GUID). 0x20: spawn under a GUID produced by the engine GUID service from ObjectGUID (Java: own GUID).
constexpr int32_t spawnWithObjectGuid=0x10,spawnWithGeneratedGuid=0x20;
constexpr int32_t statusOk=0,statusFailed=-1,statusXmlMissing=-5;
}
// SFObjectSpawnRequest template (native 0x1d6, 0x98 bytes, ctor 00fa3380; nested at +0x68 inside 0xae; Java gng).
// Field names: reflection 00fbbxxx (alphabetical: AllowSpawnOnResourceTypes ... SweepToTriCenter) matched to the
// JNI field-ID cache order of Java gng; offsets from the readers 013de9d0/013df6e0/013def60/013df9c0/013e0710.
// Defaults are the native constructor's (zero); Java senders fill them through cyb (see javaSpawn* below).
struct ObjectSpawnTemplate {
    uint32_t type=0;                       // +0x40 Java gng.Type: 1/2 object lookup, 0x10/0x20/0x40/0x80 mode, 0x100/0x200/0x400 candidates
    std::vector<int32_t> allowSpawnOnResourceTypes;  // +0x30 Java huW
    bool alignWithTriNormal=false;         // +0x44 Java gfR
    float contactSweepConeAngle=0;         // +0x48 Java fhS
    bool forceInsertExactlyAtPosition=false;  // +0x4c Java huX
    bool forceSpawn=false;                 // +0x4d Java fhZ
    bool ignoreDynamicObjects=false;       // +0x4e Java eCD
    uint32_t ignorePhysicsObjectTypes=0;   // +0x50
    int32_t numContactSweepTries=0;        // +0x54 Java fhR
    int32_t numRandomSpawnTries=0;         // +0x58 Java fhL
    int32_t numSphereShells=0;             // +0x5c Java huY
    std::array<float,3> position{};        // +0x60
    bool positionIsInLiquid=false;         // +0x6c Java fhD
    float radius=0;                        // +0x70 Java Radius
    std::array<float,3> rayDir{};          // +0x74 Java fhK
    float rayLength=0;                     // +0x80 Java fhQ
    std::array<float,4> rotation{0,0,0,1}; // +0x84 D3DXQUATERNION x,y,z,w (copied unchanged into the object, then normalized)
    bool sweepToTriCenter=false;           // +0x94 Java gfQ
};
// Java cyb.a(): common defaults of every Java-built spawn request.
inline ObjectSpawnTemplate javaSpawnDefaults(){
    ObjectSpawnTemplate s;s.type=1|0x10|0x200;s.forceSpawn=true;s.positionIsInLiquid=false;s.ignoreDynamicObjects=false;s.numRandomSpawnTries=50;
    s.alignWithTriNormal=false;s.sweepToTriCenter=false;s.numContactSweepTries=10;s.contactSweepConeAngle=0.31415927f;s.radius=100.0f;s.rayLength=100.0f;s.numSphereShells=10;
    return s;
}
// cyb.alI(): grounded monsters and players (radius 25, overridden by the physics radius when > 0).
inline ObjectSpawnTemplate javaSpawnGrounded(){auto s=javaSpawnDefaults();s.radius=25.0f;s.type=1|0x10|0x200;return s;}
// cyb.alK(): exact insert at the position (biw.NW()).
inline ObjectSpawnTemplate javaSpawnExact(){auto s=javaSpawnDefaults();s.forceSpawn=true;s.forceInsertExactlyAtPosition=true;s.type=1|0x100;return s;}
// Native 0xae field order/types: ctor 0105bd20 + handler 01234a10; names: reflection 01063680 / Java gws.
struct ResourceAssembleSpawnRequest {
    uint64_t requestingObjectGuid=0;  // +0x00  Java egv.ada
    bool assignGuid=false;            // +0x10  Java gws.V
    std::string meshVersion;          // +0x14  Java gws.ajv
    int32_t objectType=0;             // +0x30  Java gws.ObjectType; >0 overrides the assembled object's type
    uint64_t ownerGuid=0;             // +0x38  Java gws.eQ
    bool preload=false;               // +0x40  Java gws.ajt; true = fill render object + collision scheme
    int32_t actionType=0;             // +0x44  Java gws.hLs (0x10 / 0x20)
    int32_t type=0;                   // +0x48  Java gws.hLr (senders use 1); not read by 01234a10
    std::string shaderVersion;        // +0x4c  Java gws.aju
    ObjectSpawnTemplate spawn;        // +0x68  Java gws.cvc
    std::string xmlFilename;          // +0x100 Java gws.aeI = template SFWorldMeshObject (e.g. animations/x.xml)
    uint64_t objectGuid=0;            // +0x120 Java gws.bT
};
struct ObjectSpawnRequest {uint64_t requestingObjectGuid=0,objectGuid=0;ObjectSpawnTemplate spawn;};
struct ObjectSpawnReply {uint64_t requestingObjectGuid=0,objectGuid=0;int32_t result=0;std::array<float,3> position{};std::array<float,4> rotation{0,0,0,1};};
struct ResourceAssembleSpawnResponse {
    uint64_t requestingObjectGuid=0,objectGuid=0;   // +0x00, +0x10
    std::string error;                              // +0x18
    std::array<float,3> position{};                 // +0x34
    int32_t objectType=-1;                          // +0x40 (01236290 writes -1 on the spawn-reply path)
    int32_t status=0;                               // +0x44
    std::array<float,4> rotation{0,0,0,1};          // +0x48
    bool rebuildUnsupported=false;                  // NOT original: assembler branch not reconstructed here
};
struct AssembleSpawnOutcome {std::optional<ResourceAssembleSpawnResponse> immediate;std::optional<ObjectSpawnRequest> spawn;bool renderObjectCreated=false;};

class ResourceAssembleSpawnService {
public:
    using GuidService=std::function<uint64_t(uint64_t)>;
private:
    ActorSpawner& spawner_;ActorDispatch& actors_;const ActorDefinitions& definitions_;std::filesystem::path root_;GuidService guids_;
    struct Pending {uint64_t requestingObjectGuid=0;};
    std::map<uint64_t,Pending> pending_;  // original: map at manager+0xc0 keyed by the spawn GUID
    std::map<uint64_t,ObjectSpawnReply> placements_;
    static ResourceAssembleSpawnResponse failure(const ResourceAssembleSpawnRequest& r,int32_t status,std::string error){
        ResourceAssembleSpawnResponse out;out.requestingObjectGuid=r.requestingObjectGuid;out.objectGuid=r.objectGuid;out.objectType=-1;out.status=status;out.error=std::move(error);return out;
    }
public:
    ResourceAssembleSpawnService(ActorSpawner& spawner,ActorDispatch& actors,const ActorDefinitions& definitions,const std::filesystem::path& dataRoot,GuidService guids)
        :spawner_(spawner),actors_(actors),definitions_(definitions),root_(dataRoot),guids_(std::move(guids)){}
    // 01253010: the XML name is lowercased byte by byte (tolower) before the cache/load.
    static std::string normalizeXmlName(const std::string& name){std::string out(name);for(auto& c:out)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return out;}
    // XML names are relative to dfdata/xml (in-data references such as animations/x_dynhit_config.xml,
    // and 01364df0 prefixes "/xml/" for resource IDs). The compiled catalog is keyed by that path.
    // Authored templates use both '/' and '\' (e.g. animations\aelder.xml); the original passes the name to the
    // Windows file system, where both separate path components. The rebuild maps '\' to '/' for lookup.
    static std::string relativeXmlPath(const std::string& xmlFilename){auto out=normalizeXmlName(xmlFilename);for(auto& c:out)if(c=='\\')c='/';return out;}
    static std::string catalogKey(const std::string& xmlFilename){return "xml/"+relativeXmlPath(xmlFilename);}
    // Explicit selection (diagnostics only): the caller supplies sets and clip; the definition always comes
    // from the request.
    AssembleSpawnOutcome process(const ResourceAssembleSpawnRequest& request,const ActorSpawnSelection& selection){
        return run(request,[&](uint64_t handle,const std::string& key){ActorSpawnSelection chosen=selection;chosen.handle=handle;chosen.definition=key;return chosen;},nullptr);
    }
    // Original-derived selection: the Java object's animation template must name this XML as its
    // SFWorldMeshObject; the first clip is igg.bDV()'s initial state (pending state, default ID 3 /
    // "normal_idle"), found across all animation sets of the definition (all sets are filled by 01345f00).
    AssembleSpawnOutcome process(const ResourceAssembleSpawnRequest& request,const AnimationTemplates& templates,const std::string& templateName,int32_t pendingState=AnimationTemplates::defaultStateId,InitialAnimation* initialOut=nullptr){
        const auto* t=templates.find(templateName);
        if(!t)throw std::runtime_error("animation template absent");
        if(catalogKey(t->worldMesh)!=catalogKey(request.xmlFilename))throw std::runtime_error("animation template does not name the requested XML");
        InitialAnimation initial;std::string unresolved;
        try{initial=templates.initial(templateName,pendingState);}catch(const std::exception& e){unresolved=e.what();}
        if(initialOut)*initialOut=initial;
        return run(request,[&](uint64_t handle,const std::string& key){
            if(!unresolved.empty())throw std::invalid_argument(unresolved);
            try{return spawner_.locateClip(handle,key,initial.clip);}catch(const std::exception& e){throw std::invalid_argument(e.what());}
        },&unresolved);
    }
private:
    template<class Select> AssembleSpawnOutcome run(const ResourceAssembleSpawnRequest& request,Select select,std::string*){
        AssembleSpawnOutcome outcome;
        const auto name=relativeXmlPath(request.xmlFilename);
        bool safe=!name.empty() && name.find(':')==std::string::npos && name[0]!='/';
        for(size_t start=0;safe;){const auto end=name.find('/',start);const auto part=name.substr(start,end==std::string::npos?end:end-start);if(part.empty()||part=="."||part=="..")safe=false;if(end==std::string::npos)break;start=end+1;}
        std::error_code ec;
        if(!safe || !std::filesystem::is_regular_file(root_/"xml"/std::filesystem::path(name),ec)){
            outcome.immediate=failure(request,assemble_ids::statusXmlMissing,"Could not find the XMLFile :"+request.xmlFilename);return outcome;
        }
        const auto key=catalogKey(request.xmlFilename);
        const auto* definition=definitions_.find(key);
        if(!definition){auto out=failure(request,assemble_ids::statusFailed,"rebuild64: assembler for this RenderInformation is not reconstructed: "+key);out.rebuildUnsupported=true;outcome.immediate=out;return outcome;}
        uint64_t spawnGuid=request.objectGuid;
        if(request.actionType==assemble_ids::spawnWithGeneratedGuid){if(!guids_)throw std::runtime_error("engine GUID service absent");spawnGuid=guids_(request.objectGuid);}
        const bool spawns=request.actionType==assemble_ids::spawnWithObjectGuid || request.actionType==assemble_ids::spawnWithGeneratedGuid;
        if(request.preload){
            if(!spawnGuid || actors_.contains(spawnGuid) || pending_.count(spawnGuid))throw std::runtime_error("assembled actor GUID invalid or already present");
            ActorSpawnSelection chosen;
            // Selection failures are rebuild gaps (multi-part meshes, undecoded state templates, clip
            // absent or ambiguous), not original statuses; they never publish an actor.
            try{chosen=select(spawnGuid,key);}catch(const std::invalid_argument& e){
                auto out=failure(request,assemble_ids::statusFailed,std::string("rebuild64: initial animation unresolved: ")+e.what());out.rebuildUnsupported=true;outcome.immediate=out;return outcome;
            }
            try{spawner_.spawn(chosen);}catch(const std::exception&){
                outcome.immediate=failure(request,assemble_ids::statusFailed,"Could not fill Renderobject: "+request.xmlFilename);return outcome;
            }
            outcome.renderObjectCreated=true;
        }
        // Other action types assemble without a spawn and 01234a10 posts no response.
        if(!spawns)return outcome;
        pending_[spawnGuid]=Pending{request.requestingObjectGuid};
        outcome.spawn=ObjectSpawnRequest{request.requestingObjectGuid,spawnGuid,request.spawn};
        return outcome;
    }
public:
    // 01236290 on a 0x229 reply: response carries the reply's GUIDs, result, position and rotation.
    ResourceAssembleSpawnResponse complete(const ObjectSpawnReply& reply){
        const auto it=pending_.find(reply.objectGuid);
        if(it==pending_.end() || it->second.requestingObjectGuid!=reply.requestingObjectGuid)throw std::runtime_error("spawn reply without pending assemble request");
        pending_.erase(it);
        ResourceAssembleSpawnResponse out;out.requestingObjectGuid=reply.requestingObjectGuid;out.objectGuid=reply.objectGuid;
        out.status=reply.result;out.objectType=-1;out.position=reply.position;out.rotation=reply.rotation;
        // A negative result makes 01236290 submit SFObjectRemoveRequest 0x7e (mode 2) for the assembled object.
        if(reply.result>=0)placements_[reply.objectGuid]=reply;
        else if(actors_.contains(reply.objectGuid))actors_.remove(reply.objectGuid);
        return out;
    }
    const ObjectSpawnReply* placement(uint64_t guid)const{const auto it=placements_.find(guid);return it==placements_.end()?nullptr:&it->second;}
    size_t pending()const{return pending_.size();}
};
}
