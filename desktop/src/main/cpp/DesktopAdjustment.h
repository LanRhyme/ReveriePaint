// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <algorithm>
#include <cmath>

namespace reverie::desktop {
// Coordinates are relative to the entire sampled image, even for a partial stroke redraw.
struct FilterRegion {
    DirtyRect rect;
    int width, height;
    double scale;
};

// Same filter IDs and RGB8 channel math as ReverieCoreFilterKernels.
// See LayerAdjustment.kt for the wire format used by both backends and ORA.
struct Adjustment {
    int type, a, b, c, d = 0;

    explicit Adjustment(Pixel value)
        : type(value >> 24), a((value >> 16) & 255), b((value >> 8) & 255), c(value & 255)
    {
        // Keep the original codes for every multiple of 1/50. Expand both forms to 1/10000.
        constexpr int legacyGammaStep = 10000 / 50;
        if (value & 0x80000000u) {
            const int gamma = (value >> 16) & 0x7fff;
            if (gamma % legacyGammaStep == 0) {
                type = -1; // Noncanonical alias of an existing code.
            } else if (b == 255) {
                type = 24;
                a = c; // Biased exposure.
                b = gamma;
                c = 0;
            } else {
                type = 14;
                a = b; // Black point.
                b = c; // White point.
                c = gamma;
            }
            return;
        }
        if (type == 14) c *= legacyGammaStep;
        if (type == 24) b *= legacyGammaStep;
        // Four controls: two tagged formats, then a 29-bit mixed-radix payload.
        if ((value >> 30) == 1) {
            type = (value & 0x20000000u) ? 35 : 0;
            int n = value & 0x1fffffffu;
            d = n % 101;
            c = (n / 101) % 101;
            b = (n / (101 * 101)) % 101;
            a = n / (101 * 101 * 101) - 180;
        } else if ((value >> 27) == 6) {
            // Drop shadow packs radius, distance, angle and opacity into 27 bits.
            int n = value & 0x07ffffffu;
            type = 19;
            d = n % 101;
            c = (n / 101) % 361;
            b = (n / (101 * 361)) % 51;
            a = n / (101 * 361 * 51) + 1;
        } else if (type == 3 || type == 9 || type == 32) {
            // Angles that need more than eight bits, see LayerAdjustment.compact.
            int n = value & 0xffffffu;
            if (type == 3) {
                a = n / 100;
                b = n % 100 + 1;
                c = 0;
            } else if (type == 9) {
                a = n / 722 + 5;
                b = n / 2 % 361;
                c = n % 2;
            } else {
                a = n / 381 - 360;
                b = n % 381 + 20;
                c = 0;
            }
        } else if (type == 0 || type == 35 || type == 19) {
            type = -1;
        }

        // Layer::argument keeps the HUD value. Match ReverieCoreFilterKernels before
        // computing preview scale and tile margins, without accepting malformed codes.
        const auto radius = [this](int editorMax, int kernelMax) {
            if (a > editorMax) type = -1;
            a = std::min(a, kernelMax);
        };
        switch (type) {
        case 5: radius(80, 64); break;
        case 11: radius(50, 40); break;
        case 21: radius(8, 5); break;
        case 26: radius(50, 30); break;
        case 33: radius(15, 6); break;
        case 6: case 12:
            if (a == 0) a = 100; // Android treats zero as the default full amount.
            break;
        }
    }

    bool valid(const Mapping &mapping) const
    {
        if (type == 13 || type == 30) {
            if (a || b || c || !mapping || mapping->size() > MappingLevels + MaxControls) return false;
            size_t pos = MappingLevels;
            if (type == 30) {
                return mapping->size() >= pos + 5 && mapping->size() <= pos + 129 &&
                       (mapping->size() - pos) % 2 == 1 && ((*mapping)[pos] >> 1) == (mapping->size() - pos) / 2;
            }
            for (int channel = 0; channel < 4; ++channel) {
                if (pos >= mapping->size()) return false;
                const auto count = (*mapping)[pos++];
                if (count < 2 || count > 256) return false;
                pos += count * 2;
            }
            return pos == mapping->size();
        }
        if (mapping) return false;
        switch (type) {
        case 2: return a >= 1 && a <= 100 && !b && !c;
        case 26: return a >= 1 && a <= 30 && !b && !c;
        case 4: return a >= 1 && a <= 50 && !b && !c;
        case 5: return a >= 2 && a <= 64 && !b && !c;
        case 8: return a >= 5 && a <= 50 && b <= 2 && !c;
        case 9: return a <= 100;
        case 11: return a >= 1 && a <= 40 && !b && !c;
        case 18: return a >= 1 && a <= 30 && b >= 1 && b <= 60;
        case 19: return a <= 40;
        case 25: return a >= 5 && a <= 50 && b >= 1 && b <= 30 && c <= 3;
        case 29: return a <= 100 && b <= 50 && c <= 3;
        case 3: return a <= 360;
        case 21: return a >= 1 && a <= 5 && !b && !c;
        case 22: return a >= 1 && a <= 50 && !b && !c;
        case 23: return a >= 4 && a <= 24 && !b && !c;
        case 31: return a >= 1 && a <= 30 && b >= 1 && b <= 50 && !c;
        case 32: return a <= 360;
        case 33: return a >= 1 && a <= 6 && b >= 5 && b <= 80 && !c;
        case 0:
        case 35: return a <= 180;
        case 7: return b <= 1 && !c;
        case 20: return a <= 1 && !b && !c;
        case 1: return a <= 200 && b <= 200 && c <= 200;
        case 6:
        case 10:
        case 12: return a >= 1 && a <= 100 && !b && !c;
        case 14: return a < b && c >= 1000 && c <= 30000;
        case 15: return a <= 200 && b <= 200 && !c;
        case 16: return a >= 1 && !b && !c;
        case 17: return a >= 2 && a <= 32 && !b && !c;
        case 24: return a <= 60 && b >= 2000 && b <= 30000 && !c;
        case 27: return a <= 100 && b <= 100 && !c;
        case 28: return a <= 200 && !b && !c;
        case 34: return a >= 2 && a <= 12 && b <= 100 && !c;
        default: return false;
        }
    }

    // Stable ORA palette indices shared with PaintingKeyColor.
    static constexpr Pixel KeyColors[] = {0xffffff, 0, 0x00ff00, 0x0000ff};

    int margin(int longestSide = MaxSide) const;
    // For adjustments, pixels starts as a copy of source. A direct pixel edit owns only pixels.
    void applyArea(Pixel *pixels, FilterRegion region, const Pixel *source = nullptr) const;

    // Both gamma formats are decoded to ten-thousandths before building the cached table.
    void prepare(Layer &layer) const
    {
        if (layer.adjustmentLut || (type != 14 && type != 24)) return;
        auto table = std::make_shared<std::array<uint8_t, 256>>();
        const double inverseGamma = 10000.0 / (type == 14 ? c : b);
        const double exposure = type == 24 ? std::pow(2.0, (a - 30) / 10.0) : 1.0;
        for (int i = 0; i < 256; ++i) {
            const double unit = type == 14 ? double(i - a) / (b - a) : (i / 255.0) * exposure;
            (*table)[i] = uint8_t(std::pow(std::clamp(unit, 0.0, 1.0), inverseGamma) * 255);
        }
        layer.adjustmentLut = std::move(table);
    }

    Pixel adjustHue(Pixel src, int red, int green, int blue) const
    {
        if (!a && b == 50 && c == 50 && d == 50) return src;
        const int hi = std::max({red, green, blue}), lo = std::min({red, green, blue});
        const double delta = hi - lo;
        double h = 0;
        if (delta > 0) {
            if (hi == red) h = (green - blue) / delta;
            else if (hi == green) h = 2.0 + (blue - red) / delta;
            else h = 4.0 + (red - green) / delta;
        }
        h = std::fmod(h + a / 60.0 + 6.0, 6.0);
        const bool hsl = type == 35;
        const double scale = hsl ? 255 - std::abs(hi + lo - 255) : hi;
        const double sat = scale > 0 ? std::min(1.0, delta / scale * b / 50.0) : 0.0;
        // HSV multiplies value, while HSL moves lightness by an additive offset.
        const double value = std::clamp(hsl ? (hi + lo) / 510.0 + (c - 50) / 50.0 : hi * c / 12750.0, 0.0, 1.0);
        const double chroma = sat * (hsl ? 1.0 - std::abs(2.0 * value - 1.0) : value);
        const double base = value - chroma * (hsl ? 0.5 : 1.0);
        const auto channel = [&](double offset) {
            const double k = std::fmod(h + offset, 6.0);
            const double t = std::clamp(std::abs(k - 3.0) - 1.0, 0.0, 1.0);
            const int v = int(std::round((base + t * chroma) * 255));
            return std::clamp(int((v - 128) * (d / 50.0) + 128), 0, 255);
        };
        return (src & 0xff000000u) | (channel(0) << 16) | (channel(4) << 8) | channel(2);
    }

    Pixel apply(Pixel src, const Layer &layer, int x, int y) const
    {
        const int r = (src >> 16) & 255, g = (src >> 8) & 255, blue = src & 255;
        const auto rgb = [src](int red, int green, int blue) {
            return (src & 0xff000000u) | (std::clamp(red, 0, 255) << 16) |
                   (std::clamp(green, 0, 255) << 8) | std::clamp(blue, 0, 255);
        };
        switch (type) {
        case 0:
        case 35:
            return adjustHue(src, r, g, blue);
        case 7:
        case 20: {
            const int lum = (r * 299 + g * 587 + blue * 114) / 1000;
            const int threshold = a ? a : 255;
            const int mask = type == 7 ? std::max(0, threshold - lum) * 255 / threshold : (a ? 255 - lum : lum);
            const Pixel alpha = (src >> 24) * mask / 255;
            if (!alpha) return 0;
            return (alpha << 24) | (type == 7 ? (b ? 0xffffffu : 0u) : src & 0xffffffu);
        }
        case 10: {
            // Stable document-space grain on partial redraws, previews and reopening an ORA.
            unsigned seed = unsigned(x) * 0x9e3779b1u + unsigned(y) * 0x85ebca6bu + 1;
            seed ^= seed >> 16;
            seed *= 0x7feb352du;
            seed ^= seed >> 15;
            seed *= 0x846ca68bu;
            seed ^= seed >> 16;
            const int amount = int(seed % (a * 2 + 1)) - a;
            return rgb(r + amount, g + amount, blue + amount);
        }
        case 1:
            return rgb(r + int((a - 100) * 1.28), g + int((b - 100) * 1.28), blue + int((c - 100) * 1.28));
        case 6:
        case 12: {
            const double amount = a / 100.0;
            const int gray = (r * 299 + g * 587 + blue * 114) / 1000;
            const auto mix = [&](int x) { return int(x * (1.0 - amount) + (type == 6 ? 255 - x : gray) * amount); };
            return rgb(mix(r), mix(g), mix(blue));
        }
        case 13:
        case 30: return mapTone(src, layer.mapping->data(), type == 30);
        case 14:
        case 24: {
            const auto &lut = *layer.adjustmentLut;
            return rgb(lut[r], lut[g], lut[blue]);
        }
        case 15: {
            const int temp = a - 100, tint = b - 100;
            return rgb(r + temp + tint / 2, g - tint, blue - temp + tint / 2);
        }
        case 16: {
            const int v = (r * 299 + g * 587 + blue * 114) / 1000 >= a ? 255 : 0;
            return rgb(v, v, v);
        }
        case 17: {
            const double step = 255.0 / (a - 1);
            const auto posterize = [step](int x) { return int(std::round(x / step) * step); };
            return rgb(posterize(r), posterize(g), posterize(blue));
        }
        case 27: {
            const double lum = (r * .299 + g * .587 + blue * .114) / 255.0;
            const double shadows = a / 100.0 * std::max(0.0, 1.0 - lum / .7);
            const double highlights = b / 100.0 * std::max(0.0, (lum - .3) / .7);
            const double factor = 1.0 + shadows * .8 - highlights * .5;
            return rgb(int(r * factor), int(g * factor), int(blue * factor));
        }
        case 28: {
            const int high = std::max({r, g, blue}), low = std::min({r, g, blue});
            if (high == low || a == 100) return src;
            const double amount = (a - 100) / 100.0 * (1.0 - double(high - low) / high);
            const double lum = r * .299 + g * .587 + blue * .114;
            const auto vibrance = [&](int x) { return int(lum + (x - lum) * (1.0 + amount)); };
            return rgb(vibrance(r), vibrance(g), vibrance(blue));
        }
        case 34: {
            if (y % a) return src;
            const double dark = 1.0 - b / 100.0 * .6;
            return rgb(int(r * dark), int(g * dark), int(blue * dark));
        }
        default: return src;
        }
    }
};
} // namespace reverie::desktop
