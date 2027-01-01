// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "StrokeSpeedWindow.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace reverie::desktop {

// The packet carries one independent table per (property, input) pair. Wire order is
// shared with stampVariationPacket. Progress inputs have a span in dabs, pixels or ms.
struct StampMotionCurve {
    enum Target { Size, Opacity, Flow, Ratio, Rotation, Targets };
    enum Sensor { Speed, Fade, Distance, Time, PerStroke, Sensors };
    static constexpr int MaxSpan = 1 << 24;
    Target target;
    Sensor sensor;
    int span;
    bool repeat;
    float strength;
    std::vector<float> table;
};

// Updated once per input sample, irrespective of symmetry, clipping and dab spacing.
// Interpolate *before* wrapping a periodic interval so a segment can cross many periods.
class StampMotion {
public:
    void reset(float x, float y)
    {
        m_window.reset();
        m_start = m_end = {};
        m_lastX = m_speedX = x;
        m_lastY = m_speedY = y;
        m_speedMs = 0;
    }

    void advance(float x, float y, int elapsedMs)
    {
        m_start = m_end;
        m_end.ms = elapsedMs < 0 ? m_start.ms + 8 : std::max(m_start.ms, double(elapsedMs));
        const double travel = std::hypot(x - m_lastX, y - m_lastY);
        m_end.distance += travel;
        const double delta = m_lastX == m_speedX && m_lastY == m_speedY
            ? travel : std::hypot(x - m_speedX, y - m_speedY);
        m_lastX = x;
        m_lastY = y;
        if (delta < StrokeSpeedWindow::MinMovement) return;
        const double speed = m_window.next(delta, m_end.ms - m_speedMs);
        m_end.speed = std::min(1., speed / StrokeSpeedWindow::FullSpeedPxPerMs);
        m_speedX = x;
        m_speedY = y;
        m_speedMs = m_end.ms;
    }

    float input(const StampMotionCurve &curve, uint64_t dab, double t, float random) const
    {
        const auto mix = [t](double a, double b) { return a + (b - a) * t; };
        switch (curve.sensor) {
        case StampMotionCurve::Speed: return float(mix(m_start.speed, m_end.speed));
        case StampMotionCurve::PerStroke: return random;
        case StampMotionCurve::Fade:
            return float(curve.repeat ? dab % curve.span : std::min(dab, uint64_t(curve.span))) / curve.span;
        default: break;
        }
        const double progress = curve.sensor == StampMotionCurve::Distance
            ? mix(m_start.distance, m_end.distance) : mix(m_start.ms, m_end.ms);
        return float((curve.repeat ? std::fmod(progress, curve.span) : std::min(progress, double(curve.span))) /
                     curve.span);
    }

private:
    struct Sample { double ms = 0, distance = 0, speed = 0; };
    Sample m_start, m_end;
    double m_lastX = 0, m_lastY = 0;
    double m_speedX = 0, m_speedY = 0, m_speedMs = 0;
    StrokeSpeedWindow m_window;
};

} // namespace reverie::desktop
