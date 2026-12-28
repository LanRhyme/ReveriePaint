// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {

// Return a nonzero side only when the whole rectangle is clamped to one color.
// Test its corners outside the pixel centers to leave a rounding margin.
int constantSide(float x0, float y0, float x1, float y1, float dx, float dy, bool symmetric)
{
    const auto a = dx * x0, b = dx * x1;
    const auto c = dy * y0, d = dy * y1;
    if (std::max(a, b) + std::max(c, d) <= (symmetric ? -1.f : 0.f)) return symmetric ? 1 : -1;
    if (std::min(a, b) + std::min(c, d) >= 1.f) return 1;
    return 0;
}

// Interpolate associated sRGB so hidden RGB cannot tint translucent stops.
// The 4096-step integer path preserves the original two-color rounding.
Pixel interpolate(Pixel first, Pixel last, unsigned i, unsigned steps)
{
    const unsigned a = (first >> 24) * (steps - i);
    const unsigned b = (last >> 24) * i;
    const unsigned total = a + b;
    const unsigned alpha = (total + steps / 2) / steps;
    const auto channel = [&](int shift) {
        const auto ca = (first >> shift) & 255;
        const auto cb = (last >> shift) & 255;
        return ((ca * a + cb * b + total / 2) / total) << shift;
    };
    return alpha ? (alpha << 24) | channel(16) | channel(8) | channel(0) : 0;
}

} // namespace

void DesktopRaster::Gradient::prepare(Kind shape, Spread spread, const float *stops, const Pixel *values, int count)
{
    dx = dy = radius = scale = 0;
    denominator = angle = 0;
    kind = shape;
    repeat = spread;
    if (count == 2 && stops[0] == 0 && stops[1] == 1) {
        stopCount = 0;
        for (int i = 0; i <= Steps; ++i) ramp[i] = interpolate(values[0], values[1], i, Steps);
        return;
    }
    stopCount = count;
    std::copy_n(stops, count, positions);
    std::copy_n(values, count, colors);
    // Index the next stop, not just its sampled color. Adjacent stops may be
    // closer than one lookup interval and must still produce a sharp edge.
    int right = 0;
    for (int i = 0; i <= Steps; ++i) {
        const float t = float(i) / Steps;
        while (right < count && positions[right] < t) ++right;
        stopAt[i] = uint8_t(right);
    }
}

Pixel DesktopRaster::Gradient::colorAt(float t) const
{
    if (!stopCount) return ramp[int(t * Steps + .5f)];
    int right = stopAt[int(t * Steps)];
    while (right < stopCount && positions[right] < t) ++right;
    if (!right) return colors[0];
    if (right == stopCount) return colors[right - 1];
    const float start = positions[right - 1];
    const float fraction = (t - start) / (positions[right] - start);
    return interpolate(colors[right - 1], colors[right], unsigned(fraction * Steps + .5f), Steps);
}

void DesktopRaster::beginGradient(Pixel endColor)
{
    constexpr float stops[] = {0, 1};
    const Pixel colors[] = {m_color, endColor};
    const auto kind = m_brush == RadialGradient ? Gradient::Radial : Gradient::Linear;
    m_gradient.prepare(kind, Gradient::Pad, stops, colors, 2);
}

bool DesktopRaster::beginGradientStroke(float x, float y, int kind, int repeat,
                                        const float *positions, const Pixel *colors, int count)
{
    // Repositioning the axis can move its anchor past the canvas edge. Match captured pointer bounds.
    if (!editable() || !(std::abs(x) <= 1048576 && std::abs(y) <= 1048576) ||
        kind < Gradient::Linear || kind > Gradient::Diamond || repeat < Gradient::Pad || repeat > Gradient::Mirror ||
        !positions || !colors || count < 2 || count > MaxGradientStops) return false;
    for (int i = 0; i < count; ++i) {
        const auto p = positions[i];
        if (!(p >= 0 && p <= 1) || (i && p <= positions[i - 1])) return false;
    }
    m_brush = kind == Gradient::Radial ? RadialGradient : LinearGradient;
    m_last = {x, y, 1};
    m_copyCount = 0;
    m_gradient.prepare(Gradient::Kind(kind), Gradient::Spread(repeat), positions, colors, count);
    return true;
}

void DesktopRaster::moveGradient(float x, float y)
{
    const float dx = x - m_last.x;
    const float dy = y - m_last.y;
    if (dx == m_gradient.dx && dy == m_gradient.dy) return;

    const float squared = dx * dx + dy * dy;
    const float oldRadius = m_gradient.radius;
    const double oldAngle = m_gradient.angle;
    const double oldDenominator = m_gradient.denominator;
    const float oldX = m_gradient.dx * m_gradient.scale;
    const float oldY = m_gradient.dy * m_gradient.scale;
    m_gradient.dx = dx;
    m_gradient.dy = dy;
    // A tap or returning to the anchor restores the original layer.
    if (squared < 1e-6f) {
        appendOrCoalesce(m_dirty, m_extent);
        m_gradient.radius = m_gradient.scale = 0;
        m_extent = {};
        return;
    }

    m_gradient.radius = std::sqrt(squared);
    const auto kind = m_gradient.kind;
    const bool radial = kind == Gradient::Radial;
    m_gradient.scale = radial ? 1.f / m_gradient.radius : 1.f / squared;
    const auto preciseSquared = double(dx) * dx + double(dy) * dy;
    m_gradient.denominator = radial ? std::sqrt(preciseSquared) : preciseSquared;
    if (kind == Gradient::Conical) m_gradient.angle = std::atan2(double(dy), double(dx));
    const auto rect = editBounds();
    m_extent = rect;
    // Pointer batches update geometry and bounded dirty regions only. The
    // projection samples the most recent geometry when a frame is requested.
    if (oldRadius == 0) {
        appendOrCoalesce(m_dirty, rect);
    } else if (kind == Gradient::Conical) {
        if (m_gradient.angle != oldAngle) appendOrCoalesce(m_dirty, rect);
    } else if (radial && oldRadius == m_gradient.radius && oldDenominator == m_gradient.denominator) {
        return;
    } else if (m_gradient.repeat != Gradient::Pad) {
        // A repeat period change also affects pixels beyond the end handle.
        appendOrCoalesce(m_dirty, rect);
    } else if (radial || kind == Gradient::Diamond) {
        // Padded diamonds fit within the same circle as radial gradients.
        const float radius = std::max(oldRadius, m_gradient.radius);
        const int left = std::max(rect.x, int(std::floor(m_last.x - radius)));
        const int top = std::max(rect.y, int(std::floor(m_last.y - radius)));
        const int right = std::min(rect.x + rect.w, int(std::ceil(m_last.x + radius)));
        const int bottom = std::min(rect.y + rect.h, int(std::ceil(m_last.y + radius)));
        appendOrCoalesce(m_dirty, {left, top, right - left, bottom - top});
    } else {
        // Skip the unchanged, clamped tails of the previous and current linear
        // ramps. The cost of classifying at most 128 cells is independent of DPI.
        const int rows = std::min(int(DirtyRectList::kCapacity), rect.h);
        const int columns = std::min(16, rect.w);
        const float newX = dx * m_gradient.scale;
        const float newY = dy * m_gradient.scale;
        for (int row = 0; row < rows; ++row) {
            const int y0 = rect.y + row * rect.h / rows;
            const int y1 = rect.y + (row + 1) * rect.h / rows;
            int left = rect.x + rect.w, right = rect.x;
            for (int column = 0; column < columns; ++column) {
                const int x0 = rect.x + column * rect.w / columns;
                const int x1 = rect.x + (column + 1) * rect.w / columns;
                const auto side = [&](float vx, float vy) {
                    return constantSide(x0 - m_last.x, y0 - m_last.y, x1 - m_last.x, y1 - m_last.y,
                                        vx, vy, kind == Gradient::Symmetric);
                };
                const int previous = side(oldX, oldY);
                if (previous && previous == side(newX, newY)) continue;
                left = std::min(left, x0);
                right = x1;
            }
            appendOrCoalesce(m_dirty, {left, y0, right - left, y1 - y0});
        }
    }
}

float DesktopRaster::Gradient::position(float x, float y) const
{
    if (kind == Conical) {
        // Match Android's QConicalGradient(center, -QLineF(start, end).angle()).
        // The closed turn ignores spread and ends on its seam.
        constexpr double tau = 6.2831853071795864769;
        const auto turn = (std::atan2(double(y), double(x)) + angle) / tau;
        return float(1 - (turn - std::floor(turn)));
    }
    if (repeat == Pad) {
        float distance = x * dx + y * dy;
        if (kind == Radial) distance = std::sqrt(x * x + y * y);
        if (kind == Symmetric) distance = std::abs(distance);
        if (kind == Diamond) distance = std::abs(distance) + std::abs(y * dx - x * dy);
        return std::clamp(distance * scale, 0.f, 1.f);
    }
    // Avoid losing the fractional phase of short periods on large documents.
    double distance = double(x) * dx + double(y) * dy;
    if (kind == Radial) distance = std::sqrt(double(x) * x + double(y) * y);
    if (kind == Diamond) distance = std::abs(distance) + std::abs(double(y) * dx - double(x) * dy);
    const double t = distance / denominator;
    // A symmetric ramp runs from -direction to +direction around the anchor.
    // Its two padded halves already mirror each other, so both spreads coincide.
    if (repeat == Loop && kind != Symmetric) return float(t - std::floor(t));
    const double phase = t - 2 * std::floor(t * .5);
    return float(phase <= 1 ? phase : 2 - phase);
}

Pixel DesktopRaster::gradientPixel(Pixel dst, int x, int y) const
{
    // A pending full-frame refresh may include areas outside the active selection.
    if (x < m_extent.x || x >= m_extent.x + m_extent.w ||
        y < m_extent.y || y >= m_extent.y + m_extent.h) return dst;
    const float dx = x + .5f - m_last.x;
    const float dy = y + .5f - m_last.y;
    const auto color = m_gradient.colorAt(m_gradient.position(dx, dy));
    return paintOver(dst, color, color >> 24);
}
} // namespace reverie::desktop
