// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopPenTilt.h"
#include <cstdint>

namespace reverie::desktop {

// KPP tangent parameters encode a surface normal in RGB, independently of brush opacity.
struct StampTangent {
    enum Direction { Tilt, Drawing, Rotation, Mix, Disabled };
    Direction source = Disabled;
    int red = 0, green = 2, blue = 4;
    float sensitivity = 1, mix = .5f;

    bool active() const { return source != Disabled; }
    bool needsTilt() const { return active() && source != Drawing; }
    bool needsDirection() const { return source == Drawing || source == Mix; }
    bool valid() const
    {
        return source >= Tilt && source <= Disabled && red >= 0 && red <= 5 && green >= 0 && green <= 5 &&
               blue >= 0 && blue <= 5 && sensitivity >= 0 && sensitivity <= 1 && mix >= 0 && mix <= 1;
    }

    uint32_t rgb(PenTilt tilt, double dx, double dy) const
    {
        constexpr auto pi = PenTilt::pi;
        double direction = 0., elevation = 0.;
        if (needsDirection()) direction = .75 + std::atan2(dy, dx) / (2. * pi);
        if (needsTilt()) {
            // Neither the portable pen stream nor a mouse provides barrel rotation. Use the neutral angle.
            if (source == Tilt) direction = tilt.direction();
            else if (source == Mix) direction = tilt.direction() * (1. - mix) + direction * mix;
            elevation = tilt.elevation();
        }
        // The tangent-normal paintop truncates elevation to whole degrees before projection.
        const auto height = int(90. * (1. - sensitivity + sensitivity * elevation)) * pi / 180.;
        const auto size = .5 * std::cos(height);
        const double axes[] = {.5 + size * std::sin(direction * 2 * pi),
                               .5 + size * std::cos(direction * 2 * pi), std::sin(height)};
        const auto channel = [&](int selected) {
            const double raw = axes[selected / 2];
            // Keep a neutral axis at 128 even for the residual cosine of a quarter turn.
            return uint32_t(std::lround((selected % 2 ? 1. - raw : raw) * 255. + 1e-9));
        };
        return (channel(red) << 16) | (channel(green) << 8) | channel(blue);
    }
};

} // namespace reverie::desktop
