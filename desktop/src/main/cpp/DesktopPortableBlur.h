// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <algorithm>

namespace reverie::desktop {
struct FilterRegion;

// Match the RGB8 box passes in ReverieCoreFilterKernels.cpp, including truncation after every axis.
struct PortableBlur {
    const int passes, radius;

    static constexpr PortableBlur plan(int type, int radius)
    {
        const int box = std::max(1, int(std::clamp(radius, 1, 100) * .577));
        if (type == 2 || type == 18) return {3, box};
        if (type == 19 || type == 25) return {2, box};
        if (type == 26) return {2, std::max(1, int(std::clamp(radius, 1, 30) * .7))};
        return {0, 0};
    }

    void apply(Pixel *pixels, int width, int height) const;
    static void motion(Pixel *pixels, const Pixel *source, FilterRegion region, int angle, int distance);
    static void radial(Pixel *pixels, const Pixel *source, FilterRegion region, int amount);

private:
    constexpr PortableBlur(int count, int size) : passes(count), radius(size) {}
};
} // namespace reverie::desktop
