// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

namespace reverie::desktop {

// Kotlin validates Android's wire format before transfer. A layer owns a complete original
// drawing followed by independent generated strokes. Copies, undo and redo share every block.
using InkBlock = std::shared_ptr<const std::vector<uint8_t>>;

struct InkCounts {
    int strokes = 0;
    int points = 0;
    int patches = 0;
    int patchPixels = 0;
};

struct VectorInk {
    static constexpr int MaxBytes = 128 * 1024 * 1024;
    static constexpr int MaxPatchPixels = 128 * 1024 * 1024;
    size_t bytes = 0;
    InkCounts counts;
    std::vector<InkBlock> blocks;
    // The old drawing is shared. Never recursively chain tens of thousands of undo snapshots.
    static std::shared_ptr<const VectorInk> extend(const VectorInk *previous, InkBlock bytes, InkCounts counts);
    size_t historyCost(const VectorInk *next) const;
};

} // namespace reverie::desktop
