#include "object_type_request.hpp"
#include "scene_query.hpp"
#include <iostream>
using namespace df64;using namespace df64::mw;using namespace df64::phys;
int main()try{
 int checks=0;auto check=[&](bool condition,const char* why){++checks;if(!condition)throw std::runtime_error(why);};
 ActorDispatch actors;ActorObjectRequests objects(actors);StaticScene scene;
 px::P370_bft request;request.bT=50;request.ada=60;request.GUID=70;request.cpd=0;request.ObjectType=123456;
 check(objectTypeRequest(*request.to(),objects,scene)==0,"empty mask needs no object");
 request.cpd=2;check(objectTypeRequest(*request.to(),objects,scene)==0,"unknown mask bits ignored");
 request.cpd=1;check(objectTypeRequest(*request.to(),objects,scene)==-1,"missing engine object returns original minus one");
 objects.insertEngineObject(50,{{0,0,5},{0,0,0,1}});int moves=0;objects.poseChanged([&](uint64_t,const ActorPlacement&){++moves;});
 check(objectTypeRequest(*request.to(),objects,scene)==0&&objects.resourceType(50)==123456,"typed request updates actual active resource identity");
 check(moves==0&&objects.placement(50)->position==std::array<float,3>{0,0,5},"metadata update cannot emit motion or move the object");
 auto shape=std::make_shared<Shape>();shape->spheres.push_back({{0,0,0},1});shape->boundRadius=1;
 StaticObject collision;collision.key=9;collision.engineGuid=50;collision.ownerGuid=99;collision.fixed=fixOf({0,0,5});collision.shape=shape;collision.physicsType=type_bits::character;collision.resourceType=12;collision.box={-1,-1,4,1,1,6};scene.add(collision);
 restoreObjectResourceTypes(objects,scene);check(scene.findEngine(50)->resourceType==123456,"assembled collision recreation restores prior runtime identity");
 SceneQueries queries([&](const std::array<float,6>& box){std::vector<SceneNode> nodes;scene.query(box,[&](const StaticObject& o){SceneNode n;n.guid=o.engineGuid;n.owner=o.ownerGuid;n.resource=o.resourceType;n.physicsType=o.physicsType;n.object=o;nodes.push_back(n);});return nodes;});
 SceneLine line;line.length=10;auto hits=queries.line(line);
 check(hits.size()==1&&hits[0].resource==123456&&hits[0].guid==50&&hits[0].owner==99,"actual line query publishes new resource with unchanged GUID/owner");
 request.ObjectType=0;check(objectTypeRequest(*request.to(),objects,scene)==0&&scene.findEngine(50)->resourceType==0,"zero resource type is an explicit original assignment");
 collision.resourceType=12;scene.add(collision);restoreObjectResourceTypes(objects,scene);
 check(scene.findEngine(50)->resourceType==0,"zero runtime identity survives collision synchronization");
 request.ObjectType=-1;check(objectTypeRequest(*request.to(),objects,scene)==0&&objects.resourceType(50)==-1&&scene.findEngine(50)->resourceType==-1,"signed resource value preserved without invented filtering");
 check(scene.findEngine(50)->physicsType==type_bits::character,"resource identity update never changes physics category bits");
 line.ignoreTypes=type_bits::character;check(queries.line(line).empty(),"original category filter remains valid after resource identity update");
 check(objects.retire(50)==0,"real object retirement");scene.remove(9);request.ObjectType=333;
 check(objectTypeRequest(*request.to(),objects,scene)==0&&objects.resourceType(50)==333,"retired engine object accepts resource update");
 ObjectRemoveRequest remove;remove.objectGuid=50;remove.mode=2;check(objects.remove(remove)==0&&!objects.resourceType(50),"actual deletion removes resource metadata");
 check(objectTypeRequest(*request.to(),objects,scene)==-1,"deleted object cannot be implicitly recreated by type update");
 objects.insertEngineObject(50,{});check(!objects.resourceType(50),"new object with reused GUID does not inherit deleted identity");
 // Level-backed collision objects have no actor placement; their stored identity
 // is updated directly and naturally disappears when the level object unloads.
 collision.engineGuid=80;collision.resourceType=14;scene.add(collision);request.bT=80;request.ObjectType=456;
 check(objectTypeRequest(*request.to(),objects,scene)==0&&scene.findEngine(80)->resourceType==456,"level collision object accepts original resource type update");
 scene.remove(9);collision.resourceType=14;scene.add(collision);check(scene.findEngine(80)->resourceType==14,"new level object starts with authored identity");
 check(!objects.exists(80),"level metadata update does not synthesize an actor");
 std::cout<<checks<<" original object resource-type checks passed (wire, lifecycle, real line query, category separation)\n";return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
