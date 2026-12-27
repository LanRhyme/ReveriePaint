// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <kis_image.h>
#include <kis_paint_device.h>
#include <kis_paint_layer.h>
#include <kis_random_accessor_ng.h>

namespace reverie::desktop {
void ensureKritaApplication();
bool prepareSmudgeColorSpace();
QString pigmentOver(const KoColorSpace *space);
QString kritaRoot();

// Only retain accessors while the engine owns a read/write pass. A device
// handed to Krita (including its COW copy constructor) must have no tile locks.
struct Raster::Device {
    KisPaintDeviceSP pixels;
    KisRandomConstAccessorSP reader;
    KisRandomAccessorSP writer;
    std::vector<bool> changed;
};

struct DesktopRaster::KritaGraph {
    KisImageSP image;
    std::vector<KisLayerSP> layers;
    Document state;
};
} // namespace reverie::desktop
