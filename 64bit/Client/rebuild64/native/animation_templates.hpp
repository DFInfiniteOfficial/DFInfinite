#pragma once
#include "binary_reader.hpp"
#include <map>
#include <string>
#include <vector>
namespace df64 {
// Compiled by tools/compile_animation_templates.py from xml-files/object/animation (original data).
struct AnimationStateInfo {
    int32_t id=0,playback=0;std::string set;bool loop=false,partial=false,removePartial=false,stopAt=false,fallback=false;
    float duration=0,speed=0,stopNormalized=0;std::vector<std::string> alternatives;std::vector<int32_t> chained;
};
struct AnimationTemplate {std::string name,worldMesh,states,transitions;};
// Java igg.bDV(): first animation of an assembled SFAnimatedMeshObjectClient.
struct InitialAnimation {int32_t stateId=0;std::string clip;bool defaulted=false;bool partial=false;bool loop=false;};
class AnimationTemplates {
    std::map<std::string,AnimationTemplate> templates_;
    std::map<std::string,std::map<int32_t,AnimationStateInfo>> states_;
    static std::string text(BinaryReader& r){const auto n=r.count(1);if(n>4096)throw std::runtime_error("animation template string limit");const auto b=r.take(n);return {b.begin(),b.end()};}
public:
    // Java igg: default pending state iPE=3 and default set iPx="normal_idle".
    static constexpr int32_t defaultStateId=3;
    static constexpr const char* defaultSet="normal_idle";
    explicit AnimationTemplates(const Bytes& bytes){
        BinaryReader r(bytes);if(r.u32()!=0x54414644 || r.u32()!=1)throw std::runtime_error("invalid animation templates");
        const auto templates=r.u32(),stateTemplates=r.u32();
        for(uint32_t i=0;i<templates;++i){AnimationTemplate t;t.name=text(r);t.worldMesh=text(r);t.states=text(r);t.transitions=text(r);
            if(!templates_.emplace(t.name,t).second)throw std::runtime_error("duplicate animation template");}
        for(uint32_t i=0;i<stateTemplates;++i){
            const auto name=text(r);auto& list=states_[name];const auto count=r.u32();if(count>65536)throw std::runtime_error("animation state limit");
            for(uint32_t j=0;j<count;++j){AnimationStateInfo s;s.id=static_cast<int32_t>(r.u32());s.set=text(r);
                const auto flags=r.take(6);s.loop=flags[0]!=0;s.partial=flags[1]!=0;s.removePartial=flags[2]!=0;s.stopAt=flags[3]!=0;s.fallback=flags[4]!=0;
                s.playback=static_cast<int32_t>(r.u32());s.duration=r.f32();s.speed=r.f32();s.stopNormalized=r.f32();
                const auto alternatives=r.u32();if(alternatives>256)throw std::runtime_error("alternative set limit");for(uint32_t k=0;k<alternatives;++k)s.alternatives.push_back(text(r));
                const auto chained=r.u32();if(chained>256)throw std::runtime_error("chained state limit");for(uint32_t k=0;k<chained;++k)s.chained.push_back(static_cast<int32_t>(r.u32()));
                // Java jny.e(): HashMap.put by ID, so a later duplicate ID replaces the earlier state.
                list[s.id]=std::move(s);}
        }
        r.end();
    }
    const AnimationTemplate* find(const std::string& name)const{const auto it=templates_.find(name);return it==templates_.end()?nullptr:&it->second;}
    bool hasStates(const std::string& name)const{return states_.count(name)!=0;}
    size_t size()const{return templates_.size();}
    const std::map<std::string,AnimationTemplate>& all()const{return templates_;}
    // Java jny.FF(id): 396 is the synthetic DISABLE_PARTIAL_STATE; ids above 65535 are masked.
    const AnimationStateInfo* state(const std::string& stateTemplate,int32_t id)const{
        if(id==396)throw std::runtime_error("synthetic DISABLE_PARTIAL_STATE not modelled");
        if(id>65535)id&=0xFFFF;
        const auto t=states_.find(stateTemplate);if(t==states_.end())return nullptr;
        const auto s=t->second.find(id);return s==t->second.end()?nullptr:&s->second;
    }
    // igg.bDV(): state = template.FF(pending); when absent, a state with ID 3 and set "normal_idle".
    // The primary track starts at position 0 with that set. The state template itself must exist:
    // the original dereferences it unconditionally (absent/unsupported templates are rejected here).
    InitialAnimation initial(const std::string& templateName,int32_t pendingState=defaultStateId)const{
        const auto* t=find(templateName);if(!t)throw std::runtime_error("animation template absent");
        if(!hasStates(t->states))throw std::runtime_error("animation state template absent or not decoded");
        InitialAnimation out;
        if(const auto* s=state(t->states,pendingState)){out.stateId=s->id;out.clip=s->set;out.partial=s->partial;out.loop=s->loop;}
        else{out.stateId=defaultStateId;out.clip=defaultSet;out.defaulted=true;}
        return out;
    }
};
}
