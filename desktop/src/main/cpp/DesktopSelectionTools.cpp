// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#ifdef REVERIE_KRITA
#include <kis_paint_device.h>
#include <kis_fill_painter.h>
#include <kis_pixel_selection.h>
#endif

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
using Mask = std::vector<uint8_t>;

// Android's circular morphology uses the 3-4 chamfer distance. The maximum radius is 64,
// so distances beyond 192 can saturate instead of allocating a 32-bit full-canvas image.
void morphology(Mask &mask, int w, int h, int radius, bool grow)
{
    Mask distance(mask.size());
    for (size_t i = 0; i < mask.size(); ++i) distance[i] = (mask[i] != 0) == grow ? 0 : 255;
    const auto pass = [&](int step) {
        for (int j = 0; j < h; ++j) {
            const int y = step > 0 ? j : h - j - 1;
            for (int i = 0; i < w; ++i) {
                const int x = step > 0 ? i : w - i - 1;
                const int at = y * w + x;
                int d = distance[at];
                if (!d) continue;
                if (i) d = std::min(d, distance[at - step] + 3);
                if (j) {
                    const int row = at - step * w;
                    d = std::min(d, distance[row] + 3);
                    if (x) d = std::min(d, distance[row - 1] + 4);
                    if (x + 1 < w) d = std::min(d, distance[row + 1] + 4);
                }
                distance[at] = uint8_t(d);
            }
        }
    };
    pass(1);
    pass(-1);
    for (size_t i = 0; i < mask.size(); ++i) mask[i] = (distance[i] <= 3 * radius) == grow ? 255 : 0;
}

// The separable uniform kernel in ReverieCoreInternal.h normalizes by the visible span along
// both axes. Keep integer column sums and round only once after calculating each complete box.
void feather(Mask &mask, int w, int h, int radius)
{
    Mask out(mask.size());
    std::vector<int> columns(w), prefix(w + 1);
    const auto add = [&](int row, int sign) {
        for (int x = 0; x < w; ++x) columns[x] += sign * mask[row * w + x];
    };
    for (int y = 0; y < std::min(radius, h); ++y) add(y, 1);
    for (int y = 0; y < h; ++y) {
        if (y + radius < h) add(y + radius, 1);
        if (y > radius) add(y - radius - 1, -1);
        const int rows = std::min(h, y + radius + 1) - std::max(0, y - radius);
        for (int x = 0; x < w; ++x) prefix[x + 1] = prefix[x] + columns[x];
        for (int x = 0; x < w; ++x) {
            const int left = std::max(0, x - radius), right = std::min(w, x + radius + 1);
            const int count = rows * (right - left);
            out[y * w + x] = uint8_t((prefix[right] - prefix[left] + count / 2) / count);
        }
    }
    mask.swap(out);
}

Mask liveCoverage(const SelectionRegion &region, int w, int h)
{
    Mask pixels(w * h);
    for (int y = region.y; y < region.y + region.h; ++y) {
        for (int x = region.x; x < region.x + region.w; ++x) pixels[y * w + x] = region.coverage(x, y);
    }
    return pixels;
}

// A successful contraction can remove the last pixel. Invalid contours must still reject the edit.
bool readCoverage(SelectionRegion &result, const Mask &pixels, int w, int h)
{
    return std::none_of(pixels.begin(), pixels.end(), [](uint8_t a) { return a != 0; }) ||
           result.assignMask(0, 0, w, h, pixels.data());
}

bool modify(SelectionBaseline &base, int w, int h, int expand, int smooth, int blur)
{
    if (expand < -64 || expand > 64 || smooth < 0 || smooth > 32 || blur < 0 || blur > 64) return false;
    if (!expand && !smooth && !blur && base.fromLive) {
        base.result = base.original;
        return true;
    }
    SelectionRegion added;
    Mask work;
    const Mask *pixels = &base.raw;
    if (expand || smooth || blur) {
        work = base.raw;
        if (expand) morphology(work, w, h, std::abs(expand), expand > 0);
        if (smooth) {
            morphology(work, w, h, smooth, false);
            morphology(work, w, h, smooth, true);
        }
        if (blur) feather(work, w, h, blur);
        pixels = &work;
    }
    if (!readCoverage(added, *pixels, w, h)) return false;
    auto result = base.original;
    if (!result.merge(added, base.mode)) return false;
    base.result = std::move(result);
    return true;
}

// The global tool compares straight RGBA Euclidean distance. The wand uses Android's
// ReverieCoreColorSpaceHook RGB8 luminosity weights and a 0..100 alpha-aware threshold.
uint8_t candidate(Pixel seed, Pixel pixel, int tolerance, bool similar, bool thresholds)
{
    if (seed == pixel || !((seed | pixel) >> 24)) return thresholds ? 0 : 255;
    const auto diff = [&](int shift) {
        const int channel = int((seed >> shift) & 255) - int((pixel >> shift) & 255);
        return channel * channel;
    };
    const int a = diff(24), r = diff(16), g = diff(8), b = diff(0);
    if (similar) return r + g + b + a <= tolerance * tolerance ? 255 : 0;
    const double rgb = (seed >> 24) && (pixel >> 24) ? .299 * r + .587 * g + .114 * b : 0;
    if (thresholds) return uint8_t(std::min(100., std::round(std::sqrt(rgb + a) * 100 / 255)));
    // Compare the squared cut-off of round(distance * 100 / 255) <= tolerance.
    const double limit = (tolerance + .5) * 2.55;
    return tolerance >= 100 || rgb + a < limit * limit ? 255 : 0;
}

#ifdef REVERIE_KRITA
bool contiguous(Mask &mask, int w, int h, int x, int y, int gap, int expand, int blur)
{
    // Supply the same thresholded candidates on both backends. This keeps the Android
    // RGB8 difference semantics without changing Krita's global color-space implementation.
    KisPaintDeviceSP source = new KisPixelSelection();
    source->writeBytes(mask.data(), 0, 0, w, h);
    KisFillPainter painter(source);
    painter.setWidth(w);
    painter.setHeight(h);
    painter.setFillThreshold(1);
    painter.setOpacitySpread(100);
    painter.setAntiAlias(true);
    painter.setCloseGap(gap);
    painter.setSizemod(expand);
    painter.setFeather(blur);
    painter.setUseCompositing(true);
    const auto selected = painter.createFloodSelection(x, y, source, KisPaintDeviceSP());
    if (!selected) return false;
    selected->readBytes(mask.data(), 0, 0, w, h);
    return true;
}
#else
} // namespace

bool matchesFillColor(Pixel a, Pixel b, int tolerance)
{
    return candidate(a, b, tolerance, false, false) != 0;
}

// Binary-mask specialization of Krita's KisAntiAliasSelectionFilter (kis_selection_filters.cpp).
// At an edge the two pixels are 0 and 255. A span ends exactly when its two sides agree,
// and only a one-pixel step toward the other side should receive fractional coverage.
void softenBoundary(Mask &mask, int w, int h)
{
    Mask source = mask;
    const auto at = [&](int x, int y) -> int {
        return x >= 0 && x < w && y >= 0 && y < h ? source[y * w + x] : 0;
    };
    const auto smooth = [](int a, int b, int c) { return (a >> 2) + (b >> 1) + (c >> 2); };
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const int p = at(x, y), n = at(x, y - 1), s = at(x, y + 1);
            const int l = at(x - 1, y), r = at(x + 1, y);
            if (n == p && s == p && l == p && r == p) continue;
            const int nw = at(x - 1, y - 1), ne = at(x + 1, y - 1);
            const int sw = at(x - 1, y + 1), se = at(x + 1, y + 1);
            const int row = smooth(l, p, r), col = smooth(n, p, s);
            const int top = std::abs(row - smooth(nw, n, ne)), bottom = std::abs(row - smooth(sw, s, se));
            const int left = std::abs(col - smooth(nw, l, sw)), right = std::abs(col - smooth(ne, r, se));
            if (std::max({top, bottom, left, right}) < 4) continue;
            const bool horizontal = std::max(top, bottom) > std::max(left, right);
            const int dx = horizontal ? 0 : (left > right ? -1 : 1);
            const int dy = horizontal ? (top > bottom ? -1 : 1) : 0;
            if (at(x + dx, y + dy) == p) continue;
            struct End { int distance; bool step; };
            const auto end = [&](int sign) {
                for (int d = 1; d <= 40; d += d < 20 ? 1 : 2) {
                    const int u = x + (horizontal ? d * sign : 0);
                    const int v = y + (horizontal ? 0 : d * sign);
                    const int a = at(u, v);
                    if (a == at(u + dx, v + dy)) return End{d, a != p && at(u - dx, v - dy) == p};
                }
                return End{40, false};
            };
            const auto a = end(-1), b = end(1);
            const auto nearest = a.distance < b.distance ? a : b;
            if (!nearest.step) continue;
            const int weight = 128 + nearest.distance * 256 / (a.distance + b.distance);
            mask[y * w + x] = uint8_t((255 * (p ? weight : 256 - weight)) >> 8);
        }
    }
}

namespace {
bool contiguous(Mask &mask, int w, int h, int x, int y, int gap, int expand, int blur)
{
    // A bounded run between two line ends is a gap if it also has an open passage across it.
    // Keep these barriers distinct from the original line art until both passes have finished.
    constexpr uint8_t barrier = 1, reached = 2;
    auto close = [&](int count, int length, int across, int step) {
        for (int j = 0; j < count; ++j) {
            int last = -1;
            for (int i = 0; i < length; ++i) {
                if (mask[j * across + i * step]) continue;
                if (last >= 0 && i - last - 1 <= gap) {
                    for (int k = last + 1; k < i; ++k) {
                        const int at = j * across + k * step;
                        if (j > 0 && j + 1 < count && mask[at - across] && mask[at + across]) mask[at] = barrier;
                    }
                }
                last = i;
            }
        }
    };
    if (gap) {
        close(h, w, w, 1);
        close(w, h, 1, w);
    }
    // Flood horizontal runs, queuing one entry per run instead of every pixel of a large area.
    struct Span { int row, left, right; };
    std::vector<Span> stack;
    const bool passGaps = mask[y * w + x] == barrier;
    const auto available = [&](int at) { return mask[at] == 255 || (passGaps && mask[at] == barrier); };
    const auto visit = [&](int row, int col) {
        int l = col, r = col;
        while (l && available(row + l - 1)) --l;
        while (r + 1 < w && available(row + r + 1)) ++r;
        std::fill(mask.begin() + row + l, mask.begin() + row + r + 1, reached);
        stack.push_back({row, l, r});
        return r;
    };
    visit(y * w, x);
    while (!stack.empty()) {
        const auto span = stack.back();
        stack.pop_back();
        for (int row : {span.row - w, span.row + w}) {
            if (row < 0 || row >= w * h) continue;
            for (int i = span.left; i <= span.right; ++i) {
                if (available(row + i)) i = visit(row, i);
            }
        }
    }
    for (auto &pixel : mask) pixel = pixel == reached ? 255 : 0;
    if (expand) morphology(mask, w, h, std::abs(expand), expand > 0);
    if (blur) feather(mask, w, h, blur);
    else softenBoundary(mask, w, h);
    return true;
}
#endif
} // namespace

bool floodCoverage(Mask &mask, int w, int h, const ColorSelection &seed)
{
    return contiguous(mask, w, h, seed.x, seed.y, seed.closeGap, seed.expand, seed.feather);
}

void DesktopRaster::resetSelectionModifiers()
{
    m_selectionPreview.reset();
    m_selectionBase = {};
}

bool DesktopRaster::adjustSelection(int expand, int smooth, int blur)
{
    if (painting() || m_selectionPreview || dirtyRectEmpty(m_current.selection) ||
        (expand != 0) + (smooth != 0) + (blur != 0) != 1 ||
        expand < -64 || expand > 64 || smooth < 0 || smooth > 32 || blur < 0 || blur > 32) return false;
    const int w = m_current.width, h = m_current.height;
    auto work = liveCoverage(m_current.selection, w, h);
    if (expand) morphology(work, w, h, std::abs(expand), expand > 0);
    else if (blur) feather(work, w, h, blur);
    else {
        // Android's standalone smoothSelectionEdges opens then closes. The panel only opens.
        morphology(work, w, h, smooth, false);
        morphology(work, w, h, smooth, true);
        morphology(work, w, h, smooth, true);
        morphology(work, w, h, smooth, false);
    }
    SelectionRegion next;
    if (!readCoverage(next, work, w, h)) return false;
    commitSelection(std::move(next));
    return true;
}

bool DesktopRaster::applySelectionModifiers(int expand, int smooth, int blur)
{
    if (painting() || m_selectionPreview || m_current.layers.empty()) return false;
    const auto &current = m_current.selection;
    const int w = m_current.width, h = m_current.height;
    if (!current.modifierKey || current.modifierKey != m_selectionBase.result.modifierKey) {
        if (dirtyRectEmpty(current)) return true;
        SelectionBaseline fresh;
        fresh.fromLive = true;
        fresh.original = current;
        fresh.raw = liveCoverage(current, w, h);
        if (!modify(fresh, w, h, expand, smooth, blur)) return false;
        commitSelection(fresh.result, &fresh);
    } else {
        if (!modify(m_selectionBase, w, h, expand, smooth, blur)) return false;
        commitSelection(m_selectionBase.result, &m_selectionBase);
    }
    return true;
}

bool DesktopRaster::colorCandidates(const ColorSelection &o, Mask &mask, bool thresholds)
{
    if (painting() || (thresholds && o.similar) || !inside(o.x, o.y) || !hasLayer(m_current.active) ||
        o.tolerance < 0 || o.tolerance > 255 || o.closeGap < 0 || o.closeGap > 32) return false;
    const bool merged = o.sampleLayers == 1;
    const auto *target = sampleLayer(o.sampleLayers);
    if (!merged && !target) return false;
    const int w = m_current.width, h = m_current.height;
    const auto *composite = merged ? render() : nullptr;
    const bool maskPlane = o.sampleLayers == 0 && m_current.layers[m_current.active].maskSelected;
    const auto sample = [maskPlane](Pixel p) {
        return maskPlane ? 0xff000000u | (Layer::coverage(p) * 0x010101u) : p;
    };
    const Pixel seed = sample(merged ? composite[o.y * w + o.x] : target->pixel(o.x, o.y));
    const int tolerance = o.similar ? o.tolerance : std::clamp(o.tolerance, 1, 100);
    mask.resize(w * h);
    Pixel row[MaxSide];
    for (int y = 0; y < h; ++y) {
        if (!merged) target->readRow(y, row);
        const auto *pixels = merged ? composite + y * w : row;
        for (int x = 0; x < w; ++x) {
            mask[y * w + x] = candidate(seed, sample(pixels[x]), tolerance, o.similar, thresholds);
        }
    }
    return true;
}

bool DesktopRaster::colorSelection(ColorSelection options, bool preview)
{
    const auto &o = options;
    SelectionBaseline base;
    if (o.mode < 0 || o.mode > 3 || !colorCandidates(o, base.raw)) return false;
    const auto &layer = m_current.layers[m_current.active];
    const int w = m_current.width, h = m_current.height;
    base.original = m_current.selection;
    base.mode = o.mode;
    if (!o.similar && !contiguous(base.raw, w, h, o.x, o.y, o.closeGap, 0, 0)) return false;
    if (!modify(base, w, h, o.expand, o.smooth, o.feather)) return false;
    if (preview) {
        m_selectionPreview = std::make_unique<SelectionPreview>(
            SelectionPreview{o, std::move(base), m_current.active, layer.maskSelected});
        m_transformSelection = {};
    } else {
        commitSelection(base.result, &base);
    }
    return true;
}

bool DesktopRaster::previewValid() const
{
    if (!m_selectionPreview || painting() || m_selectionPreview->layer != m_current.active) return false;
    return hasLayer(m_current.active) && m_selectionPreview->mask == m_current.layers[m_current.active].maskSelected;
}

const SelectionRegion &DesktopRaster::displayedSelection() const
{
    // No temporary mask enters painting, project snapshots or history until commit.
    return previewValid() ? m_selectionPreview->baseline.result : m_current.selection;
}

// The stripe shader needs inverse coverage, not the binary boundary used by marching ants.
// Match Android's SelectionOverlayPolicy. Work is bounded even on the largest allowed canvas.
bool DesktopRaster::renderSelectionMask(uint8_t *pixels, int width, int height, int capacity) const
{
    constexpr int maxOverlayPixels = 2'100'000;
    if (!pixels || width <= 0 || height <= 0 || width > m_current.width || height > m_current.height ||
        width > maxOverlayPixels / height || capacity < width * height) return false;
    const auto &region = displayedSelection();
    if (!region.shape || region.shape->alpha.empty()) return false;
    const double stepX = double(m_current.width) / width;
    const double stepY = double(m_current.height) / height;
    bool any = false;
    for (int y = 0; y < height; ++y) {
        const int row = int(y * stepY);
        auto *out = pixels + y * width;
        for (int x = 0; x < width; ++x) {
            const auto coverage = region.coverage(int(x * stepX), row);
            any |= coverage != 0;
            out[x] = uint8_t(255 - coverage);
        }
    }
    // A very narrow selection can fall between samples. Keep its exact vector outline in that case.
    return any;
}

bool DesktopRaster::updateSelectionPreview(int tolerance)
{
    if (!previewValid()) return false;
    auto options = m_selectionPreview->options;
    if (options.tolerance == tolerance) return true;
    options.tolerance = tolerance;
    return colorSelection(options, true);
}

bool DesktopRaster::commitSelectionPreview()
{
    if (!previewValid()) return false;
    auto &base = m_selectionPreview->baseline;
    commitSelection(base.result, &base);
    return true;
}

bool DesktopRaster::cancelSelectionPreview()
{
    if (!m_selectionPreview) return false;
    resetSelectionModifiers();
    return true;
}
} // namespace reverie::desktop
