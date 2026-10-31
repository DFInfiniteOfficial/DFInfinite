#pragma once
#include <array>
#include <cmath>
#include <cstdint>
#include <optional>
#include <set>
#include <stdexcept>
#include <vector>
namespace df64 {
// Original 012c8620 -> 013b7380: a camera's active first-person roots and
// their attached objects form a separate render list. No filename heuristics.
template<class Parent>
bool cameraLayerContains(uint64_t object,const std::vector<uint64_t>& roots,const Parent& parent){
    if(roots.empty())return false;
    const std::set<uint64_t> selected(roots.begin(),roots.end());std::set<uint64_t> seen;
    for(;;){
        if(selected.count(object))return true;
        if(!seen.insert(object).second)return false;
        const std::optional<uint64_t> next=parent(object);if(!next)return false;object=*next;
    }
}
// Original 0122c430: same perspective FOV/aspect/far distance, near=0.01.
// Matrix data is backend-independent and follows the existing row-vector layout.
inline std::array<float,16> cameraLayerProjection(const std::array<float,16>& world,float farPlane){
    if(!std::isfinite(farPlane)||farPlane<=.01f)throw std::runtime_error("invalid first-person far plane");
    auto result=world;result[10]=farPlane/(farPlane-.01f);result[14]=-.01f*farPlane/(farPlane-.01f);return result;
}
}
