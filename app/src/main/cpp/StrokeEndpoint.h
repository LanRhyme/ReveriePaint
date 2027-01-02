// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "StrokeEndpointPolicy.h"
#include <brushengine/kis_paint_information.h>
#include <kis_distance_information.h>
#include <QLineF>

namespace reverie::endpoint {

inline bool uncovered(const KisDistanceInformation *distance, const QPointF &pos, qreal diameter)
{
    if (!distance) return false;
    const bool painted = distance->hasLastPaintInformation();
    return uncovered(painted, painted ? QLineF(distance->lastPosition(), pos).length() : 0.,
                     diameter, painted ? distance->lastPaintInformation().pressure() : 1.);
}

} // namespace reverie::endpoint
