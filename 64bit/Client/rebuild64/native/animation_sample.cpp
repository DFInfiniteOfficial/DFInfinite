#include "animation.hpp"
#include <cmath>
namespace df64 {
float sampleAnimationChannel(const AnimationChannel& channel, uint32_t keyCount,
                             uint32_t interval, float time, float fraction) {
    if (!keyCount || interval >= keyCount || !std::isfinite(time) ||
        !std::isfinite(fraction) || fraction < 0 || fraction > 1)
        throw std::runtime_error("invalid animation sample coordinates");
    // SF3DEngine 10313da0: constants, wrapping linear keys, or polynomial.
    if (channel.mode == 0) {
        if (channel.values.size() != 1) throw std::runtime_error("invalid constant channel");
        return channel.values[0];
    }
    if (channel.mode == 1) {
        if (channel.values.size() != keyCount) throw std::runtime_error("invalid key channel");
        const double a = channel.values[interval];
        const double b = channel.values[(uint64_t(interval) + 1) % keyCount];
        // 10026ec0 uses x87 extended temporaries. Double avoids premature float
        // subtraction but is not claimed bit-identical to every x87 edge case.
        return static_cast<float>((b - a) * fraction + a);
    }
    if (channel.mode != 2 || channel.order > 3 || channel.segments.empty())
        throw std::runtime_error("invalid spline channel");
    // 10315c30/10315cb0/10315d30/10315db0 select by cumulative spans;
    // the final segment also handles intervals beyond the summed spans.
    uint64_t end = 0;
    const AnimationSegment* selected = &channel.segments.back();
    for (const auto& segment : channel.segments) {
        end += segment.span;
        if (interval < end) { selected = &segment; break; }
    }
    if (selected->coefficients.size() != size_t(channel.order) + 1)
        throw std::runtime_error("invalid spline coefficients");
    // 10315e30/10315f10/10315f80/10315ff0 evaluate increasing powers of
    // absolute clip time, rounding accumulator and power to float each step.
    float result = selected->coefficients[0];
    float power = time;
    for (size_t i = 1; i < selected->coefficients.size(); ++i) {
        result = static_cast<float>(double(power) * selected->coefficients[i] + result);
        power = static_cast<float>(double(power) * time);
    }
    if (!std::isfinite(result)) throw std::runtime_error("animation polynomial overflow");
    return result;
}
}
