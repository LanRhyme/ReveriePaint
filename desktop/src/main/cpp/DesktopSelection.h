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
    // Hard selections retain the compact bitset. Fractional coverage needs a full byte per pixel.
    std::vector<uint64_t> bits;
    std::vector<uint8_t> alpha;
    size_t bytes() const {
        return bits.size() * sizeof(uint64_t) + alpha.size() + outline.size() * sizeof(int32_t);
    }
    void include(int at) { bits[at / 64] |= uint64_t(1) << (at % 64); }
};

struct SelectionRegion : DirtyRect {
    std::shared_ptr<const SelectionShape> shape;
    // A history entry can refer to the latest raw modifier mask without retaining a full canvas.
    uint64_t modifierKey = 0;

    SelectionRegion() = default;
    SelectionRegion(const DirtyRect &rect) : DirtyRect(rect) {}
    SelectionRegion(int x, int y, int w, int h) : DirtyRect{x, y, w, h} {}

    // Inputs may lie outside the bounds (full-frame refresh, copy, flood-fill seed).
    uint8_t coverage(int col, int row) const {
        if (dirtyRectEmpty(*this)) return 255;
        if (col < x || col >= x + w || row < y || row >= y + h) return 0;
        if (!shape) return 255;
        const int at = (row - y) * w + col - x;
        if (!shape->alpha.empty()) return shape->alpha[at];
        return (shape->bits[at / 64] >> (at % 64)) & 1 ? 255 : 0;
    }
    bool contains(int col, int row) const { return coverage(col, row) != 0; }
    bool sameAs(const SelectionRegion &other) const {
        if (x != other.x || y != other.y || w != other.w || h != other.h) return false;
        if (shape == other.shape) return true;
        // Equal bounds alone cannot identify a feathered edge or a hole in a compound mask.
        return shape && other.shape && shape->alpha == other.shape->alpha &&
               shape->bits == other.shape->bits && shape->outline == other.shape->outline;
    }
    bool merge(const SelectionRegion &incoming, int mode);
    bool assignMask(int left, int top, int width, int height, const uint8_t *pixels);
    uint32_t clipped(uint32_t pixel, int col, int row) const {
        const uint32_t alpha = ((pixel >> 24) * coverage(col, row) + 127) / 255;
        return alpha ? (pixel & 0xffffffu) | (alpha << 24) : 0;
    }
};

struct ColorSelection {
    bool similar;
    int x, y, tolerance, sampleLayers, expand, feather, closeGap, smooth, mode;
};

#ifndef REVERIE_KRITA
bool matchesFillColor(uint32_t a, uint32_t b, int tolerance);
void floodConnected(std::vector<uint8_t> &mask, int w, int h, int x, int y, int gap);
void applyFillEdges(std::vector<uint8_t> &mask, int w, int h, int expand, int feather);
void softenBoundary(std::vector<uint8_t> &mask, int w, int h);
#endif

// A wand adjusts its raw mask separately. Fills apply the engine's grow/feather while flooding.
bool floodCoverage(std::vector<uint8_t> &mask, int w, int h, const ColorSelection &seed);

// A slider always starts from raw coverage, not the already modified last result.
struct SelectionBaseline {
    std::vector<uint8_t> raw;
    SelectionRegion original;
    SelectionRegion result;
    int mode = 0;
    bool fromLive = false;
};

struct SelectionPreview {
    ColorSelection options;
    SelectionBaseline baseline;
    int layer;
    bool mask;
};

struct StoredSelection {
    std::u16string id;
    std::u16string name;
    SelectionRegion region;
    int64_t hostId = 0; // Zero belongs to the document. Local masks follow a stable layer ID.

    bool importMask(int width, int height, const uint8_t *pixels);
    void maskRow(int width, int y, uint8_t *out) const;
    void thumbnail(int width, int height, uint32_t *out) const;
};
using StoredSelections = std::vector<StoredSelection>;
} // namespace reverie::desktop
