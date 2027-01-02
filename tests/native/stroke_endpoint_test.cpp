// SPDX-License-Identifier: GPL-3.0-or-later
#include "../../app/src/main/cpp/StrokeEndpointPolicy.h"
#include <cassert>

using namespace reverie::endpoint;

int main()
{
    assert(classify(0., .75, false, false) == Action::Skip);
    assert(classify(.01, .75, false, true) == Action::Skip);
    assert(classify(.01, .75, false, false) == Action::Update);
    assert(classify(.75, .75, false, true) == Action::Append);
    for (bool painted : {false, true}) {
        assert(classify(0., .75, true, painted) == Action::Update);
        assert(classify(.00001, .75, true, painted) == Action::Append);
        assert(classify(2., .75, true, painted) == Action::Append);
        assert(classify(NAN, .75, true, painted) == Action::Skip);
        assert(classify(INFINITY, .75, true, painted) == Action::Skip);
    }
    assert(uncovered(false, 0., 8., 1.));
    assert(!uncovered(true, 0., 8., .5));
    assert(!uncovered(true, 2., 8., .5));
    assert(uncovered(true, 2.01, 8., .5));
    assert(!uncovered(true, .49, 1., 0.));
    assert(!uncovered(true, NAN, 1., 1.));
    assert(!uncovered(true, 2., 0., 1.));
}
