// SFJNStub natives of the x64 SFMiddleWare.dll. The original registers 71 methods one RegisterNatives call each
// (00a5f760; the "64" in older notes undercounts: 71 FUN_00a6ac90 calls) and exports run (00a69180). initialize,
// tick and getNodeInfoObjects are declared in Java but never bound (legacy SFClient.dll path) and stay unbound.
#include "ocean_state.hpp"
#include <set>
#include "mw_app.hpp"
#include "mw_browser.hpp"
#include "mw_profile.hpp"
#include "mw_engine.hpp"
#include "mw_hid.hpp"
#include "mw_window.hpp"
#include "unity_mirror.hpp"
#include "ui_integration.hpp"
#include "../asset_io.hpp"
#include "../resource_catalog.hpp"
#include <psapi.h>
#include <atomic>
#include <sys/stat.h>
namespace df64::mw {
namespace {
struct LocalRef {JNIEnv* e;jobject o;~LocalRef(){if(o)e->DeleteLocalRef(o);}};
Application* app(){return application();}
std::string utf(JNIEnv* e,jstring s){
    if(!s)return {};
    const char* u=e->GetStringUTFChars(s,nullptr);if(!u)return {};
    std::string out(u,static_cast<size_t>(e->GetStringUTFLength(s)));e->ReleaseStringUTFChars(s,u);return out;
}
void throwJava(JNIEnv* e,const char* cls,const std::string& message){
    if(e->ExceptionCheck())return;
    jclass c=e->FindClass(cls);if(c){e->ThrowNew(c,message.c_str());e->DeleteLocalRef(c);}
}
template<class T,class F> T guarded(JNIEnv* e,T failure,F f){
    try{return f();}
    catch(const std::bad_alloc&){throwJava(e,"java/lang/OutOfMemoryError","native allocation failed");}
    catch(const std::exception& ex){logError("SFJNStub",ex.what());throwJava(e,"java/lang/RuntimeException",ex.what());}
    return failure;
}
// ---------------- files (FileManager 00a97xxx; archive dfdata replaced by the unpacked copy + archive index) ----------------
ResourceCatalog& catalog(){static ResourceCatalog c(readAsset(portRoot()/L"out/assets/archive_index.raw"));return c;}
std::filesystem::path dataPath(const std::string& name){
    const auto normalized=ResourceCatalog::normalizeName(name);
    // Private overlay (rebuild64\config\dfdata_overlay): files the port adds under NEW names, such as the private client
    // configuration configuration_client_df64private.xml (no live endpoint). The copied data stays unmodified; the
    // overlay never holds a file of the copied data, so standalone runs read exactly what they read before.
    if(normalized.rfind("xml-files/config/",0)==0){
        static const auto overlay=portRoot()/L"config"/L"dfdata_overlay";
        std::error_code ec;
        const auto o=std::filesystem::weakly_canonical(overlay/std::filesystem::u8path(normalized),ec);
        const auto rel=o.lexically_relative(std::filesystem::weakly_canonical(overlay,ec));
        if(!ec && !rel.empty() && *rel.begin()!=L".." && std::filesystem::is_regular_file(o,ec)){
            static std::mutex m;static std::set<std::string> seen;
            {std::lock_guard<std::mutex> l(m);if(seen.insert(normalized).second)logInfo("SFJNStub","private overlay file: "+narrow(o.wstring()));}
            return o;
        }
    }
    const auto root=std::filesystem::canonical(dataRoot());
    const auto p=std::filesystem::weakly_canonical(root/std::filesystem::u8path(normalized));
    const auto rel=p.lexically_relative(root);
    if(rel.empty() || *rel.begin()==L"..")throw std::runtime_error("resource path escapes the copied data root");
    return p;
}
std::filesystem::path userPath(const std::string& name){
    // read/writeConfigurationFile: private store (rebuild64\userdata) instead of the user profile.
    const auto base=app()?app()->config.userData:portRoot()/L"userdata";
    std::filesystem::create_directories(base);
    const auto p=std::filesystem::weakly_canonical(base/std::filesystem::u8path(name));
    const auto rel=p.lexically_relative(std::filesystem::weakly_canonical(base));
    if(rel.empty() || *rel.begin()==L".." || name.find(':')!=std::string::npos)throw std::runtime_error("configuration file name escapes the private store");
    return p;
}
jbyteArray bytes(JNIEnv* e,const std::vector<uint8_t>& b){
    jbyteArray a=e->NewByteArray(static_cast<jsize>(b.size()));
    if(a && !b.empty())e->SetByteArrayRegion(a,0,static_cast<jsize>(b.size()),reinterpret_cast<const jbyte*>(b.data()));
    return a;
}
// ---------------- instance natives ----------------
// Round 2 (Unity mirror): the mirror_life Java bridge (DfMirrorLife, DF64_UNITY_MIRROR=1 only) reports life states on its own
// channel; they go to the mirror and are never written to the log. Every other channel is unchanged.
void JNICALL n_log(JNIEnv* e,jobject,jint level,jstring channel,jstring text){auto c=utf(e,channel);
    if(c==unity_mirror::kLifeChannel){unity_mirror::reportLifeText(utf(e,text));return;}
    if(c=="DF64Ocean"){const auto t=utf(e,text);Log::get().write(level,c,t+" -> "+ocean::applyServerLine(t));return;}   // modern ocean: the server's [ocean] line (DfUiOcean)
    Log::get().write(level,c,utf(e,text));}
jobjectArray JNICALL n_recvErrorObjects(JNIEnv* e,jobject){return app()&&app()->java?app()->java->receiveErrors(e):nullptr;}
jobjectArray recvQueue(JNIEnv* e,size_t q){return app()&&app()->java?app()->java->receive(e,q):nullptr;}
jobjectArray JNICALL n_recvMessages(JNIEnv* e,jobject){return recvQueue(e,0);}
jobjectArray JNICALL n_recvResponses(JNIEnv* e,jobject){return recvQueue(e,1);}
jobjectArray JNICALL n_recvAIResponses(JNIEnv* e,jobject){return recvQueue(e,2);}
jobjectArray JNICALL n_recvResourceResponses(JNIEnv* e,jobject){return recvQueue(e,3);}
jobjectArray JNICALL n_recvRenderResponses(JNIEnv* e,jobject){return recvQueue(e,4);}
jobjectArray JNICALL n_recvInputResponses(JNIEnv* e,jobject){return recvQueue(e,5);}
jobjectArray JNICALL n_recvWindowResponses(JNIEnv* e,jobject){return recvQueue(e,6);}
jobjectArray JNICALL n_recvMiddlewareMessages(JNIEnv* e,jobject){return recvQueue(e,7);}
jboolean JNICALL n_tryConvert(JNIEnv* e,jobject,jint debug,jobject o){return app()&&app()->java&&o&&app()->java->tryConvert(e,debug,o)?JNI_TRUE:JNI_FALSE;}
void JNICALL n_setLoadScreenVisible(JNIEnv*,jobject,jboolean v){if(app()){app()->loadScreenVisible(v!=JNI_FALSE);if(PhaseProfile::enabled())logInfo("LoadingScreen","visible "+std::to_string(app()->loadScreenVisible())+" first_fast "+std::to_string(app()->firstLoadFast()));}}   //00a5df80 original first-show acceleration
void JNICALL n_shutdown(JNIEnv*,jobject){if(app())app()->requestShutdown("SFJNStub.shutdown");}
void JNICALL n_errorExit(JNIEnv* e,jobject,jstring s){if(app())app()->errorExit(utf(e,s));}
jboolean JNICALL n_hasProxy(JNIEnv* e,jobject,jobject o){return app()&&app()->java&&o&&app()->java->hasProxy(e,o)?JNI_TRUE:JNI_FALSE;}
void JNICALL n_send(JNIEnv* e,jobject,jobjectArray a){if(app()&&app()->java&&a)app()->java->send(e,a,e->GetArrayLength(a));}
void JNICALL n_sendCount(JNIEnv* e,jobject,jobjectArray a,jint n){if(app()&&app()->java&&a)app()->java->send(e,a,n);}
jboolean JNICALL n_fileExists(JNIEnv* e,jobject,jstring s){
    if(!s)return JNI_FALSE;
    return guarded<jboolean>(e,JNI_FALSE,[&]()->jboolean{std::error_code ec;return std::filesystem::is_regular_file(dataPath(utf(e,s)),ec)?JNI_TRUE:JNI_FALSE;});
}
jbyteArray JNICALL n_readFile(JNIEnv* e,jobject,jstring s){
    if(!s)return nullptr;
    return guarded<jbyteArray>(e,nullptr,[&]()->jbyteArray{const auto p=dataPath(utf(e,s));std::error_code ec;if(!std::filesystem::is_regular_file(p,ec))return nullptr;return bytes(e,readAsset(p));});
}
jbyteArray JNICALL n_readConfigurationFile(JNIEnv* e,jobject,jstring s){
    if(!s)return nullptr;
    return guarded<jbyteArray>(e,nullptr,[&]()->jbyteArray{const auto p=userPath(utf(e,s));std::error_code ec;if(!std::filesystem::is_regular_file(p,ec))return nullptr;return bytes(e,readAsset(p));});
}
jboolean JNICALL n_writeConfigurationFile(JNIEnv* e,jobject,jstring s,jboolean append,jbyteArray data){
    if(!s||!data)return JNI_FALSE;
    return guarded<jboolean>(e,JNI_FALSE,[&]()->jboolean{
        const auto p=userPath(utf(e,s));std::filesystem::create_directories(p.parent_path());
        const jsize n=e->GetArrayLength(data);std::vector<jbyte> b(static_cast<size_t>(n));if(n)e->GetByteArrayRegion(data,0,n,b.data());
        std::ofstream o(p,std::ios::binary|(append?std::ios::app:std::ios::trunc));   // boolean = append [I]
        if(!o)return JNI_FALSE;o.write(reinterpret_cast<const char*>(b.data()),static_cast<std::streamsize>(b.size()));return o?JNI_TRUE:JNI_FALSE;});
}
jint JNICALL n_getFileTime(JNIEnv* e,jobject,jstring s){
    if(!s)return 0;
    return guarded<jint>(e,0,[&]()->jint{const auto p=dataPath(utf(e,s));struct _stat64 st{};if(_wstat64(p.c_str(),&st)!=0)return 0;return static_cast<jint>(st.st_mtime);});   // seconds [I]
}
jint JNICALL n_fileNameToID(JNIEnv* e,jobject,jstring s){
    if(!s)return -1;
    return guarded<jint>(e,-1,[&]()->jint{const auto* r=catalog().byName(ResourceCatalog::normalizeName(utf(e,s)));return r?static_cast<jint>(r->id):-1;});
}
jstring JNICALL n_idToFileName(JNIEnv* e,jobject,jint id){
    return guarded<jstring>(e,nullptr,[&]()->jstring{const auto* r=catalog().byId(static_cast<uint32_t>(id));if(!r)return nullptr;return e->NewStringUTF(r->name.c_str());});
}
// ---------------- static natives ----------------
void JNICALL n_sendPosUpdates(JNIEnv*,jclass,jlong,jint,jintArray,jintArray,jint,jlongArray,jbooleanArray,jintArray,jintArray,jintArray,jintArray,jintArray,jfloatArray,jfloatArray,jfloatArray,jfloatArray){
    Unimplemented::get().report("native",0,"sendPosUpdates","bulk position path (00a64ee0) not implemented");
}
void JNICALL n_sendMCPosUpdates(JNIEnv*,jclass,jlong,jint,jlongArray,jbooleanArray,jintArray,jintArray,jintArray,jintArray,jintArray,jfloatArray,jfloatArray,jfloatArray,jfloatArray){
    Unimplemented::get().report("native",0,"sendMCPosUpdates","MulticastManager (00a64790) not implemented");
}
void JNICALL n_setLogRequiredLevel(JNIEnv*,jclass,jint l){Log::get().requiredLevel(l);}
void JNICALL n_setProxyDebugLevel(JNIEnv*,jclass,jint l){if(app()&&app()->java)app()->java->proxies.debugLevel(l);}
void JNICALL n_setProxyAsserts(JNIEnv*,jclass,jboolean b){if(app()&&app()->java)app()->java->proxies.asserts(b!=JNI_FALSE);}
void JNICALL n_setLoginRequirement(JNIEnv*,jclass,jint l){Unimplemented::get().report("native",static_cast<uint32_t>(l),"setLoginRequirement","server-side login requirement (00a65dd0)");}
void JNICALL n_disconnectClients(JNIEnv*,jclass,jstring){Unimplemented::get().report("native",0,"disconnectClients","admin command forwarded to the server (00a65ed0)");}
void JNICALL n_showOpenFiles(JNIEnv*,jclass){logInfo("SFJNStub","showOpenFiles: the port keeps no open archive handles");}
void JNICALL n_printMemoryStats(JNIEnv*,jclass){
    PROCESS_MEMORY_COUNTERS pmc{};if(GetProcessMemoryInfo(GetCurrentProcess(),&pmc,sizeof(pmc)))
        logInfo("SFJNStub","working set "+std::to_string(pmc.WorkingSetSize>>20)+" MB, peak "+std::to_string(pmc.PeakWorkingSetSize>>20)+" MB");
}
void JNICALL n_setTimeSource(JNIEnv* e,jclass,jstring s){Unimplemented::get().report("native",0,"setTimeSource","Utils::Clock selection (00a65f90) not implemented: "+utf(e,s));}
void JNICALL n_setTimeDriftRate(JNIEnv*,jclass,jint r){Unimplemented::get().report("native",static_cast<uint32_t>(r),"setTimeDriftRate","clock skew (00a59b80) not implemented");}
std::atomic<int> g_otherThreadPriority{0};
jboolean JNICALL n_setThreadPriority(JNIEnv*,jclass,jint which,jint level){   // 00a5dfc0 [D]
    static const int map[7]={THREAD_PRIORITY_IDLE,THREAD_PRIORITY_LOWEST,THREAD_PRIORITY_BELOW_NORMAL,THREAD_PRIORITY_NORMAL,THREAD_PRIORITY_ABOVE_NORMAL,THREAD_PRIORITY_HIGHEST,THREAD_PRIORITY_TIME_CRITICAL};
    if(level<0 || level>6)return JNI_FALSE;
    if(which==1)return SetThreadPriority(GetCurrentThread(),map[level])?JNI_TRUE:JNI_FALSE;
    if(which==2){g_otherThreadPriority=map[level];return JNI_TRUE;}   // global 0169d24c (reader not traced)
    return JNI_FALSE;
}
// [2026-10-28] Browser: SFBrowser.exe out of process, shared SFBrowserBuffer drawn by the SF2DSpriteDC (mw_browser.cpp).
std::wstring wstr(JNIEnv* e,jstring s){
    if(!s)return {};
    const jchar* c=e->GetStringChars(s,nullptr);if(!c)return {};
    std::wstring w(reinterpret_cast<const wchar_t*>(c),static_cast<size_t>(e->GetStringLength(s)));e->ReleaseStringChars(s,c);return w;
}
jlong JNICALL n_browserCreate(JNIEnv*,jclass){return browser::create();}
jstring JNICALL n_browserGetStatusText(JNIEnv* e,jclass,jlong h){const auto s=browser::statusText(h);return e->NewString(reinterpret_cast<const jchar*>(s.c_str()),static_cast<jsize>(s.size()));}
void JNICALL n_browserDelete(JNIEnv*,jclass,jlong h){browser::destroy(h);}
jlong JNICALL n_browserGetDocumentSize(JNIEnv*,jclass,jlong h){return browser::documentSize(h);}
void JNICALL n_browserSetViewport(JNIEnv*,jclass,jlong h,jint x,jint y,jint w,jint hgt){browser::setViewport(h,x,y,w,hgt);}
void JNICALL n_browserNavigate(JNIEnv* e,jclass,jlong h,jstring url){browser::navigate(h,wstr(e,url));}
void JNICALL n_browserSynthesizeMessage(JNIEnv*,jclass,jlong h,jint msg,jint wp,jint lp){browser::message(h,msg,wp,lp);}
jint JNICALL n_browserGetCursorType(JNIEnv*,jclass,jlong h){return browser::cursorType(h);}
jstring JNICALL n_startUtils(JNIEnv*,jclass){Unimplemented::get().report("native",0,"startUtils","helper utilities (00a69540) not implemented");return nullptr;}
jstring JNICALL n_stopUtils(JNIEnv*,jclass){Unimplemented::get().report("native",0,"stopUtils","helper utilities (00a69270) not implemented");return nullptr;}
// Input (new GUI path).
HidManager* hid(){return app()?app()->hid:nullptr;}
GameWindow* win(){return app()?app()->window.get():nullptr;}
jint JNICALL n_getInputDeviceCount(JNIEnv*,jclass){return hid()?hid()->deviceCount():0;}
jlong JNICALL n_getInputDeviceGUID(JNIEnv*,jclass,jint i){return hid()?static_cast<jlong>(hid()->deviceGuid(i)):0;}
jobject JNICALL n_getInputDeviceInfo(JNIEnv* e,jclass,jlong g){
    return guarded<jobject>(e,nullptr,[&]()->jobject{auto* d=hid()?hid()->device(static_cast<uint64_t>(g)):nullptr;if(!d)return nullptr;return app()->java->proxies.toJava(e,*hid()->deviceInfo(*d));});
}
jint JNICALL n_getInputDeviceObjectCount(JNIEnv*,jclass,jlong g){auto* d=hid()?hid()->device(static_cast<uint64_t>(g)):nullptr;return d?static_cast<jint>(d->objects.size()):0;}
jobject JNICALL n_getInputDeviceObject(JNIEnv* e,jclass,jlong g,jint i){
    return guarded<jobject>(e,nullptr,[&]()->jobject{auto* d=hid()?hid()->device(static_cast<uint64_t>(g)):nullptr;if(!d||i<0||static_cast<size_t>(i)>=d->objects.size())return nullptr;
        return app()->java->proxies.toJava(e,*hid()->deviceObject(*d,static_cast<size_t>(i)));});
}
jobject newGuid(JNIEnv* e,uint64_t g){return app()->java->proxies.toJava(e,*valueRecord(g));}
jobjectArray JNICALL n_readDirectInputEvents(JNIEnv* e,jclass,jlong g){
    return guarded<jobjectArray>(e,nullptr,[&]()->jobjectArray{
        if(!hid())return nullptr;const auto events=hid()->takeDirect(static_cast<uint64_t>(g));
        LocalRef base{e,e->FindClass("spenefett/hid/input/util/SFInputEvent")};LocalRef cls{e,e->FindClass("spenefett/hid/input/util/SFDirectInputEvent")};
        if(!base.o||!cls.o)throw std::runtime_error("SFDirectInputEvent class not found");
        const auto c=static_cast<jclass>(cls.o);jmethodID ctor=e->GetMethodID(c,"<init>","()V");
        jfieldID dg=e->GetFieldID(c,"DeviceGUID","Lspenefett/util/SFGUID;"),ty=e->GetFieldID(c,"Type","I"),ts=e->GetFieldID(c,"TimeStamp","I"),
            oi=e->GetFieldID(c,"DeviceObjectIndex","I"),va=e->GetFieldID(c,"Value","I"),sq=e->GetFieldID(c,"Sequence","I");
        if(!ctor||!dg||!ty||!ts||!oi||!va||!sq)throw std::runtime_error("SFDirectInputEvent fields not found");
        jobjectArray a=e->NewObjectArray(static_cast<jsize>(events.size()),static_cast<jclass>(base.o),nullptr);
        if(!a)throw std::runtime_error("NewObjectArray failed");   // the OutOfMemoryError stays pending for Java
        for(size_t i=0;i<events.size();++i){
            LocalRef o{e,e->NewObject(c,ctor)};if(!o.o)throw std::runtime_error("NewObject failed");LocalRef guid{e,newGuid(e,static_cast<uint64_t>(g))};
            e->SetObjectField(o.o,dg,guid.o);e->SetIntField(o.o,ty,events[i].type);e->SetIntField(o.o,ts,static_cast<jint>(events[i].timeStamp));
            e->SetIntField(o.o,oi,events[i].objectIndex);e->SetIntField(o.o,va,events[i].value);e->SetIntField(o.o,sq,events[i].sequence);
            e->SetObjectArrayElement(a,static_cast<jsize>(i),o.o);
        }
        return a;});
}
jobjectArray JNICALL n_readMessageInputEvents(JNIEnv* e,jclass){
    return guarded<jobjectArray>(e,nullptr,[&]()->jobjectArray{
        if(!hid())return nullptr;const auto events=hid()->takeMessages();
        uint64_t device=0;for(int i=0;i<hid()->deviceCount();++i){auto* d=hid()->device(hid()->deviceGuid(i));if(d&&d->messages)device=d->guid;}
        LocalRef base{e,e->FindClass("spenefett/hid/input/util/SFInputEvent")};LocalRef cls{e,e->FindClass("spenefett/hid/input/util/SFMessageInputEvent")};
        if(!base.o||!cls.o)throw std::runtime_error("SFMessageInputEvent class not found");
        const auto c=static_cast<jclass>(cls.o);jmethodID ctor=e->GetMethodID(c,"<init>","()V");
        jfieldID dg=e->GetFieldID(c,"DeviceGUID","Lspenefett/util/SFGUID;"),ty=e->GetFieldID(c,"Type","I"),ts=e->GetFieldID(c,"TimeStamp","I"),
            ms=e->GetFieldID(c,"Message","I"),wp=e->GetFieldID(c,"WParam","I"),lp=e->GetFieldID(c,"LParam","I"),x=e->GetFieldID(c,"X","I"),y=e->GetFieldID(c,"Y","I");
        if(!ctor||!dg||!ty||!ts||!ms||!wp||!lp||!x||!y)throw std::runtime_error("SFMessageInputEvent fields not found");
        jobjectArray a=e->NewObjectArray(static_cast<jsize>(events.size()),static_cast<jclass>(base.o),nullptr);
        if(!a)throw std::runtime_error("NewObjectArray failed");   // the OutOfMemoryError stays pending for Java
        for(size_t i=0;i<events.size();++i){
            const auto& m=events[i];LocalRef o{e,e->NewObject(c,ctor)};if(!o.o)throw std::runtime_error("NewObject failed");LocalRef guid{e,newGuid(e,device)};
            e->SetObjectField(o.o,dg,guid.o);e->SetIntField(o.o,ty,7);e->SetIntField(o.o,ts,static_cast<jint>(m.timeStamp));
            e->SetIntField(o.o,ms,static_cast<jint>(m.message));e->SetIntField(o.o,wp,static_cast<jint>(m.wParam));e->SetIntField(o.o,lp,static_cast<jint>(m.lParam));
            e->SetIntField(o.o,x,m.x);e->SetIntField(o.o,y,m.y);e->SetObjectArrayElement(a,static_cast<jsize>(i),o.o);
        }
        return a;});
}
jint JNICALL n_acquire(JNIEnv*,jclass,jlong g,jboolean exclusive,jboolean foreground){return hid()?hid()->acquire(static_cast<uint64_t>(g),exclusive!=JNI_FALSE,foreground!=JNI_FALSE):static_cast<jint>(E_FAIL);}
jint JNICALL n_release(JNIEnv*,jclass,jlong g){return hid()?hid()->release(static_cast<uint64_t>(g)):static_cast<jint>(E_FAIL);}
jboolean JNICALL n_isAcquired(JNIEnv*,jclass,jlong g){auto* d=hid()?hid()->device(static_cast<uint64_t>(g)):nullptr;return d&&d->acquired?JNI_TRUE:JNI_FALSE;}
// Window.
jint JNICALL n_getWindowState(JNIEnv*,jclass){return win()?win()->state():window_state::minimized;}
jobject rectangle(JNIEnv* e,const RECT& r){
    LocalRef cls{e,e->FindClass("spenefett/util/SFRectangle")};if(!cls.o)return nullptr;const auto c=static_cast<jclass>(cls.o);
    jmethodID ctor=e->GetMethodID(c,"<init>","(IIII)V");if(!ctor)return nullptr;
    return e->NewObject(c,ctor,static_cast<jint>(r.left),static_cast<jint>(r.top),static_cast<jint>(r.right-r.left),static_cast<jint>(r.bottom-r.top));
}
jobject JNICALL n_getWindowRect(JNIEnv* e,jclass){return win()?rectangle(e,win()->windowRect()):nullptr;}
jobject JNICALL n_getClientRect(JNIEnv* e,jclass){return win()?rectangle(e,win()->clientRectRender()):nullptr;}   // render size (window scaled after a resize)   // screen position + size [I]
jobject JNICALL n_getCursorPos(JNIEnv* e,jclass){
    if(!win())return nullptr;const auto p=win()->cursorClient();
    LocalRef cls{e,e->FindClass("spenefett/util/SFPoint")};if(!cls.o)return nullptr;const auto c=static_cast<jclass>(cls.o);
    jmethodID ctor=e->GetMethodID(c,"<init>","()V");jfieldID x=e->GetFieldID(c,"X","I"),y=e->GetFieldID(c,"Y","I");
    if(!ctor||!x||!y){if(e->ExceptionCheck())e->ExceptionClear();return nullptr;}
    jobject o=e->NewObject(c,ctor);if(o){e->SetIntField(o,x,p.x);e->SetIntField(o,y,p.y);}return o;
}
void JNICALL n_setCursorPos(JNIEnv*,jclass,jint x,jint y){if(win())win()->cursorClient(x,y);}
jstring JNICALL n_getTitle(JNIEnv* e,jclass){return e->NewStringUTF(win()?win()->title().c_str():"");}
void JNICALL n_setTitle(JNIEnv* e,jclass,jstring s){if(win())win()->title(utf(e,s));}
jboolean JNICALL n_isCursorVisible(JNIEnv*,jclass){return win()&&win()->cursorVisible()?JNI_TRUE:JNI_FALSE;}
jboolean JNICALL n_isApplicationActive(JNIEnv*,jclass){return win()&&win()->active()?JNI_TRUE:JNI_FALSE;}
void JNICALL n_setCursorVisible(JNIEnv*,jclass,jboolean v){if(win())win()->cursorVisible(v!=JNI_FALSE);}
jint JNICALL n_getCursorType(JNIEnv*,jclass){return win()?win()->cursorType():1;}
void JNICALL n_setCursorType(JNIEnv*,jclass,jint t){if(win())win()->cursorType(t);}
jboolean JNICALL n_isMouseCaptured(JNIEnv*,jclass){return win()&&win()->mouseCaptured()?JNI_TRUE:JNI_FALSE;}
void JNICALL n_setNewInputMethod(JNIEnv*,jclass,jboolean b){if(hid())hid()->newInputMethod(b!=JNI_FALSE);ui2d::setNewInputMethod(b!=JNI_FALSE);}   // 00a5dcf0 also writes 0198ddb3 [D]
jint JNICALL n_getSystemInfo(JNIEnv*,jclass,jint what){   // 00a5dc80 [D]
    switch(what){case 1:return static_cast<jint>(GetDoubleClickTime());case 2:return GetSystemMetrics(SM_CXDOUBLECLK);case 3:return GetSystemMetrics(SM_CYDOUBLECLK);default:return 0;}
}
struct Native {const char* name;const char* sig;void* fn;};
#define NATIVE(n,s,f) {n,s,reinterpret_cast<void*>(&f)}
const Native kNatives[]={
    // order of 00a5f760
    NATIVE("send","([Ljava/lang/Object;)V",n_send),
    NATIVE("send","([Ljava/lang/Object;I)V",n_sendCount),
    NATIVE("hasProxy","(Ljava/lang/Object;)Z",n_hasProxy),
    NATIVE("shutdown","()V",n_shutdown),
    NATIVE("setThreadPriority","(II)Z",n_setThreadPriority),
    NATIVE("setLoadScreenVisible","(Z)V",n_setLoadScreenVisible),
    NATIVE("errorExit","(Ljava/lang/String;)V",n_errorExit),
    NATIVE("recvErrorObjects","()[Ljava/lang/Object;",n_recvErrorObjects),
    NATIVE("sendPosUpdates","(JI[I[II[J[Z[I[I[I[I[I[F[F[F[F)V",n_sendPosUpdates),
    NATIVE("sendMCPosUpdates","(JI[J[Z[I[I[I[I[I[F[F[F[F)V",n_sendMCPosUpdates),
    NATIVE("recvMessages","()[Lspenefett/gamelogic/message/SFMessageBase;",n_recvMessages),
    NATIVE("recvMiddlewareMessages","()[Lspenefett/middlewaremessage/SFMiddlewareMessage;",n_recvMiddlewareMessages),
    NATIVE("recvResponses","()[Lspenefett/response/SFResponseBase;",n_recvResponses),
    NATIVE("recvAIResponses","()[Lspenefett/airesponse/SFAIResponseBase;",n_recvAIResponses),
    NATIVE("recvResourceResponses","()[Lspenefett/resource/response/SFResourceResponseBase;",n_recvResourceResponses),
    NATIVE("recvInputResponses","()[Lspenefett/inputresponse/SFInputResponse;",n_recvInputResponses),
    NATIVE("recvWindowResponses","()[Lspenefett/windowresponse/SFWindowResponse;",n_recvWindowResponses),
    NATIVE("recvRenderResponses","()[Lspenefett/renderresponse/SFRenderResponseBase;",n_recvRenderResponses),
    NATIVE("browserCreate","()J",n_browserCreate),
    NATIVE("browserDelete","(J)V",n_browserDelete),
    NATIVE("browserGetStatusText","(J)Ljava/lang/String;",n_browserGetStatusText),
    NATIVE("browserGetDocumentSize","(J)J",n_browserGetDocumentSize),
    NATIVE("browserGetCursorType","(J)I",n_browserGetCursorType),
    NATIVE("browserSetViewport","(JIIII)V",n_browserSetViewport),
    NATIVE("browserNavigate","(JLjava/lang/String;)V",n_browserNavigate),
    NATIVE("browserSynthesizeMessage","(JIII)V",n_browserSynthesizeMessage),
    NATIVE("fileExists","(Ljava/lang/String;)Z",n_fileExists),
    NATIVE("showOpenFiles","()V",n_showOpenFiles),
    NATIVE("printMemoryStats","()V",n_printMemoryStats),
    NATIVE("readFile","(Ljava/lang/String;)[B",n_readFile),
    NATIVE("getFileTime","(Ljava/lang/String;)I",n_getFileTime),
    NATIVE("readConfigurationFile","(Ljava/lang/String;)[B",n_readConfigurationFile),
    NATIVE("writeConfigurationFile","(Ljava/lang/String;Z[B)Z",n_writeConfigurationFile),
    NATIVE("fileNameToID","(Ljava/lang/String;)I",n_fileNameToID),
    NATIVE("idToFileName","(I)Ljava/lang/String;",n_idToFileName),
    NATIVE("log","(ILjava/lang/String;Ljava/lang/String;)V",n_log),
    NATIVE("tryConvert","(ILjava/lang/Object;)Z",n_tryConvert),
    NATIVE("setLogRequiredLevel","(I)V",n_setLogRequiredLevel),
    NATIVE("setProxyDebugLevel","(I)V",n_setProxyDebugLevel),
    NATIVE("setProxyAsserts","(Z)V",n_setProxyAsserts),
    NATIVE("setLoginRequirement","(I)V",n_setLoginRequirement),
    NATIVE("disconnectClients","(Ljava/lang/String;)V",n_disconnectClients),
    NATIVE("setTimeSource","(Ljava/lang/String;)V",n_setTimeSource),
    NATIVE("setTimeDriftRate","(I)V",n_setTimeDriftRate),
    NATIVE("startUtils","()Ljava/lang/String;",n_startUtils),
    NATIVE("stopUtils","()Ljava/lang/String;",n_stopUtils),
    NATIVE("getInputDeviceCount","()I",n_getInputDeviceCount),
    NATIVE("getInputDeviceGUID","(I)J",n_getInputDeviceGUID),
    NATIVE("getInputDeviceInfo","(J)Lspenefett/input/SFInputDeviceInfo;",n_getInputDeviceInfo),
    NATIVE("getInputDeviceObjectCount","(J)I",n_getInputDeviceObjectCount),
    NATIVE("getInputDeviceObject","(JI)Lspenefett/input/SFInputDeviceObject;",n_getInputDeviceObject),
    NATIVE("readDirectInputEvents","(J)[Lspenefett/hid/input/util/SFInputEvent;",n_readDirectInputEvents),
    NATIVE("readMessageInputEvents","()[Lspenefett/hid/input/util/SFInputEvent;",n_readMessageInputEvents),
    NATIVE("acquire","(JZZ)I",n_acquire),
    NATIVE("release","(J)I",n_release),
    NATIVE("isAcquired","(J)Z",n_isAcquired),
    NATIVE("getWindowState","()I",n_getWindowState),
    NATIVE("getWindowRect","()Lspenefett/util/SFRectangle;",n_getWindowRect),
    NATIVE("getClientRect","()Lspenefett/util/SFRectangle;",n_getClientRect),
    NATIVE("getCursorPos","()Lspenefett/util/SFPoint;",n_getCursorPos),
    NATIVE("setCursorPos","(II)V",n_setCursorPos),
    NATIVE("getTitle","()Ljava/lang/String;",n_getTitle),
    NATIVE("setTitle","(Ljava/lang/String;)V",n_setTitle),
    NATIVE("isApplicationActive","()Z",n_isApplicationActive),
    NATIVE("isCursorVisible","()Z",n_isCursorVisible),
    NATIVE("setCursorVisible","(Z)V",n_setCursorVisible),
    NATIVE("getCursorType","()I",n_getCursorType),
    NATIVE("setCursorType","(I)V",n_setCursorType),
    NATIVE("getSystemInfo","(I)I",n_getSystemInfo),
    NATIVE("isMouseCaptured","()Z",n_isMouseCaptured),
    NATIVE("setNewInputMethod","(Z)V",n_setNewInputMethod),
};
#undef NATIVE
static_assert(sizeof(kNatives)/sizeof(kNatives[0])==71,"the original registers 71 SFJNStub natives");
}
bool registerJavaNatives(JNIEnv* e,jclass stub,std::vector<std::string>& problems){   // 00a6ac90 per method
    bool ok=true;
    for(const auto& n:kNatives){
        JNINativeMethod m{const_cast<char*>(n.name),const_cast<char*>(n.sig),n.fn};
        if(e->RegisterNatives(stub,&m,1)!=JNI_OK){
            if(e->ExceptionCheck())e->ExceptionClear();
            problems.push_back(std::string("Could not register native method ")+n.name+" with signature "+n.sig);ok=false;
        }
    }
    return ok;
}
}
// int SFJNStub.run(int mode) (export 00a69180 -> root 00a34f90 -> ExitProcess(0)).
extern "C" JNIEXPORT jint JNICALL Java_spenefett_util_jni_SFJNStub_run(JNIEnv* env,jobject,jint mode){
    int code=1;
    {
        df64::mw::Application application(mode);
        try{code=application.run(env);}catch(const std::exception& e){df64::mw::logError("SFJNStub.run",e.what());}
        catch(...){df64::mw::logError("SFJNStub.run","unknown failure");}
    }
    // The original root never returns to Java: ExitProcess(0) after the application object is destroyed.
    ExitProcess(static_cast<UINT>(code==0?0:code));
}
