// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {

bool DesktopRaster::setReferenceLayer(int64_t id, bool enabled, std::u16string uuid)
{
    if (painting() || m_selectionPreview || id <= 0) return false;
    const int index = m_current.indexOf(id);
    if (!hasLayer(index)) return false;
    const auto &layer = m_current.layers[index];
    if (layer.kind != LayerKind::Paint || layer.background) return false;
    if (enabled == layer.reference) return enabled;
    auto next = m_current;
    if (enabled && layer.uuid.empty()) {
        if (uuid.empty() || uuid.size() > MaxNameLength) return false;
        for (const auto &other : next.layers) if (other.uuid == uuid || other.maskUuid == uuid) return false;
        next.layers[index].uuid = std::move(uuid);
    }
    for (auto &item : next.layers) item.reference = enabled && item.id == id;
    commit(std::move(next));
    return true;
}

const Raster *DesktopRaster::sampleLayer(int sampling) const
{
    if (sampling == 2) {
        // A reference is its ink, even if hidden, opacity-adjusted, locked or editing its mask.
        for (const auto &layer : m_current.layers) if (layer.reference) return layer.image.get();
    }
    if (sampling != 0 || !hasLayer(m_current.active)) return nullptr;
    const auto &current = m_current.layers[m_current.active];
    // Groups and adjustments own transparent placeholder planes, not sampleable content.
    if (!current.maskSelected && (current.kind == LayerKind::Group || current.kind == LayerKind::Adjustment)) {
        return nullptr;
    }
    return current.target().get();
}

Pixel DesktopRaster::pickColor(int x, int y, int sampling)
{
    if (!inside(x, y)) return 0;
    Pixel color;
    if (sampling == 1) {
        color = pick(x, y);
    } else {
        const auto *plane = sampleLayer(sampling);
        if (!plane) return 0;
        color = plane->pixel(x, y);
        if (sampling == 0 && m_current.layers[m_current.active].maskSelected) {
            return 0xff000000u | (Layer::coverage(color) * 0x010101u);
        }
    }
    return color >> 24 ? color | 0xff000000u : 0;
}

// Unlike the bucket, this layer command also paints hidden targets and disconnected regions.
bool DesktopRaster::fillLayerForeground(int index, Pixel color, float opacity)
{
    if (index != m_current.active || !editable(index, false) || m_selectionPreview ||
        !std::isfinite(opacity) || opacity < 0 || opacity > 1) return false;
    const auto alpha = PixelAlpha::premultiply(color >> 24, unsigned(opacity * 255 + .5f));
    if (!alpha) return true;
    const auto &layer = m_current.layers[index];
    if (layer.maskSelected) {
        // The foreground alpha is already in the painter strength. Only convert its RGB to gray.
        color = 0xff000000u | (Layer::coverage(color | 0xff000000u) * 0x010101u);
    }
    const auto &base = *layer.target();
    const auto rect = editBounds();
    const bool solid = alpha == 255 && !alphaLocked() && !m_current.selection.shape;
    std::shared_ptr<Raster> result;
    Pixel row[MaxSide];
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        base.readRow(y, row);
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = PixelAlpha::premultiply(alpha, m_current.selection.coverage(x, y));
            if (!amount) continue;
            const auto after = paintOver(row[x], color, amount);
            if (after == row[x]) continue;
            if (!result) result = std::make_shared<Raster>(base);
            if (solid) {
                result->fillSpan(x, rect.x + rect.w, y, color);
                break;
            }
            result->setPixel(x, y, after);
        }
    }
    if (result) commitLayer(std::move(result));
    return true;
}

bool DesktopRaster::beginFillPreview(FillPreview fill)
{
    const auto &o = fill.seed;
    if (!editable() || m_selectionPreview || !m_current.selection.contains(o.x, o.y) ||
        o.expand < -32 || o.expand > 64 || o.feather < 0 || o.feather > 32 ||
        !std::isfinite(fill.opacity) || fill.opacity < 0 || fill.opacity > 1 ||
        !supportsBlendMode(fill.blendMode) || !colorCandidates(o, fill.thresholds, true)) return false;
    for (const auto value : fill.thresholds) fill.present[value] = true;
    auto preview = std::make_unique<FillPreview>(std::move(fill));
    if (!renderFill(*preview, preview->seed.tolerance)) return false;
    m_fill = std::move(preview);
    return true;
}

bool DesktopRaster::renderFill(FillPreview &fill, int tolerance)
{
    const int w = m_current.width, h = m_current.height;
    const int limit = std::clamp(tolerance, 1, 100);
    std::vector<uint8_t> coverage(w * h);
    for (int i = 0; i < w * h; ++i) coverage[i] = fill.thresholds[i] <= limit ? 255 : 0;
    if (!floodCoverage(coverage, w, h, fill.seed)) return false;

    const auto &base = *m_current.layers[m_current.active].target();
    auto result = std::make_shared<Raster>(base);
    const auto rect = editBounds();
    Layer paint;
    paint.blendMode = fill.blendMode;
    const bool locked = alphaLocked();
    paint.alpha = locked ? LayerAlpha::Inherit : LayerAlpha::Normal;
    const bool solid = fill.tile.empty() && fill.blendMode == BlendMode::Normal &&
                       fill.opacity == 1 && (fill.color >> 24) == 255 && !locked;
    DirtyRect changed;
    Pixel row[MaxSide];
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        base.readRow(y, row);
        const int tileRow = fill.tile.empty() ? 0 : y % fill.tileHeight * fill.tileWidth;
        int left = rect.x + rect.w, right = rect.x;
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            // Like KisFillPainter, intersect with the user's selection after expansion and feathering.
            const auto amount = std::min(coverage[y * w + x], m_current.selection.coverage(x, y));
            if (!amount || (locked && !(row[x] >> 24))) continue;
            const auto color = fill.tile.empty() ? fill.color : fill.tile[tileRow + x % fill.tileWidth];
            if (!(color >> 24)) continue;
            paint.opacity = int(fill.opacity * amount + .5f);
            if (!paint.opacity) continue;
            const auto after = solid && amount == 255 ? color : layerPixel(row[x], color, paint);
            if (after == row[x]) continue;
            left = std::min(left, x);
            if (solid && amount == 255) {
                int end = x + 1;
                while (end < rect.x + rect.w && coverage[y * w + end] == 255 &&
                       m_current.selection.coverage(end, y) == 255 && row[end] != color) ++end;
                result->fillSpan(x, end, y, color);
                x = end - 1;
            } else {
                result->setPixel(x, y, after);
            }
            right = x + 1;
        }
        if (right > left) changed = dirtyRectUnited(changed, {left, y, right - left, 1});
    }
    // Reuse the live stroke projection, including clones, transparency masks and filter halos.
    // The committed layer stays untouched until the gesture ends.
    m_preview = std::move(result);
    appendOrCoalesce(m_dirty, fill.dirty);
    appendOrCoalesce(m_dirty, changed);
    fill.dirty = changed;
    return true;
}

bool DesktopRaster::updateFillPreview(int tolerance)
{
    if (!m_fill || tolerance < 0 || tolerance > 255) return false;
    // Many adjacent slider values produce the same candidate mask, especially over flat colors.
    const int from = std::clamp(m_fill->seed.tolerance, 1, 100);
    const int to = std::clamp(tolerance, 1, 100);
    for (int i = std::min(from, to) + 1; i <= std::max(from, to); ++i) {
        if (!m_fill->present[i]) continue;
        if (!renderFill(*m_fill, tolerance)) return false;
        break;
    }
    m_fill->seed.tolerance = tolerance;
    return true;
}

bool DesktopRaster::commitFillPreview()
{
    if (!m_fill) return false;
    commitLayer(m_preview);
    return cancelFillPreview();
}

bool DesktopRaster::cancelFillPreview()
{
    if (!m_fill) return false;
    appendOrCoalesce(m_dirty, m_fill->dirty);
    m_preview.reset();
    m_fill.reset();
    return true;
}

} // namespace reverie::desktop
