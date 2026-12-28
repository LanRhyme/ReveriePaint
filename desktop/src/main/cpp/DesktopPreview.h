// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopLayerRows.h"
#include "PixelAlpha.h"
#include <algorithm>

namespace reverie::desktop {
// A read-only view of the full layer stack. The active-layer sampler may
// provide color even where the original layer has no tile at this coordinate.
template<class Adjust>
bool DesktopRaster::renderPreviewRow(LayerArea &area, int width, int height, int y, uint8_t *out, Adjust adjust,
                                     const Document *preview) const
{
    const auto &doc = preview ? *preview : m_current;
    const auto select = [&](int i) {
        const auto &selected = doc.layers[doc.active];
        return !preview && (i == doc.active || (!selected.maskSelected && doc.layers[i].sourceId == selected.id));
    };
    return renderLayerPreviewRow(area, doc, width, height, y, out, false, select, adjust);
}

// Sample before compositing. This path never calls refresh() or consumes pending canvas damage.
template<class Select, class Adjust>
bool DesktopRaster::renderLayerPreviewRow(LayerArea &area, const Document &doc, int width, int height, int y,
                                          uint8_t *out, bool wholeLayers, Select select, Adjust adjust) const
{
    if (!out || width < 1 || width > MaxThumbnailSide ||
        height < 1 || height > MaxThumbnailSide || y < 0 || y >= height) return false;
    const auto sourceRow = [&](int line) { return (2 * line + 1) * doc.height / (2 * height); };
    int cols[MaxThumbnailSide];
    Pixel pixels[MaxThumbnailSide]{};
    for (int x = 0; x < width; ++x) cols[x] = (2 * x + 1) * m_current.width / (2 * width);
    const auto draw = [&](int i, Pixel *target, int row) {
        const auto &layer = doc.layers[i];
        if (!layer.visible || !layer.opacity) return;
        const bool active = select(i);
        Pixel source[Raster::Side];
        const Pixel *span = nullptr;
        int first = 0, end = 0;
        for (int x = 0; x < width; ++x) {
            const int col = cols[x];
            if (col >= end) {
                first = col;
                end = first + Raster::Side - first % Raster::Side;
                span = layer.image->span(first, row);
                if (active && span) {
                    // Transform previews can sample another tile on this same device.
                    std::copy_n(span, std::min(end, m_current.width) - first, source);
                    span = source;
                }
            }
            if (!span && !active) continue;
            Pixel src = span ? span[col - first] : 0;
            if (active && !layer.maskSelected) src = adjust(src, col, row);
            if (layer.mask && layer.maskEnabled) {
                Pixel factor = layer.mask->pixel(col, row);
                if (active && layer.maskSelected) factor = adjust(factor, col, row);
                src = Layer::masked(src, factor);
            }
            if (!(src >> 24)) continue;
            target[x] = layer.clipEnd >= 0 ? src : layerPixel(target[x], src, layer);
        }
    };
    const Pixel *line = pixels;
    if (doc.filterMargin || wholeLayers) {
        // Compute the sampled projection once per request, not once per row. Tone and transform
        // previews also run through any effects above the active paint layer.
        if (!y) {
            area.rect = {0, 0, width, height};
            area.scale = std::min({1.0, double(width) / doc.width, double(height) / doc.height});
            area.pixels.assign(width * height, 0);
            compositeStack<0>(doc, area.pixels.data(), width * height, 0, 0, cols, [&](int i, Pixel *target) {
                for (int r = 0; r < height; ++r) draw(i, target + r * width, sourceRow(r));
            }, &area);
        }
        if (area.pixels.size() != size_t(width * height)) return false;
        line = area.pixels.data() + y * width;
    } else {
        compositeStack<MaxThumbnailSide>(doc, pixels, width, sourceRow(y), 0, cols, [&](int i, Pixel *target) {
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
