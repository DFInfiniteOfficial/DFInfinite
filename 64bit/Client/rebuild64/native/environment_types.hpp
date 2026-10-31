#pragma once
#include <array>
#include <cstdint>
#include <cmath>
#include <cstring>
#include <stdexcept>
#include <string>
namespace df64::render {
using EnvVec3=std::array<float,3>;
using EnvVec4=std::array<float,4>;
using EnvQuat=std::array<float,4>;   // D3DXQUATERNION / Java jei order: x,y,z,w
inline float envFloatBits(uint32_t bits){float value;std::memcpy(&value,&bits,sizeof(value));return value;}

// SF middleware 01318690: optional camera-relative fog distances, followed by
// the shader vector {start,end,density,end-start}. No clamping is performed.
inline std::array<float,4> resolveLinearFog(float start,float end,float density,bool useCamera,float cameraNear=0,float cameraFar=1){
    for(auto value:{start,end,density,cameraNear,cameraFar})if(!std::isfinite(value))throw std::runtime_error("non-finite environment fog request");
    if(useCamera){if(cameraFar<=cameraNear)throw std::runtime_error("invalid fog camera range");const float span=cameraFar-cameraNear;start=start*span+cameraNear;end=end*span+cameraNear;}
    const float difference=end-start;
    if(!std::isfinite(start)||!std::isfinite(end)||!std::isfinite(difference)||difference==0)throw std::runtime_error("degenerate fog interval");
    return {start,end,density,difference};
}
// Numeric subset of middleware 01318690's update request mask, kept as the validated
// diagnostic entry point (EnvironmentState::fog). The registry fog object handles every mask.
struct LinearFogUpdate {
    unsigned fields=0;
    float start=0,end=1,density=0;
    bool useCamera=false;
    float cameraNear=0,cameraFar=1;
};
inline std::array<float,4> updateLinearFog(const std::array<float,4>& current,const LinearFogUpdate& request){
    constexpr unsigned supported=0x08|0x10|0x40;
    if(request.fields & ~supported)throw std::runtime_error("unsupported fog update fields");
    auto next=current;
    // Unselected request values are deliberately ignored, as in the original.
    if(request.fields & (0x08|0x10)){
        float span=1,offset=0;
        if(request.useCamera){
            if(!std::isfinite(request.cameraNear)||!std::isfinite(request.cameraFar)||request.cameraFar<=request.cameraNear)throw std::runtime_error("invalid fog update camera");
            span=request.cameraFar-request.cameraNear;offset=request.cameraNear;
        }
        if(request.fields & 0x08)next[0]=request.useCamera?request.start*span+offset:request.start;
        if(request.fields & 0x10)next[1]=request.useCamera?request.end*span+offset:request.end;
    }
    if(request.fields & 0x40)next[2]=request.density;
    return resolveLinearFog(next[0],next[1],next[2],false);
}
// Middleware 013cc030: the fixed-function colour clamps and rounds each RGB channel by
// truncation after double(value)*255+.5; the shader copy keeps the raw RGB with alpha zero.
inline uint32_t packFogColorRgb(const EnvVec3& rgb){
    uint32_t packed=0;
    for(auto value:rgb){if(!std::isfinite(value))throw std::runtime_error("non-finite fog color");
        const uint32_t component=value<=0?0:value>=1?255:static_cast<uint32_t>(double(value)*255.0+.5);
        packed=(packed<<8)|component;
    }
    return packed;
}

// Which registry objects fed this frame (013c5550 collection). Absent object => no upload.
namespace env_present {
constexpr uint32_t fog=1,atmosphere=2,hemisphere=4,wind=8,planets=0x10,environmentMap=0x20,sky=0x40,haze=0x80,physics=0x100,renderObject=0x200;
}
// 013cc190 fixed-function fog state of the last collected fog object. D3DRS ids:
// FOGENABLE 0x1c, FOGCOLOR 0x22, FOGTABLEMODE 0x23 / FOGVERTEXMODE 0x8c, FOGSTART 0x24,
// FOGEND 0x25, FOGDENSITY 0x26 (only when method != 1), RANGEFOGENABLE 0x30.
struct FogRenderState {
    bool enable=false,vertexFog=false,rangeBased=false;
    uint32_t mode=0;              // D3DFOG_*: method 1 -> LINEAR 3, 2 -> EXP 1, 3 -> EXP2 2, else NONE 0
    int32_t method=0;
    float start=0,end=0,density=0;
    uint32_t packedColor=0;
    uint32_t dirty=0;             // render-dirty bits consumed this frame: 1 start,2 end,4 color,8 density,0x10 method,0x20 range,0x40 vertex
    bool rangeEnable(bool deviceSupportsRangeFog)const{return vertexFog && rangeBased && deviceSupportsRangeFog;}
};
// API-independent frame lighting, shared by terrain, props and actors.
// The first five fields keep their diagnostic defaults when no environment object exists;
// they are test defaults, not an original day-cycle model.
struct EnvironmentLighting {
    std::array<float,4> ambient{1,1,1,1};            // REEnvAtmosphereAmbient (atmosphere AtmosphericLight)
    std::array<float,4> planetaryColor{0,0,0,0};     // REEnvPlanetaryLightColor1
    std::array<float,4> fogColor{0,0,0,0};           // REEnvStandardFogColor (raw RGB, A=0)
    uint32_t packedFogColor=0;
    std::array<float,4> fogParams=resolveLinearFog(0,1,0,false);   // REEnvStandardFogParams
    // Registry feed (013c5550/013e5120/013a54f0/0136d1d0). Valid only for the present bits.
    uint32_t present=0;
    FogRenderState fogRender;
    EnvVec4 skyColor{0,0,0,0};                       // REEnvSkyColor = atmosphere CloudColor
    float cloudCover=0,cloudThickness=0;             // REEnvCloudCover / REEnvCloudThickness
    float relativeCloudCover=0;                      // REEnvRelativeCloudCover = hemisphere +0x88
    int32_t hemisphereLayer0=-1,hemisphereLayer1=-1; // hemisphere texture stages 0/1 selected by 0136d1d0
    EnvVec4 windParams{0,0,0,0};                     // REEnvWindParams {Strength,Turbidity,GustSpeed,Speed}
    EnvVec3 windDirection{0,0,0},windRotation{0,0,0};// REEnvWindDirection / REEnvWindRotation
    std::array<float,16> windMatrix{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};   // REEnvWindMatrix
    float windSway=0;
    uint32_t planetCount=0;                          // planets in the collected map (active or not)
    std::array<EnvVec3,8> planetaryLightDir{};       // REEnvPlanetaryLightDir1..4 (ctx+0x4a8)
    std::array<EnvVec4,4> planetaryLightColor{};     // REEnvPlanetaryLightColor1..4 (ctx+0x508)
    EnvVec4 planetaryLightColorAveraged{0,0,0,0};    // REEnvPlanetaryLightColorAveraged (ctx+0x548)
    std::string environmentMap;                      // REEnvGlobalEnvironmentMap texture name
    uint32_t skyBeforePlanets=0,skyAfterPlanets=0;
};
// Values the callers bind explicitly. Without the matching object they return today's
// diagnostic constants, which keeps the no-request render paths unchanged.
inline EnvVec3 planetaryLightDir1(const EnvironmentLighting& l){return (l.present&env_present::planets)&&l.planetCount?l.planetaryLightDir[0]:EnvVec3{0,-1,0};}
inline EnvVec4 windParams(const EnvironmentLighting& l){return (l.present&env_present::wind)?l.windParams:EnvVec4{0,0,0,0};}
inline EnvVec3 windDirection(const EnvironmentLighting& l){return (l.present&env_present::wind)?l.windDirection:EnvVec3{0,0,0};}
// 013a6b70 bit 24: normalize(rotate(windDirection, inverse(objectRotation))). The object
// rotation is taken from the row-vector world matrix: local[i] = sum_j R[i][j]*world[j]. [I]
inline EnvVec3 windDirectionObjectSpace(const EnvironmentLighting& l,const std::array<float,16>& world){
    if(!(l.present&env_present::wind))return {0,0,0};
    EnvVec3 local{};
    for(size_t i=0;i<3;++i)local[i]=world[i*4]*l.windDirection[0]+world[i*4+1]*l.windDirection[1]+world[i*4+2]*l.windDirection[2];
    const float length=std::sqrt(local[0]*local[0]+local[1]*local[1]+local[2]*local[2]);
    if(!(length>0) || !std::isfinite(length))return {0,0,0};
    return {local[0]/length,local[1]/length,local[2]/length};
}
}
