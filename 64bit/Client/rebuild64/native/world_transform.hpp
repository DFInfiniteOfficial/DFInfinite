#pragma once
#include "level.hpp"
namespace df64 {
// Row-vector matrix: yaw(Y), pitch(X), roll(Z), followed by world translation.
// Original middleware 0125cb80 passes rotation[1], rotation[0], rotation[2] to D3DX.
inline std::array<float,16> placementMatrix(const LevelObject& object){
    for(auto f:object.rotation)if(!std::isfinite(f))throw std::runtime_error("non-finite placement rotation");
    for(auto f:object.position)if(!std::isfinite(f))throw std::runtime_error("non-finite placement position");
    const double x=object.rotation[0],y=object.rotation[1],z=object.rotation[2];
    const double cx=std::cos(x),sx=std::sin(x),cy=std::cos(y),sy=std::sin(y),cz=std::cos(z),sz=std::sin(z);
    return {static_cast<float>(cy*cz+sy*sx*sz),static_cast<float>(cx*sz),static_cast<float>(-sy*cz+cy*sx*sz),0,
        static_cast<float>(-cy*sz+sy*sx*cz),static_cast<float>(cx*cz),static_cast<float>(sy*sz+cy*sx*cz),0,
        static_cast<float>(sy*cx),static_cast<float>(-sx),static_cast<float>(cy*cx),0,
        object.position[0],object.position[1],object.position[2],1};
}
inline std::array<float,3> transformPosition(const std::array<float,16>& m,const std::array<float,3>& p){
    std::array<float,3> result{};
    for(size_t a=0;a<3;++a)result[a]=p[0]*m[a]+p[1]*m[4+a]+p[2]*m[8+a]+m[12+a];
    return result;
}
}
