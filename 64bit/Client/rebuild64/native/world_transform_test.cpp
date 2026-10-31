#include "graphics.hpp"
#include "world_transform.hpp"
#include <d3dx9.h>
#include <iostream>
namespace df64 {
void testWorldTransforms(){
    struct Runtime {HMODULE module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);~Runtime(){if(module)FreeLibrary(module);}} runtime;
    if(!runtime.module)throw std::runtime_error("D3DX transform oracle unavailable");
    decltype(&D3DXQuaternionRotationYawPitchRoll) rotation=nullptr;
    decltype(&D3DXQuaternionNormalize) normalize=nullptr;
    decltype(&D3DXMatrixRotationQuaternion) matrix=nullptr;
    auto address=GetProcAddress(runtime.module,"D3DXQuaternionRotationYawPitchRoll");if(!address)throw std::runtime_error("D3DX rotation missing");std::memcpy(&rotation,&address,sizeof(rotation));
    address=GetProcAddress(runtime.module,"D3DXQuaternionNormalize");if(!address)throw std::runtime_error("D3DX normalize missing");std::memcpy(&normalize,&address,sizeof(normalize));
    address=GetProcAddress(runtime.module,"D3DXMatrixRotationQuaternion");if(!address)throw std::runtime_error("D3DX matrix missing");std::memcpy(&matrix,&address,sizeof(matrix));
    size_t checks=0;
    for(int x=-4;x<=4;++x)for(int y=-4;y<=4;++y)for(int z=-4;z<=4;++z){
        LevelObject o;o.rotation={x*0.37f,y*0.79f,z*0.51f};o.position={123.25f,-51,1024};
        D3DXQUATERNION q;rotation(&q,o.rotation[1],o.rotation[0],o.rotation[2]);normalize(&q,&q);D3DXMATRIX expected;matrix(&expected,&q);
        expected._41=o.position[0];expected._42=o.position[1];expected._43=o.position[2];
        const auto actual=placementMatrix(o);for(size_t i=0;i<16;++i)if(std::abs(actual[i]-reinterpret_cast<const float*>(&expected)[i])>0.000002f)throw std::runtime_error("placement matrix disagrees with original D3DX convention");++checks;
    }
    std::cout<<"PASS "<<checks<<" placement matrices against original D3DX yaw/pitch/roll and normalized quaternion\n";
}
}
