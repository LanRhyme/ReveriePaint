// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DirtyRectList.h"
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace reverie::desktop {
constexpr int MaxLassoPoints = 8192;
constexpr int MaxStoredSelections = 64;
constexpr int SelectionThumbnailSide = 64;
// Cap the JNI contour transfer at 1 MiB, including separators between loops.
constexpr int MaxContourPairs = 131072;

// Shared by history and the live document. Vertices and coverage are relative to the bounding
// rectangle, so moving a selection never re-rasterizes its edges or copies the mask.
struct SelectionShape {
    // Empty for an ellipse. A lasso is local XY pairs. Compound masks start each contour with (-1, -1).
    std::vector<int32_t> outline;
    std::vector<uint64_t> bits;
    void include(int at) { bits[at / 64] |= uint64_t(1) << (at % 64); }
};

struct SelectionRegion : DirtyRect {
    std::shared_ptr<const SelectionShape> shape;

    SelectionRegion() = default;
    SelectionRegion(const DirtyRect &rect) : DirtyRect(rect) {}
    SelectionRegion(int x, int y, int w, int h) : DirtyRect{x, y, w, h} {}

    // Inputs may lie outside the bounds (full-frame refresh, copy, flood-fill seed).
    bool contains(int col, int row) const {
        if (dirtyRectEmpty(*this)) return true;
        if (col < x || col >= x + w || row < y || row >= y + h) return false;
        if (!shape) return true;
        const int at = (row - y) * w + col - x;
        return (shape->bits[at / 64] >> (at % 64)) & 1;
    }
};

struct StoredSelection {
    std::u16string id;
    std::u16string name;
    SelectionRegion region;

    bool importMask(int width, int height, const uint8_t *pixels);
    void maskRow(int width, int y, uint8_t *out) const;
    void thumbnail(int width, int height, uint32_t *out) const;
};
using StoredSelections = std::vector<StoredSelection>;
} // namespace reverie::desktop
