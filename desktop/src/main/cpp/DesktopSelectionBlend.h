// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopRaster.h"

namespace reverie::desktop {

// ReverieCore::applyFilterPreviewMulti and the LUT previews call blendWithSelectionMask
// on straight device bytes. Coverage is independent of ink alpha, unlike layer opacity.
inline Pixel filterSelectionBlend(Pixel before, Pixel after, unsigned coverage)
{
    if (!coverage || before == after) return before;
    if (coverage == 255) return after;
    const auto mix = [=](int shift) {
        const unsigned src = (before >> shift) & 255;
        const unsigned dst = (after >> shift) & 255;
        return ((src * (255 - coverage) + dst * coverage + 127) / 255) << shift;
    };
    return mix(24) | mix(16) | mix(8) | mix(0);
}

// Interpolate the effect in associated color space, including erasure and changes in opacity.
// A zero weight must also preserve the original hidden RGB on transparent pixels.
inline Pixel selectionBlend(Pixel before, Pixel after, unsigned amount)
{
    if (!amount || before == after) return before;
    if (amount == 255) return after;
    const unsigned a = (before >> 24) * (255 - amount);
    const unsigned b = (after >> 24) * amount;
    const unsigned sum = a + b;
    const unsigned opacity = (sum + 127) / 255;
    if (!opacity) return 0;
    const auto component = [=](int shift) {
        const auto input = (before >> shift) & 255;
        const auto output = (after >> shift) & 255;
        return ((input * a + output * b + sum / 2) / sum) << shift;
    };
    return (opacity << 24) | component(16) | component(8) | component(0);
}

} // namespace reverie::desktop
