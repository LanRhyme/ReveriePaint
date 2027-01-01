// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cmath>

namespace reverie::desktop {

// Same screen-axis convention as StrokeTiltPolicy and KisPaintInformation. No synthetic tilt for a mouse.
struct PenTilt {
    float x = 0, y = 0;

    static PenTilt at(const float *samples, int index)
    {
        return samples ? PenTilt{samples[2 * index], samples[2 * index + 1]} : PenTilt{};
    }

    bool valid() const { return x >= -60 && x <= 60 && y >= -60 && y <= 60; }

    PenTilt mix(PenTilt end, double t) const
    {
        return {float(x + (double(end.x) - x) * t), float(y + (double(end.y) - y) * t)};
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
