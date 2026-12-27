// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopPreview.h"

#include <algorithm>

namespace reverie::desktop {
Pixel mapTone(Pixel source, const Pixel *table, bool luminance)
{
    const unsigned r = (source >> 16) & 255, g = (source >> 8) & 255, b = source & 255;
    if (luminance) {
        const Pixel color = table[(r * 299 + g * 587 + b * 114) / 1000];
        const unsigned alpha = (source >> 24) * (color >> 24) / 255;
        return (alpha << 24) | (color & 0xffffffu);
    }
    return (source & 0xff000000u) | (table[r] & 0xff0000u) | (table[g] & 0xff00u) | (table[b] & 255);
}

namespace {

// Integer arithmetic mirrors the gradient-map and curves kernels and
// reverieApplyFilterWithOpacity in Android's ReverieCoreFilterKernels.cpp.
Pixel adjust(Pixel source, const ToneTable &tone, bool alphaLocked)
{
    const unsigned alpha = source >> 24;
    if (!alpha || !tone.opacity) return source; // Preserve hidden RGB.
    Pixel result = mapTone(source, tone.entries, tone.luminance);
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
    const auto &image = *m_current.layers[m_current.active].target();
    const auto rect = editBounds();
    const bool locked = alphaLocked();
    // Detach only changed tiles. An unchanged selection must preserve redo history.
    std::shared_ptr<Raster> output;
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w;) {
            const int end = std::min(rect.x + rect.w, x + Raster::Side - x % Raster::Side);
            if (const auto *span = image.span(x, y)) {
                for (int col = x; col < end; ++col) {
                    const auto amount = m_current.selection.coverage(col, y);
                    if (!amount) continue;
                    const auto before = span[col - x];
                    const auto after = selectionBlend(before, adjust(before, tone, locked), amount);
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

bool DesktopRaster::renderTonePreviewRow(LayerArea &area, int width, int height, int y, const ToneTable &tone, uint8_t *out) const
{
    if (!editable() || !tone.valid()) return false;
    const bool locked = alphaLocked();
    return renderPreviewRow(area, width, height, y, out, [&](Pixel src, int col, int row) {
        const auto amount = m_current.selection.coverage(col, row);
        return amount ? selectionBlend(src, adjust(src, tone, locked), amount) : src;
    });
}
} // namespace reverie::desktop
