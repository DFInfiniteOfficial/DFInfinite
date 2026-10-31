#include "mw_app.hpp"
#include "mw_profile.hpp"
#include <algorithm>
#include "mw_engine.hpp"
#include "mw_hid.hpp"
#include "mw_net.hpp"
#include "mw_window.hpp"
namespace df64::mw {
namespace {Application* g_application=nullptr;}
Application* application(){return g_application;}
const char* stateName(int s){
    static const char* names[]={"asBoot","asInitialize","asLoadStage1","asLoadStage1Done","asLoadStage2","asLoadStage2Done","asRun","asShutdown"};
    return s>=0 && s<8?names[s]:"asUnknown";
}
Application::Application(int type):type_(type){g_application=this;QueryPerformanceFrequency(&frequency_);QueryPerformanceCounter(&start_);previous_=start_;}
Application::~Application(){
    for(auto it=modules_.rbegin();it!=modules_.rend();++it)(*it)->shutdown();
    // The only window listener is HidManager's (mw_hid.cpp); drop it before the modules go so DestroyWindow and any
    // message during module teardown cannot call into a destroyed HidManager. Module order is unchanged.
    if(window)window->clearListeners();
    modules_.clear();window.reset();
    if(limiterTimer_){CloseHandle(limiterTimer_);limiterTimer_=nullptr;}
    if(g_application==this)g_application=nullptr;
}
void Application::resolveFrameCap(){
    // Default (no MaxFPS / DF64_MAX_FPS): nothing changes and nothing is logged.
    if(config.maxFpsRefresh){
        if(!window||!window->handle())return;   // resolved on the first tick with a window
        HMONITOR monitor=MonitorFromWindow(window->handle(),MONITOR_DEFAULTTONEAREST);MONITORINFOEXW info{};info.cbSize=sizeof(info);DEVMODEW mode{};mode.dmSize=sizeof(mode);
        int hz=0;if(monitor&&GetMonitorInfoW(monitor,&info)&&EnumDisplaySettingsW(info.szDevice,ENUM_CURRENT_SETTINGS,&mode)&&mode.dmDisplayFrequency>1)hz=static_cast<int>(mode.dmDisplayFrequency);
        config.maxFps=hz;
        logInfo("Application",hz>0?"frame cap: refresh rate "+std::to_string(hz)+" Hz (from "+config.maxFpsSource+")":std::string("frame cap: refresh rate unknown; no cap"));
    }else if(config.maxFps>0&&config.maxFpsSource=="DF64_MAX_FPS")logInfo("Application","frame cap: "+std::to_string(config.maxFps)+" FPS (from DF64_MAX_FPS)");
    if(config.maxFps>0)limiterTimer_=CreateWaitableTimerExW(nullptr,nullptr,CREATE_WAITABLE_TIMER_HIGH_RESOLUTION,TIMER_ALL_ACCESS);   // null -> Sleep fallback
    limiterResolved_=true;
}
void Application::requestShutdown(const std::string& why){
    if(!shutdownRequested_)logInfo("Application","shutdown requested: "+why);
    shutdownRequested_=true;target_=app_state::shutdown;
}
void Application::errorExit(const std::string& why){logError("Application","errorExit: "+why);requestShutdown("errorExit");}
bool Application::initialize(){
    // 00a53d10: <binary dir>\client.xml (type 1), \standalone.xml (2), \worldbuilder.xml (3), else <binary name>.xml.
    const auto dir=moduleDirectory();
    std::filesystem::path file=type_==app_type::client?dir/L"client.xml":type_==app_type::standalone?dir/L"standalone.xml":type_==app_type::worldBuilder?dir/L"worldbuilder.xml":dir/L"SFMiddleWare.xml";
    try{config=loadConfig(file);}catch(const std::exception& e){
        try{Log::get().open(portRoot()/L"reports"/L"sfmiddleware64.log");}catch(...){}
        logError("Application",e.what());return false;
    }
    Log::get().open(config.logFile);
    logInfo("Application",std::string("SFMiddleWare64 run(")+std::to_string(type_)+") config "+narrow(file.wstring()));
    logInfo("Application","root "+narrow(portRoot().wstring())+" (from "+portRootSource()+"), data "+narrow(dataRoot().wstring())+", log "+narrow(config.logFile.wstring())
        +", userdata "+narrow(config.userData.wstring())+(loopbackOnly()?", loopback only":""));
    if(type_==app_type::unknown){logError("Application","Don't know application type");return false;}
    if(type_>=app_type::frontend){logError("Application","server application types are not supported by this client DLL (PLAYABLE_DESIGN.md 4.4 of the boundary note)");return false;}
    if(type_==app_type::standalone)accessLevel=0x10;   // 00a52e47
    try{
        DisplayRequest d;d.mode=config.displayMode;d.width=config.width;d.height=config.height;d.refreshHz=config.refreshHz;d.native=config.resolutionNative;d.monitor=config.monitor;d.saveFile=config.displayFile;
        for(const auto& n:config.displayNotes)logWarn("GameWindow",n);
        logInfo("GameWindow","display request: "+d.mode+" "+(d.native?std::string("native"):std::to_string(d.width)+"x"+std::to_string(d.height))+" monitor "+std::to_string(d.monitor)+" (from "+config.displaySource+")");
        window=std::make_unique<GameWindow>(d,config.windowTitle);
        // the render size (UI, swapchain, Unity player, Java's screen size) is the window's client size at start
        const SIZE r=window->renderSize();config.width=r.cx;config.height=r.cy;config.fullScreen=window->displayMode()=="fullscreen";
    }
    catch(const std::exception& e){logError("Application",e.what());return false;}
    // ClientModule ctor 00a35ef0: fixed module set and order.
    auto client_=std::make_unique<ClientModule>(*this);client=client_.get();modules_.push_back(std::move(client_));
    if(type_==app_type::client){   // ConnectionManager + ConnectionEstablisher + RouteManager (one module, mw_net.cpp)
        auto net=std::make_unique<ConnectionManagerModule>(*this);network=net.get();modules_.push_back(std::move(net));
    }
    if(type_==app_type::standalone)Unimplemented::get().report("module",2,"MulticastManager","standalone MulticastManager (sendMCPosUpdates) not built");
    auto hid_=std::make_unique<HidManager>(*this);hid=hid_.get();modules_.push_back(std::move(hid_));
    auto browser_=std::make_unique<BrowserModule>(*this);browser=browser_.get();modules_.push_back(std::move(browser_));
    auto java_=std::make_unique<JavaModule>(*this);java=java_.get();modules_.push_back(std::move(java_));
    auto timer_=std::make_unique<TimerManagerModule>(*this);timer=timer_.get();modules_.push_back(std::move(timer_));
    auto engine_=std::make_unique<ClientEngineModule>(*this);engine=engine_.get();modules_.push_back(std::move(engine_));
    java->proxies.debugLevel(config.proxyDebug);java->proxies.asserts(config.proxyAsserts);
    for(auto& m:modules_){
        if(!m->init(config.module(m->name()))){logError("Application","Could not initialize module '"+m->name()+"'");return false;}
    }
    // 00a544a5 [D]: after the module init loop the target state (+0x154) becomes asInitialize. The boot branch of
    // the driver (00a55e37 -> 00a55f60) copies target into current, so without this the state walks 1 -> 0 -> 1 ...
    target_=app_state::initialize;
    // 00a52510: standalone and worldbuilder assign NodeID 1 at configuration time; client waits for 2008.
    if(type_==app_type::standalone || type_==app_type::worldBuilder)assignNodeId(config.nodeId?config.nodeId:1);
    if(type_!=app_type::client)clockSynced=true;   // [I] no TimeSync source without a server
    return true;
}
void Application::assignNodeId(uint32_t id){
    nodeId=id;logInfo("Application","My NodeID is "+std::to_string(id));
    for(auto& m:modules_)m->nodeIdAssigned(id);
}
bool Application::canChangeState(int s){   // 00a552b0
    bool ok=(s<3)||clockSynced;
    for(auto& m:modules_)ok=m->canChangeState(s)&&ok;
    if(s==2)ok=ok&&state_==1;
    else if(s==4)ok=ok&&state_==3;
    else if(s==6)ok=ok&&state_==5;
    else if(s==7 && !ok && ++shutdownTicks_>100){logWarn("Application","Forcing OK on shutdown state change");ok=true;}
    return ok;
}
void Application::setState(int s){   // 00a55f60
    state_=s;
    for(auto& m:modules_)m->changeState(s);
}
void Application::forceShutdownState(){
    // setState(asShutdown) without canChangeState: every module still gets changeState(7); one that throws there is
    // logged and skipped so the rest still see it and the run loop ends.
    shutdownRequested_=true;target_=app_state::shutdown;state_=app_state::shutdown;
    for(auto& m:modules_){
        try{m->changeState(app_state::shutdown);}
        catch(const std::exception& ex){logError("Application","module '"+m->name()+"' changeState(asShutdown) failed: "+ex.what());}
        catch(...){logError("Application","module '"+m->name()+"' changeState(asShutdown) failed");}
    }
}
void Application::tick(){
    // MaxFPS limiter (app+0x170).
    LARGE_INTEGER now;QueryPerformanceCounter(&now);
    if(!limiterResolved_)resolveFrameCap();
    if(config.maxFps>0){
        const double minFrame=1.0/config.maxFps;
        for(;;){const double dt=double(now.QuadPart-previous_.QuadPart)/double(frequency_.QuadPart);if(dt>=minFrame)break;
            const double left=minFrame-dt;
            if(limiterTimer_&&left>0.0015){LARGE_INTEGER due;due.QuadPart=-static_cast<LONGLONG>((left-0.001)*1e7);   // 100 ns units, relative
                if(SetWaitableTimer(limiterTimer_,&due,0,nullptr,nullptr,FALSE))WaitForSingleObject(limiterTimer_,INFINITE);else Sleep(0);}
            else if(!limiterTimer_)Sleep(left>0.002?static_cast<DWORD>((left-0.001)*1000):0);
            else YieldProcessor();
            QueryPerformanceCounter(&now);}
    }
    clock.frameTime=double(now.QuadPart-previous_.QuadPart)/double(frequency_.QuadPart);
    clock.totalTime=double(now.QuadPart-start_.QuadPart)/double(frequency_.QuadPart);
    // Client mode: once the first TimeSync started the game clock (app+0x1c0), SFGameTime.TotalTime is the synced
    // game time (Frontend connection clock, NETWORK_SPEC.md 7.1), kept monotonic across later adjustments.
    if(network && network->clockSynced()){
        const double t=network->gameTimeSeconds();   // microsecond app clock (00a55560), was whole ms
        syncedTotal_=std::max(syncedTotal_,t);clock.totalTime=syncedTotal_;
    }
    ++clock.tickCount;clock.osTick=GetTickCount();previous_=now;
    PhaseProfile profile("application");
    // audit3 L3-01: a module tick that throws is caught per module (reported once per module), the other modules still
    // tick and the state driver below always runs, so a shutdown request is never starved by a failing module. A
    // module that keeps failing for kMaxFailedTicks consecutive ticks ends the client (module_tick_guard.hpp).
    // N failed ticks in a row: normal shutdown request (the state driver and canChangeState's own forcing); 2N: forced.
    switch(tickGuard_.tick(modules_,clock,
        [](const std::string& name,const std::string& what){
            logError("Application","module '"+name+"' tick failed (reported once, the module keeps ticking): "+what);
            Unimplemented::get().report("module tick",0,name,what);},
        [&profile](const std::string& name){profile.mark(name);})){
    case ModuleTickGuard::Verdict::requestShutdown:logError("Application","module ticks failed "+std::to_string(tickGuard_.consecutive())+" times in a row; shutting down");requestShutdown("module tick failures");break;
    case ModuleTickGuard::Verdict::forceShutdown:logError("Application","module ticks still failing; forcing asShutdown");forceShutdown_=true;break;
    default:break;
    }
    // State driver (00a55560 block 0x00a55cf0..0x00a55e37).
    if(target_==state_ && !shutdownRequested_){
        switch(state_){
        case 1:if(type_<5)target_=2;break;
        case 2:target_=3;break;
        case 3:if(type_<5)target_=4;break;
        case 4:target_=5;break;
        case 5:if(type_<5)target_=6;break;
        default:break;
        }
    }
    if(forceShutdown_){forceShutdown_=false;forceShutdownState();}
    else if(state_<1){if(canChangeState(1))setState(1);}
    else if(target_!=state_){if(canChangeState(target_))setState(target_);}
    ++fpsFrames_;
    if(clock.totalTime-fpsWindowStart_>=30.0){
        logInfo("Application",std::string("State ")+stateName(state_)+", average FPS "+std::to_string(double(fpsFrames_)/(clock.totalTime-fpsWindowStart_)));
        fpsWindowStart_=clock.totalTime;fpsFrames_=0;
    }
}
int Application::run(JNIEnv* e){
    env=e;
    if(!initialize()){Unimplemented::get().dump(portRoot()/L"reports"/L"sfmiddleware64_unimplemented.json");return 1;}
    while(state_!=app_state::shutdown){
        // run() never returns to Java, so every frame gets its own JNI local frame (no local-reference growth).
        const bool frame=env && env->PushLocalFrame(512)==JNI_OK;
        // Module failures are handled inside tick(); what still reaches here (limiter, state driver, changeState) asks for
        // shutdown, and once that keeps failing the state is forced to asShutdown so the loop ends (audit3 L3-01).
        bool failed=false;
        try{tick();}
        catch(const std::exception& ex){failed=true;logError("Application",std::string("tick failed: ")+ex.what());requestShutdown("tick exception");}
        catch(...){failed=true;logError("Application","tick failed: unknown exception");requestShutdown("tick exception");}
        if(failed){if(++runFailures_>=kMaxFailedTicks){logError("Application","tick keeps failing; forcing asShutdown");forceShutdownState();}}
        else runFailures_=0;
        if(frame)env->PopLocalFrame(nullptr);
        if(window && !IsWindow(window->handle()))requestShutdown("window destroyed");
    }
    logInfo("Application","asShutdown reached");
    Unimplemented::get().dump(portRoot()/L"reports"/L"sfmiddleware64_unimplemented.json");
    return 0;
}
// ---------------- ClientModule ----------------
bool ClientModule::canChangeState(int s){return s==2?nodeIdSeen_:true;}
void ClientModule::changeState(int s){
    static const char* status[8]={"","Connecting","Initializing engine","","Initializing gamelogic","","",""};
    logInfo("ClientModule",std::string("state ")+stateName(s)+(status[s&7][0]?std::string(" - ")+status[s&7]:std::string()));
    if(s==7)logInfo("ClientModule","Exiting");
}
void ClientModule::route(std::vector<RecordPtr>&& list){   // 00a36d90
    std::vector<RecordPtr> engine;std::vector<RecordPtr> keep;
    for(auto& r:list){
        const auto root=r->root();
        if(root==roots::message || root==roots::middlewareMessage){
            if(root==roots::middlewareMessage && r->id==0x1e5){
                if(app_.characterId==0 && app_.type()!=app_type::client)Unimplemented::get().report("router",0x1e5,r->name(),"00a36cd0 (lobby character selection without CharacterID) not recovered");
            }else if(root==roots::middlewareMessage && r->id==0x1b8){
                Unimplemented::get().report("router",0x1b8,r->name(),"internal packet handler of htd (packet -> local handler) not recovered");continue;
            }
            if(app_.type()==app_type::client){++routedNetwork_;if(app_.network)app_.network->send(r);continue;}
            const uint64_t dst=r->desc->headerCount==2?r->header[1]:0;
            if(static_cast<int16_t>(dst>>48)==-7){++localHandled_;Unimplemented::get().report("router",r->id,r->name(),"destination node 0xfff9 local handler not recovered");continue;}
            if(app_.config.standaloneLoopback){++looped_;if(app_.java)app_.java->post(*r);}
            else logInfo("ClientModule",std::string("Not sending ")+r->name());
            continue;
        }
        if(root==roots::windowRequest || root==roots::inputRequest){++hid_;
            // A malformed request is logged and dropped; it must not end JavaModule::tick and lose the rest of the list.
            if(app_.hid){try{app_.hid->request(r);}catch(const std::exception& e){logError("ClientModule",std::string("HID request ")+r->name()+" dropped: "+e.what());}}
            continue;}
        ++engine_;engine.push_back(std::move(r));
    }
    if(!engine.empty() && app_.engine)app_.engine->enqueue(std::move(engine));
}
}
