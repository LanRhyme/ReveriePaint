// SPDX-License-Identifier: GPL-3.0-or-later
#include "../../app/src/main/cpp/LiquifyMaterializeBatch.h"
#include <algorithm>
#include <cassert>
#include <cstdio>
#include <vector>

struct Tile {
    int left, top, w, h;
    int x() const { return left; }
    int y() const { return top; }
    int width() const { return w; }
    int height() const { return h; }
};

int main() {
    using namespace LiquifyMaterializeBatch;
    assert(fits(Tile{0, 0, 126, 135}));
    assert(!fits(Tile{0, 0, 530, 530}));
    for (int width : {1, 128, 129, 530, 8193}) {
        for (bool sparse : {false, true}) {
            std::vector<Tile> tiles;
            for (int y = 0; y < 533; y += 32) {
                for (int x = 0; x < width; x += 128) {
                    if (sparse && ((x / 128 + y / 32) % 5 == 2)) continue;
                    tiles.push_back({x, y, std::min(128, width - x), std::min(32, 533 - y)});
                }
            }
            int blocks = 0;
            for (int i = 0; i < int(tiles.size()); ++blocks) {
                int count = blockCount(tiles, i);
                assert(count > 0 && i + count <= int(tiles.size()));
                auto a = tiles[i], b = tiles[i + count - 1];
                Tile block{a.x(), a.y(), b.x() + b.w - a.x(), b.y() + b.h - a.y()};
                assert(fits(block));
                int area = 0;
                for (int j = 0; j < count; ++j) {
                    auto t = tiles[i + j];
                    assert(t.x() >= a.x() && t.y() >= a.y());
                    assert(t.x() + t.w <= b.x() + b.w && t.y() + t.h <= b.y() + b.h);
                    area += t.w * t.h;
                }
                assert(area == block.w * block.h);
                i += count;
            }
            if (!sparse && width == 530) assert(blocks == 3);
        }
    }
    std::puts("PASS bounded complete blocks, sparse rows and clipped document edges");
}
