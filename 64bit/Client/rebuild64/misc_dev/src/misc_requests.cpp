// Remaining "other" engine requests (specs/requests/04_other.md) that are neither sensors/physics (swim_dev / main
// physics) nor combat or hit queries (mw_combat.cpp): camera info 0x6f, the interpolating timer 0xa8 and its silent
// routed delete 0x52e, the system family 3840, the terrain-editor family 4096 and the silent containment 0x52d.
// Evidence per handler: MISC_IMPL.md (coverage table) and misc_dev/evidence/*.txt.
#include "misc_integration.hpp"
#include "cloud_params.hpp"
#include "d3dx_runtime.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <cmath>
#include <vector>
namespace df64::misc {
namespace px=mw::px;
namespace {
constexpr uint16_t cameraInfo=0x6f,interpolatingTimer=0xa8,routedTimerDelete=0x52e,distributionReport=0x52d;
constexpr uint16_t systemIds[]={0x2f5,0x521,0x384,0x388,0x513,0x493,0x519,0x52b};
constexpr uint16_t terrainEditorIds[]={0x2cc,0x2cd,0x2ce,0x2cf,0x2d0,0x2d1,0x34c,0x34d,0x34e,0x3bf,0x3c1,0x6e9,0x6ea,0x6eb,0x6ec,0x6f0};
template<size_t N> bool in(const uint16_t (&ids)[N],uint16_t id){for(auto x:ids)if(x==id)return true;return false;}
void report(uint16_t id,const char* name,const std::string& why){mw::Unimplemented::get().report("other request",id,name,why);}
// Shared receipt rule of 0131ebe0 / 01324f80 [D]: Receipt -> always, ConditionalReceipt -> only a non-zero result.
bool receiptWanted(bool awP,bool jse,int32_t result){return awP || (jse && result!=0);}
std::vector<float> floats(const Mat& m){return std::vector<float>(m.begin(),m.end());}
// Same camera formulas as the renderer (mw_world.cpp viewMatrix / perspective), so the reply matches the image.
Mat viewMatrix(const std::array<float,3>& eye,const std::array<float,4>& q0){
    float x=q0[0],y=q0[1],z=q0[2],w=q0[3];const float n=std::sqrt(x*x+y*y+z*z+w*w);if(n>0){x/=n;y/=n;z/=n;w/=n;}else{x=y=z=0;w=1;}
    const float r00=1-2*(y*y+z*z),r01=2*(x*y+z*w),r02=2*(x*z-y*w);
    const float r10=2*(x*y-z*w),r11=1-2*(x*x+z*z),r12=2*(y*z+x*w);
    const float r20=2*(x*z+y*w),r21=2*(y*z-x*w),r22=1-2*(x*x+y*y);
    Mat m{r00,r10,r20,0, r01,r11,r21,0, r02,r12,r22,0, 0,0,0,1};
    m[12]=-(eye[0]*r00+eye[1]*r01+eye[2]*r02);m[13]=-(eye[0]*r10+eye[1]*r11+eye[2]*r12);m[14]=-(eye[0]*r20+eye[1]*r21+eye[2]*r22);
    return m;
}
Mat perspective(float fov,float aspect,float zn,float zf){
    const float h=1.0f/std::tan(fov*.5f),w=h/aspect;Mat m{};
    m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;
}
Mat inverse(const Mat& m){
    D3DXMATRIX in,out;std::memcpy(&in,m.data(),sizeof in);
    if(!D3DXRuntime::get().matrixInverse(&out,nullptr,&in))throw std::runtime_error("singular camera matrix");
    Mat r;std::memcpy(r.data(),&out,sizeof out);return r;
}
mw::Quat jei(const std::array<float,4>& q){return {q[3],q[0],q[1],q[2]};}
std::array<float,3> arr(const std::optional<mw::Vec3>& v){return v?std::array<float,3>{v->x,v->y,v->z}:std::array<float,3>{0,0,0};}
// 0131ef30 [D]: D3DXQuaternionRotationYawPitchRoll(yaw = Euler.y, pitch = Euler.x, roll = Euler.z).
std::array<float,4> euler(const std::array<float,3>& e){
    D3DXQUATERNION q;D3DXRuntime::get().quaternionYawPitchRoll(&q,e[1],e[0],e[2]);return {q.x,q.y,q.z,q.w};
}
}
// SFInterpolatingTimerObject (0x70 bytes, type 0x32): +0x08 GUID, +0x10 requester, +0x20 FromPos, +0x2c ToPos,
// +0x38 FromRot, +0x48 ToRot, +0x58 FromTotalTime, +0x5c ToTotalTime, +0x60 current, +0x68 object [D field reads].
struct InterpolatingTimer {
    uint64_t guid=0,requesting=0,object=0;
    std::array<float,3> fromPos{},toPos{};std::array<float,4> fromRot{0,0,0,1},toRot{0,0,0,1};
    float fromTime=0,toTime=0,current=0;
};
struct MiscRequests::Impl {
    MiscHost host;Stats stats;
    std::vector<InterpolatingTimer> timers;   // world+0x194 list order (0126a950 appends)
    uint64_t managerGuid=0;                   // SFTimerRequestManager +0x28: set by creates only, never reset per request [D]
    std::set<uint16_t> editorLogged;
    struct Profiler {bool display=false,recording=false,profiling=false,report=false;int32_t frameCursor=0,zoneCursor=0,mode=0;uint64_t requester=0;} profiler;
    struct ProfilerDisplay {bool enable=false;size_t texts=0;float zoneSelectedPosX=0;size_t history=0;} profilerDisplay;

    void postRecord(const mw::RecordPtr& r){if(host.post && r)host.post(*r);}
    InterpolatingTimer* timer(uint64_t guid){for(auto& t:timers)if(t.guid==guid)return &t;return nullptr;}

    // ---- 0x6f kfx -> 0xbf cwr (01312350 [D]); no receipt (the dispatcher skips 01311e90 for this id)
    void camera(const Record& r){
        const auto k=px::P111_kfx::from(r);++stats.cameraInfo;
        px::P191_cwr c;c.ada=k.ada;c.pt=k.GUID.value_or(0);c.ckF=0;   // [I] native +8 left at its constructor value
        const auto cam=host.camera?host.camera(k.anu.value_or(0)):std::nullopt;
        if(!cam){mw::logWarn("Camera","Could not find the camera for camerainfo!.");c.cW=-5;postRecord(c.to());return;}
        const auto vp=host.viewport?host.viewport():std::array<int,2>{0,0};
        const float aspect=vp[1]>0?static_cast<float>(vp[0])/static_cast<float>(vp[1]):1.0f;
        const auto view=viewMatrix(cam->eye,cam->rotation);
        const auto projection=perspective(cam->fov>0?cam->fov:0.785398f,aspect,cam->nearPlane>0?cam->nearPlane:1.0f,cam->farPlane>cam->nearPlane?cam->farPlane:500.0f);
        const auto world=inverse(view);   // camera +0x180 (its row 3 is the eye, used as RayOrigin)
        if(k.kpM&1){
            c.Position=mw::Vec3{cam->eye[0],cam->eye[1],cam->eye[2]};c.Rotation=jei(cam->rotation);c.Active=cam->active;
            // Native cwr fields are alphabetical (+0x24 InverseProjection, +0x34 InverseView, +0x50 Projection, +0x88 View):
            // camera +0x140 -> View, +0x180 -> InverseView, +0x1c0 -> Projection, D3DXMatrixInverse(+0x1c0) -> InverseProjection.
            c.efm=floats(view);c.efn=floats(world);c.efo=floats(projection);c.efp=floats(inverse(projection));
        }
        if(k.kpM&2){
            // ndc.x = (2*ScreenX/vpW - 1)/P._11, ndc.y = (2*ScreenY/vpH - 1)*(-1/P._22); dir = ndc.y*row1 + ndc.x*row0 + row2
            // of camera +0x180 (float order of 013125xx), not normalised; origin = row 3.
            float x=static_cast<float>(k.erQ)*2.0f/static_cast<float>(vp[0]),y=static_cast<float>(k.erR)*2.0f/static_cast<float>(vp[1]);
            const float yScale=-1.0f/projection[5];x=(x-1.0f)/projection[0];y=(y-1.0f)*yScale;
            mw::Vec3 dir;
            dir.x=world[4]*y+world[0]*x+world[8];dir.y=world[5]*y+world[1]*x+world[9];dir.z=world[6]*y+world[2]*x+world[10];
            c.efs=dir;c.efr=mw::Vec3{world[12],world[13],world[14]};c.efq=true;
        }
        c.cW=0;postRecord(c.to());
    }
    // ---- timer family receipt 0xde om (0131ebe0 [D]): ckF = manager +0x28 (last created timer GUID).
    void timerReceipt(bool awP,bool jse,uint64_t requesting,uint64_t requestGuid,int32_t result){
        if(!receiptWanted(awP,jse,result))return;
        px::P222_om o;o.ada=requesting;o.ckF=managerGuid;o.pt=requestGuid;o.cW=result;postRecord(o.to());
    }
    // ---- 0xa8 fpt (0131ef30 [G, Euler order and offsets D])
    int32_t interpolation(const px::P168_fpt& p){
        const auto fromRot=euler(arr(p.gmF)),toRot=euler(arr(p.gmD));
        const uint32_t mask=static_cast<uint32_t>(p.gmy);
        const uint64_t object=p.bT.value_or(0);
        std::array<float,3> objectPos{};std::array<float,4> objectRot{0,0,0,1};
        if(mask&1){
            if(!host.objectPose || !host.objectPose(object,objectPos,objectRot)){mw::logWarn("Timer","Could not find Complex to create Interpolator to: "+std::to_string(object));return -5;}
            InterpolatingTimer t;
            t.toTime=p.gmA;t.fromTime=p.gmB;
            t.guid=p.V&&host.newGuid?host.newGuid(p.dt.value_or(0)):p.dt.value_or(0);
            t.requesting=p.ada;managerGuid=t.guid;t.current=t.fromTime;
            if(!p.gmz){t.fromPos=arr(p.gmE);t.fromRot=fromRot;}else{t.fromPos=objectPos;t.fromRot=objectRot;}
            t.toPos=arr(p.gmC);t.toRot=toRot;t.object=object;
            timers.push_back(t);++stats.timersCreated;   // 0126a950 [I: duplicate GUIDs are not checked]
            return 0;
        }
        if(mask&2){
            if(!host.objectPose || !host.objectPose(object,objectPos,objectRot)){mw::logWarn("Timer","Could not find Complex to create Interpolator to: "+std::to_string(object));return -5;}
            auto* t=timer(p.dt.value_or(0));
            if(!t){mw::logWarn("Timer","Could NOT find the timer: "+std::to_string(p.dt.value_or(0)));return -5;}   // also "Not correct TimerObject!" (-5)
            if(mask&0x1000)t->fromPos=p.gmz?objectPos:arr(p.gmE);
            if(mask&0x2000)t->fromRot=p.gmz?objectRot:fromRot;
            if(mask&0x800)t->toPos=arr(p.gmC);
            if(mask&0x400)t->toRot=toRot;
            if(mask&8){t->fromTime=p.gmB;t->current=p.gmB;}
            if(mask&0x10){t->toTime=p.gmA;t->current=t->fromTime;}
            ++stats.timersModified;return 0;
        }
        if(mask&0x8000)return deleteTimer(p.dt.value_or(0));   // 0131fc80
        return 0;
    }
    // 0131fc80 for a type-0x32 timer: unregister, release the GUID [I: no GUID release service here], 0; missing -5.
    int32_t deleteTimer(uint64_t guid){
        for(auto it=timers.begin();it!=timers.end();++it)if(it->guid==guid){timers.erase(it);++stats.timersDeleted;return 0;}
        mw::logWarn("Timer","SFTimerRequestManager::deleteTimer: Could not get the timerobject: "+std::to_string(guid));return -5;
    }
    // ---- system family receipt 0x2f1 hsx (01324f80 [G]): ckF left 0.
    void systemReceipt(bool awP,bool jse,uint64_t requesting,uint64_t requestGuid,int32_t result){
        if(!receiptWanted(awP,jse,result))return;
        px::P753_hsx h;h.ada=requesting;h.ckF=0;h.pt=requestGuid;h.cW=result;postRecord(h.to());
    }
    void profilerRequest(int32_t mask,bool display,bool recording,bool profiling,int32_t frameDelta,bool reportData,int32_t mode,int32_t zoneDelta,uint64_t requester){   // 013252b0 [G]
        auto& s=profiler;
        if(mask&0x100)s.display=display;
        if(mask&2)s.recording=recording;
        if(mask&1){s.profiling=profiling;s.recording=profiling;if(profiling)s.requester=requester;}
        if(mask&8){s.frameCursor-=frameDelta;if(s.frameCursor<0)s.frameCursor=0;if(s.frameCursor>127)s.frameCursor=127;}
        if(mask&0x80)s.report=reportData;
        if(mask&4)s.mode=mode;
        if(mask&0x10)s.zoneCursor+=zoneDelta;
        if(mask&(0x20|0x40|0x100|0x80|1|2))report(0x2f5,"hzi","iProf profiler not present in the rebuild: state stored, no overlay and no 0x522 avk data");
    }
    void system(const Record& r){
        ++stats.systemRequests;const bool scene=host.sceneExists && host.sceneExists();
        switch(r.id){
        case 0x2f5:{const auto p=px::P757_hzi::from(r);profilerRequest(p.HA,p.iGQ,p.HC,p.HB,p.HE,p.iGP,p.HD,p.HF,p.ada);systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),0);break;}
        case 0x521:{const auto p=px::P1313_bww::from(r);profilerRequest(p.HA,p.iGQ,p.HC,p.HB,p.HE,p.iGP,p.HD,p.HF,p.ada);systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),0);break;}
        case 0x384:{const auto p=px::P900_fzm::from(r);   // 01325390: walks physics objects into a local buffer, no output
            systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),scene?0:-1);break;}
        case 0x388:{const auto p=px::P904_gda::from(r);   // 01325540: text dump -> OutputDebugString (mode 1) or 0x389 ezs chunks
            if(scene)report(r.id,"gda","engine debug dump text (scene/manager listings) not reproduced; receipt only");
            systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),scene?0:-1);break;}
        case 0x513:{const auto p=px::P1299_czw::from(r);
            if(scene)report(r.id,"czw","engine debug dump text (scene/manager listings) not reproduced; receipt only");
            systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),scene?0:-1);break;}
        case 0x493:{const auto p=px::P1171_eqo::from(r);systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),0);break;}   // receipt only [D]
        case 0x519:{const auto p=px::P1305_knh::from(r);const auto text=p.bD.value_or("");   // inline: OutputDebugStringA(Text) [D]
            OutputDebugStringA(text.c_str());mw::logInfo("SystemDebugPrint",text);systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),0);break;}
        case 0x52b:{const auto p=px::P1323_hsf::from(r);   // 01325920: store texts/graph for the profiler overlay
            if(p.HA&1)profilerDisplay.enable=p.ioR;
            if(p.HA&2)profilerDisplay.texts=p.ixd?p.ixd->size():0;
            if(p.HA&4){profilerDisplay.zoneSelectedPosX=p.bkJ;profilerDisplay.history=p.bkI?p.bkI->size():0;}
            report(r.id,"hsf","iProf display overlay not drawn (state stored)");
            systemReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),0);break;}
        default:break;
        }
    }
};
MiscRequests::MiscRequests(MiscHost host):impl_(std::make_unique<Impl>()){impl_->host=std::move(host);}
MiscRequests::~MiscRequests()=default;
const MiscRequests::Stats& MiscRequests::stats()const{return impl_->stats;}
size_t MiscRequests::activeTimers()const{return impl_->timers.size();}
bool MiscRequests::handles(uint16_t id){
    return id==cameraInfo || id==interpolatingTimer || id==routedTimerDelete || id==distributionReport || in(systemIds,id) || in(terrainEditorIds,id);
}
bool MiscRequests::dispatch(const Record& r,double totalTime){
    (void)totalTime;auto& m=*impl_;
    if(!handles(r.id))return false;
    if(r.id==cameraInfo){m.camera(r);return true;}
    if(r.id==interpolatingTimer){const auto p=px::P168_fpt::from(r);const auto result=m.interpolation(p);m.timerReceipt(p.awP,p.jse,p.ada,p.GUID.value_or(0),result);return true;}
    if(r.id==routedTimerDelete || r.id==distributionReport){++m.stats.dropped;return true;}   // explicit cases without action or receipt [D]
    if(in(systemIds,r.id)){m.system(r);return true;}
    // Terrain editor (01325d30 if-chain): world-builder only; no game-client sender. Logged once, no receipt [I].
    ++m.stats.terrainEditor;
    if(m.editorLogged.insert(r.id).second)mw::logInfo("TerrainEditor",std::string("worldbuilder-only terrain editor request ")+std::to_string(r.id)+" ("+r.name()+") ignored");
    report(r.id,r.name(),"terrain editor (worldbuilder only) not implemented");
    return true;
}
void MiscRequests::tick(double totalTime,double frameTime){
    (void)totalTime;auto& m=*impl_;
    // 0126ac60 -> 012ef680 [D], then 012e5520 places the bound object.
    for(auto& t:m.timers){
        t.current=static_cast<float>(frameTime+static_cast<double>(t.current));
        std::array<float,3> pos;std::array<float,4> rot;
        if(t.current>=t.toTime){pos=t.toPos;rot=t.toRot;}
        else{
            const float s=(t.current-t.fromTime)/(t.toTime-t.fromTime);
            for(int i=0;i<3;++i)pos[size_t(i)]=(t.toPos[size_t(i)]-t.fromPos[size_t(i)])*s+t.fromPos[size_t(i)];
            D3DXQUATERNION a{t.fromRot[0],t.fromRot[1],t.fromRot[2],t.fromRot[3]},b{t.toRot[0],t.toRot[1],t.toRot[2],t.toRot[3]},q;
            D3DXRuntime::get().quaternionSlerp(&q,&a,&b,s);rot={q.x,q.y,q.z,q.w};
        }
        if(m.host.place && m.host.place(t.object,pos,rot))++m.stats.timerPlacements;
    }
}
}
