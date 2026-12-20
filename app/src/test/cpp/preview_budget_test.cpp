// SPDX-License-Identifier: GPL-3.0-or-later
#include "PreviewBudget.h"
#include <cassert>
#include <climits>

int main()
{
    using namespace reverie::preview;
    assert(fitsOverlay(2100, 1000));
    assert(!fitsOverlay(2101, 1000));
    assert(!fitsOverlay(0, 10));
    assert(!fitsOverlay(-1, -1));
    assert(!fitsOverlay(INT_MAX, INT_MAX));
    assert(fitsTip(512, 512));
    assert(fitsTip(2048, 128));
    assert(!fitsTip(513, 512));
    assert(!fitsTip(2049, 1));
    assert(!fitsTip(1, 0));
    assert(!fitsTip(INT_MAX, INT_MAX));
    assert(fitsContour(maxPolygons - 1, maxVertices - 3, 3));
    assert(!fitsContour(maxPolygons, 0, 3));
    assert(!fitsContour(0, maxVertices - 2, 3));
    assert(!fitsContour(0, 0, INT64_MAX));
    assert(!fitsContour(0, 0, 2));
}
