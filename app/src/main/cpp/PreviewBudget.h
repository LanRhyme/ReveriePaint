// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>

namespace reverie::preview {
// Keep in sync with SelectionOverlayPolicy.MAX_OVERLAY_PX. Check before any 32-bit multiplication.
constexpr bool fitsOverlay(int w, int h)
{
    return w > 0 && h > 0 && int64_t(w) * h <= 2100000;
}

// A noisy mask can produce many disjoint contours even when the drawn stamp is small.
constexpr bool fitsTip(int w, int h)
{
    return w > 0 && h > 0 && w <= 2048 && h <= 2048 && int64_t(w) * h <= 512 * 512;
}

constexpr int maxPolygons = 512;
constexpr int maxVertices = 16384;

constexpr bool fitsContour(int polygons, int vertices, int64_t count)
{
    return polygons >= 0 && polygons < maxPolygons && vertices >= 0 &&
           count >= 3 && count <= maxVertices - vertices;
}
} // namespace reverie::preview
