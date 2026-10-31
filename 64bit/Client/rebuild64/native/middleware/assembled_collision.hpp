#pragma once
// Original SFObject StaticScheme loaded when 0127e870 fills an assembled mesh.
// Animation-only DFCL catalogs cannot represent buildings/doors/other MESHOBJECTs.
#include "mw_core.hpp"
#include "../world_collision.hpp"
#include <cstdlib>
namespace df64::mw {
namespace assembled_collision_detail {
inline std::string lower(std::string s){for(auto& c:s){if(c=='\\')c='/';else c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}return s;}
inline std::string safePath(std::string s){
    s=lower(std::move(s));if(s.empty()||s[0]=='/'||s.find(':')!=std::string::npos||s.find('\0')!=std::string::npos)throw std::runtime_error("unsafe assembled collision path");
    // Original resource XML routinely uses building//all//...; Windows treats
    // repeated INTERIOR separators as one. Check leading UNC/absolute first.
    s.erase(std::unique(s.begin(),s.end(),[](char a,char b){return a=='/'&&b=='/';}),s.end());
    for(size_t start=0;;){const auto end=s.find('/',start);const auto part=s.substr(start,end==std::string::npos?end:end-start);
        if(part.empty()||part=="."||part==".."||part.back()=='.'||part.back()==' ')throw std::runtime_error("unsafe assembled collision component");
        if(end==std::string::npos)break;start=end+1;}
    return s;
}
inline const XmlNode* at(const XmlNode* node,const char* name){return node?node->child(name):nullptr;}
inline std::string value(const XmlNode* node,const char* typed="SFString"){
    if(!node)return {};if(const auto* s=node->attr("Value"))return *s;
    return value(at(node,typed),"");
}
inline float number(const std::string& text){
    char* end=nullptr;const float x=std::strtof(text.c_str(),&end);
    if(text.empty()||!end||*end||!std::isfinite(x))throw std::runtime_error("invalid assembled collision number");return x;
}
inline uint32_t physicsType(const XmlNode* root){
    const auto name=lower(value(at(at(root,"PhysicsInformation"),"PhysicsObjectType")));
    if(name.empty())return phys::type_bits::staticObject;
    const std::map<std::string,uint32_t> names{{"static",1},{"liquid",2},{"waterfall",4},{"river",8},{"tombstone",0x10},{"ladder",0x20},{"character",0x40},
        {"mount",0x80},{"smallboat",0x100},{"tank",0x200},{"largeboat",0x400},{"elevator",0x800},{"spawnablestructure",0x1000},{"wildlife",0x2000},
        {"repulsive",0x4000},{"mediumboat",0x8000},{"targetablenoncollider",0x10000},{"seamonster",0x20000},{"bipedmonster",0x40000},{"quadpedmonster",0x80000},{"flyingmonster",0x100000}};
    const auto found=names.find(name);if(found==names.end())throw std::runtime_error("unknown assembled PhysicsObjectType: "+name);return found->second;
}
}
struct AssembledCollisionDefinition {uint32_t physicsType=1;std::shared_ptr<const phys::Shape> shape;int32_t resourceType=-1;};
struct AssembledCollisionPose {std::array<float,3> position{};std::array<float,4> rotation{0,0,0,1};};
inline std::optional<AssembledCollisionDefinition> readAssembledCollision(const std::filesystem::path& data,const std::string& key,WorldCollision& world){
    using namespace assembled_collision_detail;
    const auto name=safePath(key);if(name.rfind("xml/",0)!=0||std::filesystem::path(name).extension()!=".xml")throw std::runtime_error("assembled collision requires xml-relative definition");
    const auto base=std::filesystem::weakly_canonical(data/L"xml").wstring()+L"\\";
    const auto path=std::filesystem::weakly_canonical(data/std::filesystem::u8path(name));const auto actual=path.wstring();
    if(actual.size()<=base.size()||_wcsnicmp(actual.c_str(),base.c_str(),base.size())!=0)throw std::runtime_error("assembled definition escaped xml root");
    if(std::filesystem::file_size(path)>2*1024*1024)throw std::runtime_error("assembled collision XML size limit");
    const auto bytes=readAsset(path);std::string text(bytes.begin(),bytes.end());const auto folded=lower(text);
    if(folded.find("<!doctype")!=std::string::npos||folded.find("<!entity")!=std::string::npos)throw std::runtime_error("DTD/entity in assembled collision XML");
    const auto xml=parseXml(text);if(lower(value(at(at(xml.get(),"RenderInformation"),"ObjectType")))!="meshobject")return std::nullopt;
    const auto* collision=at(xml.get(),"CollisionInformation");const auto* scheme=at(at(collision,"CollisionModelInformation"),"StaticScheme");
    const auto kind=lower(value(at(scheme,"Type")));if(kind.empty()||kind=="sfdummycollisionscheme")return std::nullopt;
    WorldCollisionType definition;definition.physicsType=physicsType(xml.get());definition.file=safePath(value(at(scheme,"FileName")));
    const auto* bound=at(at(collision,"BoundingInformation"),"BoundingSphere");
    if(bound){const auto* center=at(at(bound,"Center"),"SFVector3");size_t i=0;for(const char* axis:{"X","Y","Z"}){
        const auto* v=center?center->attr(axis):nullptr;if(!v)throw std::runtime_error("missing assembled collision center");definition.center[i++]=number(*v);}
        definition.radius=number(value(at(bound,"Radius"),"SFFloat"));if(definition.radius<0)throw std::runtime_error("negative assembled bound");}
    if(kind=="sfaabbtreecollisionscheme"){
        definition.kind=phys::scheme_kind::aabbRender;
        const std::string suffix=".static.sfaabbtreecollisionscheme.sfc";
        if(definition.file.size()<=suffix.size()||definition.file.compare(definition.file.size()-suffix.size(),suffix.size(),suffix)!=0)throw std::runtime_error("unresolved assembled collision render-mesh binding");
        definition.mesh=definition.file.substr(0,definition.file.size()-suffix.size());
        // Both original spellings exist: <name>.static... and <name>.sfm.static...
        if(std::filesystem::path(definition.mesh).extension().empty())definition.mesh+=".sfm";
    }else if(kind=="sfspherecollisionscheme"||kind=="sfspherecollectioncollisionscheme"){
        const auto raw=readAsset(data/L"collision/partial"/std::filesystem::u8path(definition.file));BinaryReader reader(raw);
        if(reader.u8()!=0xc5)throw std::runtime_error("invalid assembled sphere header");definition.kind=reader.u8();if(reader.u8()!=0)throw std::runtime_error("invalid assembled sphere version");
        const bool single=kind=="sfspherecollisionscheme";if(definition.kind!=(single?2u:11u))throw std::runtime_error("assembled sphere kind mismatch");
        const auto count=single?1u:reader.u32();if(count>4096)throw std::runtime_error("assembled sphere count limit");
        for(uint32_t i=0;i<count;++i){phys::Sphere sphere;for(auto& v:sphere.c){v=reader.f32();if(!std::isfinite(v))throw std::runtime_error("invalid assembled sphere center");}sphere.r=reader.f32();if(!std::isfinite(sphere.r)||sphere.r<0)throw std::runtime_error("invalid assembled sphere");definition.spheres.push_back(sphere);}reader.end();
    }else throw std::runtime_error("unsupported assembled StaticScheme: "+kind);
    return AssembledCollisionDefinition{definition.physicsType,world.definitionShape(definition),world.resourceId(value(at(at(xml.get(),"GameInfo"),"ResourceType")))};
}
class AssembledMeshCollisions {
    WorldCollision& world_;std::filesystem::path root_;
    std::map<std::string,std::optional<AssembledCollisionDefinition>> definitions_;
    struct Entry {AssembledCollisionDefinition definition;uint64_t key=0;std::optional<AssembledCollisionPose> last;std::pair<uint64_t,int32_t> metadata{};};
    std::map<uint64_t,Entry> objects_;uint64_t nextKey_=uint64_t(1)<<62;
public:
    AssembledMeshCollisions(WorldCollision& world,std::filesystem::path root):world_(world),root_(std::move(root)){}
    void forget(uint64_t guid){const auto found=objects_.find(guid);if(found!=objects_.end()){world_.scene().remove(found->second.key);objects_.erase(found);}}
    void track(uint64_t guid,const std::string& key){
        const auto normalized=assembled_collision_detail::safePath(key);
        auto found=definitions_.find(normalized);if(found==definitions_.end()){
            if(definitions_.size()>=4096)throw std::runtime_error("assembled collision definition cache limit");
            found=definitions_.emplace(normalized,readAssembledCollision(root_,normalized,world_)).first;
        }
        forget(guid);if(found->second){Entry entry;entry.definition=*found->second;entry.key=++nextKey_;objects_.emplace(guid,std::move(entry));}
    }
    template<class Pose,class Metadata> void sync(Pose pose,Metadata metadata){
        for(auto& [guid,entry]:objects_){
            const auto p=pose(guid);if(!p){if(entry.last){world_.scene().remove(entry.key);entry.last.reset();}continue;}
            const auto info=metadata(guid);
            if(entry.last&&entry.last->position==p->position&&entry.last->rotation==p->rotation&&entry.metadata==info)continue;
            const auto resource=info.second>0?info.second:entry.definition.resourceType; // Original positive ObjectType overrides GameInfo.
            world_.scene().add(WorldCollision::assembledObject(entry.key,guid,info.first,resource,entry.definition.physicsType,entry.definition.shape,p->position,p->rotation));
            entry.last=*p;entry.metadata=info;
        }
    }
    size_t size()const{return objects_.size();}
    // [modern ocean round 7] the tracked actor's collision shape in its own frame (nullptr = none): hull footprints
    const phys::Shape* shape(uint64_t guid)const{const auto it=objects_.find(guid);return it==objects_.end()?nullptr:it->second.definition.shape.get();}
};
}
