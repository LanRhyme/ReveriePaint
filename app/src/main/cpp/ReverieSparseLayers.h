// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <KisRegion.h>
#include <QRegion>
#include <kis_paint_device.h>
#include <kis_painter.h>

namespace reverie::sparse {

// The region is a union, so a painter never sees an overlap twice. Even a
// single contiguous island may be too large for a temporary image or filter.
template<class F>
inline void forEachBlock(const QRegion &region, F &&visit)
{
    constexpr int edge = 512;
    for (const QRect &part : region) {
        for (int y = part.top(); y <= part.bottom(); y += edge) {
            for (int x = part.left(); x <= part.right(); x += edge) {
                visit(QRect(x, y, edge, edge).intersected(part));
            }
        }
    }
}

// A hidden layer can still be rasterized. Use its own stored tiles, rather
// than a region derived from the visibility of the document or its parents.
inline QRegion strokeRegion(KisPaintDeviceSP source, int margin, const QRect &limit)
{
    QRegion result;
    const auto tiles = source->region().toQRegion();
    for (const QRect &part : tiles) {
        result += part.adjusted(-margin, -margin, margin, margin).intersected(limit);
    }
    return result;
}

inline void copyToEmpty(KisPaintDeviceSP source, KisPaintDeviceSP destination, const QRegion &region)
{
    forEachBlock(region, [&](const QRect &part) {
        KisPainter::copyAreaOptimized(part.topLeft(), source, destination, part);
    });
    destination->setDirty(QVector<QRect>(region.begin(), region.end()));
}

} // namespace reverie::sparse
