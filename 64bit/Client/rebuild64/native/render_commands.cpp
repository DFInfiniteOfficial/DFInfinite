#include "render_commands.hpp"
#include <cmath>
#include <stdexcept>
namespace df64::render {
void validate(const MaterialDesc& m) {
    if(!m.shader || !m.texture || static_cast<unsigned>(m.filter)>1 ||
       static_cast<unsigned>(m.address)>1 || static_cast<unsigned>(m.blend)>3)
        throw std::runtime_error("invalid material binding or state");
    for(auto value:m.tint) if(!std::isfinite(value)) throw std::runtime_error("non-finite material tint");
}
void validate(const RenderPass& p) {
    if(!p.width || !p.height) throw std::runtime_error("empty render viewport");
    for(auto value:p.clearColor) if(!std::isfinite(value) || value<0 || value>1)
        throw std::runtime_error("invalid clear color");
    for(const auto& draw:p.draws) {
        if(!draw.mesh || !draw.material || !draw.indexCount || draw.indexCount%3)
            throw std::runtime_error("invalid triangle draw command");
        for(auto value:draw.worldViewProjection) if(!std::isfinite(value)) throw std::runtime_error("non-finite draw transform");
    }
}
}
