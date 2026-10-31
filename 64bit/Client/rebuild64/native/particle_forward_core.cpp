// Split out of particle_forward.cpp (unchanged calculations and call order); see particle_forward_core.hpp.
#include "particle_forward_core.hpp"
#include <cmath>
#include <stdexcept>
#include <type_traits>
namespace df64::particles::forward {
void rampConstants(ConstantSink& s,const Ramp& p){
 s.scalar("ParticleLifeTime",p.life);s.scalar("StartScale",p.startScale);s.scalar("EndScale",p.endScale);s.scalar("StartRotation",p.startRotation);s.scalar("EndRotation",p.endRotation);
 s.vector("StartColor",p.startColor.data(),4);s.vector("EndColor",p.endColor.data(),4);s.integer("NumTextures",p.atlas);
}
void quadConstants(ConstantSink& s,const Quad& p){
 rampConstants(s,p);s.vector("ParticlePosition",p.position.data(),3);s.vector("ParticleStartDirection",p.direction.data(),3);s.vector("PullPoint",p.pull.data(),3);
 s.scalar("AnimationFrequency",p.animation);s.scalar("ParticleOffsetScale",p.offset);s.scalar("ParticleAcceleration",p.acceleration);s.scalar("ParticleStartSpeed",p.speed);
 s.scalar("PullAcceleration",p.pullAcceleration);s.scalar("GravityInfluence",p.gravity);s.scalar("WindInfluence",p.wind);s.scalar("ScaleTurbulencePercent",p.scaleTurbulence);
 s.scalar("RotationTurbulencePercent",p.rotationTurbulence);s.scalar("ColorTurbulencePercent",p.colorTurbulence);s.scalar("ScaleY",p.scaleY);
}
void explosionConstants(ConstantSink& s,const Explosion& p){rampConstants(s,p);s.vector("ParticlePosition",p.position.data(),3);s.scalar("StartTime",p.startTime);s.scalar("DepthModifier",p.depthModifier);}
Mat transpose(const Mat& view){Mat t{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j)t[i*4+j]=view[j*4+i];return t;}
std::array<float,4> timeParams(float total,float delta,float accurate){return {total,delta,accurate,std::sin(total)};}
std::vector<uint16_t> indices(size_t count,bool box){std::vector<uint16_t> out;out.reserve(count*6);for(size_t i=0;i<count;++i){const auto b=static_cast<uint16_t>(i*4);for(auto n:box?std::array<uint16_t,6>{0,1,2,2,1,3}:std::array<uint16_t,6>{0,1,2,0,2,3})out.push_back(static_cast<uint16_t>(b+n));}return out;}
void validatePass(const ForwardHost& host,bool hdr,float motion){if(host.selectPass){if(!host.selectPass(hdr,motion))throw std::runtime_error("original particle render pass unavailable");}else if(!std::isfinite(motion))throw std::runtime_error("nonfinite particle motion multiplier");}
void Weather::prune(const ParticleSystem& system){for(auto it=sims_.begin();it!=sims_.end();){const auto found=system.emitters().find(it->first);if(found==system.emitters().end()||!std::holds_alternative<BoxState>(found->second.data))it=sims_.erase(it);else ++it;}}
void Weather::update(uint64_t guid,BoxState& box,const render::EnvironmentLighting& lighting,const ForwardHost& host){
 auto& simulation=sims_[guid];if(!box.initialized)simulation=legacy_weather::Simulation{};
 const auto& p=box.parameters;
 legacy_weather::Parameters parameters;parameters.position=p.position;parameters.extent=p.extent;parameters.direction=p.direction;parameters.rays=static_cast<uint32_t>(p.rays);parameters.collision=p.collision;parameters.updateAll=p.updateAll;
 std::optional<legacy_weather::Wind> wind;
 if(lighting.present&render::env_present::wind)wind=legacy_weather::Wind{lighting.windDirection,lighting.windParams[3]};
 if(simulation.update(parameters,p.wind,p.windLerp,wind,host.random15,host.weatherCollision))++counters_.updates;box.initialized=true;
}
legacy_weather::Geometry Weather::geometry(uint64_t guid,const BoxState& box,const Mat& view,double accurateTime)const{
 const auto& p=box.parameters;const auto found=sims_.find(guid);
 if(found==sims_.end())throw std::runtime_error("weather simulation unavailable");
 legacy_weather::DrawParameters parameters;parameters.extent=p.extent;parameters.direction=found->second.direction();parameters.scale=p.scale;parameters.repeat=p.repeat;parameters.scroll=p.scroll;
 parameters.impactStartScale=p.impactStartScale;parameters.impactEndScale=p.impactEndScale;parameters.impactStart=p.impactStart;parameters.impactEnd=p.impactEnd;parameters.impactLife=p.impactLife;
 parameters.swingRadius=p.swingRadius;parameters.swingFrequency=p.swingFrequency;parameters.perLine=static_cast<uint32_t>(p.perLine);parameters.usage=static_cast<uint32_t>(p.usage);parameters.impact=p.impact;
 legacy_weather::View v;v.right={view[0],view[4],view[8]};v.up={view[1],view[5],view[9]};v.time=accurateTime;
 return legacy_weather::geometry(found->second.rays().lines(),parameters,v);
}
void Weather::counted(size_t mainQuads,size_t impactQuads){counters_.mainQuads+=mainQuads;counters_.impactQuads+=impactQuads;}
void Weather::startingDirection(uint64_t guid,const V3& direction){const auto found=sims_.find(guid);if(found!=sims_.end())found->second.startingDirection(direction);}
size_t Weather::rays()const{size_t n=0;for(const auto& item:sims_)n+=item.second.rays().lines().size();return n;}
LoopStats run(ParticleSystem& system,Weather& weather,const ForwardHost& host,const render::EnvironmentLighting& lighting,const std::function<void(uint64_t,Emitter&)>& draw){
 LoopStats out;system.refreshPositions();weather.prune(system);
 for(auto& pair:system.emitters()){
  try{
   if(auto* box=std::get_if<BoxState>(&pair.second.data))weather.update(pair.first,*box,lighting,host);
   if(host.visible&&!host.visible(pair.first))continue;
   draw(pair.first,pair.second);++out.drawn;
  }catch(const std::exception& e){++out.unsupported;++out.reasons[e.what()];}
 }return out;
}
}
