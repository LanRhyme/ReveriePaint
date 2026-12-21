// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

#include <QtMath>
#include <QPainter>
#include <QPainterPath>
#include <algorithm>
#include <cmath>
#include <limits>

namespace reverie::ink {
namespace {

constexpr int MaxStrokes = 65536;
constexpr int MaxPoints = 1000000;
constexpr float MaxWidth = 2048;
constexpr float MinWidth = 0.1f;
constexpr double Eps = 1e-6;

bool valid(const QPointF &p)
{
    return std::abs(p.x()) <= 1000000 && std::abs(p.y()) <= 1000000;
}

inline double dot(QPointF a, QPointF b)
{
    return QPointF::dotProduct(a, b);
}

double projection(QPointF p, QPointF a, QPointF b)
{
    const auto v = b - a;
    const auto length2 = dot(v, v);
    return length2 > Eps ? qBound(0., dot(p - a, v) / length2, 1.) : 0.;
}

Point lerp(const Point &a, const Point &b, double t)
{
    auto mix = [t](float x, float y) { return float(x + (y - x) * t); };
    return {a.pos + (b.pos - a.pos) * t, mix(a.width, b.width),
            mix(a.pressure, b.pressure), mix(a.tiltX, b.tiltX), mix(a.tiltY, b.tiltY),
            mix(a.rotation, b.rotation), mix(a.elapsedMs, b.elapsedMs), t < .5 ? a.brush : b.brush};
}

struct Hit {
    int stroke = -1;
    double offset = 0; // segment index plus fraction along that segment
    double distance = std::numeric_limits<double>::infinity();

    void consider(int i, double t, const Point &point, QPointF pos, double radius)
    {
        const double d = QLineF(pos, point.pos).length();
        if (d <= radius + point.width * .5 && d < distance) {
            stroke = i;
            offset = t;
            distance = d;
        }
    }
};

Hit nearest(const Drawing &drawing, QPointF pos, double radius, bool endsOnly)
{
    Hit hit;
    const int pad = qCeil(radius);
    for (int i = drawing.strokes.size() - 1; i >= 0; --i) {
        const auto &line = drawing.strokes[i];
        if (!line.bounds.adjusted(-pad, -pad, pad, pad).contains(pos.toPoint())) continue;
        const auto &pts = line.points;
        if (endsOnly) {
            if (pts.size() < 2 || line.closed()) continue;
            hit.consider(i, 0, pts.first(), pos, radius);
            hit.consider(i, pts.size() - 1, pts.last(), pos, radius);
        } else if (pts.size() == 1) {
            hit.consider(i, 0, pts.first(), pos, radius);
        } else {
            for (int j = 1; j < pts.size(); ++j) {
                const auto &a = pts[j - 1], &b = pts[j];
                const double t = projection(pos, a.pos, b.pos);
                hit.consider(i, j - 1 + t, lerp(a, b, t), pos, radius);
            }
        }
    }
    return hit;
}

// Partition long strokes once per trim. Nearby segments usually touch only a few
// blocks, even when the line crosses its own bounding box thousands of times.
struct SegmentBlock {
    const Stroke *stroke;
    int first;
    int end;
    QRect bounds;
};

QVector<SegmentBlock> candidates(const Drawing &drawing, const Stroke &line)
{
    QVector<SegmentBlock> blocks;
    constexpr int blockSize = 32;
    for (const auto &other : drawing.strokes) {
        if (!other.bounds.intersects(line.bounds)) continue;
        const int n = other.points.size() - 1;
        for (int start = 0; start < n; start += blockSize) {
            const int end = qMin(start + blockSize, n);
            QRect bounds;
            for (int j = start; j <= end; ++j) {
                bounds |= QRect(other.points[j].pos.toPoint(), QSize(1, 1));
            }
            if (bounds.intersects(line.bounds)) blocks.append({&other, start, end, bounds});
        }
    }
    return blocks;
}

// Walk out from the touched segment. Stop at the first crossing in each direction.
// Adjacent segments of a stroke share a vertex and are not intersections.
double boundary(const Stroke &line, const QVector<SegmentBlock> &blocks, Hit hit, int direction)
{
    const int n = line.points.size() - 1;
    const bool loop = line.closed();
    const int start = qMin(int(hit.offset), n - 1);
    for (int step = 0; step <= n; ++step) {
        const int k = start + direction * step;
        if (!loop && (k < 0 || k >= n)) break;
        const int i = (k + n) % n;
        const QLineF seg(line.points[i].pos, line.points[i + 1].pos);
        const QRect box = QRectF(seg.p1(), seg.p2()).normalized().toAlignedRect().adjusted(-1, -1, 1, 1);
        double best = std::numeric_limits<double>::infinity();
        for (const auto &block : blocks) {
            if (!block.bounds.intersects(box)) continue;
            const auto &other = *block.stroke;
            for (int j = block.first; j < block.end; ++j) {
                if (&other == &line && (qAbs(i - j) <= 1 || (loop && qAbs(i - j) == n - 1))) continue;
                QPointF cross;
                if (seg.intersects(QLineF(other.points[j].pos, other.points[j + 1].pos), &cross)
                    != QLineF::BoundedIntersection) continue;
                const double t = k + projection(cross, seg.p1(), seg.p2());
                // An exact tap at a junction chooses the segment following it.
                const double delta = (t - hit.offset) * direction;
                if (direction < 0 ? delta >= -Eps : delta > Eps) best = qMin(best, delta);
            }
        }
        if (std::isfinite(best)) return hit.offset + direction * best;
    }
    return direction < 0 ? 0 : n;
}

void appendPart(QVector<Point> &out, const Stroke &line, double from, double to)
{
    if (to - from <= Eps) return;
    const auto &pts = line.points;
    auto at = [&](double offset) {
        const int i = qBound(0, int(offset), int(pts.size()) - 2);
        return lerp(pts[i], pts[i + 1], qBound(0., offset - i, 1.));
    };
    if (out.isEmpty()) out.append(at(from));
    for (int j = qFloor(from + Eps) + 1; j < to - Eps; ++j) out.append(pts[j]);
    out.append(at(to));
}

bool trim(Drawing &drawing, QPointF pos, float radius, QRect &dirty)
{
    const Hit hit = nearest(drawing, pos, radius, false);
    if (hit.stroke < 0) return false;
    const auto &target = drawing.strokes.at(hit.stroke);
    const auto blocks = candidates(drawing, target);
    const int n = target.points.size() - 1;
    const double left = n ? boundary(target, blocks, hit, -1) : 0;
    const double right = n ? boundary(target, blocks, hit, 1) : 0;
    const auto line = target;
    dirty = line.bounds;
    drawing.strokes.removeAt(hit.stroke);
    int index = hit.stroke;
    Stroke part{line.color, {}, {}, {}};
    auto insert = [&](double from, double to) {
        if (part.points.size() < 2) return;
        clipInk(part, line, from, to);
        if (line.ink.isEmpty() || !part.ink.isEmpty()) {
            part.updateBounds();
            drawing.strokes.insert(index++, part);
        }
        part.points.clear();
        part.ink.clear();
    };
    if (line.closed()) {
        if (right - left < n - Eps) {
            if (left < 0) appendPart(part.points, line, right, left + n);
            else if (right > n) appendPart(part.points, line, right - n, left);
            else {
                appendPart(part.points, line, right, n);
                appendPart(part.points, line, 0, left);
            }
            insert(right > n ? right - n : right, left < 0 ? left + n : left);
        }
    } else {
        appendPart(part.points, line, 0, left);
        insert(0, left);
        appendPart(part.points, line, right, n);
        insert(right, n);
    }
    return true;
}

bool join(Drawing &drawing, QPointF start, QPointF end, float radius, QRect &dirty, const Paint &paint)
{
    const Hit a = nearest(drawing, start, radius, true);
    const Hit b = nearest(drawing, end, radius, true);
    if (a.stroke < 0 || b.stroke < 0) return false;
    auto &lines = drawing.strokes;
    const bool closing = a.stroke == b.stroke;
    auto &line = lines[a.stroke];
    auto &other = lines[b.stroke];
    if (closing && (a.offset == b.offset || line.points.size() < 3)) return false;
    if (line.color != other.color) return false;
    if (!a.offset) std::reverse(line.points.begin(), line.points.end());
    if (!closing && b.offset) std::reverse(other.points.begin(), other.points.end());
    const Point first = line.points.constLast();
    const Point last = other.points.constFirst();
    if (!line.ink.isEmpty() || !other.ink.isEmpty()) {
        Stroke bridge{line.color, {first, last}, {}, {}};
        bridge.updateBounds();
        if (first.pos != last.pos && first.brush && (!paint || !paint(bridge, true))) return false;
        joinInk(line, bridge, closing ? nullptr : &other);
    }
    if (closing) {
        line.points.append(last);
    } else {
        if (first.pos == last.pos) other.points.removeFirst();
        line.points += other.points;
    }
    line.updateBounds();
    dirty = line.bounds;
    if (!closing) lines.removeAt(b.stroke);
    return true;
}

// Split sparse segments near the correction gesture, including long gaps bridged by Join.
// A sample is affected only once per gesture, regardless of the touch sampling frequency.
bool correctWidth(Stroke &line, const QVector<Point> &path, const QRectF &box, float radius, bool widen)
{
    QVector<Point> out;
    QVector<float> scales;
    bool changed = false;
    auto adjust = [&](Point p) {
        if (!box.contains(p.pos)) {
            scales.append(1);
            out.append(p);
            return;
        }
        double dist2 = radius * radius;
        QPointF a = path.first().pos;
        for (const auto &dab : path) {
            const QPointF d = p.pos - (a + (dab.pos - a) * projection(p.pos, a, dab.pos));
            dist2 = qMin(dist2, dot(d, d));
            a = dab.pos;
        }
        const double amount = qMax(0., 1. - std::sqrt(dist2) / radius);
        const float scale = 1.f + .25f * float(amount);
        const float w = qBound(MinWidth, widen ? p.width * scale : p.width / scale, MaxWidth);
        changed |= w != p.width;
        scales.append(w / p.width);
        p.width = w;
        out.append(p);
    };
    adjust(line.points.constFirst());
    for (int j = 1; j < line.points.size(); ++j) {
        const auto &a = line.points.at(j - 1), &b = line.points.at(j);
        // At high zoom a short correction can hit a very long segment. Subdivide
        // only the interval in reach, plus one unchanged sample on either side.
        const auto v = b.pos - a.pos;
        const double len = std::hypot(v.x(), v.y());
        if (len > radius / 3 && QRectF(a.pos, b.pos).normalized().adjusted(-1, -1, 1, 1).intersects(box)) {
            const double center = dot(box.center() - a.pos, v) / len;
            const double span = (qAbs(v.x()) * box.width() + qAbs(v.y()) * box.height()) / (2 * len);
            const int steps = qCeil(len * 3 / radius);
            const int low = qMax(1, qFloor((center - span) * steps / len));
            const int high = qMin(steps - 1, qCeil((center + span) * steps / len));
            if (out.size() + high - low + 1 > MaxPoints) return false;
            for (int i = low; i <= high; ++i) adjust(lerp(a, b, double(i) / steps));
        }
        adjust(b);
    }
    if (!changed) return false;
    line.points = std::move(out);
    if (!line.ink.isEmpty()) scaleInk(line, scales);
    line.updateBounds();
    return true;
}
} // namespace

void Stroke::updateBounds()
{
    bounds = {};
    for (const auto &patch : std::as_const(ink)) bounds |= patch.rect;
    for (const auto &p : std::as_const(points)) {
        const double r = .5 * p.width + 1;
        bounds |= QRectF(p.pos.x() - r, p.pos.y() - r, r * 2, r * 2).toAlignedRect();
    }
}

bool Stroke::closed() const
{
    return points.size() > 2 && points.first().pos == points.last().pos;
}

bool appendSamples(Stroke &input, const float *xyz, int count, float size, bool draw)
{
    if (!xyz || count <= 0 || count > MaxSamples - input.points.size()) return false;
    for (int i = 0; i < count; ++i) {
        const auto *sample = xyz + i * SampleStride;
        QPointF p(sample[0], sample[1]);
        const float pressure = sample[2];
        if (!valid(p) || !(pressure >= 0 && pressure <= 1) ||
            !(std::abs(sample[3]) <= 90 && std::abs(sample[4]) <= 90 &&
              std::abs(sample[5]) <= 360 && sample[6] >= 0 && std::isfinite(sample[6]))) return false;
        if (!input.points.isEmpty() && p == input.points.constLast().pos) continue;
        const float width = draw ? qBound(MinWidth, size * qBound(.05f, pressure, 1.f), MaxWidth) : 1.f;
        input.points.append({p, width, pressure, sample[3], sample[4], sample[5], sample[6], {}});
    }
    return true;
}

Snapshot edit(const Drawing &before, Action action, const float *xyz, int count,
              float size, QRgb color, float radius, QRect &dirty, const Paint &paint)
{
    dirty = {};
    auto result = std::make_shared<Drawing>(before);
    auto &lines = result->strokes;
    if (action == Clear) {
        for (const auto &line : before.strokes) dirty |= line.bounds;
        lines.clear();
        return dirty.isEmpty() ? nullptr : result;
    }
    if (!xyz || count < 1 || count > MaxSamples || !(radius >= .1 && radius <= 10000) ||
        !std::isfinite(size) || size <= 0) return {};
    Stroke input{color, {}, {}, {}};
    input.points.reserve(count);
    if (!appendSamples(input, xyz, count, size, action == Draw)) return {};
    switch (action) {
    case Draw:
        if (!qAlpha(color) || size > MaxWidth || (paint && !paint(input, false))) return {};
        input.updateBounds();
        dirty = input.bounds;
        lines.append(input);
        break;
    case Trim:
        if (!trim(*result, input.points.first().pos, radius, dirty)) return {};
        break;
    case Join:
        if (!join(*result, input.points.first().pos, input.points.last().pos, radius, dirty, paint)) return {};
        break;
    case Widen:
    case Narrow: {
        input.updateBounds();
        const int r = qCeil(radius);
        const auto box = input.bounds.adjusted(-r, -r, r, r);
        for (auto &line : lines) {
            if (!line.bounds.intersects(box)) continue;
            const QRect old = line.bounds;
            if (correctWidth(line, input.points, box, radius, action == Widen)) {
                dirty |= old | line.bounds;
            }
        }
        break;
    }
    default: return {};
    }
    if (dirty.isEmpty() || lines.size() > MaxStrokes) return {};
    qsizetype total = 0;
    for (const auto &s : std::as_const(lines)) total += s.points.size();
    return total <= MaxPoints && fitsArchive(*result) ? result : nullptr;
}

void render(const Drawing &drawing, QImage &tile, const QPoint &origin)
{
    tile.fill(Qt::transparent);
    QPainter painter(&tile);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.translate(-origin);
    const QRect box(origin, tile.size());
    for (const auto &line : drawing.strokes) {
        if (!line.bounds.intersects(box)) continue;
        if (!line.ink.isEmpty()) {
            for (const auto &patch : line.ink) {
                if (patch.rect.intersects(box)) painter.drawImage(patch.rect.topLeft(), patch.image());
            }
            continue;
        }
        // One winding fill keeps translucent joints and self-crossings at a single opacity.
        QPainterPath path;
        path.setFillRule(Qt::WindingFill);
        const Point *prev = nullptr;
        const QRectF clip(box.adjusted(-1, -1, 1, 1));
        for (const auto &p : line.points) {
            const double r = .5 * qMax(prev ? prev->width : p.width, p.width);
            const auto extent = QRectF(prev ? prev->pos : p.pos, p.pos).normalized().adjusted(-r, -r, r, r);
            if (!extent.intersects(clip)) {
                prev = &p;
                continue;
            }
            path.addEllipse(p.pos, .5 * p.width, .5 * p.width);
            if (prev) {
                const auto d = p.pos - prev->pos;
                const auto len = std::hypot(d.x(), d.y());
                if (len > Eps) {
                    const QPointF normal(-d.y() / len * .5, d.x() / len * .5);
                    path.moveTo(prev->pos - normal * prev->width);
                    path.lineTo(p.pos - normal * p.width);
                    path.lineTo(p.pos + normal * p.width);
                    path.lineTo(prev->pos + normal * prev->width);
                    path.closeSubpath();
                }
            }
            prev = &p;
        }
        painter.fillPath(path, QColor::fromRgba(line.color));
    }
}

} // namespace reverie::ink
