#include <jni.h>
#include "asset_io.hpp"
#include "resource_catalog.hpp"
#include <memory>
#include <new>
#include "df64_paths.hpp"

namespace {
std::unique_ptr<df64::ResourceCatalog> catalog;
const std::filesystem::path dataRoot=df64path::data();
void fail(JNIEnv* e,const char* cls,const char* message) {
    if(e->ExceptionCheck()) return;
    auto c=e->FindClass(cls); if(c) {e->ThrowNew(c,message); e->DeleteLocalRef(c);}
}
std::string name(JNIEnv* e,jstring s) {
    auto chars=e->GetStringChars(s,nullptr);
    if(!chars) throw std::runtime_error("cannot access resource name");
    std::wstring value;
    try { value.assign(reinterpret_cast<const wchar_t*>(chars),static_cast<size_t>(e->GetStringLength(s))); }
    catch(...) {e->ReleaseStringChars(s,chars);throw;}
    e->ReleaseStringChars(s,chars);
    try {return df64::ResourceCatalog::normalizeName(std::filesystem::path(value).u8string());}
    catch(const std::exception& ex) {fail(e,"java/lang/SecurityException",ex.what());throw;}
}
std::filesystem::path pathFor(const std::string& relative) {
    const auto root=std::filesystem::canonical(dataRoot);
    const auto path=std::filesystem::weakly_canonical(root/std::filesystem::u8path(relative));
    const auto rel=path.lexically_relative(root);
    if(rel.empty() || *rel.begin()==L"..") throw std::runtime_error("resource path escapes copied data root");
    return path;
}
template<class T,class F> T guarded(JNIEnv* e,T failure,F f) {
    try {return f();}
    catch(const std::bad_alloc&) {fail(e,"java/lang/OutOfMemoryError","native resource allocation failed");}
    catch(const std::exception& ex) {fail(e,"java/io/IOException",ex.what());}
    catch(...) {fail(e,"java/lang/InternalError","native resource failure");}
    return failure;
}
jint JNICALL fileNameToID(JNIEnv* e,jobject,jstring s) {
    if(!s) return -1;
    return guarded<jint>(e,-1,[&]{auto* r=catalog->byName(name(e,s)); return r?static_cast<jint>(r->id):-1;});
}
jstring JNICALL idToFileName(JNIEnv* e,jobject,jint id) {
    return guarded<jstring>(e,nullptr,[&]() -> jstring {
        auto* r=catalog->byId(static_cast<uint32_t>(id));
        if(!r || !std::filesystem::is_regular_file(pathFor(r->name))) return nullptr;
        // Copied catalog names are ASCII; no normalization of the on-disk payload occurs.
        return e->NewStringUTF(r->name.c_str());
    });
}
jboolean JNICALL fileExists(JNIEnv* e,jobject,jstring s) {
    if(!s) return JNI_FALSE;
    return guarded<jboolean>(e,JNI_FALSE,[&]() -> jboolean {return std::filesystem::is_regular_file(pathFor(name(e,s)))?JNI_TRUE:JNI_FALSE;});
}
jbyteArray JNICALL readFile(JNIEnv* e,jobject,jstring s) {
    if(!s) return nullptr;
    return guarded<jbyteArray>(e,nullptr,[&]() -> jbyteArray {
        const auto p=pathFor(name(e,s)); if(!std::filesystem::is_regular_file(p)) return nullptr;
        const auto bytes=df64::readAsset(p);
        auto result=e->NewByteArray(static_cast<jsize>(bytes.size()));
        if(result && !bytes.empty()) e->SetByteArrayRegion(result,0,static_cast<jsize>(bytes.size()),reinterpret_cast<const jbyte*>(bytes.data()));
        return result;
    });
}
}
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm,void*) {
    JNIEnv* e=nullptr; if(vm->GetEnv(reinterpret_cast<void**>(&e),JNI_VERSION_1_8)!=JNI_OK) return JNI_ERR;
    try {
        catalog=std::make_unique<df64::ResourceCatalog>(df64::readAsset(df64path::port()/L"out\\assets\\archive_index.raw"));
        auto c=e->FindClass("spenefett/util/jni/SFJNStub"); if(!c) return JNI_ERR;
        JNINativeMethod methods[]={
            {const_cast<char*>("fileNameToID"),const_cast<char*>("(Ljava/lang/String;)I"),reinterpret_cast<void*>(&fileNameToID)},
            {const_cast<char*>("idToFileName"),const_cast<char*>("(I)Ljava/lang/String;"),reinterpret_cast<void*>(&idToFileName)},
            {const_cast<char*>("fileExists"),const_cast<char*>("(Ljava/lang/String;)Z"),reinterpret_cast<void*>(&fileExists)},
            {const_cast<char*>("readFile"),const_cast<char*>("(Ljava/lang/String;)[B"),reinterpret_cast<void*>(&readFile)}
        };
        auto result=e->RegisterNatives(c,methods,4); e->DeleteLocalRef(c);
        return result==JNI_OK?JNI_VERSION_1_8:JNI_ERR;
    } catch(const std::exception& ex) {fail(e,"java/lang/UnsatisfiedLinkError",ex.what()); return JNI_ERR;}
}
