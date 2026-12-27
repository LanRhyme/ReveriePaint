// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopAdjustment.h"
#include <algorithm>

namespace reverie::desktop {
// Children are emitted before their group in bottom-first order. Isolate each group's
// projection and each clipping chain so a hidden base cannot leak the layers above it.
template<int Capacity, class Draw>
void DesktopRaster::compositeStack(const Document &doc, Pixel *dst, int count, int y, int left, const int *cols, Draw draw) const
{
    const auto &layers = doc.layers;
    if (!doc.hasGroups && !doc.hasClips && !doc.hasAdjustments) {
        for (int i = 0; i < int(layers.size()); ++i) draw(i, dst);
        return;
    }

    Pixel rows[MaxDepth][Capacity];
    Pixel clips[MaxDepth + 1][Capacity];
    // Adjustments replace the projection instead of painting another source over it.
    // Mix the premultiplied contributions if a channel mapping also changes opacity.
    const auto mix = [&](Pixel input, Pixel output, const Layer &layer) {
        if (layer.opacity == 255 && layer.blendMode == BlendMode::Normal) return output;
        const Pixel before = input >> 24, after = output >> 24;
        if (before == after) return layerPixel(input, output | 0xff000000u, layer);
        const Pixel alpha = (before * (255 - layer.opacity) + after * layer.opacity + 127) / 255;
        if (!alpha) return 0u;
        const Pixel coverage = std::min(255u, (after * 255 + alpha / 2) / alpha);
        const Pixel source = (output & 0xffffffu) | (coverage << 24);
        return (alpha << 24) | (layerPixel(input, source, layer) & 0xffffffu);
    };
    const auto apply = [&](const Layer &layer, Pixel *target, const Pixel *source) {
        if (!layer.visible || !layer.opacity) return;
        for (int x = 0; x < count; ++x) {
            if (layer.kind == LayerKind::Adjustment) target[x] = mix(target[x], source[x], layer);
            else if (source[x] >> 24) target[x] = layerPixel(target[x], source[x], layer);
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
                for (int x = 0; x < count; ++x) {
                    const Pixel input = base ? stack[x] : target[x];
                    if (!(input >> 24)) continue;
                    const Pixel output = filter.apply(input, layer, cols ? cols[x] : left + x, y);
                    target[x] = base ? output : mix(input, output, layer);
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
