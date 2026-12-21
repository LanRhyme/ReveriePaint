// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

#include <QPainter>
#include <QSet>
#include <QtMath>
#include <zlib.h>
#include <algorithm>
#include <cmath>
#include <limits>

namespace reverie::ink {
namespace {
QByteArray pack(const QImage &image)
{
    const uLong length = image.sizeInBytes();
    uLongf bytes = compressBound(length);
    QByteArray data(bytes, Qt::Uninitialized);
    if (compress2(reinterpret_cast<Bytef *>(data.data()), &bytes, image.constBits(), length, 1) != Z_OK) {
        throw std::bad_alloc();
    }
    data.resize(bytes);
    return data;
}

struct Segment {
    QPointF a, delta;
    double inverse;
    int index;
    double project(QPointF p) const
    {
        return qBound(0., QPointF::dotProduct(p - a, delta) * inverse, 1.);
    }
};

struct Foot {
    QPointF pos;
    int index;
    double t;
};

// Discard segments too far away to be the closest anywhere in this rectangle.
// Distance to each segment can change by at most half the diagonal from the centre.
QVector<Segment> nearSegments(const Stroke &line, const QRect &rect)
{
    QVector<Segment> result;
    const QPointF center = QRectF(rect).center();
    const double diagonal = std::hypot(rect.width(), rect.height());
    double best = std::numeric_limits<double>::infinity();
    const auto &pts = line.points;
    for (int i = 0; i < qMax(1, int(pts.size()) - 1); ++i) {
        const auto a = pts[i].pos;
        const auto v = pts[qMin(i + 1, int(pts.size()) - 1)].pos - a;
        const double length2 = QPointF::dotProduct(v, v);
        const Segment s{a, v, length2 ? 1. / length2 : 0., i};
        const double distance = QLineF(center, a + v * s.project(center)).length();
        if (distance > best + diagonal) continue;
        best = qMin(best, distance);
        result.append(s);
    }
    result.removeIf([&](const Segment &s) {
        return QLineF(center, s.a + s.delta * s.project(center)).length() > best + diagonal;
    });
    return result;
}

Foot nearest(const QVector<Segment> &segments, QPointF p)
{
    Foot foot{};
    double best = std::numeric_limits<double>::infinity();
    for (const auto &s : segments) {
        const double t = s.project(p);
        const auto pos = s.a + s.delta * t;
        const auto d = p - pos;
        const double distance = QPointF::dotProduct(d, d);
        if (distance < best) {
            best = distance;
            foot = {pos, s.index, t};
        }
    }
    return foot;
}

void cover(QSet<QPoint> &origins, QRect rect)
{
    const int x0 = qFloor(double(rect.left()) / TileSide) * TileSide;
    const int y0 = qFloor(double(rect.top()) / TileSide) * TileSide;
    for (int y = y0; y <= rect.bottom(); y += TileSide) {
        for (int x = x0; x <= rect.right(); x += TileSide) origins.insert({x, y});
    }
}

QRgb interpolate(const QImage &src, QPointF p)
{
    const int x = qFloor(p.x()), y = qFloor(p.y());
    if (x < 0 || y < 0 || x + 1 >= src.width() || y + 1 >= src.height()) return 0;
    const auto *row = reinterpret_cast<const QRgb *>(src.constScanLine(y)) + x;
    const auto *next = reinterpret_cast<const QRgb *>(src.constScanLine(y + 1)) + x;
    const double dx = p.x() - x, dy = p.y() - y;
    auto mix = [&](int shift) {
        auto chan = [shift](QRgb c) { return double((c >> shift) & 255); };
        return qRound((chan(row[0]) * (1 - dx) + chan(row[1]) * dx) * (1 - dy) +
                      (chan(next[0]) * (1 - dx) + chan(next[1]) * dx) * dy);
    };
    return qUnpremultiply(qRgba(mix(16), mix(8), mix(0), mix(24)));
}
} // namespace

QImage Patch::image() const
{
    QImage result(rect.size(), QImage::Format_ARGB32);
    if (result.isNull()) return {};
    uLongf n = result.sizeInBytes();
    if (uncompress(result.bits(), &n, reinterpret_cast<const Bytef *>(pixels.constData()), pixels.size()) != Z_OK ||
        n != uLongf(result.sizeInBytes())) return {};
    return result;
}

void appendPatch(QVector<Patch> &ink, const QImage &image, QPoint origin)
{
    int l = image.width(), r = -1, t = image.height(), b = -1;
    for (int y = 0; y < image.height(); ++y) {
        const auto *row = reinterpret_cast<const QRgb *>(image.constScanLine(y));
        for (int x = 0; x < image.width(); ++x) {
            if (!qAlpha(row[x])) continue;
            l = qMin(l, x);
            r = qMax(r, x);
            t = qMin(t, y);
            b = y;
        }
    }
    if (r < l) return;
    const QRect rect(QPoint(l, t), QPoint(r, b));
    ink.append({rect.translated(origin), pack(rect == image.rect() ? image : image.copy(rect))});
}

void Stroke::mirror(bool horizontal, const QRect &area)
{
    const int edge = horizontal ? area.left() + area.right() + 1 : area.top() + area.bottom() + 1;
    for (auto &p : points) {
        if (horizontal) {
            p.pos.setX(edge - p.pos.x());
            p.tiltX = -p.tiltX;
        } else {
            p.pos.setY(edge - p.pos.y());
            p.tiltY = -p.tiltY;
        }
        p.rotation = std::remainder((horizontal ? 0.f : 180.f) - p.rotation, 360.f);
    }
    for (auto &patch : ink) {
        if (horizontal) patch.rect.moveLeft(edge - patch.rect.right() - 1);
        else patch.rect.moveTop(edge - patch.rect.bottom() - 1);
#if QT_VERSION >= QT_VERSION_CHECK(6, 9, 0)
        patch.pixels = pack(patch.image().flipped(horizontal ? Qt::Horizontal : Qt::Vertical));
#else
        patch.pixels = pack(patch.image().mirrored(horizontal, !horizontal));
#endif
    }
    updateBounds();
}

void clipInk(Stroke &part, const Stroke &source, double from, double to)
{
    // Partition the original impression by arc position. Never start a new dab
    // sequence at a cut, which would reset spacing and random texture phase.
    auto keep = [=](double d) { return from <= to ? d >= from && d <= to : d >= from || d <= to; };
    for (const auto &patch : source.ink) {
        const auto segments = nearSegments(source, patch.rect);
        bool all = true, any = false;
        for (const auto &s : segments) {
            const bool boundary = (from >= s.index && from <= s.index + 1) ||
                                  (to >= s.index && to <= s.index + 1);
            all &= !boundary && keep(s.index);
            any |= boundary || keep(s.index);
        }
        if (!any) continue;
        if (all) {
            part.ink.append(patch);
            continue;
        }
        QImage img = patch.image();
        for (int y = 0; y < img.height(); ++y) {
            auto *row = reinterpret_cast<QRgb *>(img.scanLine(y));
            for (int x = 0; x < img.width(); ++x) {
                if (!qAlpha(row[x])) continue;
                const auto foot = nearest(segments, patch.rect.topLeft() + QPointF(x + .5, y + .5));
                if (!keep(foot.index + foot.t)) row[x] = 0;
            }
        }
        appendPatch(part.ink, img, patch.rect.topLeft());
    }
}

// A selection can lift just the rim of a broad stroke without touching its
// axis. Keep the brush samples along that rim, not a second full-length path.
void fitInkFragment(Stroke &line)
{
    QRect ink;
    for (const auto &patch : std::as_const(line.ink)) ink |= patch.rect;
    const QRectF box(ink);
    if (ink.isEmpty() || line.points.isEmpty()) return;
    // A narrow eraser running along the axis can leave ink on both sides.
    if (std::all_of(line.points.cbegin(), line.points.cend(),
                    [&](const Point &p) { return box.contains(p.pos); })) return;

    double first = line.points.size(), last = -1;
    double minX = std::numeric_limits<double>::infinity(), minY = minX, maxX = -minX, maxY = -minX;
    for (const auto &patch : std::as_const(line.ink)) {
        const auto segments = nearSegments(line, patch.rect);
        const auto image = patch.image();
        if (image.isNull()) throw std::bad_alloc();
        for (int y = 0; y < image.height(); ++y) {
            const auto *row = reinterpret_cast<const QRgb *>(image.constScanLine(y));
            for (int x = 0; x < image.width(); ++x) {
                if (!qAlpha(row[x])) continue;
                const QPointF p = patch.rect.topLeft() + QPointF(x + .5, y + .5);
                const auto foot = nearest(segments, p);
                first = qMin(first, foot.index + foot.t);
                last = qMax(last, foot.index + foot.t);
                const auto offset = p - foot.pos;
                minX = qMin(minX, offset.x());
                maxX = qMax(maxX, offset.x());
                minY = qMin(minY, offset.y());
                maxY = qMax(maxY, offset.y());
            }
        }
    }
    if (last < first) return;
    QVector<Point> points;
    appendRange(points, line, first, last);
    const float width = qMax(maxX - minX, maxY - minY) + 1;
    if (points.isEmpty()) {
        auto dot = line.points.at(qRound(first));
        dot.pos = box.center();
        dot.width = qMin(dot.width, width);
        points.append(dot);
    } else {
        const QPointF shift((minX + maxX) * .5, (minY + maxY) * .5);
        for (auto &p : points) {
            p.pos.setX(qBound(box.left(), p.pos.x() + shift.x(), box.right()));
            p.pos.setY(qBound(box.top(), p.pos.y() + shift.y(), box.bottom()));
            p.width = qMin(p.width, width);
        }
    }
    line.points = std::move(points);
    line.updateBounds();
}

void scaleInk(Stroke &line, const QVector<float> &scales)
{
    // Pull from the captured texture perpendicular to the path. Pressure is
    // deliberately unchanged: changing pressure would also change flow and hue.
    int pad = 2;
    const auto limits = std::minmax_element(scales.cbegin(), scales.cend());
    const double stretch = qMax(1. - *limits.first, *limits.second - 1.);
    for (const auto &p : std::as_const(line.points)) {
        const double diameter = qMax(p.width, p.brush ? p.brush->size : 0.f);
        pad = qMax(pad, qCeil(stretch * diameter) + 2);
    }
    QSet<QPoint> origins;
    for (const auto &patch : std::as_const(line.ink)) cover(origins, patch.rect.adjusted(-pad, -pad, pad, pad));
    QVector<Patch> result;
    const Drawing source{{line}};
    const int last = line.points.size() - 1;
    for (const auto origin : std::as_const(origins)) {
        const QRect tile(origin, QSize(TileSide, TileSide));
        const auto segments = nearSegments(line, tile);
        QImage dst(tile.size(), QImage::Format_ARGB32);
        render(source, dst, origin);
        const bool changed = std::any_of(segments.begin(), segments.end(), [&](const Segment &s) {
            return scales[s.index] != 1 || scales[qMin(last, s.index + 1)] != 1;
        });
        if (changed) {
            const auto area = tile.adjusted(-pad, -pad, pad, pad);
            QImage src(area.size(), QImage::Format_ARGB32_Premultiplied);
            render(source, src, area.topLeft());
            for (int y = 0; y < tile.height(); ++y) {
                auto *row = reinterpret_cast<QRgb *>(dst.scanLine(y));
                for (int x = 0; x < tile.width(); ++x) {
                    const auto p = origin + QPointF(x + .5, y + .5);
                    const auto foot = nearest(segments, p);
                    const auto a = scales[foot.index], b = scales[qMin(foot.index + 1, last)];
                    const double scale = a + (b - a) * foot.t;
                    if (scale == 1) continue;
                    const auto offset = (p - foot.pos) * (1. / scale - 1.);
                    if (std::abs(offset.x()) >= pad - 1 || std::abs(offset.y()) >= pad - 1) continue;
                    row[x] = interpolate(src, QPointF(x + pad, y + pad) + offset);
                }
            }
        }
        appendPatch(result, dst, origin);
    }
    if (!result.isEmpty()) line.ink = std::move(result);
}

void joinInk(Stroke &line, const Stroke &bridge, const Stroke *other)
{
    Drawing layers{{line}};
    if (other) layers.strokes.append(*other);
    const auto start = bridge.points.first().pos;
    const auto delta = bridge.points.last().pos - start;
    const double length2 = QPointF::dotProduct(delta, delta);
    const Drawing gap{{bridge}};
    QSet<QPoint> origins;
    auto include = [&](const Stroke &s) {
        if (s.ink.isEmpty()) cover(origins, s.bounds);
        for (const auto &patch : s.ink) cover(origins, patch.rect);
    };
    for (const auto &s : std::as_const(layers.strokes)) include(s);
    if (length2 > 0) include(bridge);
    line.ink.clear();
    QImage img(TileSide, TileSide, QImage::Format_ARGB32);
    QImage fill(img.size(), img.format());
    for (const auto origin : std::as_const(origins)) {
        render(layers, img, origin);
        if (length2 > 0 && bridge.bounds.intersects(QRect(origin, img.size()))) {
            // A round cap extending past a trimmed endpoint would double the
            // pigment at the crossing. Only lay down ink between the endpoints.
            render(gap, fill, origin);
            for (int y = 0; y < img.height(); ++y) {
                auto *row = reinterpret_cast<QRgb *>(img.scanLine(y));
                const auto *src = reinterpret_cast<const QRgb *>(fill.constScanLine(y));
                for (int x = 0; x < img.width(); ++x) {
                    if (qAlpha(src[x]) <= qAlpha(row[x])) continue;
                    const double d = QPointF::dotProduct(origin + QPointF(x + .5, y + .5) - start, delta);
                    if (d >= 0 && d <= length2) row[x] = src[x];
                }
            }
        }
        appendPatch(line.ink, img, origin);
    }
}
} // namespace reverie::ink
