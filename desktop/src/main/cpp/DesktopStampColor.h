// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace reverie::desktop {

struct StampColor {
    float hue = 0, saturation = 0, value = 0, mix = 0;
    bool pressure = false;
    uint32_t secondary = 0xffffffu;

    bool jitter() const { return hue || saturation || value || (mix && !pressure); }
    bool active() const { return jitter() || mix; }
    bool valid() const {
        const auto unit = [](float v) { return v >= 0 && v <= 1; };
        return unit(hue) && unit(saturation) && unit(value) && unit(mix) && secondary <= 0xffffffu;
    }
};

// The impression that increases coverage supplies its color. A one-byte index refers to a
// stroke-local palette. Combining jitter with pressure needs one additional byte per pixel.
// Engines that compute RGB directly must not quantize it through the variation palette.
class StampColorField {
    enum class Mode { Plain, Random, Pressure, Both, Direct };
    Mode mode = Mode::Plain;
    std::array<uint32_t, 256> palette{};
    std::vector<uint8_t> samples;
    uint32_t secondary = 0, alpha = 0;
    float mix = 0;

public:
    struct Sample {
        uint8_t index, amount, blue = 0;
        static Sample interpolate(uint32_t foreground, uint32_t background, float amount);
        static Sample rgb(uint32_t value) { return {uint8_t(value >> 16), uint8_t(value >> 8), uint8_t(value)}; }
    };

    bool prepare(const StampColor& options, size_t pixels, uint32_t ink, uint64_t seed, bool direct = false) noexcept;
    void release() noexcept;
    bool active() const { return mode != Mode::Plain; }
    Sample sample(uint8_t random, float pressure) const {
        if (mode == Mode::Random) return {random, 0};
        const auto weight = uint8_t((1.f - pressure) * 255.f + .5f);
        if (mode == Mode::Pressure) return {weight, 0};
        return {random, uint8_t(weight * mix + .5f)};
    }
    void put(size_t at, Sample dab) {
        if (mode == Mode::Both) {
            samples[2 * at] = dab.index;
            samples[2 * at + 1] = dab.amount;
        } else if (mode == Mode::Direct) {
            samples[3 * at] = dab.index;
            samples[3 * at + 1] = dab.amount;
            samples[3 * at + 2] = dab.blue;
        } else {
            samples[at] = dab.index;
        }
    }
    uint32_t ink(size_t at) const;
    uint32_t ink(Sample dab) const;
};

} // namespace reverie::desktop
