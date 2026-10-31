#include "resource_catalog.hpp"
#include <algorithm>
namespace df64 {
static std::string normalized(std::string name) {
    for(auto& ch:name) {
        if(static_cast<unsigned char>(ch)<32) throw std::runtime_error("control character in resource name");
        if(ch=='\\') ch='/';
        if(ch>='A' && ch<='Z') ch=static_cast<char>(ch-'A'+'a');
    }
    std::string out;
    for(char ch:name) if(ch!='/' || out.empty() || out.back()!='/') out+=ch;
    if(out.empty() || out.front()=='/' || out.find(':')!=std::string::npos) throw std::runtime_error("invalid virtual resource name");
    size_t p=0;
    while(p<out.size()) {
        auto end=out.find('/',p); if(end==std::string::npos) end=out.size();
        auto part=out.substr(p,end-p);
        if(part=="." || part=="..") throw std::runtime_error("resource traversal denied");
        p=end+1;
    }
    return out;
}
std::string ResourceCatalog::normalizeName(const std::string& name) {return normalized(name);}
ResourceCatalog::ResourceCatalog(const Bytes& bytes) {
    if(bytes.empty() || bytes.size()%189) throw std::runtime_error("invalid SFAI record table size");
    BinaryReader r(bytes);
    while(r.remaining()) {
        auto raw=r.take(160); auto end=std::find(raw.begin(),raw.end(),0);
        if(end==raw.end()) throw std::runtime_error("unterminated archive name");
        ResourceRecord record; record.name=normalized(std::string(raw.begin(),end));
        for(auto& v:record.metadata) v=r.u32(); record.extra=r.u8(); record.id=record.metadata[0];
        if(records_.count(record.id) || names_.count(record.name)) throw std::runtime_error("duplicate archive name/ID");
        names_.emplace(record.name,record.id); records_.emplace(record.id,std::move(record));
    }
}
const ResourceRecord* ResourceCatalog::byId(uint32_t id) const {
    auto i=records_.find(id); return i==records_.end()?nullptr:&i->second;
}
const ResourceRecord* ResourceCatalog::byName(const std::string& name) const {
    auto i=names_.find(normalized(name)); return i==names_.end()?nullptr:byId(i->second);
}
}
