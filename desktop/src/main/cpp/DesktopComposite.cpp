// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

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

// Box sampling in integer source coordinates. The x and y intervals use
// separate denominators so even a single partially visible pixel contributes.
// Accumulate associated channels to avoid halos from fully transparent RGB.
void sample(const Raster &image, int x, int y, int width, int height, uint8_t *out)
{
    const int left = x * image.width();
    const int top = y * image.height();
    const int right = left + image.width();
    const int bottom = top + image.height();
    const int xEnd = (right + width - 1) / width;
    const int yEnd = (bottom + height - 1) / height;
    uint64_t red = 0, green = 0, blue = 0, alpha = 0;
    for (int row = top / height; row < yEnd; ++row) {
        const int dy = std::min(bottom, (row + 1) * height) - std::max(top, row * height);
        for (int col = left / width; col < xEnd;) {
            const int end = std::min(xEnd, col + Raster::Side - col % Raster::Side);
            const auto *pixels = image.span(col, row);
            if (pixels) {
                for (int i = col; i < end; ++i) {
                    const int dx = std::min(right, (i + 1) * width) - std::max(left, i * width);
                    const Pixel color = pixels[i - col];
                    const uint64_t a = (color >> 24) * dx * dy;
                    alpha += a;
                    blue += a * (color & 255);
                    green += a * ((color >> 8) & 255);
                    red += a * ((color >> 16) & 255);
                }
            }
            col = end;
        }
    }
    const uint64_t area = image.width() * image.height();
    const uint64_t denominator = area * 255;
    out[0] = uint8_t((blue + denominator / 2) / denominator);
    out[1] = uint8_t((green + denominator / 2) / denominator);
    out[2] = uint8_t((red + denominator / 2) / denominator);
    out[3] = uint8_t((alpha + area / 2) / area);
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

const uint8_t *DesktopRaster::renderLayerThumbnail(int index, int width, int height)
{
    if (!hasLayer(index) || width < 1 || height < 1 ||
        width > MaxThumbnailSide || height > MaxThumbnailSide) return nullptr;
    const auto &image = *m_current.layers[index].image;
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
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            sample(image, x, y, w, h, m_thumbnail.data() + ((top + y) * width + left + x) * 4);
        }
    }
    return m_thumbnail.data();
}
} // namespace reverie::desktop
