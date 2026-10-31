#pragma once
#include "level.hpp"
#include <functional>
#include <map>
#include <memory>
#include <set>
namespace df64 {
// Request-driven CPU page residency. Selection policy belongs to the world
// streamer; do not substitute unreliable authored bounds for visible coverage.
class WorldPropPages {
public:
    using Page=std::shared_ptr<const Level>;
    struct Frame {std::vector<Page> pages;size_t loads=0,evictions=0,resident=0;};
private:
    size_t limit_;
    std::function<Bytes(const std::string&)> load_;
    std::map<std::string,Page> resident_;
    static void validate(const std::string& name){
        if(name.size()<5 || name.size()>128 || name.substr(name.size()-4)!=".lvl" || name.find("..")!=std::string::npos)throw std::runtime_error("invalid world page name");
        for(char c:name)if(!((c>='a'&&c<='z')||(c>='0'&&c<='9')||c=='_'||c=='-'||c=='.'))throw std::runtime_error("unsafe world page name");
    }
public:
    WorldPropPages(size_t limit,std::function<Bytes(const std::string&)> load):limit_(limit),load_(std::move(load)){if(!limit_||!load_)throw std::runtime_error("invalid world page cache");}
    Frame request(const std::vector<std::string>& names){
        if(names.size()>limit_)throw std::runtime_error("requested world pages exceed page budget");
        std::set<std::string> unique;for(const auto& name:names){validate(name);if(!unique.insert(name).second)throw std::runtime_error("duplicate world page request");}
        // Prepare all pages before committing. A failed read/parse preserves the
        // previous resident set; existing frame owners remain valid after eviction.
        std::map<std::string,Page> next;Frame result;
        for(const auto& name:names){const auto found=resident_.find(name);Page page;
            if(found!=resident_.end())page=found->second;
            else{page=std::make_shared<const Level>(readLevel(load_(name)));++result.loads;}
            next.emplace(name,page);result.pages.push_back(std::move(page));
        }
        for(const auto& old:resident_)if(!next.count(old.first))++result.evictions;
        result.resident=next.size();resident_.swap(next);return result;
    }
    size_t resident()const{return resident_.size();}
};
}
