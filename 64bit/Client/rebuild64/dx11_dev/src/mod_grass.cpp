// mod_grass: enhanced short ground grass (see mod_grass.hpp for the PvP contract and the placement rules).
#include "mod_grass.hpp"
#include "terrain_materials.hpp"
#include "level.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "object_bounds.hpp"
#include "material_resolution.hpp"
#include "resource_catalog.hpp"
#include "world_transform.hpp"
#include <d3dcompiler.h>
#include <algorithm>
#include <chrono>
#include <cctype>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <unordered_set>
namespace df64::mod::grass {
namespace {
void check(HRESULT r,const char* what){if(FAILED(r))throw std::runtime_error(std::string("mod_grass: ")+what);}
std::string lower(std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}
bool has(const std::string& s,const char* part){return s.find(part)!=std::string::npos;}
float clamp01(float v){return v<0?0:v>1?1:v;}
float smooth(float a,float b,float x){const float t=clamp01((x-a)/(b-a));return t*t*(3-2*t);}
// Card layers (slice order = compile_mod_grass.py LAYERS; aspect + visible mean colour from assets_enhanced/grass/MANIFEST.json).
struct Layer {const char* name;float aspect,height;V3 mean;bool flower;};
constexpr Layer kLayers[kLayerCount]={
 {"PW_Grass_Patch_01",1.338f,.30f,{.368f,.359f,.239f},false},
 {"PW_Grass_Patch_02",1.406f,.32f,{.407f,.396f,.293f},false},
 {"PW_Grass_Terrain_02_D",1.967f,.27f,{.331f,.417f,.255f},false},
 {"PW_Grass_Terrain_01_D",.991f,.34f,{.463f,.463f,.308f},false},
 {"PW_Grass_Dactylis_Glomerata",.682f,.42f,{.355f,.369f,.233f},false},
 {"PW_Grass_White_Flower_04",.790f,.38f,{.383f,.446f,.321f},true},
 {"PW_Grass_Yellow_Flower_01",.498f,.40f,{.390f,.430f,.195f},true},
 {"PW_Grass_Blue_Flower",.474f,.40f,{.370f,.478f,.358f},true},
};
constexpr float kBaseKeep=1.7f;   // keep scale at density 1 (6.25 candidates/m^2; ~6-6.5 clumps/m^2 on pure grass, clumped)
uint32_t mix(uint32_t h){h^=h>>16;h*=0x7feb352du;h^=h>>15;h*=0x846ca68bu;h^=h>>16;return h;}
float unit(uint32_t h){return float(h>>8)*(1.0f/16777216.0f);}
// Smooth value noise in [0,1) on a world lattice of `scale` metres (patches of one grass type, height variation).
float valueNoise(float x,float z,float scale,uint32_t salt){const float fx=x/scale,fz=z/scale;const float x0=std::floor(fx),z0=std::floor(fz);const float tx=fx-x0,tz=fz-z0;
 const int32_t ix=int32_t(x0),iz=int32_t(z0);const float a=unit(hash2(ix,iz,salt)),b=unit(hash2(ix+1,iz,salt)),c=unit(hash2(ix,iz+1,salt)),d=unit(hash2(ix+1,iz+1,salt));
 const float sx=tx*tx*(3-2*tx),sz=tz*tz*(3-2*tz);return (a*(1-sx)+b*sx)*(1-sz)+(c*(1-sx)+d*sx)*sz;}
uint8_t toByte(float v){return static_cast<uint8_t>(std::lround(clamp01(v)*255.f));}
uint32_t pack(float r,float g,float b,float a){return uint32_t(toByte(r))|uint32_t(toByte(g))<<8|uint32_t(toByte(b))<<16|uint32_t(toByte(a))<<24;}
float envFloat(const std::string& s,float fallback,float lo,float hi){if(s.empty())return fallback;char* end=nullptr;const float v=std::strtof(s.c_str(),&end);if(end==s.c_str()||!std::isfinite(v))return fallback;return std::clamp(v,lo,hi);}
int boolValue(std::string s){s=lower(s);if(s=="1"||s=="on"||s=="true"||s=="enhanced"||s=="yes")return 1;if(s=="0"||s=="off"||s=="false"||s=="classic"||s=="no")return 0;return -1;}
std::string getEnv(const char* name){char buf[64]{};size_t n=0;if(getenv_s(&n,buf,sizeof buf,name)||!n)return {};return buf;}
// BC colour block (BC1/BC2/BC3 share it) -> 16 RGB texels.
void decodeColourBlock(const uint8_t* b,float out[16][3]){uint16_t c0,c1;std::memcpy(&c0,b,2);std::memcpy(&c1,b+2,2);
 const auto rgb=[](uint16_t c){return V3{((c>>11)&31)/31.f,((c>>5)&63)/63.f,(c&31)/31.f};};V3 p[4];p[0]=rgb(c0);p[1]=rgb(c1);
 for(int k=0;k<3;++k){if(c0>c1){p[2][k]=(2*p[0][k]+p[1][k])/3;p[3][k]=(p[0][k]+2*p[1][k])/3;}else{p[2][k]=(p[0][k]+p[1][k])/2;p[3][k]=0;}}
 uint32_t bits;std::memcpy(&bits,b+4,4);for(int i=0;i<16;++i){const auto& q=p[(bits>>(2*i))&3];out[i][0]=q[0];out[i][1]=q[1];out[i][2]=q[2];}}
}

uint32_t hash2(int32_t x,int32_t z,uint32_t salt){return mix(uint32_t(x)*0x9E3779B1u^mix(uint32_t(z)*0x85EBCA77u^salt*0xC2B2AE3Du));}

Settings settingsFrom(const std::string& enhanced,const std::string& grassSwitch,const std::string& density,const std::string& distance){
 Settings s;const int master=boolValue(enhanced),own=boolValue(grassSwitch);
 s.enabled=own>=0?(own==1&&master!=0):master==1;   // DF64_GRASS=1 alone also works unless DF64_ENHANCED is explicitly 0
 s.density=envFloat(density,1,0,3);s.distance=envFloat(distance,80,20,200);if(s.density<=0)s.enabled=false;return s;}
Settings settingsFromEnvironment(){return settingsFrom(getEnv("DF64_ENHANCED"),getEnv("DF64_GRASS"),getEnv("DF64_GRASS_DENSITY"),getEnv("DF64_GRASS_DISTANCE"));}

GroundMaterial classifyLayer(const std::string& layerName){
 const auto n=lower(layerName);GroundMaterial m;
 if(has(n,"grass_normal")){m.grass=1;m.flowers=.05f;}
 else if(has(n,"grass_jungle")){m.grass=1;m.flowers=.02f;}
 else if(has(n,"grass_highlands")){m.grass=.85f;m.flowers=.05f;m.dry=.3f;}
 else if(has(n,"grass_autumn")){m.grass=.9f;m.flowers=.01f;m.dry=.8f;}
 else if(has(n,"grass_yellow")){m.grass=.85f;m.flowers=.03f;m.dry=.7f;}
 else if(has(n,"forestfloor")){m.grass=.30f;m.dry=.5f;}
 else if(has(n,"swamp")){m.grass=.5f;}
 else if(has(n,"wasteland")){m.grass=.12f;m.dry=1;}
 else if(has(n,"cropfield")){m.grass=0;}
 // roads/paths (dirt, stone tiles, central town ground), rock, sand, pebbles, snow, sea bottom, lava, burned, volcanic
 for(const char* x:{"dirt","stone_tiles","central","rock","sand","pebbles","snow","sea_bottom","lava","burned","volcanic","glacier"})if(has(n,x)){m.grass=0;m.exclude=true;m.flowers=0;}
 return m;}

MaterialTable buildMaterialTable(const TerrainMaterials& materials,const std::function<V3(uint32_t)>& colourOf){
 MaterialTable t;for(const auto& [id,def]:materials.entries()){auto m=classifyLayer(def.layers[0].name);if(colourOf)m.colour=colourOf(id);t[id]=m;}return t;}

V3 averageColour(const render::TextureData& t){
 const render::Surface* best=nullptr;for(const auto& s:t.surfaces){if(s.face!=0||s.width<4||s.height<4)continue;if(!best||s.width*s.height<best->width*best->height)best=&s;}
 if(!best)throw std::runtime_error("mod_grass: texture without a >=4x4 mip");
 double sum[3]{};size_t n=0;const auto* p=best->bytes.data();
 if(t.format==render::PixelFormat::Bgra8Unorm){for(uint32_t y=0;y<best->height;++y)for(uint32_t x=0;x<best->width;++x){const auto* q=p+size_t(y)*best->rowBytes+x*4;sum[0]+=q[2]/255.;sum[1]+=q[1]/255.;sum[2]+=q[0]/255.;++n;}}
 else{const size_t blockBytes=t.format==render::PixelFormat::BC1?8:16,colourOffset=t.format==render::PixelFormat::BC1?0:8;const size_t blocks=size_t((best->width+3)/4)*((best->height+3)/4);
  if(best->bytes.size()<blocks*blockBytes)throw std::runtime_error("mod_grass: short BC surface");
  for(size_t b=0;b<blocks;++b){float px[16][3];decodeColourBlock(p+b*blockBytes+colourOffset,px);for(auto& q:px){sum[0]+=q[0];sum[1]+=q[1];sum[2]+=q[2];++n;}}}
 return {float(sum[0]/n),float(sum[1]/n),float(sum[2]/n)};}

Footprint footprintFor(const Box& b,bool vegetation,bool water){Footprint f;f.box=b;f.kind=water?Footprint::Water:vegetation?Footprint::Trunk:Footprint::Solid;return f;}

std::vector<Footprint> levelFootprints(const Level& level,const WorldBindings& bindings,const ShaderDefinitions& shaders,const ObjectBounds& bounds){
 std::vector<Footprint> out;
 for(const auto& o:level.objects){if(o.space)continue;const auto* b=bindings.find(o.typeId);if(!b)continue;const auto mesh=lower(b->mesh);if(mesh.size()>4&&mesh.compare(mesh.size()-4,4,".ter")==0)continue;
  const auto* local=bounds.find(o.typeId);if(!local||(*local)[3]<=(*local)[0]||(*local)[5]<=(*local)[2])continue;
  bool vegetation=false,water=false;for(const auto& s:b->subsets){const auto* sh=authoredSubsetShader(*b,s.slot,shaders);if(!sh)continue;const auto e=lower(ResourceCatalog::normalizeName(sh->effect()));
   vegetation|=has(e,"treepine")||has(e,"tree");water|=has(e,"water")||has(e,"wave")||has(e,"moat")||has(e,"swamp");}
  const auto w=placementMatrix(o);Box box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};const auto& l=*local;
  for(int c=0;c<8;++c){const float p[3]={c&1?l[3]:l[0],c&2?l[4]:l[1],c&4?l[5]:l[2]};for(int k=0;k<3;++k){const float v=p[0]*w[k]+p[1]*w[4+k]+p[2]*w[8+k]+w[12+k];box[k]=std::min(box[k],v);box[k+3]=std::max(box[k+3],v);}}
  out.push_back(footprintFor(box,vegetation&&!water,water));}
 return out;}

TileSource::TileSource(const TileInput& tile,const MaterialTable& materials,const std::vector<Footprint>& footprints):materials_(materials){
 if(!tile.mesh)throw std::runtime_error("mod_grass: tile without mesh");const auto& m=*tile.mesh;int pos=-1,nor=-1,bw0=-1;
 for(const auto& a:m.attributes){if(a.semantic==render::Semantic::Position&&a.semanticIndex==0)pos=int(a.offset);if(a.semantic==render::Semantic::Normal&&a.semanticIndex==0)nor=int(a.offset);
  if(a.semantic==render::Semantic::TexCoord&&a.semanticIndex==0&&a.format==render::VertexFormat::Bgra8Unorm)bw0=int(a.offset);if(a.semantic==render::Semantic::TexCoord&&a.semanticIndex==1&&a.format==render::VertexFormat::Bgra8Unorm)bw1_=int(a.offset);}
 if(pos<0||nor<0||bw0<0)throw std::runtime_error("mod_grass: tile mesh is not a prepareTerrain layout");
 vertices_=m.vertices;stride_=m.stride;pos_=uint32_t(pos);nor_=uint32_t(nor);bw0_=uint32_t(bw0);origin_=tile.origin;
 const bool wide=m.indexFormat==render::IndexFormat::UInt32;const auto I=[&](size_t i){if(wide){uint32_t x;std::memcpy(&x,m.indices.data()+i*4,4);return x;}uint16_t x;std::memcpy(&x,m.indices.data()+i*2,2);return uint32_t(x);};
 const auto P=[&](uint32_t i){V3 p;std::memcpy(p.data(),vertices_.data()+size_t(i)*stride_+pos_,12);for(int k=0;k<3;++k)p[k]+=origin_[k];return p;};
 minX_=minZ_=1e30f;maxX_=maxZ_=-1e30f;bounds_={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
 for(uint32_t i=0;i<m.vertexCount;++i){const auto p=P(i);minX_=std::min(minX_,p[0]);maxX_=std::max(maxX_,p[0]);minZ_=std::min(minZ_,p[2]);maxZ_=std::max(maxZ_,p[2]);for(int k=0;k<3;++k){bounds_[k]=std::min(bounds_[k],p[k]);bounds_[k+3]=std::max(bounds_[k+3],p[k]);}}
 bounds_[4]+=kMaxHeight;
 for(uint32_t s=0;s<tile.subsets.size();++s){const auto& sub=tile.subsets[s];palettes_.push_back(sub.palette);
  for(uint32_t f=sub.firstFace;f<sub.firstFace+sub.faceCount;++f){if(size_t(f)*3+2>=m.indexCount)throw std::runtime_error("mod_grass: subset range outside the index buffer");
   Face face{I(size_t(f)*3),I(size_t(f)*3+1),I(size_t(f)*3+2),s};const auto a=P(face.a),b=P(face.b),c=P(face.c);
   const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);if(std::abs(d)<1e-9f)continue;
   const uint32_t index=uint32_t(faces_.size());faces_.push_back(face);
   const int32_t x0=int32_t(std::floor(std::min({a[0],b[0],c[0]})/kCellSize)),x1=int32_t(std::floor(std::max({a[0],b[0],c[0]})/kCellSize)),z0=int32_t(std::floor(std::min({a[2],b[2],c[2]})/kCellSize)),z1=int32_t(std::floor(std::max({a[2],b[2],c[2]})/kCellSize));
   for(int32_t z=z0;z<=z1;++z)for(int32_t x=x0;x<=x1;++x)buckets_[{x,z}].first.push_back(index);}}
 for(const auto& f:footprints){const auto& b=f.box;if(b[3]<minX_-2||b[0]>maxX_+2||b[5]<minZ_-2||b[2]>maxZ_+2)continue;
  const int32_t x0=int32_t(std::floor((b[0]-1.5f)/kCellSize)),x1=int32_t(std::floor((b[3]+1.5f)/kCellSize)),z0=int32_t(std::floor((b[2]-1.5f)/kCellSize)),z1=int32_t(std::floor((b[5]+1.5f)/kCellSize));
  bool used=false;const uint32_t index=uint32_t(footprints_.size());
  for(int32_t z=z0;z<=z1;++z)for(int32_t x=x0;x<=x1;++x){auto it=buckets_.find({x,z});if(it==buckets_.end())continue;it->second.second.push_back(index);used=true;}
  if(used)footprints_.push_back(f);}
 for(const auto& [k,v]:buckets_){(void)v;cellKeys_.push_back({k.first,k.second});}}

TilePlacement TileSource::placeCell(int32_t cx,int32_t cz,float density)const{
 TilePlacement out;auto bucket=buckets_.find({cx,cz});if(bucket==buckets_.end())return out;
 const auto P=[&](uint32_t i){V3 p;std::memcpy(p.data(),vertices_.data()+size_t(i)*stride_+pos_,12);for(int k=0;k<3;++k)p[k]+=origin_[k];return p;};
 const auto N=[&](uint32_t i){V3 n;std::memcpy(n.data(),vertices_.data()+size_t(i)*stride_+nor_,12);return n;};
 // Palette slot weights exactly as the terrain VS reads them: D3DCOLOR bytes B,G,R,A -> BW.x=R(slot0) .y=G(1) .z=B(2) .w=A(3).
 const auto W=[&](uint32_t i,float w[8]){const auto* q=vertices_.data()+size_t(i)*stride_;const uint8_t* a=q+bw0_;w[0]=a[2]/255.f;w[1]=a[1]/255.f;w[2]=a[0]/255.f;w[3]=a[3]/255.f;
  if(bw1_>=0){const uint8_t* b=q+bw1_;w[4]=b[2]/255.f;w[5]=b[1]/255.f;w[6]=b[0]/255.f;w[7]=b[3]/255.f;}else for(int k=4;k<8;++k)w[k]=0;};
 // Ownership: half-open cell rectangle AND half-open tile rectangle (neighbouring tiles/cells never repeat a grid point).
 const float rx0=std::max(cx*kCellSize,minX_),rx1=std::min((cx+1)*kCellSize,maxX_),rz0=std::max(cz*kCellSize,minZ_),rz1=std::min((cz+1)*kCellSize,maxZ_);
 const float g=kGridSpacing,keepScale=std::clamp(density,0.f,3.f)*kBaseKeep;
 std::unordered_set<uint64_t> seen;std::vector<Instance> keep;
 for(const auto fi:bucket->second.first){const auto& face=faces_[fi];const auto& palette=palettes_[face.subset];const auto a=P(face.a),b=P(face.b),c=P(face.c);
  const float d=(b[2]-c[2])*(a[0]-c[0])+(c[0]-b[0])*(a[2]-c[2]);
  const int32_t x0=int32_t(std::floor(std::max(std::min({a[0],b[0],c[0]}),rx0)/g))-1,x1=int32_t(std::floor(std::min(std::max({a[0],b[0],c[0]}),rx1)/g)),
   z0=int32_t(std::floor(std::max(std::min({a[2],b[2],c[2]}),rz0)/g))-1,z1=int32_t(std::floor(std::min(std::max({a[2],b[2],c[2]}),rz1)/g));
  for(int32_t iz=z0;iz<=z1;++iz)for(int32_t ix=x0;ix<=x1;++ix){
   const float px=(float(ix)+unit(hash2(ix,iz,11)))*g,pz=(float(iz)+unit(hash2(ix,iz,12)))*g;
   if(px<rx0||px>=rx1||pz<rz0||pz>=rz1)continue;
   const float u=((b[2]-c[2])*(px-c[0])+(c[0]-b[0])*(pz-c[2]))/d,v=((c[2]-a[2])*(px-c[0])+(a[0]-c[0])*(pz-c[2]))/d,w=1-u-v;if(u<0||v<0||w<0)continue;
   const uint64_t key=(uint64_t(uint32_t(ix))<<32)|uint32_t(iz);if(!seen.insert(key).second)continue;++out.candidates;
   float wa[8],wb[8],wc[8];W(face.a,wa);W(face.b,wb);W(face.c,wc);float grassMask=0,excluded=0,total=0,flowers=0,dry=0;V3 ground{0,0,0};
   for(size_t k=0;k<palette.size()&&k<8;++k){const float wk=u*wa[k]+v*wb[k]+w*wc[k];if(wk<=0)continue;total+=wk;auto it=materials_.find(palette[k]);const GroundMaterial gm=it==materials_.end()?GroundMaterial{}:it->second;
    grassMask+=wk*gm.grass;excluded+=gm.exclude?wk:0;flowers+=wk*gm.flowers;dry+=wk*gm.dry;for(int q=0;q<3;++q)ground[q]+=wk*gm.colour[q];}
   if(total<=1e-4f){++out.rejectedMask;continue;}
   grassMask/=total;excluded/=total;flowers/=total;dry/=total;for(auto& q:ground)q/=total;
   if(excluded>kExcludeWeight){++out.rejectedExclude;continue;}
   const auto na=N(face.a),nb=N(face.b),nc=N(face.c);V3 n{u*na[0]+v*nb[0]+w*nc[0],u*na[1]+v*nb[1]+w*nc[1],u*na[2]+v*nb[2]+w*nc[2]};const float nl=std::sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]);if(nl>1e-6f)for(auto& q:n)q/=nl;
   if(n[1]<kMaxSlope){++out.rejectedSlope;continue;}
   // Mask shaping: blends toward excluded/bare layers thin out smoothly; slight large-scale clumping (9 m noise).
   const float clump=(.70f+.6f*valueNoise(px,pz,9.f,21))*(.35f+1.3f*valueNoise(px,pz,1.6f,28));
   const float mask=smooth(.20f,.75f,grassMask)*(1-smooth(.05f,kExcludeWeight,excluded)*.85f)*smooth(kMaxSlope,.92f,n[1]);
   const float prob=std::min(1.f,mask*keepScale*clump);if(prob<=0||unit(hash2(ix,iz,13))>=prob){++out.rejectedMask;continue;}
   const float py=u*a[1]+v*b[1]+w*c[1];
   bool blocked=false;for(const auto fpi:bucket->second.second){const auto& fp=footprints_[fpi];const auto& bx=fp.box;
    if(fp.kind==Footprint::Trunk){const float tx=(bx[0]+bx[3])*.5f,tz=(bx[2]+bx[5])*.5f,r=std::clamp(.12f*std::min(bx[3]-bx[0],bx[5]-bx[2]),.35f,1.2f);if((px-tx)*(px-tx)+(pz-tz)*(pz-tz)<r*r&&py>bx[1]-1&&py<bx[4]){blocked=true;break;}continue;}
    if(px<bx[0]-.15f||px>bx[3]+.15f||pz<bx[2]-.15f||pz>bx[5]+.15f)continue;
    if(fp.kind==Footprint::Water){if(py<bx[4]+.05f){blocked=true;break;}continue;}
    if(bx[1]<py+1.0f&&bx[4]>py-.2f){blocked=true;break;}}
   if(blocked){++out.rejectedFootprint;continue;}
   // Layer: flowers by the material flower share; grass type from 6 m patches, dry layers preferred on dry ground.
   uint32_t layer;const float r1=unit(hash2(ix,iz,14));
   if(r1<flowers){layer=5+hash2(ix,iz,15)%3;}
   else{const float patch=clamp01(valueNoise(px,pz,6.f,22)*.8f+unit(hash2(ix,iz,16))*.2f);
    if(unit(hash2(ix,iz,17))<dry*.75f)layer=patch<.5f?0u:3u;else layer=patch<.34f?2u:patch<.64f?1u:patch<.9f?0u:4u;}
   const auto& L=kLayers[layer];
   float height=L.height*(.62f+.38f*unit(hash2(ix,iz,18)))*(.85f+.3f*valueNoise(px,pz,4.f,23))*(.65f+.35f*mask);height=std::min(height,kMaxHeight);
   Instance in{};in.x=px;in.y=py;in.z=pz;in.height=height;in.ground=pack(ground[0],ground[1],ground[2],mask);
   const uint8_t rank=static_cast<uint8_t>(hash2(ix,iz,19)>>24);
   in.normal=(pack(n[0]*.5f+.5f,n[1]*.5f+.5f,n[2]*.5f+.5f,0)&0x00FFFFFFu)|uint32_t(rank)<<24;
   in.params=uint32_t(hash2(ix,iz,20)&255)|layer<<8|uint32_t(std::lround(80+96*unit(hash2(ix,iz,24))))<<16|uint32_t(hash2(ix,iz,25)>>24)<<24;
   in.phase=unit(hash2(ix,iz,26))*6.2831853f;
   keep.push_back(in);}}
 std::sort(keep.begin(),keep.end(),[](const Instance& l,const Instance& r){const uint8_t a=uint8_t(l.normal>>24),b=uint8_t(r.normal>>24);if(a!=b)return a<b;if(l.x!=r.x)return l.x<r.x;return l.z<r.z;});
 if(keep.empty())return out;
 Cell cell;cell.ix=cx;cell.iz=cz;cell.first=0;cell.count=uint32_t(keep.size());cell.box={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};out.instances.reserve(keep.size());
 for(const auto& in:keep){out.instances.push_back(in);const float r=in.height*2.2f+kMaxSway;const float lo[3]={in.x-r,in.y-.05f,in.z-r},hi[3]={in.x+r,in.y+in.height+.05f,in.z+r};
  for(int q=0;q<3;++q){cell.box[q]=std::min(cell.box[q],lo[q]);cell.box[q+3]=std::max(cell.box[q+3],hi[q]);}}
 out.cells.push_back(cell);out.bounds=cell.box;return out;}

TilePlacement TileSource::placeAll(float density)const{
 TilePlacement out;out.bounds={1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
 for(const auto& k:cellKeys_){auto p=placeCell(k[0],k[1],density);out.candidates+=p.candidates;out.rejectedMask+=p.rejectedMask;out.rejectedExclude+=p.rejectedExclude;out.rejectedSlope+=p.rejectedSlope;out.rejectedFootprint+=p.rejectedFootprint;
  for(auto c:p.cells){c.first+=uint32_t(out.instances.size());for(int q=0;q<3;++q){out.bounds[q]=std::min(out.bounds[q],c.box[q]);out.bounds[q+3]=std::max(out.bounds[q+3],c.box[q+3]);}out.cells.push_back(c);}
  out.instances.insert(out.instances.end(),p.instances.begin(),p.instances.end());}
 return out;}

TilePlacement placeTile(const TileInput& tile,const MaterialTable& materials,const std::vector<Footprint>& footprints,float density){return TileSource(tile,materials,footprints).placeAll(density);}


// ------------------------------------------------------------------------------------------------ DX11 renderer
namespace {
const char* kShader=R"HLSL(
cbuffer Frame : register(b0) {
 row_major float4x4 VP;
 float4 Eye;          // xyz eye, w time
 float4 LightDir;     // REEnvPlanetaryLightDir1
 float4 LightColour;  // REEnvPlanetaryLightColor1
 float4 Ambient;      // REEnvAtmosphereAmbient
 float4 FogParams;    // REEnvStandardFogParams
 float4 FogColour;    // rgb, w = fog on
 float4 Wind;         // xz direction (normalized), y unused, w strength (0..1)
 float4 Dist;         // x draw distance, y fade start, z LOD start, w max height
 float4 Misc;         // x clearance count, y alpha-to-coverage, z max sway, w gust speed
 float4 Clear[16];    // xyz actor position, w radius
 float4 LayerA[8];    // x aspect, y hue-match strength
 float4 LayerMean[8]; // visible mean colour of the card
};
struct VSIn { float4 Root : POSITION; float4 Ground : COLOR0; float4 Normal : NORMAL; uint4 Params : TEXCOORD0; float Phase : TEXCOORD1; uint Vid : SV_VertexID; };
struct VSOut { float4 Pos : SV_Position; float3 Uv : TEXCOORD0; float4 Ground : TEXCOORD1; float4 Diff : TEXCOORD2; float2 FadeFog : TEXCOORD3; float Up : TEXCOORD4; };
static const float2 Corner[6] = { float2(-.5,0), float2(.5,0), float2(.5,1), float2(-.5,0), float2(.5,1), float2(-.5,1) };
VSOut VS(VSIn i) {
 VSOut o = (VSOut)0;
 uint quad = i.Vid / 6; float2 c = Corner[i.Vid % 6];
 float3 root = i.Root.xyz; float h = min(i.Root.w, Dist.w);
 float d = length(root - Eye.xyz);
 float lodT = saturate((d - Dist.z) / max(Dist.x - Dist.z, 1e-3));
 float keep = lerp(1.0, 0.35, lodT);
 if (i.Normal.a > keep || d > Dist.x) { o.Pos = float4(2, 2, 2, 1); return o; }
 float fade = saturate((Dist.x - d) / max(Dist.x - Dist.y, 1e-3));
 fade = fade * fade * (3 - 2 * fade);
 uint layer = i.Params.y;
 float width = 1.45 * h * LayerA[layer].x * (i.Params.z / 128.0) * min(rsqrt(keep), 1.6);
 h *= lerp(0.15, 1.0, fade);                       // grass sinks into the ground over the fade band (no pop line)
 [loop] for (uint k = 0; k < (uint)Misc.x; ++k) {  // PvP clearance: flatten around actors
  float3 a = Clear[k].xyz; float r = Clear[k].w;
  float dd = length(root.xz - a.xz);
  if (abs(root.y - a.y) < 2.5) h = lerp(min(h, 0.05), h, smoothstep(r * 0.55, r, dd));
 }
 float ang = (i.Params.x / 256.0) * 6.2831853 + quad * 1.0471976;
 float2 axis = float2(cos(ang), sin(ang));
 float up = c.y;
 float t = Eye.w;
 float strength = 0.25 + 0.75 * Wind.w;           // gentle default sway when the wind feed is zero
 float wave = sin(t * (1.3 + Misc.w) + i.Phase + dot(root.xz, Wind.xz) * 0.35) * 0.6 + sin(t * 2.9 + i.Phase * 1.7) * 0.25;
 float sway = clamp(wave * strength * Misc.z, -Misc.z, Misc.z) * up * up;
 float3 world = root + float3(axis.x * c.x * width, up * h, axis.y * c.x * width) + float3(Wind.x, 0, Wind.z) * sway;
 world.y = min(world.y, root.y + Dist.w);          // hard height cap (kMaxHeight)
 o.Pos = mul(float4(world, 1), VP);
 float3 n = normalize(i.Normal.xyz * 2 - 1);
 // terrain_new_*mat VS lighting, per vertex, on the terrain normal under the root (grass lit exactly like its ground)
 o.Diff = saturate(saturate(dot(n, -LightDir.xyz)) * LightColour + Ambient);
 o.Uv = float3(c.x + 0.5, 1 - c.y, layer);
 o.Ground = i.Ground;
 o.FadeFog = float2(fade, 1.0 - ((o.Pos.z - FogParams.x) / FogParams.w) * FogParams.z);
 o.Up = up;
 return o;
}
Texture2DArray Cards : register(t0);
SamplerState Linear : register(s0);
static const float Bayer[16] = { 0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5 };
float4 PS(VSOut i) : SV_Target {
 float4 t = Cards.Sample(Linear, i.Uv);
 uint2 p = uint2(i.Pos.xy) & 3;
 float dither = (Bayer[p.y * 4 + p.x] + 0.5) / 16.0;
 float alpha;
 if (Misc.y > 0) { alpha = (t.a - 0.5) / max(fwidth(t.a), 1e-4) + 0.5; alpha *= saturate(i.FadeFog.x * 1.3); }
 else { clip(t.a - 0.5); clip(i.FadeFog.x * 1.3 - dither); alpha = 1; }
 uint layer = (uint)i.Uv.z;
 float3 ground = i.Ground.rgb;
 float3 card = t.rgb * lerp(1.0.xxx, ground / max(LayerMean[layer].rgb, 0.05), LayerA[layer].y);
 float3 albedo = lerp(ground, card, saturate(0.25 + 0.75 * i.Up));
 albedo *= lerp(0.82, 1.06, i.Up);                  // root occlusion
 float3 rgb = albedo * i.Diff.rgb;
 if (FogColour.w > 0) rgb = lerp(FogColour.rgb, rgb, saturate(i.FadeFog.y));
 return float4(rgb, alpha);
}
)HLSL";
struct alignas(16) FrameCB {Mat vp;V4 eye,lightDir,lightColour,ambient,fogParams,fogColour,wind,dist,misc;V4 clear[kMaxClearance];V4 layerA[kLayerCount],layerMean[kLayerCount];};
dx11::ComPtr<ID3DBlob> compile(const char* entry,const char* profile){dx11::ComPtr<ID3DBlob> code,errors;
 const HRESULT r=D3DCompile(kShader,std::strlen(kShader),"mod_grass.hlsl",nullptr,nullptr,entry,profile,D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&code,&errors);
 if(FAILED(r))throw std::runtime_error(std::string("mod_grass shader: ")+(errors?static_cast<const char*>(errors->GetBufferPointer()):"compile failed"));return code;}
}
struct GrassRenderer11::Impl {
 dx11::Device& device;EnhancedAssets assets;
 dx11::ComPtr<ID3D11VertexShader> vs;dx11::ComPtr<ID3D11PixelShader> ps;dx11::ComPtr<ID3D11InputLayout> layout;dx11::ComPtr<ID3D11Buffer> cb;
 dx11::ComPtr<ID3D11ShaderResourceView> cards;dx11::ComPtr<ID3D11SamplerState> sampler;dx11::ComPtr<ID3D11RasterizerState> raster;dx11::ComPtr<ID3D11DepthStencilState> depth;dx11::ComPtr<ID3D11BlendState> opaque,coverage;
 struct CellGpu {dx11::ComPtr<ID3D11Buffer> buffer;uint32_t count=0;Box box{};bool empty=false;};
 struct Tile {std::shared_ptr<const TileSource> source;std::map<std::pair<int32_t,int32_t>,CellGpu> cells;};
 std::map<uint64_t,Tile> tiles;Stats stats;uint64_t cardBytes=0;float builtDensity=-1;
 Impl(dx11::Device& d,EnhancedAssets a):device(d),assets(std::move(a)){auto* dev=device.device();
  const auto v=compile("VS","vs_5_0"),p=compile("PS","ps_5_0");check(dev->CreateVertexShader(v->GetBufferPointer(),v->GetBufferSize(),nullptr,&vs),"vs");check(dev->CreatePixelShader(p->GetBufferPointer(),p->GetBufferSize(),nullptr,&ps),"ps");
  const D3D11_INPUT_ELEMENT_DESC el[]={{"POSITION",0,DXGI_FORMAT_R32G32B32A32_FLOAT,0,0,D3D11_INPUT_PER_INSTANCE_DATA,1},{"COLOR",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,16,D3D11_INPUT_PER_INSTANCE_DATA,1},
   {"NORMAL",0,DXGI_FORMAT_R8G8B8A8_UNORM,0,20,D3D11_INPUT_PER_INSTANCE_DATA,1},{"TEXCOORD",0,DXGI_FORMAT_R8G8B8A8_UINT,0,24,D3D11_INPUT_PER_INSTANCE_DATA,1},{"TEXCOORD",1,DXGI_FORMAT_R32_FLOAT,0,28,D3D11_INPUT_PER_INSTANCE_DATA,1}};
  check(dev->CreateInputLayout(el,5,v->GetBufferPointer(),v->GetBufferSize(),&layout),"input layout");
  D3D11_BUFFER_DESC bd{};bd.ByteWidth=sizeof(FrameCB);bd.Usage=D3D11_USAGE_DYNAMIC;bd.BindFlags=D3D11_BIND_CONSTANT_BUFFER;bd.CPUAccessFlags=D3D11_CPU_ACCESS_WRITE;check(dev->CreateBuffer(&bd,nullptr,&cb),"cb");
  D3D11_SAMPLER_DESC sd{};sd.Filter=D3D11_FILTER_ANISOTROPIC;sd.MaxAnisotropy=4;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;sd.MaxLOD=D3D11_FLOAT32_MAX;check(dev->CreateSamplerState(&sd,&sampler),"sampler");
  D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=TRUE;check(dev->CreateRasterizerState(&rs,&raster),"raster");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=TRUE;ds.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;ds.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;check(dev->CreateDepthStencilState(&ds,&depth),"depth");
  D3D11_BLEND_DESC b{};b.RenderTarget[0].RenderTargetWriteMask=D3D11_COLOR_WRITE_ENABLE_ALL;check(dev->CreateBlendState(&b,&opaque),"blend");b.AlphaToCoverageEnable=TRUE;check(dev->CreateBlendState(&b,&coverage),"a2c");
  loadCards();}
 void loadCards(){const auto file=assets.root/L"grass"/L"grass_cards.dds";std::ifstream in(file,std::ios::binary);if(!in)throw std::runtime_error("mod_grass: missing "+file.string());
  std::vector<uint8_t> b((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
  const auto u32=[&](size_t o){if(o+4>b.size())throw std::runtime_error("mod_grass: truncated DDS");uint32_t v;std::memcpy(&v,b.data()+o,4);return v;};
  if(b.size()<148||std::memcmp(b.data(),"DDS ",4)||std::memcmp(b.data()+84,"DX10",4))throw std::runtime_error("mod_grass: grass_cards.dds is not a DX10 DDS");
  const uint32_t h=u32(12),w=u32(16),mips=std::max(1u,u32(28)),fmt=u32(128),slices=std::max(1u,u32(140));
  if(fmt!=DXGI_FORMAT_BC3_UNORM||slices!=kLayerCount)throw std::runtime_error("mod_grass: grass_cards.dds must be BC3_UNORM with "+std::to_string(kLayerCount)+" slices");
  std::vector<D3D11_SUBRESOURCE_DATA> init;size_t off=148;for(uint32_t s=0;s<slices;++s)for(uint32_t m=0;m<mips;++m){const uint32_t mw=std::max(1u,w>>m),mh=std::max(1u,h>>m),pitch=std::max(1u,(mw+3)/4)*16,rows=std::max(1u,(mh+3)/4);
   if(off+size_t(pitch)*rows>b.size())throw std::runtime_error("mod_grass: DDS payload short");init.push_back({b.data()+off,pitch,0});off+=size_t(pitch)*rows;}
  D3D11_TEXTURE2D_DESC d{};d.Width=w;d.Height=h;d.MipLevels=mips;d.ArraySize=slices;d.Format=DXGI_FORMAT_BC3_UNORM;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_IMMUTABLE;d.BindFlags=D3D11_BIND_SHADER_RESOURCE;
  dx11::ComPtr<ID3D11Texture2D> tex;check(device.device()->CreateTexture2D(&d,init.data(),&tex),"cards texture");check(device.device()->CreateShaderResourceView(tex.Get(),nullptr,&cards),"cards view");
  cardBytes=b.size()-148;}
 static float distanceTo(const Box& b,const V3& e){const float dx=std::max({b[0]-e[0],0.f,e[0]-b[3]}),dy=std::max({b[1]-e[1],0.f,e[1]-b[4]}),dz=std::max({b[2]-e[2],0.f,e[2]-b[5]});return std::sqrt(dx*dx+dy*dy+dz*dz);}
 Box cellRect(const Tile& t,int32_t x,int32_t z)const{const auto& tb=t.source->bounds();return {x*kCellSize,tb[1],z*kCellSize,(x+1)*kCellSize,tb[4],(z+1)*kCellSize};}
 void build(Tile& t,int32_t x,int32_t z,float density){auto& c=t.cells[{x,z}];const auto p=t.source->placeCell(x,z,density);
  if(p.instances.empty()){c.empty=true;return;}c.count=uint32_t(p.instances.size());c.box=p.cells[0].box;
  D3D11_BUFFER_DESC bd{};bd.ByteWidth=UINT(p.instances.size()*sizeof(Instance));bd.Usage=D3D11_USAGE_IMMUTABLE;bd.BindFlags=D3D11_BIND_VERTEX_BUFFER;D3D11_SUBRESOURCE_DATA init{p.instances.data(),0,0};
  check(device.device()->CreateBuffer(&bd,&init,&c.buffer),"instance buffer");}
 // Missing cells within range, nearest first, up to `limit` (0 = all). Evicts cells beyond 1.25 x distance.
 void update(const V3& eye,const Settings& s,uint32_t limit){
  if(s.density!=builtDensity){for(auto& [k,t]:tiles){(void)k;t.cells.clear();}builtDensity=s.density;}
  const float dist=std::clamp(s.distance,1.f,500.f),keepRange=dist*1.25f+kCellSize;
  struct Want {float d;Tile* t;int32_t x,z;};std::vector<Want> want;
  for(auto& [k,t]:tiles){(void)k;
   for(auto it=t.cells.begin();it!=t.cells.end();)if(distanceTo(cellRect(t,it->first.first,it->first.second),eye)>keepRange)it=t.cells.erase(it);else ++it;
   if(distanceTo(t.source->bounds(),eye)>dist)continue;
   for(const auto& key:t.source->cells()){if(t.cells.count({key[0],key[1]}))continue;const float d=distanceTo(cellRect(t,key[0],key[1]),eye);if(d<=dist)want.push_back({d,&t,key[0],key[1]});}}
  std::sort(want.begin(),want.end(),[](const Want& a,const Want& b){return a.d<b.d;});
  const auto t0=std::chrono::steady_clock::now();size_t n=0;
  for(const auto& w:want){if(limit&&n>=limit)break;build(*w.t,w.x,w.z,s.density);++n;}
  stats.cellsBuilt=n;stats.buildMs=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-t0).count();}
};
GrassRenderer11::GrassRenderer11(dx11::Device& device,EnhancedAssets assets):impl_(std::make_unique<Impl>(device,std::move(assets))){}
GrassRenderer11::~GrassRenderer11()=default;
void GrassRenderer11::addTile(uint64_t key,std::shared_ptr<const TileSource> tile){if(!tile)throw std::runtime_error("mod_grass: null tile");auto& t=impl_->tiles[key];t.cells.clear();t.source=std::move(tile);}
void GrassRenderer11::removeTile(uint64_t key){impl_->tiles.erase(key);}
bool GrassRenderer11::hasTile(uint64_t key)const{return impl_->tiles.count(key)!=0;}
size_t GrassRenderer11::tileCount()const{return impl_->tiles.size();}
void GrassRenderer11::clear(){impl_->tiles.clear();}
void GrassRenderer11::prewarm(const V3& eye,const Settings& s){if(s.enabled)impl_->update(eye,s,0);}
const GrassRenderer11::Stats& GrassRenderer11::stats()const{return impl_->stats;}
void GrassRenderer11::draw(ID3D11DeviceContext* c,const Frame& f,const Settings& s){
 auto& m=*impl_;auto& st=m.stats;st.tiles=m.tiles.size();st.cells=st.visibleCells=st.instances=st.drawnInstances=st.drawCalls=st.cellsBuilt=0;st.buildMs=0;
 if(!s.enabled||m.tiles.empty())return;
 m.update(f.eye,s,s.cellsPerFrame);
 st.gpuBytes=m.cardBytes;for(const auto& [k,t]:m.tiles){(void)k;for(const auto& [ck,cell]:t.cells){(void)ck;if(cell.empty)continue;++st.cells;st.instances+=cell.count;st.gpuBytes+=uint64_t(cell.count)*sizeof(Instance);}}
 const float dist=std::clamp(s.distance,1.f,500.f),fadeStart=dist*(1-std::clamp(s.fadeBand,.05f,.9f)),lodStart=dist*.35f;
 FrameCB cbv{};cbv.vp=f.viewProjection;cbv.eye={f.eye[0],f.eye[1],f.eye[2],f.time};cbv.lightDir={f.lightDir[0],f.lightDir[1],f.lightDir[2],0};cbv.lightColour=f.lightColour;cbv.ambient=f.ambient;cbv.fogParams=f.fogParams;
 if(cbv.fogParams[3]==0)cbv.fogParams[3]=1;cbv.fogColour={f.fogColour[0],f.fogColour[1],f.fogColour[2],f.fog?1.f:0.f};
 float wx=f.windDirection[0],wz=f.windDirection[2];const float wl=std::sqrt(wx*wx+wz*wz);if(wl>1e-4f){wx/=wl;wz/=wl;}else{wx=.8f;wz=.6f;}
 cbv.wind={wx,0,wz,std::clamp(f.windParams[0],0.f,1.f)};cbv.dist={dist,fadeStart,lodStart,kMaxHeight};
 const uint32_t nc=uint32_t(std::min<size_t>(f.clearance.size(),kMaxClearance));cbv.misc={float(nc),f.sampleCount>1?1.f:0.f,kMaxSway,std::clamp(f.windParams[2],0.f,2.f)};
 for(uint32_t i=0;i<nc;++i)cbv.clear[i]={f.clearance[i][0],f.clearance[i][1],f.clearance[i][2],kClearanceRadius};
 for(uint32_t l=0;l<kLayerCount;++l){cbv.layerA[l]={kLayers[l].aspect,kLayers[l].flower?.30f:.80f,0,0};cbv.layerMean[l]={kLayers[l].mean[0],kLayers[l].mean[1],kLayers[l].mean[2],0};}
 D3D11_MAPPED_SUBRESOURCE map{};check(c->Map(m.cb.Get(),0,D3D11_MAP_WRITE_DISCARD,0,&map),"map cb");std::memcpy(map.pData,&cbv,sizeof cbv);c->Unmap(m.cb.Get(),0);
 // Frustum planes from the row-vector VP: clip_j = p . column_j.
 const auto& M=f.viewProjection;const auto col=[&](int j){return V4{M[j],M[4+j],M[8+j],M[12+j]};};const V4 c0=col(0),c1=col(1),c2=col(2),c3=col(3);
 V4 planes[6];for(int k=0;k<4;++k){planes[0][k]=c3[k]+c0[k];planes[1][k]=c3[k]-c0[k];planes[2][k]=c3[k]+c1[k];planes[3][k]=c3[k]-c1[k];planes[4][k]=c2[k];planes[5][k]=c3[k]-c2[k];}
 const auto visible=[&](const Box& b){for(const auto& p:planes){const float x=p[0]>=0?b[3]:b[0],y=p[1]>=0?b[4]:b[1],z=p[2]>=0?b[5]:b[2];if(p[0]*x+p[1]*y+p[2]*z+p[3]<0)return false;}return true;};
 c->IASetInputLayout(m.layout.Get());c->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);c->IASetIndexBuffer(nullptr,DXGI_FORMAT_UNKNOWN,0);
 c->VSSetShader(m.vs.Get(),nullptr,0);c->PSSetShader(m.ps.Get(),nullptr,0);c->GSSetShader(nullptr,nullptr,0);c->HSSetShader(nullptr,nullptr,0);c->DSSetShader(nullptr,nullptr,0);
 ID3D11Buffer* cbs=m.cb.Get();c->VSSetConstantBuffers(0,1,&cbs);c->PSSetConstantBuffers(0,1,&cbs);ID3D11ShaderResourceView* srv=m.cards.Get();c->PSSetShaderResources(0,1,&srv);ID3D11SamplerState* ss=m.sampler.Get();c->PSSetSamplers(0,1,&ss);
 const float factor[4]{};c->OMSetBlendState(f.sampleCount>1?m.coverage.Get():m.opaque.Get(),factor,0xffffffffu);c->OMSetDepthStencilState(m.depth.Get(),0);c->RSSetState(m.raster.Get());
 for(const auto& [k,t]:m.tiles){(void)k;for(const auto& [ck,cell]:t.cells){(void)ck;if(cell.empty||!cell.buffer)continue;
   const float nearest=Impl::distanceTo(cell.box,f.eye);if(nearest>dist||!visible(cell.box))continue;
   const float lodT=std::clamp((nearest-lodStart)/std::max(dist-lodStart,1e-3f),0.f,1.f),keep=1+(.35f-1)*lodT;
   const uint32_t n=std::min(cell.count,uint32_t(std::ceil(cell.count*std::min(1.f,keep+1.f/255))));if(!n)continue;
   ID3D11Buffer* vb=cell.buffer.Get();const UINT stride=sizeof(Instance),offset=0;c->IASetVertexBuffers(0,1,&vb,&stride,&offset);
   c->DrawInstanced(18,n,0,0);++st.visibleCells;++st.drawCalls;st.drawnInstances+=n;}}
 ID3D11ShaderResourceView* none=nullptr;c->PSSetShaderResources(0,1,&none);ID3D11Buffer* noVb=nullptr;const UINT zero=0;c->IASetVertexBuffers(0,1,&noVb,&zero,&zero);}
}
