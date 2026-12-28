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
unsigned patternAt(const DesktopRaster::BrushSurface &surface, int x, int y)
{
    const int w = surface.patternWidth, h = surface.patternHeight;
    const auto *tile = surface.pattern.data();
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
    return unsigned(first + (v - top) * (last - first) + .5f);
}
} // namespace

int64_t DesktopRaster::configureSurface(BrushSurface surface)
{
    if ((surface.pattern.empty() && surface.mask.empty()) ||
        !(surface.scale >= .2f && surface.scale <= 4 && surface.ratio >= .1f && surface.ratio <= 3 &&
          surface.spacing >= .02f && surface.spacing <= 1.5f && surface.angle >= 0 && surface.angle <= 360 &&
          surface.blend >= 0 && surface.blend <= 9 && surface.scatter >= 0 && surface.scatter <= 1 &&
          (surface.textureMinimum == -1 || (surface.textureMinimum >= 0 && surface.textureMinimum <= 1)))) return 0;
    m_loadedSurface = std::make_shared<BrushSurface>(std::move(surface));
    m_surfaceKey = m_surfaceKey == INT64_MAX ? 1 : m_surfaceKey + 1;
    return m_surfaceKey;
}

bool DesktopRaster::startSurfaceMask(float size)
{
    if (!((m_brush >= Round && m_brush <= Eraser) || (m_brush >= Calligraphy && m_brush <= Pigment) ||
          m_brush == StampBrush)) return false;
    const auto &s = *m_surface;
    if (!s.mask.empty()) {
        try {
            if (!m_maskTip) m_maskTip.reset(new Stamp);
            m_maskCoverage.resize(m_coverage.size());
        } catch (...) {
            return false;
        }
        const float diameter = size * s.ratio;
        // Keep the same off-canvas step bound as a sampled primary tip.
        m_maskTip->prepare(s.maskWidth, s.maskHeight, s.mask.data(), diameter,
                           std::max(s.spacing, .025f / diameter), false);
        m_maskTip->flipX = s.flipX;
        m_maskTip->flipY = s.flipY;
        m_maskTip->scatterBothAxes = s.scatterBothAxes;
        m_maskTip->normalX = 0;
        m_maskTip->normalY = 1;
        if (s.flipX || s.flipY || s.scatter) {
            m_maskTip->seed = ++m_maskStrokeSequence * 0x9e3779b97f4a7c15ULL;
            m_maskTip->dabIndex = 0;
        }
        startStamp(*m_maskTip, m_maskCoverage, s.angle, s.scatter);
    }
    return true;
}

uint8_t DesktopRaster::pressureTextureAlpha(uint8_t alpha, int x, int y, float pressure) const
{
    const auto &s = *m_surface;
    // The cached pattern already includes the chosen strength. Pressure scales
    // the reduction from white, not the remaining coverage or the brush flow.
    const float factor = s.textureMinimum + (1.f - s.textureMinimum) * pressure;
    const unsigned reduction = unsigned((255 - patternAt(s, x, y)) * factor + .5f);
    return PixelAlpha::premultiply(alpha, 255 - reduction);
}

unsigned DesktopRaster::surfaceAlpha(unsigned coverage, int at) const
{
    if (!coverage) return 0;
    const auto &s = *m_surface;
    if (!s.mask.empty()) coverage = blendMask(coverage, m_maskCoverage[at], s.blend);
    // The pressure-controlled pattern has already been applied to each primary dab.
    if (!s.pattern.empty() && !s.pressureTexture()) {
        const unsigned value = patternAt(s, at % m_current.width, at / m_current.width);
        coverage = PixelAlpha::premultiply(coverage, value);
    }
    return coverage;
}
} // namespace reverie::desktop
