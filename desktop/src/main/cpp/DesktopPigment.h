// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "PigmentMix.h"

namespace reverie::desktop {
// The coat and the wet copy use different alpha equations but mix the same straight RGB triplets.
inline uint32_t pigmentRgb(uint32_t dst, uint32_t src, float ratio)
{
    const auto unpack = [](uint32_t color) {
        return pigment::RgbVec{float((color >> 16) & 255), float((color >> 8) & 255),
                               float(color & 255)} * (1.f / 255.f);
    };
    const auto x = unpack(dst);
    const auto y = unpack(src);
    const auto rgb = pigment::mix(x, y, ratio, pigment::bend(pigment::encode(x), pigment::encode(y)));
    return (pigment::channel(rgb[0]) << 16) | (pigment::channel(rgb[1]) << 8) | pigment::channel(rgb[2]);
}
} // namespace reverie::desktop
