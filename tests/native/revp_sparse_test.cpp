// SPDX-License-Identifier: GPL-3.0-or-later
// g++ -fPIC -std=c++17 tests/native/revp_sparse_test.cpp $(pkg-config --cflags --libs Qt6Core) -o /tmp/test-revp-sparse
#include "../../app/src/main/cpp/RevpSparse.h"

#include <cassert>
#include <climits>
#include <cstdio>

using namespace reverie::sparse;

static void exercise(int bpp)
{
    QVector<QByteArray> parts;
    const quint8 fallback[] = {255, 128, 50, 255};
    auto writer = [&](int index, const QByteArray &data) {
        assert(index == parts.size());
        parts.push_back(data);
        return true;
    };
    auto reader = [&](int index, int maxBytes) {
        if (parts.value(index).size() > maxBytes) return QByteArray();
        return parts.value(index);
    };
    auto setDefault = [&](const quint8 *pixel) { assert(!std::memcmp(pixel, fallback, bpp)); };
    auto fillDefault = [&](quint8 *pixels, int, int) {
        for (int i = 0; i < tile * tile; ++i) std::memcpy(pixels + i * bpp, fallback, bpp);
    };
    int reads = 0;
    int writes = 0;
    auto source = [&](quint8 *pixels, int x, int y) {
        fillDefault(pixels, x, y);
        if (x != 0) pixels[0] = ++reads;
    };
    auto sink = [&](const quint8 *pixels, int x, int y) {
        assert(pixels[0] == ++writes);
        assert(x == (writes == 1 ? -100003 : 100007 + (writes - 2) * tile));
        assert(y == (writes == 1 ? -43 : 7));
        assert(!std::memcmp(pixels + bpp, fallback, bpp));
    };
    assert(encode({QRect(0, 0, tile, tile)}, bpp, fallback, fillDefault, writer));
    assert(parts.size() == 1 && parts[0].size() == 6 + bpp);
    assert(decode(bpp, reader, setDefault, sink) && !writes);
    parts.clear();
    const QVector<QRect> rects{{-100003, -43, tile, tile}, {0, 0, tile, tile}, {100007, 7, tile * 64, tile}};
    assert(encode(rects, bpp, fallback, source, writer));
    assert(parts.size() == 2 && reads == 65);
    assert(decode(bpp, reader, setDefault, sink) && writes == reads);
    auto discard = [](const quint8 *, int, int) {};
    assert(!decode(5 - bpp, reader, setDefault, discard));
    parts[1].chop(1);
    assert(!decode(bpp, reader, setDefault, discard));
    parts.pop_back();
    assert(!decode(bpp, reader, setDefault, discard));
    parts[0][5] = 0;
    qToLittleEndian<qint32>(INT_MIN, parts[0].data() + 6 + bpp);
    assert(!decode(bpp, reader, setDefault, discard));
    assert(!encode({QRect(-1, 0, 63, tile)}, bpp, fallback, source, writer));
    assert(!encode({}, bpp, fallback, source, [](int, const QByteArray &) { return false; }));
}

int main()
{
    exercise(1);
    exercise(4);
    std::puts("REVP sparse round trips and malformed archives passed");
}
