#include "mod_shadow.hpp"
#include "original_program.hpp"
#include <algorithm>
#include <cmath>
#include <stdexcept>
namespace df64::dx11::shadow {
namespace {
void check(HRESULT status,const char* what){if(FAILED(status))throw std::runtime_error(std::string("mod_shadow: ")+what);}
float dot(const Vec3& a,const Vec3& b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
Vec3 cross(const Vec3& a,const Vec3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
Vec3 normal(Vec3 v){const float l=std::sqrt(dot(v,v));if(!(l>0))throw std::runtime_error("mod_shadow: degenerate vector");return {v[0]/l,v[1]/l,v[2]/l};}
}
Profile profile(Quality q){
 switch(q){
  case Quality::Low:return {2,1024,0,80};
  case Quality::Medium:return {3,1536,1,120};
  case Quality::High:return {3,2048,1,160};
  case Quality::Ultra:return {4,4096,2,220};}
 throw std::runtime_error("mod_shadow: quality");}
const char* name(Quality q){switch(q){case Quality::Low:return "low";case Quality::Medium:return "medium";case Quality::High:return "high";case Quality::Ultra:return "ultra";}return "?";}
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
Mat inverse(const Mat& m){
 double a[4][8];for(int r=0;r<4;++r)for(int c=0;c<8;++c)a[r][c]=c<4?m[r*4+c]:(c-4==r);
 for(int c=0;c<4;++c){int p=c;for(int r=c+1;r<4;++r)if(std::abs(a[r][c])>std::abs(a[p][c]))p=r;if(std::abs(a[p][c])<1e-30)throw std::runtime_error("mod_shadow: singular matrix");
  if(p!=c)for(int k=0;k<8;++k)std::swap(a[p][k],a[c][k]);const double d=a[c][c];for(int k=0;k<8;++k)a[c][k]/=d;
  for(int r=0;r<4;++r)if(r!=c){const double f=a[r][c];for(int k=0;k<8;++k)a[r][k]-=f*a[c][k];}}
 Mat out{};for(int r=0;r<4;++r)for(int c=0;c<4;++c)out[r*4+c]=static_cast<float>(a[r][c+4]);return out;}
std::vector<Cascade> cascades(const View& v,const Vec3& lightDirection,const Settings& s,const Profile& p,float reach){
 const float n=v.nearPlane,f=s.distance>0?s.distance:p.distance;if(!(f>n)||!p.cascades||p.cascades>4)throw std::runtime_error("mod_shadow: cascade range");
 const Vec3 z=normal(lightDirection),up=std::abs(z[2])>.99f?Vec3{1,0,0}:Vec3{0,0,1};const Vec3 x=normal(cross(up,z)),y=cross(z,x);
 const float t=std::tan(v.fov*.5f),k=t*t*(1+v.aspect*v.aspect);
 std::vector<float> split(p.cascades+1);for(uint32_t i=0;i<=p.cascades;++i){const float u=float(i)/p.cascades;split[i]=(1-s.splitLambda)*(n+(f-n)*u)+s.splitLambda*n*std::pow(f/n,u);}
 std::vector<Cascade> out;
 for(uint32_t i=0;i<p.cascades;++i){
  Cascade c;c.splitNear=split[i];c.splitFar=split[i+1];const float a=c.splitNear,b=c.splitFar;
  // Minimal sphere around the frustum slice: depends only on (a,b,fov,aspect), so camera rotation cannot resize it.
  float zc=std::min(b,(a+b)*(1+k)*.5f);float r=std::sqrt((b-zc)*(b-zc)+k*b*b);
  Vec3 centre{v.eye[0]+v.forward[0]*zc,v.eye[1]+v.forward[1]*zc,v.eye[2]+v.forward[2]*zc};
  if(s.stable)r=std::ceil(r*16)/16;
  c.radius=r;c.texelWorld=2*r/p.resolution;
  float cx=dot(centre,x),cy=dot(centre,y);const float cz=dot(centre,z);
  if(s.stable){cx=std::floor(cx/c.texelWorld+.5f)*c.texelWorld;cy=std::floor(cy/c.texelWorld+.5f)*c.texelWorld;}
  // Light view: rows = axes transposed (LH, row vectors). Light-space origin on the snapped centre, z from the sun side.
  c.axisX=x;c.axisY=y;c.axisZ=z;c.center={x[0]*cx+y[0]*cy+z[0]*cz,x[1]*cx+y[1]*cy+z[1]*cz,x[2]*cx+y[2]*cy+z[2]*cz};
  const float back=r+reach;c.depthRange=2*r+reach;
  c.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-cx,-cy,-(cz-back),1};
  c.projection={1/r,0,0,0,0,1/r,0,0,0,0,1/c.depthRange,0,0,0,0,1};
  c.viewProjection=multiply(c.view,c.projection);out.push_back(c);}
 return out;}
bool intersects(const Cascade& c,const std::array<float,6>& box){
 float lo[3]={1e30f,1e30f,1e30f},hi[3]={-1e30f,-1e30f,-1e30f};
 for(int corner=0;corner<8;++corner){const Vec3 p{box[corner&1?3:0],box[corner&2?4:1],box[corner&4?5:2]};
  for(int a=0;a<3;++a){const float value=p[0]*c.view[a]+p[1]*c.view[4+a]+p[2]*c.view[8+a]+c.view[12+a];lo[a]=std::min(lo[a],value);hi[a]=std::max(hi[a],value);}}
 return lo[0]<=c.radius&&hi[0]>=-c.radius&&lo[1]<=c.radius&&hi[1]>=-c.radius&&lo[2]<=c.depthRange;}
ShadowMaps::ShadowMaps(Device& device,const Profile& p,const Settings& s):profile_(p){
 auto* d=device.device();
 D3D11_TEXTURE2D_DESC td{};td.Width=td.Height=p.resolution;td.MipLevels=1;td.ArraySize=p.cascades;td.Format=DXGI_FORMAT_R32_TYPELESS;td.SampleDesc.Count=1;td.BindFlags=D3D11_BIND_DEPTH_STENCIL|D3D11_BIND_SHADER_RESOURCE;check(d->CreateTexture2D(&td,nullptr,&texture_),"shadow array");
 for(uint32_t i=0;i<p.cascades;++i){D3D11_DEPTH_STENCIL_VIEW_DESC dv{};dv.Format=DXGI_FORMAT_D32_FLOAT;dv.ViewDimension=D3D11_DSV_DIMENSION_TEXTURE2DARRAY;dv.Texture2DArray.FirstArraySlice=i;dv.Texture2DArray.ArraySize=1;ComPtr<ID3D11DepthStencilView> view;check(d->CreateDepthStencilView(texture_.Get(),&dv,&view),"shadow slice");slices_.push_back(view);}
 D3D11_SHADER_RESOURCE_VIEW_DESC sv{};sv.Format=DXGI_FORMAT_R32_FLOAT;sv.ViewDimension=D3D11_SRV_DIMENSION_TEXTURE2DARRAY;sv.Texture2DArray.MipLevels=1;sv.Texture2DArray.ArraySize=p.cascades;// Receivers sample a plain copy: binding the depth-stencil array itself as an SRV cost ~20 us per draw on the RTX 3090
 // (driver depth decompression on each bind; measured 137 ms per S18 frame), the once-per-frame copy costs ~0.1 ms.
 td.BindFlags=D3D11_BIND_SHADER_RESOURCE;check(d->CreateTexture2D(&td,nullptr,&copy_),"shadow copy");check(d->CreateShaderResourceView(copy_.Get(),&sv,&view_),"shadow view");
 D3D11_SAMPLER_DESC cd{};cd.Filter=D3D11_FILTER_COMPARISON_MIN_MAG_LINEAR_MIP_POINT;cd.AddressU=cd.AddressV=cd.AddressW=D3D11_TEXTURE_ADDRESS_BORDER;cd.BorderColor[0]=cd.BorderColor[1]=cd.BorderColor[2]=cd.BorderColor[3]=1;cd.ComparisonFunc=D3D11_COMPARISON_LESS_EQUAL;cd.MaxLOD=0;check(d->CreateSamplerState(&cd,&compare_),"shadow comparison sampler");
 // Casters: both faces (one-sided foliage cards cast too), slope bias, no depth clip = pancaking of casters nearer than the slab.
 D3D11_RASTERIZER_DESC rd{};rd.FillMode=D3D11_FILL_SOLID;rd.CullMode=D3D11_CULL_NONE;rd.DepthClipEnable=FALSE;rd.SlopeScaledDepthBias=s.slopeBias;rd.DepthBiasClamp=.005f;check(d->CreateRasterizerState(&rd,&raster_),"shadow raster");
 D3D11_DEPTH_STENCIL_DESC dd{};dd.DepthEnable=TRUE;dd.DepthWriteMask=D3D11_DEPTH_WRITE_MASK_ALL;dd.DepthFunc=D3D11_COMPARISON_LESS_EQUAL;check(d->CreateDepthStencilState(&dd,&depth_),"shadow depth");
 D3D11_BLEND_DESC bd{};bd.RenderTarget[0].RenderTargetWriteMask=0;check(d->CreateBlendState(&bd,&noColor_),"shadow blend");}
void ShadowMaps::beginCascade(ID3D11DeviceContext* context,uint32_t index){
 ID3D11ShaderResourceView* none[16]{};context->PSSetShaderResources(0,16,none);
 context->OMSetRenderTargets(0,nullptr,slices_.at(index).Get());context->ClearDepthStencilView(slices_[index].Get(),D3D11_CLEAR_DEPTH,1,0);
 D3D11_VIEWPORT vp{0,0,float(profile_.resolution),float(profile_.resolution),0,1};context->RSSetViewports(1,&vp);}
void ShadowMaps::bindCaster(ID3D11DeviceContext* context,OriginalProgram& program,bool cutout,const render::EffectState& material){
 // Cutout: the material's alpha comparison only (the caster PS discards colour, so the fog colour uniform is compiled out).
 if(cutout){const float control[4]={material.alphaTest?1.f:0.f,float(static_cast<unsigned>(material.alphaCompare)),material.alphaReference/255.f,0.f};program.floats("DF64FixedControl",control,4);}
 program.bind(context);
 if(!cutout)context->PSSetShader(nullptr,nullptr,0);
 context->RSSetState(raster_.Get());context->OMSetDepthStencilState(depth_.Get(),0);context->OMSetBlendState(noColor_.Get(),nullptr,UINT32_MAX);}
void ShadowMaps::endShadowPass(ID3D11DeviceContext* context){context->OMSetRenderTargets(0,nullptr,nullptr);context->CopyResource(copy_.Get(),texture_.Get());}
void ShadowMaps::bindReceiver(OriginalProgram& program,const std::vector<Cascade>& cs,const View& v,const Mat& bound,const Vec3& light,const Settings& s,bool enabled)const{
 const Mat identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};std::vector<std::array<float,16>> matrices(4,identity);std::array<float,4> splits{},texel{},scale{};
 for(size_t i=0;i<cs.size()&&i<4;++i){matrices[i]=cs[i].viewProjection;splits[i]=cs[i].splitFar;texel[i]=cs[i].texelWorld;scale[i]=1/cs[i].depthRange;}
 for(size_t i=cs.size();i<4;++i){splits[i]=cs.empty()?0:cs.back().splitFar;texel[i]=1;scale[i]=1;}
 const bool on=enabled&&s.enhanced&&!cs.empty();
 const float control[4]={on?1.f:0.f,float(std::max<size_t>(cs.size(),1)),float(profile_.pcfRadius),std::clamp(s.strength,0.f,1.f)};
 const float bias[4]={s.normalOffset,s.depthBias,s.blendBand,float(profile_.resolution)};
 const float eye[4]={v.eye[0],v.eye[1],v.eye[2],float(s.debug)},forward[4]={v.forward[0],v.forward[1],v.forward[2],0},dir[4]={light[0],light[1],light[2],0};
 program.matrixArray("DF64ShadowMatrix",matrices);program.matrix("DF64ShadowInverseViewProjection",inverse(bound));
 program.floats("DF64ShadowSplits",splits.data(),4);program.floats("DF64ShadowTexelWorld",texel.data(),4);program.floats("DF64ShadowDepthScale",scale.data(),4);
 program.floats("DF64ShadowControl",control,4);program.floats("DF64ShadowBias",bias,4);program.floats("DF64ShadowEye",eye,4);program.floats("DF64ShadowForward",forward,4);program.floats("DF64ShadowLight",dir,4);
 program.texture("DF64ShadowMap",view_.Get());program.sampler("DF64ShadowCompare",compare_.Get());}
}
