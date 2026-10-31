#pragma once
#include "../loading_screen_state.hpp"
// SFMiddleWare64 application shell (PLAYABLE_DESIGN.md section 0/1, chunk A). Structure of the original
// Client::ClientApplication (root 00a34f90):
//   Modules::Application   ctor 00a51740 (mode -> +0x14c), init 00a53d10, tick/state driver 00a55560,
//                          canChangeState 00a552b0, set state 00a55f60, NodeID assignment 00a54df0
//   Client::ClientModule   ctor 00a35ef0 creates, in order: [type 1: ConnectionManager, ConnectionEstablisher,
//                          RouteManager] [type 2: MulticastManager] HIDManager, Browser, Java, TimerManager,
//                          ClientEngine. Outbound router 00a36d90.
//   Java::JavaModule       init 00a5eca0 (GetJavaVM / RegisterNatives 00a5f760 / proxies 00ab4cc0 / stub 00a5f300),
//                          tick 00a5cc30, canChangeState 00a5cfb0, changeState 00a5ce90, initialize 00a68420
// ConnectionManager/Establisher/RouteManager: mw_net.cpp (chunk E). Not built (reported through Unimplemented):
// MulticastManager (standalone sendMCPosUpdates). The browser host: mw_browser.cpp (2026-10-28).
#include "mw_core.hpp"
#include "mw_browser.hpp"
#include "module_tick_guard.hpp"
#include "proxy_jni.hpp"
#include <array>
#include <deque>
#include <functional>
namespace df64::mw {
class Application;
class GameWindow;
struct GameClock {double frameTime=0,totalTime=0;int32_t tickCount=0;uint32_t osTick=0;};
namespace app_state {constexpr int boot=0,initialize=1,loadStage1=2,loadStage1Done=3,loadStage2=4,loadStage2Done=5,run=6,shutdown=7;}
namespace app_type {constexpr int unknown=0,client=1,standalone=2,worldBuilder=3,adminClient=4,frontend=5;}
const char* stateName(int s);

class Module {
protected:
    Application& app_;std::string name_;
public:
    Module(Application& app,std::string name):app_(app),name_(std::move(name)){}
    virtual ~Module()=default;
    const std::string& name()const{return name_;}
    virtual bool init(const XmlNode*){return true;}
    virtual void nodeIdAssigned(uint32_t){}           // module vtbl slot 1 (00a54df0 calls it on every module)
    virtual bool canChangeState(int){return true;}    // slot 6
    virtual void changeState(int){}                   // slot 5
    virtual void tick(const GameClock&){}
    virtual void shutdown(){}
};

// ---------------- Java::JavaModule (the JNI bridge, global DAT_0198bc60) ----------------
class JavaModule final : public Module {
public:
    static constexpr std::array<uint16_t,8> queueRoots{0x188,0xc0,0x465,0xba,0x124,0x214,0x10,0x40};
    ProxyJni proxies;
    JavaModule(Application& app):Module(app,"Java"){}
    bool init(const XmlNode* config)override;
    void nodeIdAssigned(uint32_t)override;
    bool canChangeState(int s)override;
    void changeState(int s)override;
    void tick(const GameClock& clock)override;
    void shutdown()override;
    // JNI entry points (natives). All run on the thread that called run().
    void send(JNIEnv* e,jobjectArray objects,jsize count);
    bool hasProxy(JNIEnv* e,jobject o){return proxies.idOf(e,o)!=0xffff;}
    bool tryConvert(JNIEnv* e,int debug,jobject o);
    jobjectArray receive(JNIEnv* e,size_t queue);
    jobjectArray receiveErrors(JNIEnv* e);
    // 00a644c0: native proxy -> Java object (global ref) into the receive queue of its root.
    bool post(const Record& r);
    bool attached()const{return attached_;}
    bool javaInitialized()const{return initialized_;}
    JNIEnv* env()const{return env_;}
    jobject gameTime(JNIEnv* e,const GameClock& c);
    size_t outgoingQueued(){std::lock_guard<std::mutex> l(mutex_);return outgoing_.size();}
private:
    bool attach(JNIEnv* e);
    bool registerNatives(JNIEnv* e);
    bool bindExecutionStub(JNIEnv* e);
    bool callInitialize(JNIEnv* e);
    bool javaFailed(JNIEnv* e,const char* where);
    JNIEnv* env_=nullptr;JavaVM* vm_=nullptr;bool attached_=false,initialized_=false;
    jclass stubClass_=nullptr,execClass_=nullptr;jobject exec_=nullptr;
    jmethodID mInitialize_=nullptr,mTick_=nullptr,mShutdown_=nullptr,mCanChange_=nullptr,mChange_=nullptr;
    std::mutex mutex_;
    std::vector<RecordPtr> outgoing_;          // bridge+0x12c
    std::vector<jobject> errors_;              // bridge+0x144: objects that failed conversion (global refs) [I]
    std::array<std::vector<jobject>,8> queues_;// bridge+0x14c + 0xc*i
    uint64_t sent_=0,failedConversions_=0,posted_=0,postFailures_=0;
    DWORD runThread_=0;bool wrongThreadReported_=false;   // audit3 L3-19 (attach thread; post() refuses others)
};

// ---------------- Client::ClientModule (outbound router 00a36d90) ----------------
class ClientModule final : public Module {
    uint64_t routedNetwork_=0,looped_=0,localHandled_=0,engine_=0,hid_=0;
public:
    ClientModule(Application& app):Module(app,"ClientModule"){}
    bool canChangeState(int s)override;     // 00a36cb0: s==2 needs the NodeID hook flag (+0x71)
    void nodeIdAssigned(uint32_t)override{nodeIdSeen_=true;}
    void changeState(int s)override;        // 00a36bc0: status text through the native-host callback
    void route(std::vector<RecordPtr>&& list);
private:
    bool nodeIdSeen_=false;
};

class TimerManagerModule final : public Module {public:TimerManagerModule(Application& app):Module(app,"TimerManager"){}};
// [2026-10-28] Browser::WebBrowserManager: the SFBrowser.exe host (mw_browser.cpp); tick = 00eb5c00 (per-browser frame).
class BrowserModule final : public Module {public:BrowserModule(Application& app):Module(app,"Browser"){browser::attachUi();}
    void tick(const GameClock&)override{browser::pump();}
    void shutdown()override{browser::shutdownAll();}};
class HidManager;
class ClientEngineModule;
class ConnectionManagerModule;

// ---------------- Modules::Application ----------------
class Application {
public:
    explicit Application(int type);
    ~Application();
    int type()const{return type_;}
    int state()const{return state_;}
    Config config;
    uint32_t nodeId=0,serverNodeId=0,characterId=0;   // +0x158, +0xb0, +0xb4
    int accessLevel=0;                                 // +0xbc (standalone 0x10 = ADMIN)
    bool clockSynced=false;                            // +0x1c0
    GameClock clock;
    JNIEnv* env=nullptr;                               // supplied by SFJNStub.run (JavaModule uses GetJavaVM)
    ClientModule* client=nullptr;HidManager* hid=nullptr;BrowserModule* browser=nullptr;JavaModule* java=nullptr;
    TimerManagerModule* timer=nullptr;ClientEngineModule* engine=nullptr;
    ConnectionManagerModule* network=nullptr;          // client mode only (chunk E, mw_net.cpp)
    std::unique_ptr<GameWindow> window;
    // Returns the process exit code; the JNI export then calls ExitProcess like the original root 00a34f90.
    int run(JNIEnv* e);
    void requestShutdown(const std::string& why);
    void errorExit(const std::string& why);
    bool shuttingDown()const{return shutdownRequested_;}
    void loadScreenVisible(bool v){loading_.set(v);}
    bool loadScreenVisible()const{return loading_.visible();}
    bool firstLoadFast()const{return loading_.fastLoading();}
    void assignNodeId(uint32_t id);                    // 00a54df0 (standalone at config time, client on 2008)
    bool canChangeState(int s);                        // 00a552b0 (also answers 2004 StateChangeQuery)
private:
    bool initialize();
    void tick();
    void setState(int s);
    int type_;int state_=app_state::boot,target_=app_state::boot;
    bool shutdownRequested_=false;LoadingScreenState loading_;int shutdownTicks_=0;
    std::vector<std::unique_ptr<Module>> modules_;
    LARGE_INTEGER frequency_{},start_{},previous_{};
    double fpsWindowStart_=0;uint64_t fpsFrames_=0;double syncedTotal_=0;
    // Frame cap (MaxFPS / DF64_MAX_FPS, "refresh" resolved once the window exists). A high-resolution waitable timer
    // sleeps to just before the deadline, the rest is a short spin (the old Sleep path overslept by up to a timer tick).
    bool limiterResolved_=false;HANDLE limiterTimer_=nullptr;
    void resolveFrameCap();
    // audit3 L3-01: per-module tick failures (reported once per module) and the consecutive-failure shutdown escape.
    static constexpr uint32_t kMaxFailedTicks=300;
    ModuleTickGuard tickGuard_{kMaxFailedTicks};uint32_t runFailures_=0;bool forceShutdown_=false;
    void forceShutdownState();
};
Application* application();
}
