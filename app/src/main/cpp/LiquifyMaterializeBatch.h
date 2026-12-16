// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>

namespace LiquifyMaterializeBatch {
// Bound offset and output scratch even for a canvas-sized brush.
constexpr int MaxPixels = 128 * 1024;
template<class Rect> bool fits(const Rect &r) {
    return int64_t(r.width()) * r.height() <= MaxPixels;
}

// Merge complete touching rows only. Sparse strokes, clipped edge tiles and
// disjoint symmetry branches must never cause a gap to be written.
template<class Queue> int blockCount(const Queue &queue, int start) {
    const auto &first = queue[start];
    int width = first.width();
    int columns = 1;
    const int remaining = int(queue.size()) - start;
    while (columns < remaining) {
        const auto &next = queue[start + columns];
        if (next.y() != first.y() || next.height() != first.height() ||
            next.x() != first.x() + width || (width + next.width()) * first.height() > MaxPixels) break;
        width += next.width();
        ++columns;
    }
    int height = first.height();
    int count = columns;
    while (count + columns <= remaining) {
        const int rowHeight = queue[start + count].height();
        if (width * (height + rowHeight) > MaxPixels) break;
        for (int i = 0; i < columns; ++i) {
            const auto &tile = queue[start + count + i];
            const auto &above = queue[start + i];
            if (tile.x() != above.x() || tile.width() != above.width() ||
                tile.y() != first.y() + height || tile.height() != rowHeight) return count;
        }
        height += rowHeight;
        count += columns;
    }
    return count;
}
}
