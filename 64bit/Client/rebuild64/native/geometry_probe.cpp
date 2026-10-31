#include "asset_io.hpp"
#include "static_mesh.hpp"
#include "collision.hpp"
#include "animation.hpp"
#include "level.hpp"
#include "resource_catalog.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "material_resolution.hpp"
#include "terrain.hpp"
#include "actor_animation.hpp"
#include <cstdlib>
#include <iostream>
#include "df64_paths.hpp"

namespace {
void inspect(const std::string& kind,const std::filesystem::path& path) {
    auto b=df64::readAsset(path); df64::Bytes canonical;
    size_t vertices=0,indices=0,materials=0,nodes=0,items=0;
    uint32_t stride=0,bits=0; bool same=false;
    size_t clips=0,tracks=0,keys=0,bones=0;
    size_t objects=0,resolved=0;
    uint32_t width=0,height=0,mips=0,format=0;
    size_t surfaces=0;
    df64::Bytes subsetCanonical;
    if(kind=="mesh" || kind=="skinned") {
        const auto m=df64::readStaticMesh(b);
        const auto upload=df64::prepareMesh(m);
        if(upload.vertices!=m.vertexBytes) throw std::runtime_error("render packet changed vertex bytes");
        vertices=m.positions.size(); indices=m.indices.size(); materials=m.materials.size(); stride=m.stride; bits=m.indexBits;
        for(const auto& v:m.positions) for(auto f:v) df64::appendFloat(canonical,f);
        for(auto i:m.indices) df64::append32(canonical,i);
        char* probeSkin=nullptr;size_t probeSkinSize=0;const bool dumpSkin=_dupenv_s(&probeSkin,&probeSkinSize,"DF64_PROBE_SKIN")==0 && probeSkin;std::free(probeSkin);
        if(m.animated && dumpSkin){
            // Diagnostic only: raw skin-subset fields and material texture names on stderr.
            for(size_t i=0;i<m.materials.size();++i){std::cerr<<"material "<<i<<":";for(const auto& n:m.materials[i].textureNames)std::cerr<<" "<<df64::animationName(n);std::cerr<<"\n";}
            for(const auto& sm:m.skinMaterials){std::cerr<<"skin";for(auto f:sm.fields)std::cerr<<" "<<f;std::cerr<<"\n";}
            std::array<float,3> lo{1e30f,1e30f,1e30f},hi{-1e30f,-1e30f,-1e30f};for(const auto& p:m.positions)for(size_t a=0;a<3;++a){lo[a]=std::min(lo[a],p[a]);hi[a]=std::max(hi[a],p[a]);}
            for(size_t bi=0;bi<m.bones.size() && bi<6;++bi)std::cerr<<"bone "<<bi<<" parent "<<m.bones[bi].parent<<" pos "<<m.bones[bi].position[0]<<" "<<m.bones[bi].position[1]<<" "<<m.bones[bi].position[2]<<" rot "<<m.bones[bi].rotation[0]<<" "<<m.bones[bi].rotation[1]<<" "<<m.bones[bi].rotation[2]<<" "<<m.bones[bi].rotation[3]<<"\n";
            char* posePath=nullptr;size_t posePathSize=0;
            if(_dupenv_s(&posePath,&posePathSize,"DF64_PROBE_POSE")==0 && posePath){
                const std::string animationPath(posePath);std::free(posePath);
                const auto set=df64::readAnimation(df64::readAsset(animationPath));
                const auto pose=df64::sampleFullActorPose(m,set.clips.front(),0);
                const auto reference=df64::buildActorReferencePose(m.bones);
                for(size_t bi=0;bi<3 && bi<pose.size();++bi)std::cerr<<"pose "<<bi<<" t "<<pose[bi][12]<<" "<<pose[bi][13]<<" "<<pose[bi][14]<<" ref "<<reference.world[bi][12]<<" "<<reference.world[bi][13]<<" "<<reference.world[bi][14]<<"\n";
            }
            std::cerr<<"bounds "<<lo[0]<<" "<<lo[1]<<" "<<lo[2]<<" "<<hi[0]<<" "<<hi[1]<<" "<<hi[2]<<"\n";
        }
        if(m.animated) {
            bones=m.bones.size();
            for(const auto& bone:m.bones) {
                df64::append32(canonical,bone.id); df64::append32(canonical,bone.parent);
                for(auto f:bone.position) df64::appendFloat(canonical,f);
                for(auto f:bone.rotation) df64::appendFloat(canonical,f);
            }
            for(const auto& sm:m.skinMaterials) for(const auto& pair:sm.boneMapping) {df64::append32(canonical,pair[0]);df64::append32(canonical,pair[1]);}
        }
        same=df64::encodeStaticMesh(m)==b;
        if(!m.animated)for(size_t i=0;i<m.materials.size();++i){
            const auto r=df64::meshSubsetRange(m,i);
            for(auto v:{r.attribute,r.firstFace,r.faceCount,r.firstVertex,r.vertexCount})df64::append32(subsetCanonical,v);
        }
    } else if(kind=="terrain") {
        const auto t=df64::readTerrain(b);vertices=t.vertices.size();indices=t.indices.size();materials=t.materials.size();
        df64::Bytes rebuilt=t.materialHeader;
        for(const auto& v:t.vertices){for(auto f:v.position)df64::appendFloat(canonical,f);for(auto f:v.normal)df64::appendFloat(canonical,f);df64::append32(canonical,v.blendWeights);df64::append32(canonical,v.blendIndices);}
        for(auto i:t.indices)df64::append32(canonical,i);
        rebuilt.insert(rebuilt.end(),canonical.begin(),canonical.end());same=rebuilt==b;
        const auto upload=df64::prepareTerrain(t);df64::Bytes payload=upload.vertices;payload.insert(payload.end(),upload.indices.begin(),upload.indices.end());
        if(payload!=canonical)throw std::runtime_error("terrain upload changed original geometry bytes");
        df64::append32(subsetCanonical,t.rangesPerChunk);
        for(const auto& chunk:t.materials){df64::append32(subsetCanonical,static_cast<uint32_t>(chunk.palette.size()));for(auto p:chunk.palette)df64::append32(subsetCanonical,p);
            for(const auto& r:chunk.ranges)for(auto v:{r.faceCount,r.firstFace,r.firstVertex,r.vertexCount})df64::append32(subsetCanonical,v);}
    } else if(kind=="collision" || kind=="navmesh") {
        const auto m=df64::readCollision(b,kind=="navmesh");
        vertices=m.vertices.size(); indices=m.indices.size(); nodes=m.nodes.size(); items=m.items.size();
        for(const auto& v:m.vertices) for(auto f:v) df64::appendFloat(canonical,f);
        for(auto i:m.indices) df64::append32(canonical,i);
        for(auto i:m.items) df64::append32(canonical,i);
        for(auto i:m.adjacency) df64::append32(canonical,i);
        same=df64::encodeCollision(m)==b;
    } else if(kind=="animation" || kind=="animation-samples") {
        const auto a=df64::readAnimation(b); clips=a.clips.size();
        for(const auto& clip:a.clips) { tracks+=clip.tracks.size(); for(const auto& t:clip.tracks) keys+=t.keyCount; }
        canonical=df64::animationValues(a); same=df64::encodeAnimation(a)==b;
        if(kind=="animation-samples") {
            canonical.clear();
            if(a.version!=2) throw std::runtime_error("sampling requires compressed SFAS v2");
            for(const auto& clip:a.clips) for(const auto& t:clip.tracks) {
                if(!t.keyCount) throw std::runtime_error("cannot sample empty track");
                for(const auto interval:{0u,t.keyCount/2,t.keyCount-1}) {
                    const auto time=static_cast<float>((double(interval)+0.25)*t.keyInterval);
                    for(const auto& c:t.channels)
                        df64::appendFloat(canonical,df64::sampleAnimationChannel(c,t.keyCount,interval,time,0.25f));
                }
            }
        }
    } else if(kind=="level") {
        static const df64::ResourceCatalog catalog(df64::readAsset(df64path::port()/L"out\\assets\\archive_index.raw"));
        const auto level=df64::readLevel(b); objects=level.objects.size(); nodes=level.nodes.size(); items=level.items.size();
        for(const auto& o:level.objects) {
            df64::append32(canonical,o.guid); df64::append32(canonical,o.space); canonical.push_back(o.flags);
            for(auto f:o.position) df64::appendFloat(canonical,f);
            for(auto f:o.rotation) df64::appendFloat(canonical,f);
            df64::append32(canonical,o.typeId);
            if(const auto* resource=catalog.byId(o.typeId)) {
                ++resolved; canonical.insert(canonical.end(),resource->name.begin(),resource->name.end());
            }
            canonical.push_back(0);
        }
        same=df64::encodeLevel(level)==b;
    } else if(kind=="texture") {
        const auto t=df64::readTexture(b);width=t.width;height=t.height;mips=t.mips;format=t.format;surfaces=t.surfaces.size();
        const auto upload=df64::prepareTexture(t);
        for(size_t i=0;i<t.surfaces.size();++i)
            if(upload.surfaces[i].bytes!=t.surfaces[i].data) throw std::runtime_error("render packet changed texture bytes");
        for(const auto& s:t.surfaces) canonical.insert(canonical.end(),s.data.begin(),s.data.end());
        same=df64::encodeTexture(t)==b;
    } else throw std::runtime_error("unknown asset kind");
    if(!same) throw std::runtime_error("asset round-trip differs");
    std::cout<<"{\"file\":"<<df64::jsonString(path.u8string())<<",\"kind\":"<<df64::jsonString(kind)
             <<",\"vertices\":"<<vertices<<",\"indices\":"<<indices<<",\"materials\":"<<materials
             <<",\"stride\":"<<stride<<",\"indexBits\":"<<bits<<",\"nodes\":"<<nodes<<",\"items\":"<<items
             <<",\"clips\":"<<clips<<",\"tracks\":"<<tracks<<",\"keys\":"<<keys
             <<",\"bones\":"<<bones
             <<",\"objects\":"<<objects<<",\"resolved\":"<<resolved
             <<",\"width\":"<<width<<",\"height\":"<<height<<",\"mips\":"<<mips<<",\"format\":"<<format<<",\"surfaces\":"<<surfaces
             <<",\"geometrySha256\":"<<df64::jsonString(df64::sha256(canonical))
             <<",\"subsetSha256\":"<<df64::jsonString(df64::sha256(subsetCanonical))<<",\"roundTrip\":true}\n";
}
}
int wmain(int argc,wchar_t** argv) {
    try {
        if(argc!=3) throw std::runtime_error("Usage: dfgeometry64 --mesh|--collision|--navmesh <asset> | --batch <manifest>");
        std::wstring mode=argv[1];
        if(mode==L"--batch") {
            std::ifstream f(df64::isolatedPath(argv[2]));
            if(!f) throw std::runtime_error("cannot open manifest");
            std::string line; size_t failed=0;
            while(std::getline(f,line)) {
                if(!line.empty() && line.back()=='\r') line.pop_back();
                auto tab=line.find('\t');
                if(tab==std::string::npos) throw std::runtime_error("malformed manifest");
                auto path=std::filesystem::u8path(line.substr(tab+1));
                try { inspect(line.substr(0,tab),path); }
                catch(const std::exception& e) { ++failed; std::cout<<"{\"file\":"<<df64::jsonString(path.u8string())<<",\"error\":"<<df64::jsonString(e.what())<<"}\n"; }
            }
            return failed?1:0;
        }
        if(mode==L"--mesh") inspect("mesh",argv[2]);
        else if(mode==L"--skinned") inspect("skinned",argv[2]);
        else if(mode==L"--collision") inspect("collision",argv[2]);
        else if(mode==L"--navmesh") inspect("navmesh",argv[2]);
        else if(mode==L"--animation") inspect("animation",argv[2]);
        else if(mode==L"--level") inspect("level",argv[2]);
        else if(mode==L"--texture") inspect("texture",argv[2]);
        else if(mode==L"--terrain") inspect("terrain",argv[2]);
        else throw std::runtime_error("unknown probe option");
        return 0;
    } catch(const std::exception& e) { std::cerr<<e.what()<<"\n"; return 1; }
}
