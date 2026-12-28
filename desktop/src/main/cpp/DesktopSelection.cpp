// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
void clearRect(Raster &image, const SelectionRegion &rect)
{
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = rect.coverage(x, y);
            if (!amount) continue;
            const auto pixel = image.pixel(x, y);
            if (pixel) image.setPixel(x, y, selectionBlend(pixel, 0, amount));
        }
    }
}

// Trace directed pixel edges with selected pixels on the right. At diagonal contacts turn
// right first to keep touching islands separate. Straight runs need only their endpoints.
bool traceContours(const SelectionRegion &region, std::vector<int32_t> &outline)
{
    const int stride = region.w + 1;
    std::vector<uint8_t> edges(stride * (region.h + 1));
    // A crossing changes the winding. Check one coverage value per pixel, including an
    // empty sentinel row and column to close the right and bottom sides of the mask.
    std::vector<uint8_t> above(stride);
    for (int y = 0; y <= region.h; ++y) {
        bool left = false;
        for (int x = 0; x <= region.w; ++x) {
            const bool inside = region.contains(region.x + x, region.y + y);
            const int at = stride * y + x;
            if (inside != left) {
                if (inside) edges[at + stride] |= 8;
                else edges[at] |= 2;
            }
            if (inside != above[x]) {
                if (inside) edges[at] |= 1;
                else edges[at + 1] |= 4;
            }
            above[x] = left = inside;
        }
    }
    auto add = [&](int x, int y) {
        if (outline.size() >= MaxContourPairs * 2) return false;
        outline.push_back(x);
        outline.push_back(y);
        return true;
    };
    const int step[] = {1, stride, -1, -stride};
    for (int start = 0; start < int(edges.size()); ++start) {
        while (edges[start]) {
            if (!add(-1, -1)) return false;
            int pos = start, previous = -1;
            do {
                int dir = (previous + 1) % 4;
                int attempts = 0;
                while (!(edges[pos] & (1 << dir))) {
                    if (++attempts == 4) return false;
                    dir = (dir + 3) % 4;
                }
                if (dir != previous && !add(pos % stride, pos / stride)) return false;
                edges[pos] &= ~(1 << dir);
                pos += step[dir];
                previous = dir;
            } while (pos != start);
        }
    }
    return !outline.empty();
}

template<class Selected>
bool buildMask(SelectionRegion &current, int x0, int y0, int x1, int y1, Selected selected, bool changed = true)
{
    int left = x1, top = y1, right = x0, bottom = y0, count = 0;
    bool soft = false;
    for (int y = y0; y < y1; ++y) {
        for (int x = x0; x < x1; ++x) {
            const uint8_t value = selected(x, y);
            if (!changed && value != current.coverage(x, y)) changed = true;
            if (!value) continue;
            soft |= value != 255;
            left = std::min(left, x);
            top = std::min(top, y);
            right = std::max(right, x + 1);
            bottom = y + 1;
            ++count;
        }
    }
    if (!changed) return true;
    if (!count) {
        current = {};
        return true;
    }
    SelectionRegion result(left, top, right - left, bottom - top);
    if (soft || count != result.w * result.h) {
        auto shape = std::make_shared<SelectionShape>();
        if (soft) shape->alpha.resize(result.w * result.h);
        else shape->bits.resize((result.w * result.h + 63) / 64);
        for (int y = top; y < bottom; ++y) {
            for (int x = left; x < right; ++x) {
                const int at = (y - top) * result.w + x - left;
                const uint8_t value = selected(x, y);
                if (soft) shape->alpha[at] = value;
                else if (value) shape->include(at);
            }
        }
        result.shape = shape;
        if (!traceContours(result, shape->outline)) return false;
    }
    current = std::move(result);
    return true;
}

// Android's selectShape / selectLasso wire values.
enum SelectionMode { Replace, Add, Subtract, Intersect };

// An empty editing clip permits all pixels, but as a set for a boolean operation it contains
// none. Publish only after building both mask and contours.
bool combine(SelectionRegion &current, const SelectionRegion &incoming, int mode)
{
    if (mode < Replace || mode > Intersect) return false;
    if (mode == Replace || dirtyRectEmpty(current)) {
        if (mode == Replace || mode == Add) current = incoming;
        return true;
    }
    if (dirtyRectEmpty(incoming)) {
        if (mode == Intersect) current = {};
        return true;
    }
    const auto selected = [&](int x, int y) -> uint8_t {
        const auto a = current.coverage(x, y), b = incoming.coverage(x, y);
        if (mode == Add) return std::max(a, b);
        if (mode == Intersect) return std::min(a, b);
        return PixelAlpha::premultiply(a, 255 - b);
    };
    int x0 = current.x, y0 = current.y, x1 = x0 + current.w, y1 = y0 + current.h;
    if (mode == Add) {
        x0 = std::min(x0, incoming.x);
        y0 = std::min(y0, incoming.y);
        x1 = std::max(x1, incoming.x + incoming.w);
        y1 = std::max(y1, incoming.y + incoming.h);
    } else if (mode == Intersect) {
        x0 = std::max(x0, incoming.x);
        y0 = std::max(y0, incoming.y);
        x1 = std::min(x1, incoming.x + incoming.w);
        y1 = std::min(y1, incoming.y + incoming.h);
    }
    // Avoid re-tracing an unchanged ellipse or lasso as a pixel staircase. Only intersections
    // can remove selected pixels outside our scan window.
    bool changed = mode == Intersect && (x0 != current.x || y0 != current.y ||
                                          x1 != current.x + current.w || y1 != current.y + current.h);
    return buildMask(current, x0, y0, x1, y1, selected, changed);
}
} // namespace

bool SelectionRegion::merge(const SelectionRegion &incoming, int mode)
{
    return combine(*this, incoming, mode);
}

bool DesktopRaster::applySelection(const SelectionRegion &incoming, int mode)
{
    if (painting()) return false;
    auto next = m_current.selection;
    if (!next.merge(incoming, mode)) return false;
    commitSelection(std::move(next));
    return true;
}

bool DesktopRaster::selectFromLayer(int index, int mode)
{
    if (painting() || m_selectionPreview || !hasLayer(index) || mode < Replace || mode > Intersect) return false;
    const auto &layer = m_current.layers[index];
    if (layer.kind == LayerKind::Adjustment || !layer.target()) return false;
    const int w = m_current.width, h = m_current.height;
    std::vector<uint8_t> alpha(w * h);
    const auto collect = [&](int y, const Pixel *row) {
        for (int x = 0; x < w; ++x) {
            alpha[y * w + x] = uint8_t(layer.maskSelected ? Layer::coverage(row[x]) : row[x] >> 24);
        }
    };
    if (layer.kind == LayerKind::Group) {
        if (renderGroupRows(index, collect) < 0) return false;
    } else {
        Pixel row[MaxSide];
        for (int y = 0; y < h; ++y) {
            layer.target()->readRow(y, row);
            collect(y, row);
        }
    }
    // Unlike a stored mask, a completely empty layer is valid input. It can clear the live clip.
    SelectionRegion incoming;
    if (!buildMask(incoming, 0, 0, w, h, [&](int x, int y) { return alpha[y * w + x]; })) return false;
    return applySelection(incoming, dirtyRectEmpty(m_current.selection) ? Replace : mode);
}

bool SelectionRegion::assignMask(int left, int top, int width, int height, const uint8_t *pixels)
{
    if (!pixels || !validDimensions(width, height, 1) ||
        left < 0 || top < 0 || left > MaxSide - width || top > MaxSide - height) return false;
    SelectionRegion result;
    if (!buildMask(result, left, top, left + width, top + height, [&](int col, int row) {
        return pixels[(row - top) * width + col - left];
    }) || dirtyRectEmpty(result)) return false;
    *this = std::move(result);
    return true;
}

bool StoredSelection::importMask(int width, int height, const uint8_t *pixels)
{
    return region.assignMask(0, 0, width, height, pixels);
}

bool Document::mapSelections(const std::function<uint8_t(const SelectionRegion &, int, int)> &selected)
{
    if (selections && !validDimensions(width, height, int(selections->size()))) return false;
    bool changed = false;
    const auto map = [&](SelectionRegion &old) {
        // Preserve exact curves and the thumbnail cache when a symmetric mask maps onto itself.
        auto result = old;
        const bool clipped = old.x + old.w > width || old.y + old.h > height;
        if (!buildMask(result, 0, 0, width, height, [&](int x, int y) {
            return selected(old, x, y);
        }, clipped)) return false;
        if (result.x != old.x || result.y != old.y || result.w != old.w || result.h != old.h ||
            result.shape != old.shape) {
            old = std::move(result);
            changed = true;
        }
        return true;
    };
    if (!dirtyRectEmpty(selection) && !map(selection)) return false;
    if (!selections) return true;
    auto mapped = std::make_shared<StoredSelections>(*selections);
    changed = false;
    for (auto &item : *mapped) {
        if (!map(item.region) || dirtyRectEmpty(item.region)) return false;
    }
    if (changed) selections = std::move(mapped);
    return true;
}

bool DesktopRaster::commitSelections(StoredSelections items)
{
    auto next = m_current;
    if (items.empty()) next.selections.reset();
    else next.selections = std::make_shared<StoredSelections>(std::move(items));
    if (!next.validSelections()) return false;
    // A self-intersecting lasso may have few vertices yet rasterize to thousands of islands.
    // Archives store only coverage. Refuse a new mask if the loader could not rebuild its contour.
    if (next.selections) {
        for (const auto &item : *next.selections) {
            const auto &shape = item.region.shape;
            if (!shape || shape->outline.empty() || shape->outline.front() < 0) continue;
            const auto *old = m_current.findSelection(item.id);
            if (old && old->region.shape == shape) continue;
            std::vector<int32_t> outline;
            if (!traceContours(item.region, outline)) return false;
        }
    }
    // Named masks are project data. Loading an item changes only the live editing clip.
    commit(std::move(next));
    return true;
}

bool DesktopRaster::loadSelection(const std::u16string &id, int mode)
{
    const auto *item = m_current.findSelection(id);
    return item && applySelection(item->region, mode);
}

DirtyRect DesktopRaster::editBounds() const
{
    if (!dirtyRectEmpty(m_current.selection)) return m_current.selection;
    return {0, 0, m_current.width, m_current.height};
}

bool DesktopRaster::setSelection(int x, int y, int width, int height, int mode)
{
    if (painting() || x < 0 || y < 0 || width < 1 || height < 1 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    return applySelection({x, y, width, height}, mode);
}

bool DesktopRaster::selectEllipse(int x, int y, int width, int height, int mode)
{
    if (painting() || x < 0 || y < 0 || width < 1 || height < 1 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    SelectionRegion region(x, y, width, height);
    auto shape = std::make_shared<SelectionShape>();
    shape->bits.resize((width * height + 63) / 64);
    // Pixel-center inclusion. The same integer mask drives both the standalone and Krita painters.
    const int64_t ww = width * width, hh = height * height;
    for (int row = 0; row < height; ++row) {
        const int64_t dy = 2 * row + 1 - height;
        const auto limit = ww * (hh - dy * dy);
        for (int col = 0; col < width; ++col) {
            const int64_t dx = 2 * col + 1 - width;
            if (dx * dx * hh <= limit) shape->include(row * width + col);
        }
    }
    region.shape = std::move(shape);
    return applySelection(region, mode);
}

bool DesktopRaster::selectLasso(std::vector<int32_t> points, int mode)
{
    SelectionRegion region;
    if (painting() || !rasterizeLasso(std::move(points), region)) return false;
    return applySelection(region, mode);
}

bool DesktopRaster::rasterizeLasso(std::vector<int32_t> points, SelectionRegion &region) const
{
    if (points.size() < 6 || points.size() % 2 || points.size() > MaxLassoPoints * 2) return false;
    int left = m_current.width, top = m_current.height, right = 0, bottom = 0;
    const int size = int(points.size());
    for (int i = 0; i < size; i += 2) {
        const int x = points[i], y = points[i + 1];
        if (x < 0 || y < 0 || x > m_current.width || y > m_current.height) return false;
        left = std::min(left, x);
        right = std::max(right, x);
        top = std::min(top, y);
        bottom = std::max(bottom, y);
    }
    region = SelectionRegion(left, top, right - left, bottom - top);
    if (dirtyRectEmpty(region)) return false;
    for (int i = 0; i < size; i += 2) {
        points[i] -= left;
        points[i + 1] -= top;
    }
    auto shape = std::make_shared<SelectionShape>();
    shape->bits.resize((region.w * region.h + 63) / 64);
    // Even-odd fill matches Android's QPainter::drawPolygon. For each pixel row, compute the
    // first covered column after every crossing at y + .5. Pairing handles concave paths and loops.
    std::vector<int> edges;
    edges.reserve(size / 2);
    bool covered = false;
    for (int row = 0; row < region.h; ++row) {
        edges.clear();
        for (int i = 0, j = size - 2; i < size; j = i, i += 2) {
            const int y0 = points[j + 1], y1 = points[i + 1];
            if ((row < y0) == (row < y1)) continue;
            const double x = points[j] + (row + .5 - y0) * (points[i] - points[j]) / (y1 - y0);
            edges.push_back(int(std::ceil(x - .5)));
        }
        std::sort(edges.begin(), edges.end());
        for (size_t i = 1; i < edges.size(); i += 2) {
            for (int col = edges[i - 1]; col < edges[i]; ++col) {
                shape->include(row * region.w + col);
                covered = true;
            }
        }
    }
    if (!covered) return false;
    shape->outline = std::move(points);
    region.shape = std::move(shape);
    return true;
}

bool DesktopRaster::invertSelection()
{
    if (painting() || m_current.layers.empty()) return false;
    SelectionRegion inverse(0, 0, m_current.width, m_current.height);
    // ReverieCore::invertSelection thresholds soft edges. Subtract still uses fractional coverage.
    if (!dirtyRectEmpty(m_current.selection)) {
        const auto inverted = [&](int x, int y) -> uint8_t {
            return m_current.selection.coverage(x, y) > 127 ? 0 : 255;
        };
        if (!buildMask(inverse, 0, 0, m_current.width, m_current.height, inverted)) return false;
    }
    return applySelection(inverse, Replace);
}

bool DesktopRaster::deselect()
{
    if (painting() || m_current.layers.empty()) return false;
    return applySelection({}, Replace);
}

bool DesktopRaster::clearLayer()
{
    if (!editable() || alphaLocked()) return false;
    const auto &layer = m_current.layers[m_current.active];
    const auto &rect = m_current.selection;
    if (dirtyRectEmpty(rect) || (!rect.shape && rect.w == m_current.width && rect.h == m_current.height)) {
        if (layer.maskSelected) return changeMask(m_current.active, NodeAction::ClearMask, 0);
        commitLayer(std::make_shared<Raster>(m_current.width, m_current.height));
    } else {
        auto out = std::make_shared<Raster>(*layer.target());
        if (layer.maskSelected) {
            for (int y = rect.y; y < rect.y + rect.h; ++y) {
                if (!rect.shape) out->fillSpan(rect.x, rect.x + rect.w, y, 0xffffffffu);
                else for (int x = rect.x; x < rect.x + rect.w; ++x) {
                    const auto amount = rect.coverage(x, y);
                    if (amount) out->setPixel(x, y, selectionBlend(out->pixel(x, y), 0xffffffffu, amount));
                }
            }
        } else {
            clearRect(*out, rect);
        }
        commitLayer(std::move(out));
    }
    return true;
}

bool DesktopRaster::copySelectionToNewLayer(bool cut, std::u16string name)
{
    const auto &rect = m_current.selection;
    if (dirtyRectEmpty(rect) || !editable() || alphaLocked() || !canInsertLayer() ||
        name.size() > MaxNameLength) return false;
    const auto &layer = m_current.layers[m_current.active];
    if (layer.maskSelected) return false;
    auto image = std::make_shared<Raster>(m_current.width, m_current.height);
    auto afterCut = cut ? std::make_shared<Raster>(*layer.image) : nullptr;
    bool copied = false;
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = rect.coverage(x, y);
            if (!amount) continue;
            const auto pixel = layer.image->pixel(x, y);
            const auto part = selectionBlend(0, pixel, amount);
            if (!(part >> 24)) continue;
            image->setPixel(x, y, part);
            if (cut) afterCut->setPixel(x, y, selectionBlend(pixel, 0, amount));
            copied = true;
        }
    }
    if (!copied) return false;
    // Insert and (for cuts) change the source atomically, preserving the pre-cut mask on undo.
    insertLayer(std::move(name), std::move(image), true, std::move(afterCut));
    return true;
}

bool DesktopRaster::moveSelection(int dx, int dy, bool copy)
{
    const auto rect = m_current.selection;
    if (!editable() || alphaLocked() || dirtyRectEmpty(rect) ||
        dx < -rect.x || dx > m_current.width - rect.x - rect.w ||
        dy < -rect.y || dy > m_current.height - rect.y - rect.h) return false;
    if (copy && m_current.layers[m_current.active].maskSelected) return false;
    if (!dx && !dy) return true;
    // Always sample the unmodified source, including in the overlapping region.
    const auto &source = *m_current.layers[m_current.active].target();
    auto out = std::make_shared<Raster>(source);
    if (!copy) clearRect(*out, rect);
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = rect.coverage(x, y);
            if (!amount) continue;
            const auto src = selectionBlend(0, source.pixel(x, y), amount);
            if (!(src >> 24)) continue;
            const auto dst = out->pixel(x + dx, y + dy);
            out->setPixel(x + dx, y + dy, over(dst, src, src >> 24));
        }
    }
    auto moved = rect;
    moved.x += dx;
    moved.y += dy;
    commitLayer(std::move(out), &moved);
    return true;
}

bool DesktopRaster::pasteSelection(int x, int y, const Raster &source)
{
    // Validate the overlap before arithmetic on untrusted clipboard offsets.
    if (!editable() || !validDimensions(source.width(), source.height(), 1) ||
        x <= -source.width() || y <= -source.height() || x >= m_current.width || y >= m_current.height) return false;
    const int left = std::max(0, x);
    const int top = std::max(0, y);
    const int right = std::min(x + source.width(), m_current.width);
    const int bottom = std::min(y + source.height(), m_current.height);
    auto out = std::make_shared<Raster>(*m_current.layers[m_current.active].target());
    for (int row = top; row < bottom; ++row) {
        for (int col = left; col < right; ++col) {
            const auto amount = m_current.selection.shape ? m_current.selection.coverage(col, row) : 255;
            if (!amount) continue;
            const auto src = source.pixel(col - x, row - y);
            if (!(src >> 24)) continue;
            const auto dst = out->pixel(col, row);
            const auto color = paintOver(dst, src, PixelAlpha::premultiply(src >> 24, amount));
            if (color != dst) out->setPixel(col, row, color);
        }
    }
    const SelectionRegion pasted{left, top, right - left, bottom - top};
    commitLayer(std::move(out), m_current.selection.shape ? nullptr : &pasted);
    return true;
}
} // namespace reverie::desktop
