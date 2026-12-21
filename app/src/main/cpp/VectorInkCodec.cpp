// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

#include <QDataStream>
#include <QHash>
#include <QIODevice>
#include <cmath>

namespace reverie::ink {
namespace {
constexpr quint32 MaxStrokes = 65536;
constexpr quint32 MaxPoints = 1000000;
constexpr quint32 MaxPatches = 262144;

struct Palette {
    QHash<const Brush *, quint32> ids;
    QVector<const Brush *> brushes;
    QVector<quint32> presetIds;
    QVector<QByteArray> presets;
    qint64 size = 16;
    quint32 patches = 0;

    explicit Palette(const Drawing &drawing)
    {
        // Repeated strokes normally share the same immutable QByteArray.
        // Hash a large tip by contents only once per distinct backing store.
        QHash<const char *, quint32> shared;
        QHash<QByteArray, quint32> indices;
        for (const auto &line : drawing.strokes) {
            size += 12 + 36 * line.points.size();
            patches += line.ink.size();
            for (const auto &patch : line.ink) size += 16 + patch.pixels.size();
            const Brush *last = nullptr;
            for (const auto &p : line.points) {
                if (p.brush.get() == last) continue;
                last = p.brush.get();
                if (!last || ids.contains(last)) continue;
                ids.insert(last, brushes.size() + 1);
                brushes.append(last);
                size += 12;
                const auto key = last->preset.constData();
                if (!shared.contains(key)) {
                    const quint32 id = indices.value(last->preset, presets.size());
                    if (id == presets.size()) {
                        indices.insert(last->preset, id);
                        presets.append(last->preset);
                        size += 4 + last->preset.size();
                    }
                    shared.insert(key, id);
                }
                presetIds.append(shared.value(key));
            }
        }
    }
};

bool readBlob(QDataStream &stream, QByteArray &out, quint32 limit)
{
    quint32 n = 0;
    stream >> n;
    if (n > limit || stream.device()->bytesAvailable() < n) return false;
    out.resize(n);
    return stream.readRawData(out.data(), n) == int(n);
}

void writeBlob(QDataStream &stream, const QByteArray &data)
{
    stream << quint32(data.size());
    stream.writeRawData(data.constData(), data.size());
}
} // namespace

bool fitsArchive(const Drawing &drawing)
{
    const Palette palette(drawing);
    return palette.size <= MaxBytes && palette.patches <= MaxPatches;
}

QByteArray encode(const Drawing &drawing)
{
    const Palette palette(drawing);
    QByteArray bytes;
    bytes.reserve(palette.size);
    QDataStream stream(&bytes, QIODevice::WriteOnly);
    stream.setFloatingPointPrecision(QDataStream::SinglePrecision);
    stream << quint32(2) << quint32(drawing.strokes.size()) << quint32(palette.presets.size());
    for (const auto &preset : palette.presets) writeBlob(stream, preset);
    stream << quint32(palette.brushes.size());
    for (int i = 0; i < palette.brushes.size(); ++i) {
        const auto *brush = palette.brushes[i];
        stream << palette.presetIds[i] << brush->seed << brush->size;
    }
    for (const auto &line : drawing.strokes) {
        stream << quint32(line.color) << quint32(line.points.size());
        for (const auto &p : line.points) {
            stream << float(p.pos.x()) << float(p.pos.y()) << p.width << p.pressure
                   << p.tiltX << p.tiltY << p.rotation << p.elapsedMs << palette.ids.value(p.brush.get());
        }
        stream << quint32(line.ink.size());
        for (const auto &patch : line.ink) {
            stream << qint32(patch.rect.x()) << qint32(patch.rect.y())
                   << quint16(patch.rect.width()) << quint16(patch.rect.height());
            writeBlob(stream, patch.pixels);
        }
    }
    return bytes;
}

Snapshot decode(const QByteArray &bytes)
{
    if (bytes.size() > MaxBytes) return {};
    QDataStream stream(bytes);
    stream.setFloatingPointPrecision(QDataStream::SinglePrecision);
    quint32 version = 0, count = 0;
    stream >> version >> count;
    if ((version != 1 && version != 2) || count > MaxStrokes) return {};
    QVector<std::shared_ptr<const Brush>> brushes{nullptr};
    if (version == 2) {
        quint32 n = 0;
        stream >> n;
        if (n > MaxPoints) return {};
        QVector<QByteArray> presets;
        for (quint32 i = 0; i < n; ++i) {
            QByteArray preset;
            if (!readBlob(stream, preset, MaxPreset)) return {};
            presets.append(preset);
        }
        stream >> n;
        if (n > MaxPoints || stream.device()->bytesAvailable() < 12ll * n) return {};
        for (quint32 i = 0; i < n; ++i) {
            quint32 id, seed;
            float size;
            stream >> id >> seed >> size;
            if (id >= presets.size() || !(size >= .1f && size <= 2048)) return {};
            brushes.append(std::make_shared<Brush>(Brush{presets.at(id), seed, size}));
        }
    }
    auto result = std::make_shared<Drawing>();
    quint32 remaining = MaxPoints, remainingPatches = MaxPatches;
    for (quint32 i = 0; i < count; ++i) {
        Stroke line;
        quint32 n;
        stream >> line.color >> n;
        if (!n || n > remaining || stream.device()->bytesAvailable() < (version == 1 ? 12ll : 36ll) * n) return {};
        remaining -= n;
        line.points.reserve(n);
        for (quint32 j = 0; j < n; ++j) {
            float x, y;
            Point p;
            stream >> x >> y >> p.width;
            if (!(std::abs(x) <= 1000000 && std::abs(y) <= 1000000 &&
                  p.width >= .1f && p.width <= 2048)) return {};
            p.pos = {x, y};
            if (version == 2) {
                quint32 id;
                stream >> p.pressure >> p.tiltX >> p.tiltY >> p.rotation >> p.elapsedMs >> id;
                if (!(p.pressure >= 0 && p.pressure <= 1 && std::abs(p.tiltX) <= 90 &&
                      std::abs(p.tiltY) <= 90 && std::abs(p.rotation) <= 360 &&
                      p.elapsedMs >= 0 && std::isfinite(p.elapsedMs)) || id >= brushes.size()) return {};
                p.brush = brushes[id];
            }
            line.points.append(p);
        }
        if (version == 2) {
            stream >> n;
            if (n > remainingPatches || stream.device()->bytesAvailable() < 16ll * n) return {};
            remainingPatches -= n;
            for (quint32 j = 0; j < n; ++j) {
                qint32 x, y;
                quint16 w, h;
                stream >> x >> y >> w >> h;
                if (x < -1000000 || x > 1000000 || y < -1000000 || y > 1000000 ||
                    !w || !h || w > TileSide || h > TileSide) return {};
                Patch patch{{x, y, w, h}, {}};
                if (!readBlob(stream, patch.pixels, 4 * TileSide * TileSide + 128) ||
                    patch.image().isNull()) return {};
                line.ink.append(patch);
            }
        }
        line.updateBounds();
        result->strokes.append(line);
    }
    return stream.status() == QDataStream::Ok && stream.atEnd() ? result : nullptr;
}
} // namespace reverie::ink
