#include "world_scene_data.hpp"
#include "asset_io.hpp"
#include "world_bindings.hpp"
#include "terrain_materials.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "world_transform.hpp"
#include <algorithm>
#include <cmath>
#include <set>
#include "../../native/df64_paths.hpp"
namespace df64::render {
std::array<float,16> multiply4(const std::array<float,16>& a,const std::array<float,16>& b){std::array<float,16> r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
namespace {
using V3=std::array<float,3>;
V3 normal(V3 v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);if(!(l>0))throw std::runtime_error("world camera degenerate axis");return {v[0]/l,v[1]/l,v[2]/l};}
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
// mw_world.cpp perspective(): D3DXMatrixPerspectiveFovLH, row-vector convention.
std::array<float,16> perspective(float fov,float aspect,float zn,float zf){const float h=1.0f/std::tan(fov*.5f),w=h/aspect;std::array<float,16> m{};m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;}
// Left-handed look-at with rows = camera axes transposed, the same matrix form viewMatrix() produces from a quaternion.
std::array<float,16> lookAt(const V3& eye,const V3& target){const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 return {x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};}
}
WorldSceneData loadS18WorldScene(){
 const std::filesystem::path root=df64path::data(),port=df64path::port();WorldSceneData out;
 WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));TerrainMaterials materials(readAsset(port/L"out/assets/terrain_materials.bin"));ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
 // Terrain: GameWorld::loadTerrain/drawTerrain order (level file order, then subset order); one resident mesh per mesh name.
 std::map<std::string,size_t> meshIndex;std::map<uint32_t,size_t> textureIndex;std::vector<Terrain> sources;std::vector<V3> ground;std::vector<std::array<size_t,3>> triangles;
 out.low={1e30f,1e30f,1e30f};out.high={-1e30f,-1e30f,-1e30f};
 for(const auto& object:readLevel(readAsset(root/L"level/s18.lvl")).objects){const auto* binding=bindings.find(object.typeId);if(!binding||std::filesystem::path(binding->mesh).extension()!=".ter")continue;
  if(object.space||object.flags!=1||std::any_of(object.rotation.begin(),object.rotation.end(),[](float value){return value!=0;}))throw std::runtime_error("world scene: unsupported terrain placement (main runtime reports it as a gap)");
  auto found=meshIndex.find(binding->mesh);if(found==meshIndex.end()){sources.push_back(readTerrain(readAsset(root/L"mesh"/binding->mesh)));out.terrainMeshes.push_back(prepareTerrain(sources.back()));out.terrainMeshNames.push_back(binding->mesh);found=meshIndex.emplace(binding->mesh,sources.size()-1).first;}
  const auto& terrain=sources[found->second];++out.terrainTiles;const auto world=placementMatrix(object);
  const size_t base=ground.size();for(const auto& v:terrain.vertices){V3 p{};for(size_t a=0;a<3;++a){p[a]=v.position[a]+object.position[a];out.low[a]=std::min(out.low[a],p[a]);out.high[a]=std::max(out.high[a],p[a]);}ground.push_back(p);}
  for(size_t i=0;i+2<terrain.indices.size();i+=3)triangles.push_back({base+terrain.indices[i],base+terrain.indices[i+1],base+terrain.indices[i+2]});
  for(size_t subset=0;subset<terrain.materials.size();++subset){const auto& chunk=terrain.materials[subset];if(chunk.ranges.size()!=1)throw std::runtime_error("world scene: terrain range selection (main runtime skips it as a gap)");
   const auto* authored=authoredSubsetShader(*binding,static_cast<uint32_t>(subset),shaders);if(!authored)throw std::runtime_error("world scene: terrain subset shader absent");
   WorldTerrainDraw draw;draw.mesh=found->second;draw.effect=ResourceCatalog::normalizeName(authored->effect());draw.technique=authored->defaultTechnique();draw.object=object.guid;draw.subset=static_cast<uint32_t>(subset);draw.range=chunk.ranges[0];draw.world=world;
   if(draw.effect!="terrain_new_"+std::to_string(chunk.palette.size())+"mat.teq")throw std::runtime_error("world scene: authored terrain effect mismatch");
   for(const auto id:chunk.palette){auto texture=textureIndex.find(id);if(texture==textureIndex.end()){const auto* material=materials.find(id);const auto* resource=material?resolveDdsTexture(catalog,material->layers[0].name+".dds"):nullptr;if(!resource)throw std::runtime_error("world scene: terrain palette texture absent");out.terrainTextures.push_back(prepareTexture(readTexture(readAsset(root/resource->name))));texture=textureIndex.emplace(id,out.terrainTextures.size()-1).first;}draw.textures.push_back(texture->second);}
   out.order.push_back({WorldDrawKind::Terrain,out.terrain.size()});out.terrainTriangles+=draw.range.faceCount;out.terrain.push_back(std::move(draw));}
 }
 if(out.terrain.empty()||out.high[1]<=out.low[1])throw std::runtime_error("world scene: S18 terrain absent");
 // Props after terrain, in the RegionRenderer order (same loader as the prop diagnostic; water included).
 out.props=loadS18PropScene(true,true,true);
 for(size_t i=0;i<out.props.draws.size();++i)out.order.push_back({WorldDrawKind::Prop,i});
 // GameWorld::frame with no environment requests: default snapshot; clear = packed fog colour only with a fog object.
 out.clearColor=(out.lighting.present&env_present::fog)?out.lighting.packedFogColor:0;
 // Cameras. Overview: the diagnostics' top-down orthographic matrix and its derived camera (region_objects.cpp fallback).
 {WorldCamera c;c.name="overview";c.purpose="top-down orthographic S18 overview (existing diagnostic camera)";c.orthographic=true;const auto& v=out.props.view;c.viewProjection=v;
  c.eye={-v[12]/v[0],(.1f-v[14])/v[6]+1000,-v[13]/v[9]};c.view={1,0,0,0,0,0,-1,0,0,1,0,0,-c.eye[0],-c.eye[2],c.eye[1],1};c.projection[0]=v[0];c.projection[5]=v[9];c.projection[10]=-v[6];c.projection[14]=v[14]+c.eye[1]*v[6];c.projection[15]=1;c.target={c.eye[0],out.low[1],c.eye[2]};out.cameras.push_back(c);}
 // Ground height: highest terrain triangle under (x,z) by a vertical ray (eye never below the drawn surface).
 const auto groundAt=[&](float x,float z){float best=-1e30f;for(const auto& t:triangles){const auto& a=ground[t[0]];const auto& b=ground[t[1]];const auto& c=ground[t[2]];
   const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;const float u=((b[2]-c[2])*(x-c[0])+(c[0]-b[0])*(z-c[2]))/d,v=((c[2]-a[2])*(x-c[0])+(a[0]-c[0])*(z-c[2]))/d,w=1-u-v;
   if(u<-1e-4f||v<-1e-4f||w<-1e-4f)continue;best=std::max(best,u*a[1]+v*b[1]+w*c[1]);}if(best<-1e29f)throw std::runtime_error("world camera outside S18 terrain");return best;};
 const auto objectBox=[&](uint32_t guid){std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto& draw:out.props.draws){if(draw.object!=guid)continue;const auto& mesh=out.props.meshes[draw.mesh];const Attribute* position=nullptr;for(const auto& a:mesh.attributes)if(a.semantic==Semantic::Position&&a.semanticIndex==0)position=&a;if(!position||(position->format!=VertexFormat::Float3&&position->format!=VertexFormat::Float4))throw std::runtime_error("world camera: float positions required");
   for(uint32_t i=draw.range.firstVertex;i<draw.range.firstVertex+draw.range.vertexCount;++i){float p[3];std::memcpy(p,mesh.vertices.data()+size_t(i)*mesh.stride+position->offset,sizeof p);const auto& w=draw.world;for(size_t a=0;a<3;++a){const float value=p[0]*w[a]+p[1]*w[4+a]+p[2]*w[8+a]+w[12+a];box[a]=std::min(box[a],value);box[a+3]=std::max(box[a+3],value);}}}return box;};
 // Perspective ground-level views: GameWorld defaults fov .785398, near 1, far 500, square 512 target (aspect 1).
 struct Spec {const char* name;const char* effect;const char* purpose;float minDistance,maxDistance,maxRadius=1e9f;bool avoidOcclusion=false;};
 // World boxes of every prop object (one pass), for the occlusion-avoiding camera placement.
 std::map<uint32_t,std::array<float,6>> boxes;for(const auto& draw:out.props.draws)if(!boxes.count(draw.object))boxes[draw.object]=objectBox(draw.object);
 std::set<uint32_t> used;  // distinct focus objects (the largest armoursharp object is the tent wagon itself)
 for(const auto& spec:{Spec{"ground_tent","tentshader.teq","wagon/tent canvas standing on terrain, eye inward",8,30},Spec{"ground_water_coast","water_coast.teq","coast water plane meeting terrain shoreline",10,45},Spec{"ground_water_mud","water_mud.teq","mud water meeting terrain",8,35},Spec{"ground_metal","armoursharp.teq","largest armoursharp prop under 6m radius, first yaw with no other prop box on the sight line (S18 metal props sit in building alcoves: walls dominate)",6,25,6,true},Spec{"ground_forest","treepineshadervp.teq","pine trees rooted in terrain with depth overlap",10,40}}){
  std::map<uint32_t,size_t> weight;for(const auto& draw:out.props.draws)if(draw.effect==spec.effect)weight[draw.object]+=draw.range.faceCount;if(weight.empty())throw std::runtime_error(std::string("world camera: no S18 draws for ")+spec.effect);
  uint32_t guid=0;size_t best=0;for(const auto& [id,faces]:weight)if(faces>best&&!used.count(id)){if(spec.maxRadius<1e8f){const auto b=objectBox(id);float r2=0;for(size_t k=0;k<3;++k)r2+=(b[k+3]-b[k])*(b[k+3]-b[k])*.25f;if(r2>spec.maxRadius*spec.maxRadius)continue;}best=faces;guid=id;}if(!best)throw std::runtime_error(std::string("world camera: no unused focus object for ")+spec.effect);used.insert(guid);
  const auto box=objectBox(guid);const V3 centre{(box[0]+box[3])*.5f,(box[1]+box[4])*.5f,(box[2]+box[5])*.5f};float radius=0;for(size_t a=0;a<3;++a)radius+=(box[a+3]-box[a])*(box[a+3]-box[a])*.25f;radius=std::sqrt(radius);
  // Eye on the side away from the S18 centre, looking inward so the background is S18 terrain rather than unloaded neighbours.
  float ux=centre[0]-(out.low[0]+out.high[0])*.5f,uz=centre[2]-(out.low[2]+out.high[2])*.5f;const float ul=std::sqrt(ux*ux+uz*uz);if(ul>1e-3f){ux/=ul;uz/=ul;}else{ux=0;uz=1;}
  const float distance=std::clamp(radius*2.2f,spec.minDistance,spec.maxDistance);float ex=0,ez=0;
  // Occlusion-avoiding views: rotate the outward direction in 45 degree steps until no other prop's world box crosses eye->target.
  for(int step=0;step<8;++step){const float turn=step*.785398f,dx=ux*std::cos(turn)-uz*std::sin(turn),dz=ux*std::sin(turn)+uz*std::cos(turn);
   ex=std::clamp(centre[0]+dx*distance,out.low[0]+2,out.high[0]-2);ez=std::clamp(centre[2]+dz*distance,out.low[2]+2,out.high[2]-2);if(!spec.avoidOcclusion)break;
   const V3 from{ex,std::max(groundAt(ex,ez),box[1])+1.8f,ez},to{centre[0],centre[1],centre[2]};bool blocked=false;
   for(const auto& [id,b]:boxes){if(id==guid)continue;float t0=0,t1=1;for(size_t k=0;k<3&&t0<=t1;++k){const float d=to[k]-from[k];if(std::abs(d)<1e-6f){if(from[k]<b[k]||from[k]>b[k+3])t0=2;continue;}float a0=(b[k]-from[k])/d,a1=(b[k+3]-from[k])/d;if(a0>a1)std::swap(a0,a1);t0=std::max(t0,a0);t1=std::min(t1,a1);}if(t0<=t1){blocked=true;break;}}
   if(!blocked)break;}
  WorldCamera c;c.name=spec.name;c.purpose=spec.purpose;c.focusObject=guid;c.focusEffect=spec.effect;c.fov=.785398f;c.nearPlane=1;c.farPlane=500;
  c.eye={ex,std::max(groundAt(ex,ez),box[1])+1.8f,ez};const float base=groundAt(centre[0],centre[2]);c.target={centre[0],std::clamp(centre[1],base+.5f,base+3.f),centre[2]};
  c.view=lookAt(c.eye,c.target);c.projection=perspective(c.fov,1,c.nearPlane,c.farPlane);c.viewProjection=multiply4(c.view,c.projection);out.cameras.push_back(c);}
 // Long grazing view diagonally across S18 at walking height: distant depth precision, terrain/prop intersections, horizon.
 {const float sx=out.high[0]-out.low[0],sz=out.high[2]-out.low[2],cx=(out.low[0]+out.high[0])*.5f,cz=(out.low[2]+out.high[2])*.5f;WorldCamera c;c.name="ground_wide";c.purpose="grazing diagonal view across S18 from walking height (far terrain, distant props, z precision)";c.fov=.785398f;c.nearPlane=1;c.farPlane=500;
  const float ex=cx-.38f*sx,ez=cz-.38f*sz,tx=cx+.2f*sx,tz=cz+.2f*sz;c.eye={ex,groundAt(ex,ez)+1.8f,ez};c.target={tx,groundAt(tx,tz)+1.8f,tz};c.view=lookAt(c.eye,c.target);c.projection=perspective(c.fov,1,c.nearPlane,c.farPlane);c.viewProjection=multiply4(c.view,c.projection);out.cameras.push_back(c);}
 return out;
}
}
