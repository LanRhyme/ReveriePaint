// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace reverie::desktop {

struct StampCurveBrush {
    static constexpr int MaxHistory = 300;
    bool enabled = false;
    int history = 30;
    bool connect = false, smoothing = false;
    float opacity = 1, widthScale = 1, opacityScale = 1;

    bool valid() const
    {
        const auto unit = [](float v) { return v >= 0 && v <= 1; };
        return history >= 2 && history <= MaxHistory && unit(opacity) && unit(widthScale) && unit(opacityScale);
    }
};

// Only endpoints of completed segments enter the history. Keep it in the original
// canvas coordinates and mirror the resulting line segments together with the base stroke.
class CurveHistory {
    struct XY { float x, y; };
    std::array<XY, StampCurveBrush::MaxHistory> m_points;
    int m_first = 0, m_size = 0;

    static float bend(XY a, XY b, XY c)
    {
        return std::hypot(a.x - 2 * b.x + c.x, a.y - 2 * b.y + c.y);
    }

public:
    void reset() { m_first = m_size = 0; }

    void append(float x, float y, int limit)
    {
        if (m_size < limit) {
            m_points[m_size++] = {x, y};
        } else {
            m_points[m_first] = {x, y};
            m_first = (m_first + 1) % limit;
        }
    }

    template<class Line>
    void trace(const StampCurveBrush &brush, float width, int copies, const Line &line) const
    {
        if (m_size < brush.history) return;
        const auto at = [&](int i) { return m_points[(m_first + i) % m_size]; };
        const XY a = at(0), d = at(m_size - 1);
        const XY b = at(brush.smoothing ? m_size / 2 : m_size / 3);
        const XY c = at(2 * (m_size / 3));
        // A chord has error <= max(|B''|) / (8 * segments^2). Target a quarter
        // pixel and bound redundant round-cap scans for very wide mirrored strokes.
        const float curvature = brush.smoothing ? bend(a, b, d) : 3 * std::max(bend(a, b, c), bend(b, c, d));
        const int limit = std::clamp(int(1048576.f / ((width + 2) * (width + 2) * copies)), 1, 128);
        const int count = std::clamp(int(std::ceil(std::sqrt(curvature))), 1, limit);
        XY last = a;
        for (int i = 1; i <= count; ++i) {
            const float t = float(i) / count, s = 1 - t;
            const auto value = [&](float a0, float b0, float c0, float d0) {
                if (brush.smoothing) return s * s * a0 + 2 * s * t * b0 + t * t * d0;
                return s * s * (s * a0 + 3 * t * b0) + t * t * (3 * s * c0 + t * d0);
            };
            const XY next{value(a.x, b.x, c.x, d.x), value(a.y, b.y, c.y, d.y)};
            line(last.x, last.y, next.x, next.y);
            last = next;
        }
    }
};

} // namespace reverie::desktop
