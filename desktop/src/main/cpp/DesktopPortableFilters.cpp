// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopAdjustment.h"
#include "DesktopPortableBlur.h"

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

void mosaic(Pixel *pixels, int width, int height, int size)
{
    // Average straight channels independently, including the smaller blocks at the two far edges.
    for (int y = 0; y < height; y += size) {
        const int h = std::min(size, height - y);
        for (int x = 0; x < width; x += size) {
            const int w = std::min(size, width - x);
            auto *base = pixels + y * width + x;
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
} // namespace

int Adjustment::margin() const
{
    switch (type) {
    case 4: case 9: return 1;
    case 5: return MaxSide; // Block positions are relative to the canvas origin.
    case 8: return 2; // A one-pixel smoothing pass followed by a 3x3 Scharr kernel.
    default:
        const auto blur = PortableBlur::plan(type, a);
        return blur.passes * blur.radius;
    }
}

void Adjustment::applyArea(Pixel *pixels, int width, int height, double scale) const
{
    if (!pixels || width < 1 || height < 1 || width > MaxSide || height > MaxSide) return;
    const int scaled = int(std::lround(a * scale));
    switch (type) {
    case 4: return neighborhood(pixels, width, height, [this](const Window &w) { return sharpen(w, a / 10.); });
    case 5: return mosaic(pixels, width, height, std::clamp(scaled, 2, 64));
    case 8: return edges(pixels, width, height, a / 10., b);
    case 9: return emboss(pixels, width, height, a / 10., b, c != 0);
    default: return PortableBlur::plan(type, scaled).apply(pixels, width, height);
    }
}
} // namespace reverie::desktop
