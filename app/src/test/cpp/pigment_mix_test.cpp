// SPDX-License-Identifier: GPL-3.0-or-later
#include "PigmentMix.h"
#include <cassert>
#include <cmath>
#include <random>

using namespace reverie::pigment;

static RgbVec blend(RgbVec a, RgbVec b, float weight)
{
    return mix(a, b, weight, bend(encode(a), encode(b)));
}

// Repeated low-opacity strokes use the previous quantised pixel as their base.
static void checkGlazing(RgbVec base, RgbVec paint, bool neutral)
{
    for (int i = 1; i <= 100; ++i) {
        auto out = blend(base, paint, 13.f / 255.f);
        for (int j = 0; j < 3; ++j) base[j] = channel(out[j]) / 255.f;
        if (neutral) assert(base[0] == base[1] && base[1] == base[2]);
        if (!neutral && i == 10) assert(base[1] > base[0] && base[1] > base[2]);
    }
    // Rounding at 5% opacity can stall within about ten 8-bit levels.
    for (int j = 0; j < 3; ++j) assert(std::abs(channel(base[j]) - channel(paint[j])) <= 13);
}

int main()
{
    const RgbVec yellow{1, 1, 0}, blue{0, 0, 1}, red{1, 0, 0}, white{1, 1, 1}, black{};
    const auto teal = blend(yellow, blue, .5f);
    assert(teal[1] > teal[0] + .25f && teal[1] > teal[2]);
    const auto orange = blend(red, yellow, .5f);
    assert(orange[0] > .99f && orange[1] > .4f && orange[2] < .1f);
    const auto purple = blend(red, blue, .5f);
    assert(purple[0] > .35f && purple[1] < .25f && purple[2] > .45f);
    const auto gray = blend(black, white, .5f);
    assert(gray[0] == gray[1] && gray[1] == gray[2]);
    checkGlazing(yellow, blue, false);
    checkGlazing(black, white, true);

    for (int i = 0; i <= 255; ++i) {
        const float t = i / 255.f;
        const auto mixed = blend(yellow, blue, t);
        assert(std::abs(mixed[0] - std::pow(1.f - t, 4)) < .00001f);
    }
    std::mt19937 rng(42);
    for (int i = 0; i < 50000; ++i) {
        uint8_t x[4], y[4];
        for (int j = 0; j < 4; ++j) {
            x[j] = rng();
            y[j] = rng();
        }
        const RgbVec a = fromBgra(x), b = fromBgra(y);
        const float t = x[3] / 255.f;
        const RgbVec fwd = blend(a, b, t), rev = blend(b, a, 1.f - t);
        for (int j = 0; j < 3; ++j) {
            assert(std::abs(fwd[j] - rev[j]) < .00001f);
            assert(channel(blend(a, a, t)[j]) == x[2 - j]);
            assert(channel(blend(a, b, 0)[j]) == x[2 - j]);
            assert(channel(blend(a, b, 1)[j]) == y[2 - j]);
        }
    }
}
