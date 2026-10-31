#include "mw_hid.hpp"
#include "admin_env.hpp"
#include "mw_window.hpp"
#include "proxy_structs.gen.hpp"
#include <algorithm>
#include <cstring>
#include <fstream>
#include <sstream>
namespace df64::mw {
namespace {
// Local engine GUIDs for devices and the window: node 0xfffe (not a network node) [I]. The original GUID source
// (the engine GUID service) is not recovered.
constexpr uint64_t kLocalNode=0xfffeull<<48;
uint64_t localGuid(uint32_t space,uint32_t id){return kLocalNode|(uint64_t(space&0xfffffffu)<<20)|(id&0xfffffu);}
int objectType(const GUID& g){   // SFInputDeviceObject.Type from DIDEVICEOBJECTINSTANCE.guidType [I]
    const GUID* table[]={&GUID_XAxis,&GUID_YAxis,&GUID_ZAxis,&GUID_RxAxis,&GUID_RyAxis,&GUID_RzAxis,&GUID_Slider,&GUID_Button,&GUID_Key,&GUID_POV};
    for(int i=0;i<10;++i)if(IsEqualGUID(g,*table[i]))return i+1;
    return 0;
}
bool inputMessage(UINT m){return (m>=WM_KEYFIRST && m<=WM_KEYLAST) || (m>=WM_MOUSEFIRST && m<=WM_MOUSELAST);}
}
HidManager::HidManager(Application& app):Module(app,"HIDManager"){}
HidManager::~HidManager(){shutdown();}
bool HidManager::init(const XmlNode*){
    windowGuid_=localGuid(1,1);
    HMODULE self=nullptr;
    GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS|GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,reinterpret_cast<LPCWSTR>(&localGuid),&self);
    if(FAILED(DirectInput8Create(self,DIRECTINPUT_VERSION,IID_IDirectInput8W,reinterpret_cast<void**>(input_.GetAddressOf()),nullptr))){
        logError("HIDManager","DirectInput8Create failed; only the window-message device is available");
    }
    enumerate();
    wchar_t envBuf[1024];const DWORD envLen=GetEnvironmentVariableW(L"DF64_TEST_INPUT_FILE",envBuf,1024);
    if(envLen>0 && envLen<1024){
        std::filesystem::path f(envBuf);const auto full=std::filesystem::absolute(f).wstring();
        if(insidePort(full)){testInput_=f;logInfo("HIDManager","TEST INPUT injection from "+narrow(full)+" (real devices not acquired)");}
        else logWarn("HIDManager","DF64_TEST_INPUT_FILE outside rebuild64 ignored");
    }
    if(app_.window)app_.window->listen([this](UINT m,WPARAM w,LPARAM l){onMessage(m,w,l);});
    logInfo("HIDManager",std::to_string(devices_.size())+" input devices");
    return true;
}
void HidManager::shutdown(){
    for(auto& d:devices_)if(d->device && d->acquired){d->device->Unacquire();d->acquired=false;}
}
void HidManager::enumerate(){
    devices_.clear();
    if(input_){
        struct Ctx {HidManager* self;} ctx{this};
        input_->EnumDevices(DI8DEVCLASS_ALL,[](LPCDIDEVICEINSTANCEW di,LPVOID p)->BOOL{
            auto* self=static_cast<Ctx*>(p)->self;
            const int type=GET_DIDEVICE_TYPE(di->dwDevType);
            if(type!=DI8DEVTYPE_MOUSE && type!=DI8DEVTYPE_KEYBOARD && type!=DI8DEVTYPE_JOYSTICK && type!=DI8DEVTYPE_GAMEPAD)return DIENUM_CONTINUE;
            auto d=std::make_unique<InputDevice>();
            d->instance=di->guidInstance;d->type=type;d->name=narrow(di->tszInstanceName);d->product=narrow(di->tszProductName);
            d->usage=di->wUsage;d->usagePage=di->wUsagePage;
            if(FAILED(self->input_->CreateDevice(di->guidInstance,d->device.GetAddressOf(),nullptr)))return DIENUM_CONTINUE;
            const DIDATAFORMAT* format=type==DI8DEVTYPE_MOUSE?&c_dfDIMouse2:type==DI8DEVTYPE_KEYBOARD?&c_dfDIKeyboard:&c_dfDIJoystick2;
            if(FAILED(d->device->SetDataFormat(format)))return DIENUM_CONTINUE;
            d->device->EnumObjects([](LPCDIDEVICEOBJECTINSTANCEW oi,LPVOID q)->BOOL{
                auto* dev=static_cast<InputDevice*>(q);InputObject o;o.info=*oi;o.type=objectType(oi->guidType);
                if(dev->type==DI8DEVTYPE_KEYBOARD){
                    o.scanCode=static_cast<int32_t>(oi->dwOfs);
                    const UINT vk=MapVirtualKeyW(oi->dwOfs,MAPVK_VSC_TO_VK_EX);
                    o.ascii=static_cast<int32_t>(MapVirtualKeyW(vk,MAPVK_VK_TO_CHAR)&0xffff);
                }
                dev->objects.push_back(o);return DIENUM_CONTINUE;},d.get(),DIDFT_ALL);
            d->guid=localGuid(2,static_cast<uint32_t>(self->devices_.size()+1));
            // 00a3a850 [D]: the original sets its own DIDATAFORMAT {0x18, 0x10, DIDF_ABSAXIS, 4*n, n}: one DWORD per
            // enumerated object, dwOfs = index*4, dwType = the object's dwType, pguid = its guidType. Axes are therefore
            // absolute (Java lfd treats axis values as positions) and the datum offset / 4 is the object index.
            d->format.clear();
            for(size_t k=0;k<d->objects.size();++k){DIOBJECTDATAFORMAT f{};f.pguid=&d->objects[k].info.guidType;f.dwOfs=static_cast<DWORD>(k*4);f.dwType=d->objects[k].info.dwType;f.dwFlags=0;d->format.push_back(f);}
            {DIDATAFORMAT df{};df.dwSize=sizeof(DIDATAFORMAT);df.dwObjSize=sizeof(DIOBJECTDATAFORMAT);df.dwFlags=DIDF_ABSAXIS;df.dwDataSize=static_cast<DWORD>(4*d->format.size());
             df.dwNumObjs=static_cast<DWORD>(d->format.size());df.rgodf=d->format.data();
             const HRESULT fhr=d->device->SetDataFormat(&df);
             if(SUCCEEDED(fhr))d->indexFormat=true;else logWarn("HIDManager","original per-object data format rejected (hr "+std::to_string(fhr)+"); standard format kept for "+d->name);}
            self->devices_.push_back(std::move(d));
            return DIENUM_CONTINUE;
        },&ctx,DIEDFL_ATTACHEDONLY);
    }
    // Window-message pseudo device (Java asp: device type 255 -> jmb) [I: position and name].
    auto m=std::make_unique<InputDevice>();m->type=255;m->messages=true;m->name="Windows Messages";m->product="Windows Messages";
    m->guid=localGuid(2,static_cast<uint32_t>(devices_.size()+1));devices_.push_back(std::move(m));
}
uint64_t HidManager::deviceGuid(int i)const{return i>=0 && i<static_cast<int>(devices_.size())?devices_[static_cast<size_t>(i)]->guid:0;}
InputDevice* HidManager::device(uint64_t guid){for(auto& d:devices_)if(d->guid==guid)return d.get();return nullptr;}
RecordPtr HidManager::deviceInfo(const InputDevice& d)const{
    px::P543_SFInputDeviceInfo i;i.GUID=d.guid;i.Name=d.name;i.ProductName=d.product;i.Type=d.type;
    i.Usage=static_cast<int16_t>(d.usage);i.UsagePage=static_cast<int16_t>(d.usagePage);return i.to();
}
RecordPtr HidManager::deviceObject(const InputDevice& d,size_t k)const{
    const auto& o=d.objects.at(k);px::P544_SFInputDeviceObject s;
    s.Ascii=o.ascii;s.CollectionNumber=static_cast<int16_t>(o.info.wCollectionNumber);s.DesignatorIndex=static_cast<int16_t>(o.info.wDesignatorIndex);
    // Java fsu switches on DeviceObjectType: 1..7 axes/slider, 8 button, 9 key (the guidType enum); the raw DIDFT bits
    // go to Type [I]. (Phase 1 had them swapped: every object became UNKNOWN_n, so no key or button reached an action.)
    s.DeviceObjectType=o.type;s.Dimension=static_cast<int32_t>(o.info.dwDimension);s.Exponent=static_cast<int16_t>(o.info.wExponent);
    s.Flags=static_cast<int32_t>(o.info.dwFlags);s.ForceResolution=static_cast<int32_t>(o.info.dwFFForceResolution);s.Granularity=0;
    s.MaxForce=static_cast<int32_t>(o.info.dwFFMaxForce);s.Name=narrow(o.info.tszName);s.Offset=static_cast<int32_t>(o.info.dwOfs);
    s.ScanCode=o.scanCode;s.Type=static_cast<int32_t>(o.info.dwType);s.Usage=static_cast<int16_t>(o.info.wUsage);s.UsagePage=static_cast<int16_t>(o.info.wUsagePage);
    return s.to();
}
int32_t HidManager::acquire(uint64_t guid,bool exclusive,bool foreground){
    auto* d=device(guid);if(!d)return static_cast<int32_t>(E_INVALIDARG);
    d->exclusive=exclusive;d->foreground=foreground;
    if(d->messages){d->acquired=true;return 0;}
    if(d->acquired)return static_cast<int32_t>(DIERR_ACQUIRED);
    if(!testInput_.empty()){d->acquired=true;return 0;}   // test injection: logical acquire only
    HWND w=app_.window?app_.window->handle():nullptr;
    DWORD level=(exclusive?DISCL_EXCLUSIVE:DISCL_NONEXCLUSIVE)|(foreground?DISCL_FOREGROUND:DISCL_BACKGROUND);
    if(d->type==DI8DEVTYPE_KEYBOARD && exclusive && !foreground)level=DISCL_NONEXCLUSIVE|DISCL_BACKGROUND;   // DirectInput forbids it
    HRESULT hr=d->device->SetCooperativeLevel(w,level);if(FAILED(hr))return static_cast<int32_t>(hr);
    DIPROPDWORD prop{};prop.diph.dwSize=sizeof(prop);prop.diph.dwHeaderSize=sizeof(DIPROPHEADER);prop.diph.dwHow=DIPH_DEVICE;prop.dwData=d->bufferSize?d->bufferSize:4096;
    hr=d->device->SetProperty(DIPROP_BUFFERSIZE,&prop.diph);if(FAILED(hr))return static_cast<int32_t>(hr);
    hr=d->device->Acquire();
    if(SUCCEEDED(hr))d->acquired=true;
    return static_cast<int32_t>(hr==S_FALSE?S_OK:hr);
}
int32_t HidManager::release(uint64_t guid){
    auto* d=device(guid);if(!d)return static_cast<int32_t>(E_INVALIDARG);
    if(!d->acquired)return static_cast<int32_t>(DIERR_NOTACQUIRED);
    d->acquired=false;
    if(d->messages || !testInput_.empty())return 0;
    return static_cast<int32_t>(d->device->Unacquire());
}
std::vector<DirectEvent> HidManager::takeDirect(uint64_t guid){
    std::vector<DirectEvent> out;auto* d=device(guid);if(!d)return out;
    out.assign(d->direct.begin(),d->direct.end());d->direct.clear();return out;
}
std::vector<MessageEvent> HidManager::takeMessages(){std::vector<MessageEvent> out(messages_.begin(),messages_.end());messages_.clear();return out;}
void HidManager::onMessage(UINT m,WPARAM w,LPARAM l){
    if(!inputMessage(m))return;
    InputDevice* md=nullptr;for(auto& d:devices_)if(d->messages)md=d.get();
    if((m==WM_KEYDOWN||m==WM_KEYUP||m==WM_SYSKEYDOWN||m==WM_SYSKEYUP) && keyLogged_<200){++keyLogged_;logInfo("HIDManager","window key message "+std::to_string(m)+" vk "+std::to_string(static_cast<unsigned>(w))+" lparam "+std::to_string(static_cast<unsigned>(l))+(md&&md->acquired?" (messages device acquired)":" (messages device not acquired: dropped)"));}
    if(!md || !md->acquired)return;
    if(!testInput_.empty() && !injecting_)return;   // test injection: real window input dropped
    MessageEvent e;e.message=m;e.wParam=static_cast<uint32_t>(w);e.lParam=static_cast<uint32_t>(l);e.timeStamp=static_cast<uint32_t>(GetMessageTime());
    POINT p=app_.window->cursorClient();
    if(injecting_){const SIZE c=app_.window->renderSize();p.x=c.cx/2;p.y=c.cy/2;if(testCursor_[0]>=0){p.x=testCursor_[0];p.y=testCursor_[1];}}   // injected: window centre or test 'pos'
    e.x=p.x;e.y=p.y;if(injecting_ && m>=WM_MOUSEFIRST)e.lParam=static_cast<uint32_t>(MAKELPARAM(p.x,p.y));
    if((++messageCount_%100)==1)logInfo("HIDManager","window input message "+std::to_string(messageCount_)+" msg "+std::to_string(m)+(newInputMethod_?" (queued)":" (posted)"));
    if(newInputMethod_){messages_.push_back(e);if(messages_.size()>4096)messages_.pop_front();return;}
    px::P542_ima r;r.DeviceGUID=md->guid;r.pq=0;r.ml=std::string();r.cFB=7;r.Message=static_cast<int32_t>(e.message);r.WParam=static_cast<int32_t>(e.wParam);
    r.LParam=static_cast<int32_t>(e.lParam);r.X=e.x;r.Y=e.y;r.cFC=static_cast<int32_t>(e.timeStamp);r.Lr=md->requester;r.Lq=md->responder;r.ab=md->guid;
    post(r.to());
}
void HidManager::post(const RecordPtr& r){if(app_.java)app_.java->post(*r);}
void HidManager::postEvent(InputDevice& d,const DirectEvent& ev){
    // Java fsu.g() resolves DeviceObjectIndex through the selected-object array of the acquire (gRp[index]).
    DirectEvent e=ev;
    if(e.objectIndex>=0 && !d.selected.empty()){const auto it=std::find(d.selected.begin(),d.selected.end(),e.objectIndex);if(it!=d.selected.end())e.objectIndex=static_cast<int32_t>(it-d.selected.begin());}
    if((++eventCount_%50)==1 || (d.type==19 && eventCount_<400))logInfo("HIDManager","direct input event "+std::to_string(eventCount_)+" device type "+std::to_string(d.type)+" type "+std::to_string(e.type)+" object "+std::to_string(e.objectIndex)+" value "+std::to_string(e.value)+(newInputMethod_?" (queued: new input method)":" (posted)"));
    if(newInputMethod_){d.direct.push_back(e);if(d.direct.size()>8192)d.direct.pop_front();return;}
    if(e.type>=4 && e.type<=6){
        px::P541_cct r;r.DeviceGUID=d.guid;r.DeviceObjectIndex=e.objectIndex;r.pq=0;r.ml=std::string();r.cFB=e.type;r.Lr=d.requester;r.Lq=d.responder;r.ab=d.guid;
        r.Sequence=e.sequence;r.cFC=static_cast<int32_t>(e.timeStamp);r.Value=e.value;post(r.to());
    }else{
        px::P540_bnj r;r.DeviceGUID=d.guid;r.pq=0;r.ml=std::string();r.cFB=e.type;r.Lr=d.requester;r.Lq=d.responder;r.ab=d.guid;r.cFC=static_cast<int32_t>(e.timeStamp);post(r.to());
    }
}
void HidManager::poll(InputDevice& d){
    if(d.type==DI8DEVTYPE_KEYBOARD&&(!d.acquired||d.lost))admin::keys()=admin::Keys{};   // DF64 admin fly keys: released with the keyboard
    if(d.messages || !d.acquired || !d.device || !testInput_.empty())return;
    for(int guard=0;guard<64;++guard){
        DIDEVICEOBJECTDATA data[64];DWORD n=64;
        HRESULT hr=d.device->GetDeviceData(sizeof(DIDEVICEOBJECTDATA),data,&n,0);
        if(hr==DIERR_INPUTLOST || hr==DIERR_NOTACQUIRED){
            // TypeDeviceLost once per loss; the device stays logically acquired and Acquire is retried on every poll,
            // so a foreground-exclusive device recovers when the window is activated again [I].
            if(!d.lost){DirectEvent lost;lost.type=2;lost.timeStamp=GetTickCount();postEvent(d,lost);d.lost=true;logInfo("HIDManager","device type "+std::to_string(d.type)+" lost");}
            if(SUCCEEDED(d.device->Acquire())){d.lost=false;logInfo("HIDManager","device type "+std::to_string(d.type)+" reacquired");continue;}
            return;
        }
        if(FAILED(hr))return;
        if(hr==DI_BUFFEROVERFLOW){DirectEvent over;over.type=3;over.timeStamp=GetTickCount();postEvent(d,over);}
        for(DWORD i=0;i<n;++i){
            DirectEvent e;e.timeStamp=data[i].dwTimeStamp;e.value=static_cast<int32_t>(data[i].dwData);e.sequence=static_cast<int32_t>(data[i].dwSequence);
            e.objectIndex=-1;
            if(d.indexFormat){if(data[i].dwOfs/4<d.objects.size())e.objectIndex=static_cast<int32_t>(data[i].dwOfs/4);}
            else for(size_t k=0;k<d.objects.size();++k)if(d.objects[k].info.dwOfs==data[i].dwOfs){e.objectIndex=static_cast<int32_t>(k);break;}
            const auto& o=e.objectIndex>=0?d.objects[static_cast<size_t>(e.objectIndex)].info:DIDEVICEOBJECTINSTANCEW{};
            e.type=(o.dwType&DIDFT_POV)?6:(o.dwType&DIDFT_AXIS)?5:4;
            if(d.type==DI8DEVTYPE_KEYBOARD&&e.objectIndex>=0){   // DF64 admin fly keys (admin_env.hpp), read-only
                const auto code=d.objects[static_cast<size_t>(e.objectIndex)].scanCode;const bool down=(data[i].dwData&0x80)!=0;auto& k=admin::keys();
                if(code==DIK_SPACE)k.space=down;else if(code==DIK_LCONTROL)k.leftCtrl=down;else if(code==DIK_RCONTROL)k.rightCtrl=down;}
            if(!d.selected.empty() && std::find(d.selected.begin(),d.selected.end(),e.objectIndex)==d.selected.end())continue;
            postEvent(d,e);
        }
        if(n<64)return;
    }
}
void HidManager::tick(const GameClock&){
    if(app_.window){
        app_.window->pump();
        if(app_.window->closeRequested()){
            app_.window->clearCloseRequest();
            if(windowRegistered_){px::P572_koh r;r.pq=0;r.Lr=windowListener_;r.Lq=windowResponder_;r.ab=windowGuid_;post(r.to());}
            else app_.requestShutdown("window closed");
        }
        windowEvents();
    }
    for(auto& d:devices_)poll(*d);
    if(!testInput_.empty())testInputTick(GetTickCount64()/1000.0);
}
namespace {
template<class R> void fillWindowRects(R& r,const RECT& window,const RECT& client){
    r.iml=client.left-window.left;r.imm=client.top-window.top;r.imn=client.right-client.left;r.imo=client.bottom-client.top;
    r.imj=window.left;r.imk=window.top;r.dpR=window.right-window.left;r.dpS=window.bottom-window.top;
}
}
void HidManager::windowEvents(){
    if(!windowRegistered_)return;
    auto& w=*app_.window;
    const int state=w.state(),active=(w.active()||!testInput_.empty())?1:0;const RECT wr=w.windowRect(),cr=w.clientRect();   // test injection: reported active
    if(state!=lastState_){lastState_=state;px::P400_loi r;r.pq=0;r.Lr=windowListener_;r.Lq=windowResponder_;r.ab=windowGuid_;r.State=state;post(r.to());}
    if(active!=lastActive_){lastActive_=active;logInfo("HIDManager","window active "+std::to_string(active)+" posted");px::P354_fgb r;r.pq=0;r.gbH=active!=0;r.Lr=windowListener_;r.Lq=windowResponder_;r.ab=windowGuid_;post(r.to());}
    if(std::memcmp(&wr,&lastWindow_,sizeof(RECT))!=0 || std::memcmp(&cr,&lastClient_,sizeof(RECT))!=0){
        lastWindow_=wr;lastClient_=cr;
        // jpm field meaning from the Java consumer (gkj.a -> blq cDs/cDr, blq line 168): the GUI screen rectangle SB is
        // (cDr.X + cDs.X, cDr.Y + cDs.Y, cDs.W, cDs.H), so cDs = (iml, imm, imn, imo) is the CLIENT area (offset inside the
        // window, client size) and cDr = (imj, imk, dpR, dpS) the WINDOW rectangle on screen. Test phase 4 fix: the old
        // inverse mapping gave Java the outer window size (client + 39 px frame), pushing bottom-anchored GUI (character
        // creator Next/QuickStart) below the visible client area.
        px::P355_jpm r;r.pq=0;r.Lr=windowListener_;r.Lq=windowResponder_;r.ab=windowGuid_;
        fillWindowRects(r,wr,cr);
        post(r.to());
    }
}
void HidManager::request(const RecordPtr& r){
    if(hidLogged_<60){++hidLogged_;logInfo("HIDManager",std::string("request ")+std::to_string(r->id)+" ("+r->name()+")");}
    if(r->root()==roots::windowRequest)windowRequest(r);else inputRequest(r);
}
void HidManager::windowRequest(const RecordPtr& rec){
    auto& w=*app_.window;
    switch(rec->id){
    case px::P34_gns::kId:{   // query: hjl with every field requested by mask hvt (Java sends 255)
        const auto q=px::P34_gns::from(*rec);const RECT wr=w.windowRect(),cr=w.clientRect();
        px::P14_hjl r;r.pq=0;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.hvt=q.hvt;r.State=w.state();r.imp=w.active();r.dXS=w.cursorConfined();r.dXR=w.cursorVisible();
        r.NC=w.cursorType();r.Title=w.title();fillWindowRects(r,wr,cr);   // same field meaning as jpm (see windowEvents)
        post(r.to());return;}
    case px::P490_crr::kId:{  // dXQ mask: 1 dXS (confine [I]), 2 dXR cursor visible, 4 NC cursor type, 8 cursor position dXT,dXU (client)
        const auto q=px::P490_crr::from(*rec);
        if(q.dXQ&1){w.confineCursor(q.dXS);px::P272_lko r;r.dXS=q.dXS;r.pq=0;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ab=windowGuid_;post(r.to());}
        if(q.dXQ&2){w.cursorVisible(q.dXR);px::P274_iid r;r.dXR=q.dXR;r.pq=0;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ab=windowGuid_;post(r.to());}
        if(q.dXQ&4){w.cursorType(q.NC);px::P316_sa r;r.NC=w.cursorType();r.pq=0;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ab=windowGuid_;post(r.to());}
        if(q.dXQ&8)w.cursorClient(q.dXT,q.dXU);
        if(q.dXQ&~0xf)Unimplemented::get().report("window request",rec->id,"crr","unknown dXQ bits "+std::to_string(q.dXQ&~0xf));
        px::P348_evd ack;ack.dXQ=q.dXQ;ack.pq=0;ack.Lr=rec->header[0];ack.Lq=q.NS.value_or(0);post(ack.to());   // [I] generic acknowledgement
        return;}
    case px::P491_ldj::kId:{const auto q=px::P491_ldj::from(*rec);w.title(q.Title.value_or(""));px::P65_flm r;r.pq=0;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);post(r.to());return;}
    case px::P492_aya::kId:{  // listener registration (Java blq: ab = DUMMY, boT 127, boU 0) -> evr with the window GUID, status boU 0
        const auto q=px::P492_aya::from(*rec);
        windowRegistered_=true;windowListener_=rec->header[0];windowResponder_=q.NS.value_or(0);windowListenerMask_=q.boT;lastState_=-1;lastActive_=-1;lastWindow_={};lastClient_={};
        px::P67_evr r;r.pq=0;r.boT=q.boT;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ab=windowGuid_;r.boU=0;post(r.to());return;}
    default:Unimplemented::get().report("window request",rec->id,rec->name(),"no handler");
    }
}
void HidManager::inputRequest(const RecordPtr& rec){
    switch(rec->id){
    case px::P37_gge::kId:{const auto q=px::P37_gge::from(*rec);px::P534_dlk r;std::vector<RecordPtr> infos;for(const auto& d:devices_)infos.push_back(deviceInfo(*d));
        r.euL=infos;r.pq=0;r.ml=std::string();r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);post(r.to());return;}
    case px::P36_jtw::kId:{const auto q=px::P36_jtw::from(*rec);px::P539_gac r;r.DeviceGUID=q.DeviceGUID;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ml=std::string();
        auto* d=q.DeviceGUID?device(*q.DeviceGUID):nullptr;
        if(!d){r.pq=static_cast<int32_t>(E_INVALIDARG);r.hbO=std::vector<RecordPtr>{};}
        else{std::vector<RecordPtr> objects;for(size_t k=0;k<d->objects.size();++k)objects.push_back(deviceObject(*d,k));r.hbO=objects;r.pq=0;}
        post(r.to());return;}
    case px::P527_gqf::kId:{messageMask_=px::P527_gqf::from(*rec).hcV;return;}   // mask stored; its consumer is unrecovered [I]
    case px::P529_eev::kId:{const auto q=px::P529_eev::from(*rec);auto* d=q.DeviceGUID?device(*q.DeviceGUID):nullptr;
        px::P537_fpn r;r.DeviceGUID=q.DeviceGUID;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ml=std::string();
        if(!d)r.pq=static_cast<int32_t>(E_INVALIDARG);
        else{d->bufferSize=static_cast<DWORD>(std::max(q.fhd,0));d->selected=q.fha.value_or(std::vector<int32_t>{});d->requester=rec->header[0];d->responder=q.NS.value_or(0);
            r.pq=acquire(d->guid,q.fhb,q.fhc);logInfo("HIDManager","acquire device type "+std::to_string(d->type)+" exclusive "+std::to_string(q.fhb)+" foreground "+std::to_string(q.fhc)+" -> hr "+std::to_string(r.pq));}
        post(r.to());return;}
    case px::P530_fyk::kId:{const auto q=px::P530_fyk::from(*rec);px::P538_azr r;r.DeviceGUID=q.DeviceGUID;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ml=std::string();
        r.pq=q.DeviceGUID?release(*q.DeviceGUID):static_cast<int32_t>(E_INVALIDARG);post(r.to());return;}
    case px::P531_kbl::kId:{const auto q=px::P531_kbl::from(*rec);   // echoed as kqy (Java kpf: dri.a(boU, ab, boT)) [I]
        px::P535_kqy r;r.DeviceGUID=q.DeviceGUID;r.pq=0;r.ml=std::string();r.boT=q.boT;r.Lr=rec->header[0];r.Lq=q.NS.value_or(0);r.ab=q.ab.value_or(0);r.boU=q.boU;post(r.to());return;}
    default:Unimplemented::get().report("input request",rec->id,rec->name(),"no handler");
    }
}

void HidManager::testInputTick(double now){
    if(now<nextTestInputPoll_)return;nextTestInputPoll_=now+0.05;
    std::ifstream in(testInput_,std::ios::binary);if(!in)return;
    in.seekg(0,std::ios::end);const auto size=static_cast<uint64_t>(in.tellg());if(size<=testInputOffset_)return;
    in.seekg(static_cast<std::streamoff>(testInputOffset_));std::string chunk(size-testInputOffset_,'\0');in.read(chunk.data(),static_cast<std::streamsize>(chunk.size()));
    testInputOffset_=size;testInputPartial_+=chunk;
    for(size_t nl;(nl=testInputPartial_.find('\n'))!=std::string::npos;){
        std::string line=testInputPartial_.substr(0,nl);testInputPartial_.erase(0,nl+1);
        if(!line.empty() && line.back()=='\r')line.pop_back();
        if(!line.empty())testCommand(line);
    }
}
// Commands: "key <DIK decimal> <1 down|0 up>", "button <n> <1|0>", "move <dx> <dy>", "char <code>" (WM_CHAR), "pos <x> <y>" (GUI-mode cursor: WM_MOUSEMOVE at client x,y; later injected messages use it).
void HidManager::testCommand(const std::string& line){
    std::istringstream is(line);std::string cmd;is>>cmd;
    InputDevice *kb=nullptr,*mouse=nullptr,*msg=nullptr;
    for(auto& d:devices_){if(d->messages)msg=d.get();else if(d->type==DI8DEVTYPE_KEYBOARD && !kb)kb=d.get();else if(d->type==DI8DEVTYPE_MOUSE && !mouse)mouse=d.get();}
    const auto index=[](InputDevice& d,DWORD ofs){for(size_t k=0;k<d.objects.size();++k)if(d.objects[k].info.dwOfs==ofs)return static_cast<int32_t>(k);return -1;};
    const auto direct=[&](InputDevice& d,DWORD ofs,int32_t value,int type){
        DirectEvent e;e.timeStamp=GetTickCount();e.value=value;e.sequence=static_cast<int32_t>(++testSequence_);e.objectIndex=index(d,ofs);e.type=type;
        if(e.objectIndex<0){logWarn("HIDManager","TEST INPUT: no device object at offset "+std::to_string(ofs));return;}
        if(!d.selected.empty() && std::find(d.selected.begin(),d.selected.end(),e.objectIndex)==d.selected.end()){logInfo("HIDManager","TEST INPUT: object not selected by Java, dropped");return;}
        postEvent(d,e);
    };
    const auto message=[&](UINT m,WPARAM w,LPARAM l){injecting_=true;onMessage(m,w,l);injecting_=false;};
    std::string route="dropped (no device held)";
    if(cmd=="key"){
        int dik=0,down=0;is>>dik>>down;
        if(kb && kb->acquired){direct(*kb,static_cast<DWORD>(dik),down?0x80:0,4);route="DirectInput keyboard";}
        else if(msg && msg->acquired){
            const UINT vk=MapVirtualKeyW(static_cast<UINT>(dik),MAPVK_VSC_TO_VK_EX);
            const LPARAM l=static_cast<LPARAM>(1u|(static_cast<uint32_t>(dik&0xff)<<16)|(down?0u:0xC0000000u));
            message(down?WM_KEYDOWN:WM_KEYUP,vk,l);route="window message vk "+std::to_string(vk);
        }
    }else if(cmd=="button"){
        int n=0,down=0;is>>n>>down;
        if(mouse && mouse->acquired){direct(*mouse,static_cast<DWORD>(DIMOFS_BUTTON0+n),down?0x80:0,4);route="DirectInput mouse";}
        else if(msg && msg->acquired){
            static const UINT downs[]={WM_LBUTTONDOWN,WM_RBUTTONDOWN,WM_MBUTTONDOWN},ups[]={WM_LBUTTONUP,WM_RBUTTONUP,WM_MBUTTONUP};
            static const WPARAM flags[]={MK_LBUTTON,MK_RBUTTON,MK_MBUTTON};
            if(n>=0 && n<3){message(down?downs[n]:ups[n],down?flags[n]:0,0);route="window message";}
        }
    }else if(cmd=="move"){
        int dx=0,dy=0;is>>dx>>dy;
        if(mouse && mouse->acquired){testAxis_[0]+=dx;testAxis_[1]+=dy;if(dx)direct(*mouse,DIMOFS_X,testAxis_[0],5);if(dy)direct(*mouse,DIMOFS_Y,testAxis_[1],5);route="DirectInput mouse (absolute axis "+std::to_string(testAxis_[0])+","+std::to_string(testAxis_[1])+")";}
    }else if(cmd=="char"){
        int c=0;is>>c;
        if(msg && msg->acquired){message(WM_CHAR,static_cast<WPARAM>(c),1);route="window message WM_CHAR";}
    }else if(cmd=="pos"){
        int x=0,y=0;is>>x>>y;testCursor_[0]=x;testCursor_[1]=y;app_.window->cursorClient(x,y);
        if(msg && msg->acquired){message(WM_MOUSEMOVE,0,MAKELPARAM(x,y));route="window message WM_MOUSEMOVE";}
    }else route="unknown command";
    logInfo("HIDManager","TEST INPUT '"+line+"' -> "+route);
}
}
