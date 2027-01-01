// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopStampRandom.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
using stamp_random::mixBits;
using stamp_random::unit;

Pixel sketchColor(Pixel ink, uint64_t bits)
{
    const auto channel = [&](int shift, int random) {
        return unsigned(((ink >> shift) & 255) * unit(bits, random) + .5f) << shift;
    };
    return (ink & 0xff000000u) | channel(16, 0) | channel(8, 21) | channel(0, 42);
}
} // namespace

void DesktopRaster::sketchPoint(Point p)
{
    auto &tip = *m_stamp;
    const auto &settings = tip.response.sketch;
    if (!tip.maximum || !(m_color >> 24) || !p.pressure || !m_brushFlow) return;

    const float vx = p.x - m_last.x, vy = p.y - m_last.y;
    const float length = std::hypot(vx, vy);
    if (length > 0) {
        tip.normalX = -vy / length;
        tip.normalY = vx / length;
    }
    auto &history = *tip.history;
    const auto index = history.count();
    history.add(p.x, p.y);
    const auto v = tip.vary(index, p.pressure, p.tilt, 1);
    const float zoom = tip.scale * v.size, zoomY = zoom * v.roundness;
    if (zoom * tip.width <= .01f || zoomY * tip.height <= .01f) return;
    const DabFlow flow{m_brushFlow * v.flow, int(255 * v.opacity + .5f)};
    if (!flow.limit || !flow.amount) return;
    const auto response = [&](StampCurves::Channel channel) {
        return tip.response.value(channel, p.pressure, 1.f);
    };
    const float width = std::max(.9f, settings.width * settings.widthScale * response(StampCurves::LineWidth));
    if (settings.connect) sketchLine(m_last, p, width, 1, flow, m_color);
    const float density = settings.probability * settings.densityScale * response(StampCurves::Density);
    if (!index || !density) return;
    const float offset = settings.offset * settings.offsetScale * response(StampCurves::OffsetScale);
    const auto axis = tip.axis(0, index, v);
    const float radius = settings.simple ? .5f * std::max(tip.width, tip.height) * zoom
                                         : std::max(axis.halfWidth, axis.halfHeight) * zoom;
    const auto mask = tip.sampler(tip.animated ? &m_surface->primary : nullptr, index, p.pressure);
    const auto seed = mixBits(tip.seed ^ index);
    // Large custom offsets, widths and mirror counts can amplify one dense sample into millions
    // of pixels. Limit only the decorative lines. A continuous base line is never dropped.
    int budget = 512 * 1024;
    history.neighbors(p.x, p.y, radius, [&](float x, float y, uint64_t other) {
        const float dx = x - p.x, dy = y - p.y;
        const float distance = dx * dx + dy * dy;
        if (!distance) return true;
        const float ratio = distance / (radius * radius);
        if (settings.simple) {
            if (ratio >= 1) return true;
        } else {
            // The mask gates connections. It must never leave a full-size dab on the canvas.
            const float u = (axis.xx * dx + axis.xy * dy) / zoom + mask.width * .5f;
            const float w = (axis.yx * dx + axis.yy * dy) / zoomY + mask.height * .5f;
            if (u < 0 || u >= mask.width || w < 0 || w >= mask.height || !mask.mask[int(w) * mask.width + int(u)]) {
                return true;
            }
        }
        const auto bits = mixBits(seed + other);
        const float threshold = settings.distanceDensity ? ratio / density : 1.f - density;
        if (unit(bits, 0) < threshold || (settings.distanceOpacity && ratio > .5f)) return true;
        const float ox = dx * offset, oy = dy * offset;
        const Point a{p.x + ox, p.y + oy, p.pressure};
        const Point b{(settings.magnet ? x : p.x) - ox, (settings.magnet ? y : p.y) - oy, p.pressure};
        const float span = std::abs(b.x - a.x) + std::abs(b.y - a.y);
        budget -= int((span + width + 2) * (width + 2)) * (m_copyCount + 1);
        if (budget < 0) return false;
        const auto color = settings.randomRgb ? sketchColor(m_color, mixBits(bits)) : m_color;
        sketchLine(a, b, width, settings.randomOpacity ? unit(bits, 21) : 1.f, flow, color);
        return true;
    });
}

} // namespace reverie::desktop
