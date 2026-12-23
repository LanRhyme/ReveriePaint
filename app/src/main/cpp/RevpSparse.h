// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <QByteArray>
#include <QRect>
#include <QString>
#include <QVector>
#include <QtEndian>
#include <cstring>

// KoQuaZipStore buffers each entry in full, so split a layer before it reaches the ZIP writer.
// Each part contains the default pixel followed by 64x64 native BGRA8 or alpha8 tiles in world space.
// The next-part flag lets even an empty layer be distinguished from an incomplete archive.
namespace reverie::sparse {

constexpr int tile = 64;
constexpr int tilesPerPart = 64;
constexpr int maxParts = 4096;
constexpr int coordLimit = 1 << 24;

inline QString partName(const QString &name, int part)
{
    return part == 0 ? name : name + QLatin1Char('.') + QString::number(part);
}

inline bool validOrigin(int x, int y)
{
    return x >= -coordLimit && x < coordLimit && y >= -coordLimit && y < coordLimit;
}

inline int recordSize(int bpp)
{
    return 8 + tile * tile * bpp;
}

template<class ReadTile, class WritePart>
bool encode(const QVector<QRect> &regions, int bpp, const quint8 *fallback, ReadTile readTile, WritePart write)
{
    if ((bpp != 1 && bpp != 4) || !fallback) return false;
    QByteArray blank(tile * tile * bpp, Qt::Uninitialized);
    for (int off = 0; off < blank.size(); off += bpp) std::memcpy(blank.data() + off, fallback, bpp);
    QByteArray buf("RVT1", 4);
    buf.append(char(bpp));
    buf.append(char(0));
    buf.append(reinterpret_cast<const char *>(fallback), bpp);
    const int header = buf.size();
    const int capacity = header + tilesPerPart * recordSize(bpp);
    buf.reserve(capacity);
    int part = 0;
    QByteArray pixels(blank.size(), Qt::Uninitialized);
    for (const QRect &area : regions) {
        if (area.isEmpty() || area.width() % tile || area.height() % tile ||
            !validOrigin(area.left(), area.top()) || !validOrigin(area.right(), area.bottom())) return false;
        for (int y = area.top(); y <= area.bottom(); y += tile) {
            for (int x = area.left(); x <= area.right(); x += tile) {
                readTile(reinterpret_cast<quint8 *>(pixels.data()), x, y);
                if (pixels == blank) continue;
                if (buf.size() == capacity) {
                    buf[5] = 1;
                    if (!write(part, buf) || ++part >= maxParts) return false;
                    buf.resize(header);
                    buf[5] = 0;
                }
                char origin[8];
                qToLittleEndian<qint32>(x, origin);
                qToLittleEndian<qint32>(y, origin + 4);
                buf.append(origin, 8);
                buf.append(pixels);
            }
        }
    }
    return write(part, buf);
}

template<class ReadPart, class SetDefault, class WriteTile>
bool decode(int bpp, ReadPart read, SetDefault setDefault, WriteTile writeTile)
{
    if (bpp != 1 && bpp != 4) return false;
    const int header = 6 + bpp;
    const int stride = recordSize(bpp);
    const int capacity = header + tilesPerPart * stride;
    QByteArray fallback;
    for (int part = 0; part < maxParts; ++part) {
        const QByteArray buf = read(part, capacity);
        if (buf.size() < header || buf.size() > capacity || (buf.size() - header) % stride ||
            !buf.startsWith("RVT1") || buf[4] != bpp || (buf[5] != 0 && buf[5] != 1) ||
            (buf[5] && buf.size() != capacity) || (part && buf.size() == header)) return false;
        const auto *data = reinterpret_cast<const quint8 *>(buf.constData());
        if (!part) {
            fallback = buf.mid(6, bpp);
            setDefault(data + 6);
        } else if (buf.mid(6, bpp) != fallback) {
            return false;
        }
        for (int i = header; i < buf.size(); i += stride) {
            const auto x = qFromLittleEndian<qint32>(data + i);
            const auto y = qFromLittleEndian<qint32>(data + i + 4);
            if (!validOrigin(x, y)) return false;
            writeTile(data + i + 8, x, y);
        }
        if (!buf[5]) return true;
    }
    return false;
}

} // namespace reverie::sparse
