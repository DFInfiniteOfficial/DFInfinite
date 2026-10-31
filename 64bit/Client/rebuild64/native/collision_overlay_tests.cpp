// DF64 collision overlay (DF64_COLLISION_OVERLAY, data_trees_v1): WorldCollision::loadShape reads
// <overlay>/collision/partial/<file> before dfdata, off by default. Not original behaviour (a data overlay).
#include "world_collision.hpp"
#include "middleware/mw_core.hpp"
#include <cmath>
#include <iostream>
#include <stdlib.h>
#include "df64_paths.hpp"
using namespace df64;using namespace df64::mw;
int run(){
    int checks=0;auto check=[&](bool value,const std::string& message){++checks;if(!value)throw std::runtime_error(message);};
    const std::filesystem::path overlay=df64path::client()/L"data_trees_v1";
    if(!std::filesystem::is_directory(overlay/L"collision/partial")){std::cout<<"SKIP collision overlay: "<<overlay.u8string()<<" absent\n";return 0;}
    const auto root=dataRoot();WorldCollisionCatalog catalog(readAsset(portRoot()/L"out/assets/world_collision.bin"));
    // The shipped catalog entry of the common pine (type 70025): AABB tree over the render mesh's index buffer.
    const auto* pine=catalog.type(70025);
    check(pine&&pine->kind==phys::scheme_kind::aabbRender&&pine->file=="tree_pines_common010_p216.sfm.static.sfaabbtreecollisionscheme.sfc","shipped pine catalog entry");
    WorldCollision plain(root,catalog);
    const auto original=plain.definitionShape(*pine);
    check(original->mesh&&!original->mesh->tree.ownsGeometry&&plain.stats().overlayShapes==0,"overlay off: original render-mesh collision");
    WorldCollision world(root,catalog,overlay);
    const auto shape=world.definitionShape(*pine);
    check(shape->mesh&&shape->mesh->tree.ownsGeometry,"overlay on: own-geometry trunk collision (flags 0x2c)");
    check(shape->mesh->vertices.size()==194&&shape->mesh->indices.size()==1152&&shape->mesh->tree.items.size()==384,"overlay pine matches manifest (194 verts, 384 tris)");
    check(world.stats().overlayShapes==1,"overlay shape counted");
    // Trunk centre at 1 m from the trunk vertices, then a horizontal ray onto the bark (manifest r_at_1m = 0.402).
    double cx=0,cz=0;int n=0;for(const auto& v:shape->mesh->vertices)if(v[1]>-0.1f&&v[1]<2.5f){cx+=v[0];cz+=v[2];++n;}
    check(n>0,"trunk rings between 0 and 2.5 m");cx/=n;cz/=n;
    const std::array<float,3> place{100,50,-200};
    world.scene().add(WorldCollision::assembledObject(1,1,0,-1,phys::type_bits::staticObject,shape,place,{0,0,0,1}));
    const std::array<float,3> origin{place[0]+static_cast<float>(cx)+5.0f,place[1]+1.0f,place[2]+static_cast<float>(cz)};
    const auto hit=world.rayCast(origin,{-1,0,0},10.0f,0,false);
    check(hit.has_value(),"ray hits the overlay trunk");
    std::cout<<"overlay pine trunk centre ("<<cx<<", "<<cz<<"), ray hit at "<<hit->first<<" m (bark radius "<<5.0f-hit->first<<")\n";
    check(std::fabs((5.0f-hit->first)-0.402f)<0.08f,"ray stops at the bark radius");
    const std::array<float,3> beside{origin[0]-4.0f,origin[1],origin[2]};   // 1 m from the axis
    check(!world.sphereOccupied(beside,0.4f,false),"0.4 m sphere 1 m from the axis is free");
    check(world.sphereOccupied({beside[0]-0.5f,beside[1],beside[2]},0.4f,false),"0.4 m sphere 0.5 m from the axis touches the bark");
    check(!world.segmentBlocked({origin[0],place[1]+16.0f,origin[2]},{origin[0]-10.0f,place[1]+16.0f,origin[2]},false),"nothing above the last trunk ring (14.5 m)");
    // Overlay catalog (compile_world_collision.py --overlay): a former SFDUMMYCOLLISIONSCHEME bush gets the overlay trunk.
    const auto catalogV1=portRoot()/L"out/assets_trees_v1/world_collision.bin";
    if(std::filesystem::is_regular_file(catalogV1)){
        WorldCollisionCatalog v1(readAsset(catalogV1));
        check(catalog.type(69931)&&catalog.type(69931)->kind==phys::scheme_kind::dummy,"shipped jungle bush is a dummy scheme");
        const auto* bush=v1.type(69931);check(bush&&bush->kind==phys::scheme_kind::aabbOwn,"overlay catalog: jungle bush is an own-geometry AABB tree");
        const auto bushShape=world.definitionShape(*bush);check(bushShape->mesh&&bushShape->mesh->tree.items.size()==120,"overlay bush trunk loads (120 tris)");
        bool failed=false;try{plain.definitionShape(*bush);}catch(const std::exception&){failed=true;}check(failed,"overlay catalog without the overlay folder fails loudly");
    }else std::cout<<"note: "<<catalogV1.u8string()<<" absent, overlay catalog checks skipped\n";
    // Environment switch.
    check(_wputenv_s(L"DF64_COLLISION_OVERLAY",L"")==0&&WorldCollision::overlayFromEnvironment().empty(),"unset env = no overlay");
    check(_wputenv_s(L"DF64_COLLISION_OVERLAY",overlay.c_str())==0&&WorldCollision::overlayFromEnvironment()==std::filesystem::canonical(overlay),"env selects the overlay");
    bool rejected=false;_wputenv_s(L"DF64_COLLISION_OVERLAY",(df64path::client()/L"no_such_overlay").c_str());try{WorldCollision::overlayFromEnvironment();}catch(const std::exception&){rejected=true;}
    check(rejected,"overlay without collision/partial rejected");
    rejected=false;_wputenv_s(L"DF64_COLLISION_OVERLAY",L"C:\\Windows");try{WorldCollision::overlayFromEnvironment();}catch(const std::exception&){rejected=true;}
    check(rejected,"overlay outside the 64-bit client folder rejected");
    _wputenv_s(L"DF64_COLLISION_OVERLAY",L"");
    std::cout<<checks<<" collision overlay checks passed\n";return 0;
}
int main(){try{return run();}catch(const std::exception& e){std::cerr<<"FAIL collision overlay: "<<e.what()<<std::endl;return 1;}}
