// SPDX-License-Identifier: GPL-3.0-or-later
// Offline CPU microbenchmark only. Modes 2-4 require a uniform opaque background.
// Mode 4 also requires a fixed source and exactly 8-bit effective weights.
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <random>
using V = float __attribute__((vector_size(16)));
constexpr int N = 33, count = 400 * 400;
unsigned char data[2][N * N * N][3];
V pix[count], out[count];
float alpha[count];
inline V lerp(V a, V b, float t) { return a + (b - a) * t; }
inline V lut(int id, V c) {
    c *= 32.f;
    int x = std::min(31, int(c[0])), y = std::min(31, int(c[1])), z = std::min(31, int(c[2]));
    int base = (x * N + y) * N + z;
    auto get = [&](int i) {
        auto p = data[id][base + i];
        return V{float(p[0]), float(p[1]), float(p[2]), 0};
    };
    auto line = [&](int i) { return lerp(get(i), get(i + 1), c[2] - z); };
    auto plane = [&](int i) { return lerp(line(i), line(i + N), c[1] - y); };
    return lerp(plane(0), plane(N * N), c[0] - x) * (1.f / 255);
}
V inv(V q) {
    V u = q * q;
    float s = u[0] + u[1] + u[2];
    return u / (s + std::max(0.f, 1 - s) * .25f);
}
V warp(V c) {
    V v = c / (4.f - 3.f * std::min(1.f, c[0] + c[1] + c[2]));
    return V{sqrtf(v[0]), sqrtf(v[1]), sqrtf(v[2]), 0};
}
int main(int argc, char **argv) {
    if (argc != 2)
        return 1;
    auto f = fopen(argv[1], "rb");
    if (!f || fread(data, 1, sizeof data, f) != sizeof data)
        return 2;
    fclose(f);
    std::mt19937 rng(42);
    auto rand01 = [&]() { return float(rng() % 256) / 255; };
    V src{.1f, .2f, .95f, 0}, q = lut(0, src), u = inv(q), res = src - lut(1, warp(u));
    for (int i = 0; i < count; i++) {
        pix[i] = V{rand01(), rand01(), rand01(), 0};
        alpha[i] = rand01();
    }
    for (int mode = 0; mode < 5; mode++) {
        double ms[51], check = 0;
        if (mode >= 2)
            for (int i = 0; i < count; i++)
                pix[i] = V{.9f, .8f, .1f, 0};
        for (int r = 0; r < 51; r++) {
            auto start = std::chrono::steady_clock::now();
            V last{-1, -1, -1, 0}, cached{}, diff{};
            bool valid[256] = {};
            V colors[256];
            for (int i = 0; i < count; i++) {
                V x = pix[i];
                float t = alpha[i];
                if (!mode)
                    out[i] = lerp(x, src, t);
                else {
                    int k = int(t * 255 + .5f);
                    if (mode == 4 && valid[k]) {
                        out[i] = colors[k];
                        continue;
                    }
                    if (mode != 3 || x[0] != last[0] || x[1] != last[1] || x[2] != last[2]) {
                        cached = inv(lut(0, x));
                        diff = x - lut(1, warp(cached));
                        last = x;
                    }
                    out[i] = lut(1, warp(lerp(cached, u, t))) + lerp(diff, res, t);
                    if (mode == 4) {
                        valid[k] = true;
                        colors[k] = out[i];
                    }
                }
            }
            ms[r] =
                std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
            for (auto c : out)
                check += c[0] + c[1] + c[2];
        }
        std::sort(ms, ms + 51);
        printf("%d median %.3f ms p95 %.3f ms checksum %.1f\n", mode, ms[25], ms[48], check);
    }
}
