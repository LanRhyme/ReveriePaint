// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "PixelAlpha.h"
#include <algorithm>
#include <cmath>
#include <limits>

namespace reverie::desktop {
namespace {
// Match the RGB8 specializations in Krita's KoIntegerMaths and KoCompositeOpGeneric.
// Each contribution is quantized separately, including the full mask when scaling opacity.
// This is intentionally different from the single rounding in the original nine desktop modes.
int product(int a, int b, int c)
{
    const int t = a * b * c + 0x7f5b;
    return (t + (t >> 7)) >> 16;
}

int divide(int value, int denominator) { return (value * 255 + denominator / 2) / denominator; }

int mix(int from, int to, int amount)
{
    const int delta = (to - from) * amount + 128;
    return from + ((delta + (delta >> 8)) >> 8);
}

// KoCompositeOpFunctions: the RGB8 variants of burn, dodge, glow and divide have distinct
// fixed points at zero and one. Vivid light divides in composite space without rounding.
int channel(int d, int s, BlendMode mode)
{
    switch (mode) {
    case BlendMode::Burn:
        if (d == 255) return 255;
        return s ? std::max(0, 255 - divide(255 - d, s)) : 0;
    case BlendMode::LinearBurn: return std::max(0, d + s - 255);
    case BlendMode::Dodge:
        if (s == 255) return d ? 255 : 0;
        return std::min(255, divide(d, 255 - s));
    case BlendMode::LinearDodge:
    case BlendMode::Add: return std::min(255, d + s);
    case BlendMode::Glow:
        if (d == 255) return 255;
        return std::min(255, divide(PixelAlpha::premultiply(s, s), 255 - d));
    case BlendMode::SoftLight: {
        // Photoshop soft light. Krita promotes its RGB8 float lookup values to double here.
        const double src = s / 255.f, dst = d / 255.f;
        const double result = src > .5 ? dst + (2. * src - 1.) * (std::sqrt(dst) - dst)
                                      : dst - (1. - 2. * src) * dst * (1. - dst);
        return int(result * 255. + .5);
    }
    case BlendMode::VividLight:
        if (!s) return d == 255 ? 255 : 0;
        if (s == 255) return d ? 255 : 0;
        return s < 127 ? std::max(0, 255 - (255 - d) * 255 / (2 * s))
                       : std::min(255, d * 255 / (2 * (255 - s)));
    case BlendMode::PinLight: return std::clamp(d, 2 * s - 255, 2 * s);
    case BlendMode::LinearLight: return std::clamp(d + 2 * s - 255, 0, 255);
    case BlendMode::Subtract: return std::max(0, d - s);
    case BlendMode::Divide:
        if (!s) return d ? 255 : 0;
        return std::min(255, divide(d, s));
    default: return 0; // Other modes do not use an independent RGB channel function.
    }
}

int byte(float v) { return int(std::clamp(v, 0.f, 1.f) * 255.f + .5f); }

struct Rgb {
    float r, g, b;
    explicit Rgb(Pixel color)
        : r(((color >> 16) & 255) / 255.f), g(((color >> 8) & 255) / 255.f), b((color & 255) / 255.f) {}

    float max() const { return std::max({r, g, b}); }
    float min() const { return std::min({r, g, b}); }
    float light(bool hsv) const { return hsv ? max() : .299f * r + .587f * g + .114f * b; }
    Pixel packed() const { return (byte(r) << 16) | (byte(g) << 8) | byte(b); }

    void setSaturation(float sat)
    {
        float *low = &r, *middle = &g, *high = &b;
        if (*low > *middle) std::swap(low, middle);
        if (*middle > *high) std::swap(middle, high);
        if (*low > *middle) std::swap(low, middle);
        const float span = *high - *low;
        if (span <= std::numeric_limits<float>::epsilon()) {
            r = g = b = 0;
            return;
        }
        *middle = ((*middle - *low) * sat) / span;
        *high = sat;
        *low = 0;
    }

    // KoColorSpaceMaths::setLightness and ToneMapping. Move all channels together first,
    // then compress out-of-gamut colors around the shifted lightness.
    void setLightness(float target, bool hsv)
    {
        const float offset = target - light(hsv);
        r += offset;
        g += offset;
        b += offset;
        const float l = light(hsv), low = min(), high = max();
        const auto compress = [&](float extent, float distance) {
            const float inverse = 1.f / distance;
            r = l + ((r - l) * extent) * inverse;
            g = l + ((g - l) * extent) * inverse;
            b = l + ((b - l) * extent) * inverse;
        };
        if (low < 0.f) {
            if (l <= .00001f || l - low < std::numeric_limits<float>::epsilon()) r = g = b = 0.f;
            else compress(l, l - low);
        }
        if (high > 1.f && !hsv) {
            if (l > 1.f || high - l < std::numeric_limits<float>::epsilon()) r = g = b = 1.f;
            else compress(1.f - l, high - l);
        }
    }
};

Pixel componentColor(Pixel dst, Pixel src, BlendMode mode)
{
    // Hue, saturation and color use HSY. Value alone uses HSV, not PSD luminosity.
    const Rgb d(dst), s(src);
    Rgb result = mode == BlendMode::Hue || mode == BlendMode::Color ? s : d;
    if (mode == BlendMode::Hue) result.setSaturation(d.max() - d.min());
    if (mode == BlendMode::Saturation) result.setSaturation(s.max() - s.min());
    const bool hsv = mode == BlendMode::Value;
    result.setLightness(hsv ? s.max() : d.light(false), hsv);
    return result.packed();
}

Pixel rgb8(Pixel dst, Pixel src, int opacity, BlendMode mode)
{
    const int da = dst >> 24;
    if (mode == BlendMode::Erase) {
        const int amount = PixelAlpha::premultiply(src >> 24, opacity);
        return (dst & 0xffffffu) | (Pixel(PixelAlpha::premultiply(da, 255 - amount)) << 24);
    }
    const int sa = product(src >> 24, 255, opacity);
    const bool component = mode >= BlendMode::Hue;
    const bool sai = mode == BlendMode::LuminositySai;
    if (!component && !sai) {
        if (!sa) return dst;
        if (!da) return (src & 0xffffffu) | (Pixel(sa) << 24);
    }
    const int alpha = sa + da - PixelAlpha::premultiply(sa, da);
    if (!alpha) return 0;
    const Pixel color = component ? componentColor(dst, src, mode) : 0;
    const auto compose = [&](int shift) {
        const int s = (src >> shift) & 255, d = (dst >> shift) & 255;
        if (sai) {
            // Ignore hidden destination RGB left by an erase operation.
            return byte((s / 255.f) * (sa / 255.f) + (da ? d / 255.f : 0.f));
        }
        const int effect = component ? int((color >> shift) & 255) : channel(d, s, mode);
        if (!component && da == 255) return mix(d, effect, sa);
        if (!component && sa == 255) return mix(s, effect, da);
        const uint8_t value = product(255 - sa, da, d) + product(255 - da, sa, s) + product(da, sa, effect);
        return int(uint8_t(divide(value, alpha)));
    };
    return (Pixel(alpha) << 24) | (compose(16) << 16) | (compose(8) << 8) | compose(0);
}
} // namespace

Pixel DesktopRaster::layerPixel(Pixel dst, Pixel src, const Layer &layer)
{
    const bool preserve = layer.alpha != LayerAlpha::Normal || layer.kind == LayerKind::Adjustment;
    if (preserve && !(dst >> 24)) return 0;
    const Pixel base = preserve ? dst | 0xff000000u : dst;
    Pixel mixed;
    if (layer.blendMode >= BlendMode::Erase) {
        mixed = rgb8(base, src, layer.opacity, layer.blendMode);
    } else {
        const auto alpha = PixelAlpha::premultiply(src >> 24, layer.opacity);
        if (!preserve && layer.blendMode == BlendMode::Normal) return over(dst, src, alpha);
        mixed = blend(base, src, alpha, layer.blendMode);
    }
    return preserve ? (dst & 0xff000000u) | (mixed & 0xffffffu) : mixed;
}
} // namespace reverie::desktop
