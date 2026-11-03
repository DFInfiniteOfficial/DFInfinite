// Weapon attach (0x8f hgf AttachToBoneRequest) on the real assets.
// Java (lbg.java / kul.java / hpe.java) always sends body part index 2 for a held weapon. Monsters have one mesh part,
// so the bone must be looked up by name on the actor's whole skeleton (01308700), not on mesh part lh. Players have 4
// parts that all share parts[0]'s reference bones (ActorDispatch::checkParts), so their bone index is unchanged.
#include "visual_integration.hpp"
#include "actor_definitions.hpp"
#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include "asset_io.hpp"
#include "middleware/mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <cmath>
#include <iostream>
#include <map>
using namespace df64;using namespace df64::mw;
namespace {
int checks=0;
void check(bool value,const std::string& message){++checks;if(!value)throw std::runtime_error(message);}
size_t handBone(const StaticMesh& mesh,std::string& name){
    for(const char* want:{"rarmpalm","r_hand","r hand","palm","hand"})for(size_t i=0;i<mesh.bones.size();++i){
        auto n=animationName(mesh.bones[i].nameBytes,64);auto lower=n;for(auto& c:lower)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        if(lower.find(want)!=std::string::npos){name=n;return i;}}
    throw std::runtime_error("no hand bone in skeleton");
}
}
int run(){
    const auto port=portRoot(),root=dataRoot();
    ActorDefinitions definitions(readAsset(port/L"out/assets/actor_definitions.bin"));
    WorldBindings bindings(readAsset(port/L"out/assets/world_bindings.bin"));ShaderDefinitions shaders(readAsset(port/L"out/assets/shader_definitions.bin"));
    ResourceCatalog catalog(readAsset(port/L"out/assets/archive_index.raw"));
    ActorDispatch actors;ActorSpawner spawner(actors,definitions,root);
    visual::VisualSystem visuals(actors,spawner,definitions,shaders,catalog,bindings,visual::VisualSystem::Host{});
    std::map<uint64_t,ActorPlacement> places;std::map<uint64_t,ActorPlacement> placed;std::vector<int32_t> receipts;
    visual::VisualSystem::Host host;
    host.post=[&](const Record& r){if(r.id==px::P221_gbx::kId)receipts.push_back(px::P221_gbx::from(r).cW);};
    host.placement=[&](uint64_t g,ActorPlacement& p){const auto f=places.find(g);if(f==places.end())return false;p=f->second;return true;};
    host.visible=[](uint64_t){return true;};
    host.attachmentPhysics=[](uint64_t,bool,bool){return true;};
    host.attachmentPlacement=[&](uint64_t g,const ActorPlacement& p){placed[g]=p;};
    visuals.host(host);
    const std::string weaponKey="xml/waw/waw_signature_dwarf_01.xml";
    const auto attach=[&](uint64_t relation,uint64_t from,uint64_t to,const std::string& bone,int32_t part){
        px::P143_hgf r;r.RelationGUID=relation;r.ada=relation;r.awP=true;r.hWN=1;r.ll=false;r.li=bone;r.lk=Vec3{0,0,0};r.lj=Vec3{0,0,0};r.bhH=Vec3{1,1,1};r.amv=from;r.amw=to;r.lh=part;
        const auto record=r.to();receipts.clear();check(visuals.dispatch(*record,0),"0x8f handled");check(receipts.size()==1,"one 0x8f receipt");return receipts[0];};
    const auto close3=[](const std::array<float,3>& a,const std::array<float,3>& b,float eps){for(size_t i=0;i<3;++i)if(!(std::abs(a[i]-b[i])<=eps))return false;return true;};

    // 1. Monster: one-part animated actor, Java's part 2, hand bone found on the whole skeleton.
    {const std::string key="xml/animations/goblin_fighter.xml";const uint64_t goblin=0x80001,weapon=0x81001;
     spawner.spawn(spawner.firstClip(goblin,key));visuals.track(goblin,key);check(actors.parts(goblin).size()==1,"goblin has one mesh part");
     visuals.track(weapon,weaponKey);check(visuals.renderable(weapon),"weapon object tracked");
     ActorPlacement gp;gp.position={100,20,200};gp.rotation={0,0.7071068f,0,0.7071068f};places[goblin]=gp;
     ActorPlacement wp;wp.position={130,25,170};wp.rotation={0,0,0,1};places[weapon]=wp;   // spawn point away from the goblin
     std::string boneName;const size_t bone=handBone(*actors.mesh(goblin),boneName);
     check(attach(0x90001,goblin,weapon,boneName,2)==0,"monster weapon attach with part 2 succeeds");
     const auto link=visuals.attachmentLink(weapon);check(link&&link->parent==goblin&&link->bone==static_cast<int32_t>(bone),"monster weapon linked to the hand bone");
     // The weapon follows the hand: world = bone pose * container scale * actor placement (offset 0, scale 1).
     const auto expected=[&]{const auto pose=visuals.pose(goblin);const auto frame=actorMultiply(pose[bone],actorMultiply(actorContainerScale(),actorPlacementMatrix(gp)));return std::array<float,3>{frame[12],frame[13],frame[14]};};
     visuals.tick(0);check(placed.count(weapon)==1,"tick placed the attached weapon");
     const auto at0=placed[weapon].position;check(close3(at0,expected(),1e-3f),"weapon at the hand bone");
     check(!close3(at0,wp.position,1.f),"weapon no longer at its spawn point");
     float reach=0;for(size_t i=0;i<3;++i)reach+=(at0[i]-gp.position[i])*(at0[i]-gp.position[i]);check(std::sqrt(reach)<3.f,"weapon within reach of the goblin");
     // Move the goblin: the weapon moves with it.
     gp.position={110,21,205};places[goblin]=gp;visuals.tick(1);const auto at1=placed[weapon].position;
     check(close3(at1,expected(),1e-3f),"weapon follows the moved goblin");check(close3({at1[0]-at0[0],at1[1]-at0[1],at1[2]-at0[2]},{10,1,5},1e-2f),"weapon moved by the goblin's displacement");
     std::cout<<"monster: goblin_fighter bone "<<bone<<" '"<<boneName<<"' weapon at "<<at0[0]<<","<<at0[1]<<","<<at0[2]<<"\n";}

    // 2. Player: four parts on one skeleton; part 2's bone index (the previous lookup) equals the whole-skeleton index.
    {const std::string key="xml/animations/dwarf_m.xml";const uint64_t dwarf=0x80002,weapon=0x81002;
     {bool spawned=false;for(const auto& set:definitions.find(key)->animations){const auto clips=readAnimation(readAsset(root/set.resolved));for(const auto& c:clips.clips){try{spawner.spawn(spawner.locateClip(dwarf,key,animationName(c.header)));spawned=true;}catch(const std::exception&){}if(spawned)break;}if(spawned)break;}check(spawned,"dwarf spawned with a full-body clip");}visuals.track(dwarf,key);const auto& parts=actors.parts(dwarf);check(parts.size()==4,"dwarf has four mesh parts");
     visuals.track(weapon,weaponKey);check(visuals.renderable(weapon),"player weapon object tracked");
     ActorPlacement dp;dp.position={-50,10,40};dp.rotation={0,0,0,1};places[dwarf]=dp;ActorPlacement wp;wp.position={0,0,0};wp.rotation={0,0,0,1};places[weapon]=wp;
     std::string boneName;const size_t bone0=handBone(*parts[0],boneName);
     size_t before=parts[2]->bones.size();for(size_t i=0;i<parts[2]->bones.size();++i)if(animationName(parts[2]->bones[i].nameBytes,64)==boneName){before=i;break;}
     check(before==bone0,"part 2 and the body skeleton give the same bone index");
     check(attach(0x90002,dwarf,weapon,boneName,2)==0,"player weapon attach succeeds");
     const auto link=visuals.attachmentLink(weapon);check(link&&link->parent==dwarf&&link->bone==static_cast<int32_t>(before),"player weapon bone index unchanged");
     std::cout<<"player: dwarf_m bone "<<before<<" '"<<boneName<<"'\n";}

    // 3. Unknown bone name still fails (-1), as before.
    {const uint64_t weapon=0x81003;visuals.track(weapon,weaponKey);ActorPlacement wp;wp.position={1,1,1};wp.rotation={0,0,0,1};places[weapon]=wp;
     check(attach(0x90003,0x80001,weapon,"no such bone",2)==-1,"unknown bone rejected");check(!visuals.attachmentLink(weapon),"no link for unknown bone");}
    // 4. 2026-10-31: paperdoll texture / shader on an attached item mesh carry the OWNER's subset (Subset Legs = 3); the item
    //    has one unanimated part, so SubsetID is ignored (original 01320e70: vtbl+0x98 / 0x70) - was "visual subset absent".
    {const uint64_t greave=0x81004;visuals.track(greave,"xml/waw/alfar_m_greave_l_02.xml");check(visuals.renderable(greave),"greave tracked");
     px::P164_inq t;t.bT=greave;t.ada=0x90004;t.iXv=2;t.lh=3;t.iXw=0;t.iXx=std::string("dds\\l1_alf_u_armour.dds");
     check(visuals.dispatch(*t.to(),0),"0xa4 handled");
     const auto& tex=visuals.object(greave).parts.at(0).textures;const auto found=tex.find(0);
     check(found!=tex.end()&&found->second.find("l1_alf_u_armour")!=std::string::npos,"greave texture override on subset 3 lands on part 0 material 0");
     px::P163_iqj s;s.bT=greave;s.ada=0x90005;s.axC=2;s.dh=0;s.lh=3;s.Hj=std::string("shaderprop_alphametal.xml");
     check(visuals.dispatch(*s.to(),0),"0xa3 handled");
     check(visuals.object(greave).parts.at(0).materialShaders.at(0)=="shaderprop_alphametal.xml","greave material shader on subset 3 lands on part 0");
     t.iXw=1;t.iXx=std::string("dds\\m1_alf_u_armour.dds");visuals.dispatch(*t.to(),0);
     check(visuals.object(greave).parts.at(0).textures.at(0).find("l1_alf_u_armour")!=std::string::npos,"out-of-range material slot still refused");}
    std::cout<<checks<<" visual attach checks passed\n";return 0;
}
int main(){try{return run();}catch(const std::exception& e){std::cerr<<"FAIL visual attach: "<<e.what()<<std::endl;return 1;}}
