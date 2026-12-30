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
    // Monochrome edge detection fills transparent pixels, but skips fully empty layers.
    const auto bounds = image.alphaBounds(filter.type == 8 && filter.b != 2);
    if (dirtyRectEmpty(bounds)) return {};
    const int margin = bakeMargin(filter.type);
    const int left = std::max(0, bounds.x - margin), top = std::max(0, bounds.y - margin);
    return {left, top, std::min(width, bounds.x + bounds.w + margin) - left,
            std::min(height, bounds.y + bounds.h + margin) - top};
}

void sampleFilter(PixelFilter &plan, const Adjustment &filter, const Raster &image, int width, int height)
{
    // Android applies a neighborhood kernel to the complete source before clipping the result
    // to the selection. Preview uses the same sample grid and scaled radii as adjustment layers.
    plan.samples.resize(width * height);
    for (int y = 0; y < height; ++y) {
        auto *row = plan.samples.data() + y * width;
        const int sy = (2 * y + 1) * image.height() / (2 * height);
        if (width == image.width()) {
            image.readRow(sy, row);
        } else {
            for (int x = 0; x < width; ++x) row[x] = image.pixel((2 * x + 1) * image.width() / (2 * width), sy);
        }
    }
    const double scale = std::min({1.0, double(width) / image.width(), double(height) / image.height()});
    filter.applyArea(plan.samples.data(), {{0, 0, width, height}, width, height, scale});
}

size_t filterPlane(PixelFilter &plan, const Adjustment &filter, Layer &layer,
                   const SelectionRegion &selection, DirtyRect rect)
{
    const auto &image = *layer.image;
    const bool locked = layer.alphaLocked;
    if (filter.margin()) sampleFilter(plan, filter, image, image.width(), image.height());
    std::shared_ptr<Raster> output;
    // Keep the source immutable until the entire edit succeeds. Spatial effects may fill empty tiles.
    Pixel row[MaxSide];
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        image.readRow(y, row);
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = selection.coverage(x, y);
            if (!amount) continue;
            const Pixel effect = adjusted(plan, filter, row[x], x, y, y * image.width() + x, locked);
            const Pixel after = filterSelectionBlend(row[x], effect, amount);
            if (after == row[x]) continue;
            if (!output) output = std::make_shared<Raster>(image);
            output->setPixel(x, y, after);
        }
    }
    if (!output) return 0;
    return layer.applyPixelEdit(std::move(output));
}

size_t filterPlanes(PixelFilter &plan, Document &next, const int *indices, int count, DirtyRect rect)
{
    const Adjustment filter(plan.config.argument);
    size_t cost = 0;
    for (int k = 0; k < count; ++k) {
        cost += filterPlane(plan, filter, next.layers[indices[k]], next.selection, rect);
    }
    // Reuse one spatial buffer across all targets, but free it before projecting the stack.
    std::vector<Pixel>().swap(plan.samples);
    return cost;
}
} // namespace

bool DesktopRaster::bakeAdjustment(Layer &target, const Layer &filter, size_t &cost)
{
    if ((target.kind != LayerKind::Paint && !target.isFill()) || !target.image ||
        filter.kind != LayerKind::Adjustment) return false;
    if (!filter.opacity) return true;
    if (target.textJson || target.track) return false;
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
        // Android creates tagged paint layers for fills. A baked edge or blur need not repeat,
        // so retain the exact canvas pixels, keeping the fill controls available for replacement.
        if (target.isFill()) {
            if (target.pattern) target.argument = 0xffffffffu;
            target.pattern.reset();
            target.kind = LayerKind::PaintedFill;
        }
        target.image = std::move(output);
    }
    return true;
}

bool DesktopRaster::preparePixelFilter(PixelFilter &plan, const int *indices, int count) const
{
    if (painting() || !indices || count < 1 || count > int(m_current.layers.size())) return false;
    const Adjustment filter(plan.config.argument);
    if (!filter.valid(plan.config.mapping) || (plan.frame && !plan.frame->validPreview(m_current))) return false;
    plan.sources.fill(-1);
    for (int k = 0; k < count; ++k) {
        const int i = indices[k];
        if (!hasLayer(i) || plan.sources[i] >= 0) return false;
        const auto &layer = m_current.layers[i];
        if (!layer.supportsPixelEdits() || !layer.hasExposure() || layer.textJson ||
            layer.background || layer.maskSelected ||
            !m_current.unlocked(i, true)) return false;
        plan.sources[i] = i;
    }
    if (plan.original) return true;
    filter.prepare(plan.config);
    for (int i = 0; i < int(m_current.layers.size()); ++i) {
        const auto &layer = m_current.layers[i];
        if (layer.kind != LayerKind::Clone) continue;
        const int source = m_current.indexOf(layer.sourceId);
        if (source >= 0) plan.sources[i] = plan.sources[source];
    }
    return true;
}

bool DesktopRaster::renderPixelFilterRow(LayerArea &area, PixelFilter &plan, int index, int width, int height,
                                         int y, uint8_t *out) const
{
    return index == m_current.active && renderPixelFiltersRow(area, plan, &index, 1, width, height, y, out);
}

bool DesktopRaster::renderPixelFiltersRow(LayerArea &area, PixelFilter &plan, const int *indices, int count,
                                          int width, int height, int y, uint8_t *out) const
{
    if (width < 1 || height < 1 || width > MaxCanvasPreviewSide || height > MaxCanvasPreviewSide) return false;
    if (!y && !preparePixelFilter(plan, indices, count)) return false;
    const Adjustment filter(plan.config.argument);
    const bool spatial = !plan.original && filter.margin();
    if (spatial && count == 1 && !y) sampleFilter(plan, filter, *m_current.layers[indices[0]].image, width, height);
    // Multiple spatial filters need a complete sampled projection, one source plane at a time.
    // Reuse one neighborhood buffer even for a document with many selected layers.
    const bool wholeLayers = spatial && count > 1;
    int sampled = -1;
    bool locked = false;
    const auto select = [&](int i) {
        const int source = plan.sources[i];
        if (source < 0 || plan.original) return false;
        const auto &layer = m_current.layers[source];
        locked = layer.alphaLocked;
        if (wholeLayers && sampled != source) {
            sampleFilter(plan, filter, *layer.image, width, height);
            sampled = source;
        }
        return true;
    };
    const auto adjust = [&](Pixel src, int x, int row) {
        const auto amount = m_current.selection.coverage(x, row);
        if (!amount) return src;
        const int sx = (2 * x + 1) * width / (2 * m_current.width);
        const int sy = (2 * row + 1) * height / (2 * m_current.height);
        return filterSelectionBlend(src, adjusted(plan, filter, src, x, row, sy * width + sx, locked), amount);
    };
    return renderLayerPreviewRow<MaxCanvasPreviewSide>(area, m_current, width, height, y, out, wholeLayers,
                                                       select, adjust, plan.frame ? &*plan.frame : nullptr);
}

bool DesktopRaster::beginPixelFilterTiles(PixelFilter &plan, const int *indices, int count)
{
    if (!preparePixelFilter(plan, indices, count)) return false;
    const auto view = plan.frame.value_or(FrameView{});
    Document preview;
    if (!plan.original) preview = m_current;
    if (plan.original || !filterPlanes(plan, preview, indices, count, editBounds())) {
        // Show the unchanged projection without consuming the publisher's pending damage.
        refreshPreview(m_current, view);
        return true;
    }
    // Rebind clones to the detached results without committing or touching the undo stack.
    if (!preview.resolveNodes()) return false;
#ifdef REVERIE_KRITA
    // syncGraph keys on revision and opacity, which are identical for these different pixels.
    // Keep the committed graph separate and release all preview devices after projection.
    auto committed = std::move(m_graph);
#endif
    refreshFilterTiles(preview, view);
#ifdef REVERIE_KRITA
    m_graph = std::move(committed);
#endif
    return true;
}

bool DesktopRaster::applyPixelFilter(int index, Pixel value, const Mapping &mapping)
{
    return index == m_current.active && applyPixelFilters(&index, 1, value, mapping);
}

bool DesktopRaster::applyPixelFilters(const int *indices, int count, Pixel value, const Mapping &mapping)
{
    PixelFilter plan;
    plan.config.argument = value;
    plan.config.mapping = mapping;
    if (!preparePixelFilter(plan, indices, count)) return false;
    auto next = m_current;
    const auto cost = filterPlanes(plan, next, indices, count, editBounds());
    // Commit once to refresh clone aliases, preserve the active layer and undo the entire batch.
    if (cost) commit(std::move(next), cost);
    return true;
}
} // namespace reverie::desktop
