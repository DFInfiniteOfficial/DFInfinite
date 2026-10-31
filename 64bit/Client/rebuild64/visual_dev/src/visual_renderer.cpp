#include "visual_integration.hpp"
#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include "material_resolution.hpp"
#include "mw_core.hpp"
#include <set>
#include <tuple>
#include "../../native/df64_paths.hpp"
namespace df64::visual {
namespace {
const ActorMatrix identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
void scalar(LegacyEffect& e,const char* name,float v){if(e.declares(name)){const auto h=e.get()->GetParameterBySemantic(nullptr,name);graphicsCheck(e.get()->SetFloat(h,v),"visual scalar");}}
}
struct VisualRenderer::Impl {
    ActorMatrix view=identity,projection=identity;
    ComPtr<IDirect3DDevice9> device;VisualSystem& visuals;const ResourceCatalog& catalog;
    const std::filesystem::path root=df64path::data();const render::ShaderSources sources=loadOriginalShaderSources();
    struct Mesh {GpuMesh gpu;};
    std::map<const StaticMesh*,std::pair<std::weak_ptr<const StaticMesh>,ActorReferencePose>> references;
    std::map<const StaticMesh*,std::pair<std::weak_ptr<const StaticMesh>,Mesh>> meshes;
    std::set<std::tuple<uint64_t,const StaticMesh*,uint32_t>> tracedMaterials;
    std::map<std::string,GpuTexture> textures;std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
    Impl(IDirect3DDevice9* d,VisualSystem& v,const ResourceCatalog& c):device(d),visuals(v),catalog(c){}
    IDirect3DBaseTexture9* texture(const std::string& name){
        const auto* resource=catalog.byName(name);if(!resource)resource=resolveDdsTexture(catalog,name);
        if(!resource){std::string path=name;for(auto& c:path)if(c=='\\')c='/';resource=catalog.byName("texture/"+path);}
        if(!resource)throw std::runtime_error("visual texture missing: "+name);
        auto found=textures.find(resource->name);if(found==textures.end())found=textures.emplace(resource->name,uploadTexture(device.Get(),readTexture(readAsset(root/resource->name)))).first;return found->second.base();
    }
    void bind(LegacyEffect& e,const ShaderDefinition& shader,const PartState& part,uint32_t material,const WorldActor& actor,const ActorMatrix& world,const ActorMatrix& vp,float time,float delta,const render::EnvironmentLighting& lighting){
        const auto& source=part.mesh->materials.at(material);std::string textureName;
        if(!source.textureNames.empty())textureName=animationName(source.textureNames[0]);
        if(const auto t=part.textures.find(material);t!=part.textures.end())textureName=t->second;
        if(actor.textures){const auto t=actor.textures->find({static_cast<uint32_t>(&part-&visuals.object(actor.handle).parts[0]),material});if(t!=actor.textures->end())textureName=t->second;}
        wchar_t profile[2]{};if(tracedMaterials.size()<128 && GetEnvironmentVariableW(L"DF64_PROFILE",profile,2)&&profile[0]==L'1' && tracedMaterials.emplace(actor.handle,part.mesh.get(),material).second)mw::logInfo("VisualMaterial","actor "+std::to_string(actor.handle)+" material "+std::to_string(material)+" shader "+shader.name()+" texture "+textureName+" ambient "+std::to_string(part.materials.at(material).ambient[0]));
        if(e.declares("REPTextureDirect"))e.texture("REPTextureDirect",texture(textureName));
        for(const auto& req:shader.textures){const auto semantic="REPTexture"+std::to_string(req.slot);if(!e.declares(semantic.c_str()))continue;
            e.texture(semantic.c_str(),texture(req.name=="SF_DEFAULT"?textureName:req.name));}
        if(e.declares("REEnvGlobalEnvironmentMap"))e.texture("REEnvGlobalEnvironmentMap",texture("texture/env_map.dds"));
        e.environmentLighting(lighting);if(e.declares("REEnvPlanetaryLightDir1"))e.vector3("REEnvPlanetaryLightDir1",render::planetaryLightDir1(lighting));
        if(e.declares("REPWorldMatrix"))e.matrix("REPWorldMatrix",world);
        if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",view);if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",projection);if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",vp);
        if(e.declares("REPTimeParams"))e.vector("REPTimeParams",{time,delta,time,std::sin(time)});
        const auto& colour=part.materials.at(material);
        if(e.declares("REPMaterialAmbient"))e.vector("REPMaterialAmbient",colour.ambient);
        if(e.declares("REPMaterialDiffuse"))e.vector("REPMaterialDiffuse",colour.diffuse);scalar(e,"REPMaterialPower",colour.power);
        // 013a6670: local material and object globals are independent semantics,
        // regardless of the selected global/material shader.
        if(e.declares("REPGlobalMaterialAmbient"))e.vector("REPGlobalMaterialAmbient",part.objectMaterial.ambient);
        if(e.declares("REPGlobalMaterialDiffuse"))e.vector("REPGlobalMaterialDiffuse",part.objectMaterial.diffuse);
        scalar(e,"REPGlobalMaterialPower",part.objectMaterial.power);
        // Deterministic GUID hash: exact original conversion is recorded in
        // evidence/0124b920.txt; final normalized value is supplied here.
        const uint64_t hash=actor.handle*0x08088405ull+1;const uint32_t lo=static_cast<uint32_t>(hash);
        const uint32_t mixed=static_cast<uint32_t>((uint64_t(lo)*0x7fffffffull)>>32);
        scalar(e,"REPGUIDUnique",static_cast<float>(mixed)*(1.0f/2147483647.0f));
    }
};
VisualRenderer::VisualRenderer(IDirect3DDevice9* d,VisualSystem& v,const ResourceCatalog& c):impl_(std::make_unique<Impl>(d,v,c)){}
VisualRenderer::~VisualRenderer()=default;
ActorWorldStats VisualRenderer::draw(ActorDispatch& actors,const std::vector<WorldActor>& placed,const std::array<float,16>& vp,float time,float delta,const render::EnvironmentLighting& lighting,const ActorMatrix* view,const ActorMatrix* projection){
    auto& s=*impl_;s.view=view?*view:identity;s.projection=projection?*projection:identity;ActorWorldStats stats;
    for(const auto& actor:placed){++stats.actors;if(!s.visuals.renderable(actor.handle)||!s.visuals.visible(actor.handle))continue;
        try{
            const auto& visual=s.visuals.object(actor.handle);const bool animated=actors.contains(actor.handle);const auto pose=animated?s.visuals.pose(actor.handle):std::vector<ActorMatrix>{};
            const auto placement=s.visuals.world(actor.handle,actor.placement);const auto world=animated?actorMultiply(actorContainerScale(),placement):placement;
            const ActorReferencePose* reference=nullptr;
            if(animated){const auto source=actors.mesh(actor.handle);auto found=s.references.find(source.get());if(found==s.references.end()||found->second.first.expired())found=s.references.insert_or_assign(source.get(),std::make_pair(std::weak_ptr<const StaticMesh>(source),buildActorReferencePose(source->bones))).first;reference=&found->second.second;}bool drew=false;
            for(const auto& part:visual.parts){if(!part.visible)continue;const auto& mesh=*part.mesh;
                if(mesh.animated&&(mesh.skinInfo[0]!=2||mesh.stride!=48))throw std::runtime_error("visual skin layout unsupported");
                auto cached=s.meshes.find(part.mesh.get());if(cached==s.meshes.end()||cached->second.first.expired()){
                    Impl::Mesh value{uploadMesh(s.device.Get(),prepareMesh(mesh))};cached=s.meshes.insert_or_assign(part.mesh.get(),std::make_pair(std::weak_ptr<const StaticMesh>(part.mesh),std::move(value))).first;++stats.meshUploads;}
                const auto& gpu=cached->second.second.gpu;
                graphicsCheck(s.device->SetVertexDeclaration(gpu.declaration.Get()),"visual declaration");graphicsCheck(s.device->SetStreamSource(0,gpu.vertices.Get(),0,gpu.stride),"visual vertices");graphicsCheck(s.device->SetIndices(gpu.indices.Get()),"visual indices");
                std::map<uint32_t,std::array<uint32_t,4>> attributes;for(const auto& sm:mesh.skinMaterials)attributes[sm.fields[1]]={sm.fields[2],sm.fields[3],sm.fields[4],sm.fields[5]};
                for(uint32_t material=0;material<mesh.materials.size();++material){const auto* shader=s.visuals.shader(part.globalEnabled?part.globalShader:part.materialShaders.at(material));if(!shader)throw std::runtime_error("visual shader unresolved");
                    auto& effect=s.effects[shader->name()];if(!effect){effect=std::make_unique<LegacyEffect>(s.device.Get(),s.sources,shader->effect(),LegacyCompiler::ExperimentalD3DX31);effect->technique(shader->defaultTechnique());}
                    s.bind(*effect,*shader,part,material,actor,world,vp,time,delta,lighting);
                    const auto draw=[&](const std::array<uint32_t,4>& range){UINT passes=0;auto* fx=effect->get();graphicsCheck(fx->Begin(&passes,0),"visual begin");bool passOpen=false;
                        try{for(UINT p=0;p<passes;++p){graphicsCheck(fx->BeginPass(p),"visual pass");passOpen=true;graphicsCheck(s.device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,range[2],range[3],range[0]*3,range[1]),"visual draw");const auto hr=fx->EndPass();passOpen=false;graphicsCheck(hr,"visual end pass");}}
                        catch(...){if(passOpen)(void)fx->EndPass();(void)fx->End();throw;}graphicsCheck(fx->End(),"visual end");++stats.subsets;drew=true;};
                    if(mesh.animated){for(const auto& subset:mesh.skinMaterials)if(subset.fields[0]==material){std::vector<ActorMatrix> palette(26,identity);std::array<bool,26> used{};
                            for(const auto& b:subset.boneMapping){if(b[0]>=26||b[1]>=pose.size()||used[b[0]])throw std::runtime_error("visual bone mapping invalid");used[b[0]]=true;palette[b[0]]=actorMultiply(actorMultiply(reference->inverse.at(b[1]),pose[b[1]]),world);}
                            effect->skinPalette(palette);draw(attributes.at(subset.fields[1]));}}
                    else{const auto range=meshSubsetRange(mesh,material);draw({range.firstFace,range.faceCount,range.firstVertex,range.vertexCount});}
                }
            }
            if(drew)++stats.drawn;
        }catch(const std::exception& e){++stats.unsupported;++stats.reasons[e.what()];mw::Unimplemented::get().report("visual render",0,actor.definition,e.what());}
    }
    // Clear every bound texture, including damage/cube maps. D3DX retains COM refs.
    for(auto& item:s.effects){D3DXEFFECT_DESC desc{};auto* e=item.second->get();if(SUCCEEDED(e->GetDesc(&desc)))for(UINT i=0;i<desc.Parameters;++i){auto h=e->GetParameter(nullptr,i);D3DXPARAMETER_DESC p{};if(SUCCEEDED(e->GetParameterDesc(h,&p))&&p.Class==D3DXPC_OBJECT&&(p.Type==D3DXPT_TEXTURE||p.Type==D3DXPT_TEXTURE2D||p.Type==D3DXPT_TEXTURECUBE))(void)e->SetTexture(h,nullptr);}}
    for(auto i=s.meshes.begin();i!=s.meshes.end();)if(i->second.first.expired())i=s.meshes.erase(i);else ++i;
    for(auto i=s.references.begin();i!=s.references.end();)if(i->second.first.expired())i=s.references.erase(i);else ++i;
    return stats;
}
}
