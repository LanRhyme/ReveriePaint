// SPDX-License-Identifier: GPL-3.0-or-later
// Gap distance and traversal adapted from Krita's kis_gap_map.cpp and kis_scanline_fill.cpp
// (GPL-2.0-or-later). Original gap distance algorithm by Jesper Lloyd for MyPaint.
// SPDX-FileCopyrightText: 2018 MyPaint Development Team
// SPDX-FileCopyrightText: 2024 Maciej Jesionowski
// SPDX-FileCopyrightText: 2014 Dmitry Kazakov
#include "DesktopSelection.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <functional>
#include <queue>
#include <utility>

namespace reverie::desktop {
namespace {
using Mask = std::vector<uint8_t>;
constexpr uint8_t candidate = 255, reached = 1;
constexpr int openDistance = 65535;

// Binary-mask version of Krita's KisGapMap. Only build tiles touched by the flood.
// Both visited and unvisited candidates stay nonzero so tile order can't change the walls.
class GapMap {
    static constexpr int side = 64;
    struct Tile {
        std::array<uint16_t, side * side> values;
        bool complete = false;
    };
    const Mask &m_mask;
    const int m_w, m_h, m_gap, m_columns;
    std::vector<std::unique_ptr<Tile>> m_tiles;

    bool wall(int x, int y) const
    {
        return x >= 0 && x < m_w && y >= 0 && y < m_h && !m_mask[y * m_w + x];
    }

    // Sweep the right half-circle in four octants. In local coordinates the long
    // axis spans the empty pixels between the two walls, the short axis their offset.
    template<int X, int Y, int U, int V>
    void search(Tile &tile, int left, int top, int x, int y, int radius) const
    {
        if (wall(x + X, y + Y) || wall(x + X + U, y + Y + V)) return;
        for (int length = 1; length <= radius; ++length) {
            for (int offset = 0; offset <= length + 1; ++offset) {
                const int distance = length * length + offset * offset;
                if (distance > radius * radius) break;
                if (!wall(x + (length + 1) * X + offset * U, y + (length + 1) * Y + offset * V)) continue;
                // Cover both sides of each step, including the extra pixel at a diagonal turn.
                const float slope = float(offset) / length;
                float position = 0;
                int across = 0;
                for (int along = 1; along <= length; ++along) {
                    const int first = across;
                    position += slope;
                    if (int(position) > across) ++across;
                    for (int i = first; i <= across + 1; ++i) {
                        const int col = x + along * X + i * U - left;
                        const int row = y + along * Y + i * V - top;
                        if (unsigned(col) >= side || unsigned(row) >= side) continue;
                        auto &value = tile.values[row * side + col];
                        value = std::min(value, uint16_t(distance));
                    }
                }
            }
        }
    }

    void scan(Tile &tile, int left, int top, int radius) const
    {
        const int right = std::min(m_w, left + side);
        const int bottom = std::min(m_h, top + side + radius);
        for (int y = std::max(0, top - radius); y < bottom; ++y) {
            for (int x = std::max(0, left - radius); x < right; ++x) {
                if (m_mask[y * m_w + x]) continue;
                search<0, -1, 1, 0>(tile, left, top, x, y, radius);
                search<1, 0, 0, -1>(tile, left, top, x, y, radius);
                search<1, 0, 0, 1>(tile, left, top, x, y, radius);
                search<0, 1, 1, 0>(tile, left, top, x, y, radius);
            }
        }
    }

public:
    GapMap(const Mask &mask, int w, int h, int gap)
        : m_mask(mask), m_w(w), m_h(h), m_gap(gap), m_columns((w + side - 1) / side),
          m_tiles(gap ? m_columns * ((h + side - 1) / side) : 0) {}

    int distance(int at)
    {
        if (!m_gap) return openDistance;
        const int x = at % m_w, y = at / m_w;
        auto &tile = m_tiles[y / side * m_columns + x / side];
        const int left = x / side * side, top = y / side * side;
        // Short rays settle most distances on textured input. Longer rays can
        // only affect candidates still unmarked after the first scan.
        constexpr int initialRadius = 8;
        if (!tile) {
            tile = std::make_unique<Tile>();
            tile->values.fill(openDistance);
            scan(*tile, left, top, std::min(m_gap, initialRadius));
            tile->complete = m_gap <= initialRadius;
        }
        const int index = y % side * side + x % side;
        if (!tile->complete && tile->values[index] == openDistance) {
            scan(*tile, left, top, m_gap);
            tile->complete = true;
        }
        return tile->values[index];
    }
};

template<class Visit>
void neighbors(int at, int w, int size, Visit visit)
{
    if (at % w) visit(at - 1);
    if (at % w != w - 1) visit(at + 1);
    if (at >= w) visit(at - w);
    if (at + w < size) visit(at + w);
}

// Only a seed inside a gap can leave it. Follow non-decreasing distances first,
// breaking ties in row-major order as in KisScanlineFill::closeGapPass. The first
// exit starts a single open region, even when both sides of a thin wall are reachable.
int findExit(Mask &mask, int w, int seed, GapMap &map, std::vector<int> &edges)
{
    const int initial = map.distance(seed);
    if (initial == openDistance) return seed;
    using Entry = std::pair<int, int>;
    std::priority_queue<Entry, std::vector<Entry>, std::greater<Entry>> queue;
    queue.emplace(initial, seed);
    int exit = -1;
    while (!queue.empty()) {
        const int at = queue.top().second;
        queue.pop();
        if (mask[at] != candidate) continue;
        const int distance = map.distance(at);
        if (distance == openDistance) {
            if (exit < 0) exit = at;
            continue;
        }
        mask[at] = reached;
        edges.push_back(at);
        neighbors(at, w, int(mask.size()), [&](int next) {
            if (mask[next] == candidate && map.distance(next) >= distance) queue.emplace(distance, next);
        });
    }
    return exit;
}

// Krita grows and shrinks fill masks with a circular kernel. For a binary mask only the
// nearest matching column in each row can contribute, so we need no per-pixel kernel storage.
void resizeMask(Mask &mask, int w, int h, int expand)
{
    const int radius = std::abs(expand);
    const uint8_t target = expand > 0 ? 255 : 0;
    Mask distance(mask.size());
    for (int row = 0; row < w * h; row += w) {
        int last = -255;
        for (int x = 0; x < w; ++x) {
            if (mask[row + x] == target) last = x;
            distance[row + x] = uint8_t(std::min(x - last, 255));
        }
        last = w + 255;
        for (int x = w - 1; x >= 0; --x) {
            if (mask[row + x] == target) last = x;
            distance[row + x] = uint8_t(std::min<int>(distance[row + x], last - x));
        }
    }
    for (int dy = -radius; dy <= radius; ++dy) {
        const double edge = std::max(0., std::abs(dy) - .5);
        const int width = int(std::round(std::sqrt(radius * radius - edge * edge)));
        for (int y = std::max(0, -dy); y < std::min(h, h - dy); ++y) {
            const int row = y * w, other = (y + dy) * w;
            for (int x = 0; x < w; ++x) {
                if (distance[other + x] <= width) mask[row + x] = target;
            }
        }
    }
}

// Separable Gaussian with an 8-bit intermediate, matching the two device writes on Android.
void blurMask(Mask &mask, int w, int h, int radius)
{
    std::vector<double> kernel(radius + 1);
    double sum = 0;
    for (int i = 0; i <= radius; ++i) {
        kernel[i] = std::exp(-.5 * i * i / (radius * radius));
        sum += (i ? 2 : 1) * kernel[i];
    }
    Mask out(mask.size());
    const auto pass = [&](int rows, int length, int across, int step) {
        for (int j = 0; j < rows; ++j) {
            int runStart = 0, runEnd = 0;
            for (int i = 0; i < length; ++i) {
                const int at = j * across + i * step;
                // Most bucket interiors are uniform. Only convolve near a transition
                // or an edge, where the mask outside the canvas is transparent.
                if (i == runEnd) {
                    runStart = i;
                    while (runEnd < length && mask[j * across + runEnd * step] == mask[at]) ++runEnd;
                }
                if (i - radius >= runStart && i + radius < runEnd) {
                    out[at] = mask[at];
                    continue;
                }
                double weighted = mask[at] * kernel[0];
                for (int k = 1; k <= radius; ++k) {
                    if (i >= k) weighted += mask[at - k * step] * kernel[k];
                    if (i + k < length) weighted += mask[at + k * step] * kernel[k];
                }
                out[at] = uint8_t(std::round(weighted / sum));
            }
        }
        mask.swap(out);
    };
    pass(h, w, w, 1);
    pass(w, h, 1, w);
}
} // namespace

// Both bucket and enclosure follow KisFillPainter. Selection sliders instead
// use the separate chamfer and box filters in DesktopSelectionTools.
void applyFillEdges(Mask &mask, int w, int h, int expand, int feather)
{
    if (expand) resizeMask(mask, w, h, expand);
    if (feather) blurMask(mask, w, h, feather);
    else softenBoundary(mask, w, h);
}

void floodConnected(std::vector<uint8_t> &mask, int w, int h, int x, int y, int gap)
{
    GapMap map(mask, w, h, gap);
    std::vector<int> edges;
    const int seed = findExit(mask, w, y * w + x, map, edges);
    // Flood horizontal runs in open space, leaving gap pixels for the distance pass.
    struct Span { int row, left, right; };
    std::vector<Span> stack;
    const auto available = [&](int at) {
        if (mask[at] != candidate) return false;
        if (map.distance(at) == openDistance) return true;
        mask[at] = reached;
        edges.push_back(at);
        return false;
    };
    const auto visit = [&](int row, int col) {
        int l = col, r = col;
        while (l > 0 && available(row + l - 1)) --l;
        while (r + 1 < w && available(row + r + 1)) ++r;
        std::fill(mask.begin() + row + l, mask.begin() + row + r + 1, reached);
        stack.push_back({row, l, r});
        return r;
    };
    if (seed >= 0) visit(seed / w * w, seed % w);
    while (!stack.empty()) {
        const auto span = stack.back();
        stack.pop_back();
        for (int row : {span.row - w, span.row + w}) {
            if (row < 0 || row >= w * h) continue;
            for (int i = span.left; i <= span.right; ++i) {
                if (available(row + i)) i = visit(row, i);
            }
        }
    }
    // Approach narrow tips without crossing back into open space. The original
    // spread tolerance is strictly below 1.3 times the previous squared distance.
    while (!edges.empty()) {
        const int at = edges.back();
        edges.pop_back();
        const int distance = map.distance(at);
        neighbors(at, w, w * h, [&](int next) {
            if (mask[next] == candidate && 10 * map.distance(next) < 13 * distance) {
                mask[next] = reached;
                edges.push_back(next);
            }
        });
    }
    for (auto &pixel : mask) pixel = pixel == reached ? 255 : 0;
}
} // namespace reverie::desktop
