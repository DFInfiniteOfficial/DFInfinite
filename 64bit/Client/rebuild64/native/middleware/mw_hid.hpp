#pragma once
// Client::HIDManager (ctor 00a3dd70; DirectInput8Create/EnumDevices 00a3c5b0, device 00a3a020, acquire/cooperative
// level 00a3a850; request list app+0xb8 fed by 00a3f900 from the router roots 0x23/0x20e). Chunk B.
//   Window requests (root gsv 0x23): gns 34 query -> hjl 14, crr 490 cursor -> lko 272 / iid 274 / sa 316 (+ evd 348),
//     ldj 491 title -> flm 65, aya 492 listener -> evr 67. Unsolicited: jpm 355 rects, loi 400 state, fgb 354 active,
//     koh 572 close.
//   Input requests (root erq 0x20e): gge 37 devices -> dlk 534, jtw 36 objects -> gac 539, gqf 527 mask,
//     eev 529 acquire -> fpn 537, fyk 530 release -> azr 538, kbl 531 -> kqy 535. Events: cct 541 (DirectInput datum,
//     types 4 button / 5 axis / 6 POV), ima 542 (window message, type 7, device type 255), bnj 540 (1 released,
//     2 lost, 3 overflow).
//   New-GUI natives (gzu/hhy): getInputDevice*, readDirectInputEvents, readMessageInputEvents, acquire/release/isAcquired.
// Field semantics come from the Java consumers (asp/kpa/kox/kpb/kph/kpc/kpf, blq/lmo/gkj/gkg/lnb/lnd/lna/gkm/lnf/lmq);
// the native producers were not disassembled: every such mapping is [I] and listed in PLAYABLE_AB.md.
#define DIRECTINPUT_VERSION 0x0800
#include "mw_app.hpp"
#include <dinput.h>
#include <wrl/client.h>
#include <filesystem>
#include <deque>
namespace df64::mw {
struct DirectEvent {int type=0;uint32_t timeStamp=0;int32_t objectIndex=0;int32_t value=0;int32_t sequence=0;};
struct MessageEvent {uint32_t message=0,wParam=0,lParam=0;int32_t x=0,y=0;uint32_t timeStamp=0;};
struct InputObject {DIDEVICEOBJECTINSTANCEW info{};int32_t scanCode=0,ascii=0,type=0;};
struct InputDevice {
    uint64_t guid=0;GUID instance{};int type=0;bool lost=false;std::string name,product;uint16_t usage=0,usagePage=0;
    Microsoft::WRL::ComPtr<IDirectInputDevice8W> device;std::vector<InputObject> objects;
    bool messages=false,acquired=false,exclusive=false,foreground=true;DWORD bufferSize=0;std::vector<int32_t> selected;
    uint64_t requester=0,responder=0;     // GUIDs of the acquire request (Lr / NS) used on unsolicited events [I]
    std::deque<DirectEvent> direct;       // new-input-method queue
    std::vector<DIOBJECTDATAFORMAT> format;bool indexFormat=false;   // original per-object data format (00a3a850)
};
class HidManager final : public Module {
public:
    explicit HidManager(Application& app);
    ~HidManager()override;
    bool init(const XmlNode* config)override;
    void tick(const GameClock& clock)override;
    void shutdown()override;
    void request(const RecordPtr& r);           // 0x23 / 0x20e roots
    // natives
    int deviceCount()const{return static_cast<int>(devices_.size());}
    uint64_t deviceGuid(int index)const;
    InputDevice* device(uint64_t guid);
    RecordPtr deviceInfo(const InputDevice& d)const;       // SFInputDeviceInfo 543
    RecordPtr deviceObject(const InputDevice& d,size_t i)const;   // SFInputDeviceObject 544
    std::vector<DirectEvent> takeDirect(uint64_t guid);
    std::vector<MessageEvent> takeMessages();
    int32_t acquire(uint64_t guid,bool exclusive,bool foreground);
    int32_t release(uint64_t guid);
    void newInputMethod(bool on){newInputMethod_=on;}   // byte [*(0198bc60)+0x10]+0x31 [D]; readers unverified
    bool newInputMethod()const{return newInputMethod_;}
    uint64_t windowGuid()const{return windowGuid_;}
private:
    int hidLogged_=0,keyLogged_=0;uint64_t eventCount_=0,messageCount_=0;
    // Test-phase input injection (DF64_TEST_INPUT_FILE, a command file under rebuild64): real devices are never acquired
    // or polled and real window input is dropped; commands appended to the file are posted as DirectInput data or
    // window messages, whichever device Java holds. NOT original behaviour: a focus-independent test driver.
    std::filesystem::path testInput_;uint64_t testInputOffset_=0;double nextTestInputPoll_=0;std::string testInputPartial_;bool injecting_=false;uint32_t testSequence_=0;int32_t testAxis_[2]={0,0};int32_t testCursor_[2]={-1,-1};
    void testInputTick(double now);
    void testCommand(const std::string& line);
    void enumerate();
    void onMessage(UINT m,WPARAM w,LPARAM l);
    void poll(InputDevice& d);
    void postEvent(InputDevice& d,const DirectEvent& e);
    void windowEvents();
    void windowRequest(const RecordPtr& r);
    void inputRequest(const RecordPtr& r);
    void post(const RecordPtr& r);
    Microsoft::WRL::ComPtr<IDirectInput8W> input_;
    std::vector<std::unique_ptr<InputDevice>> devices_;
    std::deque<MessageEvent> messages_;
    bool newInputMethod_=false;int32_t messageMask_=0;
    uint64_t windowGuid_=0,windowListener_=0,windowResponder_=0;int32_t windowListenerMask_=0;bool windowRegistered_=false;
    RECT lastWindow_{},lastClient_{};int lastState_=-1;int lastActive_=-1;
};
}
