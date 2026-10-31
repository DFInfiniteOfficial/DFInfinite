#include "world_bindings.hpp"
#include "level.hpp"
#include "asset_io.hpp"
#include "material_resolution.hpp"
#include "shader_definitions.hpp"
#include "terrain.hpp"
#include "terrain_materials.hpp"
#include <set>
#include <iostream>
#include "df64_paths.hpp"
int main() {
    try {
        using namespace df64;
        WorldBindings bindings(readAsset(df64path::port()/L"out\\assets\\world_bindings.bin"));
        ResourceCatalog catalog(readAsset(df64path::port()/L"out\\assets\\archive_index.raw"));
        ShaderDefinitions shaders(readAsset(df64path::port()/L"out\\assets\\shader_definitions.bin"));
        TerrainMaterials terrainMaterials(readAsset(df64path::port()/L"out\\assets\\terrain_materials.bin"));
        Bytes terrainIdentity;size_t terrainLayers=0;
        for(const auto& entry:terrainMaterials.entries()){
            append32(terrainIdentity,entry.first);
            for(const auto& layer:entry.second.layers){
                for(const auto* s:{&layer.name,&layer.size}){append32(terrainIdentity,static_cast<uint32_t>(s->size()));terrainIdentity.insert(terrainIdentity.end(),s->begin(),s->end());}
                if(!resolveDdsTexture(catalog,layer.name+".dds"))throw std::runtime_error("unresolved terrain layer: "+layer.name);
                ++terrainLayers;
            }
        }
        Bytes shaderIdentity;size_t validDefaults=0;
        for(const auto& entry:shaders.entries()){
            const auto& d=entry.second;
            for(const auto& s:d.fields){append32(shaderIdentity,static_cast<uint32_t>(s.size()));shaderIdentity.insert(shaderIdentity.end(),s.begin(),s.end());}
            append32(shaderIdentity,static_cast<uint32_t>(d.textures.size()));
            for(const auto& t:d.textures){append32(shaderIdentity,t.slot);for(const auto* s:{&t.name,&t.type,&t.xml}){append32(shaderIdentity,static_cast<uint32_t>(s->size()));shaderIdentity.insert(shaderIdentity.end(),s->begin(),s->end());}}
            append32(shaderIdentity,static_cast<uint32_t>(d.xml.size()));shaderIdentity.insert(shaderIdentity.end(),d.xml.begin(),d.xml.end());
            try{d.defaultTechnique();++validDefaults;}catch(const std::runtime_error&){}
        }
        size_t textureResolved=0,textureMissing=0,textureEmpty=0;Bytes textureIdentity;
        std::map<std::string,std::vector<MeshSubsetRange>> meshRanges;
        std::set<std::string> terrainMeshes;size_t terrainDefinitions=0,terrainChunks=0,terrainPaletteTextures=0;
        size_t selectedSubsets=0,missingSubsetShaders=0,referencedTextureSlots=0,unboundDefaultSlots=0;
        Bytes surfaceIdentity;
        const std::filesystem::path dataRoot=df64path::data();
        for(const auto& entry:bindings.entries()){
            const auto& object=entry.second;const auto name=ResourceCatalog::normalizeName(object.mesh);
            if(terrainMeshes.count(name)){++terrainDefinitions;continue;}
            auto found=meshRanges.find(name);
            if(found==meshRanges.end()){
                const auto bytes=readAsset(dataRoot/L"mesh"/name);
                if(bytes.size()>=4 && std::string(bytes.begin(),bytes.begin()+4)=="SFTE"){
                    const auto terrain=readTerrain(bytes);
                    for(size_t i=0;i<terrain.materials.size();++i){
                        const auto& chunk=terrain.materials[i];
                        const auto* shader=authoredSubsetShader(object,static_cast<uint32_t>(i),shaders);
                        if(!shader)throw std::runtime_error("missing terrain subset shader: "+name);
                        const auto expected="terrain_new_"+std::to_string(chunk.palette.size())+"mat.teq";
                        if(ResourceCatalog::normalizeName(shader->fields[1])!=expected)throw std::runtime_error("terrain palette/shader mismatch: "+name);
                        for(auto id:chunk.palette){if(!terrainMaterials.find(id))throw std::runtime_error("unknown terrain palette ID");++terrainPaletteTextures;}
                        ++terrainChunks;
                    }
                    terrainMeshes.insert(name);++terrainDefinitions;continue;
                }
                const auto mesh=readStaticMesh(bytes);
                if(mesh.animated)throw std::runtime_error("world surface audit needs static mesh");
                std::vector<MeshSubsetRange> ranges;for(size_t i=0;i<mesh.materials.size();++i)ranges.push_back(meshSubsetRange(mesh,i));
                found=meshRanges.emplace(name,std::move(ranges)).first;
            }
            for(const auto& range:found->second){
                append32(surfaceIdentity,entry.first);
                for(auto v:{range.attribute,range.firstFace,range.faceCount,range.firstVertex,range.vertexCount})append32(surfaceIdentity,v);
                const auto* shader=authoredSubsetShader(object,range.attribute,shaders);
                const std::string shaderName=shader?shader->name():"";
                append32(surfaceIdentity,static_cast<uint32_t>(shaderName.size()));surfaceIdentity.insert(surfaceIdentity.end(),shaderName.begin(),shaderName.end());
                if(!shader){++missingSubsetShaders;continue;}++selectedSubsets;
                for(const auto& requirement:shader->textures){
                    ++referencedTextureSlots;
                    if(requirement.name=="SF_DEFAULT"){
                        const auto* value=authoredTextureOverride(object,range.attribute,requirement.slot);
                        if(!value || value->authoredName.empty())++unboundDefaultSlots;
                    }
                }
            }
        }
        for(const auto& entry:bindings.entries())for(const auto& t:entry.second.textures){
            append32(textureIdentity,entry.first);append32(textureIdentity,t.subset);append32(textureIdentity,t.slot);
            const auto* resource=t.authoredName.empty()?nullptr:resolveDdsTexture(catalog,t.authoredName);
            append32(textureIdentity,resource?resource->id:0xffffffff);
            if(t.authoredName.empty())++textureEmpty;else if(resource)++textureResolved;else ++textureMissing;
        }
        size_t levels=0,objects=0,resolved=0,meshes=0,textures=0;Bytes identity;
        for(const auto& file:std::filesystem::directory_iterator(df64path::data()/L"level")) {
            if(!file.is_regular_file() || file.path().extension()!=L".lvl")continue;
            const auto level=readLevel(readAsset(file.path()));++levels;
            for(const auto& o:level.objects){
                ++objects;const auto* b=bindings.find(o.typeId);if(!b)continue;++resolved;
                if(!b->mesh.empty())++meshes;textures+=b->textures.size();
            }
        }
        // Canonical decoded binding values provide an independent binary-reader oracle.
        for(const auto& entry:bindings.entries()) {const auto id=entry.first;const auto* b=&entry.second;
            append32(identity,id);
            for(const auto* s:{&b->source,&b->kind,&b->meshVersion,&b->mesh,&b->shaderVersion,&b->globalShader,&b->renderXml}) {
                append32(identity,static_cast<uint32_t>(s->size()));identity.insert(identity.end(),s->begin(),s->end());
            }
            append32(identity,b->globalEnabled?1:0);
            append32(identity,static_cast<uint32_t>(b->subsets.size()));
            for(const auto& s:b->subsets){append32(identity,s.slot);for(const auto* v:{&s.shader,&s.authoredSelector}){append32(identity,static_cast<uint32_t>(v->size()));identity.insert(identity.end(),v->begin(),v->end());}}
            append32(identity,static_cast<uint32_t>(b->textures.size()));
            for(const auto& t:b->textures){append32(identity,t.subset);append32(identity,t.slot);append32(identity,static_cast<uint32_t>(t.authoredName.size()));identity.insert(identity.end(),t.authoredName.begin(),t.authoredName.end());}
        }
        std::cout<<"{\"levels\":"<<levels<<",\"objects\":"<<objects<<",\"resolved\":"<<resolved<<",\"definitions\":"<<bindings.size()
            <<",\"placements_with_mesh_reference\":"<<meshes<<",\"texture_bindings\":"<<textures<<",\"binding_sha256\":"<<jsonString(sha256(identity))
            <<",\"definition_texture_resolved\":"<<textureResolved<<",\"definition_texture_missing\":"<<textureMissing
            <<",\"definition_texture_empty\":"<<textureEmpty
            <<",\"shader_definitions\":"<<shaders.entries().size()<<",\"valid_default_techniques\":"<<validDefaults
            <<",\"shader_definition_sha256\":"<<jsonString(sha256(shaderIdentity))
            <<",\"unique_world_meshes\":"<<meshRanges.size()<<",\"selected_material_subsets\":"<<selectedSubsets
            <<",\"terrain_meshes\":"<<terrainMeshes.size()<<",\"terrain_definitions\":"<<terrainDefinitions
            <<",\"terrain_chunks_verified\":"<<terrainChunks<<",\"terrain_palette_textures_verified\":"<<terrainPaletteTextures
            <<",\"terrain_material_layers_resolved\":"<<terrainLayers<<",\"terrain_material_sha256\":"<<jsonString(sha256(terrainIdentity))
            <<",\"missing_subset_shaders\":"<<missingSubsetShaders<<",\"required_texture_slots\":"<<referencedTextureSlots
            <<",\"default_slots_without_explicit_override\":"<<unboundDefaultSlots
            <<",\"world_surface_sha256\":"<<jsonString(sha256(surfaceIdentity))
            <<",\"texture_resolution_sha256\":"<<jsonString(sha256(textureIdentity))<<"}\n";
        return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
}
