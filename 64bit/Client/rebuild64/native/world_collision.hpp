#pragma once
// Static collision world for the native physics (chunk C) and the spawn placement queries (013de9d0).
// Objects: terrain placements (AABB tree over the .ter index buffer) and streamed level objects (props: AABB trees over
// the .sfm index buffer (0x0c) or with own geometry (0x2c), sphere schemes). The level objects follow the level
// database insertion (WorldLevelStreamer present flags): collision exists exactly for the inserted objects. Terrain
// is not part of the streamed set here (the renderer keeps the all-world terrain path); terrain tiles are added lazily
// around simulated bodies and spawn queries and kept. Catalog: tools/compile_world_collision.py (DFWC v2).
// Port choices (not original): uniform grid instead of the sphere trees world+0x14c/+0x164, synchronous shape loads
// on insertion, terrain kept resident once touched. See PLAYABLE_C_PHYSICS.md.
#include "physics_sim.hpp"
#include "spawn_placement.hpp"
#include "static_mesh.hpp"
#include "terrain.hpp"
#include "world_transform.hpp"
#include "asset_io.hpp"
#include <cstdlib>
#include <filesystem>
#include <cctype>
#include <algorithm>
#include <set>
#include <string>
namespace df64 {
struct WorldCollisionType {
    uint32_t typeId=0,physicsType=phys::type_bits::staticObject,kind=phys::scheme_kind::dummy;std::string file,mesh;
    int32_t resourceType=-1; // GameInfo ResourceType, never the archive/world type ID.
    std::array<float,3> center{};float radius=0.0f;std::vector<phys::Sphere> spheres;
};
struct ActorPhysicsInfo {uint32_t physicsType=phys::type_bits::character;int32_t resourceType=-1;phys::WaterTransition water;};
class WorldCollisionCatalog {
    std::map<uint32_t,WorldCollisionType> types_;std::map<std::string,ActorPhysicsInfo> actors_;
    std::map<std::string,int32_t> resourceNames_;
    static std::string text(BinaryReader& r){const auto n=r.count(1);if(n>4096)throw std::runtime_error("collision catalog string limit");const auto b=r.take(n);return {b.begin(),b.end()};}
public:
    explicit WorldCollisionCatalog(const Bytes& bytes){
        BinaryReader r(bytes);if(r.u32()!=0x43574644)throw std::runtime_error("invalid world collision catalog");
        if(r.u32()!=2)throw std::runtime_error("world collision catalog requires v2 GameInfo IDs; regenerate with build.ps1");
        const auto types=r.u32(),actors=r.u32();if(types>200000 || actors>100000)throw std::runtime_error("world collision catalog limits");
        for(uint32_t i=0;i<types;++i){
            WorldCollisionType t;t.typeId=r.u32();t.physicsType=r.u32();t.resourceType=static_cast<int32_t>(r.u32());
            t.kind=r.u32();t.file=text(r);t.mesh=text(r);
            for(auto& f:t.center)f=r.f32();t.radius=r.f32();const auto n=r.u32();if(n>4096)throw std::runtime_error("collision sphere limit");
            for(uint32_t k=0;k<n;++k){phys::Sphere s;for(auto& f:s.c)f=r.f32();s.r=r.f32();t.spheres.push_back(s);}
            types_[t.typeId]=std::move(t);
        }
        for(uint32_t i=0;i<actors;++i){
            const auto source=text(r);ActorPhysicsInfo a;a.physicsType=r.u32();
            a.resourceType=static_cast<int32_t>(r.u32());
            a.water.submerged=r.f32();a.water.surface=r.f32();a.water.touching=r.f32();a.water.floating=r.f32();actors_[source]=a;
        }
        {const auto count=r.u32();if(count>250000)throw std::runtime_error("game resource name count limit");
            for(uint32_t i=0;i<count;++i){const auto name=text(r);const auto value=static_cast<int32_t>(r.u32());if(name.empty()||value<=0||!resourceNames_.emplace(name,value).second)throw std::runtime_error("invalid game resource name entry");}}
        r.end();
    }
    const WorldCollisionType* type(uint32_t id)const{const auto it=types_.find(id);return it==types_.end()?nullptr:&it->second;}
    // [ships 2026-11-01] the original resource tree spells the hull definitions "prop//all//boats_playercontrolled//..." (the
    // engine path "xml/prop//all//..."); the catalog keys are single-slash: fold backslashes and repeated '/' (and case) before the lookup.
    static std::string normalizedSource(std::string s){
        for(auto& c:s){if(c=='\\')c='/';else c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));}
        s.erase(std::unique(s.begin(),s.end(),[](char a,char b){return a=='/'&&b=='/';}),s.end());return s;}
    const ActorPhysicsInfo* actor(const std::string& source)const{
        auto it=actors_.find(source);
        if(it==actors_.end()){const auto n=normalizedSource(source);if(n!=source)it=actors_.find(n);}
        return it==actors_.end()?nullptr:&it->second;}
    int32_t resourceId(std::string name)const{for(auto& c:name)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));const auto found=resourceNames_.find(name);return found==resourceNames_.end()?-1:found->second;}
    size_t types()const{return types_.size();}
};
class WorldCollision final : public SpawnCollisionWorld {
public:
    struct TerrainTile {LevelObject placement;std::array<float,6> box{};bool added=false;};
    struct Stats {size_t staticObjects=0,levelObjects=0,terrainTiles=0,shapes=0,shapeFailures=0,noCollision=0,overlayShapes=0;};
    using Report=std::function<void(uint32_t typeId,const std::string& what)>;
private:
    std::filesystem::path root_,overlay_;const WorldCollisionCatalog& catalog_;phys::StaticScene scene_;
    std::map<uint32_t,std::shared_ptr<const phys::Shape>> shapes_;std::set<uint32_t> failed_;
    std::vector<TerrainTile> terrain_;std::set<uint64_t> terrainKeys_;
    std::map<std::string,uint32_t> levelOrdinals_;std::set<uint64_t> levelKeys_;
    const phys::Simulation* sim_=nullptr;Report report_;Stats stats_;
    static constexpr uint64_t kTerrainKey=1ull<<63;
    static std::array<float,9> rotationRows(const LevelObject& o){
        const auto m=placementMatrix(o);return {m[0],m[1],m[2],m[4],m[5],m[6],m[8],m[9],m[10]};
    }
    std::shared_ptr<const phys::Shape> loadShape(const WorldCollisionType& t){
        auto shape=std::make_shared<phys::Shape>();shape->kind=t.kind;shape->boundCenter=t.center;shape->boundRadius=t.radius;
        if(t.kind==phys::scheme_kind::sphere || t.kind==phys::scheme_kind::sphereCollection){shape->spheres=t.spheres;return shape;}
        if(t.kind!=phys::scheme_kind::aabbRender && t.kind!=phys::scheme_kind::aabbOwn)return shape;
        auto mesh=std::make_shared<phys::TriangleMesh>();
        // DF64 collision overlay (DF64_COLLISION_OVERLAY, off by default): <overlay>/collision/partial/<file> wins when present.
        auto schemePath=root_/L"collision/partial"/std::filesystem::u8path(t.file);
        if(!overlay_.empty()){std::error_code ec;const auto o=overlay_/L"collision/partial"/std::filesystem::u8path(t.file);if(std::filesystem::is_regular_file(o,ec)){schemePath=o;++stats_.overlayShapes;}}
        mesh->tree=readCollision(readAsset(schemePath));
        if(mesh->tree.ownsGeometry){mesh->vertices=mesh->tree.vertices;mesh->indices=mesh->tree.indices;}
        else{
            const auto meshPath=root_/L"mesh"/std::filesystem::u8path(t.mesh);
            if(std::filesystem::path(t.mesh).extension()==".ter"){const auto ter=readTerrain(readAsset(meshPath));for(const auto& v:ter.vertices)mesh->vertices.push_back(v.position);mesh->indices=ter.indices;}
            else{const auto sfm=readStaticMesh(readAsset(meshPath));mesh->vertices=sfm.positions;mesh->indices=sfm.indices;}
        }
        for(auto item:mesh->tree.items)if(uint64_t(item)+2>=mesh->indices.size())throw std::runtime_error("collision item outside the index buffer");
        shape->mesh=std::move(mesh);return shape;
    }
    // World AABB of a placed shape (tree root box, or sphere bounds) through the placement rotation.
    static std::array<float,6> worldBox(const phys::StaticObject& o){
        std::array<float,6> local{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
        if(o.shape->mesh && !o.shape->mesh->tree.nodes.empty())local=o.shape->mesh->tree.nodes[0].box;
        else for(const auto& s:o.shape->spheres)for(size_t a=0;a<3;++a){local[a]=std::min(local[a],s.c[a]-s.r);local[a+3]=std::max(local[a+3],s.c[a]+s.r);}
        if(local[0]>local[3])local={-o.shape->boundRadius,-o.shape->boundRadius,-o.shape->boundRadius,o.shape->boundRadius,o.shape->boundRadius,o.shape->boundRadius};
        std::array<float,6> box{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};const auto p=phys::fvec(o.fixed);
        for(int corner=0;corner<8;++corner){
            const phys::V3 l{local[(corner&1)?3:0],local[(corner&2)?4:1],local[(corner&4)?5:2]};const auto w=phys::add(o.toWorldDir(l),p);
            for(size_t a=0;a<3;++a){box[a]=std::min(box[a],w[a]-0.01f);box[a+3]=std::max(box[a+3],w[a]+0.01f);}
        }
        return box;
    }
    bool place(uint64_t key,const LevelObject& o){
        const auto* t=catalog_.type(o.typeId);
        if(!t){if(report_)report_(o.typeId,"no collision catalog entry");++stats_.noCollision;return false;}
        if(t->kind==phys::scheme_kind::dummy){++stats_.noCollision;return false;}
        const auto sh=shape(o.typeId);if(!sh)return false;
        phys::StaticObject s;s.key=key;s.engineGuid=(uint64_t(o.space)<<32)|o.guid;s.typeId=o.typeId;s.physicsType=t->physicsType;s.resourceType=t->resourceType;
        s.fixed=phys::fixOf(o.position);s.rot=rotationRows(o);s.shape=sh;s.box=worldBox(s);
        scene_.add(std::move(s));return true;
    }
public:
    WorldCollision(std::filesystem::path dataRoot,const WorldCollisionCatalog& catalog,std::filesystem::path overlay={})
        :root_(std::move(dataRoot)),overlay_(std::move(overlay)),catalog_(catalog){}
    // DF64 (not original): DF64_COLLISION_OVERLAY=<folder> (a data_trees_v1 style overlay with collision/partial/*.sfc); empty when unset.
    static std::wstring environment(const wchar_t* name){wchar_t* v=nullptr;size_t n=0;std::wstring out;if(_wdupenv_s(&v,&n,name)==0&&v){out=v;}std::free(v);return out;}
    static std::filesystem::path overlayFromEnvironment(){
        const auto v=environment(L"DF64_COLLISION_OVERLAY");if(v.empty())return {};
        std::error_code ec;const std::filesystem::path p(v);if(!std::filesystem::is_directory(p/L"collision/partial",ec))throw std::runtime_error("DF64_COLLISION_OVERLAY has no collision/partial folder");
        return isolatedPath(p);
    }
    const std::filesystem::path& overlay()const{return overlay_;}
    // Assembled MESHOBJECTs use the same authored StaticScheme as level props.
    // Their GUID lifetime/placement is managed by the live object owner, not level residency.
    std::shared_ptr<const phys::Shape> definitionShape(const WorldCollisionType& definition){return loadShape(definition);}
    int32_t resourceId(const std::string& name)const{return catalog_.resourceId(name);}
    static phys::StaticObject assembledObject(uint64_t key,uint64_t guid,uint64_t owner,int32_t resource,uint32_t physicsType,
        std::shared_ptr<const phys::Shape> shape,const std::array<float,3>& position,const std::array<float,4>& rotation){
        phys::StaticObject object;object.key=key;object.engineGuid=guid;object.ownerGuid=owner;object.resourceType=resource;
        object.physicsType=physicsType;object.shape=std::move(shape);object.fixed=phys::fixOf(position);
        const auto x=phys::rotate(rotation,{1,0,0}),y=phys::rotate(rotation,{0,1,0}),z=phys::rotate(rotation,{0,0,1});
        object.rot={x[0],x[1],x[2],y[0],y[1],y[2],z[0],z[1],z[2]};object.box=worldBox(object);return object;
    }
    void reporter(Report r){report_=std::move(r);}
    void simulation(const phys::Simulation* sim){sim_=sim;}
    phys::StaticScene& scene(){return scene_;}
    const phys::StaticScene& scene()const{return scene_;}
    const Stats& stats(){stats_.staticObjects=scene_.size();stats_.levelObjects=levelKeys_.size();stats_.shapes=shapes_.size();return stats_;}
    std::shared_ptr<const phys::Shape> shape(uint32_t typeId){
        const auto it=shapes_.find(typeId);if(it!=shapes_.end())return it->second;
        if(failed_.count(typeId))return nullptr;
        const auto* t=catalog_.type(typeId);if(!t)return nullptr;
        try{auto s=loadShape(*t);shapes_[typeId]=s;return s;}
        catch(const std::exception& e){failed_.insert(typeId);++stats_.shapeFailures;if(report_)report_(typeId,std::string("collision shape failed: ")+e.what());return nullptr;}
    }
    // Terrain placements (all-world list owned by the world host).
    void terrain(std::vector<TerrainTile> tiles){terrain_=std::move(tiles);}
    void ensureTerrain(const std::array<float,3>& p,float radius){
        for(size_t i=0;i<terrain_.size();++i){
            auto& t=terrain_[i];if(t.added)continue;bool inside=true;
            for(size_t a=0;a<3;a+=2){const float lo=t.placement.position[a]+t.box[a]-radius,hi=t.placement.position[a]+t.box[a+3]+radius;if(p[a]<lo||p[a]>hi)inside=false;}
            if(!inside)continue;
            t.added=true;const uint64_t key=kTerrainKey|i;
            if(place(key,t.placement)){terrainKeys_.insert(key);++stats_.terrainTiles;}
        }
    }
    // Follow the level database: add newly inserted level objects, remove objects no longer inserted.
    template<class Pages> void syncLevels(const Pages& pages,const std::function<bool(uint32_t typeId)>& isTerrain){
        std::set<uint64_t> wanted;
        for(const auto& page:pages){
            auto ord=levelOrdinals_.find(page.name);if(ord==levelOrdinals_.end())ord=levelOrdinals_.emplace(page.name,static_cast<uint32_t>(levelOrdinals_.size())).first;
            const auto& objects=page.page->objects;
            for(size_t i=0;i<objects.size() && i<page.present->size();++i){
                if(!(*page.present)[i] || isTerrain(objects[i].typeId))continue;
                const uint64_t key=(static_cast<uint64_t>(ord->second)<<32)|static_cast<uint64_t>(i);wanted.insert(key);
                if(levelKeys_.count(key))continue;
                if(place(key,objects[i]))levelKeys_.insert(key);
            }
        }
        for(auto it=levelKeys_.begin();it!=levelKeys_.end();){if(!wanted.count(*it)){scene_.remove(*it);it=levelKeys_.erase(it);}else ++it;}
    }
    // ---------------------------------------------------------------- SpawnCollisionWorld (013de9d0 queries)
    // Ray / segment against static triangles and spheres; liquids, rivers and waterfalls do not block sight [I].
    std::optional<std::pair<float,uint32_t>> rayCast(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength,uint32_t ignoreTypes,bool liquids)const{
        const auto end=phys::add(origin,phys::mul(dir,maxLength));
        const std::array<float,6> box{std::min(origin[0],end[0]),std::min(origin[1],end[1]),std::min(origin[2],end[2]),std::max(origin[0],end[0]),std::max(origin[1],end[1]),std::max(origin[2],end[2])};
        std::optional<std::pair<float,uint32_t>> best;
        scene_.query(box,[&](const phys::StaticObject& o){
            if(!o.enabled || !o.shape || (o.physicsType&ignoreTypes))return;
            const bool liquid=o.physicsType==phys::type_bits::liquid||o.physicsType==phys::type_bits::river||o.physicsType==phys::type_bits::waterfall;
            if(liquid && !liquids)return;
            const auto lo=o.toLocal(phys::sub(origin,phys::fvec(o.fixed))),ld=o.toLocal(dir);
            const auto consider=[&](float t){if(t>=0.0f && t<=maxLength && (!best || t<best->first))best=std::make_pair(t,o.physicsType);};
            if(o.shape->mesh){
                const auto le=phys::add(lo,phys::mul(ld,maxLength));
                const std::array<float,6> lb{std::min(lo[0],le[0]),std::min(lo[1],le[1]),std::min(lo[2],le[2]),std::max(lo[0],le[0]),std::max(lo[1],le[1]),std::max(lo[2],le[2])};
                o.shape->mesh->query(lb,[&](uint32_t item){std::array<phys::V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;float d=0;if(spawn_math::rayTriangle(lo,ld,t[0],t[1],t[2],d))consider(d);});
            }else for(const auto& s:o.shape->spheres){
                const auto m=phys::sub(lo,s.c);const float b=phys::dot(m,ld),c=phys::dot(m,m)-s.r*s.r;if(c>0.0f && b>0.0f)continue;
                const float disc=b*b-c;if(disc<0.0f)continue;consider(std::max(0.0f,-b-std::sqrt(disc)));
            }
        });
        return best;
    }
    bool segmentBlocked(const std::array<float,3>& a,const std::array<float,3>& b,bool ignoreDynamic)const override{
        const auto d=phys::sub(b,a);const float l=phys::length(d);if(!(l>0.0f))return false;
        return rayCast(a,phys::mul(d,1.0f/l),l,ignoreDynamic?phys::type_bits::ignoreDynamicMask:0u,false).has_value();
    }
    // 012e9c70: sphere against object schemes (props and simulated bodies); terrain does not count [I, as before].
    bool sphereOccupied(const std::array<float,3>& center,float radius,bool ignoreDynamic)const override{
        bool hit=false;const std::array<float,6> box{center[0]-radius,center[1]-radius,center[2]-radius,center[0]+radius,center[1]+radius,center[2]+radius};
        scene_.query(box,[&](const phys::StaticObject& o){
            if(hit || !o.enabled || !o.shape || terrainKeys_.count(o.key))return;
            if(ignoreDynamic && (o.physicsType&phys::type_bits::ignoreDynamicMask))return;
            if(o.physicsType==phys::type_bits::liquid||o.physicsType==phys::type_bits::river||o.physicsType==phys::type_bits::waterfall)return;
            const auto lc=o.toLocal(phys::sub(center,phys::fvec(o.fixed)));
            if(o.shape->mesh){
                const std::array<float,6> lb{lc[0]-radius,lc[1]-radius,lc[2]-radius,lc[0]+radius,lc[1]+radius,lc[2]+radius};
                o.shape->mesh->query(lb,[&](uint32_t item){if(hit)return;std::array<phys::V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;
                    const auto cp=phys::closestOnTriangle(lc,t[0],t[1],t[2]);if(phys::length(phys::sub(lc,cp))<=radius)hit=true;});
            }else for(const auto& s:o.shape->spheres)if(phys::length(phys::sub(lc,s.c))<=radius+s.r)hit=true;
        });
        if(hit || ignoreDynamic || !sim_)return hit;
        for(const auto& [g,b]:sim_->bodies()){
            const auto p=phys::fvec(b.cur);for(const auto& s:b.spheres)if(phys::length(phys::sub(phys::add(p,s.c),center))<=radius+s.r)return true;
        }
        return false;
    }
    // 012e5e60 replaced by the recovered swept sphere/triangle test (01401340) of the simulation; earliest hit.
    SpawnSweepHit sweep(const std::vector<SpawnSphere>& spheres,const std::array<float,3>& delta,bool ignoreDynamic)const override{
        SpawnSweepHit out;
        for(const auto& s:spheres){
            const auto end=phys::add(s.center,delta);const float g=s.radius*1.1f;
            const std::array<float,6> box{std::min(s.center[0],end[0])-g,std::min(s.center[1],end[1])-g,std::min(s.center[2],end[2])-g,std::max(s.center[0],end[0])+g,std::max(s.center[1],end[1])+g,std::max(s.center[2],end[2])+g};
            scene_.query(box,[&](const phys::StaticObject& o){
                if(!o.enabled || !o.shape || !o.shape->mesh)return;
                if(ignoreDynamic && (o.physicsType&phys::type_bits::ignoreDynamicMask))return;
                const auto lc=o.toLocal(phys::sub(s.center,phys::fvec(o.fixed))),ld=o.toLocal(delta),le=phys::add(lc,ld);
                const std::array<float,6> lb{std::min(lc[0],le[0])-g,std::min(lc[1],le[1])-g,std::min(lc[2],le[2])-g,std::max(lc[0],le[0])+g,std::max(lc[1],le[1])+g,std::max(lc[2],le[2])+g};
                o.shape->mesh->query(lb,[&](uint32_t item){
                    std::array<phys::V3,3> t{};if(!o.shape->mesh->triangle(item,t))return;phys::V3 n{};float pd=0;if(!phys::planeOf(t,n,pd))return;
                    phys::TriResult res;res.t=out.hit?out.fraction:1.0f;phys::sweepTriangle(lc,ld,s.radius,s.radius*s.radius,t,n,pd,res);
                    if(res.type==3)return;const float tt=res.type==1?0.0f:res.t;
                    if(!out.hit || tt<out.fraction){out.hit=true;out.fraction=tt;out.normal=phys::normalize(o.toWorldDir(phys::normalize(res.normal)));out.objectType=o.physicsType;out.resourceType=o.resourceType;}
                });
            });
        }
        return out;
    }
    std::optional<float> ray(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength)const override{
        const auto r=rayCast(origin,dir,maxLength,0,true);if(!r)return std::nullopt;return r->first;
    }
    std::optional<std::pair<float,uint32_t>> typedRay(const std::array<float,3>& origin,const std::array<float,3>& dir,float maxLength,bool ignoreDynamic)const override{
        return rayCast(origin,dir,maxLength,ignoreDynamic?phys::type_bits::ignoreDynamicMask:0u,true);
    }
};
}
