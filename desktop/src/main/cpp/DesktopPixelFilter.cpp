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

// Match reverieFilterMargin for baking. Adjustment::margin instead computes a redraw halo
// for the live projection and can depend on the slider value or the entire canvas size.
int bakeMargin(int type)
{
    switch (type) {
    case 2: case 3: return 100;
    case 4: return 24;
    case 8: return 4;
    case 9: return 12;
    case 11: return 40;
    case 18: return 60;
    case 19: return 64;
    case 21: case 22: case 23: case 26: case 31: case 32: case 33: case 34: return 48;
    default: return 0;
    }
}

DirtyRect bakeBounds(const Raster &image, const Adjustment &filter)
{
    const int width = image.width(), height = image.height();
    DirtyRect bounds;
    Pixel row[MaxSide];
    for (int y = 0; y < height; ++y) {
        image.readRow(y, row);
        int first = 0, end = width;
        while (first < end && !(row[first] >> 24)) ++first;
        if (first == end) continue;
        // Monochrome edge detection fills transparent pixels, but skips fully empty layers.
        if (filter.type == 8 && filter.b != 2) return {0, 0, width, height};
        while (!(row[end - 1] >> 24)) --end;
        bounds = dirtyRectUnited(bounds, {first, y, end - first, 1});
    }
    if (dirtyRectEmpty(bounds)) return {};
    const int margin = bakeMargin(filter.type);
    const int left = std::max(0, bounds.x - margin), top = std::max(0, bounds.y - margin);
    return {left, top, std::min(width, bounds.x + bounds.w + margin) - left,
            std::min(height, bounds.y + bounds.h + margin) - top};
}
} // namespace

bool DesktopRaster::bakeAdjustment(Layer &target, const Layer &filter, size_t &cost)
{
    if (target.kind != LayerKind::Paint || !target.image || filter.kind != LayerKind::Adjustment) return false;
    if (!filter.opacity) return true;
    // The committed adjustment already owns its validated mapping and gamma LUT.
    const Adjustment kernel(filter.argument);
    const auto &image = *target.image;
    const auto rect = bakeBounds(image, kernel);
    if (dirtyRectEmpty(rect)) return true;

    PixelFilter plan;
    plan.config = filter;
    Pixel row[MaxSide];
    if (kernel.margin()) {
        plan.samples.resize(rect.w * rect.h);
        for (int y = 0; y < rect.h; ++y) {
            image.readRow(rect.y + y, row);
            std::copy_n(row + rect.x, rect.w, plan.samples.data() + y * rect.w);
        }
        // Like the Android transaction, process a standalone image of the padded extent.
        kernel.applyArea(plan.samples.data(), {{0, 0, rect.w, rect.h}, rect.w, rect.h, 1.0});
    }
    // Filter the paint plane independently of mask focus, selection, alpha lock and blend mode.
    std::shared_ptr<Raster> output;
    for (int y = 0; y < rect.h; ++y) {
        image.readRow(rect.y + y, row);
        for (int x = 0; x < rect.w; ++x) {
            const Pixel src = row[rect.x + x];
            const Pixel effect = adjusted(plan, kernel, src, x, y, y * rect.w + x, false);
            const Pixel dst = mixFilterOpacity(src, effect, filter.opacity);
            if (src == dst) continue;
            if (!output) output = std::make_shared<Raster>(image);
            output->setPixel(rect.x + x, rect.y + y, dst);
        }
    }
    if (output) {
        cost += output->changeCost(image);
        target.image = std::move(output);
    }
    return true;
}

bool DesktopRaster::preparePixelFilter(PixelFilter &plan, int index, int width, int height) const
{
    if (!editable() || index != m_current.active || m_current.layers[index].maskSelected) return false;
    const Adjustment filter(plan.config.argument);
    if (!filter.valid(plan.config.mapping)) return false;
    if (plan.original) return true;
    filter.prepare(plan.config);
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
    filter.applyArea(plan.samples.data(), {{0, 0, width, height}, width, height, scale});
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
