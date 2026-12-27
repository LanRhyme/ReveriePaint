// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopPreview.h"

namespace reverie::desktop {
namespace {
Pixel adjusted(const PixelFilter &plan, const Adjustment &filter, Pixel src, int x, int y, int offset, bool locked)
{
    if (!(src >> 24) && (locked || plan.samples.empty())) return src;
    const Pixel dst = plan.samples.empty() ? filter.apply(src, plan.config, x, y) : plan.samples[offset];
    if (!(dst >> 24) && (locked || !(src >> 24))) return src;
    return locked ? (src & 0xff000000u) | (dst & 0xffffffu) : dst;
}
} // namespace

bool DesktopRaster::preparePixelFilter(PixelFilter &plan, int index, int width, int height) const
{
    if (!editable() || index != m_current.active || m_current.layers[index].maskSelected) return false;
    const Adjustment filter(plan.config.argument);
    if (!filter.valid(plan.config.mapping)) return false;
    if (plan.original) return true;
    filter.prepare(plan.config);
#ifdef REVERIE_KRITA
    if (!filter.margin()) return true;
    // Android applies a neighborhood kernel to the complete source before clipping the result
    // to the selection. Preview uses the same sample grid and scaled radii as adjustment layers.
    const auto &image = *m_current.layers[index].image;
    plan.samples.resize(width * height);
    for (int y = 0; y < height; ++y) {
        auto *row = plan.samples.data() + y * width;
        const int sy = (2 * y + 1) * m_current.height / (2 * height);
        if (width == m_current.width) {
            image.readRow(sy, row);
        } else {
            for (int x = 0; x < width; ++x) row[x] = image.pixel((2 * x + 1) * m_current.width / (2 * width), sy);
        }
    }
    const double scale = std::min({1.0, double(width) / m_current.width, double(height) / m_current.height});
    filter.applyArea(plan.samples.data(), width, height, scale);
#else
    (void)width;
    (void)height;
#endif
    return true;
}

bool DesktopRaster::renderPixelFilterRow(LayerArea &area, PixelFilter &plan, int index, int width, int height,
                                         int y, uint8_t *out) const
{
    if (width < 1 || height < 1 || width > MaxThumbnailSide || height > MaxThumbnailSide) return false;
    if (!y && !preparePixelFilter(plan, index, width, height)) return false;
    const bool locked = alphaLocked();
    const Adjustment filter(plan.config.argument);
    return renderPreviewRow(area, width, height, y, out, [&](Pixel src, int x, int row) {
        const auto amount = m_current.selection.coverage(x, row);
        if (plan.original || !amount) return src;
        const int sx = (2 * x + 1) * width / (2 * m_current.width);
        const int sy = (2 * row + 1) * height / (2 * m_current.height);
        return selectionBlend(src, adjusted(plan, filter, src, x, row, sy * width + sx, locked), amount);
    });
}

bool DesktopRaster::applyPixelFilter(int index, Pixel value, const Mapping &mapping)
{
    PixelFilter plan;
    plan.config.argument = value;
    plan.config.mapping = mapping;
    if (!preparePixelFilter(plan, index, m_current.width, m_current.height)) return false;
    const Adjustment filter(value);
    const auto rect = editBounds();
    const bool locked = alphaLocked();
    const auto &image = *m_current.layers[index].image;
    std::shared_ptr<Raster> output;
    // Keep the source immutable until the entire edit succeeds. Spatial effects may fill empty tiles.
    Pixel row[MaxSide];
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        image.readRow(y, row);
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = m_current.selection.coverage(x, y);
            if (!amount) continue;
            const Pixel effect = adjusted(plan, filter, row[x], x, y, y * m_current.width + x, locked);
            const Pixel after = selectionBlend(row[x], effect, amount);
            if (after == row[x]) continue;
            if (!output) output = std::make_shared<Raster>(image);
            output->setPixel(x, y, after);
        }
    }
    if (output) commitLayer(std::move(output));
    return true;
}
} // namespace reverie::desktop
