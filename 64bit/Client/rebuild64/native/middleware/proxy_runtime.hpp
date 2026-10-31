#pragma once
// Table-driven proxy layer of the x64 SFMiddleWare (PLAYABLE_DESIGN.md 1.2). The tables are generated from
// Source/catalog by tools/compile_proxy_table.py (out/generated/proxy_table.gen.cpp); this header is the runtime
// that interprets them:
//   - Record: one proxy instance (id, header GUIDs, payload fields in the original binding/wire order);
//   - wire codec (writeStream/readStream of the original proxies, Source/notes/proxy_serialization_rules.md 2-5);
//   - JNI conversion (fromJava/toJava by cached jfieldIDs) in proxy_jni.hpp.
// The x64 representation never reinterprets the 32-bit proxy struct; FieldDesc::offset is evidence only.
#include <array>
#include <cstdint>
#include <memory>
#include <optional>
#include <stdexcept>
#include <string>
#include <variant>
#include <vector>
namespace df64::mw {
enum class Sig : uint8_t { Bool, Byte, Short, Char, Int, Float, Long, Double, String, Object, ArrString, ArrObject, ArrInt, ArrFloat, ArrLong, ArrDouble, ArrBool, ArrByte };
struct Record;
using RecordPtr=std::shared_ptr<Record>;
// monostate = null / absent (conditional field not on the wire: the original proxy keeps its ctor default, zero).
using Value=std::variant<std::monostate,int64_t,double,std::string,RecordPtr,std::vector<std::string>,std::vector<RecordPtr>,std::vector<int64_t>,std::vector<double>>;
using Condition=bool(*)(const Record&);
struct FieldDesc {
    const char* name;        // bound Java field name (obfuscated build-1048 names)
    const char* jniSig;      // JNI signature used by GetFieldID
    Sig sig;
    int8_t nullable;         // -1 scalar, 0 null not permitted, 1 null permitted (per-field flag of the original writers)
    uint16_t offset;         // original 32-bit proxy struct offset (evidence for identity only); 0xffff unknown
    Condition present;       // nullptr = always on the wire; otherwise the original writeStream test
    const char* presentText; // original present_if text (diagnostics)
};
struct ProxyClassDesc {
    uint16_t id;             // proxy id = packet type = native dispatch id
    uint16_t root;           // proxy id of the top-most proxied Java ancestor (queue / router key, [I])
    uint16_t parent;         // nearest proxied ancestor (0 = none)
    int32_t javaMessageId;   // Java super(id) when the catalog has it, else -1 (never on the wire)
    const char* javaClass;   // JNI class name
    const char* shortName;
    uint8_t headerCount;     // k: leading SFGUID fields carried in the packet header (0/1/2)
    const char* header[2];
    const FieldDesc* fields;
    uint16_t fieldCount;
    const char* originalInit;// original per-class init function (address in the unpatched DLL)
    const char* vtable;      // original vtable address
};
const ProxyClassDesc* proxyClass(uint16_t id);            // generated
const ProxyClassDesc* proxyClassList(size_t& count);      // generated
namespace roots {
constexpr uint16_t message=0x188,response=0xc0,aiResponse=0x465,resourceResponse=0xba,renderResponse=0x124,inputResponse=0x214,
    windowResponse=0x10,middlewareMessage=0x40,windowRequest=0x23,inputRequest=0x20e,engineRequest=78;
}
// Common value objects (proxy ids 240/278/277/238/239/275/276); wire order is the binding order.
struct Vec2 {float x=0,y=0;};
struct Vec3 {float x=0,y=0,z=0;};
struct Color {float b=0,g=0,r=0;};                // SFColor wire order B,G,R
struct ColorRGBA {float a=0,b=0,g=0,r=0;};        // SFColorRGBA wire order a,b,g,r
struct Quat {float w=1,x=0,y=0,z=0;};             // Java jei: jxk (=w), x, y, z
struct GameTime {double frameTime=0;int32_t tickCount=0;double totalTime=0;};
namespace value_ids {constexpr uint16_t guid=240,vec3=278,vec2=277,color=238,colorRGBA=239,quat=275,gameTime=276;}

struct ProxyError : std::runtime_error {using std::runtime_error::runtime_error;};
struct Record {
    uint16_t id=0;
    const ProxyClassDesc* desc=nullptr;
    std::array<uint64_t,2> header{};      // H[0] = packet src, H[1] = packet dst (absent = 0)
    std::vector<Value> fields;            // desc->fieldCount entries
    explicit Record(uint16_t proxyId);
    uint16_t root()const{return desc->root;}
    const char* name()const{return desc->shortName;}
    int fieldIndex(const char* name)const;   // -1 if absent
};
RecordPtr makeRecord(uint16_t id);

// ----- accessors used by the generated structs and conditions -----
int64_t iv(const Record& r,size_t i);   // integer value of an earlier scalar field (absent = 0)
int64_t getInt(const Record& r,size_t i);
double getReal(const Record& r,size_t i);
std::optional<std::string> getString(const Record& r,size_t i);
RecordPtr getRecord(const Record& r,size_t i);
std::optional<uint64_t> getGuid(const Record& r,size_t i);
std::optional<Vec3> getVec3(const Record& r,size_t i);
std::optional<Vec2> getVec2(const Record& r,size_t i);
std::optional<Color> getColor(const Record& r,size_t i);
std::optional<ColorRGBA> getColorRGBA(const Record& r,size_t i);
std::optional<Quat> getQuat(const Record& r,size_t i);
std::optional<GameTime> getGameTime(const Record& r,size_t i);
std::optional<std::vector<std::string>> getStrings(const Record& r,size_t i);
std::optional<std::vector<RecordPtr>> getRecords(const Record& r,size_t i);
std::optional<std::vector<uint64_t>> getGuids(const Record& r,size_t i);
std::optional<std::vector<Vec3>> getVec3s(const Record& r,size_t i);
std::optional<std::vector<Vec2>> getVec2s(const Record& r,size_t i);
std::optional<std::vector<Color>> getColors(const Record& r,size_t i);
std::optional<std::vector<ColorRGBA>> getColorRGBAs(const Record& r,size_t i);
std::optional<std::vector<Quat>> getQuats(const Record& r,size_t i);
std::optional<std::vector<GameTime>> getGameTimes(const Record& r,size_t i);
template<class T> std::optional<std::vector<T>> getArray(const Record& r,size_t i){
    const auto& v=r.fields.at(i);
    if(std::holds_alternative<std::monostate>(v))return std::nullopt;
    std::vector<T> out;
    if(const auto* a=std::get_if<std::vector<int64_t>>(&v)){for(auto x:*a)out.push_back(static_cast<T>(x));return out;}
    if(const auto* a=std::get_if<std::vector<double>>(&v)){for(auto x:*a)out.push_back(static_cast<T>(x));return out;}
    throw ProxyError(std::string("field is not a primitive array: ")+r.desc->fields[i].name);
}
void setInt(Record& r,size_t i,int64_t v);
void setReal(Record& r,size_t i,double v);
void setString(Record& r,size_t i,const std::optional<std::string>& v);
void setRecord(Record& r,size_t i,const RecordPtr& v);
void setStrings(Record& r,size_t i,const std::optional<std::vector<std::string>>& v);
void setRecords(Record& r,size_t i,const std::optional<std::vector<RecordPtr>>& v);
RecordPtr valueRecord(uint64_t guid);
RecordPtr valueRecord(const Vec3& v);
RecordPtr valueRecord(const Vec2& v);
RecordPtr valueRecord(const Color& v);
RecordPtr valueRecord(const ColorRGBA& v);
RecordPtr valueRecord(const Quat& v);
RecordPtr valueRecord(const GameTime& v);
template<class T> void setValue(Record& r,size_t i,const std::optional<T>& v){if(v)setRecord(r,i,valueRecord(*v));else r.fields.at(i)=std::monostate{};}
template<class T> void setValues(Record& r,size_t i,const std::optional<std::vector<T>>& v){
    if(!v){r.fields.at(i)=std::monostate{};return;}
    std::vector<RecordPtr> out;for(const auto& x:*v)out.push_back(valueRecord(x));r.fields.at(i)=std::move(out);
}
template<class T> void setArray(Record& r,size_t i,const std::optional<std::vector<T>>& v){
    if(!v){r.fields.at(i)=std::monostate{};return;}
    const auto s=r.desc->fields[i].sig;
    if(s==Sig::ArrFloat || s==Sig::ArrDouble){std::vector<double> out;for(auto x:*v)out.push_back(static_cast<double>(x));r.fields.at(i)=std::move(out);}
    else{std::vector<int64_t> out;for(auto x:*v)out.push_back(static_cast<int64_t>(x));r.fields.at(i)=std::move(out);}
}
void requireId(const Record& r,uint16_t id);

// ----- wire codec (payload of one proxy; proxy_serialization_rules.md section 5) -----
// writeStream(withHeader=false) is the top-level packet payload; nested objects carry their header GUIDs inline.
void writeStream(const Record& r,std::vector<uint8_t>& out,bool withHeader);
RecordPtr readStream(uint16_t id,const uint8_t*& p,const uint8_t* end,bool withHeader);
// Net::Packet record (00a82ca0 / 00a825b0): flags | type | len | [src] | [dst] | payload. Proxy types never use the
// 6-byte GUID form and have no fixed size.
std::vector<uint8_t> encodePacketRecord(const Record& r);
RecordPtr decodePacketRecord(const uint8_t*& p,const uint8_t* end);
}
