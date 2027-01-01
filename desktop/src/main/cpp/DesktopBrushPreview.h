// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace reverie::desktop {

// Only non-default brush input settings append a table to the five preview parameters.
struct BrushPreviewPressure {
    static constexpr int Steps = 256;
    bool enabled = false;
    float levels[Steps + 1];

    float map(float value) const
    {
        if (!enabled) return value;
        const float pos = std::clamp(value, 0.f, 1.f) * Steps;
        const int low = std::min(int(pos), Steps - 1);
        return levels[low] + (levels[low + 1] - levels[low]) * (pos - low);
    }
};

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

    BrushPreview(float diameter, float opacity, const BrushPreviewPressure &pressure,
                 bool eraser = false, bool myPaint = false)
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
            const float raw = t < .16f ? .15f + (peak - .15f) * t / .16f :
                                t <= .76f ? peak - (peak - end) * (t - .16f) / .60f :
                                end * (1.f - (t - .76f) / .24f) + .06f;
            points[i * 3 + 2] = pressure.map(raw);
        }
    }
};

} // namespace reverie::desktop
