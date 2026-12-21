// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <QHash>
#include <QSet>
#include <QImage>
#include <QVector>
#include <functional>
#include <memory>

namespace reverie::ink {

// A joined line can have a different brush at each end. Keep that association
// through reversals, splits and inserted samples, without copying the preset.
struct Brush {
    QByteArray preset;
    quint32 seed;
    float size;
};

struct Point {
    QPointF pos;
    float width;
    float pressure = 1, tiltX = 0, tiltY = 0, rotation = 0, elapsedMs = 0;
    std::shared_ptr<const Brush> brush;
};

// Cropped, non-overlapping impressions in document pixels. Ink is immutable
// between edits and implicitly shared by snapshots and duplicated layers.
constexpr int TileSide = 128;
struct Patch {
    QRect rect;
    QByteArray pixels;
    QImage image() const;
};

struct Stroke {
    QRgb color;
    QVector<Point> points;
    QRect bounds;
    QVector<Patch> ink;
    void updateBounds();
    bool closed() const;
    void mirror(bool horizontal, const QRect &area);
};

struct Drawing {
    QVector<Stroke> strokes;
};
using Snapshot = std::shared_ptr<const Drawing>;
using Paint = std::function<bool(Stroke &line, bool bridge)>;

// Matches VectorInkMode in Kotlin. Clear is internal to the layer commands.
enum Action { Draw, Trim, Join, Widen, Narrow, Erase, Clear };
constexpr int MaxSamples = 16384;
constexpr int SampleStride = 7;
constexpr int MaxBytes = 128 * 1024 * 1024;
constexpr int MaxPreset = 16 * 1024 * 1024;

// Each preview batch extends the same path. All cuts refer to the pen-down geometry.
class TrimSession {
public:
    TrimSession(const Drawing &before, float radius);
    ~TrimSession();
    bool advance(const QVector<Point> &path, QRect &changed);
    Snapshot result() const;

private:
    struct State;
    std::unique_ptr<State> state;
};

// Coverage is read on demand in aligned TileSide x TileSide alpha tiles.
// A null reader selects the entire drawing. An empty tile selects nothing.
struct Region {
    QRect bounds;
    std::function<QImage(QPoint)> tile;
};

class EraserMask {
public:
    explicit EraserMask(float radius) : radius(radius) {}
    bool advance(const QVector<Point> &path, const QRect &canvas);
    Region region(const Region &selection = {}) const;
    QSet<QPoint> changed;
    const float radius;
private:
    QHash<QPoint, QImage> tiles;
    int processed = 0;
    QRect bounds;
};

void appendRange(QVector<Point> &out, const Stroke &line, double from, double to);
bool splitRegion(const Drawing &source, const Region &region, Drawing *outside, Drawing *inside, QRect &dirty);
bool transformRegion(const Drawing &source, const Region &region, const QTransform &matrix,
                     bool copyOnly, Drawing &out, QRect &dirty);
bool validDrawing(const Drawing &drawing);

bool appendSamples(Stroke &input, const float *xyz, int count, float size, bool draw);
Snapshot edit(const Drawing &before, Action action, const float *samples, int count,
              float size, QRgb color, float radius, QRect &dirty, const Paint &paint = {});
bool fitsArchive(const Drawing &drawing);
QByteArray encode(const Drawing &drawing);
Snapshot decode(const QByteArray &bytes);
void render(const Drawing &drawing, QImage &tile, const QPoint &origin);
void appendPatch(QVector<Patch> &ink, const QImage &image, QPoint origin);
void clipInk(Stroke &part, const Stroke &source, double from, double to);
void fitInkFragment(Stroke &line);
void scaleInk(Stroke &line, const QVector<float> &scales);
void joinInk(Stroke &line, const Stroke &bridge, const Stroke *other);

} // namespace reverie::ink
