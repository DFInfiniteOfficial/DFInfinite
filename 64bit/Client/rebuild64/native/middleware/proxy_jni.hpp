#pragma once
// JNI side of the proxy layer: per-class jclass/<init>()V/jfieldID cache built at attach (original 00ab4cc0 ->
// 51 group functions -> 1,716 per-class inits such as 00bc7570), the class -> id map keyed by the <init>()V
// jmethodID (00ab4bd0 hasProxy), fromJava (vtbl[2], GetXxxField) and toJava (vtbl[5], NewObject + SetXxxField).
#include "proxy_runtime.hpp"
#include <jni.h>
#include <map>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
namespace df64::mw {
struct ProxyBindStats {size_t classes=0,bound=0,missingClasses=0,missingFields=0,missingCtors=0;std::vector<std::string> problems;};
class ProxyJni {
    struct Bound {jclass cls=nullptr;jmethodID ctor=nullptr;jfieldID header[2]{};std::vector<jfieldID> fields;bool complete=false;};
    std::vector<Bound> bound_;                         // indexed by proxy id
    std::unordered_map<jmethodID,uint16_t> byCtor_;    // <init>()V -> proxy id
    ProxyBindStats stats_;
    int debugLevel_=0;bool asserts_=true;              // <ProxyDebug> / <ProxyAsserts>; Java setters override
    std::mutex mutex_;
    std::unordered_map<const char*,jclass> declared_; // FieldDesc::jniSig -> global ref of the declared (component) class
    std::mutex declaredMutex_;
    jclass declaredClass(JNIEnv* e,const char* jniSig);
    void readField(JNIEnv* e,jobject o,const FieldDesc& f,jfieldID id,Value& out,int depth);
    void writeField(JNIEnv* e,jobject o,const FieldDesc& f,jfieldID id,const Value& v,int depth);
    uint64_t readGuidObject(JNIEnv* e,jobject guid);
    jobject newGuidObject(JNIEnv* e,uint64_t guid);
public:
    ProxyBindStats bind(JNIEnv* e);                    // FindClass/GetMethodID/GetFieldID for every generated class
    const ProxyBindStats& stats()const{return stats_;}
    // 00ab4bd0: class -> proxy id of the object's runtime class, 0xffff if absent.
    uint16_t idOf(JNIEnv* e,jobject o);
    bool isBound(uint16_t id)const{return id<bound_.size() && bound_[id].complete;}
    jclass classOf(uint16_t id)const{return id<bound_.size()?bound_[id].cls:nullptr;}
    // fromJava with header GUIDs (header GUIDs: null not permitted). Throws ProxyError on a conversion failure.
    RecordPtr fromJava(JNIEnv* e,jobject o,int depth=0);
    // toJava: returns a new local reference.
    jobject toJava(JNIEnv* e,const Record& r,int depth=0);
    void debugLevel(int level){debugLevel_=level;}
    int debugLevel()const{return debugLevel_;}
    void asserts(bool on){asserts_=on;}
    bool asserts()const{return asserts_;}
};
// Clears and describes a pending Java exception; returns its text.
std::string takeJavaException(JNIEnv* e);
}
