#include "particle_system.hpp"
#include "proxy_structs.gen.hpp"
#include <cmath>
#include <type_traits>
#include <stdexcept>
namespace df64::particles {
namespace {
using namespace mw;
V3 vec(const std::optional<Vec3>& v){if(!v)throw ProxyError("particle vector missing");return {v->x,v->y,v->z};}
V2 vec2(const std::optional<Vec2>& v){if(!v)throw ProxyError("particle vec2 missing");return {v->x,v->y};}
V4 color(const std::optional<ColorRGBA>& v){if(!v)throw ProxyError("particle color missing");return {v->r,v->g,v->b,v->a};}
std::string text(const std::optional<std::string>& v){if(!v)throw ProxyError("particle texture missing");std::string n=*v;for(auto& c:n)if(c=='\\')c='/';if((!n.empty()&&n[0]=='/')||n.find(':')!=std::string::npos||n.find("..")!=std::string::npos||n.find('\0')!=std::string::npos)throw ProxyError("unsafe particle texture");return n;}
void finite(float v){if(!std::isfinite(v))throw ProxyError("nonfinite particle parameter");}
template<size_t N> void finite(const std::array<float,N>& v){for(auto x:v)finite(x);}
void valid(const Ramp& p){finite(p.life);finite(p.startScale);finite(p.endScale);finite(p.startRotation);finite(p.endRotation);finite(p.startColor);finite(p.endColor);if(p.life<=0||p.atlas<1||p.atlas>1024)throw ProxyError("invalid particle lifetime/atlas");}
void valid(const Quad& p){valid(static_cast<const Ramp&>(p));finite(p.position);finite(p.direction);finite(p.pull);for(float f:{p.animation,p.offset,p.acceleration,p.speed,p.pullAcceleration,p.gravity,p.wind,p.scaleTurbulence,p.rotationTurbulence,p.colorTurbulence,p.scaleY,p.motionBlur})finite(f);if(p.animation<=0||p.count<0||p.count>16383||p.gravity<0||p.wind<0||p.pullAcceleration<0)throw ProxyError("particle count/divisor/power base outside supported bounds");}
void valid(const Explosion& p){valid(static_cast<const Ramp&>(p));finite(p.position);finite(p.startTime);finite(p.depthModifier);finite(p.motionBlur);}
void valid(const Box& p){finite(p.position);finite(p.extent);finite(p.direction);finite(p.repeat);finite(p.scale);finite(p.scroll);finite(p.impactStartScale);finite(p.impactEndScale);finite(p.color);finite(p.impactStart);finite(p.impactEnd);for(float f:{p.windLerp,p.impactLife,p.swingRadius,p.swingFrequency})finite(f);if(p.rays<0||p.rays>16383||p.perLine<0||p.perLine>1024||static_cast<int64_t>(p.rays)*p.perLine>65536||(p.impact&&p.impactLife<=0)||p.extent[0]<0||p.extent[1]<0||p.extent[2]<0)throw ProxyError("render box bounds/budget invalid");}
void update(Quad& p,const px::P297_euu& r){const auto m=static_cast<uint32_t>(r.fCk);
 if(m&0x800001u)p.animation=r.AnimationFrequency;
 if(m&0x200001u)p.colorTurbulence=r.ColorTurbulencePercent;
 if(m&0x40001u)p.endColor=color(r.EndColor);
 if(m&0x10001u)p.endRotation=r.EndRotation;
 if(m&0x4001u)p.endScale=r.EndScale;
 if(m&0x401u)p.gravity=r.GravityInfluence;
 if(m&0x2000001u)p.motionBlur=r.fCr;
 if(m&0x400001u)p.count=r.NumParticles;
 if(m&0x1001u)p.atlas=r.NumTextures;
 if(m&0x21u)p.acceleration=r.ParticleAcceleration;
 if(m&0x9u)p.life=r.ParticleLifeTime;
 if(m&0x11u)p.offset=r.fCm;
 if(m&0x5u)p.position=vec(r.fCl);
 if(m&0x81u)p.direction=vec(r.fCo);
 if(m&0x41u)p.speed=r.fCn;
 if(m&0x201u)p.pullAcceleration=r.PullAcceleration;
 if(m&0x101u)p.pull=vec(r.fCp);
 if(m&0x100001u)p.rotationTurbulence=r.RotationTurbulencePercent;
 if(m&0x80001u)p.scaleTurbulence=r.ScaleTurbulencePercent;
 if(m&0x1u)p.scaleY=r.ScaleY;
 if(m&0x20001u)p.startColor=color(r.StartColor);
 if(m&0x8001u)p.startRotation=r.StartRotation;
 if(m&0x2001u)p.startScale=r.StartScale;
 if(m&0x1u)p.texture=text(r.TextureName);
 if(m&0x1000001u)p.hdr=r.fCq;
 if(m&0x801u)p.wind=r.WindInfluence;
 valid(p);}
void update(Explosion& p,const px::P635_izd& r){const auto m=static_cast<uint32_t>(r.jpz);
 if(m&0x2001u)p.depthModifier=r.DepthModifier;
 if(m&0x401u)p.endColor=color(r.EndColor);
 if(m&0x101u)p.endRotation=r.EndRotation;
 if(m&0x41u)p.endScale=r.EndScale;
 if(m&0x4001u)p.motionBlur=r.fCr;
 if(m&0x11u)p.atlas=r.NumTextures;
 if(m&0x9u)p.life=r.ParticleLifeTime;
 if(m&0x5u)p.position=vec(r.fCl);
 if(m&0x201u)p.startColor=color(r.StartColor);
 if(m&0x81u)p.startRotation=r.StartRotation;
 if(m&0x21u)p.startScale=r.StartScale;
 if(m&0x1001u)p.startTime=r.StartTime;
 if(m&0x1u)p.texture=text(r.TextureName);
 if(m&0x801u)p.hdr=r.fCq;
 valid(p);}
void update(Box& p,const px::P563_aqo& r){const auto m=static_cast<uint32_t>(r.aPz);
 if(m&0x9u)p.impactEnd=color(r.ImpactEndColor);
 if(m&0x4001u)p.impactLife=r.ImpactLifeTime;
 if(m&0x5u)p.impactStart=color(r.ImpactStartColor);
 if(m&0x1u)p.impactTexture=text(r.ImpactTexture);
 if(m&0x401u)p.impactEndScale=vec2(r.ImpactTextureEndScale);
 if(m&0x201u)p.impactStartScale=vec2(r.ImpactTextureStartScale);
 if(m&0x3u)p.color=color(r.MainColor);
 if(m&0x1u)p.texture=text(r.MainTexture);
 if(m&0x2001u)p.windLerp=r.MaxWindLerp;
 if(m&0x21u)p.perLine=r.NumParticlesPerLine;
 if(m&0x11u)p.rays=r.NumberOfRays;
 if(m&0x1u)p.usage=r.aPA;
 if(m&0x801u)p.extent=vec(r.OffsetValues);
 if(m&0x1u)p.position=vec(r.Position);
 if(m&0x1001u)p.direction=vec(r.StartingDirection);
 if(m&0x41u)p.repeat=vec2(r.TextureRepeat);
 if(m&0x81u)p.scale=vec2(r.TextureScale);
 if(m&0x101u)p.scroll=vec2(r.TextureScrollSpeed);
 if(m&0x80001u)p.updateAll=r.UpdateAllLinesEveryFrame;
 if(m&0x100001u)p.collision=r.UseCollisionTest;
 if(m&0x20001u)p.impact=r.UseImpact;
 if(m&0x40001u)p.wind=r.UseWindInfluence;
 if(m&1u){p.swingRadius=r.MaxParticleSwingRadius;p.swingFrequency=r.MaxParticleSwingFrequency;}else{if(m&0x8000u)p.swingRadius=32768.0f;if(m&0x10000u)p.swingFrequency=32768.0f;}
 valid(p);}

int index(const Record& r,const char* n){const int i=r.fieldIndex(n);if(i<0)throw ProxyError("particle request field absent");return i;}
uint64_t guid(const Record& r,const char* n){return getGuid(r,static_cast<size_t>(index(r,n))).value_or(0);}
bool flag(const Record& r,const char* n){return getInt(r,static_cast<size_t>(index(r,n)))!=0;}
}
ParticleSystem::ParticleSystem(Host h):host_(std::move(h)){}void ParticleSystem::host(Host h){host_=std::move(h);}
bool ParticleSystem::handles(uint16_t id){return id==0x84||id==0x85||id==0x129||id==0x27b||id==0x233;}
void ParticleSystem::receipt(const mw::Record& r,int32_t result,uint64_t engine){if(!flag(r,"awP")&&!(flag(r,"jse")&&result!=0))return;if(!host_.post)throw mw::ProxyError("particle receipt callback missing");auto out=mw::makeRecord(r.id==0x233?0xcb:0xd9);out->header[0]=r.header[1];mw::setRecord(*out,static_cast<size_t>(index(*out,"ckF")),mw::valueRecord(engine));mw::setRecord(*out,static_cast<size_t>(index(*out,"pt")),mw::valueRecord(guid(r,"GUID")));mw::setInt(*out,static_cast<size_t>(index(*out,"cW")),result);host_.post(*out);}
bool ParticleSystem::dispatch(const mw::Record& r){
 if(!handles(r.id))return false;
 if((flag(r,"awP")||flag(r,"jse"))&&!host_.post)throw mw::ProxyError("particle receipt callback missing before mutation");
 int32_t result=0;uint64_t engine=~uint64_t(0);
 try{
  if(r.id==0x84||r.id==0x85)throw mw::ProxyError("standard/Tri1 simulation not yet recovered; request rejected");
  const auto mask=static_cast<uint32_t>(mw::getInt(r,static_cast<size_t>(index(r,r.id==0x129?"fCk":r.id==0x27b?"jpz":"aPz"))));
  uint64_t id=r.header[0];const bool create=(mask&1)!=0;auto found=emitters_.find(id);
  if(!create&&r.id!=0x233&&(mask&2)){
   if(found==emitters_.end())result=-5;else if(!host_.remove)throw mw::ProxyError("particle removal callback missing");else{result=host_.remove(id);if(result==0)emitters_.erase(id);}
  }else if(!create&&found==emitters_.end())result=r.id==0x233?-1:-5;
  else{
   if(create&&emitters_.size()>=1024)throw mw::ProxyError("particle emitter budget exceeded");
   Emitter candidate;if(!create)candidate=found->second;
   if(r.id==0x129){if(create)candidate.data=Quad{};auto* p=std::get_if<Quad>(&candidate.data);if(!p)throw mw::ProxyError("not a quad particle object");update(*p,mw::px::P297_euu::from(r));}
   else if(r.id==0x27b){if(create)candidate.data=Explosion{};auto* p=std::get_if<Explosion>(&candidate.data);if(!p)throw mw::ProxyError("not an explosion particle object");update(*p,mw::px::P635_izd::from(r));}
   else{if(create)candidate.data=BoxState{};auto* p=std::get_if<BoxState>(&candidate.data);if(!p)throw mw::ProxyError("not a render box object");update(p->parameters,mw::px::P563_aqo::from(r));}
   V3 pos=std::visit([](const auto& value)->V3{using T=std::decay_t<decltype(value)>;if constexpr(std::is_same_v<T,BoxState>)return value.parameters.position;else return value.position;},candidate.data);
   for(float v:pos)if(v< -32768||v>=32768)throw mw::ProxyError("particle placement outside 16.16 range");
   if(create){if(flag(r,"V")){if(!host_.allocate)throw mw::ProxyError("particle GUID callback missing");id=host_.allocate(id);}if(id==0||id==~uint64_t(0)||emitters_.count(id))throw mw::ProxyError("invalid/duplicate particle GUID");if(!host_.insert||!host_.insert(id,pos))throw mw::ProxyError("particle engine insertion failed");engine=id;}
   else if(r.id!=0x233&&(mask&4)&&(!host_.move||!host_.move(id,pos)))throw mw::ProxyError("particle movement failed");
   candidate.guid=id;emitters_.insert_or_assign(id,std::move(candidate));
  }
 }catch(const std::exception& e){result=-1;if(host_.diagnostic)host_.diagnostic(r.id,e.what());}
 receipt(r,result,engine);return true;
}
void ParticleSystem::forget(uint64_t id){emitters_.erase(id);}bool ParticleSystem::owns(uint64_t id)const{return emitters_.count(id)!=0;}
void ParticleSystem::refreshPositions(){if(!host_.pose)return;for(auto& pair:emitters_){V3 p{};if(!host_.pose(pair.first,p))continue;std::visit([&](auto& v){using T=std::decay_t<decltype(v)>;if constexpr(std::is_same_v<T,BoxState>)v.parameters.position=p;else v.position=p;},pair.second.data);}}
}
