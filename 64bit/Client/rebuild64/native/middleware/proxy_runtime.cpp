#include "proxy_runtime.hpp"
#include <cstring>
namespace df64::mw {
Record::Record(uint16_t proxyId):id(proxyId),desc(proxyClass(proxyId)){
    if(!desc)throw ProxyError("no proxy class for id "+std::to_string(proxyId));
    fields.resize(desc->fieldCount);
}
RecordPtr makeRecord(uint16_t id){return std::make_shared<Record>(id);}
int Record::fieldIndex(const char* n)const{
    for(uint16_t i=0;i<desc->fieldCount;++i)if(std::strcmp(desc->fields[i].name,n)==0)return i;
    return -1;
}
void requireId(const Record& r,uint16_t id){if(r.id!=id)throw ProxyError("proxy id "+std::to_string(r.id)+" where "+std::to_string(id)+" is expected");}
namespace {
[[noreturn]] void kindError(const Record& r,size_t i,const char* what){throw ProxyError(std::string(r.desc->shortName)+"."+r.desc->fields[i].name+": "+what);}
const RecordPtr* nested(const Record& r,size_t i,uint16_t id){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return nullptr;
    const auto* p=std::get_if<RecordPtr>(&v);
    if(!p)kindError(r,i,"not an object field");
    if(!*p)return nullptr;
    if((*p)->id!=id)kindError(r,i,"nested object has an unexpected class");
    return p;
}
float f32(const Record& r,size_t i){return static_cast<float>(getReal(r,i));}
template<class T,class F> std::optional<std::vector<T>> values(const Record& r,size_t i,uint16_t id,F convert){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return std::nullopt;
    const auto* a=std::get_if<std::vector<RecordPtr>>(&v);
    if(!a)kindError(r,i,"not an object array");
    std::vector<T> out;
    for(const auto& e:*a){if(!e || e->id!=id)kindError(r,i,"array element has an unexpected class");out.push_back(convert(*e));}
    return out;
}
Vec3 vec3Of(const Record& e){return {f32(e,0),f32(e,1),f32(e,2)};}
Vec2 vec2Of(const Record& e){return {f32(e,0),f32(e,1)};}
Color colorOf(const Record& e){return {f32(e,0),f32(e,1),f32(e,2)};}
ColorRGBA rgbaOf(const Record& e){return {f32(e,0),f32(e,1),f32(e,2),f32(e,3)};}
Quat quatOf(const Record& e){return {f32(e,0),f32(e,1),f32(e,2),f32(e,3)};}
GameTime timeOf(const Record& e){return {getReal(e,0),static_cast<int32_t>(getInt(e,1)),getReal(e,2)};}
uint64_t guidOf(const Record& e){return static_cast<uint64_t>(getInt(e,0));}
}
int64_t iv(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(const auto* x=std::get_if<int64_t>(&v))return *x;
    if(const auto* d=std::get_if<double>(&v))return static_cast<int64_t>(*d);
    return 0;
}
int64_t getInt(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return 0;
    if(const auto* x=std::get_if<int64_t>(&v))return *x;
    kindError(r,i,"not an integer field");
}
double getReal(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return 0;
    if(const auto* x=std::get_if<double>(&v))return *x;
    kindError(r,i,"not a real field");
}
std::optional<std::string> getString(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return std::nullopt;
    if(const auto* s=std::get_if<std::string>(&v))return *s;
    kindError(r,i,"not a string field");
}
RecordPtr getRecord(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return nullptr;
    if(const auto* p=std::get_if<RecordPtr>(&v))return *p;
    kindError(r,i,"not an object field");
}
std::optional<uint64_t> getGuid(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::guid);if(!p)return std::nullopt;return guidOf(**p);}
std::optional<Vec3> getVec3(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::vec3);if(!p)return std::nullopt;return vec3Of(**p);}
std::optional<Vec2> getVec2(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::vec2);if(!p)return std::nullopt;return vec2Of(**p);}
std::optional<Color> getColor(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::color);if(!p)return std::nullopt;return colorOf(**p);}
std::optional<ColorRGBA> getColorRGBA(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::colorRGBA);if(!p)return std::nullopt;return rgbaOf(**p);}
std::optional<Quat> getQuat(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::quat);if(!p)return std::nullopt;return quatOf(**p);}
std::optional<GameTime> getGameTime(const Record& r,size_t i){const auto* p=nested(r,i,value_ids::gameTime);if(!p)return std::nullopt;return timeOf(**p);}
std::optional<std::vector<std::string>> getStrings(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return std::nullopt;
    if(const auto* a=std::get_if<std::vector<std::string>>(&v))return *a;
    kindError(r,i,"not a string array");
}
std::optional<std::vector<RecordPtr>> getRecords(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return std::nullopt;
    if(const auto* a=std::get_if<std::vector<RecordPtr>>(&v))return *a;
    kindError(r,i,"not an object array");
}
std::optional<std::vector<uint64_t>> getGuids(const Record& r,size_t i){return values<uint64_t>(r,i,value_ids::guid,guidOf);}
std::optional<std::vector<Vec3>> getVec3s(const Record& r,size_t i){return values<Vec3>(r,i,value_ids::vec3,vec3Of);}
std::optional<std::vector<Vec2>> getVec2s(const Record& r,size_t i){return values<Vec2>(r,i,value_ids::vec2,vec2Of);}
std::optional<std::vector<Color>> getColors(const Record& r,size_t i){return values<Color>(r,i,value_ids::color,colorOf);}
std::optional<std::vector<ColorRGBA>> getColorRGBAs(const Record& r,size_t i){return values<ColorRGBA>(r,i,value_ids::colorRGBA,rgbaOf);}
std::optional<std::vector<Quat>> getQuats(const Record& r,size_t i){return values<Quat>(r,i,value_ids::quat,quatOf);}
std::optional<std::vector<GameTime>> getGameTimes(const Record& r,size_t i){return values<GameTime>(r,i,value_ids::gameTime,timeOf);}
void setInt(Record& r,size_t i,int64_t v){r.fields.at(i)=v;}
void setReal(Record& r,size_t i,double v){r.fields.at(i)=v;}
void setString(Record& r,size_t i,const std::optional<std::string>& v){if(v)r.fields.at(i)=*v;else r.fields.at(i)=std::monostate{};}
void setRecord(Record& r,size_t i,const RecordPtr& v){if(v)r.fields.at(i)=v;else r.fields.at(i)=std::monostate{};}
void setStrings(Record& r,size_t i,const std::optional<std::vector<std::string>>& v){if(v)r.fields.at(i)=*v;else r.fields.at(i)=std::monostate{};}
void setRecords(Record& r,size_t i,const std::optional<std::vector<RecordPtr>>& v){if(v)r.fields.at(i)=*v;else r.fields.at(i)=std::monostate{};}
RecordPtr valueRecord(uint64_t guid){auto r=makeRecord(value_ids::guid);r->fields[0]=static_cast<int64_t>(guid);return r;}
RecordPtr valueRecord(const Vec3& v){auto r=makeRecord(value_ids::vec3);r->fields[0]=double(v.x);r->fields[1]=double(v.y);r->fields[2]=double(v.z);return r;}
RecordPtr valueRecord(const Vec2& v){auto r=makeRecord(value_ids::vec2);r->fields[0]=double(v.x);r->fields[1]=double(v.y);return r;}
RecordPtr valueRecord(const Color& v){auto r=makeRecord(value_ids::color);r->fields[0]=double(v.b);r->fields[1]=double(v.g);r->fields[2]=double(v.r);return r;}
RecordPtr valueRecord(const ColorRGBA& v){auto r=makeRecord(value_ids::colorRGBA);r->fields[0]=double(v.a);r->fields[1]=double(v.b);r->fields[2]=double(v.g);r->fields[3]=double(v.r);return r;}
RecordPtr valueRecord(const Quat& v){auto r=makeRecord(value_ids::quat);r->fields[0]=double(v.w);r->fields[1]=double(v.x);r->fields[2]=double(v.y);r->fields[3]=double(v.z);return r;}
RecordPtr valueRecord(const GameTime& v){auto r=makeRecord(value_ids::gameTime);r->fields[0]=v.frameTime;r->fields[1]=int64_t(v.tickCount);r->fields[2]=v.totalTime;return r;}

// ---------------- wire codec ----------------
namespace {
constexpr uint16_t kNull=0xffff,kLongString=0xff01;
constexpr uint32_t kMaxArray=0xf000;
template<class T> void put(std::vector<uint8_t>& out,T v){const auto* b=reinterpret_cast<const uint8_t*>(&v);out.insert(out.end(),b,b+sizeof(T));}
template<class T> T take(const uint8_t*& p,const uint8_t* end){if(static_cast<size_t>(end-p)<sizeof(T))throw ProxyError("proxy stream truncated");T v;std::memcpy(&v,p,sizeof(T));p+=sizeof(T);return v;}
void putString(std::vector<uint8_t>& out,const std::string& s){
    if(s.size()<0xff00){put<uint16_t>(out,static_cast<uint16_t>(s.size()));}
    else{put<uint16_t>(out,kLongString);put<uint32_t>(out,static_cast<uint32_t>(s.size()));}
    out.insert(out.end(),s.begin(),s.end());
}
std::optional<std::string> takeString(const uint8_t*& p,const uint8_t* end){
    uint32_t n=take<uint16_t>(p,end);
    if(n==kNull)return std::nullopt;
    if(n==kLongString)n=take<uint32_t>(p,end);
    else if(n>0xfeff)throw ProxyError("invalid proxy string length");   // 011f0300
    if(static_cast<size_t>(end-p)<n)throw ProxyError("proxy string truncated");
    std::string s(reinterpret_cast<const char*>(p),n);p+=n;return s;
}
void putObject(std::vector<uint8_t>& out,const RecordPtr& r){put<uint16_t>(out,r->id);writeStream(*r,out,true);}   // 011f3850
// Decode nesting limit: the same 32 levels ProxyJni::toJava accepts (proxy_jni.cpp kMaxDepth). Without it a
// self-nesting payload overflows the stack before any JNI check runs.
constexpr int kMaxDecodeDepth=32;
RecordPtr readStreamAt(uint16_t id,const uint8_t*& p,const uint8_t* end,bool withHeader,int depth);
RecordPtr takeObject(const uint8_t*& p,const uint8_t* end,int depth){                                             // 011f0890
    const auto id=take<uint16_t>(p,end);
    if(id==kNull)return nullptr;
    if(id>=0x801)throw ProxyError("invalid nested proxy id");
    if(!proxyClass(id))throw ProxyError("nested proxy id not registered: "+std::to_string(id));
    return readStreamAt(id,p,end,true,depth+1);
}
uint16_t count(size_t n){if(n>kMaxArray)throw ProxyError("proxy array longer than 0xF000 elements");return static_cast<uint16_t>(n);}
void nullOrFail(std::vector<uint8_t>& out,const Record& r,size_t i){
    if(r.desc->fields[i].nullable!=1)throw ProxyError(std::string(r.desc->shortName)+"."+r.desc->fields[i].name+" is NULL - not permitted");
    put<uint16_t>(out,kNull);
}
}
void writeStream(const Record& r,std::vector<uint8_t>& out,bool withHeader){
    if(withHeader)for(uint8_t h=0;h<r.desc->headerCount;++h)put<uint64_t>(out,r.header[h]);
    for(size_t i=0;i<r.desc->fieldCount;++i){
        const auto& f=r.desc->fields[i];
        if(f.present && !f.present(r))continue;
        const auto& v=r.fields[i];
        switch(f.sig){
        case Sig::Bool:case Sig::Byte:put<uint8_t>(out,static_cast<uint8_t>(f.sig==Sig::Bool?(getInt(r,i)!=0):getInt(r,i)));break;
        case Sig::Short:case Sig::Char:put<uint16_t>(out,static_cast<uint16_t>(getInt(r,i)));break;
        case Sig::Int:put<int32_t>(out,static_cast<int32_t>(getInt(r,i)));break;
        case Sig::Float:put<float>(out,static_cast<float>(getReal(r,i)));break;
        case Sig::Long:put<int64_t>(out,getInt(r,i));break;
        case Sig::Double:put<double>(out,getReal(r,i));break;
        case Sig::String:{const auto s=getString(r,i);if(!s)nullOrFail(out,r,i);else putString(out,*s);break;}
        case Sig::Object:{const auto o=getRecord(r,i);if(!o)nullOrFail(out,r,i);else putObject(out,o);break;}
        case Sig::ArrString:{const auto a=getStrings(r,i);if(!a){nullOrFail(out,r,i);break;}put<uint16_t>(out,count(a->size()));for(const auto& s:*a)putString(out,s);break;}
        case Sig::ArrObject:{const auto a=getRecords(r,i);if(!a){nullOrFail(out,r,i);break;}put<uint16_t>(out,count(a->size()));
            for(const auto& e:*a){if(!e)throw ProxyError("Object is NULL - not permitted (array element)");putObject(out,e);}break;}
        case Sig::ArrInt:case Sig::ArrFloat:case Sig::ArrLong:case Sig::ArrDouble:case Sig::ArrBool:case Sig::ArrByte:{
            if(std::holds_alternative<std::monostate>(v)){
                if(f.sig==Sig::ArrByte)throw ProxyError("byte array is NULL - not permitted");
                nullOrFail(out,r,i);break;}
            if(f.sig==Sig::ArrFloat){const auto a=getArray<float>(r,i);put<uint16_t>(out,count(a->size()));for(auto x:*a)put<float>(out,x);}
            else if(f.sig==Sig::ArrDouble){const auto a=getArray<double>(r,i);put<uint16_t>(out,count(a->size()));for(auto x:*a)put<double>(out,x);}
            else if(f.sig==Sig::ArrInt){const auto a=getArray<int32_t>(r,i);put<uint16_t>(out,count(a->size()));for(auto x:*a)put<int32_t>(out,x);}
            else if(f.sig==Sig::ArrLong){const auto a=getArray<int64_t>(r,i);put<uint16_t>(out,count(a->size()));for(auto x:*a)put<int64_t>(out,x);}
            else{const auto a=getArray<int64_t>(r,i);put<uint16_t>(out,count(a->size()));for(auto x:*a)put<uint8_t>(out,static_cast<uint8_t>(f.sig==Sig::ArrBool?(x!=0):x));}
            break;}
        }
    }
}
RecordPtr readStream(uint16_t id,const uint8_t*& p,const uint8_t* end,bool withHeader){return readStreamAt(id,p,end,withHeader,0);}
namespace {
RecordPtr readStreamAt(uint16_t id,const uint8_t*& p,const uint8_t* end,bool withHeader,int depth){
    if(depth>kMaxDecodeDepth)throw ProxyError("proxy nesting too deep");
    auto r=makeRecord(id);
    if(withHeader)for(uint8_t h=0;h<r->desc->headerCount;++h)r->header[h]=take<uint64_t>(p,end);
    for(size_t i=0;i<r->desc->fieldCount;++i){
        const auto& f=r->desc->fields[i];
        if(f.present && !f.present(*r))continue;
        auto& v=r->fields[i];
        switch(f.sig){
        case Sig::Bool:v=int64_t(take<uint8_t>(p,end)!=0);break;
        case Sig::Byte:v=int64_t(take<int8_t>(p,end));break;
        case Sig::Short:v=int64_t(take<int16_t>(p,end));break;
        case Sig::Char:v=int64_t(take<uint16_t>(p,end));break;
        case Sig::Int:v=int64_t(take<int32_t>(p,end));break;
        case Sig::Float:v=double(take<float>(p,end));break;
        case Sig::Long:v=take<int64_t>(p,end);break;
        case Sig::Double:v=take<double>(p,end);break;
        case Sig::String:{auto s=takeString(p,end);if(s)v=std::move(*s);break;}
        case Sig::Object:{auto o=takeObject(p,end,depth);if(o)v=std::move(o);break;}
        default:{
            const auto n=take<uint16_t>(p,end);
            if(n==kNull)break;
            if(n>kMaxArray)throw ProxyError("proxy array count above 0xF000");
            if(f.sig==Sig::ArrString){std::vector<std::string> a;for(uint16_t k=0;k<n;++k){auto s=takeString(p,end);if(!s)throw ProxyError("String is NULL - not permitted");a.push_back(std::move(*s));}v=std::move(a);}
            else if(f.sig==Sig::ArrObject){std::vector<RecordPtr> a;for(uint16_t k=0;k<n;++k){auto o=takeObject(p,end,depth);if(!o)throw ProxyError("Object is NULL - not permitted");a.push_back(std::move(o));}v=std::move(a);}
            else if(f.sig==Sig::ArrFloat){std::vector<double> a;for(uint16_t k=0;k<n;++k)a.push_back(take<float>(p,end));v=std::move(a);}
            else if(f.sig==Sig::ArrDouble){std::vector<double> a;for(uint16_t k=0;k<n;++k)a.push_back(take<double>(p,end));v=std::move(a);}
            else if(f.sig==Sig::ArrInt){std::vector<int64_t> a;for(uint16_t k=0;k<n;++k)a.push_back(take<int32_t>(p,end));v=std::move(a);}
            else if(f.sig==Sig::ArrLong){std::vector<int64_t> a;for(uint16_t k=0;k<n;++k)a.push_back(take<int64_t>(p,end));v=std::move(a);}
            else if(f.sig==Sig::ArrBool){std::vector<int64_t> a;for(uint16_t k=0;k<n;++k)a.push_back(take<uint8_t>(p,end)!=0);v=std::move(a);}
            else{std::vector<int64_t> a;for(uint16_t k=0;k<n;++k)a.push_back(take<int8_t>(p,end));v=std::move(a);}
        }
        }
    }
    return r;
}
}
// Net::Packet record. flags 0x80 always, 0x40 = type definition flag (=1 for proxy types, 00a83270), 0x20 one-byte type,
// 0x10 one-byte length, bits 3..2 src form (11 absent, 00 8 bytes), bits 1..0 dst form. Long length is u24 BIG-endian.
std::vector<uint8_t> encodePacketRecord(const Record& r){
    std::vector<uint8_t> payload;writeStream(r,payload,false);
    if(payload.size()>0xffffff)throw ProxyError("packet payload exceeds 24-bit length");
    const uint64_t src=r.desc->headerCount>=1?r.header[0]:0,dst=r.desc->headerCount==2?r.header[1]:0;
    uint8_t flags=0x80|0x40;
    if(r.id<0x100)flags|=0x20;
    if(payload.size()<0x100)flags|=0x10;
    if(!src)flags|=0x0c;
    if(!dst)flags|=0x03;
    std::vector<uint8_t> out;out.push_back(flags);
    if(r.id<0x100)out.push_back(static_cast<uint8_t>(r.id));else put<uint16_t>(out,r.id);
    if(payload.size()<0x100)out.push_back(static_cast<uint8_t>(payload.size()));
    else{out.push_back(static_cast<uint8_t>(payload.size()>>16));out.push_back(static_cast<uint8_t>(payload.size()>>8));out.push_back(static_cast<uint8_t>(payload.size()));}
    if(src)put<uint64_t>(out,src);
    if(dst)put<uint64_t>(out,dst);
    out.insert(out.end(),payload.begin(),payload.end());
    return out;
}
RecordPtr decodePacketRecord(const uint8_t*& p,const uint8_t* end){
    const auto flags=take<uint8_t>(p,end);
    if(!(flags&0x80))throw ProxyError("packet record without the 0x80 flag");
    const uint16_t type=(flags&0x20)?take<uint8_t>(p,end):take<uint16_t>(p,end);
    if(type>=0x800 || !proxyClass(type))throw ProxyError("packet type is not a proxy type: "+std::to_string(type));
    uint32_t len=0;
    if(flags&0x10)len=take<uint8_t>(p,end);
    else{const uint32_t a=take<uint8_t>(p,end),b=take<uint8_t>(p,end),c=take<uint8_t>(p,end);len=(a<<16)|(b<<8)|c;}
    const auto guid=[&](uint8_t form)->uint64_t{
        if(form==3)return 0;
        if(form==0)return take<uint64_t>(p,end);
        if(form==1){const uint64_t lo=take<uint32_t>(p,end),hi=take<uint16_t>(p,end);return lo|(hi<<32);}   // 6-byte form [I]: never used by proxy types
        throw ProxyError("invalid GUID form in packet record");
    };
    const uint64_t src=guid((flags>>2)&3),dst=guid(flags&3);
    if(static_cast<size_t>(end-p)<len)throw ProxyError("packet payload truncated");
    const uint8_t* q=p;const uint8_t* qend=p+len;
    auto r=readStream(type,q,qend,false);
    p+=len;
    if(r->desc->headerCount>=1)r->header[0]=src;
    if(r->desc->headerCount==2)r->header[1]=dst;
    return r;
}
}
