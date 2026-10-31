#pragma once
// audit3 L3-03: a DX11 start failure (no FL 11_0 GPU, RDP, driver fault, ...) must not leave the client without a world,
// physics and combat. make(kind) builds the object (GameWorld in mw_engine.cpp, a bare backend in the fallback test);
// when it throws for dx11, log() is told why and make() runs once more with d3d9. kind reports what was built.
// Any other failure (or a d3d9 failure) propagates unchanged. Header-only for render_fallback_tests.cpp.
#include <exception>
#include <memory>
#include <string>
namespace df64::mw {
template<class Kind,class Make,class Log>
auto createWithD3D9Fallback(Kind& kind,Kind dx11,Kind d3d9,Make make,Log log)->decltype(make(kind)){
    if(kind!=dx11)return make(kind);
    try{return make(kind);}
    catch(const std::exception& e){
        log(std::string("dx11 start failed: ")+e.what()+"; retrying with the d3d9 backend");
        kind=d3d9;
        return make(kind);
    }
}
}
