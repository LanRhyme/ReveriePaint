// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace reverie::desktop {

// Use Android's renderBrushStrokePreview trajectory for both desktop samplers.
struct BrushPreview {
    static constexpr int Width = 360;
    static constexpr int Height = 56;
    static constexpr int MaxSamples = 180;
    float size;
    uint32_t ink;
    int count;
    float points[MaxSamples * 3];
    int times[MaxSamples];

    BrushPreview(float diameter, float opacity, bool eraser = false, bool myPaint = false)
    {
        size = std::clamp(1.f + 2.7f * std::log2(1.f + (diameter > 0 ? diameter : 20.f)), 2.8f, 15.f);
        const float alpha = std::clamp(opacity, eraser ? .55f : .25f, 1.f);
        ink = (uint32_t(std::lround(alpha * 255.f)) << 24) | 0xffffff;
        count = myPaint ? MaxSamples : 48;
        for (int i = 0; i < count; ++i) {
            times[i] = i * 8;
            const float t = float(i) / (count - 1);
            const float peak = myPaint ? .98f : .95f, end = myPaint ? .90f : .85f;
            points[i * 3] = Width * (.08f + .84f * t);
            points[i * 3 + 1] = Height * (.5f - .20f * std::sin(t * 6.28318530718f));
            points[i * 3 + 2] = t < .16f ? .15f + (peak - .15f) * t / .16f :
                                t <= .76f ? peak - (peak - end) * (t - .16f) / .60f :
                                end * (1.f - (t - .76f) / .24f) + .06f;
        }
    }
};

} // namespace reverie::desktop
