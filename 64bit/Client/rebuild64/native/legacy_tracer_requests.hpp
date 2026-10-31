#pragma once
#include "legacy_tracer_model.hpp"
#include "middleware/proxy_runtime.hpp"
#include <functional>
#include <map>
namespace df64::tracers {
struct Anchor {Pose pose;std::array<float,6> bounds{};bool retired=false,boundsPresent=false;};
class System {
public:
    struct Host {std::function<std::optional<Anchor>(uint64_t)> anchor;std::function<uint64_t(uint64_t)> allocate;};
    struct Entry{uint64_t anchor=0,order=0;Model model;};
    explicit System(Host host={}):host_(std::move(host)){}
    int32_t request(const mw::Record&,uint64_t& assigned);
    void capture(uint64_t anchor,const Pose& pose){for(auto& item:entries_)if(item.second.anchor==anchor)item.second.model.capture(pose);}
    void forget(uint64_t anchor){for(auto i=entries_.begin();i!=entries_.end();)if(i->second.anchor==anchor)i=entries_.erase(i);else ++i;}
    std::map<uint64_t,Entry>& entries(){return entries_;}
    const std::map<uint64_t,Entry>& entries()const{return entries_;}
private:
    Host host_;uint64_t nextOrder_=0;std::map<uint64_t,Entry> entries_;
};
}
