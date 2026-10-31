#include "prop_shader_bounds.hpp"
#include "asset_io.hpp"
#include "world_bindings.hpp"
#include "shader_definitions.hpp"
#include "material_resolution.hpp"
#include "object_bounds.hpp"
#include <iostream>
#include <set>
#include "df64_paths.hpp"
using namespace df64;
namespace {
size_t checks=0;
std::string context;
void require(bool v){++checks;if(!v)throw std::runtime_error("prop shader bound assertion "+std::to_string(checks));}
void contains(const std::array<float,6>& box,const std::array<float,3>& p){for(size_t a=0;a<3;++a){if(!(p[a]>=box[a] && p[a]<=box[a+3]))std::cerr<<context<<" axis="<<a<<" sample="<<p[a]<<" bounds="<<box[a]<<','<<box[a+3]<<'\n';require(p[a]>=box[a] && p[a]<=box[a+3]);}}
}
int main(){try{
    const std::filesystem::path port=df64path::port(),root=df64path::data();
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));ObjectBounds authored(readAsset(port/L"out/assets/object_bounds.bin"));
    const std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    const std::array<float,6> box{-2,-3,-4,2,5,4},oddAuth{-2,-8,-4,2,2,4};
    render::EnvironmentLighting lighting;lighting.present|=render::env_present::wind;lighting.windDirection={2.f,-.4f,.6f};
    require(!propShaderWorldBounds(box,0,{},nullptr,identity,lighting));
    require(!propShaderWorldBounds(box,propLeaves,{},&oddAuth,identity,lighting));
    require(!propShaderWorldBounds(box,propWind,{},nullptr,identity,lighting));
    auto invalid=oddAuth;invalid[4]=invalid[1];require(!propShaderWorldBounds(box,propWind,{},&invalid,identity,lighting));
    auto brokenWind=lighting;brokenWind.windDirection[0]=NAN;require(!propShaderWorldBounds(box,propWind,{},&oddAuth,identity,brokenWind));
    require(propPositionProgram("wavebanner.teq")==0 && propPositionProgram("tentshader.teq")==0);
    for(const auto* file:{"water_coast.teq","water_mud.teq","armoursharp.teq","prop_alphametal.teq","alphaglow.teq"})require(propPositionProgram(file)==propRigid);
    require(propPositionProgram("defaultshader_a_cw.teq")==propRotateY);
    const std::optional<std::array<float,3>> longNormals=std::array<float,3>{8,3,5};
    const auto longLeaves=propShaderWorldBounds(box,propLeaves,longNormals,&oddAuth,identity,lighting);require(bool(longLeaves));
    contains(*longLeaves,{box[3]+4.f,box[4]+1.5f,box[5]+2.5f});
    StaticMesh wrongNormal;wrongNormal.vertexCount=1;wrongNormal.stride=12;wrongNormal.vertexBytes.resize(12);wrongNormal.declaration.push_back({0,0,3,0,3,0});require(!propNormalExtent(wrongNormal));
    const auto rotating=propShaderWorldBounds(box,propRotateY,{},nullptr,identity,lighting);require(bool(rotating));
    for(int step=0;step<360;++step)for(const float x:{-2.f,2.f})for(const float z:{-4.f,4.f}){const float r=step*.01745329252f;contains(*rotating,{x*std::cos(r)+z*std::sin(r),1,-x*std::sin(r)+z*std::cos(r)});}
    std::set<std::string> visited;size_t meshes=0,vertices=0,rawNormalsOverOne=0;
    for(const auto& pair:bindings.entries()){
        const auto& binding=pair.second;bool wind=false,leaf=false;
        std::vector<const ShaderDefinition*> materials;
        if(binding.globalEnabled){if(const auto* s=shaders.find(binding.globalShader))materials.push_back(s);}
        else for(const auto& s:binding.subsets)if(const auto* shader=shaders.find(s.shader))materials.push_back(shader);
        for(const auto* s:materials){const auto f=ResourceCatalog::normalizeName(s->effect());wind|=f=="treepineshader.teq";leaf|=f=="treepineshadervp.teq";}
        if((!wind&&!leaf)||!visited.insert(binding.mesh).second)continue;
        const auto* originalBox=authored.find(binding.typeId);if(!originalBox || (*originalBox)[4]<=(*originalBox)[1])continue;
        context=binding.mesh;
        const auto mesh=readStaticMesh(readAsset(root/L"mesh"/binding.mesh));const auto normalExtent=propNormalExtent(mesh);if(leaf&&!normalExtent)throw std::runtime_error("unsupported leaf normals "+binding.mesh);
        if(normalExtent && *std::max_element(normalExtent->begin(),normalExtent->end())>1.001f)++rawNormalsOverOne;
        std::array<float,6> meshBox{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};for(const auto& p:mesh.positions)for(size_t a=0;a<3;++a){meshBox[a]=std::min(meshBox[a],p[a]);meshBox[a+3]=std::max(meshBox[a+3],p[a]);}
        LevelObject placement;placement.position={-3169.524f,214.8376f,2525.868f};placement.rotation={.31f,1.7f,-.27f};const auto world=placementMatrix(placement);
        const unsigned flags=(wind?propWind:0u)|(leaf?propLeaves:0u);const auto result=propShaderWorldBounds(meshBox,flags,normalExtent,originalBox,world,lighting);require(bool(result));
        const auto localWind=render::windDirectionObjectSpace(lighting,world);
        const double bias=double((*originalBox)[1])/(double((*originalBox)[4])-(*originalBox)[1]);
        const VertexElement* normal=nullptr;for(const auto& e:mesh.declaration)if(e.usage==3 && e.usageIndex==0 && e.stream==0)normal=&e;
        for(size_t v=0;v<mesh.positions.size();++v){const auto& p=mesh.positions[v];const float amplitude=static_cast<float>(.051*(p[1]-bias));std::array<float,3> n{};if(normal)std::memcpy(n.data(),mesh.vertexBytes.data()+v*mesh.stride+normal->offset,12);
            for(const float phase:{-1.f,1.f}){
                if(wind){auto sample=p;for(size_t a=0;a<3;++a)sample[a]+=localWind[a]*phase*amplitude;contains(*result,transformPosition(world,sample));}
                if(leaf)for(const float leafPhase:{-1.f,1.f}){auto sample=p;for(size_t a=0;a<3;++a)sample[a]+=n[a]*.5f*leafPhase;sample=transformPosition(world,sample);for(size_t a=0;a<3;++a)sample[a]+=lighting.windDirection[a]*phase*amplitude;contains(*result,sample);}
            }
        }
        ++meshes;vertices+=mesh.positions.size();
    }
    std::cout<<"Observed tree meshes="<<meshes<<" vertices="<<vertices<<" non-unit-normal meshes="<<rawNormalsOverOne<<'\n';
    require(meshes>10 && vertices>1000);
    std::cout<<"PASS "<<checks<<" conservative shader bounds checks; "<<meshes<<" original tree meshes, "<<vertices<<" vertices, "<<rawNormalsOverOne<<" meshes with non-unit leaf normals\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
