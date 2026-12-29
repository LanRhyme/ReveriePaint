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

// Android's reverieApplyFilterWithOpacity rounds alpha before dividing each associated channel.
// This differs from selection coverage, especially for faint strokes and changes in alpha.
Pixel mixFilterOpacity(Pixel source, Pixel effect, unsigned opacity)
{
    if (!opacity || source == effect) return source;
    if (opacity == 255) return effect;
    const unsigned applied = (effect >> 24) * opacity;
    const unsigned original = (source >> 24) * (255 - opacity);
    const unsigned outAlpha = (applied + original + 127) / 255;
    if (!outAlpha) return 0;
    const auto mix = [&](int shift) {
        const auto dst = (effect >> shift) & 255;
        const auto src = (source >> shift) & 255;
        const unsigned associated = (dst * applied + src * original) / 255;
        return std::min(255u, (associated + outAlpha / 2) / outAlpha) << shift;
    };
    return (outAlpha << 24) | mix(16) | mix(8) | mix(0);
}

namespace {

Pixel adjust(Pixel source, const ToneTable &tone, bool alphaLocked)
{
    const unsigned alpha = source >> 24;
    if (!alpha || !tone.opacity) return source; // Preserve hidden RGB.
    const Pixel effect = mapTone(source, tone.entries, tone.luminance);
    const Pixel result = mixFilterOpacity(source, effect, tone.opacity);
    if (alphaLocked && tone.opacity < 255 && !(result >> 24)) return source;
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
                    const auto after = filterSelectionBlend(before, adjust(before, tone, locked), amount);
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
        return amount ? filterSelectionBlend(src, adjust(src, tone, locked), amount) : src;
    });
}
} // namespace reverie::desktop
