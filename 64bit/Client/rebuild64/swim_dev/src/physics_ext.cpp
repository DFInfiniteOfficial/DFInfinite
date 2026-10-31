// Extensions: controller registry, module routing and the Simulation hooks (swim_dev). Evidence: SWIM_IMPL.md.
#include "physics_ext.hpp"
#include "mw_core.hpp"
#include "ocean_state.hpp"
#include <algorithm>
#include <string>
namespace df64::mw::physext {
using namespace df64::phys;
Extensions::Extensions(Simulation& sim,const StaticScene& scene,Host host):sim_(sim),scene_(scene),host_(std::move(host)){
    // Order = stepBegin / stepEnd order: the platform carry (0133e1a0) runs before the force stage of the misc module
    // (0136a8a0 / 0133f810 inside 0133f460), the sensors last.
    modules_.push_back(makeWaterModule(*this));
    modules_.push_back(makeMountModule(*this));
    modules_.push_back(makeMountSwimModule(*this));
    modules_.push_back(makeTankModule(*this));
    modules_.push_back(makeBoatModule(*this));
    modules_.push_back(makePlatformModule(*this));
    modules_.push_back(makeMiscModule(*this));
    modules_.push_back(makeSensorModule(*this));
    sim_.controllerStep=[this](Body& b){step(b);};
    sim_.controllerPost=[this](Body& b){post(b);};
    sim_.controllerRest=[this](const Body& b,bool& stable,bool& r){return rest(b,stable,r);};
    sim_.waterQuery=[this](Body& b){query(b);};
    sim_.frameReset=[this]{frameReset();};
    sim_.extStepBegin=[this]{for(auto& m:modules_)m->stepBegin();};
    sim_.extStepEnd=[this]{for(auto& m:modules_)m->stepEnd();};
}
Extensions::~Extensions(){
    sim_.controllerStep=nullptr;sim_.controllerPost=nullptr;sim_.controllerRest=nullptr;sim_.waterQuery=nullptr;sim_.frameReset=nullptr;
    sim_.extStepBegin=nullptr;sim_.extStepEnd=nullptr;
}
bool Extensions::handles(uint16_t id)const{for(const auto& m:modules_)if(m->handles(id))return true;return false;}
int32_t Extensions::request(const Record& r,uint64_t& createdGuid,bool& ownReceipt){
    ownReceipt=false;
    for(auto& m:modules_)if(m->handles(r.id))return m->request(r,createdGuid,ownReceipt);
    Unimplemented::get().report("physics request",r.id,r.name(),"no swim_dev module");
    return -1;
}
Entry* Extensions::create(uint16_t kind,uint64_t guid,std::shared_ptr<Controller> c){
    if(entries_.count(guid))return nullptr;
    Entry e;e.kind=kind;e.guid=guid;e.ctrl=std::move(c);
    return &entries_.emplace(guid,std::move(e)).first->second;
}
Entry* Extensions::find(uint16_t kind,uint64_t guid){
    const auto it=entries_.find(guid);if(it==entries_.end() || it->second.kind!=kind)return nullptr;return &it->second;
}
bool Extensions::erase(uint64_t guid){return entries_.erase(guid)!=0;}
void Extensions::wake(const Entry& e){
    // Only when the controller is attached ((+0x18 & +0x1c) != -1) and the object has dynamics (0133bd00(0)).
    if(!e.attached)return;
    if(auto* b=sim_.body(e.object))Simulation::wake(*b);
}
Entry* Extensions::driving(uint64_t body){for(auto& [g,e]:entries_)if(e.attached && e.object==body)return &e;return nullptr;}
const Entry* Extensions::driving(uint64_t body)const{for(const auto& [g,e]:entries_)if(e.attached && e.object==body)return &e;return nullptr;}
bool Extensions::attach(uint64_t controller,Body& body){
    const auto it=entries_.find(controller);if(it==entries_.end())return false;
    detachBody(body.guid);
    auto& e=it->second;e.attached=true;e.object=body.guid;e.stepped=false;
    e.ctrl->active=true;   // 012e8750 [D]: controller +0x08 Active = 1, +0x18 object GUID
    e.ctrl->attach(body);  // vtbl+0x14
    logInfo("Physics",std::string(e.ctrl->name())+" controller "+std::to_string(controller)+" attached to "+std::to_string(body.guid));
    return true;
}
void Extensions::detachBody(uint64_t body){for(auto& [g,e]:entries_)if(e.object==body)e.attached=false;}
void Extensions::bodyRemoved(uint64_t body){detachBody(body);water_.erase(body);for(auto& m:modules_)m->bodyRemoved(body);}
void Extensions::step(Body& b){
    Entry* e=driving(b.guid);if(!e)return;
    auto ctx=context(b);e->ctrl->step(ctx,b);e->stepped=true;
}
void Extensions::post(Body& b){
    Entry* e=driving(b.guid);if(!e || !e->stepped)return;
    e->stepped=false;auto ctx=context(b);e->ctrl->post(ctx,b);
}
bool Extensions::rest(const Body& b,bool& stable,bool& r){
    Entry* e=driving(b.guid);if(!e)return false;
    auto ctx=context(const_cast<Body&>(b));
    return e->ctrl->rest(ctx,b,stable,r);
}
bool Extensions::aboardShip(uint64_t body)const{
    if(!ocean::modern()||!host_.attachedParent)return false;const uint64_t par=host_.attachedParent(body);if(!par)return false;
    for(const auto& [g,e]:entries_)if(e.kind==0x204&&e.attached&&e.object==par)return true;
    return host_.isShipObject&&host_.isShipObject(par);
}
void Extensions::query(Body& b){
    if(aboardShip(b.guid)){   // [round 4] a character attached to a hull (helm / deck relation) is never in the water: no swim
        // controller, no breathing animation while the deck rides a swell (owner round 4)
        b.waterState=0;b.waterDistance=kFltMax;b.originWaterDistance=kFltMax;b.waterResource=-1;return;}
    if(!host_.riverUv && !flowReported_){
        flowReported_=true;
        Unimplemented::get().report("physics water",0,"river flow","no river texture coordinates in the x64 collision data: flow direction (+0x7c) stays zero");
    }
    auto& w=water_[b.guid];
    if((b.type==type_bits::largeBoat || b.type==type_bits::mediumBoat) && boatWaterQuery && boatWaterQuery(b,w))return;   // 012e6140 (a hull: the flat query, the SAILING FRAME never sees the wave)
    swimdev::waterQuery(scene_,sim_.settings(),b,w,host_.riverUv,&waterStats_);
    oceanAdjust(b);
}
// Modern ocean (ocean_state.hpp; nothing on a normal server): for a SWIMMER (character / mount, not a hull) the flat sea surface
// the query found becomes the wave surface of the shared formula at the body column, and the water state is re-derived with the
// same threshold rules as the query (012e67c0), so swimmers float on the real waves. A hull - catalogued or boat-controlled
// ("Character assumed": the warships, rafts) - keeps the flat query: its physics is the sailing frame (round 7).
void Extensions::oceanAdjust(Body& b){
    if(!ocean::modern())return;
    {const Entry* e=driving(b.guid);if(e&&e->kind==0x204)return;}
    if(host_.isShipObject&&host_.isShipObject(b.guid))return;
    if(b.waterDistance==kFltMax||b.waterDistance==-kFltMax)return;   // no surface found / sunk: nothing to shift
    const V3 p=fvec(b.cur);const float depth=b.waterDistance-b.water.floating;const float flat=p[1]-depth;
    if(!ocean::isSeaSurface(flat))return;
    float h=0;if(!ocean::heightNow(p[0],p[2],h))return;
    const float nd=depth-h;
    b.waterDistance=b.water.floating+nd;b.originWaterDistance=b.boundCenter[1]+b.waterDistance;
    if(nd>-b.water.touching){b.waterState=0;b.waterResource=-1;}
    else if(nd>-b.water.surface)b.waterState=1;
    else if(nd>-b.water.submerged)b.waterState=2;
    else b.waterState=3;
}
void Extensions::frameReset(){for(auto& [g,e]:entries_)if(e.attached)e.ctrl->frameReset();}   // 0133bb20 [D]
void Extensions::frame(double totalTime){
    for(auto& [g,e]:entries_){
        if(!e.attached)continue;
        auto* b=sim_.body(e.object);if(!b)continue;
        if(const auto q=e.ctrl->frame(*b,totalTime)){b->rotation=*q;if(host_.setPose)host_.setPose(e.object,b->cur,*q);}
    }
    for(auto& m:modules_)m->frame(totalTime);
}
}
