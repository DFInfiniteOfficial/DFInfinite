#include "mw_app.hpp"
#include "mw_hid.hpp"
#include "mw_window.hpp"
namespace df64::mw {
bool registerJavaNatives(JNIEnv* e,jclass stub,std::vector<std::string>& problems);   // mw_natives.cpp
namespace {
struct LocalRef {JNIEnv* e;jobject o;~LocalRef(){if(o)e->DeleteLocalRef(o);}};
}
bool JavaModule::init(const XmlNode*){return true;}
bool JavaModule::javaFailed(JNIEnv* e,const char* where){
    if(!e->ExceptionCheck())return false;
    const auto text=takeJavaException(e);
    logError("Java::JavaModule",std::string(where)+": "+text);
    if(!app_.config.continueAfterException)app_.requestShutdown(std::string("Java exception in ")+where);
    return true;
}
void JavaModule::nodeIdAssigned(uint32_t){   // 00a5ce20 -> 00a5eca0
    if(attached_)return;
    if(!app_.env){
        // Native-host mode (plain export `run`, JNI_CreateJavaVM 00a61e20 + NativeClassLoader) is not provided: the x64
        // client starts from java.exe (SFMainClient / SFMainStandalone) which supplies the JNIEnv.
        Unimplemented::get().report("module",0,"Java::JavaVM","native-host JVM creation (JNI_CreateJavaVM) not implemented");
        logError("Java::JavaModule","No JNIEnv: start the client through java.exe spenefett.SFMainStandalone/SFMainClient");return;
    }
    attached_=attach(app_.env);
    if(!attached_)app_.requestShutdown("Java attach failed");
}
bool JavaModule::attach(JNIEnv* e){
    env_=e;runThread_=GetCurrentThreadId();   // audit3 L3-19: env_ is only valid on this thread (post() checks it)
    if(e->GetJavaVM(&vm_)!=JNI_OK){logError("Java::JavaModule","GetJavaVM failed");return false;}   // JNIEnv slot +0x36c
    if(!registerNatives(e))return false;
    const auto stats=proxies.bind(e);
    logInfo("Java::JavaModule","proxies: "+std::to_string(stats.bound)+" of "+std::to_string(stats.classes)+" bound, "+std::to_string(stats.missingClasses)+" classes missing, "
        +std::to_string(stats.missingFields)+" fields missing, "+std::to_string(stats.missingCtors)+" without <init>()V");
    for(size_t i=0;i<stats.problems.size() && i<200;++i)logWarn("Java::JavaModule",stats.problems[i]);
    if(stats.missingClasses+stats.missingFields+stats.missingCtors)Unimplemented::get().report("proxy binding",static_cast<uint32_t>(stats.classes-stats.bound),"proxy classes not bound","see sfmiddleware64.log (JAR and catalog must be the same build 1048)");
    return bindExecutionStub(e);
}
bool JavaModule::registerNatives(JNIEnv* e){   // 00a5f760: one RegisterNatives per method on the JavaToNativeStub class
    jclass local=e->FindClass(app_.config.javaToNativeStub.c_str());
    if(!local){takeJavaException(e);logError("Java::JavaModule","JavaToNativeStub class not found: "+app_.config.javaToNativeStub);return false;}
    stubClass_=static_cast<jclass>(e->NewGlobalRef(local));e->DeleteLocalRef(local);
    std::vector<std::string> problems;
    const bool ok=registerJavaNatives(e,stubClass_,problems);
    for(const auto& p:problems)logError("Java::JavaModule",p);
    return ok;
}
bool JavaModule::bindExecutionStub(JNIEnv* e){   // 00a5f300
    jclass local=e->FindClass(app_.config.nativeToJavaStub.c_str());
    if(!local){takeJavaException(e);logError("Java::JavaModule","Couldn't find "+app_.config.nativeToJavaStub);return false;}
    execClass_=static_cast<jclass>(e->NewGlobalRef(local));e->DeleteLocalRef(local);
    jmethodID ctor=e->GetMethodID(execClass_,"<init>","()V");
    mInitialize_=e->GetMethodID(execClass_,"initialize","(IIILjava/lang/String;Lspenefett/util/SFGameTime;JZIIIII)Z");
    mTick_=e->GetMethodID(execClass_,"tick","(Lspenefett/util/SFGameTime;)V");
    mShutdown_=e->GetMethodID(execClass_,"shutdown","(Lspenefett/util/SFGameTime;)V");
    mCanChange_=e->GetMethodID(execClass_,"canChangeState","(I)Z");
    mChange_=e->GetMethodID(execClass_,"changeState","(I)V");
    if(!ctor||!mInitialize_||!mTick_||!mShutdown_||!mCanChange_||!mChange_){takeJavaException(e);logError("Java::JavaModule","SFExecutionStub methods not found");return false;}
    jobject o=e->NewObject(execClass_,ctor);
    if(!o){logError("Java::JavaModule","Couldn't create "+app_.config.nativeToJavaStub+" instance: "+takeJavaException(e));return false;}
    exec_=e->NewGlobalRef(o);e->DeleteLocalRef(o);
    return true;
}
jobject JavaModule::gameTime(JNIEnv* e,const GameClock& c){
    GameTime t;t.frameTime=c.frameTime;t.tickCount=c.tickCount;t.totalTime=c.totalTime;
    return proxies.toJava(e,*valueRecord(t));   // OSTickCount is not a proxy field (stays 0) [I]
}
bool JavaModule::callInitialize(JNIEnv* e){   // 00a68420 -> 00a5d530
    // Argument order from the push sequence at 00a685cc..00a6862d: NodeID, ServerNodeID [I: slot uninitialised in the
    // disassembly], appType, JavaConfigurationFile, SFGameTime, (CharacterID & 0x0fffffff) << 20, HID+0x1ec == 0,
    // HID+0x1e8, HID+0x1e4 (Java hip.idk/idl: width/height [I]), app+0x9c GameID, app+0xa0 WorldID, access level.
    if(app_.type()==11 && !app_.serverNodeId){logError("Java::JavaModule","ServerNodeID not set");return false;}
    LocalRef config{e,e->NewStringUTF(app_.config.javaConfigurationFile.c_str())};
    jobject time=nullptr;
    try{time=gameTime(e,app_.clock);}catch(const std::exception& ex){logError("Java::JavaModule",ex.what());return false;}
    LocalRef timeRef{e,time};
    const jlong guid=static_cast<jlong>(static_cast<uint64_t>(app_.characterId&0x0fffffffu)<<20);
    const SIZE size=app_.window?app_.window->renderSize():SIZE{app_.config.width,app_.config.height};   // render size (the client may be scaled later)
    const jboolean windowed=app_.config.fullScreen?JNI_FALSE:JNI_TRUE;
    const jboolean ok=e->CallBooleanMethod(exec_,mInitialize_,static_cast<jint>(app_.nodeId),static_cast<jint>(app_.serverNodeId),static_cast<jint>(app_.type()),
        static_cast<jstring>(config.o),time,guid,windowed,static_cast<jint>(size.cx),static_cast<jint>(size.cy),jint(0),jint(0),static_cast<jint>(app_.accessLevel));
    if(e->ExceptionCheck()){logError("Java::JavaModule","SFExecutionStub.initialize threw: "+takeJavaException(e));return false;}
    return ok!=JNI_FALSE;
}
bool JavaModule::canChangeState(int s){   // 00a5cfb0
    if(!initialized_){
        if(s==4 && app_.type()==11)return app_.serverNodeId!=0;
        return s<5;
    }
    const jboolean ok=env_->CallBooleanMethod(exec_,mCanChange_,static_cast<jint>(s));
    if(javaFailed(env_,"canChangeState"))return s==7;
    return ok!=JNI_FALSE;
}
void JavaModule::changeState(int s){   // 00a5ce90
    if(!attached_)return;
    if(s==4 && !initialized_){
        if(!callInitialize(env_)){logError("Java::JavaModule","Java initialize failed");app_.requestShutdown("Java initialize failed");return;}
        initialized_=true;return;
    }
    if(!initialized_)return;
    env_->CallVoidMethod(exec_,mChange_,static_cast<jint>(s));
    javaFailed(env_,"changeState");
}
void JavaModule::tick(const GameClock& clock){   // 00a5cc30
    if(!initialized_)return;
    {
        jobject time=nullptr;
        try{time=gameTime(env_,clock);}catch(const std::exception& ex){logError("Java::JavaModule",ex.what());app_.requestShutdown("game time conversion failed");return;}
        LocalRef ref{env_,time};
        env_->CallVoidMethod(exec_,mTick_,time);   // SFExecutionStub.tick calls native cze.shutdown when hIC.a returns false; native cleanup then calls Java shutdown once.
        javaFailed(env_,"tick");
    }
    std::vector<RecordPtr> list;
    {std::lock_guard<std::mutex> lock(mutex_);list.swap(outgoing_);}
    if(!list.empty() && app_.client)app_.client->route(std::move(list));
}
void JavaModule::shutdown(){
    // audit3 L3-19: no post() after shutdown (its global refs would never be released): clear attached_ first.
    {std::lock_guard<std::mutex> lock(mutex_);attached_=false;}
    if(!initialized_ || !env_)return;
    try{
        LocalRef ref{env_,gameTime(env_,app_.clock)};
        env_->CallVoidMethod(exec_,mShutdown_,ref.o);javaFailed(env_,"shutdown");
    }catch(const std::exception& ex){logError("Java::JavaModule",ex.what());}
    initialized_=false;
    std::lock_guard<std::mutex> lock(mutex_);
    for(auto& q:queues_){for(auto o:q)env_->DeleteGlobalRef(o);q.clear();}
    for(auto o:errors_)env_->DeleteGlobalRef(o);errors_.clear();
    logInfo("Java::JavaModule","sent "+std::to_string(sent_)+", conversion failures "+std::to_string(failedConversions_)+", posted "+std::to_string(posted_)+", post failures "+std::to_string(postFailures_));
}
void JavaModule::send(JNIEnv* e,jobjectArray objects,jsize count){   // 00a658f0
    if(!objects)return;
    const jsize n=std::min(count,e->GetArrayLength(objects));
    for(jsize i=0;i<n;++i){
        LocalRef o{e,e->GetObjectArrayElement(objects,i)};
        if(!o.o)continue;
        try{
            auto r=proxies.fromJava(e,o.o);
            std::lock_guard<std::mutex> lock(mutex_);outgoing_.push_back(std::move(r));++sent_;
        }catch(const std::exception& ex){
            ++failedConversions_;
            if(proxies.debugLevel()>0 || failedConversions_<=50)logWarn("Java::JavaModule",std::string("Couldn't load instance data: ")+ex.what());
            {const std::string w=ex.what();const auto colon=w.find(':');Unimplemented::get().report(colon==std::string::npos?std::string("conversion"):"conversion "+w.substr(0,colon),0,"fromJava",w);}
            if(e->ExceptionCheck())takeJavaException(e);
            std::lock_guard<std::mutex> lock(mutex_);errors_.push_back(e->NewGlobalRef(o.o));
        }
    }
}
bool JavaModule::tryConvert(JNIEnv* e,int debug,jobject o){   // 00a66000: dry-run with ProxyDebug = debug, asserts off
    const int old=proxies.debugLevel();const bool asserts=proxies.asserts();proxies.debugLevel(debug);proxies.asserts(false);
    bool ok=true;
    try{(void)proxies.fromJava(e,o);}catch(const std::exception& ex){ok=false;logInfo("Java::JavaModule",std::string("tryConvert returning false: ")+ex.what());if(e->ExceptionCheck())takeJavaException(e);}
    proxies.debugLevel(old);proxies.asserts(asserts);
    return ok;
}
bool JavaModule::post(const Record& r){   // 00a644c0
    if(!initialized_ && !attached_)return false;
    // audit3 L3-19: env_ is the run thread's JNIEnv; a post from any other thread is refused (reported once) instead of
    // using a foreign JNIEnv. All current posters are on the run thread, so this never fires today.
    if(runThread_ && GetCurrentThreadId()!=runThread_){
        bool first=false;{std::lock_guard<std::mutex> lock(mutex_);++postFailures_;first=!wrongThreadReported_;wrongThreadReported_=true;}
        if(first){logError("Java::JavaModule",std::string("post from a non-run thread refused: ")+r.name());Unimplemented::get().report("toJava",r.id,r.name(),"post from a thread other than the run thread");}
        return false;}
    size_t queue=queueRoots.size();
    for(size_t i=0;i<queueRoots.size();++i)if(queueRoots[i]==r.root()){queue=i;break;}
    if(queue==queueRoots.size()){{std::lock_guard<std::mutex> lock(mutex_);++postFailures_;}Unimplemented::get().report("receive queue",r.id,r.name(),"no Java receive queue for root "+std::to_string(r.root()));return false;}
    try{
        jobject o=proxies.toJava(env_,r);
        jobject g=env_->NewGlobalRef(o);env_->DeleteLocalRef(o);
        std::lock_guard<std::mutex> lock(mutex_);queues_[queue].push_back(g);++posted_;
        return true;
    }catch(const std::exception& ex){
        {std::lock_guard<std::mutex> lock(mutex_);++postFailures_;}if(env_->ExceptionCheck())takeJavaException(env_);
        Unimplemented::get().report("toJava",r.id,r.name(),ex.what());return false;
    }
}
jobjectArray JavaModule::receive(JNIEnv* e,size_t queue){   // 00a664e0
    std::vector<jobject> refs;
    {std::lock_guard<std::mutex> lock(mutex_);refs.swap(queues_.at(queue));}
    jclass cls=proxies.classOf(queueRoots[queue]);
    if(!cls){for(auto r:refs)e->DeleteGlobalRef(r);return nullptr;}
    jobjectArray a=e->NewObjectArray(static_cast<jsize>(refs.size()),cls,nullptr);
    if(!a){takeJavaException(e);for(auto r:refs)e->DeleteGlobalRef(r);logError("Java::JavaModule","Couldn't create java array");return nullptr;}
    for(size_t i=0;i<refs.size();++i){e->SetObjectArrayElement(a,static_cast<jsize>(i),refs[i]);e->DeleteGlobalRef(refs[i]);}
    return a;
}
jobjectArray JavaModule::receiveErrors(JNIEnv* e){   // 00a663c0: returns 0 when the list is empty
    std::vector<jobject> refs;
    {std::lock_guard<std::mutex> lock(mutex_);refs.swap(errors_);}
    if(refs.empty())return nullptr;
    LocalRef oc{e,e->FindClass("java/lang/Object")};
    jobjectArray a=e->NewObjectArray(static_cast<jsize>(refs.size()),static_cast<jclass>(oc.o),nullptr);
    if(!a){takeJavaException(e);logError("Java::JavaModule","Couldn't create java array of Object");for(auto r:refs)e->DeleteGlobalRef(r);return nullptr;}
    for(size_t i=0;i<refs.size();++i){e->SetObjectArrayElement(a,static_cast<jsize>(i),refs[i]);e->DeleteGlobalRef(refs[i]);}
    return a;
}
}
