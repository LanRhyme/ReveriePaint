// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopStampColor.h"

#include <algorithm>
#include <cmath>
#include <random>

namespace reverie::desktop {
namespace {

// Mixing affects straight RGB only. Stroke opacity and flow still come from the original ink.
uint32_t mixed(uint32_t ink, uint32_t secondary, unsigned amount)
{
    auto channel = [&](int shift) {
        const unsigned a = (ink >> shift) & 255, b = (secondary >> shift) & 255;
        return ((a * (255 - amount) + b * amount + 127) / 255) << shift;
    };
    return (ink & 0xff000000u) | channel(16) | channel(8) | channel(0);
}

// Hue is measured in sectors of 60 degrees. A full hue jitter spans the entire circle.
struct Hsv {
    float h = 0, s = 0, v;

    explicit Hsv(uint32_t ink) {
        const float r = ((ink >> 16) & 255) / 255.f;
        const float g = ((ink >> 8) & 255) / 255.f;
        const float b = (ink & 255) / 255.f;
        v = std::max({r, g, b});
        const float delta = v - std::min({r, g, b});
        if (delta == 0) return;
        s = delta / v;
        if (v == r) h = (g - b) / delta;
        else if (v == g) h = 2.f + (b - r) / delta;
        else h = 4.f + (r - g) / delta;
    }

    uint32_t offset(float hue, float saturation, float brightness) const {
        const float turn = h + hue * 3.f;
        const float sat = std::clamp(s + saturation, 0.f, 1.f);
        const float val = std::clamp(v + brightness, 0.f, 1.f);
        auto channel = [&](float phase) {
            const float k = std::fmod(turn + phase + 6.f, 6.f);
            const float ramp = std::clamp(std::min(k, 4.f - k), 0.f, 1.f);
            return uint32_t(255 * val * (1.f - sat * ramp) + .5f);
        };
        // Standard HSV triangle wave, with each channel shifted by two sectors.
        return (channel(-1.f) << 16) | (channel(3.f) << 8) | channel(1.f);
    }
};

} // namespace

StampColorField::Sample StampColorField::Sample::interpolate(uint32_t foreground, uint32_t background, float amount)
{
    return rgb(mixed(background, foreground, unsigned(255 * amount + .5f)));
}

bool StampColorField::prepare(const StampColor& options, size_t pixels, uint32_t ink, uint64_t seed, bool direct) noexcept
{
    if (mode == Mode::Direct && !direct) release();
    mode = Mode::Plain;
    if (!direct && !options.active()) return true;
    const bool pressure = options.pressure && options.mix > 0;
    const bool both = pressure && options.jitter();
    const size_t stride = direct ? 3 : both ? 2 : 1;
    if (pixels > samples.max_size() / stride) return false;
    const size_t bytes = pixels * stride;
    try {
        // Never grow by a geometric factor on a large canvas. Reuse storage between strokes.
        if (samples.capacity() < bytes || samples.capacity() / 2 > bytes) {
            std::vector<uint8_t>().swap(samples);
        }
        samples.resize(bytes);
    } catch (...) {
        return false;
    }
    if (direct) {
        alpha = ink & 0xff000000u;
        mode = Mode::Direct;
        return true;
    }
    secondary = options.secondary;
    mix = options.mix;
    mode = both ? Mode::Both : pressure ? Mode::Pressure : Mode::Random;
    const Hsv hsv(ink);
    std::minstd_rand rng(uint32_t(seed ^ (seed >> 32)));
    auto uniform = [&] { return float(rng()) / float(rng.max()); };
    for (size_t i = 0; i < palette.size(); ++i) {
        if (mode == Mode::Pressure) {
            palette[i] = mixed(ink, secondary, unsigned(i * mix + .5f));
            continue;
        }
        const float hue = (2 * uniform() - 1) * options.hue;
        const float sat = (2 * uniform() - 1) * options.saturation;
        const float val = (2 * uniform() - 1) * options.value;
        const uint32_t varied = (ink & 0xff000000u) | hsv.offset(hue, sat, val);
        palette[i] = pressure ? varied : mixed(varied, secondary, unsigned(uniform() * mix * 255 + .5f));
    }
    return true;
}

uint32_t StampColorField::ink(size_t at) const
{
    if (mode == Mode::Direct) return ink({samples[3 * at], samples[3 * at + 1], samples[3 * at + 2]});
    if (mode != Mode::Both) return palette[samples[at]];
    return mixed(palette[samples[2 * at]], secondary, samples[2 * at + 1]);
}

uint32_t StampColorField::ink(Sample dab) const
{
    if (mode == Mode::Direct) return alpha | (uint32_t(dab.index) << 16) | (uint32_t(dab.amount) << 8) | dab.blue;
    return mode == Mode::Both ? mixed(palette[dab.index], secondary, dab.amount) : palette[dab.index];
}

void StampColorField::release() noexcept
{
    mode = Mode::Plain;
    std::vector<uint8_t>().swap(samples);
}

} // namespace reverie::desktop
