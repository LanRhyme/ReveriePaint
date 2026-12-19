// SPDX-License-Identifier: GPL-3.0-or-later
#include "MixingPalette.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>

using Pad = reverie::MixingPalette;
int main()
{
    auto buffer = std::make_unique<Pad>();
    auto &pad = *buffer;
    auto dot = [&](int x, int rgb, bool pigment = false) {
        pad.apply(Pad::Paint, x, 100, 18, rgb, pigment);
        pad.apply(Pad::Finish, x, 100);
    };
    constexpr uint32_t yellow = 0xffffff00, blue = 0xff0000ff;
    dot(64, 0xffff00);
    assert(pad.pick(64, 100) == yellow && pad.flags() == 1);
    constexpr int stride = Pad::width + 2;
    std::vector<uint32_t> output(stride * Pad::height, 123);
    pad.render(output.data(), stride * 4);
    assert(output[100 * stride + 64] == 0xff00ffff); // Android RGBA byte order
    assert(output[100 * stride + Pad::width] == 123);
    assert(!output[0]); // blank paper
    const auto edge = output[100 * stride + 81];
    const unsigned alpha = edge >> 24;
    assert(alpha > 0 && alpha < 255 && (edge & 255) == alpha && ((edge >> 8) & 255) == alpha);
    dot(64, 0x0000ff);
    assert(pad.pick(64, 100) == 0xff808080);
    pad.apply(Pad::Undo);
    assert(pad.pick(64, 100) == yellow && pad.flags() == 3);
    pad.apply(Pad::Paint, 64, 100, 18, 0xff, true);
    pad.apply(Pad::Cancel);
    assert(pad.pick(64, 100) == yellow && pad.flags() == 3);
    pad.apply(Pad::Paint, 64, 100, 18, 0xff, true);
    for (int i = 0; i < 40; ++i) pad.apply(Pad::Move, 64 + i % 8, 100);
    pad.apply(Pad::Finish, 64, 100);
    assert(pad.pick(64, 100) == 0xff106964 && pad.flags() == 1);
    pad.apply(Pad::Clear);
    assert(!pad.pick(64, 100));
    pad.apply(Pad::Undo);
    assert(pad.pick(64, 100) == 0xff106964);
    pad.apply(Pad::Redo);
    assert(!pad.pick(64, 100));
    uint32_t stroke[2];
    for (int mode = 0; mode < 2; mode++) {
        pad.apply(Pad::Clear);
        dot(64, 0xffff00);
        dot(103, 0xff);
        pad.apply(Pad::Blend, 64, 100, 16, 0, mode);
        pad.apply(Pad::Finish, 103, 100);
        stroke[mode] = pad.pick(94, 100);
        assert(stroke[mode] != yellow && stroke[mode] != blue);
        pad.apply(Pad::Undo);
        assert(pad.pick(94, 100) == blue);
    }
    assert(stroke[0] != stroke[1]);
    for (int i = 0; i < 25; ++i) dot(168, i);
    for (int i = 0; i < 24; ++i) pad.apply(Pad::Undo);
    assert(pad.flags() == 2);
    for (int i = 0; i < Pad::depth; ++i) pad.apply(Pad::Redo);
    assert(pad.flags() == 1);
    pad.apply(Pad::Paint, 0, 0, 10, 0xff0000);
    pad.apply(Pad::Move, NAN, NAN);
    pad.apply(Pad::Finish, 384, 256);
    assert(pad.pick(0, 0) == 0xffff0000 && pad.pick(383, 255) == 0xffff0000);
    assert(!pad.pick(-1, 0) && !pad.pick(NAN, 0));
    printf("Mixing palette OK, blend RGB %08x pigment %08x\n", stroke[0], stroke[1]);
}
