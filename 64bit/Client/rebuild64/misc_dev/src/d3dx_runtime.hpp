#pragma once
// The original D3DX entry points the recovered handlers call, taken from the same x64 system d3dx9_32.dll that
// LegacyEffect loads (no import library, no different math): D3DXLoadMeshFromXInMemory (0127fd40),
// D3DXQuaternionRotationYawPitchRoll / D3DXQuaternionSlerp (0131ef30 / 012ef680), D3DXMatrixInverse (01312350).
#include <windows.h>
#include <d3dx9.h>
#include <cstring>
#include <stdexcept>
#include <string>
namespace df64::misc {
class D3DXRuntime {
    HMODULE module_=nullptr;
    template<class F> F load(const char* name){
        auto address=GetProcAddress(module_,name);if(!address)throw std::runtime_error(std::string("d3dx9_32 export missing: ")+name);
        F f=nullptr;static_assert(sizeof f==sizeof address);std::memcpy(&f,&address,sizeof f);return f;
    }
public:
    decltype(&D3DXLoadMeshFromXInMemory) loadMeshFromXInMemory=nullptr;
    decltype(&D3DXQuaternionRotationYawPitchRoll) quaternionYawPitchRoll=nullptr;
    decltype(&D3DXQuaternionSlerp) quaternionSlerp=nullptr;
    decltype(&D3DXMatrixInverse) matrixInverse=nullptr;
    D3DXRuntime(){
        module_=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
        if(!module_)throw std::runtime_error("original D3DX9_32 runtime missing");
        try{
            loadMeshFromXInMemory=load<decltype(loadMeshFromXInMemory)>("D3DXLoadMeshFromXInMemory");
            quaternionYawPitchRoll=load<decltype(quaternionYawPitchRoll)>("D3DXQuaternionRotationYawPitchRoll");
            quaternionSlerp=load<decltype(quaternionSlerp)>("D3DXQuaternionSlerp");
            matrixInverse=load<decltype(matrixInverse)>("D3DXMatrixInverse");
        }catch(...){FreeLibrary(module_);throw;}
    }
    ~D3DXRuntime(){if(module_)FreeLibrary(module_);}
    D3DXRuntime(const D3DXRuntime&)=delete;D3DXRuntime& operator=(const D3DXRuntime&)=delete;
    static D3DXRuntime& get(){static D3DXRuntime runtime;return runtime;}
};
}
