#include "env_frame.hpp"
#include <cmath>
#include <stdexcept>
namespace df64::env {
Mat multiply(const Mat& a,const Mat& b){return misc::multiply(a,b);}   // D3DXMatrixMultiply, row vectors
namespace {
Mat scaling3(const render::EnvVec3& s){return {s[0],0,0,0,0,s[1],0,0,0,0,s[2],0,0,0,0,1};}
}
EnvironmentFrame EnvironmentFrameBuilder::build(render::EnvironmentState& state,double totalTime,double frameTime,const EnvCamera& camera){
 if(!std::isfinite(totalTime)||!std::isfinite(frameTime))throw std::runtime_error("env frame: non-finite time");
 EnvironmentFrame f;f.totalTime=totalTime;f.frameTime=frameTime;f.camera=camera;
 // GameWorld::frame: m.environment.beginFrame(totalTime) is the one per-frame registry collection.
 f.lighting=state.beginFrame(totalTime);
 f.timeParams={static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))};
 f.viewProjection=multiply(camera.view,camera.projection);
 f.cameraDirection={camera.view[2],camera.view[6],camera.view[10]};
 f.fogObject=(f.lighting.present&render::env_present::fog)!=0;
 f.clearColor=f.fogObject?f.lighting.packedFogColor:0u;
 const auto& registry=state.requests().registry();const auto& eye=camera.eye;
 // Sky objects / planets (mw_world.cpp drawSky; 100dd850 / 100dce90 / 100dd900).
 std::vector<const render::SkyObjectObject*> before,after;std::multimap<float,const render::PlanetObject*> planets;
 for(const auto& o:registry.order()){
  if(o->type==render::EnvObjectType::SkyObject){const auto* s=static_cast<const render::SkyObjectObject*>(o.get());auto& list=s->renderAfterPlanets?after:before;
   auto at=list.begin();while(at!=list.end()&&(*at)->logicalDistance>=s->logicalDistance)++at;list.insert(at,s);}
  else if(o->type==render::EnvObjectType::Planet){const auto* p=static_cast<const render::PlanetObject*>(o.get());planets.emplace(p->intensity,p);}
 }
 const auto skyObject=[&](const render::SkyObjectObject* s,bool afterPlanets){SkyDraw d;d.kind=SkyDrawKind::SkyObject;d.xml=s->xmlName;d.guid=s->guid;d.key=s->logicalDistance;d.afterPlanets=afterPlanets;
  // 100dd9b0: Scaling * RotationQuaternion * Translation(eye + Position)
  d.world=multiply(multiply(scaling3(s->scale),misc::rotationMatrix(s->rotation)),misc::translation(eye[0]+s->position[0],eye[1]+s->position[1],eye[2]+s->position[2]));f.sky.push_back(std::move(d));};
 for(const auto* s:before)skyObject(s,false);f.skyBefore=before.size();
 for(const auto& [intensity,p]:planets){if(!p->visible)continue;   // [I] Visible gate (runtime approximation)
  SkyDraw d;d.kind=SkyDrawKind::Planet;d.xml=p->xmlName;d.guid=p->guid;d.key=intensity;
  // 100dce90: Rot(LocalRotation) * T(Distance) * Rot(PlanetRotation) * T(eye)
  d.world=multiply(multiply(multiply(misc::rotationMatrix(p->localRotation),misc::translation(p->distance[0],p->distance[1],p->distance[2])),misc::rotationMatrix(p->planetRotation)),misc::translation(eye[0],eye[1],eye[2]));
  f.sky.push_back(std::move(d));++f.planetDraws;}
 for(const auto* s:after)skyObject(s,true);f.skyAfter=after.size();
 // Cloud layer (misc_dev cloud_layer.cpp draw order): 013a4f50 with the previous collection's pointers first.
 auto& c=f.clouds;c.params=params_.beginFrame(registry,previousRelative_);
 const render::AtmosphereObject* atmosphere=nullptr;const render::HemisphereObject* hemisphere=nullptr;
 for(const auto& o:registry.order()){
  if(o->type==render::EnvObjectType::Atmosphere)atmosphere=static_cast<const render::AtmosphereObject*>(o.get());
  else if(o->type==render::EnvObjectType::Hemisphere)hemisphere=static_cast<const render::HemisphereObject*>(o.get());
 }
 params_.collected(atmosphere,hemisphere);
 if(!hemisphere)return f;
 if(!(texturesKnown_&&textureOwner_==hemisphere->guid&&names_==hemisphere->textures)){   // 0129c460 fill (load once per hemisphere/name set)
  texturesKnown_=true;textureOwner_=hemisphere->guid;names_=hemisphere->textures;loaded_.clear();layers_=misc::HemisphereLayers{};
  for(const auto& n:names_)if(probe_(n))loaded_.push_back(n);
 }
 if(layerOwner_!=hemisphere->guid){layerOwner_=hemisphere->guid;layers_=misc::HemisphereLayers{};}
 if(atmosphere)c.selected=layers_.select(loaded_.size(),atmosphere->cloudCover);
 previousRelative_=layers_.relative;
 c.draw=true;c.world=misc::hemisphereWorld(*hemisphere,eye);c.relative=layers_.relative;c.slot0=layers_.slot0;c.slot1=layers_.slot1;c.current=layers_.current;c.textures=loaded_;
 c.planets=misc::planetSlots(registry,eye);
 return f;
}
}
