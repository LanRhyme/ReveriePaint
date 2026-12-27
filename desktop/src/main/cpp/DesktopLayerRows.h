// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopAdjustment.h"
#include <algorithm>

namespace reverie::desktop {
// Children are emitted before their group in bottom-first order. Isolate each group's
// projection and each clipping chain so a hidden base cannot leak the layers above it.
template<int Capacity, class Draw>
void DesktopRaster::compositeStack(const Document &doc, Pixel *dst, int count, int y, Draw draw) const
{
    const auto &layers = doc.layers;
    if (!doc.hasGroups && !doc.hasClips && !doc.hasAdjustments) {
        for (int i = 0; i < int(layers.size()); ++i) draw(i, dst);
        return;
    }

    Pixel rows[MaxDepth][Capacity];
    Pixel clips[MaxDepth + 1][Capacity];
    const auto apply = [&](const Layer &layer, Pixel *target, const Pixel *source) {
        if (!layer.visible || !layer.opacity) return;
        for (int x = 0; x < count; ++x) {
            if (!(source[x] >> 24)) continue;
            const Pixel color = layer.kind == LayerKind::Adjustment ? source[x] | 0xff000000u : source[x];
            target[x] = layerPixel(target[x], color, layer);
        }
    };
    int depth = 0;
    for (int i = 0; i < int(layers.size()); ++i) {
        const auto &layer = layers[i];
        while (depth < layer.depth) std::fill_n(rows[depth++], count, 0u);
        Pixel *stack = layer.depth ? rows[layer.depth - 1] : dst;
        // Paint a clipping base at full strength, then preserve its alpha while drawing
        // the clipped siblings. Apply base opacity and blend to the combined row only once.
        const bool base = layer.clipEnd >= 0;
        Pixel *target = base || layer.clipBase >= 0 ? clips[layer.depth] : stack;
        if (base) std::fill_n(target, count, 0u);
        if (layer.kind == LayerKind::Adjustment) {
            // Sample only this group's already-composited siblings. A clipped adjustment
            // operates on the isolated chain. A base defers its opacity until the chain closes.
            if (layer.visible && layer.opacity) {
                const Adjustment filter(layer.argument);
                const bool replace = base || (layer.opacity == 255 && layer.blendMode == BlendMode::Normal);
                for (int x = 0; x < count; ++x) {
                    const Pixel input = base ? stack[x] : target[x];
                    if (!(input >> 24)) continue;
                    const Pixel output = filter.apply(input, layer, y);
                    target[x] = replace ? output : layerPixel(input, output | 0xff000000u, layer);
                }
            }
        } else if (layer.kind != LayerKind::Group) {
            draw(i, target);
        } else if (depth > layer.depth) {
            const Pixel *source = rows[--depth];
            if (base) std::copy_n(source, count, target);
            else apply(layer, target, source);
        }
        if (layer.clipBase >= 0 && layers[layer.clipBase].clipEnd == i) {
            apply(layers[layer.clipBase], stack, target);
        }
    }
}
} // namespace reverie::desktop
