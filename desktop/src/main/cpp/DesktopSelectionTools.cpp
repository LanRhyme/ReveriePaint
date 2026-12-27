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
    if (std::any_of(pixels->begin(), pixels->end(), [](uint8_t a) { return a != 0; }) &&
        !added.assignMask(0, 0, w, h, pixels->data())) return false;
    auto result = base.original;
    if (!result.merge(added, base.mode)) return false;
    base.result = std::move(result);
    return true;
}

// The global tool compares straight RGBA Euclidean distance. The wand uses Android's
// ReverieCoreColorSpaceHook RGB8 luminosity weights and a 0..100 alpha-aware threshold.
bool matches(Pixel seed, Pixel pixel, int tolerance, bool similar)
{
    if (seed == pixel || !((seed | pixel) >> 24)) return true;
    const auto diff = [&](int shift) {
        const int channel = int((seed >> shift) & 255) - int((pixel >> shift) & 255);
        return channel * channel;
    };
    const int a = diff(24), r = diff(16), g = diff(8), b = diff(0);
    if (similar) return r + g + b + a <= tolerance * tolerance;
    const double rgb = (seed >> 24) && (pixel >> 24) ? .299 * r + .587 * g + .114 * b : 0;
    // Compare the squared cut-off of round(distance * 100 / 255) <= tolerance.
    const double limit = (tolerance + .5) * 2.55;
    return tolerance >= 100 || rgb + a < limit * limit;
}

#ifdef REVERIE_KRITA
bool contiguous(Mask &mask, int w, int h, int x, int y, int gap)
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
    painter.setUseCompositing(true);
    const auto selected = painter.createFloodSelection(x, y, source, KisPaintDeviceSP());
    if (!selected) return false;
    selected->readBytes(mask.data(), 0, 0, w, h);
    return true;
}
#else
bool contiguous(Mask &mask, int w, int h, int x, int y, int gap)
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
    return true;
}
#endif
} // namespace

void DesktopRaster::resetSelectionModifiers()
{
    m_selectionPreview.reset();
    m_selectionBase = {};
}

bool DesktopRaster::applySelectionModifiers(int expand, int smooth, int blur)
{
    if (painting() || m_selectionPreview || m_current.layers.empty()) return false;
    const auto &current = m_current.selection;
    const int w = m_current.width, h = m_current.height;
    const auto &last = m_selectionBase.result;
    if (m_selectionBase.raw.empty() || last.shape != current.shape || last.x != current.x ||
        last.y != current.y || last.w != current.w || last.h != current.h) {
        if (dirtyRectEmpty(current)) return true;
        SelectionBaseline fresh;
        fresh.fromLive = true;
        fresh.original = current;
        fresh.raw.resize(w * h);
        for (int y = current.y; y < current.y + current.h; ++y) {
            for (int x = current.x; x < current.x + current.w; ++x) fresh.raw[y * w + x] = current.coverage(x, y);
        }
        if (!modify(fresh, w, h, expand, smooth, blur)) return false;
        m_selectionBase = std::move(fresh);
    } else if (!modify(m_selectionBase, w, h, expand, smooth, blur)) return false;
    m_current.selection = m_selectionBase.result;
    return true;
}

bool DesktopRaster::colorSelection(ColorSelection options, bool preview)
{
    const auto &o = options;
    if (painting() || !inside(o.x, o.y) || !hasLayer(m_current.active) ||
        o.sampleLayers < 0 || o.sampleLayers > 1 || o.mode < 0 || o.mode > 3 ||
        o.tolerance < 0 || o.tolerance > 255 || o.closeGap < 0 || o.closeGap > 32) return false;
    const auto &layer = m_current.layers[m_current.active];
    const bool merged = o.sampleLayers == 1;
    const auto *target = layer.target().get();
    // Groups and adjustments own transparent placeholder planes, not sampleable image content.
    if (!merged && (!target || layer.kind == LayerKind::Group || layer.kind == LayerKind::Adjustment)) return false;
    const int w = m_current.width, h = m_current.height;
    const auto *composite = merged ? render() : nullptr;
    const Pixel seed = merged ? composite[o.y * w + o.x] : target->pixel(o.x, o.y);
    const int tolerance = o.similar ? o.tolerance : std::clamp(o.tolerance, 1, 100);
    SelectionBaseline base;
    base.raw.resize(w * h);
    base.original = m_current.selection;
    base.mode = o.mode;
    Pixel row[MaxSide];
    for (int y = 0; y < h; ++y) {
        if (!merged) target->readRow(y, row);
        const auto *pixels = merged ? composite + y * w : row;
        for (int x = 0; x < w; ++x) {
            base.raw[y * w + x] = matches(seed, pixels[x], tolerance, o.similar) ? 255 : 0;
        }
    }
    if (!o.similar && !contiguous(base.raw, w, h, o.x, o.y, o.closeGap)) return false;
    if (!modify(base, w, h, o.expand, o.smooth, o.feather)) return false;
    if (preview) {
        m_selectionPreview = std::make_unique<SelectionPreview>(
            SelectionPreview{o, std::move(base), m_current.active, layer.maskSelected});
    } else {
        m_selectionPreview.reset();
        m_current.selection = base.result;
        m_selectionBase = std::move(base);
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
    m_selectionBase = std::move(m_selectionPreview->baseline);
    m_current.selection = m_selectionBase.result;
    m_selectionPreview.reset();
    return true;
}

bool DesktopRaster::cancelSelectionPreview()
{
    if (!m_selectionPreview) return false;
    m_selectionPreview.reset();
    return true;
}
} // namespace reverie::desktop
