// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cmath>

namespace reverie::desktop {

// Same screen-axis convention as StrokeTiltPolicy and KisPaintInformation. No synthetic tilt for a mouse.
struct PenTilt {
    float x = 0, y = 0, rotation = 0;

    static PenTilt at(const PenTilt *samples, int index)
    {
        return samples ? samples[index] : PenTilt{};
    }

    bool valid() const
    {
        return x >= -60 && x <= 60 && y >= -60 && y <= 60 && rotation >= -180 && rotation <= 180;
    }

    PenTilt mix(PenTilt end, double t) const
    {
        // Preserve the shortest arc when a pen crosses the signed half-turn boundary.
        double delta = double(end.rotation) - rotation;
        if (delta > 180) delta -= 360;
        if (delta <= -180) delta += 360;
        double angle = rotation + delta * t;
        if (angle > 180) angle -= 360;
        if (angle <= -180) angle += 360;
        return {float(x + (double(end.x) - x) * t), float(y + (double(end.y) - y) * t), float(angle)};
    }

    static constexpr double pi = 3.14159265358979323846;

    // Map the two projected components to Krita's normalized declination and ascension axes.
    float elevation() const
    {
        const double u = x / 60., v = y / 60.;
        const double cosine = std::sqrt((u * u + v * v) / (1 + std::min(u * u, v * v)));
        return float(std::acos(std::min(cosine, 1.)) * 2 / pi);
    }

    float direction() const
    {
        return !x && !y ? .25f : float(.5 + std::atan2(-double(x), double(y)) / (2 * pi));
    }
};

} // namespace reverie::desktop
