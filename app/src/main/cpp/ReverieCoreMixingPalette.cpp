// SPDX-License-Identifier: GPL-3.0-or-later
#include "MixingPalette.h"
#include "PigmentMix.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace reverie {
namespace {
// Pixels are RGBA bytes in Android bitmap order. Alpha zero means untouched
// paper and contributes no white pigment to pickup or layering.
uint32_t swapRedBlue(uint32_t c)
{
    return (c & 0xff00ff00u) | ((c & 255u) << 16) | ((c >> 16) & 255u);
}

uint32_t combine(uint32_t a, uint32_t b, float ratio, bool physical)
{
    using namespace pigment;
    if (!a || a == b || ratio >= 1.f) return b;
    if (!b || ratio <= 0.f) return a;
    auto unpack = [](uint32_t c) {
        return RgbVec{float(c & 255), float((c >> 8) & 255), float((c >> 16) & 255)} * (1.f / 255.f);
    };
    const auto x = unpack(a), y = unpack(b);
    const auto result = physical ? mix(x, y, ratio, bend(encode(x), encode(y))) : x + (y - x) * ratio;
    return 0xff000000u | channel(result[0]) | (channel(result[1]) << 8) | (channel(result[2]) << 16);
}

// Store straight pigment in the history. Only the display copy is premultiplied.
uint32_t coat(uint32_t old, uint32_t paint, float coverage, float strength, bool physical)
{
    const float alpha = (old >> 24) * (1.f / 255.f);
    const float flow = coverage * strength;
    const float ratio = flow / (flow + alpha * (1.f - flow));
    const auto rgb = combine(old, paint, ratio, physical);
    if (alpha >= 1.f) return rgb;
    const uint32_t opacity = pigment::channel(alpha + coverage * (1.f - alpha));
    return opacity ? ((rgb & 0xffffffu) | (opacity << 24)) : 0;
}
}

MixingPalette &mixingPalette()
{
    static MixingPalette pad;
    return pad;
}

void MixingPalette::commit()
{
    m_drawing = false;
    if (!m_changed) return;
    m_index = (m_index + 1) % (depth + 1);
    m_history[m_index] = m_preview;
    m_undo = std::min(depth, m_undo + 1);
    m_redo = 0;
}

void MixingPalette::dab(float x, float y)
{
    const int cx = int(x), cy = int(y);
    if (m_blend) {
        // The tip retains paint across blank areas and picks up local color
        // progressively. Never pull the main brush color into a blend stroke.
        const auto under = m_preview[cy * width + cx];
        if (under) m_color = combine(m_color, under | 0xff000000u, .16f, m_pigment);
        if (!m_color) return;
    }
    const int r = int(std::ceil(m_radius));
    const float invR2 = 1.f / (m_radius * m_radius);
    const auto &base = m_history[m_index];
    for (int j = std::max(0, cy - r); j <= std::min(height - 1, cy + r); ++j) {
        const float dy = j - y;
        for (int i = std::max(0, cx - r); i <= std::min(width - 1, cx + r); ++i) {
            const float dx = i - x;
            const float falloff = 1.f - (dx * dx + dy * dy) * invR2;
            if (falloff <= 0.f) continue;
            const int pos = j * width + i;
            const auto old = m_preview[pos];
            uint32_t next;
            if (m_blend) {
                next = coat(old, m_color, falloff, .54f, m_pigment);
            } else {
                // One coat per stroke. Retracing the same path cannot turn
                // a 50:50 mix into opaque paint at high event rates.
                const auto mask = pigment::channel(falloff * std::min(6.f, .4f * m_radius));
                if (mask <= m_coverage[pos]) continue;
                m_coverage[pos] = mask;
                next = coat(base[pos], m_color, mask * (1.f / 255.f), .5f, m_pigment);
            }
            if (next != old) {
                m_preview[pos] = next;
                m_changed = true;
            }
        }
    }
}

void MixingPalette::drag(float x, float y, bool finish)
{
    const float dx = x - m_x, dy = y - m_y;
    const float length = std::hypot(dx, dy);
    const float step = std::max(1.f, m_radius * (m_blend ? .25f : .16f));
    if (length > 0.f) {
        float at = step - m_distance;
        for (; at <= length; at += step) {
            const float t = at / length;
            dab(m_x + t * dx, m_y + t * dy);
        }
        m_distance = std::max(0.f, length - (at - step));
        m_x = x;
        m_y = y;
    }
    if (finish && m_distance > .5f) dab(x, y);
}

void MixingPalette::apply(Command cmd, float x, float y, float radius, uint32_t rgb, bool physical)
{
    if (!std::isfinite(x) || !std::isfinite(y) || !std::isfinite(radius)) {
        if (cmd != Move) m_drawing = false;
        return;
    }
    x = std::clamp(x, 0.f, float(width - 1));
    y = std::clamp(y, 0.f, float(height - 1));
    switch (cmd) {
    case Paint:
    case Blend:
        m_preview = m_history[m_index];
        m_blend = cmd == Blend;
        if (!m_blend) m_coverage.fill(0);
        m_drawing = true;
        m_changed = false;
        m_pigment = physical;
        m_radius = std::clamp(radius, 2.f, 60.f);
        m_x = x;
        m_y = y;
        m_distance = 0;
        m_color = m_blend ? 0 : swapRedBlue(rgb | 0xff000000u);
        dab(x, y);
        break;
    case Move:
    case Finish:
        if (!m_drawing) break;
        drag(x, y, cmd == Finish);
        if (cmd == Finish) commit();
        break;
    case Cancel:
        m_drawing = false;
        break;
    case Clear:
        m_drawing = false;
        m_preview.fill(0);
        m_changed = m_preview != m_history[m_index];
        commit();
        break;
    case Undo:
        m_drawing = false;
        if (m_undo) {
            m_index = (m_index + depth) % (depth + 1);
            --m_undo;
            ++m_redo;
        }
        break;
    case Redo:
        m_drawing = false;
        if (m_redo) {
            m_index = (m_index + 1) % (depth + 1);
            ++m_undo;
            --m_redo;
        }
        break;
    case Pick:
    case Refresh:
        break;
    }
}

uint32_t MixingPalette::pick(float x, float y) const
{
    if (!(x >= 0 && x < width && y >= 0 && y < height)) return 0;
    return swapRedBlue(surface()[int(y) * width + int(x)]);
}

void MixingPalette::render(void *dest, int stride) const
{
    if (!dest || stride < width * 4) return;
    auto *bytes = static_cast<uint8_t *>(dest);
    const auto *src = surface().data();
    for (int y = 0; y < height; ++y) {
        auto *row = bytes + y * stride;
        std::memcpy(row, src + y * width, width * 4);
        for (int i = 0; i < width * 4; i += 4) {
            const int a = row[i + 3];
            if (a == 0 || a == 255) continue;
            for (int j = 0; j < 3; ++j) row[i + j] = (row[i + j] * a + 127) / 255;
        }
    }
}
} // namespace reverie
