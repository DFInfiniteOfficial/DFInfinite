#pragma once
#include "proxy_runtime.hpp"
#include <array>
#include <cmath>
#include <stdexcept>
namespace df64::visual {
// li.rQ/rR are lkp (proxy 279), not SFColorRGBA (239).
// Java lkp stores alpha as jxk; izh.a sends pain in x after 1 - HP/maxHP.
inline std::array<float,4> materialColour(const mw::RecordPtr& r){
    if(!r || r->id!=279)throw std::runtime_error("material colour is not lkp");
    const auto f=[&](const char* name){const auto i=r->fieldIndex(name);if(i<0)throw std::runtime_error("material vector field absent");const float v=static_cast<float>(mw::getReal(*r,static_cast<size_t>(i)));if(!std::isfinite(v))throw std::runtime_error("nonfinite material colour");return v;};
    return {f("x"),f("y"),f("z"),f("jxk")};
}
}
