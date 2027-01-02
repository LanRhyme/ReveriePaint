// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

#include <QBitArray>
#include <QHash>
#include <QVarLengthArray>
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
    // Preserve the exact values accepted by the archive, especially MinWidth.
    if (t <= 0) return a;
    if (t >= 1) return b;
    auto mix = [t](double x, double y) { return float(x + (y - x) * t); };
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

// Group nearby segments once per gesture. Both intersection queries and sweeps
// use the original drawing so deleting a crossing cannot move a later cut.
struct SegmentBlock {
    int stroke, first, end;
    QRect bounds;
};

QVector<SegmentBlock> indexSegments(const Drawing &drawing)
{
    QVector<SegmentBlock> blocks;
    constexpr int blockSize = 32;
    for (int i = 0; i < drawing.strokes.size(); ++i) {
        const auto &line = drawing.strokes[i];
        const int n = line.points.size() - 1;
        if (n < blockSize) {
            if (n >= 0) blocks.append({i, 0, n, line.bounds});
            continue;
        }
        for (int start = 0; start < n; start += blockSize) {
            const int end = qMin(start + blockSize, n);
            double x0 = line.points[start].pos.x(), x1 = x0;
            double y0 = line.points[start].pos.y(), y1 = y0;
            float width = 0;
            for (int j = start; j <= end; ++j) {
                const auto &p = line.points[j];
                x0 = qMin(x0, p.pos.x());
                x1 = qMax(x1, p.pos.x());
                y0 = qMin(y0, p.pos.y());
                y1 = qMax(y1, p.pos.y());
                width = qMax(width, p.width);
            }
            const double pad = width * .5 + 1;
            const QRectF bounds(QPointF(x0 - pad, y0 - pad), QPointF(x1 + pad, y1 + pad));
            blocks.append({i, start, end, bounds.toAlignedRect()});
        }
    }
    return blocks;
}

// Clip the eraser's travel parameter to the half-plane f(u) >= 0.
bool clipLinear(double f0, double f1, double &lo, double &hi)
{
    if (f0 < 0 && f1 < 0) return false;
    if (f0 < 0) lo = qMax(lo, f0 / (f0 - f1));
    if (f1 < 0) hi = qMin(hi, f0 / (f0 - f1));
    return lo <= hi;
}

// Return the range of centerline offsets actually swept by the cursor. A
// perpendicular pass has a single offset, even if the disk overlaps a junction.
// Linear width interpolation keeps the test exact for tapered segments.
bool sweptRange(const Point &a, const Point &b, QPointF start, QPointF end, double radius,
                double &from, double &to)
{
    const auto v = b.pos - a.pos;
    const double len2 = dot(v, v);
    if (len2 <= Eps) return false;
    const double t0 = dot(start - a.pos, v) / len2;
    const double t1 = dot(end - a.pos, v) / len2;
    double lo = 0, hi = 1;
    if (!clipLinear(t0, t1, lo, hi) || !clipLinear(1 - t0, 1 - t1, lo, hi)) return false;
    const auto normal = QPointF(-v.y(), v.x()) / std::sqrt(len2);
    const double d0 = dot(start - a.pos, normal), d1 = dot(end - a.pos, normal);
    const double r0 = radius + .5 * (a.width + t0 * (b.width - a.width));
    const double r1 = radius + .5 * (a.width + t1 * (b.width - a.width));
    if (!clipLinear(r0 - d0, r1 - d1, lo, hi) || !clipLinear(r0 + d0, r1 + d1, lo, hi)) return false;
    from = qBound(0., t0 + (t1 - t0) * lo, 1.);
    to = qBound(0., t0 + (t1 - t0) * hi, 1.);
    if (from > to) std::swap(from, to);
    return true;
}

struct CutLine {
    QVector<double> edges;
    QBitArray removed;
    QVector<Stroke> parts;
    bool wrap = false;
    bool changed = false;

    bool partition(const Stroke &line, const Drawing &drawing, const QVector<SegmentBlock> &blocks, int &budget);
    void rebuild(const Stroke &line);
};

bool CutLine::partition(const Stroke &line, const Drawing &drawing,
                        const QVector<SegmentBlock> &blocks, int &budget)
{
    const int n = line.points.size() - 1;
    const bool loop = line.closed();
    wrap = loop;
    edges.append(0);
    // Cull distant strokes once per touched line, not once per point.
    QVarLengthArray<const SegmentBlock *, 64> nearby;
    for (const auto &block : blocks) {
        if (line.bounds.intersects(block.bounds)) nearby.append(&block);
    }
    for (int i = 0; i < n; ++i) {
        const QLineF seg(line.points[i].pos, line.points[i + 1].pos);
        const QRect box = QRectF(seg.p1(), seg.p2()).normalized().toAlignedRect().adjusted(-1, -1, 1, 1);
        for (const auto *block : nearby) {
            if (!block->bounds.intersects(box)) continue;
            const auto &other = drawing.strokes[block->stroke];
            for (int j = block->first; j < block->end; ++j) {
                if (&other == &line && (qAbs(i - j) <= 1 || (loop && qAbs(i - j) == n - 1))) continue;
                QPointF cross;
                if (seg.intersects(QLineF(other.points[j].pos, other.points[j + 1].pos), &cross)
                    != QLineF::BoundedIntersection) continue;
                const double t = i + projection(cross, seg.p1(), seg.p2());
                if (t <= Eps || t >= n - Eps) {
                    wrap = false; // the seam itself is a junction
                } else {
                    if (--budget < 0) return false;
                    edges.append(t);
                }
            }
        }
    }
    std::sort(edges.begin(), edges.end());
    edges.erase(std::unique(edges.begin(), edges.end(), [](double a, double b) {
        return b - a <= Eps;
    }), edges.end());
    edges.append(qMax(1, n)); // A dot is also one erasable interval.
    removed.resize(edges.size() - 1);
    return true;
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

void CutLine::rebuild(const Stroke &line)
{
    parts.clear();
    changed = false;
    auto keep = [&](double from, double to) {
        Stroke part{line.color, {}, {}, {}};
        if (from > to) {
            appendPart(part.points, line, from, edges.last());
            appendPart(part.points, line, 0, to);
        } else {
            appendPart(part.points, line, from, to);
        }
        if (part.points.size() < 2) return;
        clipInk(part, line, from, to);
        if (!line.ink.isEmpty() && part.ink.isEmpty()) return;
        part.updateBounds();
        parts.append(std::move(part));
    };
    int start = 0, end = removed.size();
    // Preserve a single continuous arc across the point where a loop was drawn.
    if (line.closed() && !removed[0] && !removed[end - 1]) {
        // At least one interval has been removed whenever rebuild is called.
        while (start < end && !removed[start]) ++start;
        while (end > start && !removed[end - 1]) --end;
        keep(edges[end], edges[start]);
    }
    while (start < end) {
        if (removed[start]) {
            ++start;
            continue;
        }
        const int first = start;
        while (start < end && !removed[start]) ++start;
        keep(edges[first], edges[start]);
    }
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

void appendRange(QVector<Point> &out, const Stroke &line, double from, double to)
{
    appendPart(out, line, from, to);
}

bool validDrawing(const Drawing &drawing)
{
    if (drawing.strokes.size() > MaxStrokes) return false;
    qsizetype total = 0;
    for (const auto &s : drawing.strokes) total += s.points.size();
    return total <= MaxPoints && fitsArchive(drawing);
}

struct TrimSession::State {
    const Drawing before;
    const double radius;
    const QVector<SegmentBlock> blocks;
    QHash<int, CutLine> cuts;
    int processed = 0;
    int budget = MaxPoints;
    Snapshot after;

    State(const Drawing &source, float r) : before(source), radius(r), blocks(indexSegments(before)) {}

    bool erase(int index, double from, double to, QRect &dirty)
    {
        auto &cut = cuts[index];
        const auto &line = before.strokes[index];
        if (cut.edges.isEmpty() && !cut.partition(line, before, blocks, budget)) return false;
        const auto &edges = std::as_const(cut.edges);
        const int last = cut.removed.size() - 1;
        const int indexAfter = std::upper_bound(edges.begin(), edges.end(), from + Eps) - edges.begin();
        const int first = qBound(0, indexAfter - 1, last);
        // A tap exactly on a junction chooses just the following interval.
        for (int i = first; i <= last && (i == first || edges[i] < to - Eps); ++i) {
            if (cut.removed.testBit(i)) continue;
            cut.removed.setBit(i);
            if (cut.wrap && (i == 0 || i == last)) cut.removed.setBit(i == 0 ? last : 0);
            cut.changed = true;
            dirty |= line.bounds;
        }
        return true;
    }

    bool sweep(QPointF start, QPointF end, QRect &dirty)
    {
        const int pad = qCeil(radius) + 1;
        const auto box = QRectF(start, end).normalized().toAlignedRect().adjusted(-pad, -pad, pad, pad);
        for (const auto &block : blocks) {
            if (!block.bounds.intersects(box)) continue;
            const auto &line = before.strokes[block.stroke];
            const auto &pts = line.points;
            const int n = pts.size() - 1;
            const int limit = block.end == n ? n + 1 : block.end;
            for (int i = block.first; i < limit; ++i) {
                const auto &p = pts[i];
                if (i < n) {
                    double from, to;
                    if (sweptRange(p, pts[i + 1], start, end, radius, from, to) &&
                        !erase(block.stroke, i + from, i + to, dirty)) return false;
                }
                // Round caps, dots and outside corners where neither adjacent
                // segment contains the perpendicular foot. Internal samples
                // must not act as extra caps beyond a nearby intersection.
                const auto d = start + (end - start) * projection(p.pos, start, end) - p.pos;
                const double r = radius + .5 * p.width;
                if (dot(d, d) > r * r) continue;
                if (i == n && line.closed()) continue;
                const int prev = i ? i - 1 : (line.closed() ? n - 1 : -1);
                if (prev >= 0 && dot(d, p.pos - pts[prev].pos) <= 0) continue;
                if (i < n && dot(d, pts[i + 1].pos - p.pos) >= 0) continue;
                if (!erase(block.stroke, i, i, dirty)) return false;
            }
        }
        return true;
    }

    bool rebuild()
    {
        auto result = std::make_shared<Drawing>();
        auto &out = result->strokes;
        out.reserve(before.strokes.size());
        for (int i = 0; i < before.strokes.size(); ++i) {
            auto cut = cuts.find(i);
            if (cut == cuts.end()) {
                out.append(before.strokes[i]);
            } else {
                if (cut->changed) cut->rebuild(before.strokes[i]);
                out += cut->parts;
            }
            if (out.size() > MaxStrokes) return false;
        }
        if (!validDrawing(*result)) return false;
        after = std::move(result);
        return true;
    }
};

TrimSession::TrimSession(const Drawing &before, float radius) : state(std::make_unique<State>(before, radius)) {}
TrimSession::~TrimSession() = default;

Snapshot TrimSession::result() const
{
    return state->after;
}

bool TrimSession::advance(const QVector<Point> &path, QRect &changed)
{
    changed = {};
    auto &s = *state;
    if (path.isEmpty() || path.size() < s.processed || path.size() > MaxSamples ||
        !(s.radius >= .05f && s.radius <= 10000)) return false;
    if (!s.processed) {
        const Hit hit = nearest(s.before, path.first().pos, s.radius, false);
        if (hit.stroke >= 0 && !s.erase(hit.stroke, hit.offset, hit.offset, changed)) return false;
        s.processed = 1;
    }
    for (; s.processed < path.size(); ++s.processed) {
        if (!s.sweep(path[s.processed - 1].pos, path[s.processed].pos, changed)) return false;
    }
    return changed.isEmpty() || s.rebuild();
}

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
        const float width = draw ? qBound(MinWidth, size * qBound(.05f, pressure, 1.f), MaxWidth) : 1.f;
        if (!input.points.isEmpty() && p == input.points.constLast().pos) {
            if (draw && i + 1 == count) {
                input.points.last() = {p, width, pressure, sample[3], sample[4], sample[5], sample[6], {}};
            }
            continue;
        }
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
    if (!xyz || count < 1 || count > MaxSamples || !(radius >= .05f && radius <= 10000) ||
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
    case Trim: {
        TrimSession trim(before, radius);
        return trim.advance(input.points, dirty) ? trim.result() : nullptr;
    }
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
    return !dirty.isEmpty() && validDrawing(*result) ? result : nullptr;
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
