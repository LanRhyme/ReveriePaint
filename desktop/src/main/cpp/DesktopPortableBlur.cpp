// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopAdjustment.h"

namespace reverie::desktop {
namespace {
// Match the RGB8 box passes in ReverieCoreFilterKernels.cpp, including truncation after
// every axis. Only these two spatial effects are accepted without the Qt kernels.
struct Blur {
    int passes, radius;
};

constexpr Blur blur(int type, int radius)
{
    if (type == 2) return {3, std::max(1, int(std::clamp(radius, 1, 100) * .577))};
    if (type == 26) return {2, std::max(1, int(std::clamp(radius, 1, 30) * .7))};
    return {0, 0};
}

struct Sum {
    int a = 0, r = 0, g = 0, b = 0;

    void add(Pixel pixel, int sign)
    {
        const int weight = int(pixel >> 24) * sign;
        a += weight;
        r += int((pixel >> 16) & 255) * weight;
        g += int((pixel >> 8) & 255) * weight;
        b += int(pixel & 255) * weight;
    }

    Pixel color(float inverse) const
    {
        if (!a) return 0;
        return (Pixel(a * inverse) << 24) | (Pixel(r / a) << 16) | (Pixel(g / a) << 8) | Pixel(b / a);
    }
};

// The ring keeps the original samples as we overwrite the area in place. Process adjacent
// columns together on the vertical pass to avoid walking the entire image once per column.
template<bool Vertical>
void boxPass(Pixel *pixels, int width, int height, int radius)
{
    constexpr int lanes = Vertical ? 16 : 1;
    constexpr int maxRadius = std::max(blur(2, 100).radius, blur(26, 30).radius);
    Pixel ring[2 * maxRadius + 1][lanes];
    const int count = 2 * radius + 1;
    const float inverse = 1.f / float(count);
    const int length = Vertical ? height : width;
    const int lines = Vertical ? width : height;
    const int stride = Vertical ? width : 1;
    for (int start = 0; start < lines; start += lanes) {
        Sum sums[lanes];
        const int n = std::min(lanes, lines - start);
        auto *line = pixels + (Vertical ? start : start * width);
        const auto read = [&](int slot, int pos) {
            const auto *source = line + std::clamp(pos, 0, length - 1) * stride;
            for (int i = 0; i < n; ++i) {
                ring[slot][i] = source[i];
                sums[i].add(source[i], 1);
            }
        };
        for (int slot = 0; slot < count; ++slot) read(slot, slot - radius);
        int first = 0;
        for (int pos = 0; pos < length; ++pos) {
            auto *out = line + pos * stride;
            for (int i = 0; i < n; ++i) {
                out[i] = sums[i].color(inverse);
                sums[i].add(ring[first][i], -1);
            }
            if (pos + 1 < length) read(first, pos + radius + 1);
            if (++first == count) first = 0;
        }
    }
}
} // namespace

int Adjustment::margin() const
{
    const auto plan = blur(type, a);
    return plan.passes * plan.radius;
}

void Adjustment::applyArea(Pixel *pixels, int width, int height, double scale) const
{
    if (!pixels || width < 1 || height < 1) return;
    const auto plan = blur(type, int(std::lround(a * scale)));
    for (int pass = 0; pass < plan.passes; ++pass) {
        boxPass<false>(pixels, width, height, plan.radius);
        boxPass<true>(pixels, width, height, plan.radius);
    }
}
} // namespace reverie::desktop
