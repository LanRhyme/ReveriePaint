// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopAdjustment.h"
#include "ReverieCoreFilterKernels.h"
#include <cmath>
#include <stdexcept>

namespace reverie::desktop {
// Each separable pass adds its radius to the required source halo. Effects tied to the
// canvas origin or center must see the whole image, even when the latest stroke is small.
int Adjustment::margin() const
{
    const auto box = [](int r) { return std::max(1, int(r * .577)); };
    switch (type) {
    case 2: return 3 * box(a);
    case 3: return b + 1;
    case 4: case 8: case 9: return reverieFilterMargin(type);
    case 5: case 22: case 23: case 31: case 32: return MaxSide;
    case 11: case 21: case 33: return a;
    case 18: return 3 * box(b);
    case 19: return b + 3 * box(a) + 1;
    case 25: return 3 * box(b) + 2;
    case 29: return 1; // Pointwise, but uses the shared QImage channel unmixing kernel.
    case 26: return 2 * std::max(1, int(a * .7));
    default: return 0;
    }
}

void Adjustment::applyArea(Pixel *pixels, int width, int height, double scale) const
{
    // The core kernels take straight BGRA, identical to the x64 projection before presentation.
    QImage image(reinterpret_cast<uchar *>(pixels), width, height, width * 4, QImage::Format_ARGB32);
    if (image.isNull()) throw std::bad_alloc();
    const auto length = [scale](int n) { return std::max(1, int(std::lround(n * scale))); };
    double p1 = a, p2 = b, p3 = c, p4 = 0;
    switch (type) {
    case 2: case 5: case 11: case 21: case 23: case 26: case 31: case 33:
        p1 = length(a);
        break;
    case 3: case 32: p2 = length(b); break;
    case 4: case 8: case 9: p1 = a / 10.; break;
    case 18: p1 = c; p2 = length(b); p3 = a / 10.; break;
    case 19: p1 = c; p2 = std::round(b * scale); p3 = length(a); p4 = d / 100.; break;
    case 22: p2 = p3 = .5; break;
    case 25: p1 = a / 10.; p2 = length(b); break;
    case 29: {
        // Stable ORA palette indices shared with PaintingKeyColor.
        constexpr Pixel targets[] = {0xffffff, 0, 0x00ff00, 0x0000ff};
        p1 = targets[c];
        p2 = a;
        p3 = b;
        break;
    }
    default: throw std::logic_error("Unknown spatial adjustment");
    }
    reverieApplyScalarKernel(image, type, p1, p2, p3, p4);
    if (image.isNull()) throw std::bad_alloc();
    const auto *result = reinterpret_cast<const Pixel *>(image.constBits());
    if (result != pixels) std::copy_n(result, width * height, pixels);
}
} // namespace reverie::desktop
