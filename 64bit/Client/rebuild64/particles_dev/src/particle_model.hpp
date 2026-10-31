#pragma once
// Simulation/data contract has no D3D/Win32 dependency.
#include <array>
#include <cstdint>
#include <functional>
#include <map>
#include <optional>
#include <string>
#include <vector>
namespace df64::particles {
using V2=std::array<float,2>;using V3=std::array<float,3>;using V4=std::array<float,4>;using Mat=std::array<float,16>;
struct Ramp {float life=1,startScale=1,endScale=1,startRotation=0,endRotation=0;V4 startColor{1,1,1,1},endColor{1,1,1,0};int atlas=1;};
struct Quad : Ramp {V3 position{},direction{},pull{};float animation=1,offset=0,acceleration=0,speed=0,pullAcceleration=0,gravity=0,wind=0,scaleTurbulence=0,rotationTurbulence=0,colorTurbulence=0,scaleY=1,motionBlur=1;int count=0;bool hdr=false;std::string texture;};
struct Explosion : Ramp {V3 position{};float startTime=0,depthModifier=0,motionBlur=1;bool hdr=false;std::string texture;};
struct Sample {V3 center{};V4 color{};float scale=0,rotation=0;V2 uvOrigin{};float uvScale=1;};
// Reference equations from quadparticle.teq and eparticle.teq; not a new integrator.
Sample evaluate(const Quad&,const V4& launch,float time,const V3& wind);
Sample evaluate(const Explosion&,float accurateTime);
struct LaunchVertex {V4 launch;V3 corner;V2 uv;float particleIndex=0;};
struct SpriteVertex {V3 corner;V2 uv;};
using RandomRange=std::function<float(float,float)>;
std::vector<LaunchVertex> launchMesh(size_t count,const RandomRange&);
std::array<SpriteVertex,4> explosionMesh();
struct Box {V3 position{},extent{},direction{0,-1,0};V2 repeat{1,1},scale{1,1},scroll{},impactStartScale{1,1},impactEndScale{1,1};V4 color{1,1,1,1},impactStart{1,1,1,1},impactEnd{1,1,1,0};float windLerp=0,impactLife=1,swingRadius=0,swingFrequency=0;int rays=0,perLine=1,usage=0;bool collision=false,impact=false,wind=false,updateAll=false;std::string texture,impactTexture;};
struct Hit {V3 position{},normal{0,1,0};};
using Collision=std::function<std::optional<Hit>(const V3&,const V3&,float)>;
struct Ray {V3 start{},end{};std::optional<Hit> hit;float phase=0;};
struct Impact {Hit hit;double birth=0;};
struct BoxState {Box parameters;std::vector<Ray> lines;std::vector<Impact> impacts;V3 previous{};bool initialized=false;};
struct BoxVertex {V3 position;uint32_t color=0;V2 uv;};
struct BoxGeometry {std::vector<BoxVertex> main,impact;};
// Explicit preview path: exact legacy exposed-strip sampling/swing/impact timing remains unrecovered.
// Coordinator must opt in; never silently substitute it for original weather.
void advanceBoxPreview(BoxState&,double time,const V3& wind,const RandomRange&,const Collision&);
BoxGeometry boxPreviewGeometry(const BoxState&,double time,const V3& cameraRight,const V3& cameraUp);
}
