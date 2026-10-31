// API-neutral post-process laws (POST_PROCESS_IMPL.md).
#include "post_process_law.hpp"
#include "shader_definitions.hpp"
#include <cmath>
namespace df64::post {
// ---------------------------------------------------------------- laws
Sizes sizesFor(uint32_t w,uint32_t h){
    Sizes s;s.sceneW=w;s.sceneH=h;
    s.cropW=w-(w&7u);s.cropH=h-(h&7u);                        // 013ac447..013ac461
    s.cropX=(w-s.cropW)>>1;s.cropY=(h-s.cropH)>>1;             // 013ab3cc..013ab3de (centred crop for S1)
    s.downW=s.cropW>>2;s.downH=s.cropH>>2;                     // 013ac464/013ac467 -> post+0x214/+0x218
    s.square=s.cropW/4u+2u;                                    // 013aaa71 div [post+0x344]=4; add eax,2; push eax x2
    s.bloomW=s.cropW/4u;s.bloomH=s.cropH/4u;                   // 013aab2a/013aab41
    s.depthW=w>>1;s.depthH=h>>1;                               // 013cad13/013cad16
    return s;
}
int shaderTargetFromPixelShaderVersion(uint32_t ps){
    if(ps<0xffff0101u)return 1;if(ps<0xffff0200u)return 4;return ps<0xffff0300u?5:6;   // 012240b6..012240e1
}
int qualityFromShaderTarget(int t){
    if(t<2)return 0;if(t<5)return 1;if(t<6)return 2;return t>=7?4:3;                   // 0122417d..012241c4
}
std::string qualityShaderName(const ShaderDefinitions& d,const std::string& base,int q){
    for(;;){
        if(q==1)return base;                                                            // 01226e2e/01226ec8
        std::string name=base.substr(0,base.size()-4)+std::to_string(q)+".xml";         // 01226e44..01226ec1 "%d.xml"
        if(d.find(name))return name;
        if(q==0)return base;                                                            // 01226f47..01226f54
        --q;                                                                            // 01226f71 recurse q-1
    }
}
UvRect textureCoords(uint32_t srcW,uint32_t srcH,const Rect* src,uint32_t dstW,uint32_t dstH,const Rect* dst){
    UvRect r;   // 013ab090: (0,0,1,1), then the source crop, then the destination expansion (single precision)
    if(src){const float tu=1.0f/static_cast<float>(srcW),tv=1.0f/static_cast<float>(srcH);
        r.u0+=static_cast<float>(src->left)*tu;r.v0+=static_cast<float>(src->top)*tv;
        r.u1-=static_cast<float>(static_cast<int>(srcW)-src->right)*tu;r.v1-=static_cast<float>(static_cast<int>(srcH)-src->bottom)*tv;}
    if(dst){const float tu=1.0f/static_cast<float>(dstW),tv=1.0f/static_cast<float>(dstH);
        r.u0-=static_cast<float>(dst->left)*tu;r.v0-=static_cast<float>(dst->top)*tv;
        r.u1+=static_cast<float>(static_cast<int>(dstW)-dst->right)*tu;r.v1+=static_cast<float>(static_cast<int>(dstH)-dst->bottom)*tv;}
    return r;
}
std::array<QuadVertex,4> quad(uint32_t w,uint32_t h,const UvRect& uv){
    const float l=-0.5f,t=-0.5f,r=static_cast<float>(w)-0.5f,b=static_cast<float>(h)-0.5f;   // 013ac014..013ac05a
    auto v=[](float x,float y,float u,float vv){QuadVertex q{x,y,0.5f,1.0f,{}};for(int i=0;i<4;++i){q.uv[i*2]=u;q.uv[i*2+1]=vv;}return q;};
    return {v(l,t,uv.u0,uv.v0),v(r,t,uv.u1,uv.v0),v(l,b,uv.u0,uv.v1),v(r,b,uv.u1,uv.v1)};
}
namespace {
struct MsvcRand {uint32_t state;int operator()(){state=state*214013u+2531011u;return static_cast<int>((state>>16)&0x7fffu);}};
}
std::array<uint32_t,16> sphereTexels(uint32_t seed){
    MsvcRand rnd{seed};std::array<uint32_t,16> out{};
    for(auto& texel:out){
        // 013daf50(len 1) -> 013dae90(len 1): z = rand/32767*2-1 (SSE); theta = rand/32767*2pi (x87); r = sqrt(1-z^2)
        float z=static_cast<float>(rnd())*3.0518509e-05f*2.0f-1.0f;
        const float theta=static_cast<float>(static_cast<double>(rnd())*static_cast<double>(3.0518509e-05f)*static_cast<double>(6.2831855f));
        const float r=static_cast<float>(std::sqrt(static_cast<double>(1.0f-z*z)));
        float x=static_cast<float>(std::cos(static_cast<double>(theta))*r);
        float y=static_cast<float>(std::sin(static_cast<double>(theta))*r);
        const float s=static_cast<float>(std::sqrt(static_cast<double>(rnd())*static_cast<double>(3.0518509e-05f)));   // 013daf68..013daf7d
        x*=s;y*=s;z*=s;
        x=(x+1.0f)*0.5f;y=(y+1.0f)*0.5f;z=(z+1.0f)*0.5f;                     // 013cb399..013cb3b8
        const float len=std::sqrt(x*x+y*y+z*z);if(len>0){x/=len;y/=len;z/=len;}   // D3DXVec3Normalize (0143129c)
        const auto q=[](float c){return static_cast<uint32_t>(static_cast<int>(c*255.0f))&0xffu;};   // fistp, RC=truncate
        texel=0xff000000u|(q(x)<<16)|(q(y)<<8)|q(z);                          // 013cb420..013cb489
    }
    return out;
}
}
