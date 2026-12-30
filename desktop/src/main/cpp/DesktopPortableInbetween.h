/*
 * Pencil2D - Traditional Animation Software
 * Copyright (C) 2005-2007 Patrick Corrieri & Pascal Naidon
 * Copyright (C) 2012-2020 Matthew Chiawen Chang
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 * Adapted for ReveriePaint from Pencil2D core_lib/src/graphics/bitmap/inbetween.h
 * Desktop port of app/src/main/cpp/ReverieCoreInbetween.h.
 */
#pragma once

#include "DesktopRaster.h"

namespace reverie::desktop {
// Writes straight ARGB into a fresh, uncommitted raster. False means no usable interpolation.
bool interpolateKeys(const Raster &a, const Raster &b, double t, Pixel strokeColor, Raster &output);
} // namespace reverie::desktop
