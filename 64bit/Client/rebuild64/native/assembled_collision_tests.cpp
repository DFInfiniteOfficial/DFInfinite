#include "middleware/assembled_collision.hpp"
#include "scene_query.hpp"
#include <iostream>
using namespace df64;using namespace df64::mw;
int run(){
    int checks=0;auto check=[&](bool value,const char* message){++checks;if(!value)throw std::runtime_error(message);};
    const auto root=dataRoot();WorldCollisionCatalog catalog(readAsset(portRoot()/L"out/assets/world_collision.bin"));WorldCollision world(root,catalog);
    check(catalog.type(68969)&&catalog.type(68969)->resourceType==101864,"original lake archive ID maps to r_Water game resource");
    check(catalog.resourceId("R_WATER")==101864&&catalog.resourceId("r_Terrain")==103404,"original case-insensitive game resource names");
    const auto catalogData=readAsset(portRoot()/L"out/assets/world_collision.bin");auto stale=catalogData;stale[4]=1;
    bool catalogRejected=false;try{WorldCollisionCatalog old(stale);}catch(const std::exception&){catalogRejected=true;}check(catalogRejected,"stale catalog rejected instead of returning wrong world IDs");
    auto truncated=catalogData;truncated.pop_back();catalogRejected=false;try{WorldCollisionCatalog shortFile(truncated);}catch(const std::exception&){catalogRejected=true;}check(catalogRejected,"truncated GameInfo resource table rejected");
    const std::string bindstone="xml/building/all/clan_cities/mahirim_clan_cities/clan_building_mahirim_bindstone_greater.xml";
    const auto definition=readAssembledCollision(root,bindstone,world);
    check(definition.has_value(),"original bindstone collision definition loads");
    check(definition->physicsType==phys::type_bits::spawnable,"original SpawnableStructure type");
    check(definition->resourceType==101605,"assembled bindstone keeps original GameInfo resource");
    check(definition->shape->mesh&&!definition->shape->mesh->tree.nodes.empty(),"actual authored collision tree loaded");
    check(!definition->shape->mesh->indices.empty(),"collision references original mesh index buffer");
    check(readAssembledCollision(root,"xml/building//all//clan_cities//mahirim_clan_cities//clan_building_mahirim_bindstone_greater.xml",world).has_value(),"original Java doubled interior separators load");
    const auto tower=readAssembledCollision(root,"xml/prop//all//starting_village_props//guard_tower_mahirim_01.xml",world);
    check(tower&&tower->shape->mesh&&!tower->shape->mesh->indices.empty(),"authored .sfm.static collision filename keeps its existing mesh extension");
    AssembledMeshCollisions assembled(world,root);assembled.track(77,bindstone);check(assembled.size()==1,"assembled mesh registered");
    AssembledCollisionPose placement;bool active=true;std::pair<uint64_t,int32_t> info{88,99};
    auto pose=[&](uint64_t guid)->std::optional<AssembledCollisionPose>{return active&&guid==77?std::optional<AssembledCollisionPose>{placement}:std::nullopt;};
    auto metadata=[&](uint64_t){return info;};assembled.sync(pose,metadata);
    const auto* object=world.scene().findEngine(77);check(object&&object->ownerGuid==88&&object->resourceType==99,"same collision scene carries typed object metadata");
    SceneQueries queries([&](const auto& bounds){std::vector<SceneNode> nodes;world.scene().query(bounds,[&](const phys::StaticObject& o){SceneNode node;node.guid=o.engineGuid;node.owner=o.ownerGuid;node.resource=o.resourceType;node.physicsType=o.physicsType;node.object=o;nodes.push_back(node);});return nodes;});
    const auto fraction=queries.sweepSphere({.13867f,1.4296f,2.5842f},{0,0,-3.375f},.3f,2040030,{});
    std::cout<<"bindstone original camera sweep fraction="<<fraction<<"\n";
    check(fraction>=0&&fraction<1,"reproduced live bindstone route hits original collision mesh");
    SceneLine ray;ray.origin={0,1,10};ray.direction={0,0,-1};ray.length=20;
    check(!queries.line(ray).empty(),"combat line queries see the same assembled mesh");
    const auto oldKey=object->key;placement.position={20,0,0};assembled.sync(pose,metadata);
    check(world.scene().findEngine(77)->fixed==phys::fixOf(placement.position),"mesh collider follows engine placement");
    check(world.scene().size()==1&&world.scene().findEngine(77)->key==oldKey,"movement replaces grid entry without duplicate");
    info={111,222};assembled.sync(pose,metadata);check(world.scene().findEngine(77)->ownerGuid==111&&world.scene().findEngine(77)->resourceType==222,"metadata update replaces collider");
    info={111,0};assembled.sync(pose,metadata);check(world.scene().findEngine(77)->resourceType==101605,"non-positive assembly override retains original XML GameInfo");
    active=false;assembled.sync(pose,metadata);check(world.scene().size()==0,"retired object leaves collision scene");
    active=true;assembled.sync(pose,metadata);check(world.scene().size()==1,"reactivated object restores collider");
    assembled.forget(77);check(assembled.size()==0&&world.scene().size()==0,"remove releases collider and grid keys");
    for(const auto* invalid:{"../x.xml","xml/../x.xml","xml//x.xml","C:/x.xml","/xml/x.xml","xml/x.xml:stream"}){
        bool rejected=false;try{readAssembledCollision(root,invalid,world);}catch(const std::exception&){rejected=true;}check(rejected,"unsafe assembled XML rejected");
    }
    std::cout<<checks<<" assembled mesh collision checks passed\n";return 0;
}
int main(){try{return run();}catch(const std::exception& e){std::cerr<<"FAIL assembled collision: "<<e.what()<<std::endl;return 1;}}
