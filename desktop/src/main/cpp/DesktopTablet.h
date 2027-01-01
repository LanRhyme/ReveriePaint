// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <memory>
#include <optional>

namespace desktop::tablet {

enum Backend : int { WinTab = 1, WindowsInk = 2, XInput2 = 4 };
enum class Protocol : int { Auto = 0, WinTab = 1, WindowsInk = 2 };

// Position relative to the Skiko surface in physical pixels. Zero pressure ends contact.
struct Sample {
    int x, y;
    float pressure;
    // Monotonic age at readout. A negative value means untimed input or a hard reset.
    int ageMs = -1;
    // Only a validated OS timestamp can disambiguate two taps at the same pixel
    // across input protocols. Receipt time is sufficient for ordinary AWT matching.
    std::optional<std::uint32_t> deviceTick = std::nullopt;
    // Degrees away from perpendicular along the screen axes (positive right and down).
    // Absence of either optional axis must never invalidate a pressure packet.
    float tiltX = 0, tiltY = 0;
    // A physical eraser is part of the matched contact, never a persistent tool toggle.
    bool eraser = false;
    // Clockwise barrel rotation, independent of the projected tilt direction.
    float rotation = 0;
};

// A position-checked snapshot for an AWT press with no matching motion event.
struct PressSample {
    float pressure = 0, tiltX = 0, tiltY = 0;
    bool eraser = false;
};

// Owned and polled on the AWT event thread. This supplemental stream never draws on its own.
struct Source {
    virtual ~Source() = default;
    virtual int read(Sample* out, int capacity) = 0;
    // Active readers, not proof of a connected pen or pressure packets. EDT only.
    virtual int backends() const { return 0; }
    // Optional asynchronous readings at the original AWT press. Zero if unavailable or late.
    virtual PressSample press(bool, int, int) { return {}; }
};

std::unique_ptr<Source> open(std::uint64_t window, Protocol protocol = Protocol::Auto);

} // namespace desktop::tablet
