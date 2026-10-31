// mod_buildings tool (read-only on game data, no window): world-wide static-mesh inventory and OBJ export for the
// enhanced building textures (assets_enhanced/buildings/tools/*.py consume the output).
//   dfdx11_mod_buildings_tool inventory <out.json>      every level placement -> mesh -> subset effect/texture + UV stats
//   dfdx11_mod_buildings_tool export <mesh.sfm> <out.obj> [subsetTextureFilter]   positions/uv/normals, one group per subset
// UV stats per subset: uv bbox, fraction of vertices outside [0,1] (tiling evidence), world area, uv area and
// uv units per metre (sqrt(uvArea/worldArea)), fraction of triangles overlapping in UV (unique atlases rarely overlap).
#include "asset_io.hpp"
#include "level.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "material_resolution.hpp"
#include "render_assets.hpp"
#include "static_mesh.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <set>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace {
const std::filesystem::path root=df64path::data(),port=df64path::port();
struct Geo {std::vector<std::array<float,3>> p,n;std::vector<std::array<float,2>> uv;std::vector<uint32_t> idx;};
Geo geometry(const StaticMesh& s){const auto m=prepareMesh(s);Geo g;const render::Attribute* pos=nullptr,*nor=nullptr,*tex=nullptr;
 for(const auto& a:m.attributes){if(a.semantic==render::Semantic::Position&&!pos)pos=&a;if(a.semantic==render::Semantic::Normal&&!nor)nor=&a;if(a.semantic==render::Semantic::TexCoord&&a.semanticIndex==0&&!tex)tex=&a;}
 if(!pos||pos->format!=render::VertexFormat::Float3)throw std::runtime_error("no float3 position");
 for(uint32_t v=0;v<m.vertexCount;++v){const uint8_t* b=m.vertices.data()+size_t(v)*m.stride;std::array<float,3> p{};std::memcpy(p.data(),b+pos->offset,12);g.p.push_back(p);
  std::array<float,3> n{0,1,0};if(nor&&nor->format==render::VertexFormat::Float3)std::memcpy(n.data(),b+nor->offset,12);g.n.push_back(n);
  std::array<float,2> t{0,0};if(tex&&tex->format==render::VertexFormat::Float2)std::memcpy(t.data(),b+tex->offset,8);else if(tex&&tex->format==render::VertexFormat::Half2){/*rare*/}g.uv.push_back(t);}
 for(uint32_t i=0;i<m.indexCount;++i){if(m.indexFormat==render::IndexFormat::UInt16){uint16_t x;std::memcpy(&x,m.indices.data()+i*2,2);g.idx.push_back(x);}else{uint32_t x;std::memcpy(&x,m.indices.data()+i*4,4);g.idx.push_back(x);}}
 return g;}
std::string num(double v){std::ostringstream s;s.precision(5);s<<v;return std::isfinite(v)?s.str():"0";}
struct Ctx {WorldBindings bindings;ShaderDefinitions shaders;ResourceCatalog catalog;
 Ctx():bindings(readAsset(port/L"out/assets/world_bindings.bin")),shaders(readAsset(port/L"out/assets/shader_definitions.bin")),catalog(readAsset(port/L"out/assets/archive_index.raw")){}};
int inventory(const std::filesystem::path& out){Ctx c;std::map<std::string,size_t> placements;std::map<std::string,std::set<std::string>> levels;std::map<std::string,std::set<uint32_t>> types;
 for(const auto& f:std::filesystem::directory_iterator(root/L"level")){if(f.path().extension()!=L".lvl")continue;Level lv;try{lv=readLevel(readAsset(f.path()));}catch(...){continue;}
  for(const auto& o:lv.objects){const auto* b=c.bindings.find(o.typeId);if(!b||std::filesystem::path(b->mesh).extension()==".ter")continue;++placements[b->mesh];levels[b->mesh].insert(f.path().stem().string());types[b->mesh].insert(o.typeId);}}
 std::ofstream j(out);j<<"{\"meshes\":[";bool first=true;size_t done=0;
 for(const auto& [mesh,count]:placements){const auto* b=c.bindings.find(*types[mesh].begin());StaticMesh s;try{s=readStaticMesh(readAsset(root/L"mesh"/mesh));}catch(const std::exception& e){std::cerr<<mesh<<": "<<e.what()<<"\n";continue;}
  if(s.animated)continue;Geo g;try{g=geometry(s);}catch(const std::exception& e){std::cerr<<mesh<<": "<<e.what()<<"\n";continue;}
  j<<(first?"":",")<<"\n{\"mesh\":"<<jsonString(mesh)<<",\"placements\":"<<count<<",\"levels\":"<<levels[mesh].size()<<",\"source\":"<<jsonString(b->source)<<",\"kind\":"<<jsonString(b->kind)<<",\"xml\":"<<jsonString(b->renderXml)
   <<",\"types\":"<<types[mesh].size()<<",\"vertices\":"<<g.p.size()<<",\"subsets\":[";first=false;
  for(size_t si=0;si<s.materials.size();++si){const auto r=meshSubsetRange(s,si);const auto* sh=authoredSubsetShader(*b,r.attribute,c.shaders);const auto* ov=authoredTextureOverride(*b,r.attribute,0);
   const std::string authored=ov?ov->authoredName:"";const auto* res=authored.empty()?nullptr:resolveDdsTexture(c.catalog,authored);
   double wa=0,ua=0;std::array<float,4> bb{1e30f,1e30f,-1e30f,-1e30f};size_t out01=0,nv=0,bigTri=0;std::set<uint32_t> vs;
   for(uint32_t f=r.firstFace;f<r.firstFace+r.faceCount&&f*3+2<g.idx.size();++f){const uint32_t ia=g.idx[f*3],ib=g.idx[f*3+1],ic=g.idx[f*3+2];if(ia>=g.p.size()||ib>=g.p.size()||ic>=g.p.size())continue;
    const auto& A=g.p[ia];const auto& B=g.p[ib];const auto& C=g.p[ic];const float e1[3]={B[0]-A[0],B[1]-A[1],B[2]-A[2]},e2[3]={C[0]-A[0],C[1]-A[1],C[2]-A[2]};
    const double cx=e1[1]*e2[2]-e1[2]*e2[1],cy=e1[2]*e2[0]-e1[0]*e2[2],cz=e1[0]*e2[1]-e1[1]*e2[0];wa+=.5*std::sqrt(cx*cx+cy*cy+cz*cz);
    const auto& a=g.uv[ia];const auto& bq=g.uv[ib];const auto& cq=g.uv[ic];ua+=.5*std::abs((bq[0]-a[0])*(cq[1]-a[1])-(cq[0]-a[0])*(bq[1]-a[1]));
    const float su=std::max({a[0],bq[0],cq[0]})-std::min({a[0],bq[0],cq[0]}),sv=std::max({a[1],bq[1],cq[1]})-std::min({a[1],bq[1],cq[1]});if(su>1.01f||sv>1.01f)++bigTri;
    for(auto v:{ia,ib,ic})vs.insert(v);}
   for(auto v:vs){const auto& t=g.uv[v];bb[0]=std::min(bb[0],t[0]);bb[1]=std::min(bb[1],t[1]);bb[2]=std::max(bb[2],t[0]);bb[3]=std::max(bb[3],t[1]);++nv;if(t[0]<-.01f||t[0]>1.01f||t[1]<-.01f||t[1]>1.01f)++out01;}
   j<<(si?",":"")<<"{\"subset\":"<<si<<",\"attribute\":"<<r.attribute<<",\"faces\":"<<r.faceCount<<",\"effect\":"<<jsonString(sh?ResourceCatalog::normalizeName(sh->effect()):"")<<",\"shader\":"<<jsonString(sh?sh->name():"")
    <<",\"texture\":"<<jsonString(authored)<<",\"resource\":"<<jsonString(res?res->name:"")<<",\"uv_min\":["<<num(nv?bb[0]:0)<<","<<num(nv?bb[1]:0)<<"],\"uv_max\":["<<num(nv?bb[2]:0)<<","<<num(nv?bb[3]:0)<<"]"
    <<",\"out01\":"<<num(nv?double(out01)/nv:0)<<",\"big_tri\":"<<num(r.faceCount?double(bigTri)/r.faceCount:0)<<",\"world_area\":"<<num(wa)<<",\"uv_area\":"<<num(ua)<<",\"uv_per_m\":"<<num(wa>0?std::sqrt(ua/wa):0)<<"}";}
  j<<"]}";if(++done%500==0)std::cerr<<done<<" meshes\n";}
 j<<"\n]}\n";std::cerr<<placements.size()<<" placed static meshes\n";return 0;}
int exportObj(const std::string& mesh,const std::filesystem::path& out,const std::string& filter){Ctx c;const auto s=readStaticMesh(readAsset(root/L"mesh"/mesh));const auto g=geometry(s);
 const ObjectRenderBinding* b=nullptr;for(const auto& [id,e]:c.bindings.entries())if(ResourceCatalog::normalizeName(e.mesh)==ResourceCatalog::normalizeName(mesh)){b=&e;break;}
 std::ofstream o(out);o<<"# "<<mesh<<" (Darkfall original UVs, v flipped to OBJ convention: vt = u, 1-v)\n";
 for(const auto& p:g.p)o<<"v "<<p[0]<<" "<<p[1]<<" "<<-p[2]<<"\n";   // left-handed D3D -> right-handed OBJ (z mirrored, winding flipped below)
 for(const auto& t:g.uv)o<<"vt "<<t[0]<<" "<<1-t[1]<<"\n";for(const auto& n:g.n)o<<"vn "<<n[0]<<" "<<n[1]<<" "<<-n[2]<<"\n";
 for(size_t si=0;si<s.materials.size();++si){const auto r=meshSubsetRange(s,si);std::string tex;if(b)if(const auto* ov=authoredTextureOverride(*b,r.attribute,0))tex=ov->authoredName;
  if(!filter.empty()&&ResourceCatalog::normalizeName(tex).find(filter)==std::string::npos)continue;
  o<<"g subset"<<si<<"\nusemtl "<<(tex.empty()?"none":tex)<<"\n";
  for(uint32_t f=r.firstFace;f<r.firstFace+r.faceCount&&f*3+2<g.idx.size();++f){const uint32_t a=g.idx[f*3]+1,bb=g.idx[f*3+1]+1,cc=g.idx[f*3+2]+1;o<<"f "<<a<<"/"<<a<<"/"<<a<<" "<<cc<<"/"<<cc<<"/"<<cc<<" "<<bb<<"/"<<bb<<"/"<<bb<<"\n";}}
 return 0;}
}
int main(int argc,char** argv){try{
 if(argc>=3&&std::string(argv[1])=="inventory")return inventory(argv[2]);
 if(argc>=4&&std::string(argv[1])=="export")return exportObj(argv[2],argv[3],argc>4?argv[4]:"");
 std::cerr<<"usage: inventory <out.json> | export <mesh> <out.obj> [textureFilter]\n";return 1;
}catch(const std::exception& e){std::cerr<<"mod_buildings_tool: "<<e.what()<<"\n";return 2;}}
