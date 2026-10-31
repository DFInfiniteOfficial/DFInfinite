#include "shader_definitions.hpp"
#include "resource_catalog.hpp"
#include <charconv>
#include <algorithm>
namespace df64 {
namespace {
std::string string(BinaryReader& r){const auto n=r.count(1);if(n>16*1024*1024)throw std::runtime_error("shader definition string limit");const auto b=r.take(n);return {b.begin(),b.end()};}
uint32_t number(const std::string& s){uint32_t n=0;auto result=std::from_chars(s.data(),s.data()+s.size(),n);if(result.ec!=std::errc() || result.ptr!=s.data()+s.size())throw std::runtime_error("invalid authored technique number");return n;}
}
uint32_t ShaderDefinition::defaultTechnique()const {
    const auto minimum=number(fields[2]),maximum=number(fields[3]),selected=number(fields[4]);
    // 'Min'/'Max' describe quality endpoints; either numerical order is retained.
    if(selected<std::min(minimum,maximum) || selected>std::max(minimum,maximum))throw std::runtime_error("default technique outside authored endpoints");
    return selected;
}
ShaderDefinitions::ShaderDefinitions(const Bytes& bytes){
    BinaryReader r(bytes);if(r.u32()!=0x44534644 || r.u32()!=1)throw std::runtime_error("unsupported shader definition format");
    const auto count=r.count(56);
    for(uint32_t i=0;i<count;++i){ShaderDefinition d;for(auto& f:d.fields)f=string(r);
        const auto textures=r.count(16);std::map<uint32_t,bool> slots;
        for(uint32_t j=0;j<textures;++j){ShaderTextureRequirement t;t.slot=r.u32();t.name=string(r);t.type=string(r);t.xml=string(r);
            if(!slots.emplace(t.slot,true).second)throw std::runtime_error("duplicate shader texture slot");d.textures.push_back(std::move(t));}
        d.xml=string(r);auto name=ResourceCatalog::normalizeName(d.name());
        if(!definitions_.emplace(name,std::move(d)).second)throw std::runtime_error("duplicate shader definition");
    }r.end();
}
const ShaderDefinition* ShaderDefinitions::find(const std::string& name)const{auto i=definitions_.find(ResourceCatalog::normalizeName(name));return i==definitions_.end()?nullptr:&i->second;}
}
