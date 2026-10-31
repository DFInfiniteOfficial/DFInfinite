#include "scene_query.hpp"
#include "middleware/line_sensor.hpp"
#include "position_report.hpp"
#include <iostream>
using namespace df64;using namespace df64::phys;
int main(){int checks=0;auto check=[&](bool v,const char* m){++checks;if(!v){std::cerr<<"FAIL "<<m<<std::endl;throw std::runtime_error(m);}};
 auto shape=std::make_shared<Shape>();shape->spheres.push_back({{0,0,0},1});shape->boundRadius=1;SceneNode n;n.guid=42;n.owner=99;n.resource=123;n.physicsType=type_bits::character;n.character=true;n.object.fixed=fixOf({0,0,5});n.object.shape=shape;
 std::vector<SceneNode> nodes{n};SceneQueries queries([&](const auto&){return nodes;});SceneLine q;q.length=10;auto h=queries.line(q);check(h.size()==1,"sphere hit");check(h[0].distance==4,"sphere entry distance");check(h[0].owner==99&&h[0].resource==123,"hit identity");q.exclude={42};check(queries.line(q).empty(),"ignore self");q.exclude.clear();q.ignoreTypes=type_bits::character;check(queries.line(q).empty(),"type mask");q.ignoreTypes=0;q.length=3;check(queries.line(q).empty(),"length");q.length=10;q.direction={1,0,0};check(queries.line(q).empty(),"ray miss");check(queries.sphere({0,0,3},1).size()==1,"sphere boundary");check(queries.sphere({0,0,2},1).empty(),"sphere outside");q.direction={0,0,1};n.guid=43;n.object.fixed=fixOf({0,0,8});nodes.push_back(n);q.nearest=true;check(queries.line(q).size()==1&&queries.line(q)[0].guid==42,"nearest");q.nearest=false;check(queries.line(q).size()==2,"all hits");q.origin={0,0,5};check(queries.line(q)[0].distance==0,"inside sphere");
 // Reproduction: Alfar feet 3.572 m above Mahirim feet; swing origin is 1.554 m above the attacker.
 shape=std::make_shared<Shape>();shape->spheres={{{0,1.15f,0},.45f},{{0,.45f,0},.45f}};shape->boundRadius=2.33999f;
 n.guid=50;n.object.shape=shape;n.object.fixed=fixOf({-.501f,3.572327f,-1.536377f});nodes={n};
 SceneLine swing;swing.origin={0,1.554073f,0};swing.direction=normalize(V3{-.501f,0,-1.536377f});swing.length=2.0742986f;
 check(queries.disc(swing,{0,1,0},1.0471976f,10).empty(),"tree-height target outside blade sweep");
 nodes[0].object.fixed=fixOf({-.501f,0,-1.536377f});auto disc=queries.disc(swing,{0,1,0},1.0471976f,10);
 check(disc.size()==1&&disc[0].guid==50,"ground-level authored body hit");check(disc[0].point==disc[0].origin,"disc reply contains node origin");
 swing.exclude={50};check(queries.disc(swing,{0,1,0},1.0471976f,10).empty(),"disc self exclusion");swing.exclude.clear();
 swing.direction=neg(swing.direction);check(queries.disc(swing,{0,1,0},1.0471976f,10).empty(),"target behind swing");swing.direction=neg(swing.direction);
 auto wallShape=std::make_shared<Shape>();wallShape->spheres={{{0,1.55f,0},.6f}};wallShape->boundRadius=3;
 SceneNode wall;wall.guid=70;wall.object.shape=wallShape;wall.object.fixed=fixOf({-.25f,0,-.76f});nodes.push_back(wall);
 disc=queries.disc(swing,{0,1,0},1.0471976f,10);check(disc.size()==1&&disc[0].guid==70,"nearest wall occludes body in swing fan");
 check(queries.disc(swing,{0,0,0},1,10).empty(),"invalid disc plane rejected");check(queries.disc(swing,{0,1,0},1,1).empty(),"single-ray division by zero rejected");
 PositionReport report;report.window=1;report.checks=3;check(!report.sample(1,{0,0,0},{0,0,0,1}),"unchanged pose does not report");
 check(report.sample(1,{0,2,0},{0,0,0,1})&&report.counter==1,"changed physics pose reports");check(!report.sample(2,{0,3,0},{0,0,0,1}),"outstanding window blocks report");
 report.modify(4);check(report.counter==0&&report.sample(2,{0,3,0},{0,0,0,1}),"Java acknowledgement reopens window");report.modify(0x10);report.mode=4;report.checks=1;report.positionDelta=1;
 check(!report.sample(3,{0,4,0},{0,0,0,1}),"threshold equality does not fire");check(report.sample(3,{0,4.01f,0},{0,0,0,1}),"threshold excess fires");
 report.modify(0x10);report.mode=2;report.interval=2;check(!report.sample(4,{0,4.01f,0},{0,0,0,1}),"time delta throttles");check(report.sample(5,{0,4.01f,0},{0,0,0,1}),"periodic report resumes");report.modify(0x10);report.modify(4);check(report.counter==0,"ack does not underflow");
 nodes={n};nodes[0].guid=42;nodes[0].physicsType=type_bits::character;nodes[0].object.shape=std::make_shared<Shape>(*wallShape);nodes[0].object.fixed=fixOf({0,0,5});
 check(std::fabs(queries.sweepSphere({0,1.55f,0},{0,0,10},.4f,0,{})-.4f)<.0001f,"camera sweep sphere contact includes both radii");
 check(queries.sweepSphere({0,1.55f,0},{0,0,10},.4f,0,{42})==std::numeric_limits<float>::max(),"camera ignores attached object GUID");
 check(queries.sweepSphere({0,1.55f,0},{0,0,10},.4f,type_bits::character,{})==std::numeric_limits<float>::max(),"camera physics type exclusion");
 check(queries.sweepSphere({0,1.55f,5},{0,0,1},.4f,0,{})==0,"camera initial overlap");
 auto triangles=std::make_shared<TriangleMesh>();triangles->vertices={{-10,-10,5},{0,10,5},{10,-10,5}};triangles->indices={0,1,2};
 triangles->tree.nodes.push_back({{-10,-10,5,10,10,5},0,1});triangles->tree.items={0};
 auto triangleShape=std::make_shared<Shape>();triangleShape->mesh=triangles;nodes[0].object.shape=triangleShape;nodes[0].object.fixed={0,0,0};
 check(std::fabs(queries.sweepSphere({0,0,0},{0,0,10},.4f,0,{})-.46f)<.0001f,"camera sweep stops sphere before triangle plane");
 check(queries.sweepSphere({0,0,0},{0,0,-10},.4f,0,{})==std::numeric_limits<float>::max(),"camera triangle sweep moving away");
 // Render-box weather must preserve authored non-unit direction parameters.
 SceneLine weather;weather.origin={0,0,0};weather.direction={0,0,2};weather.length=3;
 auto wh=queries.parameterLine(weather);check(wh&&std::fabs(wh->distance-2.5f)<.00001f&&wh->point==V3{0,0,5},"weather mesh parameter preserves unnormalized direction");
 weather.length=2;check(!queries.parameterLine(weather),"weather mesh parameter-limited range");
 auto weatherShape=std::make_shared<Shape>();weatherShape->spheres.push_back({{0,0,5},1});nodes[0].object.shape=weatherShape;weather.length=3;
 wh=queries.parameterLine(weather);check(wh&&std::fabs(wh->distance-(10-std::sqrt(76.f)))<.00001f,"weather sphere preserves original unit-direction assumption");
 weather.direction={0,0,.5f};weather.length=10;wh=queries.parameterLine(weather);check(!wh,"original sphere projection law can miss slow nonunit wind direction");
 weather.direction={0,0,1};weather.length=4;check(!queries.parameterLine(weather),"original sphere endpoint comparison is strict");weather.length=5;
 weather.exclude={nodes[0].guid};check(!queries.parameterLine(weather),"weather object exclusion");weather.exclude.clear();
 weather.direction={0,0,0};check(!queries.parameterLine(weather),"weather degenerate direction safe miss");
 // Crosshair target sensor (0x9e, hiv): the own body and what it owns are never reported; others are, even right behind.
 {using namespace df64::mw;auto ball=std::make_shared<Shape>();ball->spheres.push_back({{0,0,0},.5f});ball->boundRadius=.5f;
  auto put=[&](uint64_t guid,uint64_t owner,float z){SceneNode x;x.guid=guid;x.owner=owner;x.resource=7;x.physicsType=type_bits::character;x.character=true;x.object.shape=ball;x.object.fixed=fixOf({0,0,z});return x;};
  nodes={put(100,100,3),put(101,100,3.6f),put(200,200,5),put(300,0,9)};   // own body, its attachment, another player behind it, a world prop
  LineSensors sensors;SceneLine ray;ray.length=100;
  auto fresh=[]{LineSensor x;x.attach=2;x.length=100;return x;};
  check(lineSensorRequest(sensors,7,65,fresh(),0,0,{})==0,"targeting sensor created before the player mesh is known");
  auto hits=lineSensorHits(queries,sensors.at(7),ray);check(!hits.empty()&&hits[0].guid==100,"without an ExcludeList the own body is the first hit");
  check(lineSensorRequest(sensors,7,65|8,fresh(),0,0,{100})==0&&sensors.size()==1,"create for a live SensorGUID replaces it (01275f10), not refused");
  hits=lineSensorHits(queries,sensors.at(7),ray);
  check(hits.size()==2&&hits[0].guid==200&&hits[1].guid==300,"own body and its owned attachment skipped; player behind and prop still hit");
  check(std::none_of(hits.begin(),hits.end(),[](const SceneHit& x){return x.guid==100||x.owner==100;}),"nothing of the own player reported");
  check(lineSensorRequest(sensors,7,0x10,std::nullopt,0,0,{100})==0&&lineSensorHits(queries,sensors.at(7),ray)[0].guid==100,"remove ExcludeList (0x10)");
  check(lineSensorRequest(sensors,7,0x20,std::nullopt,0,0,{0})==0&&lineSensorHits(queries,sensors.at(7),ray).size()==4,"owner 0 never matches an excluded null GUID");
  check(lineSensorRequest(sensors,7,8,std::nullopt,0,0,{100,100})==0&&sensors.at(7).exclude.size()==2,"add ExcludeList (8) without duplicates");
  check(lineSensorRequest(sensors,7,4,std::nullopt,1,7,{})==0&&sensors.at(7).hitType==1&&sensors.at(7).resource==7,"LineHitType / ObjectType (4)");
  check(lineSensorRequest(sensors,7,2,std::nullopt,0,0,{})==0&&sensors.empty(),"delete");
  check(lineSensorRequest(sensors,7,8,std::nullopt,0,0,{100})==-1,"modify of a missing sensor fails");
  SceneLine combat;combat.length=100;combat.exclude={100};check(queries.line(combat).size()==3&&queries.line(combat)[0].guid==101,"combat lines keep the exact-GUID exclusion only");}
 std::cout<<checks<<" scene query checks passed\n";}
