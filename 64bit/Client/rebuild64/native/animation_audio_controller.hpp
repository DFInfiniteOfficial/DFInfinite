#pragma once
// Audit 3 L3-08 (W3-E): the original animation audio controller (SFAAC, controller type 4) routed: footsteps and the
// other animation-phase sounds. No graphics/audio API here; the engine supplies the host (mw_engine.cpp, on by
// default, DF64_ANIM_AUDIO=0 = off). The phase / probability / choice laws are animation_audio_model.hpp.
// Evidence tags: [D] read from the 32-bit SFMiddleWare Ghidra export (Source\native\sfmiddleware\functions), [I] inferred.
//
// Requests (dispatcher 01322630, receipt 01322530 -> 0xc2 gku, as the rest of the animation family):
//  0x576 iwt 013249e0 [D]: bT = animated object; missing / not type 0x14 -> logged, no controller, result 0 (the
//        handler returns 0 on every path). Port: the controller is created even when the object is not assembled yet
//        (Java posts 0x576 before the object's 0xad reaches the port's in-order dispatcher); update() waits for it.
//        Controller 01261e60/012cefe0: GUID = wp, +0x60 object, +0x6c Height,
//        +0x70 texgroup config (01290630, TexgroupXML, cached per file), +0x68 last bucket -1, +0xb0 next probe -1.0,
//        +0xb8 probe period 1.5 s, +0x9e 0 (probe mask 1 = static objects), +0xa0 empty probe exclusion list.
//  0x56e cg  01324540 -> 012cf430 [D]: rule {sets, Left dm, Right dn, Left2 dp, Right2 dq, Probability do, Type}
//        (Java dmi.c(jny) / bhx StateGroup); missing controller -1, other controller type -1.
//  0x571 hdy 013247a0 -> 012cf300 [D]: bucket {material hVt (texgroup name or "default"), sounds hVs (3D audio atoms),
//        type}; the bucket's sounds leave the scenegraph at registration (012cef40). Missing controller -1.
//  0x575 aus 01324c70 [D]: remove the controller (texgroup released); result 0 always.
// Per-frame update 012cf640 [D] (vtable update of SFAAC, called every frame by the controller manager):
//  1. next probe < 0: schedule it at now + period * (1 + rand()/32767) and stop (first frame does nothing).
//  2. object lookup; must be an animated object with a timer (port: a render actor with a track mixer).
//  3. 013ce100: playing set + normalized phase (priority blend .35/.65, track weight > .65); 012cfaa0 -> sound type or
//     < 0 = nothing.
//  4. material: before the probe time the cached one (+0x80); at the probe time reschedule (period * (1 + rand)),
//     unmoved since the last probe -> cached; moved -> 012cfcb0 ray from (x, y + Height, z) down Height + 0.5 against
//     static objects; no hit -> no sound this frame [I: the miss path is truncated in the export]; hit -> texture name
//     (013d1750 / 013d1a20, see GameWorld::footstepMaterial), cached with the probe position.
//  5. 012cf5d0 basename without extension [D]; lower case [I]; 012ceeb0 texture -> texgroup name ("" if absent).
//  6. bucket: first with material == group and type == sound type, else the first "default" one of that type.
//  7. bucket changed: previous bucket's sounds leave the scenegraph (0126a120: playing channels stopped), the new
//     bucket's sounds join it (0126a2a0; the port's audio objects are always hearable-tested).
//  8. 012cee50 no-repeat choice; a 3D audio object (type 0x1a) is moved to the actor position (012eb4a0) and started
//     (01232c80 = the 0x69 Play command).
#include "animation_audio_model.hpp"
#include "terrain.hpp"
#include "terrain_materials.hpp"
#include <array>
#include <cctype>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <vector>
namespace df64::animation_audio {
// 012cf5d0 [D]: erase from the last '.', then keep what follows the last '/' and the last '\'. Lower case [I].
inline std::string normalizeTextureName(std::string s){
    if(s.empty())return s;
    if(const auto dot=s.rfind('.');dot!=std::string::npos)s.erase(dot);
    if(const auto slash=s.rfind('/');slash!=std::string::npos)s.erase(0,slash+1);
    if(const auto back=s.rfind('\\');back!=std::string::npos)s.erase(0,back+1);
    for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}
// xml/texgroups/tg_config.xml (01290630 loader, 012ceeb0 lookup): <Texgroup Value="g"><Texname Value="t.dds"/>...
// Texnames are normalized like the probed name [I]; the first group listing a texture wins.
class Texgroups {
    std::map<std::string,std::string> byTexture_;size_t groups_=0;
    static std::optional<std::string> attribute(const std::string& tag,const char* name){
        const std::string key=std::string(name)+"=\"";const auto p=tag.find(key);if(p==std::string::npos)return std::nullopt;
        const auto e=tag.find('"',p+key.size());if(e==std::string::npos)return std::nullopt;return tag.substr(p+key.size(),e-p-key.size());}
public:
    static Texgroups parse(const std::string& xml){
        Texgroups t;std::string group;bool inGroup=false;
        for(size_t i=xml.find('<');i!=std::string::npos;i=xml.find('<',i+1)){
            const auto end=xml.find('>',i);if(end==std::string::npos)break;const std::string tag=xml.substr(i,end-i+1);
            if(tag.rfind("<Texgroup",0)==0&&tag.size()>9&&(tag[9]==' '||tag[9]=='>')){group=attribute(tag,"Value").value_or("");inGroup=true;++t.groups_;}
            else if(tag.rfind("</Texgroup",0)==0)inGroup=false;
            else if(inGroup&&tag.rfind("<Texname",0)==0){if(auto v=attribute(tag,"Value"))t.byTexture_.emplace(normalizeTextureName(*v),group);}
        }
        return t;
    }
    std::string group(const std::string& normalizedTexture)const{const auto it=byTexture_.find(normalizedTexture);return it==byTexture_.end()?std::string():it->second;}
    size_t textures()const{return byTexture_.size();}
    size_t groups()const{return groups_;}
};
struct ControllerHost {
    // Animated object state for 013ce100: false = no such animated object / no timer (the update returns -1, nothing).
    std::function<bool(uint64_t object,double& blend,std::vector<Track>& tracks)> animation;
    std::function<bool(uint64_t object,std::array<float,3>& position)> position;
    // 012cfcb0: texture name of the static surface hit by the downward ray; nullopt = no hit, "" = hit, no material.
    std::function<std::optional<std::string>(const std::array<float,3>& origin,float length)> probe;
    // 012eb4a0 + 01232c80: place and start a 3D audio object; false = not a 3D audio object (0126a550 type != 0x1a).
    std::function<bool(uint64_t sound,const std::array<float,3>& position,double now)> play;
    std::function<void(uint64_t sound)> stop;   // 0126a120
    std::function<uint32_t()> milliseconds;     // timeGetTime
    Random15 random;                            // rand()
};
struct ControllerStats {uint64_t objectMissing=0,evaluations=0,triggers=0,plays=0,probes=0,probeMisses=0,noBucket=0;std::map<std::string,uint64_t> playsByGroup;};
class Controllers {
public:
    struct Bucket {std::string material;int32_t type=0;std::vector<uint64_t> sounds;Choice choice;};
    struct Controller {
        uint64_t guid=0,object=0;float height=1;std::shared_ptr<const Texgroups> texgroups;
        Phase phase;std::vector<Bucket> buckets;int32_t lastBucket=-1;
        double nextProbe=-1,period=1.5;std::array<float,3> probedAt{0,0,0};std::string material;
    };
private:
    ControllerHost h_;std::map<uint64_t,Controller> c_;ControllerStats stats_;
    double rand01(){return static_cast<double>(h_.random())*3.051850947599719e-05;}
    void stopBucket(const Bucket& b){if(h_.stop)for(auto s:b.sounds)h_.stop(s);}
public:
    explicit Controllers(ControllerHost host):h_(std::move(host)){if(!h_.random)throw std::runtime_error("AAC random service missing");}
    const ControllerStats& stats()const{return stats_;}
    void resetStats(){stats_={};}
    const Controller* find(uint64_t guid)const{const auto it=c_.find(guid);return it==c_.end()?nullptr:&it->second;}
    size_t size()const{return c_.size();}
    // 0x576 (the object checks are the caller's: it only calls this for an animated object).
    int32_t create(uint64_t controller,uint64_t object,float height,std::shared_ptr<const Texgroups> texgroups){
        if(const auto old=c_.find(controller);old!=c_.end()){for(const auto& b:old->second.buckets)stopBucket(b);c_.erase(old);}   // 0126bd70 replaces [I]
        Controller c;c.guid=controller;c.object=object;c.height=height;c.texgroups=std::move(texgroups);c_.emplace(controller,std::move(c));return 0;}
    int32_t sets(uint64_t controller,Rule rule){const auto it=c_.find(controller);if(it==c_.end())return -1;it->second.phase.add(std::move(rule));return 0;}
    int32_t materialSounds(uint64_t controller,std::string material,std::vector<uint64_t> sounds,int32_t type){
        const auto it=c_.find(controller);if(it==c_.end())return -1;Bucket b;b.material=std::move(material);b.type=type;b.sounds=std::move(sounds);
        stopBucket(b);it->second.buckets.push_back(std::move(b));return 0;}
    int32_t remove(uint64_t controller){const auto it=c_.find(controller);if(it!=c_.end()){if(it->second.lastBucket>=0)stopBucket(it->second.buckets[static_cast<size_t>(it->second.lastBucket)]);c_.erase(it);}return 0;}
    void tick(double now){for(auto& item:c_)update(item.second,now);}
    void update(Controller& c,double now){
        if(c.nextProbe<0){c.nextProbe=rand01()*c.period+c.period+now;return;}
        double blend=0;std::vector<Track> tracks;
        if(!h_.animation||!h_.animation(c.object,blend,tracks)){++stats_.objectMissing;return;}
        ++stats_.evaluations;
        const auto play=playing(blend,tracks);if(!play)return;
        const int32_t type=c.phase.sample(play->name,play->phase,h_.milliseconds?h_.milliseconds():0,!c.buckets.empty(),h_.random);
        if(type<0)return;
        ++stats_.triggers;
        std::array<float,3> pos{};
        if(now>c.nextProbe){
            c.nextProbe=rand01()*c.period+c.period+now;
            if(!h_.position||!h_.position(c.object,pos))return;
            if(pos!=c.probedAt){
                ++stats_.probes;
                const auto hit=h_.probe?h_.probe({pos[0],pos[1]+c.height,pos[2]},c.height+.5f):std::nullopt;
                if(!hit){++stats_.probeMisses;return;}
                c.probedAt=pos;c.material=*hit;
            }
        }
        const auto texture=normalizeTextureName(c.material);
        const std::string group=c.texgroups?c.texgroups->group(texture):std::string();
        int32_t chosen=-1;
        for(size_t i=0;i<c.buckets.size();++i){const auto& b=c.buckets[i];
            if(b.material==group&&b.type==type){chosen=static_cast<int32_t>(i);break;}
            if(b.material=="default"&&b.type==type&&chosen<0)chosen=static_cast<int32_t>(i);}
        if(chosen!=c.lastBucket){if(c.lastBucket>=0)stopBucket(c.buckets[static_cast<size_t>(c.lastBucket)]);}
        c.lastBucket=chosen;
        if(chosen<0){++stats_.noBucket;return;}
        auto& bucket=c.buckets[static_cast<size_t>(chosen)];
        const auto index=bucket.choice.next(static_cast<uint32_t>(bucket.sounds.size()),h_.random);
        if(!index)return;
        if(!h_.position||!h_.position(c.object,pos))return;
        if(h_.play&&h_.play(bucket.sounds[*index],pos,now)){++stats_.plays;++stats_.playsByGroup[bucket.material];}
    }
};
// 013d1a20 [D] (SFFindDominantTexture for footsteps) on the port's terrain data: the subset (material chunk) whose face
// range holds `face`; the 8 bytes at vertex offset 0x18 (TerrainVertex blendWeights then blendIndices, little endian)
// summed over the face's 3 vertices; strictly greatest, first on ties; remapped [2,1,0,3,6,5,4,7] (016b033c); palette
// entry -> near texture (layers[0]). Past the palette: "footsteps error" and entry 0. "" = no material.
inline std::string terrainFootstepTexture(const Terrain& t,uint32_t face,const TerrainMaterials& materials,std::string& warning){
    const TerrainMaterialChunk* chunk=nullptr;
    for(const auto& c:t.materials){for(const auto& r:c.ranges)if(face>=r.firstFace&&face<r.firstFace+r.faceCount){chunk=&c;break;}if(chunk)break;}
    if(!chunk||static_cast<size_t>(face)*3+2>=t.indices.size()){warning="SFFindDominantTexture for footsteps : failed to find face with facenumber "+std::to_string(face);return std::string();}
    std::array<uint32_t,8> sum{};
    for(size_t k=0;k<3;++k){const auto index=t.indices[static_cast<size_t>(face)*3+k];if(index>=t.vertices.size()){warning="footsteps: vertex index out of range";return std::string();}
        const auto& v=t.vertices[index];for(uint32_t b=0;b<4;++b){sum[b]+=(v.blendWeights>>(8*b))&0xffu;sum[b+4]+=(v.blendIndices>>(8*b))&0xffu;}}
    size_t top=0;for(size_t i=1;i<8;++i)if(sum[i]>sum[top])top=i;
    static constexpr uint8_t remap[8]={2,1,0,3,6,5,4,7};size_t slot=remap[top];
    if(slot>=chunk->palette.size()){warning="footsteps error: MaxWeightIndex was "+std::to_string(slot)+" but Max Materials for this subset is "+std::to_string(chunk->palette.size());if(chunk->palette.empty())return std::string();slot=0;}
    const auto* m=materials.find(chunk->palette[slot]);return m?m->layers[0].name:std::string();
}
// MSVC rand() (seed 1): the original's CRT generator, one per controller manager.
class MsvcRand {uint32_t s_=1;public:uint32_t operator()(){s_=s_*214013u+2531011u;return (s_>>16)&0x7fffu;}};
}
