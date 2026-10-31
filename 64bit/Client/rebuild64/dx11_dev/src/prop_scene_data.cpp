#include "prop_scene_data.hpp"
#include "asset_io.hpp"
#include "terrain_materials.hpp"
#include "world_transform.hpp"
#include "object_bounds.hpp"
#include "bitmap.hpp"
#include <set>
#include "../../native/df64_paths.hpp"
namespace df64::render {
PropSceneData loadS18PropScene(bool includeVegetation,bool includeExtendedMaterials,bool includeWater){
 const std::filesystem::path root=df64path::data(),port=df64path::port();PropSceneData out;
 WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));const auto level=readLevel(readAsset(root/L"level/s18.lvl"));
 std::array<float,3> low{1e30f,1e30f,1e30f},high{-1e30f,-1e30f,-1e30f};bool terrainFound=false;
 for(const auto& object:level.objects){const auto* binding=bindings.find(object.typeId);if(!binding||std::filesystem::path(binding->mesh).extension()!=".ter")continue;terrainFound=true;for(const auto& v:readTerrain(readAsset(root/L"mesh"/binding->mesh)).vertices)for(size_t a=0;a<3;++a){const float value=v.position[a]+object.position[a];low[a]=std::min(low[a],value);high[a]=std::max(high[a],value);}}
 if(!terrainFound||high[1]<=low[1])throw std::runtime_error("prop scene camera requires S18 terrain bounds");const float extent=std::max(high[0]-low[0],high[2]-low[2]);if(extent<=0)throw std::runtime_error("degenerate prop scene camera");auto& view=out.view;view[0]=view[9]=1.9f/extent;view[6]=-.8f/(high[1]-low[1]);view[12]=-(low[0]+high[0])*.5f*view[0];view[13]=-(low[2]+high[2])*.5f*view[9];view[14]=.1f-high[1]*view[6];view[15]=1;
 struct Mesh {StaticMesh source;size_t gpu;};std::map<std::string,Mesh> meshes;std::map<uint32_t,size_t> textures;
 std::set<std::string> supported={"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq"};if(includeExtendedMaterials){supported.insert("armoursharp.teq");supported.insert("prop_alphametal.teq");supported.insert("sfx_nolight_textureanim_16f.teq");if(includeWater){supported.insert("water_coast.teq");supported.insert("water_mud.teq");}}if(includeVegetation){supported.insert("treepineshader.teq");supported.insert("treepineshadervp.teq");}ObjectBounds bounds(readAsset(port/L"out/assets/object_bounds.bin"));
 for(const auto& object:level.objects){const auto* binding=bindings.find(object.typeId);if(!binding){++out.gaps["unresolved object type"];continue;}if(std::filesystem::path(binding->mesh).extension()==".ter")continue;if(object.space||object.flags){++out.gaps["unsupported object space/flags"];continue;}
  auto found=meshes.find(binding->mesh);if(found==meshes.end()){auto source=readStaticMesh(readAsset(root/L"mesh"/binding->mesh));if(source.animated){++out.gaps["animated prop needs actor path"];continue;}const auto index=out.meshes.size();out.meshes.push_back(prepareMesh(source));found=meshes.emplace(binding->mesh,Mesh{std::move(source),index}).first;}
  const auto& mesh=found->second;bool drawn=false;
  for(size_t subset=0;subset<mesh.source.materials.size();++subset){const auto range=meshSubsetRange(mesh.source,subset);const auto* shader=authoredSubsetShader(*binding,range.attribute,shaders);const auto effect=shader?ResourceCatalog::normalizeName(shader->effect()):"<missing>";
   if(!shader||!supported.count(effect)){++out.gaps["unrouted effect: "+effect];continue;}
   const bool metal=effect=="armoursharp.teq"||effect=="prop_alphametal.teq",water=effect=="water_coast.teq"||effect=="water_mud.teq";
   if(!water&&(shader->textures.size()!=(metal?2u:1u)||shader->textures[0].slot!=0||shader->textures[0].name!="SF_DEFAULT"||shader->textures[0].type!="SF2DTEXTURE")){++out.gaps["unrecovered direct-texture material contract"];continue;}
   const auto* override=authoredTextureOverride(*binding,range.attribute,0);const auto* resource=override&&!override->authoredName.empty()?resolveDdsTexture(catalog,override->authoredName):nullptr;if(!resource){++out.gaps["missing authored direct texture"];continue;}
   auto texture=textures.find(resource->id);if(texture==textures.end()){const auto index=out.textures.size();out.textures.push_back(prepareTexture(readTexture(readAsset(root/resource->name))));texture=textures.emplace(resource->id,index).first;}
   // Water (region_objects.cpp): every authored layer is a named SF2DTEXTURE bound to REPTexture<slot>; remapped DDS first,
   // otherwise the authored resource; 24-bit BMP read exactly. Missing/other layer types are gaps, never substitutes.
   std::vector<std::pair<uint32_t,size_t>> layers;
   if(water){bool usable=!shader->textures.empty();for(const auto& layer:shader->textures){if(layer.type!="SF2DTEXTURE"||layer.name=="SF_DEFAULT"){++out.gaps["unimplemented water layer type"];usable=false;break;}
     const auto* named=resolveDdsTexture(catalog,layer.name);if(!named)named=catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));if(!named){++out.gaps["missing authored water layer"];usable=false;break;}
     auto layerTexture=textures.find(named->id);if(layerTexture==textures.end()){const auto bytes=readAsset(root/named->name);const auto index=out.textures.size();out.textures.push_back(prepareTexture(bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?readBmp24(bytes):readTexture(bytes)));layerTexture=textures.emplace(named->id,index).first;}
     layers.push_back({layer.slot,layerTexture->second});}
    if(!usable)continue;}
   PropSceneDraw draw{mesh.gpu,texture->second,effect,shader->defaultTechnique(),object.guid,range,placementMatrix(object)};
   draw.metal=metal;draw.water=water;draw.layers=std::move(layers);draw.textureAnimation=effect=="sfx_nolight_textureanim_16f.teq";
   if(metal&&!out.environment){const auto bytes=readAsset(port/L"out/assets/scene_environment.bin");BinaryReader r(bytes);if(r.u32()!=0x4e454644||r.u32()!=1)throw std::runtime_error("invalid prop environment metadata");const auto count=r.count(1);if(count>4096)throw std::runtime_error("prop environment name limit");const auto chars=r.take(count);r.end();const std::string name(chars.begin(),chars.end());const auto* environmentResource=resolveDdsTexture(catalog,name);if(!environmentResource)environmentResource=catalog.byName("texture/"+ResourceCatalog::normalizeName(name));if(!environmentResource)throw std::runtime_error("authored prop environment absent");out.environment=prepareTexture(readTexture(readAsset(root/environmentResource->name)));if(!out.environment->cube)throw std::runtime_error("authored prop environment must be a cube");}
   draw.vegetation=effect=="treepineshader.teq"||effect=="treepineshadervp.teq";
   if(draw.vegetation){const auto* authoredBounds=bounds.find(object.typeId);if(!authoredBounds||(*authoredBounds)[4]<=(*authoredBounds)[1]){++out.gaps["missing nonzero-height authored vegetation bounds"];continue;}draw.bounds=*authoredBounds;}
   out.draws.push_back(std::move(draw));drawn=true;
  }
  if(drawn)++out.objects;
 }
 if(out.draws.empty())throw std::runtime_error("S18 prop diagnostic has no recovered material draws");return out;
}
}
