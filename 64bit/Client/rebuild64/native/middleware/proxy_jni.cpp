#include "request_native_fields.hpp"
#include "proxy_jni.hpp"
namespace df64::mw {
namespace {
constexpr int kMaxDepth=32;
struct LocalRef {JNIEnv* e;jobject o;~LocalRef(){if(o)e->DeleteLocalRef(o);}};
std::string javaClassSlash(const char* c){return c;}
// Wire strings are modified UTF-8 (JNI GetStringUTFChars bytes, NETWORK_SPEC / dfhost ProxyCodec.writeString). Decode them
// exactly like the server's ProxyCodec.readString (lenient: a malformed byte becomes the char of the same value) into
// UTF-16 for NewString, so invalid sequences are never handed to NewStringUTF and C0 80 / raw NUL bytes survive.
jstring wireString(JNIEnv* e,const std::string& s){
    std::vector<jchar> cs;cs.reserve(s.size());
    const auto* b=reinterpret_cast<const unsigned char*>(s.data());const size_t end=s.size();size_t p=0;
    while(p<end){
        const unsigned c=b[p];
        if(c<0x80){cs.push_back(static_cast<jchar>(c));++p;}
        else if((c&0xE0)==0xC0 && p+1<end && (b[p+1]&0xC0)==0x80){cs.push_back(static_cast<jchar>(((c&0x1F)<<6)|(b[p+1]&0x3F)));p+=2;}
        else if((c&0xF0)==0xE0 && p+2<end && (b[p+1]&0xC0)==0x80 && (b[p+2]&0xC0)==0x80){
            cs.push_back(static_cast<jchar>(((c&0x0F)<<12)|((b[p+1]&0x3F)<<6)|(b[p+2]&0x3F)));p+=3;}
        else{cs.push_back(static_cast<jchar>(c));++p;}
    }
    jstring j=e->NewString(cs.data(),static_cast<jsize>(cs.size()));
    if(!j)throw ProxyError("NewString failed: "+takeJavaException(e));
    return j;
}
template<class A> A need(JNIEnv* e,A a,const char* what){if(!a)throw ProxyError(std::string(what)+" failed: "+takeJavaException(e));return a;}
}
jclass ProxyJni::declaredClass(JNIEnv* e,const char* sig){
    std::lock_guard<std::mutex> lock(declaredMutex_);
    if(const auto it=declared_.find(sig);it!=declared_.end())return it->second;
    std::string c(sig[0]=='['?sig+2:sig+1);if(!c.empty())c.pop_back();   // "Lx;" / "[Lx;" -> "x"
    jclass local=e->FindClass(c.c_str());
    if(!local)throw ProxyError("declared class not found: "+c+" "+takeJavaException(e));
    auto g=static_cast<jclass>(e->NewGlobalRef(local));e->DeleteLocalRef(local);
    if(!g)throw ProxyError("NewGlobalRef failed: "+c);
    declared_.emplace(sig,g);return g;
}
std::string takeJavaException(JNIEnv* e){
    if(!e->ExceptionCheck())return {};
    jthrowable t=e->ExceptionOccurred();e->ExceptionClear();
    std::string text="Java exception";
    if(t){
        jclass c=e->GetObjectClass(t);
        jmethodID m=c?e->GetMethodID(c,"toString","()Ljava/lang/String;"):nullptr;
        if(m){auto s=static_cast<jstring>(e->CallObjectMethod(t,m));
            if(e->ExceptionCheck())e->ExceptionClear();
            else if(s){const char* u=e->GetStringUTFChars(s,nullptr);if(u){text=u;e->ReleaseStringUTFChars(s,u);}e->DeleteLocalRef(s);}}
        else if(e->ExceptionCheck())e->ExceptionClear();
        if(c)e->DeleteLocalRef(c);
        e->DeleteLocalRef(t);
    }
    return text;
}
ProxyBindStats ProxyJni::bind(JNIEnv* e){
    std::lock_guard<std::mutex> lock(mutex_);
    stats_={};bound_.assign(0x800,{});byCtor_.clear();
    {std::lock_guard<std::mutex> d(declaredMutex_);for(auto& [k,c]:declared_)e->DeleteGlobalRef(c);declared_.clear();}
    size_t n=0;const auto* list=proxyClassList(n);
    for(size_t k=0;k<n;++k){
        const auto& d=list[k];++stats_.classes;
        auto& b=bound_[d.id];
        jclass local=e->FindClass(javaClassSlash(d.javaClass).c_str());
        if(!local){takeJavaException(e);++stats_.missingClasses;stats_.problems.push_back(std::string("class not found: ")+d.javaClass+" (proxy "+std::to_string(d.id)+")");continue;}
        b.cls=static_cast<jclass>(e->NewGlobalRef(local));e->DeleteLocalRef(local);
        b.ctor=e->GetMethodID(b.cls,"<init>","()V");
        if(!b.ctor){takeJavaException(e);++stats_.missingCtors;stats_.problems.push_back(std::string("no <init>()V: ")+d.javaClass);continue;}
        bool ok=true;
        for(uint8_t h=0;h<d.headerCount;++h){
            b.header[h]=e->GetFieldID(b.cls,d.header[h],"Lspenefett/util/SFGUID;");
            if(!b.header[h]){takeJavaException(e);ok=false;++stats_.missingFields;stats_.problems.push_back(std::string("field not found: ")+d.javaClass+"."+d.header[h]);}
        }
        b.fields.resize(d.fieldCount);
        for(uint16_t i=0;i<d.fieldCount;++i){
            b.fields[i]=e->GetFieldID(b.cls,d.fields[i].name,d.fields[i].jniSig);
            if(!b.fields[i]){takeJavaException(e);ok=false;++stats_.missingFields;stats_.problems.push_back(std::string("field not found: ")+d.javaClass+"."+d.fields[i].name+" "+d.fields[i].jniSig);}
        }
        byCtor_[b.ctor]=d.id;
        b.complete=ok;
        if(ok)++stats_.bound;
    }
    return stats_;
}
uint16_t ProxyJni::idOf(JNIEnv* e,jobject o){
    if(!o)return 0xffff;
    jclass c=e->GetObjectClass(o);
    if(!c)return 0xffff;
    jmethodID ctor=e->GetMethodID(c,"<init>","()V");
    e->DeleteLocalRef(c);
    if(!ctor){takeJavaException(e);return 0xffff;}
    const auto it=byCtor_.find(ctor);
    return it==byCtor_.end()?0xffff:it->second;
}
uint64_t ProxyJni::readGuidObject(JNIEnv* e,jobject guid){
    const auto& b=bound_[value_ids::guid];
    if(!b.complete)throw ProxyError("SFGUID proxy not bound");
    return static_cast<uint64_t>(e->GetLongField(guid,b.fields[0]));
}
jobject ProxyJni::newGuidObject(JNIEnv* e,uint64_t guid){
    const auto& b=bound_[value_ids::guid];
    if(!b.complete)throw ProxyError("SFGUID proxy not bound");
    jobject o=e->NewObject(b.cls,b.ctor);
    if(!o)throw ProxyError("cannot create SFGUID: "+takeJavaException(e));
    e->SetLongField(o,b.fields[0],static_cast<jlong>(guid));
    return o;
}
RecordPtr ProxyJni::fromJava(JNIEnv* e,jobject o,int depth){
    if(depth>kMaxDepth)throw ProxyError("proxy nesting too deep");
    const auto id=idOf(e,o);
    if(id==0xffff){
        jclass c=e->GetObjectClass(o);std::string name="?";
        if(c){jclass cc=e->GetObjectClass(c);jmethodID gn=cc?e->GetMethodID(cc,"getName","()Ljava/lang/String;"):nullptr;
            if(gn){auto s=static_cast<jstring>(e->CallObjectMethod(c,gn));if(s){const char* u=e->GetStringUTFChars(s,nullptr);if(u){name=u;e->ReleaseStringUTFChars(s,u);}e->DeleteLocalRef(s);}}
            takeJavaException(e);if(cc)e->DeleteLocalRef(cc);e->DeleteLocalRef(c);}
        throw ProxyError("Couldn't find proxy for "+name);
    }
    if(!isBound(id))throw ProxyError("Couldn't create proxy for id "+std::to_string(id)+" (class not fully bound)");
    const auto& b=bound_[id];
    auto r=makeRecord(id);
    for(uint8_t h=0;h<r->desc->headerCount;++h){
        LocalRef g{e,e->GetObjectField(o,b.header[h])};
        if(!g.o)throw ProxyError(std::string("Object is NULL - not permitted: ")+r->desc->shortName+"."+r->desc->header[h]);
        r->header[h]=readGuidObject(e,g.o);
    }
    for(uint16_t i=0;i<r->desc->fieldCount;++i){
        const auto& field=r->desc->fields[i];
        if(r->id==0x8c&&!nativeFieldConsumed(*r,field)){r->fields[i]=std::monostate{};continue;}
        try{readField(e,o,r->desc->fields[i],b.fields[i],r->fields[i],depth);}
        catch(const ProxyError& x){if(depth==0)throw ProxyError(std::string(r->desc->shortName)+": "+x.what());throw;}
    }
    // A conditional field (present_if of the original writeStream) that is absent for this record may be null even
    // when the writer forbids null: it is never written. The rule applies only when the condition holds.
    for(uint16_t i=0;i<r->desc->fieldCount;++i){const auto& f=r->desc->fields[i];
        if(f.present && f.nullable==0 && std::holds_alternative<std::monostate>(r->fields[i]) && f.present(*r))
            throw ProxyError(std::string(r->desc->shortName)+": "+f.name+" is NULL - not permitted (present: "+(f.presentText?f.presentText:"")+")");}
    if(e->ExceptionCheck())throw ProxyError("Java exception during fromJava: "+takeJavaException(e));
    return r;
}
void ProxyJni::readField(JNIEnv* e,jobject o,const FieldDesc& f,jfieldID id,Value& out,int depth){
    const auto nullCheck=[&](){if(f.nullable==0 && !f.present)throw ProxyError(std::string(f.name)+" is NULL - not permitted");out=std::monostate{};};
    switch(f.sig){
    case Sig::Bool:out=int64_t(e->GetBooleanField(o,id)!=JNI_FALSE);return;
    case Sig::Byte:out=int64_t(e->GetByteField(o,id));return;
    case Sig::Short:out=int64_t(e->GetShortField(o,id));return;
    case Sig::Char:out=int64_t(e->GetCharField(o,id));return;
    case Sig::Int:out=int64_t(e->GetIntField(o,id));return;
    case Sig::Float:out=double(e->GetFloatField(o,id));return;
    case Sig::Long:out=int64_t(e->GetLongField(o,id));return;
    case Sig::Double:out=double(e->GetDoubleField(o,id));return;
    case Sig::String:{LocalRef s{e,e->GetObjectField(o,id)};if(!s.o){nullCheck();return;}
        const char* u=e->GetStringUTFChars(static_cast<jstring>(s.o),nullptr);if(!u)throw ProxyError("GetStringUTFChars failed");
        std::string v(u,static_cast<size_t>(e->GetStringUTFLength(static_cast<jstring>(s.o))));e->ReleaseStringUTFChars(static_cast<jstring>(s.o),u);out=std::move(v);return;}
    case Sig::Object:{LocalRef x{e,e->GetObjectField(o,id)};if(!x.o){nullCheck();return;}out=fromJava(e,x.o,depth+1);return;}
    default:break;
    }
    LocalRef a{e,e->GetObjectField(o,id)};
    if(!a.o){if(f.sig==Sig::ArrByte)throw ProxyError("byte array is NULL - not permitted");nullCheck();return;}
    const jsize n=e->GetArrayLength(static_cast<jarray>(a.o));
    if(n<0 || n>0xf000)throw ProxyError(std::string(f.name)+": array longer than 0xF000 elements");
    switch(f.sig){
    case Sig::ArrString:{std::vector<std::string> v;for(jsize k=0;k<n;++k){LocalRef s{e,e->GetObjectArrayElement(static_cast<jobjectArray>(a.o),k)};
        if(!s.o)throw ProxyError("String is NULL - not permitted");const char* u=e->GetStringUTFChars(static_cast<jstring>(s.o),nullptr);if(!u)throw ProxyError("GetStringUTFChars failed");
        v.emplace_back(u,static_cast<size_t>(e->GetStringUTFLength(static_cast<jstring>(s.o))));e->ReleaseStringUTFChars(static_cast<jstring>(s.o),u);}out=std::move(v);return;}
    case Sig::ArrObject:{std::vector<RecordPtr> v;for(jsize k=0;k<n;++k){LocalRef x{e,e->GetObjectArrayElement(static_cast<jobjectArray>(a.o),k)};
        if(!x.o)throw ProxyError("Object is NULL - not permitted (array element)");v.push_back(fromJava(e,x.o,depth+1));}out=std::move(v);return;}
    case Sig::ArrInt:{std::vector<jint> raw(static_cast<size_t>(n));if(n)e->GetIntArrayRegion(static_cast<jintArray>(a.o),0,n,raw.data());out=std::vector<int64_t>(raw.begin(),raw.end());return;}
    case Sig::ArrLong:{std::vector<jlong> raw(static_cast<size_t>(n));if(n)e->GetLongArrayRegion(static_cast<jlongArray>(a.o),0,n,raw.data());out=std::vector<int64_t>(raw.begin(),raw.end());return;}
    case Sig::ArrBool:{std::vector<jboolean> raw(static_cast<size_t>(n));if(n)e->GetBooleanArrayRegion(static_cast<jbooleanArray>(a.o),0,n,raw.data());std::vector<int64_t> v;for(auto x:raw)v.push_back(x!=JNI_FALSE);out=std::move(v);return;}
    case Sig::ArrByte:{std::vector<jbyte> raw(static_cast<size_t>(n));if(n)e->GetByteArrayRegion(static_cast<jbyteArray>(a.o),0,n,raw.data());out=std::vector<int64_t>(raw.begin(),raw.end());return;}
    case Sig::ArrFloat:{std::vector<jfloat> raw(static_cast<size_t>(n));if(n)e->GetFloatArrayRegion(static_cast<jfloatArray>(a.o),0,n,raw.data());out=std::vector<double>(raw.begin(),raw.end());return;}
    case Sig::ArrDouble:{std::vector<jdouble> raw(static_cast<size_t>(n));if(n)e->GetDoubleArrayRegion(static_cast<jdoubleArray>(a.o),0,n,raw.data());out=std::vector<double>(raw.begin(),raw.end());return;}
    default:throw ProxyError("unhandled field signature");
    }
}
jobject ProxyJni::toJava(JNIEnv* e,const Record& r,int depth){
    if(depth>kMaxDepth)throw ProxyError("proxy nesting too deep");
    if(!isBound(r.id))throw ProxyError(std::string("toJava: class not bound: ")+r.desc->javaClass);
    const auto& b=bound_[r.id];
    jobject o=e->NewObject(b.cls,b.ctor);
    if(!o)throw ProxyError(std::string("cannot create ")+r.desc->javaClass+": "+takeJavaException(e));
    try{
        for(uint8_t h=0;h<r.desc->headerCount;++h){LocalRef g{e,newGuidObject(e,r.header[h])};e->SetObjectField(o,b.header[h],g.o);}
        for(uint16_t i=0;i<r.desc->fieldCount;++i)writeField(e,o,r.desc->fields[i],b.fields[i],r.fields[i],depth);
        if(e->ExceptionCheck())throw ProxyError("Java exception during toJava: "+takeJavaException(e));
    }catch(...){e->DeleteLocalRef(o);throw;}
    return o;
}
void ProxyJni::writeField(JNIEnv* e,jobject o,const FieldDesc& f,jfieldID id,const Value& v,int depth){
    const bool absent=std::holds_alternative<std::monostate>(v);
    const auto i64=[&]()->int64_t{if(absent)return 0;if(const auto* x=std::get_if<int64_t>(&v))return *x;throw ProxyError(std::string(f.name)+": not an integer value");};
    const auto f64=[&]()->double{if(absent)return 0;if(const auto* x=std::get_if<double>(&v))return *x;throw ProxyError(std::string(f.name)+": not a real value");};
    switch(f.sig){
    case Sig::Bool:e->SetBooleanField(o,id,i64()?JNI_TRUE:JNI_FALSE);return;
    case Sig::Byte:e->SetByteField(o,id,static_cast<jbyte>(i64()));return;
    case Sig::Short:e->SetShortField(o,id,static_cast<jshort>(i64()));return;
    case Sig::Char:e->SetCharField(o,id,static_cast<jchar>(i64()));return;
    case Sig::Int:e->SetIntField(o,id,static_cast<jint>(i64()));return;
    case Sig::Float:e->SetFloatField(o,id,static_cast<jfloat>(f64()));return;
    case Sig::Long:e->SetLongField(o,id,static_cast<jlong>(i64()));return;
    case Sig::Double:e->SetDoubleField(o,id,f64());return;
    default:break;
    }
    if(absent){e->SetObjectField(o,id,nullptr);return;}
    switch(f.sig){
    case Sig::String:{const auto& s=std::get<std::string>(v);LocalRef j{e,wireString(e,s)};e->SetObjectField(o,id,j.o);return;}
    case Sig::Object:{const auto& x=std::get<RecordPtr>(v);if(!x){e->SetObjectField(o,id,nullptr);return;}
        // The wire names the nested class; it must be assignable to the field's declared type, or the JVM would hold an
        // object of the wrong layout in a typed field (the server-side ProxyCodec rejects the same case).
        const jclass decl=declaredClass(e,f.jniSig);LocalRef j{e,toJava(e,*x,depth+1)};
        if(!e->IsInstanceOf(j.o,decl))throw ProxyError(std::string(f.name)+": nested "+x->desc->javaClass+" is not a "+f.jniSig);
        e->SetObjectField(o,id,j.o);return;}
    case Sig::ArrString:{const auto& a=std::get<std::vector<std::string>>(v);LocalRef sc{e,need(e,e->FindClass("java/lang/String"),"FindClass(String)")};
        LocalRef arr{e,e->NewObjectArray(static_cast<jsize>(a.size()),static_cast<jclass>(sc.o),nullptr)};if(!arr.o)throw ProxyError("NewObjectArray failed: "+takeJavaException(e));
        for(size_t k=0;k<a.size();++k){LocalRef s{e,wireString(e,a[k])};e->SetObjectArrayElement(static_cast<jobjectArray>(arr.o),static_cast<jsize>(k),s.o);}
        e->SetObjectField(o,id,arr.o);return;}
    case Sig::ArrObject:{const auto& a=std::get<std::vector<RecordPtr>>(v);
        // Element class: the declared component type ("[Lx;" -> "x").
        const jclass ec=declaredClass(e,f.jniSig);
        LocalRef arr{e,e->NewObjectArray(static_cast<jsize>(a.size()),ec,nullptr)};if(!arr.o)throw ProxyError("NewObjectArray failed: "+takeJavaException(e));
        for(size_t k=0;k<a.size();++k){if(!a[k])continue;LocalRef x{e,toJava(e,*a[k],depth+1)};
            if(!e->IsInstanceOf(x.o,ec))throw ProxyError(std::string(f.name)+"["+std::to_string(k)+"]: nested "+a[k]->desc->javaClass+" is not a "+(f.jniSig+1));
            e->SetObjectArrayElement(static_cast<jobjectArray>(arr.o),static_cast<jsize>(k),x.o);
            if(e->ExceptionCheck())throw ProxyError(std::string(f.name)+": "+takeJavaException(e));}
        e->SetObjectField(o,id,arr.o);return;}
    case Sig::ArrInt:case Sig::ArrLong:case Sig::ArrBool:case Sig::ArrByte:{const auto& a=std::get<std::vector<int64_t>>(v);const auto n=static_cast<jsize>(a.size());
        if(f.sig==Sig::ArrInt){std::vector<jint> raw;raw.reserve(a.size());for(auto x:a)raw.push_back(static_cast<jint>(x));LocalRef arr{e,need(e,e->NewIntArray(n),"NewIntArray")};if(n)e->SetIntArrayRegion(static_cast<jintArray>(arr.o),0,n,raw.data());e->SetObjectField(o,id,arr.o);}
        else if(f.sig==Sig::ArrLong){std::vector<jlong> raw;raw.reserve(a.size());for(auto x:a)raw.push_back(static_cast<jlong>(x));LocalRef arr{e,need(e,e->NewLongArray(n),"NewLongArray")};if(n)e->SetLongArrayRegion(static_cast<jlongArray>(arr.o),0,n,raw.data());e->SetObjectField(o,id,arr.o);}
        else if(f.sig==Sig::ArrBool){std::vector<jboolean> raw;for(auto x:a)raw.push_back(x?JNI_TRUE:JNI_FALSE);LocalRef arr{e,need(e,e->NewBooleanArray(n),"NewBooleanArray")};if(n)e->SetBooleanArrayRegion(static_cast<jbooleanArray>(arr.o),0,n,raw.data());e->SetObjectField(o,id,arr.o);}
        else{std::vector<jbyte> raw;for(auto x:a)raw.push_back(static_cast<jbyte>(x));LocalRef arr{e,need(e,e->NewByteArray(n),"NewByteArray")};if(n)e->SetByteArrayRegion(static_cast<jbyteArray>(arr.o),0,n,raw.data());e->SetObjectField(o,id,arr.o);}
        return;}
    case Sig::ArrFloat:case Sig::ArrDouble:{const auto& a=std::get<std::vector<double>>(v);const auto n=static_cast<jsize>(a.size());
        if(f.sig==Sig::ArrFloat){std::vector<jfloat> raw;for(auto x:a)raw.push_back(static_cast<jfloat>(x));LocalRef arr{e,need(e,e->NewFloatArray(n),"NewFloatArray")};if(n)e->SetFloatArrayRegion(static_cast<jfloatArray>(arr.o),0,n,raw.data());e->SetObjectField(o,id,arr.o);}
        else{LocalRef arr{e,need(e,e->NewDoubleArray(n),"NewDoubleArray")};if(n)e->SetDoubleArrayRegion(static_cast<jdoubleArray>(arr.o),0,n,a.data());e->SetObjectField(o,id,arr.o);}
        return;}
    default:throw ProxyError("unhandled field signature");
    }
}
}
