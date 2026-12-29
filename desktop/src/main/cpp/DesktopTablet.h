// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <memory>

namespace desktop::tablet {

// Position relative to the Skiko surface in physical pixels. Zero pressure ends contact.
struct Sample {
    int x, y;
    float pressure;
};

// Owned and polled on the AWT event thread. This supplemental stream never draws on its own.
struct Source {
    virtual ~Source() = default;
    virtual int read(Sample* out, int capacity) = 0;
};

std::unique_ptr<Source> open(std::uint64_t window);

} // namespace desktop::tablet
