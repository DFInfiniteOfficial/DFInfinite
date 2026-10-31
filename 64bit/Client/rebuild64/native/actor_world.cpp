#include "actor_world.hpp"
#include "legacy_effect.hpp"
#include "actor_animation.hpp"
#include "material_resolution.hpp"
#include "asset_io.hpp"
#include <map>
#include <set>
#include "df64_paths.hpp"
namespace df64 {
struct ActorWorldRenderer::Impl {
    ComPtr<IDirect3DDevice9> device;const ActorDefinitions& definitions;const ShaderDefinitions& shaders;const ResourceCatalog& catalog;
    const std::filesystem::path root=df64path::data();
    const render::ShaderSources sources=loadOriginalShaderSources();
    struct Mesh {GpuMesh gpu;ActorReferencePose reference;std::vector<GpuTexture> textures;};
    std::map<const StaticMesh*,std::pair<std::weak_ptr<const StaticMesh>,Mesh>> meshes;
    std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
    std::map<std::string,GpuTexture> named;std::set<std::string> missing;   // runtime override textures by path
    GpuTexture environment;
    IDirect3DBaseTexture9* overrideTexture(const std::string& path){
        if(auto it=named.find(path);it!=named.end())return it->second.base();
        if(missing.count(path))return nullptr;
        std::string rel=path;for(auto& c:rel)if(c==static_cast<char>(0x5c))c='/';
        const bool safe=!rel.empty() && rel.find(':')==std::string::npos && rel.find("..")==std::string::npos && rel[0]!='/';
        try{if(safe){auto t=uploadTexture(device.Get(),readTexture(readAsset(root/L"texture"/std::filesystem::u8path(rel))));return named.emplace(path,std::move(t)).first->second.base();}}
        catch(const std::exception&){}
        missing.insert(path);return nullptr;
    }
    Impl(IDirect3DDevice9* d,const ActorDefinitions& a,const ShaderDefinitions& s,const ResourceCatalog& c):device(d),definitions(a),shaders(s),catalog(c){}
    // Same contract as the verified goblin fixture: two-bone skinning, 48-byte vertices, one texture.
    static const char* unsupported(const StaticMesh& mesh){
        if(mesh.skinInfo[0]!=2)return "skin influences per vertex not 2";
        if(mesh.stride!=48)return "vertex stride not 48";
        if(mesh.materials.empty() || mesh.skinMaterials.empty())return "no materials or skin subsets";
        // Skin subset fields (SF3DEngine SFAnimationMesh): field 0 = material ID (1030c6d0 builds
        // MaterialSkinMaterialMap[material] = skin subsets whose field 0 equals it, in index order); field 1 =
        // attribute ID, fields 2..5 = FaceStart, FaceCount, VertexStart, VertexCount (1030c830 writes the D3DX
        // attribute table entry [field 1]; DrawSubset 1020a8d0 issues DrawIndexedPrimitive(TRIANGLELIST, 0,
        // VertexStart, VertexCount, FaceStart*3, FaceCount)).
        for(const auto& m:mesh.materials)if(m.textureNames.size()!=1)return "material texture count not 1";
        for(const auto& sm:mesh.skinMaterials){if(sm.fields[0]>=mesh.materials.size())return "skin subset material index out of range";
            if(sm.fields[1]>=mesh.skinMaterials.size())return "skin subset attribute ID outside the attribute table";}
        return nullptr;
    }
};
ActorWorldRenderer::ActorWorldRenderer(IDirect3DDevice9* device,const ActorDefinitions& definitions,const ShaderDefinitions& shaders,const ResourceCatalog& catalog)
    :impl_(std::make_unique<Impl>(device,definitions,shaders,catalog)){}
ActorWorldRenderer::~ActorWorldRenderer()=default;
ActorWorldStats ActorWorldRenderer::draw(ActorDispatch& actors,const std::vector<WorldActor>& placed,const std::array<float,16>& viewProjection,float time,float delta,const render::EnvironmentLighting& lighting){
    auto& s=*impl_;ActorWorldStats stats;
    if(!std::isfinite(time)||!std::isfinite(delta)||time<0||delta<0)throw std::runtime_error("invalid actor frame time");
    const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    for(const auto& actor:placed){
        ++stats.actors;
        const auto* definition=s.definitions.find(actor.definition);if(!definition)throw std::runtime_error("world actor definition absent");
        const auto* shader=s.shaders.find(definition->globalShader);
        const char* actorReason=!shader?"global shader absent":!definition->globalEnabled?"global shader disabled":nullptr;
        if(actorReason){++stats.unsupported;stats.reasons[actorReason]++;continue;}
        const auto& parts=actors.parts(actor.handle);
        if(!s.environment.base())s.environment=uploadTexture(s.device.Get(),readTexture(readAsset(s.root/L"texture/env_map.dds")));
        auto& effect=s.effects[shader->name()];
        if(!effect){effect=std::make_unique<LegacyEffect>(s.device.Get(),s.sources,shader->effect(),LegacyCompiler::ExperimentalD3DX31);effect->technique(shader->defaultTechnique());}
        // SF3DEngine SFAnimationContainer: the constructor (102ead20) stores D3DXMatrixScaling(0.0254) at +0x70
        // and the frame update (102eaf80) uses Scale * WorldMatrix (10029040 -> D3DXMatrixMultiply) as the
        // skeleton root parent, so the palette is inverse reference * pose * Scale(0.0254) * placement. The
        // reference bones (and their inverses) are the container's RefBoneVector, taken from the first mesh
        // part (102ebad0); all parts share the palette.
        const auto world=actorMultiply(actorContainerScale(),actorPlacementMatrix(actor.placement));
        const auto& pose=actors.pose(actor.handle);
        const ActorReferencePose* reference=nullptr;size_t drawnParts=0;
        for(size_t partIndex=0;partIndex<parts.size();++partIndex){
            const auto& meshOwner=parts[partIndex];
            const auto& mesh=*meshOwner;
            if(const char* reason=Impl::unsupported(mesh)){++stats.unsupported;stats.reasons[reason]++;continue;}
            auto found=s.meshes.find(meshOwner.get());
            if(found==s.meshes.end() || found->second.first.expired()){
                Impl::Mesh value{uploadMesh(s.device.Get(),prepareMesh(mesh)),buildActorReferencePose(mesh.bones),{}};
                for(const auto& material:mesh.materials){
                    const auto* texture=resolveDdsTexture(s.catalog,animationName(material.textureNames[0]));
                    if(!texture)throw std::runtime_error("authored actor texture absent");
                    value.textures.push_back(uploadTexture(s.device.Get(),readTexture(readAsset(s.root/texture->name))));++stats.textureUploads;
                }
                found=s.meshes.insert_or_assign(meshOwner.get(),std::make_pair(std::weak_ptr<const StaticMesh>(meshOwner),std::move(value))).first;
                ++stats.meshUploads;
            }
            const auto& gpu=found->second.second;
            if(meshOwner==parts.front())reference=&gpu.reference;
            // Parts share the container reference; equal bones are enforced by ActorDispatch, so a part's own
            // reference is used when the first part itself is not drawable.
            const auto& inverse=(reference?*reference:gpu.reference).inverse;
            // Only shaders that declare it take the global environment map (e.g. the alpha-metal actor shader; the
            // player/human skin shaders do not).
            if(effect->declares("REEnvGlobalEnvironmentMap"))effect->texture("REEnvGlobalEnvironmentMap",s.environment.base());
            effect->environmentLighting(lighting);if(effect->declares("REEnvPlanetaryLightDir1"))effect->vector3("REEnvPlanetaryLightDir1",render::planetaryLightDir1(lighting));
            if(effect->declares("REPViewMatrix"))effect->matrix("REPViewMatrix",identity);effect->matrix("REPViewProjectionMatrix",viewProjection);
            if(effect->declares("REPTimeParams"))effect->vector("REPTimeParams",{time,delta,time,std::sin(time)});
            graphicsCheck(s.device->SetVertexDeclaration(gpu.gpu.declaration.Get()),"actor declaration");
            graphicsCheck(s.device->SetStreamSource(0,gpu.gpu.vertices.Get(),0,gpu.gpu.stride),"actor vertices");
            graphicsCheck(s.device->SetIndices(gpu.gpu.indices.Get()),"actor indices");
            // Attribute table: a later skin subset with the same attribute ID overwrites the earlier entry (1030c830).
            std::map<uint32_t,std::array<uint32_t,4>> attributes;
            for(const auto& subset:mesh.skinMaterials)attributes[subset.fields[1]]={subset.fields[2],subset.fields[3],subset.fields[4],subset.fields[5]};
            // SFAnimatedMeshRenderManager 100d9b20: per material (ascending), set its texture 0, then draw the skin
            // subsets of MaterialSkinMaterialMap[material] in index order.
            for(uint32_t material=0;material<mesh.materials.size();++material)for(const auto& subset:mesh.skinMaterials){
                if(subset.fields[0]!=material)continue;
                std::vector<ActorMatrix> palette(26,identity);std::array<bool,26> occupied{};
                for(const auto& mapping:subset.boneMapping){
                    if(mapping[0]>=26 || mapping[1]>=pose.size() || mapping[1]>=inverse.size() || occupied[mapping[0]])throw std::runtime_error("invalid actor skin mapping");
                    occupied[mapping[0]]=true;palette[mapping[0]]=actorMultiply(actorMultiply(inverse[mapping[1]],pose[mapping[1]]),world);
                }
                const auto& range=attributes.at(subset.fields[1]);
                IDirect3DBaseTexture9* texture=gpu.textures[material].base();
                if(actor.textures){const auto o=actor.textures->find({static_cast<uint32_t>(partIndex),material});
                    if(o!=actor.textures->end()){if(auto* t=s.overrideTexture(o->second))texture=t;}}
                effect->texture("REPTextureDirect",texture);effect->skinPalette(palette);UINT passes=0;
                // Same exception safety as particle_forward.cpp submit(): a failing pass still reaches EndPass/End, and
                // the texture bindings released at the end of this function are released before the error propagates.
                try{
                    graphicsCheck(effect->get()->Begin(&passes,0),"world actor effect");
                    try{for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect->get()->BeginPass(pass),"world actor pass");
                        try{graphicsCheck(s.device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,range[2],range[3],range[0]*3,range[1]),"world actor subset draw");}catch(...){effect->get()->EndPass();throw;}
                        graphicsCheck(effect->get()->EndPass(),"world actor end pass");}}
                    catch(...){effect->get()->End();throw;}
                    graphicsCheck(effect->get()->End(),"world actor effect end");
                }catch(...){
                    try{for(auto& [name,e]:s.effects){e->texture("REPTextureDirect",nullptr);if(e->declares("REEnvGlobalEnvironmentMap"))e->texture("REEnvGlobalEnvironmentMap",nullptr);}}catch(...){}
                    throw;}
                ++stats.subsets;
            }
            ++drawnParts;
        }
        if(drawnParts)++stats.drawn;
    }
    // D3DX effects retain texture references; drop them so released meshes free their textures.
    for(auto& [name,effect]:s.effects){effect->texture("REPTextureDirect",nullptr);if(effect->declares("REEnvGlobalEnvironmentMap"))effect->texture("REEnvGlobalEnvironmentMap",nullptr);}
    for(auto it=s.meshes.begin();it!=s.meshes.end();)if(it->second.first.expired())it=s.meshes.erase(it);else ++it;
    return stats;
}
}
