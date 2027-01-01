// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace reverie::desktop {

struct StampHatching {
    enum Style { Parallel, Perpendicular, MinusFirst, PlusFirst, Moire };
    bool enabled = false;
    float angle = -60, separation = 6, thickness = 1, originX = 50, originY = 50;
    Style style = Parallel;
    int intervals = 2;
    bool antialias = false, subpixel = false, background = false, randomCross = false;
    // -1 denotes an unchecked Krita option. Zero is a checked, constant zero response.
    float angleScale = -1, separationScale = -1, thicknessScale = -1, crossScale = -1;

    bool valid() const
    {
        const auto strength = [](float a) { return a == -1 || (a >= 0 && a <= 1); };
        return angle >= -90 && angle <= 90 && separation >= 1 && separation <= 30 &&
               thickness >= 1 && thickness <= 30 && std::abs(originX) <= 300 && std::abs(originY) <= 300 &&
               style >= Parallel && style <= Moire && intervals >= 2 && intervals <= 7 &&
               strength(angleScale) && strength(separationScale) && strength(thicknessScale) &&
               strength(crossScale) && (!randomCross || crossScale >= 0);
    }
};

// The grid lives in document space. A dab only gates coverage, so neighboring dabs never
// restart the stripes. Compute up to three line normals once per impression, outside the scan.
class HatchPattern {
    struct Band {
        float nx, ny, phase, inverse, gap;
    };
    std::array<Band, 3> m_lines;
    int m_count = 0;
    bool m_smooth;
    float m_radius;

public:
    HatchPattern(const StampHatching &h, float turn, float spacing, float width, float cross)
        : m_smooth(h.antialias)
    {
        // Unchecked thickness has a factor of 0.5 in KisHatchingStandardOptions.
        m_radius = .5f * std::max(1.f, std::round(h.thickness * (width < 0 ? .5f : width)));
        float gap = h.separation;
        if (spacing >= 0) {
            // A knot exactly on the boundary belongs to the lower interval.
            const int i = std::max(0, int(std::ceil(spacing * h.intervals)) - 1);
            gap = std::ldexp(gap, (h.intervals - 1) / 2 - i);
        }
        const auto add = [&](float degrees) {
            const double angle = std::remainder(double(degrees), 180.) * (3.14159265358979323846 / 180.);
            const float nx = float(-std::sin(angle)), ny = float(std::cos(angle));
            const auto clean = [](float n) { return std::abs(n) < 1e-6f ? 0.f : n; };
            const float pitch = h.subpixel || ny < 1e-6f ? gap : std::max(1.f, std::floor(gap / ny)) * ny;
            m_lines[m_count++] = {clean(nx), clean(ny), clean(nx) * h.originX + clean(ny) * h.originY,
                                  1.f / pitch, pitch};
        };
        switch (h.style) {
        case StampHatching::Parallel:
            break;
        case StampHatching::Perpendicular:
            if (cross < 0 || cross > .5f) add(h.angle + 90);
            break;
        case StampHatching::MinusFirst:
        case StampHatching::PlusFirst: {
            const float offset = h.style == StampHatching::MinusFirst ? -45.f : 45.f;
            if (cross < 0 || cross > .33f) add(h.angle + offset);
            if (cross < 0 || cross > .67f) add(h.angle - offset);
            break;
        }
        case StampHatching::Moire:
            add(h.angle + (cross < 0 ? -10.f : 360.f * cross));
            break;
        }
        if (turn >= 0) add(2 * h.angle + 360.f * turn);
        else if (h.style != StampHatching::Moire) add(h.angle);
    }

    float coverage(float x, float y) const
    {
        float alpha = 0;
        for (int i = 0; i < m_count; ++i) {
            const auto &line = m_lines[i];
            if (2 * m_radius >= line.gap) return 1;
            const float offset = x * line.nx + y * line.ny - line.phase;
            const float distance = offset - std::round(offset * line.inverse) * line.gap;
            if (m_smooth) alpha = std::max(alpha, m_radius + .5f - std::abs(distance));
            // Include just one of two pixel centers lying exactly on opposite edges.
            else if (distance >= -m_radius && distance < m_radius) return 1;
        }
        return std::min(alpha, 1.f);
    }
};

} // namespace reverie::desktop
