// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopRaster.h"

namespace reverie::desktop {

// PanelQuad allows up to twelve corners, each flattened into at most six points.
constexpr int MaxPanelPoints = 12 * 6;
constexpr int MaxPanelContours = MaxLayers;

struct PanelContour {
    std::vector<float> outer, inner; // Interleaved document XY. An empty inner ring leaves the border solid.
    Pixel fill = 0;
    Pixel border = 0;
};

struct PanelPixels {
    std::shared_ptr<const Raster> fill, border, mask;
};

// On success all three planes exist, including fully transparent ones. Failure leaves out unchanged.
bool paintPanel(int width, int height, const std::vector<PanelContour> &panels, PanelPixels &out);

} // namespace reverie::desktop
