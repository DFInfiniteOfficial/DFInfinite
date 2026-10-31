#include "effect_data.hpp"
#include "binary_reader.hpp"
#include <algorithm>
namespace df64::render {
namespace {
uint32_t count(BinaryReader& r,uint32_t maximum){const auto size=r.u32();if(size>maximum)throw std::runtime_error("effect metadata count limit");return size;}
std::string string(BinaryReader& r){const auto size=count(r,1024*1024);const auto bytes=r.take(size);if(std::find(bytes.begin(),bytes.end(),uint8_t(0))!=bytes.end())throw std::runtime_error("effect metadata contains embedded NUL");return {bytes.begin(),bytes.end()};}
EffectAssignments assignments(BinaryReader& r){EffectAssignments out;const auto size=count(r,4096);for(uint32_t i=0;i<size;++i){auto name=string(r);auto value=string(r);if(name.empty()||!out.emplace(std::move(name),std::move(value)).second)throw std::runtime_error("duplicate/empty effect assignment");}return out;}
EffectIndexedAssignments indexed(BinaryReader& r){EffectIndexedAssignments out;const auto size=count(r,4096);for(uint32_t i=0;i<size;++i){EffectIndexedAssignment a;a.name=string(r);a.index=r.u32();a.value=string(r);a.handler=string(r);if(a.name.empty()||a.value.empty())throw std::runtime_error("empty indexed effect assignment");for(const auto& previous:out)if(previous.index==a.index&&previous.name==a.name)throw std::runtime_error("duplicate indexed effect assignment");out.push_back(std::move(a));}return out;}
EffectAnnotations annotations(BinaryReader& r){EffectAnnotations out;const auto size=count(r,4096);for(uint32_t i=0;i<size;++i){EffectAnnotation a;a.type=string(r);a.name=string(r);a.value=string(r);if(a.type.empty()||a.name.empty()||a.value.empty())throw std::runtime_error("empty effect annotation");for(const auto& previous:out)if(previous.name==a.name)throw std::runtime_error("duplicate effect annotation");out.push_back(std::move(a));}return out;}
}
const EffectPass& EffectData::pass(uint32_t technique,uint32_t index)const{
 if(technique>=techniques.size()||index>=techniques[technique].passes.size())throw std::runtime_error("effect pass selection out of range");const auto& selected=techniques[technique].passes[index];
 if(selected.vertex>=programs.size()||selected.pixel>=programs.size())throw std::runtime_error("fixed/inherited effect stage needs recovery");
 const auto& vs=programs[selected.vertex];const auto& ps=programs[selected.pixel];if(!vs.vertex||ps.vertex||vs.bytecode.empty()||ps.bytecode.empty()||!vs.failure.empty()||!ps.failure.empty())throw std::runtime_error("effect stage compilation unsupported");return selected;
}
EffectData readEffectData(const Buffer& bytes){
 if(bytes.size()>256u*1024*1024)throw std::runtime_error("effect metadata size limit");BinaryReader r(bytes);if(r.u32()!=0x58454644||r.u32()!=2)throw std::runtime_error("unsupported original-effect metadata version (expected 2)");
 EffectData out;out.source=string(r);out.uniforms=assignments(r);out.uniformDefaults=assignments(r);for(const auto& d:out.uniformDefaults)if(!out.uniforms.count(d.first))throw std::runtime_error("effect uniform default without semantic");out.textures=assignments(r);
 const auto samplers=count(r,4096);for(uint32_t i=0;i<samplers;++i){EffectSampler s;s.name=string(r);s.states=assignments(r);s.indexed=indexed(r);out.samplers.push_back(std::move(s));}
 const auto programs=count(r,4096);for(uint32_t i=0;i<programs;++i){EffectProgram p;const auto stage=r.u32();if(stage>1)throw std::runtime_error("invalid effect shader stage");p.vertex=stage==0;p.entry=string(r);p.profile=string(r);p.legacyProfile=string(r);p.failure=string(r);const auto size=count(r,16*1024*1024);p.bytecode=r.take(size);if(p.profile!=(p.vertex?"vs_5_0":"ps_5_0"))throw std::runtime_error("unexpected effect bytecode profile");out.programs.push_back(std::move(p));}
 const auto techniques=count(r,4096);for(uint32_t i=0;i<techniques;++i){EffectTechnique t;t.name=string(r);t.annotations=annotations(r);const auto passes=count(r,4096);for(uint32_t j=0;j<passes;++j){EffectPass p;p.name=string(r);p.annotations=annotations(r);p.states=assignments(r);p.indexed=indexed(r);p.vertex=r.u32();p.pixel=r.u32();if((p.vertex!=UINT32_MAX&&p.vertex>=programs)||(p.pixel!=UINT32_MAX&&p.pixel>=programs))throw std::runtime_error("invalid effect program reference");t.passes.push_back(std::move(p));}out.techniques.push_back(std::move(t));}
 r.end();return out;
}
}
