#pragma once
#include <array>
#include <cmath>
#include <cstdint>
#include <stdexcept>
namespace df64::render {
// D3D9 integer-centered pixel sampling -> modern half-integer pixel centers.
// Row vectors: clip.x += clip.w / width, clip.y -= clip.w / height.
// Apply once at the original-shader render boundary, not to gameplay/camera state.
inline std::array<float,16> legacySampleGrid(std::array<float,16> matrix,uint32_t width,uint32_t height){
 if(!width||!height)throw std::runtime_error("invalid legacy sampling viewport");
 for(float value:matrix)if(!std::isfinite(value))throw std::runtime_error("invalid legacy clip matrix");
 for(size_t r=0;r<4;++r){matrix[r*4]+=matrix[r*4+3]/width;matrix[r*4+1]-=matrix[r*4+3]/height;}
 return matrix;
}
}
