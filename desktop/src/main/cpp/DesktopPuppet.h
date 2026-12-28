// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <algorithm>
#include <cmath>

namespace reverie::desktop {
struct PuppetRect {
    int left, top, w, h;
    PuppetRect(int x = 0, int y = 0, int width = 0, int height = 0) : left(x), top(y), w(width), h(height) {}
    int x() const { return left; }
    int y() const { return top; }
    int width() const { return w; }
    int height() const { return h; }
};
} // namespace reverie::desktop

#define REVERIE_PUPPET_RECT reverie::desktop::PuppetRect
#define REVERIE_PUPPET_MAX_CONTOUR_POINTS 8192
#include "PuppetWarpEngine.h"
#undef REVERIE_PUPPET_MAX_CONTOUR_POINTS
#undef REVERIE_PUPPET_RECT

namespace reverie::desktop {
inline bool validPuppet(const std::vector<float> &data)
{
    if (data.empty() || data.size() > MaxPuppetFloats || (data.size() - 1) % 7) return false;
    if (data[0] != 0 && data[0] != 1 && data[0] != 2) return false;
    for (size_t i = 1; i < data.size(); i += 7) {
        const auto *p = &data[i];
        for (int j = 0; j < 4; ++j) if (!(std::abs(p[j]) <= 1048576)) return false;
        if (!(std::abs(p[4]) <= 3.141592654f) || (p[5] != 0 && p[5] != 1) ||
            !(std::abs(p[6]) <= 10) || std::trunc(p[6]) != p[6]) return false;
    }
    return true;
}

// One silhouette and one factorization per live transform. No document pixels survive mesh construction.
struct DesktopRaster::Puppet {
    PuppetWarpEngine engine;
    int64_t revision;
    SelectionRegion selection;
    DirtyRect bounds;
    std::vector<int> layers;
    int density;
    bool mask, identity = true;
    std::vector<float> lastPose;

    bool matches(const Document &doc, const int *indices, int count, DirtyRect b, int level) const
    {
        // Selection commands and mask targeting can change without changing the content revision.
        return revision == doc.revision && density == level && mask == doc.layers[indices[0]].maskSelected &&
               bounds.x == b.x && bounds.y == b.y && bounds.w == b.w && bounds.h == b.h &&
               std::equal(layers.begin(), layers.end(), indices, indices + count) && selection.sameAs(doc.selection);
    }

    Puppet(const Document &doc, const int *indices, int count, DirtyRect b, int level)
        : revision(doc.revision), selection(doc.selection), bounds(b), layers(indices, indices + count),
          density(level), mask(doc.layers[indices[0]].maskSelected)
    {
        std::vector<uint8_t> silhouette(size_t(b.w) * b.h * 4);
        bool ink = false;
        for (int index : layers) {
            const auto &image = *doc.layers[index].target();
            for (int y = b.y; y < b.y + b.h; ++y) {
                for (int x = b.x; x < b.x + b.w;) {
                    const int end = std::min(b.x + b.w, x + Raster::Side - x % Raster::Side);
                    if (const auto *row = image.span(x, y)) {
                        for (int col = x; col < end; ++col) {
                            if (!selection.clipped(row[col - x], col, y)) continue;
                            // Also include faint strokes below the engine's alpha threshold.
                            silhouette[((y - b.y) * b.w + col - b.x) * 4 + 3] = 255;
                            ink = true;
                        }
                    }
                    x = end;
                }
            }
        }
        if (!ink) return;
        const PuppetRect rect(b.x, b.y, b.w, b.h);
        if (!engine.buildMeshFromRgbaBounds(silhouette.data(), b.w * 4, rect, density, 5.f) ||
            engine.numVerts() > 4096 || engine.numTris() > 8192) engine.clear();
    }

    bool solve(const std::vector<float> &data)
    {
        if (!engine.numTris() || lastPose == data) return true;
        lastPose.clear();
        std::vector<PuppetWarpEngine::Pin> pins;
        bool moved = false, depth = false;
        for (size_t i = 1; i < data.size(); i += 7) {
            const auto *p = &data[i];
            pins.push_back({p[0], p[1], p[2], p[3], p[4], p[5] != 0, int(p[6])});
            if (std::hypot(p[2] - p[0], p[3] - p[1]) > .25f || (p[5] && std::abs(p[4]) > .005f)) moved = true;
            if (p[6] != 0) depth = true;
        }
        // Solve both projections from rest at Android's commit quality. Resetting the pose leaves
        // the expensive factorization intact, so output doesn't depend on skipped pointer events.
        identity = !moved;
        if (!engine.solve({}, 1) || ((moved || depth) && !engine.solve(pins, 12))) return false;
        for (float value : engine.deformedVerts()) if (!(std::abs(value) <= 4194304)) return false;
        lastPose = data;
        return true;
    }

    std::vector<float> geometry() const
    {
        std::vector<float> result;
        result.reserve(2 + 4 * (engine.numVerts() + engine.numTris()));
        result.push_back(float(engine.numVerts()));
        result.push_back(float(engine.numTris()));
        const auto &rest = engine.restVerts();
        const auto &posed = identity ? rest : engine.deformedVerts();
        result.insert(result.end(), rest.begin(), rest.end());
        for (const auto &triangle : engine.tris()) {
            for (int index : triangle.v) result.push_back(float(index));
        }
        result.insert(result.end(), posed.begin(), posed.end());
        result.insert(result.end(), engine.triOrder().begin(), engine.triOrder().end());
        return result;
    }
};
} // namespace reverie::desktop
