// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopAdjustment.h"
#include <algorithm>

namespace reverie::desktop {
// Children precede their group in bottom-first order. Only isolated groups need
// scratch rows. Pass-through children blend and filter the actual parent backdrop.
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
    const auto apply = [&](const Layer &layer, Pixel *target, const Pixel *source) {
        if (!layer.visible || !layer.opacity) return;
        for (int x = 0; x < count; ++x) {
            if (source[x] >> 24) target[x] = layerPixel(target[x], source[x], layer);
        }
    };
    Pixel *open[MaxDepth]{};
    for (int i = 0; i < int(layers.size()); ++i) {
        const auto &layer = layers[i];
        Pixel *stack = dst;
        if (layer.projectionParent >= 0) {
            const auto &parent = layers[layer.projectionParent];
            if (!parent.visible) continue;
            if (parent.passesThrough() && parent.clipBase >= 0) {
                stack = clipRow(parent.depth);
            } else {
                auto &row = open[parent.depth];
                if (!row) {
                    row = groupRow(parent.depth);
                    std::fill_n(row, count, 0u);
                }
                stack = row;
            }
        }
        // As in Android's compositeLayersRange, a chain starts on transparent pixels.
        // Only its final merge uses the base's blend mode and layer opacity.
        const bool base = layer.clipEnd >= 0;
        Pixel *target = base || layer.clipBase >= 0 ? clipRow(layer.depth) : stack;
        if (base) std::fill_n(target, count, 0u);
        if (layer.kind == LayerKind::Adjustment) {
            // Android applies the filter at its own opacity even on the empty chain base.
            // A clipped filter can change the chain's alpha, unlike a clipped paint layer.
            if (layer.visible && layer.opacity) {
                const Adjustment filter(layer.argument);
                if constexpr (!Capacity) {
                    if (filter.margin()) {
                        auto &tmp = area->scratch;
                        tmp.assign(target, target + count);
                        const auto rect = area->rect;
                        const int w = cols ? rect.w : doc.width, h = cols ? rect.h : doc.height;
                        filter.applyArea(tmp.data(), {rect, w, h, area->scale}, target);
                        // A base inherits alpha at the final merge, not from its empty scratch row.
                        const bool inherit = !base && layer.alpha == LayerAlpha::Inherit;
                        for (int x = 0; x < count; ++x) {
                            const Pixel effect = inherit
                                ? (tmp[x] & 0xffffffu) | (target[x] & 0xff000000u) : tmp[x];
                            target[x] = mixFilterOpacity(target[x], effect, layer.opacity);
                        }
                    }
                }
                if (Capacity || !filter.margin()) {
                    for (int x = 0; x < count; ++x) {
                        const Pixel input = target[x];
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
                        target[x] = mixFilterOpacity(input, output, layer.opacity);
                    }
                }
            }
        } else if (layer.kind != LayerKind::Group || layer.projectedMotion) {
            if (layer.kind == LayerKind::Group && layer.depth < MaxDepth) open[layer.depth] = nullptr;
            draw(i, target);
        } else if (layer.depth < MaxDepth && open[layer.depth]) {
            Pixel *source = open[layer.depth];
            open[layer.depth] = nullptr;
            // Modulate the isolated children before any blending or clipping.
            // Reuse the live or sampled mask reader so edits preview on the group.
            if (layer.hasVisibleMask()) draw(i, source);
            if (base) std::copy_n(source, count, target);
            else apply(layer, target, source);
        }
        if (layer.clipBase >= 0 && layers[layer.clipBase].clipEnd == i) {
            apply(layers[layer.clipBase], stack, target);
        }
    }
}
} // namespace reverie::desktop
