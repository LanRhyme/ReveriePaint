// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPortableSampling.h"
#include "DesktopPortableBlur.h"

namespace reverie::desktop {
namespace {
int channel(Pixel p, int shift) { return int((p >> shift) & 255); }

void halftone(Pixel *pixels, DirtyRect rect, int dot)
{
    const double half = dot * .5;
    for (int y = 0; y < rect.h; ++y) {
        const double dy = (rect.y + y) % dot - half;
        for (int x = 0; x < rect.w; ++x) {
            Pixel &p = pixels[y * rect.w + x];
            if (!(p >> 24)) continue;
            const double dx = (rect.x + x) % dot - half;
            const int lum = (299 * channel(p, 16) + 587 * channel(p, 8) + 114 * channel(p, 0)) / 1000;
            const double radius = half * (1. - lum / 255.);
            p = (p & 0xff000000u) | (std::sqrt(dx * dx + dy * dy) <= radius ? 0 : 0xffffffu);
        }
    }
}

Pixel sample(const Pixel *source, DirtyRect rect, double x, double y)
{
    const int sx = std::clamp(int(std::lround(x)) - rect.x, 0, rect.w - 1);
    const int sy = std::clamp(int(std::lround(y)) - rect.y, 0, rect.h - 1);
    return source[sy * rect.w + sx];
}

void ripple(Pixel *pixels, const Pixel *source, FilterRegion region, int amplitude, int frequency)
{
    const auto rect = region.rect;
    const double tau = 2. * std::acos(-1.);
    const double wavelength = (region.width + region.height) / (frequency * 2.);
    double dy[MaxSide];
    for (int x = 0; x < rect.w; ++x) dy[x] = amplitude * std::cos(tau * (rect.x + x) / wavelength);
    for (int y = 0; y < rect.h; ++y) {
        const double dx = amplitude * std::sin(tau * (rect.y + y) / wavelength);
        for (int x = 0; x < rect.w; ++x) {
            pixels[y * rect.w + x] = sample(source, rect, rect.x + x + dx, rect.y + y + dy[x]);
        }
    }
}

void twirl(Pixel *pixels, const Pixel *source, FilterRegion region, int angle, int radius)
{
    const auto rect = region.rect;
    const double cx = region.width * .5, cy = region.height * .5;
    const double radians = angle * std::acos(-1.) / 180.;
    const int left = std::max(0, int(cx) - radius - rect.x);
    const int right = std::min(rect.w, int(cx) + radius + 1 - rect.x);
    for (int y = 0; y < rect.h; ++y) {
        const double dy = rect.y + y - cy;
        if (std::abs(dy) >= radius) continue;
        for (int x = left; x < right; ++x) {
            const double dx = rect.x + x - cx;
            const double dist = std::sqrt(dx * dx + dy * dy);
            if (dist >= radius) continue;
            const double factor = 1. - dist / radius;
            const double turn = radians * factor * factor;
            const double c = std::cos(turn), s = std::sin(turn);
            pixels[y * rect.w + x] = sample(source, rect, cx + (dx * c - dy * s), cy + (dx * s + dy * c));
        }
    }
}

// Kuwahara uses four overlapping squares. Keep a running sum for each instead of summing all
// four neighborhoods per pixel. Use truncated means and break ties in Android's TL, TR, BL, BR order.
struct Stats {
    int r = 0, g = 0, b = 0, squares = 0;

    void add(Pixel p)
    {
        const int red = channel(p, 16), green = channel(p, 8), blue = channel(p, 0);
        r += red;
        g += green;
        b += blue;
        squares += red * red + green * green + blue * blue;
    }

    void update(const Stats &v, int sign)
    {
        r += v.r * sign;
        g += v.g * sign;
        b += v.b * sign;
        squares += v.squares * sign;
    }

    void choose(int count, int &best, Pixel &color) const
    {
        const int red = r / count, green = g / count, blue = b / count;
        const int variance = squares - red * r - green * g - blue * b;
        if (variance < best) {
            best = variance;
            color = (color & 0xff000000u) | (red << 16) | (green << 8) | blue;
        }
    }
};

void oilPaint(Pixel *pixels, const Pixel *source, DirtyRect rect, int radius)
{
    samplingRows(rect, [&](int begin, int end) {
        const int count = (radius + 1) * (radius + 1);
        const int size = radius * 2 + 1;
        for (int y = begin; y < end; ++y) {
            Stats columns[11][2], left[2], right[2];
            const auto read = [&](int slot, int x) {
                x = std::clamp(x, 0, rect.w - 1);
                for (int half = 0; half < 2; ++half) {
                    Stats &column = columns[slot][half];
                    column = {};
                    const int first = half ? y : y - radius;
                    for (int i = 0; i <= radius; ++i) {
                        const int row = std::clamp(first + i, 0, rect.h - 1);
                        column.add(source[row * rect.w + x]);
                    }
                }
            };
            for (int i = 0; i < size; ++i) {
                read(i, i - radius);
                for (int h = 0; h < 2; ++h) {
                    if (i <= radius) left[h].update(columns[i][h], 1);
                    if (i >= radius) right[h].update(columns[i][h], 1);
                }
            }
            int first = 0;
            for (int x = 0; x < rect.w; ++x) {
                Pixel &p = pixels[y * rect.w + x];
                if (p >> 24) {
                    int best = 0x7fffffff;
                    for (int h = 0; h < 2; ++h) {
                        left[h].choose(count, best, p);
                        right[h].choose(count, best, p);
                    }
                }
                if (x + 1 >= rect.w) break;
                const int center = (first + radius) % size;
                const int next = (center + 1) % size;
                for (int h = 0; h < 2; ++h) {
                    left[h].update(columns[first][h], -1);
                    left[h].update(columns[next][h], 1);
                    right[h].update(columns[center][h], -1);
                }
                read(first, x + radius + 1);
                for (int h = 0; h < 2; ++h) right[h].update(columns[first][h], 1);
                if (++first == size) first = 0;
            }
        }
    });
}

void surfaceBlur(Pixel *pixels, const Pixel *source, DirtyRect rect, int radius, int threshold)
{
    // Squared RGB distance is integral. Precompute its weight, preserving the exact order of
    // double additions because truncation at an integer boundary changes the output by one.
    const int limit = 3 * threshold * threshold;
    double weights[3 * 80 * 80 + 1];
    for (int d = 0; d <= limit; ++d) {
        const double diff = 1. - double(d) / limit;
        weights[d] = diff * diff;
    }
    samplingRows(rect, [&](int begin, int end) {
        for (int y = begin; y < end; ++y) {
            const Pixel *rows[13];
            for (int dy = -radius; dy <= radius; ++dy) {
                rows[dy + radius] = source + std::clamp(y + dy, 0, rect.h - 1) * rect.w;
            }
            for (int x = 0; x < rect.w; ++x) {
                Pixel &p = pixels[y * rect.w + x];
                if (!(p >> 24)) {
                    p = 0;
                    continue;
                }
                const int r = channel(p, 16), g = channel(p, 8), b = channel(p, 0);
                double sum = 0, red = 0, green = 0, blue = 0;
                for (int i = 0; i <= radius * 2; ++i) {
                    for (int dx = -radius; dx <= radius; ++dx) {
                        const Pixel q = rows[i][std::clamp(x + dx, 0, rect.w - 1)];
                        if (!(q >> 24)) continue;
                        const int qr = channel(q, 16), qg = channel(q, 8), qb = channel(q, 0);
                        const int dr = qr - r, dg = qg - g, db = qb - b;
                        const int d = dr * dr + dg * dg + db * db;
                        // The final table entry is zero for every distance beyond the cutoff.
                        const double weight = weights[std::min(d, limit)];
                        sum += weight;
                        red += qr * weight;
                        green += qg * weight;
                        blue += qb * weight;
                    }
                }
                // The center pixel has weight one.
                p = (p & 0xff000000u) | (Pixel(red / sum) << 16) | (Pixel(green / sum) << 8) | Pixel(blue / sum);
            }
        }
    });
}
} // namespace

void applySamplingFilter(const Adjustment &f, Pixel *pixels, const Pixel *source, FilterRegion region)
{
    const auto length = [&](int n) { return std::clamp(int(std::lround(n * region.scale)), 1, n); };
    const auto rect = region.rect;
    if (f.type == 23) return halftone(pixels, rect, std::clamp(length(f.a), 4, 24));
    // Skip constant areas, except transparent pixels with hidden RGB that a kernel may clear.
    const Pixel first = pixels[0];
    if ((!first || (first >> 24)) &&
        std::all_of(pixels, pixels + rect.w * rect.h, [=](Pixel p) { return p == first; })) return;
    // The compositor already holds the source. Direct edits only need a snapshot for nonlocal reads.
    std::vector<Pixel> original;
    if (!source && !(f.type == 3 && f.a % 90 == 0)) {
        original.assign(pixels, pixels + rect.w * rect.h);
        source = original.data();
    }
    switch (f.type) {
    case 3: return PortableBlur::motion(pixels, source, region, f.a, length(f.b));
    case 21: return oilPaint(pixels, source, rect, length(f.a));
    case 22: return PortableBlur::radial(pixels, source, region, f.a);
    case 31: return ripple(pixels, source, region, length(f.a), f.b);
    case 32: return twirl(pixels, source, region, f.a, std::max(10, length(f.b)));
    case 33: return surfaceBlur(pixels, source, rect, length(f.a), f.b);
    }
}
} // namespace reverie::desktop
