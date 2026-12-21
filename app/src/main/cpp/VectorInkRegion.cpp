// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

#include <QPainter>
#include <QtMath>
#include <algorithm>
#include <cmath>

namespace reverie::ink {
namespace {
constexpr int MaxTiles = MaxBytes / (TileSide * TileSide);
constexpr QSize TileSize(TileSide, TileSide);

QPoint originAt(QPoint pixel)
{
    return {qFloor(double(pixel.x()) / TileSide) * TileSide, qFloor(double(pixel.y()) / TileSide) * TileSide};
}

template<class Visit>
bool visitTiles(QRect box, Visit visit)
{
    const QPoint start = originAt(box.topLeft());
    for (int y = start.y(); y <= box.bottom(); y += TileSide) {
        for (int x = start.x(); x <= box.right(); x += TileSide) {
            if (!visit(QPoint(x, y))) return false;
        }
    }
    return true;
}

class Coverage {
public:
    explicit Coverage(const Region &mask) : region(mask) {}

    int alpha(QPoint p)
    {
        if (!region.bounds.contains(p)) return 0;
        if (!current->area.contains(p)) {
            // A cropped patch spans at most 2x2 mask tiles. Keep all four
            // across scanlines, including empty tiles of a sparse eraser.
            const auto origin = originAt(p);
            current = &cache[(origin.x() / TileSide) & 1][(origin.y() / TileSide) & 1];
            if (current->area.topLeft() != origin || current->area.isEmpty()) {
                current->area = QRect(origin, TileSize);
                current->tile = region.tile(origin);
            }
        }
        if (current->tile.isNull()) return 0;
        return current->tile.constScanLine(p.y() - current->area.y())[p.x() - current->area.x()];
    }

    bool selected(QPointF p) { return alpha({qFloor(p.x()), qFloor(p.y())}) >= 128; }
    const Region &region;
private:
    struct Entry { QRect area; QImage tile; };
    Entry cache[2][2];
    Entry *current = &cache[0][0];
};

struct Span { double start, end; };

// Find mask transitions even between distant input samples (for example a
// straight connector). Only scan the part of the segment inside the mask box.
bool spansFor(const Stroke &line, Coverage &mask, QVector<Span> &kept, QVector<Span> &picked)
{
    const auto &pts = line.points;
    bool inside = mask.selected(pts.first().pos);
    double start = 0;
    auto transition = [&](double t) {
        if (t > start + 1e-6) (inside ? picked : kept).append({start, t});
        start = t;
        inside = !inside;
    };
    const QRectF bounds(mask.region.bounds);
    int budget = 16000000;
    for (int i = 1; i < pts.size(); ++i) {
        const auto a = pts[i - 1].pos;
        const auto v = pts[i].pos - a;
        double lo = 0, hi = 1;
        auto clip = [&](double coord, double span, double low, double high) {
            if (qFuzzyIsNull(span)) return coord >= low && coord <= high;
            double p = (low - coord) / span, q = (high - coord) / span;
            if (p > q) std::swap(p, q);
            lo = qMax(lo, p);
            hi = qMin(hi, q);
            return lo <= hi;
        };
        if (!clip(a.x(), v.x(), bounds.left(), bounds.right()) ||
            !clip(a.y(), v.y(), bounds.top(), bounds.bottom())) continue;
        const double length = qMax(std::abs(v.x()), std::abs(v.y()));
        const int steps = qMax(1, qCeil(length * (hi - lo) * 2));
        if ((budget -= steps) < 0) return false;
        double prev = lo;
        for (int k = 0; k <= steps; ++k) {
            const double t = lo + (hi - lo) * k / steps;
            if (mask.selected(a + v * t) != inside) {
                double left = prev, right = t;
                for (int j = 0; j < 8; ++j) {
                    const double mid = (left + right) * .5;
                    if (mask.selected(a + v * mid) == inside) left = mid;
                    else right = mid;
                }
                transition(i - 1 + (left + right) * .5);
            }
            prev = t;
        }
        if (hi < 1 && inside) transition(i - 1 + hi);
    }
    if (pts.size() > 1) transition(pts.size() - 1);
    return true;
}

// Pixel coverage and centerline cuts serve different purposes. Pixels at a
// partial cut belong to the nearest surviving part, never to a new round cap.
void appendParts(Drawing &out, const Stroke &line, QVector<Span> spans)
{
    if (line.ink.isEmpty()) return;
    const int n = line.points.size() - 1;
    if (spans.isEmpty() || (spans.size() == 1 && spans.first().start == 0 && spans.first().end == n)) {
        out.strokes.append(line);
        if (spans.isEmpty()) fitInkFragment(out.strokes.last());
        return;
    }
    const bool wrap = line.closed() && spans.size() > 1 && spans.first().start == 0 && spans.last().end == n;
    const int count = spans.size() - (wrap ? 1 : 0);
    for (int i = 0; i < count; ++i) {
        Stroke part{line.color, {}, {}, {}};
        if (wrap && !i) appendRange(part.points, line, spans.last().start, n);
        appendRange(part.points, line, spans[i].start, spans[i].end);
        if (part.points.isEmpty()) continue;
        if (count == 1) {
            part.ink = line.ink;
        } else {
            const int prior = i ? i : (wrap ? count : 0);
            const double left = prior ? (spans[prior - 1].end + spans[prior].start) * .5 : 0;
            const double right = i + 1 == spans.size() ? n :
                std::nextafter((spans[i].end + spans[i + 1].start) * .5, 0.);
            clipInk(part, line, left, right);
        }
        if (part.ink.isEmpty()) continue;
        part.updateBounds();
        out.strokes.append(std::move(part));
    }
}

bool partitionStroke(const Stroke &source, Coverage &mask, Drawing *outside, Drawing *inside, QRect &dirty)
{
    if (source.points.isEmpty()) return false;
    if (!source.bounds.intersects(mask.region.bounds)) {
        if (outside) outside->strokes.append(source);
        return true;
    }
    Stroke a{source.color, source.points, {}, {}}, b{source.color, source.points, {}, {}};
    bool touched = false;
    auto splitImage = [&](QPoint origin, QImage img) {
        if (img.isNull()) return false;
        QImage selected;
        if (inside) {
            selected = QImage(img.size(), img.format());
            if (selected.isNull()) return false;
            selected.fill(Qt::transparent);
        }
        for (int y = 0; y < img.height(); ++y) {
            auto *row = reinterpret_cast<QRgb *>(img.scanLine(y));
            auto *dst = inside ? reinterpret_cast<QRgb *>(selected.scanLine(y)) : nullptr;
            for (int x = 0; x < img.width(); ++x) {
                const int alpha = qAlpha(row[x]);
                if (!alpha) continue;
                const int part = (alpha * mask.alpha(origin + QPoint(x, y)) + 127) / 255;
                if (!part) continue;
                touched = true;
                const auto rgb = row[x] & 0xffffff;
                if (dst) dst[x] = rgb | (quint32(part) << 24);
                row[x] = part == alpha ? 0 : rgb | (quint32(alpha - part) << 24);
            }
        }
        if (outside) appendPatch(a.ink, img, origin);
        if (inside) appendPatch(b.ink, selected, origin);
        return true;
    };
    if (source.ink.isEmpty()) {
        // Legacy round lines acquire a pixel impression only when clipped.
        const Drawing draft{{source}};
        int tiles = 0;
        if (!visitTiles(source.bounds, [&](QPoint origin) {
            if (++tiles > MaxTiles) return false;
            QImage img(TileSize, QImage::Format_ARGB32);
            if (img.isNull()) return false;
            render(draft, img, origin);
            return splitImage(origin, std::move(img));
        })) return false;
    } else {
        for (const auto &patch : source.ink) {
            if (!patch.rect.intersects(mask.region.bounds)) {
                if (outside) a.ink.append(patch);
            } else if (!splitImage(patch.rect.topLeft(), patch.image())) return false;
        }
    }
    if (!touched) {
        if (outside) outside->strokes.append(source);
        return true;
    }
    dirty |= source.bounds.intersected(mask.region.bounds);
    QVector<Span> kept, picked;
    if (!spansFor(source, mask, kept, picked)) return false;
    if (outside) {
        a.updateBounds();
        appendParts(*outside, a, kept);
    }
    if (inside) {
        b.updateBounds();
        appendParts(*inside, b, picked);
    }
    return true;
}

bool inRange(const QRectF &r)
{
    return r.left() >= -1000000 && r.top() >= -1000000 && r.right() <= 1000000 && r.bottom() <= 1000000;
}

// Pull each output tile from a continuous source image with a sampling margin.
// Filtering individual cropped patches independently leaves seams at tile edges.
bool mapStroke(Stroke &line, const QTransform &matrix, const QTransform &inverse)
{
    if (!inRange(matrix.mapRect(QRectF(line.bounds)))) return false;
    const Drawing source{{line}};
    for (auto &p : line.points) {
        const QPointF mapped = matrix.map(p.pos);
        const auto dx = matrix.map(p.pos + QPointF(1, 0)) - mapped;
        const auto dy = matrix.map(p.pos + QPointF(0, 1)) - mapped;
        const double scale = std::sqrt(std::abs(dx.x() * dy.y() - dx.y() * dy.x()));
        if (!std::isfinite(scale) || !(std::abs(mapped.x()) <= 1000000 && std::abs(mapped.y()) <= 1000000))
            return false;
        p.pos = mapped;
        p.width = qBound(.1f, float(p.width * scale), 2048.f);
    }
    if (matrix.type() <= QTransform::TxTranslate && matrix.dx() == qRound(matrix.dx()) &&
        matrix.dy() == qRound(matrix.dy())) {
        for (auto &patch : line.ink) patch.rect.translate(qRound(matrix.dx()), qRound(matrix.dy()));
    } else if (!line.ink.isEmpty()) {
        QSet<QPoint> origins;
        for (const auto &patch : std::as_const(line.ink)) {
            const auto box = matrix.mapRect(QRectF(patch.rect).adjusted(-1, -1, 1, 1));
            if (!inRange(box) || !visitTiles(box.toAlignedRect(), [&](QPoint p) {
                origins.insert(p);
                return origins.size() <= MaxTiles;
            })) return false;
        }
        line.ink.clear();
        for (const auto origin : std::as_const(origins)) {
            QImage tile(TileSize, QImage::Format_ARGB32);
            if (tile.isNull()) return false;
            tile.fill(Qt::transparent);
            QPainter painter(&tile);
            painter.setRenderHint(QPainter::SmoothPixmapTransform);
            const auto rect = inverse.mapRect(QRectF(QRect(origin, TileSize))).adjusted(-2, -2, 2, 2)
                .intersected(QRectF(source.strokes.first().bounds).adjusted(-2, -2, 2, 2)).toAlignedRect();
            if (rect.isEmpty()) continue;
            if (qint64(rect.width()) * rect.height() > 16 * 1024 * 1024) return false;
            QImage pixels(rect.size(), QImage::Format_ARGB32_Premultiplied);
            if (pixels.isNull()) return false;
            render(source, pixels, rect.topLeft());
            painter.setTransform(matrix * QTransform::fromTranslate(-origin.x(), -origin.y()));
            painter.drawImage(rect.topLeft(), pixels);
            painter.end();
            appendPatch(line.ink, tile, origin);
        }
        if (line.ink.isEmpty()) return false;
    }
    line.updateBounds();
    return true;
}
} // namespace

bool splitRegion(const Drawing &source, const Region &region, Drawing *outside, Drawing *inside, QRect &dirty)
try {
    dirty = {};
    if (!region.tile) {
        if (inside) *inside = source;
        for (const auto &line : source.strokes) dirty |= line.bounds;
        return true;
    }
    Coverage mask(region);
    for (const auto &line : source.strokes) {
        if (!partitionStroke(line, mask, outside, inside, dirty)) return false;
    }
    return (!outside || validDrawing(*outside)) && (!inside || validDrawing(*inside));
} catch (const std::bad_alloc &) {
    // Tile allocation and compression can fail. Never commit a partial split.
    return false;
}

bool transformRegion(const Drawing &source, const Region &region, const QTransform &matrix,
                     bool copyOnly, Drawing &out, QRect &dirty)
try {
    bool ok = false;
    const QTransform inverse = matrix.inverted(&ok);
    if (!ok) return false;
    Drawing moving;
    if (!splitRegion(source, region, copyOnly ? nullptr : &out, &moving, dirty)) return false;
    if (copyOnly) out = source;
    for (auto &line : moving.strokes) {
        if (!mapStroke(line, matrix, inverse)) return false;
        dirty |= line.bounds;
        out.strokes.append(std::move(line));
    }
    return validDrawing(out);
} catch (const std::bad_alloc &) {
    return false;
}

bool EraserMask::advance(const QVector<Point> &path, const QRect &canvas)
{
    changed.clear();
    if (path.isEmpty() || path.size() < processed || path.size() > MaxSamples ||
        !(radius >= .05f && radius <= 1024)) return false;
    for (; processed < path.size(); ++processed) {
        const auto a = path[qMax(0, processed - 1)].pos;
        const auto b = path[processed].pos;
        const double pad = radius + 1;
        const QRect rect = QRectF(a, b).normalized().adjusted(-pad, -pad, pad, pad).toAlignedRect() & canvas;
        if (rect.isEmpty()) continue;
        bounds |= rect;
        const auto v = b - a;
        const auto length2 = QPointF::dotProduct(v, v);
        const double reach = pad + TileSide * std::sqrt(.5);
        if (!visitTiles(rect, [&](QPoint origin) {
            // A long diagonal should allocate tiles along the sweep only.
            const auto delta = origin + QPointF(TileSide * .5, TileSide * .5) - a;
            const double t = length2 ? qBound(0., QPointF::dotProduct(delta, v) / length2, 1.) : 0.;
            const auto distance = delta - v * t;
            if (QPointF::dotProduct(distance, distance) > reach * reach) return true;
            auto &tile = tiles[origin];
            if (tiles.size() > MaxTiles) return false;
            if (tile.isNull()) {
                tile = QImage(TileSize, QImage::Format_Alpha8);
                if (tile.isNull()) return false;
                tile.fill(0);
            }
            QPainter painter(&tile);
            painter.translate(-origin);
            painter.setClipRect(canvas);
            painter.setRenderHint(QPainter::Antialiasing);
            if (a == b) {
                painter.setPen(Qt::NoPen);
                painter.setBrush(Qt::white);
                painter.drawEllipse(a, radius, radius);
            } else {
                painter.setPen(QPen(Qt::white, radius * 2., Qt::SolidLine, Qt::RoundCap));
                painter.drawLine(a, b);
            }
            changed.insert(origin);
            return true;
        })) return false;
    }
    return true;
}

Region EraserMask::region(const Region &selection) const
{
    return {selection.tile ? bounds.intersected(selection.bounds) : bounds,
            [this, selection](QPoint origin) {
        QImage image = tiles.value(origin);
        if (!selection.tile || image.isNull()) return image;
        const auto selected = selection.tile(origin);
        if (selected.isNull()) return QImage();
        for (int y = 0; y < TileSide; ++y) {
            auto *dst = image.scanLine(y);
            const auto *src = selected.constScanLine(y);
            for (int x = 0; x < TileSide; ++x) dst[x] = (dst[x] * src[x] + 127) / 255;
        }
        return image;
    }};
}
} // namespace reverie::ink
