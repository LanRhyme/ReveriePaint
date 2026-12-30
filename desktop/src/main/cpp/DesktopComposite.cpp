// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "PixelAlpha.h"

#include <algorithm>
#include <stdexcept>

namespace reverie::desktop {
namespace {

// Separable sRGB modes shared by Krita and OpenRaster. Keep the denominator
// of 255 until after compositing, particularly for nearly transparent layers.
unsigned channelBlend(unsigned dst, unsigned src, BlendMode mode)
{
    switch (mode) {
    case BlendMode::Darken: return 255 * std::min(dst, src);
    case BlendMode::Multiply: return dst * src;
    case BlendMode::Lighten: return 255 * std::max(dst, src);
    case BlendMode::Screen: return 255 * 255 - (255 - dst) * (255 - src);
    case BlendMode::Overlay:
    case BlendMode::HardLight:
        return (mode == BlendMode::Overlay ? dst : src) < 128
            ? 2 * dst * src : 255 * 255 - 2 * (255 - dst) * (255 - src);
    case BlendMode::Difference: return 255 * (std::max(dst, src) - std::min(dst, src));
    case BlendMode::Exclusion: return dst * (255 - src) + src * (255 - dst);
    default: return src * 255;
    }
}

struct BoxSum {
    uint64_t red = 0, green = 0, blue = 0, alpha = 0;

    void add(Pixel color, int dx, int dy)
    {
        const uint64_t a = uint64_t(color >> 24) * dx * dy;
        alpha += a;
        blue += a * (color & 255);
        green += a * ((color >> 8) & 255);
        red += a * ((color >> 16) & 255);
    }

    Pixel straight(uint64_t area) const
    {
        const auto a = (alpha + area / 2) / area;
        if (!a) return 0;
        const auto channel = [&](uint64_t value) { return (value + alpha / 2) / alpha; };
        return Pixel(a << 24 | channel(red) << 16 | channel(green) << 8 | channel(blue));
    }

    void premultiplied(uint64_t area, uint8_t *out) const
    {
        const uint64_t denominator = area * 255;
        out[0] = uint8_t((blue + denominator / 2) / denominator);
        out[1] = uint8_t((green + denominator / 2) / denominator);
        out[2] = uint8_t((red + denominator / 2) / denominator);
        out[3] = uint8_t((alpha + area / 2) / area);
    }
};

// Compose before reducing to keep partial coverage and nonlinear blend modes
// consistent with the full-size frame. Associated channels exclude hidden RGB.
template<class Compose>
BoxSum sample(const Raster &image, const Raster *base, int x, int y, int width, int height, Compose compose)
{
    const int left = x * image.width();
    const int top = y * image.height();
    const int right = left + image.width();
    const int bottom = top + image.height();
    const int xEnd = (right + width - 1) / width;
    const int yEnd = (bottom + height - 1) / height;
    BoxSum result;
    for (int row = top / height; row < yEnd; ++row) {
        const int dy = std::min(bottom, (row + 1) * height) - std::max(top, row * height);
        for (int col = left / width; col < xEnd;) {
            const int end = std::min(xEnd, col + Raster::Side - col % Raster::Side);
            const auto *pixels = image.span(col, row);
            const auto *under = base ? base->span(col, row) : nullptr;
            if (pixels || under) {
                for (int i = col; i < end; ++i) {
                    const int dx = std::min(right, (i + 1) * width) - std::max(left, i * width);
                    const Pixel color = compose(pixels ? pixels[i - col] : 0, under ? under[i - col] : 0);
                    result.add(color, dx, dy);
                }
            }
            col = end;
        }
    }
    return result;
}

} // namespace

Pixel DesktopRaster::blend(Pixel dst, Pixel src, unsigned alpha, BlendMode mode)
{
    // Straight alpha source-over: only the overlapping coverage sees the blend
    // function. Source-only and destination-only regions keep their true colors.
    const unsigned base = dst >> 24;
    if (!base || !alpha) return over(dst, src, alpha);
    const unsigned sourceOnly = alpha * (255 - base);
    const unsigned destOnly = base * (255 - alpha);
    const unsigned overlap = base * alpha;
    const unsigned total = sourceOnly + destOnly + overlap;
    const unsigned denominator = total * 255;
    const auto channel = [=](int shift) {
        const unsigned s = (src >> shift) & 255;
        const unsigned d = (dst >> shift) & 255;
        // The numerator is bounded by 255^4, including a half-unit rounding
        // bias the sum remains below UINT32_MAX.
        const unsigned numerator = (s * sourceOnly + d * destOnly) * 255 + channelBlend(d, s, mode) * overlap;
        return ((numerator + denominator / 2) / denominator) << shift;
    };
    return (((total + 127) / 255) << 24) | channel(16) | channel(8) | channel(0);
}

Pixel DesktopRaster::paintOver(Pixel dst, Pixel src, unsigned alpha) const
{
    if (!alphaLocked()) return over(dst, src, alpha);
    if (!(dst >> 24)) return dst;
    const auto color = over(dst | 0xff000000u, src, alpha);
    return (dst & 0xff000000u) | (color & 0xffffffu);
}

bool FrameView::valid(const Document &doc) const
{
    if (timeline()) {
        // -1 only shows explicitly pinned tracks. The editor can also include the active track.
        if (!doc.animation || (active != -1 && active != doc.active) ||
            tint < 0 || tint > 100 || count < 1 || count > MaxGhosts) return false;
        constexpr int limit = MaxGhosts / 2;
        bool seen[MaxGhosts + 1]{};
        for (int i = 0; i < count; ++i) {
            const int offset = ghosts[i].first;
            if (!offset || offset < -limit || offset > limit || seen[offset + limit]) return false;
            seen[offset + limit] = true;
        }
        return true;
    }
    if (soloStack() || background == Mask) {
        if (active < 0 || active >= int(doc.layers.size()) || count || tint) return false;
        const auto &target = doc.layers[active];
        if (background == Mask) return bool(target.mask);
        return background == Solo || target.kind == LayerKind::Paint || target.ink || target.kind == LayerKind::Clone;
    }
    if (doc.structured) return false;
    const auto visible = [&](int index) {
        return index >= 0 && index < int(doc.layers.size()) && doc.layers[index].visible;
    };
    if (active != doc.active || !visible(active) || tint < 0 || tint > 100 || count < 0 || count > MaxGhosts ||
        (background != -1 && (background != 0 || active == 0 || !visible(background)))) return false;
    bool seen[MaxLayers]{};
    for (int i = 0; i < count; ++i) {
        const int index = ghosts[i].first;
        if (!visible(index) || index == active || index == background || seen[index]) return false;
        seen[index] = true;
    }
    return true;
}

Document FrameView::soloDocument(const Document &doc) const
{
    // Match computeSoloKeep in bottom-first order. Keep the index space intact:
    // transforms, filter plans and clones still refer to the original layer positions.
    auto result = doc;
    const int first = doc.firstInBranch(active);
    int ancestor = active;
    for (int i = 0; i < int(result.layers.size()); ++i) {
        auto &layer = result.layers[i];
        if (i >= first && i < active) continue; // Preserve the group's internal clipping and visibility.
        if (i == ancestor) {
            layer.visible = true;
            ancestor = doc.parentOf(i);
        } else {
            layer.visible = i == 0 && layer.background && layer.visible;
        }
        // Detach both ends of external clipping chains before resolving the new stack.
        if (layer.alpha == LayerAlpha::Clip) layer.alpha = LayerAlpha::Normal;
    }
    if (background == Raw) {
        auto &target = result.layers[active];
        target.opacity = 255;
        target.blendMode = BlendMode::Normal;
        target.alpha = LayerAlpha::Normal;
        target.maskEnabled = false;
        target.stroke.reset();
    }
    if (!result.resolveNodes()) throw std::logic_error("Invalid solo projection");
    return result;
}

bool FrameView::operator==(const FrameView &other) const
{
    return active == other.active && background == other.background && tint == other.tint && count == other.count &&
           opacityIndex == other.opacityIndex && opacity == other.opacity &&
           std::equal(ghosts.begin(), ghosts.begin() + count, other.ghosts.begin());
}

Pixel DesktopRaster::ghostPixel(Pixel dst, Pixel src, Pixel tint, int strength, unsigned opacity)
{
    const auto channel = [&](int shift) {
        const unsigned a = (src >> shift) & 255;
        const unsigned b = (tint >> shift) & 255;
        return ((a * (100 - strength) + b * strength + 50) / 100) << shift;
    };
    const Pixel color = channel(16) | channel(8) | channel(0);
    return over(dst, color, PixelAlpha::premultiply(src >> 24, opacity));
}

void DesktopRaster::compositeGhost(const Layer &layer, Pixel tint, int strength, int left, int right, int y)
{
    const auto opacity = PixelAlpha::premultiply(tint >> 24, layer.opacity);
    if (!opacity) return;
    auto *row = m_composite.data() + y * m_current.width;
    const auto *warp = m_brush == Liquify ? liquifyTarget(layer) : nullptr;
    for (int x = left; x < right;) {
        const int end = std::min(right, x + Raster::Side - x % Raster::Side);
        Pixel warped[Raster::Side];
        const auto *span = layer.image->span(x, y);
        if (warp) span = liquifySpan(*warp, x, y, end - x, span, warped);
        if (span) {
            for (int column = x; column < end; ++column) {
                const Pixel src = span[column - x];
                if (!(src >> 24)) continue;
                row[column] = ghostPixel(row[column], src, tint, strength, opacity);
            }
        }
        x = end;
    }
}

Pixel DesktopRaster::framePixel(const Layer &layer, const Layer *paper, Pixel src, Pixel under)
{
    Pixel out = paper && (under >> 24) && paper->opacity ? layerPixel(0, under, *paper) : 0;
    if ((src >> 24) && layer.opacity) out = layerPixel(out, src, layer);
    // Erase can leave hidden RGB. Match refresh() without altering either source layer.
    return out >> 24 ? out : 0;
}

Pixel DesktopRaster::pickFrame(int x, int y, int background) const
{
    if (!inside(x, y) || painting() || background < -1 ||
        !FrameView{m_current.active, background}.valid(m_current)) return 0;
    const auto &layer = m_current.layers[m_current.active];
    const auto *paper = background >= 0 ? &m_current.layers[background] : nullptr;
    return framePixel(layer, paper, layer.image->pixel(x, y), paper ? paper->image->pixel(x, y) : 0);
}

bool DesktopRaster::renderAnimationRow(int index, int background, int width, int height, int y, Pixel *out) const
{
    if (!out || painting() || m_current.structured || !hasLayer(index) || !m_current.layers[index].visible ||
        width < 1 || width > m_current.width || height < 1 || height > m_current.height || y < 0 || y >= height ||
        background < -1 || background >= index || (background >= 0 && !m_current.layers[background].visible)) {
        return false;
    }
    const auto &layer = m_current.layers[index];
    const auto *back = background >= 0 ? &m_current.layers[background] : nullptr;
    const auto *base = back ? back->image.get() : nullptr;
    const auto compose = [&](Pixel src, Pixel under) { return framePixel(layer, back, src, under); };
    if (width == m_current.width && height == m_current.height) {
        // The full-frame export path needs no resampling or intermediate raster.
        for (int x = 0; x < width; x += Raster::Side) {
            const int span = std::min(Raster::Side, width - x);
            const auto *src = layer.image->span(x, y);
            const auto *under = base ? base->span(x, y) : nullptr;
            for (int i = 0; i < span; ++i) out[x + i] = compose(src ? src[i] : 0, under ? under[i] : 0);
        }
    } else {
        const auto area = m_current.width * m_current.height;
        for (int x = 0; x < width; ++x) {
            out[x] = sample(*layer.image, base, x, y, width, height, compose).straight(area);
        }
    }
    return true;
}

const uint8_t *DesktopRaster::renderLayerThumbnail(int index, int width, int height, bool mask)
{
    if (!hasLayer(index) || width < 1 || height < 1 ||
        width > MaxThumbnailSide || height > MaxThumbnailSide) return nullptr;
    const auto &layer = m_current.layers[index];
    if (mask && !layer.mask) return nullptr;
    const auto &image = *(mask ? layer.mask : layer.image);
    int w = width;
    int h = height;
    if (width * image.height() <= height * image.width()) {
        h = std::max(1, (image.height() * width + image.width() / 2) / image.width());
    } else {
        w = std::max(1, (image.width() * height + image.height() / 2) / image.height());
    }
    const int left = (width - w) / 2;
    const int top = (height - h) / 2;
    m_thumbnail.assign(width * height * 4, 0);
    if (!mask && layer.stroke && layer.stroke->opacity) {
        // Reduce the actual styled pixels, not an undersampled alpha map. Keep one output
        // scanline of box sums so a thumbnail never needs a second full-size document.
        std::vector<BoxSum> sums(w);
        const int sw = image.width(), sh = image.height();
        styledRows(layer, [&](int sy, const Pixel *row) {
            const int start = sy * h, end = start + h;
            for (int y = start / sh; y * sh < end; ++y) {
                const int dy = std::min(end, (y + 1) * sh) - std::max(start, y * sh);
                for (int x = 0; x < w; ++x) {
                    const int lo = x * sw, hi = lo + sw;
                    for (int sx = lo / w; sx * w < hi; ++sx) {
                        const int dx = std::min(hi, (sx + 1) * w) - std::max(lo, sx * w);
                        sums[x].add(row[sx], dx, dy);
                    }
                    if ((y + 1) * sh <= end) {
                        auto *out = m_thumbnail.data() + ((top + y) * width + left + x) * 4;
                        sums[x].premultiplied(uint64_t(sw) * sh, out);
                        sums[x] = {};
                    }
                }
            }
        });
        return m_thumbnail.data();
    }
    const auto raw = [mask](Pixel pixel, Pixel) {
        return mask ? Layer::maskGray(pixel) : pixel;
    };
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            auto *out = m_thumbnail.data() + ((top + y) * width + left + x) * 4;
            sample(image, nullptr, x, y, w, h, raw).premultiplied(image.width() * image.height(), out);
        }
    }
    return m_thumbnail.data();
}
} // namespace reverie::desktop
