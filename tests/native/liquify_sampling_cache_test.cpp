// SPDX-License-Identifier: GPL-3.0-or-later
#include "../../app/src/main/cpp/LiquifyInverseField.h"
#include <cassert>
#include <chrono>
#include <cstdio>

static void signedField()
{
    for (int step : {1, 2, 4, 8, 16}) {
        LiquifyInverseField field, reference;
        field.reset(524288, 524288, step, -262144, -262144);
        reference.reset(512, 512, step);
        assert(field.tileCount() == 0);
        field.apply(-18, -9, 6, -9, .8f, 96, 0, true);
        reference.apply(238, 247, 262, 247, .8f, 96, 0, true);
        LiquifyInverseField::SamplingCache cache;
        // The first lookup must hit tile (-1,-1) even on a cold cache.
        assert(field.sample(-10, -10, &cache).x > 10.f);
        LiquifyInverseField::Point row[160];
        for (int y = -80; y < 80; ++y) {
            field.sampleRow(-80, y, 160, row, cache);
            for (int x = -80; x < 80; ++x) {
                const auto ref = reference.sample(x + 256.5f, y + 256.5f);
                const auto sample = field.sample(x + .5f, y + .5f);
                assert(sample.x == row[x + 80].x && sample.y == row[x + 80].y);
                assert(std::abs(sample.x - ref.x) < .001f && std::abs(sample.y - ref.y) < .001f);
            }
        }
        field.apply(120000, -120000, 120016, -120000, .8f, 96, 0, true);
        assert(field.sample(120008, -120000).x > 8.f);
        assert(field.sample(60000, -60000).x == 0.f);
        assert(field.tileCount() < 64);
    }
    std::puts("PASS signed field, negative tile cache, origin seams and sparse remote dabs");
}

int main()
{
    signedField();
    LiquifyInverseField field;
    for (int step : {1, 2, 4}) {
        for (int mode = 0; mode <= 4; ++mode) {
            field.reset(257, 193, step);
            for (int i = 0; i < 12; ++i)
                field.apply(12.f + i*17, 5.f + i*13, 19.f + i*17, 8.f + i*13, .8f, 24.f, mode);
            LiquifyInverseField::SamplingCache cache;
            LiquifyInverseField::Point row[257];
            for (int y = 0; y < 193; ++y) {
                const int start = y % 33;
                field.sampleRow(start, y, 257 - start, row, cache);
                for (int x = start; x < 257; ++x) {
                    const auto ref = field.sample(x + .5f, y + .5f);
                    assert(row[x - start].x == ref.x && row[x - start].y == ref.y);
                }
            }
            for (int y = -2; y <= 195; ++y) {
                for (int x = -2; x <= 259; ++x) {
                    const auto a = field.sample(x + .37f, y + .81f);
                    const auto b = field.sample(x + .37f, y + .81f, &cache);
                    assert(a.x == b.x && a.y == b.y);
                }
            }
        }
    }
    field.reset(1024, 1024);
    for (int i = 0; i < 20; ++i)
        field.apply(360.f+i*4, 480.f, 364.f+i*4, 482.f, .9f, 100.f, 0);
    volatile double sums[2] = {};
    double elapsed[2] = {};
    for (int pass = 0; pass < 2; ++pass) {
        LiquifyInverseField::SamplingCache cache;
        const auto start = std::chrono::steady_clock::now();
        for (int repeat = 0; repeat < 8; ++repeat)
            for (int y = 0; y < 1024; ++y)
                for (int x = 0; x < 1024; ++x) {
                    const auto p = field.sample(x+.5f, y+.5f, pass ? &cache : nullptr);
                    sums[pass] += p.x + p.y;
                }
        elapsed[pass] = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now()-start).count();
    }
    assert(sums[0] == sums[1]);
    std::printf("PASS cached/uncached exact equality: five modes, three resolutions, edges and tile seams\n"
        "8M samples: uncached %.2f ms, cached %.2f ms, ratio %.3f\n",
        elapsed[0], elapsed[1], elapsed[1]/elapsed[0]);
}
