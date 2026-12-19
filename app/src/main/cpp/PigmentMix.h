// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cstdint>

namespace reverie::pigment
{

// Straight sRGB, range [0, 1]. The fourth lane of the correction carries the
// yellow-blue imbalance. Clang packs the equations into NEON registers.
using RgbVec = float __attribute__((vector_size(16)));

struct Weights {
    float k, w, r, y, g, c, b, m;
};

// Decompose each sRGB cube tetrahedron into black, white and two adjacent
// hues. The weights are non-negative, continuous and sum to one.
inline Weights encode(RgbVec x)
{
    const float r = x[0], g = x[1], b = x[2];
    const float lo = std::min(std::min(r, g), b);
    const float hi = std::max(std::max(r, g), b);
    const float mid = std::max(std::min(r, g), std::min(std::max(r, g), b));
    return {1.f - hi,
            lo,
            std::max(0.f, r - mid),
            std::max(0.f, mid - b),
            std::max(0.f, g - mid),
            std::max(0.f, mid - r),
            std::max(0.f, b - mid),
            std::max(0.f, mid - g)};
}

// Our own artist palette. Each entry is the desired equal-part mixture
// of two pure anchors, in 8-bit sRGB. No third-party coefficients or LUT.
// For a quadratic decoder D the residual-corrected result is exactly
// lerp(a,b,t) + 4*t*(1-t)*bend. Expanding D on the difference of weights
// removes both endpoint decodes, and makes the correction vanish for a=b.
inline RgbVec bend(Weights a, Weights b)
{
    constexpr RgbVec K{}, W{255, 255, 255}, R{255, 0, 0}, Y{255, 255, 0}, G{0, 255, 0};
    constexpr RgbVec C{0, 255, 255}, B{0, 0, 255}, M{255, 0, 255};
    const auto pair = [](RgbVec u, RgbVec v, RgbVec target) { return ((u + v) * 0.5f - target) * (1.f / 255.f); };
    const float k = a.k - b.k, w = a.w - b.w, r = a.r - b.r, y = a.y - b.y;
    const float g = a.g - b.g, c = a.c - b.c, blue = a.b - b.b, m = a.m - b.m;
    RgbVec curve = k * (w * pair(K, W, RgbVec{140, 140, 140}) + r * pair(K, R, RgbVec{99, 23, 14}) +
                        y * pair(K, Y, RgbVec{103, 112, 33}) + g * pair(K, G, RgbVec{12, 95, 45}) +
                        c * pair(K, C, RgbVec{12, 100, 119}) + blue * pair(K, B, RgbVec{16, 28, 90}) +
                        m * pair(K, M, RgbVec{109, 15, 95})) +
                   w * (r * pair(W, R, RgbVec{255, 116, 114}) + y * pair(W, Y, RgbVec{255, 249, 113}) +
                        g * pair(W, G, RgbVec{127, 252, 130}) + c * pair(W, C, RgbVec{113, 246, 255}) +
                        blue * pair(W, B, RgbVec{88, 157, 255}) + m * pair(W, M, RgbVec{255, 116, 210})) +
                   r * (y * pair(R, Y, RgbVec{255, 130, 6}) + g * pair(R, G, RgbVec{116, 98, 38}) +
                        c * pair(R, C, RgbVec{111, 131, 86}) + blue * pair(R, B, RgbVec{109, 40, 130}) +
                        m * pair(R, M, RgbVec{231, 22, 115})) +
                   y * (g * pair(Y, G, RgbVec{116, 202, 22}) + c * pair(Y, C, RgbVec{37, 197, 122}) +
                        blue * pair(Y, B, RgbVec{15.9375f, 105, 100}) + m * pair(Y, M, RgbVec{246, 82, 45})) +
                   g * (c * pair(G, C, RgbVec{5, 223, 142}) + blue * pair(G, B, RgbVec{10, 139, 135}) +
                        m * pair(G, M, RgbVec{129, 115, 97})) +
                   c * (blue * pair(C, B, RgbVec{7, 131, 229}) + m * pair(C, M, RgbVec{93, 112, 195})) +
                   blue * m * pair(B, M, RgbVec{129, 26, 208});
    curve[3] = 0.5f * y * blue * (y - blue);
    return curve;
}

inline RgbVec mix(RgbVec dst, RgbVec src, float t, RgbVec curve)
{
    // A little blue tints yellow more strongly than the reverse. A
    // quadratic alone clips red to zero early. Make the pure yellow to
    // blue red channel decay as (1-t)^4, with a gentler hue shift in G/B.
    // Both signs flip when exchanging endpoints, keeping mixing symmetric.
    const float skew = curve[3] * (1.f - 2.f * t);
    curve += skew * (RgbVec{.25f, .07f, -.08f} + skew * RgbVec{-.0625f, -.12f, .10f});
    curve[3] = 0;
    return dst + (src - dst) * t + curve * (4.f * t * (1.f - t));
}

inline RgbVec fromBgra(const uint8_t *p)
{
    return RgbVec{float(p[2]), float(p[1]), float(p[0])} * (1.f / 255.f);
}

inline uint8_t channel(float x)
{
    return uint8_t(std::clamp(x * 255.f + .5f, 0.f, 255.f));
}

} // namespace reverie::pigment
