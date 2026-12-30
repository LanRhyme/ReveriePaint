// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopLayerRows.h"
#include "PixelAlpha.h"
#include <algorithm>

namespace reverie::desktop {
// A read-only view of the full layer stack. The active-layer sampler may
// provide color even where the original layer has no tile at this coordinate.
template<int MaxSide, class Adjust>
bool DesktopRaster::renderPreviewRow(LayerArea &area, int width, int height, int y, uint8_t *out, Adjust adjust,
                                     const Document *preview) const
{
    const auto &doc = preview ? *preview : m_current;
    const auto select = [&](int i) {
        const auto &selected = doc.layers[doc.active];
        return !preview && (i == doc.active || (!selected.maskSelected && doc.layers[i].sourceId == selected.id));
    };
    return renderLayerPreviewRow<MaxSide>(area, doc, width, height, y, out, false, select, adjust);
}

// Sample before compositing. This path never calls refresh() or consumes pending canvas damage.
template<int MaxSide, class Select, class Adjust>
bool DesktopRaster::renderLayerPreviewRow(LayerArea &area, const Document &sourceDoc, int width, int height, int y,
                                          uint8_t *out, bool wholeLayers, Select select, Adjust adjust,
                                          const FrameView *frame) const
{
    if (!out || width < 1 || width > MaxSide ||
        height < 1 || height > MaxSide || y < 0 || y >= height) return false;
    if (frame && frame->soloStack()) {
        if (!y) area.solo = frame->soloDocument(sourceDoc);
        if (!area.solo) return false;
        frame = nullptr; // Project the filtered stack with all its retained groups and effects.
    }
    const auto &doc = area.solo ? *area.solo : sourceDoc;
    const auto sourceRow = [&](int line) { return (2 * line + 1) * doc.height / (2 * height); };
    int cols[MaxSide];
    Pixel pixels[MaxSide]{};
    for (int x = 0; x < width; ++x) cols[x] = (2 * x + 1) * m_current.width / (2 * width);
    const auto draw = [&](int i, Pixel *target, int row, const Pixel *tint = nullptr,
                          bool collectInk = false, const Pixel *styled = nullptr) {
        const auto &layer = doc.layers[i];
        if (!layer.visible) return;
        const auto opacity = tint ? PixelAlpha::premultiply(*tint >> 24, layer.opacity) : layer.opacity;
        if (!opacity) return;
        const bool active = select(i);
        const bool group = layer.kind == LayerKind::Group;
        Pixel source[Raster::Side];
        const Pixel *span = nullptr;
        int first = 0, end = 0;
        for (int x = 0; x < width; ++x) {
            const int col = cols[x];
            if (!group && !styled && col >= end) {
                first = col;
                end = first + Raster::Side - first % Raster::Side;
                span = layer.image->span(first, row);
                if (active && span) {
                    // Transform previews can sample another tile on this same device.
                    std::copy_n(span, std::min(end, m_current.width) - first, source);
                    span = source;
                }
            }
            if (!group && !span && !active && !styled) continue;
            Pixel src = styled ? styled[x] : (group ? target[x] : (span ? span[col - first] : 0));
            if (!styled && active && !layer.maskSelected) src = adjust(src, col, row);
            if (collectInk) {
                target[x] = src;
                continue;
            }
            if (layer.hasVisibleMask()) {
                Pixel factor = layer.mask->pixel(col, row);
                if (active && layer.maskSelected) factor = adjust(factor, col, row);
                src = Layer::masked(src, factor);
            }
            if (group) {
                target[x] = src; // Include zero coverage. The stack merges this group only once.
                continue;
            }
            if (!(src >> 24)) continue;
            if (tint) target[x] = ghostPixel(target[x], src, *tint, frame->tint, opacity);
            else target[x] = layer.clipEnd >= 0 ? src : layerPixel(target[x], src, layer);
        }
    };
    const Pixel *line = pixels;
    if (frame && frame->background == FrameView::Mask) {
        const auto &host = doc.layers[frame->active];
        const bool active = host.maskSelected && select(frame->active);
        const int row = sourceRow(y);
        for (int x = 0; x < width; ++x) {
            const Pixel p = host.mask->pixel(cols[x], row);
            pixels[x] = Layer::maskGray(active ? adjust(p, cols[x], row) : p);
        }
    } else if (frame && !wholeLayers) {
        frame->visit([&](int index, const Pixel *tint) { draw(index, pixels, sourceRow(y), tint); });
    } else if (doc.filterMargin || doc.strokeMargin || wholeLayers) {
        // Compute the sampled projection once per request, not once per row. Tone and transform
        // previews also run through any effects above the active paint layer.
        if (!y) {
            area.rect = {0, 0, width, height};
            area.scale = std::min({1.0, double(width) / doc.width, double(height) / doc.height});
            area.pixels.assign(width * height, 0);
            // Finish each selected plane before reusing the spatial filter's one source buffer.
            const auto drawPlane = [&](int i, Pixel *target, const Pixel *tint = nullptr) {
                const auto &layer = doc.layers[i];
                const bool styled = layer.stroke && layer.stroke->opacity && layer.visible && layer.opacity;
                if (styled) {
                    area.scratch.assign(width * height, 0);
                    for (int r = 0; r < height; ++r) {
                        draw(i, area.scratch.data() + r * width, sourceRow(r), tint, true);
                    }
                    layer.stroke->apply(area.scratch.data(), width, height, area.scale);
                }
                for (int r = 0; r < height; ++r) {
                    const auto *plane = styled ? area.scratch.data() + r * width : nullptr;
                    draw(i, target + r * width, sourceRow(r), tint, false, plane);
                }
            };
            if (frame) {
                frame->visit([&](int i, const Pixel *tint) { drawPlane(i, area.pixels.data(), tint); });
            } else {
                compositeStack<0>(doc, area.pixels.data(), width * height, 0, 0, cols, drawPlane, &area);
            }
        }
        if (area.pixels.size() != size_t(width * height)) return false;
        line = area.pixels.data() + y * width;
    } else {
        compositeStack<MaxSide>(doc, pixels, width, sourceRow(y), 0, cols, [&](int i, Pixel *target) {
            draw(i, target, sourceRow(y));
        });
    }
    for (int x = 0; x < width; ++x) {
        const auto color = line[x];
        const unsigned alpha = color >> 24;
        out[4 * x] = PixelAlpha::premultiply(color & 255, alpha);
        out[4 * x + 1] = PixelAlpha::premultiply((color >> 8) & 255, alpha);
        out[4 * x + 2] = PixelAlpha::premultiply((color >> 16) & 255, alpha);
        out[4 * x + 3] = uint8_t(alpha);
    }
    return true;
}
} // namespace reverie::desktop
