#include "render_data.hpp"
#include "render_commands.hpp"
#include "shader_sources.hpp"
#include <limits>
#include <stdexcept>
#include <iostream>
#ifdef _WINDOWS_
#error Public rendering contract must not include Windows headers
#endif
using namespace df64::render;
int main() {
    size_t checks=0;
    auto rejects=[&](auto action){++checks;try{action();}catch(const std::runtime_error&){return;}throw std::runtime_error("invalid render packet accepted");};
    try {
        MeshData m;m.vertexCount=1;m.indexCount=3;m.stride=12;
        m.attributes={{0,VertexFormat::Float3,Semantic::Position,0}};m.vertices.resize(12);m.indices.resize(6);
        validate(m);++checks;
        auto bad=m;bad.indices[0]=1;rejects([&]{validate(bad);});
        bad=m;bad.attributes[0].offset=4;rejects([&]{validate(bad);});
        bad=m;bad.attributes.push_back(bad.attributes[0]);rejects([&]{validate(bad);});
        bad=m;bad.vertices.pop_back();rejects([&]{validate(bad);});
        bad=m;bad.indexFormat=static_cast<IndexFormat>(999);rejects([&]{validate(bad);});
        m.indexFormat=IndexFormat::UInt32;m.indices.resize(12);validate(m);++checks;
        TextureData t;t.width=4;t.height=4;t.mips=1;t.format=PixelFormat::BC1;
        t.surfaces={{0,0,4,4,8,1,Buffer(8)}};validate(t);++checks;
        auto invalid=t;invalid.surfaces[0].bytes.pop_back();rejects([&]{validate(invalid);});
        invalid=t;invalid.surfaces[0].rowBytes=16;rejects([&]{validate(invalid);});
        invalid=t;invalid.mips=33;rejects([&]{validate(invalid);});
        invalid=t;invalid.surfaces[0].mip=32;rejects([&]{validate(invalid);});
        t.cube=true;for(uint32_t f=1;f<6;++f)t.surfaces.push_back({f,0,4,4,8,1,Buffer(8)});
        validate(t);++checks;
        invalid=t;invalid.surfaces[5].face=0;rejects([&]{validate(invalid);});
        invalid=t;invalid.width=8;rejects([&]{validate(invalid);});
        invalid=t;invalid.color=static_cast<ColorEncoding>(99);rejects([&]{validate(invalid);});
        MaterialDesc material;rejects([&]{validate(material);});
        material.shader=std::make_shared<ShaderResource>();material.texture=std::make_shared<TextureResource>();
        validate(material);++checks;
        material.tint[0]=std::numeric_limits<float>::infinity();rejects([&]{validate(material);});
        material.tint[0]=1;material.filter=static_cast<Filter>(99);rejects([&]{validate(material);});
        RenderPass pass;rejects([&]{validate(pass);});
        pass.width=32;pass.height=32;validate(pass);++checks;
        pass.draws.push_back({std::make_shared<MeshResource>(),std::make_shared<MaterialResource>(),0,3});validate(pass);++checks;
        pass.draws[0].worldViewProjection[0]=std::numeric_limits<float>::quiet_NaN();rejects([&]{validate(pass);});
        ShaderSources sources({{"a.frag",{1,2,3}}});
        if(sources.file("A.FRAG")!=Buffer({1,2,3}))throw std::runtime_error("shader source changed");++checks;
        rejects([&]{sources.file("../a.frag");});rejects([&]{sources.file("missing.frag");});
        rejects([&]{ShaderSources duplicate({{"a.frag",{1}},{"A.frag",{2}}});});
        std::cout<<"PASS "<<checks<<" renderer contract checks; no platform headers\n";return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
}
