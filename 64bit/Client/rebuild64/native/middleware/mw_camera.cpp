#include "ocean_state.hpp"
#include "mw_camera.hpp"
#include "mw_core.hpp"
#include "mw_profile.hpp"
#include "proxy_structs.gen.hpp"
#include <algorithm>
namespace df64::mw {
namespace {
std::array<float,4> quatXYZW(const Quat& q){return {q.x,q.y,q.z,q.w};}
std::array<float,3> v3(const Vec3& v){return {v.x,v.y,v.z};}
// Rotate v by unit quaternion q (x,y,z,w).
std::array<float,3> rotate(const std::array<float,4>& q,const std::array<float,3>& v){
    const float x=q[0],y=q[1],z=q[2],w=q[3];
    const float tx=2*(y*v[2]-z*v[1]),ty=2*(z*v[0]-x*v[2]),tz=2*(x*v[1]-y*v[0]);
    return {v[0]+w*tx+(y*tz-z*ty),v[1]+w*ty+(z*tx-x*tz),v[2]+w*tz+(x*ty-y*tx)};
}
std::array<float,4> multiplyQuaternion(const std::array<float,4>& a,const std::array<float,4>& b){
    return {a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],
        a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]};
}
std::array<float,4> eulerQuaternion(const Vec3& v){
    const float sx=std::sin(v.x*.5f),cx=std::cos(v.x*.5f),sy=std::sin(v.y*.5f),cy=std::cos(v.y*.5f),sz=std::sin(v.z*.5f),cz=std::cos(v.z*.5f);
    return {cy*sx*cz+sy*cx*sz,sy*cx*cz-cy*sx*sz,cy*cx*sz-sy*sx*cz,cy*cx*cz+sy*sx*sz};
}
// Quaternion that turns +Z towards dir (yaw about +Y, then pitch), no roll.
std::array<float,4> lookRotation(const std::array<float,3>& d){
    const float len=std::sqrt(d[0]*d[0]+d[1]*d[1]+d[2]*d[2]);if(!(len>1e-6f))return {0,0,0,1};
    const float yaw=std::atan2(d[0],d[2]),pitch=-std::asin(std::clamp(d[1]/len,-1.0f,1.0f));
    const float cy=std::cos(yaw*.5f),sy=std::sin(yaw*.5f),cp=std::cos(pitch*.5f),sp=std::sin(pitch*.5f);
    // q = yaw(Y) * pitch(X) in D3DX RotationYawPitchRoll order (roll 0)
    return {cy*sp,sy*cp,-sy*sp,cy*cp};
}
}
CameraManager::Camera* CameraManager::find(const std::optional<uint64_t>& guid){
    if(!guid)return nullptr;const auto it=cameras_.find(*guid);return it==cameras_.end()?nullptr:&it->second;
}
CameraManager::ControllerState* CameraManager::controller(uint64_t guid,const std::optional<uint64_t>& camera,Controller kind,bool create){
    auto it=controllers_.find(guid);
    if(create){
        if(!guid || !find(camera))return nullptr;
        // [2026-11-01 camera rebind] a create of a GUID that is still registered (a safety() re-creation, or a removal the
        // game skipped) replaces it: before, it was refused (-5) and the camera kept the old controller / target.
        if(it!=controllers_.end()){life("replaced by create",it->second);controllers_.erase(it);}
        ControllerState state;state.guid=guid;state.camera=*camera;state.kind=kind;
        state.distance=kind==Controller::Sphere?3.5f:0.0f;state.attachSerialAtCreate=attachSerial_;
        it=controllers_.emplace(guid,state).first;
    }
    if(it==controllers_.end() || it->second.kind!=kind)return nullptr;
    return &it->second;
}
void CameraManager::activate(ControllerState& state,bool enabled){
    state.active=enabled;if(enabled){state.order=++controllerOrder_;}
}
const CameraManager::Camera* CameraManager::active()const{const auto it=cameras_.find(active_);return it==cameras_.end()?nullptr:&it->second;}
uint64_t CameraManager::activeTarget()const{
    const ControllerState* state=nullptr;
    for(const auto& entry:controllers_){const auto& candidate=entry.second;if(candidate.camera==active_&&candidate.active&&(!state||candidate.order>state->order))state=&candidate;}
    return state&&(state->kind==Controller::Sphere||state->kind==Controller::Mount||state->kind==Controller::FirstPersonConfig)?state->target:0;
}
bool CameraManager::activeFirstPerson()const{
    const ControllerState* state=nullptr;
    for(const auto& entry:controllers_){const auto& candidate=entry.second;if(candidate.camera==active_&&candidate.active&&(!state||candidate.order>state->order))state=&candidate;}
    return state&&state->kind==Controller::FirstPersonConfig;
}
bool CameraManager::activeMount()const{
    const ControllerState* state=nullptr;
    for(const auto& entry:controllers_){const auto& candidate=entry.second;if(candidate.camera==active_&&candidate.active&&(!state||candidate.order>state->order))state=&candidate;}
    return state&&state->kind==Controller::Mount;
}
int32_t CameraManager::handle(const Record& r){
    if(logged_<200){++logged_;std::string fields;   // test-phase trace of the camera requests (first 200)
        for(uint16_t i=0;i<r.desc->fieldCount;++i){const auto& v=r.fields[i];fields+=std::string(" ")+r.desc->fields[i].name+"=";
            if(auto* n=std::get_if<int64_t>(&v))fields+=std::to_string(*n);else if(auto* d=std::get_if<double>(&v))fields+=std::to_string(*d);
            else if(auto* rec=std::get_if<RecordPtr>(&v)){fields+=*rec?(*rec)->name():"null";if(*rec)for(uint16_t k=0;k<(*rec)->desc->fieldCount;++k)if(auto* dd=std::get_if<double>(&(*rec)->fields[k]))fields+=(k?",":"(")+std::to_string(*dd);if(*rec && (*rec)->desc->fieldCount)fields+=")";}
            else if(std::holds_alternative<std::monostate>(v))fields+="-";else fields+="...";}
        logInfo("Camera",std::string(r.name())+" "+std::to_string(r.id)+fields);}
    switch(r.id){
    case px::P113_bjn::kId:{const auto q=px::P113_bjn::from(r);
        if(!q.anu)return -1;
        auto& c=cameras_[*q.anu];c.guid=*q.anu;c.active=q.Active;
        c.view.farPlane=q.cvU;c.view.fov=q.cvX;c.view.interest=q.cvY;c.view.load=q.cvZ;c.view.nearPlane=q.cvT;c.view.recalibration=q.cwa;
        if(q.Active || !active_)active_=c.guid;
        if(q.cvS||q.cvW||q.cvV)Unimplemented::get().report("camera field",r.id,"bjn cvS/cvW/cvV","integer fields of the camera create are stored nowhere (meaning unrecovered)");
        if(onCreate)onCreate(c.view);
        return 0;}
    case px::P604_cxg::kId:{const auto q=px::P604_cxg::from(r);auto* c=find(q.anu);if(!c)return -1;
        if(q.efU&0x10)c->view.fov=q.cvX;
        if(q.efU&~0x10)Unimplemented::get().report("camera field",r.id,"cxg efU","modify mask bits other than 0x10 (FOV) unrecovered: "+std::to_string(q.efU&~0x10));
        c->active=q.Active;if(q.Active)active_=c->guid;
        return 0;}
    case px::P112_fhv::kId:{const auto q=px::P112_fhv::from(r);auto* c=find(q.anu);if(!c)return -1;
        // 013121e0 [D]: 1 = position (16.16, object vtbl+0x18 + 01269c70), 4 = position (01269c70 only),
        // 2 = rotation (01269e50), 8 = rotation (01269c70), 0x10 = look-at target aDR (01269ee0); other bits untested.
        if((q.bnA&5) && q.Position){c->view.eye=v3(*q.Position);}
        if((q.bnA&0xa) && q.Rotation){c->view.rotation=quatXYZW(*q.Rotation);}
        if((q.bnA&0x10) && q.aDR)c->lookAt=v3(*q.aDR);
        return 0;}
    case px::P110_hnx::kId:{const auto q=px::P110_hnx::from(r);
        auto* c=controller(q.wp,q.anu,Controller::Sphere,(q.isX&1)!=0);if(!c)return -5;
        if(q.isX&1){if(q.bT)c->target=*q.bT;activate(*c,q.Active);c->offset={0,1.5f,0};life("create third-person",*c);}
        if(q.isX&2){activate(*c,q.Active);if(q.isY)c->sphere.current=q.Active?c->sphere.maximum:0;}
        if(q.isX&4)c->invertPitch=q.isZ;
        if((q.isX&8) && q.wq)c->offset=v3(*q.wq);
        if(q.isX&0x10)c->collisionTuning=q.vo; // Stored at +16c; not read by recovered run/sweep.
        if(q.isX&0x20)c->sphere.retractSpeed=q.ita;
        if(q.isX&0x40)c->sphere.extendSpeed=q.itb;
        if(q.isX&0x80)c->ignoreObjects=q.fb.value_or(std::vector<uint64_t>{});
        if((q.isX&0x100)&&q.fb)for(const auto guid:*q.fb)c->ignoreObjects.erase(std::remove(c->ignoreObjects.begin(),c->ignoreObjects.end(),guid),c->ignoreObjects.end());
        if(q.isX&0x200)c->disableCollision=q.ww;
        if(q.isX&0x400)c->sphere.minimum=q.itc;
        if(q.isX&0x800)c->sphere.maximum=q.itd;
        if(q.isX&0x1000)c->ignoreTypes=static_cast<uint32_t>(q.fe);
        if(q.isX&0x2000){c->sphere.addZoom(q.wx);if(ocean::helmActive())logInfo("Helm","wheel wx="+std::to_string(q.wx)+" -> zoom "+std::to_string(c->sphere.requestedZoom));}
        return 0;}
    case px::P632_ekt::kId:{const auto q=px::P632_ekt::from(r);
        auto* c=controller(q.wp,q.anu,Controller::Mount,(q.fqw&1)!=0);if(!c)return -5;
        if((q.fqw&1)&&q.bT)c->target=*q.bT;if(q.fqw&3)activate(*c,q.Active);if((q.fqw&4)&&q.wq)c->offset=v3(*q.wq);if(q.fqw&1)life("create mount",*c);
        // [modern ocean round 3] helm camera: the Java boat camera sends min (wr, 0x8) / max (ws, 0x10) distances and the
        // mouse-wheel zoom (wx, 0x400); recovered here and used by the Mount branch of evaluate() ONLY on a modern-ocean server
        // (ocean_state.hpp): a normal server keeps the previous mount camera (distance 0 at the pivot). The captain may zoom
        // out to kHelmZoomFactor x the game's own maximum to see the whole ship.
        if(q.fqw&0x8)c->helmMin=q.wr;if(q.fqw&0x10)c->helmMax=q.ws;if(q.fqw&0x400)c->sphere.addZoom(q.wx);
        if(ocean::modern())logInfo("Camera","helm ekt mask 0x"+[](int v){char h[16];snprintf(h,sizeof h,"%x",v);return std::string(h);}(q.fqw)+" wr="+std::to_string(q.wr)+" ws="+std::to_string(q.ws)+" wx="+std::to_string(q.wx)+" active="+std::to_string(q.Active)+" zoom="+std::to_string(c->sphere.requestedZoom));
        if(q.fqw&~(7|0x8|0x10|0x400|0x20|0x40|0x80|0x100|0x200))Unimplemented::get().report("camera field",r.id,"ekt","mount-controller tuning fields unrecovered");
        return 0;}
    case px::P1237_ms::kId:{const auto q=px::P1237_ms::from(r);
        auto* c=controller(q.wp,q.anu,Controller::Mount,(q.wo&1)!=0);if(!c)return -5;
        if((q.wo&1)&&q.bT)c->target=*q.bT;if(q.wo&3)activate(*c,q.Active);if((q.wo&4)&&q.wq)c->offset=v3(*q.wq);
        if(q.wo&~7)Unimplemented::get().report("camera field",r.id,"ms","controller tuning fields unrecovered");
        return 0;}
    case px::P642_dcf::kId:{const auto q=px::P642_dcf::from(r);
        auto* c=controller(q.wp,q.anu,Controller::FirstPersonConfig,(q.enC&1)!=0);if(!c)return -5;
        if(q.enC&1)c->offset={0,2,0};if((q.enC&1)&&q.bT)c->target=*q.bT;if(q.enC&5)activate(*c,q.Active);if((q.enC&0x80)&&q.wq)c->offset=v3(*q.wq);
        if(q.enC&1)life("create first-person",*c);
        if((q.enC&0x40)&&motion){const auto value=motion(c->target);if(value&&value->supportNormal&&c->landing.trigger(c->previousVelocity,*value->supportNormal)&&PhaseProfile::enabled())
            logInfo("CameraLanding","body="+std::to_string(c->target)+" previousVelocity="+std::to_string(c->previousVelocity[0])+","+std::to_string(c->previousVelocity[1])+","+std::to_string(c->previousVelocity[2])
                +" distance="+std::to_string(c->landing.distance)+" duration="+std::to_string(c->landing.duration));}
        if(q.enC&8)c->firstPerson.crouchHeld=q.enD;
        if(q.enC&0x10)c->firstPerson.leftHeld=q.enE;
        if(q.enC&0x20)c->firstPerson.rightHeld=q.enF;
        if((q.enC&0x100)&&q.enG)c->firstPerson.crouchOffset=v3(*q.enG);
        if(q.enC&0x200)c->firstPerson.crouchSpeed=q.enH;
        if(q.enC&0x400)c->firstPerson.leanDistance=q.enI;
        if(q.enC&0x800)c->firstPerson.leanSpeed=q.enJ;
        if(q.enC&0x1000)c->firstPerson.leanHeight=q.enK;
        if(q.enC&0x2000)c->landing.minVelocity=q.enL;
        if(q.enC&0x4000)c->landing.maxVelocity=q.enM;
        if(q.enC&0x8000)c->landing.minDistance=q.enN;
        if(q.enC&0x10000)c->landing.maxDistance=q.enO;
        if(q.enC&0x20000)c->landing.minTime=q.enP;
        if(q.enC&0x40000)c->landing.maxTime=q.enQ;
        if(q.enC&0x80000)c->landing.holdMultiplier=q.enR;
        if(q.enC&0x100000)c->landing.returnMultiplier=q.enS;
        if(q.enC&(0x200000|0x400000))Unimplemented::get().report("camera field",r.id,"dcf authored bob","authored camera tracks and track amplitude remain incomplete");
        return 0;}
    case px::P643_jwh::kId:{const auto q=px::P643_jwh::from(r);
        const auto it=controllers_.find(q.wp);if(it==controllers_.end())return -5;
        // 01313ec0: removal takes precedence; jTe is an additive position displacement, not look-at.
        if(q.jTd&2){life("removed",it->second);rememberFollow(it->second);controllers_.erase(it);return 0;}
        if((q.jTd&1)&&q.jTe)it->second.displacement=v3(*q.jTe);
        return 0;}
    case px::P789_ion::kId:{const auto q=px::P789_ion::from(r);
        auto* state=controller(q.wp.value_or(0),q.anu,Controller::Free,(q.jaJ&1)!=0);if(!state)return -5;
        auto* c=find(state->camera);if(!c)return -5;
        if((q.jaJ&3)&&q.Position)c->view.eye=v3(*q.Position);
        if((q.jaJ&3)&&q.Rotation)c->view.rotation=quatXYZW(*q.Rotation);
        activate(*state,true);
        if(q.jaJ&~3)Unimplemented::get().report("camera field",r.id,"ion","free-camera motion fields (acceleration, speeds) unrecovered");
        return 0;}
    case px::P594_gup::kId:{const auto q=px::P594_gup::from(r);
        auto* state=controller(q.wp.value_or(0),q.anu,Controller::Path,(q.hIU&1)!=0);if(!state)return -5;
        auto* c=find(state->camera);if(!c)return -5;
        // Animated camera: first key only; full path playback remains explicit.
        if(q.hIW && !q.hIW->empty())c->view.eye=v3(q.hIW->front());
        if(q.hIX && !q.hIX->empty())c->view.rotation=quatXYZW(q.hIX->front());
        activate(*state,true);
        Unimplemented::get().report("camera request",r.id,"gup","animated camera path playback not reconstructed (first key used)");
        return 0;}
    case px::P111_kfx::kId:Unimplemented::get().report("camera request",r.id,"kfx","screen-position camera request (erQ/erR) not recovered");return -1;
    default:Unimplemented::get().report("camera request",r.id,r.name(),"no handler");return -1;
    }
}
// 01307ce0 / 013d98d0. Request0x400 changes translation; ded/dec are never read.
int32_t CameraManager::objectCameraRelation(const Record& r,const ObjectExists& exists,const AllocateGuid& allocate,uint64_t& assigned){
    const auto q=px::P140_bxk::from(r);const auto mask=static_cast<uint32_t>(q.deb);assigned=q.RelationGUID;
    auto it=objectCameraLinks_.find(assigned);ObjectCameraLink candidate;
    if(mask&1){
        if(!q.amv||!q.amw||!exists||!exists(*q.amv)||!find(*q.amw))return -5;
        if(q.V){if(!allocate)return -1;assigned=allocate(assigned);}
        if(!assigned||objectCameraLinks_.count(assigned)||attachments_.count(assigned))return -1;
        candidate.object=*q.amv;candidate.camera=*q.amw;
    }else{
        if(it==objectCameraLinks_.end())return attachments_.count(assigned)?-1:-5;
        if(mask&0x20){objectCameraLinks_.erase(it);return 0;}
        candidate=it->second;
    }
    const auto valid=[](const Vec3& v,bool bounded){for(float x:{v.x,v.y,v.z})if(!std::isfinite(x)||(bounded&&(x<=-32768||x>=32768)))return false;return true;};
    if(mask&(1|0x200)){
        candidate.flags=0;if(mask&8)candidate.flags|=1;if(mask&0x10)candidate.flags|=2;
        if(mask&0x40)candidate.flags|=4;if(mask&0x80)candidate.flags|=8;if(mask&0x100)candidate.flags|=16;
    }
    if((mask&0x400)||((mask&(1|0x200))&&(mask&(0x40|0x100)))){
        if(!q.DeltaPos||!valid(*q.DeltaPos,true))return -1;candidate.offset=v3(*q.DeltaPos);
    }
    if((mask&0x800)||((mask&(1|0x200))&&(mask&0x80))){
        if(!q.dee||!valid(*q.dee,false))return -1;candidate.rotation=eulerQuaternion(*q.dee);
    }
    objectCameraLinks_[assigned]=candidate;return 0;
}
int32_t CameraManager::relation(const Record& r,const ObjectExists& exists,const AllocateGuid& allocate,uint64_t& assigned){
    if(r.id==px::P140_bxk::kId)return objectCameraRelation(r,exists,allocate,assigned);
    uint64_t guid=0,from=0,to=0;uint32_t mask=0;bool assign=false,enabled=true;
    std::optional<Vec3> position;std::optional<Quat> rotation;
    if(r.id==px::P317_lln::kId){const auto q=px::P317_lln::from(r);guid=q.RelationGUID;from=q.amv.value_or(0);to=q.amw.value_or(0);
        mask=static_cast<uint32_t>(q.lnr);assign=q.V;enabled=q.Active;position=q.DeltaPos;rotation=q.DeltaRot;}
    else if(r.id==px::P565_kun::kId){const auto q=px::P565_kun::from(r);guid=q.RelationGUID;from=q.amv.value_or(0);to=q.amw.value_or(0);
        mask=static_cast<uint32_t>(q.kLc);assign=q.V;position=q.DeltaPos;rotation=q.DeltaRot;}
    else return -1;
    assigned=guid;auto it=attachments_.find(guid);
    if(mask&1){
        if(!find(from)||!exists||!exists(to))return -5;
        if(assign){if(!allocate)return -1;guid=allocate(guid);assigned=guid;it=attachments_.find(guid);}
        if(!guid||it!=attachments_.end())return -1;
        if(!position||!rotation)return -1;
        Attachment state;state.camera=from;state.object=to;state.kind=r.id;state.active=enabled;
        state.offset=v3(*position);state.rotation=quatXYZW(*rotation);attachments_.emplace(guid,state);return 0;
    }
    if(it==attachments_.end())return -5;
    if(it->second.kind!=r.id)return -1;
    if(mask&2){attachments_.erase(it);return 0;}
    auto candidate=it->second;
    if(mask&4){if(!position)return -1;candidate.offset=v3(*position);}
    if(mask&8){if(!rotation)return -1;candidate.rotation=quatXYZW(*rotation);}
    if(r.id==px::P317_lln::kId && (mask&16))candidate.active=enabled;
    it->second=candidate;return 0;
}
std::vector<CameraManager::AttachedPose> CameraManager::attachmentPoses()const{
    std::vector<AttachedPose> out;
    for(const auto& entry:attachments_){const auto& a=entry.second;if(!a.active)continue;
        const auto found=cameras_.find(a.camera);if(found==cameras_.end())continue;
        // 012c8620/013cc440: first-person attachments are evaluated for the rendered camera.
        if(a.kind==px::P317_lln::kId && a.camera!=active_)continue;
        const auto& c=found->second.view;const auto delta=rotate(c.rotation,a.offset);AttachedPose p;p.object=a.object;
        for(size_t i=0;i<3;++i)p.position[i]=c.eye[i]+delta[i];
        const auto& q=c.rotation;const auto& b=a.rotation;
        // D3DXQuaternionMultiply(delta,camera): camera * delta, xyzw storage.
        p.rotation={q[3]*b[0]+q[0]*b[3]+q[1]*b[2]-q[2]*b[1],q[3]*b[1]-q[0]*b[2]+q[1]*b[3]+q[2]*b[0],
                    q[3]*b[2]+q[0]*b[1]-q[1]*b[0]+q[2]*b[3],q[3]*b[3]-q[0]*b[0]-q[1]*b[1]-q[2]*b[2]};
        if(a.kind==px::P565_kun::kId)p.rotation=a.rotation; // 012ef5e0: render-box orientation is authored, not camera-relative.
        out.push_back(p);
    }
    return out;
}
void CameraManager::forgetObject(uint64_t guid){
    for(auto it=objectCameraLinks_.begin();it!=objectCameraLinks_.end();)if(it->second.object==guid||it->second.camera==guid)it=objectCameraLinks_.erase(it);else ++it;
    for(auto it=attachments_.begin();it!=attachments_.end();)if(it->second.object==guid||it->second.camera==guid)it=attachments_.erase(it);else ++it;
    for(auto it=controllers_.begin();it!=controllers_.end();)if(it->second.target==guid||it->second.camera==guid){
        life("forgotten with object "+std::to_string(guid),it->second);if(it->second.target==guid)rememberFollow(it->second);it=controllers_.erase(it);}else ++it;
}
namespace {const char* kindName(CameraManager::Controller k){
    switch(k){case CameraManager::Controller::Sphere:return "third-person";case CameraManager::Controller::FirstPersonConfig:return "first-person";
    case CameraManager::Controller::Mount:return "mount";case CameraManager::Controller::Free:return "free";case CameraManager::Controller::Path:return "path";default:return "other";}}}
void CameraManager::life(const std::string& what,const ControllerState& c){
    if(lifeLogged_>=400)return;++lifeLogged_;
    logInfo("Camera","controller "+std::to_string(c.guid)+" ("+kindName(c.kind)+(c.synthetic?", re-created":"")+") "+what+": camera "+std::to_string(c.camera)
        +" target "+std::to_string(c.target)+" active "+(c.active?"1":"0")+(lifeLogged_==400?" (camera lifecycle trace ends here)":""));
}
void CameraManager::rememberFollow(const ControllerState& c){
    if(c.kind!=Controller::Sphere&&c.kind!=Controller::FirstPersonConfig)return;
    lastFollow_=c;gapSince_=-1;
}
void CameraManager::safety(uint64_t body,uint64_t serial,const ObjectPose& pose,double now){
    attachSerial_=serial;
    if(cameras_.find(active_)==cameras_.end()){gapSince_=staleSince_=-1;return;}
    std::array<float,3> p{};std::array<float,4> q{0,0,0,1};
    const bool bodyOk=body&&pose&&pose(body,p,q);
    ControllerState* state=nullptr;
    for(auto& entry:controllers_){auto& candidate=entry.second;
        if(candidate.camera==active_&&candidate.active&&(!state||candidate.order>state->order))state=&candidate;}
    if(state){
        gapSince_=-1;
        const bool follow=state->kind==Controller::Sphere||state->kind==Controller::FirstPersonConfig;
        const bool stale=follow&&bodyOk&&state->target!=body&&serial>state->attachSerialAtCreate&&!(state->target&&pose(state->target,p,q));
        if(!stale){staleSince_=-1;return;}
        if(staleSince_<0){staleSince_=now;return;}
        if(now-staleSince_<kStaleRebind)return;
        staleSince_=-1;life("target "+std::to_string(state->target)+" stale, now follows the controlled body "+std::to_string(body),*state);
        state->target=body;state->attachSerialAtCreate=serial;return;
    }
    staleSince_=-1;
    bool linked=false;for(const auto& entry:objectCameraLinks_)if(entry.second.camera==active_)linked=true;
    if(linked||!lastFollow_||lastFollow_->camera!=active_||!bodyOk||controllers_.count(lastFollow_->guid)){gapSince_=-1;return;}
    if(gapSince_<0){gapSince_=now;return;}
    if(now-gapSince_<kGapRebind)return;
    gapSince_=-1;
    ControllerState c=*lastFollow_;c.target=body;c.active=true;c.order=++controllerOrder_;c.synthetic=true;c.attachSerialAtCreate=serial;
    lastFollow_.reset();
    life("re-created on the controlled body (no camera controller for "+std::to_string(kGapRebind)+" s)",c);
    controllers_[c.guid]=c;
}
bool CameraManager::evaluate(const ObjectPose& pose,SceneCamera& out,double frameTime){
    auto it=cameras_.find(active_);
    if(it==cameras_.end())return false;
    auto& c=it->second;
    for(const auto& entry:objectCameraLinks_){const auto& link=entry.second;if(link.camera!=c.guid)continue;
        std::array<float,3> p{};std::array<float,4> q{0,0,0,1};if(!pose||!pose(link.object,p,q))continue;
        const bool rotationWritten=link.flags==0||(link.flags&(2|8));
        auto rotation=(link.flags&8)?multiplyQuaternion(link.rotation,q):q;
        if(rotationWritten)c.view.rotation=rotation;
        if(link.flags==0||(link.flags&(1|4|16))){
            auto offset=std::array<float,3>{};if(link.flags&4)offset=link.offset;
            if(link.flags&16)offset=rotate(rotationWritten?rotation:q,link.offset);
            bool valid=true;std::array<float,3> result{};
            // Original adds separately truncated16.16 offset to the fixed source position.
            for(size_t k=0;k<3;++k){const double value=std::trunc(double(p[k])*65536)+std::trunc(double(offset[k])*65536);if(value<-2147483648.0||value>2147483647.0){valid=false;break;}result[k]=static_cast<float>(value/65536);}
            if(valid)c.view.eye=result;
        }
    }
    ControllerState* state=nullptr;
    for(auto& entry:controllers_){auto& candidate=entry.second;
        if(candidate.camera==c.guid && candidate.active && (!state || candidate.order>state->order))state=&candidate;}
    if(state && (state->kind==Controller::Sphere||state->kind==Controller::Mount||state->kind==Controller::FirstPersonConfig) && state->target){
        std::array<float,3> p{};std::array<float,4> q{0,0,0,1};
        if(pose && pose(state->target,p,q)){
            // 012d16f0/012d2c90: offsets are added in world space. In particular the Java
            // shoulder camera already rotates its lateral offset by the camera yaw.
            const auto o=state->kind==Controller::Mount?rotate(q,state->offset):state->offset;
            const std::array<float,3> pivot{p[0]+o[0],p[1]+o[1],p[2]+o[2]};
            if(state->kind==Controller::Mount && c.view.rotation==std::array<float,4>{0,0,0,1})c.view.rotation=q;
            auto f=rotate(c.view.rotation,{0,0,1});
            if(state->kind==Controller::Sphere){
                // Original uses camera yaw/pitch without roll for the backwards arm.
                if(state->invertPitch)f[1]=-f[1];
                const auto nearForward=rotate(c.view.rotation,{0,0,.5f*c.view.nearPlane});
                std::array<float,3> delta{};
                // [modern ocean round 3d] helm camera: while the player steers (ocean::helmActive) the arm is kHelmZoomMinMax long
                // and never pulled in by collision (the hull and the masts); the wheel zoom (0..1) spans the whole arm. Normal
                // servers and everything off the helm: unchanged.
                const bool helm=state->kind==Controller::Sphere&&ocean::helmActive();
                if(helm!=state->helmMode){state->helmMode=helm;if(helm){state->helmSavedZoom=state->sphere.requestedZoom;state->sphere.requestedZoom=std::clamp(state->sphere.maximum/kHelmZoomMinMax,0.f,1.f);state->sphere.zoom=state->sphere.requestedZoom;
                        state->helmSavedRetract=state->sphere.retractSpeed;state->helmSavedExtend=state->sphere.extendSpeed;
                        // [round 6] the arm follows its target at the ORIGINAL 11 / 15 m/s: on a 220 m arm one wheel notch (0.12 = 26 m) kept
                        // the camera creeping for 2.4 s (the owner: "keeps slowly zooming"). At the helm the arm speed scales with the arm,
                        // so a notch is a short eased move that stops at its target.
                        state->sphere.retractSpeed=std::max(state->helmSavedRetract,kHelmZoomMinMax*1.5f);state->sphere.extendSpeed=std::max(state->helmSavedExtend,kHelmZoomMinMax*1.2f);}
                    else{state->sphere.requestedZoom=state->helmSavedZoom;state->sphere.zoom=state->helmSavedZoom;state->sphere.retractSpeed=state->helmSavedRetract;state->sphere.extendSpeed=state->helmSavedExtend;}
                    logInfo("Helm",std::string("helm camera ")+(helm?"ON (arm ":"off (arm ")+std::to_string(helm?kHelmZoomMinMax:state->sphere.maximum)+" m)");}
                const float armMax=helm?kHelmZoomMinMax:state->sphere.maximum;
                for(size_t k=0;k<3;++k)delta[k]=static_cast<float>((std::trunc(double(-f[k]*armMax)*65536)+std::trunc(double(nearForward[k])*65536))/65536);
                const float length=std::sqrt(delta[0]*delta[0]+delta[1]*delta[1]+delta[2]*delta[2]);
                const float fraction=(!helm&&!state->disableCollision&&sweep)?sweep(pivot,delta,.3f,state->ignoreTypes,state->ignoreObjects):1;
                if(helm){state->helmTrace+=frameTime;if(state->helmTrace>=2.0){state->helmTrace=0;logInfo("Helm","helm cam zoom req="+std::to_string(state->sphere.requestedZoom)+" cur="+std::to_string(state->sphere.current)+" m of "+std::to_string(armMax));}}
                const float distance=state->sphere.update(frameTime,length,fraction,state->active);
                for(size_t k=0;k<3;++k)c.view.eye[k]=static_cast<float>((std::trunc(double(p[k])*65536)+std::trunc(double(o[k])*65536)+std::trunc(double(length>0?delta[k]*(distance/length):0)*65536)+std::trunc(double(state->displacement[k])*65536))/65536);
            }else if(state->kind==Controller::FirstPersonConfig){
                // 012d36c0 snapshots velocity once per new fixed physics step,
                // retaining the preceding sample for the next landing event.
                if(motion){const auto value=motion(state->target);if(value&&value->physicsStep>state->velocityStep){
                    state->velocityStep=value->physicsStep;state->previousVelocity=state->cachedVelocity;state->cachedVelocity=value->velocity;
                }}
                state->firstPerson.step(frameTime);state->landing.step(frameTime);
                const auto forward=rotate(q,{0,0,1});const float yaw=std::atan2(forward[0],forward[2]);
                c.view.eye=state->firstPerson.eye(p,state->offset,state->displacement,yaw,state->landing.offset);
            }else{
                float dist=state->distance;
                if(state->kind==Controller::Mount&&state->helmMax>0&&ocean::modern()){   // [modern ocean round 3] helm zoom arm
                    auto& s=state->sphere;s.minimum=std::max(0.f,state->helmMin*0.5f);s.maximum=std::max(state->helmMax*kHelmZoomFactor,kHelmZoomMinMax);
                    if(!state->helmZoomInit){state->helmZoomInit=true;s.requestedZoom=std::clamp(state->helmMax/s.maximum,0.f,1.f);s.zoom=s.requestedZoom;s.current=state->helmMax;}
                    dist=s.update(frameTime,s.maximum,1.f,state->active);
                    if(state->helmTrace<=0||frameTime+state->helmTrace>=1.0){state->helmTrace=frameTime;logInfo("Camera","helm eval dist="+std::to_string(dist)+" max="+std::to_string(s.maximum)+" zoom="+std::to_string(s.zoom)+" req="+std::to_string(s.requestedZoom)+" active="+std::to_string(state->active));}else state->helmTrace+=frameTime;}
                else if(state->kind==Controller::Mount&&ocean::modern()&&state->helmMax<=0){if(state->helmTrace<=0){state->helmTrace=1;logInfo("Camera","helm eval: no ws (helmMax 0) - the Java sent no max distance for this mount controller");}}
                c.view.eye={pivot[0]-f[0]*dist+state->displacement[0],
                             pivot[1]-f[1]*dist+state->displacement[1],
                             pivot[2]-f[2]*dist+state->displacement[2]};}
        }
    }
    if(c.lookAt){const std::array<float,3> d{(*c.lookAt)[0]-c.view.eye[0],(*c.lookAt)[1]-c.view.eye[1],(*c.lookAt)[2]-c.view.eye[2]};c.view.rotation=lookRotation(d);}
    out=c.view;out.valid=true;out.firstPersonRoots.clear();
    for(const auto& entry:attachments_){const auto& a=entry.second;
        if(a.active&&a.kind==px::P317_lln::kId&&a.camera==active_)out.firstPersonRoots.push_back(a.object);
    }
    return true;
}
}
