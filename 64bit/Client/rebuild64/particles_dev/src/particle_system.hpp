#pragma once
#include "particle_model.hpp"
#include "proxy_runtime.hpp"
#include <variant>
namespace df64::particles {
struct Emitter {uint64_t guid=0;std::variant<Quad,Explosion,BoxState> data;};
class ParticleSystem {
public:
 struct Host {
  std::function<void(const mw::Record&)> post;
  std::function<uint64_t(uint64_t)> allocate;
  std::function<bool(uint64_t,const V3&)> insert;
  std::function<int32_t(uint64_t)> remove;
  std::function<bool(uint64_t,V3&)> pose;
  std::function<bool(uint64_t,const V3&)> move;
  std::function<void(uint16_t,const std::string&)> diagnostic;
 };
 explicit ParticleSystem(Host host={});void host(Host);
 static bool handles(uint16_t);
 // true means consumed. Unsupported concrete families return a failure receipt, never success.
 bool dispatch(const mw::Record&);
 void forget(uint64_t);bool owns(uint64_t)const;
 void refreshPositions();
 const std::map<uint64_t,Emitter>& emitters()const{return emitters_;}
 std::map<uint64_t,Emitter>& emitters(){return emitters_;}
private:
 Host host_;std::map<uint64_t,Emitter> emitters_;
 void receipt(const mw::Record&,int32_t,uint64_t);
};
}
