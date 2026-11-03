#include "visual_integration.hpp"
#include "asset_io.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include "material_resolution.hpp"
#include <cstdlib>
#include <cstring>
#include <set>
#include <cctype>
#include "eye_motion.hpp"
#include "material_colour.hpp"
#include "mesh_swap_rule.hpp"
#include <deque>
#include "distance_timer.hpp"
#include "../../native/df64_paths.hpp"
namespace df64::visual {
namespace {
uint64_t guid(const mw::Record& r,const char* name){const auto i=r.fieldIndex(name);return i<0?0:mw::getGuid(r,static_cast<size_t>(i)).value_or(0);}
bool flag(const mw::Record& r,const char* name){const auto i=r.fieldIndex(name);return i>=0&&mw::getInt(r,static_cast<size_t>(i))!=0;}
float number(const Bytes& b,size_t p){if(p+4>b.size())throw std::runtime_error("short material");float f;std::memcpy(&f,b.data()+p,4);if(!std::isfinite(f))throw std::runtime_error("nonfinite material");return f;}
MaterialState material(const MeshMaterial& m){MaterialState v;for(size_t i=0;i<4;++i){v.ambient[i]=number(m.properties,4+i*4);v.diffuse[i]=number(m.properties,20+i*4);}v.power=number(m.properties,52);return v;}
std::string safe(std::string p){for(auto& c:p)if(c=='\\')c='/';if(p.empty()||p[0]=='/'||p.find(':')!=std::string::npos||p.find("..")!=std::string::npos||p.find('\0')!=std::string::npos)throw std::runtime_error("unsafe visual asset name");return p;}
}
struct VisualSystem::Impl {
    int traceCount=0;
    ActorDispatch& actors;ActorSpawner& spawner;const ActorDefinitions& definitions;const ShaderDefinitions& shaders;const ResourceCatalog& catalog;const WorldBindings& bindings;Host host;
    const std::filesystem::path root=df64path::data();
    std::map<uint64_t,VisualObject> objects;
    std::map<std::string,int32_t> shaderIds;std::map<int32_t,std::string> shaderNames;
    int32_t shaderId(const std::string& name){const auto key=ResourceCatalog::normalizeName(name);auto found=shaderIds.find(key);if(found!=shaderIds.end())return found->second;const auto id=static_cast<int32_t>(shaderIds.size()+1);shaderIds[key]=id;shaderNames[id]=key;return id;}
    std::map<std::string,std::weak_ptr<const StaticMesh>> meshes;
    struct Attachment {uint64_t id=0,from=0,to=0;size_t bone=0;uint32_t part=0;std::array<float,3> translation{},rotation{},scale{1,1,1};bool collision=true;uint16_t kind=0x8f;uint32_t flags=0;VisualQuat quaternion{0,0,0,1};};
    std::map<uint64_t,Attachment> attachments;
    struct Eye {uint64_t left=0,right=0,leftRelation=0,rightRelation=0;bool relation=false,controlFlag=false;VisualQuat restLeft{0,0,0,1},restRight{0,0,0,1};EyeMotion motion;};
    std::map<uint64_t,Eye> eyes;std::map<uint64_t,VisualQuat> relationRotations,eyeObjectRotations;
    struct Distance {uint64_t object=0;bool active=false,trackEnable=false,useName=false;int type=0;uint32_t track=0;double scale=0;std::string name;DistanceWindow window;};
    std::map<uint64_t,Distance> distance;

    struct Override {std::shared_ptr<const AnimationClip> clip;double time=0;bool enabled=true;};std::map<uint64_t,Override> overrides;
    mutable std::map<std::string,std::weak_ptr<const AnimationSet>> animationCache;
    Impl(ActorDispatch& a,ActorSpawner& p,const ActorDefinitions& d,const ShaderDefinitions& s,const ResourceCatalog& c,const WorldBindings& b,Host h):actors(a),spawner(p),definitions(d),shaders(s),catalog(c),bindings(b),host(std::move(h)){}
    void report(uint16_t id,const std::string& reason){mw::Unimplemented::get().report("visual",id,"equipment/visuals",reason);}
    void post(const mw::RecordPtr& r){if(host.post)host.post(*r);}
    void receipt(const mw::Record& r,uint16_t family,int32_t result,uint64_t engine=~uint64_t(0)){
        if(!flag(r,"awP")&&!(flag(r,"jse")&&result))return;auto out=mw::makeRecord(family);out->header[0]=r.header[1];
        const auto set=[&](const char* name,mw::RecordPtr v){mw::setRecord(*out,static_cast<size_t>(out->fieldIndex(name)),v);};
        set("ckF",mw::valueRecord(engine));set("pt",mw::valueRecord(guid(r,"GUID")));mw::setInt(*out,static_cast<size_t>(out->fieldIndex("cW")),result);post(out);
    }
    std::shared_ptr<const StaticMesh> load(const std::string& input){
        const auto name=safe(input);const ResourceRecord* r=catalog.byName(name);if(!r)r=catalog.byName("mesh/"+name);if(!r)r=catalog.byName("mesh/sfa/"+name);
        if(!r)throw std::runtime_error("equipment mesh absent: "+name);
        const auto path=safe(r->name);if(path.rfind("mesh/",0)!=0)throw std::runtime_error("visual resource is not a mesh");
        auto mesh=meshes[path].lock();if(!mesh){mesh=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(root/path)));meshes[path]=mesh;}return mesh;
    }
    PartState part(std::shared_ptr<const StaticMesh> mesh,const std::string& shaderName,bool enabled){
        PartState p;p.mesh=std::move(mesh);p.globalShader=shaderName;p.globalEnabled=enabled;
        for(const auto& m:p.mesh->materials){p.materials.push_back(material(m));p.materialShaders.push_back(shaderName);}return p;
    }
    VisualObject& object(uint64_t id){auto it=objects.find(id);if(it==objects.end())throw std::runtime_error("visual object absent");return it->second;}
    PartState& subset(uint64_t id,int32_t n){auto& a=object(id);if(n<0||static_cast<size_t>(n)>=a.parts.size())throw std::runtime_error("visual subset absent");return a.parts[static_cast<size_t>(n)];}
    // 2026-10-31 (native_unity32): 0xa3 / 0xa4 / 0xa7 target. The original (01320e70 for 0xa4) resolves the slot inside subset
    // SubsetID only for subset objects (render object vtbl+0x98), any other object ignores SubsetID (vtbl+0x70). The paperdoll
    // sends the OWNER's subset (Torso 1 / Arms 2 / Legs 3) for its attached item meshes (lbg.c(exb) -> bdf.c / bdf.a(dyy):
    // greaves, girdles, elbows, shoulder pads), so "visual subset absent" refused their texture and shader and they kept the
    // xml's texture_of_doom placeholder (grey in the Unity mirror) or the mesh's own tier texture. Objects without animated
    // parts: SubsetID ignored, slot = flat material slot over the parts in order (slot < 0: the first part).
    PartState& requestSubset(uint64_t id,int32_t n,int32_t& slot){
        auto& a=object(id);bool subsets=false;for(const auto& p:a.parts)if(p.mesh&&p.mesh->animated){subsets=true;break;}
        if(subsets||a.parts.empty())return subset(id,n);
        if(slot>=0){int32_t rest=slot;for(auto& p:a.parts){const auto count=static_cast<int32_t>(p.materials.size());if(rest<count){slot=rest;return p;}rest-=count;}}
        return a.parts[0];
    }
    const ShaderDefinition* shader(std::string name)const{if(auto* d=shaders.find(name))return d;name=ResourceCatalog::normalizeName(name);if(name.rfind("xml/",0)==0)name.erase(0,4);if(name.rfind("shader/",0)==0)name.erase(0,7);if(name.rfind("shaders/",0)==0)name.erase(0,8);return shaders.find(name);}
    std::vector<std::shared_ptr<const AnimationClip>> clips(uint64_t id)const{
        const auto& a=objects.at(id);const auto* d=definitions.find(a.definition);if(!d)throw std::runtime_error("actor definition absent");
        std::vector<std::shared_ptr<const AnimationClip>> result;
        for(const auto& resource:d->animations){auto owner=animationCache[resource.resolved].lock();if(!owner){owner=std::make_shared<const AnimationSet>(readAnimation(readAsset(root/safe(resource.resolved))));animationCache[resource.resolved]=owner;}if(owner->version!=2)throw std::runtime_error("uncompressed visual animation not supported");
            for(const auto& c:owner->clips)result.emplace_back(owner,&c);}
        return result;
    }
    void track(uint64_t id,const std::string& definition){
        if(objects.count(id))return;VisualObject a;a.definition=definition;
        if(actors.contains(id)){const auto* d=definitions.find(definition);if(!d)throw std::runtime_error("actor visual definition absent");for(const auto& m:actors.parts(id))a.parts.push_back(part(m,d->globalShader,d->globalEnabled));}
        else{
            const ObjectRenderBinding* match=nullptr;for(const auto& entry:bindings.entries())if(entry.second.source==definition){match=&entry.second;break;}
            if(!match){a.parts.push_back(xmlPart(definition));objects.emplace(id,std::move(a));return;}
            auto p=part(load(match->mesh),match->globalShader,match->globalEnabled);
            for(const auto& s:match->subsets)if(s.slot<p.materialShaders.size())p.materialShaders[s.slot]=s.shader;
            for(const auto& t:match->textures)if(t.slot==0)p.textures[t.subset]=t.authoredName;a.parts.push_back(std::move(p));
        }
        objects.emplace(id,std::move(a));
    }

    PartState xmlPart(const std::string& definition){
        auto path=safe(definition);if(path.rfind("xml/",0)!=0)path="xml/"+path;
        const auto bytes=readAsset(root/path);const auto xml=mw::parseXml(std::string(bytes.begin(),bytes.end()));
        const auto value=[](const mw::XmlNode* n,const char* type)->std::string{if(!n)return {};const auto* child=n->child(type);if(!child)return {};const auto* v=child->attr("Value");return v?*v:std::string{};};
        const auto* render=xml->child("RenderInformation");if(!render)throw std::runtime_error("equipment RenderInformation absent");
        const auto* files=render->child("FileName");if(!files)throw std::runtime_error("equipment mesh selector absent");
        const auto active=value(files->child("ActiveVersion"),"SFString");const auto* version=files->child(active);
        const auto mesh=value(version,"SFString");if(mesh.empty())throw std::runtime_error("equipment active mesh absent");
        const auto* shaderNode=render->child("Shaders");if(!shaderNode)throw std::runtime_error("equipment shader selector absent");
        const auto* sv=shaderNode->child(value(shaderNode->child("ActiveVersion"),"SFString"));
        const auto* global=sv?sv->child("GlobalShader"):nullptr;auto enabled=value(global,"SFBool");for(auto& c:enabled)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        auto result=part(load(mesh),value(global,"SFString"),enabled=="true");
        const auto* subsets=sv?sv->child("SubsetShaders"):nullptr;
        if(subsets)for(size_t i=0;i<result.materialShaders.size();++i){const auto* node=subsets->child("Shader"+std::to_string(i));const auto name=value(node,"SFString");if(!name.empty()){if(value(node,"SFInteger")!="1")throw std::runtime_error("equipment shader selector unsupported");result.materialShaders[i]=name;}}
        const auto* defaults=shaderNode->child("DefaultTextures");
        for(uint32_t i=0;i<result.materials.size();++i){const auto* subset=defaults?defaults->child("Subset"+std::to_string(i)):nullptr;
            const auto name=value(subset?subset->child("Texture0"):nullptr,"SFString");if(!name.empty())result.textures[i]=name;}
        return result;
    }
    int32_t textureModify(const mw::px::P164_inq& r){
        int32_t key=r.iXw;auto& p=requestSubset(r.bT,r.lh,key);const auto name=safe(r.iXx.value_or(""));
        if(!resolveDdsTexture(catalog,name)&&!catalog.byName(name)&&!catalog.byName("texture/"+name))return -1;
        const auto lower=[](std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;};
        auto next=p.textures;
        if(r.iXv&2){if(key<0||static_cast<size_t>(key)>=p.materials.size())return -1;next[static_cast<uint32_t>(key)]=name;}
        if(r.iXv&1)for(uint32_t i=0;i<p.materials.size();++i){const auto found=next.find(i);bool matched=found!=next.end()&&lower(found->second)==lower(r.iXy.value_or(""));
            if(found==next.end())for(const auto& t:p.mesh->materials[i].textureNames)matched=matched||lower(animationName(t))==lower(r.iXy.value_or(""));if(matched)next[i]=name;}
        p.textures=std::move(next);return 0;
    }
    void query(const mw::Record& r){
        const auto id=r.header[0],request=guid(r,"GUID");
        if(r.id==0x7b){const auto q=mw::px::P123_bqd::from(r);mw::px::P204_bdj out;out.ada=r.header[1];out.pt=request;out.ckF=id;ActorPlacement p;if(!host.placement||!host.placement(id,p))out.cW=-5;else{if(q.cLh&1)out.Position=mw::Vec3{p.position[0],p.position[1],p.position[2]};if(q.cLh&2)out.Rotation=mw::Quat{p.rotation[3],p.rotation[0],p.rotation[1],p.rotation[2]};}post(out.to());return;}
        if(r.id==0x6f3){mw::px::P1780_gx out;out.ada=r.header[1];out.pt=request;out.ckF=id;out.cW=-1;out.lz=std::vector<int32_t>{};out.lA=std::vector<float>{};report(r.id,"occlusion query unavailable; explicit failure response");post(out.to());return;}
        if(r.id==0x583){mw::px::P1412_avr out;out.ada=r.header[1];out.pt=request;out.ckF=id;out.cW=-1;out.blk=mw::Vec3{};out.bll=mw::Quat{1,0,0,0};report(r.id,"parking solver unavailable; explicit failure response");post(out.to());return;}
        if(r.id==0x638){mw::px::P1593_jpz out;out.ada=r.header[1];out.pt=request;out.ckF=id;out.cW=-1;out.jNQ=false;out.jNR=mw::Vec3{};report(r.id,"ground query solver unavailable; explicit failure response");post(out.to());return;}
        if(r.id==0x6bb){mw::px::P1724_kqr out;out.ada=r.header[1];out.pt=request;out.ckF=id;out.cW=-1;report(r.id,"worldbuilder road mesh unavailable; explicit failure response");post(out.to());return;}
        if(r.id==0x6e1){mw::px::P1762_cuw out;out.ada=r.header[1];out.pt=request;out.ckF=id;out.cW=-1;out.eay=mw::Vec3{};report(r.id,"authored complex bounds unavailable; explicit failure response");post(out.to());return;}
        if(r.id==0x61){mw::px::P196_hui out;out.ada=r.header[1];out.pt=request;out.ckF=0;out.iAc=std::vector<std::string>{};out.iAd=std::vector<int32_t>{};out.iAb=std::vector<double>{};
            try{if(!actors.contains(id))out.cW=-5;else for(const auto& c:clips(id)){if(c->header.size()<148)throw std::runtime_error("short animation set header");int32_t type;std::memcpy(&type,c->header.data()+144,4);out.iAc->push_back(animationName(c->header));out.iAd->push_back(type);out.iAb->push_back(c->duration);}out.iAa=static_cast<int32_t>(out.iAc->size());}
            catch(const std::exception& e){out.cW=-1;out.iAa=0;out.iAc->clear();out.iAd->clear();out.iAb->clear();report(r.id,e.what());}post(out.to());return;}
        if(r.id==0x78){mw::px::P195_jey out;out.ada=r.header[1];out.pt=request;out.ckF=0;out.dSO=std::vector<std::string>{};
            if(!actors.contains(id))out.cW=-5;else for(const auto& b:actors.mesh(id)->bones){const auto name=animationName(b.nameBytes,64);out.dSO->push_back(name);}post(out.to());return;}
        if(r.id==0x168){const auto q=mw::px::P360_hpn::from(r);mw::px::P359_cpq out;out.ada=r.header[1];out.pt=request;out.ckF=0;out.SetName=q.SetName;out.cW=-5;out.dSO=std::vector<std::string>{"ERROR"};
            try{if(actors.contains(id))for(const auto& c:clips(id))if(animationName(c->header)==q.SetName.value_or("")){out.cW=0;out.dSO=std::vector<std::string>{};for(const auto& t:c->tracks)out.dSO->push_back(animationName(t.header));break;}}catch(const std::exception& e){report(r.id,e.what());}post(out.to());return;}
        if(r.id==0xa6){const auto q=mw::px::P166_ioa::from(r);mw::px::P215_mae out;out.ada=r.header[1];out.pt=request;out.ckF=0;
            try{const auto& p=subset(id,0);out.lEG=p.globalEnabled;out.lEH=(q.aem&1)?static_cast<int32_t>(p.materials.size()):0;
                if(q.aem&2)out.lEI=std::vector<std::string>{};if(q.aem&4)out.lEJ=std::vector<int32_t>{};if(q.aem&8)out.di=std::vector<std::string>{};
                for(uint32_t i=0;i<p.materials.size();++i){const auto& name=p.globalEnabled?p.globalShader:p.materialShaders[i];if(out.lEI)out.lEI->push_back(name);if(out.lEJ)out.lEJ->push_back(shaderId(name));
                    if(out.di){const auto& textures=p.mesh->materials[i].textureNames;const auto replacement=p.textures.find(i);
                        if(q.aen==0&&replacement!=p.textures.end())out.di->push_back(replacement->second);
                        else if(q.aen>=0&&static_cast<size_t>(q.aen)<textures.size())out.di->push_back(animationName(textures[static_cast<size_t>(q.aen)]));}}
            }catch(const std::exception& e){out.cW=objects.count(id)?-1:-5;out.rX=e.what();out.lEH=0;out.lEI=std::vector<std::string>{};out.lEJ=std::vector<int32_t>{};out.di=std::vector<std::string>{};}post(out.to());return;}
    }
    int32_t meshSwap(const mw::px::P655_lbw& r){
        if(!actors.contains(r.bT))return objects.count(r.bT)?-1:-5;auto& a=object(r.bT);const bool multi=a.parts.size()>1;
        if(!((r.kUo&1)||(r.kUo&2)))return 0;if(((r.kUo&1)&&!multi)||((r.kUo&2)&&multi))return -1;
        const auto index=(r.kUo&1)?r.lh:0;if(index<0||static_cast<size_t>(index)>=a.parts.size())return -1;
        auto mesh=load(r.hhT.value_or(""));const auto& old=*actors.mesh(r.bT);
        if(!meshSwapCompatible(*mesh,old))return -1;   // no skeleton comparison in the original swap (mesh_swap_rule.hpp)
        auto& target=a.parts[static_cast<size_t>(index)];auto next=part(mesh,target.globalShader,target.globalEnabled);next.visible=target.visible;if(!target.materialShaders.empty())std::fill(next.materialShaders.begin(),next.materialShaders.end(),target.materialShaders[0]);
        // 0135b480 copies existing per-material runtime options for overlapping material indices.
        {for(size_t i=0;i<std::min(target.materials.size(),next.materials.size());++i){next.materials[i]=target.materials[i];next.materialShaders[i]=target.materialShaders[i];}next.objectMaterial=target.objectMaterial;for(const auto& t:target.textures)if(t.first<next.materials.size())next.textures.insert(t);}
        target=std::move(next);return 0;
    }
    int32_t shaderModify(const mw::px::P163_iqj& r){
        int32_t slot=r.dh;auto& p=requestSubset(r.bT,r.lh,slot);const ShaderDefinition* replacement=nullptr;
        if(r.axC&3)replacement=shader(r.Hj.value_or(""));
        if(r.axC&12){const auto found=shaderNames.find(r.axD);if(found!=shaderNames.end())replacement=shader(found->second);}
        if((r.axC&15)&&!replacement)return -1;
        if(r.axC&5)p.globalShader=replacement->name();
        if(r.axC&10){if(slot<0||static_cast<size_t>(slot)>=p.materialShaders.size())return -1;p.materialShaders[static_cast<size_t>(slot)]=replacement->name();}
        if(r.axC&16)p.globalEnabled=r.axF;return 0;
    }
    int32_t property(const mw::px::P124_kwa& r){
        auto& value=object(r.bT);if(r.jHi&1){if(!std::isfinite(r.Scale))return -1;value.scale=r.Scale;}
        if(r.jHi&2){value.visible=r.Visible;if(host.setVisibility)host.setVisibility(r.bT,r.Visible);}
        if(r.jHi&4){if(r.kMQ<0||static_cast<size_t>(r.kMQ)>=value.parts.size())return -1;value.parts[static_cast<size_t>(r.kMQ)].visible=r.Visible;}return 0;
    }
    int32_t materialModify(const mw::px::P167_li& r){
        auto& a=object(r.bT);const auto m=r.rO;
        for(auto& p:a.parts){if(m&1)p.objectMaterial.diffuse=materialColour(r.rR);if(m&4)p.objectMaterial.ambient=materialColour(r.rQ);if(m&2){if(!std::isfinite(r.Power))return -1;p.objectMaterial.power=r.Power;}}
        if(m&0x38){int32_t slot=r.rP;auto& p=requestSubset(r.bT,r.lh,slot);if(slot<0||static_cast<size_t>(slot)>=p.materials.size())return -1;auto& v=p.materials[static_cast<size_t>(slot)];
            if(m&0x20)v.ambient=materialColour(r.rQ);if(m&8)v.diffuse=materialColour(r.rR);if(m&0x10){if(!std::isfinite(r.Power))return -1;v.power=r.Power;}}
        return 0;
    }
    int32_t overrideSet(const mw::px::P357_fam& r){
        if(!actors.contains(r.bT))return -5;auto& v=overrides[r.bT];const auto mask=r.fTK;
        if(mask&1){std::shared_ptr<const AnimationClip> chosen;for(const auto& c:clips(r.bT))if(animationName(c->header)==r.coQ.value_or("")){chosen=c;break;}if(!chosen)return -1;v.clip=std::move(chosen);v.time=0;}
        if(mask&4){if(!v.clip||!std::isfinite(r.fTL))return -1;v.time=std::clamp(r.fTL,0.0,v.clip->duration);}
        if(mask&8){if(!v.clip||!std::isfinite(r.fTL))return -1;v.time=std::clamp(r.fTL,0.0,1.0)*v.clip->duration;if(v.time>=v.clip->duration)v.time=std::max(0.0,v.clip->duration-.001);}
        if(mask&2){if(!v.clip||animationName(v.clip->header)!=r.coQ.value_or(""))return -1;v.clip.reset();}
        // Binary controller update tests +0x138 == 0: the setter bits are
        // inverted relative to the old spec's inferred enable/disable labels.
        if(mask&0x10)v.enabled=false;if(mask&0x20)v.enabled=true;return 0;
    }

    int32_t eyeRequest(const mw::px::P468_dks& r){
        const auto mask=r.etT;
        if(mask&1){if(eyes.count(r.bT))return -1;Eye e;e.left=r.el.value_or(0);e.right=r.eo.value_or(0);e.leftRelation=r.em.value_or(0);e.rightRelation=r.ep.value_or(0);e.relation=(mask&0x10)!=0;
            if(e.relation){const auto l=attachments.find(e.leftRelation),right=attachments.find(e.rightRelation);if(l==attachments.end()||right==attachments.end())return -5;e.restLeft=visualYpr(l->second.rotation);e.restRight=visualYpr(right->second.rotation);}
            eyes.emplace(r.bT,std::move(e));return 0;}
        const auto found=eyes.find(r.bT);if(found==eyes.end())return -5;auto& e=found->second;
        if(mask&2){relationRotations.erase(e.leftRelation);relationRotations.erase(e.rightRelation);eyeObjectRotations.erase(e.left);eyeObjectRotations.erase(e.right);eyes.erase(found);return 0;}
        if(mask&4)e.controlFlag=true;if(mask&8)e.controlFlag=false; // original tick 0126ba80/012d07c0 does not consult +8
        if(mask&0x10)e.relation=r.etU;if(mask&0x20)e.leftRelation=r.em.value_or(0);if(mask&0x40)e.rightRelation=r.ep.value_or(0);
        if(mask&0x80)e.left=r.el.value_or(0);if(mask&0x100)e.right=r.eo.value_or(0);
        if(mask&0x200){if(r.etV<0||r.etV>3)return -1;e.motion.mode=r.etV;}if(mask&0x400)e.motion.trigger();return 0;
    }
    int32_t distanceRequest(const mw::px::P99_bbr& r,uint64_t& reply){
        const auto key=r.dt.value_or(0);const auto mask=static_cast<uint32_t>(r.bvS);
        if(mask&4){return distance.erase(key)?0:-5;}
        if(!actors.contains(r.bT))return objects.count(r.bT)?-1:-5;
        if(mask&1){if(distance.count(key)||!std::isfinite(r.bvV)||r.bvT<0||r.bvT>1||r.bvW<0||r.bvW>=static_cast<int32_t>(ActorTrackMixer::maxTracks))return -1;
            ActorPlacement pos;if(!host.placement||!host.placement(r.bT,pos))return -5;Distance d;d.object=r.bT;d.active=r.Active;d.trackEnable=r.jv;d.useName=r.bvU;d.type=r.bvT;d.track=static_cast<uint32_t>(r.bvW);d.scale=r.bvV;d.name=r.SetName.value_or("");d.window.seed(phys::fixOf(pos.position));
            if(!actors.mixer(r.bT))actors.enableTracks(r.bT,spawner.clipLibrary(object(r.bT).definition),0);distance.emplace(key,std::move(d));reply=key;return 0;}
        if(mask&2)return 0;const auto found=distance.find(key);if(found==distance.end())return -5;auto& d=found->second;
        if(mask&8)d.active=r.Active;if(mask&0x20){if(!std::isfinite(r.bvV))return -1;d.scale=r.bvV;}
        if(mask&0x10){if(r.bvT<0||r.bvT>1)return -1;d.type=r.bvT;}
        // Native +0x40 branch only assigns a track when TrackEnable is false.
        if((mask&0x40)&&!d.trackEnable){if(r.bvW<0||r.bvW>=static_cast<int32_t>(ActorTrackMixer::maxTracks))return -1;d.track=static_cast<uint32_t>(r.bvW);}
        if(mask&0x100)d.name=r.SetName.value_or("");return 0;
    }
    static bool distanceTimerPhysical(){static const bool yes=[](){char* p=nullptr;size_t n=0;_dupenv_s(&p,&n,"DF64_DISTANCE_TIMER_PHYSICAL");const bool v=p&&*p=='1';free(p);return v;}();return yes;}
    std::array<double,ActorTrackMixer::maxTracks> distanceAdvance(uint64_t id,const ActorPlacement& position){
        std::array<double,ActorTrackMixer::maxTracks> result{};auto* mixer=actors.mixer(id);
        for(auto& item:distance){auto& d=item.second;if(d.object!=id)continue;const auto current=phys::fixOf(position.position);
            if(!d.active){d.window.seed(current);continue;}
            // 0133bc80 notifies every simulated body every frame (012e5780 notify=1 -> 012e7ce0 -> 012f4960): one sample per
            // call in the default drawn mode; DF64_DISTANCE_TIMER_PHYSICAL=1 keeps the moved-frames-only gate.
            float sum=0;if(!d.window.sample(current,d.type,sum,distanceTimerPhysical()))continue;
            const double advance=std::clamp((static_cast<double>(sum)/d.window.samples.size())*d.scale,static_cast<double>(0.0001f),std::max(static_cast<double>(0.0001f),d.scale*2));
            for(size_t i=0;i<result.size();++i){const auto& t=mixer->track(i);if(!t.clip||(!d.trackEnable&&!t.enabled))continue;
                if(d.trackEnable){if(d.track==i)result[i]+=advance;}
                else if(!d.useName||animationName(t.clip->header)==d.name)result[i]+=advance;}
        }return result;
    }
    void advanceActor(uint64_t id,double now,double frameTime,bool automatic){
        if(!actors.contains(id))return;auto* mixer=actors.mixer(id);if(!mixer){if(automatic)actors.advanceTime(id,frameTime,1);return;}
        ActorPlacement p;if(!host.placement||!host.placement(id,p))return;const auto advance=distanceAdvance(id,p);
        std::array<bool,ActorTrackMixer::maxTracks> controlled{},enabled{};
        for(const auto& entry:distance){const auto& d=entry.second;if(d.object!=id||!d.active)continue;
            for(size_t i=0;i<controlled.size();++i){const auto& t=mixer->track(i);if(d.trackEnable?d.track==i:(!d.useName||(t.clip&&animationName(t.clip->header)==d.name)))controlled[i]=true;}}
        for(size_t i=0;i<controlled.size();++i)if(controlled[i]){enabled[i]=mixer->track(i).enabled;ActorTrackRequest q;q.track=static_cast<uint32_t>(i);q.mask=track_mask::enable;q.enabled=false;mixer->apply(q);}
        const double clock=std::max(now,mixer->time());if(!automatic)mixer->setTime(clock);actors.advanceTracksTo(id,clock);
        for(size_t i=0;i<controlled.size();++i)if(controlled[i]){const auto& t=mixer->track(i);ActorTrackRequest q;q.track=static_cast<uint32_t>(i);q.mask=track_mask::enable;q.enabled=enabled[i];
            if(t.clip&&advance[i]!=0&&t.clip->duration>0){const auto next=advanceActorTrack({t.position,t.forward},actorScaledDisplacement(advance[i],t.clip->duration,t.speed),t.clip->duration,static_cast<ActorPlayback>(t.playback));auto& target=const_cast<ActorTrackMixer::Track&>(mixer->track(i));target.position=next.position;target.forward=next.forward;}
            mixer->apply(q);}
        actors.advanceTracksTo(id,clock);
    }

    int32_t objectRelation(uint16_t kind,uint64_t key,uint64_t from,uint64_t to,uint32_t mask,phys::V3 delta,VisualQuat rotation,uint64_t& reply){
        const bool generic=kind==0x14c,create=kind==0x3b2||(generic&&(mask&1)),remove=generic?(mask&2)!=0:(mask&1)!=0;
        const auto flagsOf=[&]{const auto bits=generic?(mask>>1):mask;return ((bits&4)?1u:0u)|((bits&8)?2u:0u)|((bits&0x10)?4u:0u)|((bits&0x20)?8u:0u)|((bits&0x40)?16u:0u);};
        if(create){ActorPlacement a,b;if(!host.placement||!host.placement(from,a)||!host.placement(to,b))return -5;if(from==to||attachments.count(key))return -1;
            uint64_t ancestor=from;std::set<uint64_t> seen;for(;;){if(ancestor==to||!seen.insert(ancestor).second)return -1;bool found=false;for(const auto& link:attachments)if(link.second.to==ancestor){ancestor=link.second.from;found=true;break;}if(!found)break;}
            for(const auto& link:attachments)if(link.second.to==to)return -1;
            for(float x:delta)if(!std::isfinite(x)||x< -32768||x>32768){delta={};break;}
            rotation=visualNormalize(rotation);Attachment link;link.id=key;link.kind=kind;link.from=from;link.to=to;link.flags=flagsOf();link.translation=delta;link.quaternion=rotation;
            if(!generic&&(!host.attachmentPhysics||!host.attachmentPhysics(to,true,true)))return -1;attachments.emplace(key,link);reply=key;return 0;}
        const auto found=attachments.find(key);if(found==attachments.end())return -5;auto& link=found->second;if(generic?(link.kind!=0x14c):(link.kind!=0x3b2))return -1;
        if(remove){if(!generic&&host.attachmentPhysics&&!host.attachmentPhysics(link.to,false,true))return -1;attachments.erase(found);return 0;}
        if(mask&(generic?4:2)){link.flags=flagsOf();if(link.flags&(4|16))link.translation=delta;if(link.flags&8)link.quaternion=visualNormalize(rotation);}
        if(mask&(generic?0x100:0x80)){bool valid=true;for(float x:delta)valid=valid&&std::isfinite(x)&&x>=-32768&&x<=32768;if(valid)link.translation=delta;}
        if(mask&(generic?0x200:0x100)){float length=0;for(float x:rotation)length+=x*x;if(std::isfinite(length)&&std::abs(length-1)<=.001f)link.quaternion=rotation;}return 0;
    }
    int32_t attach(const mw::px::P143_hgf& r,uint64_t& reply){
        const auto translation=r.lj.value_or(mw::Vec3{});for(float f:{translation.x,translation.y,translation.z})if(!std::isfinite(f)||f< -32768||f>32768)return -1;
        if(r.hWN&1){
            const auto from=r.amv.value_or(0),to=r.amw.value_or(0);if(!objects.count(from)||!objects.count(to))return -5;if(!actors.contains(from))return -1;
            if(from==to||attachments.count(r.RelationGUID))return -1;uint64_t ancestor=from;std::set<uint64_t> chain;for(;;){if(ancestor==to||!chain.insert(ancestor).second)return -1;bool parentFound=false;for(const auto& entry:attachments)if(entry.second.to==ancestor){ancestor=entry.second.from;parentFound=true;break;}if(!parentFound)break;}const auto mesh=actors.mesh(from);const auto& bones=mesh->bones; /* bone looked up by name on the whole skeleton (01308700): monsters have 1 part, Java sends part 2; all parts share parts[0] bones */size_t bone=bones.size();
            for(size_t i=0;i<bones.size();++i)if(animationName(bones[i].nameBytes,64)==r.li.value_or("")){bone=i;break;}if(bone==bones.size())return -1;
            Attachment a;a.id=r.RelationGUID;a.from=from;a.to=to;a.bone=bone;a.part=static_cast<uint32_t>(r.lh);a.collision=r.ll;
            const auto rotation=r.lk.value_or(mw::Vec3{}),scale=r.bhH.value_or(mw::Vec3{1,1,1});a.translation={translation.x,translation.y,translation.z};a.rotation={rotation.x,rotation.y,rotation.z};a.scale={scale.x,scale.y,scale.z};
            for(float v:a.rotation)if(!std::isfinite(v))return -1;for(float v:a.scale)if(!std::isfinite(v))return -1;
            for(const auto& entry:attachments)if(entry.second.to==to)return -1;
            if(!host.attachmentPhysics||!host.attachmentPhysics(to,true,r.ll))return -1;
            attachments.emplace(a.id,a);reply=a.id;return 0; // client GUID service copies request seed even when V=true
        }
        const auto found=attachments.find(r.RelationGUID);if(found==attachments.end())return -5;
        if(r.hWN&2){if(host.attachmentPhysics&&!host.attachmentPhysics(found->second.to,false,true))return -1;relationRotations.erase(found->first);attachments.erase(found);return 0;}
        if(r.hWN&4){auto& a=found->second;const auto v=r.lk.value_or(mw::Vec3{});for(float f:{v.x,v.y,v.z})if(!std::isfinite(f))return -1;a.translation={translation.x,translation.y,translation.z};a.rotation={v.x,v.y,v.z};}return 0;
    }
};
VisualSystem::VisualSystem(ActorDispatch& a,ActorSpawner& p,const ActorDefinitions& d,const ShaderDefinitions& s,const ResourceCatalog& c,const WorldBindings& b,Host h):impl_(std::make_unique<Impl>(a,p,d,s,c,b,std::move(h))){}
VisualSystem::~VisualSystem()=default;
void VisualSystem::host(Host value){impl_->host=std::move(value);}
void VisualSystem::advanceActor(uint64_t guid,double now,double delta,bool automatic){impl_->advanceActor(guid,now,delta,automatic);}
void VisualSystem::tick(double now){
    auto& m=*impl_;if(!std::isfinite(now))throw std::runtime_error("invalid visual time");
    for(auto& item:m.eyes){auto& e=item.second;if(!m.objects.count(e.left)||!m.objects.count(e.right))continue;
        const auto rotations=e.motion.sample(static_cast<float>(now));const auto left=visualNormalize(phys::qmul(e.restLeft,rotations[0])),right=visualNormalize(phys::qmul(e.restRight,rotations[1]));
        if(e.relation){if(m.attachments.count(e.leftRelation))m.relationRotations[e.leftRelation]=left;if(m.attachments.count(e.rightRelation))m.relationRotations[e.rightRelation]=right;}
        else{m.eyeObjectRotations[e.left]=left;m.eyeObjectRotations[e.right]=right;}}
    if(!m.host.attachmentPlacement)return;
    for(const auto& entry:m.attachments){const auto& link=entry.second;ActorPlacement p;if(!m.host.placement(link.to,p))continue;const auto matrix=world(link.to,p);p.position={matrix[12],matrix[13],matrix[14]};p.rotation=visualMatrixRotation(matrix);m.host.attachmentPlacement(link.to,p);}
    for(const auto& entry:m.eyeObjectRotations){ActorPlacement p;if(m.host.placement(entry.first,p)){p.rotation=entry.second;m.host.attachmentPlacement(entry.first,p);}}
}

bool VisualSystem::handles(uint16_t id){switch(id){case 0x7b:case 0x6f3:case 0x583:case 0x638:case 0x6bb:case 0x6e1:case 0x7c:case 0x52f:case 0x90:case 0x14c:case 0x3b2:case 0x63:case 0x1d4:case 0x61:case 0xa2:case 0xa4:case 0xa3:case 0xa5:case 0xa6:case 0xa7:case 0x28f:case 0x165:case 0x8f:case 0x78:case 0x168:case 0x6ed:return true;default:return false;}}
void VisualSystem::track(uint64_t id,const std::string& key){try{impl_->track(id,key);}catch(const std::exception& e){impl_->report(0xad,key+": "+e.what());}}
void VisualSystem::forget(uint64_t id){auto& m=*impl_;for(auto i=m.attachments.begin();i!=m.attachments.end();)if(i->second.from==id||i->second.to==id){if(m.host.attachmentPhysics)(void)m.host.attachmentPhysics(i->second.to,false,true);i=m.attachments.erase(i);}else ++i;m.objects.erase(id);m.overrides.erase(id);for(auto i=m.distance.begin();i!=m.distance.end();)if(i->second.object==id)i=m.distance.erase(i);else ++i;for(auto i=m.eyes.begin();i!=m.eyes.end();)if(i->first==id||i->second.left==id||i->second.right==id){m.relationRotations.erase(i->second.leftRelation);m.relationRotations.erase(i->second.rightRelation);m.eyeObjectRotations.erase(i->second.left);m.eyeObjectRotations.erase(i->second.right);i=m.eyes.erase(i);}else ++i;}
bool VisualSystem::renderable(uint64_t id)const{return impl_->objects.count(id)!=0;}
VisualObject& VisualSystem::object(uint64_t id){return impl_->object(id);}
const ShaderDefinition* VisualSystem::shader(const std::string& name)const{return impl_->shader(name);}
std::optional<uint64_t> VisualSystem::attachmentParent(uint64_t id)const{
    for(const auto& entry:impl_->attachments)if(entry.second.to==id)return entry.second.from;return std::nullopt;
}
std::optional<VisualSystem::AttachmentLink> VisualSystem::attachmentLink(uint64_t id)const{
    for(const auto& entry:impl_->attachments)if(entry.second.to==id)return AttachmentLink{entry.second.from,entry.second.kind==0x8f?static_cast<int32_t>(entry.second.bone):-1};return std::nullopt;
}
void VisualSystem::forEachAttachmentLink(const std::function<void(uint64_t,const AttachmentLink&)>& visit)const{
    for(const auto& entry:impl_->attachments)visit(entry.second.to,AttachmentLink{entry.second.from,entry.second.kind==0x8f?static_cast<int32_t>(entry.second.bone):-1});
}
std::string VisualSystem::meshName(const StaticMesh* mesh)const{
    if(!mesh)return {};for(const auto& [path,weak]:impl_->meshes){const auto alive=weak.lock();if(alive&&alive.get()==mesh)return path;}return impl_->spawner.meshPath(mesh);
}
bool VisualSystem::visible(uint64_t id)const{auto& m=*impl_;std::set<uint64_t> seen;for(;;){if(!seen.insert(id).second)return false;if(m.host.visible&&!m.host.visible(id))return false;if(const auto object=m.objects.find(id);object!=m.objects.end()&&!object->second.visible)return false;bool parent=false;for(const auto& link:m.attachments)if(link.second.to==id){id=link.second.from;parent=true;break;}if(!parent)return true;}}
std::vector<ActorMatrix> VisualSystem::pose(uint64_t id)const{
    auto& m=*impl_;auto result=m.actors.pose(id);const auto found=m.overrides.find(id);if(found==m.overrides.end()||!found->second.enabled||!found->second.clip)return result;
    // Override contributes its authored bones; reconstruct local transforms from
    // base global pose so children without override tracks retain local animation.
    const auto& bones=m.actors.mesh(id)->bones;std::vector<ActorMatrix> local(bones.size());
    for(size_t i=0;i<bones.size();++i){local[i]=result[i];if(i)local[i]=actorMultiply(result[i],actorInverse(result[bones[i].parent]));}
    for(const auto& track:found->second.clip->tracks){if(track.boneId>=bones.size())throw std::runtime_error("override bone out of range");auto b=bones[track.boneId];const auto sample=sampleCompressedBone(track,found->second.clip->duration,found->second.time);
        b.position={};std::copy_n(sample.begin()+3,4,b.rotation.begin());const auto rotation=actorReferenceLocal(b,false);auto& target=local[track.boneId];
        const std::array<float,3> p{target[12],target[13],target[14]};target[12]=target[13]=target[14]=0;target=actorMultiply(target,rotation);target[12]=p[0];target[13]=p[1];target[14]=p[2];}
    std::vector<bool> done(bones.size());for(size_t n=0;n<bones.size();++n){bool advanced=false;for(size_t i=0;i<bones.size();++i)if(!done[i]&&(!i||done[bones[i].parent])){result[i]=i?actorMultiply(local[i],result[bones[i].parent]):local[i];done[i]=true;advanced=true;}if(!advanced)break;}return result;
}
ActorMatrix VisualSystem::world(uint64_t id,const ActorPlacement& placement)const{
    auto& m=*impl_;std::set<uint64_t> visited;
    const auto resolve=[&](auto&& self,uint64_t current,const ActorPlacement& fallback)->ActorMatrix{
        if(!visited.insert(current).second)throw std::runtime_error("visual attachment cycle");
        for(const auto& entry:m.attachments)if(entry.second.to==current){const auto& a=entry.second;ActorPlacement parent;if(!m.host.placement||!m.host.placement(a.from,parent))break;
            const auto parentWorld=self(self,a.from,parent);
            if(a.kind!=0x8f){ActorPlacement out;const phys::V3 anchor{parentWorld[12],parentWorld[13],parentWorld[14]};const auto anchorRotation=visualMatrixRotation(parentWorld);out.position=anchor;out.rotation=anchorRotation;
                if(a.flags&16){out.position=phys::fvec(phys::fadd(phys::fixOf(anchor),phys::fixOf(phys::rotate(anchorRotation,a.translation))));if(a.kind==0x3b2)out.rotation=phys::qmul(a.quaternion,anchorRotation);}
                if(a.flags&8)out.rotation=phys::qmul(a.quaternion,anchorRotation);
                if(a.flags&4)out.position=phys::fvec(phys::fadd(phys::fixOf(anchor),phys::fixOf(a.translation)));
                if(a.flags&1)out.position=anchor;if(a.flags&2)out.rotation=anchorRotation;auto matrix=actorPlacementMatrix(out);if(const auto item=m.objects.find(current);item!=m.objects.end()){const float scale=item->second.scale;ActorMatrix scaling{scale,0,0,0,0,scale,0,0,0,0,scale,0,0,0,0,1};matrix=actorMultiply(scaling,matrix);}return matrix;}
            const auto bones=pose(a.from);if(a.bone>=bones.size())throw std::runtime_error("attachment bone absent");
            const float x=a.rotation[0]*.5f,y=a.rotation[1]*.5f,z=a.rotation[2]*.5f;const float sx=std::sin(x),cx=std::cos(x),sy=std::sin(y),cy=std::cos(y),sz=std::sin(z),cz=std::cos(z);
            ActorPlacement offset;offset.position=a.translation;offset.rotation={cy*sx*cz+sy*cx*sz,sy*cx*cz-cy*sx*sz,cy*cx*sz-sy*sx*cz,cy*cx*cz+sy*sx*sz};if(const auto eye=m.relationRotations.find(a.id);eye!=m.relationRotations.end())offset.rotation=eye->second;
            ActorMatrix scale{a.scale[0],0,0,0,0,a.scale[1],0,0,0,0,a.scale[2],0,0,0,0,1};
            auto frame=actorMultiply(bones[a.bone],actorMultiply(actorContainerScale(),parentWorld));
            // Bone position is in metres. Rotation must not carry the skeleton's
            // inches-to-metres basis scale into the follower mesh (012f45f0).
            for(size_t row=0;row<3;++row){const size_t k=row*4;const float length=std::sqrt(frame[k]*frame[k]+frame[k+1]*frame[k+1]+frame[k+2]*frame[k+2]);if(length<1e-8f)throw std::runtime_error("degenerate attachment frame");for(size_t j=0;j<3;++j)frame[k+j]/=length;}
            if(std::abs(offset.position[0])<=.001f&&std::abs(offset.position[1])<=.001f&&std::abs(offset.position[2])<=.001f)offset.position={};
            return actorMultiply(actorMultiply(scale,actorPlacementMatrix(offset)),frame);
        }
        auto value=fallback;if(const auto eye=m.eyeObjectRotations.find(current);eye!=m.eyeObjectRotations.end())value.rotation=eye->second;auto matrix=actorPlacementMatrix(value);const auto found=m.objects.find(current);if(found!=m.objects.end()){const float scale=found->second.scale;ActorMatrix scaling{scale,0,0,0,0,scale,0,0,0,0,scale,0,0,0,0,1};matrix=actorMultiply(scaling,matrix);}return matrix;
    };return resolve(resolve,id,placement);
}
bool VisualSystem::dispatch(const mw::Record& r,double){
    if(!handles(r.id))return false;auto& m=*impl_;int32_t result=0;uint16_t family=0xd8;uint64_t engine=0;
    if(r.id==0x52f)return true; // exact original no-op wrapper
    if(r.id==0xa2){m.report(r.id,"unknown abstract shader request; no receipt");return true;}
    if(r.id==0x7b||r.id==0x6f3||r.id==0x583||r.id==0x638||r.id==0x6bb||r.id==0x6e1||r.id==0x61||r.id==0xa6||r.id==0x78||r.id==0x168){m.query(r);return true;}
    try{switch(r.id){
    case 0x7c:family=0xcb;engine=~uint64_t(0);result=m.property(mw::px::P124_kwa::from(r));break;
    case 0x90:{const auto q=mw::px::P144_clc::from(r);const auto v=q.DeltaPos.value_or(mw::Vec3{});const auto rot=q.DeltaRot.value_or(mw::Quat{1,0,0,0});family=0xdd;engine=~uint64_t(0);result=m.objectRelation(r.id,q.RelationGUID,q.amv.value_or(0),q.amw.value_or(0),static_cast<uint32_t>(q.dIO),{v.x,v.y,v.z},{rot.x,rot.y,rot.z,rot.w},engine);break;}
    case 0x3b2:{const auto q=mw::px::P946_lcu::from(r);const auto v=q.DeltaPos.value_or(mw::Vec3{});const auto rot=q.DeltaRot.value_or(mw::Quat{1,0,0,0});family=0xdd;engine=~uint64_t(0);result=m.objectRelation(r.id,q.RelationGUID,q.amv.value_or(0),q.amw.value_or(0),static_cast<uint32_t>(q.dIO),{v.x,v.y,v.z},{rot.x,rot.y,rot.z,rot.w},engine);break;}
    case 0x14c:{const auto q=mw::px::P332_fqy::from(r);const auto v=q.DeltaPos.value_or(mw::Vec3{});const auto rot=q.DeltaRot.value_or(mw::Quat{1,0,0,0});family=0xdd;engine=~uint64_t(0);result=m.objectRelation(r.id,q.RelationGUID,q.amv.value_or(0),q.amw.value_or(0),static_cast<uint32_t>(q.gPA),{v.x,v.y,v.z},{rot.x,rot.y,rot.z,rot.w},engine);break;}
    case 0x63:family=0xc2;engine=~uint64_t(0);result=m.distanceRequest(mw::px::P99_bbr::from(r),engine);break;
    case 0x1d4:family=0xc2;engine=~uint64_t(0);result=m.eyeRequest(mw::px::P468_dks::from(r));break;
    case 0x28f:result=m.meshSwap(mw::px::P655_lbw::from(r));break;
    case 0xa4:{const auto p=mw::px::P164_inq::from(r);wchar_t f[2]{};if(m.traceCount<100&&GetEnvironmentVariableW(L"DF64_PROFILE",f,2)&&f[0]==L'1'){++m.traceCount;mw::logInfo("VisualRequest","texture actor "+std::to_string(p.bT)+" part "+std::to_string(p.lh)+" key "+std::to_string(p.iXw)+" mask "+std::to_string(p.iXv)+" name "+p.iXx.value_or("<null>"));}result=m.textureModify(p);break;}
    case 0xa3:result=m.shaderModify(mw::px::P163_iqj::from(r));break;
    case 0xa7:{const auto p=mw::px::P167_li::from(r);wchar_t f[2]{};if(m.traceCount<200&&GetEnvironmentVariableW(L"DF64_PROFILE",f,2)&&f[0]==L'1'){++m.traceCount;std::string ambient="<null>";if(p.rQ){const auto a=materialColour(p.rQ);ambient=std::to_string(a[0])+","+std::to_string(a[1])+","+std::to_string(a[2])+","+std::to_string(a[3]);}mw::logInfo("VisualRequest","material actor "+std::to_string(p.bT)+" part "+std::to_string(p.lh)+" material "+std::to_string(p.rP)+" mask "+std::to_string(p.rO)+" ambient "+ambient);}result=m.materialModify(p);break;}
    case 0xa5:{const auto p=mw::px::P165_ot::from(r);if(p.Kb&1)m.object(p.bT).shadow=p.Kc;break;}
    case 0x8f:family=0xdd;engine=~uint64_t(0);result=m.attach(mw::px::P143_hgf::from(r),engine);break;
    case 0x165:family=0xc2;engine=~uint64_t(0);result=m.overrideSet(mw::px::P357_fam::from(r));break;
    case 0x6ed:break; // editor reload: immutable original shader sources, no-op permitted by spec
    default:break;
    }}catch(const std::exception& e){result=m.objects.count(r.header[0])?-1:-5;m.report(r.id,e.what());}
    m.receipt(r,family,result,engine);return true;
}
}
