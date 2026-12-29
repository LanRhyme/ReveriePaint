// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <memory>

namespace desktop::touch {

enum Kind : int { Down = 1, Move = 2, Up = 3, Cancel = 4 };

// Surface-relative physical pixels and the unsigned device clock in milliseconds.
// Cancel invalidates the entire active set. A negative read means the source was lost.
struct Sample {
    std::uint32_t id;
    int x, y;
    std::uint32_t time;
    int kind;
};

struct Source {
    virtual ~Source() = default;
    virtual int read(Sample* out, int capacity) = 0;
};

std::unique_ptr<Source> open(std::uint64_t window);

} // namespace desktop::touch
