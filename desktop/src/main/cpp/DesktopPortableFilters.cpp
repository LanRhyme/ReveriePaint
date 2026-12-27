// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopAdjustment.h"
#include "DesktopPortableBlur.h"
#include "DesktopPortableSampling.h"

namespace reverie::desktop {
namespace {
using Window = std::array<Pixel, 9>;

int channel(Pixel p, int shift) { return int((p >> shift) & 255); }

// Keep two source rows while writing in place. A clamped top/bottom edge repeats the source,
// never the row just written. All kernels use the same row-major order as the Android filters.
template<class Filter>
void neighborhood(Pixel *pixels, int width, int height, Filter filter)
{
    Pixel rows[2][MaxSide];
    for (int y = 0; y < height; ++y) {
        auto *out = pixels + y * width;
        auto *mid = rows[y % 2];
        std::copy_n(out, width, mid);
        const auto *top = y ? rows[(y - 1) % 2] : mid;
        const auto *bottom = y + 1 < height ? out + width : mid;
        for (int x = 0; x < width; ++x) {
            const int l = std::max(0, x - 1), r = std::min(x + 1, width - 1);
            out[x] = filter(Window{top[l], top[x], top[r], mid[l], mid[x], mid[r], bottom[l], bottom[x], bottom[r]});
        }
    }
}

Pixel sharpen(const Window &samples, double strength)
{
    const int centerAlpha = samples[4] >> 24;
    if (!centerAlpha) return 0;
    // Android sharpens alpha as well as color, so black line art retains its edge contrast.
    // Preserve the per-channel integer divisions before weighting, including for faint edges.
    int total = 0, sums[3]{};
    for (Pixel p : samples) {
        const int alpha = p >> 24;
        if (!alpha) continue;
        total += alpha;
        for (int i = 0; i < 3; ++i) {
            sums[i] += std::min(255, channel(p, 8 * i) * 255 / alpha) * alpha;
        }
    }
    const auto enhance = [strength](int value, int average) {
        return std::clamp(int(value + (value - average) * strength + .5), 0, 255);
    };
    const int alpha = enhance(centerAlpha, total / 9);
    Pixel out = Pixel(alpha) << 24;
    for (int i = 0; i < 3; ++i) {
        const int center = std::min(255, channel(samples[4], 8 * i) * 255 / centerAlpha);
        const int value = enhance(center, sums[i] / total);
        out |= Pixel((value * alpha + 127) / 255) << (8 * i);
    }
    return out;
}

void mosaic(Pixel *pixels, DirtyRect rect, int size)
{
    // Anchor the grid to the canvas. A size-1 halo includes the entire block of any published
    // pixel. Only blocks outside that inner region may be truncated by the working rectangle.
    const int width = rect.w;
    for (int y = -(rect.y % size); y < rect.h; y += size) {
        const int top = std::max(0, y), h = std::min(y + size, rect.h) - top;
        for (int x = -(rect.x % size); x < width; x += size) {
            const int left = std::max(0, x), w = std::min(x + size, width) - left;
            auto *base = pixels + top * width + left;
            int sums[4]{};
            for (int row = 0; row < h; ++row) {
                for (int col = 0; col < w; ++col) {
                    const Pixel p = base[row * width + col];
                    for (int i = 0; i < 4; ++i) sums[i] += channel(p, 8 * i);
                }
            }
            Pixel average = 0;
            for (int i = 0; i < 4; ++i) average |= Pixel(sums[i] / (w * h)) << (8 * i);
            for (int row = 0; row < h; ++row) std::fill_n(base + row * width, w, average);
        }
    }
}

Pixel smooth(Pixel left, Pixel center, Pixel right)
{
    Pixel out = 0;
    for (int shift = 0; shift < 32; shift += 8) {
        const int sum = channel(left, shift) + 2 * channel(center, shift) + channel(right, shift);
        out |= Pixel((sum + 2) >> 2) << shift;
    }
    return out;
}

void edges(Pixel *pixels, int width, int height, double strength, int mode)
{
    // Premultiply before either smoothing pass. The gradient of alpha also contributes to the
    // monochrome modes, which makes opaque black strokes on a transparent canvas detectable.
    for (int i = 0; i < width * height; ++i) {
        const Pixel p = pixels[i], alpha = p >> 24;
        Pixel result = alpha << 24;
        for (int s = 0; s < 24; s += 8) result |= (channel(p, s) * alpha / 255) << s;
        pixels[i] = result;
    }
    neighborhood(pixels, width, height, [](const Window &w) { return smooth(w[3], w[4], w[5]); });
    neighborhood(pixels, width, height, [](const Window &w) { return smooth(w[1], w[4], w[7]); });
    neighborhood(pixels, width, height, [=](const Window &w) -> Pixel {
        const auto magnitude = [&](int shift) {
            const auto v = [&](int i) { return channel(w[i], shift); };
            const int gx = 3 * (v(2) - v(0)) + 10 * (v(5) - v(3)) + 3 * (v(8) - v(6));
            const int gy = 3 * (v(6) - v(0)) + 10 * (v(7) - v(1)) + 3 * (v(8) - v(2));
            return std::min(255, int(std::sqrt(gx * gx + gy * gy) * (strength / 16.) + .5));
        };
        const int r = magnitude(16), g = magnitude(8), b = magnitude(0);
        if (mode == 1) return 0xff000000u | (r << 16) | (g << 8) | b;
        const int edge = std::max((r * 299 + g * 587 + b * 114) / 1000, magnitude(24));
        if (mode == 2) return Pixel(edge) << 24;
        return 0xff000000u | (255 - edge) * 0x010101u;
    });
}

void emboss(Pixel *pixels, int width, int height, double depth, int angle, bool preserve)
{
    const double radians = angle * std::acos(-1.) / 180.;
    const double x = std::cos(radians), y = std::sin(radians), z = 1. / std::max(.2, depth * .4);
    const double length = std::sqrt(x * x + y * y + z * z);
    const double lx = x / length, ly = y / length, lz = z / length;
    neighborhood(pixels, width, height, [=](const Window &w) -> Pixel {
        const Pixel center = w[4];
        if (!(center >> 24)) return 0;
        constexpr int kx[] = {-1, 0, 1, -2, 0, 2, -1, 0, 1};
        constexpr int ky[] = {-1, -2, -1, 0, 0, 0, 1, 2, 1};
        double gx = 0, gy = 0;
        for (int i = 0; i < 9; ++i) {
            const Pixel p = w[i];
            const double lum = (299 * channel(p, 16) + 587 * channel(p, 8) + 114 * channel(p, 0)) / 1000.;
            gx += lum * kx[i];
            gy += lum * ky[i];
        }
        const double nx = -gx / 8., ny = -gy / 8.;
        const double dot = (nx * lx + ny * ly + lz) / std::sqrt(nx * nx + ny * ny + 1.);
        const double diffuse = std::clamp((dot + 1.) * .5, 0., 1.);
        Pixel out = center & 0xff000000u;
        if (!preserve) return out | Pixel(diffuse * 255.) * 0x010101u;
        const double factor = .3 + diffuse * .9;
        for (int shift = 0; shift < 24; shift += 8) {
            out |= Pixel(std::min(255, int(channel(center, shift) * factor))) << shift;
        }
        return out;
    });
}

void glitch(Pixel *pixels, int width, int height, int offset)
{
    // Opposite traversal orders keep each channel's source intact without copying whole rows.
    for (int y = 0; y < height; ++y) {
        auto *row = pixels + y * width;
        for (int x = 0; x < width; ++x) {
            row[x] = (row[x] & 0xff00ffffu) | (row[std::min(width - 1, x + offset)] & 0xff0000u);
        }
        for (int x = width - 1; x >= 0; --x) {
            row[x] = (row[x] & 0xffffff00u) | (row[std::max(0, x - offset)] & 255);
        }
    }
}

void colorToAlpha(Pixel *pixels, int count, Pixel key, int tolerance, int softness)
{
    const double lower = (tolerance / 100.) * .5;
    const double span = (softness / 50.) * (1. - lower);
    for (int i = 0; i < count; ++i) {
        const Pixel p = pixels[i];
        if (!(p >> 24)) continue;
        // The four key colors have only 0 and 255 channels, so the inverse-over constraint
        // reduces to the largest channel difference divided by 255.
        int difference = 0;
        for (int s = 0; s < 24; s += 8) difference = std::max(difference, std::abs(channel(p, s) - channel(key, s)));
        const double minimum = difference / 255.;
        if (minimum <= lower + 1e-6) {
            pixels[i] = 0;
        } else if (minimum < lower + span) {
            const double factor = (minimum - lower) / span;
            const double amount = std::max(minimum, factor);
            Pixel out = Pixel(std::lround((p >> 24) * factor)) << 24;
            for (int s = 0; out && s < 24; s += 8) {
                const int target = channel(key, s);
                const auto color = std::lround((channel(p, s) - target) / amount + target);
                out |= Pixel(std::clamp(color, 0L, 255L)) << s;
            }
            pixels[i] = out;
        }
    }
}

int luminance(Pixel p)
{
    return (299 * channel(p, 16) + 587 * channel(p, 8) + 114 * channel(p, 0)) / 1000;
}

Pixel highlight(Pixel p, int threshold)
{
    const int lum = luminance(p);
    if (!(p >> 24) || lum < threshold) return 0;
    const double weight = threshold < 255 ? double(lum - threshold) / (255 - threshold) : 1.;
    Pixel glow = Pixel(std::max(1, int((p >> 24) * weight))) << 24;
    for (int s = 0; s < 24; s += 8) glow |= Pixel(channel(p, s) * weight) << s;
    return glow;
}

Pixel neon(const Window &w, double strength, int hue)
{
    // Detect edges of both luminance and alpha. Dark linework defaults to cyan in source-color mode.
    const auto magnitude = [&](auto sample) {
        const auto v = [&](int i) { return sample(w[i]); };
        const int gx = v(2) - v(0) + 2 * (v(5) - v(3)) + v(8) - v(6);
        const int gy = v(6) - v(0) + 2 * (v(7) - v(1)) + v(8) - v(2);
        return int(std::sqrt(gx * gx + gy * gy) * strength);
    };
    const int alpha = magnitude([](Pixel p) { return int(p >> 24); });
    const int edge = std::min(255, std::max(alpha, magnitude(luminance)));
    if (!edge) return 0;
    constexpr Pixel palette[] = {0x00e6ffu, 0x00f5ffu, 0xff1493u, 0xffd700u};
    Pixel color = palette[hue];
    const int peak = std::max({channel(w[4], 16), channel(w[4], 8), channel(w[4], 0)});
    if (!hue && peak > 10) {
        color = 0;
        for (int s = 0; s < 24; s += 8) color |= Pixel(channel(w[4], s) * 255 / peak) << s;
    }
    return (Pixel(edge) << 24) | color;
}

Pixel screenGlow(Pixel source, Pixel glow, double intensity)
{
    const int alpha = glow >> 24;
    if (!alpha) return source;
    const double strength = (alpha / 255.) * intensity;
    Pixel out = Pixel(std::max(int(source >> 24), std::min(255, int(alpha * intensity)))) << 24;
    for (int s = 0; s < 24; s += 8) {
        const int add = int(channel(glow, s) * strength);
        out |= Pixel(255 - (255 - channel(source, s)) * std::max(0, 255 - add) / 255) << s;
    }
    return out;
}

Pixel overShadow(Pixel source, Pixel shadow)
{
    const int alpha = source >> 24;
    const int result = alpha + int(shadow >> 24) * (255 - alpha) / 255;
    if (!result) return 0;
    Pixel out = Pixel(result) << 24;
    for (int s = 0; s < 24; s += 8) out |= Pixel(channel(source, s) * alpha / result) << s;
    return out;
}

void lighting(const Adjustment &f, Pixel *pixels, const Pixel *source, int width, int height, double scale)
{
    // The compositor already has both buffers. Only a direct, in-place pixel edit needs a snapshot.
    const int count = width * height;
    std::vector<Pixel> original;
    if (!source) {
        original.assign(pixels, pixels + count);
        source = original.data();
    }
    const bool shadow = f.type == 19;
    const double intensity = f.type == 18 ? f.a / 10. : 1.;
    if (shadow) {
        const double angle = f.c * std::acos(-1.) / 180.;
        const double distance = std::round(f.b * scale);
        const int dx = int(std::round(distance * std::cos(angle)));
        const int dy = int(std::round(distance * std::sin(angle)));
        const double opacity = f.d / 100.;
        for (int y = 0; y < height; ++y) {
            const int sy = y - dy;
            for (int x = 0; x < width; ++x) {
                const int sx = x - dx;
                const bool inside = sx >= 0 && sx < width && sy >= 0 && sy < height;
                pixels[y * width + x] = inside ? Pixel((source[sy * width + sx] >> 24) * opacity) << 24 : 0;
            }
        }
    } else if (f.type == 18) {
        for (int i = 0; i < count; ++i) pixels[i] = highlight(source[i], f.c);
    } else {
        neighborhood(pixels, width, height, [&](const Window &w) { return neon(w, f.a / 10., f.c); });
    }
    const int radius = int(std::lround((shadow ? f.a : f.b) * scale));
    PortableBlur::plan(f.type, radius).apply(pixels, width, height);
    for (int i = 0; i < count; ++i) {
        pixels[i] = shadow ? overShadow(source[i], pixels[i]) : screenGlow(source[i], pixels[i], intensity);
    }
}
} // namespace

int Adjustment::margin(int longestSide) const
{
    switch (type) {
    case 3: return b;
    case 4: case 9: case 23: case 29: return 1;
    case 5: return a - 1;
    case 8: return 2; // A one-pixel smoothing pass followed by a 3x3 Scharr kernel.
    case 11: case 21: case 31: case 33: return a;
    // At the far edge, the last of 16 zoom samples moves (side / 2) * (15 / 16) * (a / 100).
    case 22: return std::max(1, (longestSide * 15 * a + 3199) / 3200);
    // The chord is bounded by the arc. The maximum of t * (1 - t)^2 on [0, 1] is 4/27.
    case 32: return std::max(1, int(std::ceil(std::abs(a) * std::acos(-1.) / 180. * b * 4. / 27.)));
    default:
        const auto blur = PortableBlur::plan(type, type == 18 || type == 25 ? b : a);
        const int extra = type == 19 ? b : (type == 25 ? 1 : 0);
        return blur.passes * blur.radius + extra;
    }
}

void Adjustment::applyArea(Pixel *pixels, FilterRegion region, const Pixel *source) const
{
    const auto rect = region.rect;
    const double scale = region.scale;
    const int width = rect.w, height = rect.h;
    if (!pixels || width < 1 || height < 1 || width > MaxSide || height > MaxSide) return;
    const int scaled = int(std::lround(a * scale));
    switch (type) {
    case 3: case 21: case 22: case 23: case 31: case 32: case 33:
        return applySamplingFilter(*this, pixels, source, region);
    case 4: return neighborhood(pixels, width, height, [this](const Window &w) { return sharpen(w, a / 10.); });
    case 5: return mosaic(pixels, rect, std::clamp(scaled, 2, 64));
    case 8: return edges(pixels, width, height, a / 10., b);
    case 9: return emboss(pixels, width, height, a / 10., b, c != 0);
    case 11: return glitch(pixels, width, height, std::clamp(scaled, 1, 40));
    case 18: case 19: case 25: return lighting(*this, pixels, source, width, height, scale);
    case 29: return colorToAlpha(pixels, width * height, KeyColors[c], a, b);
    default: return PortableBlur::plan(type, scaled).apply(pixels, width, height);
    }
}
} // namespace reverie::desktop
