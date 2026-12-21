// SPDX-License-Identifier: GPL-3.0-or-later
// Build with VectorInk{,Texture,Codec}.cpp, -Iapp/src/main/cpp, -lz and Qt6Gui.
#include "VectorInk.h"
#include <cassert>
#include <cmath>

using namespace reverie::ink;

static Snapshot apply(Snapshot s, Action mode, std::initializer_list<float> samples,
                      QRgb color = 0x80336699, float radius = 2)
{
    QRect dirty;
    QVector<float> input;
    for (auto p = samples.begin(); p < samples.end(); p += 3) {
        input += QVector<float>{p[0], p[1], p[2], 0, 0, 0, 0};
    }
    return edit(*s, mode, input.constData(), int(samples.size()) / 3, 4, color, radius, dirty);
}

static void checkLiveSamples()
{
    // Include an exact duplicate at the batch boundary. The captured geometry
    // and pressure/timing must still agree with the single pen-up submission.
    const float samples[] = {
        2, 3, .4f, 30, -20, 15, 0,
        4, 5, .6f, 15, -10, 10, 8,
        4, 5, .6f, 15, -10, 10, 9,
        6, 7, .9f, 10, 0, 45, 12,
    };
    Stroke line{0xff112233, {}, {}, {}};
    assert(appendSamples(line, samples, 2, 5, true));
    assert(appendSamples(line, samples + 2 * SampleStride, 2, 5, true));
    assert(line.points.size() == 3 && line.points.last().elapsedMs == 12);
    QRect dirty;
    const auto committed = edit({}, Draw, samples, 4, 5, line.color, 1, dirty);
    assert(committed && encode(*committed) == encode(Drawing{{line}}));
    assert(!appendSamples(line, nullptr, 1, 5, true));
    assert(!appendSamples(line, samples, MaxSamples, 5, true));
    const float bad[] = {8, 9, .9f, 10, 0, 45, NAN};
    assert(!appendSamples(line, bad, 1, 5, true));
}

static void checkContinuousTrim()
{
    const auto empty = std::make_shared<Drawing>();
    auto base = apply(empty, Draw, {0, 20, 1, 100, 20, 1});
    auto left = apply(base, Draw, {25, 0, 1, 25, 50, 1});
    auto grid = apply(left, Draw, {75, 0, 1, 75, 50, 1});
    const auto original = encode(*grid);
    // Both samples miss. The segment between them crosses both overhangs.
    auto trimmed = apply(grid, Trim, {0, 5, 1, 100, 5, 1});
    assert(trimmed && trimmed->strokes.size() == 3);
    assert(trimmed->strokes[1].points.first().pos == QPointF(25, 20));
    assert(trimmed->strokes[2].points.first().pos == QPointF(75, 20));
    auto retraced = apply(grid, Trim, {0, 5, 1, 50, 5, 1, 100, 5, 1, 0, 5, 1});
    assert(retraced && encode(*retraced) == encode(*trimmed));

    // Remove both verticals, then cut only the middle of the horizontal.
    // Both original intersections must still exist for this gesture.
    const float data[] = {
        0, 5, 1, 0, 0, 0, 0, 100, 5, 1, 0, 0, 0, 8,
        120, 40, 1, 0, 0, 0, 16, 0, 40, 1, 0, 0, 0, 24,
        50, 40, 1, 0, 0, 0, 32, 50, 0, 1, 0, 0, 0, 40
    };
    Stroke path{0, {}, {}, {}};
    TrimSession live(*grid, 2);
    QRect dirty;
    assert(appendSamples(path, data, 1, 1, false));
    assert(live.advance(path.points, dirty) && dirty.isEmpty() && !live.result());
    assert(appendSamples(path, data + SampleStride, 1, 1, false));
    assert(live.advance(path.points, dirty) && !dirty.isEmpty() && encode(*live.result()) == encode(*trimmed));
    assert(live.advance(path.points, dirty) && dirty.isEmpty());
    assert(appendSamples(path, data + 2 * SampleStride, 4, 1, false));
    assert(live.advance(path.points, dirty) && !dirty.isEmpty());
    auto cuts = live.result();
    assert(cuts && cuts->strokes.size() == 2 && encode(*grid) == original);
    assert(cuts->strokes[0].points.last().pos == QPointF(25, 20));
    assert(cuts->strokes[1].points.first().pos == QPointF(75, 20));
    auto once = edit(*grid, Trim, data, 6, 1, 0, 2, dirty);
    assert(once && encode(*once) == encode(*cuts));

    // One pass along the line visits every interval of a single sparse segment.
    auto along = apply(grid, Trim, {-10, 20, 1, 110, 20, 1});
    assert(along && along->strokes.size() == 2);
    for (const auto &s : along->strokes) assert(s.points.last().pos.y() == 20);

    // A nearby cut must not be crossed just by the edge of the cursor.
    // Test a T at a shared sample and at the interior of a long segment.
    auto dense = apply(empty, Draw, {0, 20, 1, 24, 20, 1, 25, 20, 1, 26, 20, 1, 100, 20, 1});
    for (auto line : {base, dense}) {
        auto tee = apply(line, Draw, {25, 20, 1, 25, 50, 1});
        auto edge = apply(tee, Trim, {23, 0, 1, 23, 30, 1});
        assert(edge && edge->strokes.first().points.first().pos == QPointF(25, 20));
        assert(edge->strokes.first().points.last().pos == QPointF(100, 20));
    }
    // A long stroke with intersections at two block boundaries. One drag
    // crosses the two tips and leaves the interior and both dividers intact.
    Stroke longLine{0xff000000, {}, {}, {}};
    for (int i = 0; i <= 96; ++i) {
        longLine.points.append({QPointF(i, 20), 2, 1, 0, 0, 0, 0, {}});
    }
    longLine.updateBounds();
    auto longGrid = apply(std::make_shared<Drawing>(Drawing{{longLine}}), Draw, {32, 0, 1, 32, 40, 1});
    longGrid = apply(longGrid, Draw, {64, 0, 1, 64, 40, 1});
    auto tips = apply(longGrid, Trim, {10, 0, 1, 10, 60, 1, 90, 60, 1, 90, 0, 1});
    assert(tips && tips->strokes.size() == 3);
    assert(tips->strokes.first().points.first().pos == QPointF(32, 20));
    assert(tips->strokes.first().points.last().pos == QPointF(64, 20));
    assert(tips->strokes.first().points.size() == 33);
    auto dot = apply(empty, Draw, {20, 20, 1});
    assert(apply(dot, Trim, {0, 20, 1, 40, 20, 1})->strokes.isEmpty());
    assert(!apply(dot, Trim, {0, 20, 1, 20, 0, 1}));
    auto loop = apply(empty, Draw, {0, 0, 1, 40, 0, 1, 40, 40, 1, 0, 40, 1, 0, 0, 1});
    auto across = apply(loop, Draw, {20, -20, 1, 20, 60, 1});
    auto removed = apply(across, Trim, {-10, 10, 1, 50, 10, 1});
    assert(removed && removed->strokes.size() == 2);
    assert(removed->strokes[0].points.last().pos == QPointF(20, 0));
    assert(removed->strokes[1].points.first().pos == QPointF(20, 40));
    auto bow = apply(empty, Draw, {0, 0, 1, 40, 40, 1, 0, 40, 1, 40, 0, 1});
    auto center = apply(bow, Trim, {-10, 5, 1, 50, 5, 1});
    assert(center && center->strokes.size() == 1 && center->strokes.first().closed());
}

static void checkTexture()
{
    const float samples[] = {0, 20, .5f, -10, 20, 80, 0, 100, 20, 1, 30, 40, 100, 100};
    const auto brush = std::make_shared<Brush>(Brush{"preset", 367, 10});
    auto paint = [&](Stroke &s, bool bridge) {
        if (bridge) {
            assert(s.points.first().brush->preset == "preset" && s.points.first().brush->seed == 367);
            assert(s.points.first().pos == QPointF(25, 20) && s.points.last().pos == QPointF(75, 20));
        }
        for (auto &p : s.points) p.brush = brush;
        const int start = int(s.points.first().pos.x());
        QImage ink(int(s.points.last().pos.x()) - start, 10, QImage::Format_ARGB32);
        for (int x = 0; x < ink.width(); ++x) {
            for (int y = 0; y < 10; ++y) ink.setPixel(x, y, qRgba(0, 0, 0, 100 + x + start));
        }
        appendPatch(s.ink, ink, {start, 15});
        s.updateBounds();
        return true;
    };
    QRect dirty;
    auto line = edit({}, Draw, samples, 2, 10, 0x80336699, 2, dirty, paint);
    assert(line && line->strokes.first().ink.size() == 1);
    auto bytes = encode(*line);
    auto restored = decode(bytes);
    assert(restored && encode(*restored) == bytes);
    bytes[bytes.size() - 1] ^= 1;
    assert(!decode(bytes));
    const auto &pts = restored->strokes.first().points;
    assert(pts.last().elapsedMs == 100 && pts.first().pressure == .5f && pts.last().tiltX == 30);
    auto cuts = apply(apply(restored, Draw, {25, 0, 1, 25, 50, 1}), Draw, {75, 0, 1, 75, 50, 1});
    auto cut = apply(cuts, Trim, {50, 20, 1});
    assert(cut && cut->strokes.size() == 4);
    auto swept = apply(cuts, Trim, {50, 0, 1, 50, 40, 1});
    assert(swept && encode(*swept) == encode(*cut));
    const auto &end = cut->strokes.first().points.last();
    assert(end.pressure == .625f && end.tiltX == 0 && end.rotation == 85 && end.elapsedMs == 25);
    QImage a(100, 50, QImage::Format_ARGB32), b(a.size(), a.format());
    render(*cut, a, {});
    render(*cuts, b, {});
    assert(!qAlpha(a.pixel(50, 20)));
    assert(a.copy(0, 0, 25, 50) == b.copy(0, 0, 25, 50));
    assert(a.copy(75, 0, 25, 50) == b.copy(75, 0, 25, 50));
    const float gap[] = {25, 20, 1, 0, 0, 0, 0, 75, 20, 1, 0, 0, 0, 20};
    auto joined = edit(*decode(encode(*cut)), Join, gap, 2, 2, 0, 2, dirty, paint);
    assert(joined && joined->strokes.size() == 3);
    render(*joined, a, {});
    assert(a == b);
    auto wide = apply(restored, Widen, {50, 20, 1}, 0, 20);
    auto thin = apply(restored, Narrow, {50, 20, 1}, 0, 20);
    render(*wide, a, {});
    render(*thin, b, {});
    // Bilinear sampling retains a partial pixel of coverage on the new edge.
    assert(qAlpha(a.pixel(50, 14)) > 130 && qAlpha(b.pixel(50, 15)) < 15);
    assert(!qAlpha(b.pixel(50, 14)) && qAlpha(b.pixel(50, 16)) == 150);
    assert(a.copy(0, 0, 25, 50) == b.copy(0, 0, 25, 50));
    Drawing flip = *restored;
    flip.strokes.first().mirror(true, b.rect());
    render(flip, b, {});
    render(*restored, a, {});
    for (int x = 0; x < a.width(); ++x) {
        assert(a.pixel(x, 20) == b.pixel(a.width() - 1 - x, 20));
    }
    assert(decode(QByteArray::fromHex("0000000100000001000000ff000000013f8000003f8000003f800000")));
}

int main()
{
    checkLiveSamples();
    checkContinuousTrim();
    checkTexture();
    Snapshot empty = std::make_shared<Drawing>();
    auto base = apply(empty, Draw, {0, 20, .5f, 100, 20, 1});
    assert(base && empty->strokes.isEmpty());
    auto a = apply(base, Draw, {25, 0, 1, 25, 50, 1});
    auto b = apply(a, Draw, {75, 0, 1, 75, 50, 1});
    auto cut = apply(b, Trim, {50, 21, 1});
    assert(cut && cut->strokes.size() == 4 && b->strokes.size() == 3);
    assert(cut->strokes[0].points.last().pos == QPointF(25, 20));
    assert(cut->strokes[1].points.first().pos == QPointF(75, 20));
    assert(cut->strokes.first().points.last().width == 2.5f);
    auto end = apply(b, Trim, {95, 20, 1});
    assert(end && end->strokes.size() == 3 && end->strokes[0].points.last().pos.x() == 75);
    assert(!apply(b, Trim, {50, 40, 1}));
    assert(apply(base, Trim, {50, 20, 1})->strokes.isEmpty());
    assert(apply(b, Clear, {})->strokes.isEmpty());
    assert(!apply(empty, Clear, {}));

    auto gap = apply(base, Draw, {200, 20, 1, 108, 20, 1});
    auto joined = apply(gap, Join, {108, 21, 1, 100, 20, 1});
    assert(joined && joined->strokes.size() == 1 && joined->strokes.first().points.size() == 4);
    assert(!apply(gap, Join, {108, 21, 1, 50, 20, 1}));
    auto red = apply(base, Draw, {108, 20, 1, 150, 20, 1}, 0xffff0000);
    assert(!apply(red, Join, {100, 20, 1, 108, 20, 1}));

    auto square = apply(empty, Draw, {0, 0, 1, 30, 0, 1, 30, 30, 1, 0, 30, 1});
    auto loop = apply(square, Join, {0, 0, 1, 0, 30, 1});
    assert(loop && loop->strokes.first().closed());
    auto crossing = apply(loop, Draw, {15, -10, 1, 15, 40, 1});
    auto half = apply(crossing, Trim, {0, 15, 1});
    assert(half && half->strokes.size() == 2);
    for (auto point : half->strokes.first().points) assert(point.pos.x() >= 15);
    auto half2 = apply(crossing, Trim, {30, 15, 1});
    for (auto point : half2->strokes.first().points) assert(point.pos.x() <= 15);

    auto bow = apply(empty, Draw, {0, 0, 1, 40, 40, 1, 0, 40, 1, 40, 0, 1});
    auto tails = apply(bow, Trim, {20, 40, 1});
    assert(tails && tails->strokes.size() == 2);
    assert(tails->strokes[0].points.last().pos == QPointF(20, 20));
    assert(tails->strokes[1].points.first().pos == QPointF(20, 20));
    auto longLine = apply(empty, Draw, {0, 20, 1, 30000, 20, 1});
    auto touch = apply(longLine, Widen, {17001, 20, 1}, 0xff000000, .5f);
    assert(touch && touch->strokes.first().points.size() < 100);

    auto wide = apply(base, Widen, {50, 0, 1, 50, 40, 1, 50, 0, 1});
    assert(wide && wide->strokes.first().points.first().width == 2);
    assert(wide->strokes.first().points.last().width == 4);
    auto narrow = apply(wide, Narrow, {50, 20, 1});
    assert(narrow);
    bool adjusted = false;
    for (auto p : wide->strokes.first().points) {
        const float w = 2 + p.pos.x() * .02;
        if (qAbs(p.pos.x() - 50) < .1) {
            assert(qAbs(p.width - w * 1.25) < .001);
            adjusted = true;
        } else if (qAbs(p.pos.x() - 50) > 2) assert(qAbs(p.width - w) < .001);
    }
    assert(adjusted);
    for (auto p : narrow->strokes.first().points) {
        if (qAbs(p.pos.x() - 50) < .1) assert(qAbs(p.width - 3) < .001);
    }

    for (auto s : {empty, cut, loop, wide, gap}) {
        const auto bytes = encode(*s);
        auto loaded = decode(bytes);
        assert(loaded && encode(*loaded) == bytes);
        assert(!decode(bytes.chopped(1)) && !decode(bytes + "x"));
    }
    assert(!decode(QByteArray::fromHex("00000001ffffffff")));
    assert(!apply(empty, Draw, {NAN, 0, 1}));
    assert(!apply(empty, Draw, {}));
    auto dot = apply(empty, Draw, {10, 10, 1});
    assert(apply(dot, Trim, {10, 10, 1})->strokes.isEmpty());

    QImage img(100, 50, QImage::Format_ARGB32);
    render(*cut, img, {});
    assert(qAlpha(img.pixel(50, 20)) == 0);
    assert(qAlpha(img.pixel(12, 20)) == 128);
    assert(qAlpha(img.pixel(25, 20)) > 128);
    render(*joined, img, {50, 0});
    assert(qAlpha(img.pixel(50, 20)) == 128 && qAlpha(img.pixel(54, 20)) == 128);
    render(*empty, img, {});
    assert(qAlpha(img.pixel(50, 20)) == 0);
}
