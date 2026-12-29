// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"

namespace reverie::desktop {
// Transform one full period, including off-canvas pixels. Mapping uses canvas coordinates so a
// partially visible repeat at the far edge becomes the first repeat after a flip or rotation.
template<class Source>
void transformPattern(Layer &layer, bool transpose, Source source)
{
    const int w = layer.patternWidth(), h = layer.patternHeight();
    const int width = transpose ? h : w, height = transpose ? w : h;
    auto tile = std::make_shared<std::vector<Pixel>>(width * height);
    const auto wrap = [](int v, int period) {
        const int remainder = v % period;
        return remainder < 0 ? remainder + period : remainder;
    };
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const auto [col, row] = source(x, y);
            (*tile)[y * width + x] = (*layer.pattern)[wrap(row, h) * w + wrap(col, w)];
        }
    }
    layer.pattern = std::move(tile);
    layer.argument = Pixel(width << 16 | height);
    layer.image.reset();
}

inline void translatePattern(Layer &layer, int dx, int dy)
{
    if (dx % layer.patternWidth() == 0 && dy % layer.patternHeight() == 0) return;
    transformPattern(layer, false, [&](int x, int y) { return std::pair{x - dx, y - dy}; });
}
} // namespace reverie::desktop
