#pragma once
#include "legacy_particle_model.hpp"
#include "middleware/proxy_runtime.hpp"
#include <map>
#include <memory>
#include <string>
namespace df64::legacy_particles {
// Original 0x84/0131c600 request contract. Kept unrouted until draw/retirement
// integration is complete; the existing main router continues explicit failure.
class StandardRequests {
public:
    struct Host {
        std::function<void(const mw::Record&)> post;
        std::function<uint64_t(uint64_t)> allocate;
        std::function<bool(uint64_t)> insertAtOrigin;
        std::function<int32_t(uint64_t)> retire;
        std::function<bool(const std::string&)> texture;
        StandardEmitter::Random15 random;
    };
    struct State {std::unique_ptr<StandardEmitter> emitter;std::string texture;bool textureLoaded=false,active=true;};
    explicit StandardRequests(Host host):host_(std::move(host)){}
    int32_t request(const mw::Record&);
    void step(double total,double delta);
    const State* find(uint64_t guid)const{const auto i=states_.find(guid);return i==states_.end()?nullptr:&i->second;}
    void forget(uint64_t guid){states_.erase(guid);}
private:
    Host host_;std::map<uint64_t,State> states_;
};
}
