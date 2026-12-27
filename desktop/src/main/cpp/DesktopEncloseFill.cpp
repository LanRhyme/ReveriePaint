// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <cmath>

#ifdef REVERIE_KRITA
#include "DesktopKritaInternal.h"
#include <KisEncloseAndFillPainter.h>
#include <KoColor.h>
#include <kis_pixel_selection.h>
#endif

namespace reverie::desktop {
namespace {
using Mask = std::vector<uint8_t>;

#ifdef REVERIE_KRITA
void selectEnclosed(Mask &mask, const std::vector<Pixel> &colors, int w, int h, const EncloseFill &o)
{
    Raster image(w, h);
    auto reference = image.device().pixels;
    reference->writeBytes(reinterpret_cast<const quint8 *>(colors.data()), 0, 0, w, h);
    KisPixelSelectionSP outline = new KisPixelSelection();
    outline->writeBytes(mask.data(), 0, 0, w, h);
    outline->setDirty(QRect(0, 0, w, h));
    KisEncloseAndFillPainter painter(reference, {}, QSize(w, h));
    painter.setWidth(w);
    painter.setHeight(h);
    painter.setUseCompositing(true);
    painter.setOpacitySpread(100);
    painter.setAntiAlias(true);
    painter.setFillThreshold(o.tolerance);
    painter.setSizemod(o.expand);
    painter.setFeather(o.feather);
    painter.setCloseGap(o.closeGap);
    painter.setRegionSelectionMethod(static_cast<KisEncloseAndFillPainter::RegionSelectionMethod>(o.method));
    painter.setRegionSelectionColor(KoColor(QColor::fromRgba(o.regionColor), reference->colorSpace()));
    painter.setRegionSelectionIncludeContourRegions(o.includeContour);
    KisPixelSelectionSP result = new KisPixelSelection();
    painter.createEncloseAndFillSelection(result, outline, reference, {});
    result->readBytes(mask.data(), 0, 0, w, h);
}
#else
// Krita grows and shrinks an enclosure with a circular kernel. For a binary mask only the
// nearest matching column in each row can contribute, so we need no per-pixel kernel storage.
void resizeMask(Mask &mask, int w, int h, int expand)
{
    const int radius = std::abs(expand);
    const uint8_t target = expand > 0 ? 255 : 0;
    Mask distance(mask.size());
    for (int row = 0; row < w * h; row += w) {
        int last = -255;
        for (int x = 0; x < w; ++x) {
            if (mask[row + x] == target) last = x;
            distance[row + x] = uint8_t(std::min(x - last, 255));
        }
        last = w + 255;
        for (int x = w - 1; x >= 0; --x) {
            if (mask[row + x] == target) last = x;
            distance[row + x] = uint8_t(std::min<int>(distance[row + x], last - x));
        }
    }
    for (int dy = -radius; dy <= radius; ++dy) {
        const double edge = std::max(0., std::abs(dy) - .5);
        const int width = int(std::round(std::sqrt(radius * radius - edge * edge)));
        for (int y = std::max(0, -dy); y < std::min(h, h - dy); ++y) {
            const int row = y * w, other = (y + dy) * w;
            for (int x = 0; x < w; ++x) {
                if (distance[other + x] <= width) mask[row + x] = target;
            }
        }
    }
}

// Separable Gaussian with an 8-bit intermediate, matching the two device writes on Android.
void blurMask(Mask &mask, int w, int h, int radius)
{
    std::vector<double> kernel(radius + 1);
    double sum = 0;
    for (int i = 0; i <= radius; ++i) {
        kernel[i] = std::exp(-.5 * i * i / (radius * radius));
        sum += (i ? 2 : 1) * kernel[i];
    }
    Mask out(mask.size());
    const auto pass = [&](int rows, int length, int across, int step) {
        for (int j = 0; j < rows; ++j) {
            for (int i = 0; i < length; ++i) {
                const int at = j * across + i * step;
                double weighted = mask[at] * kernel[0];
                for (int k = 1; k <= radius; ++k) {
                    if (i >= k) weighted += mask[at - k * step] * kernel[k];
                    if (i + k < length) weighted += mask[at + k * step] * kernel[k];
                }
                out[at] = uint8_t(std::round(weighted / sum));
            }
        }
        mask.swap(out);
    };
    pass(h, w, w, 1);
    pass(w, h, 1, w);
}

// Find short open passages between two ends of the same line. Only block the contour flood,
// never replace source pixels or remove a narrow line from an already enclosed island.
void markGaps(Mask &gaps, const std::vector<Pixel> &colors, int w, int h, const EncloseFill &o)
{
    const auto same = [&](int a, int b) { return matchesFillColor(colors[a], colors[b], o.tolerance); };
    const auto scan = [&](int rows, int length, int across, int step) {
        for (int j = 1; j + 1 < rows; ++j) {
            const int row = j * across;
            int start = 0;
            for (int i = 1; i < length; ++i) {
                const int at = row + i * step;
                if (same(at, row + start * step)) continue;
                if (start && i - start <= o.closeGap && same(at, row + (start - 1) * step)) {
                    for (int k = start; k < i; ++k) {
                        const int p = row + k * step;
                        if (same(p, p - across) && same(p, p + across)) gaps[p] |= step == 1 ? 1 : 2;
                    }
                }
                start = i;
            }
        }
    };
    scan(h, w, w, 1);
    scan(w, h, 1, w);
}

void selectEnclosed(Mask &mask, const std::vector<Pixel> &colors, int w, int h, const EncloseFill &o)
{
    if (!o.includeContour) {
        Mask gaps;
        if (o.closeGap) {
            gaps.resize(mask.size());
            markGaps(gaps, colors, w, h, o);
        }
        // Mark boundary pixels before flooding. An erased neighbour is not a new contour.
        constexpr uint8_t boundary = 1, reached = 2;
        for (int i = 0; i < w * h; ++i) {
            if (!mask[i]) continue;
            if (i < w || i >= w * (h - 1) || i % w == 0 || i % w == w - 1 ||
                !mask[i - 1] || !mask[i + 1] || !mask[i - w] || !mask[i + w]) mask[i] = boundary;
        }
        std::vector<int> pending;
        for (int start = 0; start < w * h; ++start) {
            if (mask[start] != boundary) continue;
            const Pixel seed = colors[start];
            const auto visit = [&](int p) {
                if (!mask[p] || mask[p] == reached || (mask[p] != boundary && !gaps.empty() && gaps[p])) return;
                if (!matchesFillColor(seed, colors[p], o.tolerance)) return;
                mask[p] = reached;
                pending.push_back(p);
            };
            visit(start);
            while (!pending.empty()) {
                const int p = pending.back();
                pending.pop_back();
                if (p % w) visit(p - 1);
                if (p % w != w - 1) visit(p + 1);
                if (p >= w) visit(p - w);
                if (p + w < w * h) visit(p + w);
            }
        }
        // The contour flood covers the opening and the first pixel on its far side before
        // stopping. Keep the reached set frozen: adjacent gaps cannot extend each other.
        if (!gaps.empty()) {
            for (int p = 0; p < w * h; ++p) {
                if (!gaps[p] || mask[p] != 255) continue;
                const auto cross = [&](int step) {
                    if (mask[p - step] != reached) return;
                    mask[p] = 0;
                    if (mask[p + step] == 255) mask[p + step] = 0;
                };
                if (gaps[p] & 1) {
                    cross(w);
                    cross(-w);
                }
                if (gaps[p] & 2) {
                    cross(1);
                    cross(-1);
                }
            }
        }
        for (auto &value : mask) if (value == reached) value = 0;
    }
    for (int i = 0; i < w * h; ++i) {
        if (!mask[i] || !o.method) continue;
        const Pixel color = o.method == 2 ? 0 : o.regionColor;
        if (matchesFillColor(color, colors[i], o.tolerance) == (o.method == 4)) mask[i] = 0;
    }
    if (o.expand) resizeMask(mask, w, h, o.expand);
    if (o.feather) blurMask(mask, w, h, o.feather);
    else softenBoundary(mask, w, h);
}
#endif
} // namespace

bool DesktopRaster::encloseAndFill(std::vector<int32_t> points, const EncloseFill &o)
{
    if (!editable() || m_selectionPreview || (o.erase && alphaLocked()) || o.tolerance < 1 || o.tolerance > 100 ||
        o.sampleLayers < 0 || o.sampleLayers > 2 || o.expand < -16 || o.expand > 32 ||
        o.feather < 0 || o.feather > 32 || o.closeGap < 0 || o.closeGap > 32 ||
        (o.method != 0 && o.method != 1 && o.method != 2 && o.method != 4)) return false;
    SelectionRegion outline;
    if (!rasterizeLasso(std::move(points), outline)) return false;
    const int margin = std::max(0, o.expand) + o.feather + 4;
    const int left = std::max(0, outline.x - margin), top = std::max(0, outline.y - margin);
    const int w = std::min(m_current.width, outline.x + outline.w + margin) - left;
    const int h = std::min(m_current.height, outline.y + outline.h + margin) - top;
    const auto &layer = m_current.layers[m_current.active];
    std::vector<Pixel> colors(w * h);
    if (o.sampleLayers == 1) {
        // Android samples visible ink above the paper. Include the halo of any spatial filter.
        const int halo = m_current.filterMargin;
        const int x = std::max(0, left - halo), y = std::max(0, top - halo);
        const int width = std::min(m_current.width, left + w + halo) - x;
        const int height = std::min(m_current.height, top + h + halo) - y;
        projectArea(m_current, 0, {x, y, width, height}, true);
        for (int j = 0; j < h; ++j) {
            const auto *row = m_filterArea.pixels.data() + (top + j - y) * width + left - x;
            std::copy_n(row, w, colors.data() + j * w);
        }
        m_filterArea = {};
    } else {
        const auto *plane = sampleLayer(o.sampleLayers);
        if (!plane) return false;
        const bool mask = !o.sampleLayers && layer.maskSelected;
        for (int j = 0; j < h; ++j) {
            for (int i = 0; i < w; ++i) {
                const Pixel p = plane->pixel(left + i, top + j);
                colors[j * w + i] = mask ? 0xff000000u | (Layer::coverage(p) * 0x010101u) : p;
            }
        }
    }

    Mask mask(w * h);
    for (int y = outline.y; y < outline.y + outline.h; ++y) {
        for (int x = outline.x; x < outline.x + outline.w; ++x) {
            mask[(y - top) * w + x - left] = outline.coverage(x, y);
        }
    }
    selectEnclosed(mask, colors, w, h, o);
    const auto &base = *layer.target();
    auto result = std::make_shared<Raster>(base);
    for (int j = 0; j < h; ++j) {
        for (int i = 0; i < w; ++i) {
            const int x = left + i, y = top + j;
            const auto coverage = std::min(mask[j * w + i], m_current.selection.coverage(x, y));
            const auto alpha = PixelAlpha::premultiply(o.ink >> 24, coverage);
            if (!alpha) continue;
            const Pixel before = base.pixel(x, y);
            const Pixel after = o.erase ? selectionBlend(before, 0, alpha) : paintOver(before, o.ink, alpha);
            if (before != after) result->setPixel(x, y, after);
        }
    }
    commitLayer(std::move(result));
    return true;
}
} // namespace reverie::desktop
