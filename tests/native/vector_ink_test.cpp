// SPDX-License-Identifier: GPL-3.0-or-later
// Build with VectorInk{,Texture,Codec,Region}.cpp, -Iapp/src/main/cpp, -lz and Qt6Gui.
#include "VectorInk.h"
#include <QPainter>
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
    // A real UP can coincide with the last point but supply new pen attributes.
    const float lift[] = {6, 7, .5f, 16, -9, 82, 13};
    assert(appendSamples(line, lift, 1, 5, true));
    const auto &tip = line.points.last();
    assert(line.points.size() == 3 && tip.pressure == .5f && tip.width == 2.5f);
    assert(tip.tiltX == 16 && tip.tiltY == -9 && tip.rotation == 82 && tip.elapsedMs == 13);
    const float micro[] = {6.01f, 7, .5f, 16, -9, 82, 13};
    assert(appendSamples(line, micro, 1, 5, true));
    assert(line.points.size() == 4);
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

static Region rectangularMask(QRect box, int *reads = nullptr)
{
    return {box, [box, reads](QPoint origin) {
        if (reads) ++*reads;
        QImage img(TileSide, TileSide, QImage::Format_Alpha8);
        img.fill(0);
        QPainter painter(&img);
        painter.fillRect(box.translated(-origin), Qt::white);
        painter.end();
        return img;
    }};
}

static void checkClippedInk()
{
    QRect dirty;
    const float samples[] = {20, 40, 1, 0, 0, 0, 0, 200, 40, 0, 0, 0, 0, 100};
    const auto hairline = edit({}, Draw, samples, 2, .5f, 0xff000000, 2, dirty);
    Drawing cut;
    assert(hairline && splitRegion(*hairline, rectangularMask({70, 0, 40, 80}), &cut, nullptr, dirty));
    assert(cut.strokes.size() == 2 && cut.strokes.last().points.last().width == .1f);
    assert(decode(encode(cut)));

    QImage block(TileSide, TileSide, QImage::Format_ARGB32);
    block.fill(Qt::black);
    Stroke broad{0xff000000, {}, {}, {}};
    const float wide[] = {10, 100, 1, 0, 0, 0, 0, 138, 100, 1, 0, 0, 0, 100};
    assert(appendSamples(broad, wide, 2, 128, true));
    appendPatch(broad.ink, block, {10, 36});
    broad.updateBounds();
    int reads = 0;
    Drawing copy;
    assert(splitRegion({{broad}}, rectangularMask({0, 0, 256, 256}, &reads), nullptr, &copy, dirty));
    assert(reads == 4);

    Drawing edge;
    const QRect rim(60, 36, 20, 10);
    assert(splitRegion({{broad}}, rectangularMask(rim), nullptr, &edge, dirty));
    const auto restored = decode(encode(edge));
    assert(restored && restored->strokes.size() == 1 && restored->strokes.first().ink.first().rect == rim);
    assert(!apply(restored, Trim, {15, 100, 1}));
    const auto trimmed = apply(restored, Trim, {70, 41, 1});
    assert(trimmed && trimmed->strokes.isEmpty());
}

static void checkRegionEdits()
{
    const QRect canvas(0, 0, 400, 160);
    const auto brush = std::make_shared<Brush>(Brush{"tip", 3, 20});
    Stroke line{0xff225577, {}, {}, {}};
    line.points.append({{10, 40}, 20, .5f, 0, 0, 0, 0, brush});
    line.points.append({{310, 40}, 20, 1, 0, 0, 0, 100, brush});
    for (int x = 10; x < 310; x += 100) {
        QImage img(100, 20, QImage::Format_ARGB32);
        img.fill(qRgba(34, 85, 119, 160));
        appendPatch(line.ink, img, QPoint(x, 30));
    }
    line.updateBounds();
    const Drawing before{{line}};
    auto pixels = [&](const Drawing &drawing) {
        QImage img(canvas.size(), QImage::Format_ARGB32);
        render(drawing, img, {});
        return img;
    };
    auto original = pixels(before);
    const float sweep[] = {128, 10, 1, 0, 0, 0, 0, 128, 80, 1, 0, 0, 0, 8};
    Stroke path{0, {}, {}, {}};
    EraserMask eraser(6);
    assert(appendSamples(path, sweep, 1, 12, false));
    assert(eraser.advance(path.points, canvas));
    assert(appendSamples(path, sweep + SampleStride, 1, 12, false));
    assert(eraser.advance(path.points, canvas));
    Drawing erased;
    QRect dirty;
    assert(splitRegion(before, eraser.region(), &erased, nullptr, dirty));
    assert(erased.strokes.size() == 2);
    assert(qAbs(erased.strokes[0].points.last().pos.x() - 122) < .01);
    assert(qAbs(erased.strokes[1].points.first().pos.x() - 134) < .01);
    auto result = pixels(erased);
    assert(result.copy(0, 0, 121, 160) == original.copy(0, 0, 121, 160));
    assert(result.copy(135, 0, 260, 160) == original.copy(135, 0, 260, 160));
    assert(qAlpha(result.pixel(128, 40)) == 0);
    assert(pixels(*decode(encode(erased))) == result);
    auto oneSide = apply(std::make_shared<Drawing>(erased), Trim, {50, 40, 1});
    assert(oneSide && oneSide->strokes.size() == 1 && pixels(*oneSide).pixel(210, 40) == original.pixel(210, 40));

    // Erasing a narrow channel through a thick stroke must leave both edges.
    EraserMask thin(3);
    Stroke channel{0, {}, {}, {}};
    const float along[] = {0, 40, 1, 0, 0, 0, 0, 320, 40, 1, 0, 0, 0, 8};
    assert(appendSamples(channel, along, 2, 6, false));
    assert(thin.advance(channel.points, canvas));
    Drawing edges;
    assert(splitRegion(before, thin.region(), &edges, nullptr, dirty));
    const auto edgeInk = pixels(edges);
    assert(!qAlpha(edgeInk.pixel(128, 40)) && qAlpha(edgeInk.pixel(128, 33)) == 160);
    assert(qAlpha(edgeInk.pixel(128, 47)) == 160);

    // Sparse input on a large canvas should only allocate tiles near the sweep.
    EraserMask diagonal(4);
    Stroke longPath{0, {}, {}, {}};
    const float corners[] = {0, 0, 1, 0, 0, 0, 0, 16383, 16383, 1, 0, 0, 0, 8};
    assert(appendSamples(longPath, corners, 2, 8, false));
    assert(diagonal.advance(longPath.points, QRect(0, 0, 16384, 16384)));
    assert(diagonal.changed.size() < 1024);
    for (int i = 0; i < 16384; i += TileSide) {
        const auto tile = diagonal.region().tile({i, i});
        assert(!tile.isNull() && tile.constScanLine(64)[64] == 255);
    }

    const QRect box(80, 20, 140, 40);
    const Region selection = rectangularMask(box);
    Drawing moved, copied;
    const auto move = QTransform::fromTranslate(10, 70);
    assert(transformRegion(before, selection, move, false, moved, dirty));
    assert(moved.strokes.size() == 3);
    const auto &part = moved.strokes.last();
    assert(qAbs(part.points.first().pos.x() - 90) < .01 && qAbs(part.points.last().pos.x() - 230) < .01);
    assert(part.points.first().pos.y() == 110 && part.points.first().brush == brush);
    auto transformed = pixels(moved);
    assert(transformed.copy(90, 90, 140, 40) == original.copy(box));
    assert(!qAlpha(transformed.pixel(128, 40)) && qAlpha(transformed.pixel(230, 40)) == 160);
    assert(transformRegion(before, selection, move, true, copied, dirty));
    assert(copied.strokes.size() == 2 && pixels(copied).copy(box) == original.copy(box));
    assert(pixels(*decode(encode(moved))) == transformed);
    Drawing restricted;
    assert(splitRegion(before, thin.region(selection), &restricted, nullptr, dirty));
    assert(qAlpha(pixels(restricted).pixel(50, 40)) == 160 && !qAlpha(pixels(restricted).pixel(100, 40)));

    Drawing scaled;
    assert(transformRegion(before, {}, QTransform::fromScale(1.2, 2), false, scaled, dirty));
    assert(scaled.strokes[0].points.last().pos == QPointF(372, 80));
    const auto enlarged = pixels(scaled);
    for (int x = 16; x < 369; ++x) assert(qAlpha(enlarged.pixel(x, 80)) == 160);
    Drawing rotated;
    QTransform turn;
    turn.translate(100, 0);
    turn.rotate(90);
    assert(transformRegion(before, {}, turn, false, rotated, dirty));
    assert(qAlpha(pixels(rotated).pixel(60, 125)) == 160);
    Drawing projected;
    const QTransform perspective(1, 0, .001, 0, 1, 0, 10, 70, 1);
    assert(transformRegion(before, selection, perspective, false, projected, dirty));
    assert(projected.strokes.size() == 3);
    const auto warped = pixels(projected);
    assert(qAlpha(warped.pixel(perspective.map(QPoint(128, 40)))) == 160);
    assert(!qAlpha(warped.pixel(128, 40)) && warped.pixel(230, 40) == original.pixel(230, 40));
    Drawing invalid;
    assert(!transformRegion(before, {}, QTransform::fromScale(0, 1), false, invalid, dirty));
    assert(pixels(before) == original);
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
    checkClippedInk();
    checkRegionEdits();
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
