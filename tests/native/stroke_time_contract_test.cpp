/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#include "../../app/src/main/cpp/StrokeTimeContract.h"

#include <cmath>
#include <cstdio>

static int g_failures = 0;

static void check(bool ok, const char *what)
{
    if (!ok) {
        std::printf("  [FAIL] %s\n", what);
        ++g_failures;
    } else {
        std::printf("  [PASS] %s\n", what);
    }
}

int main()
{
    using reverie::StrokeTimeContract;
    check(StrokeTimeContract::toKritaMs(0.04) == 40.0, "40ms");
    check(StrokeTimeContract::toKritaMs(0.0) == 0.0, "zero");
    check(StrokeTimeContract::toKritaMs(-1.0) == 0.0, "negative");
    double shift = 0.;
    double previous = 0.008;
    for (int i = 0; i < 32; ++i) {
        previous = StrokeTimeContract::inputTime(.008, previous, false, shift);
    }
    check(previous == .008 && shift == 0., "tied MOVE/UP across batches do not advance the clock");
    check(StrokeTimeContract::inputTime(.007, previous, false, shift) == previous && shift == 0.,
          "out-of-order input cannot change the next batch time base");
    check(StrokeTimeContract::inputTime(.010, .024, true, shift) == .024,
          "resume after airbrush aligns to the last tick");
    check(std::abs(StrokeTimeContract::inputTime(.015, .024, false, shift) - .029) < 1e-9,
          "real time intervals survive the airbrush shift");
    const double legacy = 12.0 / ((0.016 - 0.008) * 1000.0);
    const double now = StrokeTimeContract::speedPxPerMs(12.0, 0.008, 0.016);
    check(now == legacy, "speed matches legacy px/ms bitwise");
    // Tied timestamps are legal at pen-up. The existing velocity floor is
    // 3 ms (since #171) and must not advance the actual event timestamp.
    check(StrokeTimeContract::speedPxPerMs(1.0e6, 1.0, 1.002) == 1.0e6 / 3.0, "2ms uses floor");
    check(StrokeTimeContract::speedPxPerMs(5.0, 1.0, 0.5) == 5.0 / 3.0, "negative delta uses floor");
    check(StrokeTimeContract::speedPxPerMs(5.0, 1.0, 1.0) == 5.0 / 3.0, "tied times use floor");
    check(StrokeTimeContract::speedPxPerMs(0.0, 1.0, 1.0) == 0.0, "duplicate terminal has zero speed");
    check(StrokeTimeContract::speedPxPerMs(6.0, 0.0, .003) == 2.0, "3ms boundary");
    check(StrokeTimeContract::speedPxPerMs(6.0, 0.0, .004) == 1.5, "4ms remains unchanged");
    check(StrokeTimeContract::toKritaMs(std::nan("")) == 0.0, "nan is zero");
    return g_failures == 0 ? 0 : 1;
}
