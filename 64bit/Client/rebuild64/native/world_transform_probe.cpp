#include "world_transform.hpp"
#include "world_bindings.hpp"
#include "static_mesh.hpp"
#include "asset_io.hpp"
#include <algorithm>
#include <iostream>
#include "df64_paths.hpp"
int main(){try{
    using namespace df64;const std::filesystem::path root=df64path::data(),port=df64path::port();
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));
    std::map<std::string,std::vector<std::array<float,3>>> meshes;std::vector<float> errors;
    std::vector<std::filesystem::path> paths;for(const auto& f:std::filesystem::directory_iterator(root/L"level"))if(f.path().extension()==L".lvl")paths.push_back(f.path());std::sort(paths.begin(),paths.end());
    size_t yawOnly=0,fullyRotated=0,withinTolerance=0;std::ofstream detail(port/L"reports/world_transform_bounds.jsonl");
    for(const auto& path:paths){const auto level=readLevel(readAsset(path));std::map<uint32_t,const AabbNode*> leafBySlot;std::map<uint32_t,uint32_t> slotByGuid;
        for(const auto& n:level.nodes)if(n.count==1)leafBySlot.emplace(n.first,&n);
        for(const auto& s:level.slots)slotByGuid.emplace(s[0],s[2]);size_t checked=0;
        for(const auto& o:level.objects){if(checked==16)break;if(o.space || !std::any_of(o.rotation.begin(),o.rotation.end(),[](float f){return f!=0;}))continue;
            const auto* b=bindings.find(o.typeId);if(!b || std::filesystem::path(b->mesh).extension()!=".sfm")continue;
            auto slot=slotByGuid.find(o.guid);if(slot==slotByGuid.end())continue;auto leaf=leafBySlot.find(slot->second);if(leaf==leafBySlot.end())continue;
            auto mesh=meshes.find(b->mesh);if(mesh==meshes.end())mesh=meshes.emplace(b->mesh,readStaticMesh(readAsset(root/L"mesh"/b->mesh)).positions).first;
            const auto matrix=placementMatrix(o);std::array<float,6> bounds{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
            for(const auto& p:mesh->second){const auto v=transformPosition(matrix,p);for(size_t a=0;a<3;++a){bounds[a]=std::min(bounds[a],v[a]);bounds[a+3]=std::max(bounds[a+3],v[a]);}}
            float error=0;for(size_t a=0;a<6;++a)error=std::max(error,std::abs(bounds[a]+(a<3?-0.2f:0.2f)-(leaf->second->box[a]+level.center[a%3])));
            errors.push_back(error);++checked;if(o.rotation[0]!=0 || o.rotation[2]!=0)++fullyRotated;else ++yawOnly;if(error<0.02f)++withinTolerance;
            detail<<"{\"level\":"<<jsonString(path.filename().string())<<",\"guid\":"<<o.guid<<",\"type_id\":"<<o.typeId<<",\"mesh\":"<<jsonString(b->mesh)<<",\"max_bounds_error\":"<<error<<"}\n";
        }
    }
    if(errors.empty())throw std::runtime_error("no placement evidence");std::sort(errors.begin(),errors.end());
    std::ofstream report(port/L"reports/world_transform_bounds.json");
    const std::string result="{\"samples\":"+std::to_string(errors.size())+",\"yaw_only\":"+std::to_string(yawOnly)+",\"fully_rotated\":"+std::to_string(fullyRotated)+",\"within_2cm\":"+std::to_string(withinTolerance)+",\"median_error\":"+std::to_string(errors[errors.size()/2])+",\"max_error\":"+std::to_string(errors.back())+"}";
    report<<result;std::cout<<result<<"\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}}
