// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopAdjustment.h"
#include <algorithm>

namespace reverie::desktop {
// Children are emitted before their group in bottom-first order. Isolate each group's
// projection and each clipping chain so a hidden base cannot leak the layers above it.
template<int Capacity, class Draw>
void DesktopRaster::compositeStack(const Document &doc, Pixel *dst, int count, int y, int left,
                                   const int *cols, Draw draw, LayerArea *area) const
{
    const auto &layers = doc.layers;
    if (!doc.hasGroups && !doc.hasClips && !doc.hasAdjustments) {
        for (int i = 0; i < int(layers.size()); ++i) draw(i, dst);
        return;
    }

    // Ordinary layers keep the allocation-free span path. A spatial kernel needs an entire
    // rectangle of underlying siblings, with exactly the same group and clipping semantics.
    Pixel rows[MaxDepth][Capacity ? Capacity : 1];
    Pixel clips[MaxDepth + 1][Capacity ? Capacity : 1];
    auto groupRow = [&](int level) -> Pixel * {
        if constexpr (Capacity) return rows[level];
        auto &v = area->groups[level];
        v.resize(count);
        return v.data();
    };
    auto clipRow = [&](int level) -> Pixel * {
        if constexpr (Capacity) return clips[level];
        auto &v = area->clips[level];
        v.resize(count);
        return v.data();
    };
    // A clipping chain is merged using its base's blend mode, even for an adjustment base.
    const auto mixAdjustmentBase = [&](Pixel input, Pixel output, const Layer &layer) {
        // Match Android's associated-channel rounding even when alpha is unchanged. A blur
        // can also add color over transparent pixels that layerPixel would discard.
        if (layer.blendMode == BlendMode::Normal) return mixFilterOpacity(input, output, layer.opacity);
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
            if (layer.kind == LayerKind::Adjustment) target[x] = mixAdjustmentBase(target[x], source[x], layer);
            else if (source[x] >> 24) target[x] = layerPixel(target[x], source[x], layer);
        }
    };
    int depth = 0;
    for (int i = 0; i < int(layers.size()); ++i) {
        const auto &layer = layers[i];
        while (depth < layer.depth) std::fill_n(groupRow(depth++), count, 0u);
        Pixel *stack = layer.depth ? groupRow(layer.depth - 1) : dst;
        // Paint a clipping base at full strength, then preserve its alpha while drawing
        // the clipped siblings. Apply base opacity and blend to the combined row only once.
        const bool base = layer.clipEnd >= 0;
        Pixel *target = base || layer.clipBase >= 0 ? clipRow(layer.depth) : stack;
        if (base) std::fill_n(target, count, 0u);
        if (layer.kind == LayerKind::Adjustment) {
            // Android's applyAdjustment replaces the current projection at filter opacity.
            // This also holds inside groups and clipped chains. Only a base defers the mix.
            if (layer.visible && layer.opacity) {
                const Adjustment filter(layer.argument);
                const Pixel *source = base ? stack : target;
                if constexpr (!Capacity) {
                    if (filter.margin()) {
                        auto &tmp = area->scratch;
                        tmp.assign(source, source + count);
                        const auto rect = area->rect;
                        const int w = cols ? rect.w : doc.width, h = cols ? rect.h : doc.height;
                        filter.applyArea(tmp.data(), {rect, w, h, area->scale}, source);
                        for (int x = 0; x < count; ++x) {
                            const Pixel effect = layer.alpha == LayerAlpha::Normal
                                ? tmp[x] : (tmp[x] & 0xffffffu) | (source[x] & 0xff000000u);
                            target[x] = base ? effect : mixFilterOpacity(source[x], effect, layer.opacity);
                        }
                    }
                }
                if (Capacity || !filter.margin()) {
                    for (int x = 0; x < count; ++x) {
                        const Pixel input = source[x];
                        if (!(input >> 24)) continue;
                        int col = left + x, row = y;
                        if constexpr (!Capacity) {
                            col = area->rect.x + x % area->rect.w;
                            row = area->rect.y + x / area->rect.w;
                            if (cols) {
                                col = cols[col];
                                row = (2 * row + 1) * doc.height / (2 * area->rect.h);
                            }
                        } else if (cols) col = cols[x];
                        const Pixel output = filter.apply(input, layer, col, row);
                        target[x] = base ? output : mixFilterOpacity(input, output, layer.opacity);
                    }
                }
            }
        } else if (layer.kind != LayerKind::Group) {
            draw(i, target);
        } else if (depth > layer.depth) {
            const Pixel *source = groupRow(--depth);
            if (base) std::copy_n(source, count, target);
            else apply(layer, target, source);
        }
        if (layer.clipBase >= 0 && layers[layer.clipBase].clipEnd == i) {
            apply(layers[layer.clipBase], stack, target);
        }
    }
}
} // namespace reverie::desktop
