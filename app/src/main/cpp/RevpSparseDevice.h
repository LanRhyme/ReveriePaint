// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "RevpSparse.h"
#include <KisRegion.h>
#include <KoStore.h>
#include <kis_paint_device.h>

namespace reverie::sparse {

inline bool writeDevice(KoStore *store, const QString &name, KisPaintDeviceSP dev)
{
    store->setCompressionEnabled(true);
    return encode(dev->region().rects(), dev->pixelSize(), dev->defaultPixel().data(),
        [&](quint8 *pixels, int x, int y) { dev->readBytes(pixels, x, y, tile, tile); },
        [&](int part, const QByteArray &bytes) {
            if (!store->open(partName(name, part))) return false;
            const bool ok = store->write(bytes) == bytes.size();
            return store->close() && ok;
        });
}

inline bool readDevice(KoStore *store, const QString &name, KisPaintDeviceSP dev)
{
    if (!dev || name.isEmpty()) return false;
    return decode(dev->pixelSize(),
        [&](int part, int limit) -> QByteArray {
            if (!store->open(partName(name, part))) return {};
            const qint64 size = store->size();
            QByteArray data;
            if (size > 0 && size <= limit) data = store->read(size);
            if (!store->close() || data.size() != size) return {};
            return data;
        },
        [&](const quint8 *value) { dev->setDefaultPixel(KoColor(value, dev->colorSpace())); },
        [&](const quint8 *pixels, int x, int y) { dev->writeBytes(pixels, x, y, tile, tile); });
}

} // namespace reverie::sparse
