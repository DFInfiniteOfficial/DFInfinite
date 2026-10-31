#include "world_bindings.hpp"
namespace df64 {
namespace {
std::string string(BinaryReader& r){auto n=r.count(1);if(n>16*1024*1024)throw std::runtime_error("world binding string limit");auto bytes=r.take(n);return {bytes.begin(),bytes.end()};}
}
WorldBindings::WorldBindings(const Bytes& bytes) {
    BinaryReader r(bytes);if(r.u32()!=0x42574644 || r.u32()!=1)throw std::runtime_error("unsupported world binding format");
    const auto count=r.count(44);
    for(uint32_t i=0;i<count;++i){
        ObjectRenderBinding o;o.typeId=r.u32();o.source=string(r);o.kind=string(r);o.meshVersion=string(r);o.mesh=string(r);o.shaderVersion=string(r);
        const auto enabled=r.u32();if(enabled>1)throw std::runtime_error("invalid global shader flag");o.globalEnabled=enabled!=0;o.globalShader=string(r);
        const auto subsets=r.count(12);
        for(uint32_t j=0;j<subsets;++j){SubsetShaderBinding s;s.slot=r.u32();s.shader=string(r);s.authoredSelector=string(r);o.subsets.push_back(std::move(s));}
        const auto textures=r.count(12);
        for(uint32_t j=0;j<textures;++j){TextureBinding t;t.subset=r.u32();t.slot=r.u32();t.authoredName=string(r);o.textures.push_back(std::move(t));}
        o.renderXml=string(r);
        if(!objects_.emplace(o.typeId,std::move(o)).second)throw std::runtime_error("duplicate world type ID");
    }
    r.end();
}
const ObjectRenderBinding* WorldBindings::find(uint32_t id) const {auto i=objects_.find(id);return i==objects_.end()?nullptr:&i->second;}
}
