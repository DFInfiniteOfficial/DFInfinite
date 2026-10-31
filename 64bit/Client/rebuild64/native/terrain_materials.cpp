#include "terrain_materials.hpp"
namespace df64 {
TerrainMaterials::TerrainMaterials(const Bytes& bytes){
    BinaryReader r(bytes);if(r.u32()!=0x4d544644 || r.u32()!=1)throw std::runtime_error("unsupported terrain materials");
    const auto count=r.count(28);
    auto string=[&](){const auto n=r.count(1);if(n>1024*1024)throw std::runtime_error("terrain material string limit");const auto b=r.take(n);return std::string(b.begin(),b.end());};
    for(uint32_t i=0;i<count;++i){TerrainMaterialDefinition m;m.id=r.u32();for(auto& layer:m.layers){layer.name=string();layer.size=string();}
        if(!materials_.emplace(m.id,std::move(m)).second)throw std::runtime_error("duplicate terrain material ID");}r.end();
}
const TerrainMaterialDefinition* TerrainMaterials::find(uint32_t id)const{auto i=materials_.find(id);return i==materials_.end()?nullptr:&i->second;}
}
