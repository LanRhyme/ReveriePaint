// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// Order follows maskBlendIds. The secondary tip modifies only the primary stroke's opacity.
unsigned blendMask(int dst, int src, int mode)
{
    switch (mode) {
    case 0: return PixelAlpha::premultiply(dst, src);
    case 1: return std::min(dst, src);
    case 2: return dst < 128 ? PixelAlpha::premultiply(2 * dst, src)
                             : 255 - PixelAlpha::premultiply(2 * (255 - dst), 255 - src);
    case 3: return src == 255 ? 255 : std::min(255, (dst * 255 + (255 - src) / 2) / (255 - src));
    case 4: return !src ? 0 : std::max(0, 255 - ((255 - dst) * 255 + src / 2) / src);
    case 5: return std::min(255, dst + src);
    case 6: return std::max(0, dst + src - 255);
    case 7: return dst + src >= 255 ? 255 : 0;
    case 8: return std::clamp(3 * dst - 2 * (255 - src), 0, 255);
    case 9: return std::max(0, dst - src);
    default: return dst;
    }
}

// Sample at document pixel centers. Interpolate across the wrap, including one-pixel tiles.
int patternAt(const DesktopRaster::BrushSurface &surface, int x, int y, bool alpha = false)
{
    const int w = surface.patternWidth, h = surface.patternHeight;
    const auto *tile = alpha ? surface.patternAlpha.data() : surface.pattern.data();
    if (surface.scale == 1.f) return tile[(y % h) * w + x % w];
    const float u = (x + .5f) / surface.scale - .5f, v = (y + .5f) / surface.scale - .5f;
    const int left = int(std::floor(u)), top = int(std::floor(v));
    const int x0 = (left + w) % w, x1 = (x0 + 1) % w;
    const auto row = [&](int i) {
        const auto *pixels = tile + i * w;
        return pixels[x0] + (u - left) * (pixels[x1] - pixels[x0]);
    };
    const int y0 = (top + h) % h;
    const float first = row(y0), last = row((y0 + 1) % h);
    return int(first + (v - top) * (last - first) + .5f);
}
// Codes follow brushTextureModes. Soft texturing moves the pattern toward
// the neutral value of each operator instead of reducing the incoming dab.
int textureAlpha(const DesktopRaster::BrushSurface &s, int dab, int sample, float strength)
{
    if (!dab) return 0;
    const int mode = s.textureMode;
    const bool soft = s.textureSoft;
    const bool height = mode == 12 || mode == 13;
    const int q = int(strength * (height ? 252.45f : 255.f) + .5f);
    const int inverse = 255 - q;
    const auto mul = [](int x, int y) { return int(PixelAlpha::premultiply(x, y)); };
    const int dimmed = mul(sample, q);
    const int screened = sample + inverse - mul(sample, inverse);
    if (mode == 0) {
        if (soft) return mul(dab, screened);
        // Single rounding of the three factors, as in the 8-bit masking operator.
        const int n = dab * sample * q + 32603;
        return (n + (n >> 7)) >> 16;
    }
    if (mode == 1) return std::max(0, dab - (soft ? dimmed : sample + inverse));
    if (mode >= 12) {
        // The 99% cap above keeps the height divisor positive. Do not clamp
        // the raised height until after applying the pattern and the linear floor.
        const int base = height ? (255 * dab + inverse / 2) / inverse - (soft ? 0 : inverse)
                                : soft ? dab + 9 * q * dab / 255 : 10 * q * dab / 255;
        const int cut = soft ? dimmed : sample;
        const int floor = (mode == 13 || mode == 15) ? base * (255 - cut) / 255 : 0;
        return std::clamp(std::max(base - cut, floor), 0, 255);
    }
    const int dst = soft ? dab : mul(dab, q);
    const int src = !soft ? sample : (mode == 6 || mode == 8 || mode == 11) ? dimmed : screened;
    if (mode == 5 && dst == 127) return src;
    if (mode == 6 && !dst) return 0;
    if (mode == 7 && dst == 255) return 255;
    if (mode == 10) return dst + src <= 255 ? 0 : soft ? dst + q - mul(dst, q) : 255;
    return blendMask(dst, src, mode - 3);
}

Pixel textureLightness(Pixel ink, int sample, float strength)
{
    const int r = (ink >> 16) & 255, g = (ink >> 8) & 255, b = ink & 255;
    const double hi = std::max({r, g, b}), lo = std::min({r, g, b});
    const double light = (hi + lo) * .5;
    const double t = .5 + strength * (sample / 255. - .5);
    const double next = std::clamp((4 * light - 255) * t + (510 - 4 * light) * t * t, 0., 255.);
    // Scale chroma about the new lightness to keep saturated colors in gamut.
    const double scale = hi == lo ? 0. : std::min(1., std::min(next, 255 - next) / (hi - light));
    const auto channel = [&](int c) { return Pixel(next + (c - light) * scale + .5); };
    return (ink & 0xff000000u) | (channel(r) << 16) | (channel(g) << 8) | channel(b);
}

unsigned textureGradient(Pixel &ink, Pixel background, int sample, int opacity, int dab, float strength)
{
    // The desktop brush gradient runs from the current ink to the secondary color.
    // The user-selected stroke opacity is applied only after this operation.
    const int q = int(strength * 255 + .5f);
    const int a = (255 - sample) * 255;
    const int b = sample * int(background >> 24);
    const int total = a + b;
    const int mapped = std::min(dab, int(PixelAlpha::premultiply((total + 127) / 255, opacity)));
    const int from = (255 - q) * dab, to = q * mapped;
    const int weight = from + to;
    if (!weight) return 0;
    if (to) {
        const auto channel = [&](int shift) {
            const int c = (ink >> shift) & 255, end = (background >> shift) & 255;
            const int value = (c * a + end * b + total / 2) / total;
            return Pixel((c * from + value * to + weight / 2) / weight);
        };
        ink = (ink & 0xff000000u) | (channel(16) << 16) | (channel(8) << 8) | channel(0);
    }
    return (weight + 127) / 255;
}
} // namespace

int64_t DesktopRaster::configureSurface(BrushSurface surface)
{
    if ((surface.pattern.empty() && surface.mask.empty() && surface.primary.empty()) ||
        !(surface.scale >= .2f && surface.scale <= 4 && surface.ratio >= .1f && surface.ratio <= 3 &&
          surface.spacing >= .02f && surface.spacing <= 1.5f && surface.angle >= 0 && surface.angle <= 360 &&
          surface.blend >= 0 && surface.blend <= 9 && surface.scatter >= 0 && surface.scatter <= 1 &&
          surface.textureMode >= 0 && surface.textureMode <= 15 &&
          surface.textureStrength >= 0 && surface.textureStrength <= 1 &&
          (surface.textureMinimum == -1 || (surface.textureMinimum >= 0 && surface.textureMinimum <= 1)))) return 0;
    if (surface.mask.mode != TipPipe::Static && !surface.mask.prepare()) return 0;
    if (!surface.primary.empty() && !surface.primary.prepare()) return 0;
    m_loadedSurface = std::make_shared<BrushSurface>(std::move(surface));
    m_surfaceKey = m_surfaceKey == INT64_MAX ? 1 : m_surfaceKey + 1;
    return m_surfaceKey;
}

bool DesktopRaster::startSurfaceMask(float size)
{
    if (!((m_brush >= Round && m_brush <= Eraser) || (m_brush >= Calligraphy && m_brush <= Pigment) ||
          m_brush == StampBrush)) return false;
    const auto &s = *m_surface;
    if (!s.primary.empty() && m_brush != StampBrush) return false;
    if (!s.mask.empty()) {
        try {
            if (!m_maskTip) m_maskTip.reset(new Stamp);
            m_maskCoverage.resize(m_coverage.size());
        } catch (...) {
            return false;
        }
        const float diameter = size * s.ratio;
        // Keep the same off-canvas step bound as a sampled primary tip.
        m_maskTip->prepare(s.mask.width, s.mask.height, s.mask.pixels.data(), diameter,
                           std::max(s.spacing, .025f / diameter), false, s.mask.maximum);
        m_maskTip->flipX = s.flipX;
        m_maskTip->flipY = s.flipY;
        if (!m_freehand.image && (s.flipX || s.flipY || s.scatter || s.mask.mode == TipPipe::Random)) {
            m_maskTip->seed = ++m_maskStrokeSequence * 0x9e3779b97f4a7c15ULL;
        }
        startStamp(*m_maskTip, m_maskCoverage, s.angle, s.scatter, s.scatterBothAxes);
    }
    return true;
}

uint8_t DesktopRaster::pressureTextureAlpha(uint8_t alpha, int x, int y, float pressure, DabFlow flow)
{
    const auto &s = *m_surface;
    const float factor = s.textureMinimum + (1.f - s.textureMinimum) * pressure;
    const float strength = s.textureStrength * factor;
    if (!s.colorTexture()) return uint8_t(textureAlpha(s, alpha, patternAt(s, x, y), strength));

    // Color needs the strength of the dab that contributed the coverage. At
    // low flow, weight the previous strength by the opacity already deposited.
    const int at = y * m_current.width + x;
    const int prior = m_coverage[at];
    const int depth = int(strength * 255 + .5f);
    if (flow.amount == 1) {
        if (alpha > prior) m_textureDepth[at] = uint8_t(depth);
    } else {
        const int next = flow.accumulate(prior, alpha);
        if (next > prior) {
            m_textureDepth[at] = uint8_t((prior * m_textureDepth[at] + (next - prior) * depth + next / 2) / next);
        }
    }
    return alpha;
}

unsigned DesktopRaster::surfaceInk(unsigned coverage, int at, Pixel &ink) const
{
    if (!coverage) return 0;
    const auto &s = *m_surface;
    if (!s.mask.empty()) coverage = blendMask(coverage, m_maskCoverage[at], s.blend);
    if (!coverage || s.pattern.empty() || (s.pressureTexture() && !s.colorTexture())) return coverage;
    const int x = at % m_current.width, y = at / m_current.width;
    const int sample = patternAt(s, x, y);
    if (!s.colorTexture()) return textureAlpha(s, coverage, sample, s.textureStrength);
    const float strength = s.pressureTexture() ? m_textureDepth[at] / 255.f : s.textureStrength;
    const int opacity = s.patternAlpha.empty() ? 255 : patternAt(s, x, y, true);
    if (s.textureMode == 2) {
        ink = textureLightness(ink, sample, strength);
        return std::min(int(coverage), opacity);
    }
    return textureGradient(ink, s.textureBackground, sample, opacity, coverage, strength);
}
} // namespace reverie::desktop
