// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPortableBlur.h"
#include "DesktopPortableSampling.h"

namespace reverie::desktop {
namespace {
struct Sum {
    int a = 0, r = 0, g = 0, b = 0;

    void add(Pixel pixel, int sign)
    {
        const int weight = int(pixel >> 24) * sign;
        a += weight;
        r += int((pixel >> 16) & 255) * weight;
        g += int((pixel >> 8) & 255) * weight;
        b += int(pixel & 255) * weight;
    }

    Pixel color(int alpha) const
    {
        if (!a) return 0;
        return (Pixel(alpha) << 24) | (Pixel(r / a) << 16) | (Pixel(g / a) << 8) | Pixel(b / a);
    }
};

// The ring keeps the original samples as we overwrite the area in place. Process adjacent
// columns together on the vertical pass to avoid walking the entire image once per column.
template<bool Vertical, bool Motion = false>
void boxPass(Pixel *pixels, int width, int height, int radius)
{
    constexpr int lanes = Vertical ? 16 : 1;
    constexpr int maxRadius = Motion ? 100 :
        std::max(PortableBlur::plan(2, 100).radius, PortableBlur::plan(26, 30).radius);
    Pixel ring[2 * maxRadius + 1][lanes];
    const int count = 2 * radius + 1;
    const float inverse = 1.f / float(count);
    const int length = Vertical ? height : width;
    const int lines = Vertical ? width : height;
    const int stride = Vertical ? width : 1;
    for (int start = 0; start < lines; start += lanes) {
        Sum sums[lanes];
        const int n = std::min(lanes, lines - start);
        auto *line = pixels + (Vertical ? start : start * width);
        const auto read = [&](int slot, int pos) {
            const auto *source = line + std::clamp(pos, 0, length - 1) * stride;
            for (int i = 0; i < n; ++i) {
                ring[slot][i] = source[i];
                sums[i].add(source[i], 1);
            }
        };
        for (int slot = 0; slot < count; ++slot) read(slot, slot - radius);
        int first = 0;
        for (int pos = 0; pos < length; ++pos) {
            auto *out = line + pos * stride;
            for (int i = 0; i < n; ++i) {
                // Android motion blur uses integer division. The separable blurs multiply by 1.f / count.
                out[i] = sums[i].color(Motion ? sums[i].a / count : int(sums[i].a * inverse));
                sums[i].add(ring[first][i], -1);
            }
            if (pos + 1 < length) read(first, pos + radius + 1);
            if (++first == count) first = 0;
        }
    }
}

// Reuse coordinates down a strip and across a row. Keep rounding in canvas coordinates: a
// half-pixel offset at an oblique angle can round differently after translation to a local tile.
template<int MaxSamples, class X, class Y>
void sampled(Pixel *pixels, const Pixel *source, DirtyRect rect, int count, X sampleX, Y sampleY)
{
    samplingRows(rect, [&](int begin, int end) {
        constexpr int strip = 64;
        int cols[strip][MaxSamples], rows[MaxSamples];
        for (int left = 0; left < rect.w; left += strip) {
            const int n = std::min(strip, rect.w - left);
            for (int x = 0; x < n; ++x) {
                for (int s = 0; s < count; ++s) {
                    const int sx = int(std::lround(sampleX(rect.x + left + x, s))) - rect.x;
                    cols[x][s] = std::clamp(sx, 0, rect.w - 1);
                }
            }
            for (int y = begin; y < end; ++y) {
                for (int s = 0; s < count; ++s) {
                    const int sy = int(std::lround(sampleY(rect.y + y, s))) - rect.y;
                    rows[s] = std::clamp(sy, 0, rect.h - 1) * rect.w;
                }
                for (int x = 0; x < n; ++x) {
                    Sum sum;
                    for (int s = 0; s < count; ++s) sum.add(source[rows[s] + cols[x][s]], 1);
                    pixels[y * rect.w + left + x] = sum.color(sum.a / count);
                }
            }
        }
    });
}
} // namespace

void PortableBlur::motion(Pixel *pixels, const Pixel *source, FilterRegion region, int angle, int distance)
{
    const auto rect = region.rect;
    if (angle % 180 == 0) return boxPass<false, true>(pixels, rect.w, rect.h, distance);
    if (angle % 90 == 0) return boxPass<true, true>(pixels, rect.w, rect.h, distance);
    const double radians = angle * std::acos(-1.) / 180.;
    const double dx = std::cos(radians), dy = std::sin(radians);
    sampled<201>(pixels, source, rect, distance * 2 + 1,
                 [=](int x, int s) { return x + (s - distance) * dx; },
                 [=](int y, int s) { return y + (s - distance) * dy; });
}

void PortableBlur::radial(Pixel *pixels, const Pixel *source, FilterRegion region, int amount)
{
    const double cx = region.width * .5, cy = region.height * .5;
    const auto scale = [=](int s) { return 1. - (s / 16.) * (amount / 100.); };
    sampled<16>(pixels, source, region.rect, 16,
                [=](int x, int s) { return cx + (x - cx) * scale(s); },
                [=](int y, int s) { return cy + (y - cy) * scale(s); });
}

void PortableBlur::apply(Pixel *pixels, int width, int height) const
{
    for (int pass = 0; pass < passes; ++pass) {
        boxPass<false>(pixels, width, height, radius);
        boxPass<true>(pixels, width, height, radius);
    }
}
} // namespace reverie::desktop
