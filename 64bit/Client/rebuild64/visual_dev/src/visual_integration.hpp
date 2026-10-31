#pragma once
#include "actor_world.hpp"
#include "actor_spawn.hpp"
#include "world_bindings.hpp"
#include "proxy_runtime.hpp"
#include <functional>
namespace df64::visual {
struct MaterialState {
    std::array<float,4> ambient{0,0,0,0},diffuse{1,1,1,1};float power=0;
};
struct PartState {
    std::shared_ptr<const StaticMesh> mesh;
    std::string globalShader;bool globalEnabled=true,visible=true;
    MaterialState objectMaterial;
    std::vector<MaterialState> materials;
    std::vector<std::string> materialShaders;
    std::map<uint32_t,std::string> textures;
};
struct VisualObject {
    std::string definition;std::vector<PartState> parts;bool shadow=true,visible=true;float scale=1;
};
// Sidecar visual state. Never replaces or resets the actor's existing mixer on
// equipment changes. Render and attachment transforms consume this state.
class VisualSystem {
public:
    struct Host {
        std::function<void(const mw::Record&)> post;
        std::function<bool(uint64_t,ActorPlacement&)> placement;
        std::function<bool(uint64_t)> visible;
        // Optional physics integration. Return false when attachment policy
        // cannot be implemented; requests fail explicitly rather than fake success.
        std::function<bool(uint64_t,bool,bool)> attachmentPhysics;
        std::function<void(uint64_t,const ActorPlacement&)> attachmentPlacement;
        std::function<void(uint64_t,bool)> setVisibility;
    };
    VisualSystem(ActorDispatch& actors,ActorSpawner& spawner,const ActorDefinitions& definitions,
        const ShaderDefinitions& shaders,const ResourceCatalog& catalog,const WorldBindings& bindings,Host host);
    ~VisualSystem();
    static bool handles(uint16_t id);
    bool dispatch(const mw::Record& request,double now);
    void host(Host value);
    void advanceActor(uint64_t guid,double now,double delta,bool automatic);
    void tick(double now);
    void track(uint64_t guid,const std::string& definition);
    void forget(uint64_t guid);
    bool renderable(uint64_t guid)const;
    VisualObject& object(uint64_t guid);
    const ShaderDefinition* shader(const std::string& name)const;
    std::vector<ActorMatrix> pose(uint64_t guid)const;
    // Computes final world placement after animation (no physics placement rewrite).
    ActorMatrix world(uint64_t guid,const ActorPlacement& placement)const;
    bool visible(uint64_t guid)const;
    std::optional<uint64_t> attachmentParent(uint64_t guid)const; // read-only render-list classification
    // Read-only (Unity scene mirror): the parent of an attached object and the parent bone it follows (-1 when the
    // attachment is object-to-object, 0x14c / 0x3b2), and the resource path of a part mesh ("" when unknown).
    struct AttachmentLink {uint64_t parent=0;int32_t bone=-1;};
    std::optional<AttachmentLink> attachmentLink(uint64_t guid)const;
    // Read-only (Unity mirror v1.5): every attachment as (child, link) in one pass, in attachmentLink's order (first match wins).
    void forEachAttachmentLink(const std::function<void(uint64_t,const AttachmentLink&)>& visit)const;
    std::string meshName(const StaticMesh* mesh)const;
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
class VisualRenderer {
    struct Impl;std::unique_ptr<Impl> impl_;
public:
    VisualRenderer(IDirect3DDevice9* device,VisualSystem& visuals,const ResourceCatalog& catalog);
    ~VisualRenderer();
    ActorWorldStats draw(ActorDispatch& actors,const std::vector<WorldActor>& placed,const std::array<float,16>& vp,float time,float delta,const render::EnvironmentLighting& lighting,const ActorMatrix* view=nullptr,const ActorMatrix* projection=nullptr);
};
}
