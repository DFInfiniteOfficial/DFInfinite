#include "mod_materials.hpp"
#include "bmp_texture.hpp"
#include "original_program.hpp"
#include "asset_io.hpp"
#include "bitmap.hpp"
#include "texture.hpp"
#include "render_assets.hpp"
#include "material_resolution.hpp"
#include <cmath>
#include <stdexcept>
namespace df64::modmaterials {
namespace {
using V3=std::array<float,3>;
V3 cross(const V3& a,const V3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
float dot(const V3& a,const V3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
V3 normal(const V3& v){const float n=std::sqrt(dot(v,v));if(n<1e-12f)throw std::runtime_error("degenerate camera");return {v[0]/n,v[1]/n,v[2]/n};}
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j)for(size_t k=0;k<4;++k)r[i*4+j]+=a[i*4+k]*b[k*4+j];return r;}
std::string lower(std::string v){for(auto& c:v)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return v;}
}
const std::vector<EffectInfo>& effects(){
 // hairshader: ps_1_1 literal range law measured by dfdx11_mod_materials_tests --probe (c2.w=5 / c3.w=1.25 act as 1).
 // Game pack = modern hair (authored intent + Kajiya-Kay highlights); exact pack kept for the classic path.
 // lavashadersoft: technique T0 = VS + PS1_1 (samples Tex0 twice; the nrand.bmp Texture1 record feeds NormalSampler,
 // which only the unused LavaPS reads). Game pack = modern lava (LavaPS intent: nrand fbm flow, emissive heat).
 static const std::vector<EffectInfo> list{
  {"hairshader.teq","hairshader_mod","hairshader",true,true,true,nullptr},
  {"lavashadersoft.teq","lavashadersoft_mod","lavashadersoft",true,false,true,"NormalSampler"}};
 return list;}
const EffectInfo* effectInfo(const std::string& effect){const auto e=lower(effect);for(const auto& i:effects())if(e==i.effect)return &i;return nullptr;}
render::TextureData loadTextureFile(const std::filesystem::path& file){
 const auto bytes=readAsset(file);if(bmp::isBmp(bytes))return bmp::decode(bytes);
 if(lower(file.extension().string())==".tga")return prepareTexture(readTga(bytes));
 return prepareTexture(readTexture(bytes));}
std::filesystem::path resolveTexture(const ResourceCatalog& catalog,const std::filesystem::path& root,const std::string& name){
 // The original texture manager requests DDS first (material_resolution.hpp); a plain archive hit is the fallback.
 if(const auto* dds=resolveDdsTexture(catalog,name))return root/dds->name;
 std::string path=name;for(auto& c:path)if(c=='\\')c='/';
 if(const auto* r=catalog.byName(path))return root/r->name;if(const auto* r=catalog.byName("texture/"+path))return root/r->name;
 throw std::runtime_error("texture missing: "+name);}
std::array<float,4> Frame::timeParams()const{return {time,delta,time,std::sin(time)};}
Frame perspective(const V3& eye,const V3& target,float fov,float zn,float zf){
 Frame f;const auto z=normal({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=normal(cross({0,1,0},z)),y=cross(z,x);
 f.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};
 const float h=1.0f/std::tan(fov*.5f);f.projection={};f.projection[0]=h;f.projection[5]=h;f.projection[10]=zf/(zf-zn);f.projection[11]=1;f.projection[14]=-zn*zf/(zf-zn);
 f.viewProjection=multiply(f.view,f.projection);return f;}
void bindDx11(dx11::OriginalProgram& p,const DrawInputs& d,const Frame& f,const Mat& viewProjection){
 const auto& l=f.lighting;p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",viewProjection);
 p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);
 p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);
 const auto light=render::planetaryLightDir1(l);p.floats("REEnvPlanetaryLightDir1",light.data(),3);
 const auto t=f.timeParams();p.floats("REPTimeParams",t.data(),4);
 p.floats("REPMaterialDiffuse",d.diffuse.data(),4);
 p.floats("REBBoundingBoxMin",d.boxMin.data(),3);p.floats("REBBoundingBoxMax",d.boxMax.data(),3);
 p.floats("REPLerpPositionDirection",d.lerpPosition.data(),3);
 const auto w=render::windParams(l);const auto dir=render::windDirection(l);p.floats("REEnvWindParams",w.data(),4);p.floats("REEnvWindDirection",dir.data(),3);}
}
