// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopLayerRows.h"
#include "PixelAlpha.h"
#include <algorithm>

namespace reverie::desktop {
// A read-only view of the full layer stack. The active-layer sampler may
// provide color even where the original layer has no tile at this coordinate.
template<class Adjust>
bool DesktopRaster::renderPreviewRow(int width, int height, int y, uint8_t *out, Adjust adjust,
                                     const Document *preview) const
{
    if (!out || width < 1 || width > MaxThumbnailSide ||
        height < 1 || height > MaxThumbnailSide || y < 0 || y >= height) return false;
    // Sample before compositing. This path never calls refresh() or consumes pending canvas damage.
    const auto &doc = preview ? *preview : m_current;
    const int row = (2 * y + 1) * m_current.height / (2 * height);
    int cols[MaxThumbnailSide];
    Pixel pixels[MaxThumbnailSide]{};
    for (int x = 0; x < width; ++x) cols[x] = (2 * x + 1) * m_current.width / (2 * width);
    compositeStack<MaxThumbnailSide>(doc, pixels, width, row, 0, cols, [&](int i, Pixel *target) {
        const auto &layer = doc.layers[i];
        if (!layer.visible || !layer.opacity) return;
        const bool active = !preview && (i == doc.active || layer.sourceId == doc.layers[doc.active].id);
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
            if (active) src = adjust(src, col, row);
            if (!(src >> 24)) continue;
            target[x] = layer.clipEnd >= 0 ? src : layerPixel(target[x], src, layer);
        }
    });
    for (int x = 0; x < width; ++x) {
        const auto color = pixels[x];
        const unsigned alpha = color >> 24;
        out[4 * x] = PixelAlpha::premultiply(color & 255, alpha);
        out[4 * x + 1] = PixelAlpha::premultiply((color >> 8) & 255, alpha);
        out[4 * x + 2] = PixelAlpha::premultiply((color >> 16) & 255, alpha);
        out[4 * x + 3] = uint8_t(alpha);
    }
    return true;
}
} // namespace reverie::desktop
