#include "particle_model.hpp"
#include <algorithm>
#include <cmath>
#include <stdexcept>
namespace df64::particles {
namespace {
float frac(float x){return x-std::floor(x);}float sat(float x){return std::clamp(x,0.0f,1.0f);}float lerp(float a,float b,float t){return a+(b-a)*t;}
V3 add(V3 a,const V3& b){for(size_t i=0;i<3;++i)a[i]+=b[i];return a;}V3 mul(V3 a,float f){for(auto& x:a)x*=f;return a;}
V3 norm(V3 a){const float n=std::sqrt(a[0]*a[0]+a[1]*a[1]+a[2]*a[2]);return n>0?mul(a,1/n):V3{};}
void atlas(Sample& s,int side,float t){if(side<1)throw std::invalid_argument("particle atlas side must be positive");const float f=std::floor(static_cast<float>(side)*static_cast<float>(side)*t);s.uvScale=1.0f/static_cast<float>(side);s.uvOrigin={std::fmod(f,static_cast<float>(side))*s.uvScale,std::floor(f/static_cast<float>(side))*s.uvScale};}
uint32_t packed(const V4& c){const auto b=[](float x){return static_cast<uint32_t>(sat(x)*255+0.5f);};return (b(c[3])<<24)|(b(c[0])<<16)|(b(c[1])<<8)|b(c[2]);}
void quad(std::vector<BoxVertex>& out,V3 center,V3 right,V3 up,V2 size,V4 color,V2 uv,V2 repeat){const std::array<V2,4> corners{{{-0.5f,-0.5f},{-0.5f,0.5f},{0.5f,0.5f},{0.5f,-0.5f}}};const std::array<V2,4> tex{{{0,1},{0,0},{1,0},{1,1}}};for(size_t i=0;i<4;++i)out.push_back({add(add(center,mul(right,corners[i][0]*size[0])),mul(up,corners[i][1]*size[1])),packed(color),{uv[0]+tex[i][0]*repeat[0],uv[1]+tex[i][1]*repeat[1]}});}
}
Sample evaluate(const Quad& p,const V4& v,float time,const V3& wind){
 if(!(p.life>0&&p.animation>0))throw std::invalid_argument("invalid particle time divisor");
 const float t=frac(time/p.life+v[3]),age=t*p.life,half=age*0.5f;Sample s;
 s.scale=lerp(p.startScale*(1+v[0]*p.scaleTurbulence),p.endScale*(1+v[0]*p.scaleTurbulence),t);
 s.rotation=lerp(p.startRotation*(1+v[1]*p.rotationTurbulence),p.endRotation*(1+v[1]*p.rotationTurbulence),t);
 for(size_t i=0;i<4;++i)s.color[i]=lerp(p.startColor[i]+v[2]*p.colorTurbulence,p.endColor[i]+v[2]*p.colorTurbulence,t);
 s.center={p.offset*v[0],p.offset*v[1]*p.scaleY,p.offset*v[2]};
 for(size_t i=0;i<3;++i)s.center[i]+=p.position[i]+p.speed*v[i]*age+p.direction[i]*p.acceleration*age+wind[i]*std::pow(p.wind,half)*sat(p.wind);
 s.center[1]-=std::pow(p.gravity,half)*sat(p.gravity);
 V3 delta{};for(size_t i=0;i<3;++i)delta[i]=p.pull[i]-s.center[i];
 s.center=add(s.center,mul(norm(delta),std::pow(p.pullAcceleration,half)*sat(p.pullAcceleration)));
 atlas(s,p.atlas,frac(time/p.animation+v[3]));return s;
}
Sample evaluate(const Explosion& p,float time){if(!(p.life>0))throw std::invalid_argument("invalid explosion lifetime");float t=sat((time-p.startTime)/p.life);if(t>=1)t=0.99999f;Sample s;s.center=p.position;s.scale=lerp(p.startScale,p.endScale,t);s.rotation=lerp(p.startRotation,p.endRotation,t);for(size_t i=0;i<4;++i)s.color[i]=lerp(p.startColor[i],p.endColor[i],t*t*t);atlas(s,p.atlas,t);return s;}
std::vector<LaunchVertex> launchMesh(size_t count,const RandomRange& random){if(!random||count>16383)throw std::invalid_argument("quad mesh needs random source and <=16383 particles");std::vector<LaunchVertex> out;out.reserve(count*4);const auto corners=explosionMesh();for(size_t i=0;i<count;++i){V3 direction=norm({random(-1,1),random(-1,1),random(-1,1)});const V4 launch{direction[0],direction[1],direction[2],random(0,1)};for(const auto& c:corners)out.push_back({launch,c.corner,c.uv,static_cast<float>(i)});}return out;}
std::array<SpriteVertex,4> explosionMesh(){return {{{{-0.5f,-0.5f,0},{0,1}},{{-0.5f,0.5f,0},{0,0}},{{0.5f,0.5f,0},{1,0}},{{0.5f,-0.5f,0},{1,1}}}};}
void advanceBoxPreview(BoxState& s,double time,const V3& wind,const RandomRange& random,const Collision& collision){
 auto& p=s.parameters;if(!random||p.rays<0||p.rays>16383||p.perLine<0||p.perLine>1024||p.rays*static_cast<int64_t>(p.perLine)>65536)throw std::invalid_argument("render box budget");
 if(p.collision&&!collision)throw std::runtime_error("render box collision callback absent");
 s.impacts.erase(std::remove_if(s.impacts.begin(),s.impacts.end(),[&](const Impact& i){return time-i.birth>=p.impactLife;}),s.impacts.end());
 const bool moved=!s.initialized||s.previous!=p.position;
 if(!moved&&!p.updateAll&&s.lines.size()==static_cast<size_t>(p.rays))return;
 s.lines.clear();s.lines.reserve(static_cast<size_t>(p.rays));V3 direction=p.direction;if(p.wind)direction=add(direction,mul(wind,p.windLerp));direction=norm(direction);
 for(int i=0;i<p.rays;++i){Ray r;r.start={p.position[0]+random(-p.extent[0],p.extent[0]),p.position[1]+p.extent[1]*0.9f,p.position[2]+random(-p.extent[2],p.extent[2])};r.phase=random(0,1);const float distance=p.extent[1]*2;r.end=add(r.start,mul(direction,distance));if(p.collision){r.hit=collision(r.start,direction,distance);if(r.hit){r.end=r.hit->position;if(p.impact&&s.impacts.size()<65536)s.impacts.push_back({*r.hit,time});}}s.lines.push_back(r);}
 s.previous=p.position;s.initialized=true;
}
BoxGeometry boxPreviewGeometry(const BoxState& s,double time,const V3& right,const V3& up){BoxGeometry out;const auto& p=s.parameters;for(const auto& r:s.lines){for(int i=0;i<p.perLine;++i){const float t=frac(static_cast<float>(time)*p.scroll[1]+r.phase+static_cast<float>(i)/static_cast<float>(p.perLine));V3 c{};for(size_t j=0;j<3;++j)c[j]=lerp(r.start[j],r.end[j],t);c=add(c,mul(right,std::sin(static_cast<float>(time)*p.swingFrequency+r.phase*6.2831853f)*p.swingRadius));quad(out.main,c,right,up,p.scale,p.color,{static_cast<float>(time)*p.scroll[0],static_cast<float>(time)*p.scroll[1]},p.repeat);}}
 for(const auto& i:s.impacts){if(!(p.impactLife>0))continue;const float t=sat(static_cast<float>(time-i.birth)/p.impactLife);V4 color{};V2 size{};for(size_t j=0;j<4;++j)color[j]=lerp(p.impactStart[j],p.impactEnd[j],t);for(size_t j=0;j<2;++j)size[j]=lerp(p.impactStartScale[j],p.impactEndScale[j],t);V3 tangent=norm({i.hit.normal[1],-i.hit.normal[0],0});V3 bitangent{i.hit.normal[1]*tangent[2]-i.hit.normal[2]*tangent[1],i.hit.normal[2]*tangent[0]-i.hit.normal[0]*tangent[2],i.hit.normal[0]*tangent[1]-i.hit.normal[1]*tangent[0]};quad(out.impact,i.hit.position,tangent,bitangent,size,color,{0,0},{1,1});}return out;
}
}
