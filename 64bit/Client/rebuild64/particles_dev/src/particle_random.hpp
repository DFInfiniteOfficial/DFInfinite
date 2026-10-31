#pragma once
#include <cmath>
#include <cstdint>
#include <stdexcept>
namespace df64::particles {
// 014f497c CRT sequence + 0124b880 range helper. Original shared seed is unrecovered.
class LegacyRandom {
 uint32_t state_;
 uint32_t next(){state_=state_*214013u+2531011u;return (state_>>16u)&32767u;}
public:
 explicit LegacyRandom(uint32_t seed):state_(seed){}
 float range(float lo,float hi){const float width=hi-lo;if(!std::isfinite(width)||width<=0||width>32767)throw std::invalid_argument("particle random range");const float a=static_cast<float>(next());const float b=static_cast<float>(next())*3.0518509447574615e-05f;return std::fmod(a+b,width)+lo;}
};
}
