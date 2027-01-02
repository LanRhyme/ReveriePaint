// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cmath>

namespace reverie::endpoint {

enum class Action { Skip, Update, Append };

inline Action classify(double distance, double spacing, bool terminal, bool alreadyPainted)
{
    if (!std::isfinite(distance) || distance < 0.) return Action::Skip;
    if (terminal) return distance == 0. ? Action::Update : Action::Append;
    if (distance == 0. || (distance < spacing && alreadyPainted)) return Action::Skip;
    return distance < spacing ? Action::Update : Action::Append;
}

// A dab can cover the endpoint without being centred on it. Only fill a gap
// outside the footprint of the last registered dab, never every catch-up sample.
inline bool uncovered(bool painted, double distance, double diameter, double lastPressure)
{
    if (!std::isfinite(distance) || !std::isfinite(diameter) || diameter <= 0.) return false;
    if (!painted) return true;
    const double radius = .5 * diameter * std::clamp(lastPressure, .05, 1.);
    return distance > std::max(.5, radius);
}

} // namespace reverie::endpoint
