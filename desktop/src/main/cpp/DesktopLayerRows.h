// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <algorithm>

namespace reverie::desktop {
// One isolated row per nesting level. A group consumes the preceding child row
// once, so its opacity and blend mode apply to the entire child projection.
template<int Capacity, class Draw>
void DesktopRaster::compositeStack(Pixel *dst, int count, Draw draw) const
{
    const auto &layers = m_current.layers;
    if (!m_current.hasGroups) {
        for (int i = 0; i < int(layers.size()); ++i) draw(i, dst);
        return;
    }

    Pixel rows[MaxDepth][Capacity];
    int depth = 0;
    for (int i = 0; i < int(layers.size()); ++i) {
        const auto &layer = layers[i];
        while (depth < layer.depth) std::fill_n(rows[depth++], count, 0u);
        Pixel *target = layer.depth ? rows[layer.depth - 1] : dst;
        if (layer.kind != LayerKind::Group) {
            draw(i, target);
        } else if (depth > layer.depth) {
            const Pixel *source = rows[--depth];
            if (!layer.visible || !layer.opacity) continue;
            for (int x = 0; x < count; ++x) {
                if (source[x] >> 24) target[x] = layerPixel(target[x], source[x], layer);
            }
        }
    }
}
} // namespace reverie::desktop
