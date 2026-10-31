#include "particle_bone_relations.hpp"
#include <iostream>
#include <stdexcept>
using namespace df64;
int main(){int checks=0;auto check=[&](bool value,const char* text){++checks;if(!value)throw std::runtime_error(text);};
    ParticleBoneRelations relations;
    ParticleBoneRelations::Matrix matrix{0,0,-.0254f,0,0,.0254f,0,0,.0254f,0,0,0,10,20,30,1};
    const ParticleBoneRelations::Frame frame=[&](uint64_t g,const std::string& bone)->std::optional<ParticleBoneRelations::Matrix>{if(g==1&&bone=="hand")return matrix;return std::nullopt;};
    const ParticleBoneRelations::IsEmitter emitter=[](uint64_t g){return g==2;};
    const ParticleBoneRelations::Allocate allocate=[](uint64_t){return uint64_t(9);};
    mw::px::P505_lkx q;q.RelationGUID=3;q.amv=1;q.amw=2;q.lmX=1;q.li="hand";q.lj=mw::Vec3{1,0,0};q.lmY=mw::Vec3{0,0,1};q.ModifyDirection=true;
    uint64_t assigned=0;check(relations.request(q,frame,emitter,allocate,assigned)==0&&assigned==3,"bone emitter create");
    check(relations.request(q,frame,emitter,allocate,assigned)==-1,"duplicate relation rejected");
    ParticleBoneRelations::V3 position{},direction{};bool rotated=false;size_t calls=0;
    const ParticleBoneRelations::Publish publish=[&](uint64_t g,const auto& p,const auto& d){check(g==2,"correct emitter published");position=p;rotated=d.has_value();if(d)direction=*d;++calls;};
    relations.tick(frame,publish);check(position==ParticleBoneRelations::V3{10,20,29},"offset is metres after removing skeleton basis scale");
    check(rotated&&direction==ParticleBoneRelations::V3{1,0,0},"particle direction follows the bone rotation");
    matrix[12]=12;relations.tick(frame,publish);check(position[0]==12,"moving parent updates the emitter");
    q.lmX=4;q.lj=mw::Vec3{0,1,0};q.lmY=mw::Vec3{0,1,0};check(relations.request(q,frame,emitter,allocate,assigned)==0,"direction and translation modify");
    relations.tick(frame,publish);check(position==ParticleBoneRelations::V3{12,21,30}&&direction==ParticleBoneRelations::V3{0,1,0},"modified parameters applied");
    q.lj=mw::Vec3{40000,0,0};check(relations.request(q,frame,emitter,allocate,assigned)==-1,"out-of-range modification rejected atomically");
    q.lmX=2;check(relations.request(q,frame,emitter,allocate,assigned)==0&&relations.size()==0,"relation removed");
    check(relations.request(q,frame,emitter,allocate,assigned)==-1,"missing relation failure");
    q.lmX=1;q.lj=mw::Vec3{};q.ModifyDirection=false;q.V=true;
    check(relations.request(q,frame,emitter,allocate,assigned)==0&&assigned==9,"allocated relation GUID returned");
    relations.tick(frame,publish);check(!rotated,"ModifyDirection false preserves emitter direction");
    relations.forget(2);check(relations.size()==0,"emitter removal clears links");
    q.li="absent";check(relations.request(q,frame,emitter,allocate,assigned)==-1,"missing bone rejected");
    q.li="hand";q.amw=8;check(relations.request(q,frame,emitter,allocate,assigned)==-1,"non-quad target rejected");
    q.amw=2;relations.request(q,frame,emitter,allocate,assigned);const auto before=calls;
    relations.tick([](uint64_t,const std::string&)->std::optional<ParticleBoneRelations::Matrix>{return std::nullopt;},publish);
    check(calls==before,"inactive parent does not publish a stale pose");relations.forget(1);check(relations.size()==0,"parent removal clears links");
    std::cout<<checks<<" particle bone relation checks passed\n";
}
