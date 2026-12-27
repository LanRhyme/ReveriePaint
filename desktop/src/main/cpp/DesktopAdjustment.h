// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <algorithm>
#include <cmath>

namespace reverie::desktop {
// Same filter IDs and RGB8 channel math as ReverieCoreFilterKernels. Adjustments
// never touch alpha. Signed controls are offset by the range minimum in LayerAdjustment.kt.
struct Adjustment {
    int type, a, b, c;

    explicit Adjustment(Pixel value)
        : type(value >> 24), a((value >> 16) & 255), b((value >> 8) & 255), c(value & 255) {}

    bool valid() const
    {
        switch (type) {
        case 1: return a <= 200 && b <= 200 && c <= 200;
        case 6:
        case 12: return a >= 1 && a <= 100 && !b && !c;
        case 14: return a < b && c >= 5 && c <= 150;
        case 15: return a <= 200 && b <= 200 && !c;
        case 16: return a >= 1 && !b && !c;
        case 17: return a >= 2 && a <= 32 && !b && !c;
        case 24: return a <= 60 && b >= 10 && b <= 150 && !c;
        case 27: return a <= 100 && b <= 100 && !c;
        case 28: return a <= 200 && !b && !c;
        case 34: return a >= 2 && a <= 12 && b <= 100 && !c;
        default: return false;
        }
    }

    // Gamma is in steps of 0.02. Compute this table once when a filter configuration changes.
    void prepare(Layer &layer) const
    {
        if (layer.adjustmentLut || (type != 14 && type != 24)) return;
        auto table = std::make_shared<std::array<uint8_t, 256>>();
        const double inverseGamma = 50.0 / (type == 14 ? c : b);
        const double exposure = type == 24 ? std::pow(2.0, (a - 30) / 10.0) : 1.0;
        for (int i = 0; i < 256; ++i) {
            const double unit = type == 14 ? double(i - a) / (b - a) : (i / 255.0) * exposure;
            (*table)[i] = uint8_t(std::pow(std::clamp(unit, 0.0, 1.0), inverseGamma) * 255);
        }
        layer.adjustmentLut = std::move(table);
    }

    Pixel apply(Pixel src, const Layer &layer, int y) const
    {
        const int r = (src >> 16) & 255, g = (src >> 8) & 255, blue = src & 255;
        const auto rgb = [src](int red, int green, int blue) {
            return (src & 0xff000000u) | (std::clamp(red, 0, 255) << 16) |
                   (std::clamp(green, 0, 255) << 8) | std::clamp(blue, 0, 255);
        };
        switch (type) {
        case 1:
            return rgb(r + int((a - 100) * 1.28), g + int((b - 100) * 1.28), blue + int((c - 100) * 1.28));
        case 6:
        case 12: {
            const double amount = a / 100.0;
            const int gray = (r * 299 + g * 587 + blue * 114) / 1000;
            const auto mix = [&](int x) { return int(x * (1.0 - amount) + (type == 6 ? 255 - x : gray) * amount); };
            return rgb(mix(r), mix(g), mix(blue));
        }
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
