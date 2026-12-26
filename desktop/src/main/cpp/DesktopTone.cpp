// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "PixelAlpha.h"

#include <algorithm>

namespace reverie::desktop {
namespace {

// Integer arithmetic mirrors the gradient-map and curves kernels and
// reverieApplyFilterWithOpacity in Android's ReverieCoreFilterKernels.cpp.
Pixel adjust(Pixel source, const ToneTable &tone, bool alphaLocked)
{
    const unsigned alpha = source >> 24;
    if (!alpha || !tone.opacity) return source; // Preserve hidden RGB.
    const unsigned r = (source >> 16) & 255, g = (source >> 8) & 255, b = source & 255;
    const auto *table = tone.entries;
    Pixel result;
    if (tone.luminance) {
        const auto mapped = table[(r * 299 + g * 587 + b * 114) / 1000];
        const unsigned value = alpha * (mapped >> 24) / 255;
        result = (value << 24) | (mapped & 0xffffffu);
    } else {
        result = (source & 0xff000000u) | (table[r] & 0xff0000u) | (table[g] & 0xff00u) | (table[b] & 255);
    }
    if (result == source) return source;
    if (tone.opacity < 255) {
        const unsigned effect = (result >> 24) * tone.opacity;
        const unsigned original = alpha * (255 - tone.opacity);
        const unsigned outAlpha = (effect + original + 127) / 255;
        if (!outAlpha) return alphaLocked ? source : 0;
        const auto mix = [&](int shift) {
            const auto dst = (result >> shift) & 255;
            const auto src = (source >> shift) & 255;
            const unsigned associated = (dst * effect + src * original) / 255;
            return std::min(255u, (associated + outAlpha / 2) / outAlpha) << shift;
        };
        result = (outAlpha << 24) | mix(16) | mix(8) | mix(0);
    }
    return alphaLocked ? (source & 0xff000000u) | (result & 0xffffffu) : result;
}

bool identity(const ToneTable &tone)
{
    if (!tone.opacity) return true;
    if (tone.luminance) return false;
    for (unsigned i = 0; i < ToneTable::Levels; ++i) {
        if ((tone.entries[i] & 0xffffffu) != i * 0x010101u) return false;
    }
    return true;
}

} // namespace

bool DesktopRaster::applyTone(const ToneTable &tone)
{
    if (!editable() || !tone.valid()) return false;
    if (identity(tone)) return true;
    const auto &image = *m_current.layers[m_current.active].image;
    const auto rect = editBounds();
    const bool locked = alphaLocked();
    // Detach only changed tiles. An unchanged selection must preserve redo history.
    std::shared_ptr<Raster> output;
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w;) {
            const int end = std::min(rect.x + rect.w, x + Raster::Side - x % Raster::Side);
            if (const auto *span = image.span(x, y)) {
                for (int col = x; col < end; ++col) {
                    const auto before = span[col - x];
                    const auto after = adjust(before, tone, locked);
                    if (before == after) continue;
                    if (!output) output = std::make_shared<Raster>(image);
                    output->setPixel(col, y, after);
                }
            }
            x = end;
        }
    }
    if (output) commitLayer(std::move(output));
    return true;
}

bool DesktopRaster::renderTonePreviewRow(int width, int height, int y, const ToneTable &tone, uint8_t *out) const
{
    if (!out || !editable() || !tone.valid() || width < 1 || width > MaxThumbnailSide ||
        height < 1 || height > MaxThumbnailSide || y < 0 || y >= height) return false;
    // Sample before compositing. This path never calls refresh() or consumes pending canvas damage.
    const auto rect = editBounds();
    const int row = (2 * y + 1) * m_current.height / (2 * height);
    int cols[MaxThumbnailSide];
    Pixel pixels[MaxThumbnailSide]{};
    for (int x = 0; x < width; ++x) cols[x] = (2 * x + 1) * m_current.width / (2 * width);
    for (int i = 0; i < int(m_current.layers.size()); ++i) {
        const auto &layer = m_current.layers[i];
        if (!layer.visible || !layer.opacity) continue;
        const bool active = i == m_current.active && row >= rect.y && row < rect.y + rect.h;
        const Pixel *span = nullptr;
        int first = 0, end = 0;
        for (int x = 0; x < width; ++x) {
            const int col = cols[x];
            if (col >= end) {
                first = col;
                end = first + Raster::Side - first % Raster::Side;
                span = layer.image->span(first, row);
            }
            if (!span) continue;
            Pixel src = span[col - first];
            if (active && col >= rect.x && col < rect.x + rect.w) src = adjust(src, tone, layer.alphaLocked);
            if (!(src >> 24)) continue;
            const auto alpha = PixelAlpha::premultiply(src >> 24, layer.opacity);
            pixels[x] = layer.blendMode == BlendMode::Normal
                ? over(pixels[x], src, alpha) : blend(pixels[x], src, alpha, layer.blendMode);
        }
    }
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
