#pragma once
#include "binary_reader.hpp"
#include <map>
#include <algorithm>
namespace df64 {
struct ActorResource {std::string authored,resolved;};
struct ActorDefinition {std::string source,version,shaderVersion,globalShader;bool globalEnabled=false;std::vector<ActorResource> meshes,animations;};
class ActorDefinitions {
    std::map<std::string,ActorDefinition> definitions_;
    static std::string text(BinaryReader& r){const auto n=r.count(1);if(n>4096)throw std::runtime_error("actor string limit");const auto b=r.take(n);if(std::find(b.begin(),b.end(),0)!=b.end())throw std::runtime_error("actor string NUL");return {b.begin(),b.end()};}
    static void path(const std::string& name){
        if(name.empty())return;
        if(name[0]=='/' || name.find(':')!=std::string::npos || name.find('\\')!=std::string::npos)throw std::runtime_error("unsafe actor path");
        size_t start=0;for(;;){const auto end=name.find('/',start);const auto part=name.substr(start,end==std::string::npos?end:end-start);if(part.empty()||part=="."||part=="..")throw std::runtime_error("unsafe actor path component");if(end==std::string::npos)break;start=end+1;}
    }
public:
    explicit ActorDefinitions(const Bytes& bytes){
        BinaryReader r(bytes);if(r.u32()!=0x43414644 || r.u32()!=1)throw std::runtime_error("invalid actor catalog");
        const auto count=r.count(28);if(count>100000)throw std::runtime_error("actor count limit");
        for(uint32_t i=0;i<count;++i){ActorDefinition d;d.source=text(r);path(d.source);if(d.source.empty())throw std::runtime_error("empty actor source");d.version=text(r);d.shaderVersion=text(r);d.globalShader=text(r);path(d.globalShader);
            const auto enabled=r.u32();if(enabled>1)throw std::runtime_error("invalid actor shader flag");d.globalEnabled=enabled!=0;
            for(auto* group:{&d.meshes,&d.animations}){const auto n=r.count(8);if(n>4096)throw std::runtime_error("actor set limit");for(uint32_t j=0;j<n;++j){ActorResource resource{text(r),text(r)};path(resource.resolved);group->push_back(std::move(resource));}}
            if(!definitions_.emplace(d.source,std::move(d)).second)throw std::runtime_error("duplicate actor source");
        }r.end();
    }
    const ActorDefinition* find(const std::string& source)const{const auto it=definitions_.find(source);return it==definitions_.end()?nullptr:&it->second;}
    size_t size()const{return definitions_.size();}
};
}
