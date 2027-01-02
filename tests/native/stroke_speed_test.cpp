// SPDX-License-Identifier: GPL-3.0-or-later
// Build with the same Krita include directories as ReverieCore, Qt6Widgets and Qt6Xml.
#include "../../app/src/main/cpp/StrokePaintInfo.h"
#include <cassert>
#include <cmath>

int main()
{
    reverie::StrokeSpeedSmoother speed;
    speed.reset(QPointF(10., 10.), 0., true);
    double fast = 0.;
    for (int i = 1; i <= 32; ++i) fast = speed.next(QPointF(10. + 4 * i, 10.), i * .004);
    assert(std::abs(fast - 1.) < .001);
    const double mean = speed.meanDtMs();

    // A stationary lift must not alter the speed used by the existing dab.
    assert(speed.next(QPointF(138., 10.), .128) == fast);
    const double last = speed.next(QPointF(138.01, 10.), .128);
    assert(std::isfinite(last) && last >= 0. && last <= fast);
    assert(speed.meanDtMs() == mean);
    assert(speed.next(QPointF(142., 10.), 1.) == 0.);
}
