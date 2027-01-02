// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "ReverieSparseLayers.h"
#include <kis_painter.h>
#include <kis_selection.h>
#include <kis_pixel_selection.h>

namespace reverie::edit {

// Brush centres match the navigable range. paintingBounds() leaves extra
// space for the footprint of a brush straddling the outermost pixel.
inline constexpr int InputLimit = 131072;

inline bool acceptsPoint(qreal x, qreal y)
{
    return x >= -InputLimit && x < InputLimit && y >= -InputLimit && y < InputLimit;
}

inline bool acceptsPath(const float *samples, int count, int stride)
{
    if (!samples || count <= 0) return false;
    for (int i = 0; i < count; ++i) {
        if (!acceptsPoint(samples[i * stride], samples[i * stride + 1])) return false;
    }
    return true;
}

// A selection's bounding box may contain billions of empty pixels between marks.
// Krita's clearSelection() would allocate writable tiles across the entire box.
inline QRegion occupied(KisPaintDeviceSP device, const QRect &bounds, KisSelectionSP selection = {})
{
    QRegion region = device->region().toQRegion().intersected(bounds);
    if (selection && selection->pixelSelection()->defaultPixel().opacityU8() == 0) {
        region &= selection->pixelSelection()->region().toQRegion();
    }
    return region;
}

inline void blit(KisPainter &painter, KisPaintDeviceSP source, const QRect &bounds, bool infinite,
                 KisSelectionSP selection = {}, const QPoint &offset = {})
{
    if (selection) painter.setSelection(selection);
    const auto copy = [&](const QRect &r) { painter.bitBlt(r.topLeft() + offset, source, r); };
    if (infinite) sparse::forEachBlock(occupied(source, bounds, selection), copy);
    else copy(bounds);
}

inline void erase(KisPaintDeviceSP device, KisSelectionSP selection, bool infinite)
{
    if (!infinite) {
        device->clearSelection(selection);
        return;
    }
    const auto parts = occupied(device, selection->selectedExactRect(), selection);
    QVector<quint8> mask, bytes;
    const auto *cs = device->colorSpace();
    sparse::forEachBlock(parts, [&](const QRect &r) {
        const int count = r.width() * r.height();
        mask.resize(count);
        selection->projection()->readBytes(mask.data(), r.x(), r.y(), r.width(), r.height());
        if (std::all_of(mask.cbegin(), mask.cend(), [](quint8 a) { return a == 0; })) return;
        if (std::all_of(mask.cbegin(), mask.cend(), [](quint8 a) { return a == 255; })) {
            device->clear(r);
            return;
        }
        bytes.resize(count * device->pixelSize());
        device->readBytes(bytes.data(), r.x(), r.y(), r.width(), r.height());
        cs->applyInverseAlphaU8Mask(bytes.data(), mask.constData(), count);
        device->writeBytes(bytes.constData(), r.x(), r.y(), r.width(), r.height());
    });
}

} // namespace reverie::edit
